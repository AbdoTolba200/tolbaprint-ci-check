use crate::capabilities::models::{finishing_option_from_enum, finishing_option_name};
use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct MergedTray {
    pub source: String,
    pub state: String,
    pub level_percent: i32,
    pub source_protocol: String,
    /// Paper loaded in this tray as the printer names it (SNMP prtInputMediaName). Empty = not reported.
    pub media_name: String,
    /// Paper type loaded (SNMP prtInputMediaType). Empty = not reported.
    pub media_type: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct MergedOutputTray {
    pub name: String,
    /// READY, NEAR_FULL, FULL, UNKNOWN or NOT_REPORTED. Never FULL without a reported zero.
    pub state: String,
    /// Free space percent; -1 when capacity or remaining is not reported.
    pub free_percent: i32,
    pub source_protocol: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct MergedConsumable {
    pub name: String,
    pub state: String,
    pub level_percent: i32,
    pub source_protocol: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct CapabilityModel {
    pub copies_supported: String,
    pub paper_sizes: Vec<String>,
    pub trays: Vec<String>,
    pub duplex_modes: Vec<String>,
    pub color_modes: Vec<String>,
    pub quality_modes: Vec<String>,
    pub media_types: Vec<String>,
    /// 6.28-6.33 / spec 355-363: the finishing operations the printer itself reported
    /// (`finishings-supported`, RFC 8011 5.2.6 enums) under the app's own names, lowercase
    /// ("staple", "punch", "booklet"...). Empty means the printer reported no finishing, which is
    /// "not reported", never "this device cannot finish".
    #[serde(default)]
    pub finishing_options: Vec<String>,
    /// The printer's own default media (IPP media-default), exactly as it answered. Empty when
    /// the printer did not report one; empty is "not reported", never "pick a supported size".
    pub media_default: String,
    /// The same default in IPP's collection form (media-col-default) when the printer answered
    /// with one. Empty when it could not be read, which stays unreported.
    pub media_col_default: String,
    pub capability_truth: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct MergedCapabilityStatusResult {
    pub ok: bool,
    pub classification: String,
    pub reason: String,
    pub trace_request_id: String,
    pub online_truth: String,
    /// Spec 4.4 current operation: what the printer's own IPP `printer-state` said it is
    /// doing - "idle", "printing", "stopped" - or NOT_REPORTED when IPP did not say.
    /// SNMP's collapsed state is deliberately not used here: hrPrinterStatus 5 is warm-up,
    /// and calling that printing would be an invented value.
    #[serde(default)]
    pub current_operation: String,
    pub reachability_truth: String,
    pub consumables_truth: String,
    pub tray_truth: String,
    pub paper_truth: String,
    pub error_truth: String,
    pub capability_truth: String,
    pub capabilities: CapabilityModel,
    pub trays: Vec<MergedTray>,
    pub output_trays: Vec<MergedOutputTray>,
    pub consumables: Vec<MergedConsumable>,
    pub errors: Vec<String>,
    pub recommendations: Vec<String>,
    pub diagnostics: Vec<String>,
}

pub fn merge_capability_status(
    ipp_result_json: &str,
    snmp_result_json: &str,
    pjl_result_json: &str,
    trace_request_id: &str,
) -> MergedCapabilityStatusResult {
    let mut diagnostics = Vec::new();
    let ipp = parse_json_or_note(ipp_result_json, "IPP", &mut diagnostics);
    let snmp = parse_json_or_note(snmp_result_json, "SNMP", &mut diagnostics);
    let pjl = parse_json_or_note(pjl_result_json, "PJL", &mut diagnostics);

    let ipp_attributes = extract_ipp_attributes(&ipp);

    let copies_values = values_of(&ipp_attributes, "copies-supported");
    let paper_sizes = values_of(&ipp_attributes, "media-supported");
    let tray_names = values_of(&ipp_attributes, "media-source-supported");
    let duplex_modes = values_of(&ipp_attributes, "sides-supported");
    let color_modes = values_of(&ipp_attributes, "print-color-mode-supported");
    let quality_modes = values_of(&ipp_attributes, "print-quality-supported");
    let media_types = values_of(&ipp_attributes, "media-type-supported");
    let finishing_options = finishing_options_of(&ipp_attributes);
    // The printer's own default media. Empty means it did not report one: that stays
    // NOT_REPORTED and is never filled in with a supported size.
    let media_default = first_of(&ipp_attributes, "media-default");
    let media_col_default = first_of(&ipp_attributes, "media-col-default");

    let ipp_printer_state = first_of(&ipp_attributes, "printer-state");
    let ipp_state_reasons = values_of(&ipp_attributes, "printer-state-reasons");
    let ipp_accepting = first_of(&ipp_attributes, "printer-is-accepting-jobs");

    if !copies_values.is_empty() {
        diagnostics.push(format!("IPP copies-supported={}", copies_values.join(",")));
    }
    if !paper_sizes.is_empty() {
        diagnostics.push(format!("IPP media-supported count={}", paper_sizes.len()));
    }

    let snmp_online = snmp
        .get("onlineState")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_string();
    let snmp_error = snmp
        .get("errorState")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_string();

    let snmp_trays = parse_snmp_trays(&snmp);
    let snmp_consumables = parse_snmp_consumables(&snmp);

    let mut trays = Vec::new();
    trays.extend(snmp_trays);
    if trays.is_empty() {
        for tray in &tray_names {
            trays.push(MergedTray {
                source: tray.clone(),
                state: "NOT_REPORTED".to_string(),
                level_percent: -1,
                source_protocol: "IPP".to_string(),
                media_name: String::new(),
                media_type: String::new(),
            });
        }
    }
    let output_trays = parse_snmp_output_trays(&snmp);

    let mut consumables = Vec::new();
    consumables.extend(snmp_consumables);

    let pjl_identity = pjl
        .get("identity")
        .and_then(Value::as_str)
        .unwrap_or_default();
    if !pjl_identity.is_empty() {
        diagnostics.push(format!("PJL identity={}", pjl_identity));
    }

    let online_truth = derive_online_truth(
        &ipp_printer_state,
        &ipp_state_reasons,
        &snmp_online,
        &ipp_accepting,
    );
    let current_operation = derive_current_operation(&ipp_printer_state);
    let tray_truth = derive_tray_truth(&trays);
    let consumables_truth = derive_consumable_truth(&consumables);
    let error_truth = derive_error_truth(&ipp_state_reasons, &snmp_error);
    let paper_truth = derive_paper_truth(&tray_truth);

    let capability_truth = if !paper_sizes.is_empty()
        || !tray_names.is_empty()
        || !duplex_modes.is_empty()
        || !color_modes.is_empty()
        || !quality_modes.is_empty()
        || !media_types.is_empty()
        || !finishing_options.is_empty()
    {
        "AVAILABLE".to_string()
    } else if !copies_values.is_empty() {
        "LIMITED".to_string()
    } else {
        "NOT_REPORTED".to_string()
    };

    let copies_supported = if copies_values.is_empty() {
        "NOT_REPORTED".to_string()
    } else {
        copies_values.join(",")
    };

    let reachability_truth = if ipp.get("ok").and_then(Value::as_bool).unwrap_or(false)
        || snmp.get("ok").and_then(Value::as_bool).unwrap_or(false)
        || pjl.get("ok").and_then(Value::as_bool).unwrap_or(false)
    {
        "REACHABLE".to_string()
    } else if ipp.get("classification").and_then(Value::as_str) == Some("Limited")
        || snmp.get("classification").and_then(Value::as_str) == Some("Limited")
    {
        "LIMITED".to_string()
    } else if ipp.is_null() && snmp.is_null() && pjl.is_null() {
        "NOT_REPORTED".to_string()
    } else {
        "UNKNOWN".to_string()
    };

    let mut errors = Vec::new();
    for reason in ipp_state_reasons {
        if !reason.is_empty() && !reason.eq_ignore_ascii_case("none") {
            errors.push(reason);
        }
    }
    if !snmp_error.is_empty()
        && !snmp_error.eq_ignore_ascii_case("NONE")
        && !snmp_error.eq_ignore_ascii_case("NOT_REPORTED")
    {
        errors.push(format!("SNMP: {}", snmp_error));
    }
    errors.sort();
    errors.dedup();

    let mut recommendations = Vec::new();
    if tray_truth == "LOW" || tray_truth == "EMPTY" {
        recommendations.push("Inspect and refill tray before submission.".to_string());
    }
    if consumables_truth == "LOW" || consumables_truth == "EMPTY" {
        recommendations.push("Replace or refill consumables to prevent print defects.".to_string());
    }
    if reachability_truth == "LIMITED" {
        recommendations.push(
            "Endpoint is partially reachable; verify host/port/path and protocol hints."
                .to_string(),
        );
    }
    if pjl_identity.is_empty() {
        recommendations
            .push("PJL identity unavailable; keep device-query as optional.".to_string());
    }

    let classification = if reachability_truth == "REACHABLE" {
        "Reachable"
    } else if reachability_truth == "LIMITED" {
        "Limited"
    } else {
        "Unknown"
    }
    .to_string();

    let reason = if classification == "Reachable" {
        "Merged status/capabilities from protocol probes.".to_string()
    } else {
        "Protocol probes did not expose full capability/status metadata.".to_string()
    };

    MergedCapabilityStatusResult {
        ok: classification == "Reachable",
        classification,
        reason,
        trace_request_id: trace_request_id.to_string(),
        online_truth,
        current_operation,
        reachability_truth,
        consumables_truth,
        tray_truth: tray_truth.clone(),
        paper_truth,
        error_truth,
        capability_truth: capability_truth.clone(),
        capabilities: CapabilityModel {
            copies_supported,
            paper_sizes: uniq(paper_sizes),
            trays: uniq(tray_names),
            duplex_modes: uniq(duplex_modes),
            color_modes: uniq(color_modes),
            quality_modes: uniq(quality_modes),
            media_types: uniq(media_types),
            finishing_options,
            media_default,
            media_col_default,
            capability_truth,
        },
        trays,
        output_trays,
        consumables,
        errors,
        recommendations,
        diagnostics,
    }
}

fn parse_json_or_note(raw: &str, source: &str, diagnostics: &mut Vec<String>) -> Value {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        // The protocol did not run; that is not a parse failure.
        return Value::Null;
    }
    match serde_json::from_str::<Value>(trimmed) {
        Ok(value) => value,
        Err(error) => {
            diagnostics.push(format!("{} JSON parse failed: {}", source, error));
            Value::Null
        }
    }
}

fn extract_ipp_attributes(root: &Value) -> Vec<(String, String)> {
    let mut out = Vec::new();
    if let Some(items) = root.get("attributes").and_then(Value::as_array) {
        for item in items {
            let name = item
                .get("name")
                .and_then(Value::as_str)
                .unwrap_or_default()
                .trim()
                .to_ascii_lowercase();
            let value = item
                .get("value")
                .and_then(Value::as_str)
                .unwrap_or_default()
                .trim()
                .to_string();
            if !name.is_empty() {
                out.push((name, value));
            }
        }
    }
    out
}

fn values_of(attrs: &[(String, String)], key: &str) -> Vec<String> {
    attrs
        .iter()
        .filter(|(name, _)| name == key)
        .map(|(_, value)| value.clone())
        .filter(|value| !value.is_empty())
        .collect()
}

fn first_of(attrs: &[(String, String)], key: &str) -> String {
    attrs
        .iter()
        .find(|(name, _)| name == key)
        .map(|(_, value)| value.clone())
        .unwrap_or_default()
}

/// The finishing operations `finishings-supported` names, under this app's own names.
///
/// The attribute is a set of RFC 8011 5.2.6 enums, not keywords, so each value goes through the same
/// table the request writer uses ([`finishing_option_from_enum`]) and then through the one naming
/// function ([`finishing_option_name`]) the payload and the decision layer compare against. 3
/// ("none") and every enum this app does not model are dropped, exactly as the capability extractor
/// drops them: an unmodelled enum is not a finishing the app can ask a printer for.
fn finishing_options_of(attrs: &[(String, String)]) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for raw in values_of(attrs, "finishings-supported") {
        for token in raw.split(|c: char| c == ',' || c == ';' || c == '|' || c == ' ') {
            let Ok(value) = token.trim().parse::<i32>() else {
                continue;
            };
            let Some(option) = finishing_option_from_enum(value) else {
                continue;
            };
            let name = finishing_option_name(&option).to_string();
            if !out.contains(&name) {
                out.push(name);
            }
        }
    }
    out
}

fn parse_snmp_trays(snmp: &Value) -> Vec<MergedTray> {
    let mut out = Vec::new();
    if let Some(items) = snmp.get("trays").and_then(Value::as_array) {
        for item in items {
            let source = item
                .get("name")
                .and_then(Value::as_str)
                .map(|s| s.to_string())
                .unwrap_or_else(|| "Unknown Tray".to_string());
            let state = item
                .get("state")
                .and_then(Value::as_str)
                .unwrap_or("NOT_REPORTED")
                .to_uppercase();
            let level = item
                .get("currentLevel")
                .and_then(Value::as_i64)
                .unwrap_or(-1) as i32;
            let capacity = item.get("capacity").and_then(Value::as_i64).unwrap_or(-1) as i32;
            let percent = if level >= 0 && capacity > 0 {
                ((level as f64 / capacity as f64) * 100.0).round() as i32
            } else if level == 0 {
                0
            } else {
                -1
            };
            let media_name = item
                .get("mediaName")
                .and_then(Value::as_str)
                .map(|s| s.trim().to_string())
                .unwrap_or_default();
            out.push(MergedTray {
                source,
                state,
                level_percent: percent,
                source_protocol: "SNMP".to_string(),
                media_name,
                media_type: item
                    .get("mediaType")
                    .and_then(Value::as_str)
                    .map(|s| s.trim().to_string())
                    .unwrap_or_default(),
            });
        }
    }
    out
}

fn parse_snmp_output_trays(snmp: &Value) -> Vec<MergedOutputTray> {
    let mut out = Vec::new();
    if let Some(items) = snmp.get("outputTrays").and_then(Value::as_array) {
        for item in items {
            let name = item
                .get("name")
                .and_then(Value::as_str)
                .unwrap_or("Output")
                .to_string();
            let state = item
                .get("state")
                .and_then(Value::as_str)
                .unwrap_or("NOT_REPORTED")
                .to_uppercase();
            let max = item.get("maxCapacity").and_then(Value::as_i64).unwrap_or(-1);
            let remaining = item.get("remaining").and_then(Value::as_i64).unwrap_or(-1);
            let free_percent = if max > 0 && remaining >= 0 {
                (((remaining as f64 / max as f64) * 100.0).round() as i32).min(100)
            } else {
                -1
            };
            out.push(MergedOutputTray {
                name,
                state,
                free_percent,
                source_protocol: "SNMP".to_string(),
            });
        }
    }
    out
}

fn parse_snmp_consumables(snmp: &Value) -> Vec<MergedConsumable> {
    let mut out = Vec::new();
    if let Some(items) = snmp.get("consumables").and_then(Value::as_array) {
        for item in items {
            let name = item
                .get("name")
                .and_then(Value::as_str)
                .map(|s| s.to_string())
                .unwrap_or_else(|| "Supply".to_string());
            let state = item
                .get("state")
                .and_then(Value::as_str)
                .unwrap_or("NOT_REPORTED")
                .to_uppercase();
            let level = item.get("level").and_then(Value::as_i64).unwrap_or(-1) as i32;
            let max_capacity = item
                .get("maxCapacity")
                .and_then(Value::as_i64)
                .unwrap_or(-1) as i32;
            let percent = if level >= 0 && max_capacity > 0 {
                ((level as f64 / max_capacity as f64) * 100.0).round() as i32
            } else if level == 0 {
                // The printer said zero. Without a maximum that is still empty, not
                // "not reported" (-1): a zero needs no capacity to mean zero.
                0
            } else {
                -1
            };
            out.push(MergedConsumable {
                name,
                state,
                level_percent: percent,
                source_protocol: "SNMP".to_string(),
            });
        }
    }
    out
}

/// Spec 4.4 current operation, from the printer's own IPP `printer-state` enum
/// (RFC 8011 4.4.11): 3 idle, 4 processing, 5 stopped. The device's keywords are accepted
/// too, because a simulator or a device may answer with the name. Anything else is
/// NOT_REPORTED: an unread state is never called idle.
fn derive_current_operation(ipp_state: &str) -> String {
    let token = ipp_state.trim().to_ascii_lowercase();
    if token == "3" || token == "idle" {
        return "idle".to_string();
    }
    if token == "4" || token == "processing" {
        return "printing".to_string();
    }
    if token == "5" || token == "stopped" {
        return "stopped".to_string();
    }
    "NOT_REPORTED".to_string()
}

fn derive_online_truth(
    ipp_state: &str,
    ipp_reasons: &[String],
    snmp_online: &str,
    accepting_jobs: &str,
) -> String {
    let token = ipp_state.trim().to_ascii_lowercase();
    // The printer answered IPP, so it is reachable, but its own state reasons
    // may still say something is offline. ONLINE would contradict the printer,
    // so an idle or busy state with an offline reason is DEGRADED: reachability
    // is verified, health is not.
    let offline_reason = ipp_reasons
        .iter()
        .any(|reason| reason.to_ascii_lowercase().contains("offline"));
    if token == "3" || token.contains("idle") {
        return if offline_reason {
            "DEGRADED"
        } else {
            "ONLINE"
        }
        .to_string();
    }
    if token == "4" || token.contains("processing") || token.contains("print") {
        return if offline_reason {
            "DEGRADED"
        } else {
            "BUSY"
        }
        .to_string();
    }
    if token == "5" || token.contains("stopped") {
        return "DEGRADED".to_string();
    }
    if offline_reason {
        return "OFFLINE".to_string();
    }
    if accepting_jobs.eq_ignore_ascii_case("false") {
        return "DEGRADED".to_string();
    }

    let snmp_token = snmp_online.trim().to_ascii_uppercase();
    if matches!(
        snmp_token.as_str(),
        "ONLINE" | "BUSY" | "OFFLINE" | "DEGRADED" | "UNKNOWN" | "NOT_REPORTED"
    ) {
        return snmp_token;
    }

    "NOT_REPORTED".to_string()
}

fn derive_tray_truth(trays: &[MergedTray]) -> String {
    if trays.is_empty() {
        return "NOT_REPORTED".to_string();
    }
    if trays
        .iter()
        .any(|tray| tray.state == "JAMMED" || tray.state == "OPEN")
    {
        return "JAMMED".to_string();
    }
    if trays.iter().all(|tray| tray.state == "UNSUPPORTED") {
        return "UNSUPPORTED".to_string();
    }
    // Paper counts as present above 15%: LOW is <= 15 inclusive everywhere. The spec states
    // no number; 15 is our choice, matching the Kotlin side.
    // A printer-level "out of paper" claim requires that no tray holds paper;
    // one empty bypass tray next to a full tray must not report EMPTY.
    let has_reported_paper = trays
        .iter()
        .any(|tray| tray.state == "READY" || tray.level_percent > 15);
    if has_reported_paper {
        return "READY".to_string();
    }
    let has_some_paper = trays
        .iter()
        .any(|tray| tray.level_percent > 0 || tray.state == "LOW");
    if has_some_paper {
        return "LOW".to_string();
    }
    let has_empty = trays.iter().any(|tray| tray.state == "EMPTY");
    if has_empty {
        // Some tray is confirmed empty, but unverified trays may still hold
        // paper; only claim EMPTY when every tray was definitively assessed.
        let has_unverified = trays.iter().any(|tray| {
            tray.state == "UNKNOWN" || tray.state == "NOT_REPORTED" || tray.state == "UNSUPPORTED"
        });
        if has_unverified {
            return "UNKNOWN".to_string();
        }
        return "EMPTY".to_string();
    }
    if trays.iter().any(|tray| tray.state == "LOW") {
        return "LOW".to_string();
    }
    "UNKNOWN".to_string()
}

// Waste containers, drums, fusers and maintenance kits legitimately sit at
// zero/low levels; they must not drive the printer-level ink/toner verdict.
fn is_printing_supply(name: &str) -> bool {
    let token = name.to_ascii_lowercase();
    !(token.contains("waste")
        || token.contains("drum")
        || token.contains("maintenance")
        || token.contains("fuser")
        || token.contains("belt")
        || token.contains("clean")
        || token.contains("kit"))
}

fn derive_consumable_truth(consumables: &[MergedConsumable]) -> String {
    if consumables.is_empty() {
        return "NOT_REPORTED".to_string();
    }
    if consumables.iter().all(|item| item.state == "UNSUPPORTED") {
        return "UNSUPPORTED".to_string();
    }
    let printing_supplies: Vec<&MergedConsumable> = consumables
        .iter()
        .filter(|item| is_printing_supply(&item.name))
        .collect();
    if printing_supplies.is_empty() {
        return "UNKNOWN".to_string();
    }
    if printing_supplies
        .iter()
        .any(|item| item.state == "EMPTY" || item.level_percent == 0)
    {
        return "EMPTY".to_string();
    }
    if printing_supplies
        .iter()
        .any(|item| item.state == "LOW" || (1..=15).contains(&item.level_percent))
    {
        return "LOW".to_string();
    }
    if printing_supplies.iter().any(|item| item.state == "OK") {
        return "OK".to_string();
    }
    "UNKNOWN".to_string()
}

fn derive_error_truth(ipp_reasons: &[String], snmp_error: &str) -> String {
    if ipp_reasons.iter().any(|reason| {
        let token = reason.to_ascii_lowercase();
        token.contains("error") || token.contains("jam") || token.contains("door-open")
    }) {
        return "ERROR".to_string();
    }
    let snmp = snmp_error.to_ascii_uppercase();
    if snmp == "ERROR" {
        return "ERROR".to_string();
    }
    if snmp == "WARNING" {
        return "WARNING".to_string();
    }
    if snmp == "NONE" {
        return "NONE".to_string();
    }
    if ipp_reasons
        .iter()
        .any(|reason| reason.to_ascii_lowercase().contains("warning"))
    {
        return "WARNING".to_string();
    }
    "NOT_REPORTED".to_string()
}

fn derive_paper_truth(tray_truth: &str) -> String {
    match tray_truth {
        "EMPTY" => "EMPTY",
        "LOW" => "LOW",
        "JAMMED" => "JAMMED",
        "READY" => "READY",
        "UNSUPPORTED" => "UNSUPPORTED",
        "NOT_REPORTED" => "NOT_REPORTED",
        _ => "UNKNOWN",
    }
    .to_string()
}

fn uniq(items: Vec<String>) -> Vec<String> {
    let mut out: Vec<String> = items
        .into_iter()
        .map(|v| v.trim().to_string())
        .filter(|v| !v.is_empty())
        .collect();
    out.sort();
    out.dedup();
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tray(state: &str, level_percent: i32) -> MergedTray {
        MergedTray {
            source: "Tray 1".to_string(),
            state: state.to_string(),
            level_percent,
            source_protocol: "SNMP".to_string(),
            media_name: String::new(),
            media_type: String::new(),
        }
    }

    fn consumable(name: &str, state: &str, level_percent: i32) -> MergedConsumable {
        MergedConsumable {
            name: name.to_string(),
            state: state.to_string(),
            level_percent,
            source_protocol: "SNMP".to_string(),
        }
    }

    #[test]
    fn tray_media_type_is_carried_through() {
        let snmp = serde_json::json!({"trays": [
            {"name": "Tray 1", "state": "READY", "currentLevel": 50, "capacity": 100,
             "mediaName": "A4", "mediaType": " photo "},
            {"name": "Tray 2", "state": "READY"}
        ]});
        let trays = parse_snmp_trays(&snmp);
        assert_eq!(trays[0].media_type, "photo");
        assert_eq!(trays[1].media_type, "");
    }

    #[test]
    fn output_tray_parsing_keeps_state_and_computes_free_percent() {
        let snmp = serde_json::json!({"outputTrays": [
            {"name": "Top bin", "state": "full", "maxCapacity": 150, "remaining": 0},
            {"name": "Rear", "state": "READY", "maxCapacity": 200, "remaining": 100},
            {"name": "Side", "state": "UNKNOWN", "maxCapacity": -1, "remaining": -2}
        ]});
        let bins = parse_snmp_output_trays(&snmp);
        assert_eq!(bins.len(), 3);
        assert_eq!((bins[0].state.as_str(), bins[0].free_percent), ("FULL", 0));
        assert_eq!(bins[1].free_percent, 50);
        assert_eq!(bins[2].free_percent, -1);
        assert!(parse_snmp_output_trays(&serde_json::Value::Null).is_empty());
    }

    #[test]
    fn empty_bypass_tray_does_not_report_printer_empty() {
        let trays = vec![tray("EMPTY", 0), tray("READY", 80)];
        assert_eq!(derive_tray_truth(&trays), "READY");
    }

    #[test]
    fn all_trays_empty_reports_empty() {
        let trays = vec![tray("EMPTY", 0), tray("EMPTY", -1)];
        assert_eq!(derive_tray_truth(&trays), "EMPTY");
    }

    #[test]
    fn empty_tray_plus_unverified_tray_is_unknown_not_empty() {
        let trays = vec![tray("EMPTY", 0), tray("UNKNOWN", -1)];
        assert_eq!(derive_tray_truth(&trays), "UNKNOWN");
        let trays2 = vec![tray("EMPTY", 0), tray("NOT_REPORTED", -1)];
        assert_eq!(derive_tray_truth(&trays2), "UNKNOWN");
    }

    #[test]
    fn unknown_tray_states_do_not_become_empty() {
        let trays = vec![tray("UNKNOWN", -1), tray("NOT_REPORTED", -1)];
        assert_eq!(derive_tray_truth(&trays), "UNKNOWN");
    }

    /// Area E (spec 31.11), written, not compiled, not run: a tray not marked READY is
    /// low at 14 and 15 and holds paper at 16.
    #[test]
    fn tray_paper_present_only_above_fifteen_percent() {
        assert_eq!(derive_tray_truth(&[tray("UNKNOWN", 14)]), "LOW");
        assert_eq!(derive_tray_truth(&[tray("UNKNOWN", 15)]), "LOW");
        assert_eq!(derive_tray_truth(&[tray("UNKNOWN", 16)]), "READY");
    }

    #[test]
    fn low_tray_with_paper_reports_low_not_empty() {
        let trays = vec![tray("LOW", 8)];
        assert_eq!(derive_tray_truth(&trays), "LOW");
    }

    #[test]
    fn jammed_tray_wins_over_paper_present() {
        let trays = vec![tray("JAMMED", 60), tray("READY", 80)];
        assert_eq!(derive_tray_truth(&trays), "JAMMED");
    }

    #[test]
    fn no_trays_is_not_reported() {
        assert_eq!(derive_tray_truth(&[]), "NOT_REPORTED");
    }

    #[test]
    fn waste_toner_at_zero_does_not_empty_printer_ink() {
        let supplies = vec![
            consumable("Waste Toner Container", "EMPTY", 0),
            consumable("Black Toner", "OK", 70),
        ];
        assert_eq!(derive_consumable_truth(&supplies), "OK");
    }

    #[test]
    fn maintenance_kit_low_does_not_low_printer_ink() {
        let supplies = vec![
            consumable("Maintenance Kit", "LOW", 5),
            consumable("Cyan", "OK", 40),
        ];
        assert_eq!(derive_consumable_truth(&supplies), "OK");
    }

    #[test]
    fn real_empty_toner_still_reports_empty() {
        let supplies = vec![
            consumable("Black Toner Cartridge", "EMPTY", 0),
            consumable("Cyan", "OK", 40),
        ];
        assert_eq!(derive_consumable_truth(&supplies), "EMPTY");
    }

    #[test]
    fn only_waste_supplies_report_unknown() {
        let supplies = vec![consumable("Waste Toner Box", "EMPTY", 0)];
        assert_eq!(derive_consumable_truth(&supplies), "UNKNOWN");
    }

    #[test]
    fn unknown_level_zero_percent_is_treated_as_empty_for_printing_supply() {
        // level_percent==0 on a real cartridge is confirmed empty, not unknown.
        let supplies = vec![consumable("Black Toner", "UNKNOWN", 0)];
        assert_eq!(derive_consumable_truth(&supplies), "EMPTY");
    }

    /// Area E (spec 31.11), written, not compiled, not run.
    #[test]
    fn reported_zero_without_a_maximum_stays_zero_and_empty() {
        let snmp = serde_json::json!({"consumables": [
            {"name": "Black Toner", "state": "EMPTY", "level": 0, "maxCapacity": -1},
            {"name": "Cyan Toner", "state": "UNKNOWN", "level": -2, "maxCapacity": -1}
        ]});
        let items = parse_snmp_consumables(&snmp);
        assert_eq!(items[0].level_percent, 0, "a reported zero is not -1");
        assert_eq!(items[1].level_percent, -1, "-2 stays not reported");
        assert_eq!(derive_consumable_truth(&items), "EMPTY");
        let tray = serde_json::json!({"trays": [
            {"name": "Tray 1", "state": "EMPTY", "currentLevel": 0, "capacity": -1}
        ]});
        assert_eq!(parse_snmp_trays(&tray)[0].level_percent, 0);
    }

    /// Area E (spec 31.11): the merged verdict uses the same 15% line as snmp.rs.
    #[test]
    fn low_verdict_uses_fifteen_percent() {
        assert_eq!(derive_consumable_truth(&[consumable("Black Toner", "OK", 15)]), "LOW");
        assert_eq!(derive_consumable_truth(&[consumable("Black Toner", "OK", 16)]), "OK");
    }

    #[test]
    fn no_supplies_is_not_reported() {
        assert_eq!(derive_consumable_truth(&[]), "NOT_REPORTED");
    }

    #[test]
    fn unparsable_protocol_json_is_reported_in_diagnostics() {
        // Invalid JSON used to look exactly like "not reported"; it is now
        // visible in diagnostics while the merged result stays usable.
        let merged = merge_capability_status("{\"attributes\": [", "", "", "trace-bad-json");
        assert!(merged
            .diagnostics
            .iter()
            .any(|entry| entry.contains("IPP JSON parse failed")));

        // An empty payload means the protocol did not run, not a failure.
        let skipped = merge_capability_status("", "", "", "trace-skipped");
        assert!(!skipped
            .diagnostics
            .iter()
            .any(|entry| entry.contains("JSON parse failed")));
    }

    #[test]
    fn offline_reason_outranks_idle_and_busy() {
        let reasons = vec!["offline-report".to_string()];
        assert_eq!(derive_online_truth("3", &reasons, "", "true"), "DEGRADED");
        assert_eq!(derive_online_truth("idle", &reasons, "", "true"), "DEGRADED");
        assert_eq!(derive_online_truth("4", &reasons, "", "true"), "DEGRADED");
        // Without an offline reason the existing answers stand.
        assert_eq!(derive_online_truth("3", &[], "", "true"), "ONLINE");
        assert_eq!(derive_online_truth("4", &[], "", "true"), "BUSY");
        // A reason on its own still reports OFFLINE.
        assert_eq!(derive_online_truth("", &reasons, "", "true"), "OFFLINE");
    }

    fn reasons(words: &[&str]) -> Vec<String> {
        words.iter().map(|word| word.to_string()).collect()
    }

    /// Catches: derive_error_truth losing an input, or answering NOT_REPORTED when the device did
    /// say something. Each of the three inputs alone, including the case-only forms the function
    /// relies on (it lowercases IPP reasons and uppercases the SNMP word).
    #[test]
    fn error_truth_reads_each_input_alone() {
        assert_eq!(derive_error_truth(&reasons(&["media-jam"]), ""), "ERROR");
        assert_eq!(derive_error_truth(&reasons(&["cover-door-open"]), ""), "ERROR");
        assert_eq!(derive_error_truth(&reasons(&["JAM"]), ""), "ERROR");
        assert_eq!(derive_error_truth(&[], "ERROR"), "ERROR");
        assert_eq!(derive_error_truth(&[], "WARNING"), "WARNING");
        assert_eq!(derive_error_truth(&[], "NONE"), "NONE");
        assert_eq!(derive_error_truth(&reasons(&["toner-low-warning"]), ""), "WARNING");
        assert_eq!(derive_error_truth(&[], ""), "NOT_REPORTED");
        assert_eq!(derive_error_truth(&reasons(&["idle"]), ""), "NOT_REPORTED");
    }

    /// Catches: the precedence between the two protocols changing silently. IPP and SNMP arrive in
    /// the same merge call from different sources, so they can disagree, and which one wins is the
    /// whole content of this function.
    ///
    /// The order the tree implements, and why each step is defensible:
    ///   1. An IPP reason naming a fault (error, jam, door-open) beats everything, including an SNMP
    ///      NONE: the printer is telling us about a jam while the other protocol says nothing is
    ///      wrong, and a jam is a thing that happened, not a claim to average out.
    ///   2. SNMP ERROR, then SNMP WARNING, then SNMP NONE: SNMP states its error status outright,
    ///      so its word outranks an IPP reason that only matched "warning" as a token.
    ///   3. An IPP warning token, only when SNMP said nothing usable.
    /// The third line is the surprising one and it is pinned here on purpose: an IPP "warning" reason
    /// with SNMP NONE answers NONE, because SNMP's explicit NONE is a device statement and the IPP
    /// token is a weaker signal. If that is ever judged wrong, this test is where it changes.
    #[test]
    fn error_truth_precedence_when_the_two_protocols_disagree() {
        // IPP fault outranks every SNMP word.
        for snmp in ["ERROR", "WARNING", "NONE", ""] {
            assert_eq!(
                derive_error_truth(&reasons(&["media-jam"]), snmp),
                "ERROR",
                "an IPP jam must survive an SNMP word of {snmp:?}"
            );
        }
        // SNMP's own error outranks an IPP warning token.
        assert_eq!(
            derive_error_truth(&reasons(&["toner-low-warning"]), "ERROR"),
            "ERROR"
        );
        // SNMP WARNING outranks an IPP warning token.
        assert_eq!(
            derive_error_truth(&reasons(&["toner-low-warning"]), "WARNING"),
            "WARNING"
        );
        // And SNMP NONE outranks an IPP warning token - the pinned surprise.
        assert_eq!(
            derive_error_truth(&reasons(&["toner-low-warning"]), "NONE"),
            "NONE"
        );
        // With no IPP reason at all, the SNMP word is the answer.
        assert_eq!(derive_error_truth(&[], "WARNING"), "WARNING");
    }

    #[test]
    fn media_type_support_alone_counts_as_capability_available() {
        // A printer that only reported media-type-supported still described
        // what it can load, so it is not NOT_REPORTED.
        let ipp = serde_json::json!({"attributes": [
            {"name": "media-type-supported", "value": "stationery"}
        ]})
        .to_string();
        let merged = merge_capability_status(&ipp, "", "", "trace-media-type");
        assert_eq!(merged.capability_truth, "AVAILABLE");

        // Nothing reported at all stays NOT_REPORTED.
        let empty = merge_capability_status("", "", "", "trace-empty");
        assert_eq!(empty.capability_truth, "NOT_REPORTED");
    }

    /// Spec 4.4 current operation: the printer's own IPP printer-state, and only that.
    /// An unread state is NOT_REPORTED, never "idle"; SNMP's collapsed BUSY (which also
    /// covers warm-up) is not used to claim "printing".
    #[test]
    fn current_operation_follows_the_ipp_printer_state_only() {
        for (state, expected) in [("3", "idle"), ("4", "printing"), ("5", "stopped")] {
            let ipp = serde_json::json!({"attributes": [
                {"name": "printer-state", "value": state}
            ]})
            .to_string();
            let merged = merge_capability_status(&ipp, "", "", "trace-state");
            assert_eq!(merged.current_operation, expected, "printer-state {state}");
        }

        let silent = merge_capability_status("", "", "", "trace-silent");
        assert_eq!(silent.current_operation, "NOT_REPORTED");

        // SNMP alone answers BUSY for printing and warm-up alike, so it cannot name the
        // operation; the printer state it supports still stands.
        let snmp_only = serde_json::json!({"onlineState": "BUSY"}).to_string();
        let merged = merge_capability_status("", &snmp_only, "", "trace-snmp");
        assert_eq!(merged.current_operation, "NOT_REPORTED");
        assert_eq!(merged.online_truth, "BUSY");
    }

    /// Spec 8.30 media-default: the printer's own default media is carried through as it was
    /// answered. A printer that did not report one leaves it empty - the merge must not fill it
    /// in from the supported list, because that would turn a chosen size into a claimed default.
    #[test]
    fn media_default_is_carried_only_when_the_printer_reported_it() {
        let ipp = serde_json::json!({"attributes": [
            {"name": "media-supported", "value": "iso_a4_210x297mm"},
            {"name": "media-supported", "value": "na_letter_8.5x11in"},
            {"name": "media-default", "value": "na_letter_8.5x11in"},
            {"name": "media-col-default", "value": "na_letter_8.5x11in"}
        ]})
        .to_string();
        let merged = merge_capability_status(&ipp, "", "", "trace-media-default");
        assert_eq!(merged.capabilities.media_default, "na_letter_8.5x11in");
        assert_eq!(merged.capabilities.media_col_default, "na_letter_8.5x11in");

        // A default the printer reported that is not in its own supported list is still the
        // default it reported; the merge does not swap it for a supported size.
        let odd = serde_json::json!({"attributes": [
            {"name": "media-supported", "value": "iso_a4_210x297mm"},
            {"name": "media-default", "value": "na_legal_8.5x14in"}
        ]})
        .to_string();
        let odd_merged = merge_capability_status(&odd, "", "", "trace-media-default-odd");
        assert_eq!(odd_merged.capabilities.media_default, "na_legal_8.5x14in");

        // Supported sizes with no default reported stay empty.
        let silent = serde_json::json!({"attributes": [
            {"name": "media-supported", "value": "iso_a4_210x297mm"}
        ]})
        .to_string();
        let silent_merged = merge_capability_status(&silent, "", "", "trace-media-default-none");
        assert_eq!(silent_merged.capabilities.media_default, "");
        assert_eq!(silent_merged.capabilities.media_col_default, "");
        assert_eq!(
            silent_merged.capabilities.paper_sizes,
            vec!["iso_a4_210x297mm".to_string()]
        );
    }

    /// 6.28-6.33 / 32.7: the finishing the printer reported reaches the payload under the app's own
    /// names, in reported order, with 3 ("none") and unmodelled enums dropped.
    #[test]
    fn finishings_supported_is_carried_as_app_names() {
        let ipp = serde_json::json!({"ok": true, "attributes": [
            {"name": "finishings-supported", "value": "3"},
            {"name": "finishings-supported", "value": "4"},
            {"name": "finishings-supported", "value": "5"},
            {"name": "finishings-supported", "value": "10"},
            {"name": "finishings-supported", "value": "13"},
            {"name": "finishings-supported", "value": "6"},
            {"name": "finishings-supported", "value": "4"}
        ]})
        .to_string();
        let merged = merge_capability_status(&ipp, "", "", "trace-finishings");
        assert_eq!(
            merged.capabilities.finishing_options,
            vec![
                "staple".to_string(),
                "punch".to_string(),
                "fold".to_string(),
                "booklet".to_string()
            ]
        );
        assert_eq!(merged.capability_truth, "AVAILABLE");
    }

    /// 29.12: a printer that never listed finishings leaves the list empty. Empty is "not reported",
    /// so nothing downstream may read it as "this device cannot finish".
    #[test]
    fn no_finishings_attribute_stays_empty() {
        let ipp = serde_json::json!({"ok": true, "attributes": [
            {"name": "media-supported", "value": "iso_a4_210x297mm"}
        ]})
        .to_string();
        let merged = merge_capability_status(&ipp, "", "", "trace-finishings-none");
        assert!(merged.capabilities.finishing_options.is_empty());
    }

    /// The key the Kotlin side reads: camelCase, so `finishingOptions` and not `finishing_options`.
    /// A rename here would empty the app's finishing list without failing anything else.
    #[test]
    fn finishing_options_serialize_under_the_camel_case_key() {
        let ipp = serde_json::json!({"ok": true, "attributes": [
            {"name": "finishings-supported", "value": "4"}
        ]})
        .to_string();
        let merged = merge_capability_status(&ipp, "", "", "trace-finishings-json");
        let value = serde_json::to_value(&merged).expect("merged result serializes");
        assert_eq!(
            value["capabilities"]["finishingOptions"],
            serde_json::json!(["staple"])
        );
    }
}
