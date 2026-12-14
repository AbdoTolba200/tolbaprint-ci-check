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
    /// The attribute this bin was read from. Only [OUTPUT_BIN_SOURCE] values may be sent as the
    /// `output-bin` job attribute; a PPD's OutputBin key and a status source's tray label are
    /// the device's own words but not the keyword the job attribute takes. Empty on older
    /// snapshots, which is treated as "not from output-bin-supported".
    #[serde(default)]
    pub source: String,
}

/// The one attribute whose keywords may travel as `output-bin`.
pub const OUTPUT_BIN_SOURCE: &str = "output-bin-supported";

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

/// The margins a device says it accepts, per edge, in hundredths of a millimetre.
///
/// PWG 5100.7 defines media-{top,bottom,left,right}-margin-supported as a 1setOf integer: a
/// device lists the margins it can print to, not one number. Keeping only the smallest turned
/// the list into a floor and let any value above it be sent, which is a value the device never
/// advertised. The set is kept as sent, in the order it arrived; an empty set is an edge the
/// device did not state, which is not a set containing zero.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct MediaMargins {
    pub top: Vec<i64>,
    pub bottom: Vec<i64>,
    pub left: Vec<i64>,
    pub right: Vec<i64>,
}

/// The smallest margin per edge, in hundredths of a millimetre. This is the display default,
/// never the whole answer: a value is offered only when the device's own set contains it.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaMinima {
    pub top: Option<i64>,
    pub bottom: Option<i64>,
    pub left: Option<i64>,
    pub right: Option<i64>,
}

impl MediaMargins {
    /// Every edge stated with at least one value.
    pub fn all_edges_stated(&self) -> bool {
        [&self.top, &self.bottom, &self.left, &self.right]
            .iter()
            .all(|edge| !edge.is_empty())
    }

    /// The edges the device stated, in the order the members are sent.
    pub fn stated_edges(&self) -> Vec<&'static str> {
        let mut edges = Vec::new();
        for (edge, values) in [
            ("top", &self.top),
            ("bottom", &self.bottom),
            ("left", &self.left),
            ("right", &self.right),
        ] {
            if !values.is_empty() {
                edges.push(edge);
            }
        }
        edges
    }

    /// The smallest advertised value per edge.
    pub fn minima(&self) -> MediaMinima {
        let least = |values: &Vec<i64>| values.iter().copied().min();
        MediaMinima {
            top: least(&self.top),
            bottom: least(&self.bottom),
            left: least(&self.left),
            right: least(&self.right),
        }
    }

    /// The set for one edge by the member name the app uses ("top", "bottom", "left", "right").
    pub fn edge(&self, edge: &str) -> Option<&Vec<i64>> {
        match edge {
            "top" => Some(&self.top),
            "bottom" => Some(&self.bottom),
            "left" => Some(&self.left),
            "right" => Some(&self.right),
            _ => None,
        }
    }

    /// True only when the device listed this exact value for this edge.
    pub fn advertises(&self, edge: &str, hundredths: i64) -> bool {
        self.edge(edge)
            .map(|values| values.contains(&hundredths))
            .unwrap_or(false)
    }
}

/// The unit every margin value in the capability JSON is in: hundredths of a millimetre, the
/// unit PWG 5100.7 defines these integers in. A value the app can assert on.
pub const MARGIN_UNIT: &str = "hundredthsOfMm";

/// The IPP job attribute each of the three settings travels on.
pub const JOB_ATTRIBUTE_MEDIA_COL: &str = "media-col";
pub const JOB_ATTRIBUTE_FINISHINGS: &str = "finishings";
pub const JOB_ATTRIBUTE_OUTPUT_BIN: &str = "output-bin";

/// The four margin members of `media-col` (PWG 5100.7), in the order they are sent.
pub const MEDIA_COL_MARGIN_MEMBERS: [&str; 4] = [
    "media-top-margin",
    "media-bottom-margin",
    "media-left-margin",
    "media-right-margin",
];

/// `finishings` enum for booklet making (RFC 8011 5.2.6, PWG 5100.1).
pub const FINISHINGS_BOOKLET_MAKER: i32 = 13;
/// `finishings` enum for saddle-stitch. Deliberately kept apart from booklet making: it
/// stitches and folds a stack, and it does not impose, crease and trim a booklet. One is
/// never sent in place of the other.
pub const FINISHINGS_SADDLE_STITCH: i32 = 8;

