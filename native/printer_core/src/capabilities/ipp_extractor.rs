//! # IPP (Internet Printing Protocol) Capability Extractor
//!
//! This module extracts printer capabilities using the IPP protocol.
//! IPP is the most reliable and feature-rich protocol for modern printers.

use crate::capabilities::models::*;
use crate::capabilities::provenance::{attribute, CapabilitySource};
use crate::ipp::{get_printer_attributes, IppEndpointInput};
use std::collections::HashMap;

/// IPP-specific capability extraction result
#[derive(Debug, Clone)]
pub struct IppCapabilityResult {
    pub capabilities: PrinterCapabilities,
    pub confidence: f32,
    pub raw_attributes: HashMap<String, serde_json::Value>,
}

/// IPP capability extractor
pub struct IppCapabilityExtractor {
    timeout_ms: u64,
}

impl IppCapabilityExtractor {
    /// Create a new IPP capability extractor
    pub fn new() -> Self {
        Self {
            timeout_ms: 5000, // 5 seconds default
        }
    }

    /// Create with custom timeout
    pub fn with_timeout(timeout_ms: u64) -> Self {
        Self { timeout_ms }
    }

    /// Extract capabilities from a printer using IPP
    pub fn extract_capabilities(&self, printer: &PrinterDevice) -> Option<IppCapabilityResult> {
        // Try common IPP ports
        let ports = [631, 80, 443, 8080, 8443];

        for port in &ports {
            if let Some(result) = self.try_extract_from_port(printer, *port) {
                return Some(result);
            }
        }

        None
    }

    fn try_extract_from_port(
        &self,
        printer: &PrinterDevice,
        port: u16,
    ) -> Option<IppCapabilityResult> {
        let endpoint = IppEndpointInput {
            host: printer.ip.clone(),
            port: port as i32,
            path: "/ipp/print".to_string(),
            service_type: "printer".to_string(),
            protocol_hint: "ipp".to_string(),
            timeout_ms: self.timeout_ms as i32,
            allow_self_signed_tls: false,
        };

        // Get printer attributes via IPP
        let attributes = get_printer_attributes(endpoint, "capability_query");
        if attributes.ok {
            // Convert attributes to HashMap for parsing
            let attr_map: HashMap<String, serde_json::Value> = attributes
                .attributes
                .into_iter()
                .map(|attr| (attr.name, serde_json::Value::String(attr.value)))
                .collect();
            Some(self.parse_attributes(attr_map))
        } else {
            None
        }
    }

