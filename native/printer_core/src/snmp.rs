use serde::Serialize;
use std::collections::BTreeMap;
use std::io;
use std::net::{SocketAddr, ToSocketAddrs, UdpSocket};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SnmpValueEntry {
    pub oid: String,
    pub value: String,
    pub value_type: String,
    pub reported: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SnmpTrayState {
    pub index: i32,
    pub name: String,
    pub state: String,
    pub capacity: i32,
    pub current_level: i32,
    pub state_code: i32,
    /// prtInputMediaName (RFC 3805): paper loaded in this tray, e.g. "A4". Empty when not reported.
    pub media_name: String,
    /// prtInputMediaType (RFC 3805): paper type loaded, e.g. "plain", "photo". Empty when not reported.
    pub media_type: String,
}

/// Output bin (prtOutputTable, RFC 3805). `remaining` is prtOutputRemainingCapacity:
/// -1 other, -2 unknown, -3 "some remaining space", 0 full, >0 units free.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SnmpOutputTrayState {
    pub index: i32,
    pub name: String,
    pub state: String,
    pub max_capacity: i32,
    pub remaining: i32,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SnmpConsumableState {
    pub index: i32,
    pub name: String,
    pub state: String,
    pub level: i32,
    pub max_capacity: i32,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SnmpProbeResult {
    pub ok: bool,
    pub classification: String,
    pub reason: String,
    pub trace_request_id: String,
    pub host: String,
    pub community: String,
    pub reachable: bool,
    pub request_count: i32,
    pub sys_descr: String,
    pub sys_name: String,
    pub sys_location: String,
    pub printer_name: String,
    pub serial: String,
    pub model: String,
    pub hr_device_descr: String,
    pub online_state: String,
    pub error_state: String,
    pub tray_count: i32,
    pub trays: Vec<SnmpTrayState>,
    pub output_trays: Vec<SnmpOutputTrayState>,
    pub consumables: Vec<SnmpConsumableState>,
    pub oid_values: Vec<SnmpValueEntry>,
    pub diagnostics: Vec<String>,
    pub error: String,
}

#[derive(Debug, Clone)]
struct SnmpDecodedValue {
    oid: String,
    tag: u8,
    value: Vec<u8>,
}

/// Consecutive failed base-OID requests (with no success yet) after which the
/// probe gives up on the host.
const SNMP_SILENT_HOST_BAIL_AFTER: i32 = 3;

pub fn probe_printer(
    host: &str,
    community: &str,
    timeout_ms: i32,
    trace_id: &str,
) -> SnmpProbeResult {
    let mut diagnostics = Vec::new();
    let host_clean = host.trim().to_string();
    if host_clean.is_empty() {
        return SnmpProbeResult {
            ok: false,
            classification: "Unsupported".to_string(),
            reason: "SNMP probe requires a host.".to_string(),
            trace_request_id: trace_id.to_string(),
            host: host_clean,
            community: community.to_string(),
            reachable: false,
            request_count: 0,
            sys_descr: String::new(),
            sys_name: String::new(),
            sys_location: String::new(),
            printer_name: String::new(),
            serial: String::new(),
            model: String::new(),
            hr_device_descr: String::new(),
            online_state: "NOT_REPORTED".to_string(),
            error_state: "NOT_REPORTED".to_string(),
            tray_count: 0,
            trays: vec![],
            output_trays: vec![],
            consumables: vec![],
            oid_values: vec![],
            diagnostics,
            error: "missing_host".to_string(),
        };
    }

    let timeout = Duration::from_millis(timeout_ms.max(900) as u64);
    let mut request_count = 0;
    let mut oid_values = Vec::new();

    let base_oids = [
        "1.3.6.1.2.1.1.1.0",         // sysDescr
        "1.3.6.1.2.1.1.5.0",         // sysName
        "1.3.6.1.2.1.1.6.0",         // sysLocation
        "1.3.6.1.2.1.43.5.1.1.16.1", // prtGeneralPrinterName
        "1.3.6.1.2.1.43.5.1.1.17.1", // prtGeneralSerialNumber
        "1.3.6.1.2.1.25.3.2.1.3.1",  // hrDeviceDescr
        "1.3.6.1.2.1.25.3.5.1.1.1",  // hrPrinterStatus
        "1.3.6.1.2.1.25.3.5.1.2.1",  // hrPrinterDetectedErrorState
    ];

    let mut value_map = BTreeMap::new();
    let mut first_error = String::new();
    // An offline printer used to cost one full timeout for every OID (60+ requests).
    // If the first few base OIDs all fail with nothing answered, the host is not
    // speaking SNMP: stop and report it instead of probing trays and consumables.
    let mut consecutive_failures = 0;
    let mut any_success = false;
    let mut host_silent = false;

    for oid in base_oids {
        request_count += 1;
        match snmp_get(host_clean.as_str(), community, oid, timeout) {
            Ok(decoded) => {
                let value_text = decode_value(decoded.tag, &decoded.value);
                diagnostics.push(format!("OID {} => {}", decoded.oid, value_text));
                oid_values.push(SnmpValueEntry {
                    oid: decoded.oid.clone(),
                    value: value_text.clone(),
                    value_type: value_tag_name(decoded.tag).to_string(),
                    reported: true,
                });
                value_map.insert(decoded.oid, value_text);
                consecutive_failures = 0;
                any_success = true;
            }
            Err(error) => {
                consecutive_failures += 1;
                if first_error.is_empty() {
                    first_error = error.clone();
                }
                diagnostics.push(format!("OID {} failed: {}", oid, error));
                oid_values.push(SnmpValueEntry {
                    oid: oid.to_string(),
                    value: String::new(),
                    value_type: "Missing".to_string(),
                    reported: false,
                });
                if !any_success && consecutive_failures >= SNMP_SILENT_HOST_BAIL_AFTER {
                    diagnostics.push(format!(
                        "No SNMP answer after {} requests; skipping the remaining OIDs.",
                        consecutive_failures
                    ));
                    host_silent = true;
                    break;
                }
            }
        }
    }

    let (trays, output_trays, consumables) = if host_silent {
        (Vec::new(), Vec::new(), Vec::new())
    } else {
    let trays = collect_trays(
        host_clean.as_str(),
        community,
        timeout,
        &mut request_count,
        &mut diagnostics,
        &mut oid_values,
    );
    let output_trays = collect_output_trays(
        host_clean.as_str(),
        community,
        timeout,
        &mut request_count,
        &mut diagnostics,
        &mut oid_values,
    );
    let consumables = collect_consumables(
        host_clean.as_str(),
        community,
        timeout,
        &mut request_count,
        &mut diagnostics,
        &mut oid_values,
    );
    (trays, output_trays, consumables)
    };

    let sys_descr = value_map
        .get("1.3.6.1.2.1.1.1.0")
        .cloned()
        .unwrap_or_default();
    let sys_name = value_map
        .get("1.3.6.1.2.1.1.5.0")
        .cloned()
        .unwrap_or_default();
    let sys_location = value_map
        .get("1.3.6.1.2.1.1.6.0")
        .cloned()
        .unwrap_or_default();
    let printer_name = value_map
        .get("1.3.6.1.2.1.43.5.1.1.16.1")
        .cloned()
        .unwrap_or_default();
    let serial = value_map
        .get("1.3.6.1.2.1.43.5.1.1.17.1")
        .cloned()
        .unwrap_or_default();
    let hr_device_descr = value_map
        .get("1.3.6.1.2.1.25.3.2.1.3.1")
        .cloned()
        .unwrap_or_default();
    let model = if hr_device_descr.is_empty() {
        sys_descr.clone()
    } else {
        hr_device_descr.clone()
    };

    let status_code = value_map
        .get("1.3.6.1.2.1.25.3.5.1.1.1")
        .and_then(|v| v.parse::<i32>().ok())
        .unwrap_or(-1);
    let error_state_raw = value_map
        .get("1.3.6.1.2.1.25.3.5.1.2.1")
        .cloned()
        .unwrap_or_default();

    let online_state = map_online_state(status_code, &sys_descr, &sys_name);
    let error_state = map_error_state(&error_state_raw);

    let has_any_data = !sys_descr.is_empty()
        || !sys_name.is_empty()
        || !printer_name.is_empty()
        || !hr_device_descr.is_empty()
        || !trays.is_empty()
        || !output_trays.is_empty()
        || !consumables.is_empty();

    let (ok, classification, reason, reachable, error) = if has_any_data {
        (
            true,
            "Reachable".to_string(),
            "SNMP printer metadata collected.".to_string(),
            true,
            String::new(),
        )
    } else if !first_error.is_empty() {
        (
            false,
            "Limited".to_string(),
            format!("SNMP query failed: {}", first_error),
            false,
            first_error,
        )
    } else {
        (
            false,
            "ReachableButUnconfirmed".to_string(),
            "SNMP endpoint responded without printer metadata.".to_string(),
            true,
            String::new(),
        )
    };

    SnmpProbeResult {
        ok,
        classification,
        reason,
        trace_request_id: trace_id.to_string(),
        host: host_clean,
        community: community.to_string(),
        reachable,
        request_count,
        sys_descr,
        sys_name,
        sys_location,
        printer_name,
        serial,
        model,
        hr_device_descr,
        online_state,
        error_state,
        tray_count: trays.len() as i32,
        trays,
        output_trays,
        consumables,
        oid_values,
        diagnostics,
        error,
    }
}

/// RFC 3805 columns. Each constant names a table *column*, never an instance.
///
/// prtInputTable is INDEX { hrDeviceIndex, prtInputIndex }, prtMarkerSuppliesTable is
/// INDEX { hrDeviceIndex, prtMarkerSuppliesIndex } and prtOutputTable is
/// INDEX { hrDeviceIndex, prtOutputIndex }, so an instance is
/// `<column>.<hrDeviceIndex>.<tableIndex>`. Asking for `<column>.<tableIndex>` is the wrong
/// request: a compliant agent answers noSuchInstance, which is what this module used to do.
const PRT_INPUT_NAME: &str = "1.3.6.1.2.1.43.8.2.1.13";
const PRT_INPUT_MAX_CAPACITY: &str = "1.3.6.1.2.1.43.8.2.1.9";
const PRT_INPUT_CURRENT_LEVEL: &str = "1.3.6.1.2.1.43.8.2.1.10";
const PRT_INPUT_STATUS: &str = "1.3.6.1.2.1.43.8.2.1.11";
const PRT_INPUT_MEDIA_NAME: &str = "1.3.6.1.2.1.43.8.2.1.12";
const PRT_INPUT_MEDIA_TYPE: &str = "1.3.6.1.2.1.43.8.2.1.21";

const PRT_OUTPUT_NAME: &str = "1.3.6.1.2.1.43.9.2.1.7";
const PRT_OUTPUT_MAX_CAPACITY: &str = "1.3.6.1.2.1.43.9.2.1.4";
const PRT_OUTPUT_REMAINING: &str = "1.3.6.1.2.1.43.9.2.1.5";

const PRT_MARKER_SUPPLIES_NAME: &str = "1.3.6.1.2.1.43.11.1.1.6";
const PRT_MARKER_SUPPLIES_MAX: &str = "1.3.6.1.2.1.43.11.1.1.8";
const PRT_MARKER_SUPPLIES_LEVEL: &str = "1.3.6.1.2.1.43.11.1.1.9";

/// Cap on GETNEXT steps per column, so a broken agent that never leaves the subtree cannot
/// hold the probe open. Eight supplies, six input trays and four output bins all fit.
const MAX_WALK_STEPS: usize = 32;

/// One column subtree as the agent answered it: (oid, decoded value) in answer order.
type WalkedColumn = Vec<(String, String)>;

/// True when `oid` is `column` plus at least one index sub-identifier.
fn is_in_column(column: &str, oid: &str) -> bool {
    if !oid.starts_with(column) {
        return false;
    }
    let rest = &oid[column.len()..];
    rest.starts_with('.') && rest.len() > 1
}

/// The index sub-identifiers that follow `column`, or None when `oid` is not in it.
fn index_suffix(column: &str, oid: &str) -> Option<Vec<i64>> {
    if !is_in_column(column, oid) {
        return None;
    }
    let rest = &oid[column.len() + 1..];
    let mut parts = Vec::new();
    for part in rest.split('.') {
        parts.push(part.parse::<i64>().ok()?);
    }
    Some(parts)
}

/// The value for table row `index`, from the instances the agent actually answered.
///
/// Both forms real agents use are accepted: the compliant `<column>.<hrDeviceIndex>.<index>`
/// and the single-index `<column>.<index>` some firmware answers. A two-component suffix wins
/// because it is the compliant form. Rows are looked up by index rather than by position, so
/// an agent that answers out of order, or a walk that was cut short, still reads correctly and
/// never invents a row it did not see.
fn value_for_index(column: &str, rows: &WalkedColumn, index: i64) -> Option<String> {
    let mut single: Option<&String> = None;
    for (oid, value) in rows {
        let suffix = match index_suffix(column, oid) {
            Some(suffix) => suffix,
            None => continue,
        };
        if suffix.len() == 2 && suffix[1] == index {
            return Some(value.clone());
        }
        if suffix.len() == 1 && suffix[0] == index {
            single = Some(value);
        }
    }
    single.cloned()
}

/// Read one value for a table row: from the walk when the agent answered a walk at all,
/// otherwise from a plain two-index GET, which is the fallback for agents that refuse GETNEXT.
#[allow(clippy::too_many_arguments)]
fn column_value(
    walked: &WalkedColumn,
    column: &str,
    index: i64,
    host: &str,
    community: &str,
    timeout: Duration,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> String {
    if !walked.is_empty() {
        return match value_for_index(column, walked, index) {
            Some(value) => value,
            None => {
                diagnostics.push(format!("{} has no row for index {}", column, index));
                String::new()
            }
        };
    }
    let fallback_oid = format!("{}.1.{}", column, index);
    query_optional(
        host,
        community,
        &fallback_oid,
        timeout,
        request_count,
        diagnostics,
        oid_values,
    )
}

/// Walk a column subtree with GETNEXT and collect whatever instances come back.
#[allow(clippy::too_many_arguments)]
fn walk_column(
    host: &str,
    community: &str,
    column: &str,
    timeout: Duration,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> WalkedColumn {
    let mut get_next = |oid: &str| snmp_get_next(host, community, oid, timeout);
    walk_with(&mut get_next, column, request_count, diagnostics, oid_values)
}

/// The walk itself, with the transport injected so the awkward-agent cases can be tested
/// without a socket. `get_next` is called with the cursor OID and returns one varbind.
fn walk_with<F>(
    get_next: &mut F,
    column: &str,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> WalkedColumn
where
    F: FnMut(&str) -> Result<SnmpDecodedValue, String>,
{
    let mut rows = WalkedColumn::new();
    let mut cursor = column.to_string();
    for _ in 0..MAX_WALK_STEPS {
        *request_count += 1;
        let decoded = match get_next(&cursor) {
            Ok(decoded) => decoded,
            Err(error) => {
                diagnostics.push(format!("walk {} stopped: {}", column, error));
                break;
            }
        };
        // endOfMibView (0x82) and noSuchInstance (0x81) end the walk; they are not values.
        if decoded.tag == 0x81 || decoded.tag == 0x82 {
            diagnostics.push(format!("walk {} ended at {}", column, decoded.oid));
            break;
        }
        // An agent that answers the same OID it was asked about is not making progress;
        // stop rather than filling the column with duplicates up to the step cap.
        if decoded.oid == cursor {
            diagnostics.push(format!("walk {} stuck at {}", column, decoded.oid));
            break;
        }
        if !is_in_column(column, &decoded.oid) {
            diagnostics.push(format!("walk {} ended at {}", column, decoded.oid));
            break;
        }
        let text = decode_value(decoded.tag, &decoded.value);
        oid_values.push(SnmpValueEntry {
            oid: decoded.oid.clone(),
            value: text.clone(),
            value_type: value_tag_name(decoded.tag).to_string(),
            reported: true,
        });
        cursor = decoded.oid.clone();
        rows.push((decoded.oid, text));
    }
    rows
}

fn collect_trays(
    host: &str,
    community: &str,
    timeout: Duration,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> Vec<SnmpTrayState> {
    let mut walk = |column: &str| {
        walk_column(
            host,
            community,
            column,
            timeout,
            request_count,
            diagnostics,
            oid_values,
        )
    };
    let names = walk(PRT_INPUT_NAME);
    let capacities = walk(PRT_INPUT_MAX_CAPACITY);
    let levels = walk(PRT_INPUT_CURRENT_LEVEL);
    let statuses = walk(PRT_INPUT_STATUS);
    let media_names = walk(PRT_INPUT_MEDIA_NAME);
    let media_types = walk(PRT_INPUT_MEDIA_TYPE);

    let mut trays = Vec::new();
    for index in 1..=6 {
        let idx = index as i64;
        let name = column_value(
            &names, PRT_INPUT_NAME, idx, host, community, timeout, request_count, diagnostics,
            oid_values,
        );
        let capacity = column_value(
            &capacities, PRT_INPUT_MAX_CAPACITY, idx, host, community, timeout, request_count,
            diagnostics, oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);
        let level = column_value(
            &levels, PRT_INPUT_CURRENT_LEVEL, idx, host, community, timeout, request_count,
            diagnostics, oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);
        let status_code = column_value(
            &statuses, PRT_INPUT_STATUS, idx, host, community, timeout, request_count, diagnostics,
            oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);
        let media_name = column_value(
            &media_names, PRT_INPUT_MEDIA_NAME, idx, host, community, timeout, request_count,
            diagnostics, oid_values,
        );
        let media_type = clean_media_type(&column_value(
            &media_types, PRT_INPUT_MEDIA_TYPE, idx, host, community, timeout, request_count,
            diagnostics, oid_values,
        ));

        if name.is_empty() && capacity < 0 && level < 0 && status_code < 0 {
            continue;
        }
        let state = map_tray_state(level, capacity, status_code);
        trays.push(SnmpTrayState {
            index,
            name: if name.is_empty() {
                format!("Tray {}", index)
            } else {
                name
            },
            state,
            capacity,
            current_level: level,
            state_code: status_code,
            media_name,
            media_type,
        });
    }
    trays
}


/// Walks prtOutputTable rows 1..=4. Columns (RFC 3805): 4 MaxCapacity,
/// 5 RemainingCapacity, 7 Name. Rows with no data at all are skipped.
fn collect_output_trays(
    host: &str,
    community: &str,
    timeout: Duration,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> Vec<SnmpOutputTrayState> {
    let mut walk = |column: &str| {
        walk_column(
            host,
            community,
            column,
            timeout,
            request_count,
            diagnostics,
            oid_values,
        )
    };
    let names = walk(PRT_OUTPUT_NAME);
    let maxima = walk(PRT_OUTPUT_MAX_CAPACITY);
    let remaining_rows = walk(PRT_OUTPUT_REMAINING);

    let mut bins = Vec::new();
    for index in 1..=4 {
        let idx = index as i64;
        let name = column_value(
            &names, PRT_OUTPUT_NAME, idx, host, community, timeout, request_count, diagnostics,
            oid_values,
        );
        let max_capacity = column_value(
            &maxima, PRT_OUTPUT_MAX_CAPACITY, idx, host, community, timeout, request_count,
            diagnostics, oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);
        let remaining = column_value(
            &remaining_rows, PRT_OUTPUT_REMAINING, idx, host, community, timeout, request_count,
            diagnostics, oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);
        if name.is_empty() && max_capacity < 0 && remaining == -1 {
            continue;
        }
        bins.push(SnmpOutputTrayState {
            index,
            name: if name.is_empty() {
                format!("Output {}", index)
            } else {
                name
            },
            state: map_output_state(remaining, max_capacity),
            max_capacity,
            remaining,
        });
    }
    bins
}


/// Trims and strips control characters from an SNMP text value.
fn clean_media_type(raw: &str) -> String {
    raw.chars()
        .filter(|c| !c.is_control())
        .collect::<String>()
        .trim()
        .to_string()
}

fn map_output_state(remaining: i32, max_capacity: i32) -> String {
    // A bin is FULL only on a real zero. -1/-2 are "other"/"unknown": never guess.
    match remaining {
        0 => "FULL".to_string(),
        -3 => "READY".to_string(),
        r if r > 0 => {
            if max_capacity > 0 && (r as f64 / max_capacity as f64) <= 0.1 {
                "NEAR_FULL".to_string()
            } else {
                "READY".to_string()
            }
        }
        -2 => "UNKNOWN".to_string(),
        _ => "NOT_REPORTED".to_string(),
    }
}

fn collect_consumables(
    host: &str,
    community: &str,
    timeout: Duration,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> Vec<SnmpConsumableState> {
    let mut walk = |column: &str| {
        walk_column(
            host,
            community,
            column,
            timeout,
            request_count,
            diagnostics,
            oid_values,
        )
    };
    let names = walk(PRT_MARKER_SUPPLIES_NAME);
    let maxima = walk(PRT_MARKER_SUPPLIES_MAX);
    let levels = walk(PRT_MARKER_SUPPLIES_LEVEL);

    let mut consumables = Vec::new();
    for index in 1..=8 {
        let idx = index as i64;
        let name = column_value(
            &names,
            PRT_MARKER_SUPPLIES_NAME,
            idx,
            host,
            community,
            timeout,
            request_count,
            diagnostics,
            oid_values,
        );
        let max_capacity = column_value(
            &maxima,
            PRT_MARKER_SUPPLIES_MAX,
            idx,
            host,
            community,
            timeout,
            request_count,
            diagnostics,
            oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);
        let level = column_value(
            &levels,
            PRT_MARKER_SUPPLIES_LEVEL,
            idx,
            host,
            community,
            timeout,
            request_count,
            diagnostics,
            oid_values,
        )
        .parse::<i32>()
        .unwrap_or(-1);

        if name.is_empty() && max_capacity < 0 && level < 0 {
            continue;
        }

        let state = map_consumable_state(level, max_capacity);
        consumables.push(SnmpConsumableState {
            index,
            name: if name.is_empty() {
                format!("Supply {}", index)
            } else {
                name
            },
            state,
            level,
            max_capacity,
        });
    }
    consumables
}


fn query_optional(
    host: &str,
    community: &str,
    oid: &str,
    timeout: Duration,
    request_count: &mut i32,
    diagnostics: &mut Vec<String>,
    oid_values: &mut Vec<SnmpValueEntry>,
) -> String {
    *request_count += 1;
    match snmp_get(host, community, oid, timeout) {
        Ok(decoded) => {
            let text = decode_value(decoded.tag, &decoded.value);
            diagnostics.push(format!("OID {} => {}", decoded.oid, text));
            oid_values.push(SnmpValueEntry {
                oid: decoded.oid,
                value: text.clone(),
                value_type: value_tag_name(decoded.tag).to_string(),
                reported: true,
            });
            text
        }
        Err(error) => {
            diagnostics.push(format!("OID {} failed: {}", oid, error));
            oid_values.push(SnmpValueEntry {
                oid: oid.to_string(),
                value: String::new(),
                value_type: "Missing".to_string(),
                reported: false,
            });
            String::new()
        }
    }
}

fn map_online_state(status_code: i32, sys_descr: &str, sys_name: &str) -> String {
    match status_code {
        3 => "ONLINE",
        4 | 5 => "BUSY",
        2 => "UNKNOWN",
        1 => "NOT_REPORTED",
        _ => {
            let blob = format!("{} {}", sys_descr.to_lowercase(), sys_name.to_lowercase());
            if blob.contains("offline") || blob.contains("unreachable") {
                "OFFLINE"
            } else if blob.contains("printing") || blob.contains("busy") {
                "BUSY"
            } else if blob.trim().is_empty() {
                "NOT_REPORTED"
            } else {
                "UNKNOWN"
            }
        }
    }
    .to_string()
}

fn map_error_state(raw: &str) -> String {
    let token = raw.trim();
    if token.is_empty() {
        return "NOT_REPORTED".to_string();
    }
    if token == "0" || token.eq_ignore_ascii_case("none") {
        return "NONE".to_string();
    }
    if token.contains("warning") {
        return "WARNING".to_string();
    }
    "ERROR".to_string()
}

fn map_tray_state(level: i32, capacity: i32, status_code: i32) -> String {
    // RFC 3805 prtInputCurrentLevel: -2/-3 = unknown, 0 = empty, >0 = level in
    // prtInputCapacityUnit units (sheets, mm, ...), never a percentage.
    if level < 0 {
        return match status_code {
            3 | 4 => "READY",
            5 => "JAMMED",
            6 => "OPEN",
            2 => "UNKNOWN",
            _ => {
                if status_code < 0 {
                    "NOT_REPORTED"
                } else {
                    "UNKNOWN"
                }
            }
        }
        .to_string();
    }
    if level == 0 {
        return "EMPTY".to_string();
    }
    if capacity > 0 {
        let ratio = (level as f64 / capacity as f64) * 100.0;
        // LOW at <= 15%, inclusive, the same line as supplies. The spec states no number:
        // 15 is our choice, matching the Kotlin side, so the app has one LOW number.
        return if ratio <= 15.0 { "LOW" } else { "READY" }.to_string();
    }
    // Paper is present (level > 0) but capacity is unreported, so the fill
    // ratio cannot be quantified; presence itself is verified evidence.
    "READY".to_string()
}

fn map_consumable_state(level: i32, max_capacity: i32) -> String {
    if level == -3 {
        return "UNKNOWN".to_string();
    }
    if level == -2 || level == -1 {
        return "NOT_REPORTED".to_string();
    }
    if level == 0 {
        return "EMPTY".to_string();
    }
    if max_capacity > 0 {
        let ratio = (level as f64 / max_capacity as f64) * 100.0;
        // LOW at <= 15%, inclusive. The spec states no number: 15 is our choice, the same
        // line the Kotlin side uses, so the app has one LOW number.
        if ratio <= 15.0 {
            return "LOW".to_string();
        }
        return "OK".to_string();
    }
    // RFC 3805: prtMarkerSuppliesLevel is in prtMarkerSuppliesSupplyUnit
    // units (pages, grams, ...) unless max capacity is reported, so a raw
    // level is not a percentage and cannot be compared with the 10% line.
    // Some supply is present, but its health is not quantified: say UNKNOWN
    // rather than inventing LOW (or OK) from the raw number.
    "UNKNOWN".to_string()
}

fn snmp_get(
    host: &str,
    community: &str,
    oid: &str,
    timeout: Duration,
) -> Result<SnmpDecodedValue, String> {
    snmp_request(host, community, oid, timeout, 0xA0)
}

/// GETNEXT: the request the walk uses. Same transport, different PDU tag.
fn snmp_get_next(
    host: &str,
    community: &str,
    oid: &str,
    timeout: Duration,
) -> Result<SnmpDecodedValue, String> {
    snmp_request(host, community, oid, timeout, 0xA1)
}

fn snmp_request(
    host: &str,
    community: &str,
    oid: &str,
    timeout: Duration,
    pdu_tag: u8,
) -> Result<SnmpDecodedValue, String> {
    let socket = UdpSocket::bind("0.0.0.0:0").map_err(|e| format!("bind failed: {}", e))?;
    socket
        .set_read_timeout(Some(timeout))
        .map_err(|e| format!("read-timeout failed: {}", e))?;
    socket
        .set_write_timeout(Some(timeout))
        .map_err(|e| format!("write-timeout failed: {}", e))?;

    let addr = resolve_snmp_addr(host)?;
    let request_id = next_request_id();
    let packet = build_snmp_request(community, request_id, oid, pdu_tag)?;
    socket
        .send_to(&packet, addr)
        .map_err(|e| format!("send failed: {}", e))?;

    let mut buf = [0u8; 4096];
    let (size, _) = socket
        .recv_from(&mut buf)
        .map_err(|e| format!("receive failed: {}", map_io_error(&e)))?;

    parse_snmp_response(&buf[..size])
}

#[cfg(test)]
thread_local! {
    /// Test-only: the UDP port the probe on this thread talks to instead of 161, so a
    /// fake agent can listen on an unprivileged port. Production always uses 161.
    static TEST_SNMP_PORT: std::cell::Cell<Option<u16>> = std::cell::Cell::new(None);
}

fn snmp_port() -> u16 {
    #[cfg(test)]
    {
        if let Some(port) = TEST_SNMP_PORT.with(|p| p.get()) {
            return port;
        }
    }
    161
}

fn resolve_snmp_addr(host: &str) -> Result<SocketAddr, String> {
    let addr_text = format!("{}:{}", host.trim(), snmp_port());
    addr_text
        .to_socket_addrs()
        .map_err(|e| format!("resolve failed: {}", e))?
        .next()
        .ok_or_else(|| "no socket address resolved".to_string())
}

fn map_io_error(err: &io::Error) -> String {
    if err.kind() == io::ErrorKind::TimedOut || err.kind() == io::ErrorKind::WouldBlock {
        return "timeout".to_string();
    }
    err.to_string()
}

fn next_request_id() -> i32 {
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_else(|_| Duration::from_secs(0));
    (now.as_millis() as i32) & 0x7fffffff
}

fn build_snmp_request(
    community: &str,
    request_id: i32,
    oid: &str,
    pdu_tag: u8,
) -> Result<Vec<u8>, String> {
    let oid_encoded = encode_oid(oid)?;
    let var_bind = ber_sequence(&[ber_oid(&oid_encoded), ber_null()]);
    let var_bind_list = ber_sequence(&[var_bind]);
    let pdu = ber_constructed(
        pdu_tag,
        &[
            ber_integer(request_id),
            ber_integer(0),
            ber_integer(0),
            var_bind_list,
        ],
    );
    let message = ber_sequence(&[ber_integer(0), ber_octet_string(community.as_bytes()), pdu]);
    Ok(message)
}

fn parse_snmp_response(bytes: &[u8]) -> Result<SnmpDecodedValue, String> {
    let mut reader = BerReader::new(bytes);
    reader.read_expected_tag(0x30)?;
    let _message_len = reader.read_length()?;

    reader.read_expected_tag(0x02)?;
    reader.skip_value()?; // version

    reader.read_expected_tag(0x04)?;
    reader.skip_value()?; // community

    let pdu_tag = reader.read_any_tag()?;
    if pdu_tag != 0xA2 && pdu_tag != 0xA0 && pdu_tag != 0xA1 {
        return Err(format!("unexpected pdu tag 0x{:02X}", pdu_tag));
    }
    let _pdu_len = reader.read_length()?;

    reader.read_expected_tag(0x02)?;
    reader.skip_value()?; // request-id
    reader.read_expected_tag(0x02)?;
    let err_status = parse_integer(reader.read_value_bytes()?)?;
    reader.read_expected_tag(0x02)?;
    let err_index = parse_integer(reader.read_value_bytes()?)?;
    if err_status != 0 {
        return Err(format!(
            "snmp error-status={} error-index={}",
            err_status, err_index
        ));
    }

    reader.read_expected_tag(0x30)?; // var-bind-list
    let _vbl_len = reader.read_length()?;
    reader.read_expected_tag(0x30)?; // first var-bind
    let _vb_len = reader.read_length()?;

    reader.read_expected_tag(0x06)?;
    let oid_bytes = reader.read_value_bytes()?;
    let oid = decode_oid(oid_bytes);

    let value_tag = reader.read_any_tag()?;
    let value_bytes = reader.read_value_bytes()?;

    Ok(SnmpDecodedValue {
        oid,
        tag: value_tag,
        value: value_bytes.to_vec(),
    })
}

fn decode_value(tag: u8, bytes: &[u8]) -> String {
    match tag {
        0x02 => parse_integer(bytes)
            .map(|v| v.to_string())
            .unwrap_or_default(),
        0x04 => String::from_utf8_lossy(bytes)
            .trim_matches('\u{0}')
            .trim()
            .to_string(),
        0x05 => String::new(),
        0x06 => decode_oid(bytes),
        0x40 => {
            if bytes.len() == 4 {
                format!("{}.{}.{}.{}", bytes[0], bytes[1], bytes[2], bytes[3])
            } else {
                bytes
                    .iter()
                    .map(|b| format!("{:02X}", b))
                    .collect::<Vec<_>>()
                    .join("")
            }
        }
        0x41 | 0x42 | 0x43 | 0x46 => parse_u64(bytes).to_string(),
        _ => {
            if bytes.is_empty() {
                String::new()
            } else {
                let text = String::from_utf8_lossy(bytes)
                    .trim_matches('\u{0}')
                    .trim()
                    .to_string();
                if text.is_empty() {
                    bytes
                        .iter()
                        .map(|b| format!("{:02X}", b))
                        .collect::<Vec<_>>()
                        .join("")
                } else {
                    text
                }
            }
        }
    }
}

fn value_tag_name(tag: u8) -> &'static str {
    match tag {
        0x02 => "Integer",
        0x04 => "OctetString",
        0x05 => "Null",
        0x06 => "ObjectIdentifier",
        0x40 => "IpAddress",
        0x41 => "Counter32",
        0x42 => "Gauge32",
        0x43 => "TimeTicks",
        0x46 => "Counter64",
        _ => "Other",
    }
}

fn parse_integer(bytes: &[u8]) -> Result<i32, String> {
    if bytes.is_empty() {
        return Ok(0);
    }
    let mut value: i64 = 0;
    for &b in bytes {
        value = (value << 8) | (b as i64);
    }
    // Sign extension for negative two's complement
    if bytes[0] & 0x80 != 0 {
        let bit_len = (bytes.len() * 8) as u32;
        let signed = value - (1i64 << bit_len);
        Ok(signed as i32)
    } else {
        Ok(value as i32)
    }
}

fn parse_u64(bytes: &[u8]) -> u64 {
    let mut value: u64 = 0;
    for &b in bytes {
        value = (value << 8) | (b as u64);
    }
    value
}

fn encode_oid(oid: &str) -> Result<Vec<u8>, String> {
    let parts = oid
        .split('.')
        .map(|p| {
            p.parse::<u64>()
                .map_err(|_| format!("invalid oid part {}", p))
        })
        .collect::<Result<Vec<_>, _>>()?;
    if parts.len() < 2 {
        return Err("oid needs at least two parts".to_string());
    }

    let mut out = Vec::new();
    out.push((parts[0] * 40 + parts[1]) as u8);

    for part in parts.iter().skip(2) {
        let mut stack = Vec::new();
        let mut value = *part;
        stack.push((value & 0x7f) as u8);
        value >>= 7;
        while value > 0 {
            stack.push(((value & 0x7f) as u8) | 0x80);
            value >>= 7;
        }
        while let Some(item) = stack.pop() {
            out.push(item);
        }
    }

    Ok(out)
}

fn decode_oid(bytes: &[u8]) -> String {
    if bytes.is_empty() {
        return String::new();
    }
    let first = bytes[0] as u64;
    let first_a = first / 40;
    let first_b = first % 40;
    let mut parts = vec![first_a.to_string(), first_b.to_string()];

    let mut value: u64 = 0;
    for &b in bytes.iter().skip(1) {
        value = (value << 7) | (b & 0x7f) as u64;
        if b & 0x80 == 0 {
            parts.push(value.to_string());
            value = 0;
        }
    }

    parts.join(".")
}

fn ber_sequence(items: &[Vec<u8>]) -> Vec<u8> {
    ber_constructed(0x30, items)
}

fn ber_constructed(tag: u8, items: &[Vec<u8>]) -> Vec<u8> {
    let mut content = Vec::new();
    for item in items {
        content.extend_from_slice(item);
    }
    let mut out = vec![tag];
    out.extend_from_slice(&encode_length(content.len()));
    out.extend_from_slice(&content);
    out
}

fn ber_integer(value: i32) -> Vec<u8> {
    let bytes = value.to_be_bytes();
    let mut first_non_sign = 0usize;
    while first_non_sign < bytes.len() - 1 {
        let current = bytes[first_non_sign];
        let next = bytes[first_non_sign + 1];
        if (current == 0x00 && (next & 0x80) == 0) || (current == 0xFF && (next & 0x80) != 0) {
            first_non_sign += 1;
        } else {
            break;
        }
    }
    let body = &bytes[first_non_sign..];
    let mut out = vec![0x02];
    out.extend_from_slice(&encode_length(body.len()));
    out.extend_from_slice(body);
    out
}

fn ber_octet_string(value: &[u8]) -> Vec<u8> {
    let mut out = vec![0x04];
    out.extend_from_slice(&encode_length(value.len()));
    out.extend_from_slice(value);
    out
}

fn ber_oid(value: &[u8]) -> Vec<u8> {
    let mut out = vec![0x06];
    out.extend_from_slice(&encode_length(value.len()));
    out.extend_from_slice(value);
    out
}

fn ber_null() -> Vec<u8> {
    vec![0x05, 0x00]
}

fn encode_length(length: usize) -> Vec<u8> {
    if length < 0x80 {
        return vec![length as u8];
    }
    let mut bytes = Vec::new();
    let mut n = length;
    while n > 0 {
        bytes.push((n & 0xFF) as u8);
        n >>= 8;
    }
    bytes.reverse();
    let mut out = vec![0x80 | (bytes.len() as u8)];
    out.extend_from_slice(&bytes);
    out
}

struct BerReader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> BerReader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Self { data, pos: 0 }
    }

    fn read_any_tag(&mut self) -> Result<u8, String> {
        if self.pos >= self.data.len() {
            return Err("unexpected eof while reading tag".to_string());
        }
        let tag = self.data[self.pos];
        self.pos += 1;
        Ok(tag)
    }

    fn read_expected_tag(&mut self, expected: u8) -> Result<(), String> {
        let tag = self.read_any_tag()?;
        if tag != expected {
            return Err(format!(
                "unexpected tag 0x{:02X}, expected 0x{:02X}",
                tag, expected
            ));
        }
        Ok(())
    }

    fn read_length(&mut self) -> Result<usize, String> {
        if self.pos >= self.data.len() {
            return Err("unexpected eof while reading length".to_string());
        }
        let first = self.data[self.pos];
        self.pos += 1;
        if first & 0x80 == 0 {
            return Ok(first as usize);
        }
        let count = (first & 0x7F) as usize;
        if count == 0 || count > 4 || self.pos + count > self.data.len() {
            return Err("invalid BER long-form length".to_string());
        }
        let mut value = 0usize;
        for _ in 0..count {
            value = (value << 8) | (self.data[self.pos] as usize);
            self.pos += 1;
        }
        Ok(value)
    }

    fn read_value_bytes(&mut self) -> Result<&'a [u8], String> {
        let len = self.read_length()?;
        if self.pos + len > self.data.len() {
            return Err("value length exceeds payload".to_string());
        }
        let start = self.pos;
        self.pos += len;
        Ok(&self.data[start..start + len])
    }

    fn skip_value(&mut self) -> Result<(), String> {
        let len = self.read_length()?;
        if self.pos + len > self.data.len() {
            return Err("skip exceeds payload".to_string());
        }
        self.pos += len;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn silent_host_stops_after_three_requests_and_reports_limited() {
        // 127.0.0.1:161 has no SNMP agent in the test environment. Before the
        // bail-out the probe sent 60+ requests; now it must stop after 3.
        let result = probe_printer("127.0.0.1", "public", 900, "test-silent");
        assert_eq!(result.request_count, 3);
        assert!(!result.ok);
        assert!(!result.reachable);
        assert_eq!(result.classification, "Limited");
        assert!(result.trays.is_empty());
        assert!(result.output_trays.is_empty());
        assert!(result.consumables.is_empty());
        assert!(result
            .diagnostics
            .iter()
            .any(|line| line.contains("skipping the remaining OIDs")));
    }

    #[test]
    fn output_bin_zero_remaining_is_full_and_unknowns_are_not_full() {
        assert_eq!(map_output_state(0, 100), "FULL");
        assert_eq!(map_output_state(-2, 100), "UNKNOWN");
        assert_eq!(map_output_state(-1, -1), "NOT_REPORTED");
        assert_eq!(map_output_state(-3, -1), "READY");
    }

    #[test]
    fn output_bin_near_full_uses_ratio_only_with_known_capacity() {
        assert_eq!(map_output_state(5, 100), "NEAR_FULL");
        assert_eq!(map_output_state(60, 100), "READY");
        assert_eq!(map_output_state(5, -1), "READY");
    }

    #[test]
    fn media_type_strips_control_chars_and_whitespace() {
        assert_eq!(clean_media_type("  plain\u{0}\r\n "), "plain");
        assert_eq!(clean_media_type(""), "");
    }

    #[test]
    fn failed_or_unknown_level_query_is_not_empty() {
        // -1: OID query failed; -2/-3: RFC 3805 "unknown"/"no restriction".
        assert_eq!(map_tray_state(-1, -1, -1), "NOT_REPORTED");
        assert_eq!(map_tray_state(-2, 250, -1), "NOT_REPORTED");
        assert_eq!(map_tray_state(-3, 250, 2), "UNKNOWN");
    }

    #[test]
    fn genuine_zero_level_is_empty() {
        assert_eq!(map_tray_state(0, 250, 3), "EMPTY");
        assert_eq!(map_tray_state(0, -1, -1), "EMPTY");
    }

    #[test]
    fn sheet_counts_use_capacity_ratio_not_percent_guess() {
        // 10 sheets of a 250-sheet tray => low; 100 sheets => ready.
        assert_eq!(map_tray_state(10, 250, -1), "LOW");
        assert_eq!(map_tray_state(100, 250, -1), "READY");
        // Small tray fully loaded must not be called low.
        assert_eq!(map_tray_state(8, 10, -1), "READY");
    }

    /// Area E (spec 31.11), written, not compiled, not run. Spec states no number; LOW is
    /// <= 15% inclusive for trays and supplies alike (our choice).
    #[test]
    fn tray_low_line_is_fifteen_percent_inclusive() {
        assert_eq!(map_tray_state(14, 100, -1), "LOW");
        assert_eq!(map_tray_state(15, 100, -1), "LOW");
        assert_eq!(map_tray_state(16, 100, -1), "READY");
    }

    #[test]
    fn paper_present_without_capacity_is_ready() {
        assert_eq!(map_tray_state(120, -1, -1), "READY");
    }

    #[test]
    fn status_code_fallbacks_when_level_unknown() {
        assert_eq!(map_tray_state(-1, -1, 5), "JAMMED");
        assert_eq!(map_tray_state(-1, -1, 6), "OPEN");
        assert_eq!(map_tray_state(-1, -1, 3), "READY");
    }

    #[test]
    fn consumable_unknown_levels_stay_unknown() {
        assert_eq!(map_consumable_state(-3, 100), "UNKNOWN");
        assert_eq!(map_consumable_state(-2, 100), "NOT_REPORTED");
        assert_eq!(map_consumable_state(-1, 100), "NOT_REPORTED");
    }

    #[test]
    fn consumable_zero_is_empty_and_ratio_drives_low() {
        assert_eq!(map_consumable_state(0, 100), "EMPTY");
        assert_eq!(map_consumable_state(5, 100), "LOW");
        assert_eq!(map_consumable_state(60, 100), "OK");
    }

    #[test]
    fn unquantified_consumable_level_is_unknown_not_low() {
        // Without max capacity the level is raw units, not a percentage, so a
        // small number must not become LOW and a large one must not become OK.
        assert_eq!(map_consumable_state(5, -1), "UNKNOWN");
        assert_eq!(map_consumable_state(5, 0), "UNKNOWN");
        assert_eq!(map_consumable_state(60, -1), "UNKNOWN");
        // A reported capacity still drives LOW and OK from the ratio.
        assert_eq!(map_consumable_state(5, 100), "LOW");
        assert_eq!(map_consumable_state(60, 100), "OK");
    }

    /// Area E (spec 31.11), written, not compiled, not run: one LOW line at 15%.
    #[test]
    fn consumable_low_line_is_fifteen_percent() {
        assert_eq!(map_consumable_state(15, 100), "LOW");
        assert_eq!(map_consumable_state(12, 100), "LOW");
        assert_eq!(map_consumable_state(16, 100), "OK");
        assert_eq!(map_consumable_state(30, 200), "LOW");
        assert_eq!(map_consumable_state(14, 100), "LOW");
    }
}


#[cfg(test)]
mod column_index_tests {
    use super::*;

    fn rows(pairs: &[(&str, &str)]) -> WalkedColumn {
        pairs
            .iter()
            .map(|(o, v)| (o.to_string(), v.to_string()))
            .collect()
    }

    #[test]
    fn compliant_two_index_rows_are_read_by_table_index() {
        let walked = rows(&[
            ("1.3.6.1.2.1.43.11.1.1.9.1.1", "4200"),
            ("1.3.6.1.2.1.43.11.1.1.9.1.2", "1200"),
        ]);
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 1), Some("4200".to_string()));
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 2), Some("1200".to_string()));
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 3), None);
    }

    #[test]
    fn single_index_rows_are_accepted_from_agents_that_answer_that_way() {
        let walked = rows(&[
            ("1.3.6.1.2.1.43.8.2.1.10.1", "180"),
            ("1.3.6.1.2.1.43.8.2.1.10.2", "40"),
        ]);
        assert_eq!(value_for_index(PRT_INPUT_CURRENT_LEVEL, &walked, 1), Some("180".to_string()));
        assert_eq!(value_for_index(PRT_INPUT_CURRENT_LEVEL, &walked, 2), Some("40".to_string()));
    }

    #[test]
    fn out_of_order_rows_still_read_correctly() {
        let walked = rows(&[
            ("1.3.6.1.2.1.43.11.1.1.9.1.3", "10"),
            ("1.3.6.1.2.1.43.11.1.1.9.1.1", "4200"),
            ("1.3.6.1.2.1.43.11.1.1.9.1.2", "1200"),
        ]);
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 1), Some("4200".to_string()));
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 3), Some("10".to_string()));
    }

    #[test]
    fn a_cut_short_walk_does_not_invent_the_rows_it_never_saw() {
        let walked = rows(&[("1.3.6.1.2.1.43.11.1.1.9.1.1", "4200")]);
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 1), Some("4200".to_string()));
        assert_eq!(value_for_index(PRT_MARKER_SUPPLIES_LEVEL, &walked, 2), None);
    }

    #[test]
    fn the_compliant_form_wins_when_both_forms_are_present() {
        let walked = rows(&[
            ("1.3.6.1.2.1.43.8.2.1.10.1", "999"),
            ("1.3.6.1.2.1.43.8.2.1.10.1.1", "180"),
        ]);
        assert_eq!(value_for_index(PRT_INPUT_CURRENT_LEVEL, &walked, 1), Some("180".to_string()));
    }

    #[test]
    fn a_neighbouring_column_is_not_part_of_this_one() {
        assert!(is_in_column(PRT_INPUT_CURRENT_LEVEL, "1.3.6.1.2.1.43.8.2.1.10.1.1"));
        assert!(!is_in_column(PRT_INPUT_CURRENT_LEVEL, "1.3.6.1.2.1.43.8.2.1.100.1.1"));
        assert!(!is_in_column(PRT_INPUT_CURRENT_LEVEL, "1.3.6.1.2.1.43.8.2.1.10"));
        assert!(!is_in_column(PRT_INPUT_CURRENT_LEVEL, "1.3.6.1.2.1.43.8.2.1.9.1.1"));
        assert_eq!(index_suffix(PRT_INPUT_CURRENT_LEVEL, "1.3.6.1.2.1.43.8.2.1.10.1.1"), Some(vec![1, 1]));
        assert_eq!(index_suffix(PRT_INPUT_CURRENT_LEVEL, "1.3.6.1.2.1.43.8.2.1.10"), None);
    }

    #[test]
    fn the_fallback_oid_is_the_compliant_two_index_form() {
        let column = PRT_MARKER_SUPPLIES_LEVEL;
        let fallback = format!("{}.1.{}", column, 1);
        assert_eq!(fallback, "1.3.6.1.2.1.43.11.1.1.9.1.1");
        assert!(is_in_column(column, &fallback));
    }
}