/// The one rule for a margin choice, over the advertised answer itself: a margin is set on all four
/// edges or on none, and every edge must be a value the device advertised for that edge. The unit is
/// asserted before any number is read, because a millimetre value in a hundredths field is a valid
/// number that means something a hundred times too large.
///
/// Two entry points, one rule: [PrinterCapabilities::validate_margin_choice] for callers holding the
/// capabilities, and the JNI export for the app, which holds only the margins JSON it was given.
pub fn validate_margin_choice_against(
    support: &JobSettingSupport,
    top: Option<i64>,
    bottom: Option<i64>,
    left: Option<i64>,
    right: Option<i64>,
) -> Result<(), String> {
    if !support.available {
        return Err(support.reason.clone());
    }
    if support.margin_unit.as_deref() != Some(MARGIN_UNIT) {
        return Err(
            "The printer did not say its margins are in hundredths of a millimetre, so no margin can be offered."
                .to_string(),
        );
    }
    let Some(values) = &support.margin_values_hundredths_of_mm else {
        return Err(
            "The printer advertised no margin values, so there is nothing to choose from.".to_string(),
        );
    };
    for (edge, chosen, offered) in [
        ("top", top, &values.top),
        ("bottom", bottom, &values.bottom),
        ("left", left, &values.left),
        ("right", right, &values.right),
    ] {
        let Some(value) = chosen else {
            return Err(format!(
                "The {edge} margin was not chosen, and a margin is set on all four edges or on none."
            ));
        };
        if !offered.contains(&value) {
            let list = offered
                .iter()
                .map(|v| format!("{} mm", *v as f64 / 100.0))
                .collect::<Vec<_>>()
                .join(", ");
            return Err(format!(
                "{} mm ({} hundredths of a millimetre) is not a {edge} margin this printer advertised ({}). Nothing was sent.",
                value as f64 / 100.0, value, list
            ));
        }
    }
    Ok(())
}

/// The margin a job will actually be sent with, once the printer's own advertised sets have been
/// applied to what was asked for.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ResolvedMarginChoice {
    /// What travels on `media-top-margin`, in hundredths of a millimetre.
    pub top: i64,
    pub bottom: i64,
    pub left: i64,
    pub right: i64,
    /// The edges that could not keep the requested value, in the order top, bottom, left, right.
    pub moved: Vec<MovedMarginEdge>,
    /// The sentence a person reads when an edge moved; empty when the request was legal as it stood.
    /// It leads with the value that will be sent, because that is the number to check against the page.
    pub sentence: String,
    /// Set only when no margin may be sent at all, in the printer's own words. Never a code.
    pub refusal: String,
}

/// One edge of a margin choice that had to move, with both numbers so a record can show them.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MovedMarginEdge {
    /// "top" | "bottom" | "left" | "right".
    pub edge: String,
    /// What was asked for, in hundredths of a millimetre.
    pub requested: i64,
    /// What will be sent instead, in the same unit.
    pub sent: i64,
}

/// The nearest value a printer advertised for one edge. A tie goes to the smaller margin, which keeps
/// more of the page rather than cropping it. `None` only when the edge advertised nothing at all,
/// which is silence and not a refusal: a silent edge keeps the number it was given.
fn nearest_offered(offered: &[i64], wanted: i64) -> Option<i64> {
    offered
        .iter()
        .copied()
        .min_by_key(|candidate| ((candidate - wanted).abs(), *candidate))
}

