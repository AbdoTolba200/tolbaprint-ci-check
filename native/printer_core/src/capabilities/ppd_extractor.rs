//! # PPD (PostScript Printer Description) Capability Extractor
//!
//! Spec §6.2/§6.3 list "PPD عند توفره" as a capability source next to IPP, SNMP, PJL and
//! the device ID. It matters because a PPD is the manufacturer's own description of one
//! model *and the accessories actually fitted to it*: finishing units, extra trays and
//! media types that a terse IPP answer usually omits.
//!
//! The parser below reads the PPD directly. It does not guess: an option is reported only
//! when the file declares it, and an unknown size keyword without printable dimensions is
//! skipped with a warning rather than being turned into a made-up size.
//!
//! Every attribute it finds is recorded with [CapabilitySource::Ppd] provenance, so the
//! merge policy in [super::provenance] decides per attribute whether the PPD or a live IPP
//! answer owns it.
//!
//! Retrieval: CUPS publishes a queue's PPD at `/printers/<queue>.ppd` on the print server,
//! which for a network printer is the printer itself. [PpdCapabilityExtractor::extract_capabilities]
//! tries the device's own HTTP interfaces with the queue names it can derive from the
//! device (hostname, mDNS name, model). A printer that serves no PPD simply produces no
//! PPD claims — there is no fallback that invents one.

use crate::capabilities::http_extractor::HttpCapabilityExtractor;
use crate::capabilities::models::*;
use crate::capabilities::provenance::{attribute, CapabilitySource};

/// PPD extraction result
#[derive(Debug, Clone)]
pub struct PpdCapabilityResult {
    pub capabilities: PrinterCapabilities,
    pub confidence: f32,
    pub warnings: Vec<String>,
    /// Where the PPD came from: a URL, or None when it was parsed from inline text.
    pub source: Option<String>,
}

/// PPD capability extractor
pub struct PpdCapabilityExtractor {
    timeout_ms: u64,
    user_agent: String,
}

/// PPD groups this parser understands. Anything else in the file is ignored.
const KNOWN_GROUPS: [&str; 11] = [
    "PageSize",
    "Duplex",
    "Resolution",
    "InputSlot",
    "OutputBin",
    "MediaType",
    "Staple",
    "Punch",
    "Fold",
    "Booklet",
    "BookletMaker",
];

impl PpdCapabilityExtractor {
    pub fn new() -> Self {
        Self {
            timeout_ms: 5000,
            user_agent: "Mozilla/5.0 (compatible; PrinterDiscovery/1.0)".to_string(),
        }
    }

    pub fn with_config(timeout_ms: u64, user_agent: String) -> Self {
        Self {
            timeout_ms,
            user_agent,
        }
    }

    /// Fetch a PPD from the printer's own web interface and parse it.
    ///
    /// Returns None when no PPD could be retrieved or the retrieved document is not a
    /// PPD. No capability is claimed in that case.
    pub fn extract_capabilities(&self, printer: &PrinterDevice) -> Option<PpdCapabilityResult> {
        let http =
            HttpCapabilityExtractor::with_config(self.timeout_ms, self.user_agent.clone());

        let bases = [
            format!("http://{}:80", printer.ip),
            format!("http://{}:631", printer.ip),
        ];
        let queue_names = candidate_queue_names(printer);

        for base in &bases {
            for name in &queue_names {
                for path in [format!("/printers/{name}.ppd"), format!("/ppd/{name}.ppd")] {
                    let body = match http.fetch_page(base, &path) {
                        Some(body) => body,
                        None => continue,
                    };
                    let url = format!("{base}{path}");
                    if let Some(result) = self.parse(&body, Some(url)) {
                        return Some(result);
                    }
                }
            }
        }

        None
    }

