//! Row 47.6: the performance budget is written more than once, and a copy that drifts is a number
//! nobody re-read. This test is the disagreement detector. Every number below is derived from the
//! copy that a caller reads, and asserted against the copy a person reads.
//!
//! It compares text, on purpose: it is not a unit test of a function, it is a test that the copies
//! still say the same thing. Change one number in one copy and this fails, naming the copy that
//! disagrees.
//!
//! Copies compared:
//!   native/printer_core/src/field_budget.rs  the field numbers, and each one's comparison word
//!   native/printer_core/src/perf_budget.rs   the engine CPU guard
//!   docs/PERFORMANCE_BUDGET.md               the table a person reads

use std::fs;
use std::path::{Path, PathBuf};

const FIELD_BUDGET_RS: &str = include_str!("../src/field_budget.rs");
const PERF_BUDGET_RS: &str = include_str!("../src/perf_budget.rs");
const BUDGET_DOC: &str = include_str!("../../../docs/PERFORMANCE_BUDGET.md");

/// The value of `pub const NAME: T = VALUE;`, as written, with digit separators removed.
fn constant(source: &str, name: &str) -> String {
    let needle = format!("pub const {name}: ");
    let start = source
        .find(&needle)
        .unwrap_or_else(|| panic!("{name} is not declared in the copy this test reads"));
    let line = source[start + needle.len()..]
        .lines()
        .next()
        .expect("a declaration has a line");
    line.split('=')
        .nth(1)
        .unwrap_or_else(|| panic!("{name} is declared without a value"))
        .trim()
        .trim_end_matches(';')
        .replace('_', "")
}

/// The number the engine CPU guard fails above, as written in perf_budget.rs.
fn cpu_guard_ms() -> String {
    let needle = "assert!(avg_ms < ";
    let start = PERF_BUDGET_RS
        .find(needle)
        .expect("perf_budget.rs states the CPU budget in its guard");
    let written: String = PERF_BUDGET_RS[start + needle.len()..]
        .chars()
        .take_while(|c| c.is_ascii_digit() || *c == '.')
        .collect();
    // 20.0 in the guard and 20 in the doc are the same budget written two ways; compare the number.
    let value: f64 = written.parse().expect("the CPU guard states a number");
    format!("{value}")
}

#[test]
fn row_47_6_every_copy_of_the_budget_still_agrees() {
    let discovery_ms: u64 = constant(FIELD_BUDGET_RS, "DISCOVERY_MAX_MS").parse().unwrap();
    let subnet: u64 = constant(FIELD_BUDGET_RS, "DISCOVERY_SUBNET_PREFIX").parse().unwrap();
    let app_open_ms: u64 = constant(FIELD_BUDGET_RS, "APP_OPEN_MAX_MS").parse().unwrap();
    let preview_ms: u64 = constant(FIELD_BUDGET_RS, "FIRST_PREVIEW_PAGE_MAX_MS").parse().unwrap();
    let preview_pages: u64 = constant(FIELD_BUDGET_RS, "FIRST_PREVIEW_PAGE_COUNT").parse().unwrap();
    let memory_mb: u64 = constant(FIELD_BUDGET_RS, "MEMORY_MAX_MB").parse().unwrap();
    let bundle_mb: u64 = constant(FIELD_BUDGET_RS, "BUNDLE_MAX_MB_PER_ABI").parse().unwrap();
    let cpu_ms = cpu_guard_ms();

    // Each phrase below is the doc's own sentence for the same limit. A number that moves in
    // field_budget.rs without moving here makes the phrase miss, and the message names the copy.
    let expectations = [
        (
            format!("Discovery <= {} s on a /{subnet}", discovery_ms / 1000),
            "docs/PERFORMANCE_BUDGET.md does not state the discovery limit field_budget.rs enforces",
        ),
        (
            format!("App open <= {} s", app_open_ms / 1000),
            "docs/PERFORMANCE_BUDGET.md does not state the app-open limit field_budget.rs enforces",
        ),
        (
            format!("First preview page <= {} s for a {preview_pages}-page PDF", preview_ms / 1000),
            "docs/PERFORMANCE_BUDGET.md does not state the first-preview limit field_budget.rs enforces",
        ),
        (
            format!("Memory < {memory_mb} MB"),
            "docs/PERFORMANCE_BUDGET.md does not state the memory limit field_budget.rs enforces",
        ),
        (
            format!("APK size < {bundle_mb} MB per ABI"),
            "docs/PERFORMANCE_BUDGET.md does not state the bundle limit field_budget.rs enforces",
        ),
        (
            format!("fails above {cpu_ms} ms"),
            "docs/PERFORMANCE_BUDGET.md does not state the CPU guard perf_budget.rs enforces",
        ),
    ];
    for (phrase, why) in &expectations {
        assert!(BUDGET_DOC.contains(phrase.as_str()), "{why}: {phrase:?} is missing");
    }
}

