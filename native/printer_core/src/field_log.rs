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
