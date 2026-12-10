//! # Capability Models
//!
//! This module defines the canonical data structures for representing printer
//! capabilities in a unified, protocol-agnostic way.

use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

use super::provenance::{
    attribute, AttributeClaim, CapabilityEvidence, CapabilitySource, ClaimState,
};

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
    /// stationery-heavyweight: heavyweight paper, which is not cardstock.
    Thick,
    /// stationery-lightweight.
    Thin,
    Custom(String),
}

impl MediaType {
    /// The word this media type has in the JSON that crosses the bridge
    /// (`supportedMediaTypes`). Pinned by tests: changing a word is a contract change.
    pub fn bridge_label(&self) -> &str {
        match self {
            MediaType::Plain => "Plain",
            MediaType::Glossy => "Glossy",
            MediaType::Matte => "Matte",
            MediaType::Photo => "Photo",
            MediaType::Cardstock => "Cardstock",
            MediaType::Transparency => "Transparency",
            MediaType::Envelope => "Envelope",
            MediaType::Labels => "Labels",
            MediaType::Thick => "Thick",
            MediaType::Thin => "Thin",
            MediaType::Custom(s) => s,
        }
    }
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
    /// §6.13: what kind of feed this is, decided from the device's own keyword - "tray-1" to
    /// "tray-N", "manual", "multipurpose", "envelope", "roll", "output", or "unknown" when the
    /// device's word is one this app does not recognise. The device's word itself stays in
    /// `name`; this is the app's reading of it, so the card can group trays without inventing
    /// a second name for one.
    #[serde(default)]
    pub kind: String,
    /// §6.13: the attribute this tray was read from, so the card can name its source.
    #[serde(default)]
    pub source: String,
    /// §6.13: "available" only when the device reported paper, "empty" only when the device
    /// said the tray is empty, "unknown" when it said nothing. A tray that did not answer is
    /// never shown as empty.
    #[serde(default)]
    pub paper_state: String,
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
    /// bind-* (7, 50-53): the device can bind, which is not stapling or punching.
    Bind,
    /// edge-stitch-* (9, 24-27): stitching along an edge, not corner stapling.
    EdgeStitch,
}

/// 6.27: the RFC 8011 5.2.6 `finishings` enum an option is SENT as.
///
/// The read side folds each option's whole enum range into one name
/// ([`finishing_option_from_enum`]); the write side has to choose one member of that range, and
/// it chooses the base enum of the range so the two directions agree: 4 staple, 5 punch, 7 bind,
/// 8 saddle-stitch, 9 edge-stitch, 10 fold, 11 trim, 13 booklet-maker. The round trip is tested
/// in this file, so a change to either direction fails here rather than at a printer.
pub fn finishing_wire_enum(option: &FinishingOption) -> i32 {
    match option {
        FinishingOption::Staple => 4,
        FinishingOption::Punch => 5,
        FinishingOption::Bind => 7,
        FinishingOption::SaddleStitch => 8,
        FinishingOption::EdgeStitch => 9,
        FinishingOption::Fold => 10,
        FinishingOption::Trim => 11,
        FinishingOption::Booklet => 13,
    }
}

/// The option an RFC 8011 5.2.6 `finishings` enum names, or `None` for 3 ("none") and for every
/// enum this app does not model. One table, read by the capability extractor and by the job
/// request that sends a finishing, so the two cannot drift into disagreeing.
pub fn finishing_option_from_enum(value: i32) -> Option<FinishingOption> {
    match value {
        // Ranges are the IANA IPP registry's finishings enums (PWG 5100.1).
        4 | 20..=23 | 28..=35 => Some(FinishingOption::Staple),
        7 | 50..=53 => Some(FinishingOption::Bind),
        9 | 24..=27 => Some(FinishingOption::EdgeStitch),
        5 | 70..=89 => Some(FinishingOption::Punch),
        10 | 90..=101 => Some(FinishingOption::Fold),
        11 | 60..=63 => Some(FinishingOption::Trim),
        8 => Some(FinishingOption::SaddleStitch),
        13 => Some(FinishingOption::Booklet),
        // 3 is "none", and everything else is an enum this app does not model: neither is an
        // option, and neither is guessed at.
        _ => None,
    }
}

