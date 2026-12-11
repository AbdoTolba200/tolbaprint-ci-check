// Network scanner module
// Responsible for discovering hosts on the network

use serde::{Deserialize, Serialize};
use socket2::{Domain, Protocol, Socket, Type};
use std::net::{IpAddr, SocketAddr};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkHost {
    pub ip: String,
    pub hostname: Option<String>,
    /// 51.78: three answers, not two. `Some(true)` a print port answered, `Some(false)` the host
    /// answered and no print port is open on it, `None` nothing answered or the phone could not
    /// send - and [reason] says which of those two it was. The Boolean it replaces could only say
    /// "not true", which drew a host the phone never reached exactly like a host that said no.
    pub reachable: Option<bool>,
    /// Why [reachable] is `None`, or why it is `Some(false)`. Empty when a port answered.
    pub reason: String,
    pub response_time_ms: u64,
}

#[derive(Debug, Clone)]
pub enum ScanProfile {
    Fast,     // Basic ping, quick ports
    Balanced, // Moderate thoroughness
    Deep,     // Comprehensive scan
}

/// Spec 42: hard limits for one subnet sweep so a scan can never flood the LAN
/// or run unbounded.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ScanLimits {
    /// Parallel host workers.
    pub max_workers: usize,
    /// Minimum gap between the START of two TCP connection attempts, across all workers.
    pub min_connect_gap_ms: u64,
    /// Whole-sweep deadline; hosts not reached by then are skipped.
    pub deadline_ms: u64,
}

impl ScanProfile {
    /// Unknown names fall back to Balanced (the same rule `ScanLimits::from_profile_name` always had).
    pub fn from_name(name: &str) -> Self {
        match name.trim().to_lowercase().as_str() {
            "fast" | "quick" => ScanProfile::Fast,
            "deep" | "thorough" => ScanProfile::Deep,
            _ => ScanProfile::Balanced,
        }
    }
}

impl ScanLimits {
    pub fn for_profile(profile: &ScanProfile) -> Self {
        match profile {
            ScanProfile::Fast => Self { max_workers: 16, min_connect_gap_ms: 2, deadline_ms: 20_000 },
            ScanProfile::Balanced => Self { max_workers: 8, min_connect_gap_ms: 5, deadline_ms: 45_000 },
            ScanProfile::Deep => Self { max_workers: 4, min_connect_gap_ms: 10, deadline_ms: 120_000 },
        }
    }

    pub fn from_profile_name(name: &str) -> Self {
        Self::for_profile(&ScanProfile::from_name(name))
    }
}

/// The prefix as the sweep uses it. A stored prefix may carry a trailing dot: the Kotlin plan
/// trimmed it and its own message told users to type "192.168.1.", so trimming here keeps a
/// private network from being refused as a malformed one.
pub fn normalize_subnet_prefix(prefix: &str) -> String {
    prefix.trim().trim_end_matches('.').to_string()
}

fn normalized_borrow(prefix: &str) -> &str {
    prefix.trim().trim_end_matches('.')
}

/// Exactly one to three ASCII digits, like the Kotlin it replaces. `u8::from_str` would also
/// accept "+192", which nobody typed as a prefix on purpose.
pub(crate) fn parse_octet(part: &str) -> Option<u8> {
    if part.is_empty() || part.len() > 3 || !part.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    part.parse::<u8>().ok()
}

/// Only private IPv4 /24 prefixes ("a.b.c") are ever swept: RFC 1918 and
/// link-local. A caller-supplied public prefix is refused, not scanned.
pub fn is_private_subnet_prefix(prefix: &str) -> bool {
    let parts: Vec<&str> = normalized_borrow(prefix).split('.').collect();
    if parts.len() != 3 {
        return false;
    }
    let nums: Vec<u8> = match parts.iter().map(|p| parse_octet(p)).collect::<Option<Vec<u8>>>() {
        Some(v) => v,
        None => return false,
    };
    match (nums[0], nums[1]) {
        (10, _) => true,
        (192, 168) => true,
        (172, b) => (16..=31).contains(&b),
        (169, 254) => true,
        _ => false,
    }
}

