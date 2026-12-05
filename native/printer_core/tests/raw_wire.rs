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

// The engine modules reach the shared duplicate-suppression answer through
// `crate::duplicate_suppression`, so this binary declares the same module.
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

use support::{tcp_probe, tcp_send, ByteServerBehavior};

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
        // Classic-stack behavior: the write failed against the reset.
        assert_eq!(result.bytes_sent, 0);
        assert!(!result.error.is_empty());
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
