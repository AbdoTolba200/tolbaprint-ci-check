//! Spec 4.1, 4.2, 4.3, 4.4, 4.5: the identity, network and device facts of one printer,
//! one field each, and `None` for every field the device did not give. Nothing here is
//! guessed: an empty string from discovery is "not recorded", not a value.
//!
//! Compiled and run: declared in src/lib.rs, and the row 4 tests below run in the Rust
//! suite (`cargo test --lib`).

use crate::capabilities::models::{
    ColorMode, FinishingOption, PrinterCapabilities, PrinterDevice,
};
use crate::discovery::discovery_result::DiscoveredDevice;
use crate::identity::detect_vendor;
use crate::merge::{
    CapabilityModel, MergedCapabilityStatusResult, MergedConsumable, MergedOutputTray, MergedTray,
};
use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};

/// IEEE 1284 device id, as a printer sends it ("MFG:HP;MDL:LaserJet 4000;SN:X;").
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct DeviceId {
    pub manufacturer: Option<String>,
    pub model: Option<String>,
    pub serial_number: Option<String>,
    pub description: Option<String>,
    pub class: Option<String>,
    pub command_set: Option<String>,
}

fn non_empty(value: &str) -> Option<String> {
    let trimmed = value.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_string())
    }
}

impl DeviceId {
    pub fn parse(raw: &str) -> DeviceId {
        let mut id = DeviceId::default();
        for pair in raw.split(';') {
            let Some((key, value)) = pair.split_once(':') else {
                continue;
            };
            let value = non_empty(value);
            match key.trim().to_ascii_uppercase().as_str() {
                "MFG" | "MANUFACTURER" => id.manufacturer = value,
                "MDL" | "MODEL" => id.model = value,
                "SN" | "SERN" | "SERIALNUMBER" => id.serial_number = value,
                "DES" | "DESCRIPTION" => id.description = value,
                "CLS" | "CLASS" => id.class = value,
                "CMD" | "COMMAND SET" | "COMMANDSET" => id.command_set = value,
                _ => {}
            }
        }
        id
    }
}

/// Spec 4.2, the thirteen identity fields, in the spec's order.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct DeviceIdentity {
    pub manufacturer: Option<String>,
    pub model: Option<String>,
    pub serial_number: Option<String>,
    pub firmware_version: Option<String>,
    pub device_description: Option<String>,
    pub device_type: Option<String>,
    pub printer_technology: Option<String>,
    /// `Some(true)` colour, `Some(false)` monochrome only, `None` not reported.
    pub color: Option<bool>,
    /// `Some(true)` multifunction, `Some(false)` printer only, `None` not reported.
    pub multifunction: Option<bool>,
    pub mac_address: Option<String>,
    pub ip_address: Option<String>,
    pub hostname: Option<String>,
    pub connection_type: Option<String>,
    /// The IEEE 1284 device id exactly as the printer reported it, when a source read one. This
    /// is not one of the thirteen spec-4.2 identity fields: it is the raw string the catalog's
    /// device-id key is matched against, so it travels beside them on the wire as
    /// `reportedDeviceId` and never inside the thirteen or their unknown list.
    #[serde(skip)]
    pub reported_device_id: Option<String>,
}

pub const IDENTITY_FIELD_NAMES: [&str; 13] = [
    "manufacturer",
    "model",
    "serial_number",
    "firmware_version",
    "device_description",
    "device_type",
    "printer_technology",
    "color",
    "multifunction",
    "mac_address",
    "ip_address",
    "hostname",
    "connection_type",
];

/// The facts one printer has been observed with, in the shape the identity assembly
/// reads them. Every field is what a source actually said; an empty string or `None`
/// means that source did not report it, and the assembly then leaves the field unknown.
pub struct IdentityInputs<'a> {
    /// The printer's name, used for the model only when no device id names one.
    pub name: &'a str,
    pub vendor: &'a str,
    pub ip: &'a str,
    pub hostname: &'a str,
    /// The MAC the discovery record carries (ARP or mDNS), when one was read.
    pub mac_address: Option<&'a str>,
    /// A serial the discovery record carries, when one was read outside the device id.
    pub serial_number: Option<&'a str>,
    pub connection_type: &'a str,
    pub device_id: Option<&'a str>,
    pub capabilities: Option<&'a PrinterCapabilities>,
    pub pjl_config: Option<&'a str>,
}

fn non_empty_opt(value: Option<&str>) -> Option<String> {
    value.and_then(non_empty)
}

/// How the printer was reached. A discovery record exists because the device answered at
/// an address on the network, so that is what the record proves; a device with no address
/// on it says nothing and stays unknown. USB, Bluetooth and Wi-Fi Direct are not part of a
/// network discovery record and are never claimed here.
fn discovery_connection_type(device: &DiscoveredDevice) -> &'static str {
    let ip = device.ip_address.trim();
    if ip.is_empty() || ip == "0.0.0.0" {
        ""
    } else {
        "Network"
    }
}

/// §38.1 (stale data): a capability claim observed before the connection this identity describes is
/// a reading from an earlier exchange. The claim stays in the payload with its time; this only
/// refuses to answer from it. A field with no dated claim keeps its existing behaviour, because an
/// undated boolean says "we do not know when we learned this", not "the printer lacks it".
fn claim_predates_connection(
    caps: &PrinterCapabilities,
    attribute: &str,
    connection_at: Option<DateTime<Utc>>,
) -> bool {
    match (connection_at, caps.attribute_evidence.observed_at(attribute)) {
        (Some(connection_at), Some(observed_at)) => observed_at < connection_at,
        _ => false,
    }
}

/// Epoch milliseconds to a UTC instant; zero or negative means not recorded.
fn epoch_millis(at: i64) -> Option<DateTime<Utc>> {
    use chrono::TimeZone;
    if at <= 0 {
        None
    } else {
        Utc.timestamp_millis_opt(at).single()
    }
}

impl DeviceIdentity {
    /// The identity of one printer from everything observed about it. `pjl_config` is
    /// the printer's own `@PJL INFO CONFIG` text when the PJL probe got one: the only
    /// source of a firmware version here, and only when the device printed one. The MAC
    /// and the serial come from the discovery record when it read one; technology and
    /// the multifunction flag still have no source, so they stay `None`.
    pub fn from_inputs(inputs: &IdentityInputs) -> DeviceIdentity {
        DeviceIdentity::from_inputs_at(inputs, None)
    }

    /// §38.1: the same assembly, told when the connection it describes happened, so a capability
    /// reading from an earlier exchange stops answering for this one.
    pub fn from_inputs_at(
        inputs: &IdentityInputs,
        connection_at: Option<DateTime<Utc>>,
    ) -> DeviceIdentity {
        let parsed = inputs.device_id.map(DeviceId::parse).unwrap_or_default();
        let resolved = resolve_model(inputs.name, &parsed);
        let color = inputs.capabilities.and_then(|caps| {
            if claim_predates_connection(
                caps,
                crate::capabilities::provenance::attribute::COLOR_MODES,
                connection_at,
            ) {
                return None;
            }
            let has_color = caps.color_modes.contains(&ColorMode::Color);
            let has_mono = caps.color_modes.contains(&ColorMode::Monochrome);
            match (has_color, has_mono) {
                (true, _) => Some(true),
                (false, true) => Some(false),
                (false, false) => None,
            }
        });
        DeviceIdentity {
            manufacturer: resolved.vendor.or_else(|| non_empty(inputs.vendor)),
            model: resolved.model,
            serial_number: parsed
                .serial_number
                .or_else(|| non_empty_opt(inputs.serial_number)),
            firmware_version: inputs
                .pjl_config
                .and_then(crate::capabilities::pjl_extractor::parse_config_firmware),
            device_description: parsed.description,
            device_type: parsed.class,
            printer_technology: None,
            color,
            multifunction: None,
            mac_address: non_empty_opt(inputs.mac_address),
            ip_address: non_empty(inputs.ip),
            hostname: non_empty(inputs.hostname),
            connection_type: non_empty(inputs.connection_type),
            reported_device_id: non_empty_opt(inputs.device_id),
        }
    }

    /// Build from a device the engine already holds. The device carries no MAC and no
    /// serial, so those stay unknown here; [DeviceIdentity::from_discovery] reads the
    /// discovery record, which has them when discovery read one.
    pub fn from_sources(
        device: &PrinterDevice,
        device_id: Option<&str>,
        capabilities: Option<&PrinterCapabilities>,
        pjl_config: Option<&str>,
    ) -> DeviceIdentity {
        DeviceIdentity::from_sources_at(device, device_id, capabilities, pjl_config, None)
    }

