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

/// Spec 47.5: target against actual, one row per target, as plain text, headed by the
/// devices the numbers were taken on. With no device named the report says so; a number
/// without a named device is not a documented measurement.
pub fn report(devices: &[&str], lines: &[BudgetLine]) -> String {
    let mut out = if devices.is_empty() {
        String::from("devices: none named (numbers are not documented measurements)\n")
    } else {
        format!("devices: {}\n", devices.join(", "))
    };
    out.push_str("target | actual | result\n");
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

pub const DISCOVERY_SUCCESS_MIN_PERCENT: u64 = 95;
pub const MODEL_ID_ACCURACY_MIN_PERCENT: u64 = 90;

/// Spec 47.3: counts over a declared device set. Success is judged only when the set is
/// named (at least one device) and at least one attempt was made.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct ReliabilityRun {
    pub device_set: Vec<String>,
    pub discovery_attempts: u64,
    pub discovery_successes: u64,
    pub model_checks: u64,
    pub model_correct: u64,
}

fn ratio_line(name: &'static str, min: u64, ok: u64, total: u64, named: bool) -> BudgetLine {
    let verdict = if !named || total == 0 || ok > total {
        Verdict::NotMeasured
    } else if ok * 100 >= min * total {
        Verdict::Within
    } else {
        Verdict::Over
    };
    let actual = if verdict == Verdict::NotMeasured { None } else { Some(ok * 100 / total) };
    BudgetLine { name, target: format!("{min}% or more"), actual, unit: "%", verdict }
}

pub fn evaluate_reliability(run: &ReliabilityRun) -> Vec<BudgetLine> {
    let named = !run.device_set.is_empty();
    vec![
        ratio_line(
            "discovery success",
            DISCOVERY_SUCCESS_MIN_PERCENT,
            run.discovery_successes,
            run.discovery_attempts,
            named,
        ),
        ratio_line(
            "model identification accuracy",
            MODEL_ID_ACCURACY_MIN_PERCENT,
            run.model_correct,
            run.model_checks,
            named,
        ),
    ]
}

#[cfg(test)]
mod reliability_tests {
    use super::*;

    /// Row 47.3: 95% and 90% thresholds, on a named set only.
    #[test]
    fn row_47_3_thresholds_are_inclusive_and_need_a_named_device_set() {
        let run = ReliabilityRun {
            device_set: vec!["lab-1".into()],
            discovery_attempts: 20,
            discovery_successes: 19,
            model_checks: 10,
            model_correct: 9,
        };
        let lines = evaluate_reliability(&run);
        assert_eq!(lines[0].verdict, Verdict::Within);
        assert_eq!(lines[0].actual, Some(95));
        assert_eq!(lines[1].verdict, Verdict::Within);
        let worse = ReliabilityRun { discovery_successes: 18, model_correct: 8, ..run.clone() };
        let lines = evaluate_reliability(&worse);
        assert_eq!(lines[0].verdict, Verdict::Over);
        assert_eq!(lines[1].verdict, Verdict::Over);
        let unnamed = ReliabilityRun { device_set: vec![], ..run.clone() };
        assert!(evaluate_reliability(&unnamed).iter().all(|l| l.verdict == Verdict::NotMeasured));
        let empty = evaluate_reliability(&ReliabilityRun::default());
        assert!(empty.iter().all(|l| l.verdict == Verdict::NotMeasured && l.actual.is_none()));
        let impossible = ReliabilityRun { discovery_successes: 21, ..run };
        assert_eq!(evaluate_reliability(&impossible)[0].verdict, Verdict::NotMeasured);
    }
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
        let text = report(&["Pixel 7 / Android 14"], &evaluate(&m));
        assert!(text.starts_with("devices: Pixel 7 / Android 14\n"));
        assert!(report(&[], &evaluate(&m)).starts_with("devices: none named"));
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
