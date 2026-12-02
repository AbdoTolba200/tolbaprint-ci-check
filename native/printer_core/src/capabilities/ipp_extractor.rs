//! # IPP (Internet Printing Protocol) Capability Extractor
//!
//! This module extracts printer capabilities using the IPP protocol.
//! IPP is the most reliable and feature-rich protocol for modern printers.
//!
//! Values are read by their IPP value tag, never guessed from their text: a boolean is
//! tag 0x22, a set is repeated rows sharing a tag, a range is 0x33, a resolution is
//! 0x32, a collection is 0x34 .. 0x37 with member names in 0x4A. Reading them as
//! strings is what made this module report the model's defaults for every printer:
//! `as_bool()` and `as_array()` are always `None` on a string, so every structured
//! attribute came back empty and the defaults in `PrinterCapabilities` stood in for
//! values the device had actually sent.

use crate::capabilities::models::*;
use crate::capabilities::provenance::{attribute, CapabilitySource};
use crate::ipp::{get_printer_attributes, IppAttributeEntry, IppEndpointInput};
use std::collections::HashMap;

// IPP value tags (RFC 8011 4.5). Repeated here deliberately: ipp.rs keeps its
// constants private, and the tags this extractor understands are part of its contract.
const TAG_INTEGER: u8 = 0x21;
const TAG_BOOLEAN: u8 = 0x22;
const TAG_ENUM: u8 = 0x23;
const TAG_RESOLUTION: u8 = 0x32;
const TAG_RANGE: u8 = 0x33;
const TAG_BEGIN_COLLECTION: u8 = 0x34;
const TAG_END_COLLECTION: u8 = 0x37;
const TAG_MEMBER_ATTR_NAME: u8 = 0x4A;

/// One attribute exactly as the printer reported it, value tag kept.
#[derive(Debug, Clone, PartialEq)]
pub struct ReportedAttribute {
    pub name: String,
    pub tag: u8,
    pub value: String,
    pub group: String,
}

impl ReportedAttribute {
    /// Out-of-band values (0x10..0x17) carry no payload: 'unsupported', 'unknown',
    /// 'no-value' and friends. They say the device could not answer, and they must
    /// never be read as a value.
    fn is_out_of_band(&self) -> bool {
        (0x10..=0x17).contains(&self.tag)
    }

    fn is_text(&self) -> bool {
        matches!(self.tag, 0x41 | 0x42 | 0x44 | 0x45 | 0x47 | 0x48 | 0x49 | 0x30)
    }

    fn integer(&self) -> Option<i64> {
        if self.tag == TAG_INTEGER || self.tag == TAG_ENUM {
            self.value.trim().parse::<i64>().ok()
        } else {
            None
        }
    }
}

/// The attributes of one IPP response, in the order the device sent them, repeats
/// kept. A `HashMap` collected from repeated names keeps only the last value, which
/// is how `media-supported` and `sides-supported` used to lose everything but one.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ReportedAttributes {
    attributes: Vec<ReportedAttribute>,
}

impl ReportedAttributes {
    pub fn from_entries(entries: &[IppAttributeEntry]) -> Self {
        let attributes = entries
            .iter()
            .filter(|entry| !entry.name.is_empty() && entry.name != "(unnamed)")
            .map(|entry| ReportedAttribute {
                name: entry.name.clone(),
                tag: parse_value_tag(&entry.value_tag),
                value: entry.value.clone(),
                group: entry.group.clone(),
            })
            .collect();
        Self { attributes }
    }

    pub fn len(&self) -> usize {
        self.attributes.len()
    }

    pub fn is_empty(&self) -> bool {
        self.attributes.is_empty()
    }

    /// Every row with this name, including collection markers and out-of-band values,
    /// in wire order. Needed by collection readers; ordinary readers use `all`.
    pub fn rows(&self, name: &str) -> Vec<&ReportedAttribute> {
        self.attributes
            .iter()
            .filter(|a| a.name.eq_ignore_ascii_case(name))
            .collect()
    }

