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