    /// Parse PPD text. Pure and network-free, so it is driven directly by the tests and
    /// can be reused for a PPD that arrived from somewhere else (a file the user picked,
    /// a CUPS server, a vendor export).
    pub fn parse(&self, ppd_text: &str, source: Option<String>) -> Option<PpdCapabilityResult> {
        let mut warnings = Vec::new();

        let mut saw_adobe_header = false;
        let mut model_name: Option<String> = None;
        let mut color_device: Option<bool> = None;
        let mut default_page_size: Option<String> = None;
        let mut default_resolution: Option<String> = None;
        let mut default_duplex: Option<String> = None;
        let mut default_input_slot: Option<String> = None;
        let mut margins_points: Option<String> = None;
        let mut max_copies: Option<u32> = None;
        let mut min_copies: Option<u32> = None;
        let mut default_copies: Option<u32> = None;
        let mut collate: Option<bool> = None;

        let mut media_sizes: Vec<MediaSize> = Vec::new();
        let mut media_types: Vec<MediaType> = Vec::new();
        let mut input_trays: Vec<InputTray> = Vec::new();
        let mut output_trays: Vec<OutputTray> = Vec::new();
        let mut color_modes: Vec<ColorMode> = Vec::new();
        let mut duplex_modes: Vec<DuplexMode> = Vec::new();
        let mut resolutions: Vec<Resolution> = Vec::new();
        let mut finishing: Vec<FinishingOption> = Vec::new();

        let mut recognized_groups = 0usize;

        for raw_line in ppd_text.lines() {
            let line = raw_line.trim();
            if !line.starts_with('*') {
                continue;
            }
            let (keyword, rest) = match split_keyword(line) {
                Some(parts) => parts,
                None => continue,
            };

            match keyword {
                "PPD-Adobe" => saw_adobe_header = true,
                "ModelName" | "NickName" => {
                    if model_name.is_none() {
                        model_name = Some(unquote(rest));
                    }
                }
                "ColorDevice" => {
                    color_device = Some(unquote(rest).eq_ignore_ascii_case("true"));
                }
                "DefaultPageSize" => default_page_size = Some(unquote(rest)),
                "DefaultResolution" => default_resolution = Some(unquote(rest)),
                "DefaultDuplex" => default_duplex = Some(unquote(rest)),
                "DefaultInputSlot" => default_input_slot = Some(unquote(rest)),
                "HWMargins" => margins_points = Some(unquote(rest)),
                "cupsMaxCopies" => max_copies = unquote(rest).parse::<u32>().ok(),
                "cupsMinCopies" => min_copies = unquote(rest).parse::<u32>().ok(),
                "DefaultCopies" => default_copies = unquote(rest).parse::<u32>().ok(),
                "Collate" => collate = Some(unquote(rest).eq_ignore_ascii_case("true")),
                "OpenUI" | "CloseUI" => {}
                group if KNOWN_GROUPS.contains(&group) => {
                    let (key, label, postscript) = match option_entry(rest) {
                        Some(entry) => entry,
                        None => continue,
                    };
                    recognized_groups += 1;
                    match group {
                        "PageSize" => {
                            if let Some(size) = media_size_from_ppd(&key, &postscript) {
                                push_unique_size(&mut media_sizes, size);
                            } else {
                                warnings.push(format!(
                                    "PPD PageSize '{key}' has no recognizable dimensions; skipped"
                                ));
                            }
                        }
                        "Duplex" => {
                            if let Some(mode) = duplex_from_ppd(&key) {
                                if !duplex_modes.contains(&mode) {
                                    duplex_modes.push(mode);
                                }
                            }
                        }
                        "Resolution" => {
                            if let Some((h, v)) = dpi_from_ppd(&key) {
                                let is_default = default_resolution
                                    .as_deref()
                                    .map(|d| d.eq_ignore_ascii_case(&key))
                                    .unwrap_or(false);
                                let resolution = Resolution {
                                    horizontal_dpi: h,
                                    vertical_dpi: v,
                                    is_default,
                                };
                                if !resolutions.contains(&resolution) {
                                    resolutions.push(resolution);
                                }
                            }
                        }
                        "InputSlot" => {
                            if !input_trays.iter().any(|t| t.id == key) {
                                // §6.13: read the kind before the literal takes ownership of
                                // `key` as the tray id.
                                let kind = super::ipp_extractor::tray_kind_from_keyword(&key);
                                input_trays.push(InputTray {
                                    id: key,
                                    name: label,
                                    capacity: None,
                                    current_level: None,
                                    supported_media_types: Vec::new(),
                                    supported_media_sizes: Vec::new(),
                                    // §6.13: the PPD key ("InputSlot Tray2") and its UI label
                                    // both carry the device's own word for the feed.
                                    kind,
                                    source: "PPD InputSlot".to_string(),
                                    // A PPD never says how much paper is in the tray.
                                    paper_state: "unknown".to_string(),
                                });
                            }
                        }
                        "OutputBin" => {
                            if !output_trays.iter().any(|t| t.id == key) {
                                output_trays.push(OutputTray {
                                    id: key,
                                    name: label,
                                    capacity: None,
                                    // A PPD's OutputBin key is the PPD's own word, not the
                                    // keyword the output-bin job attribute takes, so it is
                                    // never offered as a bin that can be chosen.
                                    source: "PPD OutputBin".to_string(),
                                });
                            }
                        }
                        "MediaType" => {
                            let media_type = media_type_from_ppd(&key);
                            if !media_types.contains(&media_type) {
                                media_types.push(media_type);
                            }
                        }
                        "ColorModel" => {
                            if let Some(mode) = color_mode_from_ppd(&key) {
                                if !color_modes.contains(&mode) {
                                    color_modes.push(mode);
                                }
                            }
                        }
                        "Staple" => push_finishing(&mut finishing, FinishingOption::Staple, &key),
                        "Punch" => push_finishing(&mut finishing, FinishingOption::Punch, &key),
                        "Fold" => push_finishing(&mut finishing, FinishingOption::Fold, &key),
                        "Booklet" | "BookletMaker" => {
                            push_finishing(&mut finishing, FinishingOption::Booklet, &key)
                        }
                        _ => {}
                    }
                }
                _ => {}
            }
        }

        // Not a PPD: a web page, an error body, or a stub without a single known group.
        if !saw_adobe_header && recognized_groups == 0 {
            return None;
        }

        // The default page size is only meaningful when the file also declared it.
        if let Some(default) = default_page_size.as_deref() {
            if !media_sizes.iter().any(|s| size_matches(&s.name, default)) {
                if let Some(size) = media_size_from_ppd(default, "") {
                    push_unique_size(&mut media_sizes, size);
                }
            }
        }

        // Colour: an explicit *ColorDevice wins; otherwise a ColourModel group decides.
        if let Some(is_color_device) = color_device {
            color_modes = if is_color_device {
                vec![ColorMode::Color, ColorMode::Monochrome]
            } else {
                vec![ColorMode::Monochrome]
            };
        } else if color_modes.is_empty() {
            color_modes.push(ColorMode::Monochrome);
        }

        // Duplex: a declared default that has no matching option is still an option.
        if let Some(default) = default_duplex.as_deref() {
            if let Some(mode) = duplex_from_ppd(default) {
                if !duplex_modes.contains(&mode) {
                    duplex_modes.push(mode);
                }
            }
        }
        if duplex_modes.is_empty() {
            duplex_modes.push(DuplexMode::None);
        }

        // Resolution default flag: the *DefaultResolution keyword is authoritative.
        if let Some(default) = default_resolution.as_deref() {
            if let Some((h, v)) = dpi_from_ppd(default) {
                if !resolutions
                    .iter()
                    .any(|r| r.horizontal_dpi == h && r.vertical_dpi == v)
                {
                    resolutions.push(Resolution {
                        horizontal_dpi: h,
                        vertical_dpi: v,
                        is_default: true,
                    });
                }
                for resolution in resolutions.iter_mut() {
                    resolution.is_default =
                        resolution.horizontal_dpi == h && resolution.vertical_dpi == v;
                }
            }
        }
        if resolutions.is_empty() {
            warnings.push("PPD declares no Resolution group; resolution stays unknown".to_string());
        }

        let mut capabilities = PrinterCapabilities::new();
        capabilities.supported_media_sizes = media_sizes.clone();
        capabilities.supported_media_types = media_types.clone();
        capabilities.input_trays = input_trays.clone();
        capabilities.output_trays = output_trays.clone();
        capabilities.color_modes = color_modes.clone();
        capabilities.duplex_modes = duplex_modes.clone();
        capabilities.resolutions = resolutions.clone();
        capabilities.finishing_options = finishing.clone();
        capabilities.stapling_supported = finishing.contains(&FinishingOption::Staple);
        capabilities.punching_supported = finishing.contains(&FinishingOption::Punch);
        capabilities.source_protocols.push(CapabilitySource::Ppd.as_str().to_string());

        // Provenance, one claim per group the file actually declared.
        if !media_sizes.is_empty() {
            capabilities.record_attribute(
                attribute::MEDIA_SIZES,
                serde_json::to_value(&media_sizes).unwrap_or(serde_json::Value::Null),
                CapabilitySource::Ppd,
                0.95,
            );
        }
        if !media_types.is_empty() {
            capabilities.record_attribute(
                attribute::MEDIA_TYPES,
                serde_json::to_value(&media_types).unwrap_or(serde_json::Value::Null),
                CapabilitySource::Ppd,
                0.9,
            );
        }
        if !input_trays.is_empty() {
            capabilities.record_attribute(
                attribute::INPUT_TRAYS,
                serde_json::to_value(&input_trays).unwrap_or(serde_json::Value::Null),
                CapabilitySource::Ppd,
                0.95,
            );
        }
        if !output_trays.is_empty() {
            capabilities.record_attribute(
                attribute::OUTPUT_TRAYS,
                serde_json::to_value(&output_trays).unwrap_or(serde_json::Value::Null),
                CapabilitySource::Ppd,
                0.9,
            );
        }
        capabilities.record_attribute(
            attribute::COLOR_MODES,
            serde_json::to_value(&color_modes).unwrap_or(serde_json::Value::Null),
            CapabilitySource::Ppd,
            if color_device.is_some() { 0.95 } else { 0.8 },
        );
        capabilities.record_attribute(
            attribute::DUPLEX_MODES,
            serde_json::to_value(&duplex_modes).unwrap_or(serde_json::Value::Null),
            CapabilitySource::Ppd,
            0.95,
        );
        if !resolutions.is_empty() {
            capabilities.record_attribute(
                attribute::RESOLUTIONS,
                serde_json::to_value(&resolutions).unwrap_or(serde_json::Value::Null),
                CapabilitySource::Ppd,
                0.95,
            );
        }
        if !finishing.is_empty() {
            capabilities.record_attribute(
                attribute::FINISHING_OPTIONS,
                serde_json::to_value(&finishing).unwrap_or(serde_json::Value::Null),
                CapabilitySource::Ppd,
                0.95,
            );
            // §38.24: the two finishing booleans are claims like any other, so each carries the
            // source and the time it was read. Without that the field says "this printer staples"
            // with no date behind it and nothing can say whether the reading is current. Recorded
            // beside the group claim, so a file that declares a finisher gets a dated answer for
            // both flags and a file that declares none claims nothing rather than claiming "no".
            capabilities.record_attribute(
                attribute::STAPLING,
                serde_json::json!(capabilities.stapling_supported),
                CapabilitySource::Ppd,
                0.95,
            );
            capabilities.record_attribute(
                attribute::PUNCHING,
                serde_json::json!(capabilities.punching_supported),
                CapabilitySource::Ppd,
                0.95,
            );
        }
        // The claim and the value travel together: a provenance entry with no value in
        // the snapshot is a claim nothing can act on.
        capabilities.copies_min = min_copies;
        capabilities.copies_max = max_copies;
        capabilities.copies_default = default_copies;
        capabilities.collation_supported = collate;
        if let Some(default_copies) = default_copies {
            capabilities.record_attribute(
                attribute::COPIES_DEFAULT,
                serde_json::json!(default_copies),
                CapabilitySource::Ppd,
                0.9,
            );
        }
        if let Some(collation) = collate {
            capabilities.record_attribute(
                attribute::COLLATION,
                serde_json::json!(collation),
                CapabilitySource::Ppd,
                0.9,
            );
        }
        if let Some(max) = max_copies {
            capabilities.record_attribute(
                attribute::COPIES_MAX,
                serde_json::json!(max),
                CapabilitySource::Ppd,
                0.9,
            );
        }
        if let Some(min) = min_copies {
            capabilities.record_attribute(
                attribute::COPIES_MIN,
                serde_json::json!(min),
                CapabilitySource::Ppd,
                0.9,
            );
        }
        if let Some(margins) = margins_points.as_deref() {
            if let Some(claim) = margins_claim(margins) {
                capabilities.record_attribute(
                    attribute::MARGINS,
                    claim,
                    CapabilitySource::Ppd,
                    0.9,
                );
            }
        }
        if let Some(model) = model_name.as_deref() {
            if !model.is_empty() {
                capabilities.record_attribute(
                    attribute::MODEL,
                    serde_json::json!(model),
                    CapabilitySource::Ppd,
                    0.95,
                );
            }
        }
        if let Some(default) = default_input_slot.as_deref() {
            capabilities.record_attribute(
                attribute::INPUT_TRAYS,
                serde_json::json!({
                    "options": serde_json::to_value(&input_trays).unwrap_or(serde_json::Value::Null),
                    "default": default,
                }),
                CapabilitySource::Ppd,
                0.95,
            );
        }

        // Overall confidence for the snapshot: how much of the surface the file covered.
        let mut confidence: f32 = 0.35;
        if !media_sizes.is_empty() {
            confidence += 0.15;
        }
        if color_device.is_some() || !color_modes.is_empty() {
            confidence += 0.1;
        }
        if !duplex_modes.is_empty() {
            confidence += 0.1;
        }
        if !resolutions.is_empty() {
            confidence += 0.1;
        }
        if !input_trays.is_empty() {
            confidence += 0.1;
        }
        if !finishing.is_empty() {
            confidence += 0.05;
        }
        capabilities.confidence = confidence.min(0.95);
        capabilities.last_updated = chrono::Utc::now();

        Some(PpdCapabilityResult {
            capabilities,
            confidence: confidence.min(0.95),
            warnings,
            source,
        })
    }
}

