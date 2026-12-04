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

// =====================================================================
// Spec 47.2: the five field numbers, in one place.
//
// The spec states five budgets (discovery on a /24, cold start, first preview
// page for a 50-page document, memory, package size per ABI). They are quoted
// here so a measurement harness compares against the spec number instead of a
// number typed at the call site, and so drift shows up as a failing test
// rather than a quietly relaxed budget. Nothing here measures anything: the
// measurement commands are in docs/PERFORMANCE_BUDGET.md, and a number only
// becomes real on a device.
// =====================================================================

/// Discovery budget: 5 s for a full /24 scan (spec 47.2). "Within" includes the bound.
pub const DISCOVERY_BUDGET_MS: u64 = 5_000;
/// Cold start budget: 2 s from launch to first frame (spec 47.2). Inclusive.
pub const APP_OPEN_BUDGET_MS: u64 = 2_000;
/// First preview page budget: 1 s for a 50-page document (spec 47.2). Inclusive.
pub const FIRST_PREVIEW_PAGE_BUDGET_MS: u64 = 1_000;
/// The document size the preview budget is stated for (spec 47.2).
pub const FIRST_PREVIEW_DOCUMENT_PAGES: u32 = 50;
/// Memory budget: less than 300 MB total PSS (spec 47.2). Strict.
pub const MEMORY_BUDGET_MB: u64 = 300;
/// Package size budget: less than 40 MB per ABI (spec 47.2). Strict.
pub const PACKAGE_BUDGET_MB_PER_ABI: u64 = 40;

/// One measurement of each 47.2 target, filled from the device commands in
/// docs/PERFORMANCE_BUDGET.md. A target nobody measured stays `None` and reads
/// as not measured, never as passing.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Spec47Measurement {
    pub discovery_ms: Option<u64>,
    pub app_open_ms: Option<u64>,
    pub first_preview_page_ms: Option<u64>,
    pub memory_mb: Option<u64>,
    pub package_mb_per_abi: Option<u64>,
}

/// What one measured target says against its budget.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BudgetVerdict {
    Met,
    Missed,
    NotMeasured,
}

impl BudgetVerdict {
    pub fn as_str(self) -> &'static str {
        match self {
            BudgetVerdict::Met => "met",
            BudgetVerdict::Missed => "missed",
            BudgetVerdict::NotMeasured => "not_measured",
        }
    }
}

impl Spec47Measurement {
    /// One verdict per spec 47.2 line, in spec order. A `None` target is
    /// NotMeasured: an unmeasured budget is never reported as met.
    pub fn verdicts(&self) -> [(&'static str, BudgetVerdict); 5] {
        [
            ("discovery", within(self.discovery_ms, DISCOVERY_BUDGET_MS)),
            ("app_open", within(self.app_open_ms, APP_OPEN_BUDGET_MS)),
            (
                "first_preview_page",
                within(self.first_preview_page_ms, FIRST_PREVIEW_PAGE_BUDGET_MS),
            ),
            ("memory", under(self.memory_mb, MEMORY_BUDGET_MB)),
            (
                "package_per_abi",
                under(self.package_mb_per_abi, PACKAGE_BUDGET_MB_PER_ABI),
            ),
        ]
    }

    /// True only when all five targets were measured and met: what "47.2
    /// passes on this device" means. Anything unmeasured is not a pass.
    pub fn all_met(&self) -> bool {
        self.verdicts()
            .iter()
            .all(|(_, verdict)| *verdict == BudgetVerdict::Met)
    }
}

/// "Within N" budgets are inclusive: exactly at the bound passes.
fn within(measured: Option<u64>, budget: u64) -> BudgetVerdict {
    match measured {
        None => BudgetVerdict::NotMeasured,
        Some(value) if value <= budget => BudgetVerdict::Met,
        Some(_) => BudgetVerdict::Missed,
    }
}

/// "Less than N" budgets are strict: exactly at the bound misses.
fn under(measured: Option<u64>, budget: u64) -> BudgetVerdict {
    match measured {
        None => BudgetVerdict::NotMeasured,
        Some(value) if value < budget => BudgetVerdict::Met,
        Some(_) => BudgetVerdict::Missed,
    }
}

// =====================================================================
// Spec 47.4: opt-in field logging — schema and writer.
//
// The spec allows exactly two things to leave the device in a field log:
// the protocol version and the per-stage result. Everything else about this
// schema exists to make "no user data, no document content" a structural
// property rather than a promise: every payload field is a closed enum or a
// number, so there is no string a caller can accidentally stuff a file name,
// an IP address, or a page of the document into.
//
// Wiring status: lib.rs compiles this module in every build (`#[allow(dead_code)] mod
// perf_budget;`). Nothing calls the writer yet: the per-stage call sites in discovery/IPP,
// the Kotlin sink (data/FieldLoggingStore.kt) and the Dart toggle (B6) are separate work.
// The code below is written as production code: no test-only imports, no assertions
// outside #[test] fns.
// =====================================================================

/// The protocol family and version a stage ran against. Closed vocabulary on
/// purpose: a free-text protocol string is a channel for user data.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FieldProtocol {
    Ipp10,
    Ipp11,
    Ipp20,
    Raw9100,
    LpdRfc1179,
    SnmpV1,
    SnmpV2c,
    SnmpV3,
    Pjl,
    Escl,
}

