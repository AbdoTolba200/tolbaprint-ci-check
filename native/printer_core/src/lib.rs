// Spec 47.2: the engine's CPU guard for the merge and serialize path. Tests and nothing else, so it
// is not compiled into a shipping build; the field budget itself lives in `field_budget`.
#[cfg(test)]
mod perf_budget;
mod label;
mod capabilities;
pub mod discovery;
/// Spec 51.4 (row 51.18): the allow-list every discovery probe is checked against before it is
/// written. One list for the engine, spelled as the Kotlin guard spells it.
mod probe_guard;
mod duplicate_suppression;
#[allow(dead_code)]
mod device_identity;
#[allow(dead_code)]
mod field_budget;
mod field_log;
mod identity;
mod protocol_readers;
mod ipp;
pub mod job_tracking;

/// Spec 47.5: the documented report, generated from the constants in `field_budget`. Two blocks -
/// the five 47.2 field targets and the two 47.3 ratios - each with nothing measured and the device
/// set named as none. `docs/PERFORMANCE_BUDGET.md` carries a copy of this, and
/// `examples/check_performance_budget_doc.rs` fails when that copy stops matching.
///
/// This is a function rather than a test on purpose: the document is not in this crate's tree on
/// every checkout - the public mirror does not carry `docs/` - so a crate test that read it would
/// compile only where the document exists, and a check that works in one checkout is not a check.
pub fn performance_budget_report() -> String {
    let field = field_budget::report(
        &[],
        &field_budget::evaluate(&field_budget::FieldMeasurements::default()),
    );
    let reliability = field_budget::report(
        &[],
        &field_budget::evaluate_reliability(&field_budget::ReliabilityRun::default()),
    );
    format!("{field}\n{reliability}")
}

/// 10.3 Job Tracking: the production poll. The engine's existing Get-Job-Attributes (ipp.rs),
/// asked once per call, and a reply that did not answer is a poll failure rather than a state.
///
/// This lives here rather than in job_tracking.rs because it is the one place the tracker and the
/// transport meet: the tracker itself stays pure, which is what lets its tests drive the answers
/// and the clock without a socket.
pub fn poll_job_state(
    host: &str,
    port: i32,
    path: &str,
    job_id: i32,
    trace: &str,
) -> job_tracking::PollAnswer {
    // Primitives rather than the engine's own endpoint struct, so this function is callable from
    // outside the crate: the struct's module is private, and a caller that could not name the
    // type would have to re-implement the rule to test it - a second copy that agrees only
    // because nothing compares it.
    let input = ipp::IppEndpointInput {
        host: host.to_string(),
        port,
        path: path.to_string(),
        service_type: "_ipp._tcp.local".to_string(),
        protocol_hint: "ipp".to_string(),
        timeout_ms: 3000,
        allow_self_signed_tls: false,
    };
    let result = ipp::get_job_attributes(input, job_id, trace);
    if result.ok && result.job_state > 0 {
        job_tracking::PollAnswer::State(result.job_state)
    } else {
        let detail = if result.error.trim().is_empty() {
            result.reason.clone()
        } else {
            result.error.clone()
        };
        job_tracking::PollAnswer::Failed(detail)
    }
}
mod merge;
mod net;
mod probe;
mod pjl;
mod snmp;
mod snmp_keys;
mod snmp_v3;
mod escl;

use capabilities::models::*;
use capabilities::CapabilityEngine;
use crate::discovery::subnet_choice::SweepRange;
use discovery::{
    adaptive_probe::{adaptive_probe, adaptive_probe_many, ProbeReport},
    display_brand::display_brand,
    adoption,
    port_prober::{PortProber, PortScanProfile},
    protocol_detector::ProtocolDetector,
};
use discovery::device_kind::{
    device_kind_key, legacy_kind_key, service_summary_key, INPUT_UNREADABLE,
};
use device_identity::{
    collect_printer_intelligence, identity_wire_json_optional, network_wire_json,
};
use discovery::discovery_result::DiscoveredDevice;
use merge::MergedCapabilityStatusResult;
use protocol_readers::{pjl_model_from_reply, tls_subject_identity};
use discovery::tls_identity;
use snmp_v3::{from_hex, get_request, parse_response_json};
pub use snmp_keys::AuthProtocol;
use identity::{
    confidence_score, detect_model_family, detect_vendor, normalize_identity,
};
use ipp::{
    attribute_rows_from_json, cancel_job, get_held_jobs, get_job_attributes,
    get_printer_attributes, ipp_error_keyword_from_failure_text, job_state_name,
    last_seen_tls_fingerprint, layout_capabilities_from, print_job, pull_print_support, release_job,
    secure_print_capabilities_from, set_ipp_credentials, set_tls_pin, IppEndpointInput,
};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;
use net::{lpd_send, tcp_probe, tcp_probe_from, tcp_send, tcp_send_with_cancel};
use serde_json::{json, Value};

/// A Rust panic that unwinds out of an `extern "system"` function aborts the whole
/// app process. Run the body of every string-returning JNI entry point through
/// this guard: a panic becomes the fallback string and the process keeps running.
fn catch_native<T>(body: impl FnOnce() -> T) -> Option<T> {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(body)).ok()
}

fn jni_guard(
    env: &mut JNIEnv,
    fallback: &str,
    body: impl FnOnce(&mut JNIEnv) -> jstring,
) -> jstring {
    match catch_native(|| body(env)) {
        Some(value) => value,
        None => env
            .new_string(fallback)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
    }
}

const PANIC_FALLBACK_JSON: &str =
    "{\"ok\":false,\"classification\":\"Limited\",\"reason\":\"Native engine error (internal panic caught).\"}";

#[cfg(test)]
mod jni_guard_tests {
    use super::catch_native;

    #[test]
    fn catch_native_returns_the_value_when_the_body_succeeds() {
        assert_eq!(catch_native(|| 41 + 1), Some(42));
    }

    #[test]
    fn catch_native_turns_a_panic_into_none() {
        let result = catch_native(|| {
            let missing: Option<i32> = None;
            missing.unwrap()
        });
        assert_eq!(result, None);
    }
}

fn to_rust_string(env: &mut JNIEnv, input: JString) -> String {
    env.get_string(&input)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default()
}

fn load_binary(env: &mut JNIEnv, input: JByteArray) -> Vec<u8> {
    env.convert_byte_array(input).unwrap_or_default()
}

fn ipp_input(
    host: String,
    port: jint,
    path: String,
    service_type: String,
    protocol_hint: String,
    timeout_ms: jint,
    allow_self_signed_tls: bool,
) -> IppEndpointInput {
    IppEndpointInput {
        host,
        port,
        path,
        service_type,
        protocol_hint,
        timeout_ms,
        allow_self_signed_tls,
    }
}

fn safe_json_string(value: Value) -> String {
    serde_json::to_string(&value).unwrap_or_else(|_| {
        "{\"ok\":false,\"classification\":\"Unsupported\",\"reason\":\"JSON serialization failed\"}".to_string()
    })
}

fn endpoint_classification(
    host: &str,
    port: i32,
    path: &str,
    service_type: &str,
    protocol_hint: &str,
) -> Value {
    let host_clean = host.trim().trim_matches('.');
    let path_clean = {
        let base = path
            .trim()
            .split('?')
            .next()
            .unwrap_or(path)
            .split('#')
            .next()
            .unwrap_or(path)
            .trim();
        if base.is_empty() {
            "/".to_string()
        } else if base.starts_with('/') {
            base.to_string()
        } else {
            format!("/{}", base)
        }
    };

    if host_clean.is_empty() {
        return json!({
            "ok": false,
            "classification": "Unsupported",
            "reason": "Endpoint host is missing.",
            "host": "",
            "port": if port > 0 { port } else { 0 },
            "path": path_clean,
        });
    }

    let hint = format!("{} {}", protocol_hint, service_type).to_ascii_lowercase();
    let scheme = if hint.contains("ipps") || hint.contains("https") {
        "https"
    } else {
        "http"
    };

    let resolved_port = if port > 0 {
        port
    } else if scheme == "https" {
        443
    } else {
        631
    };

    let endpoint_url = if (scheme == "http" && resolved_port == 80)
        || (scheme == "https" && resolved_port == 443)
    {
        format!("{}://{}{}", scheme, host_clean, path_clean)
    } else {
        format!(
            "{}://{}:{}{}",
            scheme, host_clean, resolved_port, path_clean
        )
    };
    let printer_uri_scheme = if scheme == "https" { "ipps" } else { "ipp" };
    let printer_uri = format!(
        "{}://{}:{}{}",
        printer_uri_scheme, host_clean, resolved_port, path_clean
    );

    let standard_path = matches!(
        path_clean.to_ascii_lowercase().as_str(),
        "/" | "/ipp/print" | "/ipp/printer" | "/printers" | "/printers/"
    );

    let classification = if scheme == "http" && resolved_port == 631 && standard_path {
        "StandardIPP"
    } else if hint.contains("ipp") || scheme == "http" {
        "CustomIPP"
    } else if resolved_port > 0 {
        "ReachableButUnconfirmed"
    } else {
        "Unsupported"
    };

    let reason = match classification {
        "StandardIPP" => "Endpoint matches standard IPP defaults.",
        "CustomIPP" => "Endpoint appears to be IPP with custom path/port/service hint.",
        "ReachableButUnconfirmed" => {
            "Endpoint hint exists but protocol-level confirmation is pending."
        }
        _ => "Endpoint hint is incomplete.",
    };

    json!({
        "ok": true,
        "classification": classification,
        "reason": reason,
        "scheme": scheme,
        "host": host_clean,
        "port": resolved_port,
        "path": path_clean,
        "serviceType": service_type,
        "protocolHint": protocol_hint,
        "endpointUrl": endpoint_url,
        "printerUri": printer_uri,
    })
}

/// §43/§34.20: what the printer said about secure print, from the attribute rows the caller
/// sends and the hold-until keyword it is asking about. The answer carries both hold questions:
/// whether the list holds the keyword asked about, and whether the printer holds jobs at all.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppSecurePrintCapabilities(
    mut env: JNIEnv,
    _class: JClass,
    attributes_json: JString,
    hold_until: JString,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let rows_json = to_rust_string(env, attributes_json);
        let hold = to_rust_string(env, hold_until);
        let capabilities = secure_print_capabilities_from(&attribute_rows_from_json(&rows_json), &hold);
        let json = serde_json::to_string(&capabilities).unwrap_or_else(|_| "{}".to_string());
        env.new_string(json).unwrap().into_raw()
    })
}

/// §6.20-6.26: the layout facts the app may offer, from the attribute rows the caller sends.
/// Borderless is part of the answer by the engine's rule (ipp_extractor::borderless_from): a stated
/// edge above zero rules it out, all four stated at zero allows it, anything else is unknown.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppLayoutCapabilities(
    mut env: JNIEnv,
    _class: JClass,
    attributes_json: JString,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let rows_json = to_rust_string(env, attributes_json);
        let layout = layout_capabilities_from(&attribute_rows_from_json(&rows_json));
        let json = serde_json::to_string(&layout).unwrap_or_else(|_| "{}".to_string());
        env.new_string(json).unwrap().into_raw()
    })
}

/// §34.26: whether a chosen margin is one the printer advertised, asked by the app before it sends.
/// The engine holds no capability set at submit time, so the check travels with the margins JSON the
/// app already has - the same object it read the values from - and goes through the same rule the
/// capability side uses (models::validate_margin_choice_against). An empty string means the choice is
/// valid; anything else is the sentence to refuse with, never a code.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeValidateMarginChoice(
    mut env: JNIEnv,
    _class: JClass,
    margins_json: JString,
    top: jint,
    bottom: jint,
    left: jint,
    right: jint,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let json = to_rust_string(env, margins_json);
        let text = match serde_json::from_str::<JobSettingSupport>(&json) {
            Ok(support) => validate_margin_choice_against(
                &support,
                Some(top as i64),
                Some(bottom as i64),
                Some(left as i64),
                Some(right as i64),
            )
            .err()
            .unwrap_or_default(),
            Err(_) => "The printer's margin answer could not be read, so no margin was sent."
                .to_string(),
        };
        env.new_string(text).unwrap().into_raw()
    })
}

/// A plan that could not be built says so, rather than arriving as an empty plan that would
/// send no attributes at all.
#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct PlanFailure {
    plan_error: String,
}

/// §6.3 / §6.13-6.20: the IPP job-template attribute plan, from the payload's raw fields.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppJobAttributePlan(
    mut env: JNIEnv,
    _class: JClass,
    input_json: JString,
) -> jstring {
    jni_guard(&mut env, "{\"planError\":\"the plan did not run\"}", |env| {
        let json = to_rust_string(env, input_json);
        let answer = match serde_json::from_str::<ipp::JobAttributePlanInput>(&json) {
            Ok(input) => serde_json::to_string(&ipp::build_job_attribute_plan(&input)),
            Err(error) => Ok(serde_json::to_string(&PlanFailure { plan_error: error.to_string() })
                .unwrap_or_else(|_| "{\"planError\":\"unencodable\"}".to_string())),
        };
        let answer = answer.unwrap_or_else(|_| "{\"planError\":\"unencodable\"}".to_string());
        env.new_string(answer).unwrap().into_raw()
    })
}

/// §Copies ownership: the copies strategy for one IPP Print-Job.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppCopiesDecision(
    mut env: JNIEnv,
    _class: JClass,
    requested_copies: jint,
    copies_supported_reported: jboolean,
    supports_requested_copies: jboolean,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let decision = ipp::copies_decision(
            requested_copies,
            copies_supported_reported != 0,
            supports_requested_copies != 0,
        );
        let json = serde_json::to_string(&decision).unwrap_or_else(|_| "{}".to_string());
        env.new_string(json).unwrap().into_raw()
    })
}

/// Page-range ownership: "All" when a prepared document was already filtered to the selection.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEffectivePageRange(
    mut env: JNIEnv,
    _class: JClass,
    has_prepared_filtered_document: jboolean,
    page_range_text: JString,
    payload_page_range: JString,
) -> jstring {
    jni_guard(&mut env, "All", |env| {
        let text = to_rust_string(env, page_range_text);
        let payload = to_rust_string(env, payload_page_range);
        let answer = ipp::effective_page_range(has_prepared_filtered_document != 0, &text, &payload);
        env.new_string(answer).unwrap().into_raw()
    })
}

/// RFC 8011 job-state name for a raw job-state value. The mapping is the engine's, so the
/// app does not carry a second copy of it.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppJobStateName(
    mut env: JNIEnv,
    _class: JClass,
    state: jint,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        env.new_string(job_state_name(state)).unwrap().into_raw()
    })
}

/// §11.2: the IPP error keyword a failure text carries, or "" when it carries none.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppErrorKeyword(
    mut env: JNIEnv,
    _class: JClass,
    failure_text: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let text = to_rust_string(env, failure_text);
        env.new_string(ipp_error_keyword_from_failure_text(&text))
            .unwrap()
            .into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeNormalizeIdentity(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let raw = to_rust_string(env, input);
        let normalized = normalize_identity(&raw);
        env.new_string(normalized).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeConfidenceScore(
    mut env: JNIEnv,
    _class: JClass,
    normalized_input: JString,
) -> jint {
    let text = to_rust_string(&mut env, normalized_input);
    confidence_score(&text) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDetectVendor(
    mut env: JNIEnv,
    _class: JClass,
    normalized_input: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let text = to_rust_string(env, normalized_input);
        let vendor = detect_vendor(&text);
        env.new_string(vendor).unwrap().into_raw()
    })
}

/// 51.21/51.24/6.20: which kind the card calls this device, decided in the engine. The answer is a
/// key the Kotlin side maps to the card's own words; an unknown key, and `INPUT_UNREADABLE`, make it
/// throw rather than print a default. See `discovery::device_kind`.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDeviceKindKey(
    mut env: JNIEnv,
    _class: JClass,
    input_json: JString,
) -> jstring {
    jni_guard(&mut env, INPUT_UNREADABLE, |env| {
        let input = to_rust_string(env, input_json);
        env.new_string(device_kind_key(&input)).unwrap().into_raw()
    })
}

