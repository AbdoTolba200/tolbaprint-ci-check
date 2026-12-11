//! # SNMP (Simple Network Management Protocol) Capability Extractor
//!
//! This module extracts printer capabilities using SNMP MIB queries.
//! SNMP provides detailed information about printer status and capabilities.

use crate::capabilities::models::*;
use crate::snmp::probe_printer;
use std::collections::HashMap;

/// SNMP-specific capability extraction result
#[derive(Debug, Clone)]
pub struct SnmpCapabilityResult {
    pub capabilities: PrinterCapabilities,
    pub confidence: f32,
    pub raw_oids: HashMap<String, String>,
}

/// SNMP capability extractor
pub struct SnmpCapabilityExtractor {
    timeout_ms: u64,
    community: String,
}

impl SnmpCapabilityExtractor {
    /// Create a new SNMP capability extractor
    pub fn new() -> Self {
        Self {
            timeout_ms: 5000,
            community: "public".to_string(),
        }
    }

    /// Create with custom settings
    pub fn with_config(timeout_ms: u64, community: String) -> Self {
        Self {
            timeout_ms,
            community,
        }
    }

    /// Extract capabilities from a printer using SNMP
    pub fn extract_capabilities(&self, printer: &PrinterDevice) -> Option<SnmpCapabilityResult> {
        // Use the existing SNMP probe function
        let result = probe_printer(
            &printer.ip,
            &self.community,
            self.timeout_ms as i32,
            "capability_query",
        );

        // 51.78: `reachable` is None when the endpoint never answered. A capability read that got
        // no answer has no capabilities to report, and it is not evidence that the device has none.
        if !result.ok || result.reachable != Some(true) {
            return None;
        }

        let mut capabilities = PrinterCapabilities::new();
        let mut confidence = 0.0;

        // Extract model information
        if !result.sys_descr.is_empty() {
            capabilities.confidence = 0.8; // SNMP is reliable
            confidence += 0.3;
        }

        // Extract basic capabilities from sys_descr
        if result.sys_descr.to_lowercase().contains("laser")
            || result.sys_descr.to_lowercase().contains("inkjet")
        {
            capabilities.color_modes.push(ColorMode::Monochrome); // Default
            confidence += 0.2;
        }

        if confidence > 0.0 {
            capabilities.supported_protocols.push(Protocol::SNMP);
            capabilities.source_protocols.push("SNMP".to_string());

            Some(SnmpCapabilityResult {
                capabilities,
                confidence,
                raw_oids: HashMap::new(), // Not available from probe_printer
            })
        } else {
            None
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_snmp_extractor_creation() {
        let extractor = SnmpCapabilityExtractor::new();
        assert_eq!(extractor.timeout_ms, 5000);
        assert_eq!(extractor.community, "public");
    }

    #[test]
    fn test_custom_config() {
        let extractor = SnmpCapabilityExtractor::with_config(10000, "private".to_string());
        assert_eq!(extractor.timeout_ms, 10000);
        assert_eq!(extractor.community, "private");
    }
}
