//! Whole-row tests for spec rows 10.2, 10.3 and 10.4 (area E, batch E8).
//! Written, not compiled, not run.
//!
//! The engine modules are compiled into this test binary verbatim via
//! tests/support (ipp.rs, net.rs) and `#[path]` (protocol_detector.rs,
//! duplicate_suppression.rs), so every assertion runs the shipping code
//! against fake servers on real 127.0.0.1 sockets. No real printer is
//! involved; the rows stay open until a device run confirms them.
//!
//! 10.2: protocol support is reported per capability, never assumed.
//! 10.3: the engine carries per-protocol duplicate-submission answers and
//!       never resends a job whose submission outcome is uncertain.
//! 10.4: transport success is not print completion; job state comes from
//!       IPP job-id + Get-Job-Attributes, and protocols without real
//!       confirmation say so.

mod support;

// Engine modules import each other through crate:: so this binary declares them too.
#[allow(dead_code)]
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;

// The engine modules reach the shared duplicate-suppression answer through
// `crate::duplicate_suppression`, so this binary declares the same module.
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

// The engine modules import the probe allow-list through crate:: so this binary declares it too
// (spec 51.4, row 51.18).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/discovery/protocol_detector.rs"]
mod protocol_detector;

use duplicate_suppression::duplicate_suppression_for;
use protocol_detector::ProtocolDetector;
use support::{
    http_ipp_ok, ipp_endpoint, lpd_send, print_job, print_job_success_body,
    spawn_fake_byte_server, spawn_fake_http_server, spawn_fake_lpd_server, tcp_send,
    ByteServerBehavior, HttpBehavior, IppJobOptions, LpdScript,
};
use std::net::TcpListener;
use std::sync::{Mutex, MutexGuard, OnceLock};

const TRACE: &str = "row10-test";
const DOC: &[u8] = b"%PDF-1.7 row10";

// The LPD engine hardcodes port 515, so the fake LPD server binds 127.0.0.1:515
// and the two LPD tests in this binary are serialized with a process-wide lock.
static LPD_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

fn lpd_guard() -> MutexGuard<'static, ()> {
    LPD_LOCK
        .get_or_init(|| Mutex::new(()))
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// A port that is guaranteed closed: bound once, then released before use.
fn closed_port() -> u16 {
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind ephemeral");
    let port = listener.local_addr().expect("local_addr").port();
    drop(listener);
    port
}

// ---------------------------------------------------------------------------
// Row 10.2 — "يدعم حسب الإمكانيات … لا تفترض أن جميع الطابعات تدعم كل البروتوكولات"
// ---------------------------------------------------------------------------

/// A host with no open ports yields no protocol detections at all: support is
/// never assumed.
#[test]
fn row_10_2_no_open_ports_means_no_protocols() {
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 300);
    let detections = detector.detect_protocols(&[]);
    assert!(
        detections.is_empty(),
        "no open ports must produce no protocol claims, got {:?}",
        detections.iter().map(|d| &d.protocol).collect::<Vec<_>>()
    );

    let classification = detector.classify_host(&[], &detections);
    assert!(
        !classification.is_likely_printer,
        "a host with no evidence must not be classified a printer"
    );
    assert!(
        classification.detected_endpoints.is_empty(),
        "no endpoints may be invented without evidence"
    );
}

/// A closed port speaks no protocol: the detector must report nothing for it
/// rather than fall back to a port-number assumption. (Uses a port outside the
/// JetDirect range so the port-prior path in detect_raw cannot fire.)
#[test]
fn row_10_2_closed_port_yields_no_protocol_support() {
    let port = closed_port();
    assert!(
        !(9100..=9107).contains(&port) && port != 19100 && port != 29100,
        "test port must be outside the JetDirect prior range"
    );
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 300);
    let detections = detector.detect_protocols(&[port as i32]);
    assert!(
        detections.is_empty(),
        "a port that answers nothing must yield no supported protocol, got {:?}",
        detections
            .iter()
            .map(|d| (&d.protocol, d.port, d.confidence))
            .collect::<Vec<_>>()
    );

    let classification = detector.classify_host(&[port as i32], &detections);
    assert!(
        !classification.is_likely_printer,
        "one closed port must not classify a host as a printer: {}",
        classification.classification
    );
}

