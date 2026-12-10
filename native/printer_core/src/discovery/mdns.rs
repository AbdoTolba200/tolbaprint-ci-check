//! mDNS discovery decisions. The wire is Android's: `NsdManager` finds and resolves services and
//! has no equivalent outside the platform, so Kotlin keeps only those callbacks. Everything
//! decided about what they report is here:
//!
//!  - which service types are asked for, and how the time budget is split;
//!  - which announcement is new (the dedupe) and in what order announcements are resolved;
//!  - merging the resolved records by instance name, with the type-priority order;
//!  - what the merged record says: protocol flags, protocol guess, endpoint path, TXT string.
//!
//! Behaviour is the Kotlin `MdnsParsing` / `MdnsDiscovery` it replaces, rule for rule. Two spots
//! need care to stay identical: Kotlin sorts strings by UTF-16 code unit (so does this file, via
//! `utf16_cmp`), and Kotlin `trim`/`isBlank` use Kotlin's whitespace set (`kotlin_is_whitespace`).

use serde::{Deserialize, Serialize};
use std::cmp::Ordering;
use std::collections::HashSet;
use std::sync::Mutex;

/// Printing-related service types that each get a discovery session.
pub const PRINT_SERVICE_TYPES: [&str; 5] = [
    "_ipp._tcp.",
    "_ipps._tcp.",
    "_printer._tcp.",
    "_pdl-datastream._tcp.",
    "_scanner._tcp.",
];

/// eSCL scan type: found for information only, never claims a print protocol.
pub const INFORMATIONAL_SERVICE_TYPES: [&str; 1] = ["_uscan._tcp."];

/// Time one resolve attempt may take inside the resolve window.
pub const RESOLVE_ATTEMPT_MS: i32 = 1200;

const IPP_MARKER: &str = "_ipp._tcp";
const IPPS_MARKER: &str = "_ipps._tcp";
const PDL_MARKER: &str = "_pdl-datastream._tcp";
const LPD_MARKER: &str = "_printer._tcp";

/// How one discovery run is laid out.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Plan {
    pub budget_ms: i32,
    pub discovery_window_ms: i32,
    pub resolve_budget_ms: i32,
    pub resolve_attempt_ms: i32,
    pub service_types: Vec<String>,
}

/// The budget is clamped to 2000..8000 ms. The first half collects announcements, the second
/// half resolves them, so the whole run keeps one hard deadline.
pub fn plan(timeout_ms: i32) -> Plan {
    let budget_ms = timeout_ms.clamp(2000, 8000);
    let discovery_window_ms = budget_ms / 2;
    Plan {
        budget_ms,
        discovery_window_ms,
        resolve_budget_ms: budget_ms - discovery_window_ms,
        resolve_attempt_ms: RESOLVE_ATTEMPT_MS,
        service_types: PRINT_SERVICE_TYPES
            .iter()
            .chain(INFORMATIONAL_SERVICE_TYPES.iter())
            .map(|value| value.to_string())
            .collect(),
    }
}

/// One resolved service as `NsdManager` reported it. `txt` keeps the platform's own order.
#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct ResolvedService {
    pub service_name: String,
    pub service_type: String,
    pub host_address: String,
    pub port: i32,
    pub txt: Vec<(String, String)>,
    /// The local address of the interface the answer arrived on, as the caller gave it. Empty
    /// when the caller did not say; a phone can be on two networks at once, so a record that does
    /// not say where it was heard cannot be told apart from one heard somewhere else.
    pub interface_address: String,
}

/// Several resolved services with the same instance name, merged across service types.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MergedService {
    pub service_name: String,
    pub host_address: String,
    pub port: i32,
    pub service_types: Vec<String>,
    pub txt: Vec<(String, String)>,
    /// The interface the merged record was heard on: the first entry that names one, so a record
    /// merged from two interfaces still says where it was actually heard rather than nowhere.
    pub interface_address: String,
}

/// What the merged record says, ready to be shown. Protocol support comes ONLY from which
/// service types answered; `web` stays false because no HTTP type is asked for (a web UI must be
/// confirmed by a real probe).
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Interpreted {
    pub service_name: String,
    pub host_address: String,
    pub port: i32,
    pub service_types: Vec<String>,
    pub ipp: bool,
    pub raw: bool,
    pub lpd: bool,
    pub web: bool,
    pub prints_documents: bool,
    pub protocol_guess: String,
    pub endpoint_path: String,
    pub txt_records: String,
    pub summary: String,
    pub device_kind: String,
    /// The interface the record was heard on, passed through from the merge. Empty when no entry
    /// named one, which the caller must read as "not reported", not as "the default interface".
    pub interface_address: String,
}

