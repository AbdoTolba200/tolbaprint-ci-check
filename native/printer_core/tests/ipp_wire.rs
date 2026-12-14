//! Wire-level tests for the REAL IPP engine (src/ipp.rs, compiled verbatim
//! into this test binary via tests/support) against a fake IPP printer
//! speaking real HTTP/1.1 + IPP binary over local 127.0.0.1 TCP sockets.

mod support;

// Engine modules import each other through crate:: so this binary declares them too.
#[allow(dead_code)]
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;
// snmp.rs asks the probe allow-list at construction (spec 51.4), so this binary declares it too.
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;


// The engine modules reach the shared duplicate-suppression answer through
// `crate::duplicate_suppression`, so this binary declares the same module.
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

use support::{
    http_ipp_error, http_ipp_ok, http_ipp_ok_chunked, http_ipp_ok_truncated, ipp_endpoint,
    ipp_error_body, print_job, print_job_success_body, printer_attributes_body,
    spawn_fake_http_server, IppJobOptions, IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED,
    IPP_SERVER_ERROR_BUSY, IPP_SERVER_ERROR_INTERNAL,
};
use std::time::{Duration, Instant};

const TRACE: &str = "wire-test";
const DOC: &[u8] = b"%PDF-1.7 wire-test";

fn do_print_job(port: u16, timeout_ms: i32) -> support::engine_ipp::IppOperationResult {
    print_job(
        ipp_endpoint(port, timeout_ms),
        "Wire Test.pdf",
        "application/pdf",
        DOC,
        1,
        IppJobOptions::default(),
        TRACE,
    )
}

/// (a) Successful Print-Job: ok=true, job-id 42, definitive outcome, real
/// HTTP+IPP request observed on the wire.
#[test]
fn print_job_success_returns_job_id_and_is_definitive() {
    let body = print_job_success_body(7, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(
        result.ok,
        "expected success, reason={} error={}",
        result.reason, result.error
    );
    assert_eq!(result.job_id, 42);
    assert_eq!(result.job_state, 9);
    // The outcome field said "failed" here until the defect it hid was found: the constructor's
    // default was never overwritten on the accepted branch, so an accepted job reported a failed
    // outcome to every reader of the result JSON. This assertion is the one that fails against
    // that tree.
    assert_eq!(result.outcome, "success");
    assert_eq!(result.ipp_status_code, 0);
    assert_eq!(result.ipp_status_text, "successful-ok");
    assert_eq!(result.http_status, 200);
    assert!(!result.classification.is_empty(), "classification must be present");
    assert_eq!(result.classification, "CustomIPP", "http + non-631 port + /ipp/print");

    // The fake printer must have seen a real engine-built IPP request.
    assert_eq!(server.connections(), 1);
    let request = server.request(0).expect("one request recorded");
    let header = String::from_utf8_lossy(&request.header);
    assert!(
        header.starts_with("POST /ipp/print HTTP/1.1\r\n"),
        "engine must POST to the endpoint path, got: {header}"
    );
    assert!(header.contains("Content-Type: application/ipp"));
    assert!(header.contains("Connection: close"));
    assert!(
        header.contains(&format!("Content-Length: {}", request.body.len())),
        "Content-Length must match the body actually sent"
    );
    assert_eq!(&request.body[0..2], &[0x01, 0x01], "IPP version 1.1");
    assert_eq!(
        u16::from_be_bytes([request.body[2], request.body[3]]),
        0x0002,
        "Print-Job op-code"
    );
    assert!(
        request.body.ends_with(DOC),
        "document bytes must reach the wire as the IPP payload tail"
    );
}

/// (b) Printer-level rejection (client-error-attributes-or-values-not-supported)
/// is a DEFINITIVE failure: safe to surface to the user, no uncertainty.
#[test]
fn print_job_ipp_client_error_is_a_definitive_failure() {
    let body = ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 11);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(
        result.outcome,
        "failed",
        "an explicit IPP rejection is definitive — retrying cannot help"
    );
    assert_eq!(result.ipp_status_code, 0x040B);
    assert_eq!(
        result.ipp_status_text,
        "client-error-attributes-or-values-not-supported"
    );
    assert_eq!(result.http_status, 200);
}

/// (c) server-error-busy (0x0507) is likewise a definitive IPP-level failure.
#[test]
fn print_job_server_busy_is_a_definitive_failure() {
    let body = ipp_error_body(IPP_SERVER_ERROR_BUSY, 12);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(result.outcome, "failed");
    assert_eq!(result.ipp_status_code, 0x0507);
    assert_eq!(result.ipp_status_text, "server-error-busy");
}