/// The app's own name for a finishing option: lowercase, one spelling shared by the capability
/// payload, the decision layer and the plan.
///
/// The read side and the write side already share one table ([`finishing_option_from_enum`] and
/// [`finishing_wire_enum`]); this is the third face of that table, so a name written into
/// `capabilitiesJson` and a name carried on a job requirement cannot drift apart.
pub fn finishing_option_name(option: &FinishingOption) -> &'static str {
    match option {
        FinishingOption::Staple => "staple",
        FinishingOption::Punch => "punch",
        FinishingOption::Bind => "bind",
        FinishingOption::SaddleStitch => "saddle-stitch",
        FinishingOption::EdgeStitch => "edge-stitch",
        FinishingOption::Fold => "fold",
        FinishingOption::Trim => "trim",
        FinishingOption::Booklet => "booklet",
    }
}

#[cfg(test)]
mod finishing_table_tests {
    use super::{finishing_option_from_enum, finishing_option_name, finishing_wire_enum, FinishingOption};

    const ALL: [FinishingOption; 8] = [
        FinishingOption::Staple,
        FinishingOption::Punch,
        FinishingOption::Bind,
        FinishingOption::SaddleStitch,
        FinishingOption::EdgeStitch,
        FinishingOption::Fold,
        FinishingOption::Trim,
        FinishingOption::Booklet,
    ];

    /// What it would catch: a write-side enum that the read side maps back to a DIFFERENT
    /// option - a job that asks the printer to staple and is recorded as asking for a fold.
    #[test]
    fn every_finishing_sent_is_the_one_the_capability_reader_reads_back() {
        for option in ALL.iter() {
            let wire = finishing_wire_enum(option);
            assert_eq!(
                finishing_option_from_enum(wire),
                Some(option.clone()),
                "finishings enum {} does not read back as {:?}",
                wire,
                option
            );
        }
    }

    /// What it would catch: "none" or an unmodelled enum being turned into a finishing, which
    /// would make the engine claim an operation the device never offered.
    #[test]
    fn none_and_unmodelled_enums_are_not_finishings() {
        assert_eq!(finishing_option_from_enum(3), None, "3 is finishings 'none'");
        assert_eq!(finishing_option_from_enum(6), None, "6 (cover) is not modelled here");
        assert_eq!(finishing_option_from_enum(0), None);
        assert_eq!(finishing_option_from_enum(-1), None);
        assert_eq!(finishing_option_from_enum(999), None);
    }

    /// What it would catch: two options sharing one name, or a name carrying capitals, so the
    /// capability payload and a job requirement compare unequal for the same operation.
    #[test]
    fn every_finishing_name_is_lowercase_and_unique() {
        let mut seen: Vec<&'static str> = Vec::new();
        for option in ALL.iter() {
            let name = finishing_option_name(option);
            assert_eq!(name, name.to_lowercase(), "{name} is not lowercase");
            assert!(!seen.contains(&name), "{name} names two options");
            seen.push(name);
        }
        assert_eq!(seen.len(), ALL.len());
    }
}

/// How the device places a document on the media (PWG 5100.13 print-scaling).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum PrintScaling {
    /// "auto": the device decides between fit and fill.
    Auto,
    /// "auto-fit": fit, unless the document is already the media size.
    AutoFit,
    /// "fill": scale to cover the media, cropping if needed.
    Fill,
    /// "fit": scale to fit inside the media.
    Fit,
    /// "none": place the document at its own size.
    NoScaling,
    /// A `print-scaling-supported` keyword the engine does not map (6.20). This is the DEVICE's
    /// own word, kept so nothing the device reported is lost; it is not, and must never be read
    /// as, a scale percentage entered by the user. A user's percentage has no IPP attribute at
    /// all - see [`custom_percent_scaling`].
    Custom(String),
}

/// 6.24: why a user's own scale percentage cannot travel to the printer.
pub const CUSTOM_PERCENT_UNSUPPORTED_REASON: &str =
    "custom scaling is a percentage of the page, and print-scaling carries only the device's own keywords (auto, auto-fit, fill, fit, none), so a custom scale cannot be sent to the printer. Choose fit, fill or actual size.";

