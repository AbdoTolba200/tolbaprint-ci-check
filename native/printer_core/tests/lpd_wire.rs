//! Wire-level tests for the REAL LPD engine (src/net.rs lpd_send, compiled
//! verbatim into this test binary via tests/support) against a fake RFC-1179
//! LPD server on real 127.0.0.1 sockets.
//!
//! The engine hardcodes LPD port 515 (see src/net.rs: the LPD address is
//! resolved with port 515), so the fake server binds 127.0.0.1:515 and the
//! tests are serialized with a process-wide lock.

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

use std::sync::{Mutex, MutexGuard, OnceLock};

// Row 10.2: the PJL probe uses only std and serde, so it is compiled verbatim too.
#[path = "../src/pjl.rs"]
pub mod pjl;

use support::{lpd_send, LpdScript};

static LPD_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

fn lpd_guard() -> MutexGuard<'static, ()> {
    LPD_LOCK
        .get_or_init(|| Mutex::new(()))
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

const PAYLOAD: &[u8] = b"%PDF-1.7 lpd wire test payload";

/// Full RFC-1179 happy path: receive-job accepted, control file accepted,
/// data file accepted (every ack 0x00) -> ok=true, bytes_sent = payload len.
#[test]
fn lpd_happy_path_delivers_job() {
    let _guard = lpd_guard();
    let mut server = support::spawn_fake_lpd_server(1, LpdScript::HappyPath);
    let result = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    let log = server.snapshot();
    server.join();

    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert_eq!(result.bytes_sent as usize, PAYLOAD.len());
    // The outcome field only matters on failure paths; success keeps the default.
    assert_eq!(result.outcome, "failed");
    // Spec 34.21: LPD cannot suppress a duplicate, and the result says so rather than
    // leaving the field out, because a caller that reads silence as safe is the defect.
    assert_eq!(result.duplicate_suppression.level, "none");
    assert_eq!(result.duplicate_suppression.protocol, "lpd");

    // The fake server must have seen a real RFC-1179 exchange.
    assert_eq!(
        &log.data_body[..PAYLOAD.len()],
        &PAYLOAD[..],
        "the exact payload must reach the wire as the data file"
    );
    assert_eq!(log.data_body.last(), Some(&0u8), "data file must end with the trailing NUL");
    assert_eq!(log.receive_job_line.first(), Some(&0x02u8), "receive-job is sub-command 2");
    assert_eq!(log.control_header_line.first(), Some(&0x02u8), "control file is sub-command 2");
    assert_eq!(log.data_header_line.first(), Some(&0x03u8), "data file is sub-command 3");
    assert!(
        log.control_body.starts_with(b"H"),
        "control file must start with the H (host) field"
    );
    assert!(log.data_header_line.starts_with(&[0x03u8]));
}

/// The data body fully reached the wire but the final LPD ack came back
/// non-zero: the printer may still print the job, so the outcome must be
/// uncertain (never auto-retry).
#[test]
fn lpd_non_zero_final_ack_is_uncertain() {
    let _guard = lpd_guard();
    let mut server = support::spawn_fake_lpd_server(1, LpdScript::RejectDataAck);
    let result = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    let log = server.snapshot();
    server.join();

    assert!(!result.ok);
    assert_eq!(
        result.outcome,
        "uncertain",
        "data body reached the wire and the final ack failed — duplicate-print risk"
    );
    assert_eq!(
        &log.data_body[..PAYLOAD.len()],
        &PAYLOAD[..],
        "the full payload must already be on the wire for this to be uncertain"
    );
    assert_eq!(log.acks_sent.last(), Some(&1u8), "the fake server must have sent ack=1");
}

/// The data body fully reached the wire and the final ack was lost entirely
/// (connection dropped before any ack byte): outcome must be uncertain.
#[test]
fn lpd_lost_final_ack_is_uncertain() {
    let _guard = lpd_guard();
    let mut server = support::spawn_fake_lpd_server(1, LpdScript::DropAfterData);
    let result = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    let log = server.snapshot();
    server.join();

    assert!(!result.ok);
    assert_eq!(result.outcome, "uncertain");
    assert_eq!(
        &log.data_body[..PAYLOAD.len()],
        &PAYLOAD[..],
        "the full payload must have been received before the ack was dropped"
    );
    assert_eq!(
        log.acks_sent.len(),
        4,
        "acks must exist only up to the data-file header — none may follow the data body (acks_sent={:?})",
        log.acks_sent
    );
}

/// The printer rejects the receive-job command itself: nothing was ever sent,
/// so this is a definitive failure (safe to retry).
#[test]
fn lpd_rejected_receive_job_is_a_definitive_failure() {
    let _guard = lpd_guard();
    let mut server = support::spawn_fake_lpd_server(1, LpdScript::RejectReceiveJob);
    let result = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(
        result.outcome,
        "failed",
        "the data file never reached the wire — definitive failure"
    );
    assert_eq!(result.bytes_sent, 0);
    assert!(result.reason.contains("receive-job") || result.error.contains("ack"));
}

