// Discovery result structure
// Final output from the discovery process

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveryEvidence {
    pub evidence_type: String,
    pub description: String,
    pub confidence: i32,
    pub timestamp: i64,
    pub source_protocol: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveredDevice {
    pub ip_address: String,
    pub hostname: Option<String>,
    pub mac_address: Option<String>,
    pub device_class: String, // "Printer", "Multifunction", "Unknown", "NotPrinter"
    pub vendor: String,
    pub model: String,
    pub serial_number: Option<String>,
    pub overall_confidence: i32,
    pub is_likely_printer: bool,
    pub is_false_positive: bool,
    pub open_ports: Vec<i32>,
    pub detected_protocols: Vec<String>, // ["IPP", "SNMP", "HTTP", ...]
    pub http_interface: Option<String>,
    pub https_interface: Option<String>,
    pub evidence: Vec<DiscoveryEvidence>,
    pub contradictions: Vec<String>,
    pub notes: String,
    pub last_seen: i64,
}

impl DiscoveredDevice {
    pub fn new(ip: String) -> Self {
        Self {
            ip_address: ip,
            hostname: None,
            mac_address: None,
            device_class: "Unknown".to_string(),
            vendor: String::new(),
            model: String::new(),
            serial_number: None,
            overall_confidence: 0,
            is_likely_printer: false,
            is_false_positive: false,
            open_ports: Vec::new(),
            detected_protocols: Vec::new(),
            http_interface: None,
            https_interface: None,
            evidence: Vec::new(),
            contradictions: Vec::new(),
            notes: String::new(),
            last_seen: std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap_or_default()
                .as_secs() as i64,
        }
    }

    pub fn add_evidence(&mut self, evidence: DiscoveryEvidence) {
        self.evidence.push(evidence);
    }

    pub fn finalize(&mut self) {
        self.is_likely_printer = self.device_class == "Printer" && self.overall_confidence >= 60;
        self.is_false_positive = self.device_class == "NotPrinter"
            || (self.overall_confidence < 30 && self.evidence.is_empty())
            || self.contradictions.iter().any(|c| {
                c.contains("Router")
                    || c.contains("Switch")
                    || c.contains("NAS")
                    || c.contains("Windows")
                    || c.contains("Virtual")
            });
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveryReport {
    pub session_id: String,
    pub started_at: i64,
    pub completed_at: i64,
    pub subnet_scanned: String,
    pub total_hosts_scanned: i32,
    pub responsive_hosts: i32,
    pub devices_discovered: i32,
    pub printers_confirmed: i32,
    pub false_positives_rejected: i32,
    pub discovered_devices: Vec<DiscoveredDevice>,
    pub errors: Vec<String>,
    pub warnings: Vec<String>,
}

impl DiscoveryReport {
    pub fn new(session_id: String, subnet: String) -> Self {
        Self {
            session_id,
            started_at: std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap_or_default()
                .as_secs() as i64,
            completed_at: 0,
            subnet_scanned: subnet,
            total_hosts_scanned: 0,
            responsive_hosts: 0,
            devices_discovered: 0,
            printers_confirmed: 0,
            false_positives_rejected: 0,
            discovered_devices: Vec::new(),
            errors: Vec::new(),
            warnings: Vec::new(),
        }
    }

    pub fn add_device(&mut self, device: DiscoveredDevice) {
        self.devices_discovered += 1;
        if device.is_likely_printer {
            self.printers_confirmed += 1;
        } else if device.is_false_positive {
            self.false_positives_rejected += 1;
        }
        self.discovered_devices.push(device);
    }

    pub fn finalize(&mut self) {
        self.completed_at = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs() as i64;
    }

    pub fn summary(&self) -> String {
        format!(
            "Discovery Report: {} hosts scanned, {} responsive, {} devices discovered, {} confirmed printers, {} false positives rejected",
            self.total_hosts_scanned,
            self.responsive_hosts,
            self.devices_discovered,
            self.printers_confirmed,
            self.false_positives_rejected
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_discovered_device_creation() {
        let device = DiscoveredDevice::new("192.168.1.100".to_string());
        assert_eq!(device.ip_address, "192.168.1.100");
        assert_eq!(device.device_class, "Unknown");
        assert!(!device.is_likely_printer);
    }

    #[test]
    fn test_discovery_report() {
        let mut report = DiscoveryReport::new("test-session".to_string(), "192.168.1".to_string());
        let device = DiscoveredDevice::new("192.168.1.100".to_string());
        report.add_device(device);
        assert_eq!(report.devices_discovered, 1);
    }
}