/// Kotlin's `Char.isWhitespace`: Java whitespace plus every Unicode space separator.
pub fn kotlin_is_whitespace(c: char) -> bool {
    matches!(c, '\u{9}'..='\u{d}' | '\u{1c}'..='\u{1f}' | ' ' | '\u{a0}' | '\u{1680}' | '\u{2000}'..='\u{200a}'
        | '\u{2028}' | '\u{2029}' | '\u{202f}' | '\u{205f}' | '\u{3000}')
}

fn kotlin_trim(value: &str) -> &str {
    value.trim_matches(kotlin_is_whitespace)
}

fn is_blank(value: &str) -> bool {
    value.chars().all(kotlin_is_whitespace)
}

/// Java `String.compareTo`: by UTF-16 code unit, not by UTF-8 byte.
fn utf16_cmp(a: &str, b: &str) -> Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}

/// Lowercase and exactly one trailing dot, so advertised variants compare equal.
pub fn normalize_service_type(raw: &str) -> String {
    let cleaned = kotlin_trim(raw).to_lowercase();
    if cleaned.is_empty() {
        return String::new();
    }
    if cleaned.ends_with('.') {
        cleaned
    } else {
        format!("{cleaned}.")
    }
}

fn type_priority() -> Vec<&'static str> {
    PRINT_SERVICE_TYPES
        .iter()
        .chain(INFORMATIONAL_SERVICE_TYPES.iter())
        .copied()
        .collect()
}

fn type_priority_index(service_type: &str) -> usize {
    let known = type_priority();
    let normalized = normalize_service_type(service_type);
    if let Some(index) = known.iter().position(|k| normalize_service_type(k) == normalized) {
        return index;
    }
    if let Some(index) = known
        .iter()
        .position(|k| normalized.contains(k.trim_end_matches('.')))
    {
        return index;
    }
    known.len()
}

fn is_ipp_type(service_type: &str) -> bool {
    let normalized = normalize_service_type(service_type);
    normalized.contains(IPPS_MARKER) || normalized.contains(IPP_MARKER)
}

/// (ipp, raw, lpd, prints_documents) from the answered types. Scanner types claim nothing.
pub fn protocol_flags(service_types: &[String]) -> (bool, bool, bool, bool) {
    let normalized: Vec<String> = service_types.iter().map(|t| normalize_service_type(t)).collect();
    let ipp = normalized.iter().any(|t| t.contains(IPPS_MARKER) || t.contains(IPP_MARKER));
    let raw = normalized.iter().any(|t| t.contains(PDL_MARKER));
    let lpd = normalized.iter().any(|t| t.contains(LPD_MARKER));
    (ipp, raw, lpd, ipp || raw || lpd)
}

/// IPPS, IPP, RAW or LEGACY by that priority; empty when no printing type answered.
pub fn protocol_guess(service_types: &[String]) -> String {
    let normalized: Vec<String> = service_types.iter().map(|t| normalize_service_type(t)).collect();
    let any = |marker: &str| normalized.iter().any(|t| t.contains(marker));
    if any(IPPS_MARKER) {
        "IPPS"
    } else if any(IPP_MARKER) {
        "IPP"
    } else if any(PDL_MARKER) {
        "RAW"
    } else if any(LPD_MARKER) {
        "LEGACY"
    } else {
        ""
    }
    .to_string()
}

/// The endpoint path from the TXT `rp` value: blank gives no path (none is guessed without
/// evidence), absolute is used as is, relative becomes `/ipp/print` for IPP types and `/rp`
/// otherwise.
pub fn endpoint_path(service_types: &[String], rp: Option<&str>) -> String {
    let value = kotlin_trim(rp.unwrap_or(""));
    if value.is_empty() {
        return String::new();
    }
    if value.starts_with('/') {
        return value.to_string();
    }
    if service_types.iter().any(|t| is_ipp_type(t)) {
        "/ipp/print".to_string()
    } else {
        format!("/{value}")
    }
}

/// `k=v;k2=v2`, keys sorted without case (stable, so equal keys keep their order), blank keys
/// dropped. An empty list gives "".
pub fn txt_records_string(attributes: &[(String, String)]) -> String {
    let mut kept: Vec<&(String, String)> = attributes.iter().filter(|(k, _)| !is_blank(k)).collect();
    kept.sort_by(|a, b| utf16_cmp(&a.0.to_lowercase(), &b.0.to_lowercase()));
    kept.iter()
        .map(|(k, v)| format!("{k}={v}"))
        .collect::<Vec<_>>()
        .join(";")
}

