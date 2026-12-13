//! Doc 10 section 4: the boundary between Android and Rust, in the direction that
//! carries facts.
//!
//! One entry point, JSON in and JSON out, matching the convention every existing
//! bridge call uses. Kotlin sends what only Android can know - the interface list,
//! the network it is on, the settings that bound the work - and gets back the plan
//! for one sweep. Nothing in the answer is a number for Kotlin to compare against a
//! threshold: the range, whether there is one, and the sentence that says what was
//! swept are all decided here.
//!
//! # What this does not decide
//!
//! The network trust gate. `network_trust::decide` is already Rust and Kotlin
//! already enforces its verdict (`scanNowInternal` 2534-2540); doc 10 section 8.1
//! records that what remains on the Kotlin side is enforcement, which is a Kotlin
//! job. Re-deciding it here would be a second copy of a rule that has a survivor.
//!
//! The scan timeout's bounds. The stored value is repaired into 500..5000 by the
//! settings layer, in all three of its read paths, and that repair is a live patch
//! in Kotlin. Clamping again here would be a second copy of the same rule, so the
//! bound arrives as a fact and is carried through unchanged. If the repair ever
//! moves to Rust, it moves with its tests and this comment goes.
//!
//! # Why the plan carries a sentence
//!
//! `SweepRange::sweep_leaves_part_of_the_network_unswept` exists because a sweep of the /24
//! inside a /16 is not the /16, and a partial sweep that reads as a full one is the
//! same defect as sweeping 192.168.1 on a network that is not 192.168.1. The caller
//! shows this sentence instead of composing its own.

use serde::Deserialize;
use serde_json::json;

use super::adaptive_probe::ProbeReport;
use super::fingerprint::{
    evaluate, signals_from_probe, stored_verdict_json, Observation, Signals, Verdict,
};
use super::subnet_choice::{choose_sweep_range, NetworkInterface, SubnetChoice};

/// Everything Kotlin sends, and nothing else. Facts only: each field is something
/// the platform reported or the user set, never a conclusion drawn from them.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct AndroidFacts {
    /// The interface list, in the platform's own terms. `isDefault` is required on
    /// each entry: an omitted flag reads as "no interface carries the active
    /// network", which is a different answer, so a caller's mistake must fail to
    /// parse rather than become a refusal that looks like a network problem.
    pub interfaces: Vec<NetworkInterface>,
    pub network: NetworkFacts,
    pub settings: WorkBounds,
    /// What the user typed for this sweep, if anything.
    pub sweep_override: Option<String>,
    /// What settings hold, if anything. Blank counts as absent, which is what
    /// "unset" is once the stored default stopped being 192.168.1.
    pub stored_prefix: Option<String>,
}

/// The network the phone is on, as the platform reports it.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NetworkFacts {
    /// The platform's network kind, carried through: this layer does not map it.
    pub kind: String,
    /// The user has confirmed this network.
    pub confirmed: bool,
    /// The notice for this network has been acknowledged.
    pub notice_acknowledged: bool,
}

/// The settings that bound the work.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct WorkBounds {
    /// Milliseconds per probe, already repaired by the settings layer.
    pub timeout_ms: u32,
    /// The user's configured host range. Used only for a range the user set: a
    /// derived range is its own /24's 1..254.
    pub start_host: u8,
    pub end_host: u8,
    /// Enabled channels, in the order the settings list them.
    pub channels: Vec<String>,
}

/// The plan for one sweep, or the honest reason there is none.
///
/// JSON, camelCase, and the same shape on every path: `ok` is always present, and
/// a caller that only reads `ok` cannot mistake a refusal for an empty LAN.
pub fn scan_plan_json(facts_json: &str) -> String {
    let facts: AndroidFacts = match serde_json::from_str(facts_json) {
        Ok(facts) => facts,
        // A caller that cannot describe the phone has not described a network with
        // no printers. The distinction is the whole reason this is an error and not
        // an empty plan.
        Err(error) => {
            return json!({
                "ok": false,
                "reason": "unreadableFacts",
                "detail": error.to_string(),
            })
            .to_string();
        }
    };
    plan_for(&facts).to_string()
}