    /// Every usable value for this name. Out-of-band rows are dropped: a device that
    /// answered 'unsupported' did not answer.
    pub fn all(&self, name: &str) -> Vec<&ReportedAttribute> {
        self.rows(name)
            .into_iter()
            .filter(|a| !a.is_out_of_band())
            .collect()
    }

    pub fn has(&self, name: &str) -> bool {
        !self.all(name).is_empty()
    }

    /// Keyword/text values, one per row. A set keeps all of them.
    pub fn keywords(&self, name: &str) -> Vec<String> {
        self.all(name)
            .into_iter()
            .filter(|a| a.is_text())
            .map(|a| a.value.trim().to_string())
            .filter(|value| !value.is_empty())
            .collect()
    }

    pub fn integers(&self, name: &str) -> Vec<i64> {
        self.all(name).into_iter().filter_map(|a| a.integer()).collect()
    }

    pub fn boolean(&self, name: &str) -> Option<bool> {
        self.all(name)
            .into_iter()
            .find(|a| a.tag == TAG_BOOLEAN)
            .and_then(|a| match a.value.trim().to_ascii_lowercase().as_str() {
                "true" | "1" => Some(true),
                "false" | "0" => Some(false),
                _ => None,
            })
    }

    pub fn range(&self, name: &str) -> Option<(i64, i64)> {
        self.all(name)
            .into_iter()
            .find(|a| a.tag == TAG_RANGE)
            .and_then(|a| {
                let (low, high) = a.value.split_once('-')?;
                Some((low.trim().parse().ok()?, high.trim().parse().ok()?))
            })
    }

    /// Resolutions as (x, y, units) with the units field kept: 3 is dots per inch,
    /// 4 is dots per centimetre. Treating 236 dpcm as 236 dpi is the failure this
    /// keeps visible instead of smoothing over.
    pub fn resolutions(&self, name: &str) -> Vec<(u32, u32, u8)> {
        self.all(name)
            .into_iter()
            .filter(|a| a.tag == TAG_RESOLUTION)
            .filter_map(|a| parse_resolution_value(&a.value))
            .collect()
    }
}

/// The PIN answer for one response, as one function so the extractor and the
/// get_printer_attributes result cannot answer it two different ways.
pub fn job_password_support(attributes: &ReportedAttributes) -> JobPasswordSupport {
    if let Some((_low, high)) = attributes.range("job-password-length-supported") {
        return classify_pin_limit(high);
    }
    let Some(reported) = attributes.all("job-password-supported").into_iter().next() else {
        return JobPasswordSupport::NotReported;
    };
    if let Some(limit) = reported.integer() {
        return classify_pin_limit(limit);
    }
    // textWithoutLanguage and nameWithoutLanguage only. A keyword that happens to be
    // three characters long is not a claim that three-character PINs are accepted.
    if matches!(reported.tag, 0x41 | 0x42) {
        let characters = reported.value.trim().chars().count();
        if characters > 0 {
            return JobPasswordSupport::UpTo(characters as u32);
        }
    }
    JobPasswordSupport::NotReported
}

/// The deferral keywords a device accepts, in wire order, read by their keyword tag.
/// Empty when the device reported none or answered out of band.
pub fn job_hold_until_supported(attributes: &ReportedAttributes) -> Vec<String> {
    attributes.keywords("job-hold-until-supported")
}

/// Zero is a stated limit, not an absence: the device supports PINs and will not take
/// one. A negative or unreadable number is not a limit at all.
fn classify_pin_limit(limit: i64) -> JobPasswordSupport {
    if limit < 0 {
        JobPasswordSupport::NotReported
    } else if limit == 0 {
        JobPasswordSupport::Disabled
    } else {
        JobPasswordSupport::UpTo(limit as u32)
    }
}