#[cfg(test)]
mod walk_tests {
    use super::*;

    fn value(tag: u8, oid: &str, bytes: &[u8]) -> SnmpDecodedValue {
        SnmpDecodedValue {
            oid: oid.to_string(),
            tag,
            value: bytes.to_vec(),
        }
    }

    fn run(answers: Vec<Result<SnmpDecodedValue, String>>, column: &str) -> WalkedColumn {
        let mut iter = answers.into_iter();
        let mut get_next = |_cursor: &str| match iter.next() {
            Some(answer) => answer,
            None => Err("no more answers".to_string()),
        };
        let mut requests = 0;
        let mut diagnostics = Vec::new();
        let mut oid_values = Vec::new();
        walk_with(
            &mut get_next,
            column,
            &mut requests,
            &mut diagnostics,
            &mut oid_values,
        )
    }

    #[test]
    fn a_walk_collects_every_instance_until_the_subtree_ends() {
        let column = PRT_MARKER_SUPPLIES_LEVEL;
        let rows = run(
            vec![
                Ok(value(0x02, "1.3.6.1.2.1.43.11.1.1.9.1.1", &[0x10, 0x68])),
                Ok(value(0x02, "1.3.6.1.2.1.43.11.1.1.9.1.2", &[0x03, 0x70])),
                Ok(value(0x02, "1.3.6.1.2.1.43.11.1.1.10.1.1", &[0x00])),
            ],
            column,
        );
        assert_eq!(rows.len(), 2);
        assert_eq!(value_for_index(column, &rows, 1), Some("4200".to_string()));
        assert_eq!(value_for_index(column, &rows, 2), Some("880".to_string()));
    }

