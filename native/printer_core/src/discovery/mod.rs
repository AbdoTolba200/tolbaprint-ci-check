// Comprehensive printer discovery engine module
// Responsible for:
// 1. Network enumeration and host discovery
// 2. Port probing and protocol detection
// 3. Printer identification with evidence-based classification
// 4. Confidence scoring and false positive prevention
// 5. Multi-protocol awareness (IPP, SNMP, mDNS, WS-Discovery, SSDP, etc.)

pub mod adaptive_probe;
pub mod device_kind;
// Doc 12 step 4. Unreachable until the Kotlin row path calls it: no FFI entry is
// registered. Delete this attribute in the commit that registers it.
#[allow(dead_code)]
pub mod adoption;
// Doc 10 section 4, facts-in direction. Unreachable until Kotlin calls it: no FFI
// entry is registered, so nothing can reach it by accident. Delete this attribute in
// the commit that registers the entry point.
#[allow(dead_code)]
pub mod boundary;
pub mod confidence_scorer;
pub mod discovery_result;
pub mod display_brand;
pub mod display_model;
pub mod port_plan;
pub mod evidence_model;
// Doc 12 step 3 is a pure port: nothing calls it until the boundary entry points land,
// so every item in it is unused today. Silenced here, at the one line that adds the
// module, instead of 44 dead-code warnings that would drown the real ones. Delete this
// attribute in the commit that gives the module a caller.
pub mod fingerprint;
pub mod fingerprint_answers;
pub mod fingerprint_bridge;
pub mod mdns;
pub mod mdns_wire;
pub mod network_scanner;
pub mod network_trust;
pub mod port_prober;
pub mod protocol_detector;
pub mod scan_policy;
pub mod ssdp;
pub mod subnet_choice;
pub mod tls_identity;

// Doc 08: the probe's decoded answer content, re-exported here so the
// verification path reads the evidence from one place instead of the protocol
// label. Defined in adaptive_probe.rs because that file is compiled verbatim
// by the wire tests and must stay free of crate-internal imports.
pub use adaptive_probe::{
    identifies_as_printer, is_printer_signal, AnswerContent, LpdQueueState, PjlInfoId,
    PrinterAttributes, RawSupportSource,
};

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveryConfig {
    pub subnet: String,
    pub start_host: u8,
    pub end_host: u8,
    pub timeout_ms: i32,
    pub enable_snmp: bool,
    pub snmp_community: String,
    pub enable_mdns: bool,
    pub enable_arp: bool,
    pub enable_upnp: bool,
    pub port_scan_profile: String, // "fast", "balanced", "deep"
    pub max_concurrent_probes: u32,
    pub confidence_threshold: i32,
}

impl Default for DiscoveryConfig {
    fn default() -> Self {
        Self {
            // Blank, not "192.168.1": an unset subnet means derive it from the
            // interface the phone is on (`subnet_choice`). A hardcoded default
            // here is indistinguishable from a stored value, and a sweep of a
            // guessed range finds nothing on a network that is not 192.168.1/24.
            subnet: String::new(),
            start_host: 1,
            end_host: 254,
            timeout_ms: 350,
            enable_snmp: true,
            snmp_community: "public".to_string(),
            enable_mdns: true,
            enable_arp: true,
            enable_upnp: false,
            port_scan_profile: "balanced".to_string(),
            max_concurrent_probes: 20,
            confidence_threshold: 60,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoverySession {
    pub session_id: String,
    pub started_at: i64,
    pub config: DiscoveryConfig,
    pub status: String, // "running", "paused", "completed", "cancelled"
    pub progress_percent: i32,
    pub discovered_count: i32,
    pub confirmed_count: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveredPrinter {
    pub host_ip: String,
    pub host_name: String,
    pub confidence_score: i32,
    pub classification: String, // "Printer", "Multifunction", "Unknown", "NotPrinter"
    pub vendor: String,
    pub model: String,
    pub protocols: Vec<String>, // ["IPP", "SNMP", "SSDP", ...]
    pub open_ports: Vec<i32>,
    pub evidence: Vec<discovery_result::DiscoveryEvidence>,
    pub web_interface: Option<String>,
    pub snmp_metadata: Option<HashMap<String, String>>,
    pub mdns_service: Option<String>,
    pub reachability_confirmed: bool,
    pub discovered_at: i64,
}
