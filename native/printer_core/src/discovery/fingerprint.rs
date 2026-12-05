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
//! §51.17 contradicts a non-printer identity with "the printer side". The Kotlin builds
//! that side partly from `vendorTokens` (DiscoveryFingerprint.kt:527), vendor words found
//! in any identity text, the page body included, so a page that says "HP" cleared a
//! non-printer label - the same false positive doc 08 section 0 exists to stop. Doc 12
//! step 3 requires the conclusion "a vendor token in a page cannot clear a label", so the
//! tokens are not on the printer side here: the printer side is what answered. The tokens
//! are still collected and still reported, so the word that was matched stays visible in
//! the evidence; they just cannot outvote an identity the device stated about itself.

use crate::discovery::adaptive_probe::AnswerContent;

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
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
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
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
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
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeviceAction {
    Print,
    Verify,
    Ignore,
}

/// §51.29: whether a host appears in the "devices on the network" list, and in which
/// state.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeviceListing {
    Hidden,
    ListedUnknown,
    ListedCandidate,
    ListedConfirmed,
}

/// One observation, kept with its source and time (§51.3) so it can be shown (§51.22).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Evidence {
    pub layer: Layer,
    pub source: String,
    pub claim: String,
    pub weight: i32,
    pub observed_at_ms: i64,
}

/// Everything the caller actually observed, after the probe's answers have been read.
/// Unobserved signals stay empty/false - and an empty value is never a "no".
#[derive(Debug, Clone, Default, PartialEq, Eq)]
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

    let ipp_attributes_answered = matches!(answer, Some(AnswerContent::PrinterAttributes(_)));
    let lpd_acked = matches!(
        answer,
        Some(AnswerContent::LpdAck(_)) | Some(AnswerContent::LpdQueueState(_))
    );
    let raw_greeting_has_pjl = matches!(answer, Some(AnswerContent::Banner))
        && obs.service_banner.to_lowercase().contains("pjl");
    let pjl_info_id_model = match answer {
        Some(AnswerContent::PjlInfoReply(id)) => id.0.trim().to_string(),
        _ => String::new(),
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
            source: "LPD status probe 0x01 (read-only)".to_string(),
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
    // DiscoveryFingerprint.kt:527 put every vendor word found in identity text on this
    // side, the page body included, so a page that said "HP" cleared a non-printer label.
    // A word in a page is not the device saying anything about itself: the printer side is
    // what answered, and the tokens stay in the evidence list as tokens.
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

    let score = score.clamp(0, 100) as u8;

    // §51.28: identified as something else, with nothing strong saying printer.
    let looks_like_non_printer = !contradictions.is_empty() && !strong_printer_evidence;

    let band = if score >= CONFIRMED_THRESHOLD && !looks_like_non_printer {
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
#[derive(Debug, Clone, PartialEq, Eq)]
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
/// both. `escape` in particular is reproduced as it is, tab defect included: the tab is
/// written raw, inside the JSON string, because the Kotlin writes it raw. Fixing it is a
/// format change with its own reader, not a tidy-up inside a port.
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

/// The Kotlin encoder, reproduced exactly: backslash first, then the quote, then a
/// newline or a carriage return each become one space. Everything else, the tab included,
/// is written as it is.
fn escape_json(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for character in value.chars() {
        match character {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\n' => out.push(' '),
            '\r' => out.push(' '),
            other => out.push(other),
        }
    }
    out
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
    const KOTLIN_GOLDEN_ESCAPES: &str = "{\"confidence\":28,\"band\":\"UNKNOWN_DEVICE\",\"label\":\"جهاز غير معروف\",\"evidence\":[{\"layer\":\"HTTP\",\"specRow\":\"51.7\",\"source\":\"HTTP page title\",\"claim\":\"Title \\\"HP \\\"LaserJet\\\" \\\\ test\tTab NL العربية\\\" names a printer family\",\"weight\":18,\"observedAtMs\":1764000000000},{\"layer\":\"USER_CORRECTION\",\"specRow\":\"51.24\",\"source\":\"طراز أدخله المستخدم\",\"claim\":\"المستخدم ذكر أن الطراز: طابعة HP\",\"weight\":10,\"observedAtMs\":1764000000000}],\"contradictions\":[]}";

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
        // written raw (the open defect), Arabic -> raw UTF-8, claim cut to 60 first.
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

}
