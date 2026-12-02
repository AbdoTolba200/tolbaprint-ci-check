//! # Capabilities Module
//!
//! This module provides comprehensive printer capability discovery and normalization.
//! It queries printers using various protocols (IPP, SNMP, PJL, HTTP) and normalizes
//! the results into a canonical capability model for consistent representation.
//!
//! ## Architecture
//!
//! The capabilities module consists of:
//! - `models.rs`: Canonical data structures for printer capabilities
//! - `ipp_extractor.rs`: IPP (Internet Printing Protocol) capability extraction
//! - `ppd_extractor.rs`: PPD (PostScript Printer Description) capability extraction
//! - `provenance.rs`: per-attribute value/source/confidence/age
//! - `snmp_extractor.rs`: SNMP MIB-based capability extraction
//! - `pjl_extractor.rs`: PJL (Printer Job Language) capability extraction
//! - `http_extractor.rs`: HTTP-based web interface capability extraction
//! - `mod.rs`: Main module with coordination logic

pub mod http_extractor;
pub mod ipp_extractor;
pub mod models;
pub mod pjl_extractor;
pub mod ppd_extractor;
pub mod provenance;
pub mod snmp_extractor;

use chrono;
use serde::{Deserialize, Serialize};
use std::time::{Duration, Instant};

pub use models::*;

/// Configuration for capability discovery
#[derive(Debug, Clone)]
pub struct CapabilityConfig {
    /// Timeout for individual capability queries
    pub query_timeout_ms: u64,
    /// Maximum number of parallel queries
    pub max_parallel_queries: usize,
    /// Whether to use aggressive querying (may overwhelm slow printers)
    pub aggressive_mode: bool,
    /// Minimum confidence threshold for capability acceptance
    pub min_confidence_threshold: f32,
}

impl Default for CapabilityConfig {
    fn default() -> Self {
        Self {
            query_timeout_ms: 5000, // 5 seconds
            max_parallel_queries: 3,
            aggressive_mode: false,
            min_confidence_threshold: 0.6, // 60%
        }
    }
}

/// Result of a capability query operation
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CapabilityQueryResult {
    /// The printer that was queried
    pub printer: PrinterDevice,
    /// Successfully discovered capabilities
    pub capabilities: Option<PrinterCapabilities>,
    /// Query execution time
    pub query_time_ms: u64,
    /// Overall confidence in the results (0.0 to 1.0)
    pub confidence: f32,
    /// Which protocols were successfully used
    pub protocols_used: Vec<String>,
    /// Any errors encountered during querying
    pub errors: Vec<String>,
}

/// Main capability discovery engine
pub struct CapabilityEngine {
    config: CapabilityConfig,
}

impl CapabilityEngine {
    /// Create a new capability engine with default configuration
    pub fn new() -> Self {
        Self {
            config: CapabilityConfig::default(),
        }
    }

    /// Create a new capability engine with custom configuration
    pub fn with_config(config: CapabilityConfig) -> Self {
        Self { config }
    }