// ---------------------------------------------------------------------------
// Row 10.3 — engine components: duplicate-submission protection is reported
// per protocol, and an uncertain submission outcome is never auto-retried.
// ---------------------------------------------------------------------------

/// Duplicate Submission Protection: the answer is per protocol, and no
/// protocol claims device-confirmed suppression (nothing in IPP, LPD, RAW or
/// PJL reports device deduplication).
#[test]
fn row_10_3_duplicate_protection_is_per_protocol_and_never_confirmed() {
    for token in ["ipp", "ipps"] {
        let answer = duplicate_suppression_for(token);
        assert_eq!(answer.protocol, token);
        assert_eq!(answer.level, "hint-only", "{token}");
        assert_eq!(answer.mechanism, "job-name", "{token}");
        assert!(!answer.device_confirmed, "{token}");
        assert!(!answer.note.is_empty(), "{token}");
    }
    for token in ["lpd", "raw", "raw-9100", "9100", "pjl"] {
        let answer = duplicate_suppression_for(token);
        assert_eq!(answer.level, "none", "{token}");
        assert!(answer.mechanism.is_empty(), "{token}");
        assert!(!answer.device_confirmed, "{token}");
        assert!(!answer.note.is_empty(), "{token}");
    }
    for token in ["", "carrier-pigeon"] {
        let answer = duplicate_suppression_for(token);
        assert_eq!(answer.protocol, "unknown", "{token:?}");
        assert_eq!(answer.level, "none", "{token:?}");
        assert!(!answer.device_confirmed, "{token:?}");
    }
}

/// Retry Policy + "لا تعاود إرسال المهمة تلقائيًا إذا كانت نتيجة الإرسال غير
/// مؤكدة": an IPP Print-Job whose response is lost after the full request body
/// reached the wire is uncertain, not ok, and the engine sends exactly one
/// request — no automatic resend.
#[test]
fn row_10_3_ipp_uncertain_outcome_is_not_retried() {
    let mut server = spawn_fake_http_server(1, HttpBehavior::CloseWithoutResponse);
    let result = print_job(
        ipp_endpoint(server.port, 2000),
        "Row10.pdf",
        "application/pdf",
        DOC,
        1,
        IppJobOptions::default(),
        TRACE,
    );
    server.join();

    assert!(!result.ok, "an uncertain submission must not be reported ok");
    assert_eq!(
        result.outcome, "uncertain",
        "a lost response after a full write is uncertain, reason={}",
        result.reason
    );
    assert_eq!(
        server.connections(),
        1,
        "the engine must not auto-resend a job whose outcome is uncertain"
    );
}

/// The same rule on LPD: the data body fully delivered but the final ack lost
/// is "uncertain" — the printer may still print, so a resend would risk a
/// duplicate and must not happen inside the engine.
#[test]
fn row_10_3_lpd_uncertain_final_ack_is_not_retried() {
    let _guard = lpd_guard();
    let mut server = spawn_fake_lpd_server(1, LpdScript::DropAfterData);
    let result = lpd_send("127.0.0.1", "lp", "Row10", DOC, 2000);
    let log = server.snapshot();
    server.join();

    assert!(!result.ok);
    assert_eq!(
        result.outcome, "uncertain",
        "data delivered but final ack lost is uncertain, reason={}",
        result.reason
    );
    assert_eq!(
        &log.data_body[..DOC.len()],
        &DOC[..],
        "the data body reached the wire — a resend could print a duplicate"
    );
    assert_eq!(result.duplicate_suppression.level, "none");
}

// ---------------------------------------------------------------------------
// Row 10.4 — state separation: transport success is not completion; IPP job
// state comes from job-id + Get-Job-Attributes; protocols without real
// confirmation surface that limit.
// ---------------------------------------------------------------------------

