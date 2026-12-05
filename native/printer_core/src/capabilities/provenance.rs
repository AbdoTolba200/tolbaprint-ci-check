//! # Capability Provenance (master spec §6.36)
//!
//! A printer capability is not one number. "Duplex: confirmed from IPP two minutes ago"
//! and "trays: last heard from SNMP yesterday" are different facts, and a single
//! `PrinterCapabilities::confidence` cannot carry that difference. Every attribute the
//! engine reports is therefore a claim: a value, the source that produced it, the
//! confidence in that one attribute, and when it was observed.
//!
//! Merge policy, applied per attribute and never to the whole struct:
//!
//! 1. A source with more authority wins outright
//!    (PPD > IPP > Android PrintService > Device ID > PJL > SNMP > HTTP > profile database).
//!    A PPD is the manufacturer's description of this exact model and the accessories
//!    fitted to it, which is why it edges out a live IPP answer: IPP omits finishing and
//!    tray detail unless it is asked with the driver's own attribute set. A bundled
//!    profile database is a guess about a model family, so it never overrides either.
//! 2. Same authority: the higher confidence wins.
//! 3. Same authority and confidence: the more recent observation wins.
//! 4. A claim that loses is dropped, not blended. Blending produces values no source
//!    ever reported, which is the fabrication the product rules forbid.
//!
//! An attribute with no claim is unknown, and callers must treat it as unknown rather
//! than as unsupported. [CapabilityEvidence::is_stale] answers "has this attribute gone
//! cold?" without touching the value, so a stale value can still be shown while the UI
//! says when it was last seen.

use chrono::{DateTime, Duration, Utc};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// Canonical attribute keys. Two extractors that report the same capability must use the
/// same key, otherwise the merge policy sees two unrelated attributes.
pub mod attribute {
    pub const MEDIA_SIZES: &str = "media_sizes";
    pub const MEDIA_TYPES: &str = "media_types";
    pub const INPUT_TRAYS: &str = "input_trays";
    pub const OUTPUT_TRAYS: &str = "output_trays";
    pub const COLOR_MODES: &str = "color_modes";
    pub const DUPLEX_MODES: &str = "duplex_modes";
    pub const RESOLUTIONS: &str = "resolutions";
    pub const PRINT_QUALITIES: &str = "print_qualities";
    pub const FINISHING_OPTIONS: &str = "finishing_options";
    pub const STAPLING: &str = "stapling";
    pub const PUNCHING: &str = "punching";
    pub const COPIES_MIN: &str = "copies_min";
    pub const COPIES_MAX: &str = "copies_max";
    /// copies-default: the count the device uses when the job does not ask.
    pub const COPIES_DEFAULT: &str = "copies_default";
    pub const PAGES_PER_SHEET: &str = "pages_per_sheet";
    pub const MARGINS: &str = "margins";
    pub const BORDERLESS: &str = "borderless";
    pub const MODEL: &str = "model";
    pub const DEVICE_ID: &str = "device_id";
    /// What the device reported about PIN support, kept as one of three states
    /// (see JobPasswordSupport) rather than reduced to a boolean.
    pub const JOB_PASSWORD_SUPPORT: &str = "job_password_support";
    /// PWG 5100.11 job-hold-until-supported: the keywords the device accepts for a
    /// deferred job, kept as the list it sent.
    pub const JOB_HOLD_UNTIL: &str = "job_hold_until_supported";
    /// multiple-document-handling-supported: whether the device can collate copies.
    pub const COLLATION: &str = "collation_supported";
    /// print-scaling-supported: the scaling modes the device accepts.
    pub const PRINT_SCALING: &str = "print_scaling_supported";
    /// sides-supported long-edge / short-edge availability, as `[long, short]`.
    pub const DUPLEX_EDGES: &str = "duplex_edges";
}

/// Where a capability claim came from.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum CapabilitySource {
    Ipp,
    Ppd,
    AndroidPrintService,
    DeviceId,
    Pjl,
    Snmp,
    Http,
    PrinterProfileDatabase,
}

