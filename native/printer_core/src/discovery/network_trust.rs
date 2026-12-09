//! Spec 42.3: منع الاتصال تلقائيًا على شبكة عامة أو غير موثوقة دون تأكيد المستخدم.
//!
//! No automatic connection on a public or untrusted network without the user's confirmation.
//!
//! This is the port of `app/src/main/java/com/mtolba/printerhubpro/network/NetworkTrustGate.kt` (and the
//! address predicate it used, `PrivateNetworkGuard`). The Kotlin side now only gathers the Android facts
//! (`ConnectivityManager`: is there an IPv4 LAN, what is the local address, the prefix length, the gateway)
//! and the network ids the user has confirmed. Every decision below is made here.
//!
//! Pure: no network access, no DNS, no Android. The one rule that matters is that unknown input is never
//! trusted: a network whose identity cannot be read is `ASK_USER`, and an address that is not a private LAN
//! is `BLOCK_PUBLIC`.

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

/// The three answers the gate can give, with the wire names the bridge has always reported.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum NetworkTrustDecision {
    /// A private network the user already confirmed: printing, discovery and probing may start.
    Allow,
    /// Private but not confirmed, or its identity could not be read: ask the user first.
    AskUser,
    /// Not a private LAN at all: refuse, whatever the user confirmed before.
    BlockPublic,
}

impl NetworkTrustDecision {
    /// "ALLOW" | "ASK_USER" | "BLOCK_PUBLIC", the strings the Kotlin bridge and the Flutter model use.
    pub fn as_str(self) -> &'static str {
        match self {
            NetworkTrustDecision::Allow => "ALLOW",
            NetworkTrustDecision::AskUser => "ASK_USER",
            NetworkTrustDecision::BlockPublic => "BLOCK_PUBLIC",
        }
    }

    /// The label `start_discovery_json` takes for the sweep gate (`NetworkKind::from_label`). Kept here so
    /// the mapping from a decision to a sweep kind exists once, in the engine, not in the caller.
    pub fn sweep_network_kind(self) -> &'static str {
        match self {
            NetworkTrustDecision::Allow => "private",
            NetworkTrustDecision::BlockPublic => "public",
            NetworkTrustDecision::AskUser => "untrusted",
        }
    }

    /// True only for `Allow`: a confirmed private network is the only one that skips the question.
    pub fn may_connect_automatically(self) -> bool {
        matches!(self, NetworkTrustDecision::Allow)
    }
}

/// One evaluation of the phone's current network, in the shape the bridge reports.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NetworkTrustEvaluation {
    /// False when there is no IPv4 LAN at all (cellular only, no network): nothing to gate.
    pub evaluated: bool,
    pub decision: NetworkTrustDecision,
    /// The stable id of this network; empty when it cannot be derived.
    pub network_id: String,
    /// True when the gateway and prefix length were readable. False means the id is a fallback the user
    /// can still confirm, not a trustworthy name for this network.
    pub readable: bool,
}

/// Decides whether a host is on a private / local network.
///
///  - IPv4: 10/8, 172.16/12, 192.168/16, 169.254/16 (link-local)
///  - IPv6: fc00::/7 (unique local), fe80::/10 (link-local)
///  - Names: *.local (mDNS), *.lan, *.home.arpa and single-label names ("hp-printer")
///
/// 16a14: loopback is NOT a printer. 127/8, ::1 and "localhost" are refused, so a scan cannot be aimed at
/// the device itself. Link-local stays accepted: a printer on a USB-C Ethernet adapter really does get
/// 169.254.x.x, and refusing that would refuse a real printer.
pub fn is_private_lan_host(raw_host: &str) -> bool {
    let host = raw_host
        .trim()
        .trim_matches(|c| c == '[' || c == ']')
        .trim_end_matches('.')
        .to_lowercase();
    if host.is_empty() {
        return false;
    }
    if let Some(v4) = parse_ipv4(&host) {
        return is_private_ipv4(v4);
    }
    if host.contains(':') {
        return is_private_ipv6(&host);
    }
    if host == "localhost" {
        return false;
    }
    if host.ends_with(".local") || host.ends_with(".lan") || host.ends_with(".home.arpa") {
        return true;
    }
    !host.contains('.')
}

