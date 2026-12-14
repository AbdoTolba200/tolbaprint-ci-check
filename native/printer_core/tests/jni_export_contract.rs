//! JNI export contract tests.
//!
//! Guards the exact regression where `nativeQueryCapabilities` was exported
//! as a bare `extern "C"` symbol without the `Java_…` JNI prefix — which made
//! Kotlin's `external fun` resolve fail with `UnsatisfiedLinkError` (an `Error`,
//! so the surrounding `catch (e: Exception)` never caught it).

use std::fs;
use std::path::PathBuf;

const JNI_PREFIX: &str = "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_";

fn lib_rs_source() -> String {
    let manifest_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let path = manifest_dir.join("src").join("lib.rs");
    fs::read_to_string(&path)
        .unwrap_or_else(|e| panic!("failed to read {}: {e}", path.display()))
}

/// Extract `(extern_abi, symbol_name)` pairs for every `#[no_mangle] pub extern fn`.
fn no_mangle_exports(source: &str) -> Vec<(String, String)> {
    let mut exports = Vec::new();
    let mut rest = source;

    while let Some(pos) = rest.find("#[no_mangle]") {
        rest = &rest[pos..];
        // Take the window up to the opening brace of the function body.
        let end = rest.find('{').unwrap_or(rest.len());
        let header = &rest[..end];

        // Only function exports, not statics or other attributes.
        if let Some(extern_pos) = header.find("pub extern") {
            let decl = &header[extern_pos..];
            let abi = decl
                .split('"')
                .nth(1)
                .unwrap_or("")
                .to_string();
            let name = decl
                .split("fn ")
                .nth(1)
                .and_then(|tail| {
                    tail.split(|c: char| c == '(' || c.is_whitespace())
                        .next()
                })
                .unwrap_or("")
                .to_string();
            if !name.is_empty() {
                exports.push((abi, name));
            }
        }

        rest = &rest[end..];
    }

    exports
}

#[test]
fn every_no_mangle_export_is_a_properly_prefixed_jni_symbol() {
    let source = lib_rs_source();
    let exports = no_mangle_exports(&source);

    assert!(
        exports.len() >= 21,
        "expected at least 21 JNI exports, found {}: {:?}",
        exports.len(),
        exports.iter().map(|(_, n)| n).collect::<Vec<_>>()
    );

    for (abi, name) in &exports {
        assert_eq!(
            abi, "system",
            "export `{name}` must use `extern \"system\"` (JVM ABI), found `{abi}`"
        );
        assert!(
            name.starts_with(JNI_PREFIX),
            "export `{name}` is missing the required JNI symbol prefix `{JNI_PREFIX}` — \
             Kotlin `external fun` would throw UnsatisfiedLinkError (uncaught Error)"
        );
    }
}

#[test]
fn query_capabilities_export_uses_full_jni_symbol() {
    let source = lib_rs_source();
    assert!(
        source.contains(&format!(
            "pub extern \"system\" fn {JNI_PREFIX}nativeQueryCapabilities"
        )),
        "nativeQueryCapabilities must be exported under the full JNI symbol name"
    );
    // The old broken form must never come back.
    assert!(
        !source.contains("pub extern \"C\" fn nativeQueryCapabilities"),
        "bare `extern \"C\" fn nativeQueryCapabilities` export reintroduced"
    );
}

#[test]
fn tls_status_export_exists_under_the_full_jni_symbol() {
    let source = lib_rs_source();
    assert!(
        source.contains(&format!(
            "pub extern \"system\" fn {JNI_PREFIX}nativeIppLastTlsStatus"
        )),
        "RustNetBridge.nativeIppLastTlsStatus needs this export or the call throws UnsatisfiedLinkError"
    );
}


/// Row 51.42: every export the engine ships, pinned. Before this, nothing in the tree said how many
/// exports there are, so one could be added and no test would notice; an export with no caller is a
/// symbol nobody can reach, and the only way to keep that visible is to make adding one a decision
/// somebody has to write down.
///
/// The list is the 97 symbols at head 1dfd728f (mirror 635d5121), in name order.
const PINNED_EXPORTS: [&str; 101] = [
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAdaptiveProbe",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAdaptiveProbeMany",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAnalyzeIdentity",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeAnalyzeIdentityWithPjl",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCancelFlagFree",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCancelFlagNew",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCancelFlagSet",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeChooseSubnet",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeClassifyEndpoint",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeCollectPrinterIntelligence",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeConfidenceScore",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDetectModelFamily",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDetectVendor",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDeviceKindKey",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeDisplayBrand",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEffectivePageRange",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEsclCapabilities",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEsclCapabilitiesFromXml",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeEvaluateNetworkTrust",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFieldLogRecord",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintAnswersBegin",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintAnswersEnd",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintApplyUserCorrection",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintApplyVerification",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintBandForRow",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintBandLabel",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintBandOf",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCarryForwardJson",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCorrectedSummaryLine",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCorrectionBand",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintCorrectionSummaryLine",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintEvaluate",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintEvidenceJson",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintExplainClassification",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintListingFor",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintMergeScanKeepingVerification",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintSignalsFromProbe",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintStoredCorrection",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintStoredVerdict",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintStoredVerdictJson",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintSummaryLine",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeFingerprintWithProbeRecords",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppCancelJob",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppCopiesDecision",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppErrorKeyword",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppGetHeldJobs",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppGetJobAttributes",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppGetPrinterAttributes",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppJobAttributePlan",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppJobStateName",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppLastTlsFingerprint",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppLastTlsStatus",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppLayoutCapabilities",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppPrintJob",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppPullPrintSupport",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppReleaseJob",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppSecurePrintCapabilities",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppSetCredentials",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIppSetTlsPin",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeIsPrivateLanHost",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeLegacyKindKey",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeLpdSend",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMarkerSupplies",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMarkerSuppliesInto",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsBegin",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsDiscover",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsEnd",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsFinish",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsFoundCount",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsNextToResolve",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsOffer",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsPlan",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMdnsResolved",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeMergeCapabilityStatus",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeNetworkInfo",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeNormalizeIdentity",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativePjlIdentityIdJson",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativePjlModelFromReply",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativePjlProbe",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeProbeHost",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeQueryCapabilities",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeReachability",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeResolveHost",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeReverseDns",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeScanPlan",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeServiceSummaryKey",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSnmpProbe",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSnmpV3Probe",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpCancel",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpDiscover",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpIdentity",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpSearch",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeSsdpUnicastLocations",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeStartDiscovery",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeStoredMarkerSupplies",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTcpProbe",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTcpSend",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTcpSendCancelable",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTlsIdentityOf",
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeTlsSubjectIdentity",
    // 34.26: the margin rule the app asks before it submits. Declared and called from
    // RustNetBridge.validateMarginChoice, which the IPP submit path calls with the printer's own
    // margins row, so the value about to be sent is checked against the sets it came from.
    "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_nativeValidateMarginChoice",
];