impl CapabilitySource {
    /// Every source, most authoritative first.
    pub const ALL: [CapabilitySource; 8] = [
        CapabilitySource::Ppd,
        CapabilitySource::Ipp,
        CapabilitySource::AndroidPrintService,
        CapabilitySource::DeviceId,
        CapabilitySource::Pjl,
        CapabilitySource::Snmp,
        CapabilitySource::Http,
        CapabilitySource::PrinterProfileDatabase,
    ];

    /// The wire name used in `sourceProtocols` and in the capability JSON.
    pub fn as_str(self) -> &'static str {
        match self {
            CapabilitySource::Ipp => "IPP",
            CapabilitySource::Ppd => "PPD",
            CapabilitySource::AndroidPrintService => "AndroidPrintService",
            CapabilitySource::DeviceId => "DeviceID",
            CapabilitySource::Pjl => "PJL",
            CapabilitySource::Snmp => "SNMP",
            CapabilitySource::Http => "HTTP",
            CapabilitySource::PrinterProfileDatabase => "PrinterProfileDatabase",
        }
    }

    /// Higher wins. The gap between PPD and IPP is deliberately one point: both describe
    /// the printer itself, and the tie-break only decides the attributes where a terse
    /// IPP answer and a model-specific PPD disagree (finishing, trays, media types).
    pub fn authority(self) -> u8 {
        match self {
            CapabilitySource::Ppd => 92,
            CapabilitySource::Ipp => 90,
            CapabilitySource::AndroidPrintService => 80,
            CapabilitySource::DeviceId => 70,
            CapabilitySource::Pjl => 60,
            CapabilitySource::Snmp => 55,
            CapabilitySource::Http => 40,
            CapabilitySource::PrinterProfileDatabase => 30,
        }
    }
}

/// The three-state answer spec 6.36 asks for on every property: what the device
/// said, read off the claimed value. A property with no claim is Unknown, never
/// Supported — silence is not a "yes".
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ClaimState {
    Supported,
    Unsupported,
    Unknown,
}

impl ClaimState {
    pub fn as_str(self) -> &'static str {
        match self {
            ClaimState::Supported => "supported",
            ClaimState::Unsupported => "unsupported",
            ClaimState::Unknown => "unknown",
        }
    }
}

/// One attribute, as one source reported it, at one moment.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AttributeClaim {
    pub attribute: String,
    pub value: serde_json::Value,
    pub source: CapabilitySource,
    pub confidence: f32,
    pub observed_at: DateTime<Utc>,
}

impl AttributeClaim {
    pub fn new(
        attribute: impl Into<String>,
        value: serde_json::Value,
        source: CapabilitySource,
        confidence: f32,
    ) -> Self {
        Self {
            attribute: attribute.into(),
            value,
            source,
            confidence: confidence.clamp(0.0, 1.0),
            observed_at: Utc::now(),
        }
    }

    /// Pin the observation time (tests and replay of a stored snapshot).
    pub fn with_observed_at(mut self, observed_at: DateTime<Utc>) -> Self {
        self.observed_at = observed_at;
        self
    }

    /// How long ago this value was seen. Negative clock skew is reported as zero.
    pub fn age(&self, now: DateTime<Utc>) -> Duration {
        let age = now.signed_duration_since(self.observed_at);
        if age < Duration::zero() {
            Duration::zero()
        } else {
            age
        }
    }

    pub fn is_stale(&self, now: DateTime<Utc>, max_age: Duration) -> bool {
        self.age(now) > max_age
    }