    #[test]
    fn an_end_of_mib_answer_ends_the_walk_without_becoming_a_row() {
        let column = PRT_INPUT_CURRENT_LEVEL;
        let rows = run(
            vec![
                Ok(value(0x02, "1.3.6.1.2.1.43.8.2.1.10.1.1", &[0x00, 0xB4])),
                Ok(value(0x82, "1.3.6.1.2.1.43.8.2.1.10.1.1", b"")),
            ],
            column,
        );
        assert_eq!(rows.len(), 1);
        assert_eq!(value_for_index(column, &rows, 1), Some("180".to_string()));
    }

    #[test]
    fn an_agent_that_answers_the_same_oid_forever_stops_at_one_row() {
        let column = PRT_MARKER_SUPPLIES_LEVEL;
        let stuck: Vec<Result<SnmpDecodedValue, String>> = (0..10)
            .map(|_| Ok(value(0x02, "1.3.6.1.2.1.43.11.1.1.9.1.1", &[0x10, 0x68])))
            .collect();
        let rows = run(stuck, column);
        assert_eq!(rows.len(), 1);
    }

    #[test]
    fn a_timeout_mid_walk_keeps_what_was_already_read() {
        let column = PRT_MARKER_SUPPLIES_LEVEL;
        let rows = run(
            vec![
                Ok(value(0x02, "1.3.6.1.2.1.43.11.1.1.9.1.1", &[0x10, 0x68])),
                Err("timeout".to_string()),
            ],
            column,
        );
        assert_eq!(rows.len(), 1);
        assert_eq!(value_for_index(column, &rows, 1), Some("4200".to_string()));
    }