impl FieldProtocol {
    pub fn as_str(self) -> &'static str {
        match self {
            FieldProtocol::Ipp10 => "IPP/1.0",
            FieldProtocol::Ipp11 => "IPP/1.1",
            FieldProtocol::Ipp20 => "IPP/2.0",
            FieldProtocol::Raw9100 => "RAW/9100",
            FieldProtocol::LpdRfc1179 => "LPD/RFC1179",
            FieldProtocol::SnmpV1 => "SNMPv1",
            FieldProtocol::SnmpV2c => "SNMPv2c",
            FieldProtocol::SnmpV3 => "SNMPv3",
            FieldProtocol::Pjl => "PJL",
            FieldProtocol::Escl => "eSCL",
        }
    }
}

/// The stages a discovery or print flow reports. Per-stage result is the
/// second half of what the spec permits; extend-only, never renamed, so old
/// logs stay readable.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FieldStage {
    Discovery,
    Identify,
    CapabilityProbe,
    Connect,
    Submit,
    StatusPoll,
    Complete,
    Cancel,
}

impl FieldStage {
    pub fn as_str(self) -> &'static str {
        match self {
            FieldStage::Discovery => "discovery",
            FieldStage::Identify => "identify",
            FieldStage::CapabilityProbe => "capability_probe",
            FieldStage::Connect => "connect",
            FieldStage::Submit => "submit",
            FieldStage::StatusPoll => "status_poll",
            FieldStage::Complete => "complete",
            FieldStage::Cancel => "cancel",
        }
    }
}

/// The outcome of one stage. The error class is a closed vocabulary too: a
/// free-text error message can quote the document, the printer's name the
/// user typed, or network identifiers, none of which may leave the device.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FieldResult {
    Ok,
    Timeout,
    NetworkError,
    AuthRefused,
    ProtocolError,
    PrinterBusy,
    Cancelled,
    Unknown,
}

impl FieldResult {
    pub fn as_str(self) -> &'static str {
        match self {
            FieldResult::Ok => "ok",
            FieldResult::Timeout => "timeout",
            FieldResult::NetworkError => "network_error",
            FieldResult::AuthRefused => "auth_refused",
            FieldResult::ProtocolError => "protocol_error",
            FieldResult::PrinterBusy => "printer_busy",
            FieldResult::Cancelled => "cancelled",
            FieldResult::Unknown => "unknown",
        }
    }
}

