// Port probing module
// Responsible for staged, adaptive scanning with non-standard print-port awareness.

use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PortProbeResult {
    pub host: String,
    pub port: u16,
    pub open: bool,
    /// What the connect said, in the five names `net::ConnectState` owns: "open", "refused",
    /// "timedOut", "unreachable" or "couldNotSend". `open` stays exactly what it was, so a reader
    /// that only asks "is it open" is unaffected; this is the field that lets a person be told
    /// "this address answered and nothing is listening" instead of "nothing is there".
    pub state: String,
    pub response_time_ms: u64,
    pub service_hint: Option<String>,
}

#[derive(Debug, Clone)]
pub enum PortScanProfile {
    Fast,     // Stage-1 only (critical printer clues)
    Balanced, // Stage-1 + adaptive candidates
    Deep,     // Balanced + broader exploratory candidates
}

#[derive(Debug, Clone)]
struct ScanPlan {
    primary_ports: Vec<u16>,
    adaptive_ports: Vec<u16>,
    exploratory_ports: Vec<u16>,
}

pub struct PortProber {
    host: String,
    timeout_ms: u32,
    profile: PortScanProfile,
    /// Where this prober's connections leave from, chosen once for the whole request. `None` means
    /// the caller had no interface fact and the route table decides, exactly as before.
    local_address: Option<std::net::IpAddr>,
    /// Every port this prober asked, open or not, with the state its connect reached. `scan()`
    /// still returns only the open ones, because that is what its readers were written for; this is
    /// the list a reply needs in order to say why a port is not in that first list.
    asked: std::cell::RefCell<Vec<PortProbeResult>>,
}

impl PortProber {
    pub fn new(host: String, timeout_ms: u32, profile: PortScanProfile) -> Self {
        Self {
            host,
            timeout_ms,
            profile,
            local_address: None,
            asked: std::cell::RefCell::new(Vec::new()),
        }
    }

    /// Every port asked, in the order asked, each with its state. Read after `scan()`.
    pub fn asked(&self) -> Vec<PortProbeResult> {
        self.asked.borrow().clone()
    }

    /// The same prober, leaving by `local_address` when one was chosen for the request.
    pub fn leaving_by(mut self, local_address: Option<std::net::IpAddr>) -> Self {
        self.local_address = local_address;
        self
    }

    pub fn scan(&self) -> Vec<PortProbeResult> {
        let plan = self.get_scan_plan();
        let mut results = Vec::new();
        let mut seen_ports = HashSet::new();

        self.probe_stage(&plan.primary_ports, &mut seen_ports, &mut results);
        if matches!(self.profile, PortScanProfile::Fast) {
            results.sort_by_key(|p| p.port);
            return results;
        }

        let has_printer_clue_from_stage1 = results
            .iter()
            .any(|item| self.has_printer_service_hint(item));
        if has_printer_clue_from_stage1 {
            self.probe_stage(&plan.adaptive_ports, &mut seen_ports, &mut results);
            self.probe_stage(&plan.exploratory_ports, &mut seen_ports, &mut results);
        } else {
            // Conservative expansion: keep the scan smart and bounded when no strong clue exists yet.
            let opportunistic: Vec<u16> = plan
                .adaptive_ports
                .iter()
                .copied()
                .take(8)
                .chain(plan.exploratory_ports.iter().copied().take(3))
                .collect();
            self.probe_stage(&opportunistic, &mut seen_ports, &mut results);
        }

        if matches!(self.profile, PortScanProfile::Deep) && !has_printer_clue_from_stage1 {
            // Last bounded expansion for deep profile. Not a blind brute-force scan.
            self.probe_stage(
                &[2611, 7210, 9107, 10080, 12080, 20000],
                &mut seen_ports,
                &mut results,
            );
        }

        results.sort_by_key(|p| p.port);
        results
    }

    fn probe_stage(
        &self,
        ports: &[u16],
        seen_ports: &mut HashSet<u16>,
        results: &mut Vec<PortProbeResult>,
    ) {
        for port in ports {
            if !seen_ports.insert(*port) {
                continue;
            }
            let result = match self.probe_port(*port) {
                Ok(result) => result,
                // The address itself would not parse, so nothing was sent. That is the phone's
                // problem and it is recorded as such rather than dropped: a port nobody could ask
                // is not a port that answered "no".
                Err(_) => PortProbeResult {
                    host: self.host.clone(),
                    port: *port,
                    open: false,
                    state: crate::net::ConnectState::CouldNotSend.as_str().to_string(),
                    response_time_ms: 0,
                    service_hint: None,
                },
            };
            self.asked.borrow_mut().push(result.clone());
            if result.open {
                results.push(result);
            }
        }
    }

