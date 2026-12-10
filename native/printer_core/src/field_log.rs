//! Spec 47.4: opt-in field log. It keeps the protocol version and the result of each
//! stage, and nothing else: no address, name, document, or free text. Off by default;
//! while off, `record` stores nothing.
//!
//! Written, not compiled, not run (area E, batch E3).

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Stage {
    Discovery,
    Identification,
    CapabilityQuery,
    Submit,
    StatusPoll,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Outcome {
    Ok,
    Failed,
    Uncertain,
    Skipped,
}

/// One stage result. `protocol` and `protocol_version` come from fixed vocabularies the
/// caller picks ("IPP", "2.0"); there is no field for a message or an address.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FieldLogEntry {
    pub protocol: String,
    pub protocol_version: Option<String>,
    pub stage: Stage,
    pub outcome: Outcome,
}

#[derive(Debug, Default)]
pub struct FieldLog {
    enabled: bool,
    entries: Vec<FieldLogEntry>,
}

impl FieldLog {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_enabled(&mut self, on: bool) {
        self.enabled = on;
        if !on {
            self.entries.clear();
        }
    }

    pub fn is_enabled(&self) -> bool {
        self.enabled
    }

    pub fn record(&mut self, entry: FieldLogEntry) {
        if self.enabled {
            self.entries.push(entry);
        }
    }

    pub fn entries(&self) -> &[FieldLogEntry] {
        &self.entries
    }

    pub fn export_json(&self) -> String {
        serde_json::to_string(&self.entries).unwrap_or_else(|_| "[]".to_string())
    }
}

/// Spec 47.4 over the bridge: the entries the caller is holding, plus the one stage result it
/// just produced, in; the whole log out as JSON. `request` is
/// `{"enabled":bool,"entries":[...],"entry":{...}}`.
///
/// The rule stays here rather than in the caller. Nothing is kept while `enabled` is false, and an
/// entry naming a stage or an outcome outside the vocabularies above does not parse and is refused
/// with an empty string, so the caller keeps what it had instead of logging something the spec
/// forbids. `FieldLogEntry` has no field for an address, a name, a message or document text, so a
/// caller has nowhere to put one.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RecordRequest {
    enabled: bool,
    #[serde(default)]
    entries: Vec<FieldLogEntry>,
    entry: FieldLogEntry,
}

pub fn record_json(request: &str) -> String {
    let parsed: RecordRequest = match serde_json::from_str(request) {
        Ok(parsed) => parsed,
        Err(_) => return String::new(),
    };
    let mut log = FieldLog::new();
    log.set_enabled(parsed.enabled);
    for entry in parsed.entries {
        log.record(entry);
    }
    log.record(parsed.entry);
    log.export_json()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry() -> FieldLogEntry {
        FieldLogEntry {
            protocol: "IPP".into(),
            protocol_version: Some("2.0".into()),
            stage: Stage::CapabilityQuery,
            outcome: Outcome::Ok,
        }
    }

    /// Row 47.4: off by default, nothing stored while off.
    #[test]
    fn row_47_4_nothing_is_kept_until_the_user_opts_in() {
        let mut log = FieldLog::new();
        assert!(!log.is_enabled());
        log.record(entry());
        assert!(log.entries().is_empty());
        assert_eq!(log.export_json(), "[]");
    }

    /// Row 47.4: when on, each entry keeps the protocol version and the stage result,
    /// and exactly those keys.
    #[test]
    fn row_47_4_an_entry_holds_version_and_stage_result_and_nothing_else() {
        let mut log = FieldLog::new();
        log.set_enabled(true);
        log.record(entry());
        log.record(FieldLogEntry {
            protocol: "LPD".into(),
            protocol_version: None,
            stage: Stage::Submit,
            outcome: Outcome::Uncertain,
        });
        let value: serde_json::Value = serde_json::from_str(&log.export_json()).unwrap();
        let first = value[0].as_object().unwrap();
        let mut keys: Vec<&str> = first.keys().map(|k| k.as_str()).collect();
        keys.sort_unstable();
        assert_eq!(keys, vec!["outcome", "protocol", "protocolVersion", "stage"]);
        assert_eq!(first["protocolVersion"], "2.0");
        assert_eq!(first["stage"], "capabilityQuery");
        assert_eq!(value[1]["outcome"], "uncertain");
        assert!(value[1]["protocolVersion"].is_null());
    }

    /// Row 47.4 over the bridge: the engine decides, so a caller that asks while the user has it
    /// off gets an empty log back and nothing is stored.
    #[test]
    fn row_47_4_over_the_bridge_nothing_is_kept_while_the_user_has_it_off() {
        let request = r#"{"enabled":false,"entries":[],"entry":{"protocol":"IPP","protocolVersion":"2.0","stage":"capabilityQuery","outcome":"ok"}}"#;
        assert_eq!(record_json(request), "[]");
    }

    /// Row 47.4 over the bridge: what the caller held survives the round trip and the new result is
    /// appended after it.
    #[test]
    fn row_47_4_over_the_bridge_the_result_is_appended_to_what_the_caller_held() {
        let request = r#"{"enabled":true,"entries":[{"protocol":"LPD","protocolVersion":null,"stage":"submit","outcome":"failed"}],"entry":{"protocol":"IPP","protocolVersion":"2.0","stage":"statusPoll","outcome":"ok"}}"#;
        let value: serde_json::Value = serde_json::from_str(&record_json(request)).unwrap();
        assert_eq!(value.as_array().unwrap().len(), 2);
        assert_eq!(value[0]["protocol"], "LPD");
        assert_eq!(value[1]["stage"], "statusPoll");
        assert_eq!(value[1]["protocolVersion"], "2.0");
    }

    /// Row 47.4 over the bridge: a stage or an outcome outside the vocabulary is refused, not
    /// logged, and the caller is told by the empty answer.
    #[test]
    fn row_47_4_over_the_bridge_an_unknown_stage_or_outcome_is_refused() {
        let unknown_stage = r#"{"enabled":true,"entries":[],"entry":{"protocol":"IPP","protocolVersion":"2.0","stage":"printEverything","outcome":"ok"}}"#;
        assert_eq!(record_json(unknown_stage), "");
        let unknown_outcome = r#"{"enabled":true,"entries":[],"entry":{"protocol":"IPP","protocolVersion":"2.0","stage":"submit","outcome":"probablyFine"}}"#;
        assert_eq!(record_json(unknown_outcome), "");
        let not_json = "{\"enabled\":true";
        assert_eq!(record_json(not_json), "");
    }

    /// Row 47.4: turning it off again discards what was kept.
    #[test]
    fn row_47_4_opting_out_discards_the_log() {
        let mut log = FieldLog::new();
        log.set_enabled(true);
        log.record(entry());
        log.set_enabled(false);
        assert!(log.entries().is_empty());
    }
}
