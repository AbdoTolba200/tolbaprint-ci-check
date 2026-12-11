//! Spec §51 - probabilistic identification of devices found on the network.
//!
//! §51.1 is the problem this solves: a device that answers no standard protocol (or
//! only a vendor-private one) disappears from the printer list even though the user
//! can see it on the desk. This layer turns that "unknown device" into either a
//! known printer or a device that is not a printer, using documented signals only.
//!
//! Rules taken literally from the spec:
//!  - §51.2  never one signal: independent layers are collected, each with its own
//!           weight, and the result carries the evidence list it was built from.
//!  - §51.3  every piece of evidence keeps its source and observation time.
//!  - §51.13 confidence is 0..100 from the summed weights, reduced on contradiction.
//!  - §51.14 >= 85 confirmed printer.
//!  - §51.15 50..84 candidate device.
//!  - §51.16 < 50 unknown device: listed among the devices on the network only, never
//!           offered as a printer.
//!  - §51.17 a strong signal contradicted by a stronger one lowers the score and both
//!           sides are reported instead of silently picking one.
//!  - §51.27 a device that only answers on 9100 with a printer-vendor MAC is a
//!           candidate, never a confirmed printer.
//!  - §51.28 a device that is not a printer is never presented as one.
//!  - §51.29 a fully unknown device is listed with active verification available and
//!           no claim about its type.
//!
//! This is the Rust port of `DiscoveryFingerprint` (doc 12, step 3). It is pure: the
//! callers own the sockets and hand over only what they actually observed.
//!
//! # What changed in the port, and why
//!
//! The Kotlin original decided three of the signals from a protocol *word* and a
//! confidence *number*:
//!
//! ```text
//! val strongProtocol = protocolConfidence >= 60
//! ippAttributesAnswered = strongProtocol && proto.contains("ipp")
//! rawGreetingHasPjl     = strongProtocol && proto.contains("raw") && banner.contains("pjl")
//! lpdAcked              = strongProtocol && proto.contains("lpd")
//! ```
//!
//! That is the seam doc 12 step 3 names: a number compared to a threshold, on the
//! wrong side, turning the word "ipp" into "the device answered IPP attributes".
//! [`Observation`] carries no protocol string and no confidence at all. It carries
//! [`AnswerContent`], the decoded answer the probe actually got, and the three
//! signals are read from the variant:
//!
//!  - `ipp_attributes_answered` is true only for [`AnswerContent::PrinterAttributes`],
//!    the only variant that means attributes were decoded. A status-only IPP reply is
//!    `IppStatusOnly` and answers nothing about a printer.
//!  - `lpd_acked` is true for [`AnswerContent::LpdAck`] and
//!    [`AnswerContent::LpdQueueState`]: an LPD reply arrived.
//!  - `raw_greeting_has_pjl` is true for [`AnswerContent::Banner`] whose text carries a
//!    PJL marker. The variant says bytes arrived unasked; the text says what they were.
//!
//! There is no threshold left to move, because there is no number to compare. That is
//! the rule doc 12 states: if Kotlin receives a number and compares it to a threshold,
//! the rule is on the wrong side.
//!
//! # The printer side is what answered, not what a page said
//!
//! §51.17 contradicts a non-printer identity with "the printer side". The Kotlin used to build
//! that side partly from vendor words found in any identity text, the page body included, so a
//! page that said "HP" cleared a non-printer label - the same false positive doc 08 section 0
//! exists to stop. That Kotlin path is gone (4f8c79dd): the app hands the whole evaluation to
//! this engine, and the printer side here is what answered. Doc 12 step 3 requires the conclusion
//! "a vendor token in a page cannot clear a label", so the tokens are not on the printer side:
//! they are still collected and still reported, so the word that was matched stays visible in the
//! evidence, but they cannot outvote an identity the device stated about itself.

use crate::discovery::adaptive_probe::AnswerContent;
use regex::Regex;
use std::sync::OnceLock;

/// §51.14
pub const CONFIRMED_THRESHOLD: u8 = 85;
/// §51.15 / §51.16 boundary.
pub const CANDIDATE_THRESHOLD: u8 = 50;
/// §51.2: a verdict built from a single signal family can never be "confirmed", so the
/// score is capped just under the confirmed threshold.
pub const MAX_SCORE_WITHOUT_CROSS_LAYER: u8 = CONFIRMED_THRESHOLD - 1;
/// §51.17: contradiction discount applied to the summed weight, per contradiction.
pub const CONTRADICTION_PENALTY: i32 = 40;

/// Ports in the print range. A listening port here is a prior, never proof (§51.5).
pub const PRINT_PORTS: &[u16] = &[
    631, 9100, 9101, 9102, 9103, 9104, 9105, 9106,
    9107, 515, 1515, 2515, 20515,
];

const PRINTER_SERVICE_TYPES: [&str; 6] = ["_ipp", "_ipps", "_pdl-datastream", "_printer", "_scanner", "_uscan"];

const NON_PRINTER_MARKERS: &[&str] = &[
    "camera",
    "ipcam",
    "nvr",
    "dvr",
    "router",
    "gateway",
    "access point",
    "switch",
    "nas",
    "file server",
    "file-server",
    "smart tv",
    "television",
    "speaker",
    "thermostat",
];

/// §51.12: the default hostname each vendor ships its printers with. A device that has
/// not answered anything can still name its maker in its own hostname, which is a real
/// signal and not a guess - every pattern below is one the vendor itself assigns.
const VENDOR_HOSTNAME_PATTERNS: [(&str, &[&str]); 12] = [
    ("HP", &["npi", "hp-", "hp_"]),
    ("Brother", &["brn", "brw", "brn-", "brother"]),
    ("Canon", &["canon", "imagerunner", "imageclass"]),
    ("Epson", &["epson", "epson-"]),
    ("Xerox", &["xrx", "xerox", "versalink"]),
    ("Ricoh", &["ricoh", "ricoh-"]),
    ("Kyocera", &["km_", "kyocera", "taskalfa"]),
    ("Lexmark", &["lexmark", "lex-"]),
    ("Konica Minolta", &["kmb", "konica", "bizhub"]),
    ("Samsung", &["samsung", "sec-"]),
    ("Zebra", &["zebra", "zt-", "zbr"]),
    ("OKI", &["oki", "oki-"]),
];

const PRINTER_MARKERS: &[&str] = &[
    "printer",
    "print server",
    "laserjet",
    "officejet",
    "deskjet",
    "pagewide",
    "imagerunner",
    "imageclass",
    "bizhub",
    "workcentre",
    "versalink",
    "ecotank",
    "workforce",
    "mfc-",
    "hl-",
    "dcp-",
    "lbp",
    "pixma",
    "laserwriter",
    "xerox",
    "kyocera",
    "lexmark",
    "ricoh",
    "brother",
    "canon",
    "epson",
    "hp ",
    "hewlett",
    "samsung",
    "konica",
    "minolta",
    "sharp",
    "toshiba",
    "oki",
    "zebra",
    "citizen",
    "bixolon",
    "godex",
];

/// §51.10: the TXT keys that name a model.
const MDNS_MODEL_KEYS: [&str; 5] = ["ty", "product", "model", "mdl", "usb_mdl"];
/// §51.10: the languages the device says it speaks.
const MDNS_PDL_KEYS: [&str; 3] = ["pdl", "pdl-datastream", "document-format"];
/// §51.10: free text a person typed at the printer - identity text, never evidence alone.
const MDNS_NOTE_KEYS: [&str; 3] = ["note", "notes", "description"];

const HTTP_PRINTER_KEYWORDS: &[&str] = &[
    "printer",
    "laserjet",
    "officejet",
    "deskjet",
    "pagewide",
    "imagerunner",
    "imageclass",
    "bizhub",
    "workcentre",
    "ecotank",
    "workforce",
    "pixma",
    "laserwriter",
    "kyocera",
    "lexmark",
    "xerox",
    "brother",
    "canon",
    "epson",
];

// The Arabic labels and the user-facing evidence text are the Kotlin file's own strings,
// carried over byte for byte so the card reads the same after the port:
// app/src/main/java/com/mtolba/printerhubpro/core/DiscoveryFingerprint.kt, DeviceBand and the
// manual-model evidence block in evaluate().
const AR_BAND_CONFIRMED: &str = "طابعة مؤكدة";
const AR_BAND_CANDIDATE: &str = "جهاز محتمل";
const AR_BAND_UNKNOWN: &str = "جهاز غير معروف";
const AR_MANUAL_SOURCE: &str = "طراز أدخله المستخدم";
const AR_NOT_A_PRINTER: &str = "ليس طابعة";
const AR_MANUAL_CLAIM_PREFIX: &str = "المستخدم ذكر أن الطراز: ";

/// Independent signal families from spec §51.2, each tied to its own row.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Layer {
    /// 51.4
    MacOui,
    /// 51.5
    Protocol,
    /// 51.6
    Banner,
    /// 51.7
    Http,
    /// 51.8
    Tls,
    /// 51.9
    Snmp,
    /// 51.10
    Mdns,
    /// 51.11
    Ssdp,
    /// 51.12
    Naming,
    /// 51.7: a favicon digest that matched a vendor entry in the catalog table.
    Favicon,
    /// 51.24: the user's own correction, kept as evidence like any other signal.
    UserCorrection,
}

impl Layer {
    /// The name the stored format writes. These are the Kotlin enum names, because they
    /// are already in rows on phones: renaming them here would make every stored row
    /// unreadable, and a stored name is a data key, not an identifier of ours.
    pub fn stored_name(self) -> &'static str {
        match self {
            Layer::MacOui => "MAC_OUI",
            Layer::Protocol => "PROTOCOL",
            Layer::Banner => "BANNER",
            Layer::Http => "HTTP",
            Layer::Tls => "TLS",
            Layer::Snmp => "SNMP",
            Layer::Mdns => "MDNS",
            Layer::Ssdp => "SSDP",
            Layer::Naming => "NAMING",
            Layer::Favicon => "FAVICON",
            Layer::UserCorrection => "USER_CORRECTION",
        }
    }

    pub fn spec_row(self) -> &'static str {
        match self {
            Layer::MacOui => "51.4",
            Layer::Protocol => "51.5",
            Layer::Banner => "51.6",
            Layer::Http => "51.7",
            Layer::Tls => "51.8",
            Layer::Snmp => "51.9",
            Layer::Mdns => "51.10",
            Layer::Ssdp => "51.11",
            Layer::Naming => "51.12",
            Layer::Favicon => "51.7",
            Layer::UserCorrection => "51.24",
        }
    }
}

/// The three states spec §51.14/§51.15/§51.16 require the UI to distinguish.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Band {
    ConfirmedPrinter,
    PrinterCandidate,
    UnknownDevice,
}

impl Band {
    /// The name the stored format writes. The Kotlin enum names, for the same reason the
    /// layer names are: they are already in stored rows.
    pub fn stored_name(self) -> &'static str {
        match self {
            Band::ConfirmedPrinter => "CONFIRMED_PRINTER",
            Band::PrinterCandidate => "PRINTER_CANDIDATE",
            Band::UnknownDevice => "UNKNOWN_DEVICE",
        }
    }

    pub fn arabic_label(self) -> &'static str {
        match self {
            Band::ConfirmedPrinter => AR_BAND_CONFIRMED,
            Band::PrinterCandidate => AR_BAND_CANDIDATE,
            Band::UnknownDevice => AR_BAND_UNKNOWN,
        }
    }
}

/// §51.23: the single action a device in a given state offers.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DeviceAction {
    Print,
    Verify,
    Ignore,
}

/// §51.29: whether a host appears in the "devices on the network" list, and in which
/// state.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DeviceListing {
    Hidden,
    ListedUnknown,
    ListedCandidate,
    ListedConfirmed,
}

/// One observation, kept with its source and time (§51.3) so it can be shown (§51.22).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Evidence {
    pub layer: Layer,
    pub source: String,
    pub claim: String,
    pub weight: i32,
    pub observed_at_ms: i64,
}

/// Everything the caller actually observed, after the probe's answers have been read.
/// Unobserved signals stay empty/false - and an empty value is never a "no".
#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Signals {
    pub ip: String,
    pub observed_at_ms: i64,
    /// Vendor resolved from the MAC OUI table (§51.4); empty when no MAC is available.
    pub mac_vendor: String,
    pub mac_address: String,
    pub open_ports: Vec<u16>,
    /// Ports that answered with meaningful data, not merely accepted a connection.
    pub responding_ports: Vec<u16>,
    /// IPP Get-Printer-Attributes answered with attributes (§51.5/§51.18 read-only probe).
    pub ipp_attributes_answered: bool,
    /// A passive greeting on the raw channel carried a PJL/JetDirect marker (§51.6).
    pub raw_greeting_has_pjl: bool,
    /// LPD answered the read-only status probe (§51.5).
    pub lpd_acked: bool,
    /// Active verification only: the model PJL INFO ID reported (§51.6).
    pub pjl_info_id_model: String,
    pub http_title: String,
    pub http_server: String,
    pub http_body_has_printer_keywords: bool,
    /// §51.7: the digest of the icon the device actually served, when one was fetched,
    /// and the vendor the catalog table resolved it to.
    pub favicon_hash: String,
    pub favicon_vendor: String,
    /// 51.24: the model the user typed for this device (kept on this phone).
    pub manual_model: String,
    /// Subject CN / O of the certificate the device presented (§51.8).
    pub tls_common_name: String,
    pub tls_organization: String,
    pub snmp_sys_descr: String,
    pub snmp_hr_device_descr: String,
    pub snmp_printer_name: String,
    pub snmp_model: String,
    /// Service types that actually answered mDNS (§51.10).
    pub mdns_service_types: Vec<String>,
    pub mdns_txt_model: String,
    /// 51.10: the page-description languages the TXT record advertises ("pdl").
    pub mdns_txt_pdl: Vec<String>,
    /// 51.10: the TXT "note"/"notes" text. Identity text only, never evidence on its own.
    pub mdns_txt_note: String,
    pub ssdp_manufacturer: String,
    pub ssdp_model_name: String,
    pub ssdp_device_type: String,
    pub reverse_dns_name: String,
    /// Vendor tokens found in any identity text. Reported, never load-bearing.
    pub vendor_tokens: Vec<String>,
    /// Tokens that point at something that is not a printer (§51.17/§51.28).
    pub non_printer_tokens: Vec<String>,
}


/// The kind of answer a probe got, as the engine names it in its own report.
///
/// The three protocol signals (§51.5/§51.6) read the *kind* of the answer and nothing else, so
/// a caller that has the engine's label - the JNI bridge, which carries the report's own
/// `answerKind` - needs no decoded payload. There is no confidence number here and no protocol
/// word: a port that accepted a connection and said nothing is [`AnswerKind::None`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum AnswerKind {
    #[default]
    None,
    PrinterAttributes,
    IppStatusOnly,
    LpdAck,
    LpdQueueState,
    Banner,
    PjlInfoReply,
    Other,
}

impl AnswerKind {
    /// The kind the engine's report names, or [`AnswerKind::Other`] for a name this build does
    /// not know. An unknown name never becomes "printer attributes".
    pub fn from_name(name: &str) -> Self {
        match name {
            "PrinterAttributes" => AnswerKind::PrinterAttributes,
            "IppStatusOnly" => AnswerKind::IppStatusOnly,
            "LpdAck" => AnswerKind::LpdAck,
            "LpdQueueState" => AnswerKind::LpdQueueState,
            "Banner" => AnswerKind::Banner,
            "PjlInfoReply" => AnswerKind::PjlInfoReply,
            "ConnectOnly" | "Unparsed" | "IppGetMarkers" | "WebPageModelText"
            | "PdlDatastreamAnnounced" => AnswerKind::Other,
            "" => AnswerKind::None,
            _ => AnswerKind::Other,
        }
    }

    /// The kind a decoded answer is, for a caller that has the payload itself.
    pub fn of(answer: &Option<AnswerContent>) -> Self {
        match answer {
            None => AnswerKind::None,
            Some(AnswerContent::PrinterAttributes(_)) => AnswerKind::PrinterAttributes,
            Some(AnswerContent::IppStatusOnly(_)) => AnswerKind::IppStatusOnly,
            Some(AnswerContent::LpdAck(_)) => AnswerKind::LpdAck,
            Some(AnswerContent::LpdQueueState(_)) => AnswerKind::LpdQueueState,
            Some(AnswerContent::Banner) => AnswerKind::Banner,
            Some(AnswerContent::PjlInfoReply(_)) => AnswerKind::PjlInfoReply,
            Some(_) => AnswerKind::Other,
        }
    }
}