/// The decision itself, separate from the wire so it can be tested as a value.
pub fn plan_for(facts: &AndroidFacts) -> serde_json::Value {
    let choice = choose_sweep_range(
        facts.sweep_override.as_deref(),
        facts.stored_prefix.as_deref(),
        facts.settings.start_host,
        facts.settings.end_host,
        &facts.interfaces,
    );
    match choice {
        SubnetChoice::Sweep(range) => json!({
            "ok": true,
            "prefix": range.prefix,
            "startHost": range.start_host,
            "endHost": range.end_host,
            "timeoutMs": facts.settings.timeout_ms,
            "channels": facts.settings.channels,
            "networkKind": facts.network.kind,
            "source": range.source.label(),
            "interface": range.interface.as_ref().map(|chosen| chosen.name.clone()),
            "narrowed": range.sweep_leaves_part_of_the_network_unswept(),
            "note": sweep_note(&range),
        }),
        SubnetChoice::Refused(refusal) => json!({
            // 42.4: the same code the sweep returns for the same range, from the same table,
            // because a plan shown as a range the sweep then refuses is a lie told before the
            // refusal.
            "ok": false,
            "reason": "hostRangeRefused",
            "code": refusal.code(),
            "detail": json!(refusal),
            "timeoutMs": facts.settings.timeout_ms,
            "channels": facts.settings.channels,
            "networkKind": facts.network.kind,
        }),
        SubnetChoice::NoUsableInterface {
            reason,
            interfaces_seen,
            addresses_seen,
        } => json!({
            "ok": false,
            "reason": reason.label(),
            "interfacesSeen": interfaces_seen,
            "addressesSeen": addresses_seen,
            "timeoutMs": facts.settings.timeout_ms,
            "channels": facts.settings.channels,
            "networkKind": facts.network.kind,
            "note": no_range_note(&reason),
        }),
    }
}

/// What was swept, in words the card can show. A narrowed sweep says what it was
/// narrowed from, because "scanned 10.0.2.1-254" on a /16 network is true and
/// misleading on its own.
fn sweep_note(range: &super::subnet_choice::SweepRange) -> String {
    let hosts = format!("{}.{}-{}", range.prefix, range.start_host, range.end_host);
    match (&range.interface, range.sweep_leaves_part_of_the_network_unswept()) {
        (Some(chosen), true) => format!(
            "scanned {} of a {}/{} network",
            hosts, chosen.address, chosen.prefix_len
        ),
        _ => format!("scanned {}", hosts),
    }
}

/// Why there is no range, in words. Each reason is a different thing to fix, so
/// each gets its own sentence rather than one "nothing found".
fn no_range_note(reason: &super::subnet_choice::NoUsableInterfaceReason) -> String {
    match reason {
        super::subnet_choice::NoUsableInterfaceReason::NoActiveInterfaceNamed => {
            "no network interface is carrying the active network".to_string()
        }
        super::subnet_choice::NoUsableInterfaceReason::ActiveInterfaceHasNoSweepableAddress {
            name,
        } => format!("{} has no address on this network that may be swept", name),
        super::subnet_choice::NoUsableInterfaceReason::ActiveInterfaceIsIpv6Only { name } => {
            format!("{} has only an IPv6 address on this network, and the sweep is IPv4", name)
        }
        super::subnet_choice::NoUsableInterfaceReason::ActiveInterfaceHasPublicAddress { name } => {
            format!(
                "{} has a public address, and this app sweeps only private networks",
                name
            )
        }
    }
}

// ---------------------------------------------------------------------------
// The facts-out direction, inside Rust (doc 12 step 3, amended)
// ---------------------------------------------------------------------------