/// Apply the printer's advertised sets to a requested margin, one edge at a time.
///
/// The four edges are independent here because the protocol makes them independent: `media-col`
/// carries `media-top-margin`, `media-bottom-margin`, `media-left-margin` and `media-right-margin` as
/// separate members, and the rule in [validate_margin_choice_against] is per edge. So a value common
/// to all four edges is not something a printer requires, and refusing a job because no single value
/// suits every edge would refuse a job the printer would have accepted - that is a bug, not a policy.
///
/// The sentence speaks about the attribute, not about the page, and that is deliberate. Nothing in the
/// app composes a margin into the document: the request travels only as the `media-col` members, so a
/// printer that honours them moves the image and one that ignores them prints the page exactly as it
/// arrived. "The printer was told 8.47 mm" is true in both cases; "the job was sent with 8.47 mm of
/// white at the top" would be a claim about paper we never touched, which is the same class of
/// wrongness as a badge that says a job was confirmed while its state says unresolved.
///
/// Two doors call this and they differ only in *when* the sentence is shown, which is a property of
/// the door and not of the rule; do not collapse them into one behaviour because it looks simpler.
/// The app's own print path has a confirm screen, so the nearest value appears there with this
/// sentence before anything is sent. The system print-service door has no moment to ask: it applies
/// the substitution and carries the sentence in the job record and in the notification, so it is
/// visible after the fact rather than absent. A silent substitution is the one outcome neither door
/// may produce: a margin that changes without the person seeing it is a change to the printed page.
pub fn resolve_margin_choice_against(
    support: &JobSettingSupport,
    top: i64,
    bottom: i64,
    left: i64,
    right: i64,
) -> ResolvedMarginChoice {
    let requested = [("top", top), ("bottom", bottom), ("left", left), ("right", right)];
    let keep = |refusal: String| ResolvedMarginChoice {
        top: top.max(0),
        bottom: bottom.max(0),
        left: left.max(0),
        right: right.max(0),
        moved: Vec::new(),
        sentence: String::new(),
        refusal,
    };

    if !support.available {
        return keep(support.reason.clone());
    }
    if support.margin_unit.as_deref() != Some(MARGIN_UNIT) {
        return keep(
            "The printer did not say its margins are in hundredths of a millimetre, so no margin can be offered."
                .to_string(),
        );
    }
    let Some(values) = &support.margin_values_hundredths_of_mm else {
        // Silence is not a refusal: nothing was advertised, so the number asked for is what travels.
        return keep(String::new());
    };

    let mut resolved = [top.max(0), bottom.max(0), left.max(0), right.max(0)];
    let mut moved = Vec::new();
    for (index, (edge, wanted)) in requested.iter().enumerate() {
        let offered = match *edge {
            "top" => &values.top,
            "bottom" => &values.bottom,
            "left" => &values.left,
            _ => &values.right,
        };
        let wanted = (*wanted).max(0);
        if let Some(nearest) = nearest_offered(offered, wanted) {
            if nearest != wanted {
                resolved[index] = nearest;
                moved.push(MovedMarginEdge {
                    edge: (*edge).to_string(),
                    requested: wanted,
                    sent: nearest,
                });
            }
        }
    }

    let sentence = if moved.is_empty() {
        String::new()
    } else {
        let mm = |hundredths: i64| {
            let value = hundredths as f64 / 100.0;
            if (value.fract()).abs() < f64::EPSILON {
                format!("{}", value as i64)
            } else {
                format!("{}", value)
            }
        };
        // "8.47 mm on the top margin", not "a 8.47 mm top margin": an article in front of a number
        // that may start with a vowel sound is a small wrongness a person reads as sloppiness.
        let pairs: Vec<String> = moved
            .iter()
            .map(|edge| format!("{} mm on the {} margin", mm(edge.sent), edge.edge))
            .collect();
        let sent = match pairs.len() {
            1 => pairs[0].clone(),
            _ => {
                let last = pairs.len() - 1;
                format!("{} and {}", pairs[..last].join(", "), pairs[last])
            }
        };
        let nearest_to = if moved.len() == 1 {
            format!("the {} mm that was asked for", mm(moved[0].requested))
        } else {
            "the values that were asked for".to_string()
        };
        format!(
            "The printer was told {sent}, the nearest it advertised to {nearest_to}."
        )
    };

    ResolvedMarginChoice {
        top: resolved[0],
        bottom: resolved[1],
        left: resolved[2],
        right: resolved[3],
        moved,
        sentence,
        refusal: String::new(),
    }
}