// ---- line parsing ----

/// Split `*Keyword rest` into (keyword, rest). Returns None for a bare `*` or `*:`.
fn split_keyword(line: &str) -> Option<(&str, &str)> {
    let rest = line.strip_prefix('*')?;
    let end = rest
        .find(|c: char| c.is_whitespace() || c == ':')
        .unwrap_or(rest.len());
    if end == 0 {
        return None;
    }
    // A keyword written as `*Keyword: value` leaves the colon at the front of the rest.
    let remainder = rest[end..].trim_start().trim_start_matches(':').trim_start();
    Some((&rest[..end], remainder))
}

/// Split a group entry into (option keyword, human label, PostScript fragment).
/// `A4/A4: "<</PageSize[595 842]>>setpagedevice"` -> ("A4", "A4", "<</PageSize[595 842]>>…").
fn option_entry(rest: &str) -> Option<(String, String, String)> {
    let (spec, postscript) = match rest.split_once(':') {
        Some((spec, postscript)) => (spec, postscript),
        None => (rest, ""),
    };
    let spec = spec.trim();
    if spec.is_empty() {
        return None;
    }
    let (key, label) = match spec.split_once('/') {
        Some((key, label)) => (key.trim(), label.trim()),
        None => (spec, spec),
    };
    if key.is_empty() {
        return None;
    }
    Some((
        key.to_string(),
        label.to_string(),
        postscript.trim().to_string(),
    ))
}