/// 51.16/51.21/6.20: the service line for one device - `NOTHING_CONFIRMED`, `MANAGED_PRINTER`, or
/// `SERVICES:` and the tokens that answered. Decided in the engine with the kind, from the same
/// stored row, so the two lines cannot disagree.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeServiceSummaryKey(
    mut env: JNIEnv,
    _class: JClass,
    input_json: JString,
) -> jstring {
    jni_guard(&mut env, INPUT_UNREADABLE, |env| {
        let input = to_rust_string(env, input_json);
        env.new_string(service_summary_key(&input)).unwrap().into_raw()
    })
}

/// 6.20/51.21: the fallback answer alone - ports, then the identity text, then the one sentence for
/// "nothing confirmed". Same key vocabulary, same input shape.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeLegacyKindKey(
    mut env: JNIEnv,
    _class: JClass,
    input_json: JString,
) -> jstring {
    jni_guard(&mut env, INPUT_UNREADABLE, |env| {
        let input = to_rust_string(env, input_json);
        env.new_string(legacy_kind_key(&input)).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDetectModelFamily(
    mut env: JNIEnv,
    _class: JClass,
    normalized_input: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let text = to_rust_string(env, normalized_input);
        let model = detect_model_family(&text);
        env.new_string(model).unwrap().into_raw()
    })
}

/// 51.6: the model a `@PJL INFO ID` reply names, decided in the engine.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativePjlModelFromReply(
    mut env: JNIEnv,
    _class: JClass,
    response: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let text = to_rust_string(env, response);
        let model = pjl_model_from_reply(&text);
        env.new_string(model).unwrap().into_raw()
    })
}

/// 51.8: the CN and O of a subject DN, decided in the engine. Answers JSON so both fields cross in
/// one call: {"commonName": "...", "organization": "..."}.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTlsSubjectIdentity(
    mut env: JNIEnv,
    _class: JClass,
    subject_dn: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let text = to_rust_string(env, subject_dn);
        let (common_name, organization) = tls_subject_identity(&text);
        let json = safe_json_string(json!({
            "commonName": common_name,
            "organization": organization
        }));
        env.new_string(json).unwrap().into_raw()
    })
}

/// 51.8 + 51.40: the certificate the device on `port` presents, as what the read established. The
/// handshake, the socket read and the subject walk are the engine's; Kotlin calls this instead of
/// opening its own TLS socket. Answers the state as JSON - {"state":"read","commonName":"...",
/// "organization":"..."}, {"state":"namedNothing"}, or {"state":"notRead","kind":"...","reason":"..."}
/// - the same shape the PJL identity read answers, so a refused port and a device that named nothing
/// stay two different records. Nothing here throws and nothing is shown to the user: a closed port is
/// the normal state of most hosts on a /24.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTlsIdentityOf(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host = to_rust_string(env, host);
        let port = if port <= 0 || port > 65535 { 443 } else { port as u16 };
        let timeout = std::time::Duration::from_millis(if timeout_ms <= 0 { 1200 } else { timeout_ms as u64 });
        // 51.40: the state crosses, not a defaulted empty identity. `unwrap_or_default` used to stand
        // here, and it is why a refused port was recorded as a device that answered and named nothing.
        let read = tls_identity::read_tls_identity(&host, port, timeout);
        let json = safe_json_string(json!(read));
        env.new_string(json).unwrap().into_raw()
    })
}

/// 16/51: the eSCL capability answer for one host, trying the given ports in order. The GET and the
/// XML parse both run here; Kotlin marshals and nothing else. An answer with `available: false` and a
/// reason is a device that said nothing, which is not the same as an exception.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEsclCapabilities(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    ports: JString,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host = to_rust_string(env, host);
        let ports_text = to_rust_string(env, ports);
        let ports: Vec<i32> = ports_text
            .split(',')
            .filter_map(|part| part.trim().parse::<i32>().ok())
            .collect();
        let timeout = std::time::Duration::from_millis(if timeout_ms <= 0 { 1500 } else { timeout_ms as u64 });
        let capabilities = escl::probe_first(&host, &ports, timeout);
        let json = safe_json_string(json!(capabilities));
        env.new_string(json).unwrap().into_raw()
    })
}

/// 16/51: the same parse for an XML document the caller already holds. Separate from the network read
/// so a caller with bytes in hand does not open a socket to decide what they say.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEsclCapabilitiesFromXml(
    mut env: JNIEnv,
    _class: JClass,
    xml: JString,
    source_url: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let xml = to_rust_string(env, xml);
        let source_url = to_rust_string(env, source_url);
        let capabilities = escl::parse_capabilities(&xml, &source_url);
        let json = safe_json_string(json!(capabilities));
        env.new_string(json).unwrap().into_raw()
    })
}

/// The device card's make, from the identity text the probe joined. Verbatim port of the Kotlin
/// table it replaces (`PrinterNetworkTools.detectBrand`), order and tokens included, so no card
/// changes value. See `discovery::display_brand`.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDisplayBrand(
    mut env: JNIEnv,
    _class: JClass,
    identity_text: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let text = to_rust_string(env, identity_text);
        let brand = display_brand(&text);
        env.new_string(brand).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAnalyzeIdentity(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let raw = to_rust_string(env, input);
        // Spec 4.2/4.5: the classifier's fields plus the thirteen identity fields, the
        // unknown list and how the model was resolved. Additive keys only.
        let json = safe_json_string(identity_wire_json_optional(&raw, None));
        env.new_string(json).unwrap().into_raw()
    })
}

/// Spec 4.2 with the printer's own PJL text: same JSON as nativeAnalyzeIdentity, plus a
/// firmware version when `@PJL INFO CONFIG` stated one. A second JNI export rather than a
/// second parameter, because the JVM resolves a native method by name and signature: a
/// two-parameter export under the old name would leave every existing one-argument caller
/// with an unsatisfied link. An empty or blank `pjl_config` returns exactly what the
/// one-argument call returns.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAnalyzeIdentityWithPjl(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
    pjl_config: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let raw = to_rust_string(env, input);
        let pjl = to_rust_string(env, pjl_config);
        let json = safe_json_string(identity_wire_json_optional(&raw, Some(&pjl)));
        env.new_string(json).unwrap().into_raw()
    })
}

/// Spec 4.3: the network block for one printer, from the facts discovery observed.
/// `facts_json` is an object with any of supportedProtocols, openPorts, responseTimeMs,
/// lastSeenMs, lastSuccessfulCommunicationMs, signalDbm; anything absent stays empty or
/// null. Malformed input yields the all-unknown block, never an invented value.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeNetworkInfo(
    mut env: JNIEnv,
    _class: JClass,
    facts_json: JString,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let raw = to_rust_string(env, facts_json);
        let facts = serde_json::from_str::<serde_json::Value>(&raw)
            .unwrap_or_else(|_| json!({}));
        let json = safe_json_string(network_wire_json(&facts));
        env.new_string(json).unwrap().into_raw()
    })
}

/// Spec 4.1: collect everything the sources hold for one discovered printer.
/// `device_json` is a discovery record (DiscoveredDevice). `device_id`, `pjl_config`,
/// `capabilities_json` and `status_json` are optional: an empty or unreadable one counts
/// as absent, never as a guess. A discovery record that cannot be read answers ok=false.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCollectPrinterIntelligence(
    mut env: JNIEnv,
    _class: JClass,
    device_json: JString,
    device_id: JString,
    pjl_config: JString,
    capabilities_json: JString,
    status_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let device_text = to_rust_string(env, device_json);
        let device = match serde_json::from_str::<DiscoveredDevice>(&device_text) {
            Ok(device) => device,
            Err(error) => {
                let json = safe_json_string(json!({
                    "ok": false,
                    "reason": format!("discovery record could not be read: {}", error)
                }));
                return env.new_string(json).unwrap().into_raw();
            }
        };
        let device_id_text = to_rust_string(env, device_id);
        let pjl_text = to_rust_string(env, pjl_config);
        let capabilities_text = to_rust_string(env, capabilities_json);
        let status_text = to_rust_string(env, status_json);
        let capabilities = serde_json::from_str::<PrinterCapabilities>(&capabilities_text).ok();
        let status = serde_json::from_str::<MergedCapabilityStatusResult>(&status_text).ok();
        let identity_hint = device_id_text.trim();
        let intelligence = collect_printer_intelligence(
            &device,
            if identity_hint.is_empty() {
                None
            } else {
                Some(identity_hint)
            },
            Some(pjl_text.as_str()),
            capabilities.as_ref(),
            status.as_ref(),
        );
        let json = safe_json_string(intelligence.to_wire_json());
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeClassifyEndpoint(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let path_value = to_rust_string(env, path);
        let service_value = to_rust_string(env, service_type);
        let hint_value = to_rust_string(env, protocol_hint);
        let json = safe_json_string(endpoint_classification(
            &host_value,
            port,
            &path_value,
            &service_value,
            &hint_value,
        ));
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppSetCredentials(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    user: JString,
    password: JString,
) {
    let host_value = to_rust_string(&mut env, host);
    let user_value = to_rust_string(&mut env, user);
    let password_value = to_rust_string(&mut env, password);
    set_ipp_credentials(&host_value, port, &user_value, &password_value);
}

/// Spec 42: register (or clear with "") the trusted TLS fingerprint for host:port.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppSetTlsPin(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    fingerprint: JString,
) -> jint {
    let host_value = to_rust_string(&mut env, host);
    let fp_value = to_rust_string(&mut env, fingerprint);
    if set_tls_pin(&host_value, port, &fp_value) { 1 } else { 0 }
}

/// Spec 42: SHA-256 fingerprint the last handshake to host:port presented ("" = none).
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppLastTlsFingerprint(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let host_value = to_rust_string(env, host);
        env.new_string(last_seen_tls_fingerprint(&host_value, port)).unwrap().into_raw()
    })
}