fn parse_ipv4(host: &str) -> Option<[u8; 4]> {
    let parts: Vec<&str> = host.split('.').collect();
    if parts.len() != 4 {
        return None;
    }
    let mut out = [0u8; 4];
    for (i, part) in parts.iter().enumerate() {
        if part.is_empty() || part.len() > 3 || !part.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        let value: u32 = part.parse().ok()?;
        if value > 255 {
            return None;
        }
        out[i] = value as u8;
    }
    Some(out)
}

fn is_private_ipv4(o: [u8; 4]) -> bool {
    match (o[0], o[1]) {
        (10, _) => true,
        (172, b) if (16..=31).contains(&b) => true,
        (192, 168) => true,
        (169, 254) => true,
        // 16a14: 127/8 is deliberately absent. Loopback is this device, never a printer.
        _ => false,
    }
}

fn is_private_ipv6(host: &str) -> bool {
    let h = host.split('%').next().unwrap_or("");
    // 16a14: ::1 is loopback, the same rule as 127/8.
    if h == "::1" {
        return false;
    }
    let first = h.split(':').next().unwrap_or("");
    if first.is_empty() {
        return false;
    }
    let word = match u16::from_str_radix(first, 16) {
        Ok(w) => w,
        Err(_) => return false,
    };
    (word & 0xFE00) == 0xFC00 || (word & 0xFFC0) == 0xFE80
}

/// Stable id of the network the phone is on: SHA-256 of "gateway|prefixLength|networkAddress", first 16
/// hex characters. Blank when the address, the gateway or the prefix length cannot be read. Not an SSID
/// (that needs a location permission).
///
/// The exact input string and truncation are part of the format: ids already stored in
/// `TrustedNetworks` were produced this way, and a different spelling here would silently stop matching
/// them, which would look to the user like the app forgetting a network they confirmed.
pub fn network_id(local_address: &str, prefix_length: i32, gateway: &str) -> String {
    let gateway = gateway.trim();
    if gateway.is_empty() || !(1..=32).contains(&prefix_length) {
        return String::new();
    }
    let octets = match parse_ipv4(local_address.trim()) {
        Some(o) => o,
        None => return String::new(),
    };
    let ip = u32::from_be_bytes(octets);
    let mask = if prefix_length >= 32 {
        u32::MAX
    } else {
        u32::MAX << (32 - prefix_length)
    };
    let network = ip & mask;
    let text = format!("{}|{}|{}", gateway, prefix_length, network);
    let digest = Sha256::digest(text.as_bytes());
    digest.iter().take(8).map(|b| format!("{:02x}", b)).collect()
}

/// Spec 42.3, the plain question: may the app act on this address without asking?
pub fn decide(local_address: &str, network_id: &str, confirmed_ids: &[String]) -> NetworkTrustDecision {
    if local_address.trim().is_empty() || !is_private_lan_host(local_address) {
        return NetworkTrustDecision::BlockPublic;
    }
    if network_id.trim().is_empty() {
        return NetworkTrustDecision::AskUser;
    }
    if confirmed_ids.iter().any(|id| id == network_id) {
        NetworkTrustDecision::Allow
    } else {
        NetworkTrustDecision::AskUser
    }
}