/// What one probe of one host actually observed.
///
/// The protocol facts are [`AnswerContent`] - the decoded answer - and nothing else.
/// There is deliberately no `protocol` string and no `confidence` field: a port that
/// accepted a connection and said nothing is `None` here, not a low score, and a device
/// that answered IPP with a status line only is `IppStatusOnly`, not "ipp at 92".
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Observation {
    pub ip: String,
    pub observed_at_ms: i64,
    pub open_ports: Vec<u16>,
    pub http_answered: bool,
    pub web80: bool,
    pub web443: bool,
    pub snmp_answered: bool,
    /// The decoded answer from this host's print-range ports, when one was decoded.
    /// `None` means the probe asked and nothing was decoded - which is not a "no".
    pub answer: Option<AnswerContent>,
    /// The answer's kind, for a caller that carries the engine's label instead of the payload.
    /// Ignored when [`Observation::answer`] is set.
    pub answer_kind: AnswerKind,
    /// The kind each port answered with, when the caller observed more than one port. Read
    /// instead of [`Observation::answer_kind`] when it is not empty: a host with an IPP answer
    /// on 631 and an LPD ack on 515 carries both signals, and folding them is the host rule.
    pub answer_kinds: Vec<(u16, AnswerKind)>,
    /// 51.6: the model a read-only `@PJL INFO ID` query reported, when the caller ran one.
    /// Used only when [`Observation::answer`] carries no `PjlInfoReply` of its own.
    pub pjl_info_id_model: String,
    /// The passive greeting text the server sent unasked, when it sent one.
    pub service_banner: String,
    pub http_title: String,
    pub http_server: String,
    pub http_body: String,
    pub snmp_sys_descr: String,
    pub snmp_model: String,
    pub snmp_printer_name: String,
    pub snmp_hr_device_descr: String,
    pub mac_address: String,
    pub mac_vendor: String,
    pub mdns_service_type: String,
    pub mdns_txt_records: Vec<String>,
    pub reverse_dns_name: String,
    pub tls_common_name: String,
    pub tls_organization: String,
    pub ssdp_manufacturer: String,
    pub ssdp_model_name: String,
    pub ssdp_device_type: String,
    pub favicon_hash: String,
    pub favicon_vendor: String,
    /// 51.24: the model the user typed, or empty. Evidence the user gave, not something
    /// the device reported.
    pub manual_model: String,
}

/// §51.29/§51.10: the observation for a candidate that exists only because a print
/// service was announced for it. The announcement is what makes it a sign of life - a
/// host answered the network - and everything else is what this scan actually observed
/// at its address: whether the port it advertised accepted a connection. The service
/// type names the port it advertised and nothing more, so an announced protocol is not
/// a proven one.
pub fn announcement_observation(
    ip: &str,
    observed_at_ms: i64,
    service_type: &str,
    txt_records: &[String],
    advertised_port: u16,
    advertised_port_open: bool,
) -> Observation {
    Observation {
        ip: ip.to_string(),
        observed_at_ms,
        open_ports: if advertised_port > 0 && advertised_port_open {
            vec![advertised_port]
        } else {
            Vec::new()
        },
        mdns_service_type: service_type.to_string(),
        mdns_txt_records: txt_records.to_vec(),
        ..Default::default()
    }
}

/// Builds the §51 signal set from what a probe actually observed.
///
/// Pure on purpose: the caller owns the sockets, every rule below stays testable. The
/// three protocol signals are read from [`AnswerContent`]; see the module docs for why
/// there is no confidence number here to compare against a threshold.
pub fn signals_from_probe(obs: &Observation) -> Signals {
    let answer = obs.answer.as_ref();
    let kinds: Vec<AnswerKind> = if obs.answer_kinds.is_empty() {
        vec![if answer.is_some() {
            AnswerKind::of(&obs.answer)
        } else {
            obs.answer_kind
        }]
    } else {
        obs.answer_kinds.iter().map(|(_, kind)| *kind).collect()
    };

    let ipp_attributes_answered = kinds.contains(&AnswerKind::PrinterAttributes);
    let lpd_acked = kinds
        .iter()
        .any(|kind| matches!(kind, AnswerKind::LpdAck | AnswerKind::LpdQueueState));
    let raw_greeting_has_pjl = kinds.contains(&AnswerKind::Banner)
        && obs.service_banner.to_lowercase().contains("pjl");
    let pjl_info_id_model = match answer {
        Some(AnswerContent::PjlInfoReply(id)) => id.0.trim().to_string(),
        _ => obs.pjl_info_id_model.trim().to_string(),
    };

    let body_text = obs.http_body.to_lowercase();
    let txt_model = mdns_txt_model(&obs.mdns_txt_records);
    let txt_pdl = mdns_txt_list(&obs.mdns_txt_records, &MDNS_PDL_KEYS);
    let txt_note = mdns_txt_note(&obs.mdns_txt_records);

    let mut responding = Vec::new();
    if obs.http_answered {
        if obs.web80 {
            responding.push(80);
        }
        if obs.web443 {
            responding.push(443);
        }
    }
    if obs.snmp_answered {
        responding.push(161);
    }

    // §51.17/§51.28: the tokens that actually appeared in the text this scan read, named
    // instead of hidden behind a boolean, so a contradiction can say which token it saw
    // and the card can name the vendor words it matched. Only text that was read counts.
    let identity_haystack = [
        obs.http_title.as_str(),
        obs.http_server.as_str(),
        obs.snmp_sys_descr.as_str(),
        obs.snmp_model.as_str(),
        obs.snmp_printer_name.as_str(),
        obs.snmp_hr_device_descr.as_str(),
        obs.ssdp_manufacturer.as_str(),
        obs.ssdp_model_name.as_str(),
        obs.reverse_dns_name.as_str(),
        txt_model.as_str(),
        txt_note.as_str(),
        obs.http_body.as_str(),
    ]
    .join(" ")
    .to_lowercase();

    let vendor_tokens: Vec<String> = PRINTER_MARKERS
        .iter()
        .filter(|marker| identity_haystack.contains(*marker))
        .map(|marker| marker.to_string())
        .collect();

    let non_printer_tokens: Vec<String> = NON_PRINTER_MARKERS
        .iter()
        .filter(|marker| contains_non_printer_marker(&identity_haystack, marker))
        .map(|marker| marker.to_string())
        .collect();

    Signals {
        ip: obs.ip.clone(),
        observed_at_ms: obs.observed_at_ms,
        mac_vendor: obs.mac_vendor.clone(),
        mac_address: obs.mac_address.clone(),
        open_ports: obs.open_ports.clone(),
        responding_ports: responding,
        ipp_attributes_answered,
        raw_greeting_has_pjl,
        lpd_acked,
        pjl_info_id_model,
        http_title: obs.http_title.clone(),
        http_server: obs.http_server.clone(),
        http_body_has_printer_keywords: HTTP_PRINTER_KEYWORDS
            .iter()
            .any(|keyword| body_text.contains(keyword)),
        favicon_hash: obs.favicon_hash.trim().to_string(),
        favicon_vendor: obs.favicon_vendor.trim().to_string(),
        manual_model: take_chars(obs.manual_model.trim(), 60),
        tls_common_name: obs.tls_common_name.trim().to_string(),
        tls_organization: obs.tls_organization.trim().to_string(),
        snmp_sys_descr: obs.snmp_sys_descr.clone(),
        snmp_hr_device_descr: obs.snmp_hr_device_descr.trim().to_string(),
        snmp_printer_name: obs.snmp_printer_name.clone(),
        snmp_model: obs.snmp_model.clone(),
        mdns_service_types: if obs.mdns_service_type.trim().is_empty() {
            Vec::new()
        } else {
            vec![obs.mdns_service_type.clone()]
        },
        mdns_txt_model: txt_model,
        mdns_txt_pdl: txt_pdl,
        mdns_txt_note: txt_note,
        reverse_dns_name: obs.reverse_dns_name.clone(),
        ssdp_manufacturer: obs.ssdp_manufacturer.trim().to_string(),
        ssdp_model_name: obs.ssdp_model_name.trim().to_string(),
        ssdp_device_type: obs.ssdp_device_type.trim().to_string(),
        vendor_tokens,
        non_printer_tokens,
    }
}

/// §51.2/§51.13: evaluate every signal the caller observed and return the score, the
/// band, the evidence list and any contradiction.
pub fn evaluate(signals: &Signals) -> Verdict {
    let at = signals.observed_at_ms;
    let mut evidence: Vec<Evidence> = Vec::new();

    // --- §51.4 MAC OUI: strongest signal because it exists even when the device
    // answers nothing, but on its own it never confirms a printer (§51.27).
    if !signals.mac_vendor.trim().is_empty() {
        let address = if signals.mac_address.trim().is_empty() {
            "(address not readable)"
        } else {
            signals.mac_address.trim()
        };
        evidence.push(Evidence {
            layer: Layer::MacOui,
            source: format!("MAC OUI {}", address),
            claim: format!(
                "Vendor {} owns this MAC prefix (printer vendor)",
                signals.mac_vendor
            ),
            weight: 30,
            observed_at_ms: at,
        });
    }

    // --- §51.5 open ports and response pattern: a listening port is a prior, not proof.
    let print_ports: Vec<u16> = signals
        .open_ports
        .iter()
        .copied()
        .filter(|port| PRINT_PORTS.contains(port))
        .collect();
    let print_port_answered = signals
        .responding_ports
        .iter()
        .any(|port| PRINT_PORTS.contains(port));
    let only_port_prior = !print_ports.is_empty()
        && !print_port_answered
        && !signals.ipp_attributes_answered
        && !signals.lpd_acked
        && !signals.raw_greeting_has_pjl;
    if !print_ports.is_empty() {
        evidence.push(Evidence {
            layer: Layer::Protocol,
            source: format!("TCP connect on {}", join_ports(&print_ports)),
            claim: if print_port_answered {
                "Print-range ports accept a connection and answered".to_string()
            } else {
                "Print-range ports accept a connection only (no protocol response yet)"
                    .to_string()
            },
            weight: if only_port_prior { 25 } else { 30 },
            observed_at_ms: at,
        });
    }
    if signals.ipp_attributes_answered {
        evidence.push(Evidence {
            layer: Layer::Protocol,
            source: "IPP Get-Printer-Attributes (read-only)".to_string(),
            claim: "Device answered IPP printer attributes".to_string(),
            weight: 55,
            observed_at_ms: at,
        });
    }
    if signals.lpd_acked {
        evidence.push(Evidence {
            layer: Layer::Protocol,
            source: "LPD status probe 0x03 (send queue state, short, read-only)".to_string(),
            claim: "LPD answered the queue-status probe".to_string(),
            weight: 25,
            observed_at_ms: at,
        });
    }

    // --- §51.6 banner / PJL identity.
    if signals.raw_greeting_has_pjl {
        evidence.push(Evidence {
            layer: Layer::Banner,
            source: "Passive greeting on the raw channel".to_string(),
            claim: "Greeting carried a PJL/JetDirect marker".to_string(),
            weight: 40,
            observed_at_ms: at,
        });
    }
    if !signals.pjl_info_id_model.trim().is_empty() {
        evidence.push(Evidence {
            layer: Layer::Banner,
            source: "PJL INFO ID (active verification, read-only)".to_string(),
            claim: format!(
                "Device identified itself as {}",
                signals.pjl_info_id_model.trim()
            ),
            weight: 40,
            observed_at_ms: at,
        });
    }

    // --- §51.7 HTTP identity: title, Server header, printer wording in the page.
    let title_has_model = contains_any(&signals.http_title, &PRINTER_MARKERS);
    if !signals.http_title.trim().is_empty() && title_has_model {
        evidence.push(Evidence {
            layer: Layer::Http,
            source: "HTTP page title".to_string(),
            claim: format!(
                "Title \"{}\" names a printer family",
                take_chars(signals.http_title.trim(), 60)
            ),
            weight: 18,
            observed_at_ms: at,
        });
    }
    if !signals.http_server.trim().is_empty()
        && contains_any(&signals.http_server, &PRINTER_MARKERS)
    {
        evidence.push(Evidence {
            layer: Layer::Http,
            source: "HTTP Server header".to_string(),
            claim: format!(
                "Server header \"{}\" names a printer stack",
                take_chars(signals.http_server.trim(), 60)
            ),
            weight: 12,
            observed_at_ms: at,
        });
    }
    if signals.http_body_has_printer_keywords {
        evidence.push(Evidence {
            layer: Layer::Http,
            source: "HTTP page body".to_string(),
            claim: "Page content carries printer wording".to_string(),
            weight: 10,
            observed_at_ms: at,
        });
    }
    // --- §51.7 favicon hash: an additional indicator, never the only one.
    if !signals.favicon_hash.trim().is_empty() && !signals.favicon_vendor.trim().is_empty() {
        evidence.push(Evidence {
            layer: Layer::Favicon,
            source: "Favicon hash (catalog match)".to_string(),
            claim: format!(
                "Icon hash {} matches the {} icon in the catalog",
                take_chars(signals.favicon_hash.trim(), 12),
                signals.favicon_vendor.trim()
            ),
            weight: 6,
            observed_at_ms: at,
        });
    }

    // --- §51.8 certificate subject.
    let cert_text = format!(
        "{} {}",
        signals.tls_common_name.trim(),
        signals.tls_organization.trim()
    );
    let cert_text = cert_text.trim().to_string();
    if !cert_text.is_empty() && contains_any(&cert_text, &PRINTER_MARKERS) {
        evidence.push(Evidence {
            layer: Layer::Tls,
            source: "TLS certificate subject".to_string(),
            claim: format!(
                "Certificate CN/O \"{}\" names a printer vendor or family",
                take_chars(&cert_text, 60)
            ),
            weight: 15,
            observed_at_ms: at,
        });
    }

    // --- §51.24 the model the user typed. Listed as the user's own statement, with a
    // small weight, and never worth a printer protocol that answered: the evidence list
    // says who said it.
    if !signals.manual_model.trim().is_empty() {
        evidence.push(Evidence {
            layer: Layer::UserCorrection,
            source: AR_MANUAL_SOURCE.to_string(),
            claim: format!(
                "{}{}",
                AR_MANUAL_CLAIM_PREFIX,
                take_chars(signals.manual_model.trim(), 60)
            ),
            weight: 10,
            observed_at_ms: at,
        });
    }

    // --- §51.9 SNMP identity: the most precise source.
    let snmp_identity: Vec<&str> = [
        signals.snmp_sys_descr.as_str(),
        signals.snmp_hr_device_descr.as_str(),
        signals.snmp_printer_name.as_str(),
        signals.snmp_model.as_str(),
    ]
    .iter()
    .copied()
    .filter(|value| !value.trim().is_empty())
    .collect();
    if let Some(first) = snmp_identity.first() {
        let named = snmp_identity
            .iter()
            .any(|value| contains_any(value, &PRINTER_MARKERS))
            || !signals.snmp_printer_name.trim().is_empty();
        evidence.push(Evidence {
            layer: Layer::Snmp,
            source: "SNMP sysDescr/hrDeviceDescr/prtGeneralPrinterName".to_string(),
            claim: if named {
                format!(
                    "Device reports printer identity: {}",
                    take_chars(first.trim(), 60)
                )
            } else {
                format!("Device reports SNMP identity: {}", take_chars(first.trim(), 60))
            },
            weight: if named { 30 } else { 12 },
            observed_at_ms: at,
        });
    }
    if !signals.snmp_model.trim().is_empty() {
        evidence.push(Evidence {
            layer: Layer::Snmp,
            source: "SNMP model field".to_string(),
            claim: format!(
                "Model reported as {}",
                take_chars(signals.snmp_model.trim(), 60)
            ),
            weight: 10,
            observed_at_ms: at,
        });
    }

    // --- §51.10 mDNS service types and TXT.
    let printing_types: Vec<&String> = signals
        .mdns_service_types
        .iter()
        .filter(|service| {
            let lower = service.to_lowercase();
            PRINTER_SERVICE_TYPES
                .iter()
                .any(|marker| lower.contains(marker))
        })
        .collect();
    if !printing_types.is_empty() {
        evidence.push(Evidence {
            layer: Layer::Mdns,
            source: format!("mDNS {}", join_strings(&printing_types)),
            claim: format!(
                "Device advertises printing services ({})",
                join_strings(&printing_types)
            ),
            weight: 25,
            observed_at_ms: at,
        });
    }
    if !signals.mdns_txt_pdl.is_empty() {
        // 51.10: the device states the languages it speaks. This is its own statement,
        // weaker than a probe that answered, so it is worth less than protocol evidence.
        evidence.push(Evidence {
            layer: Layer::Mdns,
            source: "mDNS TXT record (pdl)".to_string(),
            claim: format!(
                "TXT names the supported languages as {}",
                take_chars(&signals.mdns_txt_pdl.join(", "), 60)
            ),
            weight: 8,
            observed_at_ms: at,
        });
    }
    if !signals.mdns_txt_model.trim().is_empty() {
        evidence.push(Evidence {
            layer: Layer::Mdns,
            source: "mDNS TXT record".to_string(),
            claim: format!(
                "TXT names the model as {}",
                take_chars(signals.mdns_txt_model.trim(), 60)
            ),
            weight: 8,
            observed_at_ms: at,
        });
    }

    // --- §51.11 SSDP/UPnP description.
    let ssdp_type = signals.ssdp_device_type.to_lowercase();
    if ssdp_type.contains("printer") || ssdp_type.contains("print") {
        // §51.11: the device declaring urn:...:device:Printer:1 is its own statement, so
        // it reaches the candidate band on its own. It still cannot be confirmed: §51.2
        // caps a single layer below CONFIRMED_THRESHOLD, and §51.5 says a
        // self-description is identity, not a printing protocol that answered.
        evidence.push(Evidence {
            layer: Layer::Ssdp,
            source: "SSDP device description".to_string(),
            claim: format!(
                "UPnP device type {}",
                take_chars(signals.ssdp_device_type.trim(), 60)
            ),
            weight: 50,
            observed_at_ms: at,
        });
    }
    let ssdp_identity = format!(
        "{} {}",
        signals.ssdp_manufacturer.trim(),
        signals.ssdp_model_name.trim()
    );
    let ssdp_identity = ssdp_identity.trim().to_string();
    if !ssdp_identity.is_empty() && contains_any(&ssdp_identity, &PRINTER_MARKERS) {
        evidence.push(Evidence {
            layer: Layer::Ssdp,
            source: "SSDP manufacturer/modelName".to_string(),
            claim: format!("UPnP description names {}", take_chars(&ssdp_identity, 60)),
            weight: 10,
            observed_at_ms: at,
        });
    }

    // --- §51.12 naming patterns. The name source is the hostname the device answers to
    // (reverse DNS, or the mDNS hostname the device advertises), never a DHCP lease: an
    // app cannot read another host's DHCP leases without root, so the evidence says what
    // it actually used.
    if !signals.reverse_dns_name.trim().is_empty()
        && contains_any(&signals.reverse_dns_name, &PRINTER_MARKERS)
    {
        evidence.push(Evidence {
            layer: Layer::Naming,
            source: "Reverse DNS / mDNS hostname".to_string(),
            claim: format!(
                "Hostname {} follows a printer naming pattern (the name the device answers to, not a DHCP lease)",
                take_chars(signals.reverse_dns_name.trim(), 60)
            ),
            weight: 8,
            observed_at_ms: at,
        });
    }
    // 51.12: a hostname that follows one vendor's default scheme names that vendor even
    // when the device answered nothing else.
    let hostname_vendor = vendor_from_hostname(&signals.reverse_dns_name);
    if !hostname_vendor.is_empty() {
        evidence.push(Evidence {
            layer: Layer::Naming,
            source: "Vendor hostname pattern".to_string(),
            claim: format!(
                "Hostname {} follows the {} default naming scheme",
                take_chars(signals.reverse_dns_name.trim(), 60),
                hostname_vendor
            ),
            weight: 7,
            observed_at_ms: at,
        });
    }

    // --- §51.17 contradictions: a signal saying "something else" against printer signals.
    let contradiction_haystack = [
        signals.http_title.as_str(),
        signals.http_server.as_str(),
        signals.snmp_sys_descr.as_str(),
        signals.ssdp_device_type.as_str(),
        signals.reverse_dns_name.as_str(),
    ]
    .join(" ")
    .to_lowercase();

    let mut non_printer_signals: Vec<String> = signals
        .non_printer_tokens
        .iter()
        .filter(|token| !token.trim().is_empty())
        .cloned()
        .collect();
    for marker in NON_PRINTER_MARKERS.iter() {
        if contains_non_printer_marker(&contradiction_haystack, marker)
            && !non_printer_signals.iter().any(|token| token == marker)
        {
            non_printer_signals.push(marker.to_string());
        }
    }

    // 51.17: the printer side is named too, so the two signals that disagree are shown
    // together instead of one of them silently winning. Only what answered counts: a
    // vendor word in a page is not the device saying anything about itself, and letting
    // it stand on the printer side is how a page cleared a non-printer label.
    let mut printer_side: Vec<String> = Vec::new();
    if signals.ipp_attributes_answered {
        printer_side.push("IPP attributes answered".to_string());
    }
    if signals.lpd_acked {
        printer_side.push("LPD acknowledged".to_string());
    }
    if signals.raw_greeting_has_pjl {
        printer_side.push("PJL greeting on the raw channel".to_string());
    }
    if !signals.pjl_info_id_model.trim().is_empty() {
        printer_side.push(format!(
            "PJL INFO ID {}",
            take_chars(signals.pjl_info_id_model.trim(), 40)
        ));
    }
    if let Some(first) = printing_types.first() {
        printer_side.push(format!("mDNS {}", first));
    }
    if ssdp_type.contains("printer") {
        printer_side.push(format!("SSDP device type {}", take_chars(&ssdp_type, 40)));
    }
    // What builds this side is an answer, and only an answer: IPP attributes, an LPD ack, a
    // PJL greeting, a PJL INFO ID model, an mDNS printing type, an SSDP printer type. A vendor
    // word found in identity text - the page body included - stays in the evidence list as a
    // token and cannot land here. The Kotlin path that put it here is gone (4f8c79dd), so a
    // page that said "HP" no longer clears a non-printer label.
    let strong_printer_evidence = !printer_side.is_empty();

    let mut contradictions: Vec<String> = Vec::new();
    for token in &non_printer_signals {
        contradictions.push(if strong_printer_evidence {
            format!(
                "Contradiction: the identity text says \"{}\", but {} points the other way",
                token,
                printer_side[0]
            )
        } else {
            format!(
                "Contradiction: the identity text says \"{}\", and nothing on the printer side answered",
                token
            )
        });
    }

    let mut layers: Vec<Layer> = Vec::new();
    for item in &evidence {
        if !layers.contains(&item.layer) {
            layers.push(item.layer);
        }
    }
    let mut score: i32 = evidence.iter().map(|item| item.weight).sum();

    // §51.17: the contradiction is shown and the score is reduced, never silently resolved.
    if !contradictions.is_empty() {
        score -= CONTRADICTION_PENALTY * contradictions.len() as i32;
    }

    // §51.2: one layer alone is never enough for "confirmed".
    let capped_by_single_layer = layers.len() < 2;
    if capped_by_single_layer && score > MAX_SCORE_WITHOUT_CROSS_LAYER as i32 {
        score = MAX_SCORE_WITHOUT_CROSS_LAYER as i32;
    }

    // §51.27: a port prior plus a printer-vendor MAC is a candidate, never confirmed.
    let capped_by_port_prior_only = only_port_prior && !strong_printer_evidence;
    if capped_by_port_prior_only && score > MAX_SCORE_WITHOUT_CROSS_LAYER as i32 {
        score = MAX_SCORE_WITHOUT_CROSS_LAYER as i32;
    }

    // §51.8: a certificate subject is a claim by a party that has not proven who it is - the
    // handshake accepts any certificate, because printers present self-signed ones. So it can move a
    // device toward a candidate and never past one: the confirmed band needs the score WITHOUT the
    // TLS line to reach the threshold on its own.
    let tls_weight: i32 = evidence
        .iter()
        .filter(|item| item.layer == Layer::Tls)
        .map(|item| item.weight as i32)
        .sum();
    let score_without_tls = score - tls_weight;
    let capped_by_unverified_certificate = score >= CONFIRMED_THRESHOLD as i32
        && score_without_tls < CONFIRMED_THRESHOLD as i32;

    let score = score.clamp(0, 100) as u8;

    // §51.28: identified as something else, with nothing strong saying printer.
    let looks_like_non_printer = !contradictions.is_empty() && !strong_printer_evidence;

    let band = if score >= CONFIRMED_THRESHOLD
        && !capped_by_unverified_certificate
        && !looks_like_non_printer
    {
        Band::ConfirmedPrinter
    } else if score >= CANDIDATE_THRESHOLD && !looks_like_non_printer {
        Band::PrinterCandidate
    } else {
        Band::UnknownDevice
    };

    Verdict {
        confidence: score,
        band,
        evidence,
        contradictions,
        looks_like_non_printer,
    }
}

