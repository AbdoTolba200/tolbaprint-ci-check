// Network scanner module
// Responsible for discovering hosts on the network

use serde::{Deserialize, Serialize};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkHost {
    pub ip: String,
    pub hostname: Option<String>,
    pub reachable: bool,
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

/// Only private IPv4 /24 prefixes ("a.b.c") are ever swept: RFC 1918 and
/// link-local. A caller-supplied public prefix is refused, not scanned.
pub fn is_private_subnet_prefix(prefix: &str) -> bool {
    let parts: Vec<&str> = prefix.trim().split('.').collect();
    if parts.len() != 3 {
        return false;
    }
    let nums: Vec<u8> = match parts.iter().map(|p| p.parse::<u8>()).collect() {
        Ok(v) => v,
        Err(_) => return false,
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

pub struct NetworkScanner {
    subnet: String,
    start_host: u8,
    end_host: u8,
    timeout_ms: i32,
}

impl NetworkScanner {
    /// The ONLY way to get a scanner outside this module: spec 42.3 / 42.4. An
    /// `AuthorizedSweep` exists only if `authorize_sweep` passed (network confirmed, notice
    /// acknowledged, private prefix, sane range under the cap), and its limits ride along, so
    /// no caller can sweep without the gate or with different limits.
    pub fn from_authorized(sweep: &super::scan_policy::AuthorizedSweep, timeout_ms: i32) -> Self {
        Self::new(sweep.subnet.clone(), sweep.start_host, sweep.end_host, timeout_ms)
    }

    /// Sweeps with exactly the limits the authorization carried.
    pub fn run_authorized(
        sweep: &super::scan_policy::AuthorizedSweep,
        timeout_ms: i32,
    ) -> Vec<NetworkHost> {
        Self::from_authorized(sweep, timeout_ms).ping_sweep_with(sweep.limits)
    }

    // Private on purpose (spec 42.3 / 42.4): outside code reaches the scanner through
    // `from_authorized` / `run_authorized` only.
    fn new(subnet: String, start_host: u8, end_host: u8, timeout_ms: i32) -> Self {
        Self {
            subnet,
            start_host,
            end_host,
            timeout_ms,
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
        self.ping_sweep_with(ScanLimits::for_profile(&ScanProfile::Balanced))
    }

    /// Bounded parallel sweep (spec 42). Private prefixes only; at most
    /// `max_workers` hosts at once; connection starts are paced globally;
    /// the whole sweep stops at `deadline_ms`. Results are sorted by address.
    fn ping_sweep_with(&self, limits: ScanLimits) -> Vec<NetworkHost> {
        if !is_private_subnet_prefix(&self.subnet) || self.start_host > self.end_host {
            return Vec::new();
        }
        let ips = self.generate_ip_range();
        let workers = limits.max_workers.clamp(1, 32).min(ips.len().max(1));
        let started = Instant::now();
        let deadline = Duration::from_millis(limits.deadline_ms.max(1));
        let next_index = AtomicUsize::new(0);
        let next_slot = Mutex::new(Instant::now());
        let found: Mutex<Vec<NetworkHost>> = Mutex::new(Vec::new());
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
                    if let Ok(result) = self.ping_single_paced(&ips[i], &next_slot, gap, started, deadline) {
                        if result.reachable {
                            found.lock().unwrap().push(result);
                        }
                    }
                });
            }
        });

        let mut hosts = found.into_inner().unwrap_or_default();
        hosts.sort_by_key(|h| h.ip.rsplit('.').next().and_then(|o| o.parse::<u32>().ok()).unwrap_or(0));
        hosts
    }

    fn ping_single_paced(
        &self,
        ip: &str,
        next_slot: &Mutex<Instant>,
        gap: Duration,
        started: Instant,
        deadline: Duration,
    ) -> Result<NetworkHost, String> {
        let begin = Instant::now();
        let mut reachable = false;
        for port in SCAN_PORTS.iter() {
            if started.elapsed() >= deadline {
                break;
            }
            // Reserve the next global connection slot, then wait for it.
            let wait = {
                let mut slot = next_slot.lock().unwrap();
                let now = Instant::now();
                let at = if *slot > now { *slot } else { now };
                *slot = at + gap;
                at.saturating_duration_since(now)
            };
            if !wait.is_zero() {
                std::thread::sleep(wait);
            }
            if let Ok(addr) = format!("{}:{}", ip, port).parse::<std::net::SocketAddr>() {
                if std::net::TcpStream::connect_timeout(&addr, Duration::from_millis(self.timeout_ms.max(50) as u64))
                    .is_ok()
                {
                    reachable = true;
                    break;
                }
            }
        }
        Ok(NetworkHost {
            ip: ip.to_string(),
            hostname: None,
            reachable,
            response_time_ms: begin.elapsed().as_millis() as u64,
        })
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
    fn test_ip_range_generation() {
        let scanner = NetworkScanner::new("192.168.1".to_string(), 1, 3, 350);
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
    fn public_prefix_is_refused_without_scanning() {
        let scanner = NetworkScanner::new("8.8.8".to_string(), 1, 254, 50);
        assert!(scanner.ping_sweep().is_empty());
    }

    #[test]
    fn inverted_range_is_refused() {
        let scanner = NetworkScanner::new("192.168.1".to_string(), 10, 5, 50);
        assert!(scanner.ping_sweep_with(ScanLimits::for_profile(&ScanProfile::Fast)).is_empty());
    }

    #[test]
    fn profile_names_map_to_limits() {
        assert_eq!(ScanLimits::from_profile_name("FAST").max_workers, 16);
        assert_eq!(ScanLimits::from_profile_name("deep").max_workers, 4);
        assert_eq!(ScanLimits::from_profile_name("anything").max_workers, 8);
    }

    #[test]
    fn deadline_stops_the_sweep() {
        // 192.0.2.x-style unroutable hosts would hang; use a private prefix with a 1 ms deadline.
        let scanner = NetworkScanner::new("10.255.255".to_string(), 1, 254, 200);
        let limits = ScanLimits { max_workers: 4, min_connect_gap_ms: 0, deadline_ms: 1 };
        let begin = std::time::Instant::now();
        let _ = scanner.ping_sweep_with(limits);
        assert!(begin.elapsed() < Duration::from_secs(5));
    }
}