    /// §38.1: the same assembly with the time of the connection it describes.
    pub fn from_sources_at(
        device: &PrinterDevice,
        device_id: Option<&str>,
        capabilities: Option<&PrinterCapabilities>,
        pjl_config: Option<&str>,
        connection_at: Option<DateTime<Utc>>,
    ) -> DeviceIdentity {
        DeviceIdentity::from_inputs_at(&IdentityInputs {
            name: &device.model,
            vendor: &device.vendor,
            ip: &device.ip,
            hostname: &device.hostname,
            mac_address: None,
            serial_number: None,
            connection_type: &device.discovery_method,
            device_id,
            capabilities,
            pjl_config,
        }, connection_at)
    }

    /// Spec 4.1/4.2: the same assembly fed by a discovery record, so the MAC and the
    /// serial discovery read reach the identity instead of being dropped. A record with
    /// no MAC (the usual case on a routed network) leaves the field unknown, never
    /// blank-filled.
    pub fn from_discovery(
        device: &DiscoveredDevice,
        device_id: Option<&str>,
        capabilities: Option<&PrinterCapabilities>,
        pjl_config: Option<&str>,
    ) -> DeviceIdentity {
        DeviceIdentity::from_inputs_at(&IdentityInputs {
            name: &device.model,
            vendor: &device.vendor,
            ip: &device.ip_address,
            hostname: device.hostname.as_deref().unwrap_or(""),
            mac_address: device.mac_address.as_deref(),
            serial_number: device.serial_number.as_deref(),
            connection_type: discovery_connection_type(device),
            device_id,
            capabilities,
            pjl_config,
        }, epoch_millis(device.last_seen))
    }

    /// The spec-4.2 fields that are still unknown, in spec order. The UI shows these
    /// as unknown; it never fills them.
    pub fn unknown_fields(&self) -> Vec<&'static str> {
        let present = [
            self.manufacturer.is_some(),
            self.model.is_some(),
            self.serial_number.is_some(),
            self.firmware_version.is_some(),
            self.device_description.is_some(),
            self.device_type.is_some(),
            self.printer_technology.is_some(),
            self.color.is_some(),
            self.multifunction.is_some(),
            self.mac_address.is_some(),
            self.ip_address.is_some(),
            self.hostname.is_some(),
            self.connection_type.is_some(),
        ];
        IDENTITY_FIELD_NAMES
            .iter()
            .zip(present)
            .filter(|(_, here)| !here)
            .map(|(name, _)| *name)
            .collect()
    }
}

/// Where the model came from.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ModelBasis {
    /// Manufacturer and model both came from the device id.
    DeviceId,
    /// Only the printer's name was available.
    NameOnly,
    /// Nothing usable.
    Unknown,
}

impl ModelBasis {
    /// The wire name used in the identity JSON.
    pub fn as_str(self) -> &'static str {
        match self {
            ModelBasis::DeviceId => "deviceId",
            ModelBasis::NameOnly => "nameOnly",
            ModelBasis::Unknown => "unknown",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ModelResolution {
    pub vendor: Option<String>,
    pub model: Option<String>,
    pub basis: ModelBasis,
}

/// Spec 4.5: the printer's name is used for the model only when no finer data exists.
/// A device id with a manufacturer and a model wins over the name, even when the name
/// says something else.
pub fn resolve_model(printer_name: &str, device_id: &DeviceId) -> ModelResolution {
    if let (Some(mfg), Some(mdl)) = (&device_id.manufacturer, &device_id.model) {
        return ModelResolution {
            vendor: Some(mfg.clone()),
            model: Some(mdl.clone()),
            basis: ModelBasis::DeviceId,
        };
    }
    let name = non_empty(printer_name);
    match name {
        Some(name) => {
            let vendor = detect_vendor(&crate::identity::normalize_identity(&name));
            ModelResolution {
                vendor: device_id.manufacturer.clone().or_else(|| non_empty(&vendor)),
                model: device_id.model.clone().or(Some(name)),
                basis: ModelBasis::NameOnly,
            }
        }
        None => ModelResolution {
            vendor: device_id.manufacturer.clone(),
            model: device_id.model.clone(),
            basis: ModelBasis::Unknown,
        },
    }
}

/// Spec 4.3. `None` and empty mean "not recorded".
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct NetworkInfo {
    pub supported_protocols: Vec<String>,
    pub open_ports: Vec<u16>,
    pub response_time_ms: Option<u64>,
    pub last_seen: Option<DateTime<Utc>>,
    pub last_successful_communication: Option<DateTime<Utc>>,
    /// Wi-Fi signal in dBm, only when the device reported it.
    pub signal_dbm: Option<i32>,
}

impl NetworkInfo {
    /// A reply that was heard but did not complete a request (an open port that spoke no
    /// protocol): the printer was seen, there was no successful communication.
    pub fn record_seen(&mut self, at: DateTime<Utc>) {
        self.last_seen = Some(at);
    }

    /// A completed exchange: seen, successful, and how long it took.
    pub fn record_success(&mut self, at: DateTime<Utc>, response_time_ms: u64) {
        self.last_seen = Some(at);
        self.last_successful_communication = Some(at);
        self.response_time_ms = Some(response_time_ms);
    }

    pub fn record_open_port(&mut self, port: u16) {
        if !self.open_ports.contains(&port) {
            self.open_ports.push(port);
            self.open_ports.sort_unstable();
        }
    }

    pub fn record_protocol(&mut self, protocol: &str) {
        if !protocol.is_empty() && !self.supported_protocols.iter().any(|p| p == protocol) {
            self.supported_protocols.push(protocol.to_string());
        }
    }

    /// Spec 4.1/4.3: the network block from a discovery record, which proves what was
    /// probed and when the device last answered. A discovery scan measures no per-request
    /// response time and reads no radio signal, and an open port is not a completed
    /// exchange, so those three stay unknown here instead of being derived.
    pub fn from_discovery(device: &DiscoveredDevice) -> NetworkInfo {
        let mut info = NetworkInfo::default();
        for protocol in &device.detected_protocols {
            info.record_protocol(protocol.trim());
        }
        for port in &device.open_ports {
            if let Ok(port) = u16::try_from(*port) {
                if port > 0 {
                    info.record_open_port(port);
                }
            }
        }
        if device.last_seen > 0 {
            use chrono::TimeZone;
            info.last_seen = Utc.timestamp_opt(device.last_seen, 0).single();
        }
        info
    }

    /// The six spec-4.3 fields as the wire object the JNI layer returns. An absent fact is
    /// an empty list or null, never a zero and never a made-up timestamp.
    pub fn to_wire_json(&self) -> serde_json::Value {
        serde_json::json!({
            "supportedProtocols": self.supported_protocols,
            "openPorts": self.open_ports,
            "responseTimeMs": self.response_time_ms,
            "lastSeen": self.last_seen.map(|at| at.to_rfc3339()),
            "lastSuccessfulCommunication": self
                .last_successful_communication
                .map(|at| at.to_rfc3339()),
            "signalDbm": self.signal_dbm,
        })
    }
}

/// Spec 4.4, the device block: what the printer said about itself right now, and what it
/// said it can do. Every item is a value a source reported; an item no source reported is
/// absent, and [DeviceInfo::unknown_fields] names it. Nothing here is defaulted.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceInfo {
    /// Spec 4.4 printer state: the merged online truth (ONLINE, BUSY, DEGRADED, OFFLINE),
    /// or absent when no probe read a state.
    pub printer_state: Option<String>,
    /// Spec 4.4 current operation, from the printer's own IPP `printer-state`.
    pub current_operation: Option<String>,
    /// Spec 4.4 error state: the merged error truth, with the reasons in [DeviceInfo::errors].
    pub error_state: Option<String>,
    pub errors: Vec<String>,
    pub supplies: Vec<MergedConsumable>,
    pub paper_trays: Vec<MergedTray>,
    pub output_trays: Vec<MergedOutputTray>,
    /// Finishing units the device reported (stapler, punch, folder, booklet maker...).
    pub accessories: Vec<String>,
    /// The capability words the device reported, each labelled with the list it came from
    /// (`color:`, `duplex:`, `quality:`, `media:`, `mediaType:`).
    pub available_capabilities: Vec<String>,
}

pub const DEVICE_INFO_FIELD_NAMES: [&str; 8] = [
    "printer_state",
    "current_operation",
    "error_state",
    "supplies",
    "paper_trays",
    "output_trays",
    "accessories",
    "available_capabilities",
];

fn reported(value: &str) -> Option<String> {
    let trimmed = value.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("NOT_REPORTED") {
        None
    } else {
        Some(trimmed.to_string())
    }
}

fn finishing_label(option: &FinishingOption) -> String {
    match option {
        FinishingOption::Staple => "Staple",
        FinishingOption::Punch => "Punch",
        FinishingOption::Fold => "Fold",
        FinishingOption::Trim => "Trim",
        FinishingOption::Booklet => "Booklet",
        FinishingOption::SaddleStitch => "SaddleStitch",
        FinishingOption::Bind => "Bind",
        FinishingOption::EdgeStitch => "EdgeStitch",
    }
    .to_string()
}

fn capability_tokens(model: &CapabilityModel) -> Vec<String> {
    let mut out = Vec::new();
    for value in &model.color_modes {
        out.push(format!("color:{}", value));
    }
    for value in &model.duplex_modes {
        out.push(format!("duplex:{}", value));
    }
    for value in &model.quality_modes {
        out.push(format!("quality:{}", value));
    }
    for value in &model.paper_sizes {
        out.push(format!("media:{}", value));
    }
    for value in &model.media_types {
        out.push(format!("mediaType:{}", value));
    }
    out
}

impl DeviceInfo {
    /// Spec 4.4: the device block from the merged status the protocol probes produced,
    /// plus the finishing units the capability set reported. Supplies, trays and the
    /// states come from the merge, which already drops what no protocol answered.
    pub fn from_sources(
        status: &MergedCapabilityStatusResult,
        capabilities: Option<&PrinterCapabilities>,
    ) -> DeviceInfo {
        DeviceInfo::from_sources_at(status, capabilities, None)
    }