/// Reachability hints, bounded (not brute force) but covering known non-standard print deployments.
const SCAN_PORTS: [u16; 17] = [
    631, 9100, 515, 80, 443, // standard
    8631, 10631, 18631, // custom IPP variants
    2525, 1234, 7777, // common custom deployments
    9101, 9102, 1515, 20515, // RAW/LPD variants
    161, // SNMP clue
    8080,
];

/// The next global connection-start slot, and how long the caller must wait for it.
///
/// Pure on purpose: the pacing is a computation (slot, gap) -> (next slot, wait), so the spacing
/// can be asserted exactly instead of measured with a clock. A slot already in the past restarts
/// from `now`, so a stall in one worker cannot let the next one burst to catch up.
fn next_connection_slot(now: Instant, slot: Instant, gap: Duration) -> (Instant, Duration) {
    let at = if slot > now { slot } else { now };
    (at + gap, at.saturating_duration_since(now))
}

/// Spec 42.4 / H9: what one sweep actually did. A sweep cut short by the deadline must
/// never read as an empty network, so the outcome carries how many hosts it never reached.
#[derive(Debug, Clone)]
pub struct SweepOutcome {
    /// Hosts that answered on at least one scan port, sorted by address.
    pub hosts: Vec<NetworkHost>,
    /// Hosts in the requested range.
    pub hosts_in_range: usize,
    /// Hosts whose port list was checked to the end, or that answered.
    pub hosts_checked: usize,
    /// True when the deadline stopped the sweep before every host was checked.
    pub truncated: bool,
    /// The interface address every probe was bound to, or None when the caller named no interface
    /// and the route table chose. None is the state that must never read as an ordinary result: it
    /// means this sweep cannot say which network it looked at.
    pub local_address: Option<String>,
}

impl SweepOutcome {
    /// Hosts the deadline stopped the sweep reaching. Zero exactly when nothing was missed.
    pub fn hosts_not_reached(&self) -> usize {
        self.hosts_in_range.saturating_sub(self.hosts_checked)
    }
}

/// One connect attempt, leaving by `local` when the caller named an interface.
///
/// `std::net::TcpStream::connect_timeout` takes only the destination, so a sweep through it leaves
/// by whatever the route table picks. Binding the source address first is what makes a probe leave
/// by the network its range was chosen for.
/// One connect, answering in the five names `net::ConnectState` owns instead of a bare bool.
/// The socket work is unchanged; what is new is that the error is classified rather than dropped,
/// because "refused" and "nothing answered" are different facts about a host and a sweep that
/// keeps only a bool cannot tell them apart.
fn connect_from(local: Option<IpAddr>, addr: SocketAddr, timeout: Duration) -> crate::net::ConnectState {
    let domain = if addr.is_ipv4() { Domain::IPV4 } else { Domain::IPV6 };
    let socket = match Socket::new(domain, Type::STREAM, Some(Protocol::TCP)) {
        Ok(socket) => socket,
        Err(error) => return crate::net::connect_state_of(&error),
    };
    if let Some(local) = local {
        if let Err(error) = socket.bind(&SocketAddr::new(local, 0).into()) {
            return crate::net::connect_state_of(&error);
        }
    }
    match socket.connect_timeout(&addr.into(), timeout) {
        Ok(()) => crate::net::ConnectState::Open,
        Err(error) => crate::net::connect_state_of(&error),
    }
}

pub struct NetworkScanner {
    subnet: String,
    start_host: u8,
    end_host: u8,
    timeout_ms: i32,
    /// Every connect is bound to this source address. None means the route table chose.
    local_address: Option<IpAddr>,
}

impl NetworkScanner {
    /// The ONLY way to get a scanner outside this module: spec 42.3 / 42.4. An
    /// `AuthorizedSweep` exists only if `authorize_sweep` passed (network confirmed, notice
    /// acknowledged, private prefix, sane range under the cap), and its limits ride along, so
    /// no caller can sweep without the gate or with different limits.
    pub fn from_authorized(sweep: &super::scan_policy::AuthorizedSweep, timeout_ms: i32) -> Self {
        Self::new(
            sweep.subnet.clone(),
            sweep.start_host,
            sweep.end_host,
            timeout_ms,
            sweep.local_address.as_deref().and_then(|value| value.parse().ok()),
        )
    }