    fn get_scan_plan(&self) -> ScanPlan {
        match self.profile {
            PortScanProfile::Fast => ScanPlan {
                primary_ports: vec![631, 9100, 515, 80, 443, 161, 5353],
                adaptive_ports: vec![],
                exploratory_ports: vec![],
            },
            PortScanProfile::Balanced => ScanPlan {
                primary_ports: vec![631, 9100, 515, 80, 443, 161, 5353],
                adaptive_ports: vec![
                    // IPP/IPPS variants
                    8631, 10631, 18631, 8443, 7443, // RAW/JetDirect variants
                    9101, 9102, 9103, 9104, 9105, 19100, 29100, // LPD variants
                    1515, 2515, 20515, // Real-world custom deployments
                    2525, 1234, 7777, // Web UIs that often front print paths
                    8000, 8008, 8080, 8081, 8888,
                ],
                exploratory_ports: vec![6200, 7210, 10080, 12080],
            },
            PortScanProfile::Deep => ScanPlan {
                primary_ports: vec![631, 9100, 515, 80, 443, 161, 162, 5353],
                adaptive_ports: vec![
                    8631, 10631, 18631, 8443, 7443, 9443, 10443, 11443, 12443, 13443, 9101, 9102,
                    9103, 9104, 9105, 9106, 9107, 19100, 29100, 1515, 2515, 20515, 2525, 1234,
                    7777, 7070, 7080, 7443, 8000, 8008, 8080, 8081, 8181, 8888, 9000,
                ],
                exploratory_ports: vec![
                    2611, 3000, 5000, 5151, 5357, 6200, 6311, 7210, 10080, 12080, 20000,
                ],
            },
        }
    }

    fn probe_port(&self, port: u16) -> Result<PortProbeResult, String> {
        let addr = format!("{}:{}", self.host, port);
        let start = Instant::now();

        match addr.parse::<std::net::SocketAddr>() {
            Ok(socket_addr) => match crate::net::connect_tcp_from(
                socket_addr,
                self.timeout_ms as i32,
                self.local_address,
            ) {
                Ok(_) => {
                    let service_hint = self.get_service_hint(port);
                    Ok(PortProbeResult {
                        host: self.host.clone(),
                        port,
                        open: true,
                        state: crate::net::ConnectState::Open.as_str().to_string(),
                        response_time_ms: start.elapsed().as_millis() as u64,
                        service_hint,
                    })
                }
                Err(error) => Ok(PortProbeResult {
                    host: self.host.clone(),
                    port,
                    open: false,
                    // The connect error is kept, not dropped: this is the difference between a
                    // refused port and an unreachable host, and it was the only place it existed.
                    state: crate::net::connect_state_of(&error).as_str().to_string(),
                    response_time_ms: start.elapsed().as_millis() as u64,
                    service_hint: None,
                }),
            },
            Err(e) => Err(e.to_string()),
        }
    }

    fn get_service_hint(&self, port: u16) -> Option<String> {
        match port {
            631 | 8631 | 10631 | 18631 => Some("IPP/IPPS".to_string()),
            9100..=9107 | 19100 | 29100 => Some("RAW/JetDirect".to_string()),
            515 | 1515 | 2515 | 20515 => Some("LPD/LPR".to_string()),
            80 | 8000 | 8008 | 8080 | 8081 | 8181 | 8888 | 10080 | 12080 => {
                Some("HTTP".to_string())
            }
            443 | 7443 | 8443 | 9443 | 10443 | 11443 | 12443 | 13443 => Some("HTTPS".to_string()),
            161 | 162 => Some("SNMP".to_string()),
            5353 => Some("mDNS".to_string()),
            2525 | 1234 | 7777 => Some("CustomCandidate".to_string()),
            _ => None,
        }
    }

