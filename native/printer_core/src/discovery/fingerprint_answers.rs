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

/// Opens a scan and returns its generation, or 0 when a scan is already open.
///
/// Two overlapping scans are refused, never merged and never reset: the same rule the mDNS run
/// registry uses (discovery/mdns.rs begin). Without the refusal a second scan would clear the
/// first one's answers and then note its own into the same map, so a note from one pass could be
/// read by another - a printer classified on evidence that came from a different scan.
pub fn begin() -> u64 {
    let mut guard = registry().lock().unwrap_or_else(|error| error.into_inner());
    if guard.open {
        return 0;
    }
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

/// One scan at a time across every module's tests that touch the registry, which is the rule the
/// production code now enforces (begin refuses a second scan). `pub(crate)` so the classification
/// bridge's test holds the same lock: two tests running as the two scans the app cannot be is the
/// flake this stops, not a race the app can have.
#[cfg(test)]
pub(crate) fn test_scan_guard() -> std::sync::MutexGuard<'static, ()> {
    static LOCK: std::sync::OnceLock<std::sync::Mutex<()>> = std::sync::OnceLock::new();
    LOCK.get_or_init(|| std::sync::Mutex::new(()))
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

#[cfg(test)]
mod tests {
    use super::*;
    use super::test_scan_guard as scan_guard;

    #[test]
    fn a_kind_noted_during_a_scan_is_read_back_for_that_host_and_port_only() {
        let _guard = scan_guard();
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
        let _guard = scan_guard();
        end();
        note("192.168.1.20", 631, "PrinterAttributes");
        assert_eq!(kind_for("192.168.1.20", 631), "", "no scan open, nothing noted");
        let first = begin();
        assert!(first > 0);
        assert_eq!(kind_for("192.168.1.20", 631), "", "a new scan starts empty");
        note("192.168.1.20", 631, "LpdAck");
        assert_eq!(kind_for("192.168.1.20", 631), "LpdAck");
        end();
        // The old third assertion here was "a newer scan dropped the older answers", which only
        // held because a second begin() used to reset the open scan. That reset is the defect:
        // the refusal is asserted in a_second_scan_is_refused_and_cannot_clear_or_read_the_first
        // _ones_answers. What a NEW scan does to the previous one is still checked here.
        begin();
        assert_eq!(kind_for("192.168.1.20", 631), "", "a scan started after an end() starts empty");
        end();
    }

    #[test]
    fn a_second_scan_is_refused_and_cannot_clear_or_read_the_first_ones_answers() {
        // Catches the overlap defect: begin() used to open a second scan on top of the first,
        // clearing its answers and then noting into the same map. Two passes running at once would
        // then classify a printer on evidence from the other pass.
        let _guard = scan_guard();
        end();
        let first = begin();
        assert!(first > 0);
        note("192.168.1.20", 631, "PrinterAttributes");

        let second = begin();
        assert_eq!(second, 0, "a second scan must be refused, not opened on top of the first");
        assert_eq!(
            kind_for("192.168.1.20", 631),
            "PrinterAttributes",
            "the refused scan must not have cleared the open scan's answers"
        );
        note("192.168.1.21", 9100, "Banner");
        assert_eq!(kind_for("192.168.1.21", 9100), "Banner", "the open scan still notes");
        end();
        assert!(!is_open());
    }
}
