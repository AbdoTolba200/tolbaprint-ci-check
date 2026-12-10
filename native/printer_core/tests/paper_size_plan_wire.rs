//! The size the user picked must reach `media`, and a size nobody picked must send nothing.
//!
//! plan_keyword_media knew four names and returned "" for every other, so a size arriving from
//! another app's print dialog (A3 and up) sent no media attribute at all: the printer printed on
//! its own default, with nothing refused and nothing reported.
//!
//! Authority: PWG 5101.1-2023 (cs-pwgmsn21-20230915) 5.1.9, Table 3 (North American sheet
//! sizes), Table 5 (ISO) and Table 7 (Japanese); each keyword spelling checked against PWG's
//! published strings file, ftp.pwg.org/pub/pwg/ipp/examples/ipp.strings, which lists it as
//! `media.<name>`.

#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;
// snmp.rs asks the probe allow-list at construction (spec 51.4), so this binary declares it too.
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

use ipp::{build_job_attribute_plan, JobAttributePlanInput};

fn input(paper_size: &str, paper_size_wire: &str) -> JobAttributePlanInput {
    JobAttributePlanInput {
        copies: 1,
        copies_override: None,
        paper_size: paper_size.to_string(),
        paper_size_wire: paper_size_wire.to_string(),
        paper_source: "TRAY1".to_string(),
        paper_source_wire: String::new(),
        duplex_mode: "AUTO".to_string(),
        color_mode: "AUTO".to_string(),
        quality: "NORMAL".to_string(),
        orientation: "PORTRAIT".to_string(),
        media_type: String::new(),
        scaling_mode: String::new(),
        page_range: String::new(),
        margins: String::new(),
        reported_scalings: None,
        reported_keywords: None,
        finishings: Vec::new(),
    }
}

#[test]
fn a_size_the_app_offers_reaches_the_wire_as_the_registry_keyword() {
    for (id, keyword) in [
        ("A3", "iso_a3_297x420mm"),
        ("A4", "iso_a4_210x297mm"),
        ("A5", "iso_a5_148x210mm"),
        ("A6", "iso_a6_105x148mm"),
        ("B5", "iso_b5_176x250mm"),
        ("JIS_B5", "jis_b5_182x257mm"),
        ("LETTER", "na_letter_8.5x11in"),
        ("LEGAL", "na_legal_8.5x14in"),
        ("LEDGER", "na_ledger_11x17in"),
        ("TABLOID", "na_ledger_11x17in"),
        ("GOVT_LETTER", "na_govt-letter_8x10in"),
    ] {
        assert_eq!(
            build_job_attribute_plan(&input(id, "")).media,
            keyword,
            "{id} did not reach the wire: the printer prints on its own default size"
        );
    }
}

#[test]
fn a_size_nobody_chose_sends_nothing() {
    for id in ["", "   ", "UNKNOWN", "garbage"] {
        assert_eq!(
            build_job_attribute_plan(&input(id, "")).media,
            "",
            "{id:?} is not a size and the plan sent one"
        );
    }
}

#[test]
fn the_callers_own_keyword_wins_over_the_table() {
    // The size id says A4 and the caller holds the printer's own name for something else.
    assert_eq!(
        build_job_attribute_plan(&input("A4", "iso_a3_297x420mm")).media,
        "iso_a3_297x420mm"
    );
    // The wire value is trimmed, and a blank one falls back to the table.
    assert_eq!(
        build_job_attribute_plan(&input("A4", "  na_legal_8.5x14in  ")).media,
        "na_legal_8.5x14in"
    );
    assert_eq!(
        build_job_attribute_plan(&input("A4", "   ")).media,
        "iso_a4_210x297mm"
    );
}

#[test]
fn a_custom_size_the_registry_allows_is_sent_as_given() {
    // 5.1.1 ABNF: custom_<size-name>_<w>x<h><unit>, the shape the standard's own examples use
    // (custom_max_18x36in, custom_min_2x3in).
    for keyword in ["custom_max_18x36in", "custom_min_2x3in", "custom_210x297_210x297mm"] {
        assert_eq!(
            build_job_attribute_plan(&input(keyword, "")).media,
            keyword,
            "{keyword} is a name the registry allows and the plan dropped it"
        );
    }
    // A custom name with no size-name part is not a name the 2023 ABNF produces, so the plan
    // does not invent one from bare dimensions.
    for keyword in ["custom_210x297mm", "210x297mm"] {
        assert_eq!(
            build_job_attribute_plan(&input(keyword, "")).media,
            "",
            "{keyword} is not a registry name and the plan sent it"
        );
    }
}

#[test]
fn an_older_caller_that_sends_no_wire_value_still_parses() {
    // paperSizeWire is new on the wire. A payload from a caller that has not learned it yet must
    // still parse and still send the size it chose, so the field is optional rather than required.
    let json = r#"{"copies":1,"paperSize":"A3","paperSource":"TRAY1"}"#;
    let input: JobAttributePlanInput =
        serde_json::from_str(json).expect("an older payload stopped parsing");
    assert_eq!(build_job_attribute_plan(&input).media, "iso_a3_297x420mm");
}