/// (d) HTTP 500 with a valid IPP error body: the endpoint answered at the HTTP
/// layer but never confirmed the IPP operation.
#[test]
fn http_500_with_ipp_body_is_reachable_but_unconfirmed() {
    let body = ipp_error_body(IPP_SERVER_ERROR_INTERNAL, 13);
    let mut server = spawn_fake_http_server(
        1,
        support::HttpBehavior::Respond(http_ipp_error(500, "Internal Server Error", &body)),
    );
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(result.http_status, 500);
    assert_eq!(result.classification, "ReachableButUnconfirmed");
    assert_eq!(result.outcome, "failed");
}

/// (e) Connection refused (no listener on the port): clean, definitive
/// connectivity failure classified as Limited.
///
/// Platform note: on this machine (Windows 11 24H2) the loopback RST for a
/// closed port arrives only after ~2.0 s, so the timeout passed here (3500 ms,
/// kept by the engine since it is above the 900 ms floor) observes the genuine
/// refusal rather than a client-side timeout. Both paths end in the same
/// Limited/failed classification; the long timeout just exercises the refused
/// branch specifically.
#[test]
fn connection_refused_is_a_limited_failure() {
    let port = support::find_closed_loopback_port();
    let result = do_print_job(port, 3500);

    assert!(!result.ok);
    assert_eq!(result.classification, "Limited");
    assert_eq!(result.outcome, "failed");
    assert_eq!(result.http_status, 0, "no HTTP exchange happened");
    assert_eq!(result.ipp_status_code, -1, "no IPP status was ever seen");
    assert!(!result.error.is_empty());
}

/// (f) CRITICAL duplicate-prevention contract: the request body fully reached
/// the wire, then the server closed without responding. The engine must report
/// outcome="uncertain" because the printer may have processed the job.
#[test]
fn dropped_response_after_full_request_body_is_uncertain() {
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::CloseWithoutResponse);
    let result = do_print_job(server.port, 2000);
    server.join();

    // Proof the engine's IPP body actually reached the fake printer.
    let request = server.request(0).expect("request must have been received");
    assert_eq!(&request.body[0..2], &[0x01, 0x01]);
    assert!(request.body.ends_with(DOC));

    assert!(!result.ok);
    assert_eq!(
        result.outcome,
        "uncertain",
        "body reached the wire and no response arrived — callers MUST NOT auto-retry"
    );
    assert_eq!(result.classification, "Limited");
    assert_eq!(result.ipp_status_code, -1);
}

/// (g) 200 OK whose body is not a decodable IPP payload: the printer may have
/// accepted the job, so the outcome must be uncertain.
#[test]
fn malformed_ipp_body_on_200_is_uncertain() {
    let mut server = spawn_fake_http_server(
        1,
        support::HttpBehavior::Respond(http_ipp_ok(b"this is not an IPP payload at all")),
    );
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(result.outcome, "uncertain");
    assert_eq!(result.classification, "ReachableButUnconfirmed");
    assert_eq!(result.http_status, 200);
}

/// (h) Content-Length truncation: the server declares more bytes than it sends,
/// then closes. The engine must not panic; the truncated IPP body fails to
/// decode mid-attribute, so the honest outcome is uncertain (the job may have
/// printed). Documented actual behavior: HTTP read "succeeds" (EOF), the
/// shorter-than-declared body is kept as-is, IPP decode fails -> uncertain.
#[test]
fn truncated_response_does_not_panic_and_is_uncertain() {
    let body = print_job_success_body(21, 42, 9);
    assert!(body.len() > 16, "truncation must cut inside the body");
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok_truncated(&body)));
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(result.outcome, "uncertain");
    assert_eq!(result.classification, "ReachableButUnconfirmed");
    // No panic reaching this line is itself part of the contract.
}

