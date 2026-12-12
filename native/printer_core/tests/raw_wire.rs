//! Wire-level tests for the REAL raw-TCP engine (src/net.rs, compiled verbatim
//! into this test binary via tests/support): tcp_send and tcp_probe against
//! real local 127.0.0.1 sockets.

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

use support::{tcp_probe, tcp_send, tcp_send_with_cancel, ByteServerBehavior};

/// tcp_send must deliver the exact payload over the wire and report
/// ok=true with bytes_sent = payload length.
#[test]
fn tcp_send_delivers_exact_payload() {
    let payload: Vec<u8> = (0..262_144u32).map(|i| (i % 251) as u8).collect();
    let mut server =
        support::spawn_fake_byte_server(ByteServerBehavior::ReadExactThenClose { expected: payload.len() });
    let result = tcp_send("127.0.0.1", server.port as i32, &payload, 5000);
    server.join();

    assert!(
        result.ok,
        "reason={} error={}",
        result.reason, result.error
    );
    assert_eq!(result.bytes_sent as usize, payload.len());
    // The outcome field is present on success too, so no caller can read a missing key as
    // "nothing to worry about": a clean send stays "failed" and the confirmation level says the
    // bytes reached the transport.
    assert_eq!(result.outcome, "failed");
    assert_eq!(result.confirmation_level, "transport-sent");
    // Spec 34.21: RAW has no duplicate suppression, and the result says so rather than
    // leaving the field out.
    assert_eq!(result.duplicate_suppression.level, "none");
    assert_eq!(result.duplicate_suppression.protocol, "raw");
    assert_eq!(server.connections(), 1);
    assert_eq!(
        server.received(),
        payload,
        "the fake server must receive the exact payload bytes"
    );
}

/// tcp_probe against a live listener: reachable and port open.
#[test]
fn tcp_probe_reports_open_port_reachable() {
    let mut server =
        support::spawn_fake_byte_server(ByteServerBehavior::ReadExactThenClose { expected: 0 });
    let result = tcp_probe("127.0.0.1", server.port as i32, 1500);
    server.join();

    assert!(result.ok);
    assert!(result.reachable);
    assert!(result.port_open);
    assert!(result.latency_ms >= 0);
    assert!(result.error.is_empty());
}

/// tcp_probe against a port with no listener. Documented ACTUAL engine
/// semantic (src/net.rs tcp_probe): ConnectionRefused maps to reachable=true —
/// an RST proves the HOST is up while the PORT is closed, and the reason
/// string says exactly that ("reachable but port ... closed/refused"). So the
/// honest assertions are: ok=false, port_open=false, reachable=true on loopback.
///
/// Platform note (measured on this machine, Windows 11 24H2 build 26100):
/// the loopback RST for a closed port arrives only after ~2.0 s, so the probe
/// timeout must exceed that or the engine correctly reports a timeout
/// (reachable=false) instead of a refusal. 3000 ms observes the refusal here.
/// (The reachable=false branch fires for non-refused errors such as timeouts;
/// it cannot be produced deterministically against 127.0.0.1 in this suite.)
#[test]
fn tcp_probe_closed_port_reports_port_not_open() {
    let port = support::find_closed_loopback_port();
    let result = tcp_probe("127.0.0.1", port as i32, 3000);

    assert!(!result.ok);
    assert!(!result.port_open);
    assert!(
        result.reachable,
        "actual engine behavior on loopback refusal: reachable=true, reason={}",
        result.reason
    );
    assert!(result.reason.contains("closed"));
}