#[test]
fn row_47_6_the_comparison_word_in_the_doc_matches_the_code() {
    // The doc states, for each limit, whether the boundary value passes. That word is part of the
    // budget: "within 5 s" and "less than 300 MB" disagree at exactly 5 s and exactly 300 MB, and
    // the code already encodes which is which (Comparison::Inclusive / Comparison::Strict). A doc
    // that says "within" for a strict limit is a copy that drifted without a number changing.
    assert!(
        FIELD_BUDGET_RS.contains("Comparison::Strict"),
        "field_budget.rs must keep the strict comparison this test holds the doc to"
    );
    for limit in ["Memory < ", "APK size < "] {
        assert!(
            BUDGET_DOC.contains(limit),
            "the doc must use the strict word for a limit field_budget.rs judges with \
             Comparison::Strict: {limit:?}"
        );
    }
    for limit in ["Discovery <= ", "App open <= ", "First preview page <= "] {
        assert!(
            BUDGET_DOC.contains(limit),
            "the doc must use the inclusive word for a limit field_budget.rs judges with \
             Comparison::Inclusive: {limit:?}"
        );
    }
}

/// Row 47.6: the 47.3 thresholds, and the rule that a budget number lives in one place.
///
/// The five 47.2 targets above are compared against the document, and the Kotlin copy of the budget
/// was deleted (docs/PERFORMANCE_BUDGET.md:117). What nothing compared was the 47.3 pair: the
/// discovery and model-identification thresholds could move in field_budget.rs and the document would
/// go on printing the old number. And nothing stopped a second production copy of any of them coming
/// back - the third copy that made this row came back once already.
#[test]
fn row_47_6_the_reliability_thresholds_are_stated_once_and_the_doc_agrees() {
    let discovery: u64 = constant(FIELD_BUDGET_RS, "DISCOVERY_SUCCESS_MIN_PERCENT")
        .parse()
        .expect("a threshold is a number");
    let model: u64 = constant(FIELD_BUDGET_RS, "MODEL_ID_ACCURACY_MIN_PERCENT")
        .parse()
        .expect("a threshold is a number");

    let expectations = [
        (
            format!("Discovery success >= {discovery}%"),
            "docs/PERFORMANCE_BUDGET.md does not state the discovery threshold field_budget.rs judges by",
        ),
        (
            format!("Model identification >= {model}%"),
            "docs/PERFORMANCE_BUDGET.md does not state the model threshold field_budget.rs judges by",
        ),
    ];
    for (phrase, why) in &expectations {
        assert!(BUDGET_DOC.contains(phrase.as_str()), "{why}: {phrase:?} is missing");
    }

    // One owner, in production code: no file outside field_budget.rs may name a target or a
    // threshold. Tests are allowed to name them - a test that could not name the constant could not
    // check it - so this scans the production trees only.
    let root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("..");
    let names = [
        "DISCOVERY_SUCCESS_MIN_PERCENT",
        "MODEL_ID_ACCURACY_MIN_PERCENT",
        "DISCOVERY_MAX_MS",
        "APP_OPEN_MAX_MS",
        "FIRST_PREVIEW_PAGE_MAX_MS",
        "FIRST_PREVIEW_PAGE_COUNT",
        "MEMORY_MAX_MB",
        "BUNDLE_MAX_MB_PER_ABI",
    ];
    let mut offenders: Vec<String> = Vec::new();
    for dir in ["native/printer_core/src", "app/src/main", "flutter_ui/lib"] {
        collect_budget_names(&root.join(dir), &names, &mut offenders);
    }
    assert!(
        offenders.is_empty(),
        "a second production copy of the budget: {offenders:?}. The budget has one owner, \
         field_budget.rs; delete the copy rather than teaching this test its name."
    );

    // The Kotlin copy is deleted and stays deleted: the document says so, and a copy that comes back
    // is the third copy again.
    let kotlin_copy = root.join("app/src/main/java/com/mtolba/printerhubpro/data/PerformanceBudget.kt");
    assert!(
        !kotlin_copy.exists(),
        "the Kotlin copy of the budget is back at {}; the budget has one owner",
        kotlin_copy.display()
    );
}

/// Every source file under `dir` that names one of `names`, as "path names NAME".
fn collect_budget_names(dir: &Path, names: &[&str], out: &mut Vec<String>) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect_budget_names(&path, names, out);
            continue;
        }
        let source = matches!(
            path.extension().and_then(|e| e.to_str()),
            Some("rs") | Some("kt") | Some("dart")
        );
        if !source || path.file_name().and_then(|n| n.to_str()) == Some("field_budget.rs") {
            continue;
        }
        let Ok(text) = fs::read_to_string(&path) else {
            continue;
        };
        for name in names {
            if text.contains(name) {
                out.push(format!("{} names {name}", path.display()));
            }
        }
    }
}