/// Spec 42: the last handshake to host:port as one JSON object (fingerprint, notAfter,
/// expired, pinned, pinMismatch, code, pinnedFingerprint, presentedFingerprint).
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppLastTlsStatus(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let host_value = to_rust_string(env, host);
        env.new_string(ipp::last_tls_status_json(&host_value, port)).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppGetPrinterAttributes(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
    request_trace_id: JString,
    allow_self_signed_tls: jboolean,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let input = ipp_input(
            to_rust_string(env, host),
            port,
            to_rust_string(env, path),
            to_rust_string(env, service_type),
            to_rust_string(env, protocol_hint),
            timeout_ms,
            allow_self_signed_tls != 0,
        );
        let trace_id = to_rust_string(env, request_trace_id);
        let result = get_printer_attributes(input, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "operation": "Get-Printer-Attributes",
                "classification": "Unsupported",
                "reason": "Rust JSON serialization failed for Get-Printer-Attributes."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppGetJobAttributes(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
    request_trace_id: JString,
    job_id: jint,
    allow_self_signed_tls: jboolean,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let input = ipp_input(
            to_rust_string(env, host),
            port,
            to_rust_string(env, path),
            to_rust_string(env, service_type),
            to_rust_string(env, protocol_hint),
            timeout_ms,
            allow_self_signed_tls != 0,
        );
        let trace_id = to_rust_string(env, request_trace_id);
        let result = get_job_attributes(input, job_id, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "operation": "Get-Job-Attributes",
                "classification": "Unsupported",
                "reason": "Rust JSON serialization failed for Get-Job-Attributes."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppCancelJob(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
    request_trace_id: JString,
    job_id: jint,
    message: JString,
    allow_self_signed_tls: jboolean,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let input = ipp_input(
            to_rust_string(env, host),
            port,
            to_rust_string(env, path),
            to_rust_string(env, service_type),
            to_rust_string(env, protocol_hint),
            timeout_ms,
            allow_self_signed_tls != 0,
        );
        let trace_id = to_rust_string(env, request_trace_id);
        let message_value = to_rust_string(env, message);
        let result = cancel_job(input, job_id, &message_value, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "operation": "Cancel-Job",
                "classification": "Unsupported",
                "reason": "Rust JSON serialization failed for Cancel-Job."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppGetHeldJobs(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
    request_trace_id: JString,
    allow_self_signed_tls: jboolean,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let input = ipp_input(
            to_rust_string(env, host),
            port,
            to_rust_string(env, path),
            to_rust_string(env, service_type),
            to_rust_string(env, protocol_hint),
            timeout_ms,
            allow_self_signed_tls != 0,
        );
        let trace_id = to_rust_string(env, request_trace_id);
        let result = get_held_jobs(input, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "operation": "Get-Jobs",
                "classification": "Unsupported",
                "reason": "Rust JSON serialization failed for Get-Jobs.",
                "outcome": "failed",
                "jobs": []
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppReleaseJob(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
    request_trace_id: JString,
    job_id: jint,
    job_password: JString,
    allow_self_signed_tls: jboolean,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let input = ipp_input(
            to_rust_string(env, host),
            port,
            to_rust_string(env, path),
            to_rust_string(env, service_type),
            to_rust_string(env, protocol_hint),
            timeout_ms,
            allow_self_signed_tls != 0,
        );
        let trace_id = to_rust_string(env, request_trace_id);
        let password = to_rust_string(env, job_password);
        let result = release_job(input, job_id, &password, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "operation": "Release-Job",
                "classification": "Unsupported",
                "reason": "Rust JSON serialization failed for Release-Job."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppPullPrintSupport(
    mut env: JNIEnv,
    _class: JClass,
    attributes_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let raw = to_rust_string(env, attributes_json);
        let json = pull_print_support(&raw);
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppPrintJob(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    path: JString,
    service_type: JString,
    protocol_hint: JString,
    request_trace_id: JString,
    document_name: JString,
    mime_type: JString,
    copies: jint,
    job_options_json: JString,
    allow_self_signed_tls: jboolean,
    timeout_ms: jint,
    payload: JByteArray,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let input = ipp_input(
            to_rust_string(env, host),
            port,
            to_rust_string(env, path),
            to_rust_string(env, service_type),
            to_rust_string(env, protocol_hint),
            timeout_ms,
            allow_self_signed_tls != 0,
        );
        let payload = load_binary(env, payload);
        let trace_id = to_rust_string(env, request_trace_id);
        // Spec: an option set that does not parse is refused, never replaced by the defaults.
        // The defaults drop the user's media, sides and colour and clear the secure-print PIN.
        let job_options =
            match ipp::parse_job_options(&to_rust_string(env, job_options_json)) {
                Ok(options) => options,
                Err(error) => {
                    let refused =
                        ipp::job_options_refusal("Print-Job", input, &trace_id, &error);
                    let json = serde_json::to_string(&refused).unwrap_or_else(|_| {
                        safe_json_string(json!({
                            "ok": false,
                            "operation": "Print-Job",
                            "classification": "Unsupported",
                            "reason": "INVALID_JOB_OPTIONS",
                            "error": "The job options could not be read, so nothing was sent."
                        }))
                    });
                    return env.new_string(json).unwrap().into_raw();
                }
            };
        let result = print_job(
            input,
            &to_rust_string(env, document_name),
            &to_rust_string(env, mime_type),
            &payload,
            copies,
            job_options,
            &trace_id,
        );
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "operation": "Print-Job",
                "classification": "Unsupported",
                "reason": "Rust JSON serialization failed for Print-Job."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSnmpProbe(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    community: JString,
    request_trace_id: JString,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let community_value = to_rust_string(env, community);
        let trace_id = to_rust_string(env, request_trace_id);
        let result = snmp::probe_printer(&host_value, &community_value, timeout_ms, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "classification": "Limited",
                "reason": "Rust JSON serialization failed for SNMP probe.",
                "traceRequestId": trace_id,
                "host": host_value,
                "community": community_value
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// The auth protocol as the settings screen stores it. An unknown name is refused rather than
/// read as `NONE`: a request that asked for authentication must never go out unauthenticated
/// because a spelling changed on one side of the bridge.
pub fn snmp_v3_auth_protocol(name: &str) -> Option<snmp_keys::AuthProtocol> {
    match name.trim().to_ascii_uppercase().as_str() {
        "" | "NONE" => Some(snmp_keys::AuthProtocol::None),
        "MD5" => Some(snmp_keys::AuthProtocol::Md5),
        "SHA1" => Some(snmp_keys::AuthProtocol::Sha1),
        _ => None,
    }
}

/// §51.9 SNMP v3 identity read. The BER writer, the key localization and the two-step exchange are
/// the engine's (`snmp_v3.rs`); this is only the door Kotlin knocks on, so the app stops carrying a
/// second SNMP encoder and a second copy of the RFC 3414 rules.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSnmpV3Probe(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    user: JString,
    auth_protocol: JString,
    auth_passphrase: JString,
    timeout_ms: jint,
    port: jint,
    evidence_ports: JString,
    band: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let user_value = to_rust_string(env, user);
        let protocol_name = to_rust_string(env, auth_protocol);
        let passphrase_value = to_rust_string(env, auth_passphrase);
        let Some(auth_protocol_value) = snmp_v3_auth_protocol(&protocol_name) else {
            return env
                .new_string(
                    safe_json_string(json!({
                        "ok": false,
                        "engineId": "",
                        "values": {},
                        "reason": format!("SNMP v3 auth protocol not recognised: {protocol_name}"),
                    })),
                )
                .unwrap()
                .into_raw();
        };
        let credentials = snmp_v3::SnmpV3Credentials {
            user: user_value,
            auth_protocol: auth_protocol_value,
            auth_passphrase: passphrase_value,
        };
        // §51.9: the credential only goes to a private-LAN host that has already shown printer
        // evidence. The refusal is a result with a reason, so the log says which condition failed.
        let evidence = snmp_v3::PrinterEvidence {
            ports: to_rust_string(env, evidence_ports)
                .split(',')
                .filter_map(|part| part.trim().parse::<u16>().ok())
                .collect(),
            band: match to_rust_string(env, band).trim() {
                "PrinterCandidate" => Some(discovery::fingerprint::Band::PrinterCandidate),
                "ConfirmedPrinter" => Some(discovery::fingerprint::Band::ConfirmedPrinter),
                _ => None,
            },
        };
        let result = snmp_v3::probe_guarded(&host_value, &credentials, timeout_ms, port, &evidence);
        let json = serde_json::to_string(&snmp_v3::probe_result_json(&result)).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "engineId": "",
                "values": {},
                "reason": "Rust JSON serialization failed for SNMP v3 probe.",
                "host": host_value,
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// §51.40: the identity read, with its state, as JSON. The one identity export on this bridge.
///
/// The bare-model export this replaced is gone, and so is the Kotlin wrapper that called it: the app
/// reads this symbol from `RustNetBridge.pjlIdentityRead` and parses the states in
/// `PjlIdentityReader.parse`. Nothing in the tree names the old symbol any more, which is the
/// condition the removal was waiting for.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativePjlIdentityIdJson(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
) -> jstring {
    // Wire shape, the literals the boundary lane parses:
    // {"state":"read","model":"<model>"} | {"state":"namedNothing"} |
    // {"state":"notRead","kind":"noAnswer"|"undecodable"|"unreachable"|"noHost","reason":"<prose>"}
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let read = pjl::read_identity_id(&host_value, port, timeout_ms);
        let json = serde_json::to_string(&read).unwrap_or_else(|_| {
            safe_json_string(json!({
                "state": "notRead",
                "kind": "unreachable",
                "reason": "the identity read could not be serialized",
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativePjlProbe(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    request_trace_id: JString,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let trace_id = to_rust_string(env, request_trace_id);
        let result = pjl::probe(&host_value, port, timeout_ms, &trace_id);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "classification": "Limited",
                "reason": "Rust JSON serialization failed for PJL probe.",
                "traceRequestId": trace_id,
                "host": host_value,
                "port": port
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMergeCapabilityStatus(
    mut env: JNIEnv,
    _class: JClass,
    ipp_result_json: JString,
    snmp_result_json: JString,
    pjl_result_json: JString,
    request_trace_id: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let ipp_json = to_rust_string(env, ipp_result_json);
        let snmp_json = to_rust_string(env, snmp_result_json);
        let pjl_json = to_rust_string(env, pjl_result_json);
        let trace_id = to_rust_string(env, request_trace_id);

        let merged = merge::merge_capability_status(&ipp_json, &snmp_json, &pjl_json, &trace_id);
        let json = serde_json::to_string(&merged).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "classification": "Unknown",
                "reason": "Rust JSON serialization failed for merged capability/status.",
                "traceRequestId": trace_id
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// The reply for a probe that never ran because the address it was told to leave by is not an IP
/// address. `reachable` is JSON null, not false.
///
/// This is the one place the app produced a wrong answer rather than an incomplete one: the probe
/// was never sent, and the reply said the host was not reachable. `optBoolean` on the Kotlin side
/// read the false, `PrinterNetworkTools.pingAnswer` turned it into `PortAnswer.Closed`, and the
/// person was told a printer was closed when the phone had refused to send. Unknown is the honest
/// answer, and the reply already carries `reason` and `error` to say why - the same shape
/// `ReachabilityResult` uses when it serialises null for an unknown reachability.
fn bad_local_address_reply(
    host: &str,
    port: i32,
    timeout_ms: i32,
    local_value: &str,
) -> serde_json::Value {
    json!({
        "ok": false,
        "host": host,
        "port": port,
        "timeoutMs": timeout_ms,
        "reachable": serde_json::Value::Null,
        "portOpen": false,
        "latencyMs": 0,
        "reason": format!(
            "localAddress {:?} is not an IP address, so the probe did not run.",
            local_value
        ),
        "error": "BAD_LOCAL_ADDRESS"
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTcpProbe(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
    local_address: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        // The wire carries "" when the caller has no interface fact; the boundary turns that into
        // None once, so the probe itself carries an Option and never an empty string that could be
        // mistaken for an address. A value that is not an IP address is refused rather than dropped.
        let local_value = to_rust_string(env, local_address);
        let local_address: Option<std::net::IpAddr> = if local_value.trim().is_empty() {
            None
        } else {
            match local_value.trim().parse() {
                Ok(address) => Some(address),
                Err(_) => {
                    return env
                        .new_string(safe_json_string(bad_local_address_reply(
                            &host_value,
                            port,
                            timeout_ms,
                            &local_value,
                        )))
                        .unwrap()
                        .into_raw()
                }
            }
        };
        let result = tcp_probe_from(&host_value, port, timeout_ms, local_address);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "host": host_value,
                "port": port,
                "timeoutMs": timeout_ms,
                "reachable": false,
                "portOpen": false,
                "latencyMs": 0,
                "reason": "Rust JSON serialization failed for TCP probe.",
                "error": "serialization_failed"
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeResolveHost(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let result = probe::resolve_host(&host_value);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "host": host_value,
                "resolved": serde_json::Value::Null,
                "addresses": Vec::<String>::new(),
                "reason": "Rust JSON serialization failed for the host resolution."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeReverseDns(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let result = probe::reverse_dns(&host_value);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "host": host_value,
                "name": "",
                "ok": false,
                "reason": "Rust JSON serialization failed for the reverse lookup."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeReachability(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let result = probe::reachable(&host_value, timeout_ms);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "host": host_value,
                "timeoutMs": timeout_ms,
                "reachable": serde_json::Value::Null,
                "method": "none",
                "icmp": "not attempted",
                "latencyMs": 0,
                "reason": "Rust JSON serialization failed for the reachability answer."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// The marker set a Get-Printer-Attributes answer reported, decoded by the engine.
///
/// The attributes arrive as the JSON array the caller already holds: objects with `name`, `value`
/// and, when it knows it, `tag`. A tag the caller cannot supply defaults to 0x41 (text), which is
/// never an out-of-band value, so nothing is dropped that the caller meant to send.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMarkerSupplies(
    mut env: JNIEnv,
    _class: JClass,
    attributes_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let raw = to_rust_string(env, attributes_json);
        let attributes = parse_reported_attributes(&raw);
        let supplies = capabilities::ipp_extractor::marker_supplies(&attributes);
        let json = serde_json::to_string(&json!({ "supplies": supplies }))
            .unwrap_or_else(|_| safe_json_string(json!({ "supplies": serde_json::Value::Null })));
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeStoredMarkerSupplies(
    mut env: JNIEnv,
    _class: JClass,
    capabilities_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let raw = to_rust_string(env, capabilities_json);
        let supplies = capabilities::ipp_extractor::stored_marker_supplies(&raw);
        let json = serde_json::to_string(&json!({ "supplies": supplies }))
            .unwrap_or_else(|_| safe_json_string(json!({ "supplies": serde_json::Value::Null })));
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMarkerSuppliesInto(
    mut env: JNIEnv,
    _class: JClass,
    capabilities_json: JString,
    attributes_json: JString,
    verified_at_ms: jlong,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let existing = to_rust_string(env, capabilities_json);
        let raw = to_rust_string(env, attributes_json);
        let attributes = parse_reported_attributes(&raw);
        let supplies = capabilities::ipp_extractor::marker_supplies(&attributes);
        let stored = capabilities::ipp_extractor::with_marker_supplies(
            &existing,
            supplies.as_deref(),
            verified_at_ms,
        );
        let json = serde_json::to_string(&json!({ "capabilitiesJson": stored }))
            .unwrap_or_else(|_| safe_json_string(json!({ "capabilitiesJson": serde_json::Value::Null })));
        env.new_string(json).unwrap().into_raw()
    })
}

fn parse_reported_attributes(raw: &str) -> Vec<capabilities::ipp_extractor::ReportedAttribute> {
    let value: serde_json::Value = match serde_json::from_str(raw) {
        Ok(value) => value,
        Err(_) => return Vec::new(),
    };
    let rows = match value.as_array() {
        Some(rows) => rows,
        None => return Vec::new(),
    };
    let mut out = Vec::new();
    for row in rows {
        let name = row.get("name").and_then(|value| value.as_str()).unwrap_or("");
        if name.is_empty() {
            continue;
        }
        let value_text = match row.get("value") {
            Some(serde_json::Value::String(text)) => text.clone(),
            Some(serde_json::Value::Number(number)) => number.to_string(),
            Some(serde_json::Value::Bool(flag)) => flag.to_string(),
            _ => continue,
        };
        out.push(capabilities::ipp_extractor::ReportedAttribute {
            name: name.to_string(),
            tag: row
                .get("tag")
                .and_then(|value| value.as_u64())
                .map(|value| value as u8)
                .unwrap_or(0x41),
            value: value_text,
            group: row
                .get("group")
                .and_then(|value| value.as_str())
                .unwrap_or("printer-description")
                .to_string(),
        });
    }
    out
}

/// An mDNS discovery run: the engine listens, asks and reads, and says whether it listened.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsDiscover(
    mut env: JNIEnv,
    _class: JClass,
    service_types_json: JString,
    timeout_ms: jint,
    interface_address: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let raw_types = to_rust_string(env, service_types_json);
        let interface = to_rust_string(env, interface_address);
        let service_types: Vec<String> = serde_json::from_str(&raw_types).unwrap_or_default();
        let outcome = discovery::mdns_wire::discover(&service_types, timeout_ms, &interface);
        let services: Vec<serde_json::Value> = outcome
            .services
            .iter()
            .map(|service| {
                let txt: Vec<serde_json::Value> = service
                    .txt
                    .iter()
                    .map(|(key, value)| json!({ "key": key, "value": value }))
                    .collect();
                json!({
                    "serviceName": service.service_name,
                    "serviceType": service.service_type,
                    "hostAddress": service.host_address,
                    "port": service.port,
                    "txt": txt,
                    "interfaceAddress": service.interface_address,
                })
            })
            .collect();
        let json = serde_json::to_string(&json!({
            "listened": outcome.listened,
            "ok": outcome.ok,
            "reason": outcome.reason,
            "services": services,
        }))
        .unwrap_or_else(|_| {
            safe_json_string(json!({
                "listened": false,
                "ok": false,
                "reason": "Rust JSON serialization failed for the mDNS run.",
                "services": Vec::<serde_json::Value>::new()
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// Spec 47.4: one stage result in, the whole opt-in field log out as JSON. Empty when the engine
/// refused the request, so the caller keeps what it had rather than logging something the rule
/// forbids.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFieldLogRecord(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(field_log::record_json(&request))
            .unwrap()
            .into_raw()
    })
}

/// Whether a host is on a private LAN. The rule is the engine's; Kotlin asks it here.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIsPrivateLanHost(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let answer = if discovery::network_trust::is_private_lan_host(&host_value) {
            "true"
        } else {
            "false"
        };
        env.new_string(answer).unwrap().into_raw()
    })
}

/// 50.13: the cancel flag a LAN send asks between socket writes.
///
/// The flag is owned by Rust and handed to Kotlin as an opaque pointer, because a Kotlin AtomicBoolean is not a
/// `&AtomicBool` and reading one across the bridge would mean an upcall per write. Kotlin creates one per
/// submission, sets it when the person cancels, and frees it when the send returns - one owner, one lifetime.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCancelFlagNew(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    let flag = Box::new(std::sync::atomic::AtomicBool::new(false));
    Box::into_raw(flag) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCancelFlagSet(
    _env: JNIEnv,
    _class: JClass,
    pointer: jlong,
) {
    if pointer == 0 {
        return;
    }
    // Safety: the pointer came from nativeCancelFlagNew and Kotlin frees it only after the send returns.
    let flag = unsafe { &*(pointer as *const std::sync::atomic::AtomicBool) };
    flag.store(true, std::sync::atomic::Ordering::Relaxed);
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCancelFlagFree(
    _env: JNIEnv,
    _class: JClass,
    pointer: jlong,
) {
    if pointer == 0 {
        return;
    }
    // Safety: one free per pointer, by the owner that created it.
    unsafe {
        drop(Box::from_raw(pointer as *mut std::sync::atomic::AtomicBool));
    }
}

/// 50.13: the LAN send, with the flag that stops it. Same answer shape as nativeTcpSend - `bytesSent` is how
/// much reached the socket before the cancel, which is the count 50.13.a needs to say "cancelled after N bytes".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTcpSendCancelable(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
    payload: JByteArray,
    cancel_pointer: jlong,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let payload_bytes = load_binary(env, payload);
        let cancel = if cancel_pointer == 0 {
            None
        } else {
            // Safety: the pointer is the owner's, alive for the whole call.
            Some(unsafe { &*(cancel_pointer as *const std::sync::atomic::AtomicBool) })
        };
        let result = tcp_send_with_cancel(&host_value, port, &payload_bytes, timeout_ms, cancel);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "host": host_value,
                "port": port,
                "timeoutMs": timeout_ms,
                "bytesSent": 0,
                "reason": "Rust JSON serialization failed for TCP send.",
                "error": "serialization_failed"
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTcpSend(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
    payload: JByteArray,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let payload_bytes = load_binary(env, payload);
        let result = tcp_send(&host_value, port, &payload_bytes, timeout_ms);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "host": host_value,
                "port": port,
                "timeoutMs": timeout_ms,
                "bytesSent": 0,
                "reason": "Rust JSON serialization failed for TCP send.",
                "error": "serialization_failed"
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeLpdSend(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    queue: JString,
    job_name: JString,
    timeout_ms: jint,
    payload: JByteArray,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let queue_value = to_rust_string(env, queue);
        let job_name_value = to_rust_string(env, job_name);
        let payload_bytes = load_binary(env, payload);
        let result = lpd_send(
            &host_value,
            &queue_value,
            &job_name_value,
            &payload_bytes,
            timeout_ms,
        );
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "host": host_value,
                "queue": queue_value,
                "timeoutMs": timeout_ms,
                "bytesSent": 0,
                "reason": "Rust JSON serialization failed for LPD send.",
                "error": "serialization_failed"
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

// ============================================================================
// Discovery Engine JNI Functions
// ============================================================================

fn validate_adaptive_probe_args(host: &str, port: i32, timeout_ms: i32) -> Option<String> {
    if host.trim().trim_end_matches('.').is_empty() {
        Some("Adaptive probe host is missing.".to_string())
    } else if !(1..=65535).contains(&port) {
        Some(format!(
            "Adaptive probe port {port} is outside 1..=65535."
        ))
    } else if timeout_ms < 1 {
        Some("Adaptive probe timeout must be >= 1 ms.".to_string())
    } else {
        None
    }
}

/// Behaviorally classifies one host:port. Returns the serialized ProbeReport
/// (camelCase) on success, or {"ok":false,"reason":...} for malformed input.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAdaptiveProbe(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        if let Some(reason) = validate_adaptive_probe_args(&host_value, port, timeout_ms) {
            return env
                .new_string(safe_json_string(json!({
                    "ok": false,
                    "reason": reason
                })))
                .unwrap()
                .into_raw();
        }
        let mut report = adaptive_probe(&host_value, port, timeout_ms);
        stamp_adopted(std::slice::from_mut(&mut report));
        let json = serde_json::to_string(&report).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "reason": "Adaptive probe JSON serialization failed."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// Doc 08 / doc 12 step 4: which report a row is built from is decided once, by
/// `adoption::adopt_for_row`, and travels to Kotlin as a flag on the chosen report. Kotlin
/// receives the answer and never the ordering rule, so no second ordering can grow there.
fn stamp_adopted(reports: &mut [ProbeReport]) {
    let adopted_port = adoption::adopt_for_row(&adoption::RowFlags::default(), reports)
        .adopted
        .map(|adopted| adopted.port);
    for report in reports.iter_mut() {
        report.adopted = adopted_port == Some(report.port);
    }
}

// ---------------------------------------------------------------------------------------
// SSDP. The socket, the M-SEARCH, the response parsing and the description read are the
// engine's; Kotlin holds the multicast lock and maps the answers into device records.
// ---------------------------------------------------------------------------------------

fn ssdp_device_json(device: &discovery::ssdp::SsdpDevice) -> Value {
    json!({
        "host": device.host,
        "location": device.location,
        "serviceType": device.service_type,
        "usn": device.usn,
        "server": device.server,
        "deviceType": device.device_type()
    })
}

/// The interface an SSDP search must leave by, as the platform named it.
///
/// An empty string is the platform saying it has no interface to name - not an address, and not a
/// reason to invent one. Anything that is not an address is treated the same way: the search then
/// leaves by whatever the route table picks and says so, rather than pretending it used an
/// interface it could not bind.
fn ssdp_interface(env: &mut JNIEnv, value: JString) -> Option<std::net::IpAddr> {
    let text = to_rust_string(env, value);
    text.trim().parse().ok()
}

/// One M-SEARCH for the whole scan (D6). Returns the answers as a JSON array.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpSearch(
    mut env: JNIEnv,
    _class: JClass,
    timeout_ms: jint,
    limit: jint,
    interface_address: JString,
) -> jstring {
    jni_guard(&mut env, "[]", |env| {
        let interface = ssdp_interface(env, interface_address);
        let devices = discovery::ssdp::discover_with_interface(interface, timeout_ms, limit);
        let array: Vec<Value> = devices.iter().map(ssdp_device_json).collect();
        let json = safe_json_string(json!(array));
        env.new_string(json).unwrap().into_raw()
    })
}

/// Manufacturer and model name from one UPnP description URL. Empty fields when the
/// description could not be read: a refused read is not an identity.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpIdentity(
    mut env: JNIEnv,
    _class: JClass,
    location: JString,
) -> jstring {
    jni_guard(&mut env, r#"{"manufacturer":"","modelName":""}"#, |env| {
        let location_value = to_rust_string(env, location);
        let body = discovery::ssdp::fetch_identity_body(&location_value);
        let (manufacturer, model_name) = discovery::ssdp::identity_from_description(&body);
        let json = safe_json_string(json!({
            "manufacturer": manufacturer,
            "modelName": model_name
        }));
        env.new_string(json).unwrap().into_raw()
    })
}


/// A unicast search at one printer, answered with its LOCATION headers (spec 5.1 icon lookup).
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpUnicastLocations(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    timeout_ms: jint,
    interface_address: JString,
) -> jstring {
    jni_guard(&mut env, "[]", |env| {
        let host_value = to_rust_string(env, host);
        let interface = ssdp_interface(env, interface_address);
        let locations =
            discovery::ssdp::unicast_locations_with_interface(interface, &host_value, timeout_ms);
        let json = safe_json_string(json!(locations));
        env.new_string(json).unwrap().into_raw()
    })
}


/// Asks a running SSDP discovery to stop at its next check (about every 50 ms).
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpCancel(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        discovery::ssdp::request_cancel();
        env.new_string("{}").unwrap().into_raw()
    })
}

/// The discovery pipeline's SSDP phase: both search targets, the description read and the
/// printer filter. Returns the devices as a JSON array; the caller maps them into records.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpDiscover(
    mut env: JNIEnv,
    _class: JClass,
    timeout_ms: jint,
    interface_address: JString,
) -> jstring {
    jni_guard(&mut env, "[]", |env| {
        let interface = ssdp_interface(env, interface_address);
        let devices = discovery::ssdp::discover_devices_with_interface(interface, timeout_ms);
        let array: Vec<Value> = devices
            .iter()
            .map(|device| {
                json!({
                    "host": device.host,
                    "location": device.announcement.location,
                    "server": device.announcement.server,
                    "searchTarget": device.announcement.search_target,
                    "uniqueServiceName": device.announcement.unique_service_name,
                    "friendlyName": device.description.friendly_name,
                    "manufacturer": device.description.manufacturer,
                    "modelName": device.description.model_name,
                    "deviceType": device.description.device_type
                })
            })
            .collect();
        let json = safe_json_string(json!(array));
        env.new_string(json).unwrap().into_raw()
    })
}

// ---------------------------------------------------------------------------------------
// mDNS. NsdManager (find, resolve) is Android's and stays in Kotlin. What the announcements
// mean is the engine's (discovery::mdns): the plan, the dedupe, the resolve order, the merge and
// the interpretation. Counts and indexes travel as plain decimal strings.
// ---------------------------------------------------------------------------------------

/// How a run is laid out: budget split, resolve attempt time, service types to ask for.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsPlan(
    mut env: JNIEnv,
    _class: JClass,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let plan = discovery::mdns::plan(timeout_ms);
        let json = safe_json_string(serde_json::to_value(&plan).unwrap_or(Value::Null));
        env.new_string(json).unwrap().into_raw()
    })
}

/// Starts a run and returns its id as a decimal string, "0" when a run is already in flight
/// (overlapping discoveries are refused). Every later call carries the id; `nativeMdnsEnd` frees it.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsBegin(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jni_guard(&mut env, "0", |env| {
        env.new_string(discovery::mdns::begin().to_string()).unwrap().into_raw()
    })
}

/// One announcement: its index if it is new, "-1" if the same service was already announced.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsOffer(
    mut env: JNIEnv,
    _class: JClass,
    run_id: jlong,
    service_name: JString,
    service_type: JString,
) -> jstring {
    jni_guard(&mut env, "-1", |env| {
        let name = to_rust_string(env, service_name);
        let kind = to_rust_string(env, service_type);
        let index = discovery::mdns::offer(run_id, &name, &kind);
        env.new_string(index.to_string()).unwrap().into_raw()
    })
}

/// How many distinct announcements this run has seen.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsFoundCount(
    mut env: JNIEnv,
    _class: JClass,
    run_id: jlong,
) -> jstring {
    jni_guard(&mut env, "0", |env| {
        env.new_string(discovery::mdns::found_count(run_id).to_string()).unwrap().into_raw()
    })
}

/// The next announcement to resolve, in found order, or "-1" when none is waiting.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsNextToResolve(
    mut env: JNIEnv,
    _class: JClass,
    run_id: jlong,
) -> jstring {
    jni_guard(&mut env, "-1", |env| {
        env.new_string(discovery::mdns::next_to_resolve(run_id).to_string()).unwrap().into_raw()
    })
}

/// One resolved service, as a JSON object. A body that does not parse is dropped, as an
/// unreadable resolve result was before.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsResolved(
    mut env: JNIEnv,
    _class: JClass,
    run_id: jlong,
    service_json: JString,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        let body = to_rust_string(env, service_json);
        if let Ok(service) = serde_json::from_str::<discovery::mdns::ResolvedService>(&body) {
            discovery::mdns::record_resolved(run_id, service);
        }
        env.new_string("{}").unwrap().into_raw()
    })
}

/// Frees a run by id. Safe to call twice and with a stale id.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsEnd(
    mut env: JNIEnv,
    _class: JClass,
    run_id: jlong,
) -> jstring {
    jni_guard(&mut env, "{}", |env| {
        discovery::mdns::end(run_id);
        env.new_string("{}").unwrap().into_raw()
    })
}

/// Ends the run: merged and interpreted services that have a host, as a JSON array.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsFinish(
    mut env: JNIEnv,
    _class: JClass,
    run_id: jlong,
) -> jstring {
    jni_guard(&mut env, "[]", |env| {
        let results = discovery::mdns::finish(run_id);
        let json = safe_json_string(serde_json::to_value(&results).unwrap_or(Value::Array(vec![])));
        env.new_string(json).unwrap().into_raw()
    })
}

#[cfg(test)]
mod adoption_stamp_tests {
    use super::*;
    use discovery::adaptive_probe::{AnswerContent, LpdQueueState};

    fn report(port: u16, answer: Option<AnswerContent>, confidence: u8) -> ProbeReport {
        let mut report = ProbeReport::empty(port);
        report.answer = answer;
        report.is_printer_related = true;
        report.confidence = confidence;
        report
    }

    /// The flag is the chooser's answer, not a second opinion: the printer-related open port at
    /// confidence 95 is not marked, and the identifying report at confidence 10 is.
    #[test]
    fn doc12_step4_only_the_report_rust_chose_is_marked_adopted() {
        let mut reports = vec![
            report(9100, Some(AnswerContent::ConnectOnly), 95),
            report(
                515,
                Some(AnswerContent::LpdQueueState(LpdQueueState {
                    queue: None,
                    job_lines: 1,
                })),
                60,
            ),
            report(
                631,
                AnswerContent::printer_attributes(Some("OfficeJet".to_string()), None),
                10,
            ),
        ];
        stamp_adopted(&mut reports);
        assert!(!reports[0].adopted, "an open port is never adopted");
        assert!(
            reports[2].adopted,
            "printer attributes outrank a queue state whatever the ports and the scores"
        );
        assert!(!reports[1].adopted);
    }

    #[test]
    fn doc12_step4_nothing_identifying_marks_nothing() {
        let mut reports = vec![
            report(9100, Some(AnswerContent::ConnectOnly), 95),
            report(80, None, 95),
        ];
        stamp_adopted(&mut reports);
        assert!(reports.iter().all(|report| !report.adopted));
    }
}

/// Behaviorally classifies many ports of one host with bounded concurrency.
/// `ports_json` is a JSON array of port numbers, e.g. "[631,9100]". Returns a
/// JSON array of ProbeReport on success, or {"ok":false,"reason":...} for
/// malformed input. Non-integer / out-of-range entries are dropped; an empty
/// valid array yields "[]".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAdaptiveProbeMany(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    ports_json: JString,
    timeout_ms: jint,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let ports_value = to_rust_string(env, ports_json);

        if let Some(reason) = validate_adaptive_probe_args(&host_value, 1, timeout_ms) {
            return env
                .new_string(safe_json_string(json!({
                    "ok": false,
                    "reason": reason
                })))
                .unwrap()
                .into_raw();
        }

        let parsed_ports: Result<Vec<Value>, _> =
            serde_json::from_str::<Vec<Value>>(&ports_value);
        let ports: Vec<i32> = match parsed_ports {
            Ok(entries) => entries
                .iter()
                .filter_map(|entry| entry.as_i64())
                .filter(|p| (1..=65535).contains(p))
                .map(|p| p as i32)
                .collect(),
            Err(_) => {
                return env
                    .new_string(safe_json_string(json!({
                        "ok": false,
                        "reason": "portsJson must be a JSON array of port numbers, e.g. [631,9100]."
                    })))
                    .unwrap()
                    .into_raw()
            }
        };

        let mut reports = adaptive_probe_many(&host_value, &ports, timeout_ms);
        stamp_adopted(&mut reports);
        let json = serde_json::to_string(&reports).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "reason": "Adaptive probe JSON serialization failed."
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// Spec 42.3: the trust decision for the network the phone is on, made in the engine.
///
/// Input is the Android facts plus the ids the user already confirmed; the engine decides. The reply also
/// carries the sweep label and consent flags the caller forwards to `nativeStartDiscovery`, so the mapping
/// from a decision to a sweep kind exists once (in `NetworkTrustDecision::sweep_network_kind`), and the
/// pre-scan notice and the bounds the UI shows come from the module that enforces them.
fn evaluate_network_trust_json(facts_json: &str) -> Value {
    use discovery::network_trust;
    use discovery::network_scanner::{ScanLimits, ScanProfile};

    let data: Value = match serde_json::from_str(facts_json) {
        Ok(v) => v,
        Err(_) => return json!({ "ok": false, "error": "Failed to parse network facts JSON" }),
    };
    let has_ipv4_lan = data["hasIpv4Lan"].as_bool().unwrap_or(false);
    let local_address = data["localAddress"].as_str().unwrap_or("");
    let prefix_length = data["prefixLength"].as_i64().unwrap_or(0) as i32;
    let gateway = data["gateway"].as_str().unwrap_or("");
    let confirmed: Vec<String> = data["confirmedNetworkIds"]
        .as_array()
        .map(|a| {
            a.iter()
                .filter_map(|v| v.as_str().map(|s| s.to_string()))
                .collect()
        })
        .unwrap_or_default();

    let e = network_trust::evaluate(has_ipv4_lan, local_address, prefix_length, gateway, &confirmed);
    let decision = e.decision;
    json!({
        "ok": true,
        "evaluated": e.evaluated,
        "decision": decision.as_str(),
        "networkId": e.network_id,
        "readable": e.readable,
        "mayConnectAutomatically": decision.may_connect_automatically(),
        "sweepNetworkKind": decision.sweep_network_kind(),
        "networkConfirmed": decision.may_connect_automatically(),
        "scanNoticeKey": discovery::scan_policy::SCAN_NOTICE_KEY,
        "maxHosts": discovery::scan_policy::MAX_HOSTS_PER_SWEEP,
        "minProbeGapMs": ScanLimits::for_profile(&ScanProfile::Balanced).min_connect_gap_ms,
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEvaluateNetworkTrust(
    mut env: JNIEnv,
    _class: JClass,
    facts_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let facts = to_rust_string(env, facts_json);
        let result = evaluate_network_trust_json(&facts);
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "error": "JSON serialization failed"
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// Spec 42.3 / 42.4: every subnet sweep goes through `authorize_sweep`. Refusals come back as
/// `{"ok":false,"refused":true,"code":...}` and nothing is scanned. `network_kind` is one of
/// private / public / untrusted (anything else is refused, never treated as private).
fn start_discovery_json(
    subnet: &str,
    start_host: i32,
    end_host: i32,
    timeout_ms: i32,
    profile: &str,
    network_kind: &str,
    network_confirmed: bool,
    notice_acknowledged: bool,
    local_address: &str,
) -> Value {
    use discovery::network_scanner::{NetworkScanner, ScanProfile};
    use discovery::scan_policy::{
        authorize_sweep, host_out_of_range_refusal, NetworkKind, ScanConsent, ScanRefusal,
    };

    let refused = |code: &str, detail: Value| {
        json!({ "ok": false, "refused": true, "code": code, "detail": detail })
    };
    let Some(kind) = NetworkKind::from_label(network_kind) else {
        // The code comes from the refusal's own table, like every other one, so the app keys its
        // wording on a code and there is no second vocabulary to consult.
        let refusal = ScanRefusal::UnknownNetworkKind { label: network_kind.to_string() };
        return refused(refusal.code(), json!({ "networkKind": network_kind }));
    };
    if let Some(refusal) = host_out_of_range_refusal(start_host, end_host) {
        // Clamping here would quietly turn a bad request into a different sweep.
        return refused(refusal.code(), json!({ "start": start_host, "end": end_host }));
    }
    let consent = ScanConsent {
        network_kind: kind,
        network_confirmed,
        notice_acknowledged,
    };
    let sweep = match authorize_sweep(
        subnet,
        start_host as u8,
        end_host as u8,
        &ScanProfile::from_name(profile),
        &consent,
    ) {
        Ok(sweep) => sweep,
        // The code comes from the refusal's own table, so this path and the plan path cannot
        // word the same refusal differently.
        Err(refusal) => {
            let detail = match &refusal {
                ScanRefusal::NetworkNeedsConfirmation { kind } => json!({ "networkKind": kind }),
                ScanRefusal::NoticeNotAcknowledged => {
                    json!({ "noticeKey": discovery::scan_policy::SCAN_NOTICE_KEY })
                }
                ScanRefusal::PrefixNotPrivate { prefix } => json!({ "prefix": prefix }),
                // Never produced by the gate: the bridge refuses an unknown label before consent
                // is formed. The arm exists because this match is exhaustive, and it keeps the
                // detail the same shape the bridge's own refusal carries.
                ScanRefusal::UnknownNetworkKind { label } => json!({ "networkKind": label }),
                ScanRefusal::HostOutOfRange { start, end } => {
                    json!({ "start": start, "end": end })
                }
                ScanRefusal::RangeInverted { start, end } => json!({ "start": start, "end": end }),
                ScanRefusal::RangeTooLarge { requested, max } => {
                    json!({ "requested": requested, "max": max })
                }
            };
            return refused(refusal.code(), detail);
        }
    };

    // The range was chosen for one network. Binding every probe to that network's address is what
    // makes the sweep leave by it instead of by whatever the route table picks - a phone with a VPN
    // up would otherwise sweep through the tunnel while the screen said the Wi-Fi was swept.
    let sweep = sweep.leaving_by(Some(local_address));
    let outcome = NetworkScanner::run_authorized(&sweep, timeout_ms.clamp(50, 5000));
    json!({
        "ok": true,
        "sessionId": uuid::Uuid::new_v4().to_string(),
        "hostsDiscovered": outcome.hosts.len(),
        // Spec 42.4 / H9: "nothing is there" and "we stopped looking" are different answers.
        "hostsInRange": outcome.hosts_in_range,
        "hostsNotReached": outcome.hosts_not_reached(),
        "truncated": outcome.truncated,
        // Which interface the probes were bound to. Null means the caller named none and the route
        // table chose, which is not the same fact as "this network has no printers".
        "localAddress": outcome.local_address,
        "interfaceNamed": outcome.local_address.is_some(),
        "sweepNote": match outcome.local_address {
            Some(_) => String::new(),
            None => "the sweep left by an unnamed interface, so an empty result cannot say which network was looked at".to_string(),
        },
        "noticeKey": sweep.notice_key,
        "hosts": outcome.hosts.iter().map(|h| {
            json!({
                "ip": h.ip,
                "hostname": h.hostname,
                "reachable": h.reachable,
                "reason": h.reason,
                "responseTimeMs": h.response_time_ms
            })
        }).collect::<Vec<_>>()
    })
}

/// One range, as the bridge reads it. Shared by `range` and `ranges` so the two can never describe
/// the same range differently.
fn range_payload(range: &SweepRange) -> Value {
    let sweep_leaves_part_of_the_network_unswept = range.sweep_leaves_part_of_the_network_unswept();
    json!({
        "prefix": range.prefix,
        "startHost": range.start_host,
        "endHost": range.end_host,
        "source": range.source.label(),
        "sweepLeavesPartOfTheNetworkUnswept": sweep_leaves_part_of_the_network_unswept,
        "interfaceNetwork": range.interface_network,
        "interface": range.interface.as_ref().map(|chosen| json!({
            "name": chosen.name,
            "address": chosen.address,
            "prefixLen": chosen.prefix_len,
            "isDefault": chosen.is_default,
            "transport": chosen.transport,
        })),
    })
}

/// The subnet decision (see `discovery::subnet_choice`), as data in and data out.
///
/// `{"ok":true,"range":{...}}` when there is a range to sweep;
/// `{"ok":true,"range":null,"noUsableInterface":true,...}` when there is not, because
/// "no network to scan" is an answer and must not read as a failed call;
/// `{"ok":false,"code":...}` when the request itself could not be read.
fn choose_subnet_json(
    override_prefix: &str,
    stored_prefix: &str,
    start_host: i32,
    end_host: i32,
    interfaces_json: &str,
) -> Value {
    use discovery::subnet_choice::{
        choose_sweep_ranges, CallFault, NetworkInterface, NoUsableInterfaceReason, PlanOutcome,
    };

    let interfaces: Vec<NetworkInterface> = match serde_json::from_str(interfaces_json) {
        Ok(list) => list,
        Err(err) => {
            let fault = CallFault::UnreadableInterfacesJson;
            return json!({ "ok": false, "code": fault.code(), "detail": err.to_string() });
        }
    };
    // 42.4: the plan decides whether this request carries a sweepable range, and this entry only
    // prints the answer. The bounds are not checked here as well: a second check would keep the
    // rule at two points and leave the plan recording what the first one decided.
    let plan = choose_sweep_ranges(
        Some(override_prefix),
        Some(stored_prefix),
        start_host,
        end_host,
        &interfaces,
    );
    match plan.outcome() {
        PlanOutcome::Refused(refusal) => {
            json!({ "ok": false, "code": refusal.code(), "start": start_host, "end": end_host })
        }
        PlanOutcome::NoUsable(reason) => {
            // The name travels with the reason when there is one, so a caller that showed it before
            // still gets it.
            let active = match &reason {
                NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress { name } => {
                    Some(name.clone())
                }
                NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only { name } => Some(name.clone()),
                NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress { name } => {
                    Some(name.clone())
                }
                NoUsableInterfaceReason::NoActiveInterfaceNamed => None,
            };
            json!({
                "ok": true,
                "range": null,
                "ranges": [],
                "noUsableInterface": true,
                "reason": reason.label(),
                "interface": active,
                "interfacesSeen": plan.interfaces_seen,
                "addressesSeen": plan.addresses_seen,
            })
        }
        PlanOutcome::Ranges(_) => {
            let ranges: Vec<Value> = plan.ranges.iter().map(range_payload).collect();
            json!({
                "ok": true,
                // The first range stays where it was, so a caller that reads one range keeps
                // working; a caller that reads `ranges` sweeps every network at once.
                "range": ranges[0].clone(),
                "ranges": ranges,
                "storedIncluded": plan.stored_included,
            })
        }
    }
}

#[cfg(test)]
mod subnet_bridge_tests {
    use super::choose_subnet_json;

    #[test]
    fn a_blank_stored_subnet_with_an_emulator_interface_returns_a_10_0_2_range() {
        let interfaces = r#"[{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "", 1, 254, interfaces);
        assert_eq!(v["ok"], true, "{v}");
        assert_eq!(v["range"]["prefix"], "10.0.2", "{v}");
        assert_eq!(v["range"]["source"], "derived", "{v}");
        assert_eq!(v["range"]["sweepLeavesPartOfTheNetworkUnswept"], false, "{v}");
        assert_eq!(v["range"]["interfaceNetwork"], "10.0.2.0/24", "{v}");
        assert_eq!(v["range"]["interface"]["name"], "wlan0", "{v}");
        assert_eq!(v["range"]["startHost"], 1, "{v}");
        assert_eq!(v["range"]["endHost"], 254, "{v}");
    }

    /// The emitter's half of the bridge contract.
    ///
    /// `ScanPlanBridgeTest` pins the keys Kotlin emits for the interface facts. Nothing pinned the
    /// keys this reply emits, so a rename here reached the screen as a default: a renamed
    /// `sweepLeavesPartOfTheNetworkUnswept` reads as false, and a partial sweep stops saying it was partial
    /// while every test stays green. Exact, not a subset, so a key Kotlin stops reading shows up
    /// here too.
    #[test]
    fn the_range_reply_emits_exactly_the_keys_kotlin_reads() {
        let interfaces = r#"[{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "", 1, 254, interfaces);
        let mut keys: Vec<&str> = v["range"]
            .as_object()
            .expect("a range for a usable interface")
            .keys()
            .map(String::as_str)
            .collect();
        keys.sort_unstable();
        assert_eq!(
            keys,
            [
                "endHost",
                "interface",
                "interfaceNetwork",
                "prefix",
                "source",
                "startHost",
                "sweepLeavesPartOfTheNetworkUnswept",
            ],
            "{v}"
        );
        let mut interface_keys: Vec<&str> = v["range"]["interface"]
            .as_object()
            .expect("a chosen interface on a derived range")
            .keys()
            .map(String::as_str)
            .collect();
        interface_keys.sort_unstable();
        assert_eq!(
            interface_keys,
            ["address", "isDefault", "name", "prefixLen", "transport"],
            "the interface object must carry the transport Kotlin reads: {v}"
        );
    }

    #[test]
    fn no_usable_interface_returns_an_answer_not_an_error() {
        let v = choose_subnet_json("", "", 1, 254, "[]");
        assert_eq!(v["ok"], true, "no network to scan is an answer, not a failure: {v}");
        assert!(v["range"].is_null(), "{v}");
        assert_eq!(v["noUsableInterface"], true, "{v}");
        assert_eq!(v["reason"], "noActiveInterfaceNamed", "{v}");
        assert_eq!(v["interfacesSeen"], 0, "{v}");
    }

    #[test]
    fn every_up_interface_gets_its_own_range_not_only_the_flagged_one() {
        // The rule changed: an interface the phone is on is a network to sweep whether or not the
        // platform calls it the active one. The flag now only orders the list, because a phone with
        // a VPN up is on two networks at once and the printer may be on either. The old test here
        // asserted that two unflagged interfaces gave no range at all, which is the rule this
        // replaces - it is rewritten rather than deleted so the change is visible in the diff.
        let interfaces = r#"[{"name":"eth0","isUp":true,"isDefault":false,"addresses":[{"address":"10.4.0.9","prefixLen":24}]},{"name":"wlan0","isUp":true,"isDefault":false,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "", 1, 254, interfaces);
        assert_eq!(v["ok"], true, "{v}");
        assert_eq!(v["ranges"].as_array().map(|list| list.len()), Some(2), "{v}");
        assert_eq!(v["ranges"][0]["prefix"], "10.0.2", "{v}");
        assert_eq!(v["ranges"][1]["prefix"], "10.4.0", "{v}");
        // The first range stays where a caller that reads one range already looks.
        assert_eq!(v["range"]["prefix"], "10.0.2", "{v}");
    }

    #[test]
    fn a_vpn_up_and_a_wifi_up_give_two_ranges_with_the_active_one_first() {
        // The case the change exists for: the VPN is the active network, the home Wi-Fi is still a
        // network the phone is on, and a printer on either has to be found.
        let interfaces = r#"[{"name":"wlan0","isUp":true,"isDefault":false,"addresses":[{"address":"192.168.21.5","prefixLen":24}]},{"name":"tun0","isUp":true,"isDefault":true,"addresses":[{"address":"10.8.0.6","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "", 1, 254, interfaces);
        assert_eq!(v["ranges"].as_array().map(|list| list.len()), Some(2), "{v}");
        assert_eq!(v["ranges"][0]["interface"]["name"], "tun0", "{v}");
        assert_eq!(v["ranges"][1]["interface"]["name"], "wlan0", "{v}");
        assert_eq!(v["ranges"][1]["prefix"], "192.168.21", "{v}");
    }

    #[test]
    fn a_saved_subnet_is_swept_as_well_as_the_interfaces_never_instead_of_them() {
        let interfaces = r#"[{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"192.168.21.5","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "10.9.9", 1, 254, interfaces);
        assert_eq!(v["storedIncluded"], true, "{v}");
        assert_eq!(v["ranges"].as_array().map(|list| list.len()), Some(2), "{v}");
        assert_eq!(v["ranges"][0]["source"], "stored", "{v}");
        assert_eq!(v["ranges"][1]["source"], "derived", "{v}");
    }

    #[test]
    fn a_down_interface_is_not_a_network_to_sweep() {
        let interfaces = r#"[{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"192.168.21.5","prefixLen":24}]},{"name":"tun0","isUp":false,"isDefault":false,"addresses":[{"address":"10.8.0.6","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "", 1, 254, interfaces);
        assert_eq!(v["ranges"].as_array().map(|list| list.len()), Some(1), "{v}");
        assert_eq!(v["ranges"][0]["prefix"], "192.168.21", "{v}");
    }

    #[test]
    fn an_interface_json_without_is_default_is_rejected_not_defaulted() {
        // `isDefault` is required on the wire: a default would turn a caller's
        // omission into "no active interface", which reads as a network problem.
        let interfaces = r#"[{"name":"wlan0","isUp":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"#;
        let v = choose_subnet_json("", "", 1, 254, interfaces);
        assert_eq!(v["ok"], false, "{v}");
        assert_eq!(v["code"], "BAD_INTERFACE_JSON", "{v}");
        // The code alone cannot tell a missing isDefault from any other unreadable list, which is how
        // an unknown field stayed invisible behind this test. The detail has to name the field.
        let detail = v["detail"].as_str().unwrap_or("");
        assert!(
            detail.contains("isDefault"),
            "the detail must name the missing field, not just the code: {v}"
        );
    }

    #[test]
    fn an_interface_that_names_its_transport_gives_the_same_range_as_one_that_does_not() {
        // The platform's link transport travels with the interface. It is not an input to the range
        // rule, so it must not change the answer - and with deny_unknown_fields on the struct it must
        // not be an unknown field either, which would fail the whole list and make every sweep answer
        // bad JSON before the range logic is reached.
        let without = r#"[{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"#;
        let with = r#"[{"name":"wlan0","isUp":true,"isDefault":true,"transport":"wifi","addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"#;
        // Compared field by field, not as whole objects. The range payload gained the interface's
        // transport, so whole-object equality would fail for the right reason and say the wrong
        // thing - that the two replies differ, rather than that the rule's answer is the same. The
        // named fields are the rule's own output; the transport assertions below state the one
        // difference the two replies are allowed to have, instead of looking away from it.
        let a = choose_subnet_json("", "", 1, 254, without);
        let b = choose_subnet_json("", "", 1, 254, with);
        assert_eq!(a["ok"], true, "a facts JSON with no transport must still parse: {a}");
        assert_eq!(b["ok"], true, "transport must not fail the parse: {b}");
        assert_eq!(b["range"]["prefix"], "10.0.2", "{b}");
        for key in ["prefix", "startHost", "endHost", "source", "interfaceNetwork"] {
            assert_eq!(a["range"][key], b["range"][key], "transport changed the range's {key}: {a} {b}");
        }
        for key in ["name", "address", "prefixLen", "isDefault"] {
            assert_eq!(
                a["range"]["interface"][key],
                b["range"]["interface"][key],
                "transport changed the chosen interface's {key}: {a} {b}"
            );
        }
        assert_eq!(
            a["range"]["interface"]["transport"], "",
            "an interface that named no transport carries none, rather than inheriting one: {a}"
        );
        assert_eq!(
            b["range"]["interface"]["transport"], "wifi",
            "the transport the platform named travels with the chosen interface: {b}"
        );
    }

    #[test]
    fn unreadable_interface_json_is_reported_as_such() {
        let v = choose_subnet_json("", "", 1, 254, "not json");
        assert_eq!(v["ok"], false, "{v}");
        assert_eq!(v["code"], "BAD_INTERFACE_JSON", "{v}");
    }

    #[test]
    fn a_host_outside_one_to_254_is_not_clamped_into_a_different_sweep() {
        let v = choose_subnet_json("", "10.0.2", 0, 300, "[]");
        assert_eq!(v["ok"], false, "{v}");
        assert_eq!(v["code"], "HOST_OUT_OF_RANGE", "{v}");
        // The same rule, asked by the plan rather than by this entry: a range that starts after it
        // ends is refused here with the code the sweep gives it, and a host number too large for the
        // sweep model is refused as the number that was sent rather than wrapped into a legal one
        // (300 as a `u8` is 44, and a plan for 44-44 would be a different sweep).
        let inverted = choose_subnet_json("", "10.0.2", 20, 10, "[]");
        assert_eq!(inverted["ok"], false, "{inverted}");
        assert_eq!(inverted["code"], "RANGE_INVERTED", "{inverted}");
        let wrapped = choose_subnet_json("", "10.0.2", 300, 300, "[]");
        assert_eq!(wrapped["ok"], false, "{wrapped}");
        assert_eq!(wrapped["code"], "HOST_OUT_OF_RANGE", "{wrapped}");
    }
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeChooseSubnet(
    mut env: JNIEnv,
    _class: JClass,
    override_prefix: JString,
    stored_prefix: JString,
    start_host: jint,
    end_host: jint,
    interfaces_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let override_value = to_rust_string(env, override_prefix);
        let stored_value = to_rust_string(env, stored_prefix);
        let interfaces_value = to_rust_string(env, interfaces_json);
        let result = choose_subnet_json(
            &override_value,
            &stored_value,
            start_host,
            end_host,
            &interfaces_value,
        );
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "error": "JSON serialization failed"
            }))
        });
        env.new_string(json).unwrap().into_raw()
    })
}

/// Doc 10 section 4, facts in and plan out: one JSON string each way.
///
/// The plan already is JSON, so it is handed back as written rather than round-tripped
/// through a value: a second serialisation is a second place the shape can drift.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeScanPlan(
    mut env: JNIEnv,
    _class: JClass,
    facts_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let facts = to_rust_string(env, facts_json);
        let plan = discovery::boundary::scan_plan_json(&facts);
        env.new_string(plan).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeStartDiscovery(
    mut env: JNIEnv,
    _class: JClass,
    subnet: JString,
    start_host: jint,
    end_host: jint,
    timeout_ms: jint,
    profile: JString,
    network_kind: JString,
    network_confirmed: jboolean,
    notice_acknowledged: jboolean,
    local_address: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let subnet_value = to_rust_string(env, subnet);
        let profile_value = to_rust_string(env, profile);
        let kind_value = to_rust_string(env, network_kind);
        let local_value = to_rust_string(env, local_address);
        let result = start_discovery_json(
            &subnet_value,
            start_host,
            end_host,
            timeout_ms,
            &profile_value,
            &kind_value,
            network_confirmed != 0,
            notice_acknowledged != 0,
            &local_value,
        );
        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "error": "JSON serialization failed"
            }))
        });

        env.new_string(json).unwrap().into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeProbeHost(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    profile: JString,
    timeout_ms: jint,
    interfaces_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        let host_value = to_rust_string(env, host);
        let profile_value = to_rust_string(env, profile);
        let interfaces_value = to_rust_string(env, interfaces_json);

        // Spec 42: which interface this request leaves by is decided once, here, before either
        // prober exists. A hostname is resolved first, because "which interface is on this subnet"
        // is a question about an address; a name that does not resolve is "we could not tell", and
        // the reply says so rather than reading as "no interface matches".
        let interfaces: Vec<discovery::subnet_choice::NetworkInterface> =
            serde_json::from_str(&interfaces_value).unwrap_or_default();
        let resolved_host = {
            use std::net::ToSocketAddrs;
            (host_value.as_str(), 0u16)
                .to_socket_addrs()
                .ok()
                .and_then(|mut addresses| addresses.next())
                .map(|address| address.ip().to_string())
        };
        let interface_choice = discovery::subnet_choice::interface_for_address(
            &interfaces,
            resolved_host.as_deref().unwrap_or(""),
        );
        let local_address = interface_choice.local_address();

        // Determine port scan profile
        let scan_profile = match profile_value.to_lowercase().as_str() {
            "fast" => PortScanProfile::Fast,
            "deep" => PortScanProfile::Deep,
            _ => PortScanProfile::Balanced,
        };

        // Port scanning
        let port_prober = PortProber::new(host_value.clone(), timeout_ms as u32, scan_profile)
            .leaving_by(local_address);
        let open_ports = port_prober.scan();

        // Protocol detection (behavioral, port-independent where possible)
        let protocol_detector =
            ProtocolDetector::new(host_value.clone(), timeout_ms as u32)
                .leaving_by(local_address)
                // The detector cannot name `net` itself (it is compiled by #[path] into test crates
                // that have no such module), so the connector that ships is installed here.
                .connect_with(crate::net::connect_tcp_from)
                // The five names live in net.rs; this file is where the detector is composed, so
                // this is where the shipping classifier is installed.
                .classifying_with(|error| crate::net::connect_state_of(error).as_str());
        let detected_protocols = protocol_detector
            .detect_protocols(&open_ports.iter().map(|p| p.port as i32).collect::<Vec<_>>());
        let host_classification = protocol_detector.classify_host(
            &open_ports.iter().map(|p| p.port as i32).collect::<Vec<_>>(),
            &detected_protocols,
        );

        let result = json!({
            "ok": true,
            "host": host_value,
            // Which interface this probe left by, or which of the two reasons it did not. Carried
            // per request, not per port: a port result reports reachability and has nothing to say
            // about how the connection was routed.
            "interface": {
                "outcome": interface_choice.outcome(),
                "name": interface_choice.interface_name(),
                "localAddress": interface_choice.local_address().map(|address| address.to_string())
            },
            "classification": host_classification.classification,
            "confidenceScore": host_classification.confidence_score,
            "isLikelyPrinter": host_classification.is_likely_printer,
            "whyClassified": host_classification.why_classified,
            "rejectedReasons": host_classification.rejected_reasons,
            "detectedEndpoints": host_classification.detected_endpoints.iter().map(|ep| {
                json!({
                    "protocol": ep.protocol,
                    "port": ep.port,
                    "path": ep.path,
                    "confidence": ep.confidence
                })
            }).collect::<Vec<_>>(),
            "openPorts": open_ports.iter().map(|p| {
                json!({
                    "port": p.port,
                    "open": p.open,
                    "state": p.state,
                    "responseTimeMs": p.response_time_ms,
                    "serviceHint": p.service_hint
                })
            }).collect::<Vec<_>>(),
            // Every port the detector asked, with what its connect said. A stage's silence for a
            // port in this list with state "open" means the port was asked and its reply did not
            // match; for any other state the detector never got to ask.
            "detectionStates": protocol_detector.port_states().iter().map(|(port, state)| {
                json!({ "port": port, "state": state })
            }).collect::<Vec<_>>(),
            // Every port this request asked, with the state its connect reached. `openPorts` stays
            // the open ones for the readers that want only those; this is the list that lets the
            // app say "this address answered and nothing is listening" instead of "nothing is
            // there", and name a phone-side send failure as the phone's.
            "portStates": port_prober.asked().iter().map(|p| {
                json!({
                    "port": p.port,
                    "state": p.state,
                    "open": p.open,
                    "responseTimeMs": p.response_time_ms,
                    "serviceHint": p.service_hint
                })
            }).collect::<Vec<_>>(),
            // 51.49: every port this request asked that produced NO answer, with the state its
            // connect reached, one entry per port. The name is `portFailures` the whole way up to
            // the screen, so no layer has a `probeErrors` that means something else: this key used
            // to be called that, and the layer above it already uses `probeErrors` for the probe
            // failing to run, which is a different fact. The list used to mean "the probe could not
            // run at all"; it now means "the probe produced no answer", which is wider and says so:
            // a port that refused the connection is here beside a port the phone could not ask, and
            // `state` is what tells them apart. The sentence a person reads is built from `state`
            // where the app words its own strings, not here: this is the fact, not the wording.
            "portFailures": port_prober.asked().iter().filter(|p| !p.open).map(|p| {
                json!({ "port": p.port, "state": p.state })
            }).collect::<Vec<_>>(),
            "detectedProtocols": detected_protocols.iter().map(|p| {
                json!({
                    "protocol": p.protocol,
                    "detected": p.detected,
                    "port": p.port,
                    "confidence": p.confidence,
                    "reason": p.reason,
                    "endpointPath": p.endpoint_path
                })
            }).collect::<Vec<_>>()
        });

        let json = serde_json::to_string(&result).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "host": host_value,
                "error": "JSON serialization failed"
            }))
        });

        env.new_string(json).unwrap().into_raw()
    })
}