/// Merges resolved services by instance name so a printer advertising several types ends up with
/// every protocol flag. First non-blank host and first positive port win; TXT merges first-wins
/// per key in type-priority order; unknown types are kept after the known ones; blank names are
/// dropped; the result is sorted by lowercased name.
pub fn merge_by_service_name(services: &[ResolvedService]) -> Vec<MergedService> {
    let mut names: Vec<String> = Vec::new();
    for service in services.iter().filter(|s| !is_blank(&s.service_name)) {
        if !names.contains(&service.service_name) {
            names.push(service.service_name.clone());
        }
    }
    let mut merged: Vec<MergedService> = names
        .into_iter()
        .map(|name| {
            let mut entries: Vec<&ResolvedService> = services
                .iter()
                .filter(|s| !is_blank(&s.service_name) && s.service_name == name)
                .collect();
            entries.sort_by_key(|s| type_priority_index(&s.service_type));
            let mut types: Vec<String> = Vec::new();
            for entry in &entries {
                let normalized = normalize_service_type(&entry.service_type);
                if !normalized.is_empty() && !types.contains(&normalized) {
                    types.push(normalized);
                }
            }
            types.sort_by_key(|t| type_priority_index(t));
            let mut attributes: Vec<(String, String)> = Vec::new();
            for entry in &entries {
                for (key, value) in &entry.txt {
                    if !is_blank(key)
                        && !attributes.iter().any(|(existing, _)| existing == key)
                        && !is_blank(value)
                    {
                        attributes.push((key.clone(), value.clone()));
                    }
                }
            }
            MergedService {
                service_name: name,
                host_address: entries
                    .iter()
                    .find(|e| !is_blank(&e.host_address))
                    .map(|e| e.host_address.clone())
                    .unwrap_or_default(),
                port: entries.iter().find(|e| e.port > 0).map(|e| e.port).unwrap_or(0),
                service_types: types,
                txt: attributes,
                interface_address: entries
                    .iter()
                    .find(|e| !is_blank(&e.interface_address))
                    .map(|e| e.interface_address.trim().to_string())
                    .unwrap_or_default(),
            }
        })
        .collect();
    merged.sort_by(|a, b| utf16_cmp(&a.service_name.to_lowercase(), &b.service_name.to_lowercase()));
    merged
}

/// What a merged record says. `rp` is read first, `path` only when `rp` is absent.
pub fn interpret(merged: &MergedService) -> Interpreted {
    let (ipp, raw, lpd, prints_documents) = protocol_flags(&merged.service_types);
    let lookup = |key: &str| {
        merged
            .txt
            .iter()
            .find(|(k, _)| k == key)
            .map(|(_, v)| v.as_str())
    };
    let rp = lookup("rp").or_else(|| lookup("path"));
    let summary = if ipp && raw {
        "IPP + RAW (mDNS)"
    } else if ipp {
        "IPP (mDNS)"
    } else if raw {
        "RAW (mDNS)"
    } else if lpd {
        "LEGACY (mDNS)"
    } else {
        "Scanner (mDNS)"
    };
    Interpreted {
        service_name: merged.service_name.clone(),
        host_address: merged.host_address.clone(),
        port: merged.port,
        service_types: merged.service_types.clone(),
        ipp,
        raw,
        lpd,
        web: false,
        prints_documents,
        protocol_guess: protocol_guess(&merged.service_types),
        endpoint_path: endpoint_path(&merged.service_types, rp),
        txt_records: txt_records_string(&merged.txt),
        summary: summary.to_string(),
        device_kind: if prints_documents { "Printer candidate" } else { "Scanner candidate" }.to_string(),
        interface_address: merged.interface_address.clone(),
    }
}

/// The merged records a run reports: only those with a host, interpreted.
pub fn results(resolved: &[ResolvedService]) -> Vec<Interpreted> {
    merge_by_service_name(resolved)
        .iter()
        .filter(|m| !is_blank(&m.host_address))
        .map(interpret)
        .collect()
}

/// One discovery run's state. Announcements arrive on platform threads, so the run lives behind
/// a lock.
#[derive(Debug, Default)]
pub struct Run {
    seen: HashSet<String>,
    found: usize,
    next: usize,
    resolved: Vec<ResolvedService>,
}

impl Run {
    pub fn new() -> Run {
        Run::default()
    }

    /// Dedupe on `name|normalized type`. Returns the announcement's index (0, 1, 2 ... in order
    /// of first sight) or -1 when the same service was already announced.
    pub fn offer(&mut self, service_name: &str, service_type: &str) -> i32 {
        let key = format!("{}|{}", service_name, normalize_service_type(service_type));
        if !self.seen.insert(key) {
            return -1;
        }
        let index = self.found;
        self.found += 1;
        index as i32
    }

    pub fn found_count(&self) -> i32 {
        self.found as i32
    }