/// Server accepts, reads a little, then closes mid-body (unread data -> RST).
///
/// Documented ACTUAL behavior (measured experimentally on this platform,
/// Windows 11 24H2 build 26100 loopback fast path): tcp_send reports
/// ok=true with bytes_sent=N. The engine does a single write_all burst;
/// loopback writes run at memcpy speed into effectively unbounded stack
/// buffers (4 MB in ~2 ms, 128 MB in ~55 ms) and SO_RCVBUF flow control is
/// not honored on the fast path, so the whole payload is accepted by the OS
/// before the peer's RST is processed (~50-150 ms later). The RST does
/// surface as os error 10054 on any LATER operation, but tcp_send never
/// reads, so it cannot observe the close. On classic TCP stacks the same
/// scenario blocks the write and fails with ok=false instead.
///
/// The portable, honest contract asserted here: no panic, and the result is
/// internally consistent. Note the semantic: tcp_send's ok=true means
/// "payload accepted by the OS", NOT "delivered to the peer application".
/// When the write does fail mid-payload the result says so: bytes_sent is what
/// reached the OS and outcome is "uncertain", never a clean failure.
#[test]
fn tcp_send_mid_body_close_is_documented_without_panic() {
    let payload = vec![0xA5u8; 4 * 1024 * 1024];
    let mut server = support::spawn_fake_byte_server(ByteServerBehavior::ReadSomeThenClose {
        read_some: 1024,
        delay_before_close_ms: 0,
    });
    let result = tcp_send("127.0.0.1", server.port as i32, &payload, 5000);
    server.join();

    // No panic reaching this point is part of the contract.
    if result.ok {
        // Observed on Windows 11 24H2 loopback fast path: write fully accepted.
        assert_eq!(result.bytes_sent as usize, payload.len());
    } else {
        // Classic-stack behavior: the write failed against the reset. The bytes that did reach
        // the OS are reported, not dropped, and the send is uncertain rather than failed: this
        // branch used to assert bytes_sent == 0, which was the defect stated as a contract.
        assert!(result.bytes_sent > 0, "reason={}", result.reason);
        assert!(!result.error.is_empty());
        assert_eq!(result.outcome, "uncertain");
        assert_eq!(result.confirmation_level, "unknown");
    }
}

/// tcp_send to a refused port must fail cleanly (no panic, no phantom bytes).
/// Timeout 3000 ms > the ~2 s loopback refusal latency measured on this
/// machine, so the refused path (not a client-side timeout) is exercised here.
#[test]
fn tcp_send_to_refused_port_fails_cleanly() {
    let port = support::find_closed_loopback_port();
    let result = tcp_send("127.0.0.1", port as i32, b"hello", 3000);

    assert!(!result.ok);
    assert_eq!(result.bytes_sent, 0);
    assert!(!result.error.is_empty());
}

/// A raw send that stops mid-payload must answer uncertain, not failed: part of the document is on
/// the wire, RAW has no duplicate suppression, and a retry would print it twice. This is the RAW
/// half of the pair; the LPD half is lpd-body-write-uncertain.patch, and the two must agree.
#[test]
fn tcp_send_stopping_mid_payload_reports_uncertain() {
    let payload = vec![0x41u8; 8 * 1024 * 1024];
    let mut server = support::spawn_fake_byte_server(ByteServerBehavior::ReadSomeThenClose {
        read_some: 1024,
        delay_before_close_ms: 50,
    });
    let result = tcp_send("127.0.0.1", server.port as i32, &payload, 3000);
    server.join();

    assert!(!result.ok, "a stopped send is not ok");
    assert!(
        result.bytes_sent > 0,
        "reason={} error={}",
        result.reason,
        result.error
    );
    assert_eq!(
        result.outcome, "uncertain",
        "reason={} error={}",
        result.reason, result.error
    );
    assert_eq!(result.confirmation_level, "unknown");
}

/// A raw send that fails before a single byte reached the wire stays a plain failure: nothing was
/// delivered, so a retry is safe and the app may say so.
#[test]
fn tcp_send_failing_before_any_byte_reports_failed() {
    // Bind and drop, so the port is closed and the connect is refused.
    let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
    let port = listener.local_addr().expect("local_addr").port();
    drop(listener);

    let result = tcp_send("127.0.0.1", port as i32, b"payload", 1000);
    assert!(!result.ok);
    assert_eq!(result.bytes_sent, 0);
    assert_eq!(result.outcome, "failed", "reason={}", result.reason);
    assert_eq!(result.confirmation_level, "none");
}