    /// §38.1: the same assembly with the time of the connection it describes, so a finishing
    /// reading from an earlier exchange stops claiming accessories for this one.
    pub fn from_sources_at(
        status: &MergedCapabilityStatusResult,
        capabilities: Option<&PrinterCapabilities>,
        connection_at: Option<DateTime<Utc>>,
    ) -> DeviceInfo {
        use crate::capabilities::provenance::attribute;
        let current = |caps: &PrinterCapabilities, attribute: &str| {
            !claim_predates_connection(caps, attribute, connection_at)
        };
        let mut accessories: Vec<String> = capabilities
            .filter(|caps| current(caps, attribute::FINISHING_OPTIONS))
            .map(|caps| caps.finishing_options.iter().map(finishing_label).collect())
            .unwrap_or_default();
        if accessories.is_empty() {
            if let Some(caps) = capabilities {
                if caps.stapling_supported && current(caps, attribute::STAPLING) {
                    accessories.push("Staple".to_string());
                }
                if caps.punching_supported && current(caps, attribute::PUNCHING) {
                    accessories.push("Punch".to_string());
                }
            }
        }
        accessories.sort();
        accessories.dedup();

        DeviceInfo {
            printer_state: reported(&status.online_truth),
            current_operation: reported(&status.current_operation),
            error_state: reported(&status.error_truth),
            errors: status.errors.clone(),
            supplies: status.consumables.clone(),
            paper_trays: status.trays.clone(),
            output_trays: status.output_trays.clone(),
            accessories,
            available_capabilities: capability_tokens(&status.capabilities),
        }
    }

    /// The spec-4.4 items still unknown, in spec order.
    pub fn unknown_fields(&self) -> Vec<&'static str> {
        let present = [
            self.printer_state.is_some(),
            self.current_operation.is_some(),
            self.error_state.is_some(),
            !self.supplies.is_empty(),
            !self.paper_trays.is_empty(),
            !self.output_trays.is_empty(),
            !self.accessories.is_empty(),
            !self.available_capabilities.is_empty(),
        ];
        DEVICE_INFO_FIELD_NAMES
            .iter()
            .zip(present)
            .filter(|(_, here)| !here)
            .map(|(name, _)| *name)
            .collect()
    }

    pub fn to_wire_json(&self) -> serde_json::Value {
        serde_json::json!({
            "printerState": self.printer_state,
            "currentOperation": self.current_operation,
            "errorState": self.error_state,
            "errors": self.errors,
            "supplies": self.supplies,
            "paperTrays": self.paper_trays,
            "outputTrays": self.output_trays,
            "accessories": self.accessories,
            "availableCapabilities": self.available_capabilities,
        })
    }
}

/// Spec 4.4: the key one device's own profile is stored under. The serial the device
/// states is the strongest identity it can give, the MAC is next, and the address is last
/// only because a profile has to be storable at all. Two devices that state different
/// serials never share a key; a device that states none of the three gets no key, and the
/// caller must not store a profile it cannot name.
pub fn profile_key(identity: &DeviceIdentity) -> String {
    fn token(value: &str) -> Option<String> {
        let trimmed = value.trim().to_ascii_lowercase();
        if trimmed.is_empty() {
            None
        } else {
            Some(trimmed)
        }
    }
    if let Some(serial) = identity.serial_number.as_deref().and_then(token) {
        return format!("serial:{}", serial);
    }
    if let Some(mac) = identity.mac_address.as_deref().and_then(token) {
        return format!("mac:{}", mac);
    }
    if let Some(ip) = identity.ip_address.as_deref().and_then(token) {
        return format!("ip:{}", ip);
    }
    String::new()
}

/// The thirteen spec-4.2 fields as the wire object the JNI layer returns. Keys are
/// camelCase like the rest of the identity JSON; a field no source reported is null,
/// and the same names appear in `unknownIdentityFields`.
fn device_identity_json(identity: &DeviceIdentity) -> serde_json::Value {
    serde_json::json!({
        "manufacturer": identity.manufacturer,
        "model": identity.model,
        "serialNumber": identity.serial_number,
        "firmwareVersion": identity.firmware_version,
        "deviceDescription": identity.device_description,
        "deviceType": identity.device_type,
        "printerTechnology": identity.printer_technology,
        "color": identity.color,
        "multifunction": identity.multifunction,
        "macAddress": identity.mac_address,
        "ipAddress": identity.ip_address,
        "hostname": identity.hostname,
        "connectionType": identity.connection_type,
        // Additive: the raw string the catalog device-id key matches, null when no source read one.
        "reportedDeviceId": identity.reported_device_id,
    })
}

/// The identity fields a bare identity string can support: the device id when the text
/// carries one (`MFG:`/`MDL:`/`SN:`), otherwise the name alone, plus a firmware version
/// only when the printer stated one over PJL. Colour, technology, multifunction, MAC and
/// the network facts need sources this call does not have, so they stay unknown.
pub fn from_identity_text(raw: &str, pjl_config: Option<&str>) -> DeviceIdentity {
    let parsed = DeviceId::parse(raw);
    let carries_device_id = parsed != DeviceId::default();
    let resolved = resolve_model(raw, &parsed);
    DeviceIdentity {
        manufacturer: resolved.vendor,
        model: resolved.model,
        serial_number: parsed.serial_number,
        firmware_version: pjl_config
            .and_then(crate::capabilities::pjl_extractor::parse_config_firmware),
        device_description: parsed.description,
        device_type: parsed.class,
        printer_technology: None,
        color: None,
        multifunction: None,
        mac_address: None,
        ip_address: None,
        hostname: None,
        connection_type: None,
        // Only a string that actually carries device-id keys is a device id. A bare printer name
        // is a name, and matching it against the catalog's device-id key would be a guess.
        reported_device_id: if carries_device_id {
            non_empty(raw)
        } else {
            None
        },
    }
}

/// The identity JSON the JNI layer returns: the string classifier's fields unchanged,
/// plus `deviceIdentity` (thirteen spec-4.2 fields), `unknownIdentityFields` (the ones
/// still unknown, in spec order) and `modelBasis` (spec 4.5: deviceId / nameOnly /
/// unknown). Additive keys only.
pub fn identity_wire_json(raw: &str, pjl_config: Option<&str>) -> serde_json::Value {
    let analysis = crate::identity::analyze_identity(raw);
    let identity = from_identity_text(raw, pjl_config);
    let basis = resolve_model(raw, &DeviceId::parse(raw)).basis;
    let mut out = serde_json::to_value(&analysis).unwrap_or_else(|_| serde_json::json!({}));
    if let Some(object) = out.as_object_mut() {
        object.insert("deviceIdentity".to_string(), device_identity_json(&identity));
        object.insert(
            "unknownIdentityFields".to_string(),
            serde_json::json!(identity.unknown_fields()),
        );
        object.insert("modelBasis".to_string(), serde_json::json!(basis.as_str()));
    }
    out
}