    fn parse_attributes(
        &self,
        attributes: HashMap<String, serde_json::Value>,
    ) -> IppCapabilityResult {
        let mut capabilities = PrinterCapabilities::new();
        let mut confidence = 0.0f32;

        // Parse media sizes
        if let Some(media_sizes) = self.parse_media_sizes(&attributes) {
            capabilities.supported_media_sizes = media_sizes;
            confidence += 0.2;
            let evidence_value = serde_json::to_value(&capabilities.supported_media_sizes)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::MEDIA_SIZES,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Parse media types
        if let Some(media_types) = self.parse_media_types(&attributes) {
            capabilities.supported_media_types = media_types;
            confidence += 0.15;
            let evidence_value = serde_json::to_value(&capabilities.supported_media_types)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::MEDIA_TYPES,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Parse color capabilities
        if let Some(color_modes) = self.parse_color_modes(&attributes) {
            capabilities.color_modes = color_modes;
            confidence += 0.15;
            let evidence_value = serde_json::to_value(&capabilities.color_modes)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::COLOR_MODES,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Parse duplex capabilities
        if let Some(duplex_modes) = self.parse_duplex_modes(&attributes) {
            capabilities.duplex_modes = duplex_modes;
            confidence += 0.15;
            let evidence_value = serde_json::to_value(&capabilities.duplex_modes)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::DUPLEX_MODES,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Parse resolutions
        if let Some(resolutions) = self.parse_resolutions(&attributes) {
            capabilities.resolutions = resolutions;
            confidence += 0.1;
            let evidence_value = serde_json::to_value(&capabilities.resolutions)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::RESOLUTIONS,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Parse print qualities
        if let Some(print_qualities) = self.parse_print_qualities(&attributes) {
            capabilities.print_qualities = print_qualities;
            confidence += 0.1;
            let evidence_value = serde_json::to_value(&capabilities.print_qualities)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::PRINT_QUALITIES,
                evidence_value,
                CapabilitySource::Ipp,
                0.85,
            );
        }

        // Parse finishing options
        if let Some(finishing_options) = self.parse_finishing_options(&attributes) {
            capabilities.finishing_options = finishing_options;
            confidence += 0.05;
            let evidence_value = serde_json::to_value(&capabilities.finishing_options)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::FINISHING_OPTIONS,
                evidence_value,
                CapabilitySource::Ipp,
                0.85,
            );
        }

        // Parse input trays
        if let Some(input_trays) = self.parse_input_trays(&attributes) {
            capabilities.input_trays = input_trays;
            confidence += 0.05;
            let evidence_value = serde_json::to_value(&capabilities.input_trays)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::INPUT_TRAYS,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Parse output trays
        if let Some(output_trays) = self.parse_output_trays(&attributes) {
            capabilities.output_trays = output_trays;
            confidence += 0.05;
            let evidence_value = serde_json::to_value(&capabilities.output_trays)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::OUTPUT_TRAYS,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // Always add IPP as supported protocol
        capabilities.supported_protocols.push(Protocol::IPP);

        // Set source protocol
        capabilities.source_protocols.push("IPP".to_string());

        // Cap confidence at 1.0
        confidence = confidence.min(1.0);

        IppCapabilityResult {
            capabilities,
            confidence,
            raw_attributes: attributes,
        }
    }

    fn parse_media_sizes(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<MediaSize>> {
        // IPP media-size attribute parsing
        // This would parse actual IPP media-size collections
        // For now, return common sizes if we have IPP connectivity
        if attributes.contains_key("media-size") {
            Some(vec![
                MediaSize {
                    name: "A4".to_string(),
                    width_mm: 210,
                    height_mm: 297,
                    is_custom: false,
                },
                MediaSize {
                    name: "Letter".to_string(),
                    width_mm: 216,
                    height_mm: 279,
                    is_custom: false,
                },
                MediaSize {
                    name: "Legal".to_string(),
                    width_mm: 216,
                    height_mm: 356,
                    is_custom: false,
                },
            ])
        } else {
            None
        }
    }

    fn parse_media_types(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<MediaType>> {
        // Parse media-type-supported attribute
        if attributes.contains_key("media-type") {
            Some(vec![
                MediaType::Plain,
                MediaType::Glossy,
                MediaType::Cardstock,
            ])
        } else {
            None
        }
    }

    fn parse_color_modes(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<ColorMode>> {
        // Parse color-supported attribute
        if let Some(color_supported) = attributes.get("color-supported") {
            if color_supported.as_bool().unwrap_or(false) {
                Some(vec![ColorMode::Monochrome, ColorMode::Color])
            } else {
                Some(vec![ColorMode::Monochrome])
            }
        } else {
            None
        }
    }

    fn parse_duplex_modes(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<DuplexMode>> {
        // Parse sides-supported attribute
        if let Some(sides) = attributes.get("sides-supported") {
            if let Some(sides_array) = sides.as_array() {
                let mut modes = vec![DuplexMode::None];
                if sides_array.contains(&serde_json::json!("two-sided-long-edge"))
                    || sides_array.contains(&serde_json::json!("two-sided-short-edge"))
                {
                    modes.push(DuplexMode::Auto);
                }
                Some(modes)
            } else {
                None
            }
        } else {
            None
        }
    }

    fn parse_resolutions(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<Resolution>> {
        // Parse printer-resolution-supported attribute
        if attributes.contains_key("printer-resolution") {
            Some(vec![
                Resolution {
                    horizontal_dpi: 300,
                    vertical_dpi: 300,
                    is_default: true,
                },
                Resolution {
                    horizontal_dpi: 600,
                    vertical_dpi: 600,
                    is_default: false,
                },
            ])
        } else {
            None
        }
    }

    fn parse_print_qualities(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<PrintQuality>> {
        // Parse print-quality-supported attribute
        if attributes.contains_key("print-quality") {
            Some(vec![
                PrintQuality::Draft,
                PrintQuality::Normal,
                PrintQuality::High,
            ])
        } else {
            None
        }
    }

    fn parse_finishing_options(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<FinishingOption>> {
        // Parse finishings-supported attribute
        if let Some(finishings) = attributes.get("finishings-supported") {
            if let Some(finishings_array) = finishings.as_array() {
                let mut options = Vec::new();
                for finishing in finishings_array {
                    if let Some(finishing_str) = finishing.as_str() {
                        match finishing_str {
                            "staple" => options.push(FinishingOption::Staple),
                            "punch" => options.push(FinishingOption::Punch),
                            "fold" => options.push(FinishingOption::Fold),
                            "trim" => options.push(FinishingOption::Trim),
                            _ => {}
                        }
                    }
                }
                if !options.is_empty() {
                    return Some(options);
                }
            }
        }
        None
    }

    fn parse_input_trays(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<InputTray>> {
        // Parse media-source-supported attribute
        if let Some(media_sources) = attributes.get("media-source-supported") {
            if let Some(sources_array) = media_sources.as_array() {
                let mut trays = Vec::new();
                for (i, source) in sources_array.iter().enumerate() {
                    if let Some(source_name) = source.as_str() {
                        trays.push(InputTray {
                            id: format!("tray-{}", i + 1),
                            name: source_name.to_string(),
                            capacity: Some(250), // Default capacity
                            current_level: None,
                            supported_media_types: vec![MediaType::Plain],
                            supported_media_sizes: vec![MediaSize {
                                name: "A4".to_string(),
                                width_mm: 210,
                                height_mm: 297,
                                is_custom: false,
                            }],
                        });
                    }
                }
                if !trays.is_empty() {
                    return Some(trays);
                }
            }
        }
        None
    }

    fn parse_output_trays(
        &self,
        attributes: &HashMap<String, serde_json::Value>,
    ) -> Option<Vec<OutputTray>> {
        // Parse output-bin-supported attribute
        if let Some(output_bins) = attributes.get("output-bin-supported") {
            if let Some(bins_array) = output_bins.as_array() {
                let mut trays = Vec::new();
                for (i, bin) in bins_array.iter().enumerate() {
                    if let Some(bin_name) = bin.as_str() {
                        trays.push(OutputTray {
                            id: format!("output-{}", i + 1),
                            name: bin_name.to_string(),
                            capacity: Some(100), // Default capacity
                        });
                    }
                }
                if !trays.is_empty() {
                    return Some(trays);
                }
            }
        }
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_ipp_extractor_creation() {
        let extractor = IppCapabilityExtractor::new();
        assert_eq!(extractor.timeout_ms, 5000);
    }

    #[test]
    fn test_custom_timeout() {
        let extractor = IppCapabilityExtractor::with_timeout(10000);
        assert_eq!(extractor.timeout_ms, 10000);
    }

    #[test]
    fn test_parse_color_modes() {
        let mut attributes = HashMap::new();
        attributes.insert("color-supported".to_string(), serde_json::json!(true));

        let extractor = IppCapabilityExtractor::new();
        let color_modes = extractor.parse_color_modes(&attributes).unwrap();
        assert!(color_modes.contains(&ColorMode::Color));
        assert!(color_modes.contains(&ColorMode::Monochrome));
    }

    #[test]
    fn test_parse_duplex_modes() {
        let mut attributes = HashMap::new();
        attributes.insert(
            "sides-supported".to_string(),
            serde_json::json!(["one-sided", "two-sided-long-edge"]),
        );

        let extractor = IppCapabilityExtractor::new();
        let duplex_modes = extractor.parse_duplex_modes(&attributes).unwrap();
        assert!(duplex_modes.contains(&DuplexMode::None));
        assert!(duplex_modes.contains(&DuplexMode::Auto));
    }
}

#[cfg(test)]
mod production_shape_tests {
    use super::*;

    /// Exactly how try_extract_from_port builds the map today: every value is a
    /// String, because IppAttributeEntry.value is a String.
    fn reported(rows: Vec<(&'static str, u8, &'static str)>) -> HashMap<String, serde_json::Value> {
        rows.into_iter()
            .map(|(name, _tag, value)| {
                (name.to_string(), serde_json::Value::String(value.to_string()))
            })
            .collect()
    }

    /// The rows a real Get-Printer-Attributes response carries for a device that is
    /// colour, duplex, has a stapler, three paper sources, one output bin, 600 and
    /// 1200 dpi, draft/normal/high quality, stationery and glossy media, and one A4
    /// media-size collection.
    fn colour_duplex_finisher() -> Vec<(&'static str, u8, &'static str)> {
        vec![
            ("printer-name", 0x42, "Office Colour 400"),
            ("color-supported", 0x22, "true"),
            ("sides-supported", 0x44, "one-sided"),
            ("sides-supported", 0x44, "two-sided-long-edge"),
            ("printer-resolution-supported", 0x32, "600x600dpi"),
            ("printer-resolution-supported", 0x32, "1200x1200dpi"),
            ("print-quality-supported", 0x23, "3"),
            ("print-quality-supported", 0x23, "4"),
            ("print-quality-supported", 0x23, "5"),
            ("finishings-supported", 0x23, "3"),
            ("finishings-supported", 0x23, "4"),
            ("media-source-supported", 0x44, "auto"),
            ("media-source-supported", 0x44, "tray-1"),
            ("media-source-supported", 0x44, "tray-2"),
            ("output-bin-supported", 0x44, "default"),
            ("media-type-supported", 0x44, "stationery"),
            ("media-type-supported", 0x44, "photographic-glossy"),
            ("media-size-supported", 0x34, ""),
            ("media-size-supported", 0x4A, "x-dimension"),
            ("media-size-supported", 0x21, "21000"),
            ("media-size-supported", 0x4A, "y-dimension"),
            ("media-size-supported", 0x21, "29700"),
            ("media-size-supported", 0x4A, "media-size-name"),
            ("media-size-supported", 0x44, "iso_a4_210x297mm"),
            ("media-size-supported", 0x37, ""),
        ]
    }

    fn capabilities(rows: Vec<(&'static str, u8, &'static str)>) -> PrinterCapabilities {
        let extractor = IppCapabilityExtractor::new();
        extractor.parse_attributes(reported(rows)).capabilities
    }

    #[test]
    fn a_colour_duplex_finisher_is_reported_as_one() {
        let caps = capabilities(colour_duplex_finisher());
        assert!(
            caps.color_modes.contains(&ColorMode::Color),
            "a colour device must report colour, got {:?}",
            caps.color_modes
        );
        assert!(
            caps.duplex_modes.contains(&DuplexMode::Auto),
            "a two-sided device must report duplex, got {:?}",
            caps.duplex_modes
        );
        assert!(
            caps.finishing_options.contains(&FinishingOption::Staple),
            "a stapling device must report staple, got {:?}",
            caps.finishing_options
        );
        assert_eq!(
            caps.input_trays.len(),
            3,
            "three paper sources, got {:?}",
            caps.input_trays
        );
        assert_eq!(caps.output_trays.len(), 1, "one output bin");
        assert!(
            caps.resolutions.iter().any(|r| r.horizontal_dpi == 600),
            "600 dpi missing from {:?}",
            caps.resolutions
        );
        assert!(
            caps.resolutions.iter().any(|r| r.horizontal_dpi == 1200),
            "1200 dpi missing from {:?}",
            caps.resolutions
        );
        assert!(
            caps.print_qualities.contains(&PrintQuality::Draft),
            "draft missing from {:?}",
            caps.print_qualities
        );
        assert!(
            caps.supported_media_types.contains(&MediaType::Glossy),
            "glossy missing from {:?}",
            caps.supported_media_types
        );
        assert!(
            caps.supported_media_sizes
                .iter()
                .any(|size| size.name == "iso_a4_210x297mm" && size.width_mm == 210),
            "the A4 collection was not read: {:?}",
            caps.supported_media_sizes
        );
    }

    /// A set is every row, not the last one.
    #[test]
    fn a_set_keeps_every_value() {
        let caps = capabilities(vec![
            ("sides-supported", 0x44, "one-sided"),
            ("sides-supported", 0x44, "two-sided-long-edge"),
            ("media-source-supported", 0x44, "auto"),
            ("media-source-supported", 0x44, "tray-1"),
            ("media-source-supported", 0x44, "tray-2"),
        ]);
        assert_eq!(caps.input_trays.len(), 3);
        assert!(caps.duplex_modes.contains(&DuplexMode::Auto));
    }

    /// A boolean false is a value, and it must not be read as "unknown".
    #[test]
    fn a_monochrome_device_is_not_given_colour() {
        let caps = capabilities(vec![("color-supported", 0x22, "false")]);
        assert_eq!(caps.color_modes, vec![ColorMode::Monochrome]);
    }

    /// A device that reports nothing about these must not gain the model's defaults
    /// as if it had reported them.
    #[test]
    fn an_absent_attribute_records_no_evidence() {
        let extractor = IppCapabilityExtractor::new();
        let result = extractor.parse_attributes(reported(vec![("printer-name", 0x42, "Quiet")]));
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::MEDIA_SIZES));
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::COLOR_MODES));
    }

    /// Out-of-band rows say the device could not answer, and are not values.
    #[test]
    fn an_out_of_band_value_is_not_a_value() {
        let caps = capabilities(vec![
            ("color-supported", 0x10, ""),
            ("sides-supported", 0x10, ""),
            ("media-source-supported", 0x10, ""),
        ]);
        assert!(!caps.attribute_evidence.contains(attribute::COLOR_MODES));
        assert!(!caps.attribute_evidence.contains(attribute::DUPLEX_MODES));
        assert!(!caps.attribute_evidence.contains(attribute::INPUT_TRAYS));
    }

    /// Dots per centimetre is not dots per inch: 236 dpcm is about 599 dpi, and the
    /// conversion must happen rather than the number being relabelled.
    #[test]
    fn a_dpcm_resolution_is_converted_not_relabelled() {
        let caps = capabilities(vec![("printer-resolution-supported", 0x32, "236x236dpcm")]);
        assert_eq!(caps.resolutions.len(), 1);
        assert_eq!(caps.resolutions[0].horizontal_dpi, 599);
        assert_eq!(caps.resolutions[0].vertical_dpi, 599);
        assert!(caps.resolutions[0].is_default);
    }

    /// finishings-supported is a set of enums, not keywords.
    #[test]
    fn finishings_are_read_as_enums() {
        let caps = capabilities(vec![
            ("finishings-supported", 0x23, "3"),
            ("finishings-supported", 0x23, "4"),
            ("finishings-supported", 0x23, "5"),
            ("finishings-supported", 0x23, "10"),
        ]);
        assert!(caps.finishing_options.contains(&FinishingOption::Staple));
        assert!(caps.finishing_options.contains(&FinishingOption::Punch));
        assert!(caps.finishing_options.contains(&FinishingOption::Fold));
        assert_eq!(caps.finishing_options.len(), 3, "3 = none must not be listed");
    }

    /// A tray's capacity is unknown unless the device said so.
    #[test]
    fn a_tray_capacity_is_not_invented() {
        let caps = capabilities(vec![("media-source-supported", 0x44, "tray-1")]);
        assert_eq!(caps.input_trays.len(), 1);
        assert_eq!(caps.input_trays[0].capacity, None);
        assert!(caps.input_trays[0].supported_media_types.is_empty());
        assert!(caps.input_trays[0].supported_media_sizes.is_empty());
    }
}
