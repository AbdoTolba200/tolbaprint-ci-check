// Confidence scoring engine
//
// NOT WIRED INTO THE RUNNING PATH. Verified 2026-12-02.
//
// This module is declared in `discovery/mod.rs` and therefore compiled, but nothing calls it:
// `lib.rs` imports only adaptive_probe, network_scanner, port_prober and protocol_detector from
// `discovery`, and no other module in this crate references `confidence_scorer` or
// `ConfidenceScoreResult`. It is unreachable from the JNI surface.
//
// The printer identification the app actually executes is Kotlin:
// app/src/main/java/com/mtolba/printerhubpro/core/DiscoveryFingerprint.kt, called from
// app/src/main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt (probe).
//
// Kept in place rather than deleted because removing it is the owner's call, not a decision to
// make silently. If Rust-side scoring is ever needed, it belongs inside the existing Kotlin
// verdict rather than as a second classifier beside it.

use super::evidence_model::{ClassificationResult, Evidence};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ConfidenceScoreResult {
    pub overall_score: i32,
    pub vendor_confidence: i32,
    pub model_confidence: i32,
    pub class_confidence: i32,
    pub is_reliable: bool,
    pub recommendation: String,
}

pub struct ConfidenceScorer;

impl ConfidenceScorer {
    /// Score a classification result
    pub fn score_classification(result: &ClassificationResult) -> ConfidenceScoreResult {
        let overall_score = result.overall_confidence;
        let is_reliable = overall_score >= 60;

        let vendor_confidence = Self::calculate_vendor_confidence(&result.evidence_summary);
        let model_confidence = Self::calculate_model_confidence(&result.evidence_summary);
        let class_confidence = Self::calculate_class_confidence(&result.evidence_summary);

        let recommendation = Self::generate_recommendation(
            overall_score,
            &result.device_class,
            vendor_confidence,
            model_confidence,
        );

        ConfidenceScoreResult {
            overall_score,
            vendor_confidence,
            model_confidence,
            class_confidence,
            is_reliable,
            recommendation,
        }
    }

    fn calculate_vendor_confidence(evidence: &[Evidence]) -> i32 {
        evidence
            .iter()
            .filter(|e| {
                e.source.contains("Snmp")
                    || e.source.contains("Mdns")
                    || e.source.contains("Http")
                    || e.source.contains("VendorLookup")
                    || e.source.contains("ModelDatabase")
            })
            .map(|e| e.score())
            .max()
            .unwrap_or(0)
            .clamp(0, 100)
    }

    fn calculate_model_confidence(evidence: &[Evidence]) -> i32 {
        evidence
            .iter()
            .filter(|e| {
                e.source.contains("Snmp")
                    || e.source.contains("IppIdentify")
                    || e.source.contains("Mdns")
            })
            .map(|e| e.score())
            .max()
            .unwrap_or(0)
            .clamp(0, 100)
    }

    fn calculate_class_confidence(evidence: &[Evidence]) -> i32 {
        evidence
            .iter()
            .filter(|e| {
                e.source.contains("IppGet")
                    || e.source.contains("IppIdentify")
                    || e.source.contains("Snmp")
                    || e.source.contains("TcpProbe")
            })
            .map(|e| e.score())
            .sum::<i32>()
            .min(100)
    }

    fn generate_recommendation(
        overall_score: i32,
        device_class: &str,
        vendor_conf: i32,
        model_conf: i32,
    ) -> String {
        match (overall_score, device_class) {
            (85.., "Printer") => {
                "High confidence: This is very likely a printer. Safe to use.".to_string()
            }
            (60..85, "Printer") => {
                format!(
                    "Moderate confidence: Likely a printer. Vendor: {}%, Model: {}%",
                    vendor_conf, model_conf
                )
            }
            (40..60, _) => {
                "Low confidence: Device detected but identification uncertain. May not be a printer.".to_string()
            }
            (.., "NotPrinter") => {
                "High confidence: This is NOT a printer. Do not attempt to print.".to_string()
            }
            _ => {
                "Uncertain: Cannot reliably identify device. More information needed.".to_string()
            }
        }
    }

    /// Detect common false positives
    pub fn detect_false_positive(
        _host: &str,
        open_ports: &[i32],
        evidence: &[Evidence],
    ) -> Option<String> {
        // Common router/switch/NAS signatures
        let suspicious_patterns = vec![
            (
                "Router",
                vec!["gateway", "upstream", "network", "dhcp", "vpn"],
            ),
            ("NAS", vec!["storage", "nas", "nas4free", "unraid", "plex"]),
            ("Switch", vec!["ethernet", "vlan", "switch", "managed"]),
            (
                "DVR/NVR",
                vec!["recording", "camera", "surveillance", "h264"],
            ),
            ("Windows", vec!["windows", "microsoft", "wsl", "hyper-v"]),
        ];

        for (device_type, keywords) in suspicious_patterns {
            for evidence_item in evidence {
                for keyword in &keywords {
                    if evidence_item.claim.to_lowercase().contains(keyword) {
                        return Some(format!("Likely {}: {}", device_type, evidence_item.claim));
                    }
                }
            }
        }

        // If only web port is open and no printer-specific protocol evidence
        if open_ports == &[80] || open_ports == &[443] || open_ports == &[80, 443] {
            let has_printer_protocol = evidence.iter().any(|e| {
                e.source.contains("Ipp")
                    || e.source.contains("Snmp")
                    || e.source.contains("Mdns") && e.claim.to_lowercase().contains("print")
            });
            if !has_printer_protocol {
                return Some("Web server only - insufficient evidence of printer".to_string());
            }
        }

        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_high_confidence_recommendation() {
        let rec = ConfidenceScorer::generate_recommendation(85, "Printer", 90, 85);
        assert!(rec.contains("High confidence"));
    }

    #[test]
    fn test_low_confidence_recommendation() {
        let rec = ConfidenceScorer::generate_recommendation(45, "Unknown", 30, 20);
        assert!(rec.contains("Low confidence"));
    }

    #[test]
    fn test_false_positive_web_only() {
        let fp = ConfidenceScorer::detect_false_positive("192.168.1.1", &[80], &[]);
        assert!(fp.is_some());
    }
}