    fn has_printer_service_hint(&self, item: &PortProbeResult) -> bool {
        item.service_hint
            .as_deref()
            .unwrap_or_default()
            .contains("IPP")
            || item
                .service_hint
                .as_deref()
                .unwrap_or_default()
                .contains("RAW")
            || item
                .service_hint
                .as_deref()
                .unwrap_or_default()
                .contains("LPD")
            || matches!(
                item.port,
                631 | 8631 | 10631 | 18631 | 9100
                    ..=9107 | 19100 | 29100 | 515 | 1515 | 2515 | 20515
            )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The row this exists for. A port that refused and an address that said nothing must come
    /// back as different states, and `open` must stay the plain boolean it always was.
    #[test]
    fn a_refused_port_and_a_silent_address_do_not_come_back_the_same() {
        // A real refusal: bind a port, note it, close it, then ask for it.
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let closed_port = listener.local_addr().expect("addr").port();
        drop(listener);
        let prober = PortProber::new("127.0.0.1".to_string(), 200, PortScanProfile::Fast);
        let refused = prober.probe_port(closed_port).expect("the probe ran");
        assert!(!refused.open, "a closed port is not open");
        assert_eq!(refused.state, "refused", "the host answered and nothing is listening");

        // A real open port: the same call, the same host, a different answer.
        let live = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let open_port = live.local_addr().expect("addr").port();
        let opened = prober.probe_port(open_port).expect("the probe ran");
        assert!(opened.open);
        assert_eq!(opened.state, "open");

        // An address that answers nothing. What the kernel reports here depends on the host's
        // routing table - a dropped SYN is a timeout, a missing route is unreachable - so this
        // asserts the two failure states are not collapsed, not which one this host picked.
        let silent = PortProber::new("192.0.2.1".to_string(), 150, PortScanProfile::Fast);
        let state = silent.probe_port(631).expect("the probe ran").state;
        assert!(
            state == "timedOut" || state == "unreachable",
            "a silent address is not a refusal: {state}"
        );
        assert_ne!(state, refused.state, "silence and a refusal are different answers");
    }

    /// Every port asked is kept with its state, and `scan` still returns only the open ones.
    #[test]
    fn every_port_asked_is_kept_with_its_state() {
        let prober = PortProber::new("127.0.0.1".to_string(), 150, PortScanProfile::Fast);
        let open = prober.scan();
        let asked = prober.asked();
        assert!(!asked.is_empty(), "the scan asked something");
        assert_eq!(
            asked.iter().filter(|p| p.open).count(),
            open.len(),
            "the open results are the open entries of the asked list"
        );
        assert!(
            asked.iter().any(|p| !p.open),
            "on a loopback host with nothing listening, some asked port is not open: {}",
            asked.iter().map(|p| format!("{}:{}", p.port, p.state)).collect::<Vec<_>>().join(", ")
        );
        for entry in &asked {
            assert!(
                ["open", "refused", "timedOut", "unreachable", "couldNotSend"].contains(&entry.state.as_str()),
                "a state outside the five: {}",
                entry.state
            );
        }
    }

    #[test]
    fn test_port_profile_fast_contains_critical_ports() {
        let prober = PortProber::new("192.168.1.1".to_string(), 100, PortScanProfile::Fast);
        let plan = prober.get_scan_plan();
        assert!(plan.primary_ports.contains(&631));
        assert!(plan.primary_ports.contains(&9100));
        assert!(plan.primary_ports.contains(&515));
        assert!(plan.primary_ports.contains(&161));
    }

    #[test]
    fn test_port_profile_balanced_contains_nonstandard_candidates() {
        let prober = PortProber::new("192.168.1.1".to_string(), 100, PortScanProfile::Balanced);
        let plan = prober.get_scan_plan();
        assert!(plan.adaptive_ports.contains(&2525));
        assert!(plan.adaptive_ports.contains(&1234));
        assert!(plan.adaptive_ports.contains(&7777));
        assert!(plan.adaptive_ports.contains(&8631));
    }

    #[test]
    fn test_service_hints_cover_nonstandard_print_ports() {
        let prober = PortProber::new("192.168.1.1".to_string(), 100, PortScanProfile::Fast);
        assert_eq!(prober.get_service_hint(631), Some("IPP/IPPS".to_string()));
        assert_eq!(
            prober.get_service_hint(9100),
            Some("RAW/JetDirect".to_string())
        );
        assert_eq!(prober.get_service_hint(515), Some("LPD/LPR".to_string()));
        assert_eq!(
            prober.get_service_hint(2525),
            Some("CustomCandidate".to_string())
        );
    }
}