    #[test]
    fn an_out_of_order_agent_is_read_by_index_not_position() {
        let column = PRT_INPUT_CURRENT_LEVEL;
        let rows = run(
            vec![
                Ok(value(0x02, "1.3.6.1.2.1.43.8.2.1.10.1.2", &[0x00, 0x28])),
                Ok(value(0x02, "1.3.6.1.2.1.43.8.2.1.10.1.1", &[0x00, 0xB4])),
                Ok(value(0x82, "1.3.6.1.2.1.43.8.2.1.10.1.1", b"")),
            ],
            column,
        );
        assert_eq!(value_for_index(column, &rows, 1), Some("180".to_string()));
        assert_eq!(value_for_index(column, &rows, 2), Some("40".to_string()));
    }

    // ---- Area E batch E4: a fake SNMP agent (spec 41.3) and its mandatory partial-reply
    // case (spec 41.4). Written, not compiled, not run.

    /// How the fake agent answers.
    #[derive(Clone, Copy, PartialEq)]
    enum AgentMode {
        /// Answers every OID it holds; error-status 2 (noSuchName) for the rest.
        Full,
        /// Answers only sysDescr; every other OID gets noSuchName.
        OnlySysDescr,
    }

    fn oid_key(oid: &str) -> Vec<u32> {
        oid.split('.').filter_map(|p| p.parse().ok()).collect()
    }

