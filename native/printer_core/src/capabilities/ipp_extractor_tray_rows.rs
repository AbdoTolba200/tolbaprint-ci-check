//! Area E batch E9: Rust half of spec rows 31.1, 31.2, 31.3. Written, not compiled, not run.
//! Input trays come only from `media-source-supported`: what the printer says it
//! supports, not what is loaded. Nothing here is measured, so nothing may claim it is.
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

/// 31.1: feed sources are the printer's own keywords, in order, one tray each. Manual,
/// bypass and roll keep the printer's word; none is added.
#[test]
fn row_31_1_trays_are_exactly_the_reported_sources() {
    let result = extract(vec![
        ("media-source-supported", 0x44, "tray-1"),
        ("media-source-supported", 0x44, "manual"),
        ("media-source-supported", 0x44, "by-pass-tray"),
        ("media-source-supported", 0x44, "roll-1"),
    ]);
    let names: Vec<&str> = result.capabilities.input_trays.iter().map(|t| t.name.as_str()).collect();
    assert_eq!(names, vec!["tray-1", "manual", "by-pass-tray", "roll-1"]);
    let ids: Vec<&str> = result.capabilities.input_trays.iter().map(|t| t.id.as_str()).collect();
    assert_eq!(ids, vec!["tray-1", "tray-2", "tray-3", "tray-4"], "ids are ours, by position");
    assert!(result.capabilities.attribute_evidence.contains(attribute::INPUT_TRAYS));
}

/// 31.1: a printer that reports no sources gets no trays, not a default one.
#[test]
fn row_31_1_no_reported_source_means_no_trays() {
    let result = extract(vec![("printer-name", 0x42, "Quiet 200")]);
    assert!(result.capabilities.input_trays.is_empty());
    assert!(!result.capabilities.attribute_evidence.contains(attribute::INPUT_TRAYS));
}

/// 31.2 and 31.3: IPP gives no loaded size, type, weight or level per tray. Even when
/// media-ready is present it is not read, so every per-tray field stays unknown and a
/// declared media list is never presented as sensed paper.
#[test]
fn row_31_2_31_3_no_loaded_paper_is_claimed_from_ipp() {
    let result = extract(vec![
        ("media-source-supported", 0x44, "tray-1"),
        ("media-supported", 0x44, "iso_a4_210x297mm"),
        ("media-ready", 0x44, "iso_a4_210x297mm"),
        ("media-type-supported", 0x44, "stationery"),
    ]);
    let tray = &result.capabilities.input_trays[0];
    assert_eq!(tray.capacity, None, "capacity was not reported");
    assert_eq!(tray.current_level, None, "level was not reported");
    assert!(tray.supported_media_types.is_empty(), "no per-tray type was reported");
    assert!(tray.supported_media_sizes.is_empty(), "no per-tray size was reported");
    assert!(!result.capabilities.supported_media_sizes.is_empty(), "the printer-wide declared list is kept");
}