/// The Kotlin bridge reads the raw send's outcome by one exact JSON key, "outcome" - the string
/// B3's p4 reads. TcpSendResult is camelCased, so this pins that the key did not move to
/// "sendOutcome" or anything else a reader would have to guess.
#[test]
fn tcp_send_result_serializes_outcome_under_the_key_the_bridge_reads() {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
    let port = listener.local_addr().expect("local_addr").port();
    drop(listener);

    let result = tcp_send("127.0.0.1", port as i32, b"payload", 500);
    let json = serde_json::to_value(&result).expect("serialize TcpSendResult");
    let object = json.as_object().expect("result serializes as an object");
    assert_eq!(
        object.get("outcome").and_then(|value| value.as_str()),
        Some("failed"),
        "keys present: {:?}",
        object.keys().collect::<Vec<_>>()
    );
    assert!(
        object.contains_key("confirmationLevel"),
        "the camelCased neighbours must stay camelCased"
    );
}

/// Row 50.13: a cancel that lands between two socket writes stops the payload at that boundary.
///
/// The case that matters is not "cancelled before the first write" (nothing was on the wire, so nothing is
/// proved) and not "cancelled after the last one" (the payload went out whole, so the flag was never asked).
/// It is a cancel accepted while the loop is still writing: the byte count then has to stop at a write
/// boundary, the outcome has to be "uncertain" rather than "failed" because part of the document is on the
/// wire, and the listener must receive less than the payload.
///
/// The flag is set by the reader, from inside the same connection, after its first read - so the cancel is
/// accepted by someone who has already seen bytes arrive, which is exactly the race a real cancel has.
#[test]
fn a_cancel_between_writes_stops_the_payload_at_a_write_boundary() {
    use std::io::Read;
    use std::net::TcpListener;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Arc;

    let listener = TcpListener::bind("127.0.0.1:0").expect("bind loopback");
    let port = listener.local_addr().expect("local addr").port();
    let cancel = Arc::new(AtomicBool::new(false));
    let flag = Arc::clone(&cancel);

    let reader = std::thread::spawn(move || {
        let (mut stream, _) = listener.accept().expect("accept");
        let mut buf = [0u8; 8192];
        let mut total = 0usize;
        let mut signalled = false;
        loop {
            match stream.read(&mut buf) {
                Ok(0) => break,
                Ok(n) => {
                    total += n;
                    if !signalled {
                        // The cancel is accepted now, while the sender still has payload left.
                        flag.store(true, Ordering::Relaxed);
                        signalled = true;
                    }
                }
                Err(_) => break,
            }
        }
        total
    });

    // Larger than any socket buffer, so the loop is still writing when the flag is set.
    let payload = vec![0x5Au8; 4 * 1024 * 1024];
    let result = tcp_send_with_cancel("127.0.0.1", port as i32, &payload, 5000, Some(&cancel));
    let received = reader.join().expect("reader thread");

    assert!(!result.ok, "a cancelled send must not report ok: {}", result.reason);
    assert!(
        (result.bytes_sent as usize) < payload.len(),
        "the loop wrote the whole payload after the cancel: {} of {}",
        result.bytes_sent,
        payload.len()
    );
    assert!(
        received < payload.len(),
        "the listener received the whole payload, so nothing was stopped: {received} bytes"
    );
    assert!(
        result.reason.contains("cancelled"),
        "the reason must say it was cancelled, not that it failed: {}",
        result.reason
    );
    // Part of the document is on the wire, so the outcome is uncertain - never "failed", which would invite a
    // retry that prints it twice.
    assert_eq!(result.outcome, "uncertain", "reason={}", result.reason);
    assert_eq!(result.confirmation_level, "unknown");
}

/// The control: the same call with no flag writes the payload whole, so the case above is about the flag and
/// not about the transport having stopped for its own reasons.
#[test]
fn without_a_flag_the_same_payload_is_written_whole() {
    let payload: Vec<u8> = vec![0x5Au8; 262_144];
    let mut server = support::spawn_fake_byte_server(ByteServerBehavior::ReadExactThenClose {
        expected: payload.len(),
    });
    let result = tcp_send_with_cancel("127.0.0.1", server.port as i32, &payload, 5000, None);
    server.join();
    assert!(result.ok, "reason={} error={}", result.reason, result.error);
    assert_eq!(result.bytes_sent as usize, payload.len());
    assert_eq!(server.received(), payload);
}
