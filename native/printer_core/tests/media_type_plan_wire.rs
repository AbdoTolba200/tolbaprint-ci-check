//! The media-type the user picked must reach `media-type`, in the printer's own keyword.
//!
//! The picker's ids are the printer's `media-type-supported` keywords
//! (PrintFlowModels.resolvedMediaTypes -> printer.supportedMediaTypes ->
//! TruthfulStateEngine capabilitiesJson "mediaTypes" <- merge.rs values_of(.., "media-type-supported")).
//! PWG 5101.1-2023 s3.1 registers "stationery", "photographic", "cardstock",
//! "stationery-heavyweight", "stationery-lightweight", "labels", "envelope", "transparency".
//! `plan_keyword_media_type` recognises none of them except labels/envelope/transparency.
//!
//! Authority: PWG 5101.1-2023 (cs-pwgmsn21-20230915), Table "Media Type Names".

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

fn input(media_type: &str) -> JobAttributePlanInput {
    JobAttributePlanInput {
        copies: 1,
        copies_override: None,
        paper_size: "A4".to_string(),
        paper_size_wire: String::new(),
        paper_source: "TRAY1".to_string(),
        paper_source_wire: String::new(),
        duplex_mode: "AUTO".to_string(),
        color_mode: "AUTO".to_string(),
        quality: "NORMAL".to_string(),
        orientation: "PORTRAIT".to_string(),
        media_type: media_type.to_string(),
        scaling_mode: String::new(),
        page_range: String::new(),
        margins: String::new(),
        reported_scalings: None,
        reported_keywords: None,
        finishings: Vec::new(),
    }
}

#[test]
fn a_keyword_the_printer_reported_is_the_keyword_that_is_sent() {
    // Every one of these is a registered media-type name a printer may list in
    // media-type-supported, and every one of them is a value the picker can hand over.
    for keyword in ["stationery", "photographic", "cardstock", "stationery-heavyweight", "stationery-lightweight"] {
        let plan = build_job_attribute_plan(&input(keyword));
        assert_eq!(
            plan.media_type, keyword,
            "the user picked {keyword} and the plan sent {:?}: the attribute is dropped, so the job prints on the printer's default media",
            plan.media_type
        );
    }
}

#[test]
fn a_heavyweight_choice_is_sent_as_the_registered_keyword() {
    // PWG 5101.1-2023 registers "stationery-heavyweight"; "stationery-heavy" is not a name in
    // that document (and the app's own reader, capabilities/ipp_extractor.rs, expects
    // "stationery-heavyweight"). The plan invents "stationery-heavy", which a printer is free
    // to ignore, so heavy paper prints with the plain-paper fusing temperature.
    for app_word in ["Thick", "thick", "heavy", "Heavy"] {
        let plan = build_job_attribute_plan(&input(app_word));
        assert_eq!(
            plan.media_type, "stationery-heavyweight",
            "the plan sent {:?} for {app_word}; the registry's name is stationery-heavyweight",
            plan.media_type
        );
    }
}

#[test]
fn every_keyword_the_reader_accepts_is_sent_by_the_plan() {
    // The accepted set is the reader's own, capabilities/ipp_extractor.rs: `media_type_from_report`
    // maps these names (and the three prefix families below) to a MediaType, so each is a word the
    // app can both show and send. A keyword the reader knows and the plan drops is the same defect
    // as the one above, one level down: two tables in one engine disagreeing about what a keyword is.
    let exact = [
        "stationery",
        "stationery-letterhead",
        "stationery-preprinted",
        "stationery-prepunched",
        "stationery-colored",
        "stationery-heavyweight",
        "stationery-lightweight",
        "photographic",
        "photographic-glossy",
        "photographic-high-gloss",
        "photographic-matte",
        "cardstock",
        "labels",
        "envelope",
        "transparency",
    ];
    for keyword in exact {
        assert_eq!(
            build_job_attribute_plan(&input(keyword)).media_type,
            keyword,
            "the reader accepts {keyword} and the plan drops it"
        );
    }
    // The three families the reader accepts by prefix, not by name.
    for keyword in ["cardstock-letter", "envelope-dl", "labels-jis"] {
        assert_eq!(
            build_job_attribute_plan(&input(keyword)).media_type,
            keyword,
            "the reader accepts {keyword} by prefix and the plan drops it"
        );
    }
}

#[test]
fn a_word_the_reader_does_not_know_still_sends_nothing() {
    // Accepting the reader's vocabulary is not passthrough: an unregistered word is still omitted
    // so the printer's own default media type applies.
    for keyword in ["", "auto", "garbage", "stationery-heavymetal", "photographic-paper"] {
        assert_eq!(
            build_job_attribute_plan(&input(keyword)).media_type,
            "",
            "{keyword} is not a keyword the reader accepts and the plan sent it"
        );
    }
}