/// Spec 4.1: everything the engine could learn about one discovered printer, assembled
/// from the facts discovery and the protocol probes actually produced. Each part carries
/// only what a source reported; the two unknown lists say what is missing, so a screen can
/// show a gap instead of a guess.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PrinterIntelligence {
    pub identity: DeviceIdentity,
    pub network: NetworkInfo,
    pub device: DeviceInfo,
    /// Spec 4.4: the key this device's own profile is stored under; empty when the device
    /// stated nothing that could name it.
    pub profile_key: String,
    /// Spec 4.5: where the model came from - the device id, the name, or nothing.
    pub model_basis: ModelBasis,
    pub unknown_identity_fields: Vec<&'static str>,
    pub unknown_device_fields: Vec<&'static str>,
}

impl PrinterIntelligence {
    pub fn to_wire_json(&self) -> serde_json::Value {
        serde_json::json!({
            "ok": true,
            "deviceIdentity": device_identity_json(&self.identity),
            "unknownIdentityFields": self.unknown_identity_fields,
            "modelBasis": self.model_basis.as_str(),
            "network": self.network.to_wire_json(),
            "device": self.device.to_wire_json(),
            "unknownDeviceFields": self.unknown_device_fields,
            "profileKey": self.profile_key,
        })
    }
}

/// Spec 4.1: on discovery, collect as much real information as the sources hold. The
/// discovery record supplies the address, the hostname, the MAC and the serial it read;
/// the device id supplies the manufacturer, the model and the device's own serial; PJL
/// supplies a firmware version when the printer stated one; the capability set supplies
/// colour and the finishing units; the merged status supplies state, operation, errors,
/// supplies and trays. A source that is absent simply contributes nothing.
pub fn collect_printer_intelligence(
    device: &DiscoveredDevice,
    device_id: Option<&str>,
    pjl_config: Option<&str>,
    capabilities: Option<&PrinterCapabilities>,
    status: Option<&MergedCapabilityStatusResult>,
) -> PrinterIntelligence {
    let identity = DeviceIdentity::from_discovery(device, device_id, capabilities, pjl_config);
    let network = NetworkInfo::from_discovery(device);
    let empty = MergedCapabilityStatusResult::default();
    // §38.1: one connection time for both consumers, taken from the record that proves the
    // printer answered now. available_capabilities comes from the merged status, not from the
    // capability set, so it is not part of this and is left as it was.
    let device_info = DeviceInfo::from_sources_at(
        status.unwrap_or(&empty),
        capabilities,
        epoch_millis(device.last_seen),
    );
    let parsed = device_id.map(DeviceId::parse).unwrap_or_default();
    PrinterIntelligence {
        profile_key: profile_key(&identity),
        model_basis: resolve_model(&device.model, &parsed).basis,
        unknown_identity_fields: identity.unknown_fields(),
        unknown_device_fields: device_info.unknown_fields(),
        identity,
        network,
        device: device_info,
    }
}

/// The same wire JSON for the JNI entry points, where the PJL config is an optional
/// second argument: absent, empty or whitespace-only means "no PJL text", so the
/// one-argument call and an empty second argument produce the same identity.
pub fn identity_wire_json_optional(raw: &str, pjl_config: Option<&str>) -> serde_json::Value {
    let pjl = pjl_config.map(str::trim).filter(|text| !text.is_empty());
    identity_wire_json(raw, pjl)
}

/// Epoch milliseconds to a UTC instant; absent, zero or negative means not recorded.
fn epoch_ms(value: Option<&serde_json::Value>) -> Option<DateTime<Utc>> {
    use chrono::TimeZone;
    let ms = value?.as_i64()?;
    if ms <= 0 {
        return None;
    }
    Utc.timestamp_millis_opt(ms).single()
}