/// Doc 12 step 3 as amended by the owner: the probe hands its reports to the verdict
/// functions inside Rust, and the JSON boundary sits at the outer edge.
///
/// The amendment is the design, not a shortcut. Kotlin never holds an `AnswerContent`:
/// the probe runs here, and a carrier that sent the content out to Kotlin so it could be
/// sent back would make every field of it something Kotlin could re-decide, which is
/// what this boundary exists to stop. What crosses the FFI is facts in and rows out.
///
/// One host has many ports, so this folds over them: a signal any port produced is a
/// signal the host produced. It is a fold and not a precedence order, because no rule
/// in the spec ranks one port's answer above another's.
pub fn signals_for_host(ip: &str, observed_at_ms: i64, reports: &[ProbeReport]) -> Signals {
    let mut merged = Signals {
        ip: ip.to_string(),
        observed_at_ms,
        ..Default::default()
    };
    for report in reports {
        // A port that refused the connection or never answered is not an open port.
        if report.protocol == "closed" || report.protocol == "unreachable" {
            continue;
        }
        let mut observation = Observation {
            ip: ip.to_string(),
            observed_at_ms,
            open_ports: vec![report.port],
            answer: report.answer.clone(),
            service_banner: report.service_banner.clone(),
            ..Default::default()
        };
        if !report.service_banner.trim().is_empty() {
            observation.http_answered = report.protocol == "http";
        }
        merge_signals(&mut merged, &signals_from_probe(&observation));
    }
    merged
}

/// The verdict and its stored form, from one host's reports. One call, because the row
/// and the verdict it describes must never be assembled from two different reads.
pub fn verdict_for_host(
    ip: &str,
    observed_at_ms: i64,
    reports: &[ProbeReport],
) -> (Verdict, String) {
    let verdict = evaluate(&signals_for_host(ip, observed_at_ms, reports));
    let stored = stored_verdict_json(&verdict);
    (verdict, stored)
}

