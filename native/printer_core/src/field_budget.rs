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

/// Spec 47.2/47.3: the comparison each limit's own sentence asks for. The word is the
/// requirement, so it is written next to the number it governs:
///
/// | the sentence | the comparison |
/// | --- | --- |
/// | "discovery within 5 s on a /24" | inclusive: 5000 ms is within |
/// | "app open within 2 s" | inclusive: 2000 ms is within |
/// | "first preview page within 1 s for a 50-page file" | inclusive: 1000 ms is within; the 50 is the file the number is taken on, not a limit |
/// | "memory less than 300 MB" | strict: 300 MB is over |
/// | "package less than 40 MB per ABI" | strict: 40 MB is over |
/// | "discovery success 95% or more" | inclusive: exactly 95% is within |
/// | "model identification accuracy 90% or more" | inclusive: exactly 90% is within |
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Comparison {
    /// "within N" and "N or more": a value equal to the limit passes.
    Inclusive,
    /// "less than N": a value equal to the limit fails.
    Strict,
}

fn line(
    name: &'static str,
    target: String,
    limit: u64,
    unit: &'static str,
    actual: Option<u64>,
    comparison: Comparison,
) -> BudgetLine {
    let verdict = match (actual, comparison) {
        (None, _) => Verdict::NotMeasured,
        (Some(value), Comparison::Inclusive) if value <= limit => Verdict::Within,
        (Some(value), Comparison::Strict) if value < limit => Verdict::Within,
        (Some(_), _) => Verdict::Over,
    };
    BudgetLine { name, target, actual, unit, verdict }
}

