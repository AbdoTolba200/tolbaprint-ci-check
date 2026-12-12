//! What the card calls this device, decided in the engine (spec 51.21/51.24/6.20, and the boundary
//! ruling: a discovery decision lives in Rust, Kotlin only bridges Android state).
//!
//! Before this module the answer was a Kotlin `when` chain in `PrinterNetworkTools.classifyDeviceKind`
//! that read four sources in a fixed order: the user's "not a printer" say, the user's hand
//! correction, the band the fingerprint engine stored, and finally the port answers. The order is
//! the behaviour, so the order moved with the chain: a correction outranks a machine verdict, and a
//! stored band outranks the ports.
//!
//! The card's fallback answer - no band, no port answer, no printer wording - is `NOTHING_CONFIRMED`,
//! which the Kotlin side spells with the one constant row 6.20 closed: `NO_CONFIRMED_PROTOCOL_LABEL`.
//! It is deliberately not a fourth band, and it is deliberately not "unknown device": the state is
//! that nothing was observed, not that the device was identified as something else.
//!
//! The answer here is a stable key, not a sentence. The card's words stay in the one place they are
//! already spelled - `DeviceBand` for the three bands and `PrinterNetworkTools` for the other three -
//! so this module cannot drift from them, and an unknown key makes the Kotlin side throw rather than
//! print a default.

use serde::Deserialize;

use crate::discovery::evidence_model::{ClassificationResult, Evidence, EvidenceSource};
use crate::discovery::fingerprint::{band_of, correction_band};

/// The user said this is not a printer. Outranks everything, including their own correction.
pub const NOT_A_PRINTER: &str = "NOT_A_PRINTER";
/// Port answers but no web page or status line that names scanning.
pub const NETWORK_PRINTER: &str = "NETWORK_PRINTER";
/// Port answers and a web page or status line that names scanning.
pub const MULTIFUNCTION_PRINTER: &str = "MULTIFUNCTION_PRINTER";
/// No port answer, but SNMP is up and the identity text names a printer.
pub const MANAGED_PRINTER: &str = "MANAGED_PRINTER";
/// No band, no port answer and no printer wording. Kotlin spells it `NO_CONFIRMED_PROTOCOL_LABEL`
/// (row 6.20): nothing about this device was confirmed, which is not the same claim as a band of
/// `UNKNOWN_DEVICE` (that is a verdict the engine reached) and not "unknown device" either.
pub const NOTHING_CONFIRMED: &str = "NOTHING_CONFIRMED";
/// Prefix for the service line: the protocol tokens that answered, in Kotlin's order, joined with
/// `+` on the wire and spelled `" + "` by the card. `SERVICES:` and nothing after it is never
/// produced - a device with no token has no service line, it has the sentence.
pub const SERVICES_PREFIX: &str = "SERVICES:";

/// The input was not the JSON this module is given. Kotlin throws on this key, so a broken bridge
/// shows up as an error instead of a card that says "nothing confirmed".
pub const INPUT_UNREADABLE: &str = "INPUT_UNREADABLE";

/// The six identity fields whose joined text decides "managed", in the order Kotlin joined them.
const MANAGED_KEYWORDS: [&str; 17] = [
    "printer",
    "laserjet",
    "officejet",
    "deskjet",
    "brother",
    "canon",
    "xerox",
    "ricoh",
    "epson",
    "mfc-",
    "hl-",
    "imagerunner",
    "imageclass",
    "bizhub",
    "kyocera",
    "lexmark",
    "syncthru",
];

/// 51.28: the weights, in one table. `confidence` is how sure an observation is of itself, `weight`
/// is how much it says about the kind, and `Evidence::score` multiplies them. Read down the table: a
/// band the engine stored after a full fingerprint outranks one open port, a page or status line that
/// names scanning outranks a port on its own, and SNMP's identity text is the weakest printer
/// evidence there is. A person's word is deliberately absent from this table - it is an override,
/// not a weight.
const W_BAND: (i32, i32) = (90, 90);
const W_PORT: (i32, i32) = (80, 70);
const W_LPD: (i32, i32) = (75, 70);
const W_SCANNING: (i32, i32) = (70, 90);
const W_MANAGED: (i32, i32) = (60, 80);

