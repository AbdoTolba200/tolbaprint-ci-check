//! Which ports a sweep tries, which protocol an open port merely suggests, which open ports are
//! worth the read-only probe, and which port a job goes to.
//!
//! Verbatim port of four decisions that lived in `PrinterNetworkTools`: `candidatePrinterPorts`,
//! `portPriorProtocol`, `protocolProbeCandidates` and the endpoint-port `when`. Same lists, same
//! order, same cap, so a sweep asks exactly what it asked before.
//!
//! The line these keep is the one the Kotlin comments keep: an open port is a prior, never proof.
//! `port_prior` answers what the read-only probe should ask *first*; it is never published as
//! support for a protocol, and a port that accepted a connection has proved nothing about what it
//! speaks. 80 and 443 are web ports: the web stage reads them, and no print-protocol probe is
//! guessed onto them.

use serde::{Deserialize, Serialize};

/// The ports a sweep scans, in the order it scans them.
pub const ADAPTIVE_PRINTER_PORTS: [i32; 11] = [631, 9100, 9101, 9102, 9103, 515, 80, 443, 8631, 10631, 18631];
/// The IPP family, including the additional ports some devices answer IPP on.
pub const ADAPTIVE_IPP_PORTS: [i32; 4] = [631, 8631, 10631, 18631];
/// The RAW 9100 family.
pub const ADAPTIVE_RAW_PORTS: [i32; 4] = [9100, 9101, 9102, 9103];
/// The standard print ports the protocol probe knows, from `DiscoveryFingerprint`.
pub const PROTOCOL_PROBE_PORTS: [i32; 13] = [
    631, 9100, 9101, 9102, 9103, 9104, 9105, 9106, 9107, 515, 1515, 2515, 20515,
];
/// At most this many ports per host get the read-only protocol probe.
pub const MAX_PROTOCOL_PROBE_PORTS: usize = 4;
/// Read by the web stage, never guessed as a print protocol.
pub const WEB_PORTS: [i32; 2] = [80, 443];

fn dedupe_preserving_order(ports: &[i32]) -> Vec<i32> {
    let mut out: Vec<i32> = Vec::with_capacity(ports.len());
    for port in ports {
        if !out.contains(port) {
            out.push(*port);
        }
    }
    out
}

/// The ports a sweep tries: the standard list, plus the port a service announced or the user
/// configured when there is one.
pub fn candidate_ports(hinted_port: i32) -> Vec<i32> {
    let mut ports = ADAPTIVE_PRINTER_PORTS.to_vec();
    if hinted_port > 0 {
        ports.push(hinted_port);
    }
    dedupe_preserving_order(&ports)
}

/// What a set of listening ports *suggests*. A prior for the probe's order, never support.
///
/// A protocol the caller already knows wins outright: there is nothing to infer.
pub fn port_prior(open_ports: &[i32], hinted_protocol: &str) -> String {
    if hinted_protocol != "UNKNOWN" {
        return hinted_protocol.to_string();
    }
    let answer = if open_ports.iter().any(|port| ADAPTIVE_IPP_PORTS.contains(port)) {
        "IPP"
    } else if open_ports.iter().any(|port| ADAPTIVE_RAW_PORTS.contains(port)) {
        "RAW"
    } else if open_ports.iter().any(|port| *port == 515) {
        "LPD"
    } else {
        "UNKNOWN"
    };
    answer.to_string()
}

/// Which open ports are worth the read-only protocol probe: the announced or configured port first,
/// then the standard print ports, then the additional IPP ports, capped at
/// [`MAX_PROTOCOL_PROBE_PORTS`].
///
/// A listener on a configured port used to be found but never probed, so it could never be anything
/// more than "port only". 80 and 443 are left to the web stage, and the probe itself withholds IPP
/// until HTTP is proven, so adding a port here never sends IPP to a RAW or LPD listener.
pub fn probe_candidates(open_ports: &[i32], hinted_port: i32) -> Vec<i32> {
    let configured: Vec<i32> = open_ports
        .iter()
        .copied()
        .filter(|port| hinted_port > 0 && *port == hinted_port && !WEB_PORTS.contains(port))
        .collect();
    let standard: Vec<i32> = open_ports
        .iter()
        .copied()
        .filter(|port| PROTOCOL_PROBE_PORTS.contains(port) && !configured.contains(port))
        .collect();
    let additional_ipp: Vec<i32> = open_ports
        .iter()
        .copied()
        .filter(|port| {
            ADAPTIVE_IPP_PORTS.contains(port)
                && !configured.contains(port)
                && !standard.contains(port)
        })
        .collect();
    let mut all = configured;
    all.extend(standard);
    all.extend(additional_ipp);
    let mut picked = dedupe_preserving_order(&all);
    picked.truncate(MAX_PROTOCOL_PROBE_PORTS);
    picked
}