/// §51.14-§51.16: the score, the band, and the evidence it was built from.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Verdict {
    pub confidence: u8,
    pub band: Band,
    pub evidence: Vec<Evidence>,
    pub contradictions: Vec<String>,
    pub looks_like_non_printer: bool,
}

impl Verdict {
    /// §51.23: the one action this state allows - print for confirmed.
    pub fn is_confirmed_printer(&self) -> bool {
        self.band == Band::ConfirmedPrinter
    }

    /// §51.15/§51.29: active verification is the action for anything not confirmed.
    pub fn needs_active_verification(&self) -> bool {
        self.band != Band::ConfirmedPrinter
    }

    /// §51.16/§51.28: never offer to print from an unknown or non-printer device.
    pub fn may_be_offered_for_printing(&self) -> bool {
        self.band != Band::UnknownDevice && !self.looks_like_non_printer
    }

    /// §51.23: exactly one action per state - print for confirmed, verify for a
    /// candidate, ignore for an unknown or a device that is not a printer. One value, so
    /// a card can never show two buttons for the same state.
    pub fn primary_action(&self) -> DeviceAction {
        if self.looks_like_non_printer {
            DeviceAction::Ignore
        } else {
            match self.band {
                Band::ConfirmedPrinter => DeviceAction::Print,
                Band::PrinterCandidate => DeviceAction::Verify,
                Band::UnknownDevice => DeviceAction::Ignore,
            }
        }
    }
}

/// §51.29: whether a host appears in the "devices on the network" list, and in which
/// state.
///
/// The rule, in one sentence: a host that showed no sign of life at all - no ping
/// answer, no open port, no service hint, no evidence - is not listed, because nothing
/// was observed to list; anything that answered in any way is listed with the state its
/// own evidence supports, and an unknown device is listed as unknown rather than hidden
/// or promoted.
pub fn listing_for(verdict: &Verdict, has_sign_of_life: bool) -> DeviceListing {
    if !has_sign_of_life && verdict.evidence.is_empty() {
        return DeviceListing::Hidden;
    }
    if verdict.looks_like_non_printer {
        return DeviceListing::ListedUnknown;
    }
    match verdict.band {
        Band::ConfirmedPrinter => DeviceListing::ListedConfirmed,
        Band::PrinterCandidate => DeviceListing::ListedCandidate,
        Band::UnknownDevice => DeviceListing::ListedUnknown,
    }
}

/// 51.12: the vendor a hostname names, or "" when it names none.
pub fn vendor_from_hostname(hostname: &str) -> String {
    let host = hostname
        .trim()
        .to_lowercase()
        .split('.')
        .next()
        .unwrap_or("")
        .to_string();
    if host.trim().is_empty() {
        return String::new();
    }
    for (vendor, markers) in VENDOR_HOSTNAME_PATTERNS.iter() {
        for marker in markers.iter() {
            if host.starts_with(marker) || host.contains(&format!("-{}", marker)) {
                return (*vendor).to_string();
            }
        }
    }
    String::new()
}

fn contains_any(text: &str, markers: &[&str]) -> bool {
    if text.trim().is_empty() {
        return false;
    }
    let lower = text.to_lowercase();
    markers
        .iter()
        .any(|marker| !marker.is_empty() && lower.contains(marker))
}

/// §51.17/§51.28: a non-printer marker counts only as a whole word.
///
/// The markers are short words ("nas", "switch", "dvr", "router"), so a plain substring
/// test reads "Nashville Public Library" as a NAS and "switchboard" as a network switch.
/// That produced a contradiction out of nothing, and a contradiction is what pushes a
/// real printer down to "not a printer" (§51.28). A marker matches when neither
/// neighbour is a letter or a digit, so "NAS", "nas-server" and "Synology NAS DS920+"
/// still match while "nashville", "switchboard" and "gatewayside" do not.
pub fn contains_non_printer_marker(text: &str, marker: &str) -> bool {
    if text.trim().is_empty() || marker.trim().is_empty() {
        return false;
    }
    let haystack: Vec<char> = text.to_lowercase().chars().collect();
    let needle: Vec<char> = marker.to_lowercase().chars().collect();
    if needle.len() > haystack.len() {
        return false;
    }
    let last_start = haystack.len() - needle.len();
    let mut start = 0usize;
    while start <= last_start {
        if haystack[start..start + needle.len()] == needle[..] {
            let before = if start == 0 {
                None
            } else {
                Some(haystack[start - 1])
            };
            let after_index = start + needle.len();
            let after = if after_index >= haystack.len() {
                None
            } else {
                Some(haystack[after_index])
            };
            if !is_word_char(before) && !is_word_char(after) {
                return true;
            }
        }
        start += 1;
    }
    false
}

fn is_word_char(character: Option<char>) -> bool {
    matches!(character, Some(c) if c.is_alphanumeric())
}

fn take_chars(value: &str, limit: usize) -> String {
    value.chars().take(limit).collect()
}

fn join_ports(ports: &[u16]) -> String {
    ports
        .iter()
        .map(|port| port.to_string())
        .collect::<Vec<String>>()
        .join(",")
}

fn join_strings(values: &[&String]) -> String {
    values
        .iter()
        .map(|value| (*value).clone())
        .collect::<Vec<String>>()
        .join(",")
}

fn mdns_txt_value(records: &[String], keys: &[&str]) -> Option<String> {
    for record in records {
        let key = record.split('=').next().unwrap_or("").trim().to_lowercase();
        if keys.contains(&key.as_str()) {
            let value = record.splitn(2, '=').nth(1).unwrap_or("").trim().to_string();
            if value.is_empty() {
                return None;
            }
            return Some(value);
        }
    }
    None
}

fn mdns_txt_model(records: &[String]) -> String {
    for record in records {
        let key = record.split('=').next().unwrap_or("").trim().to_lowercase();
        let value = record.splitn(2, '=').nth(1).unwrap_or("").trim().to_string();
        if !value.is_empty() && MDNS_MODEL_KEYS.contains(&key.as_str()) {
            return value;
        }
    }
    String::new()
}

fn mdns_txt_list(records: &[String], keys: &[&str]) -> Vec<String> {
    match mdns_txt_value(records, keys) {
        Some(value) => value
            .split(',')
            .map(|item| item.trim().to_string())
            .filter(|item| !item.is_empty())
            .collect(),
        None => Vec::new(),
    }
}

fn mdns_txt_note(records: &[String]) -> String {
    mdns_txt_value(records, &MDNS_NOTE_KEYS).unwrap_or_default()
}

// ---------------------------------------------------------------------------
// The stored form
// ---------------------------------------------------------------------------

/// The version of the stored verdict format this writer produces.
///
/// Rows written before the field existed carry no version and are version 1 by
/// implication: they are read by the same lenient scanner that reads these, and the
/// field is additive so an old row still reads. A change that is not additive bumps
/// this, and the reader is expected to refuse a version it does not know rather than
/// guess at the fields.
pub const STORED_FORMAT_VERSION: u32 = 2;

/// §51.3/§51.22: the evidence is stored in the printer profile with its source and time,
/// so it can be shown on request and never re-collected blindly.
///
/// The bytes are the Kotlin writer's, character for character, with the format version
/// added as the first key. That is deliberate and it is the owner's ruling: rows already
/// exist on phones, they are read back with regexes rather than a parser, and a writer
/// that improves the format makes every stored row unreadable unless the reader handles
/// both. One thing does differ from the Kotlin bytes: the tab is escaped, where Kotlin
/// wrote it raw and produced invalid JSON. That fix was ordered separately and it is the
/// only difference; the reader takes both, because both are on phones now.
pub fn stored_verdict_json(verdict: &Verdict) -> String {
    let mut out = String::with_capacity(512);
    out.push_str("{\"formatVersion\":");
    out.push_str(&STORED_FORMAT_VERSION.to_string());
    out.push_str(",\"confidence\":");
    out.push_str(&verdict.confidence.to_string());
    out.push_str(",\"band\":\"");
    out.push_str(verdict.band.stored_name());
    out.push_str("\",\"label\":\"");
    out.push_str(&escape_json(stored_label(verdict)));
    out.push_str("\",\"evidence\":[");
    for (index, item) in verdict.evidence.iter().enumerate() {
        if index > 0 {
            out.push(',');
        }
        out.push_str("{\"layer\":\"");
        out.push_str(&escape_json(item.layer.stored_name()));
        out.push_str("\",\"specRow\":\"");
        out.push_str(&escape_json(item.layer.spec_row()));
        out.push_str("\",\"source\":\"");
        out.push_str(&escape_json(&item.source));
        out.push_str("\",\"claim\":\"");
        out.push_str(&escape_json(&item.claim));
        out.push_str("\",\"weight\":");
        out.push_str(&item.weight.to_string());
        out.push_str(",\"observedAtMs\":");
        out.push_str(&item.observed_at_ms.to_string());
        out.push('}');
    }
    out.push_str("],\"contradictions\":[");
    for (index, item) in verdict.contradictions.iter().enumerate() {
        if index > 0 {
            out.push(',');
        }
        out.push('"');
        out.push_str(&escape_json(item));
        out.push('"');
    }
    out.push_str("]}");
    out
}

/// §51.21/§51.28: the label stored with the row. A device identified as something else
/// reads as "not a printer" whatever its band says.
pub fn stored_label(verdict: &Verdict) -> &'static str {
    if verdict.looks_like_non_printer {
        AR_NOT_A_PRINTER
    } else {
        verdict.band.arabic_label()
    }
}