    /// The next announcement to resolve, in the order they were found, or -1 when every one found
    /// so far has been handed out. Looked at live, so an announcement that arrives during the
    /// resolve window is still reached.
    pub fn next_to_resolve(&mut self) -> i32 {
        if self.next >= self.found {
            return -1;
        }
        let index = self.next;
        self.next += 1;
        index as i32
    }

    pub fn record_resolved(&mut self, service: ResolvedService) {
        self.resolved.push(service);
    }

    pub fn resolved_count(&self) -> i32 {
        self.resolved.len() as i32
    }

    pub fn results(&self) -> Vec<Interpreted> {
        results(&self.resolved)
    }
}

/// The one run in flight, with the id `begin` gave it. A caller that holds a different id (a late
/// callback from a run that already ended, or a second discovery) never touches this run.
struct Active {
    id: i64,
    run: Run,
}

struct Registry {
    next_id: i64,
    active: Option<Active>,
}

static RUN: Mutex<Registry> = Mutex::new(Registry { next_id: 1, active: None });

fn with_run<T>(id: i64, otherwise: T, f: impl FnOnce(&mut Run) -> T) -> T {
    let mut guard = RUN.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    match guard.active.as_mut() {
        Some(active) if active.id == id => f(&mut active.run),
        _ => otherwise,
    }
}

/// Starts a run and returns its id, or 0 when a run is already in flight: two overlapping
/// discoveries are refused, never merged into one state. The caller must `end` the id it got.
pub fn begin() -> i64 {
    let mut guard = RUN.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    if guard.active.is_some() {
        return 0;
    }
    let id = guard.next_id;
    guard.next_id += 1;
    guard.active = Some(Active { id, run: Run::new() });
    id
}

/// Ends the run with this id, whatever state it is in. A stale id does nothing, so a run that
/// already ended cannot end the one that started after it.
pub fn end(id: i64) {
    let mut guard = RUN.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
    if guard.active.as_ref().map(|active| active.id) == Some(id) {
        guard.active = None;
    }
}

pub fn offer(id: i64, service_name: &str, service_type: &str) -> i32 {
    with_run(id, -1, |run| run.offer(service_name, service_type))
}

pub fn found_count(id: i64) -> i32 {
    with_run(id, 0, |run| run.found_count())
}

pub fn next_to_resolve(id: i64) -> i32 {
    with_run(id, -1, |run| run.next_to_resolve())
}

pub fn record_resolved(id: i64, service: ResolvedService) {
    with_run(id, (), |run| run.record_resolved(service))
}

pub fn resolved_count(id: i64) -> i32 {
    with_run(id, 0, |run| run.resolved_count())
}

/// The results of the run with this id, then the run ends. A stale id gives nothing.
pub fn finish(id: i64) -> Vec<Interpreted> {
    let out = with_run(id, Vec::new(), |run| run.results());
    end(id);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn resolved(name: &str, service_type: &str, host: &str, port: i32, interface: &str) -> ResolvedService {
        ResolvedService {
            service_name: name.to_string(),
            service_type: service_type.to_string(),
            host_address: host.to_string(),
            port,
            txt: Vec::new(),
            interface_address: interface.to_string(),
        }
    }

    /// This file's first case. A phone on Wi-Fi and a hotspot can hear the same printer, and the
    /// record has to say which interface it came from: two networks are two places to look, and a
    /// result that names neither cannot be checked against the sweep that was run.
    #[test]
    fn a_merged_mdns_result_says_which_interface_it_came_from() {
        let announced = vec![
            resolved("Office", "_ipp._tcp.", "10.0.2.5", 631, "10.0.2.15"),
            resolved("Office", "_printer._tcp.", "10.0.2.5", 515, "10.0.2.15"),
        ];
        let merged = merge_by_service_name(&announced);
        assert_eq!(merged.len(), 1, "one instance name is one record");
        assert_eq!(merged[0].interface_address, "10.0.2.15");

        let shown = results(&announced);
        assert_eq!(shown.len(), 1);
        assert_eq!(
            shown[0].interface_address, "10.0.2.15",
            "what the caller shows must carry the interface, not only the merge"
        );

        // A record merged from an entry that named no interface still says where it was heard.
        let mixed = vec![
            resolved("Hall", "_ipp._tcp.", "10.0.2.6", 631, ""),
            resolved("Hall", "_ipps._tcp.", "10.0.2.6", 631, "192.168.4.20"),
        ];
        assert_eq!(merge_by_service_name(&mixed)[0].interface_address, "192.168.4.20");

        // Nothing named one: empty, which is "not reported" - never a guessed interface.
        let silent = vec![resolved("Store", "_ipp._tcp.", "10.0.2.7", 631, "")];
        assert_eq!(merge_by_service_name(&silent)[0].interface_address, "");
    }
}