/// Fold one port's signals into the host's. A flag any port set stays set; the first
/// non-empty text wins, because the alternative is a rule about which port's text is
/// better and there is none.
fn merge_signals(into: &mut Signals, from: &Signals) {
    into.open_ports.extend(from.open_ports.iter().copied());
    into.open_ports.sort_unstable();
    into.open_ports.dedup();
    into.responding_ports.extend(from.responding_ports.iter().copied());
    into.responding_ports.sort_unstable();
    into.responding_ports.dedup();
    into.ipp_attributes_answered |= from.ipp_attributes_answered;
    into.lpd_acked |= from.lpd_acked;
    into.raw_greeting_has_pjl |= from.raw_greeting_has_pjl;
    into.http_body_has_printer_keywords |= from.http_body_has_printer_keywords;
    for (slot, value) in [
        (&mut into.pjl_info_id_model, &from.pjl_info_id_model),
        (&mut into.http_title, &from.http_title),
        (&mut into.http_server, &from.http_server),
        (&mut into.mac_vendor, &from.mac_vendor),
        (&mut into.mac_address, &from.mac_address),
        (&mut into.favicon_hash, &from.favicon_hash),
        (&mut into.favicon_vendor, &from.favicon_vendor),
        (&mut into.manual_model, &from.manual_model),
        (&mut into.tls_common_name, &from.tls_common_name),
        (&mut into.tls_organization, &from.tls_organization),
        (&mut into.snmp_sys_descr, &from.snmp_sys_descr),
        (&mut into.snmp_hr_device_descr, &from.snmp_hr_device_descr),
        (&mut into.snmp_printer_name, &from.snmp_printer_name),
        (&mut into.snmp_model, &from.snmp_model),
        (&mut into.mdns_txt_model, &from.mdns_txt_model),
        (&mut into.mdns_txt_note, &from.mdns_txt_note),
        (&mut into.ssdp_manufacturer, &from.ssdp_manufacturer),
        (&mut into.ssdp_model_name, &from.ssdp_model_name),
        (&mut into.ssdp_device_type, &from.ssdp_device_type),
        (&mut into.reverse_dns_name, &from.reverse_dns_name),
    ] {
        if slot.trim().is_empty() {
            *slot = value.clone();
        }
    }
    for (slot, value) in [
        (&mut into.mdns_service_types, &from.mdns_service_types),
        (&mut into.mdns_txt_pdl, &from.mdns_txt_pdl),
        (&mut into.vendor_tokens, &from.vendor_tokens),
        (&mut into.non_printer_tokens, &from.non_printer_tokens),
    ] {
        for item in value {
            if !slot.contains(item) {
                slot.push(item.clone());
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::discovery::adaptive_probe::AnswerContent;
    use crate::discovery::fingerprint::Band;

    fn facts_json(interfaces: &str, override_prefix: &str, stored: &str) -> String {
        format!(
            r#"{{"interfaces":[{}],"network":{{"kind":"wifi","confirmed":true,"noticeAcknowledged":true}},"settings":{{"timeoutMs":1200,"startHost":1,"endHost":254,"channels":["mdns","ssdp","probe"]}},"sweepOverride":{},"storedPrefix":{}}}"#,
            interfaces, override_prefix, stored
        )
    }

    const EMULATOR: &str = r#"{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}"#;
    const NARROWED: &str = r#"{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"10.4.0.9","prefixLen":16}]}"#;
    const NO_DEFAULT: &str = r#"{"name":"wlan0","isUp":true,"isDefault":false,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}"#;

    #[test]
    fn doc10_4_the_plan_carries_the_range_the_bounds_and_the_channels() {
        let plan: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(EMULATOR, "null", "null"))).unwrap();
        assert_eq!(plan["ok"], json!(true));
        assert_eq!(plan["prefix"], json!("10.0.2"));
        assert_eq!(plan["startHost"], json!(1));
        assert_eq!(plan["endHost"], json!(254));
        assert_eq!(plan["timeoutMs"], json!(1200));
        assert_eq!(plan["channels"], json!(["mdns", "ssdp", "probe"]));
        assert_eq!(plan["source"], json!("derived"));
        assert_eq!(plan["interface"], json!("wlan0"));
        assert_eq!(plan["narrowed"], json!(false));
        assert_eq!(plan["note"], json!("scanned 10.0.2.1-254"));
    }

    #[test]
    fn doc10_4_a_narrowed_sweep_says_what_it_was_narrowed_from() {
        // A /16 interface is swept as the /24 that contains the phone. True and
        // misleading on its own, so the note names the network it came from.
        let plan: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(NARROWED, "null", "null"))).unwrap();
        assert_eq!(plan["ok"], json!(true));
        assert_eq!(plan["prefix"], json!("10.4.0"));
        assert_eq!(plan["narrowed"], json!(true));
        assert_eq!(plan["note"], json!("scanned 10.4.0.1-254 of a 10.4.0.9/16 network"));
    }

    #[test]
    fn doc10_4_no_active_interface_is_an_answer_and_never_a_guessed_range() {
        let written = scan_plan_json(&facts_json(NO_DEFAULT, "null", "null"));
        let plan: serde_json::Value = serde_json::from_str(&written).unwrap();
        assert_eq!(plan["ok"], json!(false));
        assert_eq!(plan["reason"], json!("noActiveInterfaceNamed"));
        assert_eq!(plan["interfacesSeen"], json!(1));
        assert!(!written.contains("192.168.1"), "no fallback to a guessed range");
    }

    #[test]
    fn doc10_4_the_users_override_wins_and_the_stored_prefix_comes_next() {
        let override_plan: serde_json::Value = serde_json::from_str(&scan_plan_json(
            &facts_json(EMULATOR, "\"192.168.9\"", "\"172.16.4\""),
        ))
        .unwrap();
        assert_eq!(override_plan["prefix"], json!("192.168.9"));
        assert_eq!(override_plan["source"], json!("override"));

        let stored_plan: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(EMULATOR, "null", "\"172.16.4\"")))
                .unwrap();
        assert_eq!(stored_plan["prefix"], json!("172.16.4"));
        assert_eq!(stored_plan["source"], json!("stored"));
    }

    #[test]
    fn doc10_4_a_blank_stored_prefix_is_unset_and_derives() {
        let plan: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(EMULATOR, "\"  \"", "\"\""))).unwrap();
        assert_eq!(plan["ok"], json!(true));
        assert_eq!(plan["source"], json!("derived"));
        assert_eq!(plan["prefix"], json!("10.0.2"));
    }

    #[test]
    fn doc10_4_an_interface_without_the_default_flag_fails_to_parse_rather_than_defaulting() {
        // A1's rule at the boundary: `isDefault` is required, so a caller that
        // forgets it gets a parse failure instead of "no active interface".
        let missing = r#"{"name":"wlan0","isUp":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}"#;
        let written = scan_plan_json(&facts_json(missing, "null", "null"));
        let plan: serde_json::Value = serde_json::from_str(&written).unwrap();
        assert_eq!(plan["ok"], json!(false));
        assert_eq!(plan["reason"], json!("unreadableFacts"));
    }

    #[test]
    fn doc10_4_facts_that_are_not_json_are_an_error_not_an_empty_lan() {
        for broken in ["", "{}", "not json", r#"{"interfaces":[]}"#] {
            let written = scan_plan_json(broken);
            let plan: serde_json::Value = serde_json::from_str(&written).unwrap();
            assert_eq!(plan["ok"], json!(false), "input {:?}", broken);
            assert_eq!(plan["reason"], json!("unreadableFacts"));
        }
    }

    #[test]
    fn doc10_4_the_timeout_is_carried_through_and_not_repaired_here() {
        // The 500..5000 repair lives in the settings layer in Kotlin. A second copy
        // here would be two rules with one survivor, so the value passes unchanged
        // and this test says so on purpose.
        let written = facts_json(EMULATOR, "null", "null").replace("\"timeoutMs\":1200", "\"timeoutMs\":350");
        let plan: serde_json::Value = serde_json::from_str(&scan_plan_json(&written)).unwrap();
        assert_eq!(plan["timeoutMs"], json!(350));
    }

    fn report(port: u16, protocol: &str, answer: Option<AnswerContent>, banner: &str) -> ProbeReport {
        let mut report = ProbeReport::empty(port);
        report.protocol = protocol.to_string();
        report.answer = answer;
        report.service_banner = banner.to_string();
        report
    }

    #[test]
    fn doc12_step3_a_report_that_answered_ipp_attributes_reaches_the_candidate_band() {
        // Doc 12 step 3 as amended: the probe's report goes straight to the verdict
        // functions, and the answer content is what the verdict reads.
        let reports = vec![report(
            631,
            "ipp",
            AnswerContent::printer_attributes(Some("OfficeJet Pro 9010".to_string()), None),
            "",
        )];
        let (verdict, stored) = verdict_for_host("192.168.1.20", 1_764_000_000_000, &reports);
        assert_eq!(verdict.band, Band::PrinterCandidate);
        assert_eq!(verdict.confidence, 84);
        assert!(stored.starts_with("{\"formatVersion\":2,"));
        assert!(stored.contains("\"band\":\"PRINTER_CANDIDATE\""));
    }

    #[test]
    fn doc12_step3_a_host_folds_over_its_ports_and_keeps_every_signal() {
        let reports = vec![
            report(515, "lpd", Some(AnswerContent::LpdAck(0)), ""),
            report(9100, "raw-jetdirect-candidate", Some(AnswerContent::Banner), "@PJL INFO ID"),
        ];
        let signals = signals_for_host("192.168.1.21", 1_764_000_000_000, &reports);
        assert!(signals.lpd_acked, "the LPD port's answer counts");
        assert!(signals.raw_greeting_has_pjl, "so does the raw port's greeting");
        assert_eq!(signals.open_ports, vec![515, 9100]);
    }

    #[test]
    fn doc12_step3_a_silent_host_identifies_nothing() {
        let reports = vec![
            report(9100, "raw-jetdirect-candidate", None, ""),
            report(80, "closed", None, ""),
            report(443, "unreachable", None, ""),
        ];
        let signals = signals_for_host("192.168.1.22", 1_764_000_000_000, &reports);
        assert!(!signals.ipp_attributes_answered);
        assert!(!signals.lpd_acked);
        assert!(!signals.raw_greeting_has_pjl);
        assert_eq!(signals.open_ports, vec![9100], "closed and unreachable are not open");
        let (verdict, _) = verdict_for_host("192.168.1.22", 1_764_000_000_000, &reports);
        assert_eq!(verdict.band, Band::UnknownDevice);
        assert_eq!(verdict.confidence, 25);
    }

    #[test]
    fn doc12_step3_the_answer_does_not_cross_the_wire() {
        // The content is Rust's: it is skipped when a report is serialised, so no
        // Kotlin reader can see it and no Kotlin field can re-decide it.
        let report = report(
            631,
            "ipp",
            AnswerContent::printer_attributes(Some("OfficeJet".to_string()), None),
            "",
        );
        let wire = serde_json::to_string(&report).unwrap();
        assert!(!wire.contains("answer"), "wire: {}", wire);
        assert!(!wire.contains("printerAttributes"));
    }


    // -----------------------------------------------------------------------
    // The shape guard. A test that asserts named keys one at a time goes red
    // for a rename of a key it names and stays green for a rename of one it
    // does not, and for any addition. These compare the whole key set.
    // -----------------------------------------------------------------------

    const FACTS_KEYS: &[&str] = &["interfaces", "network", "settings", "storedPrefix", "sweepOverride"];
    const NETWORK_KEYS: &[&str] = &["confirmed", "kind", "noticeAcknowledged"];
    const SETTINGS_KEYS: &[&str] = &["channels", "endHost", "startHost", "timeoutMs"];
    const INTERFACE_KEYS: &[&str] = &["addresses", "isDefault", "isUp", "name"];
    // Sorted, which is why the order below is not the order the struct declares.
    const ADDRESS_KEYS: &[&str] = &["address", "prefixLen"];
    const PLAN_OK_KEYS: &[&str] = &[
        "channels", "endHost", "interface", "narrowed", "networkKind", "note", "ok", "prefix",
        "source", "startHost", "timeoutMs",
    ];
    const PLAN_REFUSED_KEYS: &[&str] = &[
        "addressesSeen", "channels", "interfacesSeen", "networkKind", "note", "ok", "reason",
        "timeoutMs",
    ];

    fn sorted_keys(value: &serde_json::Value) -> Vec<String> {
        let mut keys: Vec<String> = value
            .as_object()
            .expect("an object")
            .keys()
            .cloned()
            .collect();
        keys.sort();
        keys
    }

    fn as_strings(list: &[&str]) -> Vec<String> {
        list.iter().map(|item| item.to_string()).collect()
    }

    #[test]
    fn the_facts_key_set_is_exactly_the_list_the_rust_side_accepts() {
        let facts: serde_json::Value =
            serde_json::from_str(&facts_json(EMULATOR, "null", "null")).unwrap();
        assert_eq!(sorted_keys(&facts), as_strings(FACTS_KEYS));
        assert_eq!(sorted_keys(&facts["network"]), as_strings(NETWORK_KEYS));
        assert_eq!(sorted_keys(&facts["settings"]), as_strings(SETTINGS_KEYS));
        assert_eq!(sorted_keys(&facts["interfaces"][0]), as_strings(INTERFACE_KEYS));
        assert_eq!(
            sorted_keys(&facts["interfaces"][0]["addresses"][0]),
            as_strings(ADDRESS_KEYS)
        );
    }

    #[test]
    fn adding_a_key_to_the_facts_is_rejected() {
        // A reader that tolerates an extra key is a reader that silently accepts a
        // field nobody agreed to, so an addition has to fail like a rename does.
        for extra in ["extra", "sweepover", "interface", "addresses"] {
            let mut facts: serde_json::Value =
                serde_json::from_str(&facts_json(EMULATOR, "null", "null")).unwrap();
            facts[extra] = json!(1);
            let plan: serde_json::Value =
                serde_json::from_str(&scan_plan_json(&facts.to_string())).unwrap();
            assert_eq!(plan["ok"], json!(false), "adding {:?} must fail", extra);
            assert_eq!(plan["reason"], json!("unreadableFacts"), "adding {:?}", extra);
        }
        // The same at each nested level.
        for path in [0usize, 1, 2] {
            let mut facts: serde_json::Value =
                serde_json::from_str(&facts_json(EMULATOR, "null", "null")).unwrap();
            let target = match path {
                0 => &mut facts["network"],
                1 => &mut facts["settings"],
                _ => &mut facts["interfaces"][0],
            };
            target["extra"] = json!(1);
            let plan: serde_json::Value =
                serde_json::from_str(&scan_plan_json(&facts.to_string())).unwrap();
            assert_eq!(plan["reason"], json!("unreadableFacts"), "nested level {}", path);
        }
    }

    #[test]
    fn removing_a_required_facts_key_is_rejected() {
        for key in ["interfaces", "network", "settings"] {
            let mut facts: serde_json::Value =
                serde_json::from_str(&facts_json(EMULATOR, "null", "null")).unwrap();
            facts.as_object_mut().unwrap().remove(key);
            let plan: serde_json::Value =
                serde_json::from_str(&scan_plan_json(&facts.to_string())).unwrap();
            assert_eq!(plan["reason"], json!("unreadableFacts"), "removing {:?}", key);
        }
        for key in ["kind", "confirmed", "noticeAcknowledged"] {
            let mut facts: serde_json::Value =
                serde_json::from_str(&facts_json(EMULATOR, "null", "null")).unwrap();
            facts["network"].as_object_mut().unwrap().remove(key);
            let plan: serde_json::Value =
                serde_json::from_str(&scan_plan_json(&facts.to_string())).unwrap();
            assert_eq!(plan["reason"], json!("unreadableFacts"), "removing network.{}", key);
        }
        for key in ["timeoutMs", "startHost", "endHost", "channels"] {
            let mut facts: serde_json::Value =
                serde_json::from_str(&facts_json(EMULATOR, "null", "null")).unwrap();
            facts["settings"].as_object_mut().unwrap().remove(key);
            let plan: serde_json::Value =
                serde_json::from_str(&scan_plan_json(&facts.to_string())).unwrap();
            assert_eq!(plan["reason"], json!("unreadableFacts"), "removing settings.{}", key);
        }
    }

    #[test]
    fn the_plan_key_set_on_the_ok_path_is_exactly_this_list() {
        let plan: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(EMULATOR, "null", "null"))).unwrap();
        assert_eq!(sorted_keys(&plan), as_strings(PLAN_OK_KEYS));
    }

    #[test]
    fn the_plan_key_set_on_the_refusal_path_is_exactly_this_list() {
        let plan: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(NO_DEFAULT, "null", "null"))).unwrap();
        assert_eq!(sorted_keys(&plan), as_strings(PLAN_REFUSED_KEYS));
    }

    #[test]
    fn a_refusal_and_a_plan_do_not_share_a_shape() {
        // The rule the refusal exists for - a facts mistake and a network with no
        // printers must not look the same - pinned by the key sets rather than by a
        // reason string someone can reword.
        let ok: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(EMULATOR, "null", "null"))).unwrap();
        let refused: serde_json::Value =
            serde_json::from_str(&scan_plan_json(&facts_json(NO_DEFAULT, "null", "null"))).unwrap();
        let ok_keys = sorted_keys(&ok);
        let refused_keys = sorted_keys(&refused);
        assert_ne!(ok_keys, refused_keys);
        assert!(ok_keys.contains(&"prefix".to_string()));
        assert!(!ok_keys.contains(&"reason".to_string()));
        assert!(refused_keys.contains(&"reason".to_string()));
        assert!(!refused_keys.contains(&"prefix".to_string()));
        // And the failure of the call itself is a third shape again.
        let unreadable: serde_json::Value = serde_json::from_str(&scan_plan_json("not json")).unwrap();
        assert_eq!(sorted_keys(&unreadable), as_strings(&["detail", "ok", "reason"]));
    }

}