/// The floor a verdict has to reach. 40 is not a new number: it is the line
/// `ClassificationResult::is_likely_false_positive` already draws for "too weak to claim".
const VERDICT_FLOOR: i32 = 40;

/// The words that say a device is something other than a printer. Recorded as contradictions and not
/// weighed in this patch: turning one into a verdict is 51.2's work, and until then a device that
/// answered a print port keeps its kind whatever its page says.
const NOT_A_PRINTER_WORDS: [(&str, &str); 13] = [
    ("router", "Router"),
    ("gateway", "Router"),
    ("access point", "Access point"),
    ("switch", "Switch"),
    ("network attached storage", "NAS"),
    ("synology", "NAS"),
    ("qnap", "NAS"),
    ("truenas", "NAS"),
    ("camera", "Camera"),
    ("dvr", "Camera"),
    ("nvr", "Camera"),
    ("chromecast", "Media device"),
    ("airplay", "Media device"),
];

/// Everything the answer depends on, as the Kotlin side can see it.
#[derive(Debug, Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct DeviceKindInput {
    /// `DeviceOverrides.isNotAPrinter(device)`: the stored label is "not a printer" and carries a
    /// real date. The rule for that lives with the override, not here.
    pub not_a_printer: bool,
    /// The user's stored correction label, in the card's own words.
    pub kind_override: String,
    /// The stored fingerprint row, where the engine wrote its band.
    pub diagnostics_json: String,
    pub raw: bool,
    pub ipp: bool,
    pub lpd: bool,
    pub web: bool,
    pub snmp: bool,
    pub status_details: String,
    pub web_title: String,
    pub brand_hint: String,
    pub model_hint: String,
    pub web_server: String,
    pub capabilities_json: String,
}

impl DeviceKindInput {
    /// True when SNMP answered and the joined identity text names a printer, which is the whole of
    /// the older Kotlin `looksLikeManagedPrinter`.
    fn looks_like_managed(&self) -> bool {
        if !self.snmp {
            return false;
        }
        let text = format!(
            "{} {} {} {} {} {}",
            self.brand_hint,
            self.model_hint,
            self.web_title,
            self.web_server,
            self.capabilities_json,
            self.status_details
        )
        .to_lowercase();
        MANAGED_KEYWORDS.iter().any(|keyword| text.contains(keyword))
    }

    /// A page or status line that names scanning: the one fact that makes a network printer a
    /// multifunction one.
    fn names_scanning(&self) -> bool {
        self.status_details.to_lowercase().contains("scan")
            || self.web_title.to_lowercase().contains("scan")
    }

    /// Everything the identity fields say, lowercased, in the order the keyword rules read it.
    fn identity_text(&self) -> String {
        format!(
            "{} {} {} {} {} {}",
            self.brand_hint,
            self.model_hint,
            self.web_title,
            self.web_server,
            self.capabilities_json,
            self.status_details
        )
        .to_lowercase()
    }

    /// What the probes observed, weighed. No band and no correction are read here, which is what
    /// `legacy_kind_key` needs: that function answered from the ports and the identity text alone.
    fn machine_evidence(&self, result: &mut ClassificationResult) {
        let mut answered_a_print_port = false;
        if self.raw {
            result.add_evidence(
                Evidence::new(
                    EvidenceSource::TcpProbe,
                    "9100 answered".to_string(),
                    W_PORT.0,
                    W_PORT.1,
                )
                .supporting(NETWORK_PRINTER),
            );
            answered_a_print_port = true;
        }
        if self.ipp {
            result.add_evidence(
                Evidence::new(
                    EvidenceSource::TcpProbe,
                    "631 answered".to_string(),
                    W_PORT.0,
                    W_PORT.1,
                )
                .supporting(NETWORK_PRINTER),
            );
            answered_a_print_port = true;
        }
        if self.lpd {
            result.add_evidence(
                Evidence::new(
                    EvidenceSource::TcpProbe,
                    "515 answered".to_string(),
                    W_LPD.0,
                    W_LPD.1,
                )
                .supporting(NETWORK_PRINTER),
            );
            answered_a_print_port = true;
        }
        if self.names_scanning() {
            result.add_evidence(
                Evidence::new(
                    EvidenceSource::HttpPageTitle,
                    "the page or status line names scanning".to_string(),
                    W_SCANNING.0,
                    W_SCANNING.1,
                )
                .supporting(MULTIFUNCTION_PRINTER),
            );
        }
        if self.looks_like_managed() {
            result.add_evidence(
                Evidence::new(
                    EvidenceSource::SnmpSysDescr,
                    "SNMP answered and the identity text names a printer".to_string(),
                    W_MANAGED.0,
                    W_MANAGED.1,
                )
                .supporting(MANAGED_PRINTER),
            );
        }
        // A contradiction is only recorded when nothing said printer. A real printer's page names its
        // default gateway, and that must not read as "this is a router" - which is also why these
        // words are recorded and not weighed yet.
        if !answered_a_print_port && !self.looks_like_managed() {
            let text = self.identity_text();
            for (needle, label) in NOT_A_PRINTER_WORDS {
                if text.contains(needle) && !result.contradictions.iter().any(|seen| seen == label) {
                    result.contradictions.push(label.to_string());
                }
            }
        }
    }