    /// Reads (pdu tag, request id, oid) out of a request this module built.
    fn read_request(bytes: &[u8]) -> Option<(u8, i32, String)> {
        let mut r = BerReader::new(bytes);
        r.read_expected_tag(0x30).ok()?;
        r.read_length().ok()?;
        r.read_expected_tag(0x02).ok()?;
        r.skip_value().ok()?;
        r.read_expected_tag(0x04).ok()?;
        r.skip_value().ok()?;
        let pdu = r.read_any_tag().ok()?;
        r.read_length().ok()?;
        r.read_expected_tag(0x02).ok()?;
        let id = parse_integer(r.read_value_bytes().ok()?).ok()?;
        r.read_expected_tag(0x02).ok()?;
        r.skip_value().ok()?;
        r.read_expected_tag(0x02).ok()?;
        r.skip_value().ok()?;
        r.read_expected_tag(0x30).ok()?;
        r.read_length().ok()?;
        r.read_expected_tag(0x30).ok()?;
        r.read_length().ok()?;
        r.read_expected_tag(0x06).ok()?;
        let oid = decode_oid(r.read_value_bytes().ok()?);
        Some((pdu, id, oid))
    }

    enum FakeValue {
        Text(&'static str),
        Int(i32),
    }

    fn encode_response(request_id: i32, status: i32, oid: &str, value: Option<&FakeValue>) -> Vec<u8> {
        let value_bytes = match value {
            Some(FakeValue::Text(t)) => ber_octet_string(t.as_bytes()),
            Some(FakeValue::Int(i)) => ber_integer(*i),
            None => ber_null(),
        };
        let bind = ber_sequence(&[ber_oid(&encode_oid(oid).unwrap()), value_bytes]);
        let pdu = ber_constructed(
            0xA2,
            &[ber_integer(request_id), ber_integer(status), ber_integer(0), ber_sequence(&[bind])],
        );
        ber_sequence(&[ber_integer(0), ber_octet_string(b"public"), pdu])
    }

