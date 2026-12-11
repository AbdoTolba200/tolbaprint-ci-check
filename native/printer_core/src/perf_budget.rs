//! Spec 47 regression guard for the CPU-bound part of the engine. This is NOT the
//! field budget (discovery in 5 s on a /24, cold start, memory, APK size): those need
//! a device and are tracked in docs/PERFORMANCE_BUDGET.md. Here we only stop the
//! merge/serialize path from becoming accidentally slow. Limits are deliberately
//! loose (CI machines vary); a failure means a real regression, not noise.

use crate::merge::merge_capability_status;
use std::time::Instant;

fn synthetic_snmp() -> String {
    let trays: Vec<String> = (1..=6)
        .map(|i| {
            format!(
                r#"{{"name":"Tray {i}","state":"READY","currentLevel":{},"capacity":250,"mediaName":"A4","mediaType":"plain"}}"#,
                40 + i
            )
        })
        .collect();
    let consumables: Vec<String> = (1..=10)
        .map(|i| format!(r#"{{"name":"Toner {i}","state":"READY","level":{},"maxCapacity":100}}"#, 10 * i))
        .collect();
    let bins = r#"{"name":"Top","state":"READY","maxCapacity":150,"remaining":100}"#;
    format!(
        r#"{{"onlineState":"ONLINE","errorState":"NONE","trays":[{}],"consumables":[{}],"outputTrays":[{}]}}"#,
        trays.join(","),
        consumables.join(","),
        bins
    )
}

#[test]
fn merge_and_serialize_stay_fast() {
    let snmp = synthetic_snmp();
    let runs = 500;
    let start = Instant::now();
    for i in 0..runs {
        let merged = merge_capability_status("{}", &snmp, "{}", &format!("perf-{i}"));
        let json = serde_json::to_string(&merged).expect("serializes");
        assert!(json.contains("\"trays\""));
    }
    let elapsed = start.elapsed();
    let avg_ms = elapsed.as_secs_f64() * 1000.0 / runs as f64;
    eprintln!("perf: merge+serialize avg {:.3} ms over {} runs", avg_ms, runs);
    assert!(avg_ms < 20.0, "merge+serialize averaged {avg_ms:.2} ms (budget 20 ms)");
}

#[test]
fn merge_handles_garbage_inputs_without_panicking_quickly() {
    let start = Instant::now();
    for _ in 0..200 {
        let _ = merge_capability_status("not json", "[1,2,3]", "null", "perf-garbage");
    }
    assert!(start.elapsed().as_millis() < 2_000);
}

/// Row 47.2: this module is a test, not a shipped function. It was compiled into every build behind
/// an `#[allow(dead_code)]` that existed only to silence the fact that nothing called it, and the
/// note above the declaration described a field-log schema that has since been deleted. The gate and
/// the note are what this test holds: drop the gate and a shipping build compiles a module nothing
/// can call; put the schema back in the note and the note is describing something that is not here.
#[test]
fn the_module_is_test_only_and_its_declaration_says_what_it_is() {
    let lib = include_str!("lib.rs");
    assert!(
        lib.contains("#[cfg(test)]\nmod perf_budget;"),
        "perf_budget holds tests only: lib.rs must declare it `#[cfg(test)] mod perf_budget;`"
    );
    assert!(
        !lib.contains("#[allow(dead_code)]\nmod perf_budget;"),
        "the allow that hid a module nothing calls is back; gate the module instead"
    );
    let declared = lib.find("mod perf_budget;").expect("perf_budget is declared in lib.rs");
    // The whole comment block above the declaration, not a fixed number of lines: a note that grows
    // must still be about this module.
    let mut note_lines: Vec<&str> = Vec::new();
    for line in lib[..declared].lines().rev() {
        let trimmed = line.trim_start();
        if trimmed.starts_with("#[") {
            continue; // attributes sit between the note and the declaration
        }
        if trimmed.starts_with("//") {
            note_lines.push(line);
        } else {
            break;
        }
    }
    let note = note_lines.join("\n");
    assert!(
        !note.contains("Compiled in all builds"),
        "the note above the declaration claims the module ships, which is the claim the gate makes \
         false: {note:?}"
    );
}