/// (i) Get-Job-Attributes for job 42 with job-state 9 (completed) on the wire.
#[test]
fn get_job_attributes_reads_job_state() {
    let body = print_job_success_body(31, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = support::get_job_attributes(ipp_endpoint(server.port, 2000), 42, TRACE);
    server.join();

    assert!(result.ok, "reason={}", result.reason);
    assert_eq!(result.operation, "Get-Job-Attributes");
    assert_eq!(result.job_state, 9);
    assert_eq!(result.job_id, 42);
    // Same field, same branch: an accepted Get-Job-Attributes is a success, not a leftover default.
    assert_eq!(result.outcome, "success");

    let request = server.request(0).expect("request recorded");
    assert_eq!(
        u16::from_be_bytes([request.body[2], request.body[3]]),
        0x0009,
        "Get-Job-Attributes op-code"
    );
    assert!(
        request.body.windows(6).any(|w| w == b"job-id"),
        "request must carry the job-id attribute name"
    );
    assert!(
        request.body.windows(4).any(|w| w == 42i32.to_be_bytes()),
        "request must encode job-id 42 as an IPP integer"
    );
}

/// (j) Get-Printer-Attributes: copies-supported encoded as range-of-integer
/// 1-99 must surface as "1-99".
#[test]
fn get_printer_attributes_parses_copies_supported_range() {
    let body = printer_attributes_body(41);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();

    assert!(result.ok, "reason={}", result.reason);
    assert_eq!(result.operation, "Get-Printer-Attributes");
    assert!(result.copies_supported_reported);
    assert_eq!(result.copies_supported_values, "1-99");
    let entry = result
        .attributes
        .iter()
        .find(|a| a.name == "copies-supported")
        .expect("copies-supported attribute must be listed");
    assert_eq!(entry.value, "1-99");
    assert_eq!(entry.value_tag, "0x33", "range-of-integer value tag");

    let request = server.request(0).expect("request recorded");
    assert_eq!(
        u16::from_be_bytes([request.body[2], request.body[3]]),
        0x000B,
        "Get-Printer-Attributes op-code"
    );
}

/// (k) A server that answers only after 3000 ms against an 800 ms requested
/// timeout: the engine must give up instead of hanging. Documented actual
/// behavior: the engine clamps the timeout to a 900 ms floor (src/ipp.rs
/// `send_http_ipp`: timeout_ms.max(900)), so the read times out at ~900 ms;
/// because the request body already reached the wire, the outcome is uncertain.
#[test]
fn slow_response_beyond_timeout_returns_without_hanging() {
    let body = print_job_success_body(51, 42, 9);
    let mut server = spawn_fake_http_server(
        1,
        support::HttpBehavior::RespondAfterDelay {
            delay_ms: 3000,
            response: http_ipp_ok(&body),
        },
    );
    let started = Instant::now();
    let result = do_print_job(server.port, 800);
    let elapsed = started.elapsed();
    server.join();

    assert!(
        elapsed < Duration::from_secs(5),
        "engine took {elapsed:?} — must return without hanging"
    );
    assert!(!result.ok);
    assert_eq!(
        result.outcome,
        "uncertain",
        "request body reached the wire, response never arrived before the timeout"
    );
    assert_eq!(result.classification, "Limited");
}

/// (l) Chunked transfer-encoding responses must be decoded correctly
/// (Content-Length and chunked are the two framings real printers use).
#[test]
fn chunked_ipp_response_is_decoded() {
    let body = print_job_success_body(61, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok_chunked(&body)));
    let result = do_print_job(server.port, 2000);
    server.join();

    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert_eq!(result.job_id, 42);
    assert_eq!(result.ipp_status_code, 0);
    assert_eq!(result.http_status, 200);
}

// ---------------------------------------------------------------------------
// P-2: orientation-requested (IANA IPP registry, [RFC 8011]: enum 3=portrait, 4=landscape)
// ---------------------------------------------------------------------------

/// Full IPP attribute encoding of `orientation-requested`: TAG_ENUM (0x23),
/// name-length u16 BE, attribute name, value-length u16 BE, 4-byte enum value.
fn orientation_attr_bytes(value: i32) -> Vec<u8> {
    let mut needle = Vec::new();
    needle.push(support::TAG_ENUM);
    needle.extend_from_slice(&21u16.to_be_bytes()); // "orientation-requested".len()
    needle.extend_from_slice(b"orientation-requested");
    needle.extend_from_slice(&4u16.to_be_bytes());
    needle.extend_from_slice(&value.to_be_bytes());
    needle
}

fn print_job_with_options(
    port: u16,
    options: IppJobOptions,
) -> support::engine_ipp::IppOperationResult {
    print_job(
        ipp_endpoint(port, 2000),
        "Options Test.pdf",
        "application/pdf",
        DOC,
        1,
        options,
        TRACE,
    )
}

/// (m) orientation "portrait" travels on the wire as enum 3 and "landscape" as
/// enum 4, which is what the IANA IPP registry says (`orientation-requested,3,portrait`
/// and `orientation-requested,4,landscape`, both referenced to RFC 8011); diagnostics
/// flag set, rejection note empty. This test used to assert the reverse, which is how the
/// inversion in `orientation_requested_enum` survived: the test was wrong, not the code.
#[test]
fn orientation_requested_is_encoded_on_the_wire() {
    for (token, expected_enum) in [("portrait", 3i32), ("landscape", 4i32)] {
        let body = print_job_success_body(72, 42, 9);
        let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
        let result = print_job_with_options(
            server.port,
            IppJobOptions {
                orientation: token.to_string(),
                ..IppJobOptions::default()
            },
        );
        server.join();

        assert!(result.ok, "reason={} error={}", result.reason, result.error);
        assert!(result.request_has_orientation_requested);
        assert!(
            result.orientation_requested_note.is_empty(),
            "a mapped orientation must not produce a rejection note"
        );
        let request = server.request(0).expect("request recorded");
        let needle = orientation_attr_bytes(expected_enum);
        assert!(
            request.body.windows(needle.len()).any(|w| w == needle),
            "request must encode orientation-requested enum {expected_enum} for '{token}'"
        );
    }
}

