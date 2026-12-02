//! Wire-level tests for the REAL LPD engine (src/net.rs lpd_send, compiled
//! verbatim into this test binary via tests/support) against a fake RFC-1179
//! LPD server on real 127.0.0.1 sockets.
//!
//! The engine hardcodes LPD port 515 (see src/net.rs: the LPD address is
//! resolved with port 515), so the fake server binds 127.0.0.1:515 and the
//! tests are serialized with a process-wide lock.

mod support;

// The engine modules reach the shared duplicate-suppression answer through
// `crate::duplicate_suppression`, so this binary declares the same module.
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

use std::sync::{Mutex, MutexGuard, OnceLock};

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
