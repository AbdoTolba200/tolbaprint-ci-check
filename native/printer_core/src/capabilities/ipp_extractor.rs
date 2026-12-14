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

#[cfg(test)]
thread_local! {
    /// Test-only: the IPP port a capability query dials instead of the production list, so the
    /// printer simulator can bind an unprivileged loopback port. Production always dials the
    /// printer's own ports.
    static TEST_IPP_PORT: std::cell::Cell<Option<u16>> = std::cell::Cell::new(None);
}

/// Test-only: aim capability queries on this thread at `port` (`None` restores the production
/// list). The same seam and the same shape as `net::set_test_lpd_port`; production never sees it.
#[cfg(test)]
pub fn set_test_ipp_port(port: Option<u16>) {
    TEST_IPP_PORT.with(|slot| slot.set(port));
}

/// The ports a capability query tries, in order: the one the test seam names, otherwise the ports
/// a printer actually answers IPP on.
fn capability_query_ports() -> Vec<u16> {
    #[cfg(test)]
    {
        if let Some(port) = TEST_IPP_PORT.with(|slot| slot.get()) {
            return vec![port];
        }
    }
    vec![631, 80, 443, 8080, 8443]
}

/// §6.13: reads the feed kind out of the device's own keyword.
///
/// The device names its feeds in `media-source-supported` with its own words ("tray-1",
/// "manual", "bypass-tray", "main-roll", ...). This maps them to the kinds the tray card groups
/// by, and returns "unknown" for a word it does not recognise rather than guessing a tray
/// number - the device's word is still kept in `name`, so nothing is lost.
///
/// "bypass" maps to the multipurpose tray because that is the same feed under two vendor names;
/// "manual" stays separate because a manual feed is a different slot on the devices that have
/// both.
pub fn tray_kind_from_keyword(keyword: &str) -> String {
    let normalised = keyword.trim().to_ascii_lowercase().replace('_', "-").replace(' ', "-");
    if normalised.is_empty() {
        return "unknown".to_string();
    }
    let compact = normalised.replace('-', "");
    match normalised.as_str() {
        "main" | "cassette-1" => return "tray-1".to_string(),
        "cassette-2" => return "tray-2".to_string(),
        "cassette-3" => return "tray-3".to_string(),
        "manual" | "manual-feed" | "manualfeed" | "manual-feed-tray" => return "manual".to_string(),
        "bypass" | "bypass-tray" | "bypasstray" | "multipurpose" | "multipurpose-tray"
        | "multipurposefeed" | "mp" | "mp-tray" | "mptray" => return "multipurpose".to_string(),
        "envelope" | "envelope-feeder" | "envelopefeeder" | "envelope-tray" => {
            return "envelope".to_string()
        }
        "roll" | "roll-1" | "roll1" | "roll-2" | "roll2" | "main-roll" | "mainroll"
        | "roll-feed" | "rollfeed" => return "roll".to_string(),
        "output" | "output-bin" | "outputbin" | "face-down" | "facedown" | "face-up"
        | "faceup" => return "output".to_string(),
        _ => {}
    }
    // A numbered tray in any vendor's spelling: "tray-3", "tray3", "tray-10".
    if let Some(rest) = compact.strip_prefix("tray") {
        if !rest.is_empty() && rest.chars().all(|c| c.is_ascii_digit()) {
            return format!("tray-{}", rest);
        }
    }
    "unknown".to_string()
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
        let ports = capability_query_ports();

        for port in &ports {
            if let Some(result) = self.try_extract_from_port(printer, *port) {
                return Some(result);
            }
        }

        None
    }

    /// Spec item 22 / 42: the pinned verifier only runs for an https endpoint, and it is only
    /// worth running for a host:port the user already pinned. So a stored pin is the one thing
    /// that turns on both `allow_self_signed_tls` and the "ipps" scheme hint (the scheme comes
    /// from the hint, so the flag alone changes nothing). With no pin this is (false, "ipp") and
    /// nothing changes. The flag is never true unconditionally: that would be the same as
    /// turning certificate verification off.
    fn tls_settings_for(host: &str, port: i32) -> (bool, &'static str) {
        if crate::ipp::lookup_tls_pin(host, port).is_some() {
            (true, "ipps")
        } else {
            (false, "ipp")
        }
    }

    fn try_extract_from_port(
        &self,
        printer: &PrinterDevice,
        port: u16,
    ) -> Option<IppCapabilityResult> {
        let (allow_self_signed_tls, protocol_hint) = Self::tls_settings_for(&printer.ip, port as i32);
        let endpoint = IppEndpointInput {
            host: printer.ip.clone(),
            port: port as i32,
            path: "/ipp/print".to_string(),
            service_type: "printer".to_string(),
            protocol_hint: protocol_hint.to_string(),
            timeout_ms: self.timeout_ms as i32,
            allow_self_signed_tls,
        };

        // Get printer attributes via IPP
        let attributes = get_printer_attributes(endpoint, "capability_query");
        if attributes.ok {
            Some(self.parse_attributes(ReportedAttributes::from_entries(&attributes.attributes)))
        } else {
            None
        }
    }

    pub fn parse_attributes(&self, attributes: ReportedAttributes) -> IppCapabilityResult {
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
        if let Some((color_modes, derived)) = self.parse_color_modes(&attributes) {
            capabilities.color_modes = color_modes;
            confidence += 0.15;
            let evidence_value = serde_json::to_value(&capabilities.color_modes)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::COLOR_MODES,
                evidence_value,
                CapabilitySource::Ipp,
                // A list read from color-supported, a boolean, is derived and not reported.
                if derived { 0.6 } else { 0.9 },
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

        // Long-edge and short-edge are separate answers inside sides-supported.
        {
            let sides = attributes.keywords("sides-supported");
            if !sides.is_empty() {
                let has = |k: &str| sides.iter().any(|s| s.eq_ignore_ascii_case(k));
                capabilities.duplex_long_edge = Some(has("two-sided-long-edge"));
                capabilities.duplex_short_edge = Some(has("two-sided-short-edge"));
                capabilities.record_attribute(
                    attribute::DUPLEX_EDGES,
                    serde_json::json!([capabilities.duplex_long_edge, capabilities.duplex_short_edge]),
                    CapabilitySource::Ipp,
                    0.9,
                );
            }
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
            // §38.24: the two flags follow a dated claim rather than the union of whatever any
            // source ever said, and the claim is written only here - inside the branch that runs
            // when the device actually reported a finishing list. A printer that said nothing
            // records no claim, so a stale true cannot be revived by merging, and a printer that
            // listed its finishings and did not list staple has said no rather than nothing.
            let staples = capabilities
                .finishing_options
                .contains(&FinishingOption::Staple);
            let punches = capabilities
                .finishing_options
                .contains(&FinishingOption::Punch);
            capabilities.stapling_supported = staples;
            capabilities.punching_supported = punches;
            capabilities.record_attribute(
                attribute::STAPLING,
                serde_json::json!(staples),
                CapabilitySource::Ipp,
                0.85,
            );
            capabilities.record_attribute(
                attribute::PUNCHING,
                serde_json::json!(punches),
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

        // The print settings the device states as limits and sets rather than flags.
        let (copies_min, copies_max) = self.parse_copies(&attributes);
        capabilities.copies_min = copies_min;
        capabilities.copies_max = copies_max;
        if let Some(min) = copies_min {
            capabilities.record_attribute(
                attribute::COPIES_MIN,
                serde_json::json!(min),
                CapabilitySource::Ipp,
                0.9,
            );
        }
        if let Some(max) = copies_max {
            capabilities.record_attribute(
                attribute::COPIES_MAX,
                serde_json::json!(max),
                CapabilitySource::Ipp,
                0.9,
            );
        }
        if let Some(default_copies) = attributes.integers("copies-default").first() {
            if *default_copies > 0 {
                capabilities.copies_default = Some(*default_copies as u32);
            }
        }
        capabilities.pages_per_sheet_supported = self.parse_pages_per_sheet(&attributes);
        if !capabilities.pages_per_sheet_supported.is_empty() {
            let evidence_value = serde_json::to_value(&capabilities.pages_per_sheet_supported)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::PAGES_PER_SHEET,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }
        capabilities.collation_supported = self.parse_collation(&attributes);
        if let Some(collation) = capabilities.collation_supported {
            capabilities.record_attribute(
                attribute::COLLATION,
                serde_json::json!(collation),
                CapabilitySource::Ipp,
                0.9,
            );
        }
        capabilities.print_scaling_supported = self.parse_print_scaling(&attributes);
        if !capabilities.print_scaling_supported.is_empty() {
            let evidence_value = serde_json::to_value(&capabilities.print_scaling_supported)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::PRINT_SCALING,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        capabilities.margins_supported = self.parse_margins(&attributes);
        capabilities.borderless_supported = Self::borderless_from(&capabilities.margins_supported);
        let margins = &capabilities.margins_supported;
        if !margins.stated_edges().is_empty() {
            let evidence_value =
                serde_json::to_value(&capabilities.margins_supported).unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::MARGINS,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }
        if let Some(borderless) = capabilities.borderless_supported {
            capabilities.record_attribute(
                attribute::BORDERLESS,
                serde_json::json!(borderless),
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // PWG 5100.7: the member names this device accepts inside media-col. The quartet
        // above says how small its margins are; this says whether it takes a margin on a
        // job at all, and the two are read separately because they are different answers.
        capabilities.media_col_supported = self.parse_media_col_members(&attributes);
        if !capabilities.media_col_supported.is_empty() {
            let evidence_value = serde_json::to_value(&capabilities.media_col_supported)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::MEDIA_COL_MEMBERS,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // RFC 8011 5.2.6: the finishing enums exactly as the device named them. Kept raw
        // beside finishing_options so the value sent for a booklet is the one it named.
        capabilities.finishings_enums = self.parse_finishings_enums(&attributes);
        if !capabilities.finishings_enums.is_empty() {
            let evidence_value = serde_json::to_value(&capabilities.finishings_enums)
                .unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::FINISHINGS_ENUMS,
                evidence_value,
                CapabilitySource::Ipp,
                0.9,
            );
        }

        // RFC 8011 4.2.1.4: which Job Template attributes the device takes. None when it
        // did not report the list: silence is not a refusal, and it is not a yes either.
        capabilities.job_creation_attributes = self.parse_job_creation_attributes(&attributes);
        if let Some(list) = &capabilities.job_creation_attributes {
            let evidence_value =
                serde_json::to_value(list).unwrap_or(serde_json::Value::Null);
            capabilities.record_attribute(
                attribute::JOB_TEMPLATE_ATTRIBUTES,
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

    /// copies-supported is a rangeOfInteger and copies-default an integer. A device that
    /// answers with something else has not stated a limit, so none is recorded.
    fn parse_copies(&self, attributes: &ReportedAttributes) -> (Option<u32>, Option<u32>) {
        let (min, max) = match attributes.range("copies-supported") {
            Some((low, high)) if low >= 0 && high >= low => {
                (Some(low as u32), Some(high as u32))
            }
            _ => (None, None),
        };
        (min, max)
    }

    /// number-up-supported is a set of integers: 1, 2, 4, 6, 9, 16 on a device that
    /// offers them all.
    fn parse_pages_per_sheet(&self, attributes: &ReportedAttributes) -> Vec<u32> {
        let mut pages: Vec<u32> = Vec::new();
        for value in attributes.integers("number-up-supported") {
            if value > 0 && !pages.contains(&(value as u32)) {
                pages.push(value as u32);
            }
        }
        pages
    }

    /// multiple-document-handling-supported states whether copies can come out collated.
    /// The attribute being present without the collated mode is a device saying it cannot.
    /// media-*-margin-supported are integers in hundredths of a millimetre. The smallest
    /// value listed for an edge is the least margin the device accepts there.
    /// PWG 5100.7: each media-*-margin-supported is a 1setOf integer in hundredths of a
    /// millimetre - the margins the device can print to on that edge, not one number. The whole
    /// set is kept, in the order sent, so the app can offer exactly those values.
    fn parse_margins(&self, attributes: &ReportedAttributes) -> MediaMargins {
        let set = |name: &str| {
            let mut values: Vec<i64> = Vec::new();
            for value in attributes.integers(name) {
                if value >= 0 && !values.contains(&value) {
                    values.push(value);
                }
            }
            values.sort_unstable();
            values
        };
        MediaMargins {
            top: set("media-top-margin-supported"),
            bottom: set("media-bottom-margin-supported"),
            left: set("media-left-margin-supported"),
            right: set("media-right-margin-supported"),
        }
    }

    /// media-col-supported is a set of member names (PWG 5100.7), lowercased here so a
    /// comparison against a member this app knows cannot fail on a device's capitals. The
    /// device's spelling of anything else is kept as it sent it.
    fn parse_media_col_members(&self, attributes: &ReportedAttributes) -> Vec<String> {
        let mut members: Vec<String> = Vec::new();
        for member in attributes.keywords("media-col-supported") {
            let normalized = member.to_ascii_lowercase();
            if !members.contains(&normalized) {
                members.push(normalized);
            }
        }
        members
    }

    /// finishings-supported is a set of enums (RFC 8011 5.2.6). Kept as numbers, in the
    /// order the device sent them: 13 is booklet making, 8 is saddle-stitch, and the value
    /// this app sends later has to be one the device named here.
    fn parse_finishings_enums(&self, attributes: &ReportedAttributes) -> Vec<i32> {
        let mut out: Vec<i32> = Vec::new();
        for value in attributes.integers("finishings-supported") {
            // RFC 8011 5.2.6 starts at 3 ("none"): 0 is not a finishing, so it is not kept as
            // one. A device that sends it has sent something this app cannot name.
            if (3..=i32::MAX as i64).contains(&value) {
                let value = value as i32;
                if !out.contains(&value) {
                    out.push(value);
                }
            }
        }
        out
    }

    /// job-creation-attributes-supported is a set of attribute names. An empty or missing
    /// set is None: the device did not answer the question, which is not the answer "no".
    fn parse_job_creation_attributes(
        &self,
        attributes: &ReportedAttributes,
    ) -> Option<Vec<String>> {
        let names = attributes.keywords("job-creation-attributes-supported");
        if names.is_empty() {
            return None;
        }
        let mut out: Vec<String> = Vec::new();
        for name in names {
            let normalized = name.to_ascii_lowercase();
            if !out.contains(&normalized) {
                out.push(normalized);
            }
        }
        Some(out)
    }

    /// Borderless needs a zero margin on every edge. A stated edge whose smallest margin
    /// is above zero rules it out even if other edges are silent; zero on only some edges
    /// with the rest unstated proves nothing either way.
    fn borderless_from(margins: &MediaMargins) -> Option<bool> {
        let minima = margins.minima();
        let edges = [minima.top, minima.bottom, minima.left, minima.right];
        if edges.iter().any(|edge| matches!(edge, Some(m) if *m > 0)) {
            return Some(false);
        }
        if edges.iter().all(|edge| *edge == Some(0)) {
            return Some(true);
        }
        None
    }

    fn parse_collation(&self, attributes: &ReportedAttributes) -> Option<bool> {
        let modes = attributes.keywords("multiple-document-handling-supported");
        if modes.is_empty() {
            return None;
        }
        Some(
            modes
                .iter()
                .any(|mode| mode.eq_ignore_ascii_case("separate-documents-collated-copies")),
        )
    }

    /// print-scaling-supported is a set of keywords; a keyword we do not know is kept as
    /// the device's own word rather than dropped or mapped to something nearby.
    fn parse_print_scaling(&self, attributes: &ReportedAttributes) -> Vec<PrintScaling> {
        let mut modes: Vec<PrintScaling> = Vec::new();
        for keyword in attributes.keywords("print-scaling-supported") {
            let mode = match keyword.to_ascii_lowercase().as_str() {
                "auto" => PrintScaling::Auto,
                "auto-fit" => PrintScaling::AutoFit,
                "fill" => PrintScaling::Fill,
                "fit" => PrintScaling::Fit,
                "none" => PrintScaling::NoScaling,
                other => PrintScaling::Custom(other.to_string()),
            };
            if !modes.contains(&mode) {
                modes.push(mode);
            }
        }
        modes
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
                                        size.width_mm = ((value + 50) / 100) as u32;
                                    }
                                }
                            }
                            "y-dimension" => {
                                if let Some(value) = row.integer() {
                                    if value > 0 {
                                        size.height_mm = ((value + 50) / 100) as u32;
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
            // No size collections: fall back to the `media-supported` names, which carry the
            // size in the name itself. Names that do not carry one are ignored, not guessed.
            for name in attributes.keywords("media-supported") {
                if let Some(size) = Self::size_from_media_name(&name) {
                    if !sizes.contains(&size) {
                        sizes.push(size);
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

    /// PWG 5101.1 self-describing name `class_name_WxH` with `mm` or `in` units, e.g.
    /// `iso_a4_210x297mm` or `na_letter_8.5x11in`. Rounded to the nearest millimetre.
    /// `custom_*` names are range limits, not sizes.
    fn size_from_media_name(name: &str) -> Option<MediaSize> {
        let parts: Vec<&str> = name.split('_').collect();
        if parts.len() < 3 || parts[0].eq_ignore_ascii_case("custom") {
            return None;
        }
        let dims = parts[parts.len() - 1];
        let (numbers, factor) = if let Some(n) = dims.strip_suffix("mm") {
            (n, 1.0f64)
        } else if let Some(n) = dims.strip_suffix("in") {
            (n, 25.4f64)
        } else {
            return None;
        };
        let (w, h) = numbers.split_once('x')?;
        let width = w.parse::<f64>().ok()?;
        let height = h.parse::<f64>().ok()?;
        if !(width > 0.0 && height > 0.0) {
            return None;
        }
        Some(MediaSize {
            name: name.to_string(),
            width_mm: (width * factor).round() as u32,
            height_mm: (height * factor).round() as u32,
            is_custom: false,
        })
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
                "photographic-matte" => MediaType::Matte,
                "stationery-heavyweight" => MediaType::Thick,
                "stationery-lightweight" => MediaType::Thin,
                "photographic" => MediaType::Photo,
                "cardstock" => MediaType::Cardstock,
                k if k.starts_with("cardstock-") => MediaType::Cardstock,
                "transparency" => MediaType::Transparency,
                "envelope" => MediaType::Envelope,
                k if k.starts_with("envelope-") => MediaType::Envelope,
                "labels" => MediaType::Labels,
                k if k.starts_with("labels-") => MediaType::Labels,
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
    ) -> Option<(Vec<ColorMode>, bool)> {
        // The bool is true when the list is derived from color-supported, not reported.
        // print-color-mode-supported is the modern, unambiguous answer.
        let modes = attributes.keywords("print-color-mode-supported");
        if !modes.is_empty() {
            let mut out = Vec::new();
            // The registry's monochrome family: all of these print in one colour.
            const MONOCHROME_FAMILY: [&str; 5] =
                ["monochrome", "process-monochrome", "auto-monochrome", "bi-level", "process-bi-level"];
            if modes
                .iter()
                .any(|m| MONOCHROME_FAMILY.iter().any(|k| m.eq_ignore_ascii_case(k)))
            {
                out.push(ColorMode::Monochrome);
            }
            if modes.iter().any(|m| m.eq_ignore_ascii_case("color")) {
                out.push(ColorMode::Color);
            }
            if !out.is_empty() {
                return Some((out, false));
            }
        }
        // color-supported is a boolean, and it is read as one.
        match attributes.boolean("color-supported") {
            Some(true) => Some((vec![ColorMode::Monochrome, ColorMode::Color], true)),
            Some(false) => Some((vec![ColorMode::Monochrome], true)),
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
        let mut modes = Vec::new();
        if sides.iter().any(|side| side.eq_ignore_ascii_case("one-sided")) {
            modes.push(DuplexMode::None);
        }
        if sides
            .iter()
            .any(|side| side.to_ascii_lowercase().starts_with("two-sided"))
        {
            modes.push(DuplexMode::Auto);
        }
        if modes.is_empty() {
            None
        } else {
            Some(modes)
        }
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
            // The enum -> option table lives in models, because the job request that SENDS a
            // finishing reads the same one (models::finishing_wire_enum). 3 ("none") and every
            // enum this app does not model answer None here, exactly as the inline match did.
            let Some(option) = finishing_option_from_enum(value as i32) else {
                continue;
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
        // §6.13: the id below is generated from the list position. It is ours, not the
        // printer's: the first tray can be the printer's "manual" and still get the id
        // "tray-1". `name` is the printer's own keyword, `kind` is this app's reading of it,
        // and `paper_state` stays "unknown" until the device reports a level - a tray that
        // said nothing is not an empty tray.
        let sources = attributes.keywords("media-source-supported");
        if sources.is_empty() {
            return None;
        }
        let mut trays: Vec<InputTray> = Vec::new();
        let mut seen_kinds: Vec<String> = Vec::new();
        for source in sources {
            let kind = tray_kind_from_keyword(&source);
            // Two keywords that name the same feed ("tray-1" and "cassette-1") are one tray,
            // not two. An unrecognised word is kept as its own tray, because two words this
            // app does not know may well be two different feeds.
            if kind != "unknown" {
                if seen_kinds.contains(&kind) {
                    continue;
                }
                seen_kinds.push(kind.clone());
            }
            trays.push(InputTray {
                id: format!("tray-{}", trays.len() + 1),
                name: source,
                // The device did not say. A guessed capacity is a number the app would
                // then show as if the printer had reported it.
                capacity: None,
                current_level: None,
                supported_media_types: Vec::new(),
                supported_media_sizes: Vec::new(),
                kind,
                source: "media-source-supported".to_string(),
                paper_state: "unknown".to_string(),
            });
        }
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
        // The id below is generated here from the list position. It is ours, not the
        // printer's own identifier; `name` is the printer's own keyword.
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
                source: OUTPUT_BIN_SOURCE.to_string(),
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

#[cfg(test)]
#[path = "ipp_extractor_tray_rows.rs"]
mod tray_rows;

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

#[cfg(test)]
mod print_setting_limits_tests {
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

    /// copies-supported is a rangeOfInteger, and copies-default is what the device uses
    /// when the job does not ask. Both are the device's numbers.
    #[test]
    fn copies_are_read_as_a_range_and_a_default() {
        let result = extract(vec![
            ("copies-supported", 0x33, "1-99"),
            ("copies-default", 0x21, "3"),
        ]);
        assert_eq!(result.capabilities.copies_min, Some(1));
        assert_eq!(result.capabilities.copies_max, Some(99));
        assert_eq!(result.capabilities.copies_default, Some(3));
        assert!(result
            .capabilities
            .attribute_evidence
            .contains(attribute::COPIES_MIN));
        assert!(result
            .capabilities
            .attribute_evidence
            .contains(attribute::COPIES_MAX));
    }

    /// A device that says nothing about copies has not said "one".
    #[test]
    fn an_absent_copies_attribute_leaves_no_limit() {
        let result = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert_eq!(result.capabilities.copies_min, None);
        assert_eq!(result.capabilities.copies_max, None);
        assert_eq!(result.capabilities.copies_default, None);
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::COPIES_MIN));
    }

    /// number-up-supported is a set of integers, and every value in it is a value the
    /// device accepts.
    #[test]
    fn every_pages_per_sheet_value_is_kept() {
        let result = extract(vec![
            ("number-up-supported", 0x21, "1"),
            ("number-up-supported", 0x21, "2"),
            ("number-up-supported", 0x21, "4"),
            ("number-up-supported", 0x21, "6"),
            ("number-up-supported", 0x21, "9"),
            ("number-up-supported", 0x21, "16"),
        ]);
        assert_eq!(
            result.capabilities.pages_per_sheet_supported,
            vec![1, 2, 4, 6, 9, 16]
        );
        assert!(result
            .capabilities
            .attribute_evidence
            .contains(attribute::PAGES_PER_SHEET));
    }

    /// Collation is three states: stated and able, stated and not able, and not stated.
    #[test]
    fn collation_distinguishes_able_unable_and_silent() {
        let collated = extract(vec![
            ("multiple-document-handling-supported", 0x44, "separate-documents-collated-copies"),
            ("multiple-document-handling-supported", 0x44, "single-document"),
        ]);
        assert_eq!(collated.capabilities.collation_supported, Some(true));
        let uncollated = extract(vec![(
            "multiple-document-handling-supported",
            0x44,
            "separate-documents-uncollated-copies",
        )]);
        assert_eq!(uncollated.capabilities.collation_supported, Some(false));
        let silent = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert_eq!(silent.capabilities.collation_supported, None);
        assert!(!silent
            .capabilities
            .attribute_evidence
            .contains(attribute::COLLATION));
    }

    /// print-scaling-supported is a set of keywords, each of which the device accepts.
    #[test]
    fn print_scaling_keywords_become_the_modes_the_device_accepts() {
        let result = extract(vec![
            ("print-scaling-supported", 0x44, "auto"),
            ("print-scaling-supported", 0x44, "fit"),
            ("print-scaling-supported", 0x44, "none"),
            ("print-scaling-supported", 0x44, "something-new"),
        ]);
        assert_eq!(
            result.capabilities.print_scaling_supported,
            vec![
                PrintScaling::Auto,
                PrintScaling::Fit,
                PrintScaling::NoScaling,
                PrintScaling::Custom("something-new".to_string())
            ]
        );
    }

    /// 6.20: auto-fit is a scaling mode the device states in its own keyword. It is
    /// read as AutoFit (not Auto, not a custom word) and only when the device lists it.
    #[test]
    fn row6_20_auto_fit_is_read_only_when_the_device_lists_it() {
        let listed = extract(vec![
            ("print-scaling-supported", 0x44, "auto-fit"),
            ("print-scaling-supported", 0x44, "fill"),
        ]);
        assert_eq!(
            listed.capabilities.print_scaling_supported,
            vec![PrintScaling::AutoFit, PrintScaling::Fill]
        );
        let unlisted = extract(vec![("print-scaling-supported", 0x44, "fit")]);
        assert!(!unlisted
            .capabilities
            .print_scaling_supported
            .contains(&PrintScaling::AutoFit));
        let silent = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert!(silent.capabilities.print_scaling_supported.is_empty());
    }

    /// Out-of-band answers are not values, and a set of them is not an empty set of
    /// supported values: it is no answer at all.
    #[test]
    fn out_of_band_rows_do_not_become_limits_or_sets() {
        let result = extract(vec![
            ("copies-supported", 0x13, ""),
            ("number-up-supported", 0x13, ""),
            ("print-scaling-supported", 0x13, ""),
        ]);
        assert_eq!(result.capabilities.copies_min, None);
        assert_eq!(result.capabilities.copies_max, None);
        assert!(result.capabilities.pages_per_sheet_supported.is_empty());
        assert!(result.capabilities.print_scaling_supported.is_empty());
        assert!(!result
            .capabilities
            .attribute_evidence
            .contains(attribute::PAGES_PER_SHEET));
    }

    /// Margin values come from the device in hundredths of a millimetre; the expected
    /// numbers here are written from the attribute rows, not read back from the parser.
    #[test]
    fn borderless_needs_a_zero_margin_on_every_edge() {
        let bordered = extract(vec![
            ("media-top-margin-supported", 0x21, "423"),
            ("media-bottom-margin-supported", 0x21, "423"),
            ("media-left-margin-supported", 0x21, "423"),
            ("media-right-margin-supported", 0x21, "423"),
        ]);
        assert_eq!(bordered.capabilities.borderless_supported, Some(false));
        assert_eq!(bordered.capabilities.margins_supported.top, vec![423]);

        let edge_to_edge = extract(vec![
            ("media-top-margin-supported", 0x21, "0"),
            ("media-top-margin-supported", 0x21, "423"),
            ("media-bottom-margin-supported", 0x21, "0"),
            ("media-left-margin-supported", 0x21, "0"),
            ("media-right-margin-supported", 0x21, "0"),
        ]);
        assert_eq!(edge_to_edge.capabilities.borderless_supported, Some(true));
        // The device listed both 0 and 423 for the top edge: the set is both, and the smallest
        // (0) is what makes it borderless. Only the minimum used to survive, which lost the rest.
        assert_eq!(edge_to_edge.capabilities.margins_supported.top, vec![0, 423]);
        assert!(edge_to_edge
            .capabilities
            .attribute_evidence
            .contains(attribute::BORDERLESS));
        assert!(edge_to_edge
            .capabilities
            .attribute_evidence
            .contains(attribute::MARGINS));
    }

    #[test]
    fn one_stated_nonzero_edge_rules_borderless_out() {
        let r = extract(vec![("media-left-margin-supported", 0x21, "500")]);
        assert_eq!(r.capabilities.borderless_supported, Some(false));
    }

    #[test]
    fn zero_on_some_edges_with_the_rest_silent_proves_nothing() {
        let r = extract(vec![
            ("media-top-margin-supported", 0x21, "0"),
            ("media-bottom-margin-supported", 0x21, "0"),
        ]);
        assert_eq!(r.capabilities.borderless_supported, None);
        assert_eq!(r.capabilities.margins_supported.top, vec![0]);
        assert_eq!(r.capabilities.margins_supported.left, Vec::<i64>::new());
        assert!(!r
            .capabilities
            .attribute_evidence
            .contains(attribute::BORDERLESS));
    }

    #[test]
    fn a_silent_device_states_no_margins_and_no_borderless() {
        let r = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert_eq!(r.capabilities.margins_supported, MediaMargins::default());
        assert_eq!(r.capabilities.borderless_supported, None);
        assert!(!r
            .capabilities
            .attribute_evidence
            .contains(attribute::MARGINS));
    }

    #[test]
    fn out_of_band_margin_rows_are_not_a_margin_of_zero() {
        let r = extract(vec![
            ("media-top-margin-supported", 0x13, ""),
            ("media-bottom-margin-supported", 0x13, ""),
            ("media-left-margin-supported", 0x13, ""),
            ("media-right-margin-supported", 0x13, ""),
        ]);
        assert_eq!(r.capabilities.margins_supported, MediaMargins::default());
        assert_eq!(r.capabilities.borderless_supported, None);
    }

    /// Expected enums come from the IANA IPP registry (finishings, RFC 8011 and PWG 5100.1):
    /// 4 staple, 5 punch, 8 saddle-stitch, 10 fold, 11 trim, 13 booklet-maker,
    /// 20-23 and 28-35 staple-*, 60-63 trim-after-*, 70-89 punch-*, 90-101 fold-*,
    /// 50-53 bind-*, 24-27 edge-stitch-*. They are not copied from the extractor.
    #[test]
    fn finishing_enums_follow_the_registry_not_a_nearby_range() {
        let finishings = |values: Vec<&'static str>| {
            extract(values.into_iter().map(|v| ("finishings-supported", 0x23, v)).collect())
                .capabilities
                .finishing_options
        };
        assert_eq!(finishings(vec!["70"]), vec![FinishingOption::Punch], "70 is punch-top-left");
        assert_eq!(finishings(vec!["89"]), vec![FinishingOption::Punch], "89 is punch-multiple-bottom");
        assert_eq!(finishings(vec!["90"]), vec![FinishingOption::Fold], "90 is fold-accordion");
        assert_eq!(finishings(vec!["101"]), vec![FinishingOption::Fold], "101 is fold-engineering-z");
        assert_eq!(finishings(vec!["60"]), vec![FinishingOption::Trim], "60 is trim-after-pages");
        assert_eq!(finishings(vec!["63"]), vec![FinishingOption::Trim], "63 is trim-after-job");
        assert_eq!(finishings(vec!["28"]), vec![FinishingOption::Staple], "28 is staple-dual-left");
        assert_eq!(finishings(vec!["35"]), vec![FinishingOption::Staple], "35 is staple-triple-bottom");
    }

    /// §38.24: the stapling and punching flags must be backed by a claim that says where the value
    /// came from, and the claim must exist only when the printer actually reported a finishing list.
    /// Before this, the two fields were the OR of whatever any source had ever said: a device that
    /// stopped reporting its finishings kept its old true, and nothing recorded when it was learned.
    #[test]
    fn ipp_finishing_claims_back_the_stapling_and_punching_flags() {
        let staple = extract(vec![("finishings-supported", 0x23, "4")]).capabilities;
        assert!(staple.stapling_supported, "the printer listed staple");
        assert_eq!(
            staple.attribute_claim(attribute::STAPLING).map(|c| c.value.clone()),
            Some(serde_json::Value::Bool(true)),
            "staple was reported, so the claim says so"
        );
        assert!(!staple.punching_supported);
        assert_eq!(
            staple.attribute_claim(attribute::PUNCHING).map(|c| c.value.clone()),
            Some(serde_json::Value::Bool(false)),
            "a printer that listed its finishings and not punch has said no, not nothing"
        );

        let punch = extract(vec![("finishings-supported", 0x23, "5")]).capabilities;
        assert!(punch.punching_supported);
        assert!(!punch.stapling_supported);
        assert_eq!(
            punch.attribute_claim(attribute::STAPLING).map(|c| c.value.clone()),
            Some(serde_json::Value::Bool(false))
        );

        let silent = extract(vec![("printer-name", 0x42, "Quiet")]).capabilities;
        assert!(!silent.stapling_supported);
        assert!(!silent.punching_supported);
        assert!(
            silent.attribute_claim(attribute::STAPLING).is_none(),
            "a printer that reported no finishings has said neither, so there is no claim"
        );
        assert!(silent.attribute_claim(attribute::PUNCHING).is_none());
    }

    /// Every boundary of every range, both sides. Expected values are the IANA IPP registry
    /// (finishings): 6 cover, 7 bind, 8 saddle-stitch, 9 edge-stitch, 10 fold, 11 trim,
    /// 12 bale, 13 booklet-maker, 14 jog-offset, 15 coat, 16 laminate, 19 unassigned,
    /// 20-23 staple-*, 24-27 edge-stitch-*, 28-35 staple-dual/triple-*, 36 unassigned,
    /// 50-53 bind-*, 54 unassigned, 60-63 trim-after-*, 64 unassigned, 70-89 punch-*,
    /// 90-101 fold-*, 102 unassigned.
    #[test]
    fn finishing_range_boundaries_hold_on_both_sides() {
        use FinishingOption::*;
        let table: Vec<(&'static str, Vec<FinishingOption>)> = vec![
            ("3", vec![]),
            ("4", vec![Staple]),
            ("5", vec![Punch]),
            ("6", vec![]),
            ("7", vec![Bind]),
            ("8", vec![SaddleStitch]),
            ("9", vec![EdgeStitch]),
            ("10", vec![Fold]),
            ("11", vec![Trim]),
            ("12", vec![]),
            ("13", vec![Booklet]),
            ("19", vec![]),
            ("20", vec![Staple]),
            ("23", vec![Staple]),
            ("24", vec![EdgeStitch]),
            ("27", vec![EdgeStitch]),
            ("28", vec![Staple]),
            ("35", vec![Staple]),
            ("36", vec![]),
            ("49", vec![]),
            ("50", vec![Bind]),
            ("53", vec![Bind]),
            ("54", vec![]),
            ("59", vec![]),
            ("60", vec![Trim]),
            ("63", vec![Trim]),
            ("64", vec![]),
            ("69", vec![]),
            ("70", vec![Punch]),
            ("89", vec![Punch]),
            ("90", vec![Fold]),
            ("101", vec![Fold]),
            ("102", vec![]),
        ];
        for (value, expected) in table {
            let got = extract(vec![("finishings-supported", 0x23, value)])
                .capabilities
                .finishing_options;
            assert_eq!(got, expected, "finishings enum {value}");
        }
    }

    #[test]
    fn a_bind_only_printer_reports_bind_not_nothing() {
        let r = extract(vec![
            ("finishings-supported", 0x23, "3"),
            ("finishings-supported", 0x23, "50"),
        ]);
        assert_eq!(r.capabilities.finishing_options, vec![FinishingOption::Bind]);
    }

    /// Media-type keywords are the IANA IPP registry's (media-type): cardstock, cardstock-coated,
    /// cardstock-heavyweight, cardstock-lightweight, stationery-heavyweight, labels, labels-glossy,
    /// envelope, envelope-window, photographic-matte, photographic-satin. A heavyweight
    /// stationery is heavyweight paper, not cardstock; the printer's own word is kept.
    fn media_types_of(keywords: Vec<&'static str>) -> Vec<MediaType> {
        extract(keywords.into_iter().map(|k| ("media-type-supported", 0x44, k)).collect())
            .capabilities
            .supported_media_types
    }

    #[test]
    fn heavyweight_stationery_is_not_reported_as_cardstock() {
        assert_eq!(
            media_types_of(vec!["stationery-heavyweight"]),
            vec![MediaType::Thick]
        );
        assert!(!media_types_of(vec!["stationery-heavyweight"]).contains(&MediaType::Cardstock));
    }

    #[test]
    fn lightweight_stationery_is_thin_and_not_plain() {
        assert_eq!(media_types_of(vec!["stationery-lightweight"]), vec![MediaType::Thin]);
    }

    #[test]
    fn a_thick_printer_serialises_to_the_bridge_word_thick() {
        let types = media_types_of(vec!["stationery-heavyweight", "stationery-lightweight"]);
        let words: Vec<&str> = types.iter().map(|t| t.bridge_label()).collect();
        assert_eq!(words, vec!["Thick", "Thin"]);
    }

    #[test]
    fn the_cardstock_family_is_cardstock() {
        assert_eq!(
            media_types_of(vec!["cardstock", "cardstock-heavyweight", "cardstock-lightweight", "cardstock-coated"]),
            vec![MediaType::Cardstock]
        );
    }

    #[test]
    fn label_and_envelope_variants_are_labels_and_envelopes_not_glossy_or_custom() {
        assert_eq!(media_types_of(vec!["labels", "labels-glossy"]), vec![MediaType::Labels]);
        assert_eq!(media_types_of(vec!["envelope", "envelope-window"]), vec![MediaType::Envelope]);
    }

    #[test]
    fn satin_is_not_claimed_as_matte() {
        assert_eq!(
            media_types_of(vec!["photographic-satin"]),
            vec![MediaType::Custom("photographic-satin".to_string())]
        );
        assert_eq!(media_types_of(vec!["photographic-matte"]), vec![MediaType::Matte]);
    }

    #[test]
    fn plain_and_unknown_media_types_keep_their_meaning() {
        assert_eq!(media_types_of(vec!["stationery"]), vec![MediaType::Plain]);
        assert_eq!(
            media_types_of(vec!["tab-stock"]),
            vec![MediaType::Custom("tab-stock".to_string())]
        );
    }

    /// The tray id is ours (list position). The name is the printer's own keyword. So the
    /// first tray here has id "tray-1" and name "manual": the id says nothing about the
    /// printer's own "tray-1".
    #[test]
    fn input_tray_ids_are_positional_and_names_are_the_printers_keywords() {
        let r = extract(vec![
            ("media-source-supported", 0x44, "manual"),
            ("media-source-supported", 0x44, "tray-2"),
        ]);
        let trays = r.capabilities.input_trays;
        assert_eq!(trays.iter().map(|t| t.id.as_str()).collect::<Vec<_>>(), vec!["tray-1", "tray-2"]);
        assert_eq!(trays.iter().map(|t| t.name.as_str()).collect::<Vec<_>>(), vec!["manual", "tray-2"]);
    }

    /// §6.13: a device with three trays gets three trays - the third is not dropped, and the
    /// id stays positional while the kind names the feed.
    #[test]
    fn three_trays_are_read_including_the_third() {
        let trays = extract(vec![
            ("media-source-supported", 0x44, "tray-1"),
            ("media-source-supported", 0x44, "tray-2"),
            ("media-source-supported", 0x44, "tray-3"),
        ])
        .capabilities
        .input_trays;
        assert_eq!(trays.len(), 3);
        assert_eq!(
            trays.iter().map(|t| t.kind.as_str()).collect::<Vec<_>>(),
            vec!["tray-1", "tray-2", "tray-3"]
        );
        assert_eq!(trays[2].id, "tray-3");
    }

    /// §6.13 names Roll Feed, and the tree had no roll feed at all. A device that offers one
    /// reports it as its own kind, and the printer's own word is kept.
    #[test]
    fn a_roll_feed_is_recognised_as_its_own_kind() {
        let trays = extract(vec![
            ("media-source-supported", 0x44, "tray-1"),
            ("media-source-supported", 0x44, "main-roll"),
        ])
        .capabilities
        .input_trays;
        assert_eq!(
            trays.iter().map(|t| t.kind.as_str()).collect::<Vec<_>>(),
            vec!["tray-1", "roll"]
        );
        assert_eq!(trays[1].name, "main-roll", "the device's word is kept");
    }

    /// §6.13 lists Manual Feed and Multipurpose Tray separately, and they are different slots on
    /// the devices that have both; a vendor's "bypass tray" is the multipurpose tray.
    #[test]
    fn manual_feed_and_the_multipurpose_tray_stay_distinct() {
        let trays = extract(vec![
            ("media-source-supported", 0x44, "manual"),
            ("media-source-supported", 0x44, "bypass-tray"),
        ])
        .capabilities
        .input_trays;
        assert_eq!(
            trays.iter().map(|t| t.kind.as_str()).collect::<Vec<_>>(),
            vec!["manual", "multipurpose"]
        );
    }

    /// §6.13: "do not assume a tray is empty just because it did not answer". A tray read from
    /// the capability list has no level and no state, and both say so.
    #[test]
    fn a_tray_that_said_nothing_is_unknown_not_empty() {
        let trays = extract(vec![("media-source-supported", 0x44, "tray-1")])
            .capabilities
            .input_trays;
        assert_eq!(trays[0].paper_state, "unknown");
        assert_eq!(trays[0].current_level, None);
        assert_eq!(trays[0].capacity, None);
        assert_eq!(trays[0].source, "media-source-supported");
    }

    /// One feed named two ways is one tray, not two.
    #[test]
    fn one_feed_named_two_ways_is_one_tray() {
        let trays = extract(vec![
            ("media-source-supported", 0x44, "tray-1"),
            ("media-source-supported", 0x44, "cassette-1"),
        ])
        .capabilities
        .input_trays;
        assert_eq!(trays.len(), 1);
        assert_eq!(trays[0].name, "tray-1");
    }

    /// A word this app does not know is still a feed: it is listed, its kind is "unknown", and
    /// the device's own word is what the user sees.
    #[test]
    fn an_unrecognised_feed_keeps_the_printers_word() {
        let trays = extract(vec![("media-source-supported", 0x44, "auxiliary-9")])
            .capabilities
            .input_trays;
        assert_eq!(trays.len(), 1);
        assert_eq!(trays[0].kind, "unknown");
        assert_eq!(trays[0].name, "auxiliary-9");
    }

    /// §6.20: the user's scale is the user's, bounded, and refused rather than clamped when it
    /// is out of range. It is not one of the device's own scaling keywords.
    #[test]
    fn a_user_scale_is_set_cleared_and_refused_outside_its_bounds() {
        let mut caps = extract(vec![("printer-name", 0x42, "Quiet 200")]).capabilities;
        assert_eq!(caps.user_scale_percent, None, "no scale until the user sets one");
        assert!(caps.set_user_scale_percent(100));
        assert_eq!(caps.user_scale_percent, Some(100));
        assert!(!caps.set_user_scale_percent(0), "0% is not a printable page");
        assert_eq!(caps.user_scale_percent, Some(100), "a refused value changes nothing");
        assert!(!caps.set_user_scale_percent(1001), "above the app's stated bound");
        assert_eq!(caps.user_scale_percent, Some(100));
        caps.clear_user_scale();
        assert_eq!(caps.user_scale_percent, None);
        assert!(
            caps.print_scaling_supported.is_empty(),
            "a user scale is not a device scaling keyword"
        );
    }

    /// A device that reports no paper, colour, duplex, resolution or quality attributes
    /// must not come back with an A4/Letter, mono, no-duplex, 300 dpi, RAW printer.
    #[test]
    fn a_silent_device_reports_no_invented_capabilities() {
        let caps = extract(vec![("printer-name", 0x42, "Quiet 200")]).capabilities;
        assert!(caps.supported_media_sizes.is_empty());
        assert!(caps.supported_media_types.is_empty());
        assert!(caps.color_modes.is_empty());
        assert!(caps.duplex_modes.is_empty());
        assert!(caps.resolutions.is_empty());
        assert!(caps.print_qualities.is_empty());
        assert_eq!(caps.supported_protocols, vec![Protocol::IPP], "only IPP, which this source speaks");
    }

    /// PWG media sizes are in hundredths of a millimetre and are not whole millimetres:
    /// na_letter_8.5x11in is 21590 x 27940 (215.9 x 279.4), na_legal 21590 x 35560
    /// (215.9 x 355.6), na_executive 18415 x 26670 (184.15 x 266.7). The whole-mm value is
    /// the nearest one, as Letter was always shown as 216 x 279. Truncating gave 215 x 279.
    fn size_of(name: &'static str, x: &'static str, y: &'static str) -> MediaSize {
        let caps = extract(vec![
            ("media-size-supported", 0x34, ""),
            ("media-size-supported", 0x4A, "x-dimension"),
            ("media-size-supported", 0x21, x),
            ("media-size-supported", 0x4A, "y-dimension"),
            ("media-size-supported", 0x21, y),
            ("media-size-supported", 0x4A, "media-size-name"),
            ("media-size-supported", 0x44, name),
            ("media-size-supported", 0x37, ""),
        ])
        .capabilities;
        caps.supported_media_sizes.into_iter().next().expect("one size")
    }

    #[test]
    fn media_sizes_round_to_the_nearest_millimetre_not_down() {
        let letter = size_of("na_letter_8.5x11in", "21590", "27940");
        assert_eq!((letter.width_mm, letter.height_mm), (216, 279));
        let legal = size_of("na_legal_8.5x14in", "21590", "35560");
        assert_eq!((legal.width_mm, legal.height_mm), (216, 356));
        let executive = size_of("na_executive_7.25x10.5in", "18415", "26670");
        assert_eq!((executive.width_mm, executive.height_mm), (184, 267));
    }

    #[test]
    fn whole_millimetre_sizes_are_unchanged() {
        let a4 = size_of("iso_a4_210x297mm", "21000", "29700");
        assert_eq!((a4.width_mm, a4.height_mm), (210, 297));
        let a3 = size_of("iso_a3_297x420mm", "29700", "42000");
        assert_eq!((a3.width_mm, a3.height_mm), (297, 420));
    }

    /// Many printers send only `media-supported`, a list of PWG 5101.1 self-describing names
    /// (class_name_WxH, in mm or in), and no `media-size-supported` collections. The names
    /// are the registry's; the dimensions below are written by hand from the name:
    /// iso_a4_210x297mm = 210 x 297, na_letter_8.5x11in = 215.9 x 279.4 (216 x 279),
    /// na_legal_8.5x14in = 215.9 x 355.6 (216 x 356), iso_a3_297x420mm = 297 x 420.
    /// custom_min_* and custom_max_* are the limits of a custom range, not paper sizes.
    #[test]
    fn media_supported_names_give_sizes_when_there_are_no_size_collections() {
        let caps = extract(vec![
            ("media-supported", 0x44, "iso_a4_210x297mm"),
            ("media-supported", 0x44, "na_letter_8.5x11in"),
            ("media-supported", 0x44, "na_legal_8.5x14in"),
            ("media-supported", 0x44, "iso_a3_297x420mm"),
            ("media-supported", 0x44, "custom_min_89x127mm"),
            ("media-supported", 0x44, "custom_max_320x1200mm"),
            ("media-supported", 0x44, "something-the-printer-invented"),
        ])
        .capabilities;
        let got: Vec<(&str, u32, u32)> = caps
            .supported_media_sizes
            .iter()
            .map(|s| (s.name.as_str(), s.width_mm, s.height_mm))
            .collect();
        assert_eq!(
            got,
            vec![
                ("iso_a4_210x297mm", 210, 297),
                ("na_letter_8.5x11in", 216, 279),
                ("na_legal_8.5x14in", 216, 356),
                ("iso_a3_297x420mm", 297, 420),
            ]
        );
        assert!(caps.supported_media_sizes.iter().all(|s| !s.is_custom));
    }

    #[test]
    fn size_collections_win_over_the_name_list() {
        let caps = extract(vec![
            ("media-size-supported", 0x34, ""),
            ("media-size-supported", 0x4A, "x-dimension"),
            ("media-size-supported", 0x21, "14800"),
            ("media-size-supported", 0x4A, "y-dimension"),
            ("media-size-supported", 0x21, "21000"),
            ("media-size-supported", 0x4A, "media-size-name"),
            ("media-size-supported", 0x44, "iso_a5_148x210mm"),
            ("media-size-supported", 0x37, ""),
            ("media-supported", 0x44, "iso_a4_210x297mm"),
        ])
        .capabilities;
        let names: Vec<&str> = caps.supported_media_sizes.iter().map(|s| s.name.as_str()).collect();
        assert_eq!(names, vec!["iso_a5_148x210mm"]);
    }

    #[test]
    fn names_that_are_not_sizes_give_no_sizes() {
        let caps = extract(vec![
            ("media-supported", 0x44, "custom_min_89x127mm"),
            ("media-supported", 0x44, "auto"),
        ])
        .capabilities;
        assert!(caps.supported_media_sizes.is_empty());
    }

    /// IANA IPP registry (print-quality): 3 draft, 4 normal, 5 high. There is no 6. A value
    /// the registry does not define is kept as the device's own number, not named Photo.
    #[test]
    fn print_quality_enums_follow_the_registry_and_do_not_invent_photo() {
        let q = |value: &'static str| {
            extract(vec![("print-quality-supported", 0x23, value)]).capabilities.print_qualities
        };
        assert_eq!(q("3"), vec![PrintQuality::Draft]);
        assert_eq!(q("4"), vec![PrintQuality::Normal]);
        assert_eq!(q("5"), vec![PrintQuality::High]);
        assert_eq!(q("6"), vec![PrintQuality::Custom("6".to_string())]);
    }

    /// IANA IPP registry (print-color-mode): the monochrome family is monochrome,
    /// process-monochrome, auto-monochrome, bi-level and process-bi-level. A printer that
    /// reports only those is a monochrome printer, not an unknown one.
    #[test]
    fn the_monochrome_family_of_print_color_modes_is_monochrome() {
        for keyword in ["monochrome", "process-monochrome", "auto-monochrome", "bi-level", "process-bi-level"] {
            let caps = extract(vec![("print-color-mode-supported", 0x44, keyword)]).capabilities;
            assert_eq!(caps.color_modes, vec![ColorMode::Monochrome], "{keyword}");
        }
        let both = extract(vec![
            ("print-color-mode-supported", 0x44, "auto"),
            ("print-color-mode-supported", 0x44, "color"),
            ("print-color-mode-supported", 0x44, "process-monochrome"),
        ])
        .capabilities;
        assert_eq!(both.color_modes, vec![ColorMode::Monochrome, ColorMode::Color]);
    }

    /// sides-supported (registry): one-sided, two-sided-long-edge, two-sided-short-edge.
    /// One-sided is only reported when the device lists it.
    #[test]
    fn one_sided_is_only_reported_when_the_device_lists_it() {
        let sides = |values: Vec<&'static str>| {
            extract(values.into_iter().map(|v| ("sides-supported", 0x44, v)).collect())
                .capabilities
                .duplex_modes
        };
        assert_eq!(sides(vec!["one-sided"]), vec![DuplexMode::None]);
        assert_eq!(sides(vec!["one-sided", "two-sided-long-edge"]), vec![DuplexMode::None, DuplexMode::Auto]);
        assert_eq!(sides(vec!["two-sided-short-edge"]), vec![DuplexMode::Auto]);
    }

    /// color-supported is a boolean, not a list of modes. `true` says the device prints in
    /// colour; it does not say it offers a monochrome mode, though colour devices do. The
    /// mode list is then derived from that boolean, so its claim carries a lower confidence
    /// than a list the device sent itself (print-color-mode-supported). The model has no
    /// "derived" field; the confidence is the only place this difference can be kept.
    #[test]
    fn a_colour_mode_list_derived_from_color_supported_is_less_trusted_than_a_reported_one() {
        let confidence = |rows: Vec<(&'static str, u8, &'static str)>| {
            extract(rows)
                .capabilities
                .attribute_evidence
                .get(attribute::COLOR_MODES)
                .map(|claim| claim.confidence)
                .expect("a colour mode claim")
        };
        let reported = confidence(vec![
            ("print-color-mode-supported", 0x44, "color"),
            ("print-color-mode-supported", 0x44, "monochrome"),
        ]);
        let derived = confidence(vec![("color-supported", 0x22, "true")]);
        assert!((reported - 0.9).abs() < 1e-6, "reported list keeps 0.9, got {reported}");
        assert!((derived - 0.6).abs() < 1e-6, "derived list is 0.6, got {derived}");
    }
}

#[cfg(test)]
mod tls_pin_gate_tests {
    use super::*;
    use crate::ipp::{lookup_tls_pin, set_tls_pin};

    // 64 hex characters, a hand-written fingerprint (the stored form is lowercase hex).
    const FP: &str = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    #[test]
    fn no_stored_pin_means_plain_ipp_and_no_self_signed() {
        assert_eq!(lookup_tls_pin("extractor-nopin.test", 443), None);
        assert_eq!(IppCapabilityExtractor::tls_settings_for("extractor-nopin.test", 443), (false, "ipp"));
    }

    #[test]
    fn a_stored_pin_turns_on_the_pinned_https_path_for_that_host_and_port_only() {
        assert!(set_tls_pin("extractor-pinned.test", 443, FP));
        assert_eq!(IppCapabilityExtractor::tls_settings_for("extractor-pinned.test", 443), (true, "ipps"));
        // Another port and another host are not the pinned endpoint.
        assert_eq!(IppCapabilityExtractor::tls_settings_for("extractor-pinned.test", 8443), (false, "ipp"));
        assert_eq!(IppCapabilityExtractor::tls_settings_for("extractor-other.test", 443), (false, "ipp"));
        // Clearing the pin turns it back off: the flag is a consequence of having a pin.
        assert!(set_tls_pin("extractor-pinned.test", 443, ""));
        assert_eq!(IppCapabilityExtractor::tls_settings_for("extractor-pinned.test", 443), (false, "ipp"));
    }
}

/// Area E batch E1: whole-row tests for 6.13, 6.20 and 6.36.
/// Written, not compiled, not run.
#[cfg(test)]
mod area_e_row_tests {
    use super::*;
    use crate::capabilities::provenance::CapabilitySource;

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

    /// Row 6.13: Tray 1, Tray 2, Tray 3 and a manual keyword each come back as the
    /// printer's own keyword with a positional id, and capacity stays unknown.
    #[test]
    fn row_6_13_three_trays_and_manual_keep_the_printers_keywords() {
        let r = extract(vec![
            ("media-source-supported", 0x44, "tray-1"),
            ("media-source-supported", 0x44, "tray-2"),
            ("media-source-supported", 0x44, "tray-3"),
            ("media-source-supported", 0x44, "manual"),
        ]);
        let trays = r.capabilities.input_trays;
        assert_eq!(
            trays.iter().map(|t| (t.id.as_str(), t.name.as_str())).collect::<Vec<_>>(),
            vec![("tray-1", "tray-1"), ("tray-2", "tray-2"), ("tray-3", "tray-3"), ("tray-4", "manual")]
        );
        assert!(trays.iter().all(|t| t.capacity.is_none() && t.current_level.is_none()));
        assert!(trays.iter().all(|t| t.supported_media_types.is_empty() && t.supported_media_sizes.is_empty()));
    }

    #[test]
    fn row_6_13_no_media_source_keywords_means_no_trays() {
        let r = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert!(r.capabilities.input_trays.is_empty());
    }

    /// Row 6.20: all six pages-per-sheet values from the spec, in order, with evidence
    /// from IPP; a device that sends none claims none.
    #[test]
    fn row_6_20_pages_per_sheet_one_to_sixteen_and_silence() {
        let r = extract(vec![
            ("number-up-supported", 0x21, "1"),
            ("number-up-supported", 0x21, "2"),
            ("number-up-supported", 0x21, "4"),
            ("number-up-supported", 0x21, "6"),
            ("number-up-supported", 0x21, "9"),
            ("number-up-supported", 0x21, "16"),
        ]);
        assert_eq!(r.capabilities.pages_per_sheet_supported, vec![1, 2, 4, 6, 9, 16]);
        let claim = r
            .capabilities
            .attribute_evidence
            .get(attribute::PAGES_PER_SHEET)
            .expect("evidence recorded");
        assert_eq!(claim.source, CapabilitySource::Ipp);
        let silent = extract(vec![("printer-name", 0x42, "Quiet 200")]);
        assert!(silent.capabilities.pages_per_sheet_supported.is_empty());
        assert!(!silent.capabilities.attribute_evidence.contains(attribute::PAGES_PER_SHEET));
    }

    /// Row 6.36: each attribute the extractor reports carries value, source, confidence
    /// and observed time; confidence is in 0..=1; and an attribute the device did not
    /// send has no claim, so it is never shown as supported.
    #[test]
    fn row_6_36_every_reported_attribute_has_value_source_confidence_and_time() {
        let r = extract(vec![
            ("color-supported", 0x22, "true"),
            ("sides-supported", 0x44, "one-sided"),
            ("sides-supported", 0x44, "two-sided-long-edge"),
            ("printer-resolution-supported", 0x32, "600x600dpi"),
            ("number-up-supported", 0x21, "1"),
            ("number-up-supported", 0x21, "2"),
            ("copies-supported", 0x33, "1-99"),
        ]);
        let evidence = &r.capabilities.attribute_evidence;
        for name in [
            attribute::COLOR_MODES,
            attribute::DUPLEX_MODES,
            attribute::RESOLUTIONS,
            attribute::PAGES_PER_SHEET,
        ] {
            let claim = evidence.get(name).unwrap_or_else(|| panic!("no claim for {name}"));
            assert_eq!(claim.attribute, name);
            assert!(!claim.value.is_null(), "{name} has a value");
            assert_eq!(claim.source, CapabilitySource::Ipp, "{name} source");
            assert!((0.0..=1.0).contains(&claim.confidence), "{name} confidence");
            assert!(claim.observed_at <= chrono::Utc::now(), "{name} observed_at is not in the future");
        }
        // The device did not send these, so there is no claim for them.
        assert!(!evidence.contains(attribute::FINISHING_OPTIONS));
        assert!(!evidence.contains(attribute::BORDERLESS));
        assert!(!evidence.contains(attribute::PRINT_SCALING));
    }
}

/// Area E batch E2: whole-row tests for 6.3, 6.27, 6.34 and 6.35.
/// Written, not compiled, not run.
#[cfg(test)]
mod area_e_row_tests_e2 {
    use super::*;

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

    fn size_rows(
        name: &'static str,
        x: &'static str,
        y: &'static str,
    ) -> Vec<(&'static str, u8, &'static str)> {
        vec![
            ("media-size-supported", 0x34, ""),
            ("media-size-supported", 0x4A, "x-dimension"),
            ("media-size-supported", 0x21, x),
            ("media-size-supported", 0x4A, "y-dimension"),
            ("media-size-supported", 0x21, y),
            ("media-size-supported", 0x4A, "media-size-name"),
            ("media-size-supported", 0x44, name),
            ("media-size-supported", 0x37, ""),
        ]
    }

    /// Row 6.3, paper sizes: A3, A4, A5, A6, Letter, Legal, Executive are each read with
    /// their real dimensions (nearest millimetre).
    #[test]
    fn row_6_3_the_seven_named_paper_sizes_are_read() {
        let mut rows = Vec::new();
        rows.extend(size_rows("iso_a3_297x420mm", "29700", "42000"));
        rows.extend(size_rows("iso_a4_210x297mm", "21000", "29700"));
        rows.extend(size_rows("iso_a5_148x210mm", "14800", "21000"));
        rows.extend(size_rows("iso_a6_105x148mm", "10500", "14800"));
        rows.extend(size_rows("na_letter_8.5x11in", "21590", "27940"));
        rows.extend(size_rows("na_legal_8.5x14in", "21590", "35560"));
        rows.extend(size_rows("na_executive_7.25x10.5in", "18415", "26670"));
        let sizes = extract(rows).capabilities.supported_media_sizes;
        let got: Vec<(&str, u32, u32)> = sizes
            .iter()
            .map(|s| (s.name.as_str(), s.width_mm, s.height_mm))
            .collect();
        assert_eq!(
            got,
            vec![
                ("iso_a3_297x420mm", 297, 420),
                ("iso_a4_210x297mm", 210, 297),
                ("iso_a5_148x210mm", 148, 210),
                ("iso_a6_105x148mm", 105, 148),
                ("na_letter_8.5x11in", 216, 279),
                ("na_legal_8.5x14in", 216, 356),
                ("na_executive_7.25x10.5in", 184, 267),
            ]
        );
    }

    /// Row 6.3, colour, duplex with edges, quality, dpi and media types. Photo quality has
    /// no IPP value (print-quality is 3, 4, 5), so it is never produced from IPP.
    #[test]
    fn row_6_3_colour_duplex_edges_quality_dpi_and_media_types() {
        let r = extract(vec![
            ("print-color-mode-supported", 0x44, "monochrome"),
            ("print-color-mode-supported", 0x44, "color"),
            ("sides-supported", 0x44, "one-sided"),
            ("sides-supported", 0x44, "two-sided-long-edge"),
            ("sides-supported", 0x44, "two-sided-short-edge"),
            ("print-quality-supported", 0x23, "3"),
            ("print-quality-supported", 0x23, "4"),
            ("print-quality-supported", 0x23, "5"),
            ("printer-resolution-supported", 0x32, "300x300dpi"),
            ("printer-resolution-supported", 0x32, "600x600dpi"),
            ("media-type-supported", 0x44, "stationery"),
            ("media-type-supported", 0x44, "stationery-heavyweight"),
            ("media-type-supported", 0x44, "stationery-lightweight"),
            ("media-type-supported", 0x44, "photographic-glossy"),
            ("media-type-supported", 0x44, "photographic-matte"),
            ("media-type-supported", 0x44, "labels"),
            ("media-type-supported", 0x44, "envelope"),
            ("media-type-supported", 0x44, "cardstock"),
            ("media-type-supported", 0x44, "x-vendor-special"),
        ]);
        let c = r.capabilities;
        assert_eq!(c.color_modes, vec![ColorMode::Monochrome, ColorMode::Color]);
        assert_eq!(c.duplex_modes, vec![DuplexMode::None, DuplexMode::Auto]);
        assert_eq!(c.duplex_long_edge, Some(true));
        assert_eq!(c.duplex_short_edge, Some(true));
        assert_eq!(
            c.print_qualities,
            vec![PrintQuality::Draft, PrintQuality::Normal, PrintQuality::High]
        );
        assert!(!c.print_qualities.contains(&PrintQuality::Photo));
        assert_eq!(
            c.resolutions.iter().map(|x| x.horizontal_dpi).collect::<Vec<_>>(),
            vec![300, 600]
        );
        assert_eq!(
            c.supported_media_types,
            vec![
                MediaType::Plain,
                MediaType::Thick,
                MediaType::Thin,
                MediaType::Glossy,
                MediaType::Matte,
                MediaType::Labels,
                MediaType::Envelope,
                MediaType::Cardstock,
                MediaType::Custom("x-vendor-special".to_string()),
            ]
        );
        assert!(c.attribute_evidence.contains(attribute::DUPLEX_EDGES));
    }

    #[test]
    fn row_6_3_one_edge_only_and_no_sides_at_all() {
        let long_only = extract(vec![
            ("sides-supported", 0x44, "one-sided"),
            ("sides-supported", 0x44, "two-sided-long-edge"),
        ])
        .capabilities;
        assert_eq!(long_only.duplex_long_edge, Some(true));
        assert_eq!(long_only.duplex_short_edge, Some(false));
        let silent = extract(vec![("printer-name", 0x42, "Quiet 200")]).capabilities;
        assert_eq!(silent.duplex_long_edge, None);
        assert_eq!(silent.duplex_short_edge, None);
        assert!(!silent.attribute_evidence.contains(attribute::DUPLEX_EDGES));
    }

    #[test]
    fn row_6_3_edge_answers_survive_a_silent_source_in_a_merge() {
        let mut stated = PrinterCapabilities::default();
        stated.duplex_long_edge = Some(true);
        stated.duplex_short_edge = Some(false);
        let mut base = PrinterCapabilities::default();
        base.merge(stated.clone());
        assert_eq!(base.duplex_long_edge, Some(true));
        assert_eq!(base.duplex_short_edge, Some(false));
        base.merge(PrinterCapabilities::default());
        assert_eq!(base.duplex_long_edge, Some(true));
        assert_eq!(base.duplex_short_edge, Some(false));
    }

    /// Row 6.27: collate is stated-able, stated-unable or silent; a merge keeps a stated
    /// answer when the other source is silent.
    #[test]
    fn row_6_27_collate_three_states_and_merge() {
        let able = extract(vec![(
            "multiple-document-handling-supported",
            0x44,
            "separate-documents-collated-copies",
        )])
        .capabilities;
        let unable = extract(vec![(
            "multiple-document-handling-supported",
            0x44,
            "separate-documents-uncollated-copies",
        )])
        .capabilities;
        let silent = PrinterCapabilities::default();
        assert_eq!(able.collation_supported, Some(true));
        assert_eq!(unable.collation_supported, Some(false));
        assert_eq!(silent.collation_supported, None);
        let mut merged = PrinterCapabilities::default();
        merged.merge(able);
        merged.merge(silent.clone());
        assert_eq!(merged.collation_supported, Some(true));
        let mut merged2 = PrinterCapabilities::default();
        merged2.merge(unable);
        merged2.merge(silent);
        assert_eq!(merged2.collation_supported, Some(false));
    }

    /// Row 6.34: min and max copies when the device states them, none when it does not,
    /// and a merge keeps the tighter range.
    #[test]
    fn row_6_34_copies_range_absence_and_tighter_merge() {
        let r = extract(vec![("copies-supported", 0x33, "1-99")]).capabilities;
        assert_eq!((r.copies_min, r.copies_max, r.copies_default), (Some(1), Some(99), None));
        let none = extract(vec![("printer-name", 0x42, "Quiet 200")]).capabilities;
        assert_eq!((none.copies_min, none.copies_max, none.copies_default), (None, None, None));
        let mut a = extract(vec![("copies-supported", 0x33, "1-99")]).capabilities;
        let b = extract(vec![("copies-supported", 0x33, "1-20")]).capabilities;
        a.merge(b);
        assert_eq!((a.copies_min, a.copies_max), (Some(1), Some(20)));
    }

    /// Row 6.35: options are not the same for every printer. A colour duplex device and a
    /// plain mono one produce different sets, and an unknown device claims nothing.
    #[test]
    fn row_6_35_two_printers_do_not_share_a_fixed_option_set() {
        let rich = extract(vec![
            ("color-supported", 0x22, "true"),
            ("sides-supported", 0x44, "one-sided"),
            ("sides-supported", 0x44, "two-sided-long-edge"),
            ("finishings-supported", 0x23, "4"),
        ])
        .capabilities;
        let plain = extract(vec![
            ("color-supported", 0x22, "false"),
            ("sides-supported", 0x44, "one-sided"),
        ])
        .capabilities;
        assert_ne!(rich.color_modes, plain.color_modes);
        assert_eq!(plain.color_modes, vec![ColorMode::Monochrome]);
        assert_eq!(plain.duplex_modes, vec![DuplexMode::None]);
        assert_eq!(plain.duplex_long_edge, Some(false));
        assert!(plain.finishing_options.is_empty());
        assert!(rich.finishing_options.contains(&FinishingOption::Staple));
        let unknown = PrinterCapabilities::default();
        assert!(unknown.color_modes.is_empty() && unknown.duplex_modes.is_empty());
        assert!(unknown.supported_media_sizes.is_empty() && unknown.finishing_options.is_empty());
        assert_eq!(unknown.confidence, 0.0);
    }
}

// --- 31.7: the consumables an IPP printer reports about itself ----------------------------------
//
// IPP says which markers exist and what they are: marker-levels (0-100, or an out-of-band value for
// unknown), marker-colors (a #RRGGBB value, or "none" for a marker with no colour such as a waste
// bottle), marker-names (the model's own cartridge name) and marker-types (toner, ink, drum, fuser,
// waste-toner...). Nothing in this tree read any of them before Kotlin's IppMarkerSupplies.kt, so a
// printer that reports its consumables only over IPP was shown as "not reported" while it was
// answering the question. The decode moves here; the rules are the Kotlin file's rules, kept.
//
// Nothing is inferred: a level outside 0-100 is not a level and is dropped rather than clamped, and a
// marker whose type the printer did not name is Other, never Ink.

use serde_json::json;

/// capabilitiesJson key holding what the last answer said, so the decision engine can read it later.
pub const MARKER_SUPPLIES_KEY: &str = "ippMarkerSupplies";
/// capabilitiesJson key holding when that answer was read.
pub const MARKER_SUPPLIES_VERIFIED_AT_KEY: &str = "ippMarkerSuppliesVerifiedAt";
/// Where a supply level came from, spelled the same as the Kotlin constant.
pub const SUPPLY_SOURCE: &str = "IPP_GET_PRINTER_ATTRIBUTES";

#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum SupplyKind {
    Ink,
    Toner,
    Drum,
    Fuser,
    WasteToner,
    MaintenanceKit,
    Other,
}

impl SupplyKind {
    /// The printer's own word for the marker type. Anything unrecognised is Other: a supply whose
    /// kind the device did not name must never be reported as ink.
    pub fn parse(raw: &str) -> SupplyKind {
        match raw.trim().to_ascii_lowercase().as_str() {
            "toner" => SupplyKind::Toner,
            "ink" => SupplyKind::Ink,
            "drum" | "photoconductor" => SupplyKind::Drum,
            "fuser" => SupplyKind::Fuser,
            "wastetoner" | "waste-toner" | "waste_toner" | "waste" => SupplyKind::WasteToner,
            "maintenance" | "maintenancekit" | "maintenance-kit" | "maintenance_kit" => {
                SupplyKind::MaintenanceKit
            }
            _ => SupplyKind::Other,
        }
    }

    /// The name the stored JSON carries, which is the Kotlin enum's `name`.
    pub fn as_str(&self) -> &'static str {
        match self {
            SupplyKind::Ink => "INK",
            SupplyKind::Toner => "TONER",
            SupplyKind::Drum => "DRUM",
            SupplyKind::Fuser => "FUSER",
            SupplyKind::WasteToner => "WASTE_TONER",
            SupplyKind::MaintenanceKit => "MAINTENANCE_KIT",
            SupplyKind::Other => "OTHER",
        }
    }
}

/// One reported supply level. `level_percent` None means the printer did not report a usable level.
#[derive(Debug, Clone, PartialEq, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReportedSupply {
    pub channel: String,
    pub kind: SupplyKind,
    pub level_percent: Option<i32>,
    pub source: String,
    pub name: Option<String>,
}

/// Every value the printer gave for one marker attribute, in the order it listed them.
///
/// A marker set arrives as one attribute repeated, or as one comma-separated value, depending on the
/// device, so both are split the same way. Out-of-band values ("unknown", "no-value") carry no
/// payload and are not values.
fn marker_values(attributes: &[ReportedAttribute], name: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for row in attributes {
        if row.is_out_of_band() || !row.name.eq_ignore_ascii_case(name) {
            continue;
        }
        for piece in row
            .value
            .split(|c| c == ',' || c == ';' || c == '\n' || c == '[' || c == ']')
        {
            let trimmed = piece.trim();
            if !trimmed.is_empty() {
                out.push(trimmed.to_string());
            }
        }
    }
    out
}

/// The channel the forecast and the supply view key on. A colour the map knows becomes its letter,
/// which is what inkLevelsJson already uses; anything else keeps the printer's own name, so a photo
/// black or a light cyan is not folded into K or C. "none" (no colour at all) is not a channel name,
/// so the name is used, and only when both are missing does the position name it.
fn channel_for(color: &str, name: &str, index: usize) -> String {
    match color.to_ascii_uppercase().as_str() {
        "#000000" => return "K".to_string(),
        "#00FFFF" => return "C".to_string(),
        "#FF00FF" => return "M".to_string(),
        "#FFFF00" => return "Y".to_string(),
        _ => {}
    }
    if name.is_empty() {
        format!("marker-{}", index + 1)
    } else {
        name.to_string()
    }
}

/// The markers these attributes report, in the order the printer listed them, or None when it
/// reported no usable marker-levels at all - which is not the same as reporting none.
pub fn marker_supplies(attributes: &[ReportedAttribute]) -> Option<Vec<ReportedSupply>> {
    let levels = marker_values(attributes, "marker-levels");
    if levels.is_empty() {
        return None;
    }
    let colors = marker_values(attributes, "marker-colors");
    let names = marker_values(attributes, "marker-names");
    let types = marker_values(attributes, "marker-types");
    let mut out: Vec<ReportedSupply> = Vec::new();
    for (index, raw) in levels.iter().enumerate() {
        let level = match raw.trim().parse::<i32>() {
            Ok(value) => value,
            Err(_) => continue,
        };
        if !(0..=100).contains(&level) {
            continue;
        }
        let name = names
            .get(index)
            .map(|value| value.trim().to_string())
            .unwrap_or_default();
        let color = colors
            .get(index)
            .map(|value| value.trim().to_string())
            .unwrap_or_default();
        out.push(ReportedSupply {
            channel: channel_for(&color, &name, index),
            kind: SupplyKind::parse(types.get(index).map(|value| value.as_str()).unwrap_or("")),
            level_percent: Some(level),
            source: SUPPLY_SOURCE.to_string(),
            name: if name.is_empty() { None } else { Some(name) },
        });
    }
    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

/// Stores the supplies into the capabilities JSON, or None when there is nothing to store. The keys
/// and the entry shape are the Kotlin file's, so a stored answer written before this port still reads.
pub fn with_marker_supplies(
    existing_json: &str,
    supplies: Option<&[ReportedSupply]>,
    verified_at_ms: i64,
) -> Option<String> {
    let supplies = supplies?;
    if supplies.is_empty() {
        return None;
    }
    let trimmed = existing_json.trim();
    let mut root: serde_json::Value = if trimmed.is_empty() {
        json!({})
    } else {
        serde_json::from_str(trimmed).unwrap_or_else(|_| json!({}))
    };
    if !root.is_object() {
        root = json!({});
    }
    let entries: Vec<serde_json::Value> = supplies
        .iter()
        .map(|supply| {
            let mut entry = json!({
                "channel": supply.channel,
                "kind": supply.kind.as_str(),
                "level": supply.level_percent.unwrap_or(-1),
            });
            if let Some(name) = &supply.name {
                entry["name"] = json!(name);
            }
            entry
        })
        .collect();
    root[MARKER_SUPPLIES_KEY] = json!(entries);
    root[MARKER_SUPPLIES_VERIFIED_AT_KEY] = json!(verified_at_ms);
    Some(root.to_string())
}

/// What a stored capabilities JSON holds, or None when no marker answer was ever stored.
pub fn stored_marker_supplies(capabilities_json: &str) -> Option<Vec<ReportedSupply>> {
    let trimmed = capabilities_json.trim();
    let root: serde_json::Value =
        serde_json::from_str(if trimmed.is_empty() { "{}" } else { trimmed }).ok()?;
    let array = root.get(MARKER_SUPPLIES_KEY)?.as_array()?;
    let mut out: Vec<ReportedSupply> = Vec::new();
    for entry in array {
        let channel = entry
            .get("channel")
            .and_then(|value| value.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        if channel.is_empty() {
            continue;
        }
        let level = entry
            .get("level")
            .and_then(|value| value.as_i64())
            .map(|value| value as i32)
            .filter(|value| (0..=100).contains(value));
        let name = entry
            .get("name")
            .and_then(|value| value.as_str())
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty());
        out.push(ReportedSupply {
            channel,
            kind: SupplyKind::parse(
                entry
                    .get("kind")
                    .and_then(|value| value.as_str())
                    .unwrap_or(""),
            ),
            level_percent: level,
            source: SUPPLY_SOURCE.to_string(),
            name,
        });
    }
    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

#[cfg(test)]
mod marker_supplies_tests {
    use super::*;

    fn attribute(name: &str, value: &str) -> ReportedAttribute {
        ReportedAttribute {
            name: name.to_string(),
            tag: TAG_INTEGER,
            value: value.to_string(),
            group: "printer-description".to_string(),
        }
    }

    fn out_of_band(name: &str, value: &str) -> ReportedAttribute {
        ReportedAttribute {
            name: name.to_string(),
            tag: 0x13,
            value: value.to_string(),
            group: "printer-description".to_string(),
        }
    }

    #[test]
    fn four_markers_become_four_channels_in_the_printers_order() {
        let attributes = vec![
            attribute("marker-levels", "100,80,60,40"),
            attribute("marker-colors", "#000000,#00FFFF,#FF00FF,#FFFF00"),
            attribute("marker-names", "Black,Cyan,Magenta,Yellow"),
            attribute("marker-types", "toner,toner,toner,toner"),
        ];
        let supplies = marker_supplies(&attributes).expect("four markers");
        assert_eq!(supplies.len(), 4);
        let channels: Vec<&str> = supplies.iter().map(|s| s.channel.as_str()).collect();
        assert_eq!(channels, vec!["K", "C", "M", "Y"]);
        assert_eq!(supplies[0].level_percent, Some(100));
        assert_eq!(supplies[3].level_percent, Some(40));
        assert!(supplies.iter().all(|s| s.kind == SupplyKind::Toner));
        assert_eq!(supplies[0].name.as_deref(), Some("Black"));
    }

    #[test]
    fn a_level_outside_zero_to_hundred_is_dropped_not_clamped() {
        let attributes = vec![
            attribute("marker-levels", "150,-1,50"),
            attribute("marker-names", "A,B,C"),
        ];
        let supplies = marker_supplies(&attributes).expect("one usable marker");
        assert_eq!(supplies.len(), 1);
        assert_eq!(supplies[0].level_percent, Some(50));
        assert_eq!(supplies[0].channel, "C");
    }

    #[test]
    fn an_out_of_band_level_is_not_a_level() {
        let attributes = vec![
            out_of_band("marker-levels", "unknown"),
            attribute("marker-levels", "30"),
        ];
        let supplies = marker_supplies(&attributes).expect("one usable marker");
        assert_eq!(supplies.len(), 1);
        assert_eq!(supplies[0].level_percent, Some(30));
    }

    #[test]
    fn no_marker_levels_is_none_rather_than_an_empty_answer() {
        let attributes = vec![attribute("marker-names", "Black")];
        assert!(marker_supplies(&attributes).is_none());
    }

    #[test]
    fn a_marker_with_no_colour_keeps_its_name() {
        let attributes = vec![
            attribute("marker-levels", "10"),
            attribute("marker-colors", "none"),
            attribute("marker-names", "Waste Toner Box"),
            attribute("marker-types", "waste-toner"),
        ];
        let supplies = marker_supplies(&attributes).expect("one marker");
        assert_eq!(supplies[0].channel, "Waste Toner Box");
        assert_eq!(supplies[0].kind, SupplyKind::WasteToner);
    }

    #[test]
    fn a_marker_with_no_colour_and_no_name_is_named_by_its_position() {
        let attributes = vec![attribute("marker-levels", "10,20")];
        let supplies = marker_supplies(&attributes).expect("two markers");
        assert_eq!(supplies[0].channel, "marker-1");
        assert_eq!(supplies[1].channel, "marker-2");
    }

    #[test]
    fn an_unnamed_type_is_other_never_ink() {
        assert_eq!(SupplyKind::parse(""), SupplyKind::Other);
        assert_eq!(SupplyKind::parse("glitter"), SupplyKind::Other);
        assert_eq!(SupplyKind::parse("INK"), SupplyKind::Ink);
        assert_eq!(SupplyKind::parse("photoconductor"), SupplyKind::Drum);
        assert_eq!(SupplyKind::parse("maintenance-kit"), SupplyKind::MaintenanceKit);
    }

    #[test]
    fn a_colour_that_is_not_one_of_the_four_keeps_its_name() {
        let attributes = vec![
            attribute("marker-levels", "55"),
            attribute("marker-colors", "#123456"),
            attribute("marker-names", "Photo Black"),
        ];
        let supplies = marker_supplies(&attributes).expect("one marker");
        assert_eq!(supplies[0].channel, "Photo Black");
    }

    #[test]
    fn the_stored_answer_reads_back_as_it_was_written() {
        let attributes = vec![
            attribute("marker-levels", "70,20"),
            attribute("marker-colors", "#000000,#FFFF00"),
            attribute("marker-names", "Black,Yellow"),
            attribute("marker-types", "toner,toner"),
        ];
        let supplies = marker_supplies(&attributes).expect("two markers");
        let stored = with_marker_supplies("{}", Some(&supplies), 1_700_000_000_000)
            .expect("stored json");
        let root: serde_json::Value = serde_json::from_str(&stored).unwrap();
        assert_eq!(root[MARKER_SUPPLIES_VERIFIED_AT_KEY], json!(1_700_000_000_000i64));
        assert_eq!(root[MARKER_SUPPLIES_KEY][0]["kind"], json!("TONER"));
        assert_eq!(root[MARKER_SUPPLIES_KEY][1]["channel"], json!("Y"));
        let read_back = stored_marker_supplies(&stored).expect("read back");
        assert_eq!(read_back, supplies);
    }

    #[test]
    fn the_stored_answer_keeps_the_rest_of_the_capabilities() {
        let supplies = marker_supplies(&[attribute("marker-levels", "42")]).expect("one marker");
        let stored = with_marker_supplies(r#"{"model":"LaserJet"}"#, Some(&supplies), 5)
            .expect("stored json");
        let root: serde_json::Value = serde_json::from_str(&stored).unwrap();
        assert_eq!(root["model"], json!("LaserJet"));
    }

    #[test]
    fn nothing_to_store_is_none() {
        assert!(with_marker_supplies("{}", None, 1).is_none());
        assert!(with_marker_supplies("{}", Some(&[]), 1).is_none());
    }

    #[test]
    fn an_answer_that_was_never_stored_reads_as_none() {
        assert!(stored_marker_supplies("").is_none());
        assert!(stored_marker_supplies("{}").is_none());
        assert!(stored_marker_supplies("not json").is_none());
        assert!(stored_marker_supplies(r#"{"ippMarkerSupplies":[{"level":50}]}"#).is_none());
    }
}
#[cfg(test)]
mod job_setting_tests {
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

    /// media-{top,bottom,left,right}-margin-supported, 423 = 4.23 mm.
    fn quartet() -> Vec<(&'static str, u8, &'static str)> {
        vec![
            ("media-top-margin-supported", 0x21, "423"),
            ("media-bottom-margin-supported", 0x21, "423"),
            ("media-left-margin-supported", 0x21, "423"),
            ("media-right-margin-supported", 0x21, "423"),
        ]
    }

    fn all_four_members() -> Vec<(&'static str, u8, &'static str)> {
        vec![
            ("media-col-supported", 0x44, "media-top-margin"),
            ("media-col-supported", 0x44, "media-bottom-margin"),
            ("media-col-supported", 0x44, "media-left-margin"),
            ("media-col-supported", 0x44, "media-right-margin"),
        ]
    }

    /// The whole margin path: the quartet gives the smallest printable margin on each edge,
    /// media-col-supported says the device takes them on a job, and both are reported.
    #[test]
    fn a_device_that_accepts_all_four_margins_offers_the_setting() {
        let mut rows = quartet();
        rows.extend(all_four_members());
        let caps = extract(rows).capabilities;
        let support = caps.margin_job_support();
        assert!(support.available);
        assert!(support.choosable);
        assert_eq!(support.attribute, "media-col");
        assert_eq!(
            support.values,
            vec![
                "media-top-margin",
                "media-bottom-margin",
                "media-left-margin",
                "media-right-margin"
            ]
        );
        let min = support.min_margins_hundredths_of_mm.expect("the quartet must be reported");
        assert_eq!(min.top, Some(423));
        assert_eq!(min.bottom, Some(423));
        assert_eq!(min.left, Some(423));
        assert_eq!(min.right, Some(423));
        assert!(caps.attribute_evidence.contains(attribute::MEDIA_COL_MEMBERS));
    }

    /// The quartet alone is not permission to send a margin: it says how small the margins
    /// are, not that the device takes one in media-col. The setting stays off and the words
    /// say which half is missing.
    #[test]
    fn a_quartet_without_media_col_members_cannot_be_sent() {
        let caps = extract(quartet()).capabilities;
        let support = caps.margin_job_support();
        assert!(!support.available);
        assert!(support.values.is_empty());
        // What the device DID state is still reported, so a card can show it.
        assert_eq!(support.min_margins_hundredths_of_mm.expect("stated quartet").top, Some(423));
        assert!(
            support.reason.contains("does not accept them in media-col"),
            "reason: {}",
            support.reason
        );
    }

    /// A device that takes margins but never states how small they can be offers no default,
    /// so the control is not shown for it even though the attribute is accepted.
    #[test]
    fn members_without_a_quartet_leave_no_default_to_offer() {
        let support = extract(all_four_members()).capabilities.margin_job_support();
        assert!(!support.available);
        assert!(support.min_margins_hundredths_of_mm.is_none());
        assert!(
            support.reason.contains("did not state any margin it prints to"),
            "reason: {}",
            support.reason
        );
    }

    /// Half a quartet is no default either: the edges the device left out are named.
    #[test]
    fn a_partial_quartet_is_not_a_complete_default() {
        let mut rows = all_four_members();
        rows.push(("media-top-margin-supported", 0x21, "423"));
        rows.push(("media-left-margin-supported", 0x21, "423"));
        let support = extract(rows).capabilities.margin_job_support();
        assert!(!support.available);
        assert!(support.reason.contains("media-bottom-margin"), "reason: {}", support.reason);
        assert!(support.reason.contains("media-right-margin"), "reason: {}", support.reason);
    }

    /// A device that reported its job template list and left media-col off it has said the
    /// attribute will not be taken, so the margin is not offered even though the members and
    /// the quartet are both there. This is the same rule finishings and output-bin follow.
    #[test]
    fn margins_are_not_offered_when_the_job_template_list_omits_media_col() {
        let mut rows = quartet();
        rows.extend(all_four_members());
        rows.push(("job-creation-attributes-supported", 0x44, "copies"));
        rows.push(("job-creation-attributes-supported", 0x44, "media"));
        let support = extract(rows).capabilities.margin_job_support();
        assert!(!support.available);
        assert!(
            support.reason.contains("does not accept the media-col job attribute"),
            "reason: {}",
            support.reason
        );
    }

    /// A value the device never listed for an edge is refused by the validator, with the values
    /// it did list. This is the invented-value case: a margin above the smallest one used to pass.
    #[test]
    fn a_margin_the_device_never_advertised_is_refused() {
        let mut rows = vec![
            ("media-top-margin-supported", 0x21, "423"),
            ("media-top-margin-supported", 0x21, "1270"),
            ("media-bottom-margin-supported", 0x21, "423"),
            ("media-bottom-margin-supported", 0x21, "1270"),
            ("media-left-margin-supported", 0x21, "423"),
            ("media-left-margin-supported", 0x21, "1270"),
            ("media-right-margin-supported", 0x21, "423"),
            ("media-right-margin-supported", 0x21, "1270"),
        ];
        rows.extend(all_four_members());
        let caps = extract(rows).capabilities;
        // Both advertised values pass.
        assert!(caps.validate_margin_choice(Some(423), Some(1270), Some(423), Some(1270)).is_ok());
        // A value between them, and a value above the largest, do not.
        for bad in [600i64, 2540, 0] {
            let err = caps
                .validate_margin_choice(Some(bad), Some(423), Some(423), Some(423))
                .expect_err("an unadvertised margin must be refused");
            assert!(err.contains("not a top margin this printer advertised"), "{err}");
        }
        // And a choice that leaves an edge out is refused: a margin is all four or none.
        assert!(caps.validate_margin_choice(Some(423), None, Some(423), Some(423)).is_err());
    }

    /// A PPD's OutputBin entries are the PPD's own keys and labels, not the keywords the
    /// output-bin job attribute takes, so they are never offered as a bin to choose.
    #[test]
    fn ppd_output_bins_are_not_offered_as_keywords() {
        let mut caps = PrinterCapabilities::default();
        caps.output_trays = vec![OutputTray {
            id: "Tray2".to_string(),
            name: "Upper Output Tray".to_string(),
            capacity: None,
            source: "PPD OutputBin".to_string(),
        }];
        let support = caps.output_bin_job_support();
        assert!(!support.available);
        assert!(support.values.is_empty());
        assert!(support.reason.contains("did not report output-bin-supported"), "{}", support.reason);
    }

    /// Two of the four members is not a margin control: a four-edge margin cannot be sent to
    /// a device that takes two edges, and the reason names the ones it refuses.
    #[test]
    fn only_some_margin_members_is_not_a_margin_control() {
        let mut rows = quartet();
        rows.push(("media-col-supported", 0x44, "media-left-margin"));
        rows.push(("media-col-supported", 0x44, "media-right-margin"));
        let support = extract(rows).capabilities.margin_job_support();
        assert!(!support.available);
        assert!(support.reason.contains("media-top-margin"), "reason: {}", support.reason);
        assert!(support.reason.contains("media-bottom-margin"), "reason: {}", support.reason);
    }

    /// A device that says nothing about margins offers no margin setting, and its words say
    /// exactly that. No default quartet is invented for it.
    #[test]
    fn a_silent_device_offers_no_margin_setting() {
        let caps = extract(vec![("printer-name", 0x42, "Quiet 200")]).capabilities;
        let support = caps.margin_job_support();
        assert!(!support.available);
        assert!(support.values.is_empty());
        assert!(support.min_margins_hundredths_of_mm.is_none());
        assert!(support.reason.contains("did not report"), "reason: {}", support.reason);
        assert!(!caps.attribute_evidence.contains(attribute::MEDIA_COL_MEMBERS));
    }

    /// Out-of-band answers are not values: a quartet of 'unsupported' rows is no answer.
    #[test]
    fn out_of_band_margins_are_not_a_margin_setting() {
        // 0x10 is "unsupported", which is what a device actually answers when it has no such
        // attribute. 0x13 ("no-value") is the other out-of-band case and is covered by the
        // capability rows above.
        let rows = vec![
            ("media-top-margin-supported", 0x10, ""),
            ("media-bottom-margin-supported", 0x10, ""),
            ("media-left-margin-supported", 0x10, ""),
            ("media-right-margin-supported", 0x10, ""),
            ("media-col-supported", 0x10, ""),
        ];
        let caps = extract(rows).capabilities;
        assert!(!caps.margin_job_support().available);
        assert!(caps.media_col_supported.is_empty());
    }

    /// Booklet making is the device's own 13 in finishings-supported, sent on the finishings
    /// job attribute it says it accepts.
    #[test]
    fn booklet_is_read_from_the_devices_own_finishings() {
        let caps = extract(vec![
            ("finishings-supported", 0x23, "3"),
            ("finishings-supported", 0x23, "13"),
            ("job-creation-attributes-supported", 0x44, "finishings"),
        ])
        .capabilities;
        let support = caps.booklet_job_support();
        assert!(support.available);
        assert_eq!(support.finishing_value, Some(13));
        assert_eq!(support.values, vec!["13"]);
        assert_eq!(support.attribute, "finishings");
        assert!(caps.attribute_evidence.contains(attribute::FINISHINGS_ENUMS));
    }

    /// Saddle-stitch is not booklet making, and it is never sent in its place. The words say
    /// what the device does offer so the absence is not a mystery.
    #[test]
    fn saddle_stitch_is_not_booklet_making() {
        let caps = extract(vec![
            ("finishings-supported", 0x23, "3"),
            ("finishings-supported", 0x23, "8"),
        ])
        .capabilities;
        let support = caps.booklet_job_support();
        assert!(!support.available);
        assert_eq!(support.finishing_value, None);
        assert!(support.values.is_empty());
        assert!(support.reason.contains("saddle-stitch"), "reason: {}", support.reason);
    }

    /// A device that listed its job template attributes and left finishings off the list has
    /// said it will not take the attribute, so a booklet is not offered even though 13 is in
    /// its finishings list.
    #[test]
    fn booklet_listed_but_finishings_not_accepted_on_a_job() {
        let caps = extract(vec![
            ("finishings-supported", 0x23, "13"),
            ("job-creation-attributes-supported", 0x44, "copies"),
            ("job-creation-attributes-supported", 0x44, "media"),
        ])
        .capabilities;
        let support = caps.booklet_job_support();
        assert!(!support.available);
        assert!(support.reason.contains("does not accept the finishings"), "reason: {}", support.reason);
    }

    /// A device that lists booklet making AND saddle-stitch but refuses the finishings
    /// attribute is refused for the attribute, not told it lacks a booklet value.
    #[test]
    fn a_refused_attribute_is_named_even_when_saddle_stitch_is_listed() {
        let caps = extract(vec![
            ("finishings-supported", 0x23, "8"),
            ("finishings-supported", 0x23, "13"),
            ("job-creation-attributes-supported", 0x44, "copies"),
        ])
        .capabilities;
        let support = caps.booklet_job_support();
        assert!(!support.available);
        assert!(
            support.reason.contains("does not accept the finishings"),
            "reason: {}",
            support.reason
        );
    }

    /// A device that never reported its job template list has not refused anything: it named
    /// booklet making, so the value it named is the one the caller sends.
    #[test]
    fn booklet_without_a_job_template_list_is_still_offered() {
        let caps = extract(vec![("finishings-supported", 0x23, "13")]).capabilities;
        assert_eq!(caps.booklet_finishing_value(), Some(13));
        assert!(caps.booklet_job_support().available);
    }

    /// No finishings list is no booklet, and the words say which attribute was missing.
    #[test]
    fn a_silent_device_offers_no_booklet() {
        let support = extract(vec![("printer-name", 0x42, "Quiet 200")])
            .capabilities
            .booklet_job_support();
        assert!(!support.available);
        assert!(support.reason.contains("finishings-supported"), "reason: {}", support.reason);
    }

    /// The bins are the device's own keywords, in the order it sent them.
    #[test]
    fn output_bins_are_read_in_reported_order() {
        let caps = extract(vec![
            ("output-bin-supported", 0x44, "face-down"),
            ("output-bin-supported", 0x44, "stacker-1"),
            ("job-creation-attributes-supported", 0x44, "output-bin"),
        ])
        .capabilities;
        let support = caps.output_bin_job_support();
        assert!(support.available);
        assert!(support.choosable);
        assert_eq!(support.values, vec!["face-down", "stacker-1"]);
        assert_eq!(support.attribute, "output-bin");
    }

    /// One bin is a real, sendable setting with nothing to choose. The reason says so rather
    /// than the row pretending there is a choice.
    #[test]
    fn one_output_bin_is_real_but_not_a_choice() {
        let caps = extract(vec![("output-bin-supported", 0x44, "default")]).capabilities;
        let support = caps.output_bin_job_support();
        assert!(support.available);
        assert!(!support.choosable);
        assert!(support.reason.contains("nothing to choose"), "reason: {}", support.reason);
    }

    /// A device that names bins but does not accept the output-bin job attribute cannot be
    /// given one.
    #[test]
    fn output_bin_not_accepted_on_a_job() {
        let caps = extract(vec![
            ("output-bin-supported", 0x44, "face-down"),
            ("output-bin-supported", 0x44, "stacker-1"),
            ("job-creation-attributes-supported", 0x44, "copies"),
        ])
        .capabilities;
        let support = caps.output_bin_job_support();
        assert!(!support.available);
        assert_eq!(support.values.len(), 2, "what the device named is still reported");
        assert!(support.reason.contains("does not accept the output-bin"), "reason: {}", support.reason);
    }

    /// A device that names no bin has no output to choose, and no bin is invented for it.
    #[test]
    fn a_silent_device_names_no_output_bin() {
        let support = extract(vec![("printer-name", 0x42, "Quiet 200")])
            .capabilities
            .output_bin_job_support();
        assert!(!support.available);
        assert!(support.values.is_empty());
        assert!(support.reason.contains("output-bin-supported"), "reason: {}", support.reason);
    }

    /// The three are reported together, in the order the row shows them, and every one of
    /// them carries words.
    #[test]
    fn the_three_settings_are_reported_together() {
        let mut rows = quartet();
        rows.extend(all_four_members());
        rows.push(("finishings-supported", 0x23, "13"));
        rows.push(("output-bin-supported", 0x44, "face-down"));
        rows.push(("output-bin-supported", 0x44, "stacker-1"));
        let settings = extract(rows).capabilities.job_settings();
        assert_eq!(
            settings.iter().map(|s| s.setting.as_str()).collect::<Vec<_>>(),
            vec!["margins", "booklet", "outputBin"]
        );
        assert!(settings.iter().all(|s| !s.reason.is_empty()));
        assert!(settings.iter().all(|s| s.available));
    }

    /// Two sources that each saw part of media-col-supported are one device: the lists are a
    /// union, and a job template list one source reported is not erased by another's silence.
    #[test]
    fn a_second_source_fills_in_the_rest_of_the_lists() {
        let mut first = extract(vec![("media-col-supported", 0x44, "media-left-margin")]).capabilities;
        let second = extract(vec![
            ("media-col-supported", 0x44, "media-top-margin"),
            ("media-col-supported", 0x44, "media-bottom-margin"),
            ("media-col-supported", 0x44, "media-right-margin"),
            ("job-creation-attributes-supported", 0x44, "output-bin"),
        ])
        .capabilities;
        first.merge(second);
        assert_eq!(first.accepted_margin_members().len(), 4);
        assert_eq!(first.accepts_job_attribute("output-bin"), Some(true));
    }
}