/// The printer acks receive-job but rejects the control-file phase: still
/// definitive (no data file was sent yet).
#[test]
fn lpd_rejected_control_file_is_a_definitive_failure() {
    let _guard = lpd_guard();
    let mut server = support::spawn_fake_lpd_server(1, LpdScript::RejectControlHeader);
    let result = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    server.join();

    assert!(!result.ok);
    assert_eq!(result.outcome, "failed");
    assert_eq!(result.bytes_sent, 0);
}

/// Row 10.2: the engine names every protocol it speaks, never claims a protocol it
/// does not, and does not assume a device that took one protocol speaks another.
#[test]
fn row10_2_protocols_are_reported_per_device_and_none_is_assumed() {
    let _guard = lpd_guard();

    for token in ["ipp", "ipps", "raw", "lpd", "pjl"] {
        let answer = duplicate_suppression::duplicate_suppression_for(token);
        assert_eq!(answer.protocol, token, "{token} must be a named protocol");
        assert!(!answer.device_confirmed, "{token} must not claim device confirmation");
    }
    assert_eq!(
        duplicate_suppression::duplicate_suppression_for("usb").protocol,
        "unknown",
        "a transport this engine does not speak must not be answered as if it did"
    );

    // A device that only takes RAW bytes.
    let mut raw = support::spawn_fake_byte_server(support::ByteServerBehavior::ReadExactThenClose {
        expected: PAYLOAD.len(),
    });
    let sent = support::tcp_send("127.0.0.1", raw.port as i32, PAYLOAD, 2000);
    raw.join();
    assert!(sent.ok, "reason={} error={}", sent.reason, sent.error);
    assert_eq!(raw.received(), PAYLOAD.to_vec());

    // The same device is not assumed to speak LPD, IPP or PJL.
    let lpd = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 500);
    assert!(!lpd.ok);
    assert_eq!(lpd.outcome, "failed");
    assert_eq!(lpd.bytes_sent, 0);

    let closed = support::find_closed_loopback_port();
    let ipp = support::get_printer_attributes(support::ipp_endpoint(closed, 500), "row10-2");
    assert!(!ipp.ok, "IPP must not be reported as supported on a closed port");

    let pjl_closed = pjl::probe("127.0.0.1", closed as i32, 900, "row10-2");
    assert!(!pjl_closed.ok);
    assert_ne!(pjl_closed.classification, "Reachable");

    let mut silent = support::spawn_fake_byte_server(support::ByteServerBehavior::ReadExactThenClose {
        expected: 0,
    });
    let pjl_silent = pjl::probe("127.0.0.1", silent.port as i32, 900, "row10-2");
    silent.join();
    assert!(!pjl_silent.ok, "a port that answers no PJL text is not PJL support");
    assert_ne!(pjl_silent.classification, "Reachable");
}

/// Row 10.4: an LPD acknowledgement is labelled transport-only, a lost final ack is
/// unknown, a refusal is none, and no result ever says the page was printed.
#[test]
fn row10_4_lpd_confirmation_level_is_transport_only_and_never_completion() {
    let _guard = lpd_guard();

    let mut server = support::spawn_fake_lpd_server(1, LpdScript::HappyPath);
    let accepted = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    server.join();
    assert!(accepted.ok);
    assert_eq!(accepted.confirmation_level, "transport-accepted");
    let reason = accepted.reason.to_lowercase();
    assert!(!reason.contains("complet") && !reason.contains("printed"), "reason={reason}");
    let json = serde_json::to_value(&accepted).expect("serialize");
    assert_eq!(json["confirmationLevel"], "transport-accepted");

    let mut server = support::spawn_fake_lpd_server(1, LpdScript::DropAfterData);
    let lost = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    server.join();
    assert_eq!(lost.outcome, "uncertain");
    assert_eq!(lost.confirmation_level, "unknown");

    let mut server = support::spawn_fake_lpd_server(1, LpdScript::RejectReceiveJob);
    let refused = lpd_send("127.0.0.1", "lp", "Wire Test", PAYLOAD, 2000);
    server.join();
    assert!(!refused.ok);
    assert_eq!(refused.confirmation_level, "none");
}

/// Row 10.4: a RAW write is labelled as sent only; a failed connect is none.
#[test]
fn row10_4_raw_write_is_labelled_transport_sent_and_failure_is_none() {
    let _guard = lpd_guard();
    let mut raw = support::spawn_fake_byte_server(support::ByteServerBehavior::ReadExactThenClose {
        expected: PAYLOAD.len(),
    });
    let sent = support::tcp_send("127.0.0.1", raw.port as i32, PAYLOAD, 2000);
    raw.join();
    assert!(sent.ok);
    assert_eq!(sent.confirmation_level, "transport-sent");

    let closed = support::find_closed_loopback_port();
    let failed = support::tcp_send("127.0.0.1", closed as i32, PAYLOAD, 500);
    assert!(!failed.ok);
    assert_eq!(failed.confirmation_level, "none");
}