/// Strip surrounding double quotes and trailing comments from a keyword value.
fn unquote(value: &str) -> String {
    let trimmed = value.trim();
    let without_comment = match trimmed.find('"') {
        Some(start) => match trimmed[start + 1..].find('"') {
            Some(end) => &trimmed[start + 1..start + 1 + end],
            None => trimmed,
        },
        None => trimmed,
    };
    without_comment.trim().to_string()
}

// ---- value mapping ----

fn known_size_mm(name: &str) -> Option<(u32, u32)> {
    let key = name.trim().to_ascii_lowercase().replace(['_', ' ', '-'], "");
    match key.as_str() {
        "a3" => Some((297, 420)),
        "a4" => Some((210, 297)),
        "a5" => Some((148, 210)),
        "a6" => Some((105, 148)),
        "letter" | "usletter" | "na_letter" => Some((216, 279)),
        "legal" | "uslegal" | "na_legal" => Some((216, 356)),
        "executive" | "usexecutive" | "na_executive" => Some((184, 267)),
        "tabloid" | "ledger" => Some((279, 432)),
        _ => None,
    }
}

/// MediaSize for a PPD PageSize option. Known names carry their own dimensions; anything
/// else must bring printable dimensions in the PostScript fragment (`/PageSize[595 842]`,
/// in points) or it is skipped.
fn media_size_from_ppd(key: &str, postscript: &str) -> Option<MediaSize> {
    let display = match key.split_once('.') {
        // CUPS custom sizes look like "Custom.595x842"; the name is the part after the dot.
        Some((_, rest)) if !rest.is_empty() => rest,
        _ => key,
    };

    if let Some((width_mm, height_mm)) = known_size_mm(display) {
        return Some(MediaSize {
            name: canonical_size_name(display),
            width_mm,
            height_mm,
            is_custom: false,
        });
    }

    let (width_pt, height_pt) = points_from_postscript(postscript)?;
    Some(MediaSize {
        name: display.to_string(),
        width_mm: pt_to_mm(width_pt),
        height_mm: pt_to_mm(height_pt),
        is_custom: true,
    })
}