/// The Kotlin encoder, with one deliberate change: a tab, and every other control
/// character, is written as a JSON escape. Kotlin wrote the tab raw, which made the stored
/// row invalid JSON; a strict parser refused a row we had written ourselves. Everything
/// else is unchanged - backslash first, then the quote, then a newline or a carriage
/// return each become one space, which is the Kotlin rule for line breaks and stays.
fn escape_json(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for character in value.chars() {
        match character {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\n' => out.push(' '),
            '\r' => out.push(' '),
            '\t' => out.push_str("\\t"),
            other if (other as u32) < 0x20 => {
                out.push_str(&format!("\\u{:04x}", other as u32));
            }
            other => out.push(other),
        }
    }
    out
}


// ===========================================================================
// §51.22/§51.24/§51.3: the stored verdict, the user's correction, the card
// lines and the two verification merges. These are the rest of what
// DiscoveryFingerprint.kt decided; the port keeps every rule, including the
// stored-JSON shapes, so rows already on phones read back unchanged.
// ===========================================================================

/// §51.24: the user's own correction of a device, kept on this phone.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserCorrection {
    pub band: Band,
    pub corrected_at_ms: i64,
}

/// §51.15: what one active verification found. `answered` says something replied;
/// `proven` says the reply was a printer protocol (the adaptive probe's own verdict),
/// which is the only thing that may change a classification. An open port that never
/// answered is not proof.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VerificationAnswer {
    pub port: u16,
    pub answered: bool,
    pub proven: bool,
    pub protocol: String,
}

/// §51.20: one verification attempt as the profile stores it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProbeRecord {
    pub kind: String,
    pub attempt: i32,
    pub result: String,
    pub duration_ms: i64,
}

/// §51.22: one row of the "why did this show up" list. The read time is formatted by
/// the caller, because the date is shown in the phone's own time zone.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExplanationRow {
    pub claim: String,
    pub source: String,
    pub weight: i32,
    pub read_at_ms: i64,
}

/// §51.14: the label shown for a band. A device identified as something else reads as
/// "not a printer" whatever its band says.
pub fn band_label(verdict: &Verdict) -> &'static str {
    stored_label(verdict)
}

fn layer_count(evidence: &[Evidence]) -> usize {
    let mut layers: Vec<Layer> = Vec::new();
    for item in evidence {
        if !layers.contains(&item.layer) {
            layers.push(item.layer);
        }
    }
    layers.len()
}

/// §51.21: one short line for the device card.
pub fn summary_line(verdict: &Verdict) -> String {
    let base = format!(
        "{} — ثقة {}% من {} إشارة مستقلة",
        band_label(verdict),
        verdict.confidence,
        layer_count(&verdict.evidence)
    );
    if verdict.contradictions.is_empty() {
        base
    } else {
        format!("{} (تعارض: {})", base, verdict.contradictions.len())
    }
}

/// §51.22: the line above the evidence list, in the spec's own words.
pub fn explain_headline(verdict: &Verdict) -> String {
    format!(
        "{} — ظهر بسبب {} دليل من {} طبقة",
        band_label(verdict),
        verdict.evidence.len(),
        layer_count(&verdict.evidence)
    )
}

/// §51.22: the explanation rows, heaviest first, and the contradictions that came with
/// them. The caller formats each read time in the phone's time zone.
pub fn explain_classification(verdict: &Verdict) -> (String, Vec<ExplanationRow>, Vec<String>) {
    let mut items: Vec<&Evidence> = verdict.evidence.iter().collect();
    items.sort_by(|left, right| {
        right
            .weight
            .cmp(&left.weight)
            .then_with(|| left.observed_at_ms.cmp(&right.observed_at_ms))
    });
    let rows = items
        .into_iter()
        .map(|item| ExplanationRow {
            claim: item.claim.clone(),
            source: item.source.clone(),
            weight: item.weight,
            read_at_ms: item.observed_at_ms,
        })
        .collect();
    (
        explain_headline(verdict),
        rows,
        verdict.contradictions.clone(),
    )
}

/// §51.3/§51.22: the evidence text a profile stores, in the shape the Kotlin writer
/// wrote it: no format version, and the one escape change - a tab is escaped, not raw, so
/// the row is valid JSON.
pub fn evidence_json(verdict: &Verdict) -> String {
    let items: Vec<String> = verdict
        .evidence
        .iter()
        .map(|item| {
            format!(
                "{{\"layer\":\"{}\",\"specRow\":\"{}\",\"source\":\"{}\",\"claim\":\"{}\",\"weight\":{},\"observedAtMs\":{}}}",
                escape_json(item.layer.stored_name()),
                escape_json(item.layer.spec_row()),
                escape_json(&item.source),
                escape_json(&item.claim),
                item.weight,
                item.observed_at_ms
            )
        })
        .collect();
    let conflicts: Vec<String> = verdict
        .contradictions
        .iter()
        .map(|item| format!("\"{}\"", escape_json(item)))
        .collect();
    format!(
        "{{\"confidence\":{},\"band\":\"{}\",\"label\":\"{}\",\"evidence\":[{}],\"contradictions\":[{}]}}",
        verdict.confidence,
        verdict.band.stored_name(),
        escape_json(band_label(verdict)),
        items.join(","),
        conflicts.join(",")
    )
}

/// §51.20: the result and duration of every verification attempt is stored with the
/// evidence, so it survives a restart. Nothing is added when no probe ran, and an
/// existing "probes" array is never appended to twice.
pub fn with_probe_records(json: &str, records: &[ProbeRecord]) -> String {
    if records.is_empty() || !json.ends_with('}') || json.contains("\"probes\":") {
        return json.to_string();
    }
    let items: Vec<String> = records
        .iter()
        .map(|record| {
            format!(
                "{{\"kind\":\"{}\",\"attempt\":{},\"result\":\"{}\",\"durationMs\":{}}}",
                escape_json(&record.kind),
                record.attempt,
                escape_json(&record.result),
                record.duration_ms
            )
        })
        .collect();
    let mut out = json[..json.len() - 1].to_string();
    out.push_str(",\"probes\":[");
    out.push_str(&items.join(","));
    out.push_str("]}");
    out
}

/// One stored evidence entry, in the exact shape [`evidence_json`] writes. Escaped
/// characters are allowed inside the strings, so a claim carrying a quote still parses.
fn evidence_item_regex() -> &'static Regex {
    static ITEM: OnceLock<Regex> = OnceLock::new();
    ITEM.get_or_init(|| {
        Regex::new(
            r#"\{"layer":"((?:[^"\\]|\\.)*)","specRow":"((?:[^"\\]|\\.)*)","source":"((?:[^"\\]|\\.)*)","claim":"((?:[^"\\]|\\.)*)","weight":(-?\d+),"observedAtMs":(\d+)\}"#,
        )
        .expect("the stored evidence pattern compiles")
    })
}