    /// Supported / Unsupported / Unknown for this claim, from the value the source
    /// actually reported. `false`, an empty list and an empty collection are the
    /// device saying "none of these", so they are Unsupported; an empty string or
    /// null carries no answer either way, so it stays Unknown rather than being
    /// read as a "no".
    pub fn state(&self) -> ClaimState {
        match &self.value {
            serde_json::Value::Bool(true) => ClaimState::Supported,
            serde_json::Value::Bool(false) => ClaimState::Unsupported,
            serde_json::Value::Number(_) => ClaimState::Supported,
            serde_json::Value::String(text) if !text.is_empty() => ClaimState::Supported,
            serde_json::Value::String(_) => ClaimState::Unknown,
            serde_json::Value::Array(items) if items.is_empty() => ClaimState::Unsupported,
            serde_json::Value::Array(_) => ClaimState::Supported,
            serde_json::Value::Object(map) if map.is_empty() => ClaimState::Unsupported,
            serde_json::Value::Object(_) => ClaimState::Supported,
            serde_json::Value::Null => ClaimState::Unknown,
        }
    }

    /// True when `candidate` should replace `self` under the merge policy.
    pub fn is_superseded_by(&self, candidate: &AttributeClaim) -> bool {
        let mine = self.source.authority();
        let theirs = candidate.source.authority();
        if theirs != mine {
            return theirs > mine;
        }
        if (candidate.confidence - self.confidence).abs() > f32::EPSILON {
            return candidate.confidence > self.confidence;
        }
        candidate.observed_at > self.observed_at
    }
}

/// Per-attribute claims for one printer.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct CapabilityEvidence {
    claims: HashMap<String, AttributeClaim>,
}

impl CapabilityEvidence {
    pub fn new() -> Self {
        Self {
            claims: HashMap::new(),
        }
    }

    /// Record a claim. Returns true when it became the current claim for its attribute.
    pub fn record(&mut self, claim: AttributeClaim) -> bool {
        match self.claims.get(&claim.attribute) {
            Some(existing) if !existing.is_superseded_by(&claim) => false,
            _ => {
                self.claims.insert(claim.attribute.clone(), claim);
                true
            }
        }
    }

    /// Merge another evidence set into this one, one attribute at a time.
    pub fn merge(&mut self, other: &CapabilityEvidence) {
        for claim in other.claims.values() {
            self.record(claim.clone());
        }
    }

    pub fn get(&self, attribute: &str) -> Option<&AttributeClaim> {
        self.claims.get(attribute)
    }

    pub fn contains(&self, attribute: &str) -> bool {
        self.claims.contains_key(attribute)
    }

    pub fn len(&self) -> usize {
        self.claims.len()
    }

    pub fn is_empty(&self) -> bool {
        self.claims.is_empty()
    }

    /// The attribute's own confidence, not the printer's overall number.
    pub fn confidence_of(&self, attribute: &str) -> Option<f32> {
        self.claims.get(attribute).map(|c| c.confidence)
    }

    /// Supported / Unsupported / Unknown for one attribute. No claim at all is
    /// Unknown: an unverified property must never be shown as supported.
    pub fn state_of(&self, attribute: &str) -> ClaimState {
        self.claims
            .get(attribute)
            .map(|claim| claim.state())
            .unwrap_or(ClaimState::Unknown)
    }

    pub fn source_of(&self, attribute: &str) -> Option<CapabilitySource> {
        self.claims.get(attribute).map(|c| c.source)
    }

    pub fn observed_at(&self, attribute: &str) -> Option<DateTime<Utc>> {
        self.claims.get(attribute).map(|c| c.observed_at)
    }

    pub fn age_of(&self, attribute: &str, now: DateTime<Utc>) -> Option<Duration> {
        self.claims.get(attribute).map(|c| c.age(now))
    }

    /// True only for an attribute that has a claim older than `max_age`. An attribute
    /// with no claim is unknown, not stale, so this returns false for it.
    pub fn is_stale(&self, attribute: &str, now: DateTime<Utc>, max_age: Duration) -> bool {
        self.claims
            .get(attribute)
            .map(|c| c.is_stale(now, max_age))
            .unwrap_or(false)
    }

    pub fn stale_attributes(&self, now: DateTime<Utc>, max_age: Duration) -> Vec<String> {
        let mut stale: Vec<String> = self
            .claims
            .values()
            .filter(|c| c.is_stale(now, max_age))
            .map(|c| c.attribute.clone())
            .collect();
        stale.sort();
        stale
    }