/// Spec 47.2, each limit judged by the word of its own sentence (see [Comparison]).
pub fn evaluate(m: &FieldMeasurements) -> Vec<BudgetLine> {
    vec![
        line(
            "discovery",
            format!("within {} s on a /{}", DISCOVERY_MAX_MS / 1000, DISCOVERY_SUBNET_PREFIX),
            DISCOVERY_MAX_MS,
            "ms",
            m.discovery_ms,
            Comparison::Inclusive,
        ),
        line(
            "app open",
            format!("within {} s", APP_OPEN_MAX_MS / 1000),
            APP_OPEN_MAX_MS,
            "ms",
            m.app_open_ms,
            Comparison::Inclusive,
        ),
        line(
            "first preview page",
            format!("within {} s for a {}-page file", FIRST_PREVIEW_PAGE_MAX_MS / 1000, FIRST_PREVIEW_PAGE_COUNT),
            FIRST_PREVIEW_PAGE_MAX_MS,
            "ms",
            m.first_preview_page_ms,
            Comparison::Inclusive,
        ),
        line(
            "memory",
            format!("under {} MB", MEMORY_MAX_MB),
            MEMORY_MAX_MB,
            "MB",
            m.peak_memory_mb,
            Comparison::Strict,
        ),
        line(
            "bundle per ABI",
            format!("under {} MB", BUNDLE_MAX_MB_PER_ABI),
            BUNDLE_MAX_MB_PER_ABI,
            "MB",
            m.bundle_mb_per_abi,
            Comparison::Strict,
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

/// Spec 47.3: both ratio sentences say "or more", so the limit itself passes. The counts are
/// compared, not a rounded percentage.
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
    /// Rows 47.2 and 47.3: "95% or more" and "90% or more" pass at the limit and fail one point
    /// below it. Counts are compared, so 19 of 20 is 95% and passes, 18 of 20 is 90% and fails.
    #[test]
    fn row_47_3_each_ratio_is_inclusive_at_its_own_limit_and_over_one_point_below() {
        let run = |successes: u64, correct: u64| ReliabilityRun {
            device_set: vec!["lab-1".into()],
            discovery_attempts: 20,
            discovery_successes: successes,
            model_checks: 10,
            model_correct: correct,
        };
        let at = evaluate_reliability(&run(19, 9));
        assert_eq!(at[0].verdict, Verdict::Within);
        assert_eq!(at[0].actual, Some(95));
        assert_eq!(at[1].verdict, Verdict::Within);
        assert_eq!(at[1].actual, Some(90));
        let below = evaluate_reliability(&run(18, 8));
        assert_eq!(below[0].verdict, Verdict::Over);
        assert_eq!(below[1].verdict, Verdict::Over);
    }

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

    /// Rows 47.1 and 47.2: every limit is judged by the word of its own sentence, on both sides of
    /// the boundary. The three "within" limits pass at the limit and fail one above it; the two
    /// "less than" limits fail at the limit and pass one below it.
    #[test]
    fn row_47_2_each_limit_is_judged_by_its_own_word_on_both_sides() {
        let one = |m: FieldMeasurements| evaluate(&m);

        // "discovery within 5 s on a /24"
        assert_eq!(one(FieldMeasurements { discovery_ms: Some(DISCOVERY_MAX_MS), ..Default::default() })[0].verdict, Verdict::Within);
        assert_eq!(one(FieldMeasurements { discovery_ms: Some(DISCOVERY_MAX_MS + 1), ..Default::default() })[0].verdict, Verdict::Over);

        // "app open within 2 s"
        assert_eq!(one(FieldMeasurements { app_open_ms: Some(APP_OPEN_MAX_MS), ..Default::default() })[1].verdict, Verdict::Within);
        assert_eq!(one(FieldMeasurements { app_open_ms: Some(APP_OPEN_MAX_MS + 1), ..Default::default() })[1].verdict, Verdict::Over);

        // "first preview page within 1 s for a 50-page file"
        assert_eq!(one(FieldMeasurements { first_preview_page_ms: Some(FIRST_PREVIEW_PAGE_MAX_MS), ..Default::default() })[2].verdict, Verdict::Within);
        assert_eq!(one(FieldMeasurements { first_preview_page_ms: Some(FIRST_PREVIEW_PAGE_MAX_MS + 1), ..Default::default() })[2].verdict, Verdict::Over);

        // "memory less than 300 MB": 299 passes, 300 does not.
        assert_eq!(one(FieldMeasurements { peak_memory_mb: Some(MEMORY_MAX_MB - 1), ..Default::default() })[3].verdict, Verdict::Within);
        assert_eq!(one(FieldMeasurements { peak_memory_mb: Some(MEMORY_MAX_MB), ..Default::default() })[3].verdict, Verdict::Over);

        // "package less than 40 MB per ABI": 39 passes, 40 does not.
        assert_eq!(one(FieldMeasurements { bundle_mb_per_abi: Some(BUNDLE_MAX_MB_PER_ABI - 1), ..Default::default() })[4].verdict, Verdict::Within);
        assert_eq!(one(FieldMeasurements { bundle_mb_per_abi: Some(BUNDLE_MAX_MB_PER_ABI), ..Default::default() })[4].verdict, Verdict::Over);

        // All five at the last passing value is the only all-within case.
        let just_inside = FieldMeasurements {
            discovery_ms: Some(DISCOVERY_MAX_MS),
            app_open_ms: Some(APP_OPEN_MAX_MS),
            first_preview_page_ms: Some(FIRST_PREVIEW_PAGE_MAX_MS),
            peak_memory_mb: Some(MEMORY_MAX_MB - 1),
            bundle_mb_per_abi: Some(BUNDLE_MAX_MB_PER_ABI - 1),
        };
        assert!(all_within(&evaluate(&just_inside)));
        let memory_at_the_limit = FieldMeasurements { peak_memory_mb: Some(MEMORY_MAX_MB), ..just_inside.clone() };
        assert!(!all_within(&evaluate(&memory_at_the_limit)));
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

    /// Row 47.5: the documented report is the constants, not a transcription of them. Every line
    /// the engine generates for an unmeasured run has to be in `docs/PERFORMANCE_BUDGET.md`, so a
    /// constant that changes without the document changing fails here rather than being found by a
    /// reader who trusted the file.
    #[test]
    fn row_47_5_the_documented_report_is_generated_from_the_constants() {
        const DOC: &str = include_str!("../../../docs/PERFORMANCE_BUDGET.md");
        let field = report(&[], &evaluate(&FieldMeasurements::default()));
        for line in field.lines() {
            assert!(DOC.contains(line), "the document does not carry the report line: {line}");
        }
        let reliability = report(&[], &evaluate_reliability(&ReliabilityRun::default()));
        for line in reliability.lines() {
            assert!(DOC.contains(line), "the document does not carry the report line: {line}");
        }
        // Every result cell in the generated block is "not measured", and the device set is named
        // as none: a row that claimed a verdict would be a measurement nobody made.
        assert_eq!(DOC.matches("| not measured | not measured").count(), 7);
    }

    /// Row 47.6: one copy of each 47.2/47.3 number in the crate. The copy that used to sit in
    /// `perf_budget.rs` is why this exists: it read "less than 300 MB" as strict while this file read
    /// every limit as inclusive, and both were green. The guard looks for the names a budget
    /// constant takes, which is precise; a bare literal typed into a comparison in another file
    /// would slip past it, and that is said here rather than implied.
    #[test]
    fn row_47_6_each_budget_number_is_written_in_one_file_only() {
        const NAMES: [&str; 8] = [
            "BUDGET_MS",
            "BUDGET_MB",
            "BUDGET_PAGES",
            "_MAX_MS",
            "_MAX_MB",
            "UNDER_MIB",
            "SUCCESS_MIN_PERCENT",
            "ACCURACY_MIN_PERCENT",
        ];
        let src = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("src");
        let mut offenders: Vec<String> = Vec::new();
        let mut stack = vec![src];
        while let Some(dir) = stack.pop() {
            for entry in std::fs::read_dir(&dir).expect("the crate's src tree is readable") {
                let path = entry.expect("a directory entry").path();
                if path.is_dir() {
                    stack.push(path);
                    continue;
                }
                if path.extension().and_then(|e| e.to_str()) != Some("rs") {
                    continue;
                }
                if path.file_name().and_then(|n| n.to_str()) == Some("field_budget.rs") {
                    continue;
                }
                let text = std::fs::read_to_string(&path).expect("a source file is readable");
                for name in NAMES {
                    if text.contains(name) {
                        offenders.push(format!("{}: {name}", path.display()));
                    }
                }
            }
        }
        assert!(
            offenders.is_empty(),
            "a 47.2/47.3 budget number is written outside field_budget.rs: {offenders:?}"
        );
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
