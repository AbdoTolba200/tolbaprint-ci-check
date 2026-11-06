// Network scanner module
// Responsible for discovering hosts on the network

use serde::{Deserialize, Serialize};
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

pub struct NetworkScanner {
    subnet: String,
    start_host: u8,
    end_host: u8,
    timeout_ms: i32,
}

impl NetworkScanner {
    pub fn new(subnet: String, start_host: u8, end_host: u8, timeout_ms: i32) -> Self {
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

    pub fn ping_sweep(&self) -> Vec<NetworkHost> {
        let ips = self.generate_ip_range();
        let mut reachable = Vec::new();

        for ip in ips {
            if let Ok(result) = self.ping_single(&ip) {
                if result.reachable {
                    reachable.push(result);
                }
            }
        }
        reachable
    }

    fn ping_single(&self, ip: &str) -> Result<NetworkHost, String> {
        let start = Instant::now();

        // Reachability hints:
        // keep this bounded (not brute-force), but include known non-standard print deployments.
        let ports = [
            631, 9100, 515, 80, 443, // standard
            8631, 10631, 18631, // custom IPP variants
            2525, 1234, 7777, // common custom deployments
            9101, 9102, 1515, 20515, // RAW/LPD variants
            161,   // SNMP clue
        ];
        let mut reachable = false;

        for port in &ports {
            let addr = format!("{}:{}", ip, port);
            match addr.parse::<std::net::SocketAddr>() {
                Ok(socket_addr) => {
                    if std::net::TcpStream::connect_timeout(
                        &socket_addr,
                        Duration::from_millis(self.timeout_ms as u64),
                    )
                    .is_ok()
                    {
                        reachable = true;
                        break;
                    }
                }
                Err(_) => continue,
            }
        }

        Ok(NetworkHost {
            ip: ip.to_string(),
            hostname: None,
            reachable,
            response_time_ms: start.elapsed().as_millis() as u64,
        })
    }

    /// Attempt ARP-based discovery if available (platform-specific)
    pub fn arp_scan(&self) -> Vec<NetworkHost> {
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
}
