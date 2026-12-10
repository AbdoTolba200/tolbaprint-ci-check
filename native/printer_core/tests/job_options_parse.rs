//! A job whose options do not parse must be refused, not sent with the defaults.
//!
//! lib.rs:1057 used to read the option JSON with
//! `serde_json::from_str::<IppJobOptions>(..).unwrap_or_default()`. The default set is not an
//! empty set: it clears `secure_print_requested` and its PIN, and drops the media, sides, colour,
//! scaling and page range the user chose. A corrupt option string therefore printed the document
//! openly on the printer's defaults, and the job looked like it had been sent as asked.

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

mod support;

use ipp::{job_options_refusal, parse_job_options, IppEndpointInput, IppJobOptions};
use support::{
    http_ipp_ok, ipp_endpoint, job_attributes, print_job, print_job_success_body,
    spawn_fake_http_server, Attr, HttpBehavior, TAG_ENUM,
};

fn input() -> IppEndpointInput {
    IppEndpointInput {
        host: "192.0.2.10".to_string(),
        port: 631,
        path: "/ipp/print".to_string(),
        service_type: "_ipp._tcp".to_string(),
        protocol_hint: "ipp".to_string(),
        timeout_ms: 5000,
        allow_self_signed_tls: false,
    }
}

#[test]
fn a_corrupt_option_set_is_an_error_not_a_default_set() {
    // printQuality is an integer on IppJobOptions, so a string is a corrupt option set.
    let error = parse_job_options(r#"{"printQuality":"high"}"#)
        .expect_err("a corrupt option set parsed as if the user had chosen nothing");
    assert!(!error.is_empty(), "the refusal carries no reason");
}

#[test]
fn a_pin_job_whose_options_do_not_parse_does_not_become_an_open_job() {
    // The harm the default set does: the secure-print flag and the PIN vanish, so a held job
    // would print on the first sheet through the tray.
    let corrupt = r#"{"securePrintRequested":true,"securePrintPin":"4821","printQuality":"high"}"#;
    assert!(
        parse_job_options(corrupt).is_err(),
        "a corrupt PIN job fell back to a set with the PIN cleared"
    );
}

#[test]
fn an_absent_option_string_is_the_default_set() {
    // No options is not corrupt options: the caller sends "" when the user changed nothing.
    assert!(parse_job_options("").is_ok());
    assert!(parse_job_options("   ").is_ok());
    assert_eq!(
        parse_job_options("").unwrap().media_type,
        IppJobOptions::default().media_type
    );
}

#[test]
fn the_refusal_sends_nothing_and_says_why() {
    let refused = job_options_refusal("Print-Job", input(), "trace-1", "bad options");
    assert!(!refused.ok, "a refused job reported ok");
    assert_eq!(refused.outcome, "failed");
    assert_eq!(refused.reason, "INVALID_JOB_OPTIONS");
    assert_eq!(refused.error, "bad options");
    assert_eq!(refused.operation, "Print-Job");
    assert_eq!(refused.trace_request_id, "trace-1");
    // Nothing reached the printer.
    assert_eq!(refused.http_post_count, 0);
    assert_eq!(refused.tcp_reachable, false);
}

// ---------------------------------------------------------------------------------------------
// The JSON seam: the Kotlin bridge hands the engine option JSON, and the engine turns it into
// attributes. Every wire test elsewhere builds IppJobOptions by hand, which is a shape the app
// never produces - so a renamed serde field or a drifted Kotlin key would drop the finishing at
// this seam while all of those tests stayed green. These two tests start from the JSON and end at
// the bytes, and they walk the attributes the engine wrote rather than scanning the body, so a
// byte pattern that is not the attribute cannot satisfy them.
// ---------------------------------------------------------------------------------------------

/// Sends one Print-Job with options that arrived as JSON, and returns what the printer's end
/// recorded, walked as IPP job attributes.
fn send_options_json(json: &str) -> (support::engine_ipp::IppOperationResult, Vec<Attr>) {
    let options = parse_job_options(json).expect("the options JSON must parse");
    let body = print_job_success_body(1, 42, 9);
    let mut server = spawn_fake_http_server(1, HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job(
        ipp_endpoint(server.port, 2000),
        "Seam.pdf",
        "application/pdf",
        b"%PDF-1.7 job-options-seam",
        1,
        options,
        "job-options-seam",
    );
    server.join();
    assert!(
        result.ok,
        "expected success, reason={} error={}",
        result.reason, result.error
    );
    let request = server.request(0).expect("one request recorded");
    (result, job_attributes(&request.body))
}

/// What it would catch: the Kotlin side putting the finishing in the JSON under a key the engine no
/// longer reads, or the serde field being renamed. The job would go out plain - paper comes out
/// unstapled with nothing anywhere saying why - while every test that builds IppJobOptions by hand
/// still passed.
#[test]
fn a_finishing_named_in_the_job_options_reaches_the_wire_as_its_enum() {
    let (result, attrs) = send_options_json(r#"{"finishings":["staple"]}"#);

    assert!(
        result.request_has_finishings,
        "the engine did not report a finishing in the request it sent"
    );
    let finishing: Vec<&Attr> = attrs.iter().filter(|a| a.name == "finishings").collect();
    assert_eq!(
        finishing.len(),
        1,
        "expected exactly one finishings attribute in the walked request, got {:?}",
        attrs
    );
    assert_eq!(
        finishing[0].tag, TAG_ENUM,
        "finishings must be a 1setOf of enums (0x23), got tag 0x{:02X}",
        finishing[0].tag
    );
    assert_eq!(
        finishing[0].enum_value(),
        4,
        "staple is RFC 8011 finishings enum 4 (staple-top-left); the wire carried {}",
        finishing[0].enum_value()
    );
    assert!(
        result.finishings_note.is_empty(),
        "nothing was unmapped, so there must be no note: {}",
        result.finishings_note
    );
}

/// What it would catch: an option set that asked for no finishing growing a finishings attribute
/// anyway - an empty 1setOf, or a "none" - which a printer may read as a request for no finishing
/// rather than as silence, and which would make every job carry a claim the person never made.
#[test]
fn a_job_that_asked_for_no_finishing_carries_no_finishings_attribute() {
    for json in [r#"{}"#, "", r#"{"copies":2}"#] {
        let options = parse_job_options(json).expect("the options JSON must parse");
        assert!(
            options.finishings.is_empty(),
            "the parsed options asked for a finishing from {json:?}: {:?}",
            options.finishings
        );

        let (result, attrs) = send_options_json(json);
        assert!(
            !result.request_has_finishings,
            "the engine reported a finishing for {json:?}"
        );
        assert!(
            attrs.iter().all(|a| a.name != "finishings"),
            "the request carried a finishings attribute for {json:?}: {:?}",
            attrs
        );
        assert!(
            result.finishings_note.is_empty(),
            "nothing was asked for, so there is nothing to report as unmapped: {}",
            result.finishings_note
        );
    }
}

/// What it would catch: a name the app does not model being substituted with a neighbouring enum on
/// its way out, or the note going missing. The person asked for a finishing the app cannot express;
/// the honest outcome is the mapped one sent, the unmapped one named in the note, and nothing
/// invented in between - and that has to hold when the name arrives as JSON, not only when the
/// options are built by hand.
#[test]
fn an_unmapped_finishing_named_in_the_job_options_is_reported_not_substituted() {
    let (result, attrs) = send_options_json(r#"{"finishings":["staple","emboss"]}"#);

    assert!(result.request_has_finishings, "the mapped finishing was not sent");
    let finishing: Vec<&Attr> = attrs.iter().filter(|a| a.name == "finishings").collect();
    assert_eq!(
        finishing.len(),
        1,
        "expected one finishings attribute, got {:?}",
        attrs
    );
    assert_eq!(
        finishing[0].enum_value(),
        4,
        "the mapped name must still be staple (4); nothing may be substituted for emboss"
    );
    assert!(
        result.finishings_note.contains("emboss"),
        "the unmapped name must be reported in the note, got {:?}",
        result.finishings_note
    );
}
