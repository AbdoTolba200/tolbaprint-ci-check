//! Where the Office bytes actually leave: the real IPP engine against the in-process simulator.
//!
//! The app decides in Kotlin (OfficePrintPlan) whether an Office file goes out as the original bytes
//! or as extracted text. This file proves the half Kotlin cannot: once that decision is made, the
//! engine puts exactly those bytes and exactly that document-format on the wire, and a printer that
//! advertised the Office MIME accepts them. The wire evidence is the simulator's own request log
//! (format, byte count, FNV-1a hash of the document), not the engine's parsed result.
//!
//! What this does NOT prove: that a real printer's engine formats an Office file well. The simulator
//! accepts the bytes; nothing renders them.
//!
//! Run: `cargo test --test ipp_office_wire -- --nocapture`

#![allow(dead_code)]
#[path = "../src/perf_budget.rs"]
pub mod perf_budget;
#[path = "../src/label.rs"]
pub mod label;
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
// The discovery tree imports the probe allow-list through crate:: so this binary declares it too
// (spec 51.4, row 51.18).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/discovery/mod.rs"]
pub mod discovery;
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;
#[path = "../src/identity.rs"]
pub mod identity;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/merge.rs"]
pub mod merge;
#[path = "../src/net.rs"]
pub mod net;
#[path = "../src/pjl.rs"]
pub mod pjl;
#[path = "../src/snmp.rs"]
pub mod snmp;
#[path = "support/ipp_sim.rs"]
mod ipp_sim;

use ipp::{get_printer_attributes, print_job, IppEndpointInput};
use ipp_sim::{Scenario, SimConfig};

const XLSX: &str = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
const PPTX: &str = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
const TRACE: &str = "office-wire";

fn endpoint(port: u16) -> IppEndpointInput {
    IppEndpointInput {
        host: "127.0.0.1".to_string(),
        port: port as i32,
        path: "/ipp/print".to_string(),
        service_type: "_ipp._tcp.local".to_string(),
        protocol_hint: "ipp".to_string(),
        timeout_ms: 5000,
        allow_self_signed_tls: false,
    }
}

fn fnv(bytes: &[u8]) -> String {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in bytes {
        h ^= *b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    format!("{h:016x}")
}

fn start(tag: &str) -> (ipp_sim::RunningSim, std::path::PathBuf) {
    let path = std::env::temp_dir().join(format!("tolba-office-wire-{}-{tag}.jsonl", std::process::id()));
    let _ = std::fs::remove_file(&path);
    let sim = ipp_sim::start(SimConfig {
        scenario: Scenario::OfficeAdvertised,
        port: 0,
        log_path: Some(path.clone()),
    })
    .expect("simulator starts");
    (sim, path)
}

fn print_logged(path: &std::path::Path) -> Vec<String> {
    std::fs::read_to_string(path)
        .unwrap_or_default()
        .lines()
        .filter(|l| l.contains("\"operation\":\"0x0002\""))
        .map(|l| l.to_string())
        .collect()
}

/// A binary-looking document with a unique length, so a truncated or re-encoded body cannot match.
fn office_bytes(len: usize) -> Vec<u8> {
    let mut v = vec![0x50, 0x4b, 0x03, 0x04];
    v.extend((0..len - 4).map(|i| (i * 31 % 251) as u8));
    v
}

#[test]
fn the_printer_reports_the_office_mime_the_app_reads_back() {
    let (sim, _) = start("caps");
    let result = get_printer_attributes(endpoint(sim.port), TRACE);
    let formats: Vec<String> = result
        .attributes
        .iter()
        .filter(|e| e.group == "printer-attributes" && e.name == "document-format-supported")
        .map(|e| e.value.clone())
        .collect();
    assert!(formats.iter().any(|f| f == XLSX), "xlsx not reported: {formats:?}");
    assert!(formats.iter().any(|f| f == PPTX), "pptx not reported: {formats:?}");
}

#[test]
fn original_office_bytes_reach_the_device_unchanged_with_the_office_document_format() {
    let (sim, path) = start("native");
    let doc = office_bytes(5237);
    let sent = print_job(endpoint(sim.port), "q3.xlsx", XLSX, &doc, 1, ipp::IppJobOptions::default(), TRACE);
    assert!(sent.ok, "device refused: reason={} ipp={}", sent.reason, sent.ipp_status_text);
    let lines = print_logged(&path);
    assert_eq!(1, lines.len(), "expected one Print-Job on the wire: {lines:?}");
    let line = &lines[0];
    assert!(line.contains(&format!("\"format\":\"{XLSX}\"")), "wrong document-format on the wire: {line}");
    assert!(line.contains("\"documentBytes\":5237"), "wrong byte count on the wire: {line}");
    assert!(line.contains(&format!("\"documentFnv\":\"{}\"", fnv(&doc))), "bytes differ on the wire: {line}");
}

#[test]
fn the_text_fallback_reaches_the_device_as_text_plain_not_as_office() {
    let (sim, path) = start("text");
    let text = b"Totals\nItem\tTotal\nPaper\t42\n\x0c".to_vec();
    let sent = print_job(endpoint(sim.port), "q3.xlsx", "text/plain", &text, 1, ipp::IppJobOptions::default(), TRACE);
    assert!(sent.ok, "device refused: reason={}", sent.reason);
    let lines = print_logged(&path);
    assert_eq!(1, lines.len(), "{lines:?}");
    assert!(lines[0].contains("\"format\":\"text/plain\""), "{}", lines[0]);
    assert!(lines[0].contains(&format!("\"documentFnv\":\"{}\"", fnv(&text))), "{}", lines[0]);
    assert!(!lines[0].contains("officedocument"), "an Office MIME leaked into the text route: {}", lines[0]);
}