/// The bound on one whole capability query. `CapabilityConfig::query_timeout_ms` is 5 s per source and
/// `query_printer_capabilities` tries up to five sources in sequence (IPP, PPD, SNMP, PJL, HTTP), so the
/// engine's own worst case is 25 s. This is that plus one more source budget as margin for assembling the
/// reply; it is derived from the budget the probe path already runs under, not a new number.
const CAPABILITY_QUERY_DEADLINE_MS: u64 = 30_000;

/// Runs `work` on a worker thread and returns its reply, or the failure shape the Kotlin caller already
/// handles when it has not finished inside `deadline_ms`.
///
/// `nativeQueryCapabilities` is a blocking JNI call, so no coroutine timeout on the Kotlin side can cancel
/// it: a printer that accepts the connection and then goes quiet used to hold the calling thread for as long
/// as the extractor's socket read took. The worker still owns the sockets, so a query that overruns is left
/// to finish on its own and its late reply is dropped; the caller gets an answer inside the bound either way.
fn bounded_query<F>(deadline_ms: u64, work: F) -> Value
where
    F: FnOnce() -> Value + Send + 'static,
{
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        let _ = tx.send(work());
    });
    match rx.recv_timeout(std::time::Duration::from_millis(deadline_ms)) {
        Ok(reply) => reply,
        Err(_) => json!({
            "ok": false,
            "error": format!(
                "Capability query did not finish within {} ms; the printer accepted a connection and did not answer.",
                deadline_ms
            )
        }),
    }
}