fn stored_confidence_regex() -> &'static Regex {
    static CONFIDENCE: OnceLock<Regex> = OnceLock::new();
    CONFIDENCE.get_or_init(|| Regex::new(r#""confidence":(\d+)"#).expect("pattern compiles"))
}

fn stored_contradictions_regex() -> &'static Regex {
    static CONTRADICTIONS: OnceLock<Regex> = OnceLock::new();
    CONTRADICTIONS.get_or_init(|| {
        Regex::new(r#""contradictions":\[((?:"(?:[^"\\]|\\.)*",?)*)\]"#).expect("pattern compiles")
    })
}

fn stored_string_regex() -> &'static Regex {
    static STRING: OnceLock<Regex> = OnceLock::new();
    STRING.get_or_init(|| Regex::new(r#""((?:[^"\\]|\\.)*)""#).expect("pattern compiles"))
}

/// The Kotlin reader's unescape: a backslash and the character after it become that
/// character, nothing else is touched.
/// Reads back what `escape_json` writes: `\t` is a tab, `\uXXXX` is the character it
/// names, `\\` is one backslash, `\"` is a quote, and any other escaped character is
/// itself. A raw tab - what the Kotlin writer left in every row already on a phone - is
/// not escaped at all, so it comes through as the tab it is.
fn unescape_json(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    let mut characters = value.chars();
    while let Some(character) = characters.next() {
        if character != '\\' {
            out.push(character);
            continue;
        }
        match characters.next() {
            Some('t') => out.push('\t'),
            Some('n') => out.push('\n'),
            Some('r') => out.push('\r'),
            Some('u') => {
                let digits: String = characters.by_ref().take(4).collect();
                match u32::from_str_radix(&digits, 16).ok().and_then(char::from_u32) {
                    Some(decoded) => out.push(decoded),
                    None => {
                        out.push_str("\\u");
                        out.push_str(&digits);
                    }
                }
            }
            Some(other) => out.push(other),
            None => out.push('\\'),
        }
    }
    out
}

/// The layer a stored name means, or `None` when this build does not know it. An
/// unknown layer is skipped, never guessed at.
fn layer_from_stored_name(name: &str) -> Option<Layer> {
    const ALL: [Layer; 11] = [
        Layer::MacOui,
        Layer::Protocol,
        Layer::Banner,
        Layer::Http,
        Layer::Tls,
        Layer::Snmp,
        Layer::Mdns,
        Layer::Ssdp,
        Layer::Naming,
        Layer::Favicon,
        Layer::UserCorrection,
    ];
    ALL.into_iter().find(|layer| layer.stored_name() == name)
}

/// §51.14-§51.16: the band a stored row carries, or `None` when it carries none.
///
/// Read with the same regex the Kotlin readers use, not a JSON parser: rows already on
/// phones carry a raw tab inside a string, which a strict parser refuses, and those rows
/// must keep reading.
pub fn band_of(json: &str) -> Option<Band> {
    for (needle, band) in [
        ("\"band\":\"CONFIRMED_PRINTER\"", Band::ConfirmedPrinter),
        ("\"band\":\"PRINTER_CANDIDATE\"", Band::PrinterCandidate),
        ("\"band\":\"UNKNOWN_DEVICE\"", Band::UnknownDevice),
    ] {
        if json.contains(needle) {
            return Some(band);
        }
    }
    None
}

/// §51.22: the verdict a profile stored with [`evidence_json`] or
/// [`stored_verdict_json`], read back. Returns `None` when the profile holds no stored
/// verdict (no band), so the caller says "no stored evidence" and nothing is invented.
pub fn read_stored_verdict(json: &str) -> Option<Verdict> {
    let band = band_of(json)?;
    let mut evidence = Vec::new();
    for capture in evidence_item_regex().captures_iter(json) {
        let layer = match layer_from_stored_name(&capture[1]) {
            Some(layer) => layer,
            None => continue,
        };
        let weight = match capture[5].parse::<i32>() {
            Ok(weight) => weight,
            Err(_) => continue,
        };
        let observed_at_ms = match capture[6].parse::<i64>() {
            Ok(at) => at,
            Err(_) => continue,
        };
        evidence.push(Evidence {
            layer,
            source: unescape_json(&capture[3]),
            claim: unescape_json(&capture[4]),
            weight,
            observed_at_ms,
        });
    }
    let confidence = stored_confidence_regex()
        .captures(json)
        .and_then(|capture| capture[1].parse::<u8>().ok())
        .unwrap_or(0)
        .min(100);
    let contradictions = stored_contradictions_regex()
        .captures(json)
        .map(|capture| {
            stored_string_regex()
                .captures_iter(&capture[1])
                .map(|item| unescape_json(&item[1]))
                .collect::<Vec<String>>()
        })
        .unwrap_or_default();
    Some(Verdict {
        confidence,
        band,
        evidence,
        contradictions,
        looks_like_non_printer: json.contains("\"label\":\"ليس طابعة\""),
    })
}

/// §51.3: the earliest time each (layer, claim) pair was read, out of a stored verdict.
fn evidence_times(json: &str) -> Vec<((String, String), i64)> {
    let mut times: Vec<((String, String), i64)> = Vec::new();
    for capture in evidence_item_regex().captures_iter(json) {
        let read = match capture[6].parse::<i64>() {
            Ok(read) => read,
            Err(_) => continue,
        };
        let key = (capture[1].to_string(), capture[4].to_string());
        match times.iter_mut().find(|(known, _)| *known == key) {
            Some((_, known)) => {
                if read < *known {
                    *known = read;
                }
            }
            None => times.push((key, read)),
        }
    }
    times
}

/// §51.3: a fact already recorded in the profile keeps the time it was first read, so
/// the next scan does not present an old observation as a new one. Only the read time is
/// carried; every other field comes from the fresh scan, so a claim that changed still
/// changes.
pub fn carry_forward_json(previous: &str, fresh: &str) -> String {
    if fresh.trim().is_empty() {
        return previous.to_string();
    }
    if previous.trim().is_empty() {
        return fresh.to_string();
    }
    let earlier = evidence_times(previous);
    if earlier.is_empty() {
        return fresh.to_string();
    }
    let mut merged = fresh.to_string();
    for capture in evidence_item_regex().captures_iter(fresh) {
        let key = (capture[1].to_string(), capture[4].to_string());
        let first_read = match earlier.iter().find(|(known, _)| *known == key) {
            Some((_, read)) => *read,
            None => continue,
        };
        let fresh_read = match capture[6].parse::<i64>() {
            Ok(read) => read,
            Err(_) => continue,
        };
        if first_read < fresh_read {
            let whole = capture[0].to_string();
            let replaced = whole.replace(
                &format!("\"observedAtMs\":{}", fresh_read),
                &format!("\"observedAtMs\":{}", first_read),
            );
            merged = merged.replacen(&whole, &replaced, 1);
        }
    }
    merged
}

/// §51.24: the band a kind label names, or `None` when it names none.
pub fn correction_band(kind_label: &str) -> Option<Band> {
    let trimmed = kind_label.trim();
    [
        Band::ConfirmedPrinter,
        Band::PrinterCandidate,
        Band::UnknownDevice,
    ]
    .into_iter()
    .find(|band| band.arabic_label() == trimmed)
}

/// §51.24: the correction a stored row carries, or `None` when nothing usable was saved.
/// A label outside the three bands, or a missing date, is not a correction - it is
/// ignored rather than turned into an override the user never made.
pub fn stored_correction(kind_label: &str, corrected_at_ms: i64) -> Option<UserCorrection> {
    let band = correction_band(kind_label)?;
    if corrected_at_ms <= 0 {
        return None;
    }
    Some(UserCorrection {
        band,
        corrected_at_ms,
    })
}

/// §51.24: the user's correction wins the band, raises the score to that band's floor and
/// is listed as its own evidence with the date it was made. Nothing is invented: the
/// other evidence stays exactly as it was collected.
pub fn apply_user_correction(verdict: &Verdict, correction: &UserCorrection) -> Verdict {
    let band = correction.band;
    let floor = match band {
        Band::ConfirmedPrinter => CONFIRMED_THRESHOLD as i32,
        Band::PrinterCandidate => CANDIDATE_THRESHOLD as i32,
        Band::UnknownDevice => 0,
    };
    let mut evidence = verdict.evidence.clone();
    evidence.push(Evidence {
        layer: Layer::UserCorrection,
        source: "تصحيح المستخدم".to_string(),
        claim: format!("المستخدم صنّف هذا الجهاز: {}", band.arabic_label()),
        weight: floor,
        observed_at_ms: correction.corrected_at_ms,
    });
    // The score follows the band the user chose, so the two never disagree: a correction
    // to "unknown" also drops the score below the candidate line.
    let confidence = match band {
        Band::ConfirmedPrinter => verdict.confidence.max(CONFIRMED_THRESHOLD),
        Band::PrinterCandidate => verdict
            .confidence
            .max(CANDIDATE_THRESHOLD)
            .min(CONFIRMED_THRESHOLD - 1),
        Band::UnknownDevice => verdict.confidence.min(CANDIDATE_THRESHOLD - 1),
    };
    Verdict {
        confidence,
        band,
        evidence,
        contradictions: verdict.contradictions.clone(),
        looks_like_non_printer: if band == Band::ConfirmedPrinter {
            false
        } else {
            verdict.looks_like_non_printer
        },
    }
}

/// §51.24: the card line that carries the correction and its date. The date text is the
/// caller's, because it is shown in the phone's own time zone.
pub fn correction_summary_line(correction: &UserCorrection, date_text: &str) -> String {
    format!(
        "{} — تصحيح المستخدم بتاريخ {}",
        correction.band.arabic_label(),
        date_text
    )
}

/// §51.24/§51.22: the card line for a corrected row, or "" when the row carries no
/// usable correction, so the caller keeps its own line.
pub fn corrected_summary_line(kind_label: &str, corrected_at_ms: i64, date_text: &str) -> String {
    match stored_correction(kind_label, corrected_at_ms) {
        Some(correction) => correction_summary_line(&correction, date_text),
        None => String::new(),
    }
}

/// §51.21: the band a row is shown with. A correction the user made by hand outranks the
/// machine verdict (§51.24); with neither there is no band, and the card shows nothing
/// rather than guessing a confidence.
pub fn band_for_row(kind_label: &str, corrected_at_ms: i64, json: &str) -> Option<Band> {
    match stored_correction(kind_label, corrected_at_ms) {
        Some(correction) => Some(correction.band),
        None => band_of(json),
    }
}

/// The source prefix an active-verification evidence line carries.
const VERIFICATION_SOURCE_PREFIX: &str = "Active verification";
/// The claim a "connection only" port prior carries; a verified answer replaces it.
const PORT_ONLY_CLAIM_PREFIX: &str = "Print-range ports accept a connection only";

fn band_for_score(score: u8) -> Band {
    if score >= CONFIRMED_THRESHOLD {
        Band::ConfirmedPrinter
    } else if score >= CANDIDATE_THRESHOLD {
        Band::PrinterCandidate
    } else {
        Band::UnknownDevice
    }
}

/// §51.2/§51.17: the score of an evidence list, with the contradiction penalty and the
/// single-layer cap applied exactly as [`evaluate`] applies them.
fn score_evidence(evidence: &[Evidence], contradictions: &[String]) -> u8 {
    let mut score: i32 = evidence.iter().map(|item| item.weight).sum();
    score -= CONTRADICTION_PENALTY * contradictions.len() as i32;
    if layer_count(evidence) < 2 && score > MAX_SCORE_WITHOUT_CROSS_LAYER as i32 {
        score = MAX_SCORE_WITHOUT_CROSS_LAYER as i32;
    }
    score.clamp(0, 100) as u8
}

/// Copies the stored "probes" array onto a freshly written verdict, when there is one.
fn keep_probes(from: &str, mut json: String) -> String {
    if let Some(at) = from.rfind("\"probes\":[") {
        if from.ends_with('}') && json.ends_with('}') {
            json.truncate(json.len() - 1);
            json.push(',');
            json.push_str(&from[at..]);
        }
    }
    json
}

/// §51.15: the evidence text a profile should store after a verification, with the band
/// re-evaluated from the whole evidence list, never from the probe's own confidence
/// number. Not proven: the stored text comes back unchanged. Proven: one protocol line is
/// added with this attempt's source and time, replacing the "connection only" port line,
/// because the answer is what that port prior was waiting for.
pub fn apply_verification(
    stored_json: &str,
    answer: &VerificationAnswer,
    observed_at_ms: i64,
) -> String {
    if !answer.proven {
        return stored_json.to_string();
    }
    let base = read_stored_verdict(stored_json);
    let kept: Vec<Evidence> = base
        .as_ref()
        .map(|verdict| {
            verdict
                .evidence
                .iter()
                .filter(|item| {
                    !(item.layer == Layer::Protocol
                        && item.claim.starts_with(PORT_ONLY_CLAIM_PREFIX))
                })
                .cloned()
                .collect()
        })
        .unwrap_or_default();
    let protocol = if answer.protocol.trim().is_empty() {
        "printer protocol".to_string()
    } else {
        answer.protocol.trim().to_string()
    };
    let weight = match protocol.to_uppercase().as_str() {
        "IPP" | "IPPS" => 55,
        "LPD" => 25,
        _ => 30,
    };
    let mut evidence = kept;
    evidence.push(Evidence {
        layer: Layer::Protocol,
        source: format!(
            "Active verification: read-only adaptive probe on port {}",
            answer.port
        ),
        claim: format!("Device answered the verification probe as {}", protocol),
        weight,
        observed_at_ms,
    });
    let contradictions = base
        .as_ref()
        .map(|verdict| verdict.contradictions.clone())
        .unwrap_or_default();
    let score = score_evidence(&evidence, &contradictions);
    let verdict = Verdict {
        confidence: score,
        band: band_for_score(score),
        evidence,
        contradictions,
        looks_like_non_printer: false,
    };
    let json = keep_probes(stored_json, evidence_json(&verdict));
    carry_forward_json(stored_json, &json)
}

/// §51.15/§51.3: what a profile stores when a fresh scan replaces the stored evidence.
/// An "Active verification" line is kept with its original source and time, and the band
/// is re-evaluated over the combined evidence, so the device does not read as unproven
/// again at the next scan.
pub fn merge_scan_keeping_verification(previous_json: &str, fresh_json: &str) -> String {
    let carried = carry_forward_json(previous_json, fresh_json);
    if fresh_json.trim().is_empty() || previous_json.trim().is_empty() {
        return carried;
    }
    let previous = match read_stored_verdict(previous_json) {
        Some(verdict) => verdict,
        None => return carried,
    };
    let fresh = match read_stored_verdict(fresh_json) {
        Some(verdict) => verdict,
        None => return carried,
    };
    let verified: Vec<Evidence> = previous
        .evidence
        .iter()
        .filter(|item| item.source.starts_with(VERIFICATION_SOURCE_PREFIX))
        .cloned()
        .collect();
    if verified.is_empty() {
        return carried;
    }
    let fresh_proved_protocol = fresh.evidence.iter().any(|item| {
        item.layer == Layer::Protocol
            && !item.source.is_empty()
            && !item.source.starts_with("TCP connect")
            && !item.source.starts_with(VERIFICATION_SOURCE_PREFIX)
    });
    if fresh_proved_protocol {
        return carried;
    }
    let mut evidence: Vec<Evidence> = fresh
        .evidence
        .iter()
        .filter(|item| {
            !(item.layer == Layer::Protocol && item.claim.starts_with(PORT_ONLY_CLAIM_PREFIX))
        })
        .cloned()
        .collect();
    evidence.extend(verified);
    let score = score_evidence(&evidence, &fresh.contradictions);
    let verdict = Verdict {
        confidence: score,
        band: band_for_score(score),
        evidence,
        contradictions: fresh.contradictions.clone(),
        looks_like_non_printer: false,
    };
    let json = keep_probes(fresh_json, evidence_json(&verdict));
    carry_forward_json(previous_json, &json)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::discovery::adaptive_probe::LpdQueueState;

    const AT: i64 = 1_764_000_000_000;

    fn signals(open_ports: &[u16]) -> Signals {
        Signals {
            ip: "192.168.1.20".to_string(),
            observed_at_ms: AT,
            open_ports: open_ports.to_vec(),
            ..Default::default()
        }
    }

    fn probe(answer: Option<AnswerContent>) -> Observation {
        Observation {
            ip: "192.168.1.20".to_string(),
            observed_at_ms: AT,
            answer,
            ..Default::default()
        }
    }

    // -----------------------------------------------------------------------
    // The signals are read from the answer content, not from a protocol word
    // and a confidence number.
    // -----------------------------------------------------------------------

    #[test]
    fn s51_5_ipp_attributes_answer_is_adopted() {
        let observation = probe(AnswerContent::printer_attributes(
            Some("OfficeJet Pro 9010".to_string()),
            None,
        ));
        let built = signals_from_probe(&observation);
        assert!(built.ipp_attributes_answered);
        assert!(!built.lpd_acked);
        assert!(!built.raw_greeting_has_pjl);
    }

    #[test]
    fn s51_5_a_status_only_ipp_answer_is_not_adopted() {
        // The seam doc 12 names: the Kotlin turned the word "ipp" at confidence 60 or
        // more into "the device answered IPP printer attributes". A status line is IPP
        // answering, and it says nothing about a printer.
        let observation = probe(Some(AnswerContent::IppStatusOnly(0)));
        let built = signals_from_probe(&observation);
        assert!(
            !built.ipp_attributes_answered,
            "an IPP status line is not printer attributes"
        );
        assert_eq!(evaluate(&built).band, Band::UnknownDevice);
    }

    #[test]
    fn s51_5_no_answer_at_all_is_not_a_no() {
        // Nothing decoded: every protocol signal stays false and the model stays empty.
        // An absent answer is not a claim of absence.
        let mut observation = probe(None);
        observation.open_ports = vec![9100];
        let built = signals_from_probe(&observation);
        assert!(!built.ipp_attributes_answered);
        assert!(!built.lpd_acked);
        assert!(!built.raw_greeting_has_pjl);
        assert!(built.pjl_info_id_model.is_empty());
    }

    #[test]
    fn s51_18_the_lpd_evidence_names_the_operation_the_probe_writes() {
        // §51.18: verification may send only queries that produce no printing. The LPD probe
        // writes RFC 1179 op 03 (send queue state, short) - never op 01, which is "print any
        // waiting jobs" - and adaptive_probe's is_lpd_probe accepts only 03 and 04. The evidence
        // line is what a user reads in the "why did this appear" panel, so it has to name the op
        // that actually went on the wire. This label used to read "0x01 (read-only)", which names
        // the one LPD operation the ladder refuses to send: the wire was right and the label
        // contradicted it, which is the worst kind of defect to leave in an evidence panel.
        let built = signals_from_probe(&probe(Some(AnswerContent::LpdAck(0))));
        assert!(built.lpd_acked);
        let verdict = evaluate(&built);
        let lpd_source = verdict
            .evidence
            .iter()
            .map(|item| item.source.clone())
            .find(|source| source.contains("LPD"))
            .expect("an LPD answer leaves an evidence line");
        assert!(
            lpd_source.contains("0x03"),
            "the evidence must name the op the probe writes: {lpd_source}"
        );
        assert!(
            !lpd_source.contains("0x01"),
            "0x01 is print-any-waiting-jobs, the one op the ladder forbids: {lpd_source}"
        );
    }

    #[test]
    fn s51_5_an_lpd_ack_and_a_queue_state_are_both_the_lpd_answer() {
        let ack = signals_from_probe(&probe(Some(AnswerContent::LpdAck(0))));
        assert!(ack.lpd_acked);
        let queue = signals_from_probe(&probe(Some(AnswerContent::LpdQueueState(LpdQueueState {
            queue: Some("lp".to_string()),
            job_lines: 0,
        }))));
        assert!(queue.lpd_acked);
    }

    #[test]
    fn s51_6_a_pjl_greeting_on_the_raw_channel_is_banner_evidence() {
        let mut observation = probe(Some(AnswerContent::Banner));
        observation.service_banner = "@PJL INFO ID\r\nHP LaserJet M404dn".to_string();
        assert!(signals_from_probe(&observation).raw_greeting_has_pjl);
    }

    #[test]
    fn s51_6_a_banner_without_a_pjl_marker_is_not_pjl_evidence() {
        let mut observation = probe(Some(AnswerContent::Banner));
        observation.service_banner = "220 FTP server ready".to_string();
        assert!(!signals_from_probe(&observation).raw_greeting_has_pjl);
    }

    #[test]
    fn s51_6_the_model_the_device_stated_comes_from_the_answer() {
        let observation = probe(AnswerContent::pjl_info_id("  HP LaserJet M404dn ".to_string()));
        assert_eq!(
            signals_from_probe(&observation).pjl_info_id_model,
            "HP LaserJet M404dn"
        );
    }

    #[test]
    fn s51_7_http_answer_marks_the_port_that_answered() {
        let mut observation = probe(None);
        observation.http_answered = true;
        observation.web80 = true;
        observation.snmp_answered = true;
        let built = signals_from_probe(&observation);
        assert!(built.responding_ports.contains(&80));
        assert!(built.responding_ports.contains(&161));
        assert!(!built.responding_ports.contains(&9100));
    }

    #[test]
    fn s51_7_printer_wording_in_the_body_is_detected() {
        let mut observation = probe(None);
        observation.http_body = "Welcome to the LaserJet web console".to_string();
        assert!(signals_from_probe(&observation).http_body_has_printer_keywords);
        observation.http_body = "Welcome to your new router".to_string();
        assert!(!signals_from_probe(&observation).http_body_has_printer_keywords);
    }

    #[test]
    fn s51_10_mdns_txt_carries_the_model() {
        let mut observation = probe(None);
        observation.mdns_txt_records = vec![
            "rp=/ipp/print".to_string(),
            "ty=HP LaserJet M404dn".to_string(),
        ];
        assert_eq!(
            signals_from_probe(&observation).mdns_txt_model,
            "HP LaserJet M404dn"
        );
    }

    #[test]
    fn s51_10_mdns_txt_carries_the_pdl_list() {
        let mut observation = probe(None);
        observation.mdns_txt_records =
            vec!["pdl=application/postscript,image/urf".to_string()];
        assert_eq!(
            signals_from_probe(&observation).mdns_txt_pdl,
            vec![
                "application/postscript".to_string(),
                "image/urf".to_string()
            ]
        );
    }

    #[test]
    fn s51_17_the_tokens_named_are_the_ones_the_text_carried() {
        let mut observation = probe(None);
        observation.http_title = "HP LaserJet Pro M428".to_string();
        observation.snmp_sys_descr = "Synology NAS".to_string();
        let built = signals_from_probe(&observation);
        assert!(built.vendor_tokens.iter().any(|token| token == "laserjet"));
        assert!(built
            .non_printer_tokens
            .iter()
            .any(|token| token == "nas"));
    }

    // -----------------------------------------------------------------------
    // The verdict. One test per conclusion doc 12 requires, plus the §51
    // rules the Kotlin tests already pin.
    // -----------------------------------------------------------------------

    #[test]
    fn s51_5_ipp_attributes_reach_the_candidate_band() {
        // Doc 12 step 3, conclusion 3: an IPP attribute answer is evidence a printer
        // exists. One layer still cannot confirm (§51.2).
        let mut built = signals(&[631]);
        built.responding_ports = vec![631];
        built.ipp_attributes_answered = true;
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::PrinterCandidate);
        assert_eq!(verdict.confidence, MAX_SCORE_WITHOUT_CROSS_LAYER);
        assert!(!verdict.is_confirmed_printer());
        assert!(verdict.needs_active_verification());
    }

    #[test]
    fn s51_5_an_open_9100_with_no_pjl_stays_unidentified() {
        // Doc 12 step 3, conclusion 2: an open port is a prior. Nothing came back, so
        // nothing was identified, and the host is not offered for printing.
        let verdict = evaluate(&signals(&[9100]));
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert_eq!(verdict.confidence, 25);
        assert!(!verdict.may_be_offered_for_printing());
        assert_eq!(verdict.primary_action(), DeviceAction::Ignore);
        assert!(verdict
            .evidence
            .iter()
            .all(|item| item.layer != Layer::Banner));
    }

    #[test]
    fn s51_29_a_mac_only_host_stays_unknown() {
        // Doc 12 step 3, conclusion 1: a MAC OUI names a vendor and nothing else.
        let mut built = signals(&[]);
        built.mac_vendor = "HP".to_string();
        built.mac_address = "3C:52:82:11:22:33".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert_eq!(verdict.confidence, 30);
        assert!(!verdict.may_be_offered_for_printing());
        assert_eq!(verdict.evidence.len(), 1);
        assert_eq!(verdict.evidence[0].layer, Layer::MacOui);
    }

    #[test]
    fn s51_28_a_vendor_word_in_a_page_cannot_clear_a_label() {
        // Doc 12 step 3, conclusion 4. The page says HP LaserJet and the device states it
        // is a router: the word is recorded, and the label stands. The same fixture passed
        // with the opposite outcome before this commit, which is the change.
        let mut observation = probe(Some(AnswerContent::WebPageModelText(
            "HP LaserJet Pro".to_string(),
        )));
        observation.http_title = "Router Admin Console".to_string();
        observation.http_body = "Welcome to the HP LaserJet Pro web console".to_string();
        let built = signals_from_probe(&observation);
        assert!(
            built.vendor_tokens.iter().any(|token| token == "laserjet"),
            "the vendor word was read, and is still reported"
        );
        let verdict = evaluate(&built);
        assert!(!verdict.contradictions.is_empty());
        assert!(
            verdict.looks_like_non_printer,
            "a word in a page cannot clear a label"
        );
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert!(!verdict.may_be_offered_for_printing());
        assert_eq!(verdict.primary_action(), DeviceAction::Ignore);
        assert_eq!(listing_for(&verdict, true), DeviceListing::ListedUnknown);
    }

    #[test]
    fn s51_2_ipp_plus_snmp_identity_is_confirmed() {
        let mut built = signals(&[631]);
        built.responding_ports = vec![631];
        built.ipp_attributes_answered = true;
        built.snmp_sys_descr = "HP LaserJet M404dn".to_string();
        built.snmp_printer_name = "HP LaserJet M404dn".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::ConfirmedPrinter);
        assert_eq!(verdict.confidence, 100);
        assert!(verdict.may_be_offered_for_printing());
        assert_eq!(verdict.primary_action(), DeviceAction::Print);
    }

    #[test]
    fn s51_2_one_layer_can_never_reach_the_confirmed_band() {
        // Protocol-only pile-up: IPP + LPD + open ports, no second layer.
        let mut built = signals(&[631, 515]);
        built.responding_ports = vec![631, 515];
        built.ipp_attributes_answered = true;
        built.lpd_acked = true;
        let verdict = evaluate(&built);
        assert_eq!(verdict.confidence, MAX_SCORE_WITHOUT_CROSS_LAYER);
        assert_eq!(verdict.band, Band::PrinterCandidate);
    }

    /// Row 51.15 names the band by its edges ("from 50 to 84"), so the edges are
    /// what this pins: 49 is not a candidate, 50 is the first candidate score,
    /// 84 is the last, and 85 is confirmed.
    ///
    /// The two mutations that must turn this red:
    ///  - `CANDIDATE_THRESHOLD` 50 -> 51 fails the 50 case.
    ///  - `CONFIRMED_THRESHOLD` 85 -> 86 fails the 85 case.
    #[test]
    fn s51_15_the_candidate_band_runs_from_50_to_84_and_85_is_confirmed() {
        assert_eq!(band_for_score(49), Band::UnknownDevice);
        assert_eq!(band_for_score(50), Band::PrinterCandidate);
        assert_eq!(band_for_score(84), Band::PrinterCandidate);
        assert_eq!(band_for_score(85), Band::ConfirmedPrinter);
    }

    /// §51.17 / §51.2: the arithmetic a band rests on, at its edges.
    ///
    /// Two layers summing to 100 with one contradiction land on 60, so the penalty is exactly
    /// CONTRADICTION_PENALTY and it is charged once per contradiction. The same evidence with no
    /// contradiction is 100. Three contradictions on that 100 clamp at 0 rather than wrapping.
    /// One layer alone is capped just under the confirmed threshold however heavy the evidence.
    ///
    /// The three mutations that must turn this red: CONTRADICTION_PENALTY 40 -> 20 fails the
    /// first case; removing `clamp(0, 100)` fails the third (100 - 120 wraps to 236 as a u8);
    /// raising the single-layer cap to CONFIRMED_THRESHOLD fails the last case.
    #[test]
    fn s51_17_the_contradiction_penalty_and_the_single_layer_cap_at_their_edges() {
        fn ev(layer: Layer, weight: i32) -> Evidence {
            Evidence {
                layer,
                source: "t".to_string(),
                claim: "c".to_string(),
                weight,
                observed_at_ms: 1,
            }
        }
        let two_layers = [ev(Layer::Protocol, 60), ev(Layer::Banner, 40)];
        assert_eq!(100, score_evidence(&two_layers, &[]));
        assert_eq!(60, score_evidence(&two_layers, &["one".to_string()]));
        assert_eq!(
            0,
            score_evidence(&two_layers, &["a".to_string(), "b".to_string(), "c".to_string()])
        );
        let one_layer = [ev(Layer::Protocol, 100)];
        assert_eq!(MAX_SCORE_WITHOUT_CROSS_LAYER, score_evidence(&one_layer, &[]));
        assert!(score_evidence(&one_layer, &[]) < CONFIRMED_THRESHOLD);
    }

    /// §51.13: every signal's weight, pinned one at a time.
    ///
    /// The row's named gap was that the weights are constants in the code and no test proved
    /// any particular weight, so one could be retuned and the score would move with nothing red.
    /// Each case below sets exactly one signal and reads the weight of the single evidence line
    /// it produces, so changing a weight in `evaluate` fails the case for that signal and names
    /// the number it used to be. The two conditional weights are both pinned: the port prior at
    /// 25 against the answered port at 30, and the SNMP identity at 30 when it names a printer
    /// against 12 when it does not.
    #[test]
    fn s51_13_every_signal_carries_its_named_weight() {
        let base = Signals::default();
        let cases: Vec<(&str, Signals, &str, Layer, i32)> = vec![
            (
                "mac oui",
                Signals {
                    mac_vendor: "HP".to_string(),
                    mac_address: "3C:52:82:AA:BB:CC".to_string(),
                    ..base.clone()
                },
                "MAC OUI ",
                Layer::MacOui,
                30,
            ),
            (
                "print port, connection only",
                Signals { open_ports: vec![9100], ..base.clone() },
                "TCP connect on ",
                Layer::Protocol,
                25,
            ),
            (
                "print port, answered",
                Signals {
                    open_ports: vec![631],
                    responding_ports: vec![631],
                    ..base.clone()
                },
                "TCP connect on ",
                Layer::Protocol,
                30,
            ),
            (
                "ipp attributes",
                Signals { ipp_attributes_answered: true, ..base.clone() },
                "IPP Get-Printer-Attributes (read-only)",
                Layer::Protocol,
                55,
            ),
            (
                "lpd ack",
                Signals { lpd_acked: true, ..base.clone() },
                "LPD status probe 0x03",
                Layer::Protocol,
                25,
            ),
            (
                "passive banner with pjl",
                Signals { raw_greeting_has_pjl: true, ..base.clone() },
                "Passive greeting on the raw channel",
                Layer::Banner,
                40,
            ),
            (
                "pjl info id",
                Signals { pjl_info_id_model: "HP LaserJet M404dn".to_string(), ..base.clone() },
                "PJL INFO ID (active verification, read-only)",
                Layer::Banner,
                40,
            ),
            (
                "http title",
                Signals { http_title: "HP LaserJet M404dn".to_string(), ..base.clone() },
                "HTTP page title",
                Layer::Http,
                18,
            ),
            (
                "http server header",
                Signals { http_server: "HP LaserJet".to_string(), ..base.clone() },
                "HTTP Server header",
                Layer::Http,
                12,
            ),
            (
                "http body wording",
                Signals { http_body_has_printer_keywords: true, ..base.clone() },
                "HTTP page body",
                Layer::Http,
                10,
            ),
            (
                "favicon catalog match",
                Signals {
                    favicon_hash: "9f2c41".to_string(),
                    favicon_vendor: "HP".to_string(),
                    ..base.clone()
                },
                "Favicon hash (catalog match)",
                Layer::Favicon,
                6,
            ),
            (
                "tls subject",
                Signals { tls_common_name: "HP LaserJet".to_string(), ..base.clone() },
                "TLS certificate subject",
                Layer::Tls,
                15,
            ),
            (
                "user typed model",
                Signals { manual_model: "HP LaserJet M404dn".to_string(), ..base.clone() },
                AR_MANUAL_SOURCE,
                Layer::UserCorrection,
                10,
            ),
            (
                "snmp identity, named",
                Signals { snmp_printer_name: "HP LaserJet M404dn".to_string(), ..base.clone() },
                "SNMP sysDescr/hrDeviceDescr/prtGeneralPrinterName",
                Layer::Snmp,
                30,
            ),
            (
                "snmp identity, unnamed",
                Signals { snmp_sys_descr: "Linux 5.4".to_string(), ..base.clone() },
                "SNMP sysDescr/hrDeviceDescr/prtGeneralPrinterName",
                Layer::Snmp,
                12,
            ),
            (
                "snmp model field",
                Signals { snmp_model: "M404dn".to_string(), ..base.clone() },
                "SNMP model field",
                Layer::Snmp,
                10,
            ),
            (
                "mdns printing service",
                Signals {
                    mdns_service_types: vec!["_ipp._tcp.local".to_string()],
                    ..base.clone()
                },
                "mDNS ",
                Layer::Mdns,
                25,
            ),
            (
                "mdns txt pdl",
                Signals {
                    mdns_txt_pdl: vec!["application/pdf".to_string()],
                    ..base.clone()
                },
                "mDNS TXT record (pdl)",
                Layer::Mdns,
                8,
            ),
            (
                "mdns txt model",
                Signals { mdns_txt_model: "HP LaserJet M404dn".to_string(), ..base.clone() },
                "mDNS TXT record",
                Layer::Mdns,
                8,
            ),
            (
                "ssdp device type",
                Signals {
                    ssdp_device_type: "urn:schemas-upnp-org:device:Printer:1".to_string(),
                    ..base.clone()
                },
                "SSDP device description",
                Layer::Ssdp,
                50,
            ),
            (
                "ssdp manufacturer",
                Signals { ssdp_manufacturer: "HP LaserJet".to_string(), ..base.clone() },
                "SSDP manufacturer/modelName",
                Layer::Ssdp,
                10,
            ),
            (
                "reverse dns printer name",
                Signals { reverse_dns_name: "printer-01.local".to_string(), ..base.clone() },
                "Reverse DNS / mDNS hostname",
                Layer::Naming,
                8,
            ),
            (
                "vendor hostname pattern",
                Signals { reverse_dns_name: "NPI1234".to_string(), ..base.clone() },
                "Vendor hostname pattern",
                Layer::Naming,
                7,
            ),
        ];

        for (label, signals, source, layer, weight) in cases {
            let verdict = evaluate(&signals);
            let matching: Vec<&Evidence> = verdict
                .evidence
                .iter()
                .filter(|item| item.source.starts_with(source))
                .collect();
            let seen: Vec<(&str, i32)> =
                verdict.evidence.iter().map(|item| (item.source.as_str(), item.weight)).collect();
            assert_eq!(
                1,
                matching.len(),
                "{label}: expected one line starting {source:?}, got {seen:?}"
            );
            assert_eq!(layer, matching[0].layer, "{label}: layer");
            assert_eq!(
                weight, matching[0].weight,
                "{label}: weight moved. The score arithmetic rests on this number."
            );
        }
    }

    #[test]
    fn s51_27_port_prior_with_a_printer_vendor_mac_is_a_candidate() {
        let mut built = signals(&[9100]);
        built.mac_vendor = "HP".to_string();
        built.mac_address = "3C:52:82:11:22:33".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::PrinterCandidate);
        assert!(!verdict.is_confirmed_printer());
        assert!(verdict.confidence >= CANDIDATE_THRESHOLD);
        assert!(verdict.confidence <= MAX_SCORE_WITHOUT_CROSS_LAYER);
    }

    #[test]
    fn s51_29_a_silent_device_is_still_listed_with_no_type_claim() {
        let verdict = evaluate(&Signals {
            ip: "192.168.1.32".to_string(),
            observed_at_ms: AT,
            ..Default::default()
        });
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert_eq!(verdict.confidence, 0);
        assert!(verdict.evidence.is_empty());
        assert_eq!(verdict.band.arabic_label(), AR_BAND_UNKNOWN);
        assert!(verdict.needs_active_verification());
        assert_eq!(listing_for(&verdict, true), DeviceListing::ListedUnknown);
    }

    #[test]
    fn s51_21_a_host_with_no_sign_of_life_is_not_listed() {
        let verdict = evaluate(&Signals::default());
        assert_eq!(listing_for(&verdict, false), DeviceListing::Hidden);
    }

    #[test]
    fn s51_28_a_nas_is_never_presented_as_a_printer() {
        let mut built = signals(&[80, 443, 9100]);
        built.responding_ports = vec![80, 443];
        built.http_title = "DiskStation Manager".to_string();
        built.snmp_sys_descr = "Synology NAS file server".to_string();
        built.mac_vendor = "Synology".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert!(verdict.looks_like_non_printer);
        assert!(!verdict.may_be_offered_for_printing());
        assert!(!verdict.evidence.is_empty());
    }

    #[test]
    fn s51_17_contradicting_signals_are_reported_not_silently_resolved() {
        let mut built = signals(&[80]);
        built.responding_ports = vec![80];
        built.mac_vendor = "HP".to_string();
        built.mac_address = "3C:52:82:AA:BB:CC".to_string();
        built.http_title = "Router Admin Console".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert!(!verdict.contradictions.is_empty());
        assert!(verdict.looks_like_non_printer);
        assert!(verdict.confidence < 30);
        assert!(verdict.contradictions[0].contains("router"));
    }

    #[test]
    fn s51_17_a_non_printer_marker_only_counts_as_a_whole_word() {
        assert!(!contains_non_printer_marker("nashville public library", "nas"));
        assert!(!contains_non_printer_marker("switchboard control", "switch"));
        assert!(!contains_non_printer_marker("gatewayside road", "gateway"));
        assert!(contains_non_printer_marker("synology nas ds920+", "nas"));
        assert!(contains_non_printer_marker("nas-server", "nas"));

        // And the verdict does not invent a contradiction out of "Nashville".
        let mut built = signals(&[9100]);
        built.http_title = "Nashville Public Library".to_string();
        let verdict = evaluate(&built);
        assert!(verdict.contradictions.is_empty());
        assert!(!verdict.looks_like_non_printer);
    }

    /// §51.17: the contradiction names the printer side as well as the other one.
    ///
    /// The sentence has two halves, and the deleted Kotlin test asserted both. The test beside this one
    /// builds a host whose printer side is empty, so it can only prove the second half; dropping the
    /// printer half from the sentence would leave it green. This one makes the printer side answer, so
    /// the words that name it have to be there.
    #[test]
    fn s51_17_a_contradiction_names_both_sides() {
        let mut built = signals(&[631, 80]);
        built.responding_ports = vec![631, 80];
        built.ipp_attributes_answered = true;
        built.http_title = "Router Admin Console".to_string();
        let verdict = evaluate(&built);
        assert_eq!(1, verdict.contradictions.len(), "{:?}", verdict.contradictions);
        let line = &verdict.contradictions[0];
        assert!(line.contains("router"), "the other side is named: {line}");
        assert!(
            line.contains("IPP attributes answered"),
            "the printer side must be named, not just counted: {line}"
        );
        assert!(line.contains("points the other way"), "{line}");
    }

    /// §51.17: a contradiction with nothing on the printer side says exactly that.
    ///
    /// Word for word, because this is the sentence a user reads when the app has nothing to show against
    /// the device's own words. Asserting only that the list is non-empty is how a sentence changes under
    /// a green suite.
    #[test]
    fn s51_17_a_contradiction_with_no_printer_side_says_so_plainly() {
        let mut built = signals(&[80]);
        built.responding_ports = vec![80];
        built.http_title = "Router Admin Console".to_string();
        let verdict = evaluate(&built);
        assert_eq!(1, verdict.contradictions.len(), "{:?}", verdict.contradictions);
        let line = &verdict.contradictions[0];
        assert!(
            line.contains("and nothing on the printer side answered"),
            "the sentence must say the printer side is empty: {line}"
        );
        assert!(
            !line.contains("points the other way"),
            "nothing may be offered as the printer side here: {line}"
        );
    }

    #[test]
    fn s51_3_every_evidence_item_keeps_its_source_and_time() {
        let mut built = signals(&[631]);
        built.responding_ports = vec![631];
        built.ipp_attributes_answered = true;
        built.mac_vendor = "Canon".to_string();
        built.mac_address = "00:1E:8F:01:02:03".to_string();
        built.snmp_sys_descr = "Canon iR-ADV C5535".to_string();
        built.tls_common_name = "Canon iR-ADV C5535".to_string();
        let verdict = evaluate(&built);
        assert!(verdict.evidence.len() >= 4);
        for item in &verdict.evidence {
            assert!(!item.source.trim().is_empty(), "every item names its source");
            assert!(!item.claim.trim().is_empty(), "every item states its claim");
            assert_eq!(item.observed_at_ms, AT);
            assert!(!item.layer.spec_row().is_empty());
        }
    }

    #[test]
    fn s51_1_a_device_that_only_speaks_a_vendor_protocol_stays_unknown() {
        // The device the user can see on the desk that no standard protocol answers.
        let mut built = signals(&[3000]);
        built.responding_ports = vec![3000];
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert_eq!(verdict.confidence, 0);
        assert!(
            verdict.evidence.is_empty(),
            "no layer answered, so there is no evidence to claim"
        );
        assert!(!verdict.may_be_offered_for_printing());
        assert_eq!(verdict.primary_action(), DeviceAction::Ignore);
        assert_eq!(listing_for(&verdict, true), DeviceListing::ListedUnknown);
    }

    #[test]
    fn s51_12_the_hostname_names_its_vendor() {
        assert_eq!(vendor_from_hostname("NPI1234AB.local"), "HP");
        assert_eq!(vendor_from_hostname("BRN001122.local"), "Brother");
        assert_eq!(vendor_from_hostname("KMB1234.local"), "Konica Minolta");
        assert_eq!(vendor_from_hostname("desktop-7f3a.local"), "");
        assert_eq!(vendor_from_hostname(""), "");

        // A vendor hostname is its own evidence line, and still not a confirmation.
        let mut built = signals(&[]);
        built.reverse_dns_name = "NPI1234AB.local".to_string();
        let verdict = evaluate(&built);
        assert!(verdict
            .evidence
            .iter()
            .any(|item| item.layer == Layer::Naming && item.weight == 7));
        assert_eq!(verdict.band, Band::UnknownDevice);
    }

    #[test]
    fn s51_29_an_announced_print_service_is_listed_but_never_a_proven_protocol() {
        let observation = announcement_observation(
            "192.168.1.60",
            AT,
            "_ipp._tcp.",
            &["ty=OfficeJet".to_string()],
            631,
            false,
        );
        let verdict = evaluate(&signals_from_probe(&observation));
        assert!(!verdict.is_confirmed_printer());
        assert!(verdict.confidence < CONFIRMED_THRESHOLD);
        assert_ne!(listing_for(&verdict, true), DeviceListing::Hidden);
        assert_eq!(verdict.band, Band::UnknownDevice);
    }

    #[test]
    fn s51_29_an_announced_service_that_answered_its_port_is_still_not_confirmed() {
        let observation = announcement_observation(
            "192.168.1.61",
            AT,
            "_pdl-datastream._tcp.",
            &[],
            9100,
            true,
        );
        let built = signals_from_probe(&observation);
        assert_eq!(built.open_ports, vec![9100]);
        let verdict = evaluate(&built);
        assert!(!verdict.is_confirmed_printer());
        assert_ne!(listing_for(&verdict, true), DeviceListing::Hidden);
    }
    const KOTLIN_GOLDEN_CONFIRMED: &str = "{\"confidence\":100,\"band\":\"CONFIRMED_PRINTER\",\"label\":\"طابعة مؤكدة\",\"evidence\":[{\"layer\":\"PROTOCOL\",\"specRow\":\"51.5\",\"source\":\"TCP connect on 631\",\"claim\":\"Print-range ports accept a connection and answered\",\"weight\":30,\"observedAtMs\":1764000000000},{\"layer\":\"PROTOCOL\",\"specRow\":\"51.5\",\"source\":\"IPP Get-Printer-Attributes (read-only)\",\"claim\":\"Device answered IPP printer attributes\",\"weight\":55,\"observedAtMs\":1764000000000},{\"layer\":\"SNMP\",\"specRow\":\"51.9\",\"source\":\"SNMP sysDescr/hrDeviceDescr/prtGeneralPrinterName\",\"claim\":\"Device reports printer identity: HP LaserJet M404dn\",\"weight\":30,\"observedAtMs\":1764000000000}],\"contradictions\":[]}";
    const KOTLIN_GOLDEN_SILENT: &str = "{\"confidence\":0,\"band\":\"UNKNOWN_DEVICE\",\"label\":\"جهاز غير معروف\",\"evidence\":[],\"contradictions\":[]}";
    const KOTLIN_GOLDEN_CONTRADICTION: &str = "{\"confidence\":0,\"band\":\"UNKNOWN_DEVICE\",\"label\":\"ليس طابعة\",\"evidence\":[{\"layer\":\"MAC_OUI\",\"specRow\":\"51.4\",\"source\":\"MAC OUI 3C:52:82:AA:BB:CC\",\"claim\":\"Vendor HP owns this MAC prefix (printer vendor)\",\"weight\":30,\"observedAtMs\":1764000000000}],\"contradictions\":[\"Contradiction: the identity text says \\\"router\\\", and nothing on the printer side answered\"]}";
    const KOTLIN_GOLDEN_ESCAPES: &str = "{\"confidence\":28,\"band\":\"UNKNOWN_DEVICE\",\"label\":\"جهاز غير معروف\",\"evidence\":[{\"layer\":\"HTTP\",\"specRow\":\"51.7\",\"source\":\"HTTP page title\",\"claim\":\"Title \\\"HP \\\"LaserJet\\\" \\\\ test\\tTab NL العربية\\\" names a printer family\",\"weight\":18,\"observedAtMs\":1764000000000},{\"layer\":\"USER_CORRECTION\",\"specRow\":\"51.24\",\"source\":\"طراز أدخله المستخدم\",\"claim\":\"المستخدم ذكر أن الطراز: طابعة HP\",\"weight\":10,\"observedAtMs\":1764000000000}],\"contradictions\":[]}";

    // Every golden string above was written by hand in the Kotlin test from the encoder's
    // template, not copied from a run: EvidenceJsonGoldenTest.kt says so at the top and
    // requires a port to reproduce them character for character. They are extracted from
    // that file by script rather than retyped, for the same reason the marker tables are.

    fn assert_matches_kotlin_golden(verdict: &Verdict, golden: &str) {
        let written = stored_verdict_json(verdict);
        // The only difference this writer is allowed to make: the version, as the first key.
        let expected = format!("{{\"formatVersion\":{},{}", STORED_FORMAT_VERSION, &golden[1..]);
        assert_eq!(written, expected);
    }

    #[test]
    fn stored_format_reproduces_the_kotlin_golden_for_a_confirmed_printer() {
        let mut built = signals(&[631]);
        built.responding_ports = vec![631];
        built.ipp_attributes_answered = true;
        built.snmp_sys_descr = "HP LaserJet M404dn".to_string();
        built.snmp_printer_name = "HP LaserJet M404dn".to_string();
        assert_matches_kotlin_golden(&evaluate(&built), KOTLIN_GOLDEN_CONFIRMED);
    }

    #[test]
    fn stored_format_reproduces_the_kotlin_golden_for_a_silent_device() {
        let built = Signals {
            ip: "192.168.1.32".to_string(),
            observed_at_ms: AT,
            ..Default::default()
        };
        let verdict = evaluate(&built);
        assert_matches_kotlin_golden(&verdict, KOTLIN_GOLDEN_SILENT);
        // The Arabic is written as plain UTF-8, never as a unicode escape.
        let written = stored_verdict_json(&verdict);
        assert!(written.contains(AR_BAND_UNKNOWN));
        assert!(!written.contains("\\u"));
    }

    #[test]
    fn stored_format_reproduces_the_kotlin_golden_with_a_contradiction() {
        let mut built = signals(&[80]);
        built.responding_ports = vec![80];
        built.mac_vendor = "HP".to_string();
        built.mac_address = "3C:52:82:AA:BB:CC".to_string();
        built.http_title = "Router Admin Console".to_string();
        let verdict = evaluate(&built);
        assert!(verdict.looks_like_non_printer);
        assert_matches_kotlin_golden(&verdict, KOTLIN_GOLDEN_CONTRADICTION);
    }

    #[test]
    fn stored_format_reproduces_the_kotlin_golden_with_quotes_backslash_tab_and_arabic() {
        // quote -> backslash quote, backslash -> doubled, newline -> one space, tab ->
        // escaped as \t (the one difference from the Kotlin bytes, and it is what makes
        // the row valid JSON), Arabic -> raw UTF-8, claim cut to 60 first.
        let mut built = signals(&[80]);
        built.responding_ports = vec![80];
        built.http_title = "HP \"LaserJet\" \\ test\tTab\nNL العربية".to_string();
        built.manual_model = "طابعة HP".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.confidence, 28);
        assert_matches_kotlin_golden(&verdict, KOTLIN_GOLDEN_ESCAPES);
    }

    #[test]
    fn stored_format_names_the_band_and_the_layers_as_the_stored_rows_already_do() {
        // A stored name is a data key: these are the Kotlin enum names, and renaming one
        // would make every row already on a phone unreadable.
        assert_eq!(Band::ConfirmedPrinter.stored_name(), "CONFIRMED_PRINTER");
        assert_eq!(Band::PrinterCandidate.stored_name(), "PRINTER_CANDIDATE");
        assert_eq!(Band::UnknownDevice.stored_name(), "UNKNOWN_DEVICE");
        assert_eq!(Layer::MacOui.stored_name(), "MAC_OUI");
        assert_eq!(Layer::UserCorrection.stored_name(), "USER_CORRECTION");
        let mut built = signals(&[]);
        built.mac_vendor = "HP".to_string();
        let written = stored_verdict_json(&evaluate(&built));
        assert!(written.starts_with("{\"formatVersion\":2,\"confidence\":30,\"band\":\"UNKNOWN_DEVICE\",\"label\":"));
        assert!(written.contains("\"layer\":\"MAC_OUI\",\"specRow\":\"51.4\""));
    }


    // -----------------------------------------------------------------------
    // Doc 12 DIFF 2, accepted by the owner: the protocol signals come from the
    // decoded answer, not from a protocol word plus a confidence threshold.
    // One test per visible effect, each written so the Kotlin behaviour fails it,
    // then one test per real answer proving a printer is not lost.
    // -----------------------------------------------------------------------

    #[test]
    fn d12_effect_a_an_ipp_word_with_no_attributes_loses_its_55() {
        // EFFECT A (55 -> 0): the Kotlin scored a device 55 for the WORD "ipp" at
        // confidence 60 or more even when the reply was a status line that carried no
        // printer attributes, which took it from unknown to candidate. Catches that
        // scoring coming back: a status-only reply must weigh nothing.
        let mut observation = probe(Some(AnswerContent::IppStatusOnly(0)));
        observation.open_ports = vec![631];
        let built = signals_from_probe(&observation);
        let verdict = evaluate(&built);
        assert!(
            verdict.evidence.iter().all(|item| item.weight != 55),
            "a status-only IPP reply must not carry the attribute weight"
        );
        assert_eq!(verdict.confidence, 25, "only the port prior is left");
        assert_eq!(verdict.band, Band::UnknownDevice);
    }

    #[test]
    fn d12_effect_b_a_pjl_greeting_is_evidence_without_a_protocol_word() {
        // EFFECT B (0 -> 40): the Kotlin threw the PJL greeting away unless the probe
        // had also labelled the port "raw" at confidence 60 or more, so a real greeting
        // read at confidence 59 scored nothing. Catches that gate returning: the greeting
        // itself is the evidence, and no confidence number is consulted.
        let mut observation = probe(Some(AnswerContent::Banner));
        observation.open_ports = vec![9100];
        observation.service_banner = "@PJL INFO ID\r\nHP LaserJet M404dn".to_string();
        let built = signals_from_probe(&observation);
        let verdict = evaluate(&built);
        let banner: Vec<&Evidence> = verdict
            .evidence
            .iter()
            .filter(|item| item.layer == Layer::Banner)
            .collect();
        assert_eq!(banner.len(), 1);
        assert_eq!(banner[0].weight, 40);
        assert_eq!(verdict.confidence, 70);
        assert_eq!(verdict.band, Band::PrinterCandidate);
    }

    #[test]
    fn d12_effect_c_an_lpd_word_without_an_lpd_reply_loses_its_25() {
        // EFFECT C (-25): the Kotlin added 25 for the word "lpd" at confidence 60 or more
        // without an LPD reply having come back. Catches that guess returning: the port is
        // open and nothing answered, so only the port prior is left.
        let mut observation = probe(None);
        observation.open_ports = vec![515];
        let built = signals_from_probe(&observation);
        let verdict = evaluate(&built);
        assert!(!built.lpd_acked);
        assert_eq!(verdict.confidence, 25);
        assert_eq!(verdict.band, Band::UnknownDevice);
    }

    #[test]
    fn d12_a_real_ipp_attribute_reply_still_reaches_the_candidate_band_alone() {
        // Condition: an accepted change may not lose a real printer. A full IPP
        // attribute answer is a printer, and it reaches candidate with nothing else
        // observed. Catches a weight that only worked when the protocol word was present.
        let mut observation = probe(AnswerContent::printer_attributes(
            Some("OfficeJet Pro 9010".to_string()),
            None,
        ));
        observation.open_ports = vec![631];
        let verdict = evaluate(&signals_from_probe(&observation));
        assert_eq!(verdict.band, Band::PrinterCandidate);
        assert_eq!(verdict.confidence, MAX_SCORE_WITHOUT_CROSS_LAYER);
    }

    #[test]
    fn d12_a_real_lpd_ack_still_reaches_the_candidate_band_alone() {
        // Condition: a real LPD ack, and nothing else, still reaches candidate.
        let mut observation = probe(Some(AnswerContent::LpdAck(0)));
        observation.open_ports = vec![515];
        let verdict = evaluate(&signals_from_probe(&observation));
        assert_eq!(verdict.band, Band::PrinterCandidate);
        assert_eq!(verdict.confidence, 55);
    }

    #[test]
    fn d12_a_real_pjl_banner_still_reaches_the_candidate_band_alone() {
        // Condition: a real PJL greeting on the raw port, and nothing else, still
        // reaches candidate.
        let mut observation = probe(Some(AnswerContent::Banner));
        observation.open_ports = vec![9100];
        observation.service_banner = "@PJL INFO ID\r\nHP LaserJet M404dn".to_string();
        let verdict = evaluate(&signals_from_probe(&observation));
        assert_eq!(verdict.band, Band::PrinterCandidate);
        assert_eq!(verdict.confidence, 70);
    }



    // -----------------------------------------------------------------------
    // The stored verdict, the correction and the two merges. One test per rule
    // the Kotlin decided, written against the Kotlin shapes.
    // -----------------------------------------------------------------------

    fn stored_sample() -> Verdict {
        let mut built = signals(&[631]);
        built.responding_ports = vec![631];
        built.ipp_attributes_answered = true;
        built.snmp_model = "M404dn".to_string();
        evaluate(&built)
    }

    #[test]
    fn a_stored_row_without_a_version_key_reads_back_as_the_same_verdict() {
        // The shape the Kotlin writer wrote, and the shape already on phones.
        let verdict = stored_sample();
        let json = evidence_json(&verdict);
        assert!(!json.contains("formatVersion"));
        let read = read_stored_verdict(&json).expect("an old row must still parse");
        assert_eq!(read.confidence, verdict.confidence);
        assert_eq!(read.band, verdict.band);
        assert_eq!(read.evidence, verdict.evidence);
        assert_eq!(read.contradictions, verdict.contradictions);
        assert_eq!(read.looks_like_non_printer, verdict.looks_like_non_printer);
    }

    #[test]
    fn a_stored_row_with_the_version_key_reads_back_identically() {
        // DIFF 3: the key is additive. Both writers must read back the same.
        let verdict = stored_sample();
        let old = evidence_json(&verdict);
        let new = stored_verdict_json(&verdict);
        assert!(new.starts_with("{\"formatVersion\":2,"));
        let from_old = read_stored_verdict(&old).expect("old row parses");
        let from_new = read_stored_verdict(&new).expect("new row parses");
        assert_eq!(from_old, from_new);
    }

    #[test]
    fn a_row_already_on_a_phone_with_a_raw_tab_still_reads() {
        // Rows written before the escape fix carry a raw tab inside a string. Catches a
        // reader that only understands the new escapes and drops every row already stored.
        let json = "{\"confidence\":50,\"band\":\"PRINTER_CANDIDATE\",\"label\":\"x\",\"evidence\":[{\"layer\":\"HTTP\",\"specRow\":\"51.7\",\"source\":\"HTTP page title\",\"claim\":\"Title \\\"OfficeJet	Pro\\\" names a printer family\",\"weight\":18,\"observedAtMs\":1764000000000}],\"contradictions\":[]}";
        assert!(json.contains('\t'), "the old row must carry the tab raw");
        let read = read_stored_verdict(json).expect("the old row still parses");
        assert_eq!(read.evidence.len(), 1);
        assert_eq!(read.evidence[0].claim, "Title \"OfficeJet\tPro\" names a printer family");
    }

    #[test]
    fn a_stored_row_with_a_tab_is_valid_json() {
        // The defect: the writer put a raw tab inside a string, and a strict parser refused
        // a row we wrote ourselves. Catches a writer that goes back to emitting it raw.
        let verdict = Verdict {
            confidence: 50,
            band: Band::PrinterCandidate,
            evidence: vec![Evidence {
                layer: Layer::Http,
                source: "HTTP page title".to_string(),
                claim: "Title \"OfficeJet\tPro\" names a printer family".to_string(),
                weight: 18,
                observed_at_ms: AT,
            }],
            contradictions: Vec::new(),
            looks_like_non_printer: false,
        };
        for json in [evidence_json(&verdict), stored_verdict_json(&verdict)] {
            let parsed: serde_json::Value =
                serde_json::from_str(&json).expect("a row we wrote must be valid JSON");
            let claim = parsed["evidence"][0]["claim"]
                .as_str()
                .expect("the claim is a string");
            assert_eq!(claim, "Title \"OfficeJet\tPro\" names a printer family");
        }
    }

    #[test]
    fn every_control_character_in_a_claim_survives_the_round_trip() {
        // Catches an escape that covers the tab and forgets the rest of the control range,
        // which would leave the row invalid again on the first odd byte a printer sends.
        let verdict = Verdict {
            confidence: 40,
            band: Band::UnknownDevice,
            evidence: vec![Evidence {
                layer: Layer::Banner,
                source: "Banner".to_string(),
                claim: "a\u{1}b\u{7}c\u{1f}d\te".to_string(),
                weight: 5,
                observed_at_ms: AT,
            }],
            contradictions: Vec::new(),
            looks_like_non_printer: false,
        };
        let json = evidence_json(&verdict);
        serde_json::from_str::<serde_json::Value>(&json).expect("valid JSON");
        let read = read_stored_verdict(&json).expect("the row reads back");
        assert_eq!(read.evidence[0].claim, "a\u{1}b\u{7}c\u{1f}d\te");
    }

    #[test]
    fn an_unknown_layer_is_skipped_not_guessed() {
        let json = "{\"confidence\":30,\"band\":\"UNKNOWN_DEVICE\",\"label\":\"x\",\"evidence\":[\
{\"layer\":\"SOMETHING_NEW\",\"specRow\":\"99.9\",\"source\":\"s\",\"claim\":\"c\",\"weight\":5,\"observedAtMs\":1},\
{\"layer\":\"MAC_OUI\",\"specRow\":\"51.4\",\"source\":\"MAC OUI x\",\"claim\":\"Vendor\",\"weight\":30,\"observedAtMs\":2}],\
\"contradictions\":[]}";
        let read = read_stored_verdict(json).expect("row parses");
        assert_eq!(read.evidence.len(), 1);
        assert_eq!(read.evidence[0].layer, Layer::MacOui);
    }

    #[test]
    fn carry_forward_keeps_the_first_read_time_and_the_fresh_claim() {
        // The same (layer, claim) pair read twice: only its time moves.
        let mut older = stored_sample();
        older.evidence[0].observed_at_ms = AT;
        let mut newer = stored_sample();
        newer.evidence[0].observed_at_ms = AT + 60_000;
        newer.evidence[0].source = "the source as read again".to_string();
        let merged = carry_forward_json(&evidence_json(&older), &evidence_json(&newer));
        let read = read_stored_verdict(&merged).expect("merged row parses");
        assert_eq!(read.evidence[0].observed_at_ms, AT, "the first read time is kept");
        assert_eq!(
            read.evidence[0].source, "the source as read again",
            "every other field comes from the fresh scan"
        );
    }

    #[test]
    fn a_correction_outranks_the_machine_verdict() {
        let verdict = stored_sample();
        let corrected = apply_user_correction(
            &verdict,
            &UserCorrection {
                band: Band::ConfirmedPrinter,
                corrected_at_ms: AT + 5,
            },
        );
        assert_eq!(corrected.band, Band::ConfirmedPrinter);
        assert_eq!(
            corrected.confidence,
            verdict.confidence.max(CONFIRMED_THRESHOLD),
            "the score follows the band the user chose"
        );
        assert!(!corrected.looks_like_non_printer);
        assert_eq!(
            corrected.evidence.last().map(|item| item.layer),
            Some(Layer::UserCorrection)
        );
        // A correction to "unknown" drops the score below the candidate line.
        let down = apply_user_correction(
            &verdict,
            &UserCorrection {
                band: Band::UnknownDevice,
                corrected_at_ms: AT + 5,
            },
        );
        assert_eq!(down.band, Band::UnknownDevice);
        assert!(down.confidence < CANDIDATE_THRESHOLD);
    }

    #[test]
    fn a_correction_with_no_date_or_an_unknown_label_is_ignored() {
        assert!(stored_correction("طابعة مؤكدة", 0).is_none());
        assert!(stored_correction("طابعة", AT).is_none());
        assert!(stored_correction("  ", AT).is_none());
        assert_eq!(
            stored_correction("طابعة مؤكدة", AT).map(|item| item.band),
            Some(Band::ConfirmedPrinter)
        );
    }

    #[test]
    fn band_for_row_prefers_the_correction_then_the_stored_band() {
        let json = evidence_json(&stored_sample());
        assert_eq!(
            band_for_row("جهاز غير معروف", AT, &json),
            Some(Band::UnknownDevice),
            "the user's own label wins"
        );
        assert_eq!(
            band_for_row("", 0, &json),
            Some(stored_sample().band),
            "with no correction the stored band is the answer"
        );
        assert_eq!(band_for_row("", 0, ""), None);
    }

    #[test]
    fn apply_verification_adds_one_protocol_line_and_drops_the_port_prior() {
        // A device that only accepted a connection on 9100, then answered IPP.
        let before = evaluate(&signals(&[9100]));
        assert_eq!(before.confidence, 25);
        let after = apply_verification(
            &evidence_json(&before),
            &VerificationAnswer {
                port: 631,
                answered: true,
                proven: true,
                protocol: "IPP".to_string(),
            },
            AT + 1_000,
        );
        let read = read_stored_verdict(&after).expect("verified row parses");
        assert_eq!(read.band, Band::PrinterCandidate);
        assert_eq!(read.confidence, 55);
        assert!(
            read.evidence
                .iter()
                .all(|item| !item.claim.starts_with(PORT_ONLY_CLAIM_PREFIX)),
            "the port prior is replaced by the answer it was waiting for"
        );
        assert_eq!(read.evidence.len(), 1);
    }

    #[test]
    fn a_verification_that_proved_nothing_leaves_the_row_untouched() {
        let before = evidence_json(&evaluate(&signals(&[9100])));
        let after = apply_verification(
            &before,
            &VerificationAnswer {
                port: 9100,
                answered: true,
                proven: false,
                protocol: "unknown".to_string(),
            },
            AT + 1_000,
        );
        assert_eq!(after, before);
    }

    #[test]
    fn a_scan_keeps_the_verification_line_and_never_counts_protocol_twice() {
        let verified = apply_verification(
            &evidence_json(&evaluate(&signals(&[9100]))),
            &VerificationAnswer {
                port: 631,
                answered: true,
                proven: true,
                protocol: "IPP".to_string(),
            },
            AT + 1_000,
        );
        // The next scan saw only an open port again.
        let fresh = evidence_json(&evaluate(&signals(&[9100])));
        let merged = merge_scan_keeping_verification(&verified, &fresh);
        let read = read_stored_verdict(&merged).expect("merged row parses");
        assert_eq!(read.band, Band::PrinterCandidate);
        assert_eq!(read.confidence, 55);
        assert_eq!(read.evidence.len(), 1);
        // A fresh scan that answered IPP itself is not stacked on top of the old line.
        let mut proved = signals(&[631]);
        proved.responding_ports = vec![631];
        proved.ipp_attributes_answered = true;
        let merged = merge_scan_keeping_verification(&verified, &evidence_json(&evaluate(&proved)));
        let read = read_stored_verdict(&merged).expect("merged row parses");
        assert_eq!(
            read.evidence.len(),
            2,
            "the fresh scan's own port line and its IPP line, and no second verification line"
        );
        assert!(
            read.evidence
                .iter()
                .all(|item| !item.source.starts_with(VERIFICATION_SOURCE_PREFIX)),
            "the old verification line is not added on top of a fresh protocol answer"
        );
        assert_eq!(read.confidence, MAX_SCORE_WITHOUT_CROSS_LAYER);
    }

    #[test]
    fn probe_records_are_appended_once_and_never_twice() {
        let json = evidence_json(&stored_sample());
        let records = vec![ProbeRecord {
            kind: "ADAPTIVE".to_string(),
            attempt: 1,
            result: "proven".to_string(),
            duration_ms: 42,
        }];
        let once = with_probe_records(&json, &records);
        assert!(once.contains("\"probes\":[{\"kind\":\"ADAPTIVE\",\"attempt\":1,\"result\":\"proven\",\"durationMs\":42}]"));
        assert_eq!(with_probe_records(&once, &records), once);
        assert_eq!(with_probe_records(&json, &[]), json);
    }

    #[test]
    fn the_card_lines_name_the_layers_and_the_contradiction() {
        let verdict = stored_sample();
        let line = summary_line(&verdict);
        assert!(
            line.contains(&format!("ثقة {}%", verdict.confidence)),
            "line was {line}"
        );
        assert!(line.contains("من 2 إشارة مستقلة"), "line was {line}");
        let headline = explain_headline(&verdict);
        assert!(headline.contains("ظهر بسبب"), "headline was {headline}");
        let (_, rows, _) = explain_classification(&verdict);
        assert!(rows.windows(2).all(|pair| pair[0].weight >= pair[1].weight));
    }


    // -----------------------------------------------------------------------
    // The gaps the Kotlin accounting named: rules the engine owns that no Rust
    // test pinned. One test per gap, so each Kotlin method can be deleted.
    // -----------------------------------------------------------------------

    #[test]
    fn gap_the_one_action_per_state_is_print_verify_ignore_ignore() {
        // §51.23: exactly one action per state. Catches a band that offers two actions,
        // or a non-printer that is offered printing.
        let mut confirmed = signals(&[631]);
        confirmed.responding_ports = vec![631];
        confirmed.ipp_attributes_answered = true;
        confirmed.snmp_printer_name = "M404dn".to_string();
        let confirmed = evaluate(&confirmed);
        assert_eq!(confirmed.band, Band::ConfirmedPrinter);
        assert_eq!(confirmed.primary_action(), DeviceAction::Print);

        let mut candidate_signals = signals(&[631]);
        candidate_signals.responding_ports = vec![631];
        candidate_signals.mdns_service_types = vec!["_ipp._tcp.local".to_string()];
        let candidate = evaluate(&candidate_signals);
        assert_eq!(candidate.band, Band::PrinterCandidate);
        assert_eq!(candidate.primary_action(), DeviceAction::Verify);

        let unknown = evaluate(&signals(&[]));
        assert_eq!(unknown.band, Band::UnknownDevice);
        assert_eq!(unknown.primary_action(), DeviceAction::Ignore);

        let mut nas = signals(&[631]);
        nas.non_printer_tokens = vec!["nas".to_string()];
        let nas = evaluate(&nas);
        assert!(nas.looks_like_non_printer);
        assert_eq!(nas.primary_action(), DeviceAction::Ignore);
    }

    #[test]
    fn gap_signals_from_probe_carry_the_favicon_digest_and_vendor() {
        // The probe reports a digest and the catalog resolved it; the signal set the engine
        // scores must carry both, or a caller that has them cannot be scored on them.
        // Catches a marshalling step that drops the catalog match on the way in.
        let mut observation = probe(None);
        observation.favicon_hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad".to_string();
        observation.favicon_vendor = "HP".to_string();
        let built = signals_from_probe(&observation);
        assert_eq!(
            built.favicon_hash,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        assert_eq!(built.favicon_vendor, "HP");
    }

    #[test]
    fn gap_signals_from_probe_carry_the_mdns_txt_model_pdl_and_note() {
        // §51.10: what the TXT record says reaches the signal set - the model, the
        // languages, and the free-text note, which is identity text and never evidence on
        // its own. Catches a marshalling step that passes the service type but drops TXT.
        let mut observation = probe(None);
        observation.mdns_service_type = "_ipp._tcp.local".to_string();
        observation.mdns_txt_records = vec![
            "ty=HL-L2350DW".to_string(),
            "pdl=application/pdf,image/urf".to_string(),
            "note=nas in the closet".to_string(),
        ];
        let built = signals_from_probe(&observation);
        assert_eq!(built.mdns_txt_model, "HL-L2350DW");
        assert_eq!(
            built.mdns_txt_pdl,
            vec!["application/pdf".to_string(), "image/urf".to_string()]
        );
        assert_eq!(built.mdns_txt_note, "nas in the closet");
        assert!(built.non_printer_tokens.contains(&"nas".to_string()));
    }

    #[test]
    fn gap_a_txt_record_without_these_keys_adds_nothing() {
        // §51.10: absent keys are absent, not empty strings that read as a model nobody
        // reported. Catches a marshalling step that invents a value from a missing key.
        let mut observation = probe(None);
        observation.mdns_txt_records = vec!["rp=ipp/print".to_string(), "qtotal=1".to_string()];
        let built = signals_from_probe(&observation);
        assert!(built.mdns_txt_model.is_empty());
        assert!(built.mdns_txt_pdl.is_empty());
        assert!(built.mdns_txt_note.is_empty());
    }

    #[test]
    fn gap_a_catalog_match_is_one_favicon_evidence_line_and_a_miss_is_none() {
        // §51.7: the icon hash is evidence only when the catalog resolved it, and it is
        // one line that names the hash and the vendor.
        let mut matched = signals(&[80]);
        matched.favicon_hash = "abc123def4567890".to_string();
        matched.favicon_vendor = "HP".to_string();
        let matched = evaluate(&matched);
        let favicon: Vec<&Evidence> = matched
            .evidence
            .iter()
            .filter(|item| item.layer == Layer::Favicon)
            .collect();
        assert_eq!(favicon.len(), 1);
        assert_eq!(favicon[0].weight, 6);
        assert!(favicon[0].claim.contains("abc123def456"));
        assert!(favicon[0].claim.contains("HP"));

        let mut unmatched = signals(&[80]);
        unmatched.favicon_hash = "abc123def4567890".to_string();
        let unmatched = evaluate(&unmatched);
        assert!(unmatched
            .evidence
            .iter()
            .all(|item| item.layer != Layer::Favicon));
    }

    #[test]
    fn gap_a_row_with_no_band_has_no_band_at_all() {
        // The Kotlin read a profile with no stored verdict as "no band", never as unknown.
        assert_eq!(band_of("{}"), None);
        assert_eq!(band_of(""), None);
        assert_eq!(read_stored_verdict("{}"), None);
    }

    #[test]
    fn gap_the_correction_line_is_the_band_the_user_chose_and_its_date() {
        // 51.24: the card line, in the words the app shows.
        let correction = UserCorrection {
            band: Band::ConfirmedPrinter,
            corrected_at_ms: 1_700_000_000_000,
        };
        assert_eq!(
            correction_summary_line(&correction, "2023-11-14"),
            "طابعة مؤكدة — تصحيح المستخدم بتاريخ 2023-11-14"
        );
        assert_eq!(corrected_summary_line("", 0, "2023-11-14"), "");
    }

    #[test]
    fn gap_a_stored_ssdp_row_reads_back_the_band_it_was_written_with() {
        // §51.11: an SSDP-described printer is a candidate from one layer, never confirmed,
        // and a stored row keeps that reading.
        let mut described = signals(&[]);
        described.ssdp_device_type = "urn:schemas-upnp-org:device:Printer:1".to_string();
        let verdict = evaluate(&described);
        assert_eq!(verdict.band, Band::PrinterCandidate);
        let read = read_stored_verdict(&evidence_json(&verdict)).expect("row parses");
        assert_eq!(read.band, Band::PrinterCandidate);
        assert_eq!(read.confidence, verdict.confidence);
    }

    #[test]
    fn gap_a_stored_media_renderer_row_is_not_presented_as_a_printer() {
        // §51.28: a device that says it is something else reads as unknown, not as a printer.
        let mut renderer = signals(&[]);
        renderer.ssdp_device_type = "urn:schemas-upnp-org:device:MediaRenderer:1".to_string();
        renderer.reverse_dns_name = "living-room-tv".to_string();
        renderer.non_printer_tokens = vec!["smart tv".to_string()];
        let verdict = evaluate(&renderer);
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert!(verdict.looks_like_non_printer);
        let read = read_stored_verdict(&evidence_json(&verdict)).expect("row parses");
        assert_eq!(read.band, Band::UnknownDevice);
        assert!(read.looks_like_non_printer);
        assert_eq!(read.primary_action(), DeviceAction::Ignore);
    }

    /// Catches: an unverified certificate subject confirming a printer. The handshake accepts any
    /// certificate because printers present self-signed ones, so the subject is a claim by a party
    /// that has not proven who it is: it may move a device toward a candidate and never past one.
    #[test]
    fn a_certificate_subject_never_confirms_a_printer() {
        // 55 of IPP evidence plus 18 of HTTP model evidence is 73 - short of the 85 threshold - and
        // the certificate's 15 carries it over. That is exactly the case the ceiling is for.
        let mut carried_by_the_certificate = signals(&[]);
        carried_by_the_certificate.ipp_attributes_answered = true;
        carried_by_the_certificate.http_title = "HP LaserJet M404dn".to_string();
        carried_by_the_certificate.tls_common_name = "HP LaserJet M404dn".to_string();
        carried_by_the_certificate.tls_organization = "HP".to_string();
        let verdict = evaluate(&carried_by_the_certificate);
        assert!(
            verdict.confidence >= CONFIRMED_THRESHOLD,
            "the fixture must reach the confirmed score, or this test asserts nothing: {}",
            verdict.confidence
        );
        assert_eq!(
            verdict.band,
            Band::PrinterCandidate,
            "a certificate subject confirmed a printer at confidence {}",
            verdict.confidence
        );
        assert!(verdict.needs_active_verification());

        // The same device without the certificate is a candidate too: the ceiling removes nothing.
        let mut without_certificate = signals(&[]);
        without_certificate.ipp_attributes_answered = true;
        without_certificate.http_title = "HP LaserJet M404dn".to_string();
        assert_eq!(evaluate(&without_certificate).band, Band::PrinterCandidate);

        // A device that reaches confirmed on its own evidence stays confirmed with a certificate added.
        let mut confirmed_alone = signals(&[]);
        confirmed_alone.ipp_attributes_answered = true;
        confirmed_alone.mac_vendor = "HP".to_string();
        confirmed_alone.mac_address = "3C:52:82:11:22:33".to_string();
        confirmed_alone.tls_common_name = "HP LaserJet M404dn".to_string();
        confirmed_alone.tls_organization = "HP".to_string();
        let verdict = evaluate(&confirmed_alone);
        assert!(
            verdict.confidence - 15 >= CONFIRMED_THRESHOLD,
            "the fixture must reach confirmed without the certificate: {}",
            verdict.confidence
        );
        assert_eq!(
            verdict.band,
            Band::ConfirmedPrinter,
            "a device confirmed by its own evidence must not be demoted by a certificate"
        );
    }

    #[test]
    fn gap_the_certificate_subject_is_its_own_evidence_line() {
        // §51.8: CN/O that names a printer vendor or family is one TLS line at 15.
        let mut built = signals(&[]);
        built.tls_common_name = "HP LaserJet M404dn".to_string();
        built.tls_organization = "HP".to_string();
        let verdict = evaluate(&built);
        let tls: Vec<&Evidence> = verdict
            .evidence
            .iter()
            .filter(|item| item.layer == Layer::Tls)
            .collect();
        assert_eq!(tls.len(), 1, "the certificate subject must be one evidence line");
        assert_eq!(tls[0].weight, 15);
        assert!(tls[0].source.contains("TLS"));
    }

    #[test]
    fn gap_an_ssdp_printer_type_with_a_vendor_mac_and_a_port_is_confirmed() {
        // §51.11 + §51.4 + §51.5: the three layers together reach confirmed, and none of
        // them alone could.
        let mut built = signals(&[9100]);
        built.ssdp_device_type = "urn:schemas-upnp-org:device:Printer:1".to_string();
        built.mac_vendor = "HP".to_string();
        built.mac_address = "3C:52:82:11:22:33".to_string();
        let verdict = evaluate(&built);
        assert_eq!(verdict.band, Band::ConfirmedPrinter);
        assert!(verdict.confidence >= CONFIRMED_THRESHOLD);
        assert!(verdict.is_confirmed_printer());
        assert_eq!(verdict.primary_action(), DeviceAction::Print);
    }

}