    /// Query capabilities for a single printer
    pub fn query_printer_capabilities(&self, printer: &PrinterDevice) -> CapabilityQueryResult {
        let start_time = Instant::now();
        let mut protocols_used = Vec::new();
        let mut errors = Vec::new();
        let mut capabilities = None;
        let mut total_confidence = 0.0;
        let mut protocol_count = 0;

        // Try IPP first (most reliable)
        if let Some(ipp_caps) = self.try_ipp_extraction(printer) {
            protocols_used.push("IPP".to_string());
            capabilities = ipp_caps.capabilities;
            total_confidence += ipp_caps.confidence;
            protocol_count += 1;
        } else {
            errors.push("IPP query failed".to_string());
        }

        // PPD next: the manufacturer's own description of this model, including the
        // finishing and tray detail a terse IPP answer omits. Provenance decides per
        // attribute whether the PPD or the IPP answer owns it.
        if let Some(ppd_caps) = self.try_ppd_extraction(printer) {
            protocols_used.push("PPD".to_string());
            if let Some(ppd_cap) = ppd_caps.capabilities {
                if let Some(ref mut caps) = capabilities {
                    caps.merge(ppd_cap);
                } else {
                    capabilities = Some(ppd_cap);
                }
            }
            total_confidence += ppd_caps.confidence;
            protocol_count += 1;
        }

        // Try SNMP if IPP didn't work or for additional info
        if let Some(snmp_caps) = self.try_snmp_extraction(printer) {
            protocols_used.push("SNMP".to_string());
            if let Some(snmp_cap) = snmp_caps.capabilities {
                if let Some(ref mut caps) = capabilities {
                    caps.merge(snmp_cap);
                } else {
                    capabilities = Some(snmp_cap);
                }
            }
            total_confidence += snmp_caps.confidence;
            protocol_count += 1;
        } else {
            errors.push("SNMP query failed".to_string());
        }

        // Try PJL for additional capabilities
        if let Some(pjl_caps) = self.try_pjl_extraction(printer) {
            protocols_used.push("PJL".to_string());
            if let Some(pjl_cap) = pjl_caps.capabilities {
                if let Some(ref mut caps) = capabilities {
                    caps.merge(pjl_cap);
                } else {
                    capabilities = Some(pjl_cap);
                }
            }
            total_confidence += pjl_caps.confidence;
            protocol_count += 1;
        }

        // Try HTTP web interface as last resort
        if capabilities.is_none() {
            if let Some(http_caps) = self.try_http_extraction(printer) {
                protocols_used.push("HTTP".to_string());
                if let Some(http_cap) = http_caps.capabilities {
                    capabilities = Some(http_cap);
                }
                total_confidence += http_caps.confidence;
                protocol_count += 1;
            } else {
                errors.push("HTTP query failed".to_string());
            }
        }

        let avg_confidence = if protocol_count > 0 {
            total_confidence / protocol_count as f32
        } else {
            0.0
        };

        // Update capabilities with metadata
        if let Some(ref mut caps) = capabilities {
            caps.last_updated = chrono::Utc::now();
            caps.confidence = avg_confidence;
            caps.source_protocols = protocols_used.clone();
        }

        CapabilityQueryResult {
            printer: printer.clone(),
            capabilities,
            query_time_ms: start_time.elapsed().as_millis() as u64,
            confidence: avg_confidence,
            protocols_used,
            errors,
        }
    }

    /// Query capabilities for multiple printers in parallel
    pub fn query_multiple_printers(
        &self,
        printers: &[PrinterDevice],
    ) -> Vec<CapabilityQueryResult> {
        use std::sync::mpsc;
        use std::thread;

        let (tx, rx) = mpsc::channel();
        let mut handles = vec![];

        // Limit parallel queries to avoid overwhelming the network
        let chunk_size = self.config.max_parallel_queries;

        for chunk in printers.chunks(chunk_size) {
            let tx = tx.clone();
            let chunk = chunk.to_vec();

            let handle = thread::spawn(move || {
                let engine = CapabilityEngine::new();
                for printer in chunk {
                    let result = engine.query_printer_capabilities(&printer);
                    if tx.send(result).is_err() {
                        break; // Receiver hung up
                    }
                }
            });

            handles.push(handle);

            // Small delay between chunks to be network-friendly
            if !self.config.aggressive_mode {
                thread::sleep(Duration::from_millis(100));
            }
        }

        // Close the sender to signal no more data
        drop(tx);

        // Collect results
        let mut results = Vec::new();
        for received in rx {
            results.push(received);
        }

        // Wait for all threads to complete
        for handle in handles {
            let _ = handle.join();
        }

        results
    }

    fn try_ipp_extraction(&self, printer: &PrinterDevice) -> Option<CapabilityQueryResult> {
        let started = Instant::now();
        let extractor =
            ipp_extractor::IppCapabilityExtractor::with_timeout(self.config.query_timeout_ms);
        if let Some(result) = extractor.extract_capabilities(printer) {
            Some(CapabilityQueryResult {
                printer: printer.clone(),
                capabilities: Some(result.capabilities),
                query_time_ms: started.elapsed().as_millis() as u64,
                confidence: result.confidence,
                protocols_used: vec!["IPP".to_string()],
                errors: vec![],
            })
        } else {
            None
        }
    }

    fn try_ppd_extraction(&self, printer: &PrinterDevice) -> Option<CapabilityQueryResult> {
        let started = Instant::now();
        let extractor = ppd_extractor::PpdCapabilityExtractor::with_config(
            self.config.query_timeout_ms,
            "Mozilla/5.0 (compatible; PrinterDiscovery/1.0)".to_string(),
        );
        if let Some(result) = extractor.extract_capabilities(printer) {
            Some(CapabilityQueryResult {
                printer: printer.clone(),
                capabilities: Some(result.capabilities),
                query_time_ms: started.elapsed().as_millis() as u64,
                confidence: result.confidence,
                protocols_used: vec!["PPD".to_string()],
                errors: vec![],
            })
        } else {
            None
        }
    }