/// Fail-closed evaluation from raw facts.
///
/// No IPv4 LAN at all (cellular only, no network) = nothing to scan, not evaluated, allowed.
/// A non-private address = BLOCK_PUBLIC. A private address whose gateway or prefix cannot be read is
/// unknown, so untrusted: ASK_USER with a fallback id (assumed /24, placeholder gateway) the user can
/// confirm. Otherwise the normal [`decide`].
pub fn evaluate(
    has_ipv4_lan: bool,
    local_address: &str,
    prefix_length: i32,
    gateway: &str,
    confirmed_ids: &[String],
) -> NetworkTrustEvaluation {
    if !has_ipv4_lan {
        return NetworkTrustEvaluation {
            evaluated: false,
            decision: NetworkTrustDecision::Allow,
            network_id: String::new(),
            readable: true,
        };
    }
    if !is_private_lan_host(local_address) {
        return NetworkTrustEvaluation {
            evaluated: true,
            decision: NetworkTrustDecision::BlockPublic,
            network_id: String::new(),
            readable: true,
        };
    }
    let readable = !gateway.trim().is_empty() && (1..=32).contains(&prefix_length);
    let effective_prefix = if (1..=32).contains(&prefix_length) { prefix_length } else { 24 };
    let effective_gateway = if gateway.trim().is_empty() { "0.0.0.0" } else { gateway };
    let id = network_id(local_address, effective_prefix, effective_gateway);
    let decision = decide(local_address, &id, confirmed_ids);
    NetworkTrustEvaluation {
        evaluated: true,
        decision,
        network_id: id,
        readable,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(v: &[&str]) -> Vec<String> {
        v.iter().map(|s| s.to_string()).collect()
    }

    // ---- 42.3: منع الاتصال تلقائيًا على شبكة عامة أو غير موثوقة دون تأكيد المستخدم.

    #[test]
    fn row42_3_a_public_address_is_blocked_whatever_the_id() {
        assert_eq!(
            decide("8.8.8.8", "home", &ids(&["home"])),
            NetworkTrustDecision::BlockPublic
        );
        assert_eq!(
            decide("", "home", &ids(&["home"])),
            NetworkTrustDecision::BlockPublic
        );
    }

    #[test]
    fn row42_3_an_unconfirmed_private_network_asks_the_user() {
        assert_eq!(
            decide("192.168.1.5", "cafe-wifi", &ids(&["home"])),
            NetworkTrustDecision::AskUser
        );
        assert_eq!(decide("192.168.1.5", "", &ids(&["home"])), NetworkTrustDecision::AskUser);
        assert!(!decide("192.168.1.5", "cafe-wifi", &[]).may_connect_automatically());
    }

    #[test]
    fn row42_3_only_a_confirmed_private_network_connects_automatically() {
        assert_eq!(
            decide("10.0.0.7", "home", &ids(&["home"])),
            NetworkTrustDecision::Allow
        );
        assert!(decide("10.0.0.7", "home", &ids(&["home"])).may_connect_automatically());
        assert!(!decide("10.0.0.7", "other", &ids(&["home"])).may_connect_automatically());
    }

    #[test]
    fn row42_3_a_decision_maps_to_the_sweep_kind_the_gate_expects() {
        assert_eq!(NetworkTrustDecision::Allow.sweep_network_kind(), "private");
        assert_eq!(NetworkTrustDecision::AskUser.sweep_network_kind(), "untrusted");
        assert_eq!(NetworkTrustDecision::BlockPublic.sweep_network_kind(), "public");
        // Every label the trust gate produces must be one the sweep gate accepts, or a scan would be
        // refused with UNKNOWN_NETWORK_KIND after the user already said yes.
        for d in [
            NetworkTrustDecision::Allow,
            NetworkTrustDecision::AskUser,
            NetworkTrustDecision::BlockPublic,
        ] {
            assert!(super::super::scan_policy::NetworkKind::from_label(d.sweep_network_kind()).is_some());
        }
    }

    #[test]
    fn row42_3_the_decision_names_are_the_wire_names_the_ui_already_reads() {
        assert_eq!(NetworkTrustDecision::Allow.as_str(), "ALLOW");
        assert_eq!(NetworkTrustDecision::AskUser.as_str(), "ASK_USER");
        assert_eq!(NetworkTrustDecision::BlockPublic.as_str(), "BLOCK_PUBLIC");
    }

    // ---- The network id: stable, separates networks, and byte-compatible with the ids already stored.

    #[test]
    fn the_network_id_is_stable_and_separates_networks() {
        let a = network_id("192.168.1.20", 24, "192.168.1.1");
        assert_eq!(a.len(), 16, "the id is the first 16 hex characters of the digest");
        assert_eq!(a, network_id("192.168.1.77", 24, "192.168.1.1"));
        assert_ne!(a, network_id("192.168.2.20", 24, "192.168.2.1"));
        assert_ne!(a, network_id("192.168.1.20", 24, "192.168.1.254"));
    }

    #[test]
    fn the_network_id_matches_the_id_the_kotlin_gate_stored() {
        // Pinned against the Kotlin implementation's output for the same input:
        // sha256("192.168.1.1|24|3232235776") first 16 hex characters. If this changes, every network
        // the user already confirmed stops matching and the app asks again as if it had never been told.
        assert_eq!(network_id("192.168.1.20", 24, "192.168.1.1"), "7cb8eaf7c7fee076");
        assert_eq!(network_id("10.1.2.3", 24, "10.1.2.1"), "9e54c70599f4eda4");
    }

    #[test]
    fn an_unreadable_network_has_no_id() {
        assert_eq!(network_id("abc", 24, "192.168.1.1"), "");
        assert_eq!(network_id("192.168.1.20", 0, "192.168.1.1"), "");
        assert_eq!(network_id("192.168.1.20", 24, ""), "");
        assert_eq!(network_id("300.1.1.1", 24, "1.1.1.1"), "");
    }

    // ---- evaluate(): the raw-facts entry point.

    fn eval(has: bool, ip: &str, prefix: i32, gw: &str, confirmed: &[&str]) -> NetworkTrustEvaluation {
        evaluate(has, ip, prefix, gw, &ids(confirmed))
    }

    #[test]
    fn no_ipv4_lan_at_all_is_not_evaluated_and_fails_open() {
        let e = eval(false, "", 0, "", &[]);
        assert!(!e.evaluated);
        assert_eq!(e.decision, NetworkTrustDecision::Allow);
        assert!(e.readable);
    }

    #[test]
    fn a_private_address_with_an_unreadable_gateway_fails_closed_but_can_be_confirmed() {
        let first = eval(true, "192.168.1.20", 24, "", &[]);
        assert!(first.evaluated);
        assert!(!first.readable);
        assert_eq!(first.decision, NetworkTrustDecision::AskUser);
        assert!(!first.network_id.is_empty());
        // The placeholder gateway is part of the id, so confirming it works for this network as read.
        assert_eq!(first.network_id, network_id("192.168.1.20", 24, "0.0.0.0"));
        let confirmed = eval(true, "192.168.1.20", 24, "", &[first.network_id.as_str()]);
        assert_eq!(confirmed.decision, NetworkTrustDecision::Allow);
    }

    #[test]
    fn an_unreadable_prefix_falls_back_to_a_slash24_id() {
        let e = eval(true, "10.1.2.3", 0, "10.1.2.1", &[]);
        assert!(!e.readable);
        assert_eq!(e.decision, NetworkTrustDecision::AskUser);
        assert_eq!(e.network_id, network_id("10.1.2.3", 24, "10.1.2.1"));
    }

    #[test]
    fn a_public_address_is_blocked_and_a_readable_unconfirmed_lan_asks() {
        assert_eq!(
            eval(true, "8.8.4.4", 24, "8.8.4.1", &[]).decision,
            NetworkTrustDecision::BlockPublic
        );
        let e = eval(true, "192.168.1.20", 24, "192.168.1.1", &[]);
        assert!(e.readable);
        assert_eq!(e.decision, NetworkTrustDecision::AskUser);
    }

    // ---- The address predicate, ported from PrivateNetworkGuardTest.

    #[test]
    fn loopback_is_not_a_printer() {
        for host in [
            "127.0.0.1",
            "127.5.5.5",
            "127.255.255.254",
            "::1",
            "[::1]",
            "localhost",
            "  LocalHost  ",
        ] {
            assert!(!is_private_lan_host(host), "{host} must not count as a private LAN host");
        }
    }

    #[test]
    fn link_local_stays_accepted_because_a_usb_printer_gets_one() {
        for host in ["169.254.10.20", "169.254.0.1", "fe80::1"] {
            assert!(is_private_lan_host(host), "{host} must stay accepted");
        }
    }

    #[test]
    fn private_ipv4_ranges_are_allowed() {
        for host in ["10.0.0.5", "172.16.0.1", "172.31.255.254", "192.168.1.20", "169.254.10.10"] {
            assert!(is_private_lan_host(host), "{host} must be allowed");
        }
    }

    #[test]
    fn public_ipv4_is_rejected() {
        for host in ["8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.1.1", "11.0.0.1", "1.2.3"] {
            assert!(!is_private_lan_host(host), "{host} must be rejected");
        }
    }

    #[test]
    fn local_names_are_allowed_and_internet_names_rejected() {
        assert!(is_private_lan_host("hp-printer.local"));
        assert!(is_private_lan_host("hp-printer"));
        assert!(is_private_lan_host("printer.lan"));
        assert!(!is_private_lan_host("example.com"));
        assert!(!is_private_lan_host(""));
    }

    #[test]
    fn ipv6_unique_local_and_link_local_are_allowed() {
        assert!(is_private_lan_host("fe80::1%wlan0"));
        assert!(is_private_lan_host("fd12:3456::1"));
        assert!(!is_private_lan_host("2001:4860:4860::8888"));
    }

    /// The parity corpus: the same rows Kotlin's PrivateNetworkGuard is held to, so the two copies
    /// cannot drift while the Kotlin one is still in the tree, and so deleting it is a proven change
    /// rather than a hopeful one.
    const PARITY_CORPUS: &str =
        include_str!("../../../../tools/fixtures/private_lan_hosts.json");

    #[test]
    fn every_row_of_the_parity_corpus_answers_the_same_way() {
        let parsed: serde_json::Value = serde_json::from_str(PARITY_CORPUS).expect("corpus is json");
        let rows = parsed["rows"].as_array().expect("rows array");
        assert!(rows.len() >= 40, "the corpus must stay broad: {}", rows.len());
        let mut mismatches: Vec<String> = Vec::new();
        for row in rows {
            let host = row["host"].as_str().expect("host");
            let expected = row["private"].as_bool().expect("private");
            let actual = is_private_lan_host(host);
            if actual != expected {
                mismatches.push(format!(
                    "{host:?} expected {expected} got {actual} ({})",
                    row["why"].as_str().unwrap_or("")
                ));
            }
        }
        assert!(mismatches.is_empty(), "corpus mismatches: {mismatches:#?}");
    }

    #[test]
    fn the_corpus_covers_the_cases_that_have_bitten() {
        let parsed: serde_json::Value = serde_json::from_str(PARITY_CORPUS).expect("corpus is json");
        let rows = parsed["rows"].as_array().expect("rows array");
        let hosts: Vec<&str> = rows.iter().filter_map(|row| row["host"].as_str()).collect();
        for required in [
            "127.0.0.1", "::1", "localhost", "256.1.1.1", "10.0.0.١", "[fe80::1]", "10.0.0.1.",
            "169.254.10.20", "hp-printer", "printer.home.arpa",
        ] {
            assert!(
                hosts.contains(&required),
                "the corpus lost its {required} row"
            );
        }
    }
}
