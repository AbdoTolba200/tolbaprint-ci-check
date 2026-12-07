//! The §51 bridge surface: the shapes the Kotlin callers hand over and the shapes they read
//! back, so that every classification decision in `fingerprint` is reachable from Kotlin
//! without a single rule staying on the Kotlin side.
//!
//! Requests are JSON the caller built from what it actually observed. Answers are JSON in the
//! same shapes the Kotlin data classes had, so the call sites keep compiling unchanged.
//! An answer of "" or "null" means the request could not be read: the Kotlin side treats that
//! as the engine failing, never as an empty result.

use serde_json::{json, Value};

use super::fingerprint_answers;
use super::fingerprint::{
    self, AnswerKind, Band, DeviceListing, Evidence, Observation, ProbeRecord, Signals, UserCorrection,
    VerificationAnswer, Verdict,
};

fn text(value: &Value, key: &str) -> String {
    value
        .get(key)
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_string()
}

fn flag(value: &Value, key: &str) -> bool {
    value.get(key).and_then(Value::as_bool).unwrap_or(false)
}

fn count(value: &Value, key: &str) -> i64 {
    value.get(key).and_then(Value::as_i64).unwrap_or(0)
}

fn strings(value: &Value, key: &str) -> Vec<String> {
    value
        .get(key)
        .and_then(Value::as_array)
        .map(|items| {
            items
                .iter()
                .filter_map(Value::as_str)
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default()
}

fn ports(value: &Value, key: &str) -> Vec<u16> {
    value
        .get(key)
        .and_then(Value::as_array)
        .map(|items| {
            items
                .iter()
                .filter_map(Value::as_u64)
                .filter_map(|port| u16::try_from(port).ok())
                .collect()
        })
        .unwrap_or_default()
}

fn parse(request: &str) -> Option<Value> {
    serde_json::from_str::<Value>(request).ok()
}

/// The observation a probe request describes. Everything is what the caller observed; the
/// answer is the kind the engine's own probe report named, never a protocol word.
fn observation_from_request(request: &str) -> Option<Observation> {
    let value = parse(request)?;
    let ip = text(&value, "ip");
    let open_ports = ports(&value, "openPorts");
    // Doc 12 step 3: the answers this scan decoded stay in Rust. Each port's kind is read back
    // from the run the probe noted it in, so nothing about the answer is carried by the caller.
    // A request built from a stored row says so and reads none of them: a stored verdict is built
    // from what the row stored, or the same row would derive a stronger verdict during a sweep.
    let answer_kinds: Vec<(u16, AnswerKind)> = if flag(&value, "fromStored") {
        Vec::new()
    } else {
        open_ports
            .iter()
            .map(|port| {
                (
                    *port,
                    AnswerKind::from_name(&fingerprint_answers::kind_for(&ip, *port)),
                )
            })
            .filter(|(_, kind)| *kind != AnswerKind::None)
            .collect()
    };
    Some(Observation {
        ip,
        observed_at_ms: count(&value, "observedAtMs"),
        open_ports,
        http_answered: flag(&value, "httpAnswered"),
        web80: flag(&value, "web80"),
        web443: flag(&value, "web443"),
        snmp_answered: flag(&value, "snmpAnswered"),
        answer: None,
        answer_kind: AnswerKind::None,
        answer_kinds,
        pjl_info_id_model: text(&value, "pjlInfoIdModel"),
        service_banner: text(&value, "serviceBanner"),
        http_title: text(&value, "httpTitle"),
        http_server: text(&value, "httpServer"),
        http_body: text(&value, "httpBody"),
        snmp_sys_descr: text(&value, "snmpSysDescr"),
        snmp_model: text(&value, "snmpModel"),
        snmp_printer_name: text(&value, "snmpPrinterName"),
        snmp_hr_device_descr: text(&value, "snmpHrDeviceDescr"),
        mac_address: text(&value, "macAddress"),
        mac_vendor: text(&value, "macVendor"),
        mdns_service_type: text(&value, "mdnsServiceType"),
        mdns_txt_records: strings(&value, "mdnsTxtRecords"),
        reverse_dns_name: text(&value, "reverseDnsName"),
        tls_common_name: text(&value, "tlsCommonName"),
        tls_organization: text(&value, "tlsOrganization"),
        ssdp_manufacturer: text(&value, "ssdpManufacturer"),
        ssdp_model_name: text(&value, "ssdpModelName"),
        ssdp_device_type: text(&value, "ssdpDeviceType"),
        favicon_hash: text(&value, "faviconHash"),
        favicon_vendor: text(&value, "faviconVendor"),
        manual_model: text(&value, "manualModel"),
    })
}

fn signals_from_request(request: &str) -> Option<Signals> {
    Some(fingerprint::signals_from_probe(&observation_from_request(request)?))
}

fn signals_json(signals: &Signals) -> String {
    serde_json::to_string(signals).unwrap_or_default()
}

fn verdict_json(verdict: &Verdict) -> String {
    serde_json::to_string(verdict).unwrap_or_default()
}

fn verdict_from_request(request: &str) -> Option<Verdict> {
    serde_json::from_str::<Verdict>(request).ok()
}

fn band_name(band: Band) -> String {
    band.stored_name().to_string()
}

fn band_from_name(name: &str) -> Option<Band> {
    [
        Band::ConfirmedPrinter,
        Band::PrinterCandidate,
        Band::UnknownDevice,
    ]
    .into_iter()
    .find(|band| band.stored_name() == name)
}

/// §51.5/§51.6/§51.9/§51.10: the signal set for one probe.
pub fn signals_from_probe(request: &str) -> String {
    match signals_from_request(request) {
        Some(signals) => signals_json(&signals),
        None => String::new(),
    }
}

/// §51.29/§51.10: the signal set for a candidate that exists only because a print service was
/// announced for it.
pub fn signals_from_announcement(request: &str) -> String {
    let value = match parse(request) {
        Some(value) => value,
        None => return String::new(),
    };
    let advertised_port = u16::try_from(count(&value, "advertisedPort")).unwrap_or(0);
    let observation = fingerprint::announcement_observation(
        &text(&value, "ip"),
        count(&value, "observedAtMs"),
        &text(&value, "serviceType"),
        &strings(&value, "txtRecords"),
        advertised_port,
        flag(&value, "advertisedPortOpen"),
    );
    signals_json(&fingerprint::signals_from_probe(&observation))
}

/// §51.2/§51.13: the verdict for a signal set.
pub fn evaluate(request: &str) -> String {
    let signals = match serde_json::from_str::<Signals>(request) {
        Ok(signals) => signals,
        Err(_) => return String::new(),
    };
    verdict_json(&fingerprint::evaluate(&signals))
}

/// 51.12: the vendor a hostname names, or "".
pub fn vendor_from_hostname(hostname: &str) -> String {
    fingerprint::vendor_from_hostname(hostname)
}

/// §51.22: the verdict a stored row carries, as JSON, or "null" when it carries none.
pub fn stored_verdict(stored: &str) -> String {
    match fingerprint::read_stored_verdict(stored) {
        Some(verdict) => verdict_json(&verdict),
        None => "null".to_string(),
    }
}

/// §51.14-§51.16: the band a stored row carries, or "".
pub fn band_of(stored: &str) -> String {
    match fingerprint::band_of(stored) {
        Some(band) => band_name(band),
        None => String::new(),
    }
}

/// §51.3/§51.22: the stored text, in the Kotlin writer's own shape.
pub fn evidence_json(request: &str) -> String {
    match verdict_from_request(request) {
        Some(verdict) => fingerprint::evidence_json(&verdict),
        None => String::new(),
    }
}

/// §51.3/§51.22: the stored text with the format version named.
pub fn stored_verdict_json(request: &str) -> String {
    match verdict_from_request(request) {
        Some(verdict) => fingerprint::stored_verdict_json(&verdict),
        None => String::new(),
    }
}

/// 51.24: the user's correction applied to a verdict.
pub fn apply_user_correction(request: &str, kind_label: &str, corrected_at_ms: i64) -> String {
    let verdict = match verdict_from_request(request) {
        Some(verdict) => verdict,
        None => return String::new(),
    };
    let correction = match fingerprint::stored_correction(kind_label, corrected_at_ms) {
        Some(correction) => correction,
        // No usable correction: the verdict comes back exactly as it was.
        None => return verdict_json(&verdict),
    };
    verdict_json(&fingerprint::apply_user_correction(&verdict, &correction))
}

/// 51.24: the band a kind label names, or "".
pub fn correction_band(kind_label: &str) -> String {
    match fingerprint::correction_band(kind_label) {
        Some(band) => band_name(band),
        None => String::new(),
    }
}

/// 51.24: the stored correction as "BAND|atMs", or "" when nothing usable was saved.
pub fn stored_correction(kind_label: &str, corrected_at_ms: i64) -> String {
    match fingerprint::stored_correction(kind_label, corrected_at_ms) {
        Some(correction) => format!(
            "{}|{}",
            correction.band.stored_name(),
            correction.corrected_at_ms
        ),
        None => String::new(),
    }
}

/// 51.24: the card line for a correction, or "" when there is no usable correction.
pub fn correction_summary_line(kind_label: &str, corrected_at_ms: i64, date_text: &str) -> String {
    match fingerprint::stored_correction(kind_label, corrected_at_ms) {
        Some(correction) => fingerprint::correction_summary_line(&correction, date_text),
        None => String::new(),
    }
}

/// 51.24/§51.22: the card line for a corrected row.
pub fn corrected_summary_line(kind_label: &str, corrected_at_ms: i64, date_text: &str) -> String {
    fingerprint::corrected_summary_line(kind_label, corrected_at_ms, date_text)
}

/// §51.21: the band a row is shown with, or "".
pub fn band_for_row(kind_label: &str, corrected_at_ms: i64, stored: &str) -> String {
    match fingerprint::band_for_row(kind_label, corrected_at_ms, stored) {
        Some(band) => band_name(band),
        None => String::new(),
    }
}

/// §51.29: whether and how a host appears in the device list.
pub fn listing_for(request: &str, has_sign_of_life: bool) -> String {
    let verdict = match verdict_from_request(request) {
        Some(verdict) => verdict,
        None => return String::new(),
    };
    let listing = fingerprint::listing_for(&verdict, has_sign_of_life);
    match listing {
        DeviceListing::Hidden => "HIDDEN",
        DeviceListing::ListedUnknown => "LISTED_UNKNOWN",
        DeviceListing::ListedCandidate => "LISTED_CANDIDATE",
        DeviceListing::ListedConfirmed => "LISTED_CONFIRMED",
    }
    .to_string()
}

/// §51.14: the label for a verdict's band.
pub fn band_label(request: &str) -> String {
    match verdict_from_request(request) {
        Some(verdict) => fingerprint::band_label(&verdict).to_string(),
        None => String::new(),
    }
}

/// §51.21: the one-line card summary.
pub fn summary_line(request: &str) -> String {
    match verdict_from_request(request) {
        Some(verdict) => fingerprint::summary_line(&verdict),
        None => String::new(),
    }
}

/// §51.20: the stored text with this attempt's probe records appended.
pub fn with_probe_records(stored: &str, records_json: &str) -> String {
    let records: Vec<ProbeRecord> = match serde_json::from_str::<Vec<Value>>(records_json) {
        Ok(items) => items
            .iter()
            .map(|item| ProbeRecord {
                kind: text(item, "kind"),
                attempt: i32::try_from(count(item, "attempt")).unwrap_or(0),
                result: text(item, "result"),
                duration_ms: count(item, "durationMs"),
            })
            .collect(),
        Err(_) => return stored.to_string(),
    };
    fingerprint::with_probe_records(stored, &records)
}

/// §51.3: a stored row whose read times are carried forward from the previous one.
pub fn carry_forward_json(previous: &str, fresh: &str) -> String {
    fingerprint::carry_forward_json(previous, fresh)
}

/// §51.22: the "why did this show up" list. Each row carries its read time; the caller formats
/// it in the phone's own time zone.
pub fn explain_classification(request: &str) -> String {
    let verdict = match verdict_from_request(request) {
        Some(verdict) => verdict,
        None => return String::new(),
    };
    let (headline, rows, contradictions) = fingerprint::explain_classification(&verdict);
    let rows: Vec<Value> = rows
        .iter()
        .map(|row| {
            json!({
                "claim": row.claim,
                "source": row.source,
                "weight": row.weight,
                "readAtMs": row.read_at_ms,
            })
        })
        .collect();
    json!({
        "headline": headline,
        "rows": rows,
        "contradictions": contradictions,
    })
    .to_string()
}

/// §51.15: the stored text after an active verification.
pub fn apply_verification(stored: &str, answer_json: &str, observed_at_ms: i64) -> String {
    let value = match parse(answer_json) {
        Some(value) => value,
        None => return stored.to_string(),
    };
    let answer = VerificationAnswer {
        port: u16::try_from(count(&value, "port")).unwrap_or(0),
        answered: flag(&value, "answered"),
        proven: flag(&value, "proven"),
        protocol: text(&value, "protocol"),
    };
    fingerprint::apply_verification(stored, &answer, observed_at_ms)
}

/// §51.15/§51.3: the stored text after a scan, keeping an earlier verification.
pub fn merge_scan_keeping_verification(previous: &str, fresh: &str) -> String {
    fingerprint::merge_scan_keeping_verification(previous, fresh)
}

/// A verdict built by hand, for the JNI entry that receives a stored row and must answer with
/// the stored label: used by nothing else, and never a classification.
pub fn stored_label_of(request: &str) -> String {
    match verdict_from_request(request) {
        Some(verdict) => fingerprint::band_label(&verdict).to_string(),
        None => String::new(),
    }
}

#[allow(dead_code)]
fn evidence_round_trip(items: &[Evidence]) -> Vec<Evidence> {
    items.to_vec()
}

#[allow(dead_code)]
fn correction_of(band: Band, at: i64) -> UserCorrection {
    UserCorrection {
        band,
        corrected_at_ms: at,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::discovery::adaptive_probe::{answer_kind_name, AnswerContent};

    #[test]
    fn an_answer_the_probe_noted_during_a_scan_reaches_the_signal_set() {
        // Catches the seam the sweep now wires: the probe notes each port's decoded answer in Rust
        // while a classification scan is open, and the classification reads it back for the ports
        // the caller reported. With no scan open every answer was dropped, so a device that
        // answered an LPD queue probe was classified on the port connection alone.
        let _guard = fingerprint_answers::test_scan_guard();
        let ip = "192.168.1.20";
        let request = json!({
            "ip": ip,
            "observedAtMs": 1_700_000_000_000i64,
            "openPorts": [515, 9100],
        })
        .to_string();
        let noted = answer_kind_name(Some(&AnswerContent::LpdAck(0)));

        fingerprint_answers::end();
        fingerprint_answers::note(ip, 515, &noted);
        let outside = signals_from_request(&request).expect("signals outside a scan");
        assert!(
            !outside.lpd_acked,
            "a note made with no scan open must not reach the signals"
        );

        fingerprint_answers::begin();
        fingerprint_answers::note(ip, 515, &noted);
        let inside = signals_from_request(&request).expect("signals inside a scan");
        assert!(
            inside.lpd_acked,
            "the answer the probe noted for port 515 must reach the signals"
        );
        fingerprint_answers::end();
    }

    #[test]
    fn a_stored_rows_verdict_never_reads_the_live_scans_answers() {
        // Catches the window this closes: a stored verdict is derived from the row's own fields,
        // and while a sweep is open the engine would otherwise attach the answers that sweep noted
        // for the same ip:port. The same stored row would then derive a stronger verdict during a
        // sweep than outside one, which the stored-verdict promise rules out.
        let _guard = fingerprint_answers::test_scan_guard();
        let ip = "192.168.1.20";
        let at = 1_700_000_000_000i64;
        let stored = json!({
            "ip": ip,
            "observedAtMs": at,
            "openPorts": [515],
            "fromStored": true,
        })
        .to_string();
        let live = json!({
            "ip": ip,
            "observedAtMs": at,
            "openPorts": [515],
        })
        .to_string();
        let noted = answer_kind_name(Some(&AnswerContent::LpdAck(0)));

        fingerprint_answers::end();
        fingerprint_answers::begin();
        fingerprint_answers::note(ip, 515, &noted);

        let stored_signals = signals_from_request(&stored).expect("stored signals");
        assert!(
            !stored_signals.lpd_acked,
            "a stored row's verdict must not include the live scan's answers"
        );
        let live_signals = signals_from_request(&live).expect("live signals");
        assert!(
            live_signals.lpd_acked,
            "the live probe path still reads the answers it noted"
        );

        fingerprint_answers::end();
    }

    #[test]
    fn the_stored_correction_crosses_the_wire_as_band_name_pipe_time() {
        // Catches the format agreement: this exact string is what the Kotlin side splits on '|'
        // (DiscoveryFingerprint.kt:826-828, substringBefore/substringAfter). Nothing else pins the
        // separator or the field order, so a change here would make every saved correction vanish
        // - the parse returns null and the row falls back to no override - with nothing red.
        assert_eq!(
            stored_correction(Band::PrinterCandidate.arabic_label(), 5_000),
            "PRINTER_CANDIDATE|5000"
        );
        assert_eq!(
            stored_correction(Band::ConfirmedPrinter.arabic_label(), 5_000),
            "CONFIRMED_PRINTER|5000"
        );
        assert_eq!(stored_correction("ليست طابعة", 5_000), "");
        assert_eq!(stored_correction(Band::UnknownDevice.arabic_label(), 0), "");
    }
}