/// (n) Empty/AUTO orientation: the attribute is omitted entirely (printer
/// default applies) and the diagnostics flag stays false with no note.
#[test]
fn orientation_requested_omitted_when_unset_on_the_wire() {
    for empty in ["", "   ", "AUTO", "auto"] {
        let body = print_job_success_body(73, 42, 9);
        let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
        let result = print_job_with_options(
            server.port,
            IppJobOptions {
                orientation: empty.to_string(),
                ..IppJobOptions::default()
            },
        );
        server.join();

        assert!(result.ok, "reason={} error={}", result.reason, result.error);
        assert!(!result.request_has_orientation_requested);
        assert!(
            result.orientation_requested_note.is_empty(),
            "AUTO/empty is a legitimate printer-default request, not a rejection"
        );
        let request = server.request(0).expect("request recorded");
        for value in [3i32, 4i32] {
            let needle = orientation_attr_bytes(value);
            assert!(
                !request.body.windows(needle.len()).any(|w| w == needle),
                "orientation-requested must be absent for '{empty}'"
            );
        }
    }
}

/// (o) An unmapped orientation token (e.g. reverse-landscape) is never claimed
/// on the user's behalf: the attribute is omitted, the diagnostics flag stays
/// false, and the operation result carries a rejection note naming the token.
#[test]
fn invalid_orientation_omitted_with_diagnostics_note_on_the_wire() {
    let body = print_job_success_body(74, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job_with_options(
        server.port,
        IppJobOptions {
            orientation: "reverse-landscape".to_string(),
            ..IppJobOptions::default()
        },
    );
    server.join();

    assert!(result.ok, "attribute omission is not a job failure");
    assert!(!result.request_has_orientation_requested);
    assert!(
        result.orientation_requested_note.contains("reverse-landscape"),
        "note must name the rejected token, got: {}",
        result.orientation_requested_note
    );
    let request = server.request(0).expect("request recorded");
    for value in [3i32, 4i32] {
        let needle = orientation_attr_bytes(value);
        assert!(
            !request.body.windows(needle.len()).any(|w| w == needle),
            "invalid orientation must not reach the wire"
        );
    }
}

// ---------------------------------------------------------------------------
// P-3: media-type keyword (PWG 5100.13 tokens)
// ---------------------------------------------------------------------------

/// Full IPP attribute encoding of a `media-type` keyword value.
fn media_type_attr_bytes(value: &[u8]) -> Vec<u8> {
    let mut needle = Vec::new();
    needle.push(support::TAG_KEYWORD);
    needle.extend_from_slice(&10u16.to_be_bytes()); // "media-type".len()
    needle.extend_from_slice(b"media-type");
    needle.extend_from_slice(&(value.len() as u16).to_be_bytes());
    needle.extend_from_slice(value);
    needle
}

/// (p) A non-auto media type travels on the wire as a `media-type` keyword.
#[test]
fn media_type_keyword_is_encoded_on_the_wire() {
    let body = print_job_success_body(75, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job_with_options(
        server.port,
        IppJobOptions {
            media_type: "photographic".to_string(),
            ..IppJobOptions::default()
        },
    );
    server.join();

    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert!(result.request_has_media_type);
    let request = server.request(0).expect("request recorded");
    let needle = media_type_attr_bytes(b"photographic");
    assert!(
        request.body.windows(needle.len()).any(|w| w == needle),
        "request must encode the media-type keyword"
    );
}

/// (q) Blank media type: keyword omitted, diagnostics flag stays false. (The
/// Rust engine is a non-empty passthrough; Auto/UNKNOWN mapping is Kotlin-side.)
#[test]
fn media_type_keyword_omitted_when_unset_on_the_wire() {
    for blank in ["", "   "] {
        let body = print_job_success_body(76, 42, 9);
        let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
        let result = print_job_with_options(
            server.port,
            IppJobOptions {
                media_type: blank.to_string(),
                ..IppJobOptions::default()
            },
        );
        server.join();

        assert!(result.ok, "reason={} error={}", result.reason, result.error);
        assert!(!result.request_has_media_type);
        let request = server.request(0).expect("request recorded");
        let needle = media_type_attr_bytes(b"photographic");
        assert!(
            !request.body.windows(needle.len()).any(|w| w == needle),
            "media-type must be absent for '{blank}'"
        );
    }
}

// ---------------------------------------------------------------------------
// Area E batch E4 (spec 41.4). Written, not compiled, not run.
// ---------------------------------------------------------------------------

/// Row 41.4, an open port with no protocol: the port accepts and sends bytes that are not
/// HTTP or IPP. Get-Printer-Attributes must fail without a panic and without any
/// capability or IPP status.
#[test]
fn row_41_4_open_port_that_speaks_no_protocol_is_not_a_printer() {
    let mut server = spawn_fake_http_server(
        1,
        support::HttpBehavior::Respond(b"220 hello, this is not a printer\r\n".to_vec()),
    );
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(!result.ok);
    assert_eq!(result.ipp_status_code, -1, "no IPP status was ever seen");
    assert!(result.attributes.is_empty(), "no attribute is invented from garbage");
}

/// Row 41.4, a job accepted with no paper-out confirmation: the printer says the job is
/// pending (3). The engine reports pending and never completed (9).
#[test]
fn row_41_4_job_accepted_but_not_completed_is_reported_as_pending() {
    let body = print_job_success_body(9, 43, 3);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = do_print_job(server.port, 2000);
    server.join();
    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert_eq!(result.job_id, 43);
    assert_eq!(result.job_state, 3);
    assert_ne!(result.job_state, 9, "accepted is not printed");
}


// ---------------------------------------------------------------------------
// Requested-attribute list on the wire (spec 6.20-6.26, 43.2, 43.4, 43.5)
// ---------------------------------------------------------------------------

const REQUESTED_ON_THE_WIRE: [&str; 12] = [
    "print-scaling-supported",
    "media-top-margin-supported",
    "media-bottom-margin-supported",
    "media-left-margin-supported",
    "media-right-margin-supported",
    "job-creation-attributes-supported",
    "job-account-id-supported",
    "job-accounting-user-id-supported",
    "job-hold-until-supported",
    "job-password-supported",
    "job-password-length-supported",
    "orientation-requested-supported",
];

fn contains_bytes(haystack: &[u8], needle: &[u8]) -> bool {
    haystack.windows(needle.len()).any(|w| w == needle)
}

/// The request that really leaves the socket names every attribute the app later reads. A
/// printer that honours requested-attributes returns nothing for a name that is not here.
#[test]
fn get_printer_attributes_request_on_the_wire_names_scaling_margins_accounting_and_secure_print() {
    let body = printer_attributes_body(41);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let _ = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    let request = server.request(0).expect("request recorded");
    for name in REQUESTED_ON_THE_WIRE {
        assert!(
            contains_bytes(&request.body, name.as_bytes()),
            "{name} is missing from the Get-Printer-Attributes request body"
        );
        // Length-prefixed as a keyword value (tag 0x44 or the additional-value form).
        let mut encoded = (name.len() as u16).to_be_bytes().to_vec();
        encoded.extend_from_slice(name.as_bytes());
        assert!(contains_bytes(&request.body, &encoded), "{name} is not encoded as an IPP value");
    }
}

/// RFC 8011 4.2.1: the request names orientation-requested-supported, and the printer's own answer
/// is parsed. The app puts orientation-requested on every job it orients but never asked which
/// values the device declares, so the control could offer an orientation the printer does not have
/// and nothing in the reply could contradict it.
#[test]
fn rfc8011_4_2_1_get_printer_attributes_names_orientation_requested_supported() {
    let name = "orientation-requested-supported";
    // The name is in the request that really leaves the socket.
    let body = printer_attributes_body(41);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let _ = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    let request = server.request(0).expect("request recorded");
    assert!(
        contains_bytes(&request.body, name.as_bytes()),
        "{name} is missing from the Get-Printer-Attributes request body"
    );
    let mut encoded = (name.len() as u16).to_be_bytes().to_vec();
    encoded.extend_from_slice(name.as_bytes());
    assert!(contains_bytes(&request.body, &encoded), "{name} is not encoded as an IPP value");

    // And when the printer answers, both declared values reach the caller. The assertion reads the
    // values rather than the encoding: one attribute with two values and two attributes of one
    // value are both a correct answer, and the caller needs the values, not the grouping.
    use support::{
        attr, build_ipp_body, standard_operation_attrs, IppVal, GROUP_PRINTER_ATTRIBUTES,
        TAG_KEYWORD,
    };
    let mut attrs = standard_operation_attrs();
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, TAG_KEYWORD, name, IppVal::Str("portrait")));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, TAG_KEYWORD, name, IppVal::Str("landscape")));
    let body = build_ipp_body(0, 41, &attrs);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(result.ok, "reason={}", result.reason);
    let joined = result
        .attributes
        .iter()
        .filter(|a| a.name == name)
        .map(|a| a.value.clone())
        .collect::<Vec<_>>()
        .join(",");
    assert!(
        joined.contains("portrait") && joined.contains("landscape"),
        "the printer declared portrait and landscape and the caller got \"{joined}\""
    );
}