/// "لا تعتبر نجاح TCP Send … دليلًا على اكتمال الطباعة": a successful raw TCP
/// send reports bytes sent and nothing more — no field claims the job printed,
/// and the confirmation limit is explicit on the result.
#[test]
fn row_10_4_tcp_send_success_is_not_print_completion() {
    let mut server = spawn_fake_byte_server(ByteServerBehavior::ReadExactThenClose {
        expected: DOC.len(),
    });
    let result = tcp_send("127.0.0.1", server.port as i32, DOC, 2000);
    server.join();

    assert!(result.ok, "reason={}", result.reason);
    assert_eq!(result.bytes_sent as usize, DOC.len());
    assert!(
        result.reason.starts_with("Sent "),
        "the reason must describe a transport send, not a print outcome: {}",
        result.reason
    );

    // The serialized result is what the Kotlin side reads: it must carry the
    // confirmation limit and must not carry any completion claim.
    let json = serde_json::to_value(&result).expect("serialize TcpSendResult");
    let object = json.as_object().expect("result serializes as an object");
    assert!(
        object.contains_key("duplicateSuppression"),
        "the confirmation limit must be visible to the caller"
    );
    for key in object.keys() {
        let lowered = key.to_ascii_lowercase();
        assert!(
            !lowered.contains("completed") && !lowered.contains("printed"),
            "no field may claim print completion on a raw send, found: {key}"
        );
    }
    assert_eq!(result.duplicate_suppression.protocol, "raw");
    assert_eq!(result.duplicate_suppression.level, "none");
}

/// LPD success is transport acceptance, not completion: ok=true keeps the
/// confirmation limit explicit ("none") and no outcome claims the job printed.
#[test]
fn row_10_4_lpd_success_shows_its_confirmation_level() {
    let _guard = lpd_guard();
    let mut server = spawn_fake_lpd_server(1, LpdScript::HappyPath);
    let result = lpd_send("127.0.0.1", "lp", "Row10", DOC, 2000);
    server.join();

    assert!(result.ok, "reason={}", result.reason);
    assert_eq!(
        result.duplicate_suppression.level, "none",
        "LPD offers no delivery confirmation and no duplicate protection; the result must say so"
    );
    assert!(!result.duplicate_suppression.device_confirmed);
    let json = serde_json::to_value(&result).expect("serialize LpdSendResult");
    let object = json.as_object().expect("result serializes as an object");
    for key in object.keys() {
        let lowered = key.to_ascii_lowercase();
        assert!(
            !lowered.contains("completed") && !lowered.contains("printed"),
            "no field may claim print completion on LPD, found: {key}"
        );
    }
}

/// "استخدم IPP Job ID وGet-Job-Attributes عند دعمها": the job id returned by
/// Print-Job is the tracking key, and the state is read back with
/// Get-Job-Attributes — a later poll shows the state moving (processing →
/// completed) without any assumption drawn from the send itself.
#[test]
fn row_10_4_ipp_state_is_tracked_by_job_id_via_get_job_attributes() {
    // Submission: the printer accepts the job and reports it processing (5).
    let mut print_server = spawn_fake_http_server(
        1,
        HttpBehavior::Respond(http_ipp_ok(&print_job_success_body(7, 42, 5))),
    );
    let submitted = print_job(
        ipp_endpoint(print_server.port, 2000),
        "Row10.pdf",
        "application/pdf",
        DOC,
        1,
        IppJobOptions::default(),
        TRACE,
    );
    print_server.join();
    assert!(submitted.ok, "reason={}", submitted.reason);
    assert_eq!(submitted.job_id, 42, "the job id is the tracking key");
    assert_eq!(submitted.job_state, 5, "processing at submission time");

    // Later poll: Get-Job-Attributes against the same job id reads the live
    // state (9 = completed).
    let mut poll_server = spawn_fake_http_server(
        1,
        HttpBehavior::Respond(http_ipp_ok(&print_job_success_body(11, 42, 9))),
    );
    let polled = support::get_job_attributes(ipp_endpoint(poll_server.port, 2000), 42, TRACE);
    poll_server.join();

    assert!(polled.ok, "reason={}", polled.reason);
    assert_eq!(polled.operation, "Get-Job-Attributes");
    assert_eq!(polled.job_id, 42);
    assert_eq!(polled.job_state, 9, "completed read back from the device");

    let request = poll_server.request(0).expect("poll request recorded");
    assert_eq!(
        u16::from_be_bytes([request.body[2], request.body[3]]),
        0x0009,
        "Get-Job-Attributes op-code"
    );
    assert!(
        request.body.windows(4).any(|w| w == 42i32.to_be_bytes()),
        "the poll must address job-id 42"
    );
}