    /// The ports and the identity text, weighed, with no band and no correction read: what
    /// `PrinterNetworkTools.legacyDeviceKind` answered on its own, and what the row 6.20 test asks.
    fn legacy_key(&self) -> String {
        let mut result = ClassificationResult::new();
        self.machine_evidence(&mut result);
        match result.verdict(VERDICT_FLOOR) {
            Some(class) => class.to_string(),
            None => NOTHING_CONFIRMED.to_string(),
        }
    }
}

/// The kind key for one device, in the Kotlin chain's order.
pub fn device_kind_key(input_json: &str) -> String {
    let input: DeviceKindInput = match serde_json::from_str(input_json) {
        Ok(input) => input,
        Err(_) => return INPUT_UNREADABLE.to_string(),
    };
    device_kind_key_for(&input)
}

/// 51.28: the kind, decided by the evidence model instead of by a chain of questions. The four
/// questions the chain asked are now the evidence it weighs - the person's word, the band, the ports,
/// the identity text - and the verdict is the class they argue for, spelled in the keys this module
/// already answers, so nothing downstream changes.
fn classify(input: &DeviceKindInput) -> ClassificationResult {
    let mut result = ClassificationResult::new();
    // A person's word is not weighed against a probe: it is the answer. It stays the first thing
    // asked, because a verdict a person cannot overrule is not one they own.
    if input.not_a_printer {
        result.add_evidence(
            Evidence::new(
                EvidenceSource::ManualEntry,
                "the user said this is not a printer".to_string(),
                100,
                100,
            )
            .supporting(NOT_A_PRINTER),
        );
        result.device_class = NOT_A_PRINTER.to_string();
        return result;
    }
    if let Some(band) = correction_band(&input.kind_override) {
        result.add_evidence(
            Evidence::new(
                EvidenceSource::ManualEntry,
                format!("the user corrected this to {}", band.stored_name()),
                100,
                100,
            )
            .supporting(band.stored_name()),
        );
        result.device_class = band.stored_name().to_string();
        return result;
    }
    if let Some(band) = band_of(&input.diagnostics_json) {
        result.add_evidence(
            Evidence::new(
                EvidenceSource::CachedEntry,
                format!("a stored fingerprint row says {}", band.stored_name()),
                W_BAND.0,
                W_BAND.1,
            )
            .supporting(band.stored_name()),
        );
    }
    input.machine_evidence(&mut result);
    let verdict = result.verdict(VERDICT_FLOOR).map(str::to_string);
    result.device_class = verdict.unwrap_or_else(|| NOTHING_CONFIRMED.to_string());
    result
}

fn device_kind_key_for(input: &DeviceKindInput) -> String {
    classify(input).device_class
}

/// The fallback answer alone, for `legacyDeviceKind`: the ports, then the identity text, then
/// nothing confirmed. It never reads the stored band or the correction, which is what that function
/// did before this patch, and the row 6.20 test still calls it.
pub fn legacy_kind_key(input_json: &str) -> String {
    match serde_json::from_str::<DeviceKindInput>(input_json) {
        Ok(input) => input.legacy_key(),
        Err(_) => INPUT_UNREADABLE.to_string(),
    }
}