/// A printer that returns only some of what was asked for is still a working printer:
/// the missing names are absent, never errors and never invented.
#[test]
fn a_printer_answering_with_fewer_attributes_than_requested_is_ok_and_nothing_is_invented() {
    // printer_attributes_body carries only copies-supported and printer-name.
    let body = printer_attributes_body(41);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(result.ok, "reason={}", result.reason);
    for name in REQUESTED_ON_THE_WIRE {
        assert!(
            !result.attributes.iter().any(|a| a.name == name),
            "{name} was never sent by the printer and must not appear"
        );
    }
    assert!(result.attributes.iter().any(|a| a.name == "printer-name"));
}

/// A printer that answers with the new attributes: scaling, margins, accounting and secure
/// print support all come back populated from a real HTTP exchange.
#[test]
fn a_printer_that_reports_scaling_margins_and_accounting_has_them_parsed() {
    use support::{attr, build_ipp_body, standard_operation_attrs, IppVal, GROUP_PRINTER_ATTRIBUTES, TAG_KEYWORD};
    let mut attrs = standard_operation_attrs();
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, TAG_KEYWORD, "print-scaling-supported", IppVal::Str("fit")));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_INTEGER, "media-top-margin-supported", IppVal::Int(423)));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, TAG_KEYWORD, "job-creation-attributes-supported", IppVal::Str("job-account-id")));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, 0x22, "job-account-id-supported", IppVal::Str("\u{1}")));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, 0x22, "job-accounting-user-id-supported", IppVal::Str("\u{1}")));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, TAG_KEYWORD, "job-hold-until-supported", IppVal::Str("indefinite")));
    let body = build_ipp_body(0, 41, &attrs);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(result.ok, "reason={}", result.reason);
    let value = |name: &str| {
        result
            .attributes
            .iter()
            .find(|a| a.name == name)
            .unwrap_or_else(|| panic!("{name} not parsed"))
            .value
            .clone()
    };
    assert_eq!(value("print-scaling-supported"), "fit");
    assert_eq!(value("media-top-margin-supported"), "423");
    assert_eq!(value("job-creation-attributes-supported"), "job-account-id");
    assert_eq!(value("job-account-id-supported"), "true");
    assert_eq!(value("job-accounting-user-id-supported"), "true");
    assert_eq!(value("job-hold-until-supported"), "indefinite");
}