/// The whole query, bounded. See `CAPABILITY_QUERY_DEADLINE_MS`.
fn capability_query_with_deadline(printer: PrinterDevice, deadline_ms: u64) -> Value {
    bounded_query(deadline_ms, move || capability_query_reply(printer))
}

/// The `capabilities` object of a capability reply, in the shape the app reads. Pulled out of
/// the reply so a test can pin the shape: a field this function forgets is a field the app
/// can never see, which is how the margin quartet was read by the engine and still reported
/// to the app as unsupported.
fn capabilities_json(capabilities: &crate::capabilities::models::PrinterCapabilities) -> Value {
    json!({
        "supportedMediaSizes": capabilities.supported_media_sizes.iter().map(|s| {
            json!({
                "name": s.name,
                "widthMm": s.width_mm,
                "heightMm": s.height_mm,
                "isCustom": s.is_custom
            })
        }).collect::<Vec<_>>(),
        "supportedMediaTypes": capabilities.supported_media_types.iter().map(|t| t.bridge_label()).collect::<Vec<_>>(),
        "colorSupported": capabilities.is_color_supported(),
        "duplexSupported": capabilities.is_duplex_supported(),
        "supportedProtocols": capabilities.supported_protocols.iter().map(|p| {
            match p {
                crate::capabilities::models::Protocol::IPP => "IPP",
                crate::capabilities::models::Protocol::RAW => "RAW",
                crate::capabilities::models::Protocol::LPD => "LPD",
                crate::capabilities::models::Protocol::SNMP => "SNMP",
                crate::capabilities::models::Protocol::PJL => "PJL",
                crate::capabilities::models::Protocol::HTTP => "HTTP",
                crate::capabilities::models::Protocol::HTTPS => "HTTPS",
                crate::capabilities::models::Protocol::FTP => "FTP",
                crate::capabilities::models::Protocol::SMB => "SMB",
                crate::capabilities::models::Protocol::WSPrint => "WS-Print",
                crate::capabilities::models::Protocol::Custom(s) => s,
            }
        }).collect::<Vec<_>>(),
        "confidence": capabilities.confidence,
        "sourceProtocols": capabilities.source_protocols,
        // §6.13: the trays the device named, with the kind read from its own
        // keyword, the attribute they came from, and a paper state that is
        // "unknown" unless the device reported a level. The tray card needs all
        // three; without them it can only show a list of names.
        "inputTrays": capabilities.input_trays.iter().map(|t| {
            json!({
                "id": t.id,
                "name": t.name,
                "kind": t.kind,
                "source": t.source,
                "paperState": t.paper_state,
                "capacity": t.capacity,
                "currentLevel": t.current_level
            })
        }).collect::<Vec<_>>(),
        "outputTrays": capabilities.output_trays.iter().map(|t| {
            json!({
                "id": t.id,
                "name": t.name,
                "capacity": t.capacity
            })
        }).collect::<Vec<_>>(),
        // The three settings that had no host field: each one says whether this
        // printer advertises it, the device's own values, and in words what it said
        // or what is missing. A screen renders a control from `available` and
        // `choosable`, and shows `reason` when it does not.
        "margins": capabilities.margin_job_support(),
        "booklet": capabilities.booklet_job_support(),
        "outputBin": capabilities.output_bin_job_support()
    })
}