    /// Sweeps with exactly the limits the authorization carried.
    pub fn run_authorized(
        sweep: &super::scan_policy::AuthorizedSweep,
        timeout_ms: i32,
    ) -> SweepOutcome {
        Self::from_authorized(sweep, timeout_ms).sweep_with(sweep.limits)
    }

    // Private on purpose (spec 42.3 / 42.4): outside code reaches the scanner through
    // `from_authorized` / `run_authorized` only.
    fn new(
        subnet: String,
        start_host: u8,
        end_host: u8,
        timeout_ms: i32,
        local_address: Option<IpAddr>,
    ) -> Self {
        Self {
            subnet,
            start_host,
            end_host,
            timeout_ms,
            local_address,
        }
    }

    pub fn generate_ip_range(&self) -> Vec<String> {
        let mut ips = Vec::new();
        for i in self.start_host..=self.end_host {
            ips.push(format!("{}.{}", self.subnet, i));
        }
        ips
    }

    fn ping_sweep(&self) -> Vec<NetworkHost> {
        self.sweep_with(ScanLimits::for_profile(&ScanProfile::Balanced)).hosts
    }

    /// Bounded parallel sweep (spec 42). Private prefixes only; at most
    /// `max_workers` hosts at once; connection starts are paced globally;
    /// the whole sweep stops at `deadline_ms`. Results are sorted by address.
    fn ping_sweep_with(&self, limits: ScanLimits) -> Vec<NetworkHost> {
        self.sweep_with(limits).hosts
    }

    /// The same sweep, but it says what it did: how many hosts were in range and how many
    /// the deadline stopped it reaching (spec 42.4 / H9).
    fn sweep_with(&self, limits: ScanLimits) -> SweepOutcome {
        if !is_private_subnet_prefix(&self.subnet) || self.start_host > self.end_host {
            return SweepOutcome {
                hosts: Vec::new(),
                hosts_in_range: 0,
                hosts_checked: 0,
                truncated: false,
                local_address: self.local_address.map(|address| address.to_string()),
            };
        }
        let ips = self.generate_ip_range();
        let hosts_in_range = ips.len();
        let workers = limits.max_workers.clamp(1, 32).min(ips.len().max(1));
        let started = Instant::now();
        let deadline = Duration::from_millis(limits.deadline_ms.max(1));
        let next_index = AtomicUsize::new(0);
        let next_slot = Mutex::new(Instant::now());
        let found: Mutex<Vec<NetworkHost>> = Mutex::new(Vec::new());
        let checked = AtomicUsize::new(0);
        let gap = Duration::from_millis(limits.min_connect_gap_ms);

        std::thread::scope(|scope| {
            for _ in 0..workers {
                scope.spawn(|| loop {
                    if started.elapsed() >= deadline {
                        break;
                    }
                    let i = next_index.fetch_add(1, Ordering::SeqCst);
                    if i >= ips.len() {
                        break;
                    }
                    let (result, complete) =
                        self.ping_single_paced(&ips[i], &next_slot, gap, started, deadline);
                    if complete {
                        checked.fetch_add(1, Ordering::SeqCst);
                    }
                    if result.reachable == Some(true) {
                        found.lock().unwrap().push(result);
                    }
                });
            }
        });

        let mut hosts = found.into_inner().unwrap_or_default();
        hosts.sort_by_key(|h| h.ip.rsplit('.').next().and_then(|o| o.parse::<u32>().ok()).unwrap_or(0));
        let hosts_checked = checked.into_inner();
        SweepOutcome {
            hosts,
            hosts_in_range,
            hosts_checked,
            truncated: hosts_checked < hosts_in_range,
            local_address: self.local_address.map(|address| address.to_string()),
        }
    }