/// Some firmware refuses the requested-attributes list with 0x040B. The engine asks once more
/// with no list and the printer's full answer is used; two requests, the second unfiltered.
#[test]
fn a_printer_that_refuses_the_attribute_list_is_asked_again_without_one() {
    let refusal = ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 1);
    let full = printer_attributes_body(2);
    // One listener, two connections: refusal first, then the full answer.
    let mut server = spawn_fake_http_server(
        2,
        support::HttpBehavior::Respond(http_ipp_ok(&refusal)),
    );
    // The fake serves the same behaviour for every connection, so check the first leg here
    // (refused, then retried and still refused) and the success leg below.
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(!result.ok);
    assert_eq!(result.ipp_status_code, 0x040B);
    let first = server.request(0).expect("first request");
    let second = server.request(1).expect("the engine must retry once");
    assert!(contains_bytes(&first.body, b"requested-attributes"));
    assert!(
        !contains_bytes(&second.body, b"requested-attributes"),
        "the retry must carry no requested-attributes group"
    );
    assert!(server.request(2).is_none(), "exactly one retry, never a loop");
    let _ = full;
}

/// Row 4.5 both ways. The retry is a success only when the unfiltered reply carries attributes.
#[test]
fn a_printer_that_cannot_filter_attributes_but_answers_the_full_request_is_a_working_printer() {
    let refusal = http_ipp_ok(&ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 1));
    let full = http_ipp_ok(&printer_attributes_body(2));
    let mut server = support::spawn_fake_http_server_sequence(vec![refusal, full]);
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(result.ok, "reason={}", result.reason);
    assert!(!result.attributes.is_empty());
    assert!(result.reason.contains("0x040B"), "the refusal is recorded: {}", result.reason);
    let second = server.request(1).expect("retry request");
    assert!(!contains_bytes(&second.body, b"requested-attributes"));
}

/// The case the original strict-refusal test protected: a device that refuses both requests is never a success.
#[test]
fn a_printer_that_refuses_both_the_filtered_and_the_full_request_is_a_failure_naming_both_refusals() {
    let first = http_ipp_ok(&ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 1));
    let second = http_ipp_ok(&ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 2));
    let mut server = support::spawn_fake_http_server_sequence(vec![first, second]);
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(!result.ok, "a device that refuses everything must not be reported as success. reason={}", result.reason);
    assert_eq!(result.ipp_status_code, 0x040B);
    assert!(result.reason.contains("0x040B"), "reason: {}", result.reason);
    assert!(result.reason.contains("Both attempts were refused"), "reason: {}", result.reason);
    assert!(result.error.contains("Both attempts were refused"), "error: {}", result.error);
    assert!(
        !result.attributes.iter().any(|a| a.group == "printer-attributes"),
        "no printer attribute is invented"
    );
}