    fn try_snmp_extraction(&self, printer: &PrinterDevice) -> Option<CapabilityQueryResult> {
        let started = Instant::now();
        let extractor = snmp_extractor::SnmpCapabilityExtractor::with_config(
            self.config.query_timeout_ms,
            "public".to_string(),
        );
        if let Some(result) = extractor.extract_capabilities(printer) {
            Some(CapabilityQueryResult {
                printer: printer.clone(),
                capabilities: Some(result.capabilities),
                query_time_ms: started.elapsed().as_millis() as u64,
                confidence: result.confidence,
                protocols_used: vec!["SNMP".to_string()],
                errors: vec![],
            })
        } else {
            None
        }
    }

    fn try_pjl_extraction(&self, printer: &PrinterDevice) -> Option<CapabilityQueryResult> {
        let started = Instant::now();
        let extractor =
            pjl_extractor::PjlCapabilityExtractor::with_timeout(self.config.query_timeout_ms);
        if let Some(result) = extractor.extract_capabilities(printer) {
            Some(CapabilityQueryResult {
                printer: printer.clone(),
                capabilities: Some(result.capabilities),
                query_time_ms: started.elapsed().as_millis() as u64,
                confidence: result.confidence,
                protocols_used: vec!["PJL".to_string()],
                errors: vec![],
            })
        } else {
            None
        }
    }

    fn try_http_extraction(&self, printer: &PrinterDevice) -> Option<CapabilityQueryResult> {
        let started = Instant::now();
        let extractor = http_extractor::HttpCapabilityExtractor::with_config(
            self.config.query_timeout_ms,
            "Mozilla/5.0 (compatible; PrinterDiscovery/1.0)".to_string(),
        );
        if let Some(result) = extractor.extract_capabilities(printer) {
            Some(CapabilityQueryResult {
                printer: printer.clone(),
                capabilities: Some(result.capabilities),
                query_time_ms: started.elapsed().as_millis() as u64,
                confidence: result.confidence,
                protocols_used: vec!["HTTP".to_string()],
                errors: vec![],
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
    fn test_capability_engine_creation() {
        let engine = CapabilityEngine::new();
        assert!(!engine.config.aggressive_mode);
        assert_eq!(engine.config.query_timeout_ms, 5000);
    }

    #[test]
    fn test_config_customization() {
        let config = CapabilityConfig {
            query_timeout_ms: 10000,
            aggressive_mode: true,
            ..Default::default()
        };
        let engine = CapabilityEngine::with_config(config);
        assert!(engine.config.aggressive_mode);
        assert_eq!(engine.config.query_timeout_ms, 10000);
    }
    #[test]
    fn ppd_evidence_survives_the_merge_into_an_ipp_snapshot() {
        use crate::capabilities::provenance::attribute;

        // What IPP answered: sizes and duplex, no finishing, no trays.
        let mut ipp = PrinterCapabilities::new();
        ipp.confidence = 0.6;
        ipp.supported_media_sizes = vec![MediaSize {
            name: "A4".to_string(),
            width_mm: 210,
            height_mm: 297,
            is_custom: false,
        }];
        ipp.record_attribute(
            attribute::MEDIA_SIZES,
            serde_json::json!(["A4"]),
            crate::capabilities::provenance::CapabilitySource::Ipp,
            0.9,
        );

        // What the model's PPD knows on top of that.
        let extractor = ppd_extractor::PpdCapabilityExtractor::new();
        let ppd = extractor
            .parse(
                "*PPD-Adobe: \"4.3\"\n*OpenUI *Staple: Boolean\n*Staple True: \"\"\n*CloseUI: *Staple\n*InputSlot Tray2/Tray 2: \"\"\n",
                None,
            )
            .expect("ppd parsed");

        ipp.merge(ppd.capabilities);

        assert!(ipp.stapling_supported);
        assert_eq!(ipp.input_trays.len(), 1);
        assert_eq!(
            ipp.attribute_source(attribute::FINISHING_OPTIONS),
            Some(crate::capabilities::provenance::CapabilitySource::Ppd)
        );
        // IPP still owns the size claim it answered itself.
        assert_eq!(
            ipp.attribute_source(attribute::MEDIA_SIZES),
            Some(crate::capabilities::provenance::CapabilitySource::Ipp)
        );
    }

}
