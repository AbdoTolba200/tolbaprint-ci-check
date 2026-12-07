//! The answers this scan's probes decoded, kept in Rust so the classification can read them
//! without the answer ever crossing to Kotlin.
//!
//! Doc 12 step 3: the decoded answer is Rust's, and the probe report skips it on the wire, so
//! Kotlin cannot hand it back. The scan opens a run, the probe notes what each host:port
//! answered, and the classification asks for the kinds it needs. A run that was never opened
//! notes nothing, so a single verification probe outside a scan cannot leave state behind.

use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

use super::adaptive_probe::{answer_kind_name, AnswerContent};

#[derive(Default)]
struct Registry {
    open: bool,
    generation: u64,
    kinds: HashMap<String, String>,
}

fn registry() -> &'static Mutex<Registry> {
    static REGISTRY: OnceLock<Mutex<Registry>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(Registry::default()))
}

fn key(host: &str, port: u16) -> String {
    format!("{}:{}", host.trim().to_lowercase(), port)
}

/// Opens a scan. The answers noted before this call are dropped, so one scan never reads
/// another's.
pub fn begin() -> u64 {
    let mut guard = registry().lock().unwrap_or_else(|error| error.into_inner());
    guard.open = true;
    guard.generation = guard.generation.wrapping_add(1);
    guard.kinds.clear();
    guard.generation
}

/// Notes the kind of answer one port produced. Ignored when no scan is open.
pub fn note(host: &str, port: u16, kind: &str) {
    if kind.is_empty() {
        return;
    }
    let mut guard = registry().lock().unwrap_or_else(|error| error.into_inner());
    if !guard.open {
        return;
    }
    guard.kinds.insert(key(host, port), kind.to_string());
}

/// Notes every answer in a set of reports.
pub fn note_reports(host: &str, reports: &[(u16, Option<&AnswerContent>)]) {
    for (port, answer) in reports {
        note(host, *port, &answer_kind_name(*answer));
    }
}

/// The kind one port answered with, or "" when this scan saw no answer there.
pub fn kind_for(host: &str, port: u16) -> String {
    let guard = registry().lock().unwrap_or_else(|error| error.into_inner());
    if !guard.open {
        return String::new();
    }
    guard
        .kinds
        .get(&key(host, port))
        .cloned()
        .unwrap_or_default()
}

/// Closes the scan and drops what it noted.
pub fn end() {
    let mut guard = registry().lock().unwrap_or_else(|error| error.into_inner());
    guard.open = false;
    guard.kinds.clear();
}

/// Whether a scan is open. Used by the tests and by the probe's own guard.
pub fn is_open() -> bool {
    registry()
        .lock()
        .unwrap_or_else(|error| error.into_inner())
        .open
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_kind_noted_during_a_scan_is_read_back_for_that_host_and_port_only() {
        begin();
        note("192.168.1.20", 631, "PrinterAttributes");
        note("192.168.1.20", 9100, "Banner");
        assert_eq!(kind_for("192.168.1.20", 631), "PrinterAttributes");
        assert_eq!(kind_for("192.168.1.20", 9100), "Banner");
        assert_eq!(kind_for("192.168.1.20", 515), "");
        assert_eq!(kind_for("192.168.1.21", 631), "");
        end();
    }

    #[test]
    fn a_note_outside_a_scan_is_dropped_and_a_new_scan_starts_empty() {
        end();
        note("192.168.1.20", 631, "PrinterAttributes");
        assert_eq!(kind_for("192.168.1.20", 631), "", "no scan open, nothing noted");
        begin();
        assert_eq!(kind_for("192.168.1.20", 631), "", "a new scan starts empty");
        note("192.168.1.20", 631, "LpdAck");
        let first = begin();
        assert!(first > 0);
        assert_eq!(kind_for("192.168.1.20", 631), "", "a newer scan dropped the older answers");
        end();
    }
}