#[test]
fn a_printer_that_refuses_the_filter_and_answers_the_full_request_with_nothing_is_a_failure() {
    let refusal = http_ipp_ok(&ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 1));
    // successful-ok with no printer attributes at all
    let empty = http_ipp_ok(&support::build_ipp_body(0, 2, &support::standard_operation_attrs()));
    let mut server = support::spawn_fake_http_server_sequence(vec![refusal, empty]);
    let result = support::get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(!result.ok, "an empty unfiltered answer must not become an empty success");
    assert_eq!(result.ipp_status_code, 0x040B, "the original refusal stays the status");
    assert!(
        result.reason.contains("refused the filtered attribute request"),
        "reason: {}",
        result.reason
    );
    assert!(
        !result.attributes.iter().any(|a| a.group == "printer-attributes"),
        "no printer attribute is invented"
    );
}

// Row 52.26: the copy job options must survive the native encoder and arrive
// at the printer socket as typed IPP attributes, not merely a Kotlin plan.
#[test]
fn copy_job_settings_arrive_at_printer_socket() {
    let body = print_job_success_body(526, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job_with_options(server.port, IppJobOptions {
        media: "iso_a5_148x210mm".to_string(),
        sides: "two-sided-long-edge".to_string(),
        print_color_mode: "color".to_string(),
        print_quality: 5,
        media_type: "photographic".to_string(),
        ..IppJobOptions::default()
    });
    server.join();
    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    let request = server.request(0).expect("copy job reached printer");
    for (tag, name, value) in [
        (0x44u8, "media", b"iso_a5_148x210mm".to_vec()),
        (0x44, "sides", b"two-sided-long-edge".to_vec()),
        (0x44, "print-color-mode", b"color".to_vec()),
        (0x23, "print-quality", 5i32.to_be_bytes().to_vec()),
        (0x44, "media-type", b"photographic".to_vec()),
    ] {
        let mut expected = vec![tag];
        expected.extend_from_slice(&(name.len() as u16).to_be_bytes());
        expected.extend_from_slice(name.as_bytes());
        expected.extend_from_slice(&(value.len() as u16).to_be_bytes());
        expected.extend_from_slice(&value);
        assert!(request.body.windows(expected.len()).any(|w| w == expected),
            "printer did not receive {name}");
    }
}

/// §34.20 and the duplicate-print class: a second submission with the same idempotency key, after
/// the first ended uncertain, must open no second connection at all.
///
/// Catches: a resend that reaches the printer after an outcome nobody resolved - the job prints
/// twice - and a refusal that still opens a socket before deciding. The first call reads a full
/// request and gets no response (CloseWithoutResponse), which is the uncertain outcome: the printer
/// may have processed it. The second call targets the same host and port with the same key, and the
/// server is given room for a second connection on purpose, so if the guard is missing the second
/// connection is made and counted here rather than being invisible.
#[test]
fn a_resend_after_an_uncertain_outcome_opens_no_second_connection() {
    let mut server = spawn_fake_http_server(2, support::HttpBehavior::CloseWithoutResponse);

    let mut options = IppJobOptions::default();
    options.idempotency_key = "wire-duplicate-1".to_string();
    options.resend_uncertain = false;

    let first = print_job_with_options(server.port, options.clone());
    assert_eq!(
        first.outcome, "uncertain",
        "a full request with no response is uncertain, reason={}",
        first.reason
    );
    assert_eq!(server.connections(), 1, "the first submission must reach the wire");

    let second = print_job_with_options(server.port, options);
    // Not server.join(): the fake server is holding a second connection slot open on purpose, and
    // joining would block on a connection that must never come. Give a real resend time to arrive
    // instead, then count.
    std::thread::sleep(Duration::from_millis(200));

    assert!(
        !second.ok,
        "a refused resend is not a success: {}",
        second.reason
    );
    assert_eq!(
        second.classification, "PossiblyAlreadyPrinted",
        "the refusal must say why it refused: {}",
        second.reason
    );
    assert!(
        second.reason.contains("Nothing was sent"),
        "the refusal must state that nothing went out: {}",
        second.reason
    );
    assert_eq!(
        server.connections(),
        1,
        "the refused resend must open no second connection"
    );
    assert!(
        server.request(0).is_some(),
        "the first submission's request must be recorded"
    );
    assert!(
        server.request(1).is_none(),
        "exactly one request body may reach the printer"
    );
}
// ---------------------------------------------------------------------------
// Margins, booklet and output bin: read from a real Get-Printer-Attributes
// response, then sent on a real Print-Job, over loopback TCP.
// ---------------------------------------------------------------------------

/// The three settings a print row used to be unable to offer. This drives the whole read
/// path: a printer answers Get-Printer-Attributes with the margin quartet, media-col members,
/// booklet making and two output bins; the engine reads that reply off a socket and the
/// extractor turns it into the three settings, each with the device's own values.
#[test]
fn margins_booklet_and_output_bin_are_read_from_a_printer_that_reports_them() {
    use support::{attr, build_ipp_body, IppVal, GROUP_PRINTER_ATTRIBUTES, IPP_SUCCESSFUL_OK};
    use support::engine_ipp::get_printer_attributes;

    let mut attrs = support::standard_operation_attrs();
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_NAME_WITHOUT_LANGUAGE, "printer-name", IppVal::Str("Wire Test 900")));
    for edge in [
        "media-top-margin-supported",
        "media-bottom-margin-supported",
        "media-left-margin-supported",
        "media-right-margin-supported",
    ] {
        attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_INTEGER, edge, IppVal::Int(423)));
    }
    for member in [
        "media-top-margin",
        "media-bottom-margin",
        "media-left-margin",
        "media-right-margin",
    ] {
        attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_KEYWORD, "media-col-supported", IppVal::Str(member)));
    }
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_ENUM, "finishings-supported", IppVal::Enum(3)));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_ENUM, "finishings-supported", IppVal::Enum(13)));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_KEYWORD, "output-bin-supported", IppVal::Str("face-down")));
    attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_KEYWORD, "output-bin-supported", IppVal::Str("stacker-1")));
    // media-col is on the list because the device says it accepts it: without that the margin
    // is not offered, which is the check this fixture now exercises rather than skips.
    for name in ["copies", "media", "media-col", "finishings", "output-bin"] {
        attrs.push(attr(GROUP_PRINTER_ATTRIBUTES, support::TAG_KEYWORD, "job-creation-attributes-supported", IppVal::Str(name)));
    }
    let body = build_ipp_body(IPP_SUCCESSFUL_OK, 7, &attrs);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let reply = get_printer_attributes(ipp_endpoint(server.port, 2000), TRACE);
    server.join();
    assert!(reply.ok, "reason={} error={}", reply.reason, reply.error);

    let capabilities = capabilities::ipp_extractor::IppCapabilityExtractor::new()
        .parse_attributes(capabilities::ipp_extractor::ReportedAttributes::from_entries(&reply.attributes))
        .capabilities;
    let margins = capabilities.margin_job_support();
    assert!(margins.available, "reason: {}", margins.reason);
    assert_eq!(margins.min_margins_hundredths_of_mm.expect("quartet").top, Some(423));
    assert_eq!(margins.margin_values_hundredths_of_mm.expect("sets").top, vec![423]);
    let booklet = capabilities.booklet_job_support();
    assert!(booklet.available, "reason: {}", booklet.reason);
    assert_eq!(booklet.finishing_value, Some(13));
    let bins = capabilities.output_bin_job_support();
    assert!(bins.available, "reason: {}", bins.reason);
    assert_eq!(bins.values, vec!["face-down", "stacker-1"]);
}