/// One field-log record. Every field is a closed enum or a number; there is
/// deliberately no `message`, `detail`, `host`, `job`, or `document` field.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FieldLogRecord {
    pub protocol: FieldProtocol,
    pub stage: FieldStage,
    pub result: FieldResult,
    pub duration_ms: u64,
    /// Wall-clock time the stage ended, unix milliseconds. Timing is the only
    /// non-vocabulary field the spec's purpose (field reliability numbers)
    /// needs.
    pub recorded_at_unix_ms: u64,
}

impl FieldLogRecord {
    /// The exact JSON keys a record may serialize to. The writer and the
    /// tests both use this list, so adding a key here without extending the
    /// spec fails Row47_4FieldLoggingTest.
    pub const ALLOWED_KEYS: [&'static str; 5] =
        ["protocol", "stage", "result", "duration_ms", "recorded_at"];

    /// One JSON line. Built by hand from the closed vocabularies, so the
    /// output can never contain characters needing escape from user input —
    /// there is no user input in it.
    pub fn to_json_line(&self) -> String {
        format!(
            "{{\"protocol\":\"{}\",\"stage\":\"{}\",\"result\":\"{}\",\"duration_ms\":{},\"recorded_at\":{}}}",
            self.protocol.as_str(),
            self.stage.as_str(),
            self.result.as_str(),
            self.duration_ms,
            self.recorded_at_unix_ms
        )
    }
}

/// Appends records as JSON Lines. Construction is the opt-in gate: a writer
/// built with [FieldLogWriter::disabled] drops every record, which is the
/// default until the user turns field logging on in settings (47.4 is
/// opt-in). The sink is supplied by the caller — on Android a file under the
/// app-private directory opened by the Kotlin half; in tests a Vec.
pub struct FieldLogWriter<W: std::io::Write> {
    sink: W,
    enabled: bool,
}

impl<W: std::io::Write> FieldLogWriter<W> {
    pub fn enabled(sink: W) -> Self {
        FieldLogWriter { sink, enabled: true }
    }

    /// The default state. Writes nothing; costs nothing.
    pub fn disabled(sink: W) -> Self {
        FieldLogWriter { sink, enabled: false }
    }

    pub fn is_enabled(&self) -> bool {
        self.enabled
    }

    pub fn record(&mut self, rec: &FieldLogRecord) -> std::io::Result<()> {
        if !self.enabled {
            return Ok(());
        }
        use std::io::Write as _;
        writeln!(self.sink, "{}", rec.to_json_line())
    }
}

#[cfg(test)]
mod row47_4_field_logging_tests {
    use super::*;

    fn sample() -> FieldLogRecord {
        FieldLogRecord {
            protocol: FieldProtocol::Ipp11,
            stage: FieldStage::Submit,
            result: FieldResult::Ok,
            duration_ms: 412,
            recorded_at_unix_ms: 1_733_000_000_000,
        }
    }

    /// The schema carries exactly the permitted keys — protocol version and
    /// per-stage result plus the two numbers their interpretation needs —
    /// and nothing else. A future field carrying a file name, host, or
    /// document fragment fails this test at review, not in the field.
    #[test]
    fn row47_4_record_serializes_only_the_allowed_keys() {
        let line = sample().to_json_line();
        let parsed: serde_json::Value = serde_json::from_str(&line).expect("valid json");
        let obj = parsed.as_object().expect("record is a json object");
        let mut keys: Vec<&str> = obj.keys().map(|k| k.as_str()).collect();
        keys.sort();
        let mut allowed = FieldLogRecord::ALLOWED_KEYS.to_vec();
        allowed.sort();
        assert_eq!(keys, allowed, "field log schema drifted from the 47.4 allowance");
    }

