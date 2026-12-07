//! snmp_v3_bridge_contract: the two halves of the v3 bridge have to name the same thing.
//!
//! The export is a `Java_...` symbol the JVM resolves by string, and the JSON it returns is read by
//! field name on the Kotlin side. Neither is checked by the compiler, and both fail silently: a
//! renamed field reads as "no identity" with `ok=false`, which is indistinguishable from a printer
//! that answered nothing.
//!
//! What it would catch:
//!   - the Kotlin `external fun` and the Rust export drifting apart in name or parameter count,
//!     which is the `UnsatisfiedLinkError` shape jni_export_contract.rs already guards for the
//!     other exports, extended to this one;
//!   - a JSON key renamed on one side only (`engineId` vs `engine_id`), which would lose the
//!     identity of every v3 printer without a single error;
//!   - an unknown auth protocol name being read as noAuth, which would send an unauthenticated
//!     request for a user who asked for authentication.

use std::fs;
use std::path::PathBuf;

const JNI_PREFIX: &str = "Java_com_mtolba_printerhubpro_nativecore_RustNetBridge_";
const EXPORT: &str = "nativeSnmpV3Probe";

fn manifest_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
}

fn read(relative: &str) -> String {
    let path = manifest_dir().join(relative);
    fs::read_to_string(&path).unwrap_or_else(|e| panic!("failed to read {}: {e}", path.display()))
}

fn lib_rs() -> String {
    read("src/lib.rs")
}

fn kotlin_bridge() -> String {
    read("../../app/src/main/java/com/mtolba/printerhubpro/nativecore/RustNetBridge.kt")
}

fn snmp_v3_rs() -> String {
    read("src/snmp_v3.rs")
}

/// The text between the parentheses of the first `name(` after `from`, up to its matching `)`.
fn params_after(source: &str, from: usize) -> Option<Vec<String>> {
    let open = from + source[from..].find('(')?;
    let close = open + source[open..].find(')')?;
    let inner = &source[open + 1..close];
    Some(
        inner
            .split(',')
            .map(|part| part.trim().to_string())
            .filter(|part| !part.is_empty())
            .collect(),
    )
}

#[test]
fn the_v3_export_and_the_kotlin_declaration_agree_on_name_and_arity() {
    let rust = lib_rs();
    let symbol = format!("{JNI_PREFIX}{EXPORT}");
    // The name is matched with its `(` so a suffix (…ProbeX) is a different export, not this one.
    let export_at = rust
        .find(&format!("pub extern \"system\" fn {symbol}("))
        .unwrap_or_else(|| panic!("lib.rs has no JNI export named {symbol}"));
    let rust_params = params_after(&rust, export_at).expect("the export has a parameter list");
    // JNIEnv and JClass are the receiver, not arguments the Kotlin declaration carries.
    assert_eq!(
        rust_params.len(),
        10,
        "the export takes JNIEnv, JClass and eight arguments (host, user, authProtocol, \
         authPassphrase, timeoutMs, port, evidencePorts, band); got {rust_params:?}"
    );

    let kotlin = kotlin_bridge();
    let decl_at = kotlin
        .find(&format!("private external fun {EXPORT}("))
        .unwrap_or_else(|| panic!("RustNetBridge.kt has no external fun {EXPORT}"));
    let kotlin_params = params_after(&kotlin, decl_at).expect("the declaration has a parameter list");
    assert_eq!(
        kotlin_params.len(),
        rust_params.len() - 2,
        "the Kotlin declaration takes {} arguments and the export takes {} after the receiver: {:?}",
        kotlin_params.len(),
        rust_params.len() - 2,
        kotlin_params
    );
    assert!(
        kotlin.contains(&format!("{EXPORT}(")),
        "the Kotlin side must call the export it declares"
    );
}

#[test]
fn the_engine_result_keys_are_the_keys_the_bridge_reads() {
    let engine = snmp_v3_rs();
    let json_at = engine
        .find("pub fn probe_result_json")
        .expect("snmp_v3.rs has probe_result_json");
    let json_body = &engine[json_at..json_at + 800];

    let kotlin = kotlin_bridge();
    let parse_at = kotlin
        .find("private fun parseSnmpV3Result")
        .expect("RustNetBridge.kt has parseSnmpV3Result");
    let parse_body = &kotlin[parse_at..parse_at + 1200];

    for key in ["ok", "engineId", "values", "reason"] {
        assert!(
            json_body.contains(&format!("\"{key}\"")),
            "the engine result does not emit the key {key:?}: {json_body}"
        );
        assert!(
            parse_body.contains(&format!("\"{key}\"")),
            "the bridge does not read the key {key:?} the engine emits: {parse_body}"
        );
    }
}

#[test]
fn an_unknown_auth_protocol_name_is_refused_not_downgraded() {
    use printer_core::snmp_v3_auth_protocol;
    use printer_core::AuthProtocol;

    // What the settings screen stores, in the spellings that reach the bridge.
    assert_eq!(snmp_v3_auth_protocol(""), Some(AuthProtocol::None));
    assert_eq!(snmp_v3_auth_protocol("NONE"), Some(AuthProtocol::None));
    assert_eq!(snmp_v3_auth_protocol(" none "), Some(AuthProtocol::None));
    assert_eq!(snmp_v3_auth_protocol("MD5"), Some(AuthProtocol::Md5));
    assert_eq!(snmp_v3_auth_protocol("md5"), Some(AuthProtocol::Md5));
    assert_eq!(snmp_v3_auth_protocol("SHA1"), Some(AuthProtocol::Sha1));
    assert_eq!(snmp_v3_auth_protocol("Sha1"), Some(AuthProtocol::Sha1));

    // Everything else is refused. A future protocol this build does not implement must not go out
    // as noAuth: the user asked for authentication and would get none.
    for refused in ["SHA256", "SHA-1", "AES", "MD5X", "privacy"] {
        assert_eq!(
            snmp_v3_auth_protocol(refused),
            None,
            "{refused:?} must be refused, not read as an auth mode"
        );
    }
}