/// The query and the reply shape it has always had, unchanged: moved out of the JNI body so the deadline
/// wrapper can run it off the calling thread.
fn capability_query_reply(printer: PrinterDevice) -> Value {
    // Query capabilities
    let engine = CapabilityEngine::new();
    let result = engine.query_printer_capabilities(&printer);
    capability_reply_json(result)
}

/// The reply body, split from the query so a test can build one without a printer on the wire.
///
/// Spec 6.3: `sources` names every source the query consulted with what it produced. It is computed
/// once here and carried by both reply shapes, because the shape that matters most is the one where
/// nothing answered: it still reports a row per source with the reason, instead of an empty array
/// that a reader would take to mean this engine has no sources.
fn capability_reply_json(result: capabilities::CapabilityQueryResult) -> Value {
    let sources = serde_json::to_value(&result.sources).unwrap_or_else(|_| Value::Array(Vec::new()));

    // Convert result to JSON
    let firmware_version = result.firmware_version.clone();
    let response = if let Some(capabilities) = result.capabilities {
        json!({
            "ok": true,
            "firmwareVersion": firmware_version,
            "printer": {
                "ip": result.printer.ip,
                "hostname": result.printer.hostname,
                "model": result.printer.model,
                "vendor": result.printer.vendor
            },
            "capabilities": capabilities_json(&capabilities),
            "queryTimeMs": result.query_time_ms,
            "protocolsUsed": result.protocols_used,
            "errors": result.errors,
            "sources": sources.clone()
        })
    } else {
        json!({
            "ok": false,
            "printer": {
                "ip": result.printer.ip,
                "hostname": result.printer.hostname
            },
            "error": "No capabilities discovered",
            "protocolsUsed": result.protocols_used,
            "errors": result.errors,
            "sources": sources,
            "queryTimeMs": result.query_time_ms
        })
    };
    response
}


// ===========================================================================
// Spec §51: the classification decisions, answered by the engine.
//
// One entry per Kotlin function. The Kotlin keeps its signature and its data
// classes and hands over what it observed; every rule - the weights, the two
// thresholds, the contradiction penalty, the single-layer cap, the band, the
// listing, the user's correction, the stored shapes - is decided here.
// An entry that cannot read its request answers with "" (or "null" for a
// verdict), which the Kotlin side reports as the engine failing rather than
// as an empty result.
// ===========================================================================

/// §51.5/§51.6/§51.9/§51.10: the signal set for one probe, from what the probe observed.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintSignalsFromProbe(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::signals_from_probe(&request))
            .unwrap()
            .into_raw()
    })
}

/// §51.2/§51.13: the verdict for a signal set.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintEvaluate(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::evaluate(&request))
            .unwrap()
            .into_raw()
    })
}