/// 6.24, shape (b): resolve the user's own scale percentage instead of dressing it as a device
/// keyword.
///
/// `print-scaling-supported` holds keywords only, so no attribute carries "80%". Sending `fit`
/// to someone who asked for 80% would print something they did not ask for, and applying the
/// percentage ourselves is a document-geometry transform this engine does not do. Exactly one
/// percentage does map honestly: 100% is the document at its own size, which is the device's
/// `none`. Every other value is refused with a reason the caller can show as it is.
pub fn custom_percent_scaling(percent: u16) -> Result<PrintScaling, String> {
    if percent == 100 {
        Ok(PrintScaling::NoScaling)
    } else {
        Err(CUSTOM_PERCENT_UNSUPPORTED_REASON.to_string())
    }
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

/// Smallest margin the device accepts on each edge, in hundredths of a millimetre
/// (media-{top,bottom,left,right}-margin-supported, PWG 5100.7). `None` is an edge the
/// device did not state; it is not a margin of zero.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct MediaMargins {
    pub top: Option<i64>,
    pub bottom: Option<i64>,
    pub left: Option<i64>,
    pub right: Option<i64>,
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

    /// copies-supported (rangeOfInteger): the copy counts the device will accept.
    /// `None` means it did not say, which is not the same as one copy.
    #[serde(default)]
    pub copies_min: Option<u32>,
    #[serde(default)]
    pub copies_max: Option<u32>,
    /// copies-default: the count the device uses when the job does not ask.
    #[serde(default)]
    pub copies_default: Option<u32>,
    /// number-up-supported: the pages-per-sheet values the device accepts.
    #[serde(default)]
    pub pages_per_sheet_supported: Vec<u32>,
    /// multiple-document-handling-supported: `Some(true)` when the device can collate
    /// copies, `Some(false)` when it stated the attribute without that mode, `None` when
    /// it did not state it at all.
    #[serde(default)]
    pub collation_supported: Option<bool>,
    /// print-scaling-supported: the scaling modes the device accepts.
    #[serde(default)]
    pub print_scaling_supported: Vec<PrintScaling>,
    /// sides-supported two-sided-long-edge: `Some(true)` offered, `Some(false)` the device
    /// listed its sides without it, `None` it did not list sides at all.
    #[serde(default)]
    pub duplex_long_edge: Option<bool>,
    /// Same for two-sided-short-edge.
    #[serde(default)]
    pub duplex_short_edge: Option<bool>,
    /// Smallest margin per edge the device stated.
    #[serde(default)]
    pub margins_min: MediaMargins,
    /// `Some(true)` when every edge offers a zero margin, `Some(false)` when a stated
    /// edge has no zero margin, `None` when the device did not say enough to tell.
    #[serde(default)]
    pub borderless_supported: Option<bool>,
    /// §6.20: a scale the user typed in, in percent. Kept apart from
    /// [PrintScaling] on purpose: that enum is the set of keywords the device accepts, and
    /// `PrintScaling::Custom` is the device's own unrecognised word, not a user value. The app
    /// applies a user scale to the document it renders, so it can be set whether or not the
    /// device offers custom scaling. `None` means the user set none; 100 is actual size.
    #[serde(default)]
    pub user_scale_percent: Option<u16>,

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
    /// A printer we know nothing about. Every list is empty: nothing is reported, so
    /// nothing is claimed. Earlier versions started from A4 and Letter, Plain, mono,
    /// no duplex, 300 dpi and RAW, which a source that stayed silent then passed on
    /// (and which a merge kept in its union) as if the printer had reported them.
    fn default() -> Self {
        Self {
            supported_media_sizes: vec![],
            supported_media_types: vec![],
            input_trays: vec![],
            output_trays: vec![],
            color_modes: vec![],
            duplex_modes: vec![],
            resolutions: vec![],
            print_qualities: vec![],
            finishing_options: vec![],
            stapling_supported: false,
            punching_supported: false,
            toner_levels: HashMap::new(),
            drum_status: HashMap::new(),
            maintenance_kit: None,
            supported_protocols: vec![],
            network_interfaces: vec![],
            last_updated: chrono::Utc::now(),
            confidence: 0.0,
            source_protocols: vec![],
            attribute_evidence: CapabilityEvidence::new(),
            job_password_support: JobPasswordSupport::NotReported,
            job_hold_until_supported: Vec::new(),
            copies_min: None,
            copies_max: None,
            copies_default: None,
            pages_per_sheet_supported: vec![],
            collation_supported: None,
            duplex_long_edge: None,
            duplex_short_edge: None,
            print_scaling_supported: vec![],
            margins_min: MediaMargins::default(),
            borderless_supported: None,
            user_scale_percent: None,
        }
    }
}