    /// Every serialized value comes from a closed vocabulary or is a number,
    /// so no output line can contain user data or document content. Guard
    /// against a future variant smuggling free text through an existing key.
    #[test]
    fn row47_4_values_stay_inside_the_closed_vocabularies() {
        let protocols = [
            FieldProtocol::Ipp10, FieldProtocol::Ipp11, FieldProtocol::Ipp20,
            FieldProtocol::Raw9100, FieldProtocol::LpdRfc1179, FieldProtocol::SnmpV1,
            FieldProtocol::SnmpV2c, FieldProtocol::SnmpV3, FieldProtocol::Pjl,
            FieldProtocol::Escl,
        ];
        let stages = [
            FieldStage::Discovery, FieldStage::Identify, FieldStage::CapabilityProbe,
            FieldStage::Connect, FieldStage::Submit, FieldStage::StatusPoll,
            FieldStage::Complete, FieldStage::Cancel,
        ];
        let results = [
            FieldResult::Ok, FieldResult::Timeout, FieldResult::NetworkError,
            FieldResult::AuthRefused, FieldResult::ProtocolError, FieldResult::PrinterBusy,
            FieldResult::Cancelled, FieldResult::Unknown,
        ];
        for protocol in protocols {
            for stage in stages {
                for result in results {
                    let rec = FieldLogRecord {
                        protocol, stage, result,
                        duration_ms: 1, recorded_at_unix_ms: 1,
                    };
                    let line = rec.to_json_line();
                    // A line bounded this small cannot hide a document page,
                    // a file name, or a network identifier inside any value.
                    assert!(line.len() <= 160, "record grew past the no-content bound: {line}");
                    assert!(!line.contains("document"), "schema must never name content");
                    assert!(!line.contains("file"), "schema must never name a file");
                }
            }
        }
    }

    /// 47.4 is opt-in: the default writer drops everything.
    #[test]
    fn row47_4_disabled_writer_writes_nothing() {
        let mut sink: Vec<u8> = Vec::new();
        {
            let mut writer = FieldLogWriter::disabled(&mut sink);
            assert!(!writer.is_enabled());
            writer.record(&sample()).expect("dropping a record is not an error");
            writer.record(&sample()).expect("dropping a record is not an error");
        }
        assert!(sink.is_empty(), "opt-out writer emitted bytes");
    }

    /// The enabled writer emits exactly one line per record, parseable,
    /// carrying the protocol version and the stage result the spec asks for.
    #[test]
    fn row47_4_enabled_writer_emits_one_line_per_record() {
        let mut sink: Vec<u8> = Vec::new();
        {
            let mut writer = FieldLogWriter::enabled(&mut sink);
            assert!(writer.is_enabled());
            writer.record(&sample()).expect("write");
            let mut failed = sample();
            failed.result = FieldResult::Timeout;
            failed.stage = FieldStage::StatusPoll;
            writer.record(&failed).expect("write");
        }
        let text = String::from_utf8(sink).expect("utf8");
        let lines: Vec<&str> = text.lines().collect();
        assert_eq!(lines.len(), 2);
        let first: serde_json::Value = serde_json::from_str(lines[0]).expect("line 1 parses");
        assert_eq!(first["protocol"], "IPP/1.1");
        assert_eq!(first["stage"], "submit");
        assert_eq!(first["result"], "ok");
        let second: serde_json::Value = serde_json::from_str(lines[1]).expect("line 2 parses");
        assert_eq!(second["stage"], "status_poll");
        assert_eq!(second["result"], "timeout");
    }
}

#[cfg(test)]
mod row47_2_budget_tests {
    use super::*;

    /// The five numbers are the spec's, not a choice: discovery 5 s on a /24,
    /// app open 2 s, first preview page 1 s for a 50-page document, memory
    /// under 300 MB, package under 40 MB per ABI. Changing any of these means
    /// changing the spec, so the test fails first.
    #[test]
    fn row47_2_the_five_numbers_are_the_spec_numbers() {
        assert_eq!(DISCOVERY_BUDGET_MS, 5_000);
        assert_eq!(APP_OPEN_BUDGET_MS, 2_000);
        assert_eq!(FIRST_PREVIEW_PAGE_BUDGET_MS, 1_000);
        assert_eq!(FIRST_PREVIEW_DOCUMENT_PAGES, 50);
        assert_eq!(MEMORY_BUDGET_MB, 300);
        assert_eq!(PACKAGE_BUDGET_MB_PER_ABI, 40);
    }