    /// All claims, ordered by attribute name so the wire output is stable.
    pub fn attributes(&self) -> Vec<&AttributeClaim> {
        let mut all: Vec<&AttributeClaim> = self.claims.values().collect();
        all.sort_by(|a, b| a.attribute.cmp(&b.attribute));
        all
    }

    /// Mean confidence across the attributes that actually have a claim. Zero when
    /// nothing is known, which callers must read as "unknown", not as "unsupported".
    pub fn overall_confidence(&self) -> f32 {
        if self.claims.is_empty() {
            return 0.0;
        }
        let sum: f32 = self.claims.values().map(|c| c.confidence).sum();
        (sum / self.claims.len() as f32).clamp(0.0, 1.0)
    }

    /// The claims as JSON, one object per attribute, for the JNI response.
    pub fn to_json_array(&self) -> serde_json::Value {
        serde_json::Value::Array(
            self.attributes()
                .into_iter()
                .map(|c| {
                    serde_json::json!({
                        "attribute": c.attribute,
                        "value": c.value,
                        "state": c.state().as_str(),
                        "source": c.source.as_str(),
                        "confidence": wire_confidence(c.confidence),
                        "observedAt": c.observed_at.to_rfc3339(),
                    })
                })
                .collect(),
        )
    }
}

/// An f32 confidence as the decimal the caller set. `0.9f32` is 0.8999999761581421 as
/// an f64, so serializing it raw would put that noise on the wire and in front of the
/// user; six decimals is finer than any score the app assigns and makes 0.9 read 0.9.
fn wire_confidence(confidence: f32) -> f64 {
    let value = f64::from(confidence.clamp(0.0, 1.0));
    (value * 1_000_000.0).round() / 1_000_000.0
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn at(seconds_ago: i64) -> DateTime<Utc> {
        Utc::now() - Duration::seconds(seconds_ago)
    }

    #[test]
    fn higher_authority_replaces_a_fresher_low_authority_claim() {
        let mut evidence = CapabilityEvidence::new();
        assert!(evidence.record(
            AttributeClaim::new(attribute::DUPLEX_MODES, json!(["None"]), CapabilitySource::Http, 0.9)
                .with_observed_at(at(5))
        ));
        // HTTP is fresher but weaker than IPP: IPP wins.
        assert!(evidence.record(
            AttributeClaim::new(
                attribute::DUPLEX_MODES,
                json!(["None", "Auto"]),
                CapabilitySource::Ipp,
                0.6
            )
            .with_observed_at(at(600))
        ));
        assert_eq!(evidence.source_of(attribute::DUPLEX_MODES), Some(CapabilitySource::Ipp));
        assert_eq!(evidence.confidence_of(attribute::DUPLEX_MODES), Some(0.6));
        assert_eq!(
            evidence.get(attribute::DUPLEX_MODES).map(|c| c.value.clone()),
            Some(json!(["None", "Auto"]))
        );
    }

    #[test]
    fn weaker_source_never_overwrites_stronger_evidence() {
        let mut evidence = CapabilityEvidence::new();
        evidence.record(
            AttributeClaim::new(attribute::COLOR_MODES, json!(["Color"]), CapabilitySource::Ipp, 0.4)
                .with_observed_at(at(600)),
        );
        assert!(!evidence.record(
            AttributeClaim::new(
                attribute::COLOR_MODES,
                json!(["Monochrome"]),
                CapabilitySource::PrinterProfileDatabase,
                1.0
            )
            .with_observed_at(at(0))
        ));
        assert_eq!(
            evidence.get(attribute::COLOR_MODES).map(|c| c.value.clone()),
            Some(json!(["Color"]))
        );
    }

    #[test]
    fn same_source_prefers_confidence_then_recency() {
        let mut evidence = CapabilityEvidence::new();
        evidence.record(
            AttributeClaim::new(attribute::RESOLUTIONS, json!([300]), CapabilitySource::Ipp, 0.5)
                .with_observed_at(at(600)),
        );
        // Same source, higher confidence: replaces.
        assert!(evidence.record(
            AttributeClaim::new(attribute::RESOLUTIONS, json!([600]), CapabilitySource::Ipp, 0.7)
                .with_observed_at(at(500))
        ));
        // Same source, lower confidence: ignored even though it is newer.
        assert!(!evidence.record(
            AttributeClaim::new(attribute::RESOLUTIONS, json!([1200]), CapabilitySource::Ipp, 0.6)
                .with_observed_at(at(0))
        ));
        // Same source, same confidence, newer: replaces.
        assert!(evidence.record(
            AttributeClaim::new(attribute::RESOLUTIONS, json!([1200]), CapabilitySource::Ipp, 0.7)
                .with_observed_at(at(0))
        ));
        assert_eq!(
            evidence.get(attribute::RESOLUTIONS).map(|c| c.value.clone()),
            Some(json!([1200]))
        );
    }

    #[test]
    fn each_attribute_keeps_its_own_confidence_source_and_age() {
        let mut evidence = CapabilityEvidence::new();
        evidence.record(
            AttributeClaim::new(attribute::MEDIA_SIZES, json!(["A4"]), CapabilitySource::Ppd, 0.9)
                .with_observed_at(at(60)),
        );
        evidence.record(
            AttributeClaim::new(attribute::MEDIA_TYPES, json!(["Plain"]), CapabilitySource::Snmp, 0.3)
                .with_observed_at(at(86_400)),
        );

        assert_eq!(evidence.confidence_of(attribute::MEDIA_SIZES), Some(0.9));
        assert_eq!(evidence.confidence_of(attribute::MEDIA_TYPES), Some(0.3));
        assert_eq!(evidence.source_of(attribute::MEDIA_SIZES), Some(CapabilitySource::Ppd));
        assert_eq!(evidence.source_of(attribute::MEDIA_TYPES), Some(CapabilitySource::Snmp));

        let now = Utc::now();
        assert!(!evidence.is_stale(attribute::MEDIA_SIZES, now, Duration::hours(1)));
        assert!(evidence.is_stale(attribute::MEDIA_TYPES, now, Duration::hours(1)));
        assert_eq!(
            evidence.stale_attributes(now, Duration::hours(1)),
            vec![attribute::MEDIA_TYPES.to_string()]
        );
        // An attribute nobody reported is unknown, never stale.
        assert!(!evidence.is_stale(attribute::PUNCHING, now, Duration::hours(1)));
        assert_eq!(evidence.confidence_of(attribute::PUNCHING), None);
    }

    #[test]
    fn merging_two_evidence_sets_keeps_the_stronger_claim_per_attribute() {
        let mut ipp = CapabilityEvidence::new();
        ipp.record(AttributeClaim::new(
            attribute::INPUT_TRAYS,
            json!(["Tray 1"]),
            CapabilitySource::Ipp,
            0.8,
        ));
        ipp.record(AttributeClaim::new(
            attribute::FINISHING_OPTIONS,
            json!([]),
            CapabilitySource::Ipp,
            0.5,
        ));

        let mut ppd = CapabilityEvidence::new();
        ppd.record(AttributeClaim::new(
            attribute::INPUT_TRAYS,
            json!(["Tray 1", "Tray 2"]),
            CapabilitySource::Ppd,
            0.95,
        ));
        ppd.record(AttributeClaim::new(
            attribute::FINISHING_OPTIONS,
            json!(["Staple"]),
            CapabilitySource::Ppd,
            0.95,
        ));

        ipp.merge(&ppd);

        // PPD outranks IPP for trays and finishing; nothing is blended.
        assert_eq!(ipp.source_of(attribute::INPUT_TRAYS), Some(CapabilitySource::Ppd));
        assert_eq!(
            ipp.get(attribute::INPUT_TRAYS).map(|c| c.value.clone()),
            Some(json!(["Tray 1", "Tray 2"]))
        );
        assert_eq!(
            ipp.get(attribute::FINISHING_OPTIONS).map(|c| c.value.clone()),
            Some(json!(["Staple"]))
        );
    }

    #[test]
    fn overall_confidence_is_the_mean_of_known_attributes_only() {
        let mut evidence = CapabilityEvidence::new();
        assert_eq!(evidence.overall_confidence(), 0.0);
        evidence.record(AttributeClaim::new(
            attribute::MEDIA_SIZES,
            json!(["A4"]),
            CapabilitySource::Ipp,
            1.0,
        ));
        evidence.record(AttributeClaim::new(
            attribute::COLOR_MODES,
            json!(["Monochrome"]),
            CapabilitySource::Snmp,
            0.4,
        ));
        let mean = evidence.overall_confidence();
        assert!((mean - 0.7).abs() < 0.001, "mean was {mean}");
    }

    #[test]
    fn wire_json_carries_value_source_confidence_and_time() {
        let mut evidence = CapabilityEvidence::new();
        evidence.record(AttributeClaim::new(
            attribute::COPIES_MAX,
            json!(99),
            CapabilitySource::Pjl,
            0.75,
        ));
        let array = evidence.to_json_array();
        let first = &array[0];
        assert_eq!(first["attribute"], json!(attribute::COPIES_MAX));
        assert_eq!(first["value"], json!(99));
        assert_eq!(first["source"], json!("PJL"));
        assert_eq!(first["confidence"], json!(0.75));
        assert!(first["observedAt"].as_str().unwrap().contains('T'));
    }

    /// Spec 6.36: one property carries value, its three-state answer, the source,
    /// when it was last verified, and a confidence — all five in one record.
    #[test]
    fn row6_36_every_claim_carries_value_state_source_verified_and_confidence() {
        let mut evidence = CapabilityEvidence::new();
        evidence.record(
            AttributeClaim::new(
                attribute::DUPLEX_MODES,
                json!(["None", "Auto"]),
                CapabilitySource::Ipp,
                0.9,
            )
            .with_observed_at(at(30)),
        );
        let array = evidence.to_json_array();
        let entries = array.as_array().expect("array");
        assert_eq!(entries.len(), 1);
        let entry = &entries[0];
        for key in ["attribute", "value", "state", "source", "confidence", "observedAt"] {
            assert!(entry.get(key).is_some(), "claim is missing {key}");
        }
        assert_eq!(entry["value"], json!(["None", "Auto"]));
        assert_eq!(entry["state"], json!("supported"));
        assert_eq!(entry["source"], json!("IPP"));
        assert_eq!(entry["confidence"], json!(0.9));
        assert!(entry["observedAt"].as_str().expect("string").contains('T'));
    }

    /// A property no source verified is Unknown and never appears as supported:
    /// it has no claim, so it is absent from the capability JSON entirely.
    #[test]
    fn row6_36_unverified_property_is_unknown_and_never_supported() {
        let empty = CapabilityEvidence::new();
        assert_eq!(empty.state_of(attribute::FINISHING_OPTIONS), ClaimState::Unknown);
        assert_eq!(empty.to_json_array(), json!([]));

        let mut one = CapabilityEvidence::new();
        one.record(AttributeClaim::new(
            attribute::MEDIA_SIZES,
            json!(["A4"]),
            CapabilitySource::Ipp,
            0.8,
        ));
        assert_eq!(one.state_of(attribute::MEDIA_SIZES), ClaimState::Supported);
        assert_eq!(one.state_of(attribute::FINISHING_OPTIONS), ClaimState::Unknown);
    }

    /// The state follows the reported value, not a default: a "no" is Unsupported,
    /// silence is Unknown, and an empty list is the device's "no".
    #[test]
    fn row6_36_state_follows_the_claimed_value() {
        let cases = [
            (json!(true), ClaimState::Supported),
            (json!(false), ClaimState::Unsupported),
            (json!(["A4"]), ClaimState::Supported),
            (json!([]), ClaimState::Unsupported),
            (json!({}), ClaimState::Unsupported),
            (json!(600), ClaimState::Supported),
            (json!(""), ClaimState::Unknown),
            (json!(null), ClaimState::Unknown),
        ];
        for (value, expected) in cases {
            let claim =
                AttributeClaim::new(attribute::STAPLING, value.clone(), CapabilitySource::Ipp, 0.5);
            assert_eq!(claim.state(), expected, "value {value} mapped to the wrong state");
        }
        assert_eq!(ClaimState::Supported.as_str(), "supported");
        assert_eq!(ClaimState::Unsupported.as_str(), "unsupported");
        assert_eq!(ClaimState::Unknown.as_str(), "unknown");
    }
}

