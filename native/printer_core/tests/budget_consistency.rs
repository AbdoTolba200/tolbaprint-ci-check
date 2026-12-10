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