/// The same three choices, chosen, on a real Print-Job: the body carries one media-col
/// collection with the four margins, finishings 13 and the chosen bin, and the result says
/// each one went out.
#[test]
fn the_chosen_margins_booklet_and_bin_reach_the_printer_on_a_print_job() {
    let body = print_job_success_body(91, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job_with_options(
        server.port,
        IppJobOptions {
            margin_top: Some(423),
            margin_bottom: Some(423),
            margin_left: Some(423),
            margin_right: Some(423),
            finishings: vec!["booklet".to_string()],
            output_bin: "stacker-1".to_string(),
            ..IppJobOptions::default()
        },
    );
    server.join();
    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert!(result.request_has_margins);
    assert!(result.request_has_finishings);
    assert!(result.request_has_output_bin);

    let request = server.request(0).expect("request recorded");
    let text = String::from_utf8_lossy(&request.body);
    for member in [
        "media-col",
        "media-top-margin",
        "media-bottom-margin",
        "media-left-margin",
        "media-right-margin",
        "finishings",
        "output-bin",
        "stacker-1",
    ] {
        assert!(text.contains(member), "{member} is not on the wire");
    }
}

/// A printer that reports none of the three is never sent any of them: the job body carries
/// no media-col, no finishings and no output-bin, and the result says so.
#[test]
fn a_printer_that_reports_none_of_the_three_is_sent_none_of_them() {
    let body = print_job_success_body(92, 42, 9);
    let mut server = spawn_fake_http_server(1, support::HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job_with_options(server.port, IppJobOptions::default());
    server.join();
    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert!(!result.request_has_margins);
    assert!(!result.request_has_finishings);
    assert!(!result.request_has_output_bin);
    let request = server.request(0).expect("request recorded");
    let text = String::from_utf8_lossy(&request.body);
    for absent in ["media-col", "media-top-margin", "finishings", "output-bin"] {
        assert!(!text.contains(absent), "{absent} must not be on the wire");
    }
}
