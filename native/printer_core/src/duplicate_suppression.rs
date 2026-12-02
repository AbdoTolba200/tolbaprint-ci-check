//! Spec 34.21: what a transport can actually do about a resent job.
//!
//! The app used to assume that carrying an identifier made a resend safe. It does
//! not. None of the transports this engine speaks has protocol-level duplicate
//! suppression: IPP's `job-name` is a hint a device may ignore, and LPD, RAW (port
//! 9100) and PJL have no suppression at all. The answer is therefore reported per
//! protocol instead of assumed, and `device_confirmed` stays false for every one of
//! them: no attribute in these protocols reports whether a device deduplicates, so
//! this layer has no way to confirm that one does.
//!
//! It lives in its own file because both engines answer the question - `ipp.rs` on
//! every operation result and `net.rs` on the LPD and raw send results - and two
//! copies of a truth table is how the two engines start disagreeing. Both files are
//! compiled verbatim into the wire tests, so each test root declares this module too
//! (`#[path = "../../src/duplicate_suppression.rs"]`).

use serde::Serialize;

/// How much duplicate protection a transport can offer when a job is resent.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateSuppression {
    /// The protocol this answer is about: "ipp", "ipps", "lpd", "raw", "pjl", or
    /// "unknown" when the caller passed a token this engine does not speak.
    pub protocol: String,
    /// "hint-only" when the request carries an identifier a device may deduplicate
    /// on, "none" when nothing in the protocol can suppress a duplicate.
    pub level: String,
    /// The attribute that carries the hint, or empty when there is none.
    pub mechanism: String,
    /// Always false. Nothing in IPP, LPD, RAW or PJL reports whether a device
    /// deduplicates, so this layer cannot confirm one. A true value would need a
    /// device-specific probe, and none exists.
    pub device_confirmed: bool,
    /// One sentence a caller can show without overclaiming.
    pub note: String,
}

impl Default for DuplicateSuppression {
    /// The answer when no protocol is known: no claim at all, so a result that
    /// never reached a transport cannot be read as offering protection.
    fn default() -> Self {
        duplicate_suppression_for("")
    }
}

/// Spec 34.21, the whole truth table in one place.
pub fn duplicate_suppression_for(protocol: &str) -> DuplicateSuppression {
    let token = protocol.trim().to_ascii_lowercase();
    match token.as_str() {
        "ipp" | "ipps" => DuplicateSuppression {
            protocol: token,
            level: "hint-only".to_string(),
            mechanism: "job-name".to_string(),
            device_confirmed: false,
            note: "IPP has no duplicate suppression: job-name is a hint a device may ignore, so a resent job can print twice.".to_string(),
        },
        "lpd" => no_suppression(token, "LPD"),
        "raw" | "raw-9100" | "9100" => no_suppression(token, "RAW (port 9100)"),
        "pjl" => no_suppression(token, "PJL"),
        _ => DuplicateSuppression {
            protocol: "unknown".to_string(),
            level: "none".to_string(),
            mechanism: String::new(),
            device_confirmed: false,
            note: "No protocol given: no duplicate suppression can be claimed.".to_string(),
        },
    }
}

fn no_suppression(protocol: String, name: &str) -> DuplicateSuppression {
    DuplicateSuppression {
        protocol,
        level: "none".to_string(),
        mechanism: String::new(),
        device_confirmed: false,
        note: format!("{name} has no duplicate suppression: a resent job prints again."),
    }
}