fn parse_value_tag(raw: &str) -> u8 {
    let trimmed = raw.trim();
    let hex = trimmed
        .strip_prefix("0x")
        .or_else(|| trimmed.strip_prefix("0X"))
        .unwrap_or(trimmed);
    u8::from_str_radix(hex, 16).unwrap_or(0)
}

/// "600x600dpi" / "236x236dpcm" as written by the IPP parser.
fn parse_resolution_value(raw: &str) -> Option<(u32, u32, u8)> {
    let text = raw.trim().to_ascii_lowercase();
    let (dimensions, units) = if let Some(rest) = text.strip_suffix("dpcm") {
        (rest, 4u8)
    } else if let Some(rest) = text.strip_suffix("dpi") {
        (rest, 3u8)
    } else {
        (text.as_str(), 3u8)
    };
    let (x, y) = dimensions.split_once('x')?;
    Some((x.trim().parse().ok()?, y.trim().parse().ok()?, units))
}

/// Convert a resolution to dots per inch, keeping the reported value when it is
/// already dpi. A dpcm value almost never converts exactly, so the result is rounded to
/// the nearest whole dpi, never truncated: 118 dpcm is 299.72 dpi and must read as 300,
/// because truncation would report 299 for a 300 dpi printer and nothing downstream
/// could tell the difference. 236 dpcm is 599.44 and rounds down to 599. The original
/// units are lost in the conversion, so a caller that must show the device's own words
/// reads the attribute, not this.
fn to_dpi(value: u32, units: u8) -> u32 {
    if units == 4 {
        ((value as f64) * 2.54).round() as u32
    } else {
        value
    }
}

