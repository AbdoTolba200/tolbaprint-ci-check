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
//! `SweepRange::interface_prefix_is_not_a_24` exists because a sweep of the /24
//! inside a /16 is not the /16, and a partial sweep that reads as a full one is the
//! same defect as sweeping 192.168.1 on a network that is not 192.168.1. The caller
//! shows this sentence instead of composing its own.

use serde::Deserialize;
use serde_json::json;

use super::subnet_choice::{choose_sweep_range, NetworkInterface, SubnetChoice};

/// Everything Kotlin sends, and nothing else. Facts only: each field is something
/// the platform reported or the user set, never a conclusion drawn from them.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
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
#[serde(rename_all = "camelCase")]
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
#[serde(rename_all = "camelCase")]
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
            "narrowed": range.interface_prefix_is_not_a_24(),
            "note": sweep_note(&range),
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
    match (&range.interface, range.interface_prefix_is_not_a_24()) {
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
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
}