/// §51.22: the verdict a stored row carries, or "null" when it carries none.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintStoredVerdict(
    mut env: JNIEnv,
    _class: JClass,
    stored: JString,
) -> jstring {
    jni_guard(&mut env, "null", |env| {
        let stored = to_rust_string(env, stored);
        env.new_string(discovery::fingerprint_bridge::stored_verdict(&stored))
            .unwrap()
            .into_raw()
    })
}

/// §51.14-§51.16: the band a stored row carries, or "".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintBandOf(
    mut env: JNIEnv,
    _class: JClass,
    stored: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let stored = to_rust_string(env, stored);
        env.new_string(discovery::fingerprint_bridge::band_of(&stored))
            .unwrap()
            .into_raw()
    })
}

/// §51.3/§51.22: the stored text in the shape the Kotlin writer wrote.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintEvidenceJson(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::evidence_json(&request))
            .unwrap()
            .into_raw()
    })
}

/// §51.3/§51.22: the stored text with the format version named.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintStoredVerdictJson(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::stored_verdict_json(&request))
            .unwrap()
            .into_raw()
    })
}

/// 51.24: the user's correction applied to a verdict.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintApplyUserCorrection(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
    kind_label: JString,
    corrected_at_ms: jlong,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        let kind_label = to_rust_string(env, kind_label);
        env.new_string(discovery::fingerprint_bridge::apply_user_correction(
            &request,
            &kind_label,
            corrected_at_ms,
        ))
        .unwrap()
        .into_raw()
    })
}

/// 51.24: the band a kind label names, or "".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCorrectionBand(
    mut env: JNIEnv,
    _class: JClass,
    kind_label: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let kind_label = to_rust_string(env, kind_label);
        env.new_string(discovery::fingerprint_bridge::correction_band(&kind_label))
            .unwrap()
            .into_raw()
    })
}

/// 51.24: the stored correction as "BAND|atMs", or "".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintStoredCorrection(
    mut env: JNIEnv,
    _class: JClass,
    kind_label: JString,
    corrected_at_ms: jlong,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let kind_label = to_rust_string(env, kind_label);
        env.new_string(discovery::fingerprint_bridge::stored_correction(
            &kind_label,
            corrected_at_ms,
        ))
        .unwrap()
        .into_raw()
    })
}

/// 51.24: the card line for a correction, or "".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCorrectionSummaryLine(
    mut env: JNIEnv,
    _class: JClass,
    kind_label: JString,
    corrected_at_ms: jlong,
    date_text: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let kind_label = to_rust_string(env, kind_label);
        let date_text = to_rust_string(env, date_text);
        env.new_string(discovery::fingerprint_bridge::correction_summary_line(
            &kind_label,
            corrected_at_ms,
            &date_text,
        ))
        .unwrap()
        .into_raw()
    })
}

/// 51.24/§51.22: the card line for a corrected row.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCorrectedSummaryLine(
    mut env: JNIEnv,
    _class: JClass,
    kind_label: JString,
    corrected_at_ms: jlong,
    date_text: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let kind_label = to_rust_string(env, kind_label);
        let date_text = to_rust_string(env, date_text);
        env.new_string(discovery::fingerprint_bridge::corrected_summary_line(
            &kind_label,
            corrected_at_ms,
            &date_text,
        ))
        .unwrap()
        .into_raw()
    })
}

/// §51.21: the band a row is shown with, or "".
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintBandForRow(
    mut env: JNIEnv,
    _class: JClass,
    kind_label: JString,
    corrected_at_ms: jlong,
    stored: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let kind_label = to_rust_string(env, kind_label);
        let stored = to_rust_string(env, stored);
        env.new_string(discovery::fingerprint_bridge::band_for_row(
            &kind_label,
            corrected_at_ms,
            &stored,
        ))
        .unwrap()
        .into_raw()
    })
}

/// §51.29: whether and how a host appears in the device list.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintListingFor(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
    has_sign_of_life: jboolean,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::listing_for(
            &request,
            has_sign_of_life != 0,
        ))
        .unwrap()
        .into_raw()
    })
}

/// §51.14: the label for a verdict's band.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintBandLabel(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::band_label(&request))
            .unwrap()
            .into_raw()
    })
}

/// §51.21: the one-line card summary.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintSummaryLine(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::summary_line(&request))
            .unwrap()
            .into_raw()
    })
}

/// §51.20: the stored text with this attempt's probe records appended.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintWithProbeRecords(
    mut env: JNIEnv,
    _class: JClass,
    stored: JString,
    records: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let stored = to_rust_string(env, stored);
        let records = to_rust_string(env, records);
        env.new_string(discovery::fingerprint_bridge::with_probe_records(
            &stored, &records,
        ))
        .unwrap()
        .into_raw()
    })
}

/// §51.3: a stored row whose read times are carried forward from the previous one.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCarryForwardJson(
    mut env: JNIEnv,
    _class: JClass,
    previous: JString,
    fresh: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let previous = to_rust_string(env, previous);
        let fresh = to_rust_string(env, fresh);
        env.new_string(discovery::fingerprint_bridge::carry_forward_json(
            &previous, &fresh,
        ))
        .unwrap()
        .into_raw()
    })
}

/// §51.22: the "why did this show up" list.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintExplainClassification(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let request = to_rust_string(env, request);
        env.new_string(discovery::fingerprint_bridge::explain_classification(&request))
            .unwrap()
            .into_raw()
    })
}

/// §51.15: the stored text after an active verification.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintApplyVerification(
    mut env: JNIEnv,
    _class: JClass,
    stored: JString,
    answer: JString,
    observed_at_ms: jlong,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let stored = to_rust_string(env, stored);
        let answer = to_rust_string(env, answer);
        env.new_string(discovery::fingerprint_bridge::apply_verification(
            &stored,
            &answer,
            observed_at_ms,
        ))
        .unwrap()
        .into_raw()
    })
}

/// §51.15/§51.3: the stored text after a scan, keeping an earlier verification.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintMergeScanKeepingVerification(
    mut env: JNIEnv,
    _class: JClass,
    previous: JString,
    fresh: JString,
) -> jstring {
    jni_guard(&mut env, "", |env| {
        let previous = to_rust_string(env, previous);
        let fresh = to_rust_string(env, fresh);
        env.new_string(discovery::fingerprint_bridge::merge_scan_keeping_verification(
            &previous, &fresh,
        ))
        .unwrap()
        .into_raw()
    })
}


/// Doc 12 step 3: opens the classification scan. Each probe answer decoded while it is open is
/// noted in Rust, keyed by host and port, so the §51 entry points can read it without the answer
/// crossing to Kotlin. Returns the run's generation, or "0" when a scan is already open.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintAnswersBegin(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jni_guard(&mut env, "0", |env| {
        env.new_string(discovery::fingerprint_answers::begin().to_string())
            .unwrap()
            .into_raw()
    })
}

/// Closes the classification scan and drops what it noted.
#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintAnswersEnd(
    mut _env: JNIEnv,
    _class: JClass,
) {
    discovery::fingerprint_answers::end();
}

#[cfg(test)]
mod capability_bridge_tests {
    use super::capabilities_json;
    use crate::capabilities::models::{MediaMargins, OutputTray, PrinterCapabilities};

    /// The app reads this object and nothing else. A field missing here is a field the app
    /// can never see, which is how the margin quartet was read correctly by the engine and
    /// still reached the app as unsupported.
    #[test]
    fn the_reply_carries_the_three_settings_the_row_could_not_offer() {
        let mut caps = PrinterCapabilities::new();
        caps.margins_supported = MediaMargins {
            top: vec![423, 635],
            bottom: vec![423, 635],
            left: vec![423, 635],
            right: vec![423, 635],
        };
        caps.media_col_supported = vec![
            "media-top-margin".to_string(),
            "media-bottom-margin".to_string(),
            "media-left-margin".to_string(),
            "media-right-margin".to_string(),
        ];
        caps.finishings_enums = vec![3, 13];
        caps.output_trays = vec![
            OutputTray {
                id: "output-1".to_string(),
                name: "face-down".to_string(),
                capacity: None,
                source: crate::capabilities::models::OUTPUT_BIN_SOURCE.to_string(),
            },
            OutputTray {
                id: "output-2".to_string(),
                name: "stacker-1".to_string(),
                capacity: None,
                source: crate::capabilities::models::OUTPUT_BIN_SOURCE.to_string(),
            },
        ];
        let reply = capabilities_json(&caps);

        assert_eq!(reply["margins"]["setting"], "margins");
        assert_eq!(reply["margins"]["available"], true);
        assert_eq!(reply["margins"]["attribute"], "media-col");
        assert_eq!(reply["margins"]["minMarginsHundredthsOfMm"]["top"], 423);
        assert_eq!(reply["margins"]["marginValuesHundredthsOfMm"]["top"][1], 635);
        // The unit is a field the app can compare against a literal, not a name it has to parse.
        assert_eq!(reply["margins"]["marginUnit"], "hundredthsOfMm");
        assert_eq!(reply["booklet"]["available"], true);
        assert_eq!(reply["booklet"]["finishingValue"], 13);
        assert_eq!(reply["outputBin"]["values"][1], "stacker-1");
        assert_eq!(reply["outputBin"]["choosable"], true);
        for key in ["margins", "booklet", "outputBin"] {
            assert!(
                !reply[key]["reason"].as_str().unwrap_or("").is_empty(),
                "{key} must carry words"
            );
        }
    }

    /// A printer that said nothing about any of the three says so in words, and nothing is
    /// offered for it.
    #[test]
    fn a_silent_printer_offers_none_of_the_three_and_says_why() {
        let reply = capabilities_json(&PrinterCapabilities::new());
        for key in ["margins", "booklet", "outputBin"] {
            assert_eq!(reply[key]["available"], false, "{key} must not be offered");
            assert_eq!(reply[key]["choosable"], false, "{key} must not be choosable");
            assert!(
                reply[key]["reason"].as_str().unwrap_or("").contains("did not report"),
                "{key} reason: {}",
                reply[key]["reason"]
            );
        }
        assert!(reply["margins"]["minMarginsHundredthsOfMm"].is_null());
        assert!(reply["margins"]["marginValuesHundredthsOfMm"].is_null());
        assert!(reply["margins"]["marginUnit"].is_null());
        assert!(reply["booklet"]["finishingValue"].is_null());
    }
}

#[cfg(test)]
mod capability_query_deadline_tests {
    use super::{bounded_query, CAPABILITY_QUERY_DEADLINE_MS};
    use serde_json::json;

    #[test]
    fn a_printer_that_accepts_and_never_answers_returns_inside_the_bound() {
        // A server that answers the TCP handshake and then says nothing: the shape that used to hold
        // the JNI thread. The extractors dial fixed ports (631, 9100, ...) that an unprivileged test
        // cannot bind, so the silent server is driven through the same wrapper with a worker that
        // blocks on it exactly as an extractor's read does.
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind a loopback listener");
        let addr = listener.local_addr().expect("local addr");
        std::thread::spawn(move || {
            if let Ok((stream, _)) = listener.accept() {
                let mut buf = [0u8; 1];
                let _ = std::io::Read::read(&mut &stream, &mut buf);
            }
        });

        let started = std::time::Instant::now();
        let reply = bounded_query(300, move || {
            use std::io::Read;
            let mut stream = std::net::TcpStream::connect(addr).expect("connect to the silent server");
            let mut buf = [0u8; 16];
            let _ = stream.read(&mut buf);
            json!({ "ok": true })
        });
        let elapsed = started.elapsed();

        assert_eq!(reply["ok"], false, "{reply}");
        assert!(
            reply["error"].as_str().unwrap_or("").contains("did not finish"),
            "the reply must say the query was cut off: {reply}"
        );
        assert!(
            elapsed < std::time::Duration::from_secs(2),
            "the call returned after {elapsed:?}, not inside the 300 ms bound"
        );
    }

    #[test]
    fn a_query_that_finishes_inside_the_bound_keeps_its_own_reply() {
        let reply = bounded_query(5_000, || json!({ "ok": true, "firmwareVersion": "1.2.3" }));
        assert_eq!(reply["ok"], true);
        assert_eq!(reply["firmwareVersion"], "1.2.3");
    }

    #[test]
    fn the_bound_covers_every_source_the_engine_tries_in_one_pass() {
        let per_source = crate::capabilities::CapabilityConfig::default().query_timeout_ms;
        assert!(
            CAPABILITY_QUERY_DEADLINE_MS >= per_source * 5,
            "the whole query must cover IPP, PPD, SNMP, PJL and HTTP at {per_source} ms each"
        );
        assert!(CAPABILITY_QUERY_DEADLINE_MS <= 60_000, "a JNI call must not hold a thread for a minute");
    }
}

#[no_mangle]
pub extern "system" fn Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeQueryCapabilities(
    mut env: JNIEnv,
    _class: JClass,
    printer_json: JString,
) -> jstring {
    jni_guard(&mut env, PANIC_FALLBACK_JSON, |env| {
        // Parse input JSON
        let printer_json_str = match to_rust_string(env, printer_json) {
            s if !s.is_empty() => s,
            _ => {
                return env
                    .new_string(safe_json_string(json!({
                        "ok": false,
                        "error": "Invalid printer JSON input"
                    })))
                    .unwrap()
                    .into_raw();
            }
        };

        // Parse printer data
        let printer_data: Value = match serde_json::from_str(&printer_json_str) {
            Ok(data) => data,
            Err(_) => {
                return env
                    .new_string(safe_json_string(json!({
                        "ok": false,
                        "error": "Failed to parse printer JSON"
                    })))
                    .unwrap()
                    .into_raw();
            }
        };

        // Extract printer information
        let ip = printer_data["ip"].as_str().unwrap_or("").to_string();
        let hostname = printer_data["hostname"].as_str().unwrap_or("").to_string();
        let model = printer_data["model"].as_str().unwrap_or("").to_string();
        let vendor = printer_data["vendor"].as_str().unwrap_or("").to_string();

        // Create PrinterDevice (simplified for now)
        let printer = PrinterDevice {
            id: uuid::Uuid::new_v4().to_string(),
            ip,
            hostname,
            model,
            vendor,
            capabilities: None, // Will be populated by this query
            last_seen: chrono::Utc::now(),
            discovery_method: "capability_query".to_string(),
            confidence_score: 1.0,
        };

        let response = capability_query_with_deadline(printer, CAPABILITY_QUERY_DEADLINE_MS);

        let json_str = serde_json::to_string(&response).unwrap_or_else(|_| {
            safe_json_string(json!({
                "ok": false,
                "error": "JSON serialization failed"
            }))
        });

        env.new_string(json_str).unwrap().into_raw()
    })
}

#[cfg(test)]
mod network_trust_bridge_tests {
    use super::evaluate_network_trust_json;

    #[test]
    fn a_confirmed_private_lan_is_allowed_and_carries_the_private_sweep_kind() {
        let facts = r#"{"hasIpv4Lan":true,"localAddress":"192.168.1.20","prefixLength":24,"gateway":"192.168.1.1","confirmedNetworkIds":["7cb8eaf7c7fee076"]}"#;
        let v = evaluate_network_trust_json(facts);
        assert_eq!(v["ok"], true, "{v}");
        assert_eq!(v["evaluated"], true);
        assert_eq!(v["decision"], "ALLOW");
        assert_eq!(v["networkId"], "7cb8eaf7c7fee076");
        assert_eq!(v["sweepNetworkKind"], "private");
        assert_eq!(v["networkConfirmed"], true);
        assert_eq!(v["readable"], true);
    }

    #[test]
    fn an_unconfirmed_lan_asks_and_the_sweep_kind_is_untrusted() {
        let facts = r#"{"hasIpv4Lan":true,"localAddress":"192.168.1.20","prefixLength":24,"gateway":"192.168.1.1","confirmedNetworkIds":[]}"#;
        let v = evaluate_network_trust_json(facts);
        assert_eq!(v["decision"], "ASK_USER");
        assert_eq!(v["sweepNetworkKind"], "untrusted");
        assert_eq!(v["networkConfirmed"], false);
    }