    /// Spawns the agent on 127.0.0.1:0 and points this thread's probe at it. Returns a
    /// stop flag and the number of requests it saw.
    fn start_fake_agent(
        mode: AgentMode,
    ) -> (std::sync::Arc<std::sync::atomic::AtomicBool>, std::sync::Arc<std::sync::atomic::AtomicUsize>) {
        use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
        use std::sync::Arc;
        let socket = UdpSocket::bind("127.0.0.1:0").expect("bind fake agent");
        socket.set_read_timeout(Some(Duration::from_millis(100))).unwrap();
        TEST_SNMP_PORT.with(|p| p.set(Some(socket.local_addr().unwrap().port())));
        let stop = Arc::new(AtomicBool::new(false));
        let seen = Arc::new(AtomicUsize::new(0));
        let (stop2, seen2) = (stop.clone(), seen.clone());
        std::thread::spawn(move || {
            let mut table: BTreeMap<Vec<u32>, (String, FakeValue)> = BTreeMap::new();
            let mut put = |oid: &str, v: FakeValue| {
                table.insert(oid_key(oid), (oid.to_string(), v));
            };
            put("1.3.6.1.2.1.1.1.0", FakeValue::Text("Fake Printer 1000"));
            put("1.3.6.1.2.1.1.5.0", FakeValue::Text("fake-host"));
            put("1.3.6.1.2.1.43.5.1.1.17.1", FakeValue::Text("SN-FAKE-1"));
            put("1.3.6.1.2.1.25.3.2.1.3.1", FakeValue::Text("Fake Printer 1000 engine"));
            put("1.3.6.1.2.1.25.3.5.1.1.1", FakeValue::Int(3));
            let mut buf = [0u8; 2048];
            while !stop2.load(Ordering::SeqCst) {
                let Ok((n, from)) = socket.recv_from(&mut buf) else { continue };
                seen2.fetch_add(1, Ordering::SeqCst);
                let Some((pdu, id, oid)) = read_request(&buf[..n]) else { continue };
                let hit = if pdu == 0xA1 {
                    table.range(oid_key(&oid)..).find(|(k, _)| **k != oid_key(&oid))
                } else {
                    table.get_key_value(&oid_key(&oid))
                };
                let answer = match (hit, mode) {
                    (Some((_, (name, v))), AgentMode::Full) => encode_response(id, 0, name, Some(v)),
                    (Some((_, (name, v))), AgentMode::OnlySysDescr) if name == "1.3.6.1.2.1.1.1.0" => {
                        encode_response(id, 0, name, Some(v))
                    }
                    _ => encode_response(id, 2, &oid, None),
                };
                let _ = socket.send_to(&answer, from);
            }
        });
        (stop, seen)
    }