    /// One host. The flag is false when the deadline cut the port list short, which is what
    /// makes that host count as "not reached" rather than "checked and silent".
    fn ping_single_paced(
        &self,
        ip: &str,
        next_slot: &Mutex<Instant>,
        gap: Duration,
        started: Instant,
        deadline: Duration,
    ) -> (NetworkHost, bool) {
        let begin = Instant::now();
        let mut answered_open = false;
        // The strongest thing learned across the ports this host was asked on. Kept apart from
        // `answered_open` so a refusal can be reported as a host that answered.
        let mut answered_closed = false;
        let mut could_not_send = 0usize;
        let mut asked = 0usize;
        let mut complete = true;
        for port in SCAN_PORTS.iter() {
            if started.elapsed() >= deadline {
                complete = false;
                break;
            }
            // Reserve the next global connection slot, then wait for it.
            let wait = {
                let mut slot = next_slot.lock().unwrap();
                let (next, wait) = next_connection_slot(Instant::now(), *slot, gap);
                *slot = next;
                wait
            };
            if !wait.is_zero() {
                std::thread::sleep(wait);
            }
            if let Ok(addr) = format!("{}:{}", ip, port).parse::<SocketAddr>() {
                asked += 1;
                match connect_from(
                    self.local_address,
                    addr,
                    Duration::from_millis(self.timeout_ms.max(50) as u64),
                ) {
                    crate::net::ConnectState::Open => {
                        answered_open = true;
                        break;
                    }
                    crate::net::ConnectState::Refused => answered_closed = true,
                    crate::net::ConnectState::CouldNotSend => could_not_send += 1,
                    _ => {}
                }
            }
        }
        let (reachable, reason) = if answered_open {
            (Some(true), String::new())
        } else if answered_closed {
            (
                Some(false),
                "the host answered and no print port is open on it".to_string(),
            )
        } else if asked > 0 && could_not_send == asked {
            (
                None,
                "the phone could not send: no connection left this device".to_string(),
            )
        } else {
            (
                None,
                "nothing answered on any print port".to_string(),
            )
        };
        (
            NetworkHost {
                ip: ip.to_string(),
                hostname: None,
                reachable,
                reason,
                response_time_ms: begin.elapsed().as_millis() as u64,
            },
            complete,
        )
    }

