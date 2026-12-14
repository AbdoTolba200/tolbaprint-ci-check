//! Spec 6.2 - "build a standalone Capability Engine that extracts capabilities
//! from real sources" - proved over a socket rather than by reading source text.
//!
//! The capability engine is compiled into this binary verbatim (the pattern
//! `tests/support/mod.rs` documents), so what runs here is the code that ships.
//! The printer on the far end is the spec-41 printer simulator
//! (`tests/support/ipp_sim.rs`), answering a real Get-Printer-Attributes over
//! loopback, and the engine is aimed at it through the test-only port seam
//! (`ipp_extractor::set_test_ipp_port`, the same shape as `net::set_test_lpd_port`).
//!
//! Two claims, because the row is only half true if either is missing:
//!   1. the engine reads a printer's capabilities out of the source that answers
//!      it, and the values it reports are the ones on the wire;
//!   2. a source that does not answer contributes nothing, and the query says so
//!      instead of handing back invented capabilities.

// Engine modules import each other through crate::, so this binary declares the
// same set ipp_wire.rs declares for the IPP engine.
#[allow(dead_code)]
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;
// snmp.rs asks the probe allow-list at construction (spec 51.4).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;
// The engine modules reach the shared duplicate-suppression answer through
// `crate::duplicate_suppression`.
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;
#[path = "support/ipp_sim.rs"]
mod ipp_sim;

use capabilities::ipp_extractor::set_test_ipp_port;
use capabilities::models::PrinterDevice;
use capabilities::{CapabilityConfig, CapabilityEngine};
use ipp_sim::{Scenario, SimConfig};

/// A printer at `ip` with nothing discovered about it yet: the engine is the
/// only thing that can fill its capabilities in.
fn printer_at(ip: &str) -> PrinterDevice {
    PrinterDevice {
        id: "wire-6.2".to_string(),
        ip: ip.to_string(),
        hostname: "fake-laser".to_string(),
        model: "FakeLaser 9000".to_string(),
        vendor: "Fake".to_string(),
        capabilities: None,
        last_seen: chrono::Utc::now(),
        discovery_method: "wire-test".to_string(),
        confidence_score: 0.0,
    }
}

/// A short query timeout: the sources that are not being simulated here are
/// dialled on their real ports and refused, and this test should not wait
/// seconds for each of them to give up.
fn fast_engine() -> CapabilityEngine {
    CapabilityEngine::with_config(CapabilityConfig {
        query_timeout_ms: 500,
        ..Default::default()
    })
}

/// Starts the simulator on an ephemeral loopback port, logging every request it
/// answers to its own file.
fn start_sim(tag: &str) -> (ipp_sim::RunningSim, std::path::PathBuf) {
    let path = std::env::temp_dir().join(format!(
        "tolba-row6-2-{}-{tag}.jsonl",
        std::process::id()
    ));
    let _ = std::fs::remove_file(&path);
    let sim = ipp_sim::start(SimConfig {
        scenario: Scenario::Ok,
        port: 0,
        log_path: Some(path.clone()),
    })
    .expect("simulator starts");
    (sim, path)
}

/// A port with a printer behind it that accepts the connection and then says
/// nothing: the device is there and will not speak, which is a different case
/// from a port with nothing behind it. Returns the port and a counter of the
/// connections it actually accepted, so a test can prove the query arrived.
fn silent_listener() -> (u16, std::sync::Arc<std::sync::atomic::AtomicUsize>) {
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;

    let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind a silent port");
    let port = listener.local_addr().expect("local_addr").port();
    let accepted = Arc::new(AtomicUsize::new(0));
    let counter = Arc::clone(&accepted);
    std::thread::spawn(move || {
        if let Ok(stream) = listener.accept() {
            counter.fetch_add(1, Ordering::SeqCst);
            // Held open past the query timeout: the engine has to give up while the
            // connection is still there, which is the case this test is about.
            std::thread::sleep(std::time::Duration::from_millis(1500));
            drop(stream);
        }
    });
    (port, accepted)
}

#[test]
fn row6_2_the_engine_extracts_capabilities_from_the_source_that_answers() {
    let (sim, log) = start_sim("answers");
    set_test_ipp_port(Some(sim.port));

    let result = fast_engine().query_printer_capabilities(&printer_at("127.0.0.1"));

    set_test_ipp_port(None);

    let capabilities = result
        .capabilities
        .expect("the printer answered Get-Printer-Attributes, so the engine has capabilities");
    assert!(
        result.protocols_used.iter().any(|used| used == "IPP"),
        "the source that answered is named in the result: {:?}",
        result.protocols_used
    );
    // The values are the ones the simulator put on the wire, not defaults the
    // engine filled in: its sides-supported listed two-sided-long-edge, and its
    // color-supported was true.
    assert_eq!(
        capabilities.duplex_long_edge,
        Some(true),
        "sides-supported on the wire listed two-sided-long-edge"
    );
    assert!(
        capabilities
            .color_modes
            .contains(&capabilities::models::ColorMode::Color),
        "color-supported was true on the wire: {:?}",
        capabilities.color_modes
    );
    // And the query really arrived: the simulator counted it, and the request it
    // logged is Get-Printer-Attributes (operation 0x000B), not some other call.
    assert!(
        sim.request_count() >= 1,
        "the engine dialled the printer: {} requests",
        sim.request_count()
    );
    let logged = std::fs::read_to_string(&log).unwrap_or_default();
    // The simulator writes its operation id as lowercase hex ("0x000b"), so the comparison is made
    // on a lowercased copy: matching the case of the literal would fail a request that arrived with
    // exactly the right operation, which is the one thing this line exists to prove.
    assert!(
        logged.to_lowercase().contains("\"operation\":\"0x000b\""),
        "the request that arrived was Get-Printer-Attributes: {logged}"
    );
}

#[test]
fn row6_2_a_source_that_does_not_answer_contributes_nothing() {
    let (silent, accepted) = silent_listener();
    set_test_ipp_port(Some(silent));

    let result = fast_engine().query_printer_capabilities(&printer_at("127.0.0.1"));

    set_test_ipp_port(None);

    // The assertion that fails if the seam is a no-op: with the production list
    // (631/80/443/8080/8443) nothing would ever reach this port, so the counter
    // would stay at zero and this test would pass on a seam that does nothing.
    assert!(
        accepted.load(std::sync::atomic::Ordering::SeqCst) >= 1,
        "the query reached the port the seam named, not the production list"
    );
    assert!(
        result.capabilities.is_none(),
        "a printer that says nothing has no capabilities to report, and none are invented: {:?}",
        result.capabilities
    );
    assert!(
        result.protocols_used.is_empty(),
        "no source ran, so none is credited: {:?}",
        result.protocols_used
    );
    assert!(
        result.errors.iter().any(|error| error.contains("IPP")),
        "the silent IPP query is recorded as a failure, not as a no: {:?}",
        result.errors
    );
}
