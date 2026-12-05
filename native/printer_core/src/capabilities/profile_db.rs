//! Spec 6.3: the Printer Profile Database — a capability source that is honest about being
//! the weakest one in the engine.
//!
//! A profile is what is known about a *model*, not what this printer said. Every claim is
//! therefore recorded at [`CapabilitySource::PrinterProfileDatabase`], whose authority is 30,
//! below every live source (PPD 92, IPP 90, SNMP 55, PJL 60, HTTP 40). A profile can fill a
//! gap; it can never overwrite an answer the device itself gave, because
//! [`crate::capabilities::provenance::CapabilityEvidence`] keeps the higher-authority claim
//! for an attribute.
//!
//! Two limits are enforced here rather than left to a caller:
//!
//! * A profile only ever makes a POSITIVE claim. An attribute a profile does not list stays
//!   unknown; it never becomes "unsupported", because a model database that is silent about
//!   duplex says nothing about whether this printer has a duplex unit. Values that would read
//!   as a "no" (`false`, an empty list, an empty string, null) are dropped when the database
//!   is loaded.
//! * A match needs a make and a model family, non-empty on both sides. A printer whose
//!   identity was not read inherits nothing from a model's profile.
//!
//! What this module does NOT do: it does not fill the typed capability fields (supported media
//! sizes, trays, and so on). It records evidence, so an attribute from a profile travels with
//! its source, its low confidence and its observation time, and the UI can say where it came
//! from. Promoting a profile claim into a typed field is a separate decision, and it should
//! stay separate: a model-level expectation must not become a device-level fact.

use serde_json::Value;

use crate::capabilities::models::PrinterCapabilities;
use crate::capabilities::provenance::{AttributeClaim, CapabilitySource};

/// The confidence every profile claim carries. Low on purpose: it is a model-level
/// expectation, not an observation of this device.
pub const PROFILE_CONFIDENCE: f32 = 0.35;

/// One attribute a model profile states, already filtered to positive claims.
#[derive(Debug, Clone, PartialEq)]
pub struct ProfileAttribute {
    pub attribute: String,
    pub value: Value,
}

/// What the database knows about one make and model family.
#[derive(Debug, Clone, PartialEq)]
pub struct ProfileEntry {
    pub make: String,
    pub model_family: String,
    pub attributes: Vec<ProfileAttribute>,
}

/// The profile set, loaded from JSON. An empty database is a valid database: it claims
/// nothing, which is the correct answer when no profile was shipped or the file was
/// unreadable.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct PrinterProfileDatabase {
    entries: Vec<ProfileEntry>,
}

impl PrinterProfileDatabase {
    /// Load the profile set.
    ///
    /// Accepts either `{"profiles": [...]}` or a bare `[...]`. Every malformed input yields an
    /// empty database rather than an error: a capability source that fails to load must claim
    /// nothing, never fall back to a guess. An entry is dropped when its make or model family
    /// is blank, or when it has no positive attribute left after filtering.
    pub fn from_json(raw: &str) -> Self {
        let Ok(value) = serde_json::from_str::<Value>(raw) else {
            return Self::default();
        };
        let entries = match &value {
            Value::Array(items) => items.iter().filter_map(entry_from_value).collect(),
            Value::Object(map) => map
                .get("profiles")
                .and_then(Value::as_array)
                .map(|items| items.iter().filter_map(entry_from_value).collect())
                .unwrap_or_default(),
            _ => Vec::new(),
        };
        Self { entries }
    }

