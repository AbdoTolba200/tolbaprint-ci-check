//! Spec 4.2, 4.3, 4.5: the identity and network facts of one printer, one field each,
//! and `None` for every field the device did not give. Nothing here is guessed:
//! an empty string from discovery is "not recorded", not a value.
//!
//! Written, not compiled, not run (area E, batch E1).

use crate::capabilities::models::{ColorMode, PrinterCapabilities, PrinterDevice};
use crate::identity::detect_vendor;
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

impl DeviceIdentity {
    /// Build from what discovery recorded. Firmware, technology, MAC and the
    /// multifunction flag have no source here, so they stay `None` until one reports them.
    pub fn from_sources(
        device: &PrinterDevice,
        device_id: Option<&str>,
        capabilities: Option<&PrinterCapabilities>,
    ) -> DeviceIdentity {
        let parsed = device_id.map(DeviceId::parse).unwrap_or_default();
        let resolved = resolve_model(&device.model, &parsed);
        let color = capabilities.and_then(|caps| {
            let has_color = caps.color_modes.contains(&ColorMode::Color);
            let has_mono = caps.color_modes.contains(&ColorMode::Monochrome);
            match (has_color, has_mono) {
                (true, _) => Some(true),
                (false, true) => Some(false),
                (false, false) => None,
            }
        });
        DeviceIdentity {
            manufacturer: resolved.vendor.or_else(|| non_empty(&device.vendor)),
            model: resolved.model,
            serial_number: parsed.serial_number,
            firmware_version: None,
            device_description: parsed.description,
            device_type: parsed.class,
            printer_technology: None,
            color,
            multifunction: None,
            mac_address: None,
            ip_address: non_empty(&device.ip),
            hostname: non_empty(&device.hostname),
            connection_type: non_empty(&device.discovery_method),
        }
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
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::TimeZone;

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
        let ident = DeviceIdentity::from_sources(&device("", "", " ", "", ""), None, None);
        assert_eq!(ident.ip_address, None);
        assert_eq!(ident.hostname, None);
        assert_eq!(ident.connection_type, None);
        assert_eq!(ident.model, None);
        assert_eq!(ident.color, None);
    }

    #[test]
    fn row_4_2_colour_is_monochrome_only_when_the_device_said_so() {
        let mut caps = PrinterCapabilities::default();
        assert_eq!(
            DeviceIdentity::from_sources(&device("x", "", "", "", ""), None, Some(&caps)).color,
            None
        );
        caps.color_modes = vec![ColorMode::Monochrome];
        assert_eq!(
            DeviceIdentity::from_sources(&device("x", "", "", "", ""), None, Some(&caps)).color,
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
}