#[test]
fn the_export_inventory_is_pinned_so_a_new_export_cannot_arrive_silently() {
    let exports = no_mangle_exports(&lib_rs_source());
    let mut found: Vec<String> = exports.iter().map(|(_, name)| name.clone()).collect();
    found.sort();
    let pinned: Vec<String> = PINNED_EXPORTS.iter().map(|name| name.to_string()).collect();

    let added: Vec<&String> = found.iter().filter(|name| !pinned.contains(name)).collect();
    let removed: Vec<&String> = pinned.iter().filter(|name| !found.contains(name)).collect();

    assert!(
        added.is_empty(),
        "new exports that nothing pins: {added:?}. Add each one here, and make sure something calls \
         it: an export with no caller is a symbol nothing in the tree can reach."
    );
    assert!(
        removed.is_empty(),
        "pinned exports that are gone: {removed:?}. Remove them here in the same change."
    );
    assert_eq!(found.len(), 101, "the count is part of the pin, not a comment on it");
}

/// The Kotlin side of the same list.
///
/// Caller coverage is the half this crate cannot see: whether a symbol is *called* is a fact about
/// Kotlin, and nothing here runs Kotlin. What it can see is whether the symbol is *declared*, which
/// is what a caller needs before it can exist. The difference between the two sets is the work left,
/// and it is named rather than tolerated: one export is declared nowhere, so nothing in the tree can
/// call it. If that changes, this test fails and the exception has to be removed here - the list of
/// unwired exports may only shrink.
///
/// The one exception is `nativeCollectPrinterIntelligence`, and it is deliberate, not an oversight:
/// the intelligence layer is something the owner asked the app to have, so the export stays even
/// though nothing in this tree declares it yet. The entry is here to keep that visible until
/// something reaches it. It leaves this list only by being declared - deleting the symbol to make
/// this test tidy would throw away the work the layer is for.
#[test]
fn every_export_is_declared_on_the_kotlin_side_except_the_one_that_is_known_not_to_be() {
    let manifest_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    let kotlin_path = manifest_dir
        .join("..")
        .join("..")
        .join("app/src/main/java/com/mtolba/printerhubpro/nativecore/RustNetBridge.kt");
    let kotlin = fs::read_to_string(&kotlin_path)
        .unwrap_or_else(|e| panic!("failed to read {}: {e}", kotlin_path.display()));

    let mut declared: Vec<String> = kotlin
        .match_indices("external fun ")
        .map(|(pos, needle)| {
            kotlin[pos + needle.len()..]
                .split(|c: char| c == '(' || c.is_whitespace())
                .next()
                .unwrap_or("")
                .to_string()
        })
        .filter(|name| !name.is_empty())
        .collect();
    declared.sort();

    let exports = no_mangle_exports(&lib_rs_source());
    let mut undeclared: Vec<String> = exports
        .iter()
        .map(|(_, name)| name.trim_start_matches(JNI_PREFIX).to_string())
        .filter(|name| !declared.contains(name))
        .collect();
    undeclared.sort();

    assert_eq!(
        undeclared,
        vec!["nativeCollectPrinterIntelligence".to_string()],
        "the set of exports the Kotlin side does not declare changed. It may only shrink: if this \
         export is now declared, remove it from this expectation; if a new export arrived without a \
         declaration, wire it or delete it."
    );

    let orphaned: Vec<String> = declared
        .iter()
        .filter(|name| {
            !exports
                .iter()
                .any(|(_, export)| export.trim_start_matches(JNI_PREFIX) == name.as_str())
        })
        .cloned()
        .collect();
    assert!(
        orphaned.is_empty(),
        "Kotlin declares externals the engine does not export: {orphaned:?}. That is an \
         UnsatisfiedLinkError waiting for the first call."
    );
}