    /// Row 41.3 (fake SNMP server): the probe reads what a live agent holds, over a real
    /// UDP socket, and does not invent what the agent does not hold.
    #[test]
    fn row_41_3_fake_snmp_agent_is_read_over_udp() {
        let (stop, seen) = start_fake_agent(AgentMode::Full);
        let result = probe_printer("127.0.0.1", "public", 900, "e4-full");
        stop.store(true, std::sync::atomic::Ordering::SeqCst);
        assert!(result.reachable);
        assert_eq!(result.sys_descr, "Fake Printer 1000");
        assert_eq!(result.sys_name, "fake-host");
        assert_eq!(result.serial, "SN-FAKE-1");
        assert_eq!(result.hr_device_descr, "Fake Printer 1000 engine");
        assert!(seen.load(std::sync::atomic::Ordering::SeqCst) >= 8, "the base OIDs were all asked");
        assert!(result.trays.is_empty(), "the agent holds no input table, so no trays are invented");
        assert!(result.consumables.is_empty());
        assert!(result.output_trays.is_empty());
        // sysLocation is not in the agent's table: reported=false, empty value.
        let location = result
            .oid_values
            .iter()
            .find(|e| e.oid == "1.3.6.1.2.1.1.6.0")
            .expect("the OID was asked");
        assert!(!location.reported);
        assert_eq!(location.value, "");
    }

    /// Row 41.4 (partial SNMP reply): an agent that answers one OID and refuses the rest
    /// gives that one value, marks the others not reported, and the probe still returns.
    #[test]
    fn row_41_4_partial_snmp_reply_keeps_only_what_was_answered() {
        let (stop, _seen) = start_fake_agent(AgentMode::OnlySysDescr);
        let result = probe_printer("127.0.0.1", "public", 900, "e4-partial");
        stop.store(true, std::sync::atomic::Ordering::SeqCst);
        assert!(result.reachable);
        assert_eq!(result.sys_descr, "Fake Printer 1000");
        assert_eq!(result.serial, "");
        assert_eq!(result.hr_device_descr, "");
        assert!(result.trays.is_empty() && result.consumables.is_empty());
        let reported: Vec<&str> = result
            .oid_values
            .iter()
            .filter(|e| e.reported)
            .map(|e| e.oid.as_str())
            .collect();
        assert_eq!(reported, vec!["1.3.6.1.2.1.1.1.0"]);
    }
}
