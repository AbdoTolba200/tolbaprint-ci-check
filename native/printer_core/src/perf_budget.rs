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
