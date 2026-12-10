//! Spec 47.5: fail when `docs/PERFORMANCE_BUDGET.md` stops carrying the block the engine generates.
//!
//! Run it from the crate directory, in a checkout that carries the document:
//!
//!     cargo run --example check_performance_budget_doc -- ../../docs/PERFORMANCE_BUDGET.md
//!
//! It is not a crate test because the document is not in the crate's tree on every checkout: the
//! public mirror carries no `docs/`, so a test that `include_str!`d it compiled only in one place.
//! It does not skip when the file is missing. A skip that reports green is the failure this check
//! exists to catch, and the only environment it runs in is the one where the document is present.

fn main() {
    let path = match std::env::args().nth(1) {
        Some(path) => path,
        None => {
            eprintln!("usage: check_performance_budget_doc <path to docs/PERFORMANCE_BUDGET.md>");
            std::process::exit(2);
        }
    };

    let document = match std::fs::read_to_string(&path) {
        Ok(text) => text,
        Err(error) => {
            eprintln!("could not read the documented report at {path}: {error}.");
            eprintln!("this check does not pass when the document is missing: a green run there would say the report matches when nothing was compared.");
            std::process::exit(2);
        }
    };

    let generated = printer_core::performance_budget_report();
    let missing: Vec<&str> = generated
        .lines()
        .filter(|line| !line.trim().is_empty() && !document.contains(line))
        .collect();
    let unmeasured_rows = document.matches("| not measured | not measured").count();

    let mut failed = false;
    if !missing.is_empty() {
        eprintln!("the documented report no longer carries the block the engine generates from the constants:");
        for line in &missing {
            eprintln!("  missing: {line}");
        }
        eprintln!("regenerate the block with `field_budget::report` and paste it back in place.");
        failed = true;
    }
    if unmeasured_rows != 7 {
        eprintln!("the document has {unmeasured_rows} rows reading \"| not measured | not measured\" and the engine generates 7.");
        eprintln!("a row whose result changed is either a measurement nobody made or a constant that moved, and both are worth a red run.");
        failed = true;
    }
    if failed {
        std::process::exit(1);
    }

    println!(
        "the documented report still matches the engine's constants: {} generated lines, {} unmeasured rows.",
        generated.lines().filter(|line| !line.trim().is_empty()).count(),
        unmeasured_rows
    );
}