/// IPP-specific capability extraction result
#[derive(Debug, Clone)]
pub struct IppCapabilityResult {
    pub capabilities: PrinterCapabilities,
    pub confidence: f32,
    /// Every reported attribute as name to value, kept for diagnostics. Repeats are
    /// joined with a comma so a set is still visible here.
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
            Some(self.parse_attributes(ReportedAttributes::from_entries(&attributes.attributes)))
        } else {
            None
        }
    }

    fn parse_attributes(&self, attributes: ReportedAttributes) -> IppCapabilityResult {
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

        // Spec 43 secure print: what the device said about PIN support, kept as one of
        // three states. Offering a PIN field or refusing a PIN is the print pipeline's
        // decision; this records the report and nothing more.
        capabilities.job_password_support = self.parse_job_password_support(&attributes);
        if capabilities.job_password_support != JobPasswordSupport::NotReported {
            let evidence_value = serde_json::to_value(capabilities.job_password_support)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::JOB_PASSWORD_SUPPORT,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // PWG 5100.11 job-hold-until-supported: the keywords the device accepts for a
        // deferred job. The list is what it sent; whether a particular hold is offered
        // is the print pipeline's decision.
        capabilities.job_hold_until_supported = job_hold_until_supported(&attributes);
        if !capabilities.job_hold_until_supported.is_empty() {
            let evidence_value = serde_json::to_value(&capabilities.job_hold_until_supported)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::JOB_HOLD_UNTIL,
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
            raw_attributes: raw_attribute_map(&attributes),
        }
    }


    /// PWG 5100.11 states the PIN limits with two attributes.
    /// `job-password-length-supported` is a rangeOfInteger of accepted character counts;
    /// `job-password-supported` is the set of accepted characters, and for a device that
    /// reports only that one, the length of the set is the only limit it has stated.
    /// Prefer the explicit range, fall back to the set, and when neither says anything
    /// usable the device told us nothing: the state stays NotReported. No limit is
    /// invented, and nothing is clamped to a remembered maximum.
    fn parse_job_password_support(&self, attributes: &ReportedAttributes) -> JobPasswordSupport {
        job_password_support(attributes)
    }

    /// `media-size-supported` is a set of collections: 0x34 begins one, 0x4A names a
    /// member, the member's own tag carries its value, 0x37 ends it. Dimensions are in
    /// hundredths of a millimetre (RFC 8011 5.2.4).
    fn parse_media_sizes(&self, attributes: &ReportedAttributes) -> Option<Vec<MediaSize>> {
        let mut sizes: Vec<MediaSize> = Vec::new();
        let mut current: Option<MediaSize> = None;
        let mut member = String::new();
        let mut named = false;

        for row in attributes.rows("media-size-supported") {
            match row.tag {
                TAG_BEGIN_COLLECTION => {
                    current = Some(MediaSize {
                        name: String::new(),
                        width_mm: 0,
                        height_mm: 0,
                        is_custom: true,
                    });
                    member.clear();
                    named = false;
                }
                TAG_END_COLLECTION => {
                    if let Some(size) = current.take() {
                        if size.width_mm > 0 && size.height_mm > 0 {
                            let mut size = size;
                            if !named {
                                size.name = format!("{}x{}mm", size.width_mm, size.height_mm);
                            }
                            if !sizes.contains(&size) {
                                sizes.push(size);
                            }
                        }
                    }
                }
                TAG_MEMBER_ATTR_NAME => {
                    member = row.value.trim().to_ascii_lowercase();
                }
                _ => {
                    if let Some(size) = current.as_mut() {
                        match member.as_str() {
                            "x-dimension" => {
                                if let Some(value) = row.integer() {
                                    if value > 0 {
                                        size.width_mm = (value / 100) as u32;
                                    }
                                }
                            }
                            "y-dimension" => {
                                if let Some(value) = row.integer() {
                                    if value > 0 {
                                        size.height_mm = (value / 100) as u32;
                                    }
                                }
                            }
                            "media-size-name" => {
                                let name = row.value.trim();
                                if !name.is_empty() {
                                    size.name = name.to_string();
                                    size.is_custom = false;
                                    named = true;
                                }
                            }
                            _ => {}
                        }
                    }
                }
            }
        }

        if sizes.is_empty() {
            None
        } else {
            Some(sizes)
        }
    }

    fn parse_media_types(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<MediaType>> {
        let mut types: Vec<MediaType> = Vec::new();
        for keyword in attributes.keywords("media-type-supported") {
            let media_type = match keyword.to_ascii_lowercase().as_str() {
                "stationery" | "stationery-letterhead" | "stationery-preprinted"
                | "stationery-prepunched" | "stationery-colored" => MediaType::Plain,
                "photographic-glossy" | "photographic-high-gloss" => MediaType::Glossy,
                "photographic-matte" | "photographic-satin" => MediaType::Matte,
                "photographic" => MediaType::Photo,
                "cardstock" | "stationery-heavyweight" => MediaType::Cardstock,
                "transparency" => MediaType::Transparency,
                "envelope" => MediaType::Envelope,
                "labels" => MediaType::Labels,
                other => MediaType::Custom(other.to_string()),
            };
            if !types.contains(&media_type) {
                types.push(media_type);
            }
        }
        if types.is_empty() {
            None
        } else {
            Some(types)
        }
    }

    fn parse_color_modes(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<ColorMode>> {
        // print-color-mode-supported is the modern, unambiguous answer.
        let modes = attributes.keywords("print-color-mode-supported");
        if !modes.is_empty() {
            let mut out = Vec::new();
            if modes.iter().any(|m| m.eq_ignore_ascii_case("monochrome")) {
                out.push(ColorMode::Monochrome);
            }
            if modes.iter().any(|m| m.eq_ignore_ascii_case("color")) {
                out.push(ColorMode::Color);
            }
            if !out.is_empty() {
                return Some(out);
            }
        }
        // color-supported is a boolean, and it is read as one.
        match attributes.boolean("color-supported") {
            Some(true) => Some(vec![ColorMode::Monochrome, ColorMode::Color]),
            Some(false) => Some(vec![ColorMode::Monochrome]),
            None => None,
        }
    }

    fn parse_duplex_modes(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<DuplexMode>> {
        let sides = attributes.keywords("sides-supported");
        if sides.is_empty() {
            return None;
        }
        let mut modes = vec![DuplexMode::None];
        if sides
            .iter()
            .any(|side| side.to_ascii_lowercase().starts_with("two-sided"))
        {
            modes.push(DuplexMode::Auto);
        }
        Some(modes)
    }

    fn parse_resolutions(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<Resolution>> {
        let reported = attributes.resolutions("printer-resolution-supported");
        if reported.is_empty() {
            return None;
        }
        let mut out: Vec<Resolution> = Vec::new();
        for (index, (x, y, units)) in reported.into_iter().enumerate() {
            let resolution = Resolution {
                horizontal_dpi: to_dpi(x, units),
                vertical_dpi: to_dpi(y, units),
                is_default: index == 0,
            };
            if !out.contains(&resolution) {
                out.push(resolution);
            }
        }
        if out.is_empty() {
            None
        } else {
            Some(out)
        }
    }

    fn parse_print_qualities(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<PrintQuality>> {
        let mut out: Vec<PrintQuality> = Vec::new();
        for value in attributes.integers("print-quality-supported") {
            let quality = match value {
                3 => PrintQuality::Draft,
                4 => PrintQuality::Normal,
                5 => PrintQuality::High,
                6 => PrintQuality::Photo,
                other => PrintQuality::Custom(other.to_string()),
            };
            if !out.contains(&quality) {
                out.push(quality);
            }
        }
        if out.is_empty() {
            None
        } else {
            Some(out)
        }
    }

    fn parse_finishing_options(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<FinishingOption>> {
        // finishings-supported is a set of enums (RFC 8011 5.2.6), not keywords.
        let mut out: Vec<FinishingOption> = Vec::new();
        for value in attributes.integers("finishings-supported") {
            let option = match value {
                3 => continue, // none: no finishing to report
                4 | 20..=27 => FinishingOption::Staple,
                5 | 50..=59 => FinishingOption::Punch,
                10 | 60..=69 => FinishingOption::Fold,
                11 | 70..=79 => FinishingOption::Trim,
                8 => FinishingOption::SaddleStitch,
                13 => FinishingOption::Booklet,
                _ => continue,
            };
            if !out.contains(&option) {
                out.push(option);
            }
        }
        if out.is_empty() {
            None
        } else {
            Some(out)
        }
    }

    fn parse_input_trays(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<InputTray>> {
        let sources = attributes.keywords("media-source-supported");
        if sources.is_empty() {
            return None;
        }
        let trays = sources
            .into_iter()
            .enumerate()
            .map(|(index, source)| InputTray {
                id: format!("tray-{}", index + 1),
                name: source,
                // The device did not say. A guessed capacity is a number the app would
                // then show as if the printer had reported it.
                capacity: None,
                current_level: None,
                supported_media_types: Vec::new(),
                supported_media_sizes: Vec::new(),
            })
            .collect::<Vec<_>>();
        if trays.is_empty() {
            None
        } else {
            Some(trays)
        }
    }

    fn parse_output_trays(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<OutputTray>> {
        let bins = attributes.keywords("output-bin-supported");
        if bins.is_empty() {
            return None;
        }
        let trays = bins
            .into_iter()
            .enumerate()
            .map(|(index, bin)| OutputTray {
                id: format!("output-{}", index + 1),
                name: bin,
                capacity: None,
            })
            .collect::<Vec<_>>();
        if trays.is_empty() {
            None
        } else {
            Some(trays)
        }
    }
}

impl Default for IppCapabilityExtractor {
    fn default() -> Self {
        Self::new()
    }
}

/// Diagnostics view: one entry per attribute name, repeats joined with a comma so a
/// set stays visible in the JSON the app logs.
fn raw_attribute_map(attributes: &ReportedAttributes) -> HashMap<String, serde_json::Value> {
    let mut map: HashMap<String, serde_json::Value> = HashMap::new();
    let mut order: Vec<String> = Vec::new();
    for row in &attributes.attributes {
        if row.is_out_of_band() {
            continue;
        }
        if !map.contains_key(&row.name) {
            order.push(row.name.clone());
            map.insert(row.name.clone(), serde_json::Value::String(String::new()));
        }
    }
    for name in order {
        let joined = attributes
            .all(&name)
            .into_iter()
            .map(|row| row.value.trim().to_string())
            .filter(|value| !value.is_empty())
            .collect::<Vec<_>>()
            .join(",");
        if !joined.is_empty() {
            map.insert(name, serde_json::Value::String(joined));
        }
    }
    map
}

#[cfg(test)]
mod production_shape_tests {
    use super::*;

    /// Exactly how the parser hands the response over: one entry per value, its IPP
    /// value tag kept, repeats in wire order.
    fn reported(rows: Vec<(&'static str, u8, &'static str)>) -> ReportedAttributes {
        let entries: Vec<IppAttributeEntry> = rows
            .into_iter()
            .map(|(name, tag, value)| IppAttributeEntry {
                group: "printer-attributes".to_string(),
                name: name.to_string(),
                value: value.to_string(),
                value_tag: format!("0x{tag:02X}"),
            })
            .collect();
        ReportedAttributes::from_entries(&entries)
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

    /// 118 dpcm is 299.72 dpi, so a truncating conversion reports 299 for a 300 dpi
    /// printer. 236 dpcm is 599.44 and rounds down. The two together pin rounding in
    /// both directions, which a value that divides evenly would not.
    #[test]
    fn a_dpcm_value_that_does_not_divide_evenly_rounds_to_the_nearest() {
        let caps = capabilities(vec![("printer-resolution-supported", 0x32, "118x118dpcm")]);
        assert_eq!(caps.resolutions.len(), 1);
        assert_eq!(caps.resolutions[0].horizontal_dpi, 300);
        assert_eq!(caps.resolutions[0].vertical_dpi, 300);
        let caps = capabilities(vec![("printer-resolution-supported", 0x32, "236x236dpcm")]);
        assert_eq!(caps.resolutions[0].horizontal_dpi, 599);
        assert_eq!(caps.resolutions[0].vertical_dpi, 599);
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

#[cfg(test)]
mod job_password_tests {
    use super::*;

    /// Production-shaped: one entry per value, its IPP value tag kept, exactly what
    /// try_extract_from_port hands to parse_attributes.
    fn extract(rows: Vec<(&'static str, u8, &'static str)>) -> IppCapabilityResult {
        let entries: Vec<IppAttributeEntry> = rows
            .into_iter()
            .map(|(name, tag, value)| IppAttributeEntry {
                group: "printer-attributes".to_string(),
                name: name.to_string(),
                value: value.to_string(),
                value_tag: format!("0x{tag:02X}"),
            })
            .collect();
        IppCapabilityExtractor::new().parse_attributes(ReportedAttributes::from_entries(&entries))
    }

    /// A device that never mentions PIN support did not report it. That is not the same
    /// as reporting zero, and neither is permission to offer a PIN.
    #[test]
    fn an_absent_attribute_is_not_reported() {
        let result = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert_eq!(
            result.capabilities.job_password_support,
            JobPasswordSupport::NotReported
        );
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::JOB_PASSWORD_SUPPORT));
    }

    /// Zero is a stated limit, not an absence: the model supports PINs and this device
    /// will not take one.
    #[test]
    fn zero_is_disabled_and_not_the_same_thing_as_absent() {
        let result = extract(vec![("job-password-supported", 0x21, "0")]);
        let support = result.capabilities.job_password_support;
        assert_eq!(support, JobPasswordSupport::Disabled);
        assert_ne!(support, JobPasswordSupport::NotReported);
        assert!(!support.may_offer_pin());
        assert_eq!(support.max_pin_length(), None);
        assert!(result
            .capabilities
            .attribute_evidence
            .contains(attribute::JOB_PASSWORD_SUPPORT));
    }

    /// A reported limit is kept as the limit it is.
    #[test]
    fn a_reported_limit_is_kept() {
        let result = extract(vec![("job-password-supported", 0x21, "8")]);
        let support = result.capabilities.job_password_support;
        assert_eq!(support, JobPasswordSupport::UpTo(8));
        assert_eq!(support.max_pin_length(), Some(8));
        assert!(support.may_offer_pin());
    }

    /// job-password-length-supported is the explicit character range and wins when the
    /// device states both.
    #[test]
    fn the_length_range_is_preferred_over_the_character_set() {
        let result = extract(vec![
            ("job-password-length-supported", 0x33, "4-12"),
            ("job-password-supported", 0x41, "0123456789"),
        ]);
        assert_eq!(
            result.capabilities.job_password_support,
            JobPasswordSupport::UpTo(12)
        );
    }

    /// A device that states only the set of accepted characters has stated its limit:
    /// the set is ten characters long.
    #[test]
    fn a_character_set_is_its_own_limit() {
        let result = extract(vec![("job-password-supported", 0x41, "0123456789")]);
        assert_eq!(
            result.capabilities.job_password_support,
            JobPasswordSupport::UpTo(10)
        );
    }

    /// The out-of-band 'unsupported' value is not a limit, and must not read as zero.
    #[test]
    fn an_out_of_band_value_is_not_a_limit() {
        let result = extract(vec![("job-password-supported", 0x13, "")]);
        assert_eq!(
            result.capabilities.job_password_support,
            JobPasswordSupport::NotReported
        );
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::JOB_PASSWORD_SUPPORT));
    }

    /// A value we cannot read is an absence, not a zero and not a guess.
    #[test]
    fn a_value_we_cannot_read_is_absent_not_zero() {
        for (tag, raw) in [(0x44u8, "abc"), (0x21, "-1"), (0x21, "12.5"), (0x41, "  ")] {
            let result = extract(vec![("job-password-supported", tag, raw)]);
            assert_eq!(
                result.capabilities.job_password_support,
                JobPasswordSupport::NotReported,
                "tag {tag:#04x} value {raw:?}"
            );
        }
    }

    /// No remembered maximum stands in for what the device said.
    #[test]
    fn a_limit_above_the_usual_maximum_is_kept_as_reported() {
        let result = extract(vec![("job-password-supported", 0x21, "300")]);
        assert_eq!(
            result.capabilities.job_password_support,
            JobPasswordSupport::UpTo(300)
        );
    }

    /// job-hold-until-supported is the device's own list of deferral keywords.
    #[test]
    fn hold_until_keywords_are_reported_in_the_order_sent() {
        let result = extract(vec![
            ("job-hold-until-supported", 0x44, "indefinite"),
            ("job-hold-until-supported", 0x44, "day-time"),
            ("job-hold-until-supported", 0x44, "weekend"),
        ]);
        assert_eq!(
            result.capabilities.job_hold_until_supported,
            vec![
                "indefinite".to_string(),
                "day-time".to_string(),
                "weekend".to_string()
            ]
        );
        assert!(result
            .capabilities
            .attribute_evidence
            .contains(attribute::JOB_HOLD_UNTIL));
    }

    /// A device that says nothing about holding has not said it cannot hold.
    #[test]
    fn an_absent_hold_attribute_leaves_no_options_and_no_evidence() {
        let result = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert!(result.capabilities.job_hold_until_supported.is_empty());
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::JOB_HOLD_UNTIL));
    }

    /// Out-of-band 'unsupported' is not a keyword and must not become one.
    #[test]
    fn an_out_of_band_hold_value_is_not_a_keyword() {
        let result = extract(vec![("job-hold-until-supported", 0x13, "")]);
        assert!(result.capabilities.job_hold_until_supported.is_empty());
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::JOB_HOLD_UNTIL));
    }
}
