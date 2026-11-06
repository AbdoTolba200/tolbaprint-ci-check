// Evidence-based classification model
// Tracks the source and confidence of each piece of discovery information

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Hash)]
pub enum EvidenceSource {
    TcpProbe,
    IppGetAttributes,
    IppIdentifyAttributes,
    SnmpSysDescr,
    SnmpDeviceDescr,
    SnmpHrDeviceDescr,
    MdnsServiceType,
    MdnsTxtRecords,
    HttpBannerServer,
    HttpPageTitle,
    HttpPageContent,
    PjlIdentity,
    UPnPDevice,
    WsDiscovery,
    Bonjour,
    VendorLookup,
    ModelDatabase,
    DnsReverseQuery,
    ManualEntry,
    CachedEntry,
    Other(String),
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Evidence {
    pub source: String,  // Serializable version of EvidenceSource
    pub claim: String,   // What is being claimed
    pub confidence: i32, // 0-100
    pub weight: i32,     // How important is this evidence
    pub timestamp: i64,
    pub details: HashMap<String, String>,
}

impl Evidence {
    pub fn new(source: EvidenceSource, claim: String, confidence: i32, weight: i32) -> Self {
        Self {
            source: format!("{:?}", source),
            claim,
            confidence: confidence.clamp(0, 100),
            weight: weight.clamp(0, 100),
            timestamp: std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap_or_default()
                .as_secs() as i64,
            details: HashMap::new(),
        }
    }

    pub fn with_details(mut self, details: HashMap<String, String>) -> Self {
        self.details = details;
        self
    }

    pub fn score(&self) -> i32 {
        // Combined score: confidence * weight / 100
        (self.confidence * self.weight) / 100
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClassificationResult {
    pub device_class: String, // "Printer", "Multifunction", "NotPrinter", "Unknown"
    pub vendor: String,
    pub model: String,
    pub overall_confidence: i32, // 0-100
    pub evidence_summary: Vec<Evidence>,
    pub contradictions: Vec<String>,
    pub recommendation: String,
}

impl ClassificationResult {
    pub fn new() -> Self {
        Self {
            device_class: "Unknown".to_string(),
            vendor: String::new(),
            model: String::new(),
            overall_confidence: 0,
            evidence_summary: Vec::new(),
            contradictions: Vec::new(),
            recommendation: String::new(),
        }
    }

    pub fn calculate_overall_confidence(&mut self) {
        if self.evidence_summary.is_empty() {
            self.overall_confidence = 0;
            return;
        }

        let total_score: i32 = self.evidence_summary.iter().map(|e| e.score()).sum();
        // Each evidence score is normalized to 0..100 (confidence * weight / 100).
        let max_possible: i32 = self.evidence_summary.len() as i32 * 100;

        if max_possible == 0 {
            self.overall_confidence = 0;
        } else {
            self.overall_confidence = ((total_score * 100) / max_possible).clamp(0, 100);
        }
    }

    pub fn add_evidence(&mut self, evidence: Evidence) {
        self.evidence_summary.push(evidence);
        self.calculate_overall_confidence();
    }

    pub fn is_confidence_sufficient(&self, threshold: i32) -> bool {
        self.overall_confidence >= threshold
    }

    pub fn is_likely_false_positive(&self) -> bool {
        // Rule-based false positive detection
        if self.device_class == "NotPrinter" {
            return true;
        }

        if self.overall_confidence < 40 && self.evidence_summary.len() < 2 {
            return true;
        }

        // Check for contradictions that suggest this isn't a printer
        self.contradictions.iter().any(|c| {
            c.contains("Router")
                || c.contains("NAS")
                || c.contains("Switch")
                || c.contains("Camera")
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_evidence_scoring() {
        let evidence = Evidence::new(
            EvidenceSource::IppGetAttributes,
            "Printer detected".to_string(),
            85,
            90,
        );
        assert_eq!(evidence.score(), 76); // 85 * 90 / 100
    }

    #[test]
    fn test_overall_confidence_calculation() {
        let mut result = ClassificationResult::new();
        result.add_evidence(Evidence::new(
            EvidenceSource::TcpProbe,
            "Port 631 open".to_string(),
            70,
            50,
        ));
        result.add_evidence(Evidence::new(
            EvidenceSource::IppGetAttributes,
            "IPP response".to_string(),
            90,
            80,
        ));
        assert!(result.overall_confidence > 0);
        assert!(result.overall_confidence <= 100);
    }

    #[test]
    fn test_false_positive_detection() {
        let mut result = ClassificationResult::new();
        result.device_class = "NotPrinter".to_string();
        assert!(result.is_likely_false_positive());
    }
}