/// The service line for one device: `NOTHING_CONFIRMED`, `MANAGED_PRINTER`, or `SERVICES:` and the
/// tokens that answered in the Kotlin order (RAW, IPP, LPD, WEB, SNMP). The band is read here, from
/// the same stored row the kind reads, so the two lines cannot disagree about one device.
///
/// The order of the questions is the Kotlin `when` it replaces: an UNKNOWN_DEVICE band first (a
/// device the engine could not confirm never shows a service it has not proven), then the ports,
/// then the identity text, then the sentence.
pub fn service_summary_key(input_json: &str) -> String {
    let input: DeviceKindInput = match serde_json::from_str(input_json) {
        Ok(input) => input,
        Err(_) => return INPUT_UNREADABLE.to_string(),
    };
    if band_of(&input.diagnostics_json) == Some(crate::discovery::fingerprint::Band::UnknownDevice) {
        return NOTHING_CONFIRMED.to_string();
    }
    let mut tokens: Vec<&str> = Vec::new();
    if input.raw {
        tokens.push("RAW");
    }
    if input.ipp {
        tokens.push("IPP");
    }
    if input.lpd {
        tokens.push("LPD");
    }
    if input.web {
        tokens.push("WEB");
    }
    if input.snmp {
        tokens.push("SNMP");
    }
    if input.raw || input.ipp || input.lpd {
        return format!("{SERVICES_PREFIX}{}", tokens.join("+"));
    }
    if input.looks_like_managed() {
        return MANAGED_PRINTER.to_string();
    }
    NOTHING_CONFIRMED.to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn input(json: &str) -> DeviceKindInput {
        serde_json::from_str(json).expect("test input parses")
    }

    /// What it would catch: the order being reshuffled so a machine band answers over the user's
    /// own say. The user said "not a printer"; the row also carries a confirmed band, and the card
    /// must still say what the user said.
    #[test]
    fn the_users_not_a_printer_say_outranks_everything() {
        let json = r#"{"notAPrinter":true,"kindOverride":"طابعة مؤكدة",
            "diagnosticsJson":"{\"band\":\"CONFIRMED_PRINTER\"}","ipp":true}"#;
        assert_eq!(device_kind_key(json), NOT_A_PRINTER);
    }

    /// What it would catch: a correction being lost to the machine verdict, which would let the
    /// next probe silently undo a fix the user made by hand.
    #[test]
    fn a_hand_correction_outranks_the_stored_band() {
        let json = r#"{"kindOverride":"جهاز محتمل","diagnosticsJson":"{\"band\":\"CONFIRMED_PRINTER\"}"}"#;
        assert_eq!(device_kind_key(json), "PRINTER_CANDIDATE");
    }

    /// What it would catch: the stored band being ignored, so a device the engine confirmed falls
    /// through to the port answer and loses its confirmed wording.
    #[test]
    fn the_stored_band_answers_when_no_correction_is_stored() {
        let confirmed = r#"{"diagnosticsJson":"{\"band\":\"CONFIRMED_PRINTER\"}","ipp":true}"#;
        assert_eq!(device_kind_key(confirmed), "CONFIRMED_PRINTER");
        // A band of UNKNOWN_DEVICE is a verdict too: it must not fall through to the ports.
        let unknown = r#"{"diagnosticsJson":"{\"band\":\"UNKNOWN_DEVICE\"}","raw":true}"#;
        assert_eq!(device_kind_key(unknown), "UNKNOWN_DEVICE");
    }

    /// What it would catch: the port answer being dropped, or "scan" being read from the wrong
    /// field, which changes a network printer into a multifunction one or back.
    #[test]
    fn an_unbanded_device_falls_back_to_its_ports() {
        assert_eq!(device_kind_key(r#"{"raw":true}"#), NETWORK_PRINTER);
        assert_eq!(device_kind_key(r#"{"lpd":true,"web":true}"#), NETWORK_PRINTER);
        assert_eq!(
            device_kind_key(r#"{"ipp":true,"web":true,"statusDetails":"ready to scan"}"#),
            MULTIFUNCTION_PRINTER
        );
        assert_eq!(
            device_kind_key(r#"{"ipp":true,"web":true,"webTitle":"MFP scanner home"}"#),
            MULTIFUNCTION_PRINTER
        );
        // Case-insensitive, the way Kotlin's contains("scan", true) was: a page that shouts it
        // still makes the device a multifunction one.
        assert_eq!(
            device_kind_key(r#"{"ipp":true,"web":true,"webTitle":"MFP SCANNER"}"#),
            MULTIFUNCTION_PRINTER
        );
    }

    /// What it would catch: SNMP alone being read as "managed", or the printer wording being
    /// searched without SNMP answering. Both put a device in the list under a claim it did not make.
    #[test]
    fn managed_needs_snmp_and_a_printer_word() {
        assert_eq!(
            device_kind_key(r#"{"snmp":true,"brandHint":"Brother"}"#),
            MANAGED_PRINTER
        );
        assert_eq!(device_kind_key(r#"{"brandHint":"Brother"}"#), NOTHING_CONFIRMED);
        assert_eq!(device_kind_key(r#"{"snmp":true,"webTitle":"switch admin"}"#), NOTHING_CONFIRMED);
    }

    /// What it would catch: a keyword dropped from the list, or one that stopped being searched,
    /// so a device that names itself with it falls to "nothing confirmed". Every keyword the Kotlin
    /// list carried is checked, not a sample.
    #[test]
    fn every_keyword_in_the_list_still_counts() {
        // The seventeen words spelled out, not read back from MANAGED_KEYWORDS: a table that is
        // checked against itself cannot notice one of its own entries being replaced.
        for keyword in [
            "printer", "laserjet", "officejet", "deskjet", "brother", "canon", "xerox", "ricoh",
            "epson", "mfc-", "hl-", "imagerunner", "imageclass", "bizhub", "kyocera", "lexmark",
            "syncthru",
        ] {
            let json = format!(r#"{{"snmp":true,"capabilitiesJson":"{keyword} ready"}}"#);
            // Asked through the service line, which is the reachable caller of the keyword rule.
            assert_eq!(service_summary_key(&json), MANAGED_PRINTER, "keyword {keyword:?}");
        }
    }

    /// What it would catch: the text being searched without lowercasing it, which loses every
    /// device whose page shouts its make.
    #[test]
    fn the_keyword_search_ignores_case() {
        assert_eq!(
            service_summary_key(r#"{"snmp":true,"webServer":"BROTHER"}"#),
            MANAGED_PRINTER
        );
        assert_eq!(
            service_summary_key(r#"{"snmp":true,"webTitle":"LaserJet Ready"}"#),
            MANAGED_PRINTER
        );
    }

    /// What it would catch: a device with nothing observed being called a printer, which is the
    /// shape that shows a printing service a device never proved. The answer is the one sentence
    /// row 6.20 closed, not "unknown device".
    #[test]
    fn nothing_observed_answers_the_row_6_20_sentence() {
        assert_eq!(device_kind_key("{}"), NOTHING_CONFIRMED);
        assert_eq!(legacy_kind_key("{}"), NOTHING_CONFIRMED);
    }

    /// What it would catch: a broken bridge answering a kind instead of failing. Kotlin throws on
    /// INPUT_UNREADABLE; a silent default would print a wrong word on the card instead.
    #[test]
    fn unreadable_input_answers_a_key_kotlin_refuses() {
        assert_eq!(device_kind_key("not json"), INPUT_UNREADABLE);
        assert_eq!(device_kind_key(""), INPUT_UNREADABLE);
        assert_eq!(legacy_kind_key("not json"), INPUT_UNREADABLE);
    }

    /// What it would catch: the service line for a device that confirmed nothing coming back as a
    /// service or as a device-shaped label. This is the behaviour the row 6.20 test used to assert
    /// through the Kotlin function; it lives here now, because the answer is the engine's.
    #[test]
    fn a_device_with_no_ports_and_no_band_has_no_service_line() {
        assert_eq!(service_summary_key("{}"), NOTHING_CONFIRMED);
        // A confirmed band with no port answer still lists no service: the band is not a protocol.
        let banded = r#"{"diagnosticsJson":"{\"band\":\"CONFIRMED_PRINTER\"}"}"#;
        assert_eq!(service_summary_key(banded), NOTHING_CONFIRMED);
        // And the same device through the kind chain is the confirmed band, so the two lines differ
        // in the right way: the kind says what the device is, the service line says what answered.
        assert_eq!(device_kind_key(banded), "CONFIRMED_PRINTER");
    }

    /// What it would catch: a device the engine could not confirm showing a service it never proved.
    #[test]
    fn an_unknown_band_outranks_the_port_answers() {
        let json = r#"{"diagnosticsJson":"{\"band\":\"UNKNOWN_DEVICE\"}","raw":true,"ipp":true}"#;
        assert_eq!(service_summary_key(json), NOTHING_CONFIRMED);
    }

    /// What it would catch: the tokens being listed in a different order, or a token appearing for a
    /// flag the printer never set, which changes the line the card shows for every device.
    #[test]
    fn the_service_tokens_are_listed_in_the_kotlins_order() {
        assert_eq!(service_summary_key(r#"{"raw":true}"#), "SERVICES:RAW");
        assert_eq!(service_summary_key(r#"{"ipp":true}"#), "SERVICES:IPP");
        assert_eq!(service_summary_key(r#"{"lpd":true}"#), "SERVICES:LPD");
        assert_eq!(
            service_summary_key(r#"{"raw":true,"ipp":true,"lpd":true,"web":true,"snmp":true}"#),
            "SERVICES:RAW+IPP+LPD+WEB+SNMP"
        );
        // WEB and SNMP are listed when they answered, and only then.
        assert_eq!(service_summary_key(r#"{"raw":true,"snmp":true}"#), "SERVICES:RAW+SNMP");
        assert_eq!(service_summary_key(r#"{"snmp":true}"#), NOTHING_CONFIRMED);
    }

    /// What it would catch: the managed wording being lost, or a managed device also getting a
    /// service line it has no ports for.
    #[test]
    fn a_managed_device_gets_its_own_answer() {
        let json = r#"{"snmp":true,"modelHint":"Lexmark MX611"}"#;
        assert_eq!(service_summary_key(json), MANAGED_PRINTER);
        assert_eq!(device_kind_key(json), MANAGED_PRINTER);
    }

    /// What it would catch: the service line answering a sentence for input the engine could not
    /// read, which is the silent default this bridge must not have.
    #[test]
    fn the_service_line_refuses_unreadable_input() {
        assert_eq!(service_summary_key("not json"), INPUT_UNREADABLE);
    }

    /// What it would catch: the key this module answers and the key Kotlin maps changing
    /// independently. Kotlin spells each of these in `PrinterNetworkTools` and `DeviceOverrides`;
    /// if one is renamed here the card throws instead of printing its sentence, so the wire values
    /// are pinned, the same way the Kotlin tests pin their OIDs.
    /// 51.28: the host table. Each row is a shape the sweep can meet, with the kind it must answer and
    /// the evidence that must be on the record. The router and the IPPS-only printer sit side by side
    /// on purpose: the same pattern - a page answered and no print port did - and only one of them is
    /// right to hide. In this patch neither is hidden: the router answers NOTHING_CONFIRMED and
    /// carries the contradiction, the printer keeps its kind and carries none. 51.2 turns the
    /// contradiction into the verdict.
    #[test]
    fn the_host_table() {
        // A router: a page answered, no print port, and the page says what it is.
        let router = r#"{"web":true,"webTitle":"Router login","webServer":"lighttpd"}"#;
        assert_eq!(device_kind_key(router), NOTHING_CONFIRMED);
        assert_eq!(classify(&input(router)).contradictions, vec!["Router".to_string()]);

        // An IPPS-only printer: 631 reset, 443 answered, the page names the machine. Same pattern, and
        // it must not be hidden: the port keeps it a printer and no contradiction is recorded.
        let ipps = r#"{"ipp":true,"web":true,"webTitle":"HP LaserJet M404","webServer":"HP"}"#;
        assert_eq!(device_kind_key(ipps), NETWORK_PRINTER);
        assert!(classify(&input(ipps)).contradictions.is_empty());

        // A printer whose page shows its default gateway is still a printer: a contradiction is only
        // recorded when nothing said printer.
        let printer_page = r#"{"raw":true,"web":true,"webTitle":"Default Gateway: 192.168.1.1"}"#;
        assert_eq!(device_kind_key(printer_page), NETWORK_PRINTER);
        assert!(classify(&input(printer_page)).contradictions.is_empty());

        // A switch, a NAS and a camera: each answered something and named itself, and none is a printer.
        let switch = r#"{"snmp":true,"webTitle":"switch admin"}"#;
        assert_eq!(device_kind_key(switch), NOTHING_CONFIRMED);
        assert_eq!(classify(&input(switch)).contradictions, vec!["Switch".to_string()]);
        let nas = r#"{"web":true,"webTitle":"Synology DiskStation"}"#;
        assert_eq!(device_kind_key(nas), NOTHING_CONFIRMED);
        assert_eq!(classify(&input(nas)).contradictions, vec!["NAS".to_string()]);
        let camera = r#"{"web":true,"webTitle":"IP Camera 1080p"}"#;
        assert_eq!(device_kind_key(camera), NOTHING_CONFIRMED);
        assert_eq!(classify(&input(camera)).contradictions, vec!["Camera".to_string()]);

        // The shapes that must stay unknown, with nothing claimed either way: nothing observed, a
        // page that names nothing, SNMP with an identity no class recognises.
        for unknown in [r#"{}"#, r#"{"web":true}"#, r#"{"snmp":true,"webTitle":"embedded device"}"#] {
            assert_eq!(device_kind_key(unknown), NOTHING_CONFIRMED, "{unknown}");
            assert!(
                classify(&input(unknown)).contradictions.is_empty(),
                "nothing was learned about {unknown}, so nothing may be held against it"
            );
        }

        // The printers that must never fall out of the list: one port each, and SNMP alone when it
        // names itself.
        assert_eq!(device_kind_key(r#"{"raw":true}"#), NETWORK_PRINTER);
        assert_eq!(device_kind_key(r#"{"lpd":true}"#), NETWORK_PRINTER);
        assert_eq!(device_kind_key(r#"{"ipp":true}"#), NETWORK_PRINTER);
        assert_eq!(
            device_kind_key(r#"{"snmp":true,"modelHint":"Lexmark MX611"}"#),
            MANAGED_PRINTER
        );
    }

    #[test]
    fn the_key_vocabulary_kotlin_maps_is_pinned() {
        assert_eq!(NOTHING_CONFIRMED, "NOTHING_CONFIRMED");
        assert_eq!(NOT_A_PRINTER, "NOT_A_PRINTER");
        assert_eq!(MULTIFUNCTION_PRINTER, "MULTIFUNCTION_PRINTER");
        assert_eq!(NETWORK_PRINTER, "NETWORK_PRINTER");
        assert_eq!(MANAGED_PRINTER, "MANAGED_PRINTER");
        assert_eq!(INPUT_UNREADABLE, "INPUT_UNREADABLE");
    }

    /// What it would catch: the fallback question growing a band read, which would make
    /// `legacyDeviceKind` answer a band label it never answered before and quietly change what the
    /// row 6.20 test asserts. A device with a stored confirmed band and no ports answers the
    /// fallback sentence, exactly as the Kotlin function did.
    #[test]
    fn the_fallback_question_never_reads_a_band_or_a_correction() {
        let banded = r#"{"diagnosticsJson":"{\"band\":\"CONFIRMED_PRINTER\"}","kindOverride":"طابعة مؤكدة"}"#;
        assert_eq!(legacy_kind_key(banded), NOTHING_CONFIRMED);
        assert_eq!(device_kind_key(banded), "CONFIRMED_PRINTER");
        // And the rest of the fallback still works through the same entry point.
        assert_eq!(legacy_kind_key(r#"{"ipp":true}"#), NETWORK_PRINTER);
        assert_eq!(
            legacy_kind_key(r#"{"raw":true,"web":true,"webTitle":"scan"}"#),
            MULTIFUNCTION_PRINTER
        );
        assert_eq!(legacy_kind_key(r#"{"snmp":true,"modelHint":"Lexmark"}"#), MANAGED_PRINTER);
    }
}