fn canonical_size_name(name: &str) -> String {
    let key = name.trim().to_ascii_lowercase().replace(['_', ' ', '-'], "");
    match key.as_str() {
        "a3" => "A3",
        "a4" => "A4",
        "a5" => "A5",
        "a6" => "A6",
        "letter" | "usletter" => "Letter",
        "legal" | "uslegal" => "Legal",
        "executive" | "usexecutive" => "Executive",
        "tabloid" | "ledger" => "Tabloid",
        _ => name.trim(),
    }
    .to_string()
}

/// Read the first `/PageSize[<w> <h>]` or `/PageSize [<w> <h>]` from a PPD fragment.
fn points_from_postscript(postscript: &str) -> Option<(f64, f64)> {
    let lower = postscript.to_ascii_lowercase();
    let start = lower.find("/pagesize")?;
    let after = &postscript[start + "/pagesize".len()..];
    let open = after.find('[')?;
    let close = after[open..].find(']')? + open;
    let inner = &after[open + 1..close];
    let mut numbers = inner
        .split_whitespace()
        .filter_map(|token| token.parse::<f64>().ok());
    let width = numbers.next()?;
    let height = numbers.next()?;
    if width <= 0.0 || height <= 0.0 {
        return None;
    }
    Some((width, height))
}

fn pt_to_mm(points: f64) -> u32 {
    (points * 25.4 / 72.0).round() as u32
}

fn duplex_from_ppd(key: &str) -> Option<DuplexMode> {
    let lower = key.trim().to_ascii_lowercase();
    if lower.contains("none") || lower.contains("simplex") || lower == "false" {
        return Some(DuplexMode::None);
    }
    if lower.contains("tumble") || lower.contains("duplex") || lower == "true" {
        // The long/short-edge distinction is a rendering choice; the printer's capability
        // is "two-sided", which is DuplexMode::Auto.
        return Some(DuplexMode::Auto);
    }
    None
}

fn dpi_from_ppd(key: &str) -> Option<(u32, u32)> {
    let lower = key.trim().to_ascii_lowercase();
    let numeric = lower.trim_end_matches("dpi");
    let (h, v) = match numeric.split_once('x') {
        Some((h, v)) => (h, v),
        None => (numeric, numeric),
    };
    let horizontal = h.trim().parse::<u32>().ok()?;
    let vertical = v.trim().parse::<u32>().ok()?;
    if horizontal == 0 || vertical == 0 {
        return None;
    }
    Some((horizontal, vertical))
}

