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

    /// The ports answered, so it is at least a network printer; a web page or status line that
    /// names scanning makes it a multifunction one.
    fn port_answer(&self) -> &'static str {
        let names_scanning = self.status_details.to_lowercase().contains("scan")
            || self.web_title.to_lowercase().contains("scan");
        if self.web && names_scanning {
            MULTIFUNCTION_PRINTER
        } else {
            NETWORK_PRINTER
        }
    }

    /// The port answers, then the identity text, then nothing confirmed - the part of the chain
    /// that does not read a band. This is what `PrinterNetworkTools.legacyDeviceKind` answered on
    /// its own, and it is still asked on its own by the row 6.20 test.
    fn legacy_key(&self) -> &'static str {
        if self.raw || self.ipp || self.lpd {
            return self.port_answer();
        }
        if self.looks_like_managed() {
            return MANAGED_PRINTER;
        }
        NOTHING_CONFIRMED
    }
}

/// The kind key for one device, in the Kotlin chain's order.
pub fn device_kind_key(input_json: &str) -> String {
    let input: DeviceKindInput = match serde_json::from_str(input_json) {
        Ok(input) => input,
        Err(_) => return INPUT_UNREADABLE.to_string(),
    };
    device_kind_key_for(&input).to_string()
}

fn device_kind_key_for(input: &DeviceKindInput) -> &'static str {
    if input.not_a_printer {
        return NOT_A_PRINTER;
    }
    if let Some(band) = correction_band(&input.kind_override) {
        return band.stored_name();
    }
    if let Some(band) = band_of(&input.diagnostics_json) {
        return band.stored_name();
    }
    input.legacy_key()
}

/// The fallback answer alone, for `legacyDeviceKind`: the ports, then the identity text, then
/// nothing confirmed. It never reads the stored band or the correction, which is what that function
/// did before this patch, and the row 6.20 test still calls it.
pub fn legacy_kind_key(input_json: &str) -> String {
    match serde_json::from_str::<DeviceKindInput>(input_json) {
        Ok(input) => input.legacy_key().to_string(),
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