/// 6.36: every attribute carries its value, its state, its source, when it was verified and how
/// confident the source was - and nothing unverified is ever presented as supported.
#[cfg(test)]
mod row6_36_claim_fields_tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn row6_36_every_claim_carries_the_whole_field_set() {
        let claim = AttributeClaim::new(
            attribute::MEDIA_SIZES,
            json!(["A4"]),
            CapabilitySource::Ipp,
            0.9,
        );
        assert_eq!(claim.attribute, attribute::MEDIA_SIZES);
        assert_eq!(claim.value, json!(["A4"]));
        assert_eq!(claim.source, CapabilitySource::Ipp);
        assert!(claim.confidence > 0.0 && claim.confidence <= 1.0);
        // The observation time is part of the claim, not a detail added by whoever reads it.
        assert_eq!(claim.age(claim.observed_at), Duration::zero());
    }

    /// The document the screen reads carries all six fields for every attribute, under the names
    /// the app expects. A missing one is an attribute shown with no source or no date.
    #[test]
    fn row6_36_the_document_the_screen_reads_has_all_six_fields() {
        let mut evidence = CapabilityEvidence::new();
        evidence.record(AttributeClaim::new(
            attribute::MEDIA_SIZES,
            json!(["A4"]),
            CapabilitySource::Ipp,
            0.9,
        ));
        let document = evidence.to_json_array();
        let first = document
            .as_array()
            .and_then(|items| items.first())
            .expect("one attribute was recorded");
        for field in ["attribute", "value", "state", "source", "confidence", "observedAt"] {
            assert!(first.get(field).is_some(), "the attribute is missing {field}");
        }
        assert_eq!(first["state"], json!("supported"));
        assert_eq!(first["source"], json!("IPP"));
        // The confidence reaches the screen as the number the caller set, not f32 noise.
        assert_eq!(first["confidence"], json!(0.9));
    }

    #[test]
    fn row6_36_the_three_states_come_from_the_reported_value_alone() {
        let supported = AttributeClaim::new("a", json!(["A4"]), CapabilitySource::Ipp, 0.9);
        let unsupported = AttributeClaim::new("a", json!([]), CapabilitySource::Ipp, 0.9);
        let unknown = AttributeClaim::new("a", json!(""), CapabilitySource::Ipp, 0.9);
        assert_eq!(supported.state(), ClaimState::Supported);
        assert_eq!(unsupported.state(), ClaimState::Unsupported);
        assert_eq!(unknown.state(), ClaimState::Unknown);

        // Confidence never promotes an answer the device did not give.
        let confident_silence = AttributeClaim::new("a", json!(null), CapabilitySource::Ppd, 1.0);
        assert_eq!(confident_silence.state(), ClaimState::Unknown);
    }

    #[test]
    fn row6_36_an_attribute_nobody_reported_is_unknown_not_supported() {
        let evidence = CapabilityEvidence::default();
        assert_eq!(evidence.state_of(attribute::DUPLEX_MODES), ClaimState::Unknown);
        assert!(!evidence.contains(attribute::DUPLEX_MODES));
        assert!(evidence.get(attribute::DUPLEX_MODES).is_none());
    }
}
