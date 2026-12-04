//! Spec 47.1, 47.2, 47.5: the field budget as numbers, and a check that never turns a
//! number nobody measured into a pass. The five targets are the matrix's own text for
//! 47.2: discovery within 5 s on a /24, app open within 2 s, first preview page within
//! 1 s for a 50-page file, memory under 300 MB, bundle under 40 MB per ABI.
//!
//! These need a device. This module holds the targets and judges what a device run
//! reports; it measures nothing itself. An absent measurement is `NotMeasured`.
//!
//! Written, not compiled, not run (area E, batch E1).

use serde::{Deserialize, Serialize};

pub const DISCOVERY_SUBNET_PREFIX: u8 = 24;
pub const DISCOVERY_MAX_MS: u64 = 5_000;
pub const APP_OPEN_MAX_MS: u64 = 2_000;
pub const FIRST_PREVIEW_PAGE_MAX_MS: u64 = 1_000;
pub const FIRST_PREVIEW_PAGE_COUNT: u32 = 50;
pub const MEMORY_MAX_MB: u64 = 300;
pub const BUNDLE_MAX_MB_PER_ABI: u64 = 40;

/// What a device run measured. Every field is optional: unmeasured stays `None`.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FieldMeasurements {
    pub discovery_ms: Option<u64>,
    pub app_open_ms: Option<u64>,
    pub first_preview_page_ms: Option<u64>,
    pub peak_memory_mb: Option<u64>,
    pub bundle_mb_per_abi: Option<u64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum Verdict {
    Within,
    Over,
    NotMeasured,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct BudgetLine {
    pub name: &'static str,
    pub target: String,
    pub actual: Option<u64>,
    pub unit: &'static str,
    pub verdict: Verdict,
}

fn line(name: &'static str, target: String, limit: u64, unit: &'static str, actual: Option<u64>) -> BudgetLine {
    let verdict = match actual {
        None => Verdict::NotMeasured,
        Some(value) if value <= limit => Verdict::Within,
        Some(_) => Verdict::Over,
    };
    BudgetLine { name, target, actual, unit, verdict }
}

/// Spec 47.2 limits are inclusive ("within", "under"): a value equal to the limit is
/// within; one above is over.
pub fn evaluate(m: &FieldMeasurements) -> Vec<BudgetLine> {
    vec![
        line(
            "discovery",
            format!("within {} s on a /{}", DISCOVERY_MAX_MS / 1000, DISCOVERY_SUBNET_PREFIX),
            DISCOVERY_MAX_MS,
            "ms",
            m.discovery_ms,
        ),
        line(
            "app open",
            format!("within {} s", APP_OPEN_MAX_MS / 1000),
            APP_OPEN_MAX_MS,
            "ms",
            m.app_open_ms,
        ),
        line(
            "first preview page",
            format!("within {} s for a {}-page file", FIRST_PREVIEW_PAGE_MAX_MS / 1000, FIRST_PREVIEW_PAGE_COUNT),
            FIRST_PREVIEW_PAGE_MAX_MS,
            "ms",
            m.first_preview_page_ms,
        ),
        line(
            "memory",
            format!("under {} MB", MEMORY_MAX_MB),
            MEMORY_MAX_MB,
            "MB",
            m.peak_memory_mb,
        ),
        line(
            "bundle per ABI",
            format!("under {} MB", BUNDLE_MAX_MB_PER_ABI),
            BUNDLE_MAX_MB_PER_ABI,
            "MB",
            m.bundle_mb_per_abi,
        ),
    ]
}

/// True only when all five were measured and all are within. One unmeasured line is
/// not a pass.
pub fn all_within(lines: &[BudgetLine]) -> bool {
    !lines.is_empty() && lines.iter().all(|l| l.verdict == Verdict::Within)
}

/// Spec 47.5: target against actual, one row per target, as plain text.
pub fn report(lines: &[BudgetLine]) -> String {
    let mut out = String::from("target | actual | result\n");
    for l in lines {
        let actual = match l.actual {
            Some(v) => format!("{v} {}", l.unit),
            None => "not measured".to_string(),
        };
        let result = match l.verdict {
            Verdict::Within => "within",
            Verdict::Over => "OVER",
            Verdict::NotMeasured => "not measured",
        };
        out.push_str(&format!("{}: {} | {} | {}\n", l.name, l.target, actual, result));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Row 47.2: the five targets are exactly the spec's numbers.
    #[test]
    fn row_47_2_targets_are_the_spec_numbers() {
        assert_eq!(DISCOVERY_MAX_MS, 5_000);
        assert_eq!(DISCOVERY_SUBNET_PREFIX, 24);
        assert_eq!(APP_OPEN_MAX_MS, 2_000);
        assert_eq!(FIRST_PREVIEW_PAGE_MAX_MS, 1_000);
        assert_eq!(FIRST_PREVIEW_PAGE_COUNT, 50);
        assert_eq!(MEMORY_MAX_MB, 300);
        assert_eq!(BUNDLE_MAX_MB_PER_ABI, 40);
        assert_eq!(evaluate(&FieldMeasurements::default()).len(), 5);
    }

    /// Rows 47.1 and 47.2: nothing measured is never a pass.
    #[test]
    fn row_47_1_nothing_measured_is_not_a_pass() {
        let lines = evaluate(&FieldMeasurements::default());
        assert!(lines.iter().all(|l| l.verdict == Verdict::NotMeasured));
        assert!(!all_within(&lines));
        assert!(!all_within(&[]));
    }

    #[test]
    fn row_47_2_the_limit_is_inclusive_and_one_above_is_over() {
        let at = FieldMeasurements {
            discovery_ms: Some(5_000),
            app_open_ms: Some(2_000),
            first_preview_page_ms: Some(1_000),
            peak_memory_mb: Some(300),
            bundle_mb_per_abi: Some(40),
        };
        assert!(all_within(&evaluate(&at)));
        let over = FieldMeasurements { discovery_ms: Some(5_001), ..at.clone() };
        let lines = evaluate(&over);
        assert_eq!(lines[0].verdict, Verdict::Over);
        assert!(lines[1..].iter().all(|l| l.verdict == Verdict::Within));
        assert!(!all_within(&lines));
    }

    #[test]
    fn one_unmeasured_line_blocks_all_within() {
        let m = FieldMeasurements {
            discovery_ms: Some(1),
            app_open_ms: Some(1),
            first_preview_page_ms: Some(1),
            peak_memory_mb: Some(1),
            bundle_mb_per_abi: None,
        };
        assert!(!all_within(&evaluate(&m)));
    }

    /// Row 47.5: the report puts target next to actual and says "not measured".
    #[test]
    fn row_47_5_report_shows_target_actual_and_result() {
        let m = FieldMeasurements {
            discovery_ms: Some(6_200),
            app_open_ms: Some(1_500),
            ..Default::default()
        };
        let text = report(&evaluate(&m));
        assert!(text.contains("discovery: within 5 s on a /24 | 6200 ms | OVER"));
        assert!(text.contains("app open: within 2 s | 1500 ms | within"));
        assert!(text.contains("first preview page: within 1 s for a 50-page file | not measured | not measured"));
        assert!(text.contains("memory: under 300 MB | not measured | not measured"));
        assert!(text.contains("bundle per ABI: under 40 MB | not measured | not measured"));
    }

    #[test]
    fn measurements_round_trip_as_camel_case_json() {
        let m = FieldMeasurements { discovery_ms: Some(10), ..Default::default() };
        let json = serde_json::to_string(&m).unwrap();
        assert!(json.contains("\"discoveryMs\":10"));
        let back: FieldMeasurements = serde_json::from_str(&json).unwrap();
        assert_eq!(back, m);
    }
}