    /// Attempt ARP-based discovery if available (platform-specific)
    fn arp_scan(&self) -> Vec<NetworkHost> {
        // Platform-specific implementation would go here
        // For now, return empty - would use platform APIs to read ARP table
        Vec::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_range_probes_out_of_the_interface_it_came_from() {
        // The address travels from the authorized range, through the scanner, and back out on the
        // outcome, so the screen can say which network was swept. Without it a phone with a VPN up
        // sweeps through the tunnel while the report names the Wi-Fi network.
        let consent = super::super::scan_policy::ScanConsent {
            network_kind: super::super::scan_policy::NetworkKind::Private,
            network_confirmed: true,
            notice_acknowledged: true,
        };
        let sweep = super::super::scan_policy::authorize_sweep(
            "10.255.255",
            1,
            1,
            &ScanProfile::Fast,
            &consent,
        )
        .expect("a private single-host range is authorized")
        .leaving_by(Some("10.255.255.7"));
        let outcome = NetworkScanner::run_authorized(&sweep, 50);
        assert_eq!(
            outcome.local_address.as_deref(),
            Some("10.255.255.7"),
            "the sweep must report the interface it was authorized for"
        );

        // A range with no interface named says so rather than pretending it left by one.
        let unnamed = NetworkScanner::run_authorized(&sweep.leaving_by(None), 50);
        assert_eq!(unnamed.local_address, None);
    }

    #[test]
    fn a_probe_bound_to_a_foreign_address_does_not_reach_what_an_unbound_probe_reaches() {
        // The same destination, twice: once leaving by whatever the route table picks, once bound
        // to an address this machine does not have. If the bind were silently ignored both would
        // succeed, which is the defect this is here to catch.
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("a loopback listener");
        let port = listener.local_addr().expect("an address").port();
        let addr: SocketAddr = format!("127.0.0.1:{port}").parse().expect("parses");
        let timeout = Duration::from_millis(500);
        assert_eq!(
            connect_from(None, addr, timeout),
            crate::net::ConnectState::Open,
            "the unbound probe connects"
        );
        assert_ne!(
            connect_from(Some("203.0.113.9".parse().expect("a test-net address")), addr, timeout),
            crate::net::ConnectState::Open,
            "a probe bound to an address this machine does not have must not connect"
        );
    }

    /// 51.78: a host that answered and a host that never answered must not come back the same.
    /// Loopback refuses every print port, which is an answer; TEST-NET-1 says nothing at all.
    #[test]
    fn a_host_that_answered_and_a_host_that_never_did_are_not_the_same_answer() {
        let scanner = NetworkScanner::new("127.0.0.1".to_string(), 1, 3, 200, None);
        let next_slot = Mutex::new(Instant::now());
        let (answered, _) = scanner.ping_single_paced(
            "127.0.0.1",
            &next_slot,
            Duration::from_millis(0),
            Instant::now(),
            Duration::from_secs(10),
        );
        // Loopback either refuses every print port or has one open, depending on what the test
        // host runs; either way the host ANSWERED, which is what `Some(_)` says. The old boolean
        // made this case and the silent one below the same value.
        assert!(
            answered.reachable.is_some(),
            "loopback answers, so the state is known: {} {}",
            answered.ip,
            answered.reason
        );

        let (silent, _) = scanner.ping_single_paced(
            "192.0.2.1",
            &next_slot,
            Duration::from_millis(0),
            Instant::now(),
            Duration::from_secs(10),
        );
        assert_eq!(
            silent.reachable, None,
            "a silent address is not a refusal, it is unknown: {} {}",
            silent.ip, silent.reason
        );
        assert!(
            silent.reason.contains("nothing answered") || silent.reason.contains("could not send"),
            "the reason names which unknown it was: {}",
            silent.reason
        );
        assert_ne!(
            answered.reachable, silent.reachable,
            "the two states the old boolean collapsed"
        );
    }

    #[test]
    fn test_ip_range_generation() {
        let scanner = NetworkScanner::new("192.168.1".to_string(), 1, 3, 350, None);
        let ips = scanner.generate_ip_range();
        assert_eq!(ips.len(), 3);
        assert_eq!(ips[0], "192.168.1.1");
        assert_eq!(ips[2], "192.168.1.3");
    }

    #[test]
    fn private_prefixes_only() {
        assert!(is_private_subnet_prefix("192.168.1"));
        assert!(is_private_subnet_prefix("10.0.7"));
        assert!(is_private_subnet_prefix("172.16.0"));
        assert!(is_private_subnet_prefix("172.31.9"));
        assert!(is_private_subnet_prefix("169.254.3"));
        assert!(!is_private_subnet_prefix("172.32.0"));
        assert!(!is_private_subnet_prefix("8.8.8"));
        assert!(!is_private_subnet_prefix("192.168"));
        assert!(!is_private_subnet_prefix("192.168.1.1"));
        assert!(!is_private_subnet_prefix("a.b.c"));
    }

    #[test]
    fn row42_4_a_stored_trailing_dot_is_trimmed_before_the_prefix_is_judged() {
        // The Kotlin plan trimmed it, and its own message told users to type "192.168.1.".
        assert!(is_private_subnet_prefix("192.168.1."));
        assert!(is_private_subnet_prefix("  10.0.7.  "));
        assert_eq!(normalize_subnet_prefix("192.168.1."), "192.168.1");
        assert!(!is_private_subnet_prefix("8.8.8."));
    }

    #[test]
    fn row42_4_an_octet_is_one_to_three_digits_and_nothing_else() {
        assert!(!is_private_subnet_prefix("+10.0.7"), "a leading plus is not an octet");
        assert!(!is_private_subnet_prefix("10.0.0007"), "four digits is not an octet");
        assert!(!is_private_subnet_prefix("10..7"));
        assert!(!is_private_subnet_prefix("10.0.7.1"));
        assert!(!is_private_subnet_prefix("10.0.-7"));
        assert!(is_private_subnet_prefix("10.0.7"));
    }

    #[test]
    fn public_prefix_is_refused_without_scanning() {
        let scanner = NetworkScanner::new("8.8.8".to_string(), 1, 254, 50, None);
        assert!(scanner.ping_sweep().is_empty());
    }

    #[test]
    fn inverted_range_is_refused() {
        let scanner = NetworkScanner::new("192.168.1".to_string(), 10, 5, 50, None);
        assert!(scanner.ping_sweep_with(ScanLimits::for_profile(&ScanProfile::Fast)).is_empty());
    }

    #[test]
    fn profile_names_map_to_limits() {
        assert_eq!(ScanLimits::from_profile_name("FAST").max_workers, 16);
        assert_eq!(ScanLimits::from_profile_name("deep").max_workers, 4);
        assert_eq!(ScanLimits::from_profile_name("anything").max_workers, 8);
    }

    #[test]
    fn row42_4_connection_starts_are_spaced_by_exactly_the_profile_gap() {
        // The SweepPlan assertion this replaces (startOffsetMs(253) == 2530) pinned a per-index
        // offset. The mechanism is now one global slot, so the spacing is asserted on the pure
        // computation instead of measured with a clock.
        let gap = Duration::from_millis(5);
        let now = Instant::now();
        let (first, first_wait) = next_connection_slot(now, now, gap);
        assert_eq!(first, now + gap, "the first slot is one gap after now");
        assert!(first_wait.is_zero(), "the first slot is free");
        let (second, second_wait) = next_connection_slot(now, first, gap);
        assert_eq!(second - first, gap, "consecutive starts are exactly one gap apart");
        assert_eq!(second_wait, gap);
        let (third, third_wait) = next_connection_slot(now, second, gap);
        assert_eq!(third - second, gap);
        assert_eq!(third_wait, gap * 2);
    }

    #[test]
    fn row42_4_a_slot_in_the_past_restarts_from_now_instead_of_bursting() {
        let gap = Duration::from_millis(10);
        let now = Instant::now();
        let (next, wait) = next_connection_slot(now, now - Duration::from_secs(30), gap);
        assert_eq!(next, now + gap, "a stalled worker must not let the next one burst to catch up");
        assert!(wait.is_zero());
    }

    #[test]
    fn row42_4_a_deadline_cut_sweep_reports_the_hosts_it_never_reached() {
        let scanner = NetworkScanner::new("10.255.255".to_string(), 1, 254, 200, None);
        let limits = ScanLimits { max_workers: 4, min_connect_gap_ms: 0, deadline_ms: 1 };
        let outcome = scanner.sweep_with(limits);
        assert!(outcome.truncated, "a 1 ms deadline cannot cover a /24");
        assert_eq!(outcome.hosts_in_range, 254);
        assert!(outcome.hosts_not_reached() > 0);
        assert_eq!(
            outcome.hosts_checked + outcome.hosts_not_reached(),
            outcome.hosts_in_range,
            "every host in range is either checked or reported as not reached"
        );
    }

    #[test]
    fn row42_4_a_sweep_that_finishes_reports_nothing_unreached() {
        let scanner = NetworkScanner::new("10.255.255".to_string(), 1, 2, 50, None);
        let limits = ScanLimits { max_workers: 2, min_connect_gap_ms: 0, deadline_ms: 20_000 };
        let outcome = scanner.sweep_with(limits);
        assert!(!outcome.truncated);
        assert_eq!(outcome.hosts_not_reached(), 0);
        assert_eq!(outcome.hosts_checked, 2);
    }

    #[test]
    fn deadline_stops_the_sweep() {
        // 192.0.2.x-style unroutable hosts would hang; use a private prefix with a 1 ms deadline.
        let scanner = NetworkScanner::new("10.255.255".to_string(), 1, 254, 200, None);
        let limits = ScanLimits { max_workers: 4, min_connect_gap_ms: 0, deadline_ms: 1 };
        let begin = std::time::Instant::now();
        let _ = scanner.ping_sweep_with(limits);
        assert!(begin.elapsed() < Duration::from_secs(5));
    }
}