    #[test]
    fn a_public_network_is_blocked_whatever_was_confirmed_before() {
        let facts = r#"{"hasIpv4Lan":true,"localAddress":"8.8.4.4","prefixLength":24,"gateway":"8.8.4.1","confirmedNetworkIds":["anything"]}"#;
        let v = evaluate_network_trust_json(facts);
        assert_eq!(v["decision"], "BLOCK_PUBLIC");
        assert_eq!(v["sweepNetworkKind"], "public");
        assert_eq!(v["networkId"], "");
    }

    #[test]
    fn no_lan_is_not_evaluated_and_is_not_a_refusal() {
        let facts = r#"{"hasIpv4Lan":false,"localAddress":"","prefixLength":0,"gateway":"","confirmedNetworkIds":[]}"#;
        let v = evaluate_network_trust_json(facts);
        assert_eq!(v["evaluated"], false);
        assert_eq!(v["decision"], "ALLOW");
    }

    #[test]
    fn the_notice_and_the_bounds_come_from_the_module_that_enforces_them() {
        let v = evaluate_network_trust_json(r#"{"hasIpv4Lan":false}"#);
        // 51.57: a key, not a sentence. The UI words it; this only proves it arrives.
        assert_eq!(v["scanNoticeKey"], "SCAN_NOTICE");
        assert_eq!(v["maxHosts"], 254);
        assert!(v["minProbeGapMs"].as_u64().unwrap() >= 1);
    }

    #[test]
    fn unreadable_input_is_a_failure_reply_not_a_panic() {
        let v = evaluate_network_trust_json("not json");
        assert_eq!(v["ok"], false);
        assert!(v["error"].as_str().unwrap().contains("network facts"));
    }

    #[test]
    fn every_label_the_trust_gate_emits_is_accepted_by_the_sweep_gate() {
        // The whole point of deriving the label in the engine: a scan must never be refused with
        // UNKNOWN_NETWORK_KIND after the user already confirmed the network.
        for facts in [
            r#"{"hasIpv4Lan":true,"localAddress":"192.168.1.20","prefixLength":24,"gateway":"192.168.1.1","confirmedNetworkIds":["7cb8eaf7c7fee076"]}"#,
            r#"{"hasIpv4Lan":true,"localAddress":"192.168.1.20","prefixLength":24,"gateway":"192.168.1.1","confirmedNetworkIds":[]}"#,
            r#"{"hasIpv4Lan":true,"localAddress":"8.8.4.4","prefixLength":24,"gateway":"8.8.4.1","confirmedNetworkIds":[]}"#,
        ] {
            let v = evaluate_network_trust_json(facts);
            let kind = v["sweepNetworkKind"].as_str().unwrap();
            assert!(
                crate::discovery::scan_policy::NetworkKind::from_label(kind).is_some(),
                "{kind} is not a label the sweep gate accepts"
            );
        }
    }
}

#[cfg(test)]
mod sweep_gate_tests {
    use super::start_discovery_json;
    use serde_json::Value;

    fn code(v: &Value) -> &str {
        assert_eq!(v["ok"], false, "{v}");
        assert_eq!(v["refused"], true, "{v}");
        v["code"].as_str().unwrap()
    }

    #[test]
    fn the_run_path_surfaces_every_refusal_code_it_can_reach() {
        // 42.4: every code in the table has to have a place a person meets it. This drives the run
        // path once per reachable refusal and pins the five codes it answers with, so a refusal
        // that stops being refused (or starts being refused with a different word) fails here
        // rather than in the app.
        let answered = [
            start_discovery_json("192.168.1", 0, 254, 50, "balanced", "private", true, true, ""),
            start_discovery_json("192.168.1", 50, 10, 50, "balanced", "private", true, true, ""),
            start_discovery_json("8.8.8", 1, 254, 50, "balanced", "private", true, true, ""),
            start_discovery_json("192.168.1", 1, 254, 50, "balanced", "public", false, true, ""),
            start_discovery_json("192.168.1", 1, 254, 50, "balanced", "private", false, false, ""),
        ];
        let mut codes: Vec<&str> = answered.iter().map(code).collect();
        codes.sort_unstable();
        codes.dedup();
        assert_eq!(
            codes,
            vec![
                "HOST_OUT_OF_RANGE",
                "NETWORK_NEEDS_CONFIRMATION",
                "NOTICE_NOT_ACKNOWLEDGED",
                "PREFIX_NOT_PRIVATE",
                "RANGE_INVERTED",
            ],
            "the run path's refusals changed shape"
        );
        // RANGE_TOO_LARGE is the sixth code and has no surface here, by the host bound's doing:
        // 255 is refused as a host number before the size clause can count to 255. It stays in the
        // table for a caller that hands `authorize_sweep` a u8 range itself.
    }

    #[test]
    fn the_plan_and_the_sweep_refuse_the_same_host_ranges_with_the_same_code() {
        // 42.4: the range rule lives in one place, so a range the sweep refuses cannot be planned
        // as `ok: true` and shown as a range. The assertion is the agreement, not each side on its
        // own: a plan that refused and a sweep that refused differently would pass two separate
        // tests and still tell the user two things about one rule.
        let cases = [
            (0, 254, "HOST_OUT_OF_RANGE"),
            (1, 255, "HOST_OUT_OF_RANGE"),
            (20, 10, "RANGE_INVERTED"),
        ];
        for (start, end, expected) in cases {
            let facts = format!(
                "{{\"interfaces\":[],\"network\":{{\"kind\":\"wifi\",\"confirmed\":true,\"noticeAcknowledged\":true}},\"settings\":{{\"timeoutMs\":1200,\"startHost\":{start},\"endHost\":{end},\"channels\":[\"mdns\",\"ssdp\",\"probe\"]}},\"sweepOverride\":\"10.0.0\",\"storedPrefix\":null}}"
            );
            let plan: Value =
                serde_json::from_str(&crate::discovery::boundary::scan_plan_json(&facts))
                    .expect("a plan is JSON");
            let sweep =
                start_discovery_json("10.0.0", start, end, 50, "balanced", "private", true, true, "");
            assert_eq!(
                plan["ok"],
                false,
                "the plan for {start}-{end} claimed a range it would not sweep: {plan}"
            );
            assert_eq!(plan["code"], expected, "the plan for {start}-{end} said {plan}");
            assert_eq!(code(&sweep), expected, "the sweep for {start}-{end} said {sweep}");
            assert_eq!(
                plan["code"],
                sweep["code"],
                "the plan and the sweep disagreed on {start}-{end}"
            );
            let mut keys: Vec<&str> = plan
                .as_object()
                .expect("a plan is an object")
                .keys()
                .map(|key| key.as_str())
                .collect();
            keys.sort_unstable();
            assert_eq!(
                keys,
                vec!["channels", "code", "detail", "networkKind", "ok", "reason", "timeoutMs"],
                "the refused plan's shape changed"
            );
        }
    }

    #[test]
    fn row42_3_public_network_unconfirmed_is_refused_before_any_scan() {
        let started = std::time::Instant::now();
        let v = start_discovery_json("192.168.1", 1, 254, 50, "balanced", "public", false, true, "");
        assert_eq!(code(&v), "NETWORK_NEEDS_CONFIRMATION");
        assert!(v.get("hosts").is_none(), "a refused sweep must carry no hosts");
        assert!(started.elapsed().as_millis() < 500, "a refusal must not scan");
    }

    #[test]
    fn row42_3_untrusted_network_unconfirmed_is_refused() {
        let v = start_discovery_json("10.0.7", 1, 254, 50, "fast", "untrusted", false, true, "");
        assert_eq!(code(&v), "NETWORK_NEEDS_CONFIRMATION");
    }

    #[test]
    fn row42_3_an_unknown_network_label_is_refused_not_treated_as_private() {
        let v = start_discovery_json("192.168.1", 1, 254, 50, "balanced", "", true, true, "");
        assert_eq!(code(&v), "UNKNOWN_NETWORK_KIND");
        let v = start_discovery_json("192.168.1", 1, 254, 50, "balanced", "home-ish", true, true, "");
        assert_eq!(code(&v), "UNKNOWN_NETWORK_KIND");
    }

    /// 42.4 / 51.57: a sweep without the acknowledgement is refused, and the refusal hands the caller the notice it
    /// is about. That notice is a KEY now, so the assertion is equality with the key rather than a length: a length
    /// check passes for any sentence, including one in the wrong language, which is what 51.57 removed. Equality also
    /// catches the drift a length check cannot - the key the refusal names and the key the UI words have to be the
    /// same string, and this is the test that says so on the refusal path.
    #[test]
    fn row42_4_a_sweep_without_the_notice_acknowledged_is_refused() {
        let v = start_discovery_json("192.168.1", 1, 254, 50, "balanced", "private", false, false, "");
        assert_eq!(code(&v), "NOTICE_NOT_ACKNOWLEDGED");
        assert_eq!(
            v["detail"]["noticeKey"],
            crate::discovery::scan_policy::SCAN_NOTICE_KEY,
            "the caller gets the notice key to word: {v}"
        );
    }

    #[test]
    fn row42_4_public_prefix_inverted_range_and_out_of_range_hosts_are_refused() {
        let v = start_discovery_json("8.8.8", 1, 254, 50, "balanced", "private", true, true, "");
        assert_eq!(code(&v), "PREFIX_NOT_PRIVATE");
        let v = start_discovery_json("192.168.1", 50, 10, 50, "balanced", "private", true, true, "");
        assert_eq!(code(&v), "RANGE_INVERTED");
        let v = start_discovery_json("192.168.1", 0, 254, 50, "balanced", "private", true, true, "");
        assert_eq!(code(&v), "HOST_OUT_OF_RANGE");
        let v = start_discovery_json("192.168.1", 1, 300, 50, "balanced", "private", true, true, "");
        assert_eq!(code(&v), "HOST_OUT_OF_RANGE");
    }

    /// 42.4 / 51.57: the authorized path runs, and it returns the notice the caller must show before the sweep.
    /// Same change of assertion as the refusal above, and for the same reason: the caller is handed a key, and the
    /// claim worth pinning is that the key it is handed is the one the UI knows how to word.
    #[test]
    fn row42_4_an_authorized_sweep_runs_and_returns_its_notice() {
        // One private address, short timeout: proves the authorized path reaches the scanner.
        let v = start_discovery_json("192.168.213", 7, 7, 50, "fast", "private", true, true, "");
        assert_eq!(v["ok"], true, "{v}");
        assert!(v["hosts"].is_array());
        assert_eq!(
            v["noticeKey"],
            crate::discovery::scan_policy::SCAN_NOTICE_KEY,
            "the caller gets the notice key to word: {v}"
        );
    }

    #[test]
    fn row42_4_an_authorized_sweep_reports_whether_it_was_truncated() {
        let v = start_discovery_json("10.213.213", 9, 9, 50, "fast", "public", true, true, "");
        assert_eq!(v["ok"], true, "{v}");
        assert_eq!(v["hostsInRange"], 1);
        assert_eq!(v["hostsNotReached"], 0);
        assert_eq!(v["truncated"], false);
    }

    #[test]
    fn row42_3_a_confirmed_public_network_may_be_swept_on_a_private_prefix() {
        let v = start_discovery_json("10.213.213", 9, 9, 50, "fast", "public", true, true, "");
        assert_eq!(v["ok"], true, "{v}");
    }

    #[test]
    fn a_sweep_that_left_by_an_unnamed_interface_does_not_read_as_an_empty_network() {
        // No interface named: the sweep cannot say which network it looked at, and the answer says
        // so instead of leaving an empty host list to read as "nothing is on this network".
        let unnamed =
            start_discovery_json("10.213.213", 9, 9, 50, "fast", "private", true, true, "");
        assert_eq!(unnamed["ok"], true, "{unnamed}");
        assert!(unnamed["localAddress"].is_null(), "{unnamed}");
        assert_eq!(unnamed["interfaceNamed"], serde_json::json!(false));
        assert_eq!(unnamed["hostsDiscovered"], serde_json::json!(0));
        let note = unnamed["sweepNote"]
            .as_str()
            .expect("a sweep with no interface says so");
        assert!(note.contains("unnamed interface"), "{note}");

        // Named: the address rides back out, so the screen can say which network was swept, and the
        // sentence that explains an empty result is not there.
        let named = start_discovery_json(
            "10.213.213", 9, 9, 50, "fast", "private", true, true, "10.213.213.7",
        );
        assert_eq!(named["localAddress"], serde_json::json!("10.213.213.7"));
        assert_eq!(named["interfaceNamed"], serde_json::json!(true));
        assert_eq!(named["sweepNote"], serde_json::json!(""));
    }
}


#[cfg(test)]
mod capability_reply_sources_tests {
    use super::*;
    use crate::capabilities::CapabilitySourceStatus;

    fn a_printer() -> PrinterDevice {
        PrinterDevice {
            id: "reply-sources".to_string(),
            ip: "192.168.1.50".to_string(),
            hostname: "printer".to_string(),
            model: String::new(),
            vendor: String::new(),
            capabilities: None,
            last_seen: chrono::Utc::now(),
            discovery_method: "capability_query".to_string(),
            confidence_score: 1.0,
        }
    }

    fn status(source: &str, queried: bool, claims: usize, note: &str) -> CapabilitySourceStatus {
        CapabilitySourceStatus {
            source: source.to_string(),
            queried,
            claims,
            note: note.to_string(),
        }
    }

    /// Spec 6.3: the reply says what each source produced, and the silent printer is the case that
    /// must not collapse to an empty array.
    #[test]
    fn a_capability_reply_carries_every_source_with_what_it_produced() {
        let reply = capability_reply_json(capabilities::CapabilityQueryResult {
            printer: a_printer(),
            capabilities: None,
            query_time_ms: 12,
            confidence: 0.0,
            protocols_used: vec![],
            errors: vec!["IPP: connection refused".to_string()],
            sources: vec![
                status("IPP", true, 0, "connection refused"),
                status("PPD", false, 0, "the printer advertised no PPD"),
                status("PJL", true, 0, "no answer within the budget"),
                status("HTTP", false, 0, "skipped: nothing else answered"),
            ],
            firmware_version: None,
        });

        assert_eq!(reply["ok"], false, "{reply}");
        let rows = reply["sources"].as_array().expect("sources must be an array");
        assert_eq!(rows.len(), 4, "{reply}");
        assert_eq!(rows[0]["source"], "IPP");
        assert_eq!(rows[0]["queried"], true);
        assert_eq!(rows[0]["claims"], 0);
        assert_eq!(rows[0]["note"], "connection refused");
        assert_eq!(rows[1]["source"], "PPD");
        assert_eq!(rows[1]["queried"], false);
        assert_eq!(rows[1]["note"], "the printer advertised no PPD");
        assert_eq!(rows[2]["source"], "PJL");
        assert_eq!(rows[2]["note"], "no answer within the budget");
        assert_eq!(rows[3]["source"], "HTTP");
        assert_eq!(rows[3]["note"], "skipped: nothing else answered");
    }
}

#[cfg(test)]
mod bad_local_address_tests {
    use super::*;

    /// The row this exists for: a probe that never ran must not report an unreachable host.
    #[test]
    fn a_probe_that_never_ran_reports_unknown_not_false() {
        let reply = bad_local_address_reply("192.168.1.42", 9100, 500, "not-an-ip");
        assert_eq!(reply["error"], "BAD_LOCAL_ADDRESS");
        assert!(
            reply["reachable"].is_null(),
            "nothing was asked, so the answer is unknown rather than false: {reply}"
        );
        assert_ne!(
            reply["reachable"],
            json!(false),
            "false is the value that reads as a closed port downstream: {reply}"
        );
        assert_eq!(reply["portOpen"], false);
        assert!(
            reply["reason"]
                .as_str()
                .unwrap_or_default()
                .contains("did not run"),
            "the reply still says why nothing was asked: {reply}"
        );
    }
}