/// One of the three settings the print row could not offer, answered the way the device
/// answered it. Nothing here is derived from a default: every field comes from an attribute
/// the device reported, or from its silence, which is reported as silence.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct JobSettingSupport {
    /// "margins" | "booklet" | "outputBin".
    pub setting: String,
    /// The IPP job attribute the chosen value travels on.
    pub attribute: String,
    /// True only when the device advertised the values AND accepts the job attribute that
    /// carries them. False is the answer for a printer that cannot take this setting at all.
    pub available: bool,
    /// True when the device named more than one value, so there is something to choose.
    /// `available` can be true with this false: the setting is real and sendable, and the
    /// printer still offers one value, so a picker would be noise.
    pub choosable: bool,
    /// The device's own values, in the order it sent them: the `media-col` margin members,
    /// the `output-bin-supported` keywords, or the `finishings` value as a decimal string.
    pub values: Vec<String>,
    /// The smallest margin the device advertised per edge. The unit is in the key on purpose:
    /// this JSON also carries widthMm, and a screen that mixed the two would show a margin a
    /// hundred times too small. [Self::margin_unit] says the same thing in a form a test can
    /// assert on, because a name is read once and a field can be checked.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub min_margins_hundredths_of_mm: Option<MediaMinima>,
    /// The exact values the device advertised per edge, in hundredths of a millimetre. This is
    /// the list a margin control may offer; a value outside it is refused by
    /// [PrinterCapabilities::validate_margin_choice].
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub margin_values_hundredths_of_mm: Option<MediaMargins>,
    /// The unit every margin value in this object is in: [MARGIN_UNIT]. Present only when the
    /// margins object carries values, and always that same string, so the app can compare it
    /// against a literal rather than trusting the shape of a key name.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub margin_unit: Option<String>,
    /// The `finishings` value that makes a booklet here, when the device named it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub finishing_value: Option<i32>,
    /// Plain words for the screen: what the device said, or exactly what is missing. Never
    /// empty, so a row always has something true to say instead of a blank.
    pub reason: String,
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
    /// The margins the device says it accepts, per edge, as the sets it sent. A margin is
    /// offered from these sets and refused outside them.
    #[serde(default)]
    pub margins_supported: MediaMargins,
    /// `Some(true)` when every edge offers a zero margin, `Some(false)` when a stated
    /// edge has no zero margin, `None` when the device did not say enough to tell.
    #[serde(default)]
    pub borderless_supported: Option<bool>,
    /// PWG 5100.7 `media-col-supported`: the member names this device accepts inside a
    /// `media-col` job attribute, exactly as reported and lowercased. Empty when it did not
    /// report the attribute. A margin member listed here is the device saying it takes a
    /// margin on a job; the quartet alone says only how small its margins can be.
    #[serde(default)]
    pub media_col_supported: Vec<String>,
    /// RFC 8011 5.2.6 `finishings-supported`, kept as the device's own enums in the order it
    /// sent them. Kept raw beside [Self::finishing_options] because the value sent on a job
    /// has to be one the device named: 13 is booklet making, 8 is saddle-stitch, and they are
    /// not interchangeable.
    #[serde(default)]
    pub finishings_enums: Vec<i32>,
    /// RFC 8011 4.2.1.4 `job-creation-attributes-supported`: the Job Template attributes this
    /// device accepts on a job, lowercased. `None` means it did not report the attribute,
    /// which is not the same as refusing every attribute that is not on a list.
    #[serde(default)]
    pub job_creation_attributes: Option<Vec<String>>,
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
            margins_supported: MediaMargins::default(),
            borderless_supported: None,
            media_col_supported: vec![],
            finishings_enums: vec![],
            job_creation_attributes: None,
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

    /// RFC 8011 4.2.1.4: does the device say it accepts this Job Template attribute?
    /// `None` when it never reported the list at all, because silence is not a refusal.
    pub fn accepts_job_attribute(&self, name: &str) -> Option<bool> {
        self.job_creation_attributes
            .as_ref()
            .map(|list| list.iter().any(|item| item.eq_ignore_ascii_case(name)))
    }

    /// The margin members of `media-col` this device accepts, in
    /// [MEDIA_COL_MARGIN_MEMBERS] order. Empty when it accepts none.
    pub fn accepted_margin_members(&self) -> Vec<&'static str> {
        MEDIA_COL_MARGIN_MEMBERS
            .iter()
            .copied()
            .filter(|member| {
                self.media_col_supported
                    .iter()
                    .any(|reported| reported.eq_ignore_ascii_case(member))
            })
            .collect()
    }

    /// The `finishings` value that makes a booklet on this device, or `None` when it named
    /// none. Only the device's own 13 counts: saddle-stitch (8) is a different finishing and
    /// is never sent in its place.
    pub fn booklet_finishing_value(&self) -> Option<i32> {
        if !self
            .finishings_enums
            .contains(&FINISHINGS_BOOKLET_MAKER)
        {
            return None;
        }
        match self.accepts_job_attribute(JOB_ATTRIBUTE_FINISHINGS) {
            // A device that reported its job template list and left finishings off it has
            // said the attribute will not be taken, so the choice is not offered.
            Some(false) => None,
            // Listed, or never listed at all: the value is one the device named, so the
            // caller may send it and the device answers.
            Some(true) | None => Some(FINISHINGS_BOOKLET_MAKER),
        }
    }

    /// The output bins the device named in `output-bin-supported`, in reported order.
    ///
    /// Only that attribute's keywords can be sent as `output-bin`. A PPD's OutputBin entries
    /// are the PPD's own keys and labels, and a status source's tray names are labels too:
    /// sending either would be a value the printer never advertised as a bin.
    pub fn output_bin_values(&self) -> Vec<String> {
        self.output_trays
            .iter()
            .filter(|bin| bin.source == OUTPUT_BIN_SOURCE)
            .map(|bin| bin.name.clone())
            .collect()
    }

    /// Margins, answered the way the device answered them.
    ///
    /// Available only when BOTH halves are there: the device accepts all four margin members
    /// in media-col, and it states a minimum on all four edges. A margin control is per edge,
    /// in millimetres, defaulted to the printer's own minimum, so a device that leaves any of
    /// that out has no honest default to offer and the control is not shown for it.
    pub fn margin_job_support(&self) -> JobSettingSupport {
        let accepted = self.accepted_margin_members();
        let missing: Vec<&str> = MEDIA_COL_MARGIN_MEMBERS
            .iter()
            .copied()
            .filter(|member| !accepted.contains(member))
            .collect();
        let margin_sets = self.margins_supported.clone();
        let stated = margin_sets.stated_edges();
        let accepts_all = accepted.len() == MEDIA_COL_MARGIN_MEMBERS.len();
        let states_all = margin_sets.all_edges_stated();
        // The same rule finishings and output-bin follow: a device that reported its job
        // template list and left media-col off it has said the attribute will not be taken.
        let accepts_media_col = self.accepts_job_attribute(JOB_ATTRIBUTE_MEDIA_COL) != Some(false);
        let available = accepts_all && states_all && accepts_media_col;
        let reason = if available {
            "The printer accepts all four margins in media-col and states the smallest margin it prints to on every edge.".to_string()
        } else if accepted.is_empty() && stated.is_empty() {
            "This printer did not report media-col margins or its minimum margins, so it offers no margin setting.".to_string()
        } else if accepted.is_empty() {
            "This printer states its minimum margins but does not accept them in media-col, so a margin cannot be sent to it.".to_string()
        } else if !accepts_all {
            format!(
                "This printer accepts only some margins in media-col; it does not accept {}, so a margin for every edge cannot be sent to it.",
                missing.join(", ")
            )
        } else if !accepts_media_col {
            "This printer accepts the margins in media-col but does not accept the media-col job attribute, so the choice cannot reach it.".to_string()
        } else if stated.is_empty() {
            "This printer accepts all four margins in media-col but did not state any margin it prints to, so there is no value to offer.".to_string()
        } else {
            format!(
                "This printer accepts all four margins in media-col but states a minimum on only {} of the four edges ({}), so there is no complete minimum to offer as the default. It stated nothing for {}.",
                stated.len(),
                stated.join(", "),
                MEDIA_COL_MARGIN_MEMBERS
                    .iter()
                    .zip(["top", "bottom", "left", "right"])
                    .filter(|(_, edge)| !stated.contains(edge))
                    .map(|(member, _)| *member)
                    .collect::<Vec<_>>()
                    .join(", ")
            )
        };
        JobSettingSupport {
            setting: "margins".to_string(),
            attribute: JOB_ATTRIBUTE_MEDIA_COL.to_string(),
            available,
            choosable: available,
            values: accepted.iter().map(|member| member.to_string()).collect(),
            min_margins_hundredths_of_mm: if stated.is_empty() { None } else { Some(margin_sets.minima()) },
            margin_values_hundredths_of_mm: if stated.is_empty() { None } else { Some(margin_sets) },
            margin_unit: if stated.is_empty() { None } else { Some(MARGIN_UNIT.to_string()) },
            finishing_value: None,
            reason,
        }
    }

    /// Booklet making, answered the way the device answered it.
    pub fn booklet_job_support(&self) -> JobSettingSupport {
        let finishing_value = self.booklet_finishing_value();
        let available = finishing_value.is_some();
        let reason = if available {
            if self
                .finishings_enums
                .contains(&FINISHINGS_SADDLE_STITCH)
            {
                "The printer offers booklet making (finishings 13) and accepts the finishings job attribute; it also lists saddle-stitch (8).".to_string()
            } else {
                "The printer offers booklet making (finishings 13) and accepts the finishings job attribute.".to_string()
            }
        } else if self.finishings_enums.is_empty() {
            "This printer did not report finishings-supported, so booklet making cannot be offered for it.".to_string()
        } else if self.accepts_job_attribute(JOB_ATTRIBUTE_FINISHINGS) == Some(false)
            && self.finishings_enums.contains(&FINISHINGS_BOOKLET_MAKER)
        {
            // Only said when the device really did list 13: the sentence names what it said.
            "This printer lists booklet making (finishings 13) but does not accept the finishings job attribute, so the choice cannot reach it.".to_string()
        } else if self.accepts_job_attribute(JOB_ATTRIBUTE_FINISHINGS) == Some(false) {
            "This printer does not accept the finishings job attribute, so booklet making cannot be asked for. It does not list booklet making (finishings 13) either.".to_string()
        } else if self
            .finishings_enums
            .contains(&FINISHINGS_SADDLE_STITCH)
        {
            "This printer does not list booklet making (finishings 13). It lists saddle-stitch (8), which stitches and folds a stack but does not make a booklet, and that value is not sent in its place.".to_string()
        } else {
            "This printer does not list booklet making (finishings 13), so a booklet cannot be asked for.".to_string()
        };
        JobSettingSupport {
            setting: "booklet".to_string(),
            attribute: JOB_ATTRIBUTE_FINISHINGS.to_string(),
            available,
            choosable: available,
            values: finishing_value
                .map(|value| vec![value.to_string()])
                .unwrap_or_default(),
            min_margins_hundredths_of_mm: None,
            margin_values_hundredths_of_mm: None,
            margin_unit: None,
            finishing_value,
            reason,
        }
    }

    /// Output bin, answered the way the device answered it.
    pub fn output_bin_job_support(&self) -> JobSettingSupport {
        let values = self.output_bin_values();
        let accepts = self.accepts_job_attribute(JOB_ATTRIBUTE_OUTPUT_BIN);
        let available = !values.is_empty() && accepts != Some(false);
        let reason = if values.is_empty() {
            "This printer did not report output-bin-supported, so it has no output bin to choose.".to_string()
        } else if !available {
            "This printer names its output bins but does not accept the output-bin job attribute, so a bin cannot be chosen for it.".to_string()
        } else if values.len() == 1 {
            format!(
                "The printer names one output bin ({}); there is nothing to choose.",
                values[0]
            )
        } else {
            format!(
                "The printer names {} output bins: {}.",
                values.len(),
                values.join(", ")
            )
        };
        JobSettingSupport {
            setting: "outputBin".to_string(),
            attribute: JOB_ATTRIBUTE_OUTPUT_BIN.to_string(),
            available,
            choosable: available && values.len() > 1,
            values,
            min_margins_hundredths_of_mm: None,
            margin_values_hundredths_of_mm: None,
            margin_unit: None,
            finishing_value: None,
            reason,
        }
    }

    /// The margin choice a caller may actually send. Delegates to [validate_margin_choice_against]
    /// over this printer's own margin answer, so the app and the engine cannot disagree about what a
    /// valid choice is: the app calls the same rule through the JNI export, with the same JSON.
    pub fn validate_margin_choice(
        &self,
        top: Option<i64>,
        bottom: Option<i64>,
        left: Option<i64>,
        right: Option<i64>,
    ) -> Result<(), String> {
        validate_margin_choice_against(&self.margin_job_support(), top, bottom, left, right)
    }

    /// The three settings in the order the row shows them.
    pub fn job_settings(&self) -> Vec<JobSettingSupport> {
        vec![
            self.margin_job_support(),
            self.booklet_job_support(),
            self.output_bin_job_support(),
        ]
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
        for (mine, theirs) in [
            (&mut self.margins_supported.top, other.margins_supported.top),
            (&mut self.margins_supported.bottom, other.margins_supported.bottom),
            (&mut self.margins_supported.left, other.margins_supported.left),
            (&mut self.margins_supported.right, other.margins_supported.right),
        ] {
            for value in theirs {
                if !mine.contains(&value) {
                    mine.push(value);
                }
            }
            mine.sort_unstable();
        }
        // Borderless is only shown as supported when no source ruled it out.
        self.borderless_supported = match (self.borderless_supported, other.borderless_supported) {
            (Some(false), _) | (_, Some(false)) => Some(false),
            (Some(true), _) | (_, Some(true)) => Some(true),
            (None, None) => None,
        };
        // A media-col member or a finishing one source said the device accepts stays: two
        // sources that each saw part of the list are one device, so the lists are a union.
        for member in other.media_col_supported {
            if !self.media_col_supported.contains(&member) {
                self.media_col_supported.push(member);
            }
        }
        for value in other.finishings_enums {
            if !self.finishings_enums.contains(&value) {
                self.finishings_enums.push(value);
            }
        }
        // An unreported job template list stays unreported only while nothing else reported
        // one: a device that answered one source did answer.
        self.job_creation_attributes = match (self.job_creation_attributes.take(), other.job_creation_attributes) {
            (Some(mut mine), Some(theirs)) => {
                for name in theirs {
                    if !mine.iter().any(|own| own.eq_ignore_ascii_case(&name)) {
                        mine.push(name);
                    }
                }
                Some(mine)
            }
            (Some(mine), None) => Some(mine),
            (None, theirs) => theirs,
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
        a.margins_supported.top = vec![635];
        let mut b = PrinterCapabilities::default();
        b.margins_supported.left = vec![300, 425];
        a.merge(b);
        assert_eq!(a.margins_supported.top, vec![635]);
        assert_eq!(a.margins_supported.left, vec![300, 425]);
        assert!(a.margins_supported.bottom.is_empty());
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

    /// The app's own JSON, parsed the way the JNI export parses it, so this test covers the wire
    /// shape and the rule in one: [423, 847] advertised on every edge, 847 chosen on all four is
    /// accepted, and anything the device did not list is refused with a sentence naming the edge.
    fn advertised_two_value_margins() -> JobSettingSupport {
        let json = r#"{"setting":"margins","attribute":"media-col","available":true,
            "choosable":true,
            "values":["media-size","media-bottom-margin","media-left-margin","media-right-margin","media-top-margin"],
            "minMarginsHundredthsOfMm":{"top":423,"bottom":423,"left":423,"right":423},
            "marginValuesHundredthsOfMm":{"top":[423,847],"bottom":[423,847],"left":[423,847],"right":[423,847]},
            "marginUnit":"hundredthsOfMm","reason":""}"#;
        serde_json::from_str(json).expect("the app's margins JSON parses")
    }

    #[test]
    fn row34_26_a_legal_margin_moves_nothing_and_says_nothing() {
        let support = advertised_two_value_margins();
        let resolved = resolve_margin_choice_against(&support, 847, 423, 847, 423);
        assert_eq!((resolved.top, resolved.bottom, resolved.left, resolved.right), (847, 423, 847, 423));
        assert!(resolved.moved.is_empty(), "an advertised value was reported as moved");
        assert_eq!(resolved.sentence, "", "a legal margin produced a sentence");
        assert_eq!(resolved.refusal, "");
    }

    #[test]
    fn row34_26_a_silent_printer_keeps_the_number_it_was_given() {
        let json = r#"{"setting":"margins","attribute":"media-col","available":true,
            "choosable":false,"values":[],"minMarginsHundredthsOfMm":null,
            "marginValuesHundredthsOfMm":null,"marginUnit":"hundredthsOfMm","reason":""}"#;
        let support: JobSettingSupport = serde_json::from_str(json).expect("parses");
        let resolved = resolve_margin_choice_against(&support, 1250, 1250, 1250, 1250);
        assert_eq!((resolved.top, resolved.bottom, resolved.left, resolved.right), (1250, 1250, 1250, 1250));
        assert!(resolved.moved.is_empty());
        assert_eq!(resolved.refusal, "", "silence was turned into a refusal");
        assert_eq!(resolved.sentence, "", "silence produced a sentence about a move");
    }

    #[test]
    fn row34_26_one_edge_moves_to_the_nearest_advertised_value_and_the_sentence_leads_with_it() {
        let support = advertised_two_value_margins();
        let resolved = resolve_margin_choice_against(&support, 1250, 847, 847, 847);
        assert_eq!(resolved.top, 847, "1250 was not brought to the nearest advertised 847");
        assert_eq!(resolved.bottom, 847, "an edge that was legal moved");
        assert_eq!(resolved.moved.len(), 1);
        assert_eq!(resolved.moved[0].edge, "top");
        assert_eq!(resolved.moved[0].requested, 1250);
        assert_eq!(resolved.moved[0].sent, 847);
        assert!(
            resolved.sentence.starts_with("The printer was told 8.47 mm on the top margin"),
            "the sentence does not lead with the value that will be sent: {}",
            resolved.sentence
        );
        assert!(
            resolved.sentence.contains("the 12.5 mm that was asked for"),
            "the sentence does not name what was asked for: {}",
            resolved.sentence
        );
        assert_eq!(resolved.refusal, "");
    }

    #[test]
    fn row34_26_each_edge_clamps_on_its_own_because_the_protocol_makes_them_independent() {
        let json = r#"{"setting":"margins","attribute":"media-col","available":true,
            "choosable":true,
            "values":["media-size","media-bottom-margin","media-left-margin","media-right-margin","media-top-margin"],
            "minMarginsHundredthsOfMm":null,
            "marginValuesHundredthsOfMm":{"top":[300,900],"bottom":[100,200],"left":[500],"right":[1000]},
            "marginUnit":"hundredthsOfMm","reason":""}"#;
        let support: JobSettingSupport = serde_json::from_str(json).expect("parses");
        let resolved = resolve_margin_choice_against(&support, 600, 600, 600, 600);
        // top advertised 300 and 900 against a request of 600: an exact tie, so the documented rule
        // takes the smaller margin. The point of this test is the other three edges, each of which
        // moved to its own set independently of the others.
        assert_eq!(
            (resolved.top, resolved.bottom, resolved.left, resolved.right),
            (300, 200, 500, 1000),
            "the edges did not each take their own nearest advertised value"
        );
        assert_eq!(resolved.refusal, "", "a job every edge could take was refused");
        assert_eq!(resolved.moved.len(), 4);
        assert!(
            resolved.sentence.contains("3 mm on the top margin") && resolved.sentence.contains("10 mm on the right margin"),
            "the sentence does not name the values that will be sent: {}",
            resolved.sentence
        );
        assert!(
            resolved.sentence.contains("the values that were asked for"),
            "the sentence does not say which request it is answering: {}",
            resolved.sentence
        );
    }

    #[test]
    fn row34_26_a_tie_goes_to_the_smaller_margin() {
        let json = r#"{"setting":"margins","attribute":"media-col","available":true,
            "choosable":true,"values":["media-top-margin","media-bottom-margin","media-left-margin","media-right-margin"],
            "minMarginsHundredthsOfMm":null,
            "marginValuesHundredthsOfMm":{"top":[500,700],"bottom":[500],"left":[500],"right":[500]},
            "marginUnit":"hundredthsOfMm","reason":""}"#;
        let support: JobSettingSupport = serde_json::from_str(json).expect("parses");
        let resolved = resolve_margin_choice_against(&support, 600, 500, 500, 500);
        assert_eq!(resolved.top, 500, "a tie did not go to the smaller margin");
    }

    #[test]
    fn row34_26_a_printer_that_cannot_take_margins_refuses_in_its_own_words() {
        let json = r#"{"setting":"margins","attribute":"media-col","available":false,
            "choosable":false,"values":[],"minMarginsHundredthsOfMm":null,
            "marginValuesHundredthsOfMm":null,"marginUnit":null,
            "reason":"This printer does not accept a media-col margin."}"#;
        let support: JobSettingSupport = serde_json::from_str(json).expect("parses");
        let resolved = resolve_margin_choice_against(&support, 847, 847, 847, 847);
        assert_eq!(resolved.refusal, "This printer does not accept a media-col margin.");
        assert_eq!(resolved.sentence, "");
    }

    #[test]
    fn row34_26_a_unit_that_is_not_hundredths_refuses_rather_than_guessing() {
        let json = r#"{"setting":"margins","attribute":"media-col","available":true,
            "choosable":true,"values":["media-top-margin"],"minMarginsHundredthsOfMm":null,
            "marginValuesHundredthsOfMm":{"top":[847],"bottom":[847],"left":[847],"right":[847]},
            "marginUnit":"mm","reason":""}"#;
        let support: JobSettingSupport = serde_json::from_str(json).expect("parses");
        let resolved = resolve_margin_choice_against(&support, 847, 847, 847, 847);
        assert!(
            resolved.refusal.contains("hundredths of a millimetre"),
            "a millimetre value in a hundredths field was accepted: {:?}",
            resolved.refusal
        );
    }

    #[test]
    fn row34_26_margin_rule_accepts_only_what_the_device_advertised() {
        let support = advertised_two_value_margins();
        assert_eq!(
            validate_margin_choice_against(&support, Some(847), Some(847), Some(847), Some(847)),
            Ok(()),
            "847 is advertised on every edge and was refused"
        );
        assert_eq!(
            validate_margin_choice_against(&support, Some(423), Some(847), Some(423), Some(847)),
            Ok(()),
            "a mixed choice of advertised values was refused"
        );

        let unlisted = validate_margin_choice_against(
            &support,
            Some(847),
            Some(847),
            Some(847),
            Some(850),
        )
        .expect_err("850 was never advertised and was accepted");
        assert!(
            unlisted.contains("right") && unlisted.contains("8.5 mm"),
            "the refusal must name the edge and the value in millimetres: {unlisted}"
        );

        // A millimetre number in a hundredths field is a valid integer that means a hundred times
        // too little; the rule refuses it because the device never advertised 8.
        assert!(
            validate_margin_choice_against(&support, Some(8), Some(8), Some(8), Some(8)).is_err(),
            "8 hundredths (0.08 mm) was accepted"
        );

        // All four edges or none: a missing edge is not a zero margin.
        assert!(
            validate_margin_choice_against(&support, Some(847), None, Some(847), Some(847)).is_err(),
            "a margin with one edge unchosen was accepted"
        );
    }

    #[test]
    fn row34_26_margin_rule_reads_no_number_before_the_unit() {
        let mut support = advertised_two_value_margins();
        support.margin_unit = Some("mm".to_string());
        let refused = validate_margin_choice_against(&support, Some(847), Some(847), Some(847), Some(847))
            .expect_err("a millimetre answer was read as hundredths and accepted");
        assert!(
            refused.contains("hundredths of a millimetre"),
            "the refusal must say which unit it needed: {refused}"
        );

        let mut silent = advertised_two_value_margins();
        silent.margin_unit = None;
        assert!(
            validate_margin_choice_against(&silent, Some(847), Some(847), Some(847), Some(847)).is_err(),
            "a margin answer with no stated unit was accepted"
        );

        // The capability-side entry point answers the same way, because it is the same rule.
        let quiet = PrinterCapabilities::default();
        let via_capabilities = quiet
            .validate_margin_choice(Some(847), Some(847), Some(847), Some(847))
            .expect_err("a printer that stated no margins was accepted");
        assert_eq!(
            via_capabilities,
            quiet.margin_job_support().reason,
            "the capability call must return the device's own reason"
        );

        // And it accepts what the shared rule accepts, over the same advertised sets.
        let mut stated = PrinterCapabilities::default();
        stated.media_col_supported = MEDIA_COL_MARGIN_MEMBERS
            .iter()
            .map(|member| member.to_string())
            .collect();
        stated.margins_supported = MediaMargins {
            top: vec![423, 847],
            bottom: vec![423, 847],
            left: vec![423, 847],
            right: vec![423, 847],
        };
        assert!(
            stated.margin_job_support().available,
            "a fully stated margin setting must be available"
        );
        assert_eq!(
            stated.validate_margin_choice(Some(847), Some(847), Some(847), Some(847)),
            Ok(()),
            "the capability call refused an advertised margin"
        );
        assert_eq!(
            stated.validate_margin_choice(Some(847), Some(847), Some(847), Some(850)),
            validate_margin_choice_against(
                &stated.margin_job_support(),
                Some(847),
                Some(847),
                Some(847),
                Some(850)
            ),
            "the two entry points must give the same answer for the same choice"
        );
    }
}