fn media_type_from_ppd(key: &str) -> MediaType {
    let lower = key.trim().to_ascii_lowercase();
    if lower.contains("plain") {
        MediaType::Plain
    } else if lower.contains("glossy") {
        MediaType::Glossy
    } else if lower.contains("matte") {
        MediaType::Matte
    } else if lower.contains("photo") {
        MediaType::Photo
    } else if lower.contains("card") {
        MediaType::Cardstock
    } else if lower.contains("transparen") {
        MediaType::Transparency
    } else if lower.contains("envelope") {
        MediaType::Envelope
    } else if lower.contains("label") {
        MediaType::Labels
    } else {
        MediaType::Custom(key.trim().to_string())
    }
}

fn color_mode_from_ppd(key: &str) -> Option<ColorMode> {
    let lower = key.trim().to_ascii_lowercase();
    if lower.contains("gray") || lower.contains("grey") || lower.contains("mono") {
        return Some(ColorMode::Monochrome);
    }
    if lower.contains("cmyk") || lower.contains("rgb") || lower.contains("color") {
        return Some(ColorMode::Color);
    }
    None
}

fn push_unique_size(sizes: &mut Vec<MediaSize>, size: MediaSize) {
    if !sizes.iter().any(|s| s.name.eq_ignore_ascii_case(&size.name)) {
        sizes.push(size);
    }
}

fn push_finishing(finishing: &mut Vec<FinishingOption>, option: FinishingOption, key: &str) {
    let enabled = {
        let lower = key.trim().to_ascii_lowercase();
        lower == "true" || lower == "1" || lower == "on" || lower.contains("installed")
    };
    if enabled && !finishing.contains(&option) {
        finishing.push(option);
    }
}

fn size_matches(name: &str, key: &str) -> bool {
    let left = name.trim().to_ascii_lowercase().replace(['_', ' ', '-'], "");
    let right = key
        .trim()
        .to_ascii_lowercase()
        .rsplit('.')
        .next()
        .unwrap_or("")
        .replace(['_', ' ', '-'], "");
    !left.is_empty() && !right.is_empty() && (left == right || left.contains(&right) || right.contains(&left))
}

/// `*HWMargins: 18 12 18 12` (points: left bottom right top) as millimetres.
fn margins_claim(value: &str) -> Option<serde_json::Value> {
    let parts: Vec<f64> = value
        .split_whitespace()
        .filter_map(|token| token.parse::<f64>().ok())
        .collect();
    if parts.len() < 4 {
        return None;
    }
    Some(serde_json::json!({
        "leftMm": pt_to_mm(parts[0]),
        "bottomMm": pt_to_mm(parts[1]),
        "rightMm": pt_to_mm(parts[2]),
        "topMm": pt_to_mm(parts[3]),
    }))
}

/// Queue names worth trying when fetching a PPD from the device itself.
fn candidate_queue_names(printer: &PrinterDevice) -> Vec<String> {
    let mut names: Vec<String> = Vec::new();
    for candidate in [&printer.hostname, &printer.model, &printer.id] {
        let name = candidate.trim().to_ascii_lowercase();
        if name.is_empty() {
            continue;
        }
        let sanitized: String = name
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' { c } else { '-' })
            .collect();
        let sanitized = sanitized.trim_matches('-').to_string();
        if !sanitized.is_empty() && !names.contains(&sanitized) {
            names.push(sanitized);
        }
    }
    names
}

#[cfg(test)]
mod tests {
    use super::*;

    const HP_PPD: &str = r#"*PPD-Adobe: "4.3"
*FormatVersion: "4.3"
*FileVersion: "1.0"
*Manufacturer: "HP"
*ModelName: "HP LaserJet 4000 Series"
*NickName: "HP LaserJet 4000"
*ColorDevice: False
*DefaultColorSpace: Gray
*Throughput: "17"
*LanguageLevel: "3"
*OpenUI *PageSize/Media Size: PickOne
*OrderDependency: 10 AnySetup *PageSize
*DefaultPageSize: A4
*PageSize A3/A3: "<</PageSize[842 1191]>>setpagedevice"
*PageSize A4/A4: "<</PageSize[595 842]>>setpagedevice"
*PageSize Letter/Letter: "<</PageSize[612 792]>>setpagedevice"
*PageSize Legal/Legal: "<</PageSize[612 1008]>>setpagedevice"
*CloseUI: *PageSize
*OpenUI *PageSize/Media Size: PickOne
*DefaultPageSize: A4
*CloseUI: *PageSize
*OpenUI *InputSlot/Media Source: PickOne
*DefaultInputSlot: Tray1
*InputSlot Tray1/Tray 1: ""
*InputSlot Tray2/Tray 2: ""
*InputSlot Manual/Manual Feed: ""
*CloseUI: *InputSlot
*OpenUI *MediaType/Media Type: PickOne
*DefaultMediaType: Plain
*MediaType Plain/Plain: ""
*MediaType Glossy/Glossy: ""
*MediaType Thick/Thick: ""
*CloseUI: *MediaType
*OpenUI *Duplex/Double-Sided Printing: PickOne
*DefaultDuplex: None
*Duplex None/Off: "<</Duplex false>>setpagedevice"
*Duplex DuplexNoTumble/Long-Edge: "<</Duplex true /Tumble false>>setpagedevice"
*CloseUI: *Duplex
*OpenUI *Resolution/Output Resolution: PickOne
*DefaultResolution: 600dpi
*Resolution 300dpi/300 DPI: "<</HWResolution[300 300]>>setpagedevice"
*Resolution 600dpi/600 DPI: "<</HWResolution[600 600]>>setpagedevice"
*CloseUI: *Resolution
*HWMargins: 18 12 18 12
*cupsMaxCopies: 999
"#;

