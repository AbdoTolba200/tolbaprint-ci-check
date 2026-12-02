//! # Capability Models
//!
//! This module defines the canonical data structures for representing printer
//! capabilities in a unified, protocol-agnostic way.

use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

use super::provenance::{AttributeClaim, CapabilityEvidence, CapabilitySource};

/// Represents a discovered printer device
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PrinterDevice {
    pub id: String,
    pub ip: String,
    pub hostname: String,
    pub model: String,
    pub vendor: String,
    pub capabilities: Option<PrinterCapabilities>,
    pub last_seen: DateTime<Utc>,
    pub discovery_method: String,
    pub confidence_score: f64,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MediaSize {
    pub name: String,    // e.g., "A4", "Letter", "Legal"
    pub width_mm: u32,   // width in millimeters
    pub height_mm: u32,  // height in millimeters
    pub is_custom: bool, // true if user-defined size
}

/// Represents a media type (paper type)
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum MediaType {
    Plain,
    Glossy,
    Matte,
    Photo,
    Cardstock,
    Transparency,
    Envelope,
    Labels,
    Custom(String),
}

/// Represents an input tray
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct InputTray {
    pub id: String,                 // unique identifier
    pub name: String,               // human-readable name
    pub capacity: Option<u32>,      // sheet capacity
    pub current_level: Option<u32>, // current sheets loaded
    pub supported_media_types: Vec<MediaType>,
    pub supported_media_sizes: Vec<MediaSize>,
}

/// Represents an output tray/bin
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct OutputTray {
    pub id: String,
    pub name: String,
    pub capacity: Option<u32>,
}

/// Represents color modes
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum ColorMode {
    Monochrome,
    Color,
}

/// Represents duplex (double-sided) printing modes
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum DuplexMode {
    None,   // simplex only
    Manual, // manual duplex
    Auto,   // automatic duplex
}

/// Represents print resolutions
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Resolution {
    pub horizontal_dpi: u32,
    pub vertical_dpi: u32,
    pub is_default: bool,
}

/// Represents print quality settings
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum PrintQuality {
    Draft,
    Normal,
    High,
    Photo,
    Custom(String),
}

/// Represents finishing options
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum FinishingOption {
    Staple,
    Punch,
    Fold,
    Trim,
    Booklet,
    SaddleStitch,
}

/// Represents maintenance kit status
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MaintenanceStatus {
    pub kit_type: String, // e.g., "Fuser", "Transfer Belt"
    pub pages_remaining: Option<u32>,
    pub status: MaintenanceCondition,
}

/// Maintenance condition
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum MaintenanceCondition {
    Ok,
    Low,
    ReplaceSoon,
    ReplaceNow,
}

/// Drum condition for laser printers
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum DrumCondition {
    Ok,
    Low,
    ReplaceSoon,
    ReplaceNow,
}

/// Network interface information
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct NetworkInterface {
    pub interface_type: String, // e.g., "Ethernet", "WiFi", "USB"
    pub mac_address: Option<String>,
    pub ip_address: Option<String>,
    pub speed_mbps: Option<u32>,
}

/// Supported protocols
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum Protocol {
    IPP,
    RAW,
    LPD,
    SNMP,
    PJL,
    HTTP,
    HTTPS,
    FTP,
    SMB,
    WSPrint,
    Custom(String),
}

/// What a device reported about PIN support for a print job. PWG 5100.11 makes
/// `job-password-supported` conditionally required, so a device that does not support
/// secure print omits it, and a device that supports the model can still have the
/// feature turned off. The three states are deliberately not an `Option<u32>`: zero is
/// not "no" and it is not "yes", it is a capability the device has and will not use.
///
/// This type carries what the printer said and nothing else. Whether a PIN field is
/// offered, and whether a given PIN is sent, is the print pipeline's decision
/// (SecurePrintGuard / securePrintRefusal); the extractor only reports the state.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", tag = "state", content = "limit")]
pub enum JobPasswordSupport {
    /// The device did not report the attribute. Unsupported: never offer a PIN.
    #[default]
    NotReported,
    /// The device reported 0: supported by the model, administratively disabled.
    /// Never offer a PIN.
    Disabled,
    /// The device reported a limit of N > 0 octets.
    UpTo(u32),
}

impl JobPasswordSupport {
    /// The only question a screen should ask before showing a PIN field.
    pub fn may_offer_pin(self) -> bool {
        matches!(self, JobPasswordSupport::UpTo(limit) if limit > 0)
    }

    /// The device's limit, when it reported one. `None` for absent and for disabled,
    /// because neither is a limit and neither may be read as "a PIN of zero length".
    pub fn max_pin_length(self) -> Option<u32> {
        match self {
            JobPasswordSupport::UpTo(limit) if limit > 0 => Some(limit),
            _ => None,
        }
    }

    /// Conservative merge. An unreported value yields to anything the device did report,
    /// and two reported values resolve to the more restrictive one, because the cost of
    /// being wrong here is a PIN the printer ignores and a document on the tray.
    pub fn merge(self, other: JobPasswordSupport) -> JobPasswordSupport {
        match (self, other) {
            (JobPasswordSupport::NotReported, reported) => reported,
            (reported, JobPasswordSupport::NotReported) => reported,
            (JobPasswordSupport::Disabled, _) | (_, JobPasswordSupport::Disabled) => {
                JobPasswordSupport::Disabled
            }
            (JobPasswordSupport::UpTo(a), JobPasswordSupport::UpTo(b)) => {
                JobPasswordSupport::UpTo(a.min(b))
            }
        }
    }
}

/// Main printer capabilities structure
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PrinterCapabilities {
    // Media Support
    pub supported_media_sizes: Vec<MediaSize>,
    pub supported_media_types: Vec<MediaType>,
    pub input_trays: Vec<InputTray>,
    pub output_trays: Vec<OutputTray>,

    // Print Features
    pub color_modes: Vec<ColorMode>,
    pub duplex_modes: Vec<DuplexMode>,
    pub resolutions: Vec<Resolution>,
    pub print_qualities: Vec<PrintQuality>,

    // Finishing Options
    pub finishing_options: Vec<FinishingOption>,
    pub stapling_supported: bool,
    pub punching_supported: bool,

    // Status & Supplies
    pub toner_levels: HashMap<String, u8>, // color name -> percentage (0-100)
    pub drum_status: HashMap<String, DrumCondition>,
    pub maintenance_kit: Option<MaintenanceStatus>,

    // Network & Protocol Support
    pub supported_protocols: Vec<Protocol>,
    pub network_interfaces: Vec<NetworkInterface>,

    // Metadata
    pub last_updated: chrono::DateTime<chrono::Utc>,
    pub confidence: f32,               // 0.0 to 1.0
    pub source_protocols: Vec<String>, // which protocols provided this data

    /// Spec 43 secure print: what the device said about `job-password-supported`.
    /// Absent from older snapshots, so it defaults to "the device did not report it",
    /// which is treated as unsupported rather than as permission.
    #[serde(default)]
    pub job_password_support: JobPasswordSupport,

    /// PWG 5100.11 job-hold-until-supported: the keywords this device accepts for
    /// deferring a job, in the order it sent them. Empty means it reported none, which
    /// is not the same as reporting that holding is unsupported.
    #[serde(default)]
    pub job_hold_until_supported: Vec<String>,

    /// Per-attribute value, source, confidence and observation time (spec §6.36).
    /// Absent from older snapshots, so it defaults to "nothing known".
    #[serde(default)]
    pub attribute_evidence: CapabilityEvidence,
}

impl Default for PrinterCapabilities {
    fn default() -> Self {
        Self {
            supported_media_sizes: vec![
                MediaSize {
                    name: "A4".to_string(),
                    width_mm: 210,
                    height_mm: 297,
                    is_custom: false,
                },
                MediaSize {
                    name: "Letter".to_string(),
                    width_mm: 216,
                    height_mm: 279,
                    is_custom: false,
                },
            ],
            supported_media_types: vec![MediaType::Plain],
            input_trays: vec![],
            output_trays: vec![],
            color_modes: vec![ColorMode::Monochrome],
            duplex_modes: vec![DuplexMode::None],
            resolutions: vec![Resolution {
                horizontal_dpi: 300,
                vertical_dpi: 300,
                is_default: true,
            }],
            print_qualities: vec![PrintQuality::Normal],
            finishing_options: vec![],
            stapling_supported: false,
            punching_supported: false,
            toner_levels: HashMap::new(),
            drum_status: HashMap::new(),
            maintenance_kit: None,
            supported_protocols: vec![Protocol::RAW],
            network_interfaces: vec![],
            last_updated: chrono::Utc::now(),
            confidence: 0.0,
            source_protocols: vec![],
            attribute_evidence: CapabilityEvidence::new(),
            job_password_support: JobPasswordSupport::NotReported,
            job_hold_until_supported: Vec::new(),
        }
    }
}

impl PrinterCapabilities {
    /// Create a new capabilities instance
    pub fn new() -> Self {
        Self::default()
    }

    /// Merge another capabilities instance into this one.
    ///
    /// Provenance is merged first, per attribute, with the policy in
    /// [super::provenance]: stronger source, then higher confidence, then newer
    /// observation. A source with a lower overall confidence still contributes the
    /// attributes the stronger source never reported — dropping it wholesale is what
    /// used to leave whole capability groups unknown.
    pub fn merge(&mut self, other: PrinterCapabilities) {
        self.attribute_evidence.merge(&other.attribute_evidence);
        self.job_password_support = self.job_password_support.merge(other.job_password_support);
        for hold in other.job_hold_until_supported {
            if !self.job_hold_until_supported.contains(&hold) {
                self.job_hold_until_supported.push(hold);
            }
        }

        // Merge media sizes (union)
        for size in other.supported_media_sizes {
            if !self.supported_media_sizes.contains(&size) {
                self.supported_media_sizes.push(size);
            }
        }

        // Merge media types (union)
        for media_type in other.supported_media_types {
            if !self.supported_media_types.contains(&media_type) {
                self.supported_media_types.push(media_type);
            }
        }

        // Merge input trays (prefer higher capacity info)
        for other_tray in other.input_trays {
            if let Some(existing_tray) = self.input_trays.iter_mut().find(|t| t.id == other_tray.id)
            {
                // Update with better information
                if other_tray.capacity.is_some() {
                    existing_tray.capacity = other_tray.capacity;
                }
                if other_tray.current_level.is_some() {
                    existing_tray.current_level = other_tray.current_level;
                }
                // Merge supported media
                for media_type in other_tray.supported_media_types {
                    if !existing_tray.supported_media_types.contains(&media_type) {
                        existing_tray.supported_media_types.push(media_type);
                    }
                }
                for media_size in other_tray.supported_media_sizes {
                    if !existing_tray.supported_media_sizes.contains(&media_size) {
                        existing_tray.supported_media_sizes.push(media_size);
                    }
                }
            } else {
                self.input_trays.push(other_tray);
            }
        }

        // Merge output trays
        for other_tray in other.output_trays {
            if !self.output_trays.iter().any(|t| t.id == other_tray.id) {
                self.output_trays.push(other_tray);
            }
        }

        // Merge color modes (union)
        for mode in other.color_modes {
            if !self.color_modes.contains(&mode) {
                self.color_modes.push(mode);
            }
        }

        // Merge duplex modes (union, prefer Auto over Manual)
        for mode in other.duplex_modes {
            if !self.duplex_modes.contains(&mode) {
                self.duplex_modes.push(mode);
            }
        }

        // Merge resolutions (union)
        for res in other.resolutions {
            if !self.resolutions.contains(&res) {
                self.resolutions.push(res);
            }
        }

        // Merge print qualities (union)
        for quality in other.print_qualities {
            if !self.print_qualities.contains(&quality) {
                self.print_qualities.push(quality);
            }
        }

        // Merge finishing options (union)
        for option in other.finishing_options {
            if !self.finishing_options.contains(&option) {
                self.finishing_options.push(option);
            }
        }

        // Update boolean flags
        self.stapling_supported |= other.stapling_supported;
        self.punching_supported |= other.punching_supported;

        // Merge toner levels (prefer more recent/higher values)
        for (color, level) in other.toner_levels {
            self.toner_levels.insert(color, level);
        }

        // Merge drum status
        for (drum, status) in other.drum_status {
            self.drum_status.insert(drum, status);
        }

        // Update maintenance kit if better info
        if let Some(other_kit) = other.maintenance_kit {
            if let Some(ref mut self_kit) = self.maintenance_kit {
                if other_kit.pages_remaining.unwrap_or(0) < self_kit.pages_remaining.unwrap_or(0) {
                    *self_kit = other_kit;
                }
            } else {
                self.maintenance_kit = Some(other_kit);
            }
        }

        // Merge protocols (union)
        for protocol in other.supported_protocols {
            if !self.supported_protocols.contains(&protocol) {
                self.supported_protocols.push(protocol);
            }
        }

        // Merge network interfaces
        for interface in other.network_interfaces {
            if !self
                .network_interfaces
                .iter()
                .any(|i| i.interface_type == interface.interface_type)
            {
                self.network_interfaces.push(interface);
            }
        }

        // Update metadata
        self.last_updated = other.last_updated;
        self.confidence = (self.confidence + other.confidence) / 2.0;

        // Merge source protocols
        for protocol in other.source_protocols {
            if !self.source_protocols.contains(&protocol) {
                self.source_protocols.push(protocol);
            }
        }
    }

    /// Record one attribute claim: its value, the source that produced it, the
    /// confidence in that one attribute, and now as the observation time.
    pub fn record_attribute(
        &mut self,
        attribute: &str,
        value: serde_json::Value,
        source: CapabilitySource,
        confidence: f32,
    ) {
        self.attribute_evidence
            .record(AttributeClaim::new(attribute, value, source, confidence));
    }

    /// Record a list-valued attribute (sizes, trays, modes) in one call.
    pub fn record_attribute_list(
        &mut self,
        attribute: &str,
        values: &[String],
        source: CapabilitySource,
        confidence: f32,
    ) {
        self.record_attribute(attribute, serde_json::json!(values), source, confidence);
    }

    /// The claim behind one attribute, or None when no source ever reported it.
    pub fn attribute_claim(&self, attribute: &str) -> Option<&AttributeClaim> {
        self.attribute_evidence.get(attribute)
    }

    /// Confidence for this attribute alone, not the printer's overall number.
    pub fn attribute_confidence(&self, attribute: &str) -> Option<f32> {
        self.attribute_evidence.confidence_of(attribute)
    }

    /// Which source currently owns this attribute.
    pub fn attribute_source(&self, attribute: &str) -> Option<CapabilitySource> {
        self.attribute_evidence.source_of(attribute)
    }

    /// How long ago this attribute was observed; None when it never was.
    pub fn attribute_age(&self, attribute: &str) -> Option<chrono::Duration> {
        self.attribute_evidence.age_of(attribute, Utc::now())
    }

    /// Attributes whose evidence is older than `max_age`, by name.
    pub fn stale_attributes(&self, max_age: chrono::Duration) -> Vec<String> {
        self.attribute_evidence.stale_attributes(Utc::now(), max_age)
    }

    /// Mean confidence over the attributes that were actually reported. Falls back to
    /// the stored overall number for snapshots that carry no provenance.
    pub fn aggregate_confidence(&self) -> f32 {
        if self.attribute_evidence.is_empty() {
            self.confidence
        } else {
            self.attribute_evidence.overall_confidence()
        }
    }

    /// Check if the capabilities are sufficient for basic printing
    pub fn is_basic_printing_supported(&self) -> bool {
        !self.supported_media_sizes.is_empty()
            && !self.supported_protocols.is_empty()
            && self.confidence >= 0.5
    }

    /// Check if color printing is supported
    pub fn is_color_supported(&self) -> bool {
        self.color_modes.contains(&ColorMode::Color)
    }

    /// Check if duplex printing is supported
    pub fn is_duplex_supported(&self) -> bool {
        self.duplex_modes.contains(&DuplexMode::Auto)
            || self.duplex_modes.contains(&DuplexMode::Manual)
    }

    /// Get the maximum resolution available
    pub fn max_resolution(&self) -> Option<&Resolution> {
        self.resolutions
            .iter()
            .max_by_key(|r| r.horizontal_dpi * r.vertical_dpi)
    }

    /// Get total input tray capacity
    pub fn total_input_capacity(&self) -> u32 {
        self.input_trays.iter().filter_map(|t| t.capacity).sum()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_default_capabilities() {
        let caps = PrinterCapabilities::default();
        assert!(!caps.supported_media_sizes.is_empty());
        assert!(!caps.is_basic_printing_supported());
        assert!(!caps.is_color_supported());
        assert!(!caps.is_duplex_supported());
    }

    #[test]
    fn test_capabilities_merge() {
        let mut caps1 = PrinterCapabilities::new();
        caps1.confidence = 0.5;
        caps1.color_modes = vec![ColorMode::Monochrome];

        let mut caps2 = PrinterCapabilities::new();
        caps2.confidence = 0.8;
        caps2.color_modes = vec![ColorMode::Color];
        caps2.duplex_modes = vec![DuplexMode::Auto];

        caps1.merge(caps2);

        assert_eq!(caps1.confidence, 0.65); // average
        assert!(caps1.is_color_supported());
        assert!(caps1.is_duplex_supported());
    }

    #[test]
    fn lower_confidence_source_still_contributes_attributes_it_alone_reported() {
        use crate::capabilities::provenance::{attribute, CapabilitySource};

        let mut ipp = PrinterCapabilities::new();
        ipp.confidence = 0.9;
        ipp.record_attribute(
            attribute::MEDIA_SIZES,
            serde_json::json!(["A4"]),
            CapabilitySource::Ipp,
            0.9,
        );

        // A weaker source that happens to know a media type IPP never mentioned.
        let mut snmp = PrinterCapabilities::new();
        snmp.confidence = 0.2;
        snmp.supported_media_types = vec![MediaType::Labels];
        snmp.record_attribute(
            attribute::MEDIA_TYPES,
            serde_json::json!(["Labels"]),
            CapabilitySource::Snmp,
            0.4,
        );

        ipp.merge(snmp);

        // The weaker source used to be dropped whole by the old confidence guard.
        assert!(ipp.supported_media_types.contains(&MediaType::Labels));
        assert_eq!(
            ipp.attribute_source(attribute::MEDIA_TYPES),
            Some(CapabilitySource::Snmp)
        );
        // And each attribute keeps its own confidence instead of one shared number.
        assert_eq!(ipp.attribute_confidence(attribute::MEDIA_SIZES), Some(0.9));
        assert_eq!(ipp.attribute_confidence(attribute::MEDIA_TYPES), Some(0.4));
        assert!((ipp.aggregate_confidence() - 0.65).abs() < 0.001);
    }

    #[test]
    fn attribute_age_is_reported_per_attribute_and_never_invented() {
        use crate::capabilities::provenance::{attribute, AttributeClaim, CapabilitySource};

        let mut caps = PrinterCapabilities::new();
        caps.attribute_evidence.record(
            AttributeClaim::new(
                attribute::INPUT_TRAYS,
                serde_json::json!(["Tray 1"]),
                CapabilitySource::Ppd,
                0.9,
            )
            .with_observed_at(chrono::Utc::now() - chrono::Duration::hours(30)),
        );

        let age = caps.attribute_age(attribute::INPUT_TRAYS).expect("age");
        assert!(age.num_hours() >= 29);
        assert_eq!(caps.stale_attributes(chrono::Duration::hours(1)), vec![attribute::INPUT_TRAYS.to_string()]);
        // Never reported means no age, not age zero.
        assert!(caps.attribute_age(attribute::PUNCHING).is_none());
    }

    #[test]
    fn test_media_size_equality() {
        let size1 = MediaSize {
            name: "A4".to_string(),
            width_mm: 210,
            height_mm: 297,
            is_custom: false,
        };
        let size2 = MediaSize {
            name: "A4".to_string(),
            width_mm: 210,
            height_mm: 297,
            is_custom: false,
        };
        assert_eq!(size1, size2);
    }
}