    pub fn entries(&self) -> &[ProfileEntry] {
        &self.entries
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// The profile for this make and model family, when both were read and both match.
    /// Comparison is case-insensitive and trimmed; a blank side matches nothing.
    pub fn lookup(&self, make: &str, model_family: &str) -> Option<&ProfileEntry> {
        let make = make.trim();
        let family = model_family.trim();
        if make.is_empty() || family.is_empty() {
            return None;
        }
        self.entries.iter().find(|entry| {
            entry.make.eq_ignore_ascii_case(make) && entry.model_family.eq_ignore_ascii_case(family)
        })
    }

    /// The claims this profile makes for this printer, at profile authority.
    pub fn claims_for(&self, make: &str, model_family: &str) -> Vec<AttributeClaim> {
        let Some(entry) = self.lookup(make, model_family) else {
            return Vec::new();
        };
        entry
            .attributes
            .iter()
            .map(|attribute| {
                AttributeClaim::new(
                    attribute.attribute.clone(),
                    attribute.value.clone(),
                    CapabilitySource::PrinterProfileDatabase,
                    PROFILE_CONFIDENCE,
                )
            })
            .collect()
    }

    /// The profile as a capability record, ready to merge into whatever the live sources
    /// produced. `None` when the profile says nothing about this printer.
    pub fn capabilities_for(&self, make: &str, model_family: &str) -> Option<PrinterCapabilities> {
        let claims = self.claims_for(make, model_family);
        if claims.is_empty() {
            return None;
        }
        let mut capabilities = PrinterCapabilities::default();
        for claim in claims {
            capabilities.attribute_evidence.record(claim);
        }
        Some(capabilities)
    }

    /// Record the profile's claims into an existing capability record. Returns how many claims
    /// became the current claim for their attribute; a claim the device already answered with a
    /// stronger source is counted zero and changes nothing.
    pub fn merge_into(
        &self,
        make: &str,
        model_family: &str,
        capabilities: &mut PrinterCapabilities,
    ) -> usize {
        self.claims_for(make, model_family)
            .into_iter()
            .filter(|claim| capabilities.attribute_evidence.record(claim.clone()))
            .count()
    }
}

fn entry_from_value(value: &Value) -> Option<ProfileEntry> {
    let make = text_field(value, &["make", "manufacturer"]);
    let model_family = text_field(value, &["modelFamily", "model_family", "model"]);
    if make.is_empty() || model_family.is_empty() {
        return None;
    }
    let mut attributes = Vec::new();
    if let Some(Value::Array(items)) = value.get("attributes") {
        for item in items {
            let attribute = text_field(item, &["attribute", "key"]);
            if attribute.is_empty() {
                continue;
            }
            let Some(raw) = item.get("value") else {
                continue;
            };
            if !is_positive_claim(raw) {
                continue;
            }
            attributes.push(ProfileAttribute {
                attribute,
                value: raw.clone(),
            });
        }
    }
    if attributes.is_empty() {
        return None;
    }
    Some(ProfileEntry {
        make,
        model_family,
        attributes,
    })
}

fn text_field(value: &Value, names: &[&str]) -> String {
    for name in names {
        if let Some(Value::String(text)) = value.get(*name) {
            let trimmed = text.trim();
            if !trimmed.is_empty() {
                return trimmed.to_string();
            }
        }
    }
    String::new()
}

/// A profile may only say "this model has X". A value that would read as a "no" is not a claim:
/// absence from a model database is silence about this device, not a denial.
fn is_positive_claim(value: &Value) -> bool {
    match value {
        Value::Null => false,
        Value::Bool(answer) => *answer,
        Value::String(text) => !text.trim().is_empty(),
        Value::Array(items) => !items.is_empty(),
        Value::Object(map) => !map.is_empty(),
        Value::Number(_) => true,
    }
}

#[cfg(test)]
mod profile_db_tests {
    use super::*;
    use serde_json::json;

