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
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

use ipp::{job_options_refusal, parse_job_options, IppEndpointInput, IppJobOptions};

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