/// The port a job goes to for a confirmed protocol, or 0 when there is no port to name.
pub fn endpoint_port(protocol_guess: &str) -> i32 {
    match protocol_guess {
        "RAW" => 9100,
        "LPD" => 515,
        "IPP" | "IPPS" => 631,
        _ => 0,
    }
}

/// Everything one device's port question needs, in one answer, so a caller does not have to make
/// four round trips to the engine to decide where to look.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct PortPlanRequest {
    pub hinted_port: i32,
    pub open_ports: Vec<i32>,
    pub hinted_protocol: String,
    pub protocol_guess: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PortPlan {
    pub candidate_ports: Vec<i32>,
    pub prior: String,
    pub probe_candidates: Vec<i32>,
    pub endpoint_port: i32,
}

/// The whole port plan for one device. The hinted protocol is `UNKNOWN` when the caller knows none,
/// which is the only value that lets the ports speak.
pub fn plan(request: &PortPlanRequest) -> PortPlan {
    let hinted_protocol = if request.hinted_protocol.trim().is_empty() {
        "UNKNOWN"
    } else {
        request.hinted_protocol.as_str()
    };
    PortPlan {
        candidate_ports: candidate_ports(request.hinted_port),
        prior: port_prior(&request.open_ports, hinted_protocol),
        probe_candidates: probe_candidates(&request.open_ports, request.hinted_port),
        endpoint_port: endpoint_port(request.protocol_guess.trim()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // ---- the sweep's own list ----------------------------------------------------------------

    #[test]
    fn every_port_the_sentence_names_is_scanned() {
        let ports = candidate_ports(0);
        for port in [631, 443, 9100, 515, 80, 8631, 10631] {
            assert!(ports.contains(&port), "port {port} in {ports:?}");
        }
    }

    #[test]
    fn a_configured_port_is_scanned_only_when_it_was_given() {
        assert!(!candidate_ports(0).contains(&2525));
        assert!(!candidate_ports(0).contains(&1234));
        assert!(candidate_ports(2525).contains(&2525));
        assert!(candidate_ports(1234).contains(&1234));
        let hinted = candidate_ports(2525);
        assert_eq!(hinted.len(), dedupe_preserving_order(&hinted).len());
    }

    // ---- the prior ---------------------------------------------------------------------------

    #[test]
    fn an_open_port_only_gives_a_prior_never_a_proven_protocol() {
        assert_eq!("RAW", port_prior(&[9100], "UNKNOWN"));
        assert_eq!("LPD", port_prior(&[515], "UNKNOWN"));
        assert_eq!("IPP", port_prior(&[8631], "UNKNOWN"));
        assert_eq!("IPP", port_prior(&[10631], "UNKNOWN"));
        // Web ports and silence suggest no print protocol at all.
        assert_eq!("UNKNOWN", port_prior(&[80, 443], "UNKNOWN"));
        assert_eq!("UNKNOWN", port_prior(&[], "UNKNOWN"));
    }

    #[test]
    fn a_known_protocol_wins_over_the_ports() {
        assert_eq!("IPPS", port_prior(&[9100], "IPPS"));
        assert_eq!("LPD", port_prior(&[], "LPD"));
    }

    #[test]
    fn the_ipp_family_is_checked_before_raw_which_is_checked_before_lpd() {
        // A device with both 631 and 9100 open is asked for IPP first: the order the Kotlin when had.
        assert_eq!("IPP", port_prior(&[9100, 631], "UNKNOWN"));
        assert_eq!("RAW", port_prior(&[515, 9100], "UNKNOWN"));
    }

    // ---- the probe's candidates --------------------------------------------------------------

    #[test]
    fn additional_ipp_ports_and_a_configured_port_reach_the_protocol_probe() {
        let c1 = probe_candidates(&[8631, 10631], 0);
        assert!(c1.contains(&8631) && c1.contains(&10631), "{c1:?}");
        assert_eq!(vec![2525], probe_candidates(&[2525], 2525));
        assert_eq!(vec![1234], probe_candidates(&[1234], 1234));
        // An open port nobody announced and nobody configured is not probed.
        assert!(probe_candidates(&[2525], 0).is_empty());
        // 80 and 443 are read by the web stage, never guessed as a print protocol.
        assert!(probe_candidates(&[80, 443], 0).is_empty());
        assert!(probe_candidates(&[80, 443], 443).is_empty());
        // The standard ports keep going to the probe, and a configured port goes first.
        let mut standard = probe_candidates(&[515, 631, 9100], 0);
        standard.sort_unstable();
        assert_eq!(vec![515, 631, 9100], standard);
        assert_eq!(2525, probe_candidates(&[631, 2525, 9100], 2525)[0]);
    }

    #[test]
    fn the_probe_never_runs_on_more_than_the_budgeted_ports() {
        let many = [631, 9100, 9101, 9102, 9103, 515, 8631, 10631];
        let picked = probe_candidates(&many, 0);
        assert_eq!(MAX_PROTOCOL_PROBE_PORTS, picked.len());
        assert_eq!(picked.len(), dedupe_preserving_order(&picked).len());
    }

    #[test]
    fn a_configured_port_comes_first_even_when_non_standard() {
        assert_eq!(vec![2525, 631], probe_candidates(&[631, 2525], 2525));
        assert_eq!(vec![1234], probe_candidates(&[1234], 1234));
    }

    #[test]
    fn an_unknown_open_port_with_no_hint_is_not_probed() {
        assert!(probe_candidates(&[2525, 1234, 7777], 0).is_empty());
    }

    #[test]
    fn no_more_than_four_ports_per_host_and_no_duplicates() {
        let picked = probe_candidates(&[631, 9100, 9101, 9102, 9103, 515, 8631, 631], 9100);
        assert_eq!(MAX_PROTOCOL_PROBE_PORTS, picked.len());
        assert_eq!(picked, dedupe_preserving_order(&picked));
        assert_eq!(9100, picked[0]);
    }

    // ---- the endpoint port -------------------------------------------------------------------

    #[test]
    fn the_endpoint_port_is_the_protocols_own_port() {
        assert_eq!(9100, endpoint_port("RAW"));
        assert_eq!(515, endpoint_port("LPD"));
        assert_eq!(631, endpoint_port("IPP"));
        assert_eq!(631, endpoint_port("IPPS"));
        // No confirmed protocol is no port, never a default that would send a job somewhere.
        assert_eq!(0, endpoint_port("UNKNOWN"));
        assert_eq!(0, endpoint_port(""));
    }

    // ---- one answer for the whole question ---------------------------------------------------

    #[test]
    fn the_plan_answers_all_four_in_one_value() {
        let request = PortPlanRequest {
            hinted_port: 2525,
            open_ports: vec![631, 9100, 2525],
            hinted_protocol: String::new(),
            protocol_guess: "RAW".to_string(),
        };
        let plan = plan(&request);
        assert_eq!(candidate_ports(2525), plan.candidate_ports);
        // An empty hinted protocol is the caller knowing none, not a protocol named "".
        assert_eq!("IPP", plan.prior);
        assert_eq!(vec![2525, 631, 9100], plan.probe_candidates);
        assert_eq!(9100, plan.endpoint_port);
    }

    #[test]
    fn the_request_reads_the_camel_case_fields_the_bridge_sends() {
        let json = r#"{"hintedPort":2525,"openPorts":[631,9100],"hintedProtocol":"RAW",
            "protocolGuess":"IPP"}"#;
        let request: PortPlanRequest = serde_json::from_str(json).expect("the bridge payload parses");
        assert_eq!(2525, request.hinted_port);
        assert_eq!(vec![631, 9100], request.open_ports);
        let answer = plan(&request);
        assert_eq!("RAW", answer.prior);
        assert_eq!(631, answer.endpoint_port);
        // A body with nothing in it is a device nothing is known about, and answers like one.
        let empty: PortPlanRequest = serde_json::from_str("{}").expect("an empty request parses");
        let empty_plan = plan(&empty);
        assert_eq!(ADAPTIVE_PRINTER_PORTS.to_vec(), empty_plan.candidate_ports);
        assert_eq!("UNKNOWN", empty_plan.prior);
        assert!(empty_plan.probe_candidates.is_empty());
        assert_eq!(0, empty_plan.endpoint_port);
    }
}