    /// One verdict per spec line, in spec order, so a target cannot be dropped
    /// from the report without this failing.
    #[test]
    fn row47_2_verdicts_cover_every_spec_line_in_order() {
        let labels: Vec<&str> = Spec47Measurement::default()
            .verdicts()
            .iter()
            .map(|(label, _)| *label)
            .collect();
        assert_eq!(
            labels,
            vec![
                "discovery",
                "app_open",
                "first_preview_page",
                "memory",
                "package_per_abi"
            ]
        );
    }

    /// An unmeasured target is NotMeasured, never Met: no row passes on silence.
    #[test]
    fn row47_2_unmeasured_targets_are_not_met() {
        let measurement = Spec47Measurement::default();
        for (label, verdict) in measurement.verdicts() {
            assert_eq!(verdict, BudgetVerdict::NotMeasured, "{label} claimed a verdict");
            assert_eq!(verdict.as_str(), "not_measured");
        }
        assert!(!measurement.all_met());
    }

    /// Exactly at a "within" bound passes; one millisecond over misses.
    #[test]
    fn row47_2_within_budgets_are_inclusive() {
        for (budget, label) in [
            (DISCOVERY_BUDGET_MS, "discovery"),
            (APP_OPEN_BUDGET_MS, "app_open"),
            (FIRST_PREVIEW_PAGE_BUDGET_MS, "first_preview_page"),
        ] {
            assert_eq!(within(Some(budget), budget), BudgetVerdict::Met, "{label} at the bound");
            assert_eq!(within(Some(budget + 1), budget), BudgetVerdict::Missed, "{label} over");
        }
    }

    /// "Less than" budgets are strict: exactly at the bound misses.
    #[test]
    fn row47_2_less_than_budgets_are_strict() {
        for (budget, label) in [
            (MEMORY_BUDGET_MB, "memory"),
            (PACKAGE_BUDGET_MB_PER_ABI, "package_per_abi"),
        ] {
            assert_eq!(under(Some(budget - 1), budget), BudgetVerdict::Met, "{label} under");
            assert_eq!(under(Some(budget), budget), BudgetVerdict::Missed, "{label} at the bound");
        }
    }

    /// A device that meets every target, at the limits, passes all five.
    #[test]
    fn row47_2_all_five_met_at_the_limits() {
        let measurement = Spec47Measurement {
            discovery_ms: Some(DISCOVERY_BUDGET_MS),
            app_open_ms: Some(APP_OPEN_BUDGET_MS),
            first_preview_page_ms: Some(FIRST_PREVIEW_PAGE_BUDGET_MS),
            memory_mb: Some(MEMORY_BUDGET_MB - 1),
            package_mb_per_abi: Some(PACKAGE_BUDGET_MB_PER_ABI - 1),
        };
        assert!(measurement.all_met());
        for (label, verdict) in measurement.verdicts() {
            assert_eq!(verdict, BudgetVerdict::Met, "{label} should be met");
        }
    }

    /// One missed target fails the row even when the other four pass.
    #[test]
    fn row47_2_one_miss_fails_the_row() {
        let measurement = Spec47Measurement {
            discovery_ms: Some(DISCOVERY_BUDGET_MS),
            app_open_ms: Some(APP_OPEN_BUDGET_MS),
            first_preview_page_ms: Some(FIRST_PREVIEW_PAGE_BUDGET_MS),
            memory_mb: Some(MEMORY_BUDGET_MB),
            package_mb_per_abi: Some(PACKAGE_BUDGET_MB_PER_ABI - 1),
        };
        assert!(!measurement.all_met());
        assert_eq!(measurement.verdicts()[3].1, BudgetVerdict::Missed);
    }
}