    const FINISHER_PPD: &str = r#"*PPD-Adobe: "4.3"
*ModelName: "HP Color LaserJet MFP M776"
*ColorDevice: True
*OpenUI *PageSize: PickOne
*PageSize A4/A4: "<</PageSize[595 842]>>setpagedevice"
*PageSize Custom.595x842/Custom: "<</PageSize[595 842]>>setpagedevice"
*CloseUI: *PageSize
*OpenUI *Staple/Staple: Boolean
*Staple True: ""
*CloseUI: *Staple
*OpenUI *Punch/Punch: Boolean
*Punch True: ""
*CloseUI: *Punch
*OpenUI *Booklet/Booklet: Boolean
*Booklet False: ""
*CloseUI: *Booklet
*OpenUI *OutputBin/Output Bin: PickOne
*OutputBin Stacker/Stacker: ""
*CloseUI: *OutputBin
"#;

    #[test]
    fn parses_sizes_trays_types_duplex_and_resolution() {
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor.parse(HP_PPD, None).expect("parsed");

        let sizes: Vec<&str> = result
            .capabilities
            .supported_media_sizes
            .iter()
            .map(|s| s.name.as_str())
            .collect();
        assert_eq!(sizes, vec!["A3", "A4", "Letter", "Legal"]);

        let trays: Vec<&str> = result
            .capabilities
            .input_trays
            .iter()
            .map(|t| t.name.as_str())
            .collect();
        assert_eq!(trays, vec!["Tray 1", "Tray 2", "Manual Feed"]);

        assert!(result
            .capabilities
            .supported_media_types
            .contains(&MediaType::Custom("Thick".to_string())));

        assert_eq!(result.capabilities.duplex_modes, vec![DuplexMode::None, DuplexMode::Auto]);
        assert_eq!(result.capabilities.resolutions.len(), 2);
        let default: Vec<u32> = result
            .capabilities
            .resolutions
            .iter()
            .filter(|r| r.is_default)
            .map(|r| r.horizontal_dpi)
            .collect();
        assert_eq!(default, vec![600]);
        assert_eq!(result.capabilities.color_modes, vec![ColorMode::Monochrome]);
    }

    #[test]
    fn records_ppd_provenance_per_attribute() {
        use crate::capabilities::provenance::attribute;

        let extractor = PpdCapabilityExtractor::new();
        let result = extractor.parse(HP_PPD, None).expect("parsed");
        let caps = &result.capabilities;

        assert_eq!(
            caps.attribute_source(attribute::MEDIA_SIZES),
            Some(CapabilitySource::Ppd)
        );
        assert_eq!(
            caps.attribute_source(attribute::DUPLEX_MODES),
            Some(CapabilitySource::Ppd)
        );
        assert_eq!(caps.attribute_confidence(attribute::RESOLUTIONS), Some(0.95));
        assert_eq!(
            caps.attribute_claim(attribute::COPIES_MAX).map(|c| c.value.clone()),
            Some(serde_json::json!(999))
        );
        assert_eq!(
            caps.attribute_claim(attribute::MARGINS).map(|c| c.value.clone()),
            Some(serde_json::json!({
                "leftMm": 6, "bottomMm": 4, "rightMm": 6, "topMm": 4
            }))
        );
        // A PPD-only source still knows what protocol it came from.
        assert!(caps.source_protocols.contains(&"PPD".to_string()));
    }