    fn database() -> PrinterProfileDatabase {
        PrinterProfileDatabase::from_json(
            r#"{"profiles":[
                {"make":"HP","modelFamily":"office_laser","attributes":[
                    {"attribute":"color_modes","value":["monochrome"]},
                    {"attribute":"duplex_modes","value":["two-sided-long-edge"]},
                    {"attribute":"media_sizes","value":["iso_a4_210x297mm"]}
                ]}
            ]}"#,
        )
    }

    /// The whole point of the authority ladder: a profile fills a gap and never overwrites
    /// what the device said, in either order.
    #[test]
    fn a_profile_claim_never_beats_a_live_claim() {
        let db = database();

        // Profile first, device answers after.
        let mut capabilities = db
            .capabilities_for("HP", "office_laser")
            .expect("the profile speaks for this model");
        capabilities.attribute_evidence.record(AttributeClaim::new(
            "color_modes",
            json!(["color", "monochrome"]),
            CapabilitySource::Ipp,
            0.9,
        ));
        let answered = capabilities
            .attribute_evidence
            .get("color_modes")
            .expect("a claim");
        assert_eq!(answered.source, CapabilitySource::Ipp);
        assert_eq!(answered.value, json!(["color", "monochrome"]));

        // Device first, profile applied on top.
        let mut live = PrinterCapabilities::default();
        live.attribute_evidence.record(AttributeClaim::new(
            "duplex_modes",
            json!(["one-sided"]),
            CapabilitySource::Ipp,
            0.9,
        ));
        let recorded = db.merge_into("HP", "office_laser", &mut live);
        let after = live
            .attribute_evidence
            .get("duplex_modes")
            .expect("a claim");
        assert_eq!(after.source, CapabilitySource::Ipp);
        assert_eq!(after.value, json!(["one-sided"]));
        // The two attributes the device did not answer with did become profile claims.
        assert_eq!(recorded, 2);
    }

    /// A printer whose identity was not read inherits nothing.
    #[test]
    fn an_unknown_model_yields_no_claims() {
        let db = database();
        assert!(db.claims_for("HP", "label_printer").is_empty());
        assert!(db.claims_for("Brother", "office_laser").is_empty());
        assert!(db.claims_for("", "office_laser").is_empty());
        assert!(db.claims_for("HP", "   ").is_empty());
        assert!(db.capabilities_for("Canon", "mfp").is_none());
    }

    /// A capability source that fails to load claims nothing. It never falls back to a guess.
    #[test]
    fn malformed_json_yields_an_empty_database() {
        for raw in [
            "",
            "   ",
            "{not json",
            "[]",
            "{}",
            r#"{"profiles":"HP"}"#,
            "42",
            r#"{"profiles":[{"make":"HP"}]}"#,
        ] {
            let db = PrinterProfileDatabase::from_json(raw);
            assert!(db.is_empty(), "raw={raw:?} must load as an empty database");
            assert!(db.claims_for("HP", "office_laser").is_empty(), "raw={raw:?}");
        }
    }

    /// Every claim carries its source and the low confidence that source deserves, and the
    /// source really is the weakest one the engine knows.
    #[test]
    fn a_profile_claim_names_its_source_and_stays_the_weakest_source() {
        let db = database();
        let claims = db.claims_for("HP", "office_laser");
        assert_eq!(claims.len(), 3);
        for claim in &claims {
            assert_eq!(claim.source, CapabilitySource::PrinterProfileDatabase);
            assert!((claim.confidence - PROFILE_CONFIDENCE).abs() < f32::EPSILON);
        }
        assert!(
            CapabilitySource::PrinterProfileDatabase.authority()
                < CapabilitySource::Ipp.authority()
        );
        assert!(
            CapabilitySource::PrinterProfileDatabase.authority()
                < CapabilitySource::Snmp.authority()
        );
    }

    /// Silence is not a denial: a profile that lists nothing for an attribute, or that answers
    /// "no", does not create a claim, and an entry left with no positive claim is not a source.
    #[test]
    fn a_silent_or_negative_profile_attribute_is_not_a_claim() {
        let db = PrinterProfileDatabase::from_json(
            r#"{"profiles":[
                {"make":"HP","modelFamily":"office_laser","attributes":[
                    {"attribute":"duplex_modes","value":[]},
                    {"attribute":"borderless","value":false},
                    {"attribute":"margins","value":null},
                    {"attribute":"model","value":""},
                    {"attribute":"color_modes","value":["monochrome"]}
                ]},
                {"make":"HP","modelFamily":"label_printer","attributes":[
                    {"attribute":"borderless","value":false}
                ]},
                {"make":"","modelFamily":"office_laser","attributes":[
                    {"attribute":"color_modes","value":["color"]}
                ]}
            ]}"#,
        );

        let claims = db.claims_for("HP", "office_laser");
        assert_eq!(claims.len(), 1);
        assert_eq!(claims[0].attribute, "color_modes");

        // Every attribute of the label entry would read as a "no", so the entry is not loaded.
        assert!(db.claims_for("HP", "label_printer").is_empty());
        // The entry with no make was dropped when the database was loaded.
        assert_eq!(db.len(), 1);
    }
}