/// §6.20: the bounds of a user-entered scale. The device does not define this attribute, so
/// the bound is the app's own and is stated rather than implied: below 1% a page is not
/// printable, and above 1000% the render is a blank page on every engine tested.
pub const USER_SCALE_MIN_PERCENT: u16 = 1;
pub const USER_SCALE_MAX_PERCENT: u16 = 1000;

impl PrinterCapabilities {
    /// Create a new capabilities instance
    pub fn new() -> Self {
        Self::default()
    }

    /// §6.20: sets the user's scale. Returns false and changes nothing when the value is out of
    /// the app's bounds, so a caller can refuse the input instead of silently clamping it.
    pub fn set_user_scale_percent(&mut self, percent: u16) -> bool {
        if !(USER_SCALE_MIN_PERCENT..=USER_SCALE_MAX_PERCENT).contains(&percent) {
            return false;
        }
        self.user_scale_percent = Some(percent);
        true
    }

    /// §6.20: back to "the user set no scale" - the device's own scaling keywords apply.
    pub fn clear_user_scale(&mut self) {
        self.user_scale_percent = None;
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
        // The tighter copy range wins: a job outside it is one a source refused.
        if let Some(min) = other.copies_min {
            self.copies_min = Some(self.copies_min.map_or(min, |own| own.max(min)));
        }
        if let Some(max) = other.copies_max {
            self.copies_max = Some(self.copies_max.map_or(max, |own| own.min(max)));
        }
        if self.copies_default.is_none() {
            self.copies_default = other.copies_default;
        }
        for pages in other.pages_per_sheet_supported {
            if !self.pages_per_sheet_supported.contains(&pages) {
                self.pages_per_sheet_supported.push(pages);
            }
        }
        // §38.1 (contradictory data): a refusal outranks an ability. Silence still changes nothing -
        // a device that can collate can still collate when another source says nothing - but when two
        // sources state opposite values, the resolved value is false: a device that says it cannot do
        // something is describing a job it would reject, and offering a capability nothing confirmed
        // is the failure that reaches the user. The same rule that already applied to silence now
        // applies to contradiction.
        self.collation_supported = match (self.collation_supported, other.collation_supported) {
            (Some(false), _) | (_, Some(false)) => Some(false),
            (Some(true), _) | (_, Some(true)) => Some(true),
            (None, None) => None,
        };
        self.duplex_long_edge = match (self.duplex_long_edge, other.duplex_long_edge) {
            (Some(false), _) | (_, Some(false)) => Some(false),
            (Some(true), _) | (_, Some(true)) => Some(true),
            (None, None) => None,
        };
        self.duplex_short_edge = match (self.duplex_short_edge, other.duplex_short_edge) {
            (Some(false), _) | (_, Some(false)) => Some(false),
            (Some(true), _) | (_, Some(true)) => Some(true),
            (None, None) => None,
        };
        for scaling in other.print_scaling_supported {
            if !self.print_scaling_supported.contains(&scaling) {
                self.print_scaling_supported.push(scaling);
            }
        }
        // §6.20: a user scale is the user's value, so it is never replaced by another source's
        // silence; it only fills in when this side has none.
        if self.user_scale_percent.is_none() {
            self.user_scale_percent = other.user_scale_percent;
        }

        // An edge one source stated stays; silence never fills in a margin.
        self.margins_min = MediaMargins {
            top: self.margins_min.top.or(other.margins_min.top),
            bottom: self.margins_min.bottom.or(other.margins_min.bottom),
            left: self.margins_min.left.or(other.margins_min.left),
            right: self.margins_min.right.or(other.margins_min.right),
        };
        // Borderless is only shown as supported when no source ruled it out.
        self.borderless_supported = match (self.borderless_supported, other.borderless_supported) {
            (Some(false), _) | (_, Some(false)) => Some(false),
            (Some(true), _) | (_, Some(true)) => Some(true),
            (None, None) => None,
        };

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
        // §38.24: each flag follows the dated claim behind it, so the field and the evidence that
        // explains it cannot disagree. A source that states nothing contributes no claim, so it
        // cannot revive a stale true by OR-ing into it; with no claim anywhere the old union stands.
        let stapling_claim = self
            .attribute_claim(attribute::STAPLING)
            .map(|claim| claim.value == serde_json::Value::Bool(true));
        self.stapling_supported =
            stapling_claim.unwrap_or(self.stapling_supported | other.stapling_supported);
        let punching_claim = self
            .attribute_claim(attribute::PUNCHING)
            .map(|claim| claim.value == serde_json::Value::Bool(true));
        self.punching_supported =
            punching_claim.unwrap_or(self.punching_supported | other.punching_supported);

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
                // An unknown count is not zero: it never replaces a known one.
                let replace = match (other_kit.pages_remaining, self_kit.pages_remaining) {
                    (Some(_), None) => true,
                    (Some(theirs), Some(mine)) => theirs < mine,
                    (None, _) => false,
                };
                if replace {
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

    /// Spec 6.36: Supported / Unsupported / Unknown for one attribute. Unknown
    /// when nothing reported it, so the caller cannot show an unverified
    /// property as supported by accident.
    pub fn attribute_state(&self, attribute: &str) -> ClaimState {
        self.attribute_evidence.state_of(attribute)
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

    /// §38.24: the finishing flags follow the claim behind them through a merge. A newer reading
    /// that says "no staple" wins the claim, and the flag has to say the same thing.
    #[test]
    fn row_38_24_a_finishing_flag_follows_its_claim_through_a_merge() {
        use crate::capabilities::provenance::{attribute, CapabilitySource};

        let mut stale = PrinterCapabilities::new();
        stale.stapling_supported = true;
        stale.punching_supported = true;
        stale.record_attribute(
            attribute::STAPLING,
            serde_json::json!(true),
            CapabilitySource::Ppd,
            0.5,
        );
        stale.record_attribute(
            attribute::PUNCHING,
            serde_json::json!(true),
            CapabilitySource::Ppd,
            0.5,
        );

        // A later reading of the same file, more confident, that reports no stapler and no punch.
        let mut current = PrinterCapabilities::new();
        current.stapling_supported = false;
        current.punching_supported = false;
        current.record_attribute(
            attribute::STAPLING,
            serde_json::json!(false),
            CapabilitySource::Ppd,
            0.99,
        );
        current.record_attribute(
            attribute::PUNCHING,
            serde_json::json!(false),
            CapabilitySource::Ppd,
            0.99,
        );

        stale.merge(current);

        assert!(
            !stale.stapling_supported,
            "the flag follows its claim: the claim says no staple, the flag says {}",
            stale.stapling_supported
        );
        assert!(!stale.punching_supported, "the flag follows its punch claim");
        assert_eq!(
            stale
                .attribute_claim(attribute::STAPLING)
                .map(|claim| claim.value.clone()),
            Some(serde_json::json!(false))
        );

        // A source that states nothing leaves both the flag and its claim alone.
        let before = stale.attribute_claim(attribute::STAPLING).cloned();
        stale.merge(PrinterCapabilities::new());
        assert_eq!(stale.attribute_claim(attribute::STAPLING), before.as_ref());
        assert!(!stale.stapling_supported);
    }

    /// §38.1 (contradictory data): two sources state opposite values for a tri-state boolean, and
    /// the refusal wins. Silence still changes nothing, and agreement stays as it was.
    #[test]
    fn row_38_1_a_stated_cannot_survives_a_stated_can() {
        let mut own = PrinterCapabilities::default();
        own.collation_supported = Some(false);
        own.duplex_long_edge = Some(false);
        own.duplex_short_edge = Some(false);
        let mut other = PrinterCapabilities::default();
        other.collation_supported = Some(true);
        other.duplex_long_edge = Some(true);
        other.duplex_short_edge = Some(true);
        own.merge(other);
        assert_eq!(own.collation_supported, Some(false), "a stated cannot lost to a stated can");
        assert_eq!(own.duplex_long_edge, Some(false), "a stated cannot lost to a stated can");
        assert_eq!(own.duplex_short_edge, Some(false), "a stated cannot lost to a stated can");

        // Silence on either side still changes nothing.
        let mut kept = PrinterCapabilities::default();
        kept.collation_supported = Some(true);
        kept.merge(PrinterCapabilities::default());
        assert_eq!(kept.collation_supported, Some(true), "silence cleared a stated can");
        let mut kept_false = PrinterCapabilities::default();
        kept_false.duplex_long_edge = Some(false);
        kept_false.merge(PrinterCapabilities::default());
        assert_eq!(kept_false.duplex_long_edge, Some(false), "silence cleared a stated cannot");

        // Agreement is unchanged.
        let mut a = PrinterCapabilities::default();
        a.duplex_short_edge = Some(true);
        let mut b = PrinterCapabilities::default();
        b.duplex_short_edge = Some(true);
        a.merge(b);
        assert_eq!(a.duplex_short_edge, Some(true));
    }

    #[test]
    fn a_printer_we_know_nothing_about_claims_nothing() {
        // Spec 6.35/6.36: what a printer did not report is not shown as supported.
        let caps = PrinterCapabilities::default();
        assert!(caps.supported_media_sizes.is_empty(), "no invented paper sizes");
        assert!(caps.supported_media_types.is_empty(), "no invented media types");
        assert!(caps.color_modes.is_empty(), "no invented colour mode");
        assert!(caps.duplex_modes.is_empty(), "no invented duplex mode");
        assert!(caps.resolutions.is_empty(), "no invented resolution");
        assert!(caps.print_qualities.is_empty(), "no invented quality");
        assert!(caps.supported_protocols.is_empty(), "no invented protocol");
        assert!(!caps.is_basic_printing_supported());
        assert!(!caps.is_color_supported());
        assert!(!caps.is_duplex_supported());
    }

    #[test]
    fn merging_a_source_adds_only_what_that_source_reported() {
        let mut silent = PrinterCapabilities::new();
        let mut reported = PrinterCapabilities::new();
        reported.supported_media_sizes.push(MediaSize {
            name: "A3".to_string(),
            width_mm: 297,
            height_mm: 420,
            is_custom: false,
        });
        silent.merge(reported);
        let names: Vec<&str> = silent.supported_media_sizes.iter().map(|s| s.name.as_str()).collect();
        assert_eq!(names, vec!["A3"], "A4 and Letter must not appear from nowhere");
    }

    #[test]
    fn an_unknown_maintenance_count_never_replaces_a_known_one() {
        let kit = |n: Option<u32>| MaintenanceStatus {
            kit_type: "Fuser".to_string(),
            pages_remaining: n,
            status: MaintenanceCondition::Ok,
        };
        let merged = |mine: Option<u32>, theirs: Option<u32>| {
            let mut a = PrinterCapabilities::new();
            a.maintenance_kit = Some(kit(mine));
            let mut b = PrinterCapabilities::new();
            b.maintenance_kit = Some(kit(theirs));
            a.merge(b);
            a.maintenance_kit.unwrap().pages_remaining
        };
        assert_eq!(merged(Some(500), None), Some(500), "unknown must not erase a known count");
        assert_eq!(merged(None, Some(300)), Some(300), "a known count fills an unknown one");
        assert_eq!(merged(Some(500), Some(300)), Some(300), "lower known count wins");
        assert_eq!(merged(Some(300), Some(500)), Some(300));
        assert_eq!(merged(Some(0), None), Some(0), "zero is a count, not absence");
        assert_eq!(merged(None, None), None);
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

    #[test]
    fn borderless_is_not_claimed_when_any_source_ruled_it_out() {
        let mut a = PrinterCapabilities::default();
        a.borderless_supported = Some(true);
        let mut b = PrinterCapabilities::default();
        b.borderless_supported = Some(false);
        a.merge(b);
        assert_eq!(a.borderless_supported, Some(false));

        let mut c = PrinterCapabilities::default();
        c.borderless_supported = Some(true);
        c.merge(PrinterCapabilities::default());
        assert_eq!(c.borderless_supported, Some(true), "silence does not overrule a statement");
    }

    #[test]
    fn a_stated_margin_survives_a_silent_source() {
        let mut a = PrinterCapabilities::default();
        a.margins_min.top = Some(635);
        let mut b = PrinterCapabilities::default();
        b.margins_min.left = Some(300);
        a.merge(b);
        assert_eq!(a.margins_min.top, Some(635));
        assert_eq!(a.margins_min.left, Some(300));
        assert_eq!(a.margins_min.bottom, None);
    }

    /// The bridge words are written here by hand, not read back from bridge_label.
    #[test]
    fn media_type_bridge_labels_are_the_contract() {
        let table: Vec<(MediaType, &str)> = vec![
            (MediaType::Plain, "Plain"),
            (MediaType::Glossy, "Glossy"),
            (MediaType::Matte, "Matte"),
            (MediaType::Photo, "Photo"),
            (MediaType::Cardstock, "Cardstock"),
            (MediaType::Transparency, "Transparency"),
            (MediaType::Envelope, "Envelope"),
            (MediaType::Labels, "Labels"),
            (MediaType::Thick, "Thick"),
            (MediaType::Thin, "Thin"),
            (MediaType::Custom("tab-stock".to_string()), "tab-stock"),
        ];
        for (media_type, word) in table {
            assert_eq!(media_type.bridge_label(), word);
        }
    }

    /// Spec 6.36 on the model: per attribute the caller can read value, state,
    /// source, last-verified age and confidence, and an attribute nobody reported
    /// answers Unknown instead of Supported.
    #[test]
    fn row6_36_model_answers_state_source_verified_and_confidence_per_attribute() {
        use crate::capabilities::provenance::{attribute, CapabilitySource, ClaimState};

        let mut caps = PrinterCapabilities::new();
        caps.record_attribute_list(
            attribute::MEDIA_SIZES,
            &["A4".to_string()],
            CapabilitySource::Ipp,
            0.9,
        );
        caps.record_attribute(
            attribute::STAPLING,
            serde_json::json!(false),
            CapabilitySource::Ppd,
            0.7,
        );

        assert_eq!(caps.attribute_state(attribute::MEDIA_SIZES), ClaimState::Supported);
        assert_eq!(caps.attribute_state(attribute::STAPLING), ClaimState::Unsupported);
        assert_eq!(caps.attribute_state(attribute::FINISHING_OPTIONS), ClaimState::Unknown);
        assert_eq!(caps.attribute_source(attribute::MEDIA_SIZES), Some(CapabilitySource::Ipp));
        assert_eq!(caps.attribute_confidence(attribute::MEDIA_SIZES), Some(0.9));
        assert!(caps.attribute_age(attribute::MEDIA_SIZES).is_some());
        assert!(caps.attribute_claim(attribute::MEDIA_SIZES).is_some());
        assert!(caps.attribute_claim(attribute::FINISHING_OPTIONS).is_none());
    }
}

/// 6.24 shape (b): a user's percentage either maps to a keyword that means it, or is refused with
/// a reason. It is never dressed up as a device keyword.
#[cfg(test)]
mod row6_24_custom_scaling_tests {
    use super::*;

    #[test]
    fn row6_24_a_hundred_percent_is_actual_size() {
        assert_eq!(custom_percent_scaling(100), Ok(PrintScaling::NoScaling));
    }

    #[test]
    fn row6_24_every_other_percentage_is_refused_with_a_reason() {
        for percent in [0u16, 1, 50, 80, 99, 101, 200, 1000] {
            let refused = custom_percent_scaling(percent).expect_err("a percentage has no keyword");
            assert_eq!(refused, CUSTOM_PERCENT_UNSUPPORTED_REASON);
            assert!(refused.contains("print-scaling"), "{refused}");
        }
    }

    /// The row's complaint was that `Custom` stood for both the device's unknown word and a
    /// user-entered scale. Nothing a user can enter may reach that variant.
    #[test]
    fn row6_24_no_percentage_ever_becomes_a_device_keyword_string() {
        for percent in 0u16..=1000 {
            match custom_percent_scaling(percent) {
                Ok(PrintScaling::NoScaling) => assert_eq!(percent, 100),
                Ok(other) => panic!("{percent}% mapped to {other:?}"),
                Err(_) => {}
            }
        }
    }
}