    /// §38.24: the finishing booleans carry a dated claim, so `attribute_claim` can answer whether
    /// the reading is current instead of the field being a value with no history.
    #[test]
    fn row_38_24_the_finishing_booleans_carry_a_dated_claim() {
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor.parse(FINISHER_PPD, None).expect("parsed");
        for attribute in [attribute::STAPLING, attribute::PUNCHING] {
            let claim = result
                .capabilities
                .attribute_claim(attribute)
                .unwrap_or_else(|| panic!("{attribute} carries no claim"));
            assert_eq!(claim.source, CapabilitySource::Ppd, "{attribute} source");
            assert_eq!(claim.value, serde_json::json!(true), "{attribute} value");
            assert!(
                claim.age(chrono::Utc::now()).num_seconds() < 300,
                "{attribute} claim carries no usable observation time"
            );
        }

        // A PPD that declares no finisher claims nothing either: no claim is not "cannot staple".
        let plain = extractor
            .parse("*PPD-Adobe: \"4.3\"\n*OpenUI *InputSlot: PickOne\n*CloseUI: *InputSlot\n", None)
            .expect("parsed");
        assert!(plain.capabilities.attribute_claim(attribute::STAPLING).is_none());
        assert!(plain.capabilities.attribute_claim(attribute::PUNCHING).is_none());
    }

    #[test]
    fn finishing_is_only_reported_when_the_ppd_declares_it() {
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor.parse(FINISHER_PPD, None).expect("parsed");

        assert!(result
            .capabilities
            .finishing_options
            .contains(&FinishingOption::Staple));
        assert!(result
            .capabilities
            .finishing_options
            .contains(&FinishingOption::Punch));
        // Booklet is declared as False, so it is not a capability.
        assert!(!result
            .capabilities
            .finishing_options
            .contains(&FinishingOption::Booklet));
        assert!(result.capabilities.stapling_supported);
        assert!(result.capabilities.punching_supported);
        assert_eq!(result.capabilities.output_trays.len(), 1);
        assert_eq!(result.capabilities.color_modes, vec![ColorMode::Color, ColorMode::Monochrome]);
    }

    #[test]
    fn rejects_text_that_is_not_a_ppd() {
        let extractor = PpdCapabilityExtractor::new();
        assert!(extractor.parse("<html><body>Printer home</body></html>", None).is_none());
        assert!(extractor.parse("", None).is_none());
        assert!(extractor.parse("*PPD-Adobe: \"4.3\"\n", None).is_some());
    }

    #[test]
    fn unknown_size_without_dimensions_is_skipped_not_invented() {
        let ppd = "*PPD-Adobe: \"4.3\"\n*PageSize Mystery/Envelope Mystery: \"\"\n";
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor.parse(ppd, None).expect("parsed");
        assert!(result.capabilities.supported_media_sizes.is_empty());
        assert!(result
            .warnings
            .iter()
            .any(|w| w.contains("Mystery")));
    }

    #[test]
    fn custom_size_uses_the_dimensions_the_ppd_gives() {
        let ppd = "*PPD-Adobe: \"4.3\"\n*PageSize Custom.595x842/Banner: \"<</PageSize[595 842]>>setpagedevice\"\n";
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor.parse(ppd, None).expect("parsed");
        let size = &result.capabilities.supported_media_sizes[0];
        assert!(size.is_custom);
        assert_eq!(size.width_mm, 210);
        assert_eq!(size.height_mm, 297);
    }

    /// cupsMinCopies and cupsMaxCopies are the device's own limits, and the fields have
    /// to carry them, not only the provenance claim.
    #[test]
    fn copies_limits_reach_the_capabilities_not_only_the_evidence() {
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor
            .parse(
                "*PPD-Adobe: \"4.3\"\n*cupsMinCopies: 1\n*cupsMaxCopies: 99\n*DefaultCopies: 3\n",
                None,
            )
            .expect("ppd parsed");
        assert_eq!(result.capabilities.copies_min, Some(1));
        assert_eq!(result.capabilities.copies_max, Some(99));
        assert_eq!(result.capabilities.copies_default, Some(3));
    }

    /// A PPD that says nothing about copies states no limit.
    #[test]
    fn a_ppd_without_copy_limits_leaves_them_unset() {
        let extractor = PpdCapabilityExtractor::new();
        let result = extractor
            .parse("*PPD-Adobe: \"4.3\"\n*ModelName: \"Quiet 200\"\n", None)
            .expect("ppd parsed");
        assert_eq!(result.capabilities.copies_min, None);
        assert_eq!(result.capabilities.copies_max, None);
        assert_eq!(result.capabilities.copies_default, None);
    }

    /// *Collate is the PPD's statement about collation, and it is a statement either way.
    #[test]
    fn collate_is_read_as_the_statement_it_is() {
        let extractor = PpdCapabilityExtractor::new();
        let yes = extractor
            .parse("*PPD-Adobe: \"4.3\"\n*Collate: True\n", None)
            .expect("ppd parsed");
        assert_eq!(yes.capabilities.collation_supported, Some(true));
        let no = extractor
            .parse("*PPD-Adobe: \"4.3\"\n*Collate: False\n", None)
            .expect("ppd parsed");
        assert_eq!(no.capabilities.collation_supported, Some(false));
        let silent = extractor
            .parse("*PPD-Adobe: \"4.3\"\n*ModelName: \"Quiet 200\"\n", None)
            .expect("ppd parsed");
        assert_eq!(silent.capabilities.collation_supported, None);
    }
}