/// Spec 4.3 network block for the wire, filled from the facts discovery actually
/// observed: `supportedProtocols`, `openPorts`, `responseTimeMs`, `lastSeenMs`,
/// `lastSuccessfulCommunicationMs`, `signalDbm`. Anything absent stays empty or null;
/// a successful-communication time without a measured response time keeps the time and
/// leaves the response time null rather than inventing a zero.
pub fn network_wire_json(facts: &serde_json::Value) -> serde_json::Value {
    let mut info = NetworkInfo::default();
    if let Some(list) = facts.get("supportedProtocols").and_then(|v| v.as_array()) {
        for protocol in list.iter().filter_map(|v| v.as_str()) {
            info.record_protocol(protocol);
        }
    }
    if let Some(list) = facts.get("openPorts").and_then(|v| v.as_array()) {
        for port in list.iter().filter_map(|v| v.as_u64()) {
            if let Ok(port) = u16::try_from(port) {
                info.record_open_port(port);
            }
        }
    }
    info.response_time_ms = facts.get("responseTimeMs").and_then(|v| v.as_u64());
    info.last_seen = epoch_ms(facts.get("lastSeenMs"));
    info.last_successful_communication = epoch_ms(facts.get("lastSuccessfulCommunicationMs"));
    if info.last_seen.is_none() {
        info.last_seen = info.last_successful_communication;
    }
    info.signal_dbm = facts
        .get("signalDbm")
        .and_then(|v| v.as_i64())
        .and_then(|dbm| i32::try_from(dbm).ok());
    info.to_wire_json()
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::TimeZone;

    /// §38.1 (stale data): a capability reading from an earlier connection must not answer for this
    /// one. Same printer, same capability set, and the only difference is whether the reading
    /// predates the connection it is being shown next to.
    #[test]
    fn a_capability_read_before_the_connection_decides_neither_colour_nor_accessories() {
        use crate::capabilities::provenance::{attribute, AttributeClaim, CapabilitySource};
        let at = |secs: i64| Utc.timestamp_opt(1_800_000_000 + secs, 0).unwrap();
        let mut caps = PrinterCapabilities::default();
        caps.color_modes = vec![ColorMode::Monochrome];
        caps.stapling_supported = true;
        caps.attribute_evidence.record(
            AttributeClaim::new(
                attribute::COLOR_MODES,
                serde_json::json!(["monochrome"]),
                CapabilitySource::Ipp,
                0.9,
            )
            .with_observed_at(at(0)),
        );
        caps.attribute_evidence.record(
            AttributeClaim::new(
                attribute::STAPLING,
                serde_json::json!(true),
                CapabilitySource::Ipp,
                0.9,
            )
            .with_observed_at(at(0)),
        );
        let printer = device("HP LaserJet M404dn", "HP", "10.0.0.5", "hp", "Network");

        let stale = DeviceIdentity::from_sources_at(&printer, None, Some(&caps), None, Some(at(600)));
        assert_eq!(
            stale.color, None,
            "a reading older than the connection must not decide colour"
        );

        let fresh = DeviceIdentity::from_sources_at(&printer, None, Some(&caps), None, Some(at(-600)));
        assert_eq!(
            fresh.color,
            Some(false),
            "a reading from this connection still decides colour"
        );

        let status = MergedCapabilityStatusResult::default();
        let stale_info = DeviceInfo::from_sources_at(&status, Some(&caps), Some(at(600)));
        assert!(
            stale_info.accessories.is_empty(),
            "an old finishing reading must not claim a finisher: {:?}",
            stale_info.accessories
        );
        let fresh_info = DeviceInfo::from_sources_at(&status, Some(&caps), Some(at(-600)));
        assert_eq!(fresh_info.accessories, vec!["Staple".to_string()]);
    }

    fn device(model: &str, vendor: &str, ip: &str, host: &str, method: &str) -> PrinterDevice {
        PrinterDevice {
            id: "p1".into(),
            ip: ip.into(),
            hostname: host.into(),
            model: model.into(),
            vendor: vendor.into(),
            capabilities: None,
            last_seen: Utc.with_ymd_and_hms(2026, 12, 4, 10, 0, 0).unwrap(),
            discovery_method: method.into(),
            confidence_score: 0.5,
        }
    }

    /// Row 4.2: all thirteen fields, in the spec's order, each present or unknown.
    #[test]
    fn row_4_2_all_thirteen_identity_fields_are_present_or_unknown() {
        assert_eq!(IDENTITY_FIELD_NAMES.len(), 13);
        let empty = DeviceIdentity::default();
        assert_eq!(empty.unknown_fields(), IDENTITY_FIELD_NAMES.to_vec());

        let mut caps = PrinterCapabilities::default();
        caps.color_modes = vec![ColorMode::Monochrome, ColorMode::Color];
        let id = "MFG:HP;MDL:LaserJet 4000;SN:ABC123;DES:HP LaserJet 4000;CLS:PRINTER;CMD:PCL,PS;";
        let ident = DeviceIdentity::from_sources(
            &device("hp-office", "", "192.168.1.20", "hp4000.local", "mdns"),
            Some(id),
            Some(&caps),
            None,
        );
        assert_eq!(ident.manufacturer.as_deref(), Some("HP"));
        assert_eq!(ident.model.as_deref(), Some("LaserJet 4000"));
        assert_eq!(ident.serial_number.as_deref(), Some("ABC123"));
        assert_eq!(ident.device_description.as_deref(), Some("HP LaserJet 4000"));
        assert_eq!(ident.device_type.as_deref(), Some("PRINTER"));
        assert_eq!(ident.color, Some(true));
        assert_eq!(ident.ip_address.as_deref(), Some("192.168.1.20"));
        assert_eq!(ident.hostname.as_deref(), Some("hp4000.local"));
        assert_eq!(ident.connection_type.as_deref(), Some("mdns"));
        // No source reported these four, so they are unknown and not invented.
        assert_eq!(ident.firmware_version, None);
        assert_eq!(ident.printer_technology, None);
        assert_eq!(ident.multifunction, None);
        assert_eq!(ident.mac_address, None);
        assert_eq!(
            ident.unknown_fields(),
            vec!["firmware_version", "printer_technology", "multifunction", "mac_address"]
        );
    }

    #[test]
    fn row_4_2_empty_discovery_strings_are_not_values() {
        let ident = DeviceIdentity::from_sources(&device("", "", " ", "", ""), None, None, None);
        assert_eq!(ident.ip_address, None);
        assert_eq!(ident.hostname, None);
        assert_eq!(ident.connection_type, None);
        assert_eq!(ident.model, None);
        assert_eq!(ident.color, None);
    }

    /// Row 4.2: the MAC and the serial discovery read are part of the identity; a record
    /// that carries neither leaves both fields unknown rather than blank.
    #[test]
    fn row_4_2_mac_and_serial_come_from_the_discovery_record() {
        let mut discovered = DiscoveredDevice::new("192.168.1.31".to_string());
        discovered.hostname = Some("hp4000.local".to_string());
        discovered.mac_address = Some("3c:d9:2b:00:00:01".to_string());
        discovered.serial_number = Some("CN12AB3CDE".to_string());
        discovered.vendor = "HP".to_string();
        discovered.model = "HP LaserJet 4000".to_string();

        let ident = DeviceIdentity::from_discovery(&discovered, None, None, None);
        assert_eq!(ident.mac_address.as_deref(), Some("3c:d9:2b:00:00:01"));
        assert_eq!(ident.serial_number.as_deref(), Some("CN12AB3CDE"));
        assert_eq!(ident.ip_address.as_deref(), Some("192.168.1.31"));
        assert_eq!(ident.hostname.as_deref(), Some("hp4000.local"));
        assert_eq!(ident.connection_type.as_deref(), Some("Network"));
        assert_eq!(ident.model.as_deref(), Some("HP LaserJet 4000"));
        assert!(!ident.unknown_fields().contains(&"mac_address"));
        assert!(!ident.unknown_fields().contains(&"serial_number"));

        // The device id is the device's own statement, so its serial wins over the one
        // discovery read elsewhere.
        let with_id = DeviceIdentity::from_discovery(
            &discovered,
            Some("MFG:HP;MDL:LaserJet 4000;SN:ABC123;"),
            None,
            None,
        );
        assert_eq!(with_id.serial_number.as_deref(), Some("ABC123"));

        // No MAC on the record (the usual case behind a router): unknown, never blank.
        let bare = DiscoveredDevice::new("192.168.1.40".to_string());
        let none = DeviceIdentity::from_discovery(&bare, None, None, None);
        assert_eq!(none.mac_address, None);
        assert!(none.unknown_fields().contains(&"mac_address"));
        assert_eq!(none.ip_address.as_deref(), Some("192.168.1.40"));

        // A record with no address proves no connection type.
        let mut no_ip = DiscoveredDevice::new(String::new());
        no_ip.ip_address = String::new();
        assert_eq!(
            DeviceIdentity::from_discovery(&no_ip, None, None, None).connection_type,
            None
        );
    }

    #[test]
    fn row_4_2_colour_is_monochrome_only_when_the_device_said_so() {
        let mut caps = PrinterCapabilities::default();
        assert_eq!(
            DeviceIdentity::from_sources(&device("x", "", "", "", ""), None, Some(&caps), None).color,
            None
        );
        caps.color_modes = vec![ColorMode::Monochrome];
        assert_eq!(
            DeviceIdentity::from_sources(&device("x", "", "", "", ""), None, Some(&caps), None).color,
            Some(false)
        );
    }

    /// Row 4.3: all six network fields start empty and fill only from real events.
    #[test]
    fn row_4_3_network_info_has_all_six_fields_and_invents_none() {
        let mut net = NetworkInfo::default();
        assert!(net.supported_protocols.is_empty());
        assert!(net.open_ports.is_empty());
        assert_eq!(net.response_time_ms, None);
        assert_eq!(net.last_seen, None);
        assert_eq!(net.last_successful_communication, None);
        assert_eq!(net.signal_dbm, None);

        let t1 = Utc.with_ymd_and_hms(2026, 12, 4, 10, 0, 0).unwrap();
        let t2 = Utc.with_ymd_and_hms(2026, 12, 4, 10, 5, 0).unwrap();
        net.record_open_port(631);
        net.record_open_port(9100);
        net.record_open_port(631);
        net.record_protocol("IPP");
        net.record_protocol("IPP");
        net.record_protocol("");
        net.record_seen(t1);
        assert_eq!(net.open_ports, vec![631, 9100]);
        assert_eq!(net.supported_protocols, vec!["IPP".to_string()]);
        assert_eq!(net.last_seen, Some(t1));
        assert_eq!(net.last_successful_communication, None, "seen is not a success");
        assert_eq!(net.response_time_ms, None);
        net.record_success(t2, 42);
        assert_eq!(net.last_seen, Some(t2));
        assert_eq!(net.last_successful_communication, Some(t2));
        assert_eq!(net.response_time_ms, Some(42));
        assert_eq!(net.signal_dbm, None, "signal stays unknown unless reported");
    }

    /// Row 4.3: a discovery record fills the protocols, the ports and the last-seen time it
    /// proved, and nothing else. All six spec fields are present in the wire object; the
    /// ones no source proved stay empty or null.
    #[test]
    fn row_4_3_discovery_record_fills_only_the_network_facts_it_proved() {
        let mut discovered = DiscoveredDevice::new("192.168.1.31".to_string());
        discovered.detected_protocols =
            vec!["IPP".to_string(), "SNMP".to_string(), "IPP".to_string()];
        discovered.open_ports = vec![631, 9100, 631, 70000, -1];
        discovered.last_seen = 1_764_000_000;

        let info = NetworkInfo::from_discovery(&discovered);
        assert_eq!(
            info.supported_protocols,
            vec!["IPP".to_string(), "SNMP".to_string()]
        );
        assert_eq!(info.open_ports, vec![631, 9100]);
        assert_eq!(
            info.last_seen,
            Some(Utc.timestamp_opt(1_764_000_000, 0).single().unwrap())
        );
        assert_eq!(info.response_time_ms, None, "a scan measures no response time");
        assert_eq!(
            info.last_successful_communication, None,
            "an open port is not a completed exchange"
        );
        assert_eq!(info.signal_dbm, None, "no radio signal was read");

        let wire = info.to_wire_json();
        for field in [
            "supportedProtocols",
            "openPorts",
            "responseTimeMs",
            "lastSeen",
            "lastSuccessfulCommunication",
            "signalDbm",
        ] {
            assert!(wire.get(field).is_some(), "{field} missing from the network block");
        }
        assert_eq!(wire["openPorts"], serde_json::json!([631, 9100]));
        assert_eq!(wire["responseTimeMs"], serde_json::Value::Null);

        // A record that proved nothing keeps every field empty.
        let mut silent = DiscoveredDevice::new("192.168.1.40".to_string());
        silent.last_seen = 0;
        let empty = NetworkInfo::from_discovery(&silent);
        assert!(empty.supported_protocols.is_empty());
        assert!(empty.open_ports.is_empty());
        assert_eq!(empty.last_seen, None, "no time was reported");
    }

    /// Row 4.4: every device item the probes reported is in the block, and every item they
    /// did not report is named as unknown instead of being filled.
    #[test]
    fn row_4_4_device_info_carries_the_reported_items_and_names_the_rest() {
        let status = MergedCapabilityStatusResult {
            ok: true,
            classification: "Reachable".to_string(),
            reason: "test".to_string(),
            trace_request_id: "row-4-4".to_string(),
            online_truth: "ONLINE".to_string(),
            current_operation: "printing".to_string(),
            reachability_truth: "REACHABLE".to_string(),
            consumables_truth: "OK".to_string(),
            tray_truth: "READY".to_string(),
            paper_truth: "READY".to_string(),
            error_truth: "NONE".to_string(),
            capability_truth: "AVAILABLE".to_string(),
            capabilities: CapabilityModel {
                copies_supported: "1-99".to_string(),
                paper_sizes: vec!["iso_a4_210x297mm".to_string()],
                trays: vec!["tray-1".to_string()],
                duplex_modes: vec!["two-sided-long-edge".to_string()],
                color_modes: vec!["monochrome".to_string()],
                quality_modes: vec!["normal".to_string()],
                media_types: vec!["stationery".to_string()],
                // A fixture, not a printer answer: it reports no finishing and no default media.
                finishing_options: vec![],
                // A fixture, not a printer answer: it reports no default media.
                media_default: String::new(),
                media_col_default: String::new(),
                capability_truth: "AVAILABLE".to_string(),
            },
            trays: vec![MergedTray {
                source: "Tray 1".to_string(),
                state: "READY".to_string(),
                level_percent: 80,
                source_protocol: "SNMP".to_string(),
                media_name: "iso_a4".to_string(),
                media_type: "stationery".to_string(),
            }],
            output_trays: vec![MergedOutputTray {
                name: "Top bin".to_string(),
                state: "READY".to_string(),
                free_percent: 90,
                source_protocol: "SNMP".to_string(),
            }],
            consumables: vec![MergedConsumable {
                name: "Black Toner".to_string(),
                state: "OK".to_string(),
                level_percent: 42,
                source_protocol: "SNMP".to_string(),
            }],
            errors: vec![],
            recommendations: vec![],
            diagnostics: vec![],
        };
        let mut caps = PrinterCapabilities::default();
        caps.finishing_options = vec![FinishingOption::Staple];

        let info = DeviceInfo::from_sources(&status, Some(&caps));
        assert_eq!(info.printer_state.as_deref(), Some("ONLINE"));
        assert_eq!(info.current_operation.as_deref(), Some("printing"));
        assert_eq!(info.error_state.as_deref(), Some("NONE"));
        assert_eq!(info.supplies.len(), 1);
        assert_eq!(info.supplies[0].name, "Black Toner");
        assert_eq!(info.supplies[0].level_percent, 42);
        assert_eq!(info.paper_trays.len(), 1);
        assert_eq!(info.paper_trays[0].source, "Tray 1");
        assert_eq!(info.output_trays.len(), 1);
        assert_eq!(info.output_trays[0].name, "Top bin");
        assert_eq!(info.accessories, vec!["Staple".to_string()]);
        assert!(info.available_capabilities.contains(&"color:monochrome".to_string()));
        assert!(info
            .available_capabilities
            .contains(&"media:iso_a4_210x297mm".to_string()));
        assert!(info.unknown_fields().is_empty());

        // Every spec-4.4 item is a key of the wire object, present or null.
        let wire = info.to_wire_json();
        for key in [
            "printerState",
            "currentOperation",
            "errorState",
            "supplies",
            "paperTrays",
            "outputTrays",
            "accessories",
            "availableCapabilities",
        ] {
            assert!(wire.get(key).is_some(), "{key} missing from the device block");
        }

        // A device that reported nothing gets no values and says which items are unknown.
        let silent = MergedCapabilityStatusResult {
            ok: false,
            classification: "Unknown".to_string(),
            reason: String::new(),
            trace_request_id: "row-4-4-silent".to_string(),
            online_truth: "NOT_REPORTED".to_string(),
            current_operation: "NOT_REPORTED".to_string(),
            reachability_truth: "NOT_REPORTED".to_string(),
            consumables_truth: "NOT_REPORTED".to_string(),
            tray_truth: "NOT_REPORTED".to_string(),
            paper_truth: "NOT_REPORTED".to_string(),
            error_truth: "NOT_REPORTED".to_string(),
            capability_truth: "NOT_REPORTED".to_string(),
            capabilities: CapabilityModel {
                copies_supported: "NOT_REPORTED".to_string(),
                paper_sizes: vec![],
                trays: vec![],
                duplex_modes: vec![],
                color_modes: vec![],
                quality_modes: vec![],
                media_types: vec![],
                finishing_options: vec![],
                media_default: String::new(),
                media_col_default: String::new(),
                capability_truth: "NOT_REPORTED".to_string(),
            },
            trays: vec![],
            output_trays: vec![],
            consumables: vec![],
            errors: vec![],
            recommendations: vec![],
            diagnostics: vec![],
        };
        let empty = DeviceInfo::from_sources(&silent, None);
        assert_eq!(empty.printer_state, None);
        assert_eq!(empty.current_operation, None);
        assert_eq!(empty.error_state, None);
        assert!(empty.supplies.is_empty());
        assert!(empty.paper_trays.is_empty());
        assert!(empty.output_trays.is_empty());
        assert!(empty.accessories.is_empty());
        assert!(empty.available_capabilities.is_empty());
        assert_eq!(empty.unknown_fields(), DEVICE_INFO_FIELD_NAMES.to_vec());
    }

    /// Row 4.4: each device gets its own profile key, from the strongest identity it states.
    #[test]
    fn row_4_4_each_device_gets_its_own_profile_key() {
        let mut first = DeviceIdentity::default();
        first.serial_number = Some("CN12AB3CDE".to_string());
        first.ip_address = Some("192.168.1.31".to_string());
        let mut second = DeviceIdentity::default();
        second.serial_number = Some("CN99ZZ0001".to_string());
        second.ip_address = Some("192.168.1.32".to_string());
        assert_eq!(profile_key(&first), "serial:cn12ab3cde");
        assert_ne!(profile_key(&first), profile_key(&second));

        // The same device at a new address keeps its profile.
        let mut moved = first.clone();
        moved.ip_address = Some("192.168.1.77".to_string());
        assert_eq!(profile_key(&first), profile_key(&moved));

        // Without a serial, the MAC identifies it; without either, the address does.
        let mut by_mac = DeviceIdentity::default();
        by_mac.mac_address = Some("3C:D9:2B:00:00:01".to_string());
        assert_eq!(profile_key(&by_mac), "mac:3c:d9:2b:00:00:01");
        let mut by_ip = DeviceIdentity::default();
        by_ip.ip_address = Some("192.168.1.31".to_string());
        assert_eq!(profile_key(&by_ip), "ip:192.168.1.31");

        // A device that states nothing gets no key, so no profile is stored under a guess.
        assert_eq!(profile_key(&DeviceIdentity::default()), "");
    }

    /// Row 4.1: on discovery the engine collects every fact the sources hold, and a source
    /// that said nothing contributes nothing.
    #[test]
    fn row_4_1_discovery_collects_every_fact_the_sources_hold() {
        let mut discovered = DiscoveredDevice::new("192.168.1.31".to_string());
        discovered.hostname = Some("hp4000.local".to_string());
        discovered.mac_address = Some("3c:d9:2b:00:00:01".to_string());
        discovered.serial_number = Some("CN12AB3CDE".to_string());
        discovered.vendor = "HP".to_string();
        discovered.model = "HP LaserJet 4000".to_string();
        discovered.detected_protocols = vec!["IPP".to_string(), "SNMP".to_string()];
        discovered.open_ports = vec![631, 9100];
        discovered.last_seen = 1_764_000_000;

        let mut caps = PrinterCapabilities::default();
        caps.color_modes = vec![ColorMode::Monochrome];
        caps.finishing_options = vec![FinishingOption::Staple];

        let mut status = MergedCapabilityStatusResult::default();
        status.online_truth = "ONLINE".to_string();
        status.current_operation = "idle".to_string();
        status.error_truth = "NONE".to_string();
        status.consumables = vec![MergedConsumable {
            name: "Black Toner".to_string(),
            state: "OK".to_string(),
            level_percent: 42,
            source_protocol: "SNMP".to_string(),
        }];
        status.trays = vec![MergedTray {
            source: "Tray 1".to_string(),
            state: "READY".to_string(),
            level_percent: 80,
            source_protocol: "SNMP".to_string(),
            media_name: "iso_a4".to_string(),
            media_type: "stationery".to_string(),
        }];
        status.output_trays = vec![MergedOutputTray {
            name: "Top bin".to_string(),
            state: "READY".to_string(),
            free_percent: 90,
            source_protocol: "SNMP".to_string(),
        }];
        status.capabilities.color_modes = vec!["monochrome".to_string()];

        let intel = collect_printer_intelligence(
            &discovered,
            Some("MFG:HP;MDL:LaserJet 4000;SN:ABC123;DES:HP LaserJet 4000;CLS:PRINTER;"),
            Some("@PJL INFO CONFIG\r\nFWVER=20240115\r\n"),
            Some(&caps),
            Some(&status),
        );

        // Identity: what each source stated, the device id winning where it speaks.
        assert_eq!(intel.identity.manufacturer.as_deref(), Some("HP"));
        assert_eq!(intel.identity.model.as_deref(), Some("LaserJet 4000"));
        assert_eq!(intel.identity.serial_number.as_deref(), Some("ABC123"));
        assert_eq!(intel.identity.firmware_version.as_deref(), Some("20240115"));
        assert_eq!(intel.identity.mac_address.as_deref(), Some("3c:d9:2b:00:00:01"));
        assert_eq!(intel.identity.ip_address.as_deref(), Some("192.168.1.31"));
        assert_eq!(intel.identity.hostname.as_deref(), Some("hp4000.local"));
        assert_eq!(intel.identity.connection_type.as_deref(), Some("Network"));
        assert_eq!(intel.identity.color, Some(false));
        assert_eq!(intel.model_basis, ModelBasis::DeviceId);
        assert_eq!(
            intel.unknown_identity_fields,
            vec!["printer_technology", "multifunction"]
        );

        // Network: what the scan proved.
        assert_eq!(
            intel.network.supported_protocols,
            vec!["IPP".to_string(), "SNMP".to_string()]
        );
        assert_eq!(intel.network.open_ports, vec![631, 9100]);
        assert!(intel.network.last_seen.is_some());

        // Device: what the probes reported.
        assert_eq!(intel.device.printer_state.as_deref(), Some("ONLINE"));
        assert_eq!(intel.device.current_operation.as_deref(), Some("idle"));
        assert_eq!(intel.device.supplies.len(), 1);
        assert_eq!(intel.device.paper_trays.len(), 1);
        assert_eq!(intel.device.output_trays.len(), 1);
        assert_eq!(intel.device.accessories, vec!["Staple".to_string()]);
        assert!(intel
            .device
            .available_capabilities
            .contains(&"color:monochrome".to_string()));
        assert_eq!(intel.profile_key, "serial:abc123");
        assert!(intel.unknown_device_fields.is_empty());

        let wire = intel.to_wire_json();
        assert_eq!(wire["ok"], serde_json::json!(true));
        assert_eq!(wire["profileKey"], serde_json::json!("serial:abc123"));
        assert_eq!(wire["modelBasis"], serde_json::json!("deviceId"));
        assert_eq!(wire["deviceIdentity"]["model"], serde_json::json!("LaserJet 4000"));
        assert_eq!(wire["network"]["openPorts"], serde_json::json!([631, 9100]));
        assert_eq!(wire["device"]["printerState"], serde_json::json!("ONLINE"));

        // A record with nothing else on it: the address is all that is known, and every
        // other field is listed as unknown instead of invented.
        let bare = collect_printer_intelligence(
            &DiscoveredDevice::new("192.168.1.40".to_string()),
            None,
            None,
            None,
            None,
        );
        assert_eq!(bare.identity.ip_address.as_deref(), Some("192.168.1.40"));
        assert_eq!(bare.identity.manufacturer, None);
        assert_eq!(bare.identity.model, None);
        assert_eq!(bare.identity.mac_address, None);
        assert_eq!(bare.model_basis, ModelBasis::Unknown);
        assert!(bare.network.supported_protocols.is_empty());
        assert!(bare.network.open_ports.is_empty());
        assert_eq!(bare.device.printer_state, None);
        assert!(bare.device.supplies.is_empty());
        assert_eq!(bare.profile_key, "ip:192.168.1.40");
        assert!(bare.unknown_identity_fields.contains(&"manufacturer"));
        assert_eq!(bare.unknown_device_fields, DEVICE_INFO_FIELD_NAMES.to_vec());
    }

    /// Row 4.5: the printer's name is never what decides the model when the device id
    /// states a manufacturer and a model number. The name is used only when the device
    /// stated nothing finer, and the wire says which of the two happened.
    #[test]
    fn row_4_5_the_name_never_decides_the_model_when_the_device_id_states_one() {
        // The name says HP LaserJet; the device says Brother HL-L2350DW.
        let named = resolve_model("HP LaserJet 4000", &DeviceId::parse("MFG:Brother;MDL:HL-L2350DW;"));
        assert_eq!(named.basis, ModelBasis::DeviceId);
        assert_eq!(named.vendor.as_deref(), Some("Brother"));
        assert_eq!(named.model.as_deref(), Some("HL-L2350DW"));

        // A model number without a manufacturer is still finer data than the name.
        let model_only = resolve_model("Front Desk Printer", &DeviceId::parse("MDL:HL-L2350DW;"));
        assert_eq!(model_only.model.as_deref(), Some("HL-L2350DW"));

        // A device id that names no model (a serial only) leaves the name as the only
        // source, and the basis says so instead of pretending the id identified it.
        let serial_only = resolve_model("Brother HL-L2350DW", &DeviceId::parse("SN:ABC123;"));
        assert_eq!(serial_only.basis, ModelBasis::NameOnly);
        assert_eq!(serial_only.model.as_deref(), Some("Brother HL-L2350DW"));
        assert_eq!(serial_only.vendor.as_deref(), Some("Brother"));

        // The wire carries the same answer, so the app can show where the model came from.
        let json = identity_wire_json("HP LaserJet 4000", None);
        assert_eq!(json["modelBasis"], serde_json::json!("nameOnly"));
        let from_id = identity_wire_json("MFG:Brother;MDL:HL-L2350DW;", None);
        assert_eq!(from_id["modelBasis"], serde_json::json!("deviceId"));
        assert_eq!(
            from_id["deviceIdentity"]["model"],
            serde_json::json!("HL-L2350DW")
        );
    }

    /// Row 4.5: the device id beats the name, whatever the name says.
    #[test]
    fn row_4_5_device_id_beats_the_printer_name() {
        let id = DeviceId::parse("MFG:Brother;MDL:HL-L2350DW;");
        let r = resolve_model("Front Desk HP LaserJet", &id);
        assert_eq!(r.basis, ModelBasis::DeviceId);
        assert_eq!(r.vendor.as_deref(), Some("Brother"));
        assert_eq!(r.model.as_deref(), Some("HL-L2350DW"));
    }

    #[test]
    fn row_4_5_the_name_is_used_only_when_nothing_finer_exists() {
        let r = resolve_model("HP LaserJet 400", &DeviceId::default());
        assert_eq!(r.basis, ModelBasis::NameOnly);
        assert_eq!(r.model.as_deref(), Some("HP LaserJet 400"));
        assert_eq!(r.vendor.as_deref(), Some("HP"));
        let none = resolve_model("  ", &DeviceId::default());
        assert_eq!(none.basis, ModelBasis::Unknown);
        assert_eq!(none.model, None);
        assert_eq!(none.vendor, None);
    }

    /// Only a manufacturer in the id (no model): the name still supplies the model and the
    /// id supplies the vendor; the basis says it is the name.
    #[test]
    fn row_4_5_a_partial_device_id_keeps_what_it_has() {
        let r = resolve_model("LaserJet 400", &DeviceId::parse("MFG:HP;"));
        assert_eq!(r.basis, ModelBasis::NameOnly);
        assert_eq!(r.vendor.as_deref(), Some("HP"));
        assert_eq!(r.model.as_deref(), Some("LaserJet 400"));
    }

    #[test]
    fn device_id_parsing_accepts_long_keys_and_skips_junk() {
        let id = DeviceId::parse("MANUFACTURER:Epson;MODEL:L3250;COMMAND SET:ESCPL2;junk;SERIALNUMBER: ;");
        assert_eq!(id.manufacturer.as_deref(), Some("Epson"));
        assert_eq!(id.model.as_deref(), Some("L3250"));
        assert_eq!(id.command_set.as_deref(), Some("ESCPL2"));
        assert_eq!(id.serial_number, None);
    }

    /// Spec 4.2 firmware: the PJL config is the one source, and only when the printer
    /// printed a version there. Without it the field stays unknown, never guessed.
    #[test]
    fn row_4_2_firmware_comes_from_the_pjl_config_the_device_printed() {
        let with = DeviceIdentity::from_sources(
            &device("hp-office", "", "192.168.1.20", "hp4000.local", "mdns"),
            None,
            None,
            Some("@PJL INFO CONFIG\r\nFWVER=20240115\r\nCOLOR=ON\r\n"),
        );
        assert_eq!(with.firmware_version.as_deref(), Some("20240115"));
        assert!(!with.unknown_fields().contains(&"firmware_version"));

        let without = DeviceIdentity::from_sources(
            &device("hp-office", "", "192.168.1.20", "hp4000.local", "mdns"),
            None,
            None,
            Some("COLOR=ON\r\n"),
        );
        assert_eq!(without.firmware_version, None);
        assert!(without.unknown_fields().contains(&"firmware_version"));
    }

    /// The identity JSON keeps every field the app already reads and adds the thirteen
    /// spec-4.2 fields, the unknown list and the model basis. Nothing existing is renamed.
    #[test]
    fn row_4_2_identity_wire_json_is_additive_and_names_its_unknowns() {
        let id = "MFG:HP;MDL:LaserJet 4000;SN:ABC123;DES:HP LaserJet 4000;CLS:PRINTER;";
        let json = identity_wire_json(id, Some("FWVER=20240115"));
        for existing in [
            "normalizedIdentity",
            "vendor",
            "modelFamily",
            "deviceClass",
            "confidenceScore",
            "isLegacy",
            "isVirtual",
            "aliasHits",
            "reasons",
        ] {
            assert!(json.get(existing).is_some(), "{existing} disappeared from the identity JSON");
        }
        let identity = json.get("deviceIdentity").expect("deviceIdentity block");
        assert_eq!(identity["manufacturer"], serde_json::json!("HP"));
        assert_eq!(identity["model"], serde_json::json!("LaserJet 4000"));
        assert_eq!(identity["serialNumber"], serde_json::json!("ABC123"));
        assert_eq!(identity["firmwareVersion"], serde_json::json!("20240115"));
        assert_eq!(identity["deviceDescription"], serde_json::json!("HP LaserJet 4000"));
        assert_eq!(identity["deviceType"], serde_json::json!("PRINTER"));
        assert_eq!(identity["printerTechnology"], serde_json::Value::Null);
        assert_eq!(identity["macAddress"], serde_json::Value::Null);
        assert_eq!(identity["multifunction"], serde_json::Value::Null);
        assert_eq!(json["modelBasis"], serde_json::json!("deviceId"));
        let unknown: Vec<String> = json["unknownIdentityFields"]
            .as_array()
            .expect("unknown list")
            .iter()
            .map(|v| v.as_str().unwrap_or_default().to_string())
            .collect();
        assert_eq!(
            unknown,
            vec![
                "printer_technology".to_string(),
                "color".to_string(),
                "multifunction".to_string(),
                "mac_address".to_string(),
                "ip_address".to_string(),
                "hostname".to_string(),
                "connection_type".to_string(),
            ]
        );
    }

    /// A bare printer name is used for the model only because nothing finer exists, and
    /// the JSON says so through modelBasis (spec 4.5).
    #[test]
    fn row_4_5_identity_json_says_when_the_name_was_all_there_was() {
        let json = identity_wire_json("Brother HL-L2350DW", None);
        assert_eq!(json["modelBasis"], serde_json::json!("nameOnly"));
        assert_eq!(json["deviceIdentity"]["model"], serde_json::json!("Brother HL-L2350DW"));
        assert_eq!(json["deviceIdentity"]["serialNumber"], serde_json::Value::Null);
        assert_eq!(json["deviceIdentity"]["firmwareVersion"], serde_json::Value::Null);
    }

    /// Spec 4.3 on the wire: all six fields are always present, filled only from what
    /// discovery observed. An absent fact is empty or null, never a zero.
    #[test]
    fn row_4_3_network_wire_json_carries_six_fields_and_invents_none() {
        let empty = network_wire_json(&serde_json::json!({}));
        assert_eq!(empty["supportedProtocols"], serde_json::json!([]));
        assert_eq!(empty["openPorts"], serde_json::json!([]));
        assert_eq!(empty["responseTimeMs"], serde_json::Value::Null);
        assert_eq!(empty["lastSeen"], serde_json::Value::Null);
        assert_eq!(empty["lastSuccessfulCommunication"], serde_json::Value::Null);
        assert_eq!(empty["signalDbm"], serde_json::Value::Null);

        let seen_ms = 1_764_000_000_000i64;
        let filled = network_wire_json(&serde_json::json!({
            "supportedProtocols": ["IPP", "SNMP", "IPP"],
            "openPorts": [631, 9100, 631],
            "responseTimeMs": 42,
            "lastSeenMs": seen_ms,
            "lastSuccessfulCommunicationMs": seen_ms,
            "signalDbm": -58,
        }));
        assert_eq!(filled["supportedProtocols"], serde_json::json!(["IPP", "SNMP"]));
        assert_eq!(filled["openPorts"], serde_json::json!([631, 9100]));
        assert_eq!(filled["responseTimeMs"], serde_json::json!(42));
        assert!(filled["lastSeen"].as_str().expect("rfc3339").contains('T'));
        assert_eq!(filled["lastSeen"], filled["lastSuccessfulCommunication"]);
        assert_eq!(filled["signalDbm"], serde_json::json!(-58));

        // A successful communication with no measured response time keeps the time and
        // leaves the response time null rather than inventing a zero.
        let no_timing = network_wire_json(&serde_json::json!({
            "lastSuccessfulCommunicationMs": seen_ms,
        }));
        assert!(no_timing["lastSuccessfulCommunication"].is_string());
        assert_eq!(no_timing["responseTimeMs"], serde_json::Value::Null);
    }

    /// The optional PJL argument the JNI entry point takes: absent, empty and
    /// whitespace-only all mean the same thing, and a stated version is the only
    /// difference. An existing one-argument caller keeps today's behaviour exactly.
    #[test]
    fn row_4_2_an_absent_or_blank_pjl_argument_changes_nothing() {
        let id = "MFG:HP;MDL:LaserJet 4000;SN:ABC123;";
        let absent = identity_wire_json_optional(id, None);
        let empty = identity_wire_json_optional(id, Some(""));
        let blank = identity_wire_json_optional(id, Some("   \r\n"));
        assert_eq!(absent, empty);
        assert_eq!(absent, blank);
        assert_eq!(absent["deviceIdentity"]["firmwareVersion"], serde_json::Value::Null);

        let stated =
            identity_wire_json_optional(id, Some("@PJL INFO CONFIG\r\nFWVER=20240115\r\n"));
        assert_eq!(stated["deviceIdentity"]["firmwareVersion"], serde_json::json!("20240115"));
        assert_ne!(absent, stated);
    }

    /// 46.2: the catalog is keyed by the device id the printer itself reported, so that exact string
    /// has to reach the app. It travels beside the thirteen identity fields, not inside them, and it
    /// is the string the printer sent, not a model name derived from it.
    #[test]
    fn row_46_2_the_reported_device_id_reaches_the_wire_verbatim() {
        let id = "MFG:HP;MDL:LaserJet 4000;SN:ABC123;";
        let json = identity_wire_json(id, None);
        assert_eq!(json["deviceIdentity"]["reportedDeviceId"], serde_json::json!(id));
        assert_eq!(json["deviceIdentity"]["model"], serde_json::json!("LaserJet 4000"));
    }

    /// 46.2: a printer that reported no device id says so with null, never with an empty string that
    /// a lookup could match, and the thirteen fields and their unknown list are untouched by the
    /// extra key.
    #[test]
    fn row_46_2_a_printer_with_no_device_id_reports_null_and_keeps_the_thirteen_fields() {
        let json = identity_wire_json("Office Printer", None);
        assert_eq!(json["deviceIdentity"]["reportedDeviceId"], serde_json::Value::Null);
        assert_eq!(IDENTITY_FIELD_NAMES.len(), 13);
        let unknown = json["unknownIdentityFields"]
            .as_array()
            .expect("unknown list")
            .iter()
            .filter_map(|value| value.as_str())
            .collect::<Vec<_>>();
        assert!(unknown.len() <= 13);
        assert!(!unknown.contains(&"reported_device_id"));
        assert!(!unknown.contains(&"reportedDeviceId"));
    }
}
