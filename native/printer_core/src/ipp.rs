use serde::{Deserialize, Serialize};
use std::io::{self, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::collections::HashMap;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use crate::capabilities::ipp_extractor::{
    job_hold_until_supported, job_password_support, ReportedAttributes,
};
use crate::capabilities::models::JobPasswordSupport;
use crate::duplicate_suppression::{duplicate_suppression_for, DuplicateSuppression};

const IPP_VERSION_MAJOR: u8 = 0x01;
const IPP_VERSION_MINOR: u8 = 0x01;

/// ipp-versions-supported, remembered per printer as the two bytes every request carries.
///
/// 1.1 is the floor and the default: every printer that speaks IPP accepts it, so a printer that
/// never advertises 2.0 must not see a failed request before the working one. The value is keyed by
/// the printer's host and port rather than held in one global, because one printer advertising 2.0
/// says nothing about the printer in the next room - nor about a second printer behind the same
/// address on another port.
///
/// Nothing here expires an entry: it lives as long as the process does, so recording a version for
/// a printer changes what every later request to that printer sends. Anything that asserts the two
/// version bytes has to set them for the printer it uses rather than trust what is left over.
fn version_registry() -> &'static Mutex<HashMap<String, [u8; 2]>> {
    static REGISTRY: OnceLock<Mutex<HashMap<String, [u8; 2]>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

/// The host and port of an ipp(s) URI: the key a printer is remembered by.
///
/// The address alone is not the printer. Two devices can answer on one address at different ports,
/// so a 2.0 answer from the one on 631 must not put 2.0 on the wire for the one on 632. The port is
/// the one the request would actually connect to: an explicit port wins, and a URI with none takes
/// the scheme's default, which is 631 for ipp and 443 for ipps - the same defaults the endpoint
/// normaliser applies, so "ipp://host/ipp/print" and "ipp://host:631/ipp/print" stay one printer.
fn version_host_key(printer_uri: &str) -> String {
    let (scheme, rest) = match printer_uri.split_once("://") {
        Some((scheme, rest)) => (scheme, rest),
        None => ("", printer_uri),
    };
    let authority = rest.split('/').next().unwrap_or(rest);
    let (host, explicit_port) = match authority.rsplit_once(':') {
        Some((host, port))
            if !host.is_empty() && !port.is_empty() && port.chars().all(|c| c.is_ascii_digit()) =>
        {
            (host, Some(port))
        }
        _ => (authority, None),
    };
    let default_port = if scheme.eq_ignore_ascii_case("ipps") { "443" } else { "631" };
    let port = explicit_port.unwrap_or(default_port).trim_start_matches('0');
    let port = if port.is_empty() { "0" } else { port };
    format!("{}:{}", host.to_ascii_lowercase(), port)
}

/// The version bytes for a request to this printer: what it advertised, or 1.1 when it never did.
fn request_version_bytes(printer_uri: &str) -> [u8; 2] {
    version_registry()
        .lock()
        .ok()
        .and_then(|registry| registry.get(&version_host_key(printer_uri)).copied())
        .unwrap_or([IPP_VERSION_MAJOR, IPP_VERSION_MINOR])
}

/// Remembers the highest IPP version both sides speak, read from a Get-Printer-Attributes answer.
///
/// Silent by design: an absent, unreadable or unrecognised value leaves 1.1 in place instead of
/// failing the probe, because 1.1 is what the app has always sent and it works everywhere.
fn adopt_ipp_version(printer_uri: &str, attributes: &[IppAttributeEntry]) {
    let mut highest = (IPP_VERSION_MAJOR, IPP_VERSION_MINOR);
    for entry in attributes {
        if !entry.name.eq_ignore_ascii_case("ipp-versions-supported") {
            continue;
        }
        for token in entry.value.split(|c: char| c == ',' || c.is_whitespace()) {
            let mut parts = token.trim().split('.');
            let (Some(major), Some(minor)) = (parts.next(), parts.next()) else {
                continue;
            };
            let (Ok(major), Ok(minor)) = (major.parse::<u8>(), minor.parse::<u8>()) else {
                continue;
            };
            if (major, minor) > highest {
                highest = (major, minor);
            }
        }
    }
    // Only a version this engine actually speaks is adopted. 2.0 is the one that exists today; a
    // printer offering 3.0 does not make 3.0 safe to send.
    if highest != (2, 0) {
        return;
    }
    if let Ok(mut registry) = version_registry().lock() {
        registry.insert(version_host_key(printer_uri), [2, 0]);
    }
}

const OP_PRINT_JOB: u16 = 0x0002;
const OP_GET_PRINTER_ATTRIBUTES: u16 = 0x000B;
const OP_GET_JOB_ATTRIBUTES: u16 = 0x0009;
const OP_CANCEL_JOB: u16 = 0x0008;
const OP_GET_JOBS: u16 = 0x000A;
// RFC 8011 operation codes: Release-Job is 0x000D. 0x0011 is Resume-Printer, which takes no
// job-id and no job-password and is a printer operation, not a job one.
const OP_RELEASE_JOB: u16 = 0x000d;

const TAG_OPERATION_ATTRIBUTES: u8 = 0x01;
const TAG_JOB_ATTRIBUTES: u8 = 0x02;
const TAG_PRINTER_ATTRIBUTES: u8 = 0x04;
const TAG_END_OF_ATTRIBUTES: u8 = 0x03;

const TAG_OCTET_STRING: u8 = 0x30;
const TAG_INTEGER: u8 = 0x21;
const TAG_BOOLEAN: u8 = 0x22;
const TAG_ENUM: u8 = 0x23;
const TAG_RESOLUTION: u8 = 0x32;
const TAG_RANGE_OF_INTEGER: u8 = 0x33;
const TAG_TEXT_WITHOUT_LANGUAGE: u8 = 0x41;
const TAG_NAME_WITHOUT_LANGUAGE: u8 = 0x42;
const TAG_KEYWORD: u8 = 0x44;
const TAG_URI: u8 = 0x45;
const TAG_CHARSET: u8 = 0x47;
const TAG_NATURAL_LANGUAGE: u8 = 0x48;
const TAG_MIME_MEDIA_TYPE: u8 = 0x49;
/// RFC 8010 collection encoding: begCollection, memberAttrName, endCollection. A member's
/// value is written as an ordinary value attribute with an empty name.
const TAG_BEG_COLLECTION: u8 = 0x34;
const TAG_END_COLLECTION: u8 = 0x37;
const TAG_MEMBER_ATTR_NAME: u8 = 0x4A;


// ---------------------------------------------------------------------------
// Printer credentials (HTTP Basic) registry.
//
// The Kotlin layer registers the decrypted per-printer credentials for a
// host:port right before it calls an IPP operation. `send_http_ipp` looks the
// pair up and adds `Authorization: Basic ...`. Credentials live only in process
// memory, are never logged and never serialized into any result JSON.
// Kept inside this file because the integration tests compile ipp.rs verbatim.
// ---------------------------------------------------------------------------

static IPP_CREDENTIALS: OnceLock<Mutex<HashMap<String, (String, String)>>> = OnceLock::new();

fn credential_key(host: &str, port: i32) -> String {
    format!("{}:{}", host.trim().trim_end_matches('.').to_ascii_lowercase(), port)
}

/// Registers (or, when both user and password are empty, clears) credentials
/// for `host:port`.
pub fn set_ipp_credentials(host: &str, port: i32, user: &str, password: &str) {
    let map = IPP_CREDENTIALS.get_or_init(|| Mutex::new(HashMap::new()));
    if let Ok(mut guard) = map.lock() {
        let key = credential_key(host, port);
        if user.is_empty() && password.is_empty() {
            guard.remove(&key);
        } else {
            guard.insert(key, (user.to_string(), password.to_string()));
        }
    }
}

fn lookup_ipp_credentials(host: &str, port: i32) -> Option<(String, String)> {
    IPP_CREDENTIALS
        .get()
        .and_then(|map| map.lock().ok())
        .and_then(|guard| guard.get(&credential_key(host, port)).cloned())
}

// ---- Spec 42: TLS TOFU with SHA-256 certificate pinning -------------------
// Keyed like credentials ("host:port"). `pins` holds fingerprints the app has
// trusted (loaded from Kotlin storage); `seen` holds the last fingerprint a
// handshake actually presented so the UI can show it before the user trusts it.
static IPP_TLS_PINS: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();
static IPP_TLS_SEEN: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();
/// Spec 42.2/42.5: set when the last handshake presented a fingerprint different from the
/// pinned one. The value is "<pinned>|<presented>". Removed again by a handshake that matches
/// (or has no pin), and when the pin is cleared or replaced by the user.
static IPP_TLS_MISMATCH: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();

/// Stable machine-readable code for a changed certificate. The UI keys the mandatory warning
/// on this string, never on the wording of an error message.
pub const TLS_PIN_MISMATCH_CODE: &str = "TLS_PIN_MISMATCH";

/// 42.1: the printer's certificate was never trusted, which is a first-time question and not the
/// alarm [TLS_PIN_MISMATCH_CODE] raises. A changed certificate means someone may be intercepting; an
/// untrusted one means nobody has said yes yet. The two must not share a word, because the app must
/// not say the frightening one when the harmless one is true.
pub const PRINTER_CERTIFICATE_NOT_TRUSTED_CODE: &str = "PRINTER_CERTIFICATE_NOT_TRUSTED";

/// 42.1: the refusal a document gets when the printer's certificate has never been trusted. It is
/// its own stage - the TCP connection was made, so this is not "unreachable" - and it carries the
/// code and the fingerprint the screen needs. It names both ways out and no third one: trust this
/// certificate, or print over another transport. There is no continue-anyway.
/// 42.1: what a failed send means for the job. Only a failure after the request bytes went out can
/// be uncertain; a connection that never opened and a certificate that was refused printed nothing.
/// Exhaustive over the stage, so a new stage cannot be added without deciding which it is.
fn send_outcome_for(stage: HttpSendStage) -> &'static str {
    match stage {
        HttpSendStage::WriteBody | HttpSendStage::ReadResponse => "uncertain",
        HttpSendStage::Connect | HttpSendStage::TlsCertificate | HttpSendStage::WriteHeader => "failed",
    }
}

fn certificate_not_trusted_error(seen: &str) -> HttpSendError {
    HttpSendError {
        stage: HttpSendStage::TlsCertificate,
        message: format!(
            "{PRINTER_CERTIFICATE_NOT_TRUSTED_CODE}: this printer's certificate has not been trusted \
             yet (SHA-256 {seen}). Trust this printer's certificate, or print over another \
             transport. The document was not sent."
        ),
    }
}

fn tls_map(cell: &'static OnceLock<Mutex<HashMap<String, String>>>) -> &'static Mutex<HashMap<String, String>> {
    cell.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Normalizes a fingerprint to 64 lowercase hex chars; None when malformed.
pub fn normalize_fingerprint(raw: &str) -> Option<String> {
    let hex: String = raw
        .chars()
        .filter(|c| !matches!(c, ':' | ' ' | '-'))
        .map(|c| c.to_ascii_lowercase())
        .collect();
    if hex.len() == 64 && hex.chars().all(|c| c.is_ascii_hexdigit()) {
        Some(hex)
    } else {
        None
    }
}

pub fn cert_sha256_hex(der: &[u8]) -> String {
    use sha2::{Digest, Sha256};
    Sha256::digest(der).iter().map(|b| format!("{b:02x}")).collect()
}

/// A new pin (or clearing it) is the user answering the warning, so the old refusal no longer applies.
fn clear_tls_mismatch(key: &str) {
    if let Ok(mut guard) = tls_map(&IPP_TLS_MISMATCH).lock() {
        guard.remove(key);
    }
}

/// Registers a trusted fingerprint for host:port (empty string clears it).
/// Returns false when a non-empty value is not a valid SHA-256 hex string.
pub fn set_tls_pin(host: &str, port: i32, fingerprint: &str) -> bool {
    let key = credential_key(host, port);
    let Ok(mut guard) = tls_map(&IPP_TLS_PINS).lock() else { return false };
    if fingerprint.trim().is_empty() {
        guard.remove(&key);
        clear_tls_mismatch(&key);
        return true;
    }
    match normalize_fingerprint(fingerprint) {
        Some(fp) => {
            clear_tls_mismatch(&key);
            guard.insert(key, fp);
            true
        }
        None => false,
    }
}

pub fn lookup_tls_pin(host: &str, port: i32) -> Option<String> {
    tls_map(&IPP_TLS_PINS).lock().ok()?.get(&credential_key(host, port)).cloned()
}

/// Spec 41.4: the certificate's end of validity, as the last handshake saw it. Kept per
/// host:port next to the fingerprint, as an RFC 3339 UTC string ("" when unknown).
static IPP_TLS_NOT_AFTER: OnceLock<Mutex<HashMap<String, String>>> = OnceLock::new();

/// One DER element: (tag, content, rest). Handles short form and long form lengths up to
/// four length bytes; anything else is `None`.
fn der_tlv(buf: &[u8]) -> Option<(u8, &[u8], &[u8])> {
    let tag = *buf.first()?;
    let first = *buf.get(1)?;
    let (len, header) = if first < 0x80 {
        (first as usize, 2usize)
    } else {
        let n = (first & 0x7f) as usize;
        if n == 0 || n > 4 || buf.len() < 2 + n {
            return None;
        }
        let mut len = 0usize;
        for b in &buf[2..2 + n] {
            len = (len << 8) | *b as usize;
        }
        (len, 2 + n)
    };
    let end = header.checked_add(len)?;
    if buf.len() < end {
        return None;
    }
    Some((tag, &buf[header..end], &buf[end..]))
}

fn der_time(tag: u8, content: &[u8]) -> Option<chrono::DateTime<chrono::Utc>> {
    use chrono::TimeZone;
    let text = std::str::from_utf8(content).ok()?;
    let digits = text.strip_suffix('Z')?;
    let full = match tag {
        // UTCTime YYMMDDHHMMSS: RFC 5280 reads 50-99 as 19xx and 00-49 as 20xx.
        0x17 if digits.len() == 12 => {
            let yy: u32 = digits.get(0..2)?.parse().ok()?;
            format!("{}{}", if yy >= 50 { "19" } else { "20" }, digits)
        }
        // GeneralizedTime YYYYMMDDHHMMSS.
        0x18 if digits.len() == 14 => digits.to_string(),
        _ => return None,
    };
    let naive = chrono::NaiveDateTime::parse_from_str(&full, "%Y%m%d%H%M%S").ok()?;
    Some(chrono::Utc.from_utc_datetime(&naive))
}

/// The `notAfter` of an X.509 certificate in DER, or `None` when it cannot be read.
/// Certificate ::= SEQUENCE { tbsCertificate SEQUENCE { [0] version OPTIONAL, serial,
/// signature, issuer, validity SEQUENCE { notBefore, notAfter }, ... }, ... }
pub fn cert_not_after(der: &[u8]) -> Option<chrono::DateTime<chrono::Utc>> {
    let (tag, cert, _) = der_tlv(der)?;
    if tag != 0x30 {
        return None;
    }
    let (tag, tbs, _) = der_tlv(cert)?;
    if tag != 0x30 {
        return None;
    }
    let mut rest = tbs;
    let (mut tag, mut _content, mut after) = der_tlv(rest)?;
    if tag == 0xA0 {
        rest = after;
        let next = der_tlv(rest)?;
        tag = next.0;
        _content = next.1;
        after = next.2;
    }
    // `tag` is now the serial number (INTEGER); skip it, the signature and the issuer.
    if tag != 0x02 {
        return None;
    }
    rest = after;
    for _ in 0..2 {
        let (_, _, next) = der_tlv(rest)?;
        rest = next;
    }
    let (tag, validity, _) = der_tlv(rest)?;
    if tag != 0x30 {
        return None;
    }
    let (_, _, after_not_before) = der_tlv(validity)?;
    let (time_tag, time_content, _) = der_tlv(after_not_before)?;
    der_time(time_tag, time_content)
}

/// When the last handshake's certificate stops being valid, as RFC 3339 UTC ("" when it
/// was never read). The trust prompt shows this, and shows "expired" when it is past.
pub fn last_seen_tls_not_after(host: &str, port: i32) -> String {
    tls_map(&IPP_TLS_NOT_AFTER)
        .lock()
        .ok()
        .and_then(|g| g.get(&credential_key(host, port)).cloned())
        .unwrap_or_default()
}

/// `Some(true)` when the last certificate seen is past its end date, `Some(false)` when it
/// is not, `None` when the date was never read. Unknown is not "valid".
pub fn last_seen_tls_expired(host: &str, port: i32) -> Option<bool> {
    let text = last_seen_tls_not_after(host, port);
    if text.is_empty() {
        return None;
    }
    let not_after = chrono::DateTime::parse_from_rfc3339(&text).ok()?;
    Some(not_after.with_timezone(&chrono::Utc) < chrono::Utc::now())
}

/// Fingerprint the last TLS handshake to host:port presented ("" when none).
pub fn last_seen_tls_fingerprint(host: &str, port: i32) -> String {
    tls_map(&IPP_TLS_SEEN)
        .lock()
        .ok()
        .and_then(|g| g.get(&credential_key(host, port)).cloned())
        .unwrap_or_default()
}

/// Spec 42.5: `Some((pinned, presented))` when the last handshake to host:port was refused
/// because the certificate no longer matches the pin; `None` otherwise.
pub fn last_tls_pin_mismatch(host: &str, port: i32) -> Option<(String, String)> {
    let text = tls_map(&IPP_TLS_MISMATCH)
        .lock()
        .ok()
        .and_then(|g| g.get(&credential_key(host, port)).cloned())?;
    let (pinned, presented) = text.split_once('|')?;
    Some((pinned.to_string(), presented.to_string()))
}

/// Everything the trust screen needs about the last handshake to host:port, as one JSON object:
/// `fingerprint` (SHA-256 hex or ""), `notAfter` (RFC 3339 or ""), `expired` (true, false, or
/// null when the date was never read; unknown is not "valid"), `pinned` (a pin is registered),
/// `pinMismatch` (the certificate changed), `code` (TLS_PIN_MISMATCH or "") and the two
/// fingerprints of a mismatch.
pub fn last_tls_status_json(host: &str, port: i32) -> String {
    let mismatch = last_tls_pin_mismatch(host, port);
    serde_json::json!({
        "fingerprint": last_seen_tls_fingerprint(host, port),
        "notAfter": last_seen_tls_not_after(host, port),
        "expired": last_seen_tls_expired(host, port),
        "pinned": lookup_tls_pin(host, port).is_some(),
        "pinMismatch": mismatch.is_some(),
        "code": if mismatch.is_some() { TLS_PIN_MISMATCH_CODE } else { "" },
        "pinnedFingerprint": mismatch.as_ref().map(|m| m.0.clone()).unwrap_or_default(),
        "presentedFingerprint": mismatch.as_ref().map(|m| m.1.clone()).unwrap_or_default(),
    })
    .to_string()
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity((input.len() + 2) / 3 * 4);
    for chunk in input.chunks(3) {
        let b = [chunk[0], *chunk.get(1).unwrap_or(&0), *chunk.get(2).unwrap_or(&0)];
        let n = ((b[0] as u32) << 16) | ((b[1] as u32) << 8) | b[2] as u32;
        out.push(TABLE[((n >> 18) & 63) as usize] as char);
        out.push(TABLE[((n >> 12) & 63) as usize] as char);
        out.push(if chunk.len() > 1 { TABLE[((n >> 6) & 63) as usize] as char } else { '=' });
        out.push(if chunk.len() > 2 { TABLE[(n & 63) as usize] as char } else { '=' });
    }
    out
}

/// Credentials must not be sent over a connection nobody has verified.
///
/// Two connections fail that test. Plain `ipp://` has no certificate at all, so the Basic header is
/// readable by every device on the path - a saved password is the one thing this engine can keep off
/// the wire even when the document itself cannot be encrypted. And a self-signed TLS connection whose
/// certificate is not pinned yet trusts whoever answered first, so the password would go to the first
/// peer that presented a certificate.
///
/// A pin only means something on TLS, which is why `http` is refused whatever the pin registry says:
/// there is no handshake for a pin to apply to.
fn credentials_policy(scheme: &str, allow_self_signed_tls: bool, pin_present: bool) -> bool {
    scheme == "https" && (!allow_self_signed_tls || pin_present)
}

fn credentials_may_be_sent(scheme: &str, allow_self_signed_tls: bool, host: &str, port: i32) -> bool {
    credentials_policy(scheme, allow_self_signed_tls, lookup_tls_pin(host, port).is_some())
}

/// Whether this request must wait for a trusted certificate before it may be written.
///
/// A document is the one thing here the user cannot take back: once it is on the wire, whoever
/// answered has it. On a self-signed connection with no stored pin the verifier accepts the first
/// certificate it sees, which is right for learning the fingerprint and wrong for handing over a
/// document - the first peer to answer is trusted by definition. Probes and status reads still go
/// through, because they are how the app learns the fingerprint to show the user.
fn document_needs_a_trusted_certificate(
    carries_document: bool,
    allow_self_signed_tls: bool,
    pin_present: bool,
) -> bool {
    carries_document && allow_self_signed_tls && !pin_present
}

fn basic_auth_header(user: &str, password: &str) -> String {
    format!(
        "Authorization: Basic {}\r\n",
        base64_encode(format!("{user}:{password}").as_bytes())
    )
}

#[derive(Debug, Clone)]
pub struct IppEndpointInput {
    pub host: String,
    pub port: i32,
    pub path: String,
    pub service_type: String,
    pub protocol_hint: String,
    pub timeout_ms: i32,
    pub allow_self_signed_tls: bool,
}

#[derive(Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct IppJobOptions {
    #[serde(default)]
    pub media: String,
    #[serde(default)]
    pub media_source: String,
    #[serde(default)]
    pub sides: String,
    #[serde(default)]
    pub print_color_mode: String,
    #[serde(default)]
    pub print_quality: i32,
    #[serde(default)]
    pub print_scaling: String,
    #[serde(default)]
    pub page_range: String,
    /// The chosen paper's own dimensions in millimetres, when the app knows them. They are what
    /// lets a margin travel inside the same media-col as the paper: `media` and `media-col` must
    /// not both be present on one request, so the paper has to be described inside the
    /// collection instead of beside it.
    #[serde(default)]
    pub media_width_mm: Option<i32>,
    #[serde(default)]
    pub media_height_mm: Option<i32>,
    /// PWG 5100.7 media-col margins, in hundredths of a millimetre, one per edge. Each is
    /// sent as a member of the `media-col` job attribute; an edge left None is not sent, so
    /// the device keeps its own margin there instead of being handed a guessed number.
    #[serde(default)]
    pub margin_top: Option<i64>,
    #[serde(default)]
    pub margin_bottom: Option<i64>,
    #[serde(default)]
    pub margin_left: Option<i64>,
    #[serde(default)]
    pub margin_right: Option<i64>,
    /// output-bin-supported. Empty = not sent.
    #[serde(default)]
    pub output_bin: String,
    /// The UI's own orientation token: "portrait" | "landscape" (empty = printer default). The
    /// tokens are this app's names; what goes on the wire is the RFC 8011 5.3.6
    /// `orientation-requested` enum, 3 = portrait and 4 = landscape (see
    /// orientation_requested_enum, which is where the mapping lives).
    #[serde(default)]
    pub orientation: String,
    /// PWG 5100.13 media-type keyword (e.g. "stationery", "photographic"); empty
    /// = printer default, attribute omitted.
    #[serde(default)]
    pub media_type: String,
    /// Spec 43 secure print: PIN sent as the PWG 5100.11 `job-password` (octetString) with
    /// `job-password-encryption=none`. Empty = not a secure job. SECRET: never logged;
    /// the manual Debug impl below redacts it.
    #[serde(default)]
    pub job_password: String,
    /// Spec 43 job release: `job-hold-until` keyword, e.g. "indefinite" (held until released
    /// at the printer). Empty = print now. Only [a-z0-9-] keywords are sent.
    #[serde(default)]
    pub job_hold_until: String,
    /// 6.27 finishing: the finishing operations this job asks for, in this app's own names
    /// ("staple", "punch", "bind", "saddle-stitch", "edge-stitch", "fold", "trim", "booklet").
    /// Empty = the job asked for no finishing and no `finishings` attribute is sent, because a
    /// job that asked for nothing must not look like one that asked for "none". A name this app
    /// cannot map is dropped and reported in `finishings_note`, never mapped to a guess.
    #[serde(default)]
    pub finishings: Vec<String>,
    /// 6.27 collation, as the RFC 8011 5.2.4 `multiple-document-handling` job attribute:
    /// "collated" or "uncollated". Empty = the app said nothing about collation and the
    /// attribute is not sent, so the printer's own default applies. Any other word is dropped
    /// and reported in `collate_note`: the wrong word here changes how the copies come out.
    #[serde(default)]
    pub collate: String,
    /// Spec 43 secure print: the app recorded that this job must wait for a PIN at the printer.
    /// True with an empty `job_password` is a contradiction - the job would print openly on the
    /// tray - so the send path refuses it. False means the app never asked for secure print.
    #[serde(default)]
    pub secure_print_requested: bool,
    /// PWG 5100.11 accounting: the account this job is booked to, sent as the
    /// name(127) operation attribute `job-account-id`. Empty = not sent.
    #[serde(default)]
    pub job_account_id: String,
    /// PWG 5100.11 accounting: the person this job is booked to, sent as the
    /// name(127) operation attribute `job-accounting-user-id`. Empty = not sent.
    #[serde(default)]
    pub job_accounting_user_id: String,
    /// Spec 34.20: the planner's key for the unit this job is. Empty = the caller is
    /// not tracking units. It is never sent on the wire (IPP has no idempotency
    /// attribute); the sender uses it to refuse a second attempt whose predecessor's
    /// outcome is unknown. See the idempotency guard below.
    #[serde(default)]
    pub idempotency_key: String,
    /// Spec 22.1 / 42: the user chose, for this printer, to let a document leave over plain
    /// `ipp://` because the printer cannot do TLS. Default false: a job carrying a document is
    /// refused on an unencrypted connection (loopback excepted, it never touches the network).
    /// Only the caller may set it, after the user was shown the document will be readable on
    /// the network. The job result records the choice in `transportEncrypted` / `transportNote`.
    #[serde(default)]
    pub allow_plaintext_document: bool,
    /// Spec 34.20/34.22: send even though the last attempt with this key ended with an
    /// unknown outcome. Only the caller may set this, and only after the user has been
    /// shown that the printer cannot suppress a duplicate.
    #[serde(default)]
    pub resend_uncertain: bool,
    /// Spec 6.19: pages per side the user asked for. `None` or 1 sends no `number-up` attribute at
    /// all, because one page per side is the printer's own default and saying it changes nothing.
    /// The caller sends only a value the printer advertised in number-up-supported.
    #[serde(default)]
    pub pages_per_sheet: Option<i32>,
    /// PWG 5100.1 page delivery: the order the printer should put the document's pages out in.
    /// "standard", "reverse-order" or "same-order-reverse"; empty = the app said nothing, and no
    /// `page-delivery` attribute is sent, so the printer's own default applies. A word this app
    /// cannot map is dropped and reported in `page_delivery_note`, never mapped to a guess.
    #[serde(default)]
    pub page_delivery: String,
    /// PWG 5100.1 `page-delivery-supported`: the keywords this printer advertised. A keyword that
    /// is not in this list is not sent - a job must not ask for a delivery order the printer never
    /// said it could do - and the omission is reported rather than dropped in silence. Empty means
    /// the printer advertised nothing, which is not the same as advertising every keyword.
    #[serde(default)]
    pub page_delivery_supported: Vec<String>,
}

impl std::fmt::Debug for IppJobOptions {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("IppJobOptions")
            .field("media", &self.media)
            .field("media_source", &self.media_source)
            .field("sides", &self.sides)
            .field("print_color_mode", &self.print_color_mode)
            .field("print_quality", &self.print_quality)
            .field("print_scaling", &self.print_scaling)
            .field("page_range", &self.page_range)
            .field("media_width_mm", &self.media_width_mm)
            .field("media_height_mm", &self.media_height_mm)
            .field("margin_top", &self.margin_top)
            .field("margin_bottom", &self.margin_bottom)
            .field("margin_left", &self.margin_left)
            .field("margin_right", &self.margin_right)
            .field("output_bin", &self.output_bin)
            .field("orientation", &self.orientation)
            .field("media_type", &self.media_type)
            .field("job_password", &if self.job_password.is_empty() { "" } else { "<redacted>" })
            .field("job_hold_until", &self.job_hold_until)
            .field("finishings", &self.finishings)
            .field("collate", &self.collate)
            .field("page_delivery", &self.page_delivery)
            .field("page_delivery_supported", &self.page_delivery_supported)
            .field("secure_print_requested", &self.secure_print_requested)
            // Accounting ids name a person and a billing account. Like the PIN, they never reach a log.
            .field("job_account_id", &if self.job_account_id.is_empty() { "" } else { "<redacted>" })
            .field(
                "job_accounting_user_id",
                &if self.job_accounting_user_id.is_empty() { "" } else { "<redacted>" },
            )
            .field("idempotency_key", &self.idempotency_key)
            .field("resend_uncertain", &self.resend_uncertain)
            .field("allow_plaintext_document", &self.allow_plaintext_document)
            .finish()
    }
}

/// The token for an IPP operation, taken from the endpoint scheme the result
/// already carries: ipps is the same protocol over TLS, with the same answer.
fn protocol_for_scheme(scheme: &str) -> &'static str {
    if scheme.trim().eq_ignore_ascii_case("https") {
        "ipps"
    } else {
        "ipp"
    }
}

// ---------------------------------------------------------------------------
// Spec 34.20: the sender consumes the planner's idempotency key.
//
// The planner mints a key per unit and nothing downstream used it, so a unit whose
// outcome is unknown could be sent again with nothing at the sending end to notice.
// No transport here can suppress a duplicate (see DuplicateSuppression above), so the
// only place the key can do work is here: a key whose last attempt against this
// endpoint ended "uncertain" is refused, because the job may already have printed.
// The refusal is not a new policy - `outcome: "uncertain"` already says callers must
// not auto-retry - it is that rule enforced where the bytes leave.
//
// The key is not carried on the wire: IPP has no idempotency attribute (RFC 8011 has
// job-name, and that is the hint 34.21 reports). What it buys is that the same unit
// cannot go to the same printer twice by accident, and that a resend to a different
// printer is not blocked, because that is a new job on a new device (spec 34.19).
// ---------------------------------------------------------------------------

/// How many unresolved keys are remembered. A key leaves the table as soon as an
/// attempt ends with a definitive outcome, so this only fills up when printers keep
/// leaving outcomes unknown.
const MAX_UNRESOLVED_PRINT_KEYS: usize = 256;

/// key -> (host, port, insertion sequence). The endpoint is stored because a resend
/// to a different printer is a different job, not a duplicate.
static UNRESOLVED_PRINT_KEYS: OnceLock<Mutex<HashMap<String, (String, u16, u64)>>> = OnceLock::new();

fn unresolved_print_keys() -> &'static Mutex<HashMap<String, (String, u16, u64)>> {
    UNRESOLVED_PRINT_KEYS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn lock_unresolved() -> std::sync::MutexGuard<'static, HashMap<String, (String, u16, u64)>> {
    unresolved_print_keys()
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// True when this key's last attempt against this endpoint ended with an outcome
/// nobody can vouch for.
fn unresolved_attempt(key: &str, host: &str, port: u16) -> bool {
    let map = lock_unresolved();
    match map.get(key) {
        Some((seen_host, seen_port, _)) => seen_host == host && *seen_port == port,
        None => false,
    }
}

fn remember_unresolved(key: &str, host: &str, port: u16) {
    let mut map = lock_unresolved();
    if map.len() >= MAX_UNRESOLVED_PRINT_KEYS && !map.contains_key(key) {
        // Drop the oldest entry rather than grow without bound. Losing a key can only
        // make the guard permissive again, never make it refuse something it should send.
        if let Some(oldest) = map
            .iter()
            .min_by_key(|(_, (_, _, sequence))| *sequence)
            .map(|(key, _)| key.clone())
        {
            map.remove(&oldest);
        }
    }
    let sequence = map.values().map(|(_, _, sequence)| *sequence).max().unwrap_or(0) + 1;
    map.insert(key.to_string(), (host.to_string(), port, sequence));
}

fn resolve_unresolved(key: &str, host: &str, port: u16) {
    let mut map = lock_unresolved();
    let matches = matches!(map.get(key), Some((seen_host, seen_port, _)) if seen_host == host && *seen_port == port);
    if matches {
        map.remove(key);
    }
}

/// Spec 34.20: may this Print-Job go out? An empty key means the caller is not
/// tracking units, and an explicit resend is the caller's decision (spec 34.22
/// records the user's answer); everything else is refused while the last attempt
/// against this endpoint is unresolved.
fn may_send_print_job(key: &str, host: &str, port: u16, resend_uncertain: bool) -> bool {
    if key.is_empty() || resend_uncertain {
        return true;
    }
    !unresolved_attempt(key, host, port)
}

#[cfg(test)]
fn unresolved_count() -> usize {
    lock_unresolved().len()
}

#[cfg(test)]
fn clear_unresolved() {
    lock_unresolved().clear();
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct IppAttributeEntry {
    pub group: String,
    pub name: String,
    pub value: String,
    pub value_tag: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct IppOperationResult {
    pub ok: bool,
    pub operation: String,
    pub trace_request_id: String,
    pub classification: String,
    pub reason: String,
    pub scheme: String,
    pub host: String,
    pub port: u16,
    pub path: String,
    pub endpoint_url: String,
    pub printer_uri: String,
    pub service_type: String,
    pub protocol_hint: String,
    pub http_status: i32,
    pub ipp_status_code: i32,
    pub ipp_status_text: String,
    pub request_id: i32,
    pub tcp_reachable: bool,
    pub http_post_count: i32,
    pub request_has_copies: bool,
    pub request_has_media_source: bool,
    pub request_has_sides: bool,
    pub request_has_print_color_mode: bool,
    pub request_has_print_quality: bool,
    pub request_has_print_scaling: bool,
    pub request_has_page_ranges: bool,
    pub request_has_orientation_requested: bool,
    pub request_has_media_type: bool,
    /// The four margins went out inside a media-col collection on this request.
    pub request_has_margins: bool,
    /// The output-bin attribute went out on this request.
    pub request_has_output_bin: bool,
    /// ipp-attribute-fidelity was sent true: the device must refuse a job it cannot honour
    /// rather than substitute an attribute and report success.
    pub request_attribute_fidelity: bool,
    /// Where the paper travelled when a margin was also sent, so a reader can see that the flat
    /// media keyword was replaced by media-size inside media-col rather than dropped.
    pub media_note: String,
    /// Diagnostics note when a caller-supplied orientation token was rejected and
    /// the `orientation-requested` attribute was omitted (empty = nothing rejected).
    pub orientation_requested_note: String,
    /// 6.27: true when the Print-Job request carried a `finishings` attribute. False means the
    /// job asked for no finishing, or asked in a word the engine could not map (see the note).
    #[serde(default)]
    pub request_has_finishings: bool,
    /// 6.27: true when the request carried `multiple-document-handling` for collation.
    #[serde(default)]
    pub request_has_multiple_document_handling: bool,
    /// 6.27: finishing names that were NOT sent, because this app has no RFC 8011 enum for them.
    /// Empty = everything asked for was carried. Nothing is ever substituted for a name here.
    #[serde(default)]
    pub finishings_note: String,
    /// 6.27: a collation word that was NOT sent, because it is neither "collated" nor
    /// "uncollated". Empty = the collation request was carried exactly as given.
    #[serde(default)]
    pub collate_note: String,
    /// 34.26.b: true when the request carried a PWG 5100.1 `page-delivery` attribute. False means
    /// the app asked for no delivery order, or asked for one the printer did not advertise (see
    /// `page_delivery_note`).
    #[serde(default)]
    pub request_has_page_delivery: bool,
    /// 34.26.b: a page delivery the printer did not advertise, or a word this app cannot map. Empty
    /// = the request was carried exactly as given. Nothing is ever substituted for a keyword here.
    #[serde(default)]
    pub page_delivery_note: String,
    /// PWG 5100.1 `page-delivery-supported`: the keywords the printer reported, in its own order.
    /// Empty = it reported none, which is why a delivery order the app asked for may be withheld.
    #[serde(default)]
    pub page_delivery_supported: Vec<String>,
    pub requested_copies: i32,
    pub copies_supported_reported: bool,
    pub copies_supported_values: String,
    pub attributes: Vec<IppAttributeEntry>,
    /// Spec 43 secure print: the PIN answer for this exact response, kept as three
    /// states so a caller reads one decision instead of parsing the rows again.
    /// Serialized as {"state":"upTo","limit":N}, {"state":"disabled"} or
    /// {"state":"notReported"}.
    #[serde(default)]
    pub job_password_support: JobPasswordSupport,
    /// PWG 5100.11 job-hold-until-supported: the keywords this device accepts for a
    /// deferred job, in the order it sent them. Empty = it reported none.
    #[serde(default)]
    pub job_hold_until_supported: Vec<String>,
    /// 43.2 / 43.5: accounting attributes the printer listed in the unsupported-attributes group,
    /// by name. Non-empty means the printer ignored them and the job was NOT accounted.
    /// Never carries the values.
    #[serde(default)]
    pub ignored_attributes: Vec<String>,
    pub job_id: i32,
    pub job_state: i32,
    /// "failed" = definitive failure. "uncertain" = the request body reached the
    /// wire but the outcome is unknown (response lost / undecodable) — callers
    /// MUST NOT auto-retry (duplicate-print risk).
    pub outcome: String,
    pub error: String,
    /// Spec 34.21: what this transport can actually do about a resent job, reported
    /// per protocol instead of assumed. A result that never reached a transport keeps
    /// the no-claim default, so silence cannot be read as protection.
    pub duplicate_suppression: DuplicateSuppression,
    /// Spec 34.20: the idempotency key this attempt was made under, echoed back so a
    /// caller can match a refusal to the unit it asked about. Empty when none was given.
    pub idempotency_key: String,
    /// Spec 31.3: the media the printer says is loaded right now (`media-ready`), in the order it
    /// sent them. Empty when it did not report the attribute: empty is "it did not say", never
    /// "nothing is loaded".
    #[serde(default)]
    pub media_ready: Vec<String>,
    /// One entry per `media-col-ready` collection (tray) the printer reported. Empty when none.
    /// JSON key `mediaColReady`, each entry {mediaSource, mediaWeightGsm?}; mediaWeightGsm absent = Unknown.
    pub media_col_ready: Vec<MediaColEntry>,
    /// Spec 22.1: true only when this exchange ran inside TLS. A plain `ipp://` exchange is
    /// false and says so, so a caller never has to infer protection from silence.
    pub transport_encrypted: bool,
    /// Human-readable statement of how the document travelled (empty for operations that carry
    /// no document). Recorded in the job when it left unencrypted by the user's choice.
    pub transport_note: String,
    /// Set when a reply held more entries than MAX_PARSED_ATTRIBUTE_ENTRIES and the stored
    /// attribute list was cut there: truncation is visible, never a silent drop.
    pub attributes_truncated: bool,
}

#[derive(Debug, Clone)]
struct NormalizedEndpoint {
    scheme: String,
    host: String,
    port: u16,
    path: String,
    endpoint_url: String,
    printer_uri: String,
    classification: String,
}

/// One loaded tray as the printer reports it in `media-col-ready`. The weight is omitted from the JSON
/// when the printer did not report `media-weight-metric` (grams per square metre): Unknown, never a guess.
#[derive(Debug, Clone, Default, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaColEntry {
    pub media_source: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub media_weight_gsm: Option<i32>,
}

#[derive(Debug)]
struct ParsedIppResponse {
    media_col_ready: Vec<MediaColEntry>,
    media_ready: Vec<String>,
    status_code: u16,
    request_id: u32,
    attributes: Vec<IppAttributeEntry>,
    attributes_truncated: bool,
    job_id: i32,
    job_state: i32,
}

#[derive(Debug)]
struct HttpIppResponse {
    status_code: i32,
    body: Vec<u8>,
    tcp_reachable: bool,
}

/// Which phase of the HTTP/IPP exchange failed. WriteBody/ReadResponse failures mean
/// the request body already reached the wire — the printer may have processed the job,
/// so the caller must treat the outcome as UNKNOWN and never auto-retry.
#[derive(Debug, Clone, Copy, PartialEq)]
enum HttpSendStage {
    Connect,
    /// 42.1: the TCP connection was made and the certificate was refused or not yet trusted. Its own
    /// stage, because "the printer is unreachable" and "the printer's certificate is not trusted" are
    /// different sentences with different next steps, and a caller reading the stage must tell them apart.
    TlsCertificate,
    WriteHeader,
    WriteBody,
    ReadResponse,
}

#[derive(Debug, Clone)]
struct HttpSendError {
    stage: HttpSendStage,
    message: String,
}

#[derive(Debug, Clone, Default)]
struct IppRequestDiagnostics {
    has_copies: bool,
    has_media_source: bool,
    has_sides: bool,
    has_print_color_mode: bool,
    has_print_quality: bool,
    has_print_scaling: bool,
    has_page_ranges: bool,
    has_orientation_requested: bool,
    has_media_type: bool,
    has_margins: bool,
    has_output_bin: bool,
    attribute_fidelity: bool,
    media_note: String,
    has_job_password: bool,
    has_job_hold_until: bool,
    has_finishings: bool,
    has_multiple_document_handling: bool,
    has_page_delivery: bool,
    orientation_note: String,
    finishings_note: String,
    collate_note: String,
    page_delivery_note: String,
    requested_copies: i32,
}

fn rust_trace(trace_id: &str, message: &str) {
    eprintln!("[TolbaPrintRust][{}] {}", trace_id, message);
}

pub fn get_printer_attributes(
    input: IppEndpointInput,
    trace_request_id: &str,
) -> IppOperationResult {
    let operation = "Get-Printer-Attributes";
    let first = execute_ipp_operation(
        input.clone(),
        operation,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        trace_request_id,
    );
    // RFC 8011 says a printer ignores requested-attributes names it does not know, but some
    // firmware answers client-error-attributes-or-values-not-supported (0x040B) for them. The
    // request is read-only, so ask once more with no requested-attributes (the printer then
    // returns everything it has) instead of reporting a working printer as unsupported.
    if !first.ok && first.ipp_status_code == IPP_STATUS_ATTRIBUTES_NOT_SUPPORTED {
        UNFILTERED_PRINTER_ATTRIBUTES.with(|flag| flag.set(true));
        let mut second = execute_ipp_operation(
            input,
            operation,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            trace_request_id,
        );
        UNFILTERED_PRINTER_ATTRIBUTES.with(|flag| flag.set(false));
        if second.ok && second.attributes.iter().any(|a| a.group == "printer-attributes") {
            second.reason = format!(
                "{} (the printer refused the requested-attributes list with 0x040B, so the full attribute set was asked for instead)",
                second.reason
            );
            return second;
        }
        // The retry is only a success when it actually brought attributes back. An empty
        // answer is a printer that refused the filtered request and gave nothing unfiltered:
        // that stays a failure (an empty success would read as a printer with no capabilities).
        let both_refused = second.ipp_status_code == IPP_STATUS_ATTRIBUTES_NOT_SUPPORTED;
        let mut failed = first;
        failed.reason = if both_refused {
            format!(
                "{} Both attempts were refused with 0x040B: the printer refused the filtered attribute request and the unfiltered one.",
                failed.reason
            )
        } else {
            format!(
                "{} The printer refused the filtered attribute request and returned no attributes when asked unfiltered.",
                failed.reason
            )
        };
        failed.error = failed.reason.clone();
        return failed;
    }
    first
}

/// client-error-attributes-or-values-not-supported.
const IPP_STATUS_ATTRIBUTES_NOT_SUPPORTED: i32 = 0x040B;

thread_local! {
    /// Set only by `get_printer_attributes` for its one retry: build the request with no
    /// requested-attributes group.
    static UNFILTERED_PRINTER_ATTRIBUTES: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

pub fn get_job_attributes(
    input: IppEndpointInput,
    target_job_id: i32,
    trace_request_id: &str,
) -> IppOperationResult {
    let operation = "Get-Job-Attributes";
    execute_ipp_operation(
        input,
        operation,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        Some(target_job_id),
        trace_request_id,
    )
}

pub fn cancel_job(
    input: IppEndpointInput,
    target_job_id: i32,
    message: &str,
    trace_request_id: &str,
) -> IppOperationResult {
    let operation = "Cancel-Job";
    execute_ipp_operation(
        input,
        operation,
        None,
        None,
        None,
        None,
        None,
        Some(message),
        None,
        Some(target_job_id),
        trace_request_id,
    )
}

/// Spec 43.3: release one held job with its PIN. The PIN only travels where the connection is
/// encrypted and the certificate is trusted. Two gates, both in execute_ipp_operation: a non-empty
/// release password sets the same document-trust flag a Print-Job sets, so a self-signed
/// certificate with no stored pin refuses before the request is written; and the plaintext policy
/// runs for a release with a PIN exactly as it runs for a document, so plain ipp:// is refused with
/// PLAINTEXT_DOCUMENT_BLOCKED and there is no per-printer opt-in for a PIN. Either way the refusal
/// comes back as a reason rather than the PIN going out in the clear.
pub fn release_job(
    input: IppEndpointInput,
    job_id: i32,
    job_password: &str,
    trace_request_id: &str,
) -> IppOperationResult {
    let operation = "Release-Job";
    execute_ipp_operation(
        input,
        operation,
        None,
        None,
        None,
        None,
        None,
        None,
        Some(job_password),
        Some(job_id),
        trace_request_id,
    )
}

/// Spec 43.3: the jobs this printer is holding, from its own Get-Jobs answer. The JSON is the shape
/// the Kotlin side reads: one entry per job group, and `ok` false with a reason when the question
/// itself failed, so an empty list is never used to mean "could not ask".
pub fn get_held_jobs(input: IppEndpointInput, trace_request_id: &str) -> serde_json::Value {
    let result = execute_ipp_operation(
        input,
        "Get-Jobs",
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        trace_request_id,
    );
    let jobs = parse_held_jobs(&result.attributes);
    serde_json::json!({
        "ok": result.ok,
        "operation": "Get-Jobs",
        "classification": result.classification,
        "reason": result.reason,
        "error": result.error,
        "endpointUrl": result.endpoint_url,
        "printerUri": result.printer_uri,
        "ippStatusCode": result.ipp_status_code,
        "ippStatusText": result.ipp_status_text,
        "outcome": result.outcome,
        "jobs": jobs,
    })
}

/// One entry per job group in a Get-Jobs reply. Each group starts at its `job-id`, which is how the
/// groups are told apart after parsing: the reply repeats the group tag for every job, so the id is
/// the boundary. A field the printer did not send keeps its "not reported" value (-1 or empty),
/// never a guess.
fn parse_held_jobs(attributes: &[IppAttributeEntry]) -> Vec<serde_json::Value> {
    let mut jobs: Vec<serde_json::Value> = Vec::new();
    let mut current: Option<serde_json::Map<String, serde_json::Value>> = None;
    let mut reasons: Vec<String> = Vec::new();

    fn finish(
        job: Option<serde_json::Map<String, serde_json::Value>>,
        reasons: &mut Vec<String>,
        jobs: &mut Vec<serde_json::Value>,
    ) {
        if let Some(mut done) = job {
            done.insert(
                "jobStateReasons".to_string(),
                serde_json::json!(std::mem::take(reasons)),
            );
            jobs.push(serde_json::Value::Object(done));
        }
    }

    for attribute in attributes {
        if attribute.group != "job-attributes" {
            continue;
        }
        if attribute.name == "job-id" {
            finish(current.take(), &mut reasons, &mut jobs);
            let mut fresh = serde_json::Map::new();
            fresh.insert(
                "jobId".to_string(),
                serde_json::json!(attribute.value.parse::<i32>().unwrap_or(-1)),
            );
            fresh.insert("jobName".to_string(), serde_json::json!(""));
            fresh.insert("jobState".to_string(), serde_json::json!(""));
            fresh.insert("jobHoldUntil".to_string(), serde_json::json!(""));
            fresh.insert("user".to_string(), serde_json::json!(""));
            fresh.insert("sizeKOctets".to_string(), serde_json::json!(-1));
            current = Some(fresh);
            continue;
        }
        if let Some(job) = current.as_mut() {
            match attribute.name.as_str() {
                "job-name" => {
                    job.insert("jobName".to_string(), serde_json::json!(attribute.value));
                }
                "job-state" => {
                    let state = attribute.value.parse::<i32>().unwrap_or(-1);
                    job.insert(
                        "jobState".to_string(),
                        serde_json::json!(job_state_name(state)),
                    );
                }
                "job-state-reasons" => {
                    for part in attribute.value.split(',') {
                        let trimmed = part.trim();
                        if !trimmed.is_empty() {
                            reasons.push(trimmed.to_string());
                        }
                    }
                }
                "job-hold-until" => {
                    job.insert(
                        "jobHoldUntil".to_string(),
                        serde_json::json!(attribute.value),
                    );
                }
                "job-originating-user-name" => {
                    job.insert("user".to_string(), serde_json::json!(attribute.value));
                }
                "job-k-octets" => {
                    job.insert(
                        "sizeKOctets".to_string(),
                        serde_json::json!(attribute.value.parse::<i32>().unwrap_or(-1)),
                    );
                }
                _ => {}
            }
        }
    }
    finish(current.take(), &mut reasons, &mut jobs);
    jobs
}

/// Spec 43.3: does this printer announce held release and PIN release, read from the attributes array
/// of a Get-Printer-Attributes answer. Absent attributes are false, never assumed; "no-hold-never"
/// means the printer prints immediately, so it is not a holding value.
pub fn pull_print_support(attributes_json: &str) -> String {
    let parsed: serde_json::Value =
        serde_json::from_str(attributes_json).unwrap_or(serde_json::Value::Null);
    let entries = parsed.as_array().cloned().unwrap_or_default();
    let mut hold_values: Vec<String> = Vec::new();
    let mut password_supported = false;
    for entry in entries {
        let name = entry
            .get("name")
            .and_then(|value| value.as_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let value = entry
            .get("value")
            .and_then(|value| value.as_str())
            .unwrap_or("")
            .to_string();
        match name.as_str() {
            "job-hold-until-supported" => hold_values.extend(
                value
                    .split(|c: char| c == ',' || c == ';' || c == '\n')
                    .map(|part| part.trim().to_ascii_lowercase())
                    .filter(|part| !part.is_empty()),
            ),
            "job-password-supported" => {
                password_supported |= value.eq_ignore_ascii_case("true")
                    || value.parse::<i32>().unwrap_or(0) > 0;
            }
            "job-password-length-supported" => {
                password_supported |= value
                    .split(|c: char| !c.is_ascii_digit())
                    .any(|digits| digits.parse::<i32>().unwrap_or(0) > 0);
            }
            _ => {}
        }
    }
    let holds = hold_values.iter().any(|value| is_holding_keyword(value));
    serde_json::json!({
        "pullPrintSupported": holds,
        "pinReleaseSupported": password_supported,
    })
    .to_string()
}

/// Spec: one rule for a job option set the engine cannot read. A malformed set is refused before
/// anything is sent. The default set is not a harmless fallback here: it drops the media, sides,
/// colour, scaling and page range the user chose and clears the secure-print PIN, so a job the
/// user asked to hold with a password would print openly on the first sheet through the tray.
///
/// An empty or blank string is not malformed: it is "no options", which is the default set, and
/// that is what the caller sends when the user changed nothing.
pub fn parse_job_options(json: &str) -> Result<IppJobOptions, String> {
    if json.trim().is_empty() {
        return Ok(IppJobOptions::default());
    }
    serde_json::from_str::<IppJobOptions>(json)
        .map_err(|error| format!("The job options could not be read, so nothing was sent: {error}"))
}

/// The result for a job refused because its options could not be read: ok=false, outcome failed,
/// nothing written to the printer. Same shape as every other pre-send refusal, with its own
/// reason so the caller can tell "we refused this" from "the printer refused it".
pub fn job_options_refusal(
    operation: &str,
    input: IppEndpointInput,
    trace_request_id: &str,
    error: &str,
) -> IppOperationResult {
    let mut result = base_result(operation, &input, trace_request_id);
    result.reason = "INVALID_JOB_OPTIONS".to_string();
    result.error = error.to_string();
    result
}

/// The result for a Print-Job refused because there is no document: ok=false, outcome failed,
/// nothing built and nothing sent. Its own reason so a caller can tell "we refused this" from "the
/// printer refused it".
///
/// A Print-Job with zero document bytes is well-formed and the printer accepts it, so the failure
/// is invisible on the wire: the job prints nothing or a blank sheet, spends the user's paper, and
/// reads as success. That is why this is a gate before the request is built rather than a check on
/// the answer.
pub fn no_document_refusal(
    operation: &str,
    input: IppEndpointInput,
    trace_request_id: &str,
) -> IppOperationResult {
    let mut result = base_result(operation, &input, trace_request_id);
    result.reason = "NO_DOCUMENT".to_string();
    result.error = "There is nothing to print: the job has no document bytes, so nothing was sent."
        .to_string();
    result
}

pub fn print_job(
    input: IppEndpointInput,
    document_name: &str,
    mime_type: &str,
    document: &[u8],
    copies: i32,
    job_options: IppJobOptions,
    trace_request_id: &str,
) -> IppOperationResult {
    let operation = "Print-Job";
    if document.is_empty() {
        return no_document_refusal(operation, input, trace_request_id);
    }
    // Spec 34.20: read the key before the options move into the operation.
    let key = job_options.idempotency_key.trim().to_string();
    let resend_uncertain = job_options.resend_uncertain;
    let endpoint = normalize_endpoint(&input).ok().map(|e| (e.host, e.port));
    if let Some((host, port)) = endpoint.as_ref() {
        if !may_send_print_job(&key, host, *port, resend_uncertain) {
            let mut refused = base_result(operation, &input, trace_request_id);
            refused.idempotency_key = key;
            refused.classification = "PossiblyAlreadyPrinted".to_string();
            refused.reason = format!(
                "Refusing to send this job to {host}:{port} again: the previous attempt with this idempotency key ended with an unknown outcome, so it may already have printed. Nothing was sent."
            );
            refused.error = refused.reason.clone();
            refused.outcome = "failed".to_string();
            rust_trace(
                &refused.trace_request_id,
                &format!("idempotencyKey blocked a resend to {host}:{port}; nothing was sent"),
            );
            return refused;
        }
    }
    let mut result = execute_ipp_operation(
        input,
        operation,
        Some(document_name),
        Some(mime_type),
        Some(document),
        Some(copies),
        Some(job_options),
        None,
        None,
        None,
        trace_request_id,
    );
    result.idempotency_key = key.clone();
    if let (Some((host, port)), false) = (endpoint.as_ref(), key.is_empty()) {
        if result.outcome == "uncertain" {
            remember_unresolved(&key, host, *port);
        } else {
            resolve_unresolved(&key, host, *port);
        }
    }
    result
}

fn execute_ipp_operation(
    input: IppEndpointInput,
    operation: &str,
    document_name: Option<&str>,
    mime_type: Option<&str>,
    document: Option<&[u8]>,
    copies: Option<i32>,
    job_options: Option<IppJobOptions>,
    cancel_message: Option<&str>,
    release_password: Option<&str>,
    target_job_id: Option<i32>,
    trace_request_id: &str,
) -> IppOperationResult {
    let mut result = base_result(operation, &input, trace_request_id);
    let normalized = match normalize_endpoint(&input) {
        Ok(endpoint) => endpoint,
        Err(reason) => {
            result.classification = "Unsupported".to_string();
            result.reason = reason.clone();
            result.error = reason;
            return result;
        }
    };
    apply_endpoint_to_result(&mut result, &normalized);
    if operation == "Print-Job" {
        if let Some(options) = job_options.as_ref() {
            let pin_present = lookup_tls_pin(&normalized.host, normalized.port as i32).is_some();
            if let Err((code, message)) = validate_secure_print_options(
                options,
                &normalized.scheme,
                input.allow_self_signed_tls,
                pin_present,
            )
            .and_then(|_| validate_accounting_options(options))
            .and_then(|_| validate_job_setting_options(options))
            {
                // Nothing was sent: refuse instead of printing the job openly.
                result.classification = "Unsupported".to_string();
                result.reason = message;
                result.error = code.to_string();
                result.outcome = "failed".to_string();
                return result;
            }
        }
    }
    if operation == "Print-Job" {
        let allow = job_options.as_ref().map(|o| o.allow_plaintext_document).unwrap_or(false);
        let carries = document.map(|d| !d.is_empty()).unwrap_or(false);
        match plaintext_document_policy(&normalized.scheme, &normalized.host, carries, allow) {
            Ok(note) => result.transport_note = note,
            Err((code, message)) => {
                // Nothing was sent: the document stays on the device.
                result.classification = "Unsupported".to_string();
                result.reason = message;
                result.error = code.to_string();
                result.outcome = "failed".to_string();
                return result;
            }
        }
    }
    // Spec 43.3: a release PIN is a secret on the wire, so it gets the same plaintext policy a
    // document gets. There is no per-printer opt-in for it: a held job is released over TLS or not
    // at all, because a PIN read off the network releases the job for whoever read it.
    if operation == "Release-Job" && release_password.map(|pin| !pin.is_empty()).unwrap_or(false) {
        match plaintext_document_policy(&normalized.scheme, &normalized.host, true, false) {
            Ok(note) => result.transport_note = note,
            Err((code, message)) => {
                // Nothing was sent: the PIN stays on the device.
                result.classification = "Unsupported".to_string();
                result.reason = message;
                result.error = code.to_string();
                result.outcome = "failed".to_string();
                return result;
            }
        }
    }
    rust_trace(
        &result.trace_request_id,
        &format!(
            "operation={} start endpoint={} printerUri={}",
            operation, normalized.endpoint_url, normalized.printer_uri
        ),
    );

    let request_id = next_request_id();
    let (request_body, request_diag) = if operation == "Get-Printer-Attributes" {
        (
            build_get_printer_attributes_request_with(
                &normalized.printer_uri,
                request_id,
                !UNFILTERED_PRINTER_ATTRIBUTES.with(|flag| flag.get()),
            ),
            IppRequestDiagnostics::default(),
        )
    } else if operation == "Get-Job-Attributes" {
        let job_id = target_job_id.unwrap_or(-1);
        if job_id <= 0 {
            result.classification = "Unsupported".to_string();
            result.reason = "Get-Job-Attributes requires a positive job-id.".to_string();
            result.error = result.reason.clone();
            return result;
        }
        (
            build_get_job_attributes_request(&normalized.printer_uri, job_id, request_id),
            IppRequestDiagnostics::default(),
        )
    } else if operation == "Cancel-Job" {
        let job_id = target_job_id.unwrap_or(-1);
        if job_id <= 0 {
            result.classification = "Unsupported".to_string();
            result.reason = "Cancel-Job requires a positive job-id.".to_string();
            result.error = result.reason.clone();
            return result;
        }
        (
            build_cancel_job_request(
                &normalized.printer_uri,
                job_id,
                cancel_message.unwrap_or(""),
                request_id,
            ),
            IppRequestDiagnostics::default(),
        )
    } else if operation == "Get-Jobs" {
        (
            build_get_jobs_request(&normalized.printer_uri, request_id),
            IppRequestDiagnostics::default(),
        )
    } else if operation == "Release-Job" {
        let job_id = target_job_id.unwrap_or(-1);
        if job_id <= 0 {
            result.classification = "Unsupported".to_string();
            result.reason = "Release-Job requires a positive job-id.".to_string();
            result.error = result.reason.clone();
            return result;
        }
        (
            build_release_job_request(
                &normalized.printer_uri,
                job_id,
                release_password.unwrap_or(""),
                request_id,
            ),
            IppRequestDiagnostics::default(),
        )
    } else {
        let default_options = IppJobOptions::default();
        let options_ref = job_options.as_ref().unwrap_or(&default_options);
        build_print_job_request(
            &normalized.printer_uri,
            request_id,
            document_name.unwrap_or("TolbaPrint Job"),
            mime_type.unwrap_or("application/octet-stream"),
            document.unwrap_or(&[]),
            copies.unwrap_or(1),
            options_ref,
        )
    };
    result.request_has_copies = request_diag.has_copies;
    result.request_has_media_source = request_diag.has_media_source;
    result.request_has_sides = request_diag.has_sides;
    result.request_has_print_color_mode = request_diag.has_print_color_mode;
    result.request_has_print_quality = request_diag.has_print_quality;
    result.request_has_print_scaling = request_diag.has_print_scaling;
    result.request_has_page_ranges = request_diag.has_page_ranges;
    result.request_has_orientation_requested = request_diag.has_orientation_requested;
    result.request_has_media_type = request_diag.has_media_type;
    result.request_has_margins = request_diag.has_margins;
    result.request_has_output_bin = request_diag.has_output_bin;
    result.request_attribute_fidelity = request_diag.attribute_fidelity;
    result.media_note = request_diag.media_note.clone();
    result.orientation_requested_note = request_diag.orientation_note.clone();
    result.request_has_finishings = request_diag.has_finishings;
    result.request_has_multiple_document_handling = request_diag.has_multiple_document_handling;
    result.request_has_page_delivery = request_diag.has_page_delivery;
    result.finishings_note = request_diag.finishings_note.clone();
    result.collate_note = request_diag.collate_note.clone();
    result.page_delivery_note = request_diag.page_delivery_note.clone();
    result.requested_copies = request_diag.requested_copies;
    result.http_post_count = 1;
    if !request_diag.orientation_note.is_empty() {
        rust_trace(&result.trace_request_id, &request_diag.orientation_note);
    }
    rust_trace(
        &result.trace_request_id,
        &format!(
            "operation={} request attributes copies={} mediaSource={} sides={} colorMode={} quality={} scaling={} pageRanges={} orientationRequested={} mediaType={} margins={} finishings={} outputBin={} requestedCopies={}",
            operation,
            result.request_has_copies,
            result.request_has_media_source,
            result.request_has_sides,
            result.request_has_print_color_mode,
            result.request_has_print_quality,
            result.request_has_print_scaling,
            result.request_has_page_ranges,
            result.request_has_orientation_requested,
            result.request_has_media_type,
            result.request_has_margins,
            result.request_has_finishings,
            result.request_has_output_bin,
            result.requested_copies
        ),
    );

    let http = match send_http_ipp(
        &normalized,
        &request_body,
        input.timeout_ms,
        input.allow_self_signed_tls,
        // Only a job carries the document. Everything else here is a probe, a status read or a
        // cancel, and those must keep working on an untrusted certificate or the app could never
        // learn the fingerprint it is asking the user to trust.
        operation == "Print-Job"
            || (operation == "Release-Job"
                && release_password.map(|pin| !pin.is_empty()).unwrap_or(false)),
        trace_request_id,
    ) {
        Ok(http) => http,
        Err(error) => {
            result.classification = "Limited".to_string();
            result.reason = format!("Failed to reach endpoint: {}", error.message);
            result.error = result.reason.clone();
            result.outcome = send_outcome_for(error.stage).to_string();
            return result;
        }
    };

    result.tcp_reachable = http.tcp_reachable;
    result.http_status = http.status_code;

    if http.status_code == 401 || http.status_code == 403 {
        let had_credentials = lookup_ipp_credentials(&normalized.host, normalized.port as i32).is_some();
        // Two different reasons to withhold, and two different things the user has to do about it, so
        // they are told apart here instead of sharing one sentence about certificates.
        let withheld_cleartext = had_credentials && normalized.scheme != "https";
        let withheld_unpinned = had_credentials
            && normalized.scheme == "https"
            && !credentials_may_be_sent(
                &normalized.scheme,
                input.allow_self_signed_tls,
                &normalized.host,
                normalized.port as i32,
            );
        result.classification = "ReachableButUnconfirmed".to_string();
        result.reason = if withheld_cleartext {
            format!(
                "Printer requires a username and password (HTTP {}). The saved credentials were not sent because this connection is not encrypted: anything sent over it can be read on the way. Connect to this printer over IPPS before saving credentials for it.",
                http.status_code
            )
        } else if withheld_unpinned {
            format!(
                "Printer requires a username and password (HTTP {}). The saved credentials were not sent because this printer's certificate is not trusted yet. Trust the certificate first.",
                http.status_code
            )
        } else if had_credentials {
            format!(
                "Printer rejected the saved credentials (HTTP {}). Check the username and password.",
                http.status_code
            )
        } else {
            format!(
                "Printer requires a username and password (HTTP {}). Save credentials for this printer.",
                http.status_code
            )
        };
        result.error = result.reason.clone();
        result.outcome = "failed".to_string();
        return result;
    }

    if http.status_code < 200 || http.status_code > 299 {
        result.classification = "ReachableButUnconfirmed".to_string();
        result.reason = format!("Endpoint responded with HTTP status {}.", http.status_code);
        result.error = result.reason.clone();
        result.outcome = "failed".to_string();
        return result;
    }

    let parsed = match parse_ipp_response(&http.body) {
        Ok(parsed) => parsed,
        Err(error) => {
            result.classification = "ReachableButUnconfirmed".to_string();
            result.reason = format!("Endpoint responded, but IPP decode failed: {error}");
            result.error = result.reason.clone();
            // A 2xx arrived but the IPP body is undecodable: the printer may have
            // accepted the job, so the outcome is genuinely unknown.
            result.outcome = "uncertain".to_string();
            return result;
        }
    };

    if operation == "Get-Printer-Attributes" {
        // The answer to this request is where a printer says which IPP versions it speaks, and every
        // later request to this printer carries the result. The probe itself always goes out at 1.1.
        adopt_ipp_version(&normalized.printer_uri, &parsed.attributes);
    }
    apply_parsed_response(&mut result, &parsed);
    let copies_supported_values = extract_attribute_values(&result.attributes, "copies-supported");
    result.copies_supported_reported = !copies_supported_values.is_empty();
    result.copies_supported_values = copies_supported_values.join(",");
    rust_trace(
        &result.trace_request_id,
        &format!(
            "operation={} response httpStatus={} ippStatusCode={} ippStatusText={} copiesSupportedReported={} copiesSupportedValues={}",
            operation,
            result.http_status,
            result.ipp_status_code,
            result.ipp_status_text,
            result.copies_supported_reported,
            result.copies_supported_values
        ),
    );

    if is_ipp_success(parsed.status_code) {
        result.ok = true;
        // The printer accepted the operation, so the outcome is success and has to say so. Until
        // this line the field kept the constructor's "failed", which meant an accepted Print-Job
        // returned ok=true with outcome="failed": the engine's own contract said a job the printer
        // took had failed, PullPrintBridgeTest asserted "success" from a stub the engine could never
        // produce, and every reader of the result JSON - a diagnostic dump, a lane proof, a screen
        // added later - was told the wrong thing about a job that printed.
        result.outcome = "success".to_string();
        if operation == "Print-Job" && parsed.job_id > 0 {
            result.reason = format!(
                "Print-Job accepted (IPP status {} - {}), job-id={}.",
                parsed.status_code, result.ipp_status_text, parsed.job_id
            );
        } else if operation == "Get-Job-Attributes" {
            result.reason = format!(
                "Get-Job-Attributes succeeded (IPP status {} - {}), job-state={}.",
                parsed.status_code,
                result.ipp_status_text,
                job_state_name(parsed.job_state)
            );
        } else if operation == "Cancel-Job" {
            result.reason = format!(
                "Cancel-Job accepted (IPP status {} - {}), job-id={}.",
                parsed.status_code, result.ipp_status_text, target_job_id.unwrap_or(-1)
            );
        } else {
            result.reason = format!(
                "{operation} succeeded (IPP status {} - {}).",
                parsed.status_code, result.ipp_status_text
            );
        }
    } else {
        result.ok = false;
        result.classification = "Limited".to_string();
        // Named in the branch rather than inherited from the constructor: the printer answered and
        // refused, which is a definitive failure, not an unknown one.
        result.outcome = "failed".to_string();
        result.reason = format!(
            "{operation} failed with IPP status {} ({}).",
            parsed.status_code, result.ipp_status_text
        );
        result.error = result.reason.clone();
    }

    result
}

/// Copies a decoded response onto the result. Kept as one function so what the result
/// reports and what the response said cannot drift apart.
fn apply_parsed_response(result: &mut IppOperationResult, parsed: &ParsedIppResponse) {
    result.media_col_ready = parsed.media_col_ready.clone();
    result.media_ready = parsed.media_ready.clone();
    result.request_id = parsed.request_id as i32;
    result.ipp_status_code = parsed.status_code as i32;
    result.ipp_status_text = ipp_status_text(parsed.status_code).to_string();
    result.attributes = parsed.attributes.clone();
    result.attributes_truncated = parsed.attributes_truncated;
    result.job_id = parsed.job_id;
    result.job_state = parsed.job_state;
    // The same two reads the capability extractor uses, so the submit-time caller and
    // the stored snapshot cannot answer the secure-print clause differently.
    let reported = ReportedAttributes::from_entries(&result.attributes);
    result.job_password_support = job_password_support(&reported);
    result.job_hold_until_supported = job_hold_until_supported(&reported);
    // 34.26.b: the capability travels with the reply so the app can decide, before the next job,
    // whether a delivery order it wants is one this printer said it can do.
    result.page_delivery_supported = extract_attribute_values(&result.attributes, "page-delivery-supported")
        .into_iter()
        .map(|value| value.to_string())
        .collect();
    result.ignored_attributes = ignored_accounting_attributes(&result.attributes);
}

/// The accounting attributes a printer put in its unsupported-attributes group. Names only: the
/// echoed value is the account, so it is not copied anywhere.
fn ignored_accounting_attributes(attributes: &[IppAttributeEntry]) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for entry in attributes {
        if entry.group != "unsupported-attributes" {
            continue;
        }
        for name in ["job-account-id", "job-accounting-user-id"] {
            if entry.name.eq_ignore_ascii_case(name) && !out.iter().any(|n| n == name) {
                out.push(name.to_string());
            }
        }
    }
    out
}

fn base_result(
    operation: &str,
    input: &IppEndpointInput,
    trace_request_id: &str,
) -> IppOperationResult {
    IppOperationResult {
        ok: false,
        operation: operation.to_string(),
        trace_request_id: trace_request_id.to_string(),
        classification: "Unsupported".to_string(),
        reason: String::new(),
        scheme: String::new(),
        host: input.host.trim().trim_end_matches('.').to_string(),
        port: if input.port > 0 { input.port as u16 } else { 0 },
        path: normalize_path(&input.path),
        endpoint_url: String::new(),
        printer_uri: String::new(),
        service_type: input.service_type.clone(),
        protocol_hint: input.protocol_hint.clone(),
        http_status: 0,
        ipp_status_code: -1,
        ipp_status_text: String::new(),
        request_id: 0,
        tcp_reachable: false,
        http_post_count: 0,
        request_has_copies: false,
        request_has_media_source: false,
        request_has_sides: false,
        request_has_print_color_mode: false,
        request_has_print_quality: false,
        request_has_print_scaling: false,
        request_has_page_ranges: false,
        request_has_orientation_requested: false,
        request_has_finishings: false,
        request_has_multiple_document_handling: false,
        finishings_note: String::new(),
        collate_note: String::new(),
        request_has_page_delivery: false,
        page_delivery_note: String::new(),
        page_delivery_supported: Vec::new(),
        request_has_media_type: false,
        request_has_margins: false,
        request_has_output_bin: false,
        request_attribute_fidelity: false,
        media_note: String::new(),
        orientation_requested_note: String::new(),
        requested_copies: 0,
        copies_supported_reported: false,
        copies_supported_values: String::new(),
        attributes: Vec::new(),
        job_password_support: JobPasswordSupport::NotReported,
        job_hold_until_supported: Vec::new(),
        ignored_attributes: Vec::new(),
        job_id: -1,
        job_state: -1,
        outcome: "failed".to_string(),
        error: String::new(),
        duplicate_suppression: DuplicateSuppression::default(),
        idempotency_key: String::new(),
        media_col_ready: Vec::new(),
        media_ready: Vec::new(),
        transport_encrypted: false,
        transport_note: String::new(),
        attributes_truncated: false,
    }
}

fn apply_endpoint_to_result(result: &mut IppOperationResult, endpoint: &NormalizedEndpoint) {
    result.scheme = endpoint.scheme.clone();
    result.duplicate_suppression = duplicate_suppression_for(protocol_for_scheme(&endpoint.scheme));
    result.host = endpoint.host.clone();
    result.port = endpoint.port;
    result.path = endpoint.path.clone();
    result.endpoint_url = endpoint.endpoint_url.clone();
    result.printer_uri = endpoint.printer_uri.clone();
    result.classification = endpoint.classification.clone();
    result.transport_encrypted = endpoint.scheme == "https";
}

/// Loopback never leaves the device, so a document sent there is not on any network. Real
/// printers are never loopback; the exemption exists so local test printers keep working.
fn is_loopback_host(host: &str) -> bool {
    let h = host.trim().trim_matches(|c| c == '[' || c == ']').trim_end_matches('.').to_ascii_lowercase();
    if h == "localhost" {
        return true;
    }
    // Parsed, never prefix-matched: "127.evil.example" is a name that resolves anywhere.
    h.parse::<std::net::IpAddr>().map(|ip| ip.is_loopback()).unwrap_or(false)
}

/// Spec 22.1: a job that carries a document does not leave unencrypted by default. Returns the
/// note to record on the job when the document may go (empty when it is encrypted or is no
/// document), or (error code, reason) when it must not be sent.
fn plaintext_document_policy(
    scheme: &str,
    host: &str,
    carries_document: bool,
    allow_plaintext_document: bool,
) -> Result<String, (&'static str, String)> {
    if !carries_document || scheme == "https" || is_loopback_host(host) {
        return Ok(String::new());
    }
    if allow_plaintext_document {
        return Ok(format!(
            "Sent unencrypted: {host} does not offer a TLS connection here, and the user allowed plain ipp:// for this printer. The document was readable on the network."
        ));
    }
    Err((
        "PLAINTEXT_DOCUMENT_BLOCKED",
        format!(
            "This printer is reached over plain ipp://, so the document would travel unencrypted and the job was not sent. Use the printer's IPPS (TLS) address, or allow unencrypted printing for this printer."
        ),
    ))
}

fn normalize_endpoint(input: &IppEndpointInput) -> Result<NormalizedEndpoint, String> {
    let host = input.host.trim().trim_end_matches('.').to_string();
    if host.is_empty() {
        return Err("Missing endpoint host.".to_string());
    }

    let mut path = normalize_path(&input.path);
    if path.is_empty() {
        path = "/".to_string();
    }

    let hint = format!("{} {}", input.protocol_hint, input.service_type).to_lowercase();
    let scheme = if hint.contains("ipps") || hint.contains("https") {
        "https".to_string()
    } else {
        "http".to_string()
    };

    let port = if input.port > 0 {
        input.port as u16
    } else if scheme == "https" {
        443
    } else {
        631
    };

    let endpoint_url = if (scheme == "http" && port == 80) || (scheme == "https" && port == 443) {
        format!("{scheme}://{host}{path}")
    } else {
        format!("{scheme}://{host}:{port}{path}")
    };
    let printer_uri_scheme = if scheme == "https" { "ipps" } else { "ipp" };
    let printer_uri = format!("{printer_uri_scheme}://{host}:{port}{path}");

    let is_standard = scheme == "http" && port == 631 && is_standard_ipp_path(&path);
    let classification = if is_standard {
        "StandardIPP".to_string()
    } else if scheme == "http" {
        "CustomIPP".to_string()
    } else {
        "ReachableButUnconfirmed".to_string()
    };

    Ok(NormalizedEndpoint {
        scheme,
        host,
        port,
        path,
        endpoint_url,
        printer_uri,
        classification,
    })
}

fn normalize_path(raw: &str) -> String {
    let base = raw
        .trim()
        .split('?')
        .next()
        .unwrap_or(raw)
        .split('#')
        .next()
        .unwrap_or(raw)
        .trim();
    if base.is_empty() {
        return "/".to_string();
    }
    if base.starts_with('/') {
        base.to_string()
    } else {
        format!("/{base}")
    }
}

fn is_standard_ipp_path(path: &str) -> bool {
    let token = path.to_ascii_lowercase();
    matches!(
        token.as_str(),
        "/" | "/ipp/print" | "/ipp/printer" | "/printers" | "/printers/"
    )
}

fn next_request_id() -> u32 {
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_else(|_| Duration::from_secs(0));
    (now.as_millis() as u32).wrapping_add(now.subsec_nanos())
}

fn build_get_printer_attributes_request(printer_uri: &str, request_id: u32) -> Vec<u8> {
    build_get_printer_attributes_request_with(printer_uri, request_id, true)
}

/// `filtered = false` omits requested-attributes entirely (the printer returns everything).
fn build_get_printer_attributes_request_with(
    printer_uri: &str,
    request_id: u32,
    filtered: bool,
) -> Vec<u8> {
    let mut out = Vec::new();
    out.push(IPP_VERSION_MAJOR);
    out.push(IPP_VERSION_MINOR);
    write_u16(&mut out, OP_GET_PRINTER_ATTRIBUTES);
    write_u32(&mut out, request_id);

    out.push(TAG_OPERATION_ATTRIBUTES);
    append_attr_string(&mut out, TAG_CHARSET, "attributes-charset", "utf-8");
    append_attr_string(
        &mut out,
        TAG_NATURAL_LANGUAGE,
        "attributes-natural-language",
        "en",
    );
    append_attr_string(&mut out, TAG_URI, "printer-uri", printer_uri);

    let requested = [
        "printer-name",
        "printer-state",
        "printer-state-reasons",
        "printer-is-accepting-jobs",
        "printer-make-and-model",
        // Which IPP versions the printer speaks. The probe asks at 1.1 and the answer decides the
        // two version bytes of every later request to this printer; a filtered reply omits any
        // attribute not named here, so without this line the negotiation could never happen.
        "ipp-versions-supported",
        "copies-supported",
        "document-format-supported",
        "media-supported",
        // The extractor reads these, so they must be asked for: a printer that honours
        // requested-attributes returns only what is named here, and the capability map came
        // back empty for every one of them against a compliant agent (RFC 8011 4.2.1).
        "media-size-supported",
        "media-ready",
        "media-type-supported",
        // Spec 8.30 media-default: the printer's own default media, asked for so a size is only
        // ever called the printer's default when the printer said so. A printer that does not
        // support the attribute leaves it out, and the answer is then NOT_REPORTED, not a guess.
        "media-default",
        "media-col-default",
        "color-supported",
        "printer-resolution-supported",
        "printer-resolution",
        "printer-resolution-default",
        "print-quality-supported",
        // RFC 8011 4.2.1: requested-attributes filters the reply, so a name that is not here never
        // arrives. The app sends orientation-requested on every job it orients, and it never asked
        // which values this printer declares - so the control offered orientations the device did
        // not have, and a compliant agent's answer could never say so.
        "orientation-requested-supported",
        "finishings-supported",
        "media-source-supported",
        "output-bin-supported",
        "sides-supported",
        // Secure print (spec 43): the app must know the printer really supports a job
        // PIN and holding before it sends one, never assume.
        "job-password-supported",
        // PWG 5100.11-2024: the character range supersedes the octet limit when a printer answers
        // it. requested-attributes filters the reply, so it has to be asked for or it never arrives.
        "job-password-length-supported",
        "job-password-repertoire-configured",
        "job-password-repertoire-supported",
        "job-hold-until-supported",
        // 6.20-6.26 and 43.2/43.5: the extractor reads scaling and margins, and the app must know
        // the printer declares the accounting fields before it sends them. All of these are
        // filtered out of the reply unless named here.
        "print-scaling-supported",
        "media-bottom-margin-supported",
        "media-left-margin-supported",
        "media-right-margin-supported",
        "media-top-margin-supported",
        // PWG 5100.7: which members this device accepts inside media-col. The quartet says
        // how small its margins are; this says whether a margin can be sent at all, so it is
        // asked for in the same breath.
        "media-col-supported",
        "job-creation-attributes-supported",
        "job-account-id-supported",
        "job-accounting-user-id-supported",
        // The remaining extractor reads (copies default and the capability lists behind
        // rows 6.x): same filter rule, a name not listed here never reaches the reply.
        "copies-default",
        "multiple-document-handling-supported",
        // 34.26.b: without this the printer's page-delivery-supported is filtered out of the reply
        // and the app can never know whether the delivery order it wants is one it may ask for.
        "page-delivery-supported",
        "number-up-supported",
        "print-color-mode-supported",
        // Device-supplied imagery (RFC 8011): lets the app show the printer's
        // OWN icon before any catalog/online lookup. Values arrive as ordinary
        // URI attributes; the app validates scheme/host before fetching them.
        "printer-icons",
        "printer-more-info",
    ];
    if filtered {
        append_attr_string(&mut out, TAG_KEYWORD, "requested-attributes", requested[0]);
        for value in requested.iter().skip(1) {
            append_additional_attr_value(&mut out, TAG_KEYWORD, value);
        }
    }

    out.push(TAG_END_OF_ATTRIBUTES);
    out
}

fn build_get_job_attributes_request(printer_uri: &str, job_id: i32, request_id: u32) -> Vec<u8> {
    let mut out = Vec::new();
    let [version_major, version_minor] = request_version_bytes(printer_uri);
    out.push(version_major);
    out.push(version_minor);
    write_u16(&mut out, OP_GET_JOB_ATTRIBUTES);
    write_u32(&mut out, request_id);

    out.push(TAG_OPERATION_ATTRIBUTES);
    append_attr_string(&mut out, TAG_CHARSET, "attributes-charset", "utf-8");
    append_attr_string(
        &mut out,
        TAG_NATURAL_LANGUAGE,
        "attributes-natural-language",
        "en",
    );
    append_attr_string(&mut out, TAG_URI, "printer-uri", printer_uri);
    append_attr_integer(&mut out, "job-id", job_id);
    append_attr_string(
        &mut out,
        TAG_NAME_WITHOUT_LANGUAGE,
        "requesting-user-name",
        "tolbaprint",
    );

    let requested = [
        "job-id",
        "job-state",
        "job-state-reasons",
        "job-impressions-completed",
        "job-media-sheets-completed",
        "job-k-octets",
        "job-name",
    ];
    append_attr_string(&mut out, TAG_KEYWORD, "requested-attributes", requested[0]);
    for value in requested.iter().skip(1) {
        append_additional_attr_value(&mut out, TAG_KEYWORD, value);
    }

    out.push(TAG_END_OF_ATTRIBUTES);
    out
}

/// RFC 8011 Get-Jobs: the operation attributes plus `which-jobs=not-completed`, so the answer is the
/// jobs the printer is still holding rather than its whole history, and the per-job attributes this
/// app shows. No job-id: this asks about every job on the printer.
fn build_get_jobs_request(printer_uri: &str, request_id: u32) -> Vec<u8> {
    let mut out = Vec::new();
    let [version_major, version_minor] = request_version_bytes(printer_uri);
    out.push(version_major);
    out.push(version_minor);
    write_u16(&mut out, OP_GET_JOBS);
    write_u32(&mut out, request_id);

    out.push(TAG_OPERATION_ATTRIBUTES);
    append_attr_string(&mut out, TAG_CHARSET, "attributes-charset", "utf-8");
    append_attr_string(
        &mut out,
        TAG_NATURAL_LANGUAGE,
        "attributes-natural-language",
        "en",
    );
    append_attr_string(&mut out, TAG_URI, "printer-uri", printer_uri);
    append_attr_string(
        &mut out,
        TAG_NAME_WITHOUT_LANGUAGE,
        "requesting-user-name",
        "tolbaprint",
    );
    append_attr_string(&mut out, TAG_KEYWORD, "which-jobs", "not-completed");

    let requested = [
        "job-id",
        "job-name",
        "job-state",
        "job-state-reasons",
        "job-hold-until",
        "job-originating-user-name",
        "job-k-octets",
    ];
    append_attr_string(&mut out, TAG_KEYWORD, "requested-attributes", requested[0]);
    for value in requested.iter().skip(1) {
        append_additional_attr_value(&mut out, TAG_KEYWORD, value);
    }

    out.push(TAG_END_OF_ATTRIBUTES);
    out
}

/// RFC 8011 Release-Job: operation attributes, the job-id and, only when the user set one, the
/// job-password as an octet string. A blank password adds no attribute at all, so a printer that
/// wants no PIN is not sent an empty one.
fn build_release_job_request(
    printer_uri: &str,
    job_id: i32,
    job_password: &str,
    request_id: u32,
) -> Vec<u8> {
    let mut out = Vec::new();
    let [version_major, version_minor] = request_version_bytes(printer_uri);
    out.push(version_major);
    out.push(version_minor);
    write_u16(&mut out, OP_RELEASE_JOB);
    write_u32(&mut out, request_id);

    out.push(TAG_OPERATION_ATTRIBUTES);
    append_attr_string(&mut out, TAG_CHARSET, "attributes-charset", "utf-8");
    append_attr_string(
        &mut out,
        TAG_NATURAL_LANGUAGE,
        "attributes-natural-language",
        "en",
    );
    append_attr_string(&mut out, TAG_URI, "printer-uri", printer_uri);
    append_attr_integer(&mut out, "job-id", job_id);
    append_attr_string(
        &mut out,
        TAG_NAME_WITHOUT_LANGUAGE,
        "requesting-user-name",
        "tolbaprint",
    );
    if !job_password.is_empty() {
        append_attr_octets(&mut out, "job-password", job_password.as_bytes());
    }

    out.push(TAG_END_OF_ATTRIBUTES);
    out
}

// ---------------------------------------------------------------------------
// §6.3 / §6.13-6.20: the IPP job-template attribute plan.
//
// Everything here used to live in Kotlin (TransportOwnership.kt,
// buildIppJobAttributePlan). The input carries the payload's own raw values -
// enum names and the strings the user picked - so every keyword mapping is
// decided here, not on the app side.
// ---------------------------------------------------------------------------

/// What the app knows when it builds the plan. Nothing is pre-mapped: an enum arrives as its
/// name, a picker value as the string the user chose, and the printer's report as it was read.
#[derive(Debug, Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct JobAttributePlanInput {
    pub copies: i32,
    /// Set only when the caller overrides the payload's own count.
    pub copies_override: Option<i32>,
    pub paper_size: String,
    /// The printer's own self-describing media size the caller already holds, if any. Non-empty
    /// wins over `paper_size`, exactly as `paper_source_wire` wins for the source.
    pub paper_size_wire: String,
    pub paper_source: String,
    pub paper_source_wire: String,
    pub duplex_mode: String,
    pub color_mode: String,
    pub quality: String,
    pub orientation: String,
    pub media_type: String,
    pub scaling_mode: String,
    pub page_range: String,
    pub margins: String,
    /// `print-scaling-supported` as reported. None means the device is unknown.
    pub reported_scalings: Option<Vec<String>>,
    /// What the printer reported for the other attributes. None means nothing is known.
    pub reported_keywords: Option<ReportedKeywords>,
    /// 34.11: the finishing names this job asks for, in the app's own vocabulary. Empty means the
    /// job asked for no finishing, which is not the same as asking for "none".
    pub finishings: Vec<String>,
}

/// The printer's own words for the attributes the plan sends, one list per attribute.
#[derive(Debug, Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct ReportedKeywords {
    pub media_sizes: Vec<String>,
    pub media_sources: Vec<String>,
    pub sides: Vec<String>,
    pub color_modes: Vec<String>,
    pub qualities: Vec<String>,
    pub media_types: Vec<String>,
    /// 34.11: the finishing names the printer reported (`finishings-supported`, already mapped to
    /// the app's own names by the capability reader). Empty means it reported none; a report that
    /// never arrived at all is `reported_keywords: None`, which is a different fact.
    pub finishing: Vec<String>,
}

/// One attribute the plan was about to send, and whether the printer reported its keyword.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AttributeCheck {
    pub field: String,
    pub keyword: String,
    /// MATCHED, SILENCE, NOT_IN_REPORT, NOT_CHOSEN or NOT_CHECKABLE.
    pub status: String,
}

/// The job-template attribute plan for one Print-Job.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JobAttributePlan {
    pub copies: u32,
    pub page_range: String,
    pub media: String,
    pub media_source: String,
    pub sides: String,
    pub print_color_mode: String,
    pub print_quality: i32,
    pub print_scaling: String,
    pub scaling_note: String,
    pub margins_preset: String,
    pub orientation: String,
    pub media_type: String,
    /// 34.11: the finishing names to send, de-duplicated and in the app's vocabulary, each with its
    /// own `finishing` entry in `attribute_checks`.
    pub finishings: Vec<String>,
    pub attribute_checks: Vec<AttributeCheck>,
}

/// PWG 5101.1-2023 (cs-pwgmsn21-20230915) 5.1.9: the self-describing media size names this
/// engine knows. Table 3 (North American sheet sizes) gives na_letter_8.5x11in,
/// na_legal_8.5x14in, na_ledger_11x17in and na_govt-letter_8x10in; Table 5 (ISO) gives the
/// iso_ names; Table 7 (Japanese) gives jis_b5_182x257mm. Each spelling was checked against
/// PWG's published strings file, ftp.pwg.org/pub/pwg/ipp/examples/ipp.strings, which lists it
/// as `media.<name>`.
const REGISTRY_MEDIA_SIZES: [&str; 10] = [
    "iso_a3_297x420mm",
    "iso_a4_210x297mm",
    "iso_a5_148x210mm",
    "iso_a6_105x148mm",
    "iso_b5_176x250mm",
    "jis_b5_182x257mm",
    "na_letter_8.5x11in",
    "na_legal_8.5x14in",
    "na_ledger_11x17in",
    "na_govt-letter_8x10in",
];

/// PWG 5101.1-2023 5.1.1 ABNF, the "custom" class only:
/// `media-size-name = class "_" size-name "_" width-dim "x" length-dim ("in" / "mm")`,
/// `base-name = ( ALPHA / DIGIT ) *( ALPHA / DIGIT / "-" / "." )`, `dim = integer-part
/// [fraction-part]`. A size name with no size-name part, such as "custom_210x297mm", is not a
/// name this ABNF produces, so it is not invented here.
fn is_custom_media_size(name: &str) -> bool {
    let Some(rest) = name.strip_prefix("custom_") else {
        return false;
    };
    let Some((size_name, dims)) = rest.rsplit_once('_') else {
        return false;
    };
    let base_ok = size_name
        .chars()
        .next()
        .is_some_and(|first| first.is_ascii_alphanumeric())
        && size_name
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '.');
    if !base_ok {
        return false;
    }
    let dims = match dims.strip_suffix("mm").or_else(|| dims.strip_suffix("in")) {
        Some(dims) => dims,
        None => return false,
    };
    let Some((width, length)) = dims.split_once('x') else {
        return false;
    };
    is_dimension(width) && (is_dimension(length) || length == "0")
}

/// `dim = integer-part [fraction-part] / "0" fraction-part`: digits, optionally a decimal part.
fn is_dimension(text: &str) -> bool {
    let (integer, fraction) = match text.split_once('.') {
        Some((integer, fraction)) => (integer, Some(fraction)),
        None => (text, None),
    };
    let integer_ok = !integer.is_empty() && integer.chars().all(|c| c.is_ascii_digit());
    match fraction {
        None => integer_ok && integer != "0",
        Some(fraction) => {
            integer_ok
                && !fraction.is_empty()
                && fraction.chars().all(|c| c.is_ascii_digit())
                && !fraction.ends_with('0')
        }
    }
}

/// The media size keyword for the app's own size id, and for a registry name handed over as-is.
/// The table is the fallback: a caller that already holds the printer's self-describing name
/// sends that instead (see `paper_size_wire` in the plan input), so nothing is guessed here.
fn plan_keyword_media(paper_size: &str) -> String {
    let name = paper_size.trim();
    if name.is_empty() {
        return String::new();
    }
    let lower = name.to_ascii_lowercase();
    if REGISTRY_MEDIA_SIZES.contains(&lower.as_str()) || is_custom_media_size(&lower) {
        return lower;
    }
    match name.to_ascii_uppercase().as_str() {
        "A3" => "iso_a3_297x420mm",
        "A4" => "iso_a4_210x297mm",
        "A5" => "iso_a5_148x210mm",
        "A6" => "iso_a6_105x148mm",
        "B5" => "iso_b5_176x250mm",
        "JIS_B5" | "JISB5" => "jis_b5_182x257mm",
        "LETTER" => "na_letter_8.5x11in",
        "LEGAL" => "na_legal_8.5x14in",
        // Tabloid and ledger are one registry size under one name: 5101.1-2023 Table 3 gives the
        // "tabloid" row the self-describing name na_ledger_11x17in, and there is no na_tabloid_*.
        "LEDGER" | "TABLOID" => "na_ledger_11x17in",
        // Table 3's government-letter row is na_govt-letter_8x10in.
        "GOVT_LETTER" | "GOVT-LETTER" | "GOVERNMENT_LETTER" => "na_govt-letter_8x10in",
        // UNKNOWN, and any name this engine has no keyword for: no media attribute, and the
        // printer decides. An unrecognised name is not evidence of a size.
        _ => "",
    }
    .to_string()
}

fn plan_keyword_media_source(paper_source: &str) -> String {
    match paper_source {
        "TRAY1" => "tray-1",
        "TRAY2" => "tray-2",
        // The multipurpose tray's registered media-source keyword is "by-pass-tray", not
        // "multipurpose": PWG 5101.1 (cs-pwgmsn21-20230915) Table 10 has no "multipurpose" value,
        // and PWG's own strings file gives the display name "Multipurpose tray" to by-pass-tray
        // (https://ftp.pwg.org/pub/pwg/ipp/examples/ipp.strings: "media-source.by-pass-tray" =
        // "Multipurpose tray"). "manual" is a separate feed with its own keyword and display name.
        // The transport used to send "manual" for this tray; replacing it with an unregistered
        // keyword was still wrong, because a printer is free to ignore a value it does not know.
        "MP" => "by-pass-tray",
        _ => "",
    }
    .to_string()
}

fn plan_keyword_sides(duplex_mode: &str) -> String {
    match duplex_mode {
        "SIMPLEX" => "one-sided",
        "DUPLEX_LONG" => "two-sided-long-edge",
        "DUPLEX_SHORT" => "two-sided-short-edge",
        _ => "",
    }
    .to_string()
}

fn plan_keyword_color(color_mode: &str) -> String {
    match color_mode {
        "MONO" => "monochrome",
        "COLOR" => "color",
        _ => "",
    }
    .to_string()
}

fn plan_quality_number(quality: &str) -> i32 {
    match quality {
        "DRAFT" => 3,
        "NORMAL" => 4,
        "HIGH" => 5,
        // 0 is outside the registry range 3..5, so the encoder omits print-quality.
        _ => 0,
    }
}

/// P-2 (RFC 8011 5.3.6 orientation-requested): portrait is enum 3, landscape is enum 4,
/// reverse-portrait is 5 and reverse-landscape is 6. The encoder below only produces the tokens
/// "portrait" and "landscape"; the reverse variants are never claimed, so an unmapped token is
/// omitted and the printer's default applies.
fn plan_keyword_orientation(orientation: &str) -> String {
    match orientation {
        "LANDSCAPE" => "landscape",
        "PORTRAIT" => "portrait",
        _ => "",
    }
    .to_string()
}

/// P-3 (PWG 5101.1-2023 media-type names). The picker hands over the printer's own
/// `media-type-supported` keyword, so a registered name is sent unchanged; the app's short words
/// stay as aliases for any caller that still sends them. Anything unknown or Auto stays blank so
/// the attribute is omitted and the printer's default media type applies.
///
/// The list is the vocabulary `capabilities/ipp_extractor.rs` reads back, so a keyword this
/// function sends is one the app can recognise in the printer's report. That includes the three
/// prefix families the reader accepts: a variant name it recognises must not be dropped here.
fn plan_keyword_media_type(media_type: &str) -> String {
    let keyword = media_type.trim().to_lowercase();
    match keyword.as_str() {
        // The app's own words.
        "plain" => "stationery".to_string(),
        "photo" => "photographic".to_string(),
        "thick" | "heavy" => "stationery-heavyweight".to_string(),
        // PWG 5101.1-2023 names, sent exactly as the printer reported them.
        "stationery"
        | "stationery-letterhead"
        | "stationery-preprinted"
        | "stationery-prepunched"
        | "stationery-colored"
        | "stationery-heavyweight"
        | "stationery-lightweight"
        | "photographic"
        | "photographic-glossy"
        | "photographic-high-gloss"
        | "photographic-matte"
        | "cardstock"
        | "labels"
        | "envelope"
        | "transparency" => keyword,
        // The prefix families the reader accepts verbatim, so a printer that names its own
        // variant ("envelope-dl", "labels-jis", "cardstock-letter") is sent back its own word.
        other if other.starts_with("cardstock-")
            || other.starts_with("envelope-")
            || other.starts_with("labels-") =>
        {
            keyword
        }
        _ => String::new(),
    }
}

/// What the user's pick means as a device keyword, before anything is known about the device.
/// "Fit to page", "fit" and "auto" are one family: each asks the device to fit the document to
/// the sheet, so each is sent as the printer's own "fit" when the printer reports it.
fn plan_requested_scaling(scaling_mode: &str) -> String {
    match scaling_mode.trim().to_lowercase().as_str() {
        "fit to page" | "fit" | "auto" => "fit",
        "fill" => "fill",
        "actual size" | "actual" | "none" => "none",
        _ => "",
    }
    .to_string()
}

/// Spec 6.3 / 6.20: one rule for every attribute the plan sends.
///
/// A printer that reported nothing has said neither yes nor no, so the keyword goes out as it
/// always did and the table records SILENCE. A printer that reported a list and does not list
/// the keyword is recorded as NOT_IN_REPORT, and the keyword is still sent: the choice is the
/// user's, the answer is the device's, and a device that will not honour it says so in the job's
/// own answer instead of silently printing with its default. Dropping it here would make the
/// job read as if the user had never asked. A blank keyword is NOT_CHOSEN and sends nothing.
fn resolve_plan_keyword(
    field: &str,
    keyword: &str,
    reported: Option<&Vec<String>>,
    checks: &mut Vec<AttributeCheck>,
) -> String {
    let check = |keyword: &str, status: &str| AttributeCheck {
        field: field.to_string(),
        keyword: keyword.to_string(),
        status: status.to_string(),
    };
    if keyword.trim().is_empty() {
        checks.push(check("", "NOT_CHOSEN"));
        return String::new();
    }
    let words: std::collections::BTreeSet<String> = reported
        .map(|values| {
            values
                .iter()
                .map(|value| value.trim().to_lowercase())
                .filter(|value| !value.is_empty())
                .collect()
        })
        .unwrap_or_default();
    if words.is_empty() {
        checks.push(check(keyword, "SILENCE"));
        return keyword.to_string();
    }
    if words.contains(&keyword.trim().to_lowercase()) {
        checks.push(check(keyword, "MATCHED"));
        return keyword.to_string();
    }
    checks.push(check(keyword, "NOT_IN_REPORT"));
    keyword.to_string()
}

/// Builds the IPP job-template attribute plan from a normalized payload.
pub fn build_job_attribute_plan(input: &JobAttributePlanInput) -> JobAttributePlan {
    // The wire value the user's choice already carries wins, for the size as for the source: a
    // caller holding the printer's own self-describing name is not second-guessed by the table,
    // which is the fallback for the paths that have only the app's own size id.
    let trimmed_size_wire = input.paper_size_wire.trim();
    let media_keyword = if trimmed_size_wire.is_empty() {
        plan_keyword_media(&input.paper_size)
    } else {
        trimmed_size_wire.to_string()
    };
    // The wire value the user's choice already carries wins; the enum fallback is for the paths
    // that have no printer report to read (a preset, a reprint of an older record).
    let trimmed_wire = input.paper_source_wire.trim();
    let media_source_keyword = if trimmed_wire.is_empty() {
        plan_keyword_media_source(&input.paper_source)
    } else {
        trimmed_wire.to_string()
    };
    let sides_keyword = plan_keyword_sides(&input.duplex_mode);
    let color_keyword = plan_keyword_color(&input.color_mode);
    let quality_number = plan_quality_number(&input.quality);
    let orientation_token = plan_keyword_orientation(&input.orientation);
    let media_type_token = plan_keyword_media_type(&input.media_type);
    let requested_scaling = plan_requested_scaling(&input.scaling_mode);

    let reported_scalings: std::collections::BTreeSet<String> = input
        .reported_scalings
        .as_ref()
        .map(|values| {
            values
                .iter()
                .map(|value| value.trim().to_lowercase())
                .filter(|value| !value.is_empty())
                .collect()
        })
        .unwrap_or_default();
    let (scaling_keyword, scaling_note) = if reported_scalings.is_empty() {
        // Unknown device, or one that listed nothing: behave exactly as before this parameter
        // existed. Silence about scaling is not evidence that a mode is unsupported.
        let keyword = match requested_scaling.as_str() {
            "fit" => "auto",
            "fill" => "fill",
            "none" => "none",
            _ => "",
        };
        (keyword.to_string(), String::new())
    } else if requested_scaling.is_empty() {
        (String::new(), String::new())
    } else if reported_scalings.contains(&requested_scaling) {
        (requested_scaling.clone(), String::new())
    } else if reported_scalings.contains("auto") {
        (
            "auto".to_string(),
            format!(
                "print-scaling: the printer does not report {}; sent auto instead.",
                requested_scaling
            ),
        )
    } else {
        (
            requested_scaling.clone(),
            format!(
                "print-scaling: the printer reports {} and none of them matches {}; the user's choice is sent anyway and the device answers for it.",
                reported_scalings.iter().cloned().collect::<Vec<_>>().join(","),
                requested_scaling
            ),
        )
    };

    // Blank/"All" means the bridge encodes NO page-ranges attribute. A document that was already
    // filtered must arrive here with "All" so the attribute is never applied twice.
    let trimmed_range = input.page_range.trim();
    let page_range_token = if trimmed_range.eq_ignore_ascii_case("all")
        || trimmed_range == "الكل"
        || trimmed_range == "*"
    {
        String::new()
    } else {
        trimmed_range.to_string()
    };

    let mut checks: Vec<AttributeCheck> = Vec::new();
    let keywords = input.reported_keywords.as_ref();
    let final_media = resolve_plan_keyword(
        "media",
        &media_keyword,
        keywords.map(|report| &report.media_sizes),
        &mut checks,
    );
    let final_media_source = resolve_plan_keyword(
        "mediaSource",
        &media_source_keyword,
        keywords.map(|report| &report.media_sources),
        &mut checks,
    );
    let final_sides = resolve_plan_keyword(
        "sides",
        &sides_keyword,
        keywords.map(|report| &report.sides),
        &mut checks,
    );
    let final_color = resolve_plan_keyword(
        "printColorMode",
        &color_keyword,
        keywords.map(|report| &report.color_modes),
        &mut checks,
    );
    let quality_keyword = if quality_number == 0 {
        String::new()
    } else {
        quality_number.to_string()
    };
    let final_quality = resolve_plan_keyword(
        "printQuality",
        &quality_keyword,
        keywords.map(|report| &report.qualities),
        &mut checks,
    )
    .parse::<i32>()
    .unwrap_or(0);
    let final_media_type = resolve_plan_keyword(
        "mediaType",
        &media_type_token,
        keywords.map(|report| &report.media_types),
        &mut checks,
    );
    // 34.11 / 6.27: one check per finishing name, against the printer's own reported finishings.
    // The same rule as every other attribute in this table: a reported name is MATCHED, a name the
    // device's list did not offer still goes out and is recorded NOT_IN_REPORT, and a device that
    // reported nothing records SILENCE. Nothing is dropped here - the decision engine is where a
    // finishing the printer refused stops the job, and this table's duty is to say what it saw.
    let mut final_finishings: Vec<String> = Vec::new();
    for name in input.finishings.iter() {
        let folded = name.trim().to_lowercase();
        if folded.is_empty() {
            continue;
        }
        let resolved = resolve_plan_keyword(
            "finishing",
            &folded,
            keywords.map(|report| &report.finishing),
            &mut checks,
        );
        if !resolved.is_empty() && !final_finishings.contains(&resolved) {
            final_finishings.push(resolved);
        }
    }
    if !orientation_token.is_empty() {
        // No orientation list exists in the engine, so this cannot be checked. It is recorded as
        // uncheckable and sent as it always was, rather than being called fine or refused.
        checks.push(AttributeCheck {
            field: "orientation".to_string(),
            keyword: orientation_token.clone(),
            status: "NOT_CHECKABLE".to_string(),
        });
    }

    JobAttributePlan {
        copies: attribute_copies(input.copies_override.unwrap_or(input.copies)),
        page_range: page_range_token,
        media: final_media,
        media_source: final_media_source,
        sides: final_sides,
        print_color_mode: final_color,
        print_quality: final_quality,
        print_scaling: scaling_keyword,
        scaling_note,
        margins_preset: input.margins.trim().to_string(),
        orientation: orientation_token,
        media_type: final_media_type,
        finishings: final_finishings,
        attribute_checks: checks,
    }
}

/// Copies is encoded exactly once per IPP job; the value is sanitized here.
pub fn attribute_copies(copies: i32) -> u32 {
    copies.clamp(1, 999) as u32
}

/// The copies strategy for one IPP Print-Job.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CopiesDecision {
    /// Copies encoded in the Print-Job `copies` attribute.
    pub effective_copies: u32,
    /// True only when the printer demonstrably cannot honor the requested copies.
    pub fallback_authorized: bool,
    /// The copies still needing separate single-copy jobs, as first..last. Both None when none.
    pub fallback_first: Option<u32>,
    pub fallback_last: Option<u32>,
}

/// Decides the copies strategy for an IPP Print-Job. The per-copy fallback fires ONLY on
/// demonstrable evidence: the endpoint REPORTED its copies-supported range AND that report says
/// the requested count is not supported. When the endpoint stays silent we send the requested
/// count as the attribute and never guess-compound with extra single-copy jobs.
pub fn copies_decision(
    requested_copies: i32,
    copies_supported_reported: bool,
    supports_requested_copies: bool,
) -> CopiesDecision {
    let safe = attribute_copies(requested_copies);
    let none = CopiesDecision {
        effective_copies: 1,
        fallback_authorized: false,
        fallback_first: None,
        fallback_last: None,
    };
    if safe <= 1 {
        return none;
    }
    if copies_supported_reported && !supports_requested_copies {
        CopiesDecision {
            effective_copies: 1,
            fallback_authorized: true,
            fallback_first: Some(2),
            fallback_last: Some(safe),
        }
    } else {
        CopiesDecision {
            effective_copies: safe,
            fallback_authorized: false,
            fallback_first: None,
            fallback_last: None,
        }
    }
}

/// Page-range dedup for a canonical plan: when ANY prepared document was already filtered to the
/// selected pages, the filtered file IS the selection and the IPP page-ranges attribute must NOT
/// also be set. Otherwise the plan's own range travels with the payload for the attribute.
pub fn effective_page_range(
    has_prepared_filtered_document: bool,
    page_range_text: &str,
    payload_page_range: &str,
) -> String {
    if has_prepared_filtered_document {
        return "All".to_string();
    }
    if !page_range_text.trim().is_empty() {
        return page_range_text.to_string();
    }
    if !payload_page_range.trim().is_empty() {
        return payload_page_range.to_string();
    }
    "All".to_string()
}

pub fn job_state_name(state: i32) -> &'static str {
    match state {
        3 => "pending",
        4 => "pending-held",
        5 => "processing",
        6 => "processing-stopped",
        7 => "canceled",
        8 => "aborted",
        9 => "completed",
        _ => "unknown",
    }
}

/// §11.2: the IPP error keyword a failure text carries, or "" when it carries none.
///
/// The text is an operation's own message and may quote `ipp=<code>:<keyword>`. Only a real
/// error counts: the status code must be an error code (0x0400 and up) and the word must be an
/// RFC 8011 `client-error-*` or `server-error-*` keyword. A bare number, free text, a success
/// status or nothing at all gives "". This is the rule the app's error code came from; it lives
/// here so the answer is one rule and not two.
pub fn ipp_error_keyword_from_failure_text(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut search_from = 0usize;
    while let Some(found) = text[search_from..].find("ipp=") {
        let start = search_from + found + 4;
        let mut cursor = start;
        if cursor < bytes.len() && (bytes[cursor] == b'-' || bytes[cursor] == b'+') {
            cursor += 1;
        }
        let digits_start = cursor;
        while cursor < bytes.len() && bytes[cursor].is_ascii_digit() {
            cursor += 1;
        }
        if cursor > digits_start && cursor < bytes.len() && bytes[cursor] == b':' {
            let code: i64 = text[digits_start..cursor].parse().unwrap_or(-1);
            let word_start = cursor + 1;
            let mut word_end = word_start;
            while word_end < bytes.len()
                && !matches!(bytes[word_end], b',' | b']' | b' ' | b'\t' | b'\n' | b'\r')
            {
                word_end += 1;
            }
            let word = text[word_start..word_end].trim().to_ascii_lowercase();
            if code >= 0x0400 && is_ipp_error_keyword(&word) {
                return word;
            }
        }
        search_from = start;
    }
    String::new()
}

/// RFC 8011's two error classes, and nothing else: a keyword that merely looks like one is
/// not a status the printer can send.
fn is_ipp_error_keyword(word: &str) -> bool {
    let Some(rest) = word
        .strip_prefix("client-error-")
        .or_else(|| word.strip_prefix("server-error-"))
    else {
        return false;
    };
    !rest.is_empty()
        && rest.split('-').all(|part| {
            !part.is_empty() && part.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit())
        })
}

/// The attribute rows a bridge caller sends, as (name, value) pairs: `[["name","value"], ...]`.
/// A payload that is not that shape is no rows, which answers "the printer said nothing" rather
/// than inventing a capability.
pub fn attribute_rows_from_json(json: &str) -> Vec<(String, String)> {
    serde_json::from_str::<Vec<(String, String)>>(json).unwrap_or_default()
}

/// §43/§34.20: what the printer said about secure print, in the shape the app asks for it.
///
/// This is deliberately NOT `ipp_extractor::job_password_support`, and the two must not be
/// collapsed. PWG 5100.11 §6.4.7 types `job-password-supported` as integer(0:255), so a
/// conformant printer sends a number and both readings agree on every conformant value. They
/// disagree on one case only: a text-typed value such as "true". `job_password_support` reads a
/// text value as a character limit and answers UpTo(4) for "true"; this function answers
/// "supported, length unknown", which is the answer the submit guard takes, because refusing a
/// PIN the printer would have accepted is the worse error and a character count read off a value
/// the spec does not define as text is not a claim the printer made. Pinned by
/// a_text_typed_pin_limit_is_supported_with_no_length, which is the test that fails if the two
/// rules are ever merged into one.

///
/// This is the rule the app used to run over the attribute rows itself. It is ported here
/// exactly - including the tri-state answers, because "the printer never said" and "the printer
/// said no" are different facts and the PIN field is hidden on one and disabled on the other.
/// PWG 5100.11 `job-hold-until` keywords that mean the job waits for a person. "no-hold" and
/// "no-hold-never" print now, so a printer announcing only those does not hold.
pub fn is_holding_keyword(word: &str) -> bool {
    matches!(
        word.trim().to_ascii_lowercase().as_str(),
        "indefinite" | "night" | "second-shift" | "third-shift" | "weekend"
    )
}

#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SecurePrintCapabilities {
    /// None when the printer never said, Some(false) when it said no, Some(true) when it takes one.
    pub password_supported: Option<bool>,
    /// None when the printer listed no hold-until keyword at all.
    ///
    /// This answers the caller's question - does the list contain the keyword I am about to send -
    /// and it is NOT the same question as `hold_announced`. A caller that passes "" gets Some(false)
    /// here even from a printer that holds jobs, which is why the other answer exists.
    pub hold_supported: Option<bool>,
    /// 43.2: does the printer hold jobs at all - at least one holding keyword in its list. None when
    /// it listed no keyword. This is the answer the offer path reads, and it is a property of the
    /// printer rather than of the caller's argument.
    pub hold_announced: Option<bool>,
    pub max_password_length: u32,
    /// "CHARACTERS" or "OCTETS": PWG 5100.11 counts the 2024 range attribute in characters and
    /// the older integer attribute in octets.
    pub pin_length_unit: String,
    pub password_repertoire_configured: String,
}

/// Attribute rows as the app passes them: one (name, value) pair per row, name compared
/// case-insensitively, value trimmed, empty values dropped.
fn attribute_values(attributes: &[(String, String)], name: &str) -> Vec<String> {
    attributes
        .iter()
        .filter(|(key, _)| key.eq_ignore_ascii_case(name))
        .map(|(_, value)| value.trim().to_string())
        .filter(|value| !value.is_empty())
        .collect()
}

fn numbers_in(value: &str) -> Vec<u32> {
    let bytes = value.as_bytes();
    let mut out = Vec::new();
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i].is_ascii_digit() {
            let start = i;
            while i < bytes.len() && bytes[i].is_ascii_digit() {
                i += 1;
            }
            if let Ok(number) = value[start..i].parse::<u32>() {
                out.push(number);
            }
        } else {
            i += 1;
        }
    }
    out
}

pub fn secure_print_capabilities_from(attributes: &[(String, String)], hold_until: &str) -> SecurePrintCapabilities {
    let password = attribute_values(attributes, "job-password-supported");
    // 43: one attribute row can carry several hold keywords ("no-hold,indefinite"). Without the
    // split such a printer reads as announcing nothing, so it is split here exactly as the Kotlin
    // rule split it - and only this list: the password values above are a length bound, and
    // splitting them would change how the bound is counted.
    let hold: Vec<String> = attribute_values(attributes, "job-hold-until-supported")
        .iter()
        .flat_map(|value| value.split(|c: char| matches!(c, ',' | ';' | '\n')))
        .map(|token| token.trim().to_string())
        .filter(|token| !token.is_empty())
        .collect();
    let length_values = attribute_values(attributes, "job-password-length-supported");
    let char_upper = length_values
        .iter()
        .flat_map(|value| numbers_in(value))
        .max()
        .unwrap_or(0);
    let octet_limit = password
        .iter()
        .filter_map(|value| value.parse::<u32>().ok())
        .filter(|limit| *limit > 0)
        .min()
        .unwrap_or(0);
    let password_supported = if char_upper > 0 {
        Some(true)
    } else if !length_values.is_empty() {
        Some(false)
    } else if password.is_empty() {
        None
    } else {
        Some(password.iter().any(|value| {
            value.eq_ignore_ascii_case("true") || value.parse::<u32>().map(|n| n > 0).unwrap_or(false)
        }))
    };
    SecurePrintCapabilities {
        password_supported,
        hold_supported: if hold.is_empty() {
            None
        } else {
            Some(hold.iter().any(|value| value.eq_ignore_ascii_case(hold_until.trim())))
        },
        hold_announced: if hold.is_empty() {
            None
        } else {
            Some(hold.iter().any(|value| is_holding_keyword(value)))
        },
        max_password_length: if char_upper > 0 { char_upper } else { octet_limit },
        pin_length_unit: if char_upper > 0 { "CHARACTERS" } else { "OCTETS" }.to_string(),
        password_repertoire_configured: attribute_values(attributes, "job-password-repertoire-configured")
            .first()
            .cloned()
            .unwrap_or_default(),
    }
}

/// §6.20-6.26: the layout facts the app offers, read from the printer's own keywords.
///
/// `scalings` is None when the printer reported no scaling keyword at all; `min_margin_mm` is
/// None unless every side reported a margin, because a partial answer is not a margin.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LayoutCapabilities {
    pub scalings: Option<Vec<String>>,
    pub min_margin_mm: Option<i32>,
    /// 6.20: borderless, by the engine's own rule. A stated edge above zero rules it out even when
    /// the other edges are silent, because a printer that needs a margin on one edge cannot print to
    /// it; all four stated at zero is borderless; anything else is unknown. The Kotlin card used to
    /// answer unknown whenever any edge was silent, which withheld a fact it had been given.
    pub borderless: Option<bool>,
}

fn attribute_tokens(attributes: &[(String, String)], name: &str) -> Vec<String> {
    attributes
        .iter()
        .filter(|(key, _)| key.eq_ignore_ascii_case(name))
        .flat_map(|(_, value)| {
            value
                .split(|c: char| matches!(c, ',' | ';' | '\n' | '[' | ']' | ' '))
                .map(|token| token.trim().to_string())
                .collect::<Vec<String>>()
        })
        .filter(|token| !token.is_empty())
        .collect()
}

/// The one place the printer's keywords become the engine's names. "auto" and anything else the
/// engine cannot offer is dropped, so the result never says the printer reported a mode it did not.
fn map_scalings(keywords: &[String]) -> Option<Vec<String>> {
    let mut out: Vec<String> = Vec::new();
    for keyword in keywords {
        let mapped = match keyword.trim().to_ascii_lowercase().as_str() {
            "fit" | "auto-fit" => "fit",
            "fill" => "fill",
            "none" => "actual",
            _ => continue,
        };
        if !out.iter().any(|existing| existing == mapped) {
            out.push(mapped.to_string());
        }
    }
    if out.is_empty() { None } else { Some(out) }
}

pub fn layout_capabilities_from(attributes: &[(String, String)]) -> LayoutCapabilities {
    let mapped = map_scalings(&attribute_tokens(attributes, "print-scaling-supported"));
    let sides = [
        "media-bottom-margin-supported",
        "media-left-margin-supported",
        "media-right-margin-supported",
        "media-top-margin-supported",
    ];
    let mut per_side: Vec<Option<i32>> = Vec::new();
    for side in sides {
        per_side.push(
            attribute_tokens(attributes, side)
                .iter()
                .filter_map(|token| token.parse::<i32>().ok())
                .filter(|value| *value >= 0)
                .min(),
        );
    }
    let min_margin_mm = if per_side.iter().all(|value| value.is_some()) {
        let hundredths = per_side.iter().filter_map(|value| *value).max().unwrap_or(0);
        Some((hundredths + 99) / 100)
    } else {
        None
    };
    // 6.20: the same rule `capabilities::ipp_extractor::borderless_from` applies to the same four
    // margins, restated for the attribute rows this function is given.
    let borderless = if per_side.iter().any(|edge| matches!(edge, Some(margin) if *margin > 0)) {
        Some(false)
    } else if per_side.iter().all(|edge| *edge == Some(0)) {
        Some(true)
    } else {
        None
    };
    LayoutCapabilities { scalings: mapped, min_margin_mm, borderless }
}

/// RFC 8011 Cancel-Job: operation-attributes only (charset, natural-language,
/// printer-uri, job-id, requesting-user-name and an optional user message);
/// no requested-attributes group and no document payload.
fn build_cancel_job_request(
    printer_uri: &str,
    job_id: i32,
    message: &str,
    request_id: u32,
) -> Vec<u8> {
    let mut out = Vec::new();
    let [version_major, version_minor] = request_version_bytes(printer_uri);
    out.push(version_major);
    out.push(version_minor);
    write_u16(&mut out, OP_CANCEL_JOB);
    write_u32(&mut out, request_id);

    out.push(TAG_OPERATION_ATTRIBUTES);
    append_attr_string(&mut out, TAG_CHARSET, "attributes-charset", "utf-8");
    append_attr_string(
        &mut out,
        TAG_NATURAL_LANGUAGE,
        "attributes-natural-language",
        "en",
    );
    append_attr_string(&mut out, TAG_URI, "printer-uri", printer_uri);
    append_attr_integer(&mut out, "job-id", job_id);
    append_attr_string(
        &mut out,
        TAG_NAME_WITHOUT_LANGUAGE,
        "requesting-user-name",
        "tolbaprint",
    );
    let trimmed_message = message.trim();
    if !trimmed_message.is_empty() {
        append_attr_string(
            &mut out,
            TAG_NAME_WITHOUT_LANGUAGE,
            "message",
            trimmed_message,
        );
    }

    out.push(TAG_END_OF_ATTRIBUTES);
    out
}

fn build_print_job_request(
    printer_uri: &str,
    request_id: u32,
    document_name: &str,
    mime_type: &str,
    document: &[u8],
    copies: i32,
    job_options: &IppJobOptions,
) -> (Vec<u8>, IppRequestDiagnostics) {
    let mut out = Vec::new();
    let mut diag = IppRequestDiagnostics::default();
    let [version_major, version_minor] = request_version_bytes(printer_uri);
    out.push(version_major);
    out.push(version_minor);
    write_u16(&mut out, OP_PRINT_JOB);
    write_u32(&mut out, request_id);

    out.push(TAG_OPERATION_ATTRIBUTES);
    append_attr_string(&mut out, TAG_CHARSET, "attributes-charset", "utf-8");
    append_attr_string(
        &mut out,
        TAG_NATURAL_LANGUAGE,
        "attributes-natural-language",
        "en",
    );
    append_attr_string(&mut out, TAG_URI, "printer-uri", printer_uri);
    append_attr_string(
        &mut out,
        TAG_NAME_WITHOUT_LANGUAGE,
        "requesting-user-name",
        "tolbaprint",
    );
    // PWG 5100.11 accounting. Both are operation attributes, both name(127), and both
    // are sent exactly as given: the ids are keys, so trimming or truncating one would
    // book the job somewhere else. A device that will not accept the length refuses the
    // job, which the caller can see.
    append_accounting_name(&mut out, "job-account-id", &job_options.job_account_id);
    append_accounting_name(
        &mut out,
        "job-accounting-user-id",
        &job_options.job_accounting_user_id,
    );
    // RFC 8011 4.1.8: with fidelity on, a device that cannot honour an attribute must refuse the
    // job instead of substituting something and reporting success. It is scoped to the settings
    // this app actually promised the user - margins, a finishing, an output bin - because fidelity
    // also refuses a job over a stray attribute nobody claimed anything about, and an app whose
    // job is to print must not refuse over those. The guarantee follows the promise.
    let promised_setting = job_options.margin_top.is_some()
        || job_options.margin_bottom.is_some()
        || job_options.margin_left.is_some()
        || job_options.margin_right.is_some()
        || !job_options.finishings.is_empty()
        || !job_options.output_bin.trim().is_empty();
    if promised_setting {
        append_attr_boolean(&mut out, "ipp-attribute-fidelity", true);
        diag.attribute_fidelity = true;
    }
    append_attr_string(
        &mut out,
        TAG_NAME_WITHOUT_LANGUAGE,
        "job-name",
        sanitize_job_name(document_name),
    );
    append_attr_string(
        &mut out,
        TAG_MIME_MEDIA_TYPE,
        "document-format",
        sanitize_mime_type(mime_type),
    );
    out.push(TAG_JOB_ATTRIBUTES);
    let normalized_copies = copies.clamp(1, 999);
    append_attr_integer(&mut out, "copies", normalized_copies);
    diag.has_copies = true;
    diag.requested_copies = normalized_copies;
    // PWG 5100.7: `media` and `media-col` must not both be present on one request. When a margin
    // is chosen the paper travels inside the collection as media-size instead, so the flat keyword
    // is written only when no margin is being sent.
    let media_size = job_options
        .media_width_mm
        .zip(job_options.media_height_mm)
        .filter(|(width, height)| *width > 0 && *height > 0);
    let sends_margins = job_options.margin_top.is_some()
        || job_options.margin_bottom.is_some()
        || job_options.margin_left.is_some()
        || job_options.margin_right.is_some();
    if !sends_margins {
        append_optional_keyword(&mut out, "media", &job_options.media);
    } else if media_size.is_some() && !job_options.media.trim().is_empty() {
        diag.media_note = format!(
            "the paper '{}' travelled as media-size inside media-col; the media keyword was not sent, because media and media-col must not both be present.",
            job_options.media.trim()
        );
    }
    if append_optional_keyword(&mut out, "media-source", &job_options.media_source) {
        diag.has_media_source = true;
    }
    if append_optional_keyword(&mut out, "sides", &job_options.sides) {
        diag.has_sides = true;
    }
    if append_optional_keyword(&mut out, "print-color-mode", &job_options.print_color_mode) {
        diag.has_print_color_mode = true;
    }
    if (3..=5).contains(&job_options.print_quality) {
        append_attr_enum(&mut out, "print-quality", job_options.print_quality);
        diag.has_print_quality = true;
    }
    if append_optional_keyword(&mut out, "print-scaling", &job_options.print_scaling) {
        diag.has_print_scaling = true;
    }
    if append_optional_page_range(&mut out, &job_options.page_range) {
        diag.has_page_ranges = true;
    }
    match orientation_requested_enum(&job_options.orientation) {
        Some(enum_value) => {
            append_attr_enum(&mut out, "orientation-requested", enum_value);
            diag.has_orientation_requested = true;
        }
        None => {
            let token = job_options.orientation.trim();
            // AUTO / empty are legitimate "printer default" requests: omit silently.
            let is_auto = token.eq_ignore_ascii_case("auto");
            if !token.is_empty() && !is_auto {
                // RFC 8011 5.3.6: 3=portrait / 4=landscape. Reverse variants (5/6)
                // are intentionally not claimed on behalf of the user: instead of
                // sending a possibly-unsupported enum we omit the attribute and let
                // the printer default apply, with a diagnostics note for the trace.
                diag.orientation_note = format!(
                    "orientation token '{}' not mapped to orientation-requested (supported: landscape, portrait); attribute omitted, printer default applies.",
                    token
                );
            }
        }
    }
    if append_optional_keyword(&mut out, "media-type", &job_options.media_type) {
        diag.has_media_type = true;
    }
    // 6.19: number-up only when the user asked for more than one page per side. Absent sends nothing,
    // so the printer's own default applies - the same rule as the margin, for the same reason: a job
    // that asked for nothing must not look like a job that asked for one-up.
    if let Some(pages) = job_options.pages_per_sheet {
        if pages > 1 {
            append_attr_integer(&mut out, "number-up", pages);
        }
    }
    // PWG 5100.7: the four margins travel as members of one media-col collection. The
    // collection is only written when at least one edge is set, so a job with no margin
    // choice carries no media-col and the device keeps its own.
    if sends_margins {
        append_margins_media_col(&mut out, job_options, media_size);
        diag.has_margins = true;
    }
    if append_optional_keyword(&mut out, "output-bin", &job_options.output_bin) {
        diag.has_output_bin = true;
    }
    if valid_job_password(&job_options.job_password) {
        append_attr_octets(&mut out, "job-password", job_options.job_password.as_bytes());
        append_attr_string(&mut out, TAG_KEYWORD, "job-password-encryption", "none");
        diag.has_job_password = true;
    }
    let hold = job_options.job_hold_until.trim();
    if valid_keyword_token(hold) && append_optional_keyword(&mut out, "job-hold-until", hold) {
        diag.has_job_hold_until = true;
    }
    // 6.27 finishing and collation. Both are job template attributes, and both are sent only when
    // the app asked for them: the engine does not hold a capability set here (capability
    // validation is deliberately not in the engine), so its whole duty is to carry the request
    // exactly and to say, in a note, what it could not carry. Nothing is defaulted, and no name
    // is ever substituted for another.
    let (finishing_enums, unmapped) = finishing_enums_for(&job_options.finishings);
    if !finishing_enums.is_empty() {
        append_finishings(&mut out, &finishing_enums);
        diag.has_finishings = true;
    }
    if !unmapped.is_empty() {
        diag.finishings_note = format!(
            "finishing name(s) {} have no RFC 8011 finishings enum in this app and were not sent; no substitute was chosen.",
            unmapped.join(", ")
        );
    }
    match multiple_document_handling(&job_options.collate) {
        Some(handling) => {
            append_attr_string(&mut out, TAG_KEYWORD, "multiple-document-handling", handling);
            diag.has_multiple_document_handling = true;
        }
        None => {
            let token = job_options.collate.trim();
            if !token.is_empty() {
                diag.collate_note = format!(
                    "collation word '{}' is not \"collated\" or \"uncollated\"; multiple-document-handling was omitted and the printer default applies.",
                    token
                );
            }
        }
    }

    // 34.26.b: PWG 5100.1 page delivery. Three keywords exist and this app asks for one of them; a
    // printer that did not advertise it does not get asked, because a delivery order a printer never
    // said it could do is a job whose pages may come out in an order nobody chose. The omission is a
    // note, not a silence - the same shape as the collation note above it.
    match page_delivery_keyword(&job_options.page_delivery) {
        Some(keyword) => {
            let advertised: Vec<String> = job_options
                .page_delivery_supported
                .iter()
                .map(|value| value.trim().to_lowercase())
                .filter(|value| !value.is_empty())
                .collect();
            if advertised.iter().any(|value| value == keyword) {
                append_attr_string(&mut out, TAG_KEYWORD, "page-delivery", keyword);
                diag.has_page_delivery = true;
            } else {
                diag.page_delivery_note = format!(
                    "page delivery '{}' was not sent: the printer did not advertise it in page-delivery-supported (it reported {}); nothing was substituted.",
                    keyword,
                    if advertised.is_empty() {
                        "nothing".to_string()
                    } else {
                        advertised.join(", ")
                    }
                );
            }
        }
        None => {
            let token = job_options.page_delivery.trim();
            if !token.is_empty() {
                diag.page_delivery_note = format!(
                    "page delivery word '{}' is not \"standard\", \"reverse-order\" or \"same-order-reverse\"; page-delivery was omitted and the printer default applies.",
                    token
                );
            }
        }
    }

    out.push(TAG_END_OF_ATTRIBUTES);
    out.extend_from_slice(document);
    (out, diag)
}

/// PWG 5100.1 page delivery: the three keywords, and nothing else. A word this app cannot map is
/// not guessed at - the caller reports it instead, because the wrong order here is a reprint.
fn page_delivery_keyword(token: &str) -> Option<&'static str> {
    match token.trim().to_lowercase().as_str() {
        "standard" => Some("standard"),
        "reverse-order" => Some("reverse-order"),
        "same-order-reverse" => Some("same-order-reverse"),
        _ => None,
    }
}

/// PIN rules: 1..=255 printable ASCII bytes. Anything else is not sent (never truncated or
/// altered), so a job is never released with a different PIN than the user typed.
fn valid_job_password(pin: &str) -> bool {
    !pin.is_empty() && pin.len() <= 255 && pin.bytes().all(|b| (0x20..=0x7E).contains(&b))
}

/// Secure print must fail closed. A job that carries a PIN or a hold keyword is
/// never sent unless both can be honoured exactly: an unusable PIN or hold value
/// would otherwise print the job openly on the tray, a PIN over plain `ipp://`
/// is readable on the network, and with an unpinned self-signed certificate the
/// PIN could go to a man in the middle. Returns (error code, reason).
fn validate_secure_print_options(
    options: &IppJobOptions,
    scheme: &str,
    allow_self_signed_tls: bool,
    pin_present: bool,
) -> Result<(), (&'static str, String)> {
    // The app said this job must wait for a PIN, and no PIN arrived. Sending it would print it
    // openly on the tray, which is the one outcome secure print exists to prevent, so the job is
    // refused here rather than downgraded. This is the belt to the Kotlin side's braces: that path
    // already refuses a secure job whose credentials are gone, and this one refuses it again at the
    // engine, where every transport decision is finally made.
    if options.secure_print_requested && options.job_password.is_empty() {
        return Err((
            "SECURE_PRINT_PIN_MISSING",
            "This job was set to wait for a PIN at the printer, but no PIN reached the print engine, so the job was not sent. Print it again from the app to enter the PIN.".to_string(),
        ));
    }
    if !options.job_password.is_empty() {
        if !valid_job_password(&options.job_password) {
            return Err((
                "INVALID_JOB_PASSWORD",
                "The secure print PIN cannot be sent unchanged (1 to 255 printable ASCII characters). The job was not sent.".to_string(),
            ));
        }
        if scheme != "https" {
            return Err((
                "SECURE_PRINT_REQUIRES_IPPS",
                "Secure print needs an encrypted IPPS connection; the PIN is not sent over plain ipp://. The job was not sent.".to_string(),
            ));
        }
        if allow_self_signed_tls && !pin_present {
            return Err((
                "TLS_PIN_REQUIRED_FOR_SECURE_PRINT",
                "Secure print needs a trusted printer certificate. Trust the printer's certificate first. The job was not sent.".to_string(),
            ));
        }
    }
    let hold = options.job_hold_until.trim();
    if !hold.is_empty() && !valid_keyword_token(hold) {
        return Err((
            "INVALID_JOB_HOLD_UNTIL",
            "The job-hold-until value is not a valid keyword, so the job would print immediately instead of being held. The job was not sent.".to_string(),
        ));
    }
    Ok(())
}

/// 43.2 / 43.5: an accounting id that cannot be sent exactly is refused, never cut short or
/// cleaned up, because a changed id books the job to a different account. Blank (after trim) means
/// "not sent" and is fine. The limit is 255 octets of UTF-8 and no control character, DEL included.
fn validate_accounting_options(options: &IppJobOptions) -> Result<(), (&'static str, String)> {
    for value in [&options.job_account_id, &options.job_accounting_user_id] {
        let trimmed = value.trim();
        if trimmed.len() > 255 || trimmed.chars().any(|c| c.is_control()) {
            return Err((
                "ACCOUNTING_FIELD_INVALID",
                "An accounting field is longer than 255 bytes or contains a control character, so the job was not sent.".to_string(),
            ));
        }
    }
    Ok(())
}

/// The three settings that used to have no host field. Each is checked before the job leaves,
/// because a margin the device cannot print to, a finishing value this engine cannot name, or
/// a bin the device does not have would all print something other than what the user chose.
fn validate_job_setting_options(options: &IppJobOptions) -> Result<(), (&'static str, String)> {
    let sends_margins = options.margin_top.is_some()
        || options.margin_bottom.is_some()
        || options.margin_left.is_some()
        || options.margin_right.is_some();
    let media_size = options
        .media_width_mm
        .zip(options.media_height_mm)
        .filter(|(width, height)| *width > 0 && *height > 0);
    if sends_margins && !options.media.trim().is_empty() && media_size.is_none() {
        return Err((
            "MARGIN_NEEDS_MEDIA_SIZE",
            format!(
                "A margin and the paper '{}' were both chosen, but the paper's size did not reach the print engine. IPP does not allow the paper keyword and media-col on the same job, so the paper has to travel as media-size inside media-col and the app must send the chosen size. The job was not sent.",
                options.media.trim()
            ),
        ));
    }
    for (edge, value) in [
        ("top", options.margin_top),
        ("bottom", options.margin_bottom),
        ("left", options.margin_left),
        ("right", options.margin_right),
    ] {
        let Some(margin) = value else { continue };
        if margin < 0 {
            return Err((
                "MARGIN_INVALID",
                format!("The {edge} margin is negative, which is not a margin. The job was not sent."),
            ));
        }
        if margin > MAX_SENDABLE_MARGIN {
            return Err((
                "MARGIN_INVALID",
                format!(
                    "The {edge} margin is {:.2} mm, larger than the longest edge of any paper this app offers ({:.2} mm, A0). The job was not sent.",
                    margin as f64 / 100.0,
                    MAX_SENDABLE_MARGIN as f64 / 100.0
                ),
            ));
        }
    }
    // PWG 5100.7 types output-bin as "type2 keyword | name(MAX)": a device may name its bins in
    // a name rather than a keyword, so a name is accepted. What is refused is a value that could
    // not be either - a control character, a leading or trailing space, or an empty-looking one.
    let bin = options.output_bin.trim();
    if !bin.is_empty()
        && !(valid_keyword_token(bin)
            || (bin.len() <= 255 && bin.bytes().all(|b| (0x20..=0x7E).contains(&b))))
    {
        return Err((
            "OUTPUT_BIN_INVALID",
            "The chosen output bin is neither a keyword nor a name the printer can take, so the job was not sent. Choose a bin from the list the printer reported.".to_string(),
        ));
    }
    Ok(())
}

/// The largest margin this app will send, in hundredths of a millimetre: A0's long edge,
/// 1189 mm. A margin larger than the longest edge of the largest sheet the app offers cannot be
/// a margin on any of them, so it is a typing error, and sending it would print a blank page.
const MAX_SENDABLE_MARGIN: i64 = 118_900;

/// Keyword syntax guard for values we pass through (lowercase letters, digits, '-').
fn valid_keyword_token(token: &str) -> bool {
    !token.is_empty()
        && token.len() <= 255
        && token
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'.' || b == b'_')
}

fn append_attr_octets(out: &mut Vec<u8>, name: &str, value: &[u8]) {
    out.push(TAG_OCTET_STRING);
    write_u16(out, name.len() as u16);
    out.extend_from_slice(name.as_bytes());
    write_u16(out, value.len() as u16);
    out.extend_from_slice(value);
}

/// `orientation-requested` enum values, as the IANA IPP registry defines them
/// (`orientation-requested,3,portrait` and `orientation-requested,4,landscape`,
/// both `[RFC 8011]`): 3 = portrait, 4 = landscape, 5 = reverse-landscape,
/// 6 = reverse-portrait. Only the two the UI can name are claimed. Empty/AUTO
/// and any other token return None so the attribute is omitted and the printer
/// default applies.
///
/// This mapping was inverted until now - portrait was sent as 4 and landscape as
/// 3 - and the wire test asserted the inverted values, so nothing caught it. A
/// rotation is a visible defect on every job that carries an orientation.
fn orientation_requested_enum(token: &str) -> Option<i32> {
    match token.trim().to_ascii_lowercase().as_str() {
        "portrait" => Some(3),
        "landscape" => Some(4),
        _ => None,
    }
}

fn sanitize_job_name(raw: &str) -> &str {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        "TolbaPrint Job"
    } else {
        trimmed
    }
}

fn sanitize_mime_type(raw: &str) -> &str {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        "application/octet-stream"
    } else {
        trimmed
    }
}

fn append_attr_string(out: &mut Vec<u8>, value_tag: u8, name: &str, value: &str) {
    out.push(value_tag);
    write_u16(out, name.len() as u16);
    out.extend_from_slice(name.as_bytes());
    write_u16(out, value.len() as u16);
    out.extend_from_slice(value.as_bytes());
}

fn append_additional_attr_value(out: &mut Vec<u8>, value_tag: u8, value: &str) {
    out.push(value_tag);
    write_u16(out, 0);
    write_u16(out, value.len() as u16);
    out.extend_from_slice(value.as_bytes());
}

fn append_attr_integer(out: &mut Vec<u8>, name: &str, value: i32) {
    out.push(TAG_INTEGER);
    write_u16(out, name.len() as u16);
    out.extend_from_slice(name.as_bytes());
    write_u16(out, 4);
    out.extend_from_slice(&value.to_be_bytes());
}

/// 6.27: this app's finishing names to RFC 8011 5.2.6 enums, plus the names it could not map.
/// The names are matched case-insensitively and de-duplicated, so asking twice for a staple is
/// one enum on the wire rather than a set the printer has to make sense of.
fn finishing_enums_for(tokens: &[String]) -> (Vec<i32>, Vec<String>) {
    let mut enums: Vec<i32> = Vec::new();
    let mut unmapped: Vec<String> = Vec::new();
    for token in tokens {
        let name = token.trim().to_ascii_lowercase();
        if name.is_empty() {
            continue;
        }
        let option = match name.as_str() {
            "staple" => Some(crate::capabilities::models::FinishingOption::Staple),
            "punch" => Some(crate::capabilities::models::FinishingOption::Punch),
            "bind" => Some(crate::capabilities::models::FinishingOption::Bind),
            "saddle-stitch" => Some(crate::capabilities::models::FinishingOption::SaddleStitch),
            "edge-stitch" => Some(crate::capabilities::models::FinishingOption::EdgeStitch),
            "fold" => Some(crate::capabilities::models::FinishingOption::Fold),
            "trim" => Some(crate::capabilities::models::FinishingOption::Trim),
            "booklet" => Some(crate::capabilities::models::FinishingOption::Booklet),
            _ => None,
        };
        match option {
            Some(option) => {
                let value = crate::capabilities::models::finishing_wire_enum(&option);
                if !enums.contains(&value) {
                    enums.push(value);
                }
            }
            None => {
                if !unmapped.contains(&name) {
                    unmapped.push(name);
                }
            }
        }
    }
    (enums, unmapped)
}

/// RFC 8011 3.1.5: a 1setOf attribute names itself once and then carries each further value with
/// an empty name. `finishings` is a 1setOf enum, so the tag is 0x23 on every value.
fn append_finishings(out: &mut Vec<u8>, enums: &[i32]) {
    for (index, value) in enums.iter().enumerate() {
        if index == 0 {
            append_attr_enum(out, "finishings", *value);
        } else {
            append_additional_attr_enum_value(out, *value);
        }
    }
}

fn append_additional_attr_enum_value(out: &mut Vec<u8>, value: i32) {
    out.push(TAG_ENUM);
    write_u16(out, 0);
    write_u16(out, 4);
    out.extend_from_slice(&value.to_be_bytes());
}

/// 6.27: collation as the RFC 8011 5.2.4 `multiple-document-handling` keyword. Empty says
/// nothing about collation; a word that is not one of the two is not guessed at.
fn multiple_document_handling(token: &str) -> Option<&'static str> {
    match token.trim().to_ascii_lowercase().as_str() {
        "collated" => Some("separate-documents-collated-copies"),
        "uncollated" => Some("separate-documents-uncollated-copies"),
        _ => None,
    }
}

/// RFC 8010 3.5.3: a boolean value is one octet, 0x00 false and 0x01 true.
fn append_attr_boolean(out: &mut Vec<u8>, name: &str, value: bool) {
    out.push(TAG_BOOLEAN);
    write_u16(out, name.len() as u16);
    out.extend_from_slice(name.as_bytes());
    write_u16(out, 1);
    out.push(if value { 0x01 } else { 0x00 });
}

fn append_attr_enum(out: &mut Vec<u8>, name: &str, value: i32) {
    out.push(TAG_ENUM);
    write_u16(out, name.len() as u16);
    out.extend_from_slice(name.as_bytes());
    write_u16(out, 4);
    out.extend_from_slice(&value.to_be_bytes());
}

/// Sends an accounting id as a nameWithoutLanguage operation attribute. Whitespace-only
/// and empty values are not sent at all; anything else is sent without its edge whitespace and
/// otherwise unchanged, because the id is a key rather than display text.
fn append_accounting_name(out: &mut Vec<u8>, name: &str, value: &str) -> bool {
    let value = value.trim();
    if value.is_empty() {
        return false;
    }
    append_attr_string(out, TAG_NAME_WITHOUT_LANGUAGE, name, value);
    true
}

fn append_optional_keyword(out: &mut Vec<u8>, name: &str, value: &str) -> bool {
    let token = value.trim();
    if token.is_empty() {
        return false;
    }
    append_attr_string(out, TAG_KEYWORD, name, token);
    true
}

/// PWG 5100.7 media-col margins. RFC 8010 encodes a collection as begCollection (0x34) with
/// the attribute name, then one memberAttrName (0x4A) carrying the member's name, then the
/// member's own value attribute with an empty name, and endCollection (0x37). Nothing is
/// written when no edge is set: an empty collection would be a margin statement the user
/// never made.
fn append_margins_media_col(
    out: &mut Vec<u8>,
    options: &IppJobOptions,
    media_size: Option<(i32, i32)>,
) -> bool {
    let members = [
        ("media-top-margin", options.margin_top),
        ("media-bottom-margin", options.margin_bottom),
        ("media-left-margin", options.margin_left),
        ("media-right-margin", options.margin_right),
    ];
    if members.iter().all(|(_, value)| value.is_none()) {
        return false;
    }
    out.push(TAG_BEG_COLLECTION);
    write_u16(out, "media-col".len() as u16);
    out.extend_from_slice(b"media-col");
    write_u16(out, 0);
    // The paper, when its size is known: a nested media-size collection in hundredths of a
    // millimetre, which is the only place the size can travel once media-col is present.
    if let Some((width_mm, height_mm)) = media_size {
        out.push(TAG_MEMBER_ATTR_NAME);
        write_u16(out, 0);
        write_u16(out, "media-size".len() as u16);
        out.extend_from_slice(b"media-size");
        out.push(TAG_BEG_COLLECTION);
        write_u16(out, 0);
        write_u16(out, 0);
        for (name, value) in [
            ("x-dimension", width_mm.saturating_mul(100)),
            ("y-dimension", height_mm.saturating_mul(100)),
        ] {
            out.push(TAG_MEMBER_ATTR_NAME);
            write_u16(out, 0);
            write_u16(out, name.len() as u16);
            out.extend_from_slice(name.as_bytes());
            append_attr_integer(out, "", value);
        }
        out.push(TAG_END_COLLECTION);
        write_u16(out, 0);
        write_u16(out, 0);
    }
    for (name, value) in members {
        let Some(value) = value else { continue };
        out.push(TAG_MEMBER_ATTR_NAME);
        write_u16(out, 0);
        write_u16(out, name.len() as u16);
        out.extend_from_slice(name.as_bytes());
        append_attr_integer(out, "", value as i32);
    }
    out.push(TAG_END_COLLECTION);
    write_u16(out, 0);
    write_u16(out, 0);
    true
}

fn append_optional_page_range(out: &mut Vec<u8>, page_range: &str) -> bool {
    let ranges = parse_page_ranges(page_range);
    if ranges.is_empty() {
        return false;
    }
    for (index, (start, end)) in ranges.iter().enumerate() {
        append_page_range_value(
            out,
            if index == 0 {
                Some("page-ranges")
            } else {
                None
            },
            *start,
            *end,
        );
    }
    true
}

fn parse_page_ranges(page_range: &str) -> Vec<(i32, i32)> {
    let token = page_range.trim();
    if token.is_empty() || token.eq_ignore_ascii_case("all") {
        return Vec::new();
    }
    let mut parsed = Vec::new();
    for segment in token.split(',').map(|v| v.trim()).filter(|v| !v.is_empty()) {
        let (start, end) = if let Some((start_raw, end_raw)) = segment.split_once('-') {
            let start = start_raw.trim().parse::<i32>().ok();
            let end = end_raw.trim().parse::<i32>().ok();
            match (start, end) {
                (Some(s), Some(e)) => (s, e),
                _ => return Vec::new(),
            }
        } else {
            match segment.parse::<i32>() {
                Ok(single) => (single, single),
                Err(_) => return Vec::new(),
            }
        };
        if start <= 0 || end < start {
            return Vec::new();
        }
        parsed.push((start, end));
    }
    parsed
}

fn append_page_range_value(out: &mut Vec<u8>, name: Option<&str>, start: i32, end: i32) {
    out.push(TAG_RANGE_OF_INTEGER);
    if let Some(attr_name) = name {
        write_u16(out, attr_name.len() as u16);
        out.extend_from_slice(attr_name.as_bytes());
    } else {
        write_u16(out, 0);
    }
    write_u16(out, 8);
    out.extend_from_slice(&start.to_be_bytes());
    out.extend_from_slice(&end.to_be_bytes());
}

fn write_u16(out: &mut Vec<u8>, value: u16) {
    out.extend_from_slice(&value.to_be_bytes());
}

fn write_u32(out: &mut Vec<u8>, value: u32) {
    out.extend_from_slice(&value.to_be_bytes());
}

/// Spec 42: replaces the old accept-anything verifier. The chain is NOT
/// validated (self-signed printers), but the leaf certificate is pinned by
/// SHA-256: with a stored pin any other certificate is rejected; with no pin
/// (first use) the presented fingerprint is recorded in `seen` and accepted
/// once so the app can ask the user to trust and persist it. Handshake
/// signatures ARE verified, so a MITM replaying the real certificate without
/// its private key still fails.
#[derive(Debug)]
struct PinnedCertVerifier {
    key: String,
    expected: Option<String>,
}

impl rustls::client::danger::ServerCertVerifier for PinnedCertVerifier {
    fn verify_server_cert(
        &self,
        end_entity: &rustls::pki_types::CertificateDer<'_>,
        _intermediates: &[rustls::pki_types::CertificateDer<'_>],
        _server_name: &rustls::pki_types::ServerName<'_>,
        _ocsp_response: &[u8],
        _now: rustls::pki_types::UnixTime,
    ) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        let seen = cert_sha256_hex(end_entity.as_ref());
        // Spec 41.4: a pinned or first-use self-signed certificate is still accepted past
        // its end date (printers ship expired ones), but the date is recorded so the app
        // can say "certificate expired" instead of showing a silent success.
        if let Ok(mut guard) = tls_map(&IPP_TLS_NOT_AFTER).lock() {
            match cert_not_after(end_entity.as_ref()) {
                Some(date) => {
                    guard.insert(self.key.clone(), date.to_rfc3339());
                }
                None => {
                    guard.remove(&self.key);
                }
            }
        }
        if let Ok(mut guard) = tls_map(&IPP_TLS_SEEN).lock() {
            guard.insert(self.key.clone(), seen.clone());
        }
        match &self.expected {
            Some(pin) if *pin != seen => {
                if let Ok(mut guard) = tls_map(&IPP_TLS_MISMATCH).lock() {
                    guard.insert(self.key.clone(), format!("{pin}|{seen}"));
                }
                Err(rustls::Error::General(format!(
                    "{TLS_PIN_MISMATCH_CODE}: TLS certificate fingerprint mismatch (pinned {pin}, presented {seen})"
                )))
            }
            _ => {
                if let Ok(mut guard) = tls_map(&IPP_TLS_MISMATCH).lock() {
                    guard.remove(&self.key);
                }
                Ok(rustls::client::danger::ServerCertVerified::assertion())
            }
        }
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &rustls::pki_types::CertificateDer<'_>,
        dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls12_signature(
            message,
            cert,
            dss,
            &rustls::crypto::ring::default_provider().signature_verification_algorithms,
        )
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &rustls::pki_types::CertificateDer<'_>,
        dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls13_signature(
            message,
            cert,
            dss,
            &rustls::crypto::ring::default_provider().signature_verification_algorithms,
        )
    }

    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        rustls::crypto::ring::default_provider()
            .signature_verification_algorithms
            .supported_schemes()
    }
}

fn send_http_ipp(
    endpoint: &NormalizedEndpoint,
    body: &[u8],
    timeout_ms: i32,
    allow_self_signed_tls: bool,
    carries_document: bool,
    trace_request_id: &str,
) -> Result<HttpIppResponse, HttpSendError> {
    let timeout = Duration::from_millis(timeout_ms.max(900) as u64);
    let addr_text = format!("{}:{}", endpoint.host, endpoint.port);
    let addrs: Vec<_> = addr_text
        .to_socket_addrs()
        .map_err(|e| HttpSendError {
            stage: HttpSendStage::Connect,
            message: format!("DNS/endpoint resolution failed: {e}"),
        })?
        .collect();
    if addrs.is_empty() {
        return Err(HttpSendError {
            stage: HttpSendStage::Connect,
            message: "No resolved addresses for endpoint.".to_string(),
        });
    }

    let mut stream_opt = None;
    let mut last_error = String::new();
    for addr in addrs {
        match TcpStream::connect_timeout(&addr, timeout) {
            Ok(stream) => {
                stream_opt = Some(stream);
                break;
            }
            Err(error) => {
                last_error = error.to_string();
            }
        }
    }
    let stream = match stream_opt {
        Some(stream) => stream,
        None => {
            return Err(HttpSendError {
                stage: HttpSendStage::Connect,
                message: format!("TCP connect failed: {last_error}"),
            })
        }
    };
    stream
        .set_read_timeout(Some(timeout))
        .map_err(|e| HttpSendError {
            stage: HttpSendStage::Connect,
            message: format!("Read-timeout setup failed: {e}"),
        })?;
    stream
        .set_write_timeout(Some(timeout))
        .map_err(|e| HttpSendError {
            stage: HttpSendStage::Connect,
            message: format!("Write-timeout setup failed: {e}"),
        })?;

    let host_header = if endpoint.port == 80 || endpoint.port == 443 {
        endpoint.host.clone()
    } else {
        format!("{}:{}", endpoint.host, endpoint.port)
    };

    let may_send_credentials = credentials_may_be_sent(
        &endpoint.scheme,
        allow_self_signed_tls,
        &endpoint.host,
        endpoint.port as i32,
    );
    let auth_header = if may_send_credentials {
        lookup_ipp_credentials(&endpoint.host, endpoint.port as i32)
            .map(|(user, password)| basic_auth_header(&user, &password))
            .unwrap_or_default()
    } else {
        String::new()
    };
    if !auth_header.is_empty() {
        rust_trace(trace_request_id, "HTTP Basic credentials attached (value not logged).");
    } else if !may_send_credentials {
        rust_trace(
            trace_request_id,
            if endpoint.scheme == "https" {
                "HTTP Basic credentials withheld: the TLS certificate is not pinned yet."
            } else {
                "HTTP Basic credentials withheld: the connection is not encrypted."
            },
        );
    }
    let request_header = format!(
        "POST {} HTTP/1.1\r\nHost: {}\r\nUser-Agent: TolbaPrintRust/4A\r\nAccept: application/ipp\r\nContent-Type: application/ipp\r\nConnection: close\r\n{}Content-Length: {}\r\n\r\n",
        endpoint.path,
        host_header,
        auth_header,
        body.len()
    );

    let mut raw = Vec::new();
    // Per-read timeouts alone let a printer that trickles bytes hold the call
    // open indefinitely. The deadline is checked between reads, so the worst
    // case is about three times the per-call timeout.
    let response_deadline = Instant::now() + timeout.saturating_mul(2);

    if endpoint.scheme == "https" {
        rust_trace(trace_request_id, "TLS handshake starting...");

        let builder = rustls::ClientConfig::builder_with_provider(Arc::new(
            rustls::crypto::ring::default_provider(),
        ))
        .with_safe_default_protocol_versions()
        .unwrap();

        let stored_pin = lookup_tls_pin(&endpoint.host, endpoint.port as i32);
        let config = if allow_self_signed_tls {
            let pin = stored_pin.clone();
            rust_trace(
                trace_request_id,
                if pin.is_some() {
                    "TLS self-signed accepted ONLY if the certificate matches the pinned SHA-256 fingerprint."
                } else {
                    "TLS self-signed first use (TOFU): fingerprint recorded for the user to trust."
                },
            );
            builder
                .dangerous()
                .with_custom_certificate_verifier(Arc::new(PinnedCertVerifier {
                    key: credential_key(&endpoint.host, endpoint.port as i32),
                    expected: pin,
                }))
                .with_no_client_auth()
        } else {
            let mut roots = rustls::RootCertStore::empty();
            roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
            builder
                .with_root_certificates(roots)
                .with_no_client_auth()
        };

        let server_name = rustls::pki_types::ServerName::try_from(endpoint.host.as_str())
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::Connect,
                message: format!("Invalid DNS name: {e}"),
            })?
            .to_owned();

        let mut conn = rustls::ClientConnection::new(Arc::new(config), server_name)
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::Connect,
                message: format!("TLS connection creation failed: {e}"),
            })?;

        let mut tcp_stream = stream;
        // The handshake is driven here rather than on the first write, so the certificate has been
        // seen - and pinned, or not - before a single byte of the request can leave.
        conn.complete_io(&mut tcp_stream).map_err(|e| HttpSendError {
            stage: HttpSendStage::TlsCertificate,
            message: format!("TLS handshake failed: {e}"),
        })?;
        if document_needs_a_trusted_certificate(
            carries_document,
            allow_self_signed_tls,
            stored_pin.is_some(),
        ) {
            let seen = last_seen_tls_fingerprint(&endpoint.host, endpoint.port as i32);
            return Err(certificate_not_trusted_error(&seen));
        }
        let mut tls_stream = rustls::Stream::new(&mut conn, &mut tcp_stream);

        rust_trace(trace_request_id, "TLS stream established.");

        tls_stream
            .write_all(request_header.as_bytes())
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::WriteHeader,
                message: format!("HTTP header write failed (TLS): {e}"),
            })?;
        tls_stream
            .write_all(body)
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::WriteBody,
                message: format!("IPP payload write failed (TLS): {e}"),
            })?;
        tls_stream
            .flush()
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::WriteBody,
                message: format!("Flush failed (TLS): {e}"),
            })?;

        read_response_bounded(&mut tls_stream, &mut raw, response_deadline, MAX_IPP_RESPONSE_BYTES)
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::ReadResponse,
                message: format!("HTTP response read failed (TLS): {e}"),
            })?;
    } else {
        let mut tcp_stream = stream;
        tcp_stream
            .write_all(request_header.as_bytes())
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::WriteHeader,
                message: format!("HTTP header write failed: {e}"),
            })?;
        tcp_stream
            .write_all(body)
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::WriteBody,
                message: format!("IPP payload write failed: {e}"),
            })?;
        tcp_stream
            .flush()
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::WriteBody,
                message: format!("Flush failed: {e}"),
            })?;

        read_response_bounded(&mut tcp_stream, &mut raw, response_deadline, MAX_IPP_RESPONSE_BYTES)
            .map_err(|e| HttpSendError {
                stage: HttpSendStage::ReadResponse,
                message: format!("HTTP response read failed: {e}"),
            })?;
    }

    parse_http_ipp_response(&raw).map_err(|e| HttpSendError {
        stage: HttpSendStage::ReadResponse,
        message: e,
    })
}

/// Upper bound for one IPP/HTTP response. Real responses are a few KB; this only
/// stops a misbehaving peer from filling memory.
const MAX_IPP_RESPONSE_BYTES: usize = 4 * 1024 * 1024;

/// Reads one HTTP/IPP response: framed by `Content-Length` when the header carries one, chunked
/// responses read to the end of the connection, and anything else read to EOF. Fails once
/// `deadline` has passed or the response would exceed `max_bytes`.
///
/// Three things here are load-bearing and each has a case in `read_bound_tests`:
///   - A complete body ends the read. A device that answers and then holds the connection open is
///     not waited on, which is also what keeps a keep-alive peer from costing the whole timeout.
///   - A peer that closes without a TLS `close_notify` reports `UnexpectedEof`. The bytes that
///     arrived are the answer; treating a clean shutdown as a failure is what made every request
///     to such a device fail although the answer had arrived.
///   - A body short of its `Content-Length` keeps the bytes that arrived. The read cannot tell a
///     short body from a slow peer until the connection ends, so the shortfall is judged where the
///     body is decoded: a body that does not decode leaves the job's fate unknown, which is what the
///     caller reports. Failing the read instead would report the printer as `Limited`, a claim about
///     its capabilities that a short answer does not support.
fn read_response_bounded<R: Read>(
    reader: &mut R,
    raw: &mut Vec<u8>,
    deadline: Instant,
    max_bytes: usize,
) -> io::Result<()> {
    let mut chunk = [0u8; 8192];
    loop {
        if Instant::now() >= deadline {
            return Err(io::Error::new(
                io::ErrorKind::TimedOut,
                "overall response deadline exceeded",
            ));
        }
        match reader.read(&mut chunk) {
            Ok(0) => return Ok(()),
            Ok(n) => {
                if raw.len() + n > max_bytes {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        "response exceeds size limit",
                    ));
                }
                raw.extend_from_slice(&chunk[..n]);
                if response_is_complete(raw) {
                    return Ok(());
                }
            }
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            // The peer closed without a TLS close_notify, or the connection dropped after the
            // answer. What arrived is what the device said; the length check decides whether it is
            // whole. Every other reader error, including the socket's own timeout, is unchanged.
            Err(e) if e.kind() == io::ErrorKind::UnexpectedEof => return Ok(()),
            Err(e) => return Err(e),
        }
    }
}

/// True once the header terminator and the whole body named by `Content-Length` are in `raw`.
///
/// A chunked or length-less response cannot be framed from the header alone, so it returns false
/// and the caller keeps reading to the end of the connection, which is what those responses need.
fn response_is_complete(raw: &[u8]) -> bool {
    let Some(split) = raw.windows(4).position(|window| window == b"\r\n\r\n") else {
        return false;
    };
    let header = String::from_utf8_lossy(&raw[..split]).to_ascii_lowercase();
    if header.contains("transfer-encoding:") && header.contains("chunked") {
        return false;
    }
    for line in header.split("\r\n") {
        if let Some(value) = line.strip_prefix("content-length:") {
            return match value.trim().parse::<usize>() {
                Ok(len) => raw.len() >= split + 4 + len,
                Err(_) => false,
            };
        }
    }
    false
}

#[cfg(test)]
mod certificate_trust_tests {
    use super::*;

    /// 42.1: a certificate that was never trusted and a printer that cannot be reached are different
    /// sentences with different next steps, so they must not share a stage. The refusal also has to
    /// carry the code, the fingerprint the screen shows, and both ways out.
    #[test]
    fn row42_1_a_certificate_refusal_is_not_an_unreachable_printer() {
        let refusal = certificate_not_trusted_error("ab12cd34");
        assert!(
            matches!(refusal.stage, HttpSendStage::TlsCertificate),
            "a certificate refusal has its own stage"
        );
        assert_ne!(
            format!("{:?}", refusal.stage),
            format!("{:?}", HttpSendStage::Connect),
            "a certificate refusal must not be reported as a connection failure"
        );
        assert!(
            refusal
                .message
                .starts_with(PRINTER_CERTIFICATE_NOT_TRUSTED_CODE),
            "the refusal starts with its code, so the app keys on a code and not on wording: {}",
            refusal.message
        );
        assert!(
            refusal.message.contains("ab12cd34"),
            "the fingerprint is carried so the screen can show what to trust"
        );
        assert!(
            refusal.message.contains("another transport"),
            "both ways out are named: {}",
            refusal.message
        );
        assert!(
            !refusal.message.to_lowercase().contains("continue anyway"),
            "there is no continue-anyway path"
        );
        assert_eq!(
            refusal.message.matches("trusted yet").count(),
            1,
            "the sentence is one sentence, not a doubled line continuation: {}",
            refusal.message
        );
    }

    /// Nothing is uncertain before the request bytes left: a refused certificate printed nothing.
    #[test]
    fn row42_1_nothing_is_uncertain_before_the_request_left() {
        assert_eq!(send_outcome_for(HttpSendStage::Connect), "failed");
        assert_eq!(send_outcome_for(HttpSendStage::TlsCertificate), "failed");
        assert_eq!(send_outcome_for(HttpSendStage::WriteHeader), "failed");
        assert_eq!(send_outcome_for(HttpSendStage::WriteBody), "uncertain");
        assert_eq!(send_outcome_for(HttpSendStage::ReadResponse), "uncertain");
    }
}

#[cfg(test)]
mod read_bound_tests {
    use super::*;

    /// Yields one byte per read after a pause, like a printer that trickles.
    struct Trickle {
        remaining: usize,
        pause: Duration,
    }
    impl Read for Trickle {
        fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            if self.remaining == 0 {
                return Ok(0);
            }
            std::thread::sleep(self.pause);
            self.remaining -= 1;
            buf[0] = b'x';
            Ok(1)
        }
    }

    /// §51.13-adjacent print-path row: the opening bytes of a Print-Job request compared against a
    /// reference encoded by hand from the IPP specification, not produced by this crate.
    ///
    /// Source of every line of the reference, so a reader can see how much of it is independent:
    ///   version 1.1                    RFC 8010 §3.1.1, and the pair ipp_wire.rs already asserts
    ///   operation-id 0x0002            RFC 8011 §4.2.1, Print-Job
    ///   request-id 7                   the input to this test, not a value read from the app
    ///   group delimiter 0x01           RFC 8010 §3.1.2, operation attributes
    ///   attributes-charset utf-8       RFC 8011 §4.1.4, must be the first operation attribute
    ///   attributes-natural-language en RFC 8011 §4.1.4, must be the second
    ///   printer-uri                    RFC 8011 §4.2.1, required for Print-Job
    ///   group delimiter 0x02           RFC 8010 §3.1.2, job attributes
    ///   copies as a 4-byte integer     RFC 8010 §3.1.3 (0x21), RFC 8011 §5.2.2
    ///
    /// DERIVED, NOT INDEPENDENT: requesting-user-name "tolbaprint", job-name "doc.pdf" and
    /// document-format "application/pdf" are in the reference because this app emits them, not
    /// because the spec requires them. They are marked here so nobody counts this reference as
    /// proof of the attribute set. What it does prove independently is the framing: tag and length
    /// encoding, both group delimiters, the order of the two required charset attributes, and the
    /// printer-uri length being 29 rather than a truncated or padded one.
    #[test]
    fn the_request_head_matches_a_reference_encoded_from_the_spec() {
        // The version bytes come from a process-global registry keyed by the printer's host, and
        // other tests compiled into the same binary can change it: printer_sim_wire adopts 2.0 for
        // its simulator, and this module is compiled into that binary too. This test uses a host no
        // other test touches and pins its version, so the reference cannot depend on run order.
        super::version_registry()
            .lock()
            .unwrap()
            .insert(super::version_host_key(URI), [0x01, 0x01]);

        let options = super::IppJobOptions::default();
        const URI: &str = "ipp://10.91.1.7:631/ipp/print";
        let (request, _diag) = super::build_print_job_request(
            URI,
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );

        let expected: &[u8] = &[
        0x01, 0x01, 0x00, 0x02, 0x00, 0x00, 0x00, 0x07, 0x01, 0x47, 0x00, 0x12,
        0x61, 0x74, 0x74, 0x72, 0x69, 0x62, 0x75, 0x74, 0x65, 0x73, 0x2d, 0x63,
        0x68, 0x61, 0x72, 0x73, 0x65, 0x74, 0x00, 0x05, 0x75, 0x74, 0x66, 0x2d,
        0x38, 0x48, 0x00, 0x1b, 0x61, 0x74, 0x74, 0x72, 0x69, 0x62, 0x75, 0x74,
        0x65, 0x73, 0x2d, 0x6e, 0x61, 0x74, 0x75, 0x72, 0x61, 0x6c, 0x2d, 0x6c,
        0x61, 0x6e, 0x67, 0x75, 0x61, 0x67, 0x65, 0x00, 0x02, 0x65, 0x6e, 0x45,
        0x00, 0x0b, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x65, 0x72, 0x2d, 0x75, 0x72,
        0x69, 0x00, 0x1d, 0x69, 0x70, 0x70, 0x3a, 0x2f, 0x2f, 0x31, 0x30, 0x2e,
        0x39, 0x31, 0x2e, 0x31, 0x2e, 0x37, 0x3a, 0x36, 0x33, 0x31, 0x2f, 0x69,
        0x70, 0x70, 0x2f, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x42, 0x00, 0x14, 0x72,
        0x65, 0x71, 0x75, 0x65, 0x73, 0x74, 0x69, 0x6e, 0x67, 0x2d, 0x75, 0x73,
        0x65, 0x72, 0x2d, 0x6e, 0x61, 0x6d, 0x65, 0x00, 0x0a, 0x74, 0x6f, 0x6c,
        0x62, 0x61, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x42, 0x00, 0x08, 0x6a, 0x6f,
        0x62, 0x2d, 0x6e, 0x61, 0x6d, 0x65, 0x00, 0x07, 0x64, 0x6f, 0x63, 0x2e,
        0x70, 0x64, 0x66, 0x49, 0x00, 0x0f, 0x64, 0x6f, 0x63, 0x75, 0x6d, 0x65,
        0x6e, 0x74, 0x2d, 0x66, 0x6f, 0x72, 0x6d, 0x61, 0x74, 0x00, 0x0f, 0x61,
        0x70, 0x70, 0x6c, 0x69, 0x63, 0x61, 0x74, 0x69, 0x6f, 0x6e, 0x2f, 0x70,
        0x64, 0x66, 0x02, 0x21, 0x00, 0x06, 0x63, 0x6f, 0x70, 0x69, 0x65, 0x73,
        0x00, 0x04, 0x00, 0x00, 0x00, 0x01,
        ];

        assert!(
            request.starts_with(expected),
            "the request head is not the bytes the spec requires\n  expected {} bytes: {:02x?}\n  got:                  {:02x?}",
            expected.len(),
            expected,
            &request[..request.len().min(expected.len())]
        );

        // The document is appended verbatim after the attributes (ipp.rs, the
        // `out.extend_from_slice(document)` in this builder). Nothing compares it with the file it
        // came from; this pins only that the bytes handed in are the bytes that go out.
        assert!(request.ends_with(b"%PDF-1.7"), "the document bytes must be the tail of the request");
        super::version_registry()
            .lock()
            .unwrap()
            .remove(&super::version_host_key(URI));
    }

    #[test]
    fn bounded_read_returns_everything_for_a_normal_response() {
        let mut reader = io::Cursor::new(vec![7u8; 20000]);
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(5);
        read_response_bounded(&mut reader, &mut raw, deadline, 1 << 20).unwrap();
        assert_eq!(raw.len(), 20000);
    }

    #[test]
    fn bounded_read_stops_a_trickling_peer_at_the_deadline() {
        let mut reader = Trickle { remaining: 1000, pause: Duration::from_millis(20) };
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_millis(200);
        let started = Instant::now();
        let err = read_response_bounded(&mut reader, &mut raw, deadline, 1 << 20).unwrap_err();
        assert_eq!(err.kind(), io::ErrorKind::TimedOut);
        assert!(started.elapsed() < Duration::from_secs(2));
        assert!(raw.len() < 1000);
    }

    /// A peer that closes the TLS connection without close_notify reports UnexpectedEof. The bytes
    /// that arrived are the response, and a complete body is not a failure.
    #[test]
    fn a_complete_body_survives_a_missing_close_notify() {
        struct Closes {
            sent: bool,
        }
        impl Read for Closes {
            fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
                if self.sent {
                    return Err(io::Error::new(
                        io::ErrorKind::UnexpectedEof,
                        "peer closed connection without sending TLS close_notify",
                    ));
                }
                self.sent = true;
                let response = b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nabcd";
                buf[..response.len()].copy_from_slice(response);
                Ok(response.len())
            }
        }
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(5);
        read_response_bounded(&mut Closes { sent: false }, &mut raw, deadline, 1 << 20)
            .expect("a complete response followed by a missing close_notify is a success, not a failure");
        let parsed = parse_http_ipp_response(&raw).expect("the complete response must parse");
        assert_eq!(parsed.body, b"abcd");
    }

    /// The negative half of the same event: a missing close_notify with fewer bytes than the header
    /// promised leaves the job's fate unknown. The bytes that arrived are kept and the IPP decode
    /// fails on the short body, so the caller lands on `ReachableButUnconfirmed` rather than
    /// `Limited`: a short answer says nothing about the printer's capabilities. The end-to-end
    /// classification is covered by `truncated_response_does_not_panic_and_is_uncertain` in
    /// `tests/ipp_wire.rs`, which is the witness this case must not contradict.
    #[test]
    fn a_truncated_body_keeps_its_bytes_and_fails_the_decode() {
        struct Truncates {
            sent: bool,
        }
        impl Read for Truncates {
            fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
                if self.sent {
                    return Err(io::Error::new(
                        io::ErrorKind::UnexpectedEof,
                        "peer closed connection without sending TLS close_notify",
                    ));
                }
                self.sent = true;
                let response = b"HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nabcd";
                buf[..response.len()].copy_from_slice(response);
                Ok(response.len())
            }
        }
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(5);
        read_response_bounded(&mut Truncates { sent: false }, &mut raw, deadline, 1 << 20)
            .expect("a peer closing after a short body is not a read error");
        let parsed = parse_http_ipp_response(&raw)
            .expect("a short body is kept, not turned into an HTTP-level failure");
        assert_eq!(parsed.body, b"abcd", "the bytes that arrived must survive");
        assert!(
            parse_ipp_response(&parsed.body).is_err(),
            "four bytes of a longer IPP body must not decode"
        );
    }

    /// A device that answers and then holds the connection open must not be waited on: the body it
    /// promised has arrived, and the read ends there.
    #[test]
    fn a_complete_body_ends_the_read_without_waiting_for_eof() {
        struct HoldsOpen {
            sent: bool,
        }
        impl Read for HoldsOpen {
            fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
                if self.sent {
                    std::thread::sleep(Duration::from_secs(30));
                    return Err(io::Error::new(io::ErrorKind::WouldBlock, "still open"));
                }
                self.sent = true;
                let response = b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nabcd";
                buf[..response.len()].copy_from_slice(response);
                Ok(response.len())
            }
        }
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(10);
        let started = Instant::now();
        read_response_bounded(&mut HoldsOpen { sent: false }, &mut raw, deadline, 1 << 20)
            .expect("a complete body must end the read");
        assert!(
            started.elapsed() < Duration::from_secs(2),
            "the read waited for a peer that had already answered"
        );
    }

    /// No Content-Length and no chunking is still read to the end of the connection, as before.
    #[test]
    fn a_response_with_no_length_still_reads_to_eof() {
        let mut reader = io::Cursor::new(b"HTTP/1.1 200 OK\r\n\r\nbody-until-eof".to_vec());
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(5);
        read_response_bounded(&mut reader, &mut raw, deadline, 1 << 20).unwrap();
        let parsed = parse_http_ipp_response(&raw).expect("a response with no length must still parse");
        assert_eq!(parsed.body, b"body-until-eof");
    }

    #[test]
    fn bounded_read_rejects_a_response_over_the_size_limit() {
        let mut reader = io::Cursor::new(vec![1u8; 10000]);
        let mut raw = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(5);
        let err = read_response_bounded(&mut reader, &mut raw, deadline, 4096).unwrap_err();
        assert_eq!(err.kind(), io::ErrorKind::InvalidData);
        assert!(raw.len() <= 4096);
    }
}

fn parse_http_ipp_response(raw: &[u8]) -> Result<HttpIppResponse, String> {
    let split_index = raw
        .windows(4)
        .position(|w| w == b"\r\n\r\n")
        .ok_or_else(|| "Malformed HTTP response: missing header separator.".to_string())?;
    let header = &raw[..split_index];
    let mut body = raw[split_index + 4..].to_vec();
    let header_text = String::from_utf8_lossy(header);
    let mut lines = header_text.split("\r\n");
    let status_line = lines.next().unwrap_or_default().trim();
    let status_code = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|v| v.parse::<i32>().ok())
        .unwrap_or(0);

    let mut content_length: Option<usize> = None;
    let mut chunked = false;
    for line in lines {
        let lower = line.to_ascii_lowercase();
        if lower.starts_with("content-length:") {
            content_length = lower
                .split(':')
                .nth(1)
                .and_then(|v| v.trim().parse::<usize>().ok());
        } else if lower.starts_with("transfer-encoding:") && lower.contains("chunked") {
            chunked = true;
        }
    }

    if chunked {
        body = decode_chunked(&body)?;
    } else if let Some(len) = content_length {
        // A short body keeps every byte that arrived and goes on to the decode. Returning an error
        // here would leave `send_http_ipp` with no response to classify, and its caller's Err branch
        // reports the printer as `Limited` - a claim about the device rather than about the job. A
        // device that promised its declared length and sent less has told us nothing about its
        // capabilities; all that is known is that the job's fate is unknown, which is the decode's
        // answer to give.
        if body.len() >= len {
            body.truncate(len);
        }
    }

    Ok(HttpIppResponse {
        status_code,
        body,
        tcp_reachable: true,
    })
}

fn decode_chunked(source: &[u8]) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    let mut index = 0usize;
    while index < source.len() {
        let line_end = find_crlf(source, index)
            .ok_or_else(|| "Malformed chunked response: missing chunk-size CRLF.".to_string())?;
        let size_line = String::from_utf8_lossy(&source[index..line_end]).to_string();
        let size_hex = size_line.split(';').next().unwrap_or("").trim();
        let size = usize::from_str_radix(size_hex, 16)
            .map_err(|_| format!("Invalid chunk size: {size_hex}"))?;
        index = line_end + 2;
        if size == 0 {
            break;
        }
        if index + size > source.len() {
            return Err("Malformed chunked response: chunk exceeds payload.".to_string());
        }
        out.extend_from_slice(&source[index..index + size]);
        index += size;
        if index + 2 <= source.len() && &source[index..index + 2] == b"\r\n" {
            index += 2;
        }
    }
    Ok(out)
}

fn find_crlf(source: &[u8], from: usize) -> Option<usize> {
    source[from..]
        .windows(2)
        .position(|w| w == b"\r\n")
        .map(|pos| pos + from)
}

/// One entry per attribute value. A real printer sends hundreds of values for media-supported,
/// media-size-supported and job-creation-attributes-supported together; the old limit of 160 cut
/// the reply off mid-list and dropped whatever the printer happened to send last.
const MAX_PARSED_ATTRIBUTE_ENTRIES: usize = 1024;

fn parse_ipp_response(body: &[u8]) -> Result<ParsedIppResponse, String> {
    if body.len() < 8 {
        return Err("IPP payload is shorter than header.".to_string());
    }
    let status_code = u16::from_be_bytes([body[2], body[3]]);
    let request_id = u32::from_be_bytes([body[4], body[5], body[6], body[7]]);

    let mut index = 8usize;
    let mut attributes = Vec::new();
    let mut last_name = String::new();
    let mut current_group = "operation-attributes".to_string();
    let mut job_id = -1;
    let mut job_state = -1;
    let mut attributes_truncated = false;
    // Spec 31.3: media-ready is a keyword list, one entry per loaded size.
    let mut media_ready: Vec<String> = Vec::new();

    while index < body.len() {
        let tag = body[index];
        index += 1;

        if tag == TAG_END_OF_ATTRIBUTES {
            break;
        }
        if is_group_tag(tag) {
            current_group = group_tag_name(tag).to_string();
            last_name.clear();
            continue;
        }
        if index + 4 > body.len() {
            return Err("Truncated IPP attribute header.".to_string());
        }

        let name_len = u16::from_be_bytes([body[index], body[index + 1]]) as usize;
        index += 2;
        if index + name_len > body.len() {
            return Err("Truncated IPP attribute name.".to_string());
        }
        let parsed_name = String::from_utf8_lossy(&body[index..index + name_len]).to_string();
        index += name_len;

        // The name length was bounds-checked above; the value length that follows the name was
        // read unchecked, so a reply whose name ends at the end of the buffer indexed past the
        // slice and panicked the engine mid-send. Every neighbouring branch returns Err.
        if index + 2 > body.len() {
            return Err("Truncated IPP attribute value length.".to_string());
        }
        let value_len = u16::from_be_bytes([body[index], body[index + 1]]) as usize;
        index += 2;
        if index + value_len > body.len() {
            return Err("Truncated IPP attribute value.".to_string());
        }
        let value_bytes = &body[index..index + value_len];
        index += value_len;

        let name = if name_len == 0 {
            last_name.clone()
        } else {
            parsed_name
        };
        if !name.is_empty() {
            last_name = name.clone();
        }

        let value = decode_ipp_value(tag, value_bytes);
        // RFC 8011 5.3.7: job-state is an enum and job-id an integer. Read by tag, not by name:
        // a device that answers job-state as text ("completed") had the bytes of the word read as
        // an int32, which reported 1702126948 as the job's state. Integer is accepted for
        // job-state as well, because devices in the field send it that way.
        let numeric_tag = tag == TAG_INTEGER || tag == TAG_ENUM;
        if numeric_tag && name.eq_ignore_ascii_case("job-id") {
            job_id = parse_int(value_bytes).unwrap_or(job_id);
        }
        if numeric_tag && name.eq_ignore_ascii_case("job-state") {
            job_state = parse_int(value_bytes).unwrap_or(job_state);
        }
        if name.eq_ignore_ascii_case("media-ready") && !value.trim().is_empty() {
            media_ready.push(value.trim().to_string());
        }

        attributes.push(IppAttributeEntry {
            group: current_group.clone(),
            name: if name.is_empty() {
                "(unnamed)".to_string()
            } else {
                name
            },
            value,
            value_tag: format!("0x{tag:02X}"),
        });

        if attributes.len() > MAX_PARSED_ATTRIBUTE_ENTRIES {
            attributes_truncated = true;
            break;
        }
    }

    Ok(ParsedIppResponse {
        media_col_ready: parse_media_col_ready(body),
        media_ready,
        status_code,
        request_id,
        attributes,
        attributes_truncated,
        job_id,
        job_state,
    })
}

/// Walks the attribute stream for `media-col-ready` collections (RFC 8010 begCollection 0x34, memberAttrName
/// 0x4A, endCollection 0x37) and reads each tray's `media-source` and `media-weight-metric`. The flat attribute
/// list cannot carry collection members, so this is a second pass over the same bytes. Truncated or odd input
/// ends the walk and returns what was read so far.
fn parse_media_col_ready(body: &[u8]) -> Vec<MediaColEntry> {
    let mut out = Vec::new();
    if body.len() < 8 {
        return out;
    }
    let mut i = 8usize;
    let mut cur_attr = String::new();
    let mut depth = 0usize;
    let mut target = false;
    let mut member = String::new();
    let mut entry = MediaColEntry::default();
    while i < body.len() {
        let tag = body[i];
        i += 1;
        if tag == TAG_END_OF_ATTRIBUTES {
            break;
        }
        if is_group_tag(tag) {
            cur_attr.clear();
            continue;
        }
        if i + 2 > body.len() {
            break;
        }
        let name_len = u16::from_be_bytes([body[i], body[i + 1]]) as usize;
        i += 2;
        if i + name_len + 2 > body.len() {
            break;
        }
        if name_len > 0 {
            cur_attr = String::from_utf8_lossy(&body[i..i + name_len]).to_string();
        }
        i += name_len;
        let value_len = u16::from_be_bytes([body[i], body[i + 1]]) as usize;
        i += 2;
        if i + value_len > body.len() {
            break;
        }
        let value = &body[i..i + value_len];
        i += value_len;
        if tag == 0x34 {
            if depth == 0 {
                target = cur_attr == "media-col-ready";
                if target {
                    entry = MediaColEntry::default();
                }
            }
            depth += 1;
        } else if tag == 0x37 {
            if depth > 0 {
                depth -= 1;
                if depth == 0 && target {
                    out.push(std::mem::take(&mut entry));
                    target = false;
                }
            }
        } else if tag == 0x4A {
            member = String::from_utf8_lossy(value).to_string();
        } else if target && depth == 1 {
            if member == "media-source" && tag == TAG_KEYWORD {
                entry.media_source = String::from_utf8_lossy(value).trim().to_string();
            } else if member == "media-weight-metric" && tag == TAG_INTEGER {
                entry.media_weight_gsm = parse_int(value).filter(|w| *w > 0);
            }
        }
    }
    out
}

fn is_group_tag(tag: u8) -> bool {
    matches!(
        tag,
        TAG_OPERATION_ATTRIBUTES | TAG_JOB_ATTRIBUTES | TAG_PRINTER_ATTRIBUTES | 0x05
    )
}

fn group_tag_name(tag: u8) -> &'static str {
    match tag {
        TAG_OPERATION_ATTRIBUTES => "operation-attributes",
        TAG_JOB_ATTRIBUTES => "job-attributes",
        TAG_PRINTER_ATTRIBUTES => "printer-attributes",
        0x05 => "unsupported-attributes",
        _ => "unknown-group",
    }
}

fn decode_ipp_value(tag: u8, value: &[u8]) -> String {
    match tag {
        // A zero-length integer carries no value: the device sent none, so none is reported.
        // "0" was a number the device never gave, and every reader downstream believed it.
        TAG_INTEGER | TAG_ENUM => parse_int(value).map(|v| v.to_string()).unwrap_or_default(),
        TAG_RANGE_OF_INTEGER => parse_range_of_integer(value),
        TAG_RESOLUTION => parse_resolution(value),
        TAG_BOOLEAN => {
            if value.first().copied().unwrap_or(0) == 0 {
                "false".to_string()
            } else {
                "true".to_string()
            }
        }
        TAG_TEXT_WITHOUT_LANGUAGE
        | TAG_NAME_WITHOUT_LANGUAGE
        | TAG_KEYWORD
        | TAG_URI
        | TAG_CHARSET
        | TAG_NATURAL_LANGUAGE
        | TAG_MIME_MEDIA_TYPE => String::from_utf8_lossy(value)
            .trim_matches('\u{0}')
            .trim()
            .to_string(),
        _ => {
            if value.is_empty() {
                String::new()
            } else {
                String::from_utf8_lossy(value)
                    .trim_matches('\u{0}')
                    .trim()
                    .to_string()
            }
        }
    }
}

fn parse_int(value: &[u8]) -> Option<i32> {
    if value.is_empty() {
        return None;
    }
    let mut buf = [0u8; 4];
    if value.len() >= 4 {
        buf.copy_from_slice(&value[value.len() - 4..]);
    } else {
        buf[4 - value.len()..].copy_from_slice(value);
    }
    Some(i32::from_be_bytes(buf))
}

/// RFC 8011 5.2.11: a resolution value is three int32s, x, y and units, where units
/// is 3 for dots per inch and 4 for dots per centimetre. The units field is carried in
/// the text because dropping it turns a printer's honest 236 dpcm into "236 dpi", a
/// number the app would then show as if the device had reported dpi.
fn parse_resolution(value: &[u8]) -> String {
    if value.len() != 9 {
        return String::new();
    }
    let x = i32::from_be_bytes([value[0], value[1], value[2], value[3]]);
    let y = i32::from_be_bytes([value[4], value[5], value[6], value[7]]);
    let units = value[8];
    if x <= 0 || y <= 0 {
        return String::new();
    }
    match units {
        3 => format!("{x}x{y}dpi"),
        4 => format!("{x}x{y}dpcm"),
        _ => String::new(),
    }
}

fn parse_range_of_integer(value: &[u8]) -> String {
    if value.len() != 8 {
        return String::new();
    }
    let start = i32::from_be_bytes([value[0], value[1], value[2], value[3]]);
    let end = i32::from_be_bytes([value[4], value[5], value[6], value[7]]);
    format!("{start}-{end}")
}

fn extract_attribute_values(attrs: &[IppAttributeEntry], name: &str) -> Vec<String> {
    attrs
        .iter()
        .filter(|entry| entry.name.eq_ignore_ascii_case(name))
        .map(|entry| entry.value.trim().to_string())
        .filter(|value| !value.is_empty())
        .collect()
}

fn is_ipp_success(status: u16) -> bool {
    status <= 0x00FF
}

fn ipp_status_text(status: u16) -> &'static str {
    match status {
        0x0000 => "successful-ok",
        0x0001 => "successful-ok-ignored-or-substituted-attributes",
        0x0002 => "successful-ok-conflicting-attributes",
        0x0400 => "client-error-bad-request",
        0x0401 => "client-error-forbidden",
        0x0402 => "client-error-not-authenticated",
        0x0403 => "client-error-not-authorized",
        0x0404 => "client-error-not-possible",
        0x0405 => "client-error-timeout",
        0x0406 => "client-error-not-found",
        0x0407 => "client-error-gone",
        0x0408 => "client-error-request-entity-too-large",
        0x0409 => "client-error-request-value-too-long",
        0x040A => "client-error-document-format-not-supported",
        0x040B => "client-error-attributes-or-values-not-supported",
        0x040C => "client-error-uri-scheme-not-supported",
        0x040D => "client-error-charset-not-supported",
        0x040E => "client-error-conflicting-attributes",
        0x040F => "client-error-compression-not-supported",
        0x0410 => "client-error-compression-error",
        0x0411 => "client-error-document-format-error",
        0x0412 => "client-error-document-access-error",
        0x0418 => "client-error-attributes-not-settable",
        0x0500 => "server-error-internal-error",
        0x0501 => "server-error-operation-not-supported",
        0x0502 => "server-error-service-unavailable",
        0x0503 => "server-error-version-not-supported",
        0x0504 => "server-error-device-error",
        0x0505 => "server-error-temporary-error",
        0x0506 => "server-error-not-accepting-jobs",
        0x0507 => "server-error-busy",
        0x0508 => "server-error-job-canceled",
        0x0509 => "server-error-multiple-document-jobs-not-supported",
        _ => "unknown",
    }
}

#[cfg(test)]
mod tests {
    /// 34.26, restated: the quality a person picks reaches the printer as the IPP print-quality enum, and
    /// nothing in this encoder sends a resolution.
    ///
    /// RFC 8011 5.2.7: 3 = draft, 4 = normal, 5 = high. Zero is outside the registry range on purpose: the
    /// encoder writes print-quality only inside 3..=5, so an unmapped quality sends no attribute at all rather
    /// than inventing a resolution or a default. The dpi table that used to sit on the deleted framework path
    /// had no counterpart here, and this is the test that says so.
    #[test]
    fn plan_quality_number_is_the_rfc_enum_and_zero_outside_it() {
        assert_eq!(super::plan_quality_number("DRAFT"), 3);
        assert_eq!(super::plan_quality_number("NORMAL"), 4);
        assert_eq!(super::plan_quality_number("HIGH"), 5);
        assert_eq!(super::plan_quality_number(""), 0);
        assert_eq!(super::plan_quality_number("UNKNOWN"), 0);
        assert_eq!(super::plan_quality_number("600"), 0);
    }

    /// A Print-Job with no document is refused before anything is built or sent, and the refusal is
    /// typed: its own reason, outcome failed, no request id, no POST.
    #[test]
    fn an_empty_document_is_refused_before_a_request_is_built() {
        let result = super::print_job(
            super::IppEndpointInput {
                host: "127.0.0.1".to_string(),
                port: 0,
                path: "/ipp/print".to_string(),
                service_type: String::new(),
                protocol_hint: "ipp".to_string(),
                timeout_ms: 900,
                allow_self_signed_tls: false,
            },
            "doc.pdf",
            "application/pdf",
            &[],
            1,
            super::IppJobOptions::default(),
            "no-document",
        );
        assert_eq!(result.reason, "NO_DOCUMENT", "the refusal must name itself");
        assert_eq!(result.outcome, "failed");
        assert!(!result.ok);
        assert_eq!(result.http_post_count, 0, "nothing may reach the printer");
        assert_eq!(result.request_id, 0, "no request id was allocated");
        assert!(result.error.contains("nothing was sent"));
    }

    /// The gate is a gate, not a wall: one byte of document is not refused for having no document,
    /// so a formfeed-only or header-only job still goes out. What happens next is the connection.
    #[test]
    fn a_one_byte_document_is_not_refused_as_missing() {
        let result = super::print_job(
            super::IppEndpointInput {
                host: "127.0.0.1".to_string(),
                port: 0,
                path: "/ipp/print".to_string(),
                service_type: String::new(),
                protocol_hint: "ipp".to_string(),
                timeout_ms: 900,
                allow_self_signed_tls: false,
            },
            "doc.ps",
            "application/postscript",
            b"\x0c",
            1,
            super::IppJobOptions::default(),
            "one-byte",
        );
        assert_ne!(
            result.reason, "NO_DOCUMENT",
            "a one-byte document is a document: {}",
            result.error
        );
    }

    #[test]
    fn a_resolution_value_keeps_its_units() {
        // 600 x 600, units 3 = dots per inch. Literal bytes, not encoder output: the
        // point is to check the decoder against the wire format, not against itself.
        let dpi = [0x00, 0x00, 0x02, 0x58, 0x00, 0x00, 0x02, 0x58, 0x03];
        assert_eq!(decode_ipp_value(TAG_RESOLUTION, &dpi), "600x600dpi");
        // 236 x 236, units 4 = dots per centimetre. This must not read as 236 dpi.
        let dpcm = [0x00, 0x00, 0x00, 0xEC, 0x00, 0x00, 0x00, 0xEC, 0x04];
        assert_eq!(decode_ipp_value(TAG_RESOLUTION, &dpcm), "236x236dpcm");
        // An unknown units value is not guessed at.
        let unknown = [0x00, 0x00, 0x02, 0x58, 0x00, 0x00, 0x02, 0x58, 0x09];
        assert_eq!(decode_ipp_value(TAG_RESOLUTION, &unknown), "");
        // A truncated value is not a resolution.
        assert_eq!(decode_ipp_value(TAG_RESOLUTION, &[0x00, 0x02, 0x58]), "");
    }
    /// Spec 8.30 media-default: the request asks for the printer's own default media. A printer
    /// that honours requested-attributes returns only the names listed, so an attribute missing
    /// here can never be reported, and every size would look like a chosen one.
    /// Row: the print path verified byte-for-byte against a reference output - the job-control
    /// operations that follow a print (Get-Job-Attributes and Cancel-Job).
    ///
    /// The framing in `reference` is written here from RFC 8010 section 3.1.4 (tag, name length,
    /// name, value length, value) and section 3.1.5 (an additional value in a set carries a
    /// zero-length name), deliberately not shared with the engine's own append helpers: if the two
    /// implementations disagree, that is the point.
    ///
    /// DERIVED, NOT INDEPENDENT: the engine's choice to identify the job by printer-uri plus job-id
    /// rather than by job-uri, the requesting-user-name "tolbaprint", and the list of
    /// requested-attributes are this app's own choices - RFC 8011 permits either identifier form and
    /// does not fix the attribute list. INDEPENDENT: the two operation ids (Cancel-Job 0x0008 and
    /// Get-Job-Attributes 0x0009, RFC 8011 sections 4.3.4 and 4.3.3), the required operation
    /// attributes and their order, the integer encoding of job-id, the keyword tag on
    /// requested-attributes, and the additional-value form of the rest of that set.
    #[test]
    fn the_job_control_requests_match_a_reference_encoded_from_the_spec() {
        // The version bytes come from a process-global registry keyed by the printer's host, and
        // other tests compiled into the same binary can change it: printer_sim_wire adopts 2.0 for
        // its simulator, and this module is compiled into that binary too. This test uses a host no
        // other test touches and pins its version, so the reference cannot depend on run order.
        super::version_registry()
            .lock()
            .unwrap()
            .insert(super::version_host_key(URI), [0x01, 0x01]);

        fn attribute(out: &mut Vec<u8>, tag: u8, name: &str, value: &[u8]) {
            out.push(tag);
            out.extend_from_slice(&(name.len() as u16).to_be_bytes());
            out.extend_from_slice(name.as_bytes());
            out.extend_from_slice(&(value.len() as u16).to_be_bytes());
            out.extend_from_slice(value);
        }
        fn additional(out: &mut Vec<u8>, tag: u8, value: &[u8]) {
            out.push(tag);
            out.extend_from_slice(&0u16.to_be_bytes());
            out.extend_from_slice(&(value.len() as u16).to_be_bytes());
            out.extend_from_slice(value);
        }
        fn head(op: u16, request_id: u32) -> Vec<u8> {
            let mut out = vec![0x01, 0x01];
            out.extend_from_slice(&op.to_be_bytes());
            out.extend_from_slice(&request_id.to_be_bytes());
            out.push(0x01); // operation-attributes-tag
            attribute(&mut out, 0x47, "attributes-charset", b"utf-8");
            attribute(&mut out, 0x48, "attributes-natural-language", b"en");
            attribute(&mut out, 0x45, "printer-uri", URI.as_bytes());
            attribute(&mut out, 0x21, "job-id", &42i32.to_be_bytes());
            attribute(&mut out, 0x42, "requesting-user-name", b"tolbaprint");
            out
        }
        const URI: &str = "ipp://10.91.1.7/ipp/print";

        // Cancel-Job: RFC 8011 4.3.4. The optional message is a nameWithoutLanguage.
        let mut expected = head(0x0008, 7);
        attribute(&mut expected, 0x42, "message", b"user cancelled");
        expected.push(0x03);
        let got = super::build_cancel_job_request(URI, 42, "user cancelled", 7);
        assert_eq!(
            got, expected,
            "the Cancel-Job request is not the bytes the spec requires"
        );

        // Get-Job-Attributes: RFC 8011 4.3.3. requested-attributes is a 1setOf keyword: the first
        // value carries the name, the rest are additional values with a zero-length name.
        let requested = [
            "job-id",
            "job-state",
            "job-state-reasons",
            "job-impressions-completed",
            "job-media-sheets-completed",
            "job-k-octets",
            "job-name",
        ];
        let mut expected = head(0x0009, 7);
        attribute(&mut expected, 0x44, "requested-attributes", requested[0].as_bytes());
        for value in requested.iter().skip(1) {
            additional(&mut expected, 0x44, value.as_bytes());
        }
        expected.push(0x03);
        let got = super::build_get_job_attributes_request(URI, 42, 7);
        assert_eq!(
            got, expected,
            "the Get-Job-Attributes request is not the bytes the spec requires"
        );
        super::version_registry()
            .lock()
            .unwrap()
            .remove(&super::version_host_key(URI));
    }

    #[test]
    fn get_printer_attributes_asks_for_the_printers_default_media() {
        let request = build_get_printer_attributes_request("ipp://printer.local/ipp/print", 1);
        let text = String::from_utf8_lossy(&request);
        assert!(text.contains("media-default"), "media-default not requested");
        assert!(text.contains("media-col-default"), "media-col-default not requested");
        // The supported list is still asked for alongside it: the default is a claim about one
        // of these sizes, and the two are read together.
        assert!(text.contains("media-supported"));
    }

    /// Row: the print path verified byte-for-byte against a reference output - Get-Printer-
    /// Attributes, the operation every later request's version bytes depend on.
    ///
    /// Framing written here from RFC 8010 3.1.4 and 3.1.5, not shared with the engine's helpers.
    ///
    /// The unfiltered request is compared as a complete byte string: it carries only the required
    /// operation attributes and then the end-of-attributes tag. The filtered request cannot be
    /// compared as a complete string without freezing the app's own list of wanted attributes into
    /// the test, which would be a snapshot and not a reference, so it is compared on the part the
    /// specification fixes - the required attributes in order - plus the two properties that make
    /// filtering work at all: exactly one requested-attributes set, non-empty, and nothing after the
    /// end-of-attributes tag.
    ///
    /// DERIVED, NOT INDEPENDENT: the contents of the filtered list. INDEPENDENT: the operation id
    /// 0x0004 (RFC 8011 4.2.1), the required operation attributes and their order, the keyword tag
    /// on the set, and the absence of the set in the unfiltered form.
    #[test]
    fn the_printer_attributes_request_matches_a_reference_encoded_from_the_spec() {
        // The version bytes come from a process-global registry keyed by the printer's host, and
        // other tests compiled into the same binary can change it: printer_sim_wire adopts 2.0 for
        // its simulator, and this module is compiled into that binary too. This test uses a host no
        // other test touches and pins its version, so the reference cannot depend on run order.
        super::version_registry()
            .lock()
            .unwrap()
            .insert(super::version_host_key(URI), [0x01, 0x01]);

        fn attribute(out: &mut Vec<u8>, tag: u8, name: &str, value: &[u8]) {
            out.push(tag);
            out.extend_from_slice(&(name.len() as u16).to_be_bytes());
            out.extend_from_slice(name.as_bytes());
            out.extend_from_slice(&(value.len() as u16).to_be_bytes());
            out.extend_from_slice(value);
        }
        const URI: &str = "ipp://10.91.1.7/ipp/print";

        // Get-Printer-Attributes is operation 0x000b (RFC 8011 4.2.1). I first wrote 0x0004,
        // which is Validate-Job, and the engine disagreed: the engine was right and the reference
        // was corrected to the registry value.
        let mut expected = vec![0x01, 0x01, 0x00, 0x0b, 0x00, 0x00, 0x00, 0x07, 0x01];
        attribute(&mut expected, 0x47, "attributes-charset", b"utf-8");
        attribute(&mut expected, 0x48, "attributes-natural-language", b"en");
        attribute(&mut expected, 0x45, "printer-uri", URI.as_bytes());

        // Unfiltered: the required attributes, then the end-of-attributes tag, and nothing else.
        let mut unfiltered_expected = expected.clone();
        unfiltered_expected.push(0x03);
        let unfiltered = super::build_get_printer_attributes_request_with(URI, 7, false);
        assert_eq!(
            unfiltered, unfiltered_expected,
            "the unfiltered Get-Printer-Attributes request is not the bytes the spec requires"
        );

        // Filtered: the same required head, then one non-empty requested-attributes set.
        let filtered = super::build_get_printer_attributes_request_with(URI, 7, true);
        assert!(
            filtered.starts_with(&expected),
            "the filtered request does not open with the required operation attributes"
        );
        assert_eq!(
            filtered.last(),
            Some(&0x03),
            "the request must end with the end-of-attributes tag"
        );
        let name = b"requested-attributes";
        let mut occurrences = 0usize;
        let mut set_at: Option<usize> = None;
        let mut at = 0usize;
        while at + name.len() <= filtered.len() {
            if &filtered[at..at + name.len()] == &name[..] {
                occurrences += 1;
                if set_at.is_none() {
                    set_at = Some(at);
                }
            }
            at += 1;
        }
        assert_eq!(
            occurrences, 1,
            "a filtered request needs exactly one requested-attributes set, found {occurrences}"
        );
        let set_at = set_at.expect("the set must be present");
        // tag, name length, name, value length, first value: the set must carry at least one value.
        let value_len_at = set_at + name.len();
        let first_value_len =
            u16::from_be_bytes([filtered[value_len_at], filtered[value_len_at + 1]]) as usize;
        assert!(
            first_value_len > 0,
            "the requested-attributes set must name at least one attribute"
        );

        // The version probe: the two version bytes of every later request to a host come from what
        // the probe recorded for that host, not from a constant. Recording 2.0 for one host must
        // move those two bytes and nothing else, and a host with nothing recorded must still ask at
        // 1.1 (RFC 8010 3.1.1: the version is the first two bytes of the message).
        // The version probe: Get-Printer-Attributes always asks at 1.1, whatever the registry
        // says, because the probe is what learns the answer - a probe that depended on its own
        // result could never move a host off the default. The negotiated version then shows up on
        // the operations that follow (RFC 8010 3.1.1: the version is the first two bytes).
        const PROBED: &str = "ipp://10.91.1.8/ipp/print";
        let unprobed = super::build_get_printer_attributes_request_with(PROBED, 7, false);
        assert_eq!(
            &unprobed[0..2],
            &[0x01, 0x01],
            "the probe itself must ask at 1.1 before anything is known about the host"
        );
        super::version_registry()
            .lock()
            .unwrap()
            .insert(super::version_host_key(PROBED), [0x02, 0x00]);
        let probed_query = super::build_get_printer_attributes_request_with(PROBED, 7, false);
        assert_eq!(
            &probed_query[0..2],
            &[0x01, 0x01],
            "the probe must keep asking at 1.1 even once a version is recorded for the host"
        );
        let (job, _diag) = super::build_print_job_request(
            PROBED,
            7,
            "Probe.pdf",
            "application/pdf",
            b"%PDF-1.4",
            1,
            &super::IppJobOptions::default(),
        );
        assert_eq!(
            &job[0..2],
            &[0x02, 0x00],
            "a host the probe recorded as IPP 2.0 must be sent jobs at 2.0"
        );
        super::version_registry()
            .lock()
            .unwrap()
            .remove(&super::version_host_key(PROBED));
        let after = super::build_get_printer_attributes_request_with(PROBED, 7, false);
        assert_eq!(&after[0..2], &[0x01, 0x01], "the registry entry must be gone again");
        super::version_registry()
            .lock()
            .unwrap()
            .remove(&super::version_host_key(URI));
    }

    #[test]
    fn tls_fingerprint_normalization_and_sha256() {
        // SHA-256 of empty input (well-known vector).
        assert_eq!(
            cert_sha256_hex(b""),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        let colon = "E3:B0:C4:42:98:FC:1C:14:9A:FB:F4:C8:99:6F:B9:24:27:AE:41:E4:64:9B:93:4C:A4:95:99:1B:78:52:B8:55";
        assert_eq!(normalize_fingerprint(colon).unwrap(), cert_sha256_hex(b""));
        assert!(normalize_fingerprint("abc").is_none());
        assert!(normalize_fingerprint(&"z".repeat(64)).is_none());
    }


    // ---- §6.3 / §6.13-6.20: the job-template attribute plan ----
    // These carry the assertions that used to live in the Kotlin tests named in each comment.
    // The literals are the ones those tests used.

    /// Row: the print path verified byte-for-byte against a reference output - Release-Job and
    /// Get-Jobs, and the operation ids themselves.
    ///
    /// Framing written here from RFC 8010 3.1.4 and 3.1.5, not shared with the engine's helpers.
    ///
    /// The operation id is the field this test exists for. A body can carry every attribute
    /// correctly and still be asking the wrong question: the engine sent Release-Job as 0x0011,
    /// which is Resume-Printer, for as long as the suite only checked the attributes. Ids are from
    /// the IANA IPP registry (ipp-registrations-6.csv, RFC 8011): Release-Job 0x000D, Get-Jobs
    /// 0x000A.
    ///
    /// DERIVED, NOT INDEPENDENT: the requesting-user-name "tolbaprint", the which-jobs value the app
    /// chooses, and the contents of the requested-attributes set. INDEPENDENT: both operation ids,
    /// the required operation attributes and their order, job-id as a four-byte integer,
    /// job-password as an octetString only when the user set a PIN, and which-jobs as a keyword.
    #[test]
    fn the_release_and_get_jobs_requests_match_a_reference_encoded_from_the_spec() {
        // The version bytes come from a process-global registry keyed by the printer's host, and
        // other tests compiled into the same binary can change it: printer_sim_wire adopts 2.0 for
        // its simulator, and this module is compiled into that binary too. This test uses a host no
        // other test touches and pins its version, so the reference cannot depend on run order.
        super::version_registry()
            .lock()
            .unwrap()
            .insert(super::version_host_key(URI), [0x01, 0x01]);

        fn attribute(out: &mut Vec<u8>, tag: u8, name: &str, value: &[u8]) {
            out.push(tag);
            out.extend_from_slice(&(name.len() as u16).to_be_bytes());
            out.extend_from_slice(name.as_bytes());
            out.extend_from_slice(&(value.len() as u16).to_be_bytes());
            out.extend_from_slice(value);
        }
        const URI: &str = "ipp://10.91.1.7/ipp/print";

        // Release-Job, RFC 8011 4.3.4 sibling: charset, natural-language, printer-uri, job-id,
        // requesting-user-name, then the PIN as an octetString (tag 0x30) because it is a secret,
        // not a name.
        let mut expected = vec![0x01, 0x01, 0x00, 0x0d, 0x00, 0x00, 0x00, 0x07, 0x01];
        attribute(&mut expected, 0x47, "attributes-charset", b"utf-8");
        attribute(&mut expected, 0x48, "attributes-natural-language", b"en");
        attribute(&mut expected, 0x45, "printer-uri", URI.as_bytes());
        attribute(&mut expected, 0x21, "job-id", &77i32.to_be_bytes());
        attribute(&mut expected, 0x42, "requesting-user-name", b"tolbaprint");
        attribute(&mut expected, 0x30, "job-password", b"1234");
        expected.push(0x03);
        assert_eq!(
            super::build_release_job_request(URI, 77, "1234", 7),
            expected,
            "the Release-Job request is not the bytes the spec requires"
        );

        // Without a PIN the job-password attribute must be absent, not empty.
        let mut expected_no_pin = vec![0x01, 0x01, 0x00, 0x0d, 0x00, 0x00, 0x00, 0x07, 0x01];
        attribute(&mut expected_no_pin, 0x47, "attributes-charset", b"utf-8");
        attribute(&mut expected_no_pin, 0x48, "attributes-natural-language", b"en");
        attribute(&mut expected_no_pin, 0x45, "printer-uri", URI.as_bytes());
        attribute(&mut expected_no_pin, 0x21, "job-id", &77i32.to_be_bytes());
        attribute(&mut expected_no_pin, 0x42, "requesting-user-name", b"tolbaprint");
        expected_no_pin.push(0x03);
        assert_eq!(
            super::build_release_job_request(URI, 77, "", 7),
            expected_no_pin,
            "a Release-Job with no PIN must send no job-password attribute at all"
        );

        // Get-Jobs, RFC 8011 4.2.3: the required attributes, which-jobs as a keyword, then one
        // requested-attributes set whose contents are the app's own choice.
        let mut head = vec![0x01, 0x01, 0x00, 0x0a, 0x00, 0x00, 0x00, 0x07, 0x01];
        attribute(&mut head, 0x47, "attributes-charset", b"utf-8");
        attribute(&mut head, 0x48, "attributes-natural-language", b"en");
        attribute(&mut head, 0x45, "printer-uri", URI.as_bytes());
        attribute(&mut head, 0x42, "requesting-user-name", b"tolbaprint");
        attribute(&mut head, 0x44, "which-jobs", b"not-completed");
        let get_jobs = super::build_get_jobs_request(URI, 7);
        assert!(
            get_jobs.starts_with(&head),
            "the Get-Jobs request does not open with the required attributes in order"
        );
        assert_eq!(get_jobs.last(), Some(&0x03), "it must end at end-of-attributes");
        let name = b"requested-attributes";
        let mut at = 0usize;
        let mut occurrences = 0usize;
        while at + name.len() <= get_jobs.len() {
            if &get_jobs[at..at + name.len()] == &name[..] {
                occurrences += 1;
            }
            at += 1;
        }
        assert_eq!(
            occurrences, 1,
            "Get-Jobs needs exactly one requested-attributes set, found {occurrences}"
        );
        super::version_registry()
            .lock()
            .unwrap()
            .remove(&super::version_host_key(URI));
    }

    fn plan_input() -> JobAttributePlanInput {
        JobAttributePlanInput {
            copies: 1,
            copies_override: None,
            paper_size: "A4".to_string(),
            paper_size_wire: String::new(),
            paper_source: "TRAY1".to_string(),
            paper_source_wire: String::new(),
            duplex_mode: "AUTO".to_string(),
            color_mode: "AUTO".to_string(),
            quality: "NORMAL".to_string(),
            orientation: "PORTRAIT".to_string(),
            media_type: "Auto".to_string(),
            scaling_mode: "Fit to page".to_string(),
            page_range: String::new(),
            margins: String::new(),
            reported_scalings: None,
            reported_keywords: None,
            finishings: Vec::new(),
        }
    }

    fn plan_status(plan: &JobAttributePlan, field: &str) -> String {
        plan.attribute_checks
            .iter()
            .find(|check| check.field == field)
            .map(|check| check.status.clone())
            .unwrap_or_default()
    }

    #[test]
    fn no_report_at_all_leaves_every_attribute_exactly_as_it_was() {
        // Catches a plan that starts refusing keywords when it simply has no report: that would
        // silently drop media, source and quality on every printer the app has never read.
        // (AttributeCheckTableTest `no report at all leaves every attribute exactly as it was`.)
        let plan = build_job_attribute_plan(&plan_input());
        assert_eq!(plan.media, "iso_a4_210x297mm");
        assert_eq!(plan.media_source, "tray-1");
        assert_eq!(plan.print_quality, 4);
        assert_eq!(plan_status(&plan, "media"), "SILENCE");
        assert_eq!(plan_status(&plan, "mediaSource"), "SILENCE");
        assert_eq!(plan_status(&plan, "printQuality"), "SILENCE");
        assert!(!plan.attribute_checks.iter().any(|check| check.status == "NOT_IN_REPORT"));
    }

    #[test]
    fn an_empty_report_is_silence_and_not_a_refusal() {
        // A report object with every list empty is the same as no report: silence, never a no.
        // (AttributeCheckTableTest `a printer that listed nothing is silence, not a refusal`,
        // TransportOwnershipScalingTest `a printer that listed nothing is unknown, not a refusal`.)
        let mut input = plan_input();
        input.reported_keywords = Some(ReportedKeywords::default());
        let plan = build_job_attribute_plan(&input);
        assert_eq!(plan.media, "iso_a4_210x297mm");
        assert_eq!(plan.media_source, "tray-1");
        assert_eq!(plan_status(&plan, "media"), "SILENCE");
        assert_eq!(plan_status(&plan, "mediaSource"), "SILENCE");
        assert_eq!(plan.print_scaling, "auto");
        assert!(plan.scaling_note.is_empty());
    }

    #[test]
    fn a_reported_keyword_is_matched_and_sent() {
        // (AttributeCheckTableTest `a reported keyword is matched and sent`.)
        let mut input = plan_input();
        input.duplex_mode = "DUPLEX_LONG".to_string();
        input.media_type = "Plain".to_string();
        input.reported_keywords = Some(ReportedKeywords {
            sides: vec!["one-sided".into(), "two-sided-long-edge".into()],
            media_types: vec!["Stationery".into(), "Photographic".into()],
            ..Default::default()
        });
        let plan = build_job_attribute_plan(&input);
        assert_eq!(plan.sides, "two-sided-long-edge");
        assert_eq!(plan_status(&plan, "sides"), "MATCHED");
        assert_eq!(plan.media_type, "stationery");
        assert_eq!(plan_status(&plan, "mediaType"), "MATCHED");
    }

    #[test]
    fn a_keyword_the_printer_did_not_report_is_sent_and_recorded() {
        // Catches a plan that quietly drops the user's choice because the device's list did not
        // mention it: the job then prints with the printer's default and reads as if the user had
        // never asked. The choice goes out; NOT_IN_REPORT is the note that says the device's own
        // list did not offer it, so a refusal is visible rather than silent.
        // (was AttributeCheckTableTest `a keyword the printer did not report is dropped, never sent anyway`.)
        let mut input = plan_input();
        input.duplex_mode = "DUPLEX_LONG".to_string();
        input.media_type = "Plain".to_string();
        input.reported_keywords = Some(ReportedKeywords {
            sides: vec!["one-sided".into()],
            media_types: vec!["photographic".into()],
            ..Default::default()
        });
        let plan = build_job_attribute_plan(&input);
        assert_eq!(plan.sides, "two-sided-long-edge");
        assert_eq!(plan_status(&plan, "sides"), "NOT_IN_REPORT");
        assert_eq!(plan.media_type, "stationery");
        assert_eq!(plan_status(&plan, "mediaType"), "NOT_IN_REPORT");
    }

    // 34.11: the finishing the job asks for, checked name by name against what the printer
    // reported. Same three answers as every other attribute in this table, and the same reason: the
    // person's choice goes out, and the table says whether the device's own list offered it.
    #[test]
    fn a_reported_finishing_is_matched_and_carried_by_the_plan() {
        let mut input = plan_input();
        input.finishings = vec!["STAPLE".to_string()];
        input.reported_keywords = Some(ReportedKeywords {
            finishing: vec!["staple".into(), "punch".into()],
            ..Default::default()
        });
        let plan = build_job_attribute_plan(&input);
        // The plan speaks the app's vocabulary, lowercase, whatever spelling the caller used.
        assert_eq!(plan.finishings, vec!["staple".to_string()]);
        assert_eq!(plan_status(&plan, "finishing"), "MATCHED");
    }

    #[test]
    fn a_finishing_the_printer_did_not_report_is_carried_and_recorded() {
        // Catches a plan that drops the choice because the device's list did not mention it: the job
        // would print unstapled and read as if nobody had asked. The choice goes out and
        // NOT_IN_REPORT is the note that says the device's own list did not offer it.
        let mut input = plan_input();
        input.finishings = vec!["staple".to_string()];
        input.reported_keywords = Some(ReportedKeywords {
            finishing: vec!["punch".into()],
            ..Default::default()
        });
        let plan = build_job_attribute_plan(&input);
        assert_eq!(plan.finishings, vec!["staple".to_string()]);
        assert_eq!(plan_status(&plan, "finishing"), "NOT_IN_REPORT");
    }

    #[test]
    fn a_printer_that_reported_no_finishings_is_silence_not_a_refusal() {
        // A device that reported a finishing list without this one has said no (NOT_IN_REPORT); a
        // device that reported no finishings at all, or was never asked, has said neither: the name
        // travels and the table records SILENCE.
        let mut silent = plan_input();
        silent.finishings = vec!["staple".to_string()];
        silent.reported_keywords = Some(ReportedKeywords::default());
        let plan = build_job_attribute_plan(&silent);
        assert_eq!(plan.finishings, vec!["staple".to_string()]);
        assert_eq!(plan_status(&plan, "finishing"), "SILENCE");

        let mut unknown = plan_input();
        unknown.finishings = vec!["staple".to_string()];
        unknown.reported_keywords = None;
        let plan = build_job_attribute_plan(&unknown);
        assert_eq!(plan.finishings, vec!["staple".to_string()]);
        assert_eq!(plan_status(&plan, "finishing"), "SILENCE");
    }

    #[test]
    fn a_job_that_asked_for_no_finishing_carries_none() {
        let mut input = plan_input();
        input.finishings = vec!["".to_string(), "   ".to_string()];
        let plan = build_job_attribute_plan(&input);
        assert!(plan.finishings.is_empty());
        // No check at all: nothing was chosen, so there is nothing to say about a choice.
        assert_eq!(plan_status(&plan, "finishing"), "");
    }

    #[test]
    fn quality_is_compared_by_the_number_the_device_reports() {
        // (AttributeCheckTableTest `quality is compared by the number the device reports`.)
        let mut matched_input = plan_input();
        matched_input.reported_keywords = Some(ReportedKeywords {
            qualities: vec!["3".into(), "4".into()],
            ..Default::default()
        });
        let matched = build_job_attribute_plan(&matched_input);
        assert_eq!(matched.print_quality, 4);
        assert_eq!(plan_status(&matched, "printQuality"), "MATCHED");

        let mut dropped_input = plan_input();
        dropped_input.reported_keywords = Some(ReportedKeywords {
            qualities: vec!["3".into()],
            ..Default::default()
        });
        let dropped = build_job_attribute_plan(&dropped_input);
        assert_eq!(dropped.print_quality, 4);
        assert_eq!(plan_status(&dropped, "printQuality"), "NOT_IN_REPORT");
    }

    /// The registry is the authority, not this file: IANA's IPP registrations
    /// (`ipp-registrations-6.csv`) list `orientation-requested,3,portrait` and
    /// `orientation-requested,4,landscape`, both referenced to RFC 8011, and CUPS's
    /// `ipp_orient_t` agrees (`IPP_ORIENT_PORTRAIT = 3`, `IPP_ORIENT_LANDSCAPE = 4`).
    /// Catches the inversion that shipped: portrait asked for landscape and landscape
    /// asked for portrait, and the wire test asserted the same wrong numbers, so a test
    /// that reads its expectations off this function would not have caught it either.
    #[test]
    fn orientation_requested_enum_matches_the_iana_registry() {
        assert_eq!(orientation_requested_enum("portrait"), Some(3));
        assert_eq!(orientation_requested_enum("PORTRAIT"), Some(3));
        assert_eq!(orientation_requested_enum(" landscape "), Some(4));
        assert_eq!(orientation_requested_enum("landscape"), Some(4));
        // Values the UI cannot name are not guessed at: the printer default applies.
        assert_eq!(orientation_requested_enum("reverse-landscape"), None);
        assert_eq!(orientation_requested_enum("reverse-portrait"), None);
        assert_eq!(orientation_requested_enum("auto"), None);
        assert_eq!(orientation_requested_enum(""), None);
    }

    #[test]
    fn orientation_is_uncheckable_and_still_sent() {
        // (AttributeCheckTableTest `orientation is uncheckable and is sent as it always was`.)
        let mut input = plan_input();
        input.orientation = "LANDSCAPE".to_string();
        let plan = build_job_attribute_plan(&input);
        assert_eq!(plan.orientation, "landscape");
        assert_eq!(plan_status(&plan, "orientation"), "NOT_CHECKABLE");
    }

    #[test]
    fn nothing_chosen_is_recorded_as_nothing_chosen_and_sends_nothing() {
        // (AttributeCheckTableTest `nothing chosen is recorded as nothing chosen and sends nothing`.)
        let plan = build_job_attribute_plan(&plan_input());
        assert_eq!(plan.sides, "");
        assert_eq!(plan_status(&plan, "sides"), "NOT_CHOSEN");
        assert_eq!(plan.print_color_mode, "");
        assert_eq!(plan_status(&plan, "printColorMode"), "NOT_CHOSEN");
    }

    #[test]
    fn the_media_and_quality_keywords_are_the_ones_the_printer_uses() {
        // An unknown size or quality is never a default: no attribute goes out.
        // (UnknownMediaQualityTest `ipp plan omits media and quality when unknown` and
        // `ipp plan keeps an explicit pick`; Row52_26PerJobSettingsWireTest
        // `the settings the user chose are the attributes the printer receives`.)
        let mut unknown = plan_input();
        unknown.paper_size = "UNKNOWN".to_string();
        unknown.quality = "UNKNOWN".to_string();
        let omitted = build_job_attribute_plan(&unknown);
        assert_eq!(omitted.media, "");
        assert_eq!(omitted.print_quality, 0);

        let mut chosen = plan_input();
        chosen.paper_size = "A5".to_string();
        chosen.color_mode = "COLOR".to_string();
        chosen.duplex_mode = "DUPLEX_LONG".to_string();
        chosen.quality = "HIGH".to_string();
        chosen.media_type = "Photo".to_string();
        let plan = build_job_attribute_plan(&chosen);
        assert_eq!(plan.media, "iso_a5_148x210mm");
        assert_eq!(plan.sides, "two-sided-long-edge");
        assert_eq!(plan.print_color_mode, "color");
        assert_eq!(plan.print_quality, 5);
        assert_eq!(plan.media_type, "photographic");

        let mut simplex = plan_input();
        simplex.duplex_mode = "SIMPLEX".to_string();
        assert_eq!(build_job_attribute_plan(&simplex).sides, "one-sided");
        assert_eq!(build_job_attribute_plan(&plan_input()).sides, "");
    }

    #[test]
    fn the_media_source_keyword_is_by_pass_tray_and_a_reported_wire_value_wins() {
        // (Row6_13PaperSourceWireTest `choosing the multipurpose tray sends the by-pass-tray
        // keyword, not manual`, `a manual feed the printer reported is sent as manual and never as
        // the multipurpose tray`, `a third tray the printer reported survives from the report to
        // the plan`.) The keyword is asserted against PWG 5101.1 rather than against this file: the
        // registered value for the multipurpose tray is "by-pass-tray" and "multipurpose" is not a
        // media-source keyword at all, which is what this test asserted until it was corrected.
        let mut multipurpose = plan_input();
        multipurpose.paper_source = "MP".to_string();
        let plan = build_job_attribute_plan(&multipurpose);
        assert_eq!(plan.media_source, "by-pass-tray");
        assert_ne!(plan.media_source, "manual");
        assert_ne!(plan.media_source, "multipurpose");

        let mut manual = plan_input();
        manual.paper_source_wire = " manual ".to_string();
        assert_eq!(build_job_attribute_plan(&manual).media_source, "manual");

        let mut third_tray = plan_input();
        third_tray.paper_source = "AUTO".to_string();
        third_tray.paper_source_wire = "tray-3".to_string();
        assert_eq!(build_job_attribute_plan(&third_tray).media_source, "tray-3");
    }

    /// Cheap guard on the keyword table: every value it can produce is a media-source keyword PWG
    /// 5101.1 registers, and an id it does not know produces nothing rather than the app's own word.
    /// "multipurpose" is the value this table used to send; PWG 5101.1 Table 10 does not register it,
    /// and a printer is free to ignore a keyword it does not know.
    #[test]
    fn iana_media_source_values_are_the_only_keywords_put_on_the_wire() {
        const REGISTERED: [&str; 3] = ["tray-1", "tray-2", "by-pass-tray"];
        for id in [
            "TRAY1", "TRAY2", "MP", "AUTO", "MANUAL", "TRAY3", "", "multipurpose", "manual",
        ] {
            let keyword = plan_keyword_media_source(id);
            assert!(
                keyword.is_empty() || REGISTERED.contains(&keyword.as_str()),
                "{id} produced {keyword:?}, which is not a registered media-source keyword"
            );
        }
        assert_eq!(plan_keyword_media_source("MP"), "by-pass-tray");
        assert_eq!(plan_keyword_media_source("AUTO"), "");
        assert_eq!(plan_keyword_media_source("multipurpose"), "");
    }

    #[test]
    fn the_scaling_ladder_is_the_apps_own_table() {
        // (TransportOwnershipScalingTest, all seven methods, with their literals.) This test is
        // now only the device that reports nothing: that mapping is the app's own table, and it
        // is the one thing here that is not read off the printer. The cases below that do read
        // the printer's report moved to
        // `the_users_scaling_choice_is_sent_even_when_the_printer_does_not_list_it`, because
        // their rule is not "this table" - it is "the user's choice goes out and the device
        // answers for it".
        let plan = |scaling: &str, reported: Option<Vec<String>>| {
            let mut input = plan_input();
            input.scaling_mode = scaling.to_string();
            input.reported_scalings = reported;
            build_job_attribute_plan(&input)
        };
        // Unknown device: the mapping that existed before the parameter did.
        assert_eq!(plan("Fit to page", None).print_scaling, "auto");
        assert_eq!(plan("Fill", None).print_scaling, "fill");
        assert_eq!(plan("Actual size", None).print_scaling, "none");
        assert_eq!(plan("", None).print_scaling, "");
        assert!(plan("Fit to page", None).scaling_note.is_empty());
    }

    #[test]
    fn the_users_scaling_choice_is_sent_even_when_the_printer_does_not_list_it() {
        // The rule the ladder ends at: a reported list is the printer's preference, not its
        // permission. A mode it does not list is still sent, and the note says so, because a
        // device that refuses it answers in the job result - a better outcome than a print made
        // at a scale the user did not choose.
        let plan = |scaling: &str, reported: Option<Vec<String>>| {
            let mut input = plan_input();
            input.scaling_mode = scaling.to_string();
            input.reported_scalings = reported;
            build_job_attribute_plan(&input)
        };
        // The printer's own word, and its own spelling.
        let reported = Some(vec!["fit".into(), "fill".into(), "none".into()]);
        assert_eq!(plan("Fit to page", reported.clone()).print_scaling, "fit");
        assert_eq!(plan("Fill", reported.clone()).print_scaling, "fill");
        assert_eq!(plan("Actual size", reported).print_scaling, "none");
        assert_eq!(plan("Fit to page", Some(vec!["FIT".into()])).print_scaling, "fit");
        // auto is the fallback, and the substitution is recorded rather than made silently.
        let substituted = plan("Fit to page", Some(vec!["auto".into()]));
        assert_eq!(substituted.print_scaling, "auto");
        assert!(substituted.scaling_note.contains("fit"));
        assert!(substituted.scaling_note.contains("auto"));
        let substituted_fill = plan("Fill", Some(vec!["auto".into()]));
        assert_eq!(substituted_fill.print_scaling, "auto");
        assert!(substituted_fill.scaling_note.contains("fill"));
        // Neither the mode nor auto: the user's choice is still sent, and the reason is recorded.
        // This case asserted "" until the F3 correction; that assertion was the old rule, not a
        // witness to the new one.
        let sent_anyway = plan("Fit to page", Some(vec!["fill".into(), "none".into()]));
        assert_eq!(sent_anyway.print_scaling, "fit");
        assert!(!sent_anyway.scaling_note.is_empty());
        assert!(sent_anyway.scaling_note.contains("fit"));
        assert!(sent_anyway.scaling_note.contains("fill,none"));
        assert_eq!(plan("Fill", Some(vec!["fill".into(), "none".into()])).print_scaling, "fill");
        // Nothing chosen sends nothing whatever the printer reports.
        assert_eq!(plan("", Some(vec!["fit".into(), "auto".into()])).print_scaling, "");
        assert!(plan("", Some(vec!["fit".into(), "auto".into()])).scaling_note.is_empty());
        // A mode the app does not map sends no attribute and records nothing.
        let unmapped = plan("scale to 80 percent", Some(vec!["fit".into(), "auto".into()]));
        assert_eq!(unmapped.print_scaling, "");
        assert!(unmapped.scaling_note.is_empty());
    }

    #[test]
    fn the_page_range_is_blank_for_all_and_for_a_pre_filtered_document() {
        // Catches the double application: a pre-filtered document that also carried page-ranges
        // would print the selection twice. (PrintOwnershipMatrixTest
        // `all-pages range never encodes an ipp page-ranges attribute` and the filtered cases.)
        let range = |value: &str| {
            let mut input = plan_input();
            input.page_range = value.to_string();
            build_job_attribute_plan(&input).page_range
        };
        assert_eq!(range("All"), "");
        assert_eq!(range("all"), "");
        assert_eq!(range("الكل"), "");
        assert_eq!(range("*"), "");
        assert_eq!(range(""), "");
        assert_eq!(range(" 1-5 "), "1-5");
    }

    #[test]
    fn copies_are_sanitized_once_and_the_override_wins() {
        // (PrintOwnershipMatrixTest `ipp attribute plan carries copies exactly once and sanitized`.)
        let copies = |requested: i32, over: Option<i32>| {
            let mut input = plan_input();
            input.copies = requested;
            input.copies_override = over;
            build_job_attribute_plan(&input).copies
        };
        assert_eq!(copies(5, None), 5);
        assert_eq!(copies(5000, None), 999);
        assert_eq!(copies(0, None), 1);
        assert_eq!(copies(-4, None), 1);
        assert_eq!(copies(5, Some(2)), 2);
        assert_eq!(attribute_copies(0), 1);
        assert_eq!(attribute_copies(999), 999);
    }


    #[test]
    fn copies_fallback_fires_only_when_the_endpoint_demonstrably_cannot_honour_copies() {
        // Catches a fallback that compounds jobs on silence: a printer that never reported
        // copies-supported would get the job once per copy on top of the attribute.
        // (PrintOwnershipMatrixTest `ipp copies fallback fires only when endpoint demonstrably
        // cannot honor copies`.)
        let fallback = copies_decision(3, true, false);
        assert_eq!(fallback.effective_copies, 1);
        assert!(fallback.fallback_authorized);
        assert_eq!(fallback.fallback_first, Some(2));
        assert_eq!(fallback.fallback_last, Some(3));

        let silent = copies_decision(3, false, false);
        assert_eq!(silent.effective_copies, 3);
        assert!(!silent.fallback_authorized);
        assert_eq!(silent.fallback_first, None);
        assert_eq!(silent.fallback_last, None);

        let supported = copies_decision(3, true, true);
        assert_eq!(supported.effective_copies, 3);
        assert!(!supported.fallback_authorized);

        let single = copies_decision(1, true, false);
        assert_eq!(single.effective_copies, 1);
        assert!(!single.fallback_authorized);
        assert_eq!(single.fallback_first, None);

        // The clamp applies before the decision, so an absurd request cannot authorize a range
        // that runs past what the attribute can carry.
        let huge = copies_decision(5000, true, false);
        assert_eq!(huge.fallback_last, Some(999));
        let zero = copies_decision(0, true, false);
        assert_eq!(zero.effective_copies, 1);
        assert!(!zero.fallback_authorized);
    }

    #[test]
    fn a_silent_endpoint_never_triggers_per_copy_compounding() {
        // (PrintOwnershipMatrixTest `framing transports repeat exactly the sanitized copy count`,
        // decision half.)
        let decision = copies_decision(3, false, false);
        assert_eq!(decision.effective_copies, 3);
        assert!(!decision.fallback_authorized);
        assert_eq!(decision.fallback_first, None);
    }

    #[test]
    fn the_page_range_is_the_filtered_document_when_one_exists() {
        // Catches the double application: a pre-filtered document that also carried page-ranges
        // would print the selection twice. (PrintOwnershipMatrixTest
        // `ten page doc range 2-3 with two copies prints the two pages exactly twice` and
        // `range 1-5 prints nothing outside pages one to five`, page-range half.)
        assert_eq!(effective_page_range(true, "2-3", "2-3"), "All");
        assert_eq!(effective_page_range(false, "1-5", "1-5"), "1-5");
        // The plan's own range wins over the payload's when both are set.
        assert_eq!(effective_page_range(false, "3-4", "1-5"), "3-4");
        assert_eq!(effective_page_range(false, "", "1-5"), "1-5");
        assert_eq!(effective_page_range(false, "", ""), "All");
        assert_eq!(effective_page_range(false, "   ", ""), "All");
    }

    #[test]
    fn tls_pin_store_set_lookup_clear_and_reject_malformed() {
        let fp = cert_sha256_hex(b"printer-cert");
        assert!(set_tls_pin("Printer.Local.", 443, &fp));
        assert_eq!(lookup_tls_pin("printer.local", 443), Some(fp));
        assert!(!set_tls_pin("printer.local", 443, "not-hex"));
        assert!(lookup_tls_pin("printer.local", 443).is_some(), "bad value must not clear the pin");
        assert!(set_tls_pin("printer.local", 443, ""));
        assert_eq!(lookup_tls_pin("printer.local", 443), None);
        assert_eq!(last_seen_tls_fingerprint("never-seen.local", 443), "");
    }

    use super::*;

    // §42.5, the approval half: the user approved the certificate the dialog showed, so the pin
    // goes into force for every address the engine may dial, and a self-signed connection on that
    // host may then carry credentials. The refusal half - a changed certificate logged once and
    // refused - is pinned by the mismatch tests above; this is the half nothing asserted.
    #[test]
    fn row_42_5_an_approval_puts_the_pin_in_force_for_the_host_and_every_alias() {
        // Catches an approval that stores the pin on one address only: one unpinned alias is
        // enough for the next handshake to accept any certificate.
        let approved = cert_sha256_hex(b"row425-approved-cert");
        for host in ["row425-approved.test", "row425-alias.test"] {
            assert!(set_tls_pin(host, 631, &approved), "the approval must store {host}");
            assert_eq!(lookup_tls_pin(host, 631), Some(approved.clone()));
        }
        // The engine now treats this host as trusted for credentials over a self-signed
        // connection; before the approval it refused to send them.
        assert!(!credentials_policy("https", true, false), "no pin: self-signed may not carry credentials");
        assert!(credentials_policy("https", true, lookup_tls_pin("row425-approved.test", 631).is_some()));
        // A plain-HTTP connection stays refused whatever the pin registry says: there is no
        // handshake for a pin to apply to.
        assert!(!credentials_policy("http", true, true));
    }

    #[test]
    fn row_42_5_a_pin_the_engine_did_not_take_leaves_no_pin_and_no_refusal() {
        // The caller stores the pin in the profile, tells the engine, and the engine refuses the
        // value. What the engine must report is "not taken" - not a mismatch - because a mismatch
        // means the printer presented a different certificate, which is a different event with a
        // different line in the log. Catches an engine that answers a bad pin with a refusal.
        let bad = "not-a-fingerprint";
        assert!(!set_tls_pin("row425-not-taken.test", 631, bad));
        assert_eq!(lookup_tls_pin("row425-not-taken.test", 631), None, "no pin in force");
        assert_eq!(
            last_tls_pin_mismatch("row425-not-taken.test", 631),
            None,
            "a pin the engine did not take is not a refusal"
        );
        let status: serde_json::Value =
            serde_json::from_str(&last_tls_status_json("row425-not-taken.test", 631)).expect("json");
        assert_eq!(status["pinned"], serde_json::json!(false));
        assert_eq!(status["pinMismatch"], serde_json::json!(false));
        assert_eq!(status["code"], serde_json::json!(""));
    }

    /// Row: the print path verified byte-for-byte against a reference output. Second reference,
    /// for the job-attributes group, where both historical bugs on this path lived (the inverted
    /// orientation enums and the forced PORTRAIT).
    ///
    /// The reference was written out by hand from RFC 8010 and RFC 8011; it was not read back from
    /// `build_print_job_request`, and no value in it was taken from the builder. Each attribute says
    /// where its bytes come from.
    ///
    /// DERIVED, NOT INDEPENDENT, and marked so: the ORDER of the attributes inside each group (the
    /// specification fixes the two required charset attributes first and the two group delimiters,
    /// but not the order of the rest), and the choice of the app's own values for requesting-user-name
    /// and job-name. What the reference proves independently is every tag, every name length, every
    /// value length and every value encoding: an enum sent as a keyword, an integer sent as an enum,
    /// a length off by one, a value truncated or padded, or an enum mapped backwards all fail it.
    ///
    /// The values are the ones a user picks in the app and deliberately not the defaults: landscape
    /// (4) rather than portrait (3), "fit" rather than the "auto" default, quality 5 rather than 4,
    /// two page ranges rather than one, two finishing enums rather than one. A builder that forces
    /// a value, or that drops an attribute the user chose, cannot pass.
    ///
    /// Not covered here, and left to the row rather than pretended done: media-col margins,
    /// number-up, media-type, job-password / job-hold-until (secure print, which has its own
    /// guards), and the PWG 5100.11 accounting names (job-account-id, job-accounting-user-id),
    /// which are operation attributes from a PWG document and not RFC 8011 attributes at all.
    #[test]
    fn the_job_attributes_match_a_reference_encoded_from_the_spec() {
        // The version bytes come from a process-global registry keyed by the printer's host, and
        // other tests compiled into the same binary can change it: printer_sim_wire adopts 2.0 for
        // its simulator, and this module is compiled into that binary too. This test uses a host no
        // other test touches and pins its version, so the reference cannot depend on run order.
        super::version_registry()
            .lock()
            .unwrap()
            .insert(super::version_host_key(URI), [0x01, 0x01]);

        let options = super::IppJobOptions {
            media: "iso_a4_210x297mm".to_string(),
            media_source: "tray-2".to_string(),
            sides: "two-sided-long-edge".to_string(),
            print_color_mode: "monochrome".to_string(),
            print_quality: 5,
            print_scaling: "fit".to_string(),
            page_range: "1-3,7".to_string(),
            orientation: "landscape".to_string(),
            finishings: vec!["staple".to_string(), "punch".to_string()],
            collate: "collated".to_string(),
            ..super::IppJobOptions::default()
        };
        const URI: &str = "ipp://10.91.1.7/ipp/print";
        let (request, _diag) = super::build_print_job_request(
            URI,
            42,
            "Quarterly",
            "application/pdf",
            b"%PDF-1.4",
            2,
            &options,
        );

        let expected: &[u8] = &[
            // IPP/1.1 (0x01 0x01), Print-Job (0x0002), request-id 42 (0x0000002a).
            // RFC 8010 §3.1.1, §3.1.2, §3.1.3. The version is 1.1 because this URI is plain
            // ipp:// and nothing has probed a version for this host in this process.
            0x01, 0x01, 0x00, 0x02, 0x00, 0x00, 0x00, 0x2a,
            // operation-attributes-tag. RFC 8010 §3.1.6.
            0x01,
            // attributes-charset, charset tag 0x47, name 18, value "utf-8" length 5.
            // RFC 8011 §4.1.4: it is the first operation attribute.
            0x47, 0x00, 0x12, 0x61, 0x74, 0x74, 0x72, 0x69, 0x62, 0x75, 0x74, 0x65,
            0x73, 0x2d, 0x63, 0x68, 0x61, 0x72, 0x73, 0x65, 0x74, 0x00, 0x05, 0x75,
            0x74, 0x66, 0x2d, 0x38,
            // attributes-natural-language, naturalLanguage tag 0x48, name 27, value "en" length 2.
            // RFC 8011 §4.1.4: it is the second operation attribute.
            0x48, 0x00, 0x1b, 0x61, 0x74, 0x74, 0x72, 0x69, 0x62, 0x75, 0x74, 0x65,
            0x73, 0x2d, 0x6e, 0x61, 0x74, 0x75, 0x72, 0x61, 0x6c, 0x2d, 0x6c, 0x61,
            0x6e, 0x67, 0x75, 0x61, 0x67, 0x65, 0x00, 0x02, 0x65, 0x6e,
            // printer-uri, uri tag 0x45, name 11, value "ipp://10.91.1.7/ipp/print" length 25.
            // RFC 8011 §4.1.5: required in every request, and its syntax is uri.
            0x45, 0x00, 0x0b, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x65, 0x72, 0x2d, 0x75,
            0x72, 0x69, 0x00, 0x19, 0x69, 0x70, 0x70, 0x3a, 0x2f, 0x2f, 0x31, 0x30,
            0x2e, 0x39, 0x31, 0x2e, 0x31, 0x2e, 0x37, 0x2f, 0x69, 0x70, 0x70, 0x2f,
            0x70, 0x72, 0x69, 0x6e, 0x74,
            // requesting-user-name, nameWithoutLanguage tag 0x42, name 20, value length 10.
            // RFC 8011 §5.4.3. DERIVED: the value "tolbaprint" is this app's own name for itself.
            0x42, 0x00, 0x14, 0x72, 0x65, 0x71, 0x75, 0x65, 0x73, 0x74, 0x69, 0x6e,
            0x67, 0x2d, 0x75, 0x73, 0x65, 0x72, 0x2d, 0x6e, 0x61, 0x6d, 0x65, 0x00,
            0x0a, 0x74, 0x6f, 0x6c, 0x62, 0x61, 0x70, 0x72, 0x69, 0x6e, 0x74,
            // ipp-attribute-fidelity, boolean tag 0x22, name 22, one octet true.
            // RFC 8011 §4.1.8. Sent because this job promises a finishing (staple and punch);
            // a job that promises none of the three settings does not carry it.
            0x22, 0x00, 0x16, 0x69, 0x70, 0x70, 0x2d, 0x61, 0x74, 0x74, 0x72, 0x69,
            0x62, 0x75, 0x74, 0x65, 0x2d, 0x66, 0x69, 0x64, 0x65, 0x6c, 0x69, 0x74,
            0x79, 0x00, 0x01, 0x01,
            // job-name, nameWithoutLanguage tag 0x42, name 8, value "Quarterly" length 9.
            // RFC 8011 §5.4.4. DERIVED: the value is this test's own input document name.
            0x42, 0x00, 0x08, 0x6a, 0x6f, 0x62, 0x2d, 0x6e, 0x61, 0x6d, 0x65, 0x00,
            0x09, 0x51, 0x75, 0x61, 0x72, 0x74, 0x65, 0x72, 0x6c, 0x79,
            // document-format, mimeMediaType tag 0x49, name 15, value "application/pdf" length 15.
            // RFC 8011 §4.1.7.
            0x49, 0x00, 0x0f, 0x64, 0x6f, 0x63, 0x75, 0x6d, 0x65, 0x6e, 0x74, 0x2d,
            0x66, 0x6f, 0x72, 0x6d, 0x61, 0x74, 0x00, 0x0f, 0x61, 0x70, 0x70, 0x6c,
            0x69, 0x63, 0x61, 0x74, 0x69, 0x6f, 0x6e, 0x2f, 0x70, 0x64, 0x66,
            // job-attributes-tag. RFC 8010 §3.1.6.
            0x02,
            // copies, integer tag 0x21, name 6, value 4 bytes = 2. RFC 8011 §5.2.2.
            0x21, 0x00, 0x06, 0x63, 0x6f, 0x70, 0x69, 0x65, 0x73, 0x00, 0x04, 0x00,
            0x00, 0x00, 0x02,
            // media, keyword tag 0x44, name 5, value "iso_a4_210x297mm" length 16.
            // RFC 8011 §5.2.3 (media), PWG 5101.1 for the keyword itself.
            0x44, 0x00, 0x05, 0x6d, 0x65, 0x64, 0x69, 0x61, 0x00, 0x10, 0x69, 0x73,
            0x6f, 0x5f, 0x61, 0x34, 0x5f, 0x32, 0x31, 0x30, 0x78, 0x32, 0x39, 0x37,
            0x6d, 0x6d,
            // media-source, keyword tag 0x44, name 12, value "tray-2" length 6.
            // RFC 8011 §5.2.4 (media-source), PWG 5101.1 for the keyword.
            0x44, 0x00, 0x0c, 0x6d, 0x65, 0x64, 0x69, 0x61, 0x2d, 0x73, 0x6f, 0x75,
            0x72, 0x63, 0x65, 0x00, 0x06, 0x74, 0x72, 0x61, 0x79, 0x2d, 0x32,
            // sides, keyword tag 0x44, name 5, value "two-sided-long-edge" length 19.
            // RFC 8011 §5.2.8.
            0x44, 0x00, 0x05, 0x73, 0x69, 0x64, 0x65, 0x73, 0x00, 0x13, 0x74, 0x77,
            0x6f, 0x2d, 0x73, 0x69, 0x64, 0x65, 0x64, 0x2d, 0x6c, 0x6f, 0x6e, 0x67,
            0x2d, 0x65, 0x64, 0x67, 0x65,
            // print-color-mode, keyword tag 0x44, name 16, value "monochrome" length 10.
            // RFC 8011 §5.2.6 (print-color-mode), PWG 5100.13 for the keyword.
            0x44, 0x00, 0x10, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x2d, 0x63, 0x6f, 0x6c,
            0x6f, 0x72, 0x2d, 0x6d, 0x6f, 0x64, 0x65, 0x00, 0x0a, 0x6d, 0x6f, 0x6e,
            0x6f, 0x63, 0x68, 0x72, 0x6f, 0x6d, 0x65,
            // print-quality, enum tag 0x23, name 13, 4-byte enum 5 = high.
            // RFC 8011 §5.2.7: 3 = draft, 4 = normal, 5 = high. Not the 4 default.
            0x23, 0x00, 0x0d, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x2d, 0x71, 0x75, 0x61,
            0x6c, 0x69, 0x74, 0x79, 0x00, 0x04, 0x00, 0x00, 0x00, 0x05,
            // print-scaling, keyword tag 0x44, name 13, value "fit" length 3.
            // RFC 8011 §5.2.9: auto | auto-fit | fill | fit | none. Not the auto default.
            0x44, 0x00, 0x0d, 0x70, 0x72, 0x69, 0x6e, 0x74, 0x2d, 0x73, 0x63, 0x61,
            0x6c, 0x69, 0x6e, 0x67, 0x00, 0x03, 0x66, 0x69, 0x74,
            // page-ranges, rangeOfInteger tag 0x33, name 11, first value 8 bytes = 1..3,
            // then the second range 7..7 as an additional value: tag 0x33, name length 0,
            // value length 8. RFC 8011 §5.2.5 (1setOf rangeOfInteger), RFC 8010 §3.1.5
            // for the additional value with a zero-length name.
            0x33, 0x00, 0x0b, 0x70, 0x61, 0x67, 0x65, 0x2d, 0x72, 0x61, 0x6e, 0x67,
            0x65, 0x73, 0x00, 0x08, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x03,
            0x33, 0x00, 0x00, 0x00, 0x08, 0x00, 0x00, 0x00, 0x07, 0x00, 0x00, 0x00,
            0x07,
            // orientation-requested, enum tag 0x23, name 21, 4-byte enum 4 = landscape.
            // RFC 8011 §5.3.6: 3 = portrait, 4 = landscape, 5 = reverse-landscape,
            // 6 = reverse-portrait. This is the attribute the inverted-enum bug reversed.
            0x23, 0x00, 0x15, 0x6f, 0x72, 0x69, 0x65, 0x6e, 0x74, 0x61, 0x74, 0x69,
            0x6f, 0x6e, 0x2d, 0x72, 0x65, 0x71, 0x75, 0x65, 0x73, 0x74, 0x65, 0x64,
            0x00, 0x04, 0x00, 0x00, 0x00, 0x04,
            // finishings, enum tag 0x23, name 10, first enum 4 = staple, then the second
            // enum 5 = punch as an additional value (zero-length name). RFC 8011 §5.3.4:
            // 3 = none, 4 = staple, 5 = punch. Both in one attribute, not two attributes.
            0x23, 0x00, 0x0a, 0x66, 0x69, 0x6e, 0x69, 0x73, 0x68, 0x69, 0x6e, 0x67,
            0x73, 0x00, 0x04, 0x00, 0x00, 0x00, 0x04, 0x23, 0x00, 0x00, 0x00, 0x04,
            0x00, 0x00, 0x00, 0x05,
            // multiple-document-handling, keyword tag 0x44, name 26,
            // value "separate-documents-collated-copies" length 34. RFC 8011 §5.3.5: the
            // keyword for a collated multi-document job.
            0x44, 0x00, 0x1a, 0x6d, 0x75, 0x6c, 0x74, 0x69, 0x70, 0x6c, 0x65, 0x2d,
            0x64, 0x6f, 0x63, 0x75, 0x6d, 0x65, 0x6e, 0x74, 0x2d, 0x68, 0x61, 0x6e,
            0x64, 0x6c, 0x69, 0x6e, 0x67, 0x00, 0x22, 0x73, 0x65, 0x70, 0x61, 0x72,
            0x61, 0x74, 0x65, 0x2d, 0x64, 0x6f, 0x63, 0x75, 0x6d, 0x65, 0x6e, 0x74,
            0x73, 0x2d, 0x63, 0x6f, 0x6c, 0x6c, 0x61, 0x74, 0x65, 0x64, 0x2d, 0x63,
            0x6f, 0x70, 0x69, 0x65, 0x73,
            // end-of-attributes-tag. RFC 8010 §3.1.7. The document follows immediately.
            0x03,
        ];

        assert!(
            request.starts_with(expected),
            "the job attributes are not the bytes the spec requires\n  expected {} bytes: {:02x?}\n  got:                  {:02x?}",
            expected.len(),
            expected,
            &request[..request.len().min(expected.len())]
        );
        // The document follows the end-of-attributes tag, and these 8 bytes are the whole of it.
        assert_eq!(
            &request[expected.len()..],
            b"%PDF-1.4",
            "the document must follow the attributes verbatim and be the whole tail"
        );
        super::version_registry()
            .lock()
            .unwrap()
            .remove(&super::version_host_key(URI));
    }

    #[test]
    fn base64_encode_matches_rfc4648_vectors() {
        assert_eq!(base64_encode(b""), "");
        assert_eq!(base64_encode(b"f"), "Zg==");
        assert_eq!(base64_encode(b"fo"), "Zm8=");
        assert_eq!(base64_encode(b"foo"), "Zm9v");
        assert_eq!(base64_encode(b"foob"), "Zm9vYg==");
        assert_eq!(base64_encode(b"Aladdin:open sesame"), "QWxhZGRpbjpvcGVuIHNlc2FtZQ==");
    }

    /// The rule this pins used to be narrower: credentials were withheld only on an unpinned
    /// self-signed TLS connection, and a plain `ipp://` printer was sent its password in the clear.
    #[test]
    fn credentials_are_withheld_on_cleartext_and_on_unpinned_self_signed_tls() {
        // No TLS, no Basic header: a pin cannot apply to a connection with no handshake.
        assert!(!credentials_policy("http", false, false));
        assert!(!credentials_policy("http", true, false));
        assert!(!credentials_policy("http", false, true));
        assert!(!credentials_policy("http", true, true));
        // https + self-signed allowed + no pin: first-use trust, nothing secret goes out.
        assert!(!credentials_policy("https", true, false));
        // pinned, or a normally validated certificate: sent.
        assert!(credentials_policy("https", true, true));
        assert!(credentials_policy("https", false, false));
    }

    #[test]
    fn a_document_waits_for_a_trusted_certificate_and_a_probe_does_not() {
        // First use of a self-signed printer: the document waits, the probe goes through so the app
        // can show the fingerprint.
        assert!(document_needs_a_trusted_certificate(true, true, false));
        assert!(!document_needs_a_trusted_certificate(false, true, false));
        // Once the user trusts it, the document goes.
        assert!(!document_needs_a_trusted_certificate(true, true, true));
        // A normally validated certificate is already trusted; a plain job on a validated
        // connection is untouched by this rule.
        assert!(!document_needs_a_trusted_certificate(true, false, false));
        // And a probe on a trusted connection is still a probe.
        assert!(!document_needs_a_trusted_certificate(false, true, true));
    }

    #[test]
    fn credentials_follow_the_pin_registry() {
        let host = "cred-policy-test.local";
        // Cleartext is refused even with a pin stored: the registry is about TLS, not about http.
        let http_host = "cred-policy-http-test.local";
        assert!(set_tls_pin(http_host, 631, &cert_sha256_hex(b"cred-policy-http-test")));
        assert!(!credentials_may_be_sent("http", true, http_host, 631));
        assert!(!credentials_may_be_sent("http", false, http_host, 631));
        assert!(!credentials_may_be_sent("https", true, host, 443));
        let fp = cert_sha256_hex(b"cred-policy-test");
        assert!(set_tls_pin(host, 443, &fp));
        assert!(credentials_may_be_sent("https", true, host, 443));
        assert!(set_tls_pin(host, 443, ""));
        assert!(!credentials_may_be_sent("https", true, host, 443));
    }

    #[test]
    fn basic_auth_header_has_expected_shape() {
        assert_eq!(
            basic_auth_header("Aladdin", "open sesame"),
            "Authorization: Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==\r\n"
        );
    }

    #[test]
    fn credential_registry_round_trips_and_clears() {
        set_ipp_credentials("Printer.Local.", 631, "u", "p");
        assert_eq!(
            lookup_ipp_credentials("printer.local", 631),
            Some(("u".to_string(), "p".to_string()))
        );
        assert_eq!(lookup_ipp_credentials("printer.local", 632), None);
        set_ipp_credentials("printer.local", 631, "", "");
        assert_eq!(lookup_ipp_credentials("printer.local", 631), None);
    }

    #[test]
    fn parse_page_ranges_supports_multiple_segments() {
        assert_eq!(parse_page_ranges("1-2,4,7-9"), vec![(1, 2), (4, 4), (7, 9)]);
        assert_eq!(parse_page_ranges(" 5 "), vec![(5, 5)]);
    }

    #[test]
    fn a_job_that_never_asked_for_a_margin_sends_no_media_col() {
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &IppJobOptions::default(),
        );
        assert!(
            !request.windows(9).any(|w| w == b"media-col"),
            "absent margin must send no media-col attribute at all"
        );
    }

    #[test]
    fn a_reverse_order_job_against_a_printer_that_advertises_it_carries_page_delivery() {
        // 34.26.b: the printer said it can do reverse order, so the job asks for it - the attribute
        // and its keyword both on the wire, and the diagnostic says the request carried it.
        let options = IppJobOptions {
            page_delivery: "reverse-order".to_string(),
            page_delivery_supported: vec![
                "standard".to_string(),
                "reverse-order".to_string(),
                "same-order-reverse".to_string(),
            ],
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(
            request.windows(13).any(|w| w == b"page-delivery"),
            "the attribute must be on the wire"
        );
        assert!(
            request.windows(13).any(|w| w == b"reverse-order"),
            "the keyword must be on the wire"
        );
        assert!(diag.has_page_delivery, "the request carried page-delivery");
        assert!(diag.page_delivery_note.is_empty(), "nothing was withheld: {}", diag.page_delivery_note);
    }

    #[test]
    fn a_reverse_order_job_against_a_printer_that_does_not_advertise_it_says_so() {
        // 34.26.b: the printer never said it could do reverse order, so the job does not ask - and the
        // note names what the printer did report, so the app can say why the chips are absent.
        let options = IppJobOptions {
            page_delivery: "reverse-order".to_string(),
            page_delivery_supported: vec!["standard".to_string()],
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(
            !request.windows(13).any(|w| w == b"page-delivery"),
            "an unadvertised delivery order must not be encoded"
        );
        assert!(!diag.has_page_delivery);
        assert!(
            diag.page_delivery_note.contains("reverse-order")
                && diag.page_delivery_note.contains("standard")
                && diag.page_delivery_note.contains("nothing was substituted"),
            "the note must name the keyword, what was advertised and that nothing was substituted: {}",
            diag.page_delivery_note
        );
    }

    #[test]
    fn a_delivery_word_the_app_cannot_map_is_not_sent_and_is_reported() {
        let options = IppJobOptions {
            page_delivery: "backwards".to_string(),
            page_delivery_supported: vec!["backwards".to_string()],
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(!request.windows(13).any(|w| w == b"page-delivery"));
        assert!(!diag.has_page_delivery);
        assert!(
            diag.page_delivery_note.contains("backwards"),
            "the note names the word it could not map: {}",
            diag.page_delivery_note
        );
    }

    #[test]
    fn a_job_that_asked_for_no_delivery_order_sends_no_page_delivery() {
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &IppJobOptions::default(),
        );
        assert!(!request.windows(13).any(|w| w == b"page-delivery"));
        assert!(diag.page_delivery_note.is_empty(), "silence is not a withheld request");
    }

    #[test]
    fn a_zero_margin_is_sent_as_a_real_zero() {
        // 34.26: absent is not zero. An explicit 0 mm is a value on IPP and goes out as one, while
        // None stays silent - the two must never collapse into each other.
        let options = IppJobOptions {
            margin_top: Some(0),
            margin_bottom: Some(0),
            margin_left: Some(0),
            margin_right: Some(0),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(request.windows(9).any(|w| w == b"media-col"));
        for member in [
            "media-top-margin",
            "media-bottom-margin",
            "media-left-margin",
            "media-right-margin",
        ] {
            assert!(
                request.windows(member.len()).any(|w| w == member.as_bytes()),
                "media-col must carry {member}"
            );
        }
        // Zero in hundredths of a millimetre, as a four-byte big-endian integer.
        assert!(request.windows(4).any(|w| w == 0i32.to_be_bytes()));
    }

    #[test]
    fn a_chosen_number_up_is_sent_as_a_job_attribute() {
        // 6.19: the number the user picked, when the printer advertised it, travels as number-up.
        let options = IppJobOptions {
            pages_per_sheet: Some(4),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(
            request.windows(9).any(|w| w == b"number-up"),
            "the request must carry number-up when the user asked for 4-up"
        );
        assert!(request.windows(4).any(|w| w == 4i32.to_be_bytes()));
    }

    #[test]
    fn one_up_and_no_choice_send_no_number_up_attribute() {
        // Absent is not one-up: a job that asked for nothing must not say number-up=1.
        for pages in [None, Some(1)] {
            let options = IppJobOptions {
                pages_per_sheet: pages,
                ..IppJobOptions::default()
            };
            let (request, _) = build_print_job_request(
                "ipp://127.0.0.1:631/ipp/print",
                7,
                "doc.pdf",
                "application/pdf",
                b"%PDF-1.7",
                1,
                &options,
            );
            assert!(
                !request.windows(9).any(|w| w == b"number-up"),
                "no number-up attribute for {pages:?}"
            );
        }
    }

    #[test]
    fn a_margin_travels_in_hundredths_of_a_millimetre() {
        let options = IppJobOptions {
            margin_top: Some(500),
            margin_bottom: Some(500),
            margin_left: Some(500),
            margin_right: Some(500),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(request.windows(4).any(|w| w == 500i32.to_be_bytes()));
    }

    #[test]
    fn parse_page_ranges_rejects_invalid_segments() {
        assert!(parse_page_ranges("0-3").is_empty());
        assert!(parse_page_ranges("3-1").is_empty());
        assert!(parse_page_ranges("abc").is_empty());
        assert!(parse_page_ranges("1-2,7-").is_empty());
    }

    #[test]
    fn append_optional_page_range_encodes_all_segments() {
        let options = IppJobOptions {
            page_range: "1-2,4,7-9".to_string(),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_page_ranges);
        let parsed = parse_ipp_response(&request).expect("request should parse");
        let ranges = extract_attribute_values(&parsed.attributes, "page-ranges");
        assert_eq!(ranges, vec!["1-2", "4-4", "7-9"]);
    }

    #[test]
    fn print_job_request_encodes_orientation_requested_enum() {
        // The registry's numbers: 3 is portrait, 4 is landscape (IANA IPP registrations,
        // `orientation-requested,3,portrait` and `orientation-requested,4,landscape`,
        // both [RFC 8011]). This loop asserted the reverse until the inversion was found.
        for (token, expected_enum) in [("portrait", 3), ("landscape", 4)] {
            let options = IppJobOptions {
                orientation: token.to_string(),
                ..IppJobOptions::default()
            };
            let (request, diag) = build_print_job_request(
                "ipp://127.0.0.1:631/ipp/print",
                7,
                "doc.pdf",
                "application/pdf",
                b"%PDF-1.7",
                1,
                &options,
            );
            assert!(diag.has_orientation_requested);
            assert!(diag.orientation_note.is_empty());
            let parsed = parse_ipp_response(&request).expect("request should parse");
            assert_eq!(
                extract_attribute_values(&parsed.attributes, "orientation-requested"),
                vec![expected_enum.to_string()]
            );
        }
    }

    #[test]
    fn print_job_request_omits_orientation_when_auto() {
        for empty in ["", "   ", "AUTO", "auto"] {
            let options = IppJobOptions {
                orientation: empty.to_string(),
                ..IppJobOptions::default()
            };
            let (request, diag) = build_print_job_request(
                "ipp://127.0.0.1:631/ipp/print",
                7,
                "doc.pdf",
                "application/pdf",
                b"%PDF-1.7",
                1,
                &options,
            );
            assert!(!diag.has_orientation_requested);
            assert!(diag.orientation_note.is_empty(), "AUTO is not an error");
            let parsed = parse_ipp_response(&request).expect("request should parse");
            assert!(extract_attribute_values(&parsed.attributes, "orientation-requested").is_empty());
        }
    }

    #[test]
    fn print_job_request_rejects_invalid_orientation_with_note() {
        for invalid in ["reverse-landscape", "sideways", "3"] {
            let options = IppJobOptions {
                orientation: invalid.to_string(),
                ..IppJobOptions::default()
            };
            let (request, diag) = build_print_job_request(
                "ipp://127.0.0.1:631/ipp/print",
                7,
                "doc.pdf",
                "application/pdf",
                b"%PDF-1.7",
                1,
                &options,
            );
            // Omitted attribute + diagnostics note (mirror into the operation result).
            assert!(!diag.has_orientation_requested);
            assert!(
                diag.orientation_note.contains(invalid),
                "note must name the rejected token, got: {}",
                diag.orientation_note
            );
            let parsed = parse_ipp_response(&request).expect("request should parse");
            assert!(extract_attribute_values(&parsed.attributes, "orientation-requested").is_empty());
        }
    }

    fn build_with(options: &IppJobOptions) -> (Vec<u8>, IppRequestDiagnostics) {
        build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            options,
        )
    }

    fn contains(haystack: &[u8], needle: &[u8]) -> bool {
        haystack.windows(needle.len()).any(|w| w == needle)
    }

    #[test]
    fn secure_print_sends_job_password_octets_and_encryption_none() {
        let options = IppJobOptions {
            job_password: "4821".to_string(),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_with(&options);
        assert!(diag.has_job_password);
        // tag 0x30, name "job-password", value length 4, value "4821"
        let mut expected = vec![0x30, 0x00, 12];
        expected.extend_from_slice(b"job-password");
        expected.extend_from_slice(&[0x00, 0x04]);
        expected.extend_from_slice(b"4821");
        assert!(contains(&request, &expected));
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-password-encryption"),
            vec!["none"]
        );
    }

    /// Encoder-level guarantee only: an unusable PIN or hold value is never altered.
    /// The send path refuses such a job before this runs (validate_secure_print_options),
    /// so this omission is defence in depth, not the contract: a secure job is never sent
    /// without its PIN.
    #[test]
    fn invalid_pin_is_omitted_never_altered() {
        let too_long = "9".repeat(256);
        let bad_pins: Vec<&str> = vec!["", "12\n34", "caf\u{e9}", too_long.as_str()];
        for bad in bad_pins {
            let options = IppJobOptions {
                job_password: bad.to_string(),
                ..IppJobOptions::default()
            };
            let (request, diag) = build_with(&options);
            assert!(!diag.has_job_password);
            assert!(!contains(&request, b"job-password"));
        }
    }

    #[test]
    fn invalid_pin_or_hold_is_refused_not_dropped() {
        let too_long = "9".repeat(256);
        for bad in ["12\n34", "caf\u{e9}", too_long.as_str()] {
            let options = IppJobOptions { job_password: bad.to_string(), ..IppJobOptions::default() };
            let err = validate_secure_print_options(&options, "https", false, true).unwrap_err();
            assert_eq!(err.0, "INVALID_JOB_PASSWORD");
        }
        for bad in ["Indefinite", "a b", "x;y"] {
            let options = IppJobOptions { job_hold_until: bad.to_string(), ..IppJobOptions::default() };
            let err = validate_secure_print_options(&options, "http", false, false).unwrap_err();
            assert_eq!(err.0, "INVALID_JOB_HOLD_UNTIL");
        }
        // Blank values mean "not a secure job" / "print now" and stay allowed.
        for blank in ["", "  "] {
            let options = IppJobOptions { job_hold_until: blank.to_string(), ..IppJobOptions::default() };
            assert!(validate_secure_print_options(&options, "http", false, false).is_ok());
        }
    }

    #[test]
    fn pin_needs_ipps_and_a_trusted_certificate() {
        let options = IppJobOptions { job_password: "4821".to_string(), ..IppJobOptions::default() };
        assert_eq!(
            validate_secure_print_options(&options, "http", false, false).unwrap_err().0,
            "SECURE_PRINT_REQUIRES_IPPS"
        );
        assert_eq!(
            validate_secure_print_options(&options, "https", true, false).unwrap_err().0,
            "TLS_PIN_REQUIRED_FOR_SECURE_PRINT"
        );
        assert!(validate_secure_print_options(&options, "https", true, true).is_ok());
        assert!(validate_secure_print_options(&options, "https", false, false).is_ok());
        // A plain job (no PIN, no hold) is never blocked by this check.
        assert!(validate_secure_print_options(&IppJobOptions::default(), "http", true, false).is_ok());
    }

    /// A job the app marked secure must never go out without its PIN. The refusal is the whole
    /// point: a downgrade to an open print is the failure mode secure print exists to stop.
    #[test]
    fn a_secure_job_without_a_pin_is_refused_not_printed_openly() {
        let requested_without_pin = IppJobOptions {
            secure_print_requested: true,
            ..IppJobOptions::default()
        };
        let err = validate_secure_print_options(&requested_without_pin, "https", false, true).unwrap_err();
        assert_eq!(err.0, "SECURE_PRINT_PIN_MISSING");
        // Refused whatever the transport: an encrypted connection does not make an open print safe.
        assert_eq!(
            validate_secure_print_options(&requested_without_pin, "http", false, false).unwrap_err().0,
            "SECURE_PRINT_PIN_MISSING"
        );
        // Requested and carrying a PIN: the PIN rules apply as before and the job is allowed.
        let requested_with_pin = IppJobOptions {
            secure_print_requested: true,
            job_password: "4821".to_string(),
            ..IppJobOptions::default()
        };
        assert!(validate_secure_print_options(&requested_with_pin, "https", false, true).is_ok());
        // Not requested and no PIN: an ordinary job, untouched by this rule.
        assert!(validate_secure_print_options(&IppJobOptions::default(), "http", false, false).is_ok());
    }

    #[test]
    fn job_hold_until_keyword_is_sent_only_when_well_formed() {
        let ok = IppJobOptions {
            job_hold_until: "indefinite".to_string(),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_with(&ok);
        assert!(diag.has_job_hold_until);
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-hold-until"),
            vec!["indefinite"]
        );
        for bad in ["", "  ", "Indefinite", "a b", "x;y"] {
            let options = IppJobOptions {
                job_hold_until: bad.to_string(),
                ..IppJobOptions::default()
            };
            let (req, d) = build_with(&options);
            assert!(!d.has_job_hold_until);
            assert!(!contains(&req, b"job-hold-until"));
        }
    }

    #[test]
    fn debug_output_never_contains_the_pin() {
        let options = IppJobOptions {
            job_password: "s3cr3tPIN".to_string(),
            ..IppJobOptions::default()
        };
        let text = format!("{:?}", options);
        assert!(!text.contains("s3cr3tPIN"));
        assert!(text.contains("<redacted>"));
    }

    #[test]
    fn default_options_send_no_secure_print_attributes() {
        let (request, diag) = build_with(&IppJobOptions::default());
        assert!(!diag.has_job_password && !diag.has_job_hold_until);
        assert!(!contains(&request, b"job-password"));
        assert!(!contains(&request, b"job-hold-until"));
    }

    #[test]
    fn print_job_request_encodes_media_type_keyword() {
        let options = IppJobOptions {
            media_type: "photographic".to_string(),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_media_type);
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "media-type"),
            vec!["photographic"]
        );
    }

    #[test]
    fn print_job_request_omits_media_type_when_blank() {
        // Rust is a passthrough for any non-empty token; the Auto/UNKNOWN -> omit
        // mapping lives in the Kotlin plan builder (TransportOwnership).
        for blank in ["", "   "] {
            let options = IppJobOptions {
                media_type: blank.to_string(),
                ..IppJobOptions::default()
            };
            let (request, diag) = build_print_job_request(
                "ipp://127.0.0.1:631/ipp/print",
                7,
                "doc.pdf",
                "application/pdf",
                b"%PDF-1.7",
                1,
                &options,
            );
            assert!(!diag.has_media_type);
            let parsed = parse_ipp_response(&request).expect("request should parse");
            assert!(extract_attribute_values(&parsed.attributes, "media-type").is_empty());
        }
    }

    #[test]
    fn get_job_attributes_request_encodes_target_job_and_requested_attributes() {
        let request = build_get_job_attributes_request("ipp://192.168.1.50:631/ipp/print", 42, 9);
        // version 1.1, op-code 0x0009, request-id
        assert_eq!(&request[0..2], &[0x01, 0x01]);
        assert_eq!(u16::from_be_bytes([request[2], request[3]]), OP_GET_JOB_ATTRIBUTES);
        let request_id_bytes: [u8; 4] = request[4..8].try_into().unwrap();
        assert_eq!(u32::from_be_bytes(request_id_bytes), 9);

        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(parsed.job_id, 42);
        assert_eq!(extract_attribute_values(&parsed.attributes, "printer-uri"),
            vec!["ipp://192.168.1.50:631/ipp/print"]);
        let requested = extract_attribute_values(&parsed.attributes, "requested-attributes");
        for expected in [
            "job-id",
            "job-state",
            "job-state-reasons",
            "job-impressions-completed",
            "job-media-sheets-completed",
        ] {
            assert!(
                requested.iter().any(|value| value == expected),
                "requested-attributes should include {expected}"
            );
        }
    }

    #[test]
    fn the_unfiltered_retry_request_has_no_requested_attributes_and_the_normal_one_does() {
        let uri = "ipp://192.168.1.50:631/ipp/print";
        let filtered = build_get_printer_attributes_request_with(uri, 9, true);
        let unfiltered = build_get_printer_attributes_request_with(uri, 9, false);
        assert!(contains(&filtered, b"requested-attributes"));
        assert!(!contains(&unfiltered, b"requested-attributes"));
        assert!(contains(&unfiltered, b"printer-uri"), "it is still a valid Get-Printer-Attributes");
        assert_eq!(filtered, build_get_printer_attributes_request(uri, 9));
    }

    #[test]
    fn get_printer_attributes_request_names_the_scaling_margin_and_accounting_attributes() {
        let request = build_get_printer_attributes_request("ipp://192.168.1.50:631/ipp/print", 9);
        let parsed = parse_ipp_response(&request).expect("request should parse");
        let requested = extract_attribute_values(&parsed.attributes, "requested-attributes");
        for expected in [
            "print-scaling-supported",
            "media-bottom-margin-supported",
            "media-left-margin-supported",
            "media-right-margin-supported",
            "media-top-margin-supported",
            "job-creation-attributes-supported",
            "job-account-id-supported",
            "job-accounting-user-id-supported",
        ] {
            assert!(
                requested.iter().any(|value| value == expected),
                "requested-attributes should include {expected}"
            );
            assert!(contains(&request, expected.as_bytes()), "{expected} is not on the wire");
        }
        // Each name is asked for once.
        let mut sorted = requested.clone();
        sorted.sort();
        let before = sorted.len();
        sorted.dedup();
        assert_eq!(before, sorted.len(), "a requested attribute is listed twice");
    }

    #[test]
    fn scaling_margin_and_accounting_values_reach_result_attributes_like_the_others() {
        let mut body = vec![0x02, 0x00, 0x00, 0x00];
        body.extend_from_slice(&3u32.to_be_bytes());
        body.push(TAG_PRINTER_ATTRIBUTES);
        append_attr_string(&mut body, TAG_KEYWORD, "print-scaling-supported", "auto");
        append_additional_attr_value(&mut body, TAG_KEYWORD, "fit");
        append_attr_integer(&mut body, "media-top-margin-supported", 0);
        append_additional_attr_value_integer_for_test(&mut body, 635);
        append_attr_integer(&mut body, "media-bottom-margin-supported", 423);
        append_attr_integer(&mut body, "media-left-margin-supported", 317);
        append_attr_integer(&mut body, "media-right-margin-supported", 317);
        append_attr_string(&mut body, TAG_KEYWORD, "job-creation-attributes-supported", "copies");
        append_additional_attr_value(&mut body, TAG_KEYWORD, "job-account-id");
        for name in ["job-account-id-supported", "job-accounting-user-id-supported"] {
            body.push(TAG_BOOLEAN);
            body.extend_from_slice(&(name.len() as u16).to_be_bytes());
            body.extend_from_slice(name.as_bytes());
            body.extend_from_slice(&1u16.to_be_bytes());
            body.push(1);
        }
        body.push(TAG_END_OF_ATTRIBUTES);
        let parsed = parse_ipp_response(&body).expect("parses");
        let input = accounting_test_input();
        let mut result = base_result("Get-Printer-Attributes", &input, "trace-attrs");
        apply_parsed_response(&mut result, &parsed);
        let vals = |n: &str| extract_attribute_values(&result.attributes, n);
        assert_eq!(vals("print-scaling-supported"), vec!["auto", "fit"]);
        assert_eq!(vals("media-top-margin-supported"), vec!["0", "635"]);
        assert_eq!(vals("media-bottom-margin-supported"), vec!["423"]);
        assert_eq!(vals("media-left-margin-supported"), vec!["317"]);
        assert_eq!(vals("media-right-margin-supported"), vec!["317"]);
        assert_eq!(vals("job-creation-attributes-supported"), vec!["copies", "job-account-id"]);
        assert_eq!(vals("job-account-id-supported"), vec!["true"]);
        assert_eq!(vals("job-accounting-user-id-supported"), vec!["true"]);
        assert!(result
            .attributes
            .iter()
            .all(|e| e.group == "printer-attributes"));
    }

    /// An integer additional value: empty name, four big-endian bytes.
    fn append_additional_attr_value_integer_for_test(out: &mut Vec<u8>, value: i32) {
        out.push(TAG_INTEGER);
        out.extend_from_slice(&0u16.to_be_bytes());
        out.extend_from_slice(&4u16.to_be_bytes());
        out.extend_from_slice(&value.to_be_bytes());
    }

    #[test]
    fn a_reply_with_hundreds_of_values_is_not_cut_off() {
        let mut body = vec![0x02, 0x00, 0x00, 0x00];
        body.extend_from_slice(&3u32.to_be_bytes());
        body.push(TAG_PRINTER_ATTRIBUTES);
        append_attr_string(&mut body, TAG_KEYWORD, "media-supported", "m0");
        for i in 1..300 {
            append_additional_attr_value(&mut body, TAG_KEYWORD, &format!("m{i}"));
        }
        append_attr_string(&mut body, TAG_KEYWORD, "print-scaling-supported", "fit");
        body.push(TAG_END_OF_ATTRIBUTES);
        let parsed = parse_ipp_response(&body).expect("parses");
        assert_eq!(extract_attribute_values(&parsed.attributes, "media-supported").len(), 300);
        assert_eq!(extract_attribute_values(&parsed.attributes, "print-scaling-supported"), vec!["fit"]);
    }

    #[test]
    fn get_printer_attributes_request_names_copies_default() {
        assert_requested_and_on_wire("copies-default");
    }

    #[test]
    fn get_printer_attributes_request_names_multiple_document_handling_supported() {
        assert_requested_and_on_wire("multiple-document-handling-supported");
    }

    #[test]
    fn get_printer_attributes_request_names_page_delivery_supported() {
        // 34.26.b: without this the capability is filtered out of the reply and the app's control is
        // empty on every printer, which is exactly how the half would land looking complete.
        assert_requested_and_on_wire("page-delivery-supported");
    }

    #[test]
    fn get_printer_attributes_request_names_number_up_supported() {
        assert_requested_and_on_wire("number-up-supported");
    }

    #[test]
    fn get_printer_attributes_request_names_print_color_mode_supported() {
        assert_requested_and_on_wire("print-color-mode-supported");
    }

    /// One name: in requested-attributes and present in the encoded request bytes.
    fn assert_requested_and_on_wire(name: &str) {
        let request = build_get_printer_attributes_request("ipp://192.168.1.50:631/ipp/print", 9);
        assert!(contains(&request, name.as_bytes()), "{name} is not on the wire");
        let parsed = parse_ipp_response(&request).expect("request should parse");
        let requested = extract_attribute_values(&parsed.attributes, "requested-attributes");
        assert_eq!(
            requested
                .iter()
                .filter(|value| value.as_str() == name)
                .count(),
            1,
            "{name} should be requested exactly once"
        );
    }

    #[test]
    fn entry_cap_is_a_named_constant_pinned_to_1024() {
        assert_eq!(MAX_PARSED_ATTRIBUTE_ENTRIES, 1024);
    }

    #[test]
    fn a_reply_over_the_entry_cap_is_marked_truncated_not_silent() {
        let mut body = vec![0x02, 0x00, 0x00, 0x00];
        body.extend_from_slice(&3u32.to_be_bytes());
        body.push(TAG_PRINTER_ATTRIBUTES);
        append_attr_string(&mut body, TAG_KEYWORD, "media-supported", "m0");
        for i in 1..(MAX_PARSED_ATTRIBUTE_ENTRIES + 10) {
            append_additional_attr_value(&mut body, TAG_KEYWORD, &format!("m{i}"));
        }
        body.push(TAG_END_OF_ATTRIBUTES);
        let parsed = parse_ipp_response(&body).expect("parses");
        assert!(parsed.attributes_truncated, "a reply over the cap must say so");
        // The cut trips after the push that crosses the cap, so the stored list can hold
        // one entry past it; what matters is that the drop is flagged, not silent.
        assert!(parsed.attributes.len() <= MAX_PARSED_ATTRIBUTE_ENTRIES + 1);
        let input = accounting_test_input();
        let mut result = base_result("Get-Printer-Attributes", &input, "trace-cap");
        apply_parsed_response(&mut result, &parsed);
        assert!(result.attributes_truncated);
        let json = serde_json::to_string(&result).expect("serializes");
        assert!(json.contains("\"attributesTruncated\":true"));
    }

    #[test]
    fn a_reply_under_the_entry_cap_is_not_marked_truncated() {
        let parsed = unsupported_group_response(&["job-account-id"]);
        assert!(!parsed.attributes_truncated);
        let input = accounting_test_input();
        let mut result = base_result("Print-Job", &input, "trace-under-cap");
        apply_parsed_response(&mut result, &parsed);
        assert!(!result.attributes_truncated);
        let json = serde_json::to_string(&result).expect("serializes");
        assert!(json.contains("\"attributesTruncated\":false"));
    }

    #[test]
    fn get_printer_attributes_request_includes_device_icon_attributes() {
        let request = build_get_printer_attributes_request("ipp://192.168.1.50:631/ipp/print", 9);
        assert_eq!(&request[0..2], &[0x01, 0x01]);
        assert_eq!(u16::from_be_bytes([request[2], request[3]]), OP_GET_PRINTER_ATTRIBUTES);
        let parsed = parse_ipp_response(&request).expect("request should parse");
        let requested = extract_attribute_values(&parsed.attributes, "requested-attributes");
        for expected in [
            "printer-icons",
            "printer-more-info",
            "printer-make-and-model",
            "job-password-supported",
            "job-password-length-supported",
            "job-password-repertoire-configured",
            "job-password-repertoire-supported",
            "job-hold-until-supported",
        ] {
            assert!(
                requested.iter().any(|value| value == expected),
                "requested-attributes should include {expected}"
            );
        }
    }

    #[test]
    fn parse_ipp_response_extracts_job_state_enum() {
        let mut body = Vec::new();
        body.extend_from_slice(&[0x01, 0x01, 0x00, 0x00]); // version + successful-ok
        body.extend_from_slice(&9u32.to_be_bytes()); // request-id
        body.push(TAG_JOB_ATTRIBUTES);
        append_attr_enum(&mut body, "job-state", 5); // processing
        append_attr_integer(&mut body, "job-impressions-completed", 3);
        append_attr_string(&mut body, TAG_KEYWORD, "job-state-reasons", "job-printing");
        append_attr_integer(&mut body, "job-id", 12);
        body.push(TAG_END_OF_ATTRIBUTES);

        let parsed = parse_ipp_response(&body).expect("response should parse");
        assert_eq!(parsed.job_state, 5);
        assert_eq!(parsed.job_id, 12);
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-impressions-completed"),
            vec!["3".to_string()]
        );
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-state-reasons"),
            vec!["job-printing".to_string()]
        );
    }

    #[test]
    fn row_11_2_only_a_real_error_keyword_is_an_error_code() {
        // Catches a reader that takes any word after a colon, or takes a success status as an
        // error: either would put a code on a job that failed for another reason. Every case the
        // app's own test asserted is here, because that test is deleted with this patch.
        assert_eq!(
            ipp_error_keyword_from_failure_text("ipp=1024:client-error-not-found"),
            "client-error-not-found"
        );
        assert_eq!(
            ipp_error_keyword_from_failure_text(
                "Get-Job-Attributes failed, ipp=1280:server-error-internal-error, host=10.0.0.5"
            ),
            "server-error-internal-error"
        );
        assert_eq!(
            ipp_error_keyword_from_failure_text(
                "IPP Print-Job failed: refused [class=PRINTER_REJECTED, http=200, ipp=1033:client-error-document-format-not-supported, outcome=FAILED, code=E]"
            ),
            "client-error-document-format-not-supported"
        );
        assert_eq!(
            ipp_error_keyword_from_failure_text("x ipp=1292:server-error-busy]"),
            "server-error-busy"
        );
        // A success status is not an error.
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=0:successful-ok"), "");
        // A number without a keyword, and a keyword without an error code, are both nothing.
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=1024:something went wrong"), "");
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=0:client-error-not-found"), "");
        assert_eq!(ipp_error_keyword_from_failure_text("connection refused"), "");
        assert_eq!(ipp_error_keyword_from_failure_text(""), "");
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=-1:"), "");
        assert_eq!(ipp_error_keyword_from_failure_text("[ipp=1030:, outcome=X]"), "");
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=1030:Bad"), "");
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=1030:client-error"), "");
        assert_eq!(ipp_error_keyword_from_failure_text("ipp=1030:something-else-entirely"), "");
        // The case of the keyword does not matter, and the scan continues past a bad token.
        assert_eq!(
            ipp_error_keyword_from_failure_text("ipp=1024:CLIENT-ERROR-NOT-FOUND]"),
            "client-error-not-found"
        );
        assert_eq!(
            ipp_error_keyword_from_failure_text("ipp=-1: later ipp=1030:client-error-not-possible"),
            "client-error-not-possible"
        );
    }

    fn rows(pairs: &[(&str, &str)]) -> Vec<(String, String)> {
        pairs.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect()
    }

    #[test]
    fn the_pin_limit_is_the_strictest_length_the_printer_announced() {
        // Catches a reader that takes the first integer it sees: a printer announcing 4 and 8
        // accepts four-character PINs, and a longer one is refused by the device after the user
        // typed it.
        let caps = secure_print_capabilities_from(
            &rows(&[("job-password-supported", "4"), ("job-password-supported", "8")]),
            "",
        );
        assert_eq!(caps.max_password_length, 4);
        assert_eq!(caps.password_supported, Some(true));
        assert_eq!(caps.pin_length_unit, "OCTETS");
    }

    #[test]
    fn a_character_range_wins_over_the_octet_attribute() {
        // PWG 5100.11: job-password-length-supported is the 2024 attribute and counts characters;
        // job-password-supported is kept for backward compatibility and counts octets. Catches a
        // reader that lets the older attribute win, which shortens every non-ASCII PIN.
        let caps = secure_print_capabilities_from(
            &rows(&[("job-password-supported", "4"), ("job-password-length-supported", "4-8")]),
            "",
        );
        assert_eq!(caps.password_supported, Some(true));
        assert_eq!(caps.max_password_length, 8);
        assert_eq!(caps.pin_length_unit, "CHARACTERS");
    }

    #[test]
    fn neither_attribute_means_the_printer_never_offered_a_pin() {
        // "Never said" is not "said no": the field is hidden on one and disabled on the other.
        let caps = secure_print_capabilities_from(&[], "");
        assert_eq!(caps.password_supported, None);
        assert_eq!(caps.max_password_length, 0);
        assert_eq!(caps.hold_supported, None);
    }

    #[test]
    fn a_text_typed_pin_limit_is_supported_with_no_length() {
        // The one case where this rule and ipp_extractor::job_password_support disagree, pinned
        // on purpose. The spec types the attribute integer(0:255); a printer that sends "true" is
        // out of spec, and counting its four characters as a four-character limit would refuse a
        // five-character PIN the device would very likely accept. Catches anyone merging the two
        // rules: the merged version answers 4 here and this test fails.
        let caps = secure_print_capabilities_from(&rows(&[("job-password-supported", "true")]), "");
        assert_eq!(caps.password_supported, Some(true));
        assert_eq!(caps.max_password_length, 0, "no length is claimed from a value the spec does not define as text");
    }

    #[test]
    fn a_zero_octet_limit_is_support_that_is_administratively_disabled() {
        let caps = secure_print_capabilities_from(&rows(&[("job-password-supported", "0")]), "");
        assert_eq!(caps.password_supported, Some(false));
        assert_eq!(caps.max_password_length, 0);
    }

    #[test]
    fn the_hold_answer_is_about_the_keyword_the_caller_asked_for() {
        // The printer listed the keywords; whether it takes this one is a comparison, not a guess.
        let attributes = rows(&[("job-hold-until-supported", "indefinite"), ("job-hold-until-supported", "no-hold")]);
        assert_eq!(secure_print_capabilities_from(&attributes, "indefinite").hold_supported, Some(true));
        assert_eq!(secure_print_capabilities_from(&attributes, "DAY-TIME").hold_supported, Some(false));
        assert_eq!(
            secure_print_capabilities_from(&rows(&[("job-password-supported", "4")]), "indefinite").hold_supported,
            None,
            "no keyword reported is not a no"
        );
    }

    #[test]
    fn holding_a_job_and_announcing_the_keyword_i_send_are_two_answers() {
        // 43.2: the offer path asks "does this printer hold jobs" and used to get the answer to the
        // other question, because it passes "". A printer that holds jobs then read as not holding
        // them and the hold control disappeared. Both answers now come from the same rows.
        let holds = rows(&[("job-hold-until-supported", "indefinite")]);
        assert_eq!(secure_print_capabilities_from(&holds, "").hold_supported, Some(false));
        assert_eq!(secure_print_capabilities_from(&holds, "").hold_announced, Some(true));
        // A printer that announces only no-hold does not hold, and the keyword it does announce is
        // still found when asked about.
        let no_hold_only = rows(&[("job-hold-until-supported", "no-hold")]);
        assert_eq!(secure_print_capabilities_from(&no_hold_only, "").hold_announced, Some(false));
        assert_eq!(secure_print_capabilities_from(&no_hold_only, "no-hold").hold_supported, Some(true));
        // Silence is not a no, on either answer.
        let silent = rows(&[("job-password-supported", "4")]);
        assert_eq!(secure_print_capabilities_from(&silent, "indefinite").hold_announced, None);
        assert_eq!(secure_print_capabilities_from(&silent, "indefinite").hold_supported, None);
    }

    #[test]
    fn the_layout_scalings_are_the_printers_keywords_in_the_engines_names() {
        // Catches a reader that drops "fill": a printer reporting only fill then offers no
        // scaling choice at all, and the user cannot pick the one mode the device has.
        let caps = layout_capabilities_from(&rows(&[("print-scaling-supported", "auto,fit,fill,none")]));
        assert_eq!(caps.scalings, Some(vec!["fit".to_string(), "fill".to_string(), "actual".to_string()]));
        assert_eq!(layout_capabilities_from(&[]).scalings, None);
        assert_eq!(
            layout_capabilities_from(&rows(&[("print-scaling-supported", "auto")])).scalings,
            None,
            "a keyword the engine has no name for is not a mode"
        );
        // The rows below are the ones Row32_3LayoutCapabilitiesTest asserted against Kotlin's
        // mapScalings before the reader moved here, with the same expected values. mapScalings is
        // still in Kotlin for stored rows, so this is the cross-check: if either side's table
        // drifts, one of the two tests fails.
        let s = |v: &str| layout_capabilities_from(&rows(&[("print-scaling-supported", v)])).scalings;
        assert_eq!(s("auto,fit,none,fill"), Some(vec!["fit".to_string(), "actual".to_string(), "fill".to_string()]));
        assert_eq!(s("auto-fit"), Some(vec!["fit".to_string()]));
        assert_eq!(s("auto,fill"), Some(vec!["fill".to_string()]));
        assert!(!s("fit,none").unwrap().contains(&"custom".to_string()));
    }

    #[test]
    fn a_margin_needs_every_side_before_it_is_a_margin() {
        // A partial answer is not a margin: offering the smallest reported side as "the" margin
        // would print into a margin the printer cannot honour.
        let all_sides = rows(&[
            ("media-left-margin-supported", "635"),
            ("media-right-margin-supported", "635"),
            ("media-top-margin-supported", "423"),
            ("media-bottom-margin-supported", "423"),
        ]);
        assert_eq!(layout_capabilities_from(&all_sides).min_margin_mm, Some(7));
        let one_side_missing = rows(&[
            ("media-left-margin-supported", "635"),
            ("media-right-margin-supported", "635"),
            ("media-top-margin-supported", "423"),
        ]);
        assert_eq!(layout_capabilities_from(&one_side_missing).min_margin_mm, None);
        assert_eq!(layout_capabilities_from(&[]).min_margin_mm, None);
    }

    #[test]
    fn the_smallest_margin_is_the_strictest_side_rounded_up() {
        // Catches a reader that takes the mean or the first side: the value is the largest per-side
        // minimum, rounded UP to whole millimetres so a request at it is never below what the
        // printer allows. These are the four rows Row32_3LayoutCapabilitiesTest pinned against
        // Kotlin's own arithmetic before it moved here.
        let margin = |b: &str, l: &str, r: &str, t: &str| {
            layout_capabilities_from(&rows(&[
                ("media-bottom-margin-supported", b),
                ("media-left-margin-supported", l),
                ("media-right-margin-supported", r),
                ("media-top-margin-supported", t),
            ]))
            .min_margin_mm
        };
        assert_eq!(margin("0", "0", "0", "0"), Some(0));
        assert_eq!(margin("50", "100", "100", "100"), Some(1));
        assert_eq!(margin("423", "100", "100", "100"), Some(5));
        // A side that lists several values contributes its smallest: 423 of "423,1000", so the
        // answer is max(423, 423, 500, 317) = 500 hundredths = 5 mm.
        assert_eq!(margin("423,1000", "423", "500", "317"), Some(5));
    }

    #[test]
    fn a_hold_row_carrying_two_keywords_still_matches() {
        // 43: one attribute row can carry several keywords. Without the split a printer that
        // reports "no-hold,indefinite" in a single row reads as announcing no hold at all, and the
        // hold-until control disappears on a printer that supports it.
        let packed = rows(&[("job-hold-until-supported", "no-hold,indefinite")]);
        assert_eq!(secure_print_capabilities_from(&packed, "indefinite").hold_supported, Some(true));
        assert_eq!(secure_print_capabilities_from(&packed, "no-hold").hold_supported, Some(true));
        assert_eq!(secure_print_capabilities_from(&packed, "DAY-TIME").hold_supported, Some(false));
        // The other separators the Kotlin rule split on.
        let semicolons = rows(&[("job-hold-until-supported", "no-hold; indefinite")]);
        assert_eq!(secure_print_capabilities_from(&semicolons, "indefinite").hold_supported, Some(true));
        let newlines = rows(&[("job-hold-until-supported", "no-hold\nindefinite")]);
        assert_eq!(secure_print_capabilities_from(&newlines, "indefinite").hold_supported, Some(true));
        // And the password values are deliberately not split: they are a length bound.
        let password = rows(&[("job-password-supported", "4,8")]);
        assert_eq!(secure_print_capabilities_from(&password, "").password_supported, Some(false));
    }

    #[test]
    fn borderless_follows_the_engines_rule_not_the_all_four_or_nothing_one() {
        // 6.20: this is the one case where the card's old rule and the engine's disagreed. A printer
        // that states a margin on one edge cannot print to that edge, and silence about the other
        // three cannot unprove it, so the answer is false - not unknown.
        let stated_non_zero_and_silent = rows(&[
            ("media-top-margin-supported", "500"),
            ("media-left-margin-supported", "0"),
        ]);
        assert_eq!(layout_capabilities_from(&stated_non_zero_and_silent).borderless, Some(false));
        // All four stated at zero is borderless.
        let all_zero = rows(&[
            ("media-bottom-margin-supported", "0"),
            ("media-left-margin-supported", "0"),
            ("media-right-margin-supported", "0"),
            ("media-top-margin-supported", "0"),
        ]);
        assert_eq!(layout_capabilities_from(&all_zero).borderless, Some(true));
        // All four stated with one above zero rules it out.
        let one_edge = rows(&[
            ("media-bottom-margin-supported", "0"),
            ("media-left-margin-supported", "0"),
            ("media-right-margin-supported", "0"),
            ("media-top-margin-supported", "500"),
        ]);
        assert_eq!(layout_capabilities_from(&one_edge).borderless, Some(false));
        // Nothing stated, or zeros with an edge silent and no edge above zero, is unknown.
        assert_eq!(layout_capabilities_from(&[]).borderless, None);
        let zeros_partial = rows(&[
            ("media-bottom-margin-supported", "0"),
            ("media-left-margin-supported", "0"),
            ("media-right-margin-supported", "0"),
        ]);
        assert_eq!(layout_capabilities_from(&zeros_partial).borderless, None);
    }

    #[test]
    fn job_state_name_covers_rfc8011_states() {
        // All seven RFC 8011 states plus the out-of-range answer, because the app's copy of
        // this table is gone and this test is now the only place it is pinned.
        assert_eq!(job_state_name(3), "pending");
        assert_eq!(job_state_name(4), "pending-held");
        assert_eq!(job_state_name(5), "processing");
        assert_eq!(job_state_name(6), "processing-stopped");
        assert_eq!(job_state_name(7), "canceled");
        assert_eq!(job_state_name(8), "aborted");
        assert_eq!(job_state_name(9), "completed");
        assert_eq!(job_state_name(-1), "unknown");
        assert_eq!(job_state_name(99), "unknown");
    }

    #[test]
    fn cancel_job_request_encodes_job_id_and_message() {
        let request = build_cancel_job_request("ipp://192.168.1.50:631/ipp/print", 77, "Cancelled by user", 5);
        // version 1.1, op-code 0x0008, request-id
        assert_eq!(&request[0..2], &[0x01, 0x01]);
        assert_eq!(u16::from_be_bytes([request[2], request[3]]), OP_CANCEL_JOB);
        let request_id_bytes: [u8; 4] = request[4..8].try_into().unwrap();
        assert_eq!(u32::from_be_bytes(request_id_bytes), 5);

        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(parsed.job_id, 77);
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "printer-uri"),
            vec!["ipp://192.168.1.50:631/ipp/print"]
        );
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "requesting-user-name"),
            vec!["tolbaprint"]
        );
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "message"),
            vec!["Cancelled by user"]
        );
        // RFC 8011 Cancel-Job carries no requested-attributes group and no document payload.
        assert!(extract_attribute_values(&parsed.attributes, "requested-attributes").is_empty());
        // The request terminates right after the end-of-attributes tag.
        assert_eq!(request.last(), Some(&TAG_END_OF_ATTRIBUTES));
    }

    #[test]
    fn cancel_job_request_omits_message_when_blank() {
        for blank in ["", "   "] {
            let request = build_cancel_job_request("ipp://127.0.0.1:631/ipp/print", 12, blank, 3);
            assert_eq!(u16::from_be_bytes([request[2], request[3]]), OP_CANCEL_JOB);
            let parsed = parse_ipp_response(&request).expect("request should parse");
            assert_eq!(parsed.job_id, 12);
            assert!(extract_attribute_values(&parsed.attributes, "message").is_empty());
        }
    }

    // ---- 43.2 / 43.5: accounting id limits, redaction and ignored attributes. Written, not compiled, not run.

    fn accounting_request(options: &IppJobOptions) -> Vec<u8> {
        build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            options,
        )
        .0
    }

    #[test]
    fn accounting_ids_are_trimmed_before_they_are_sent() {
        let options = IppJobOptions {
            job_account_id: "  ACCT-42 \t".to_string(),
            job_accounting_user_id: " jdoe ".to_string(),
            ..IppJobOptions::default()
        };
        let parsed = parse_ipp_response(&accounting_request(&options)).expect("parses");
        assert_eq!(extract_attribute_values(&parsed.attributes, "job-account-id"), vec!["ACCT-42"]);
        assert_eq!(extract_attribute_values(&parsed.attributes, "job-accounting-user-id"), vec!["jdoe"]);
    }

    #[test]
    fn one_accounting_field_set_sends_only_that_one() {
        let options = IppJobOptions { job_accounting_user_id: "jdoe".to_string(), ..IppJobOptions::default() };
        let request = accounting_request(&options);
        assert!(contains(&request, b"job-accounting-user-id"));
        assert!(!contains(&request, b"job-account-id"));
    }

    #[test]
    fn accounting_limit_is_255_octets_inclusive() {
        let ok = IppJobOptions { job_account_id: "A".repeat(255), ..IppJobOptions::default() };
        assert!(validate_accounting_options(&ok).is_ok());
        let too_long = IppJobOptions { job_account_id: "A".repeat(256), ..IppJobOptions::default() };
        assert_eq!(validate_accounting_options(&too_long).unwrap_err().0, "ACCOUNTING_FIELD_INVALID");
        // 128 two-octet characters are 256 octets: 128 characters is under 255 but the limit is octets.
        let wide = IppJobOptions { job_accounting_user_id: "\u{e9}".repeat(128), ..IppJobOptions::default() };
        assert_eq!(validate_accounting_options(&wide).unwrap_err().0, "ACCOUNTING_FIELD_INVALID");
        let wide_ok = IppJobOptions { job_accounting_user_id: "\u{e9}".repeat(127), ..IppJobOptions::default() };
        assert!(validate_accounting_options(&wide_ok).is_ok());
    }

    #[test]
    fn accounting_control_characters_are_refused() {
        for bad in ["a\nb", "a\tb", "a\u{7f}b", "a\u{0}b", "a\rb"] {
            let a = IppJobOptions { job_account_id: bad.to_string(), ..IppJobOptions::default() };
            assert_eq!(validate_accounting_options(&a).unwrap_err().0, "ACCOUNTING_FIELD_INVALID", "{bad:?}");
            let u = IppJobOptions { job_accounting_user_id: bad.to_string(), ..IppJobOptions::default() };
            assert_eq!(validate_accounting_options(&u).unwrap_err().0, "ACCOUNTING_FIELD_INVALID", "{bad:?}");
        }
        // Edge whitespace is trimmed first, so it is not a control character in the value.
        let edge = IppJobOptions { job_account_id: "\tACCT\n".to_string(), ..IppJobOptions::default() };
        assert!(validate_accounting_options(&edge).is_ok());
        assert!(validate_accounting_options(&IppJobOptions::default()).is_ok());
    }

    #[test]
    fn pin_only_and_hold_only_requests_carry_no_accounting_bytes() {
        let pin = IppJobOptions { job_password: "1234".to_string(), ..IppJobOptions::default() };
        let hold = IppJobOptions { job_hold_until: "indefinite".to_string(), ..IppJobOptions::default() };
        for options in [&pin, &hold] {
            let request = accounting_request(options);
            assert!(!contains(&request, b"job-account-id"));
            assert!(!contains(&request, b"job-accounting-user-id"));
            // Blank accounting fields change nothing: same bytes as the default for those fields.
            let blank = IppJobOptions {
                job_account_id: "  ".to_string(),
                job_accounting_user_id: String::new(),
                ..options.clone()
            };
            assert_eq!(request, accounting_request(&blank));
        }
    }

    #[test]
    fn accounting_values_never_appear_in_debug_output() {
        let options = IppJobOptions {
            job_account_id: "SECRET-ACCT-77".to_string(),
            job_accounting_user_id: "secret.user".to_string(),
            ..IppJobOptions::default()
        };
        let text = format!("{options:?}");
        assert!(!text.contains("SECRET-ACCT-77"));
        assert!(!text.contains("secret.user"));
        assert!(text.contains("<redacted>"));
    }

    #[test]
    fn a_refused_accounting_field_is_not_sent_and_says_why() {
        let options = IppJobOptions { job_account_id: "A".repeat(256), ..IppJobOptions::default() };
        let err = validate_secure_print_options(&options, "http", false, false)
            .and_then(|_| validate_accounting_options(&options))
            .unwrap_err();
        assert_eq!(err.0, "ACCOUNTING_FIELD_INVALID");
        assert!(!err.1.contains(&"A".repeat(10)), "the refusal text must not echo the value");
    }

    fn accounting_test_input() -> IppEndpointInput {
        IppEndpointInput {
            host: "127.0.0.1".to_string(),
            port: 631,
            path: "/ipp/print".to_string(),
            service_type: "_ipp._tcp.local".to_string(),
            protocol_hint: "IPP".to_string(),
            timeout_ms: 1000,
            allow_self_signed_tls: false,
        }
    }

    fn unsupported_group_response(names: &[&str]) -> ParsedIppResponse {
        let mut body = vec![0x02, 0x00, 0x00, 0x01];
        body.extend_from_slice(&7u32.to_be_bytes());
        body.push(0x05);
        for name in names {
            append_attr_string(&mut body, TAG_NAME_WITHOUT_LANGUAGE, name, "echoed-private-value");
        }
        body.push(TAG_END_OF_ATTRIBUTES);
        parse_ipp_response(&body).expect("parses")
    }

    #[test]
    fn accounting_attributes_listed_as_unsupported_are_reported_by_name_only() {
        let input = accounting_test_input();
        let mut result = base_result("Print-Job", &input, "trace-acct");
        let parsed = unsupported_group_response(&["job-accounting-user-id", "job-account-id"]);
        assert_eq!(parsed.status_code, 0x0001);
        apply_parsed_response(&mut result, &parsed);
        assert_eq!(
            result.ignored_attributes,
            vec!["job-accounting-user-id".to_string(), "job-account-id".to_string()]
        );
        let json = serde_json::to_string(&result).expect("serializes");
        assert!(json.contains("\"ignoredAttributes\""));
        assert!(!json.contains("ignored_attributes"));
    }

    #[test]
    fn other_unsupported_attributes_are_not_reported_as_accounting_ignored() {
        let input = accounting_test_input();
        let mut result = base_result("Print-Job", &input, "trace-acct");
        apply_parsed_response(&mut result, &unsupported_group_response(&["media-type", "sides"]));
        assert!(result.ignored_attributes.is_empty());
    }

    #[test]
    fn an_accounting_attribute_outside_the_unsupported_group_is_not_ignored() {
        let input = accounting_test_input();
        let mut result = base_result("Print-Job", &input, "trace-acct");
        let mut body = vec![0x02, 0x00, 0x00, 0x00];
        body.extend_from_slice(&7u32.to_be_bytes());
        body.push(TAG_JOB_ATTRIBUTES);
        append_attr_string(&mut body, TAG_NAME_WITHOUT_LANGUAGE, "job-account-id", "x");
        body.push(TAG_END_OF_ATTRIBUTES);
        apply_parsed_response(&mut result, &parse_ipp_response(&body).expect("parses"));
        assert!(result.ignored_attributes.is_empty());
    }

    #[test]
    fn cancel_job_rejects_non_positive_job_id_before_network() {
        let input = IppEndpointInput {
            host: "127.0.0.1".to_string(),
            port: 631,
            path: "/ipp/print".to_string(),
            service_type: "_ipp._tcp.local".to_string(),
            protocol_hint: "IPP".to_string(),
            timeout_ms: 1000,
            allow_self_signed_tls: false,
        };
        for bad_job_id in [0, -5] {
            let result = cancel_job(input.clone(), bad_job_id, "user cancel", "TEST_CANCEL");
            assert!(!result.ok);
            assert_eq!(result.operation, "Cancel-Job");
            assert_eq!(result.classification, "Unsupported");
            assert!(result.reason.contains("positive job-id"));
        }
    }

    /// A response built the way a device builds one: literal bytes, the printer group,
    /// the attribute rows in wire order, end-of-attributes.
    fn response_result(rows: &[(&str, u8, &str)]) -> IppOperationResult {
        let mut body = Vec::new();
        body.extend_from_slice(&[0x01, 0x01, 0x00, 0x00]);
        body.extend_from_slice(&9u32.to_be_bytes());
        body.push(TAG_PRINTER_ATTRIBUTES);
        for (name, tag, value) in rows {
            // A device sends an integer as four big-endian bytes and a range as two of
            // them, not as the decimal text. Encoding them as text is how a test ends up
            // agreeing with a decoder that has the same mistake.
            match *tag {
                TAG_INTEGER => {
                    let number: i32 = value.parse().expect("test rows carry a number here");
                    append_attr_integer(&mut body, name, number);
                }
                TAG_RANGE_OF_INTEGER => {
                    let (low, high) = value.split_once('-').expect("a range is low-high");
                    append_page_range_value(
                        &mut body,
                        Some(name),
                        low.parse().expect("range low"),
                        high.parse().expect("range high"),
                    );
                }
                _ => append_attr_string(&mut body, *tag, name, value),
            }
        }
        body.push(TAG_END_OF_ATTRIBUTES);
        let parsed = parse_ipp_response(&body).expect("response should parse");
        let input = IppEndpointInput {
            host: "printer.local".to_string(),
            port: 631,
            path: "/ipp/print".to_string(),
            service_type: "_ipp._tcp".to_string(),
            protocol_hint: "ipp".to_string(),
            timeout_ms: 4000,
            allow_self_signed_tls: false,
        };
        let mut result = base_result("Get-Printer-Attributes", &input, "trace-1");
        apply_parsed_response(&mut result, &parsed);
        result
    }

    /// The caller reads the PIN answer off the result, so the result has to carry the
    /// state the device reported rather than the rows for someone to re-parse.
    #[test]
    fn a_response_carries_the_pin_state_the_device_reported() {
        let limit = response_result(&[("job-password-supported", TAG_INTEGER, "8")]);
        assert_eq!(limit.job_password_support, JobPasswordSupport::UpTo(8));
        let range = response_result(&[(
            "job-password-length-supported",
            TAG_RANGE_OF_INTEGER,
            "4-12",
        )]);
        assert_eq!(range.job_password_support, JobPasswordSupport::UpTo(12));
        let unsupported = response_result(&[("job-password-supported", 0x13, "")]);
        assert_eq!(
            unsupported.job_password_support,
            JobPasswordSupport::NotReported
        );
        let absent = response_result(&[("printer-name", TAG_NAME_WITHOUT_LANGUAGE, "Quiet 200")]);
        assert_eq!(absent.job_password_support, JobPasswordSupport::NotReported);
    }

    /// The same for the deferral keywords: the list travels on the result.
    #[test]
    fn a_response_carries_the_hold_keywords_the_device_reported() {
        let result = response_result(&[
            ("job-hold-until-supported", TAG_KEYWORD, "indefinite"),
            ("job-hold-until-supported", TAG_KEYWORD, "day-time"),
        ]);
        assert_eq!(
            result.job_hold_until_supported,
            vec!["indefinite".to_string(), "day-time".to_string()]
        );
        let absent = response_result(&[("printer-name", TAG_NAME_WITHOUT_LANGUAGE, "Quiet 200")]);
        assert!(absent.job_hold_until_supported.is_empty());
    }


    /// PWG 5100.11 accounting: both ids are nameWithoutLanguage operation attributes and
    /// go on the wire exactly as given. Asserted against literal bytes, not against
    /// another encoder.
    #[test]
    fn print_job_request_encodes_the_accounting_ids() {
        let options = IppJobOptions {
            job_account_id: "ACCT-42".to_string(),
            job_accounting_user_id: "jdoe".to_string(),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        let mut expected_account = vec![0x42, 0x00, 14];
        expected_account.extend_from_slice(b"job-account-id");
        expected_account.extend_from_slice(&[0x00, 7]);
        expected_account.extend_from_slice(b"ACCT-42");
        assert!(
            request
                .windows(expected_account.len())
                .any(|window| window == expected_account),
            "job-account-id is not on the wire as a nameWithoutLanguage attribute"
        );
        let mut expected_user = vec![0x42, 0x00, 22];
        expected_user.extend_from_slice(b"job-accounting-user-id");
        expected_user.extend_from_slice(&[0x00, 4]);
        expected_user.extend_from_slice(b"jdoe");
        assert!(
            request
                .windows(expected_user.len())
                .any(|window| window == expected_user),
            "job-accounting-user-id is not on the wire as a nameWithoutLanguage attribute"
        );
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-account-id"),
            vec!["ACCT-42"]
        );
    }

    /// PWG 5100.7: the four margins are members of ONE media-col collection, each written
    /// as memberAttrName (0x4A) followed by its integer value under an empty name, inside
    /// begCollection (0x34) .. endCollection (0x37).
    #[test]
    fn margins_are_written_as_one_media_col_collection() {
        let options = IppJobOptions {
            margin_top: Some(423),
            margin_bottom: Some(500),
            margin_left: Some(0),
            margin_right: Some(1270),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_margins, "the diagnostics must say the margins went out");
        let mut expected = vec![TAG_BEG_COLLECTION, 0x00, 9];
        expected.extend_from_slice(b"media-col");
        expected.extend_from_slice(&[0x00, 0x00]);
        for (member, value) in [
            ("media-top-margin", 423i32),
            ("media-bottom-margin", 500),
            ("media-left-margin", 0),
            ("media-right-margin", 1270),
        ] {
            expected.push(TAG_MEMBER_ATTR_NAME);
            expected.extend_from_slice(&[0x00, 0x00]);
            expected.extend_from_slice(&(member.len() as u16).to_be_bytes());
            expected.extend_from_slice(member.as_bytes());
            expected.push(TAG_INTEGER);
            expected.extend_from_slice(&[0x00, 0x00]);
            expected.extend_from_slice(&4u16.to_be_bytes());
            expected.extend_from_slice(&value.to_be_bytes());
        }
        expected.push(TAG_END_COLLECTION);
        expected.extend_from_slice(&[0x00, 0x00, 0x00, 0x00]);
        assert!(
            request.windows(expected.len()).any(|window| window == expected),
            "the margins are not on the wire as one media-col collection"
        );
        // Exactly one collection: two would be two margin statements.
        assert_eq!(
            request.windows(2).filter(|w| w[0] == TAG_BEG_COLLECTION).count(),
            1
        );
    }

    /// A job with no margin choice carries no media-col at all: an empty collection would be
    /// a margin statement the user never made.
    #[test]
    fn no_margin_choice_writes_no_media_col() {
        let options = IppJobOptions::default();
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(!diag.has_margins);
        assert!(!contains(&request, b"media-col"));
        assert!(!contains(&request, b"media-top-margin"));
    }

    /// The preset word is gone from the option map entirely: it was never a margin, and a field
    /// that is accepted but never sent grows back. An old caller that still sends it is ignored
    /// by serde, and the job carries no margin for it.
    #[test]
    fn a_preset_word_is_not_a_margin_and_is_no_longer_a_field() {
        let options: IppJobOptions = serde_json::from_str(r#"{"marginsPreset":"Normal","copies":1}"#)
            .expect("options parse");
        assert_eq!(options.margin_top, None);
        assert_eq!(options.margin_bottom, None);
        assert_eq!(options.margin_left, None);
        assert_eq!(options.margin_right, None);
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(!diag.has_margins);
        assert!(!contains(&request, b"media-col"));
    }

    /// Only the edges the user set are sent; an unset edge is left to the device rather than
    /// filled in with a number nobody chose.
    #[test]
    fn only_the_edges_that_were_chosen_are_sent() {
        let options = IppJobOptions {
            margin_left: Some(850),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_margins);
        assert!(contains(&request, b"media-left-margin"));
        assert!(!contains(&request, b"media-top-margin"));
        assert!(!contains(&request, b"media-right-margin"));
        assert!(!contains(&request, b"media-bottom-margin"));
    }

    /// 6.27's own path: the app asks for a booklet by name and it reaches the wire as enum 13.
    /// The name table is the branch's; this pins the value booklet making actually travels as.
    #[test]
    fn a_booklet_request_travels_as_finishings_13() {
        let options = IppJobOptions {
            finishings: vec!["booklet".to_string()],
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_finishings);
        let mut expected = vec![TAG_ENUM, 0x00, 10];
        expected.extend_from_slice(b"finishings");
        expected.extend_from_slice(&4u16.to_be_bytes());
        expected.extend_from_slice(&13i32.to_be_bytes());
        assert!(
            request.windows(expected.len()).any(|window| window == expected),
            "finishings 13 is not on the wire as an enum"
        );
    }

    /// RFC 8011 4.1.8: fidelity is sent true only for a job that promises one of the three
    /// settings, because it also refuses a job over a stray attribute nobody claimed.
    #[test]
    fn ipp_attribute_fidelity_follows_the_promise() {
        // A plain job claims nothing, so nothing is demanded of the device.
        let (plain, plain_diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &IppJobOptions::default(),
        );
        assert!(!plain_diag.attribute_fidelity);
        assert!(!contains(&plain, b"ipp-attribute-fidelity"));
        // Each of the three promised settings turns it on.
        for options in [
            IppJobOptions { margin_top: Some(423), ..IppJobOptions::default() },
            IppJobOptions { finishings: vec!["booklet".to_string()], ..IppJobOptions::default() },
            IppJobOptions { output_bin: "stacker-1".to_string(), ..IppJobOptions::default() },
        ] {
            let (_, diag) = build_print_job_request(
                "ipp://127.0.0.1:631/ipp/print",
                7,
                "doc.pdf",
                "application/pdf",
                b"%PDF-1.7",
                1,
                &options,
            );
            assert!(diag.attribute_fidelity, "{options:?} must demand fidelity");
        }
        let options = IppJobOptions { margin_top: Some(423), ..IppJobOptions::default() };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.attribute_fidelity);
        let mut expected = vec![TAG_BOOLEAN, 0x00, 22];
        expected.extend_from_slice(b"ipp-attribute-fidelity");
        expected.extend_from_slice(&[0x00, 0x01, 0x01]);
        assert!(
            request.windows(expected.len()).any(|window| window == expected),
            "ipp-attribute-fidelity true is not on the wire"
        );
    }

    /// PWG 5100.7: media and media-col must not both be present. With the paper's size known the
    /// paper travels inside the collection as media-size and the flat media keyword is withheld.
    #[test]
    fn a_margin_carries_the_paper_inside_media_col_instead_of_beside_it() {
        let options = IppJobOptions {
            media: "iso_a4_210x297mm".to_string(),
            media_width_mm: Some(210),
            media_height_mm: Some(297),
            margin_top: Some(423),
            margin_bottom: Some(423),
            margin_left: Some(423),
            margin_right: Some(423),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_margins);
        assert!(!diag.media_note.is_empty(), "the replacement must be stated");
        // No flat media keyword at all: the only place "iso_a4_210x297mm" could appear is gone.
        assert!(!contains(&request, b"iso_a4_210x297mm"));
        // And the size is inside the collection, in hundredths of a millimetre.
        for needle in [b"media-size".as_slice(), b"x-dimension", b"y-dimension"] {
            assert!(contains(&request, needle), "{needle:?} missing");
        }
        assert!(request.windows(4).any(|w| w == 21000i32.to_be_bytes()));
        assert!(request.windows(4).any(|w| w == 29700i32.to_be_bytes()));
    }

    /// A margin and a paper keyword with no size to describe the paper is refused: sending both
    /// would be the conflict PWG 5100.7 forbids, and dropping either would print something the
    /// user did not choose.
    #[test]
    fn a_margin_with_a_paper_but_no_size_is_refused() {
        let options = IppJobOptions {
            media: "iso_a4_210x297mm".to_string(),
            margin_top: Some(423),
            ..IppJobOptions::default()
        };
        let err = validate_job_setting_options(&options).expect_err("the conflict must be refused");
        assert_eq!(err.0, "MARGIN_NEEDS_MEDIA_SIZE");
        assert!(err.1.contains("iso_a4_210x297mm"), "the refusal must name the paper: {}", err.1);
        // With no paper keyword there is nothing to conflict with.
        assert!(validate_job_setting_options(&IppJobOptions {
            margin_top: Some(423),
            ..IppJobOptions::default()
        })
        .is_ok());
    }

    /// The bin travels as the device's own keyword, unchanged.
    #[test]
    fn the_chosen_output_bin_travels_as_a_keyword() {
        let options = IppJobOptions {
            output_bin: "stacker-1".to_string(),
            ..IppJobOptions::default()
        };
        let (request, diag) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        assert!(diag.has_output_bin);
        let mut expected = vec![TAG_KEYWORD, 0x00, 10];
        expected.extend_from_slice(b"output-bin");
        expected.extend_from_slice(&9u16.to_be_bytes());
        expected.extend_from_slice(b"stacker-1");
        assert!(
            request.windows(expected.len()).any(|window| window == expected),
            "output-bin is not on the wire as the keyword the device named"
        );
    }

    /// A margin below zero is not a margin, and a job carrying one is refused before it is
    /// sent rather than clipped to something the user did not choose.
    #[test]
    fn a_negative_margin_refuses_the_job() {
        let options = IppJobOptions {
            margin_left: Some(-1),
            ..IppJobOptions::default()
        };
        let err = validate_job_setting_options(&options).expect_err("a negative margin must be refused");
        assert_eq!(err.0, "MARGIN_INVALID");
        assert!(err.1.contains("left"), "the refusal must name the edge: {}", err.1);
    }

    /// A margin larger than any paper this app offers is a typing error, not a margin.
    #[test]
    fn a_margin_wider_than_any_paper_refuses_the_job() {
        let options = IppJobOptions {
            margin_top: Some(MAX_SENDABLE_MARGIN + 1),
            ..IppJobOptions::default()
        };
        let err = validate_job_setting_options(&options).expect_err("an impossible margin must be refused");
        assert_eq!(err.0, "MARGIN_INVALID");
        assert!(validate_job_setting_options(&IppJobOptions {
            margin_top: Some(MAX_SENDABLE_MARGIN),
            ..IppJobOptions::default()
        })
        .is_ok());
    }

    /// PWG 5100.7 types output-bin as "type2 keyword | name(MAX)", so a name is legal and a space
    /// inside one is not an error. What is refused is a value that could be neither: a control
    /// character, which no keyword and no name may carry.
    #[test]
    fn an_output_bin_that_is_neither_keyword_nor_name_refuses_the_job() {
        for value in ["bin\u{0}", "bin\u{7}drop"] {
            let options = IppJobOptions {
                output_bin: value.to_string(),
                ..IppJobOptions::default()
            };
            let err = validate_job_setting_options(&options)
                .expect_err("a non-keyword bin must be refused");
            assert_eq!(err.0, "OUTPUT_BIN_INVALID");
        }
        for accepted in ["stacker-1", "Stacker 1", "Tray_2.left", "  "] {
            assert!(
                validate_job_setting_options(&IppJobOptions {
                    output_bin: accepted.to_string(),
                    ..IppJobOptions::default()
                })
                .is_ok(),
                "{accepted:?} is a keyword or a name and must be accepted"
            );
        }
    }

    /// Nothing is sent when nothing was given: an empty accounting id is not an
    /// accounting id of length zero.
    #[test]
    fn print_job_request_omits_blank_accounting_ids() {
        let options = IppJobOptions {
            job_account_id: "   ".to_string(),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert!(extract_attribute_values(&parsed.attributes, "job-account-id").is_empty());
        assert!(extract_attribute_values(&parsed.attributes, "job-accounting-user-id").is_empty());
        assert!(!contains(&request, b"job-account-id"));
        assert!(!contains(&request, b"job-accounting-user-id"));
    }

    /// The length on the wire is octets, not characters, so a non-ASCII id is not cut
    /// short by its own encoding.
    #[test]
    fn an_accounting_id_is_measured_in_octets_not_characters() {
        let options = IppJobOptions {
            job_account_id: "caf\u{e9}".to_string(),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        let mut expected = vec![0x42, 0x00, 14];
        expected.extend_from_slice(b"job-account-id");
        expected.extend_from_slice(&[0x00, 5]); // five octets for four characters
        expected.extend_from_slice("caf\u{e9}".as_bytes());
        assert!(
            request.windows(expected.len()).any(|window| window == expected),
            "the value length is not the octet count"
        );
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-account-id"),
            vec!["caf\u{e9}"]
        );
    }

    /// An over-long id is sent whole. Truncating it would book the job to a different
    /// account, which is worse than a device refusing a job it can see.
    #[test]
    fn an_accounting_id_is_never_truncated() {
        let long_id = "A".repeat(200);
        let options = IppJobOptions {
            job_accounting_user_id: long_id.clone(),
            ..IppJobOptions::default()
        };
        let (request, _) = build_print_job_request(
            "ipp://127.0.0.1:631/ipp/print",
            7,
            "doc.pdf",
            "application/pdf",
            b"%PDF-1.7",
            1,
            &options,
        );
        let parsed = parse_ipp_response(&request).expect("request should parse");
        assert_eq!(
            extract_attribute_values(&parsed.attributes, "job-accounting-user-id"),
            vec![long_id]
        );
    }

    #[test]
    fn ipp_and_ipps_report_the_job_name_hint_and_never_a_confirmation() {
        for token in ["ipp", "ipps", "IPP"] {
            let answer = duplicate_suppression_for(token);
            assert_eq!(answer.level, "hint-only", "token {token}");
            assert_eq!(answer.mechanism, "job-name", "token {token}");
            assert!(
                !answer.device_confirmed,
                "no protocol can confirm a device: {token}"
            );
            assert!(
                answer.note.contains("may ignore"),
                "note must not overclaim: {}",
                answer.note
            );
        }
    }

    #[test]
    fn lpd_raw_and_pjl_report_no_suppression() {
        for token in ["lpd", "raw", "raw-9100", "9100", "pjl"] {
            let answer = duplicate_suppression_for(token);
            assert_eq!(answer.level, "none", "token {token}");
            assert_eq!(answer.mechanism, "", "token {token}");
            assert!(!answer.device_confirmed, "token {token}");
            assert!(
                answer.note.contains("no duplicate suppression"),
                "token {token}: {}",
                answer.note
            );
            assert!(
                !answer.note.contains("job-name"),
                "only IPP has the hint: {token}"
            );
        }
    }

    #[test]
    fn an_unknown_protocol_claims_nothing() {
        for token in ["", "  ", "socket", "usb"] {
            let answer = duplicate_suppression_for(token);
            assert_eq!(answer.protocol, "unknown", "token {token}");
            assert_eq!(answer.level, "none", "token {token}");
            assert_eq!(answer.mechanism, "", "token {token}");
            assert!(!answer.device_confirmed, "token {token}");
        }
    }

    #[test]
    fn the_default_answer_is_no_claim() {
        // A result that never reached a transport must not read as protected.
        let answer = DuplicateSuppression::default();
        assert_eq!(answer.protocol, "unknown");
        assert_eq!(answer.level, "none");
        assert_eq!(answer.mechanism, "");
    }

    #[test]
    fn the_scheme_selects_the_protocol_token() {
        assert_eq!(protocol_for_scheme("http"), "ipp");
        assert_eq!(protocol_for_scheme("https"), "ipps");
        assert_eq!(protocol_for_scheme(" HTTPS "), "ipps");
        assert_eq!(protocol_for_scheme(""), "ipp");
    }

    #[test]
    fn the_answer_serializes_with_the_keys_the_app_reads() {
        let value = serde_json::to_value(duplicate_suppression_for("ipp")).expect("serializes");
        let object = value.as_object().expect("an object");
        let mut keys: Vec<&str> = object.keys().map(|k| k.as_str()).collect();
        keys.sort_unstable();
        assert_eq!(
            keys,
            ["deviceConfirmed", "level", "mechanism", "note", "protocol"]
        );
        assert_eq!(object["level"], "hint-only");
    }

    #[test]
    fn only_the_hint_level_names_a_mechanism() {
        for token in ["ipp", "ipps", "lpd", "raw", "pjl", "", "usb"] {
            let answer = duplicate_suppression_for(token);
            let names_mechanism = !answer.mechanism.is_empty();
            assert_eq!(
                names_mechanism,
                answer.level == "hint-only",
                "token {token}"
            );
        }
    }
    /// The registry is process-wide, so the tests that use it take turns.
    static TEST_LOCK: Mutex<()> = Mutex::new(());

    fn exclusive() -> std::sync::MutexGuard<'static, ()> {
        let guard = TEST_LOCK.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        clear_unresolved();
        guard
    }

    #[test]
    fn a_key_whose_attempt_is_unknown_blocks_the_same_printer() {
        let _turn = exclusive();
        assert!(may_send_print_job("unit-1", "10.0.0.5", 631, false));
        remember_unresolved("unit-1", "10.0.0.5", 631);
        assert!(
            !may_send_print_job("unit-1", "10.0.0.5", 631, false),
            "the same unit must not be sent twice to the printer that may already have printed it"
        );
    }

    #[test]
    fn a_different_printer_is_not_blocked() {
        let _turn = exclusive();
        remember_unresolved("unit-1", "10.0.0.5", 631);
        // A different host, and the same host on a different port, are both new jobs.
        assert!(may_send_print_job("unit-1", "10.0.0.6", 631, false));
        assert!(may_send_print_job("unit-1", "10.0.0.5", 9100, false));
    }

    #[test]
    fn a_definitive_outcome_clears_the_block() {
        let _turn = exclusive();
        remember_unresolved("unit-1", "10.0.0.5", 631);
        resolve_unresolved("unit-1", "10.0.0.5", 631);
        assert!(
            may_send_print_job("unit-1", "10.0.0.5", 631, false),
            "a definitive outcome means nothing printed, so a resend is not a duplicate"
        );
    }

    #[test]
    fn resolving_another_printer_leaves_the_block_in_place() {
        let _turn = exclusive();
        remember_unresolved("unit-1", "10.0.0.5", 631);
        resolve_unresolved("unit-1", "10.0.0.6", 631);
        resolve_unresolved("unit-1", "10.0.0.5", 9100);
        assert!(
            !may_send_print_job("unit-1", "10.0.0.5", 631, false),
            "another printer's outcome says nothing about this one"
        );
    }

    #[test]
    fn an_empty_key_never_blocks() {
        let _turn = exclusive();
        remember_unresolved("", "10.0.0.5", 631);
        assert!(
            may_send_print_job("", "10.0.0.5", 631, false),
            "a caller that is not tracking units is not guarded"
        );
    }

    #[test]
    fn a_forced_resend_is_allowed() {
        let _turn = exclusive();
        remember_unresolved("unit-1", "10.0.0.5", 631);
        assert!(
            may_send_print_job("unit-1", "10.0.0.5", 631, true),
            "an explicit resend is the caller's decision, not the guard's"
        );
    }

    #[test]
    fn different_keys_do_not_block_each_other() {
        let _turn = exclusive();
        remember_unresolved("unit-1", "10.0.0.5", 631);
        assert!(may_send_print_job("unit-2", "10.0.0.5", 631, false));
    }

    #[test]
    fn the_table_is_bounded_and_drops_the_oldest() {
        let _turn = exclusive();
        for index in 0..(MAX_UNRESOLVED_PRINT_KEYS + 1) {
            remember_unresolved(&format!("unit-{index}"), "10.0.0.5", 631);
        }
        assert_eq!(unresolved_count(), MAX_UNRESOLVED_PRINT_KEYS);
        assert!(
            may_send_print_job("unit-0", "10.0.0.5", 631, false),
            "the oldest entry is the one dropped"
        );
        assert!(!may_send_print_job(
            &format!("unit-{}", MAX_UNRESOLVED_PRINT_KEYS),
            "10.0.0.5",
            631,
            false
        ));
    }

    #[test]
    fn remembering_the_same_key_twice_does_not_grow_the_table() {
        let _turn = exclusive();
        remember_unresolved("unit-1", "10.0.0.5", 631);
        remember_unresolved("unit-1", "10.0.0.5", 631);
        assert_eq!(unresolved_count(), 1);
    }
}

/// Proves the refusal message names the certificate the handshake actually saw, rather than an
/// empty string: a self-signed TLS listener presents a known certificate, the document-carrying
/// print is refused, and the SHA-256 in the refusal must be that certificate's 64 hex characters.
#[cfg(test)]
mod tls_refusal_fingerprint_tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpListener;
    use std::sync::Arc;

    const CERT_DER: &[u8] = include_bytes!("../tests/support/tls/cert.der");
    const KEY_DER: &[u8] = include_bytes!("../tests/support/tls/key.der");
    /// sha256 of tests/support/tls/cert.der, from `openssl x509 -noout -fingerprint -sha256`.
    const EXPECTED_FP: &str = "45590db4c9b9362316562cdd06a4734aac360f0aa55b008164d7a39682beca09";

    fn self_signed_server() -> u16 {
        let _ = rustls::crypto::ring::default_provider().install_default();
        let certs = vec![rustls::pki_types::CertificateDer::from(CERT_DER.to_vec())];
        let key = rustls::pki_types::PrivateKeyDer::Pkcs8(
            rustls::pki_types::PrivatePkcs8KeyDer::from(KEY_DER.to_vec()),
        );
        let config = rustls::ServerConfig::builder()
            .with_no_client_auth()
            .with_single_cert(certs, key)
            .expect("server config");
        let config = Arc::new(config);
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind");
        let port = listener.local_addr().unwrap().port();
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { return };
                let Ok(mut conn) = rustls::ServerConnection::new(config.clone()) else { return };
                for _ in 0..20 {
                    if !conn.is_handshaking() {
                        break;
                    }
                    if conn.complete_io(&mut stream).is_err() {
                        break;
                    }
                }
                let mut buf = [0u8; 1024];
                let _ = conn.reader().read(&mut buf);
                let _ = stream.flush();
                std::thread::sleep(std::time::Duration::from_millis(50));
                return;
            }
        });
        port
    }

    fn input(port: u16) -> IppEndpointInput {
        IppEndpointInput {
            host: "127.0.0.1".to_string(),
            port: port as i32,
            path: "/ipp/print".to_string(),
            service_type: "printer".to_string(),
            protocol_hint: "ipps".to_string(),
            timeout_ms: 3000,
            allow_self_signed_tls: true,
        }
    }

    #[test]
    fn a_get_jobs_request_asks_only_for_the_unfinished_jobs() {
        let request = build_get_jobs_request("ipp://192.168.1.50:631/ipp/print", 11);
        assert_eq!(&request[2..4], &OP_GET_JOBS.to_be_bytes());
        let text = String::from_utf8_lossy(&request);
        assert!(text.contains("which-jobs"));
        assert!(text.contains("not-completed"));
        assert!(text.contains("job-id"));
        assert!(!text.contains("job-password"));
    }

    #[test]
    fn a_release_job_request_carries_the_job_and_only_a_password_the_user_set() {
        let with_pin = build_release_job_request("ipp://192.168.1.50:631/ipp/print", 77, "1234", 5);
        assert_eq!(&with_pin[2..4], &OP_RELEASE_JOB.to_be_bytes());
        let text = String::from_utf8_lossy(&with_pin);
        assert!(text.contains("job-id"));
        assert!(text.contains("job-password"));
        assert!(text.contains("1234"));

        let without_pin = build_release_job_request("ipp://192.168.1.50:631/ipp/print", 77, "", 6);
        assert!(!String::from_utf8_lossy(&without_pin).contains("job-password"));
    }

    #[test]
    fn a_release_without_a_job_id_is_refused_before_anything_is_sent() {
        let result = release_job(input(631), 0, "1234", "trace-release");
        assert!(!result.ok);
        assert_eq!(result.classification, "Unsupported");
        assert!(result.reason.contains("job-id"), "{}", result.reason);
        assert_eq!(result.http_post_count, 0);
    }

    #[test]
    fn a_release_pin_is_never_sent_over_plain_ipp() {
        let mut plain = input(631);
        plain.host = "192.168.1.50".to_string();
        plain.protocol_hint = "ipp".to_string();
        plain.allow_self_signed_tls = false;
        let result = release_job(plain, 77, "1234", "trace-release-plain");
        assert!(!result.ok);
        assert_eq!(result.classification, "Unsupported");
        assert_eq!(result.error, "PLAINTEXT_DOCUMENT_BLOCKED");
        assert_eq!(result.http_post_count, 0, "the request must never be written");
    }

    #[test]
    fn held_jobs_are_split_per_job_and_named_by_their_state() {
        let entry = |group: &str, name: &str, value: &str| IppAttributeEntry {
            group: group.to_string(),
            name: name.to_string(),
            value: value.to_string(),
            value_tag: "keyword".to_string(),
        };
        let attributes = vec![
            entry("operation-attributes", "status-message", "successful-ok"),
            entry("job-attributes", "job-id", "12"),
            entry("job-attributes", "job-name", "report.pdf"),
            entry("job-attributes", "job-state", "4"),
            entry("job-attributes", "job-state-reasons", "job-hold-until-specified"),
            entry("job-attributes", "job-hold-until", "indefinite"),
            entry("job-attributes", "job-originating-user-name", "abd"),
            entry("job-attributes", "job-k-octets", "40"),
            entry("job-attributes", "job-id", "13"),
            entry("job-attributes", "job-name", "photo.pdf"),
            entry("job-attributes", "job-state", "3"),
        ];
        let jobs = parse_held_jobs(&attributes);
        assert_eq!(jobs.len(), 2);
        assert_eq!(jobs[0]["jobId"], 12);
        assert_eq!(jobs[0]["jobName"], "report.pdf");
        assert_eq!(jobs[0]["jobState"], "pending-held");
        assert_eq!(jobs[0]["jobHoldUntil"], "indefinite");
        assert_eq!(jobs[0]["user"], "abd");
        assert_eq!(jobs[0]["sizeKOctets"], 40);
        assert_eq!(jobs[0]["jobStateReasons"], serde_json::json!(["job-hold-until-specified"]));
        assert_eq!(jobs[1]["jobId"], 13);
        assert_eq!(jobs[1]["jobState"], "pending");
        assert_eq!(jobs[1]["sizeKOctets"], -1);
    }

    #[test]
    fn pull_print_support_reads_the_printer_and_never_assumes() {
        let declared = r#"[{"name":"job-hold-until-supported","value":"indefinite,no-hold"},{"name":"job-password-length-supported","value":"4-8"}]"#;
        let support: serde_json::Value =
            serde_json::from_str(&pull_print_support(declared)).expect("valid json");
        assert_eq!(support["pullPrintSupported"], true);
        assert_eq!(support["pinReleaseSupported"], true);

        let prints_immediately = r#"[{"name":"job-hold-until-supported","value":"no-hold-never"}]"#;
        let support: serde_json::Value =
            serde_json::from_str(&pull_print_support(prints_immediately)).expect("valid json");
        assert_eq!(support["pullPrintSupported"], false);
        assert_eq!(support["pinReleaseSupported"], false);

        let nothing = pull_print_support("[]");
        let nothing: serde_json::Value = serde_json::from_str(&nothing).expect("valid json");
        assert_eq!(nothing["pullPrintSupported"], false);
        assert_eq!(nothing["pinReleaseSupported"], false);

        let garbage = pull_print_support("not json");
        let garbage: serde_json::Value = serde_json::from_str(&garbage).expect("valid json");
        assert_eq!(garbage["pullPrintSupported"], false);
    }

    #[test]
    fn a_refused_print_names_the_fingerprint_the_handshake_saw() {
        let port = self_signed_server();
        let result = print_job(
            input(port),
            "doc.pdf",
            "application/pdf",
            b"%PDF-DOCUMENT-BYTES",
            1,
            IppJobOptions::default(),
            "TEST_TLS_REFUSAL_FP",
        );
        assert_eq!(result.outcome, "failed", "reason: {}", result.reason);
        assert!(
            result.reason.contains("has not been trusted yet"),
            "reason: {}",
            result.reason
        );
        let seen = last_seen_tls_fingerprint("127.0.0.1", port as i32);
        assert_eq!(seen.len(), 64, "fingerprint length: {:?}", seen);
        assert!(
            seen.chars().all(|c| c.is_ascii_hexdigit()),
            "fingerprint not hex: {:?}",
            seen
        );
        assert!(
            result.reason.to_lowercase().contains(&seen),
            "the refusal must name {} but says: {}",
            seen,
            result.reason
        );
        assert_eq!(seen, EXPECTED_FP, "fingerprint is not the certificate served");
    }

    // ---- Spec 42.2 / 42.5: a changed certificate is a distinct, keyable refusal ----------

    fn wrong_fingerprint() -> String {
        "ab".repeat(32)
    }

    #[test]
    fn row_42_5_a_changed_certificate_is_refused_with_a_stable_code() {
        let port = self_signed_server();
        assert!(set_tls_pin("127.0.0.1", port as i32, &wrong_fingerprint()));
        let result = print_job(
            input(port),
            "doc.pdf",
            "application/pdf",
            b"%PDF-DOCUMENT-BYTES",
            1,
            IppJobOptions::default(),
            "TEST_TLS_MISMATCH",
        );
        assert_eq!(result.outcome, "failed", "reason: {}", result.reason);
        assert!(
            result.reason.contains(TLS_PIN_MISMATCH_CODE),
            "the refusal must carry the stable code, reason: {}",
            result.reason
        );
        let (pinned, presented) = last_tls_pin_mismatch("127.0.0.1", port as i32)
            .expect("the mismatch must be recorded for the warning screen");
        assert_eq!(pinned, wrong_fingerprint());
        assert_eq!(presented, EXPECTED_FP);
        let status: serde_json::Value =
            serde_json::from_str(&last_tls_status_json("127.0.0.1", port as i32)).unwrap();
        assert_eq!(status["pinMismatch"], true);
        assert_eq!(status["code"], TLS_PIN_MISMATCH_CODE);
        assert_eq!(status["pinned"], true);
        assert_eq!(status["fingerprint"], EXPECTED_FP);
        assert_eq!(status["presentedFingerprint"], EXPECTED_FP);
        assert_eq!(status["pinnedFingerprint"], wrong_fingerprint());
        assert!(status["notAfter"].as_str().unwrap().len() > 10);
        assert!(status["expired"].is_boolean());
    }

    #[test]
    fn row_42_5_the_user_re_trusting_the_new_certificate_clears_the_warning() {
        let port = self_signed_server();
        assert!(set_tls_pin("127.0.0.1", port as i32, &wrong_fingerprint()));
        let _ = print_job(
            input(port),
            "doc.pdf",
            "application/pdf",
            b"%PDF-DOCUMENT-BYTES",
            1,
            IppJobOptions::default(),
            "TEST_TLS_MISMATCH_2",
        );
        assert!(last_tls_pin_mismatch("127.0.0.1", port as i32).is_some());
        assert!(set_tls_pin("127.0.0.1", port as i32, EXPECTED_FP));
        assert!(
            last_tls_pin_mismatch("127.0.0.1", port as i32).is_none(),
            "setting a new pin is the user's answer to the warning"
        );
        let status: serde_json::Value =
            serde_json::from_str(&last_tls_status_json("127.0.0.1", port as i32)).unwrap();
        assert_eq!(status["pinMismatch"], false);
        assert_eq!(status["code"], "");
    }

    #[test]
    fn row_42_5_a_matching_pin_is_not_a_mismatch() {
        let port = self_signed_server();
        assert!(set_tls_pin("127.0.0.1", port as i32, EXPECTED_FP));
        let _ = print_job(
            input(port),
            "doc.pdf",
            "application/pdf",
            b"%PDF-DOCUMENT-BYTES",
            1,
            IppJobOptions::default(),
            "TEST_TLS_MATCH",
        );
        assert!(last_tls_pin_mismatch("127.0.0.1", port as i32).is_none());
        assert_eq!(last_seen_tls_fingerprint("127.0.0.1", port as i32), EXPECTED_FP);
    }

    #[test]
    fn row_42_2_status_for_a_host_never_contacted_reports_unknown_not_valid() {
        let status: serde_json::Value =
            serde_json::from_str(&last_tls_status_json("status-never-seen.local", 631)).unwrap();
        assert_eq!(status["fingerprint"], "");
        assert_eq!(status["notAfter"], "");
        assert!(status["expired"].is_null(), "unknown expiry must not read as valid or expired");
        assert_eq!(status["pinned"], false);
        assert_eq!(status["pinMismatch"], false);
    }
}

#[cfg(test)]
#[allow(non_snake_case)]
mod row_22_1_transport_tests {
    use super::*;

    fn endpoint(host: &str, hint: &str) -> IppEndpointInput {
        IppEndpointInput {
            host: host.to_string(),
            port: 0,
            path: "/ipp/print".to_string(),
            service_type: String::new(),
            protocol_hint: hint.to_string(),
            timeout_ms: 900,
            allow_self_signed_tls: false,
        }
    }

    /// Row 22.1 / 10.x: a document on plain ipp:// to a LAN host is refused by default and nothing is sent.
    #[test]
    fn Row22_1PlainIppDocumentIsRefusedByDefault() {
        let r = print_job(endpoint("192.168.1.50", "ipp"), "a.pdf", "application/pdf", b"%PDF-1.7 x", 1, IppJobOptions::default(), "t");
        assert!(!r.ok);
        assert_eq!(r.error, "PLAINTEXT_DOCUMENT_BLOCKED");
        assert_eq!(r.outcome, "failed");
        assert_eq!(r.http_post_count, 0, "nothing may be posted");
        assert!(!r.transport_encrypted);
    }

    /// Explicit per-printer allowance passes the policy and records the unencrypted transport in the job note.
    #[test]
    fn Row22_1PlainIppAllowedOnlyWithRecordedNote() {
        let note = plaintext_document_policy("http", "192.168.1.50", true, true).unwrap();
        assert!(note.contains("unencrypted"), "{note}");
        assert!(plaintext_document_policy("http", "192.168.1.50", true, false).is_err());
    }

    /// TLS, loopback and non-document operations are not affected.
    #[test]
    fn Row22_1EncryptedLoopbackAndProbesAreNotBlocked() {
        assert_eq!(plaintext_document_policy("https", "192.168.1.50", true, false).unwrap(), "");
        assert_eq!(plaintext_document_policy("http", "127.0.0.1", true, false).unwrap(), "");
        assert_eq!(plaintext_document_policy("http", "[::1]", true, false).unwrap(), "");
        assert_eq!(plaintext_document_policy("http", "192.168.1.50", false, false).unwrap(), "");
        assert!(!is_loopback_host("10.0.0.127"));
        assert!(!is_loopback_host("127.evil.example"));
    }

    /// An ipps hint yields an encrypted transport flag on the result (the engine would use TLS).
    #[test]
    fn Row22_1ResultReportsEncryptionFromScheme() {
        let n = normalize_endpoint(&endpoint("printer.lan", "ipps")).unwrap();
        let mut r = base_result("Print-Job", &endpoint("printer.lan", "ipps"), "t");
        apply_endpoint_to_result(&mut r, &n);
        assert!(r.transport_encrypted);
        let n2 = normalize_endpoint(&endpoint("printer.lan", "ipp")).unwrap();
        apply_endpoint_to_result(&mut r, &n2);
        assert!(!r.transport_encrypted);
    }
}

#[cfg(test)]
#[allow(non_snake_case)]
mod media_weight_tests {
    use super::*;

    fn attr(out: &mut Vec<u8>, tag: u8, name: &str, value: &[u8]) {
        out.push(tag);
        out.extend_from_slice(&(name.len() as u16).to_be_bytes());
        out.extend_from_slice(name.as_bytes());
        out.extend_from_slice(&(value.len() as u16).to_be_bytes());
        out.extend_from_slice(value);
    }

    fn body(entries: &[(&str, Option<i32>)]) -> Vec<u8> {
        let mut b = vec![1, 1, 0, 0, 0, 0, 0, 1, 0x04];
        for (idx, (source, weight)) in entries.iter().enumerate() {
            attr(&mut b, 0x34, if idx == 0 { "media-col-ready" } else { "" }, &[]);
            attr(&mut b, 0x4A, "", b"media-source");
            attr(&mut b, TAG_KEYWORD, "", source.as_bytes());
            attr(&mut b, 0x4A, "", b"media-size");
            attr(&mut b, 0x34, "", &[]);
            attr(&mut b, 0x4A, "", b"x-dimension");
            attr(&mut b, TAG_INTEGER, "", &21000i32.to_be_bytes());
            attr(&mut b, 0x37, "", &[]);
            if let Some(w) = weight {
                attr(&mut b, 0x4A, "", b"media-weight-metric");
                attr(&mut b, TAG_INTEGER, "", &w.to_be_bytes());
            }
            attr(&mut b, 0x37, "", &[]);
        }
        b.push(TAG_END_OF_ATTRIBUTES);
        b
    }

    /// Spec 31.3: media-ready is read as the list of media the printer says is loaded right now.
    /// An answer without the attribute stays empty, which reads as "it did not say", never as
    /// "nothing is loaded".
    #[test]
    fn media_ready_lists_the_media_the_printer_says_is_loaded() {
        let mut b = vec![1, 1, 0, 0, 0, 0, 0, 1, 0x04];
        attr(&mut b, TAG_KEYWORD, "media-ready", b"iso_a4_210x297mm");
        attr(&mut b, TAG_KEYWORD, "", b"na_letter_8.5x11in");
        b.push(TAG_END_OF_ATTRIBUTES);
        let parsed = parse_ipp_response(&b).expect("response should parse");
        assert_eq!(
            parsed.media_ready,
            vec!["iso_a4_210x297mm".to_string(), "na_letter_8.5x11in".to_string()]
        );

        let mut silent = vec![1, 1, 0, 0, 0, 0, 0, 1, 0x04];
        attr(&mut silent, TAG_KEYWORD, "media-supported", b"iso_a4_210x297mm");
        silent.push(TAG_END_OF_ATTRIBUTES);
        let parsed_silent = parse_ipp_response(&silent).expect("response should parse");
        assert!(parsed_silent.media_ready.is_empty());
    }

    #[test]
    fn Row34MediaWeightIsReadPerTrayAndAbsentMeansUnknown() {
        let got = parse_media_col_ready(&body(&[("tray-1", Some(80)), ("tray-2", None)]));
        assert_eq!(got.len(), 2);
        assert_eq!(got[0], MediaColEntry { media_source: "tray-1".into(), media_weight_gsm: Some(80) });
        assert_eq!(got[1].media_source, "tray-2");
        assert_eq!(got[1].media_weight_gsm, None, "no media-weight-metric reported = Unknown");
    }

    #[test]
    fn Row34NestedMediaSizeMembersAreNotMistakenForTrayMembers() {
        let got = parse_media_col_ready(&body(&[("tray-1", None)]));
        assert_eq!(got[0].media_weight_gsm, None);
        assert_eq!(got[0].media_source, "tray-1");
    }

    #[test]
    fn Row34ATruncatedBodyReturnsWhatWasRead() {
        let mut b = body(&[("tray-1", Some(80))]);
        let full = parse_media_col_ready(&b);
        b.truncate(b.len() - 12);
        assert!(parse_media_col_ready(&b).len() <= full.len());
        assert!(parse_media_col_ready(&[1, 1]).is_empty());
    }

    #[test]
    fn Row34MediaWeightKeyIsCamelCaseAndOmittedWhenUnknown() {
        let with = serde_json::to_string(&MediaColEntry { media_source: "tray-1".into(), media_weight_gsm: Some(80) }).unwrap();
        assert_eq!(with, "{\"mediaSource\":\"tray-1\",\"mediaWeightGsm\":80}");
        let without = serde_json::to_string(&MediaColEntry { media_source: "tray-2".into(), media_weight_gsm: None }).unwrap();
        assert_eq!(without, "{\"mediaSource\":\"tray-2\"}");
    }
}

/// Area E batch E5: certificate end date (spec 41.4). Written, not compiled, not run.
#[cfg(test)]
mod cert_expiry_tests {
    use super::*;

    fn tlv(tag: u8, content: &[u8]) -> Vec<u8> {
        let mut out = vec![tag];
        if content.len() < 0x80 {
            out.push(content.len() as u8);
        } else {
            out.push(0x82);
            out.extend_from_slice(&(content.len() as u16).to_be_bytes());
        }
        out.extend_from_slice(content);
        out
    }

    /// A DER certificate skeleton with only the fields the reader walks: version, serial,
    /// signature, issuer, validity. Not a valid certificate, which is the point: the
    /// reader must not need one.
    fn skeleton(not_before: (u8, &str), not_after: (u8, &str), with_version: bool) -> Vec<u8> {
        let mut tbs = Vec::new();
        if with_version {
            tbs.extend(tlv(0xA0, &tlv(0x02, &[2])));
        }
        tbs.extend(tlv(0x02, &[1]));
        tbs.extend(tlv(0x30, &tlv(0x06, &[0x2a, 0x03])));
        tbs.extend(tlv(0x30, &tlv(0x31, &tlv(0x30, &[]))));
        let mut validity = tlv(not_before.0, not_before.1.as_bytes());
        validity.extend(tlv(not_after.0, not_after.1.as_bytes()));
        tbs.extend(tlv(0x30, &validity));
        tbs.extend(tlv(0x30, &[]));
        tlv(0x30, &tlv(0x30, &tbs))
    }

    #[test]
    fn row_41_4_reads_utc_time_not_after_with_a_version_field() {
        let der = skeleton((0x17, "200101000000Z"), (0x17, "210615120000Z"), true);
        let got = cert_not_after(&der).expect("date");
        assert_eq!(got.to_rfc3339(), "2021-06-15T12:00:00+00:00");
    }

    #[test]
    fn row_41_4_reads_generalized_time_and_the_century_rule() {
        let der = skeleton((0x17, "700101000000Z"), (0x18, "20491231235959Z"), false);
        assert_eq!(cert_not_after(&der).unwrap().to_rfc3339(), "2049-12-31T23:59:59+00:00");
        let old = skeleton((0x17, "700101000000Z"), (0x17, "990101000000Z"), true);
        assert_eq!(cert_not_after(&old).unwrap().to_rfc3339(), "1999-01-01T00:00:00+00:00");
    }

    #[test]
    fn row_41_4_unreadable_input_gives_no_date_and_never_panics() {
        assert!(cert_not_after(&[]).is_none());
        assert!(cert_not_after(&[0x30, 0x84, 0xff, 0xff, 0xff, 0xff]).is_none());
        assert!(cert_not_after(b"not a certificate").is_none());
        let bad_time = skeleton((0x17, "200101000000Z"), (0x17, "zzzz"), true);
        assert!(cert_not_after(&bad_time).is_none());
        assert!(cert_not_after(&skeleton((0x17, "200101000000Z"), (0x13, "210615120000Z"), true)).is_none());
    }

    /// The throwaway test certificate really parses, and its date is in the future of
    /// when it was made (10 years) but before 2100.
    #[test]
    fn row_41_4_the_test_certificate_has_a_readable_end_date() {
        let der = include_bytes!("../tests/support/tls/cert.der");
        let got = cert_not_after(der).expect("the throwaway certificate has a notAfter");
        assert!(got.to_rfc3339().as_str() > "2026-01-01");
        assert!(got.to_rfc3339().as_str() < "2100-01-01");
    }

    #[test]
    fn row_41_4_unknown_expiry_is_not_reported_as_valid() {
        assert_eq!(last_seen_tls_not_after("expiry-never-seen.local", 443), "");
        assert_eq!(last_seen_tls_expired("expiry-never-seen.local", 443), None);
    }

    #[test]
    fn row_41_4_a_recorded_past_date_is_expired_and_a_future_date_is_not() {
        let key = credential_key("expiry-recorded.local", 443);
        {
            let mut guard = tls_map(&IPP_TLS_NOT_AFTER).lock().unwrap();
            guard.insert(key.clone(), "2001-01-01T00:00:00+00:00".to_string());
        }
        assert_eq!(last_seen_tls_expired("expiry-recorded.local", 443), Some(true));
        {
            let mut guard = tls_map(&IPP_TLS_NOT_AFTER).lock().unwrap();
            guard.insert(key, "2999-01-01T00:00:00+00:00".to_string());
        }
        assert_eq!(last_seen_tls_expired("expiry-recorded.local", 443), Some(false));
    }
}

#[cfg(test)]
mod malformed_reply_tests {
    use super::*;

    /// One attribute: header, group, tag, name, then whatever follows the name. A device that
    /// cuts its reply short can cut it anywhere after the name, so every such point must be Err.
    fn reply_after_name(name: &str, tag: u8, tail: &[u8]) -> Vec<u8> {
        let mut body = vec![0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x07];
        body.push(TAG_OPERATION_ATTRIBUTES);
        body.push(tag);
        body.extend_from_slice(&(name.len() as u16).to_be_bytes());
        body.extend_from_slice(name.as_bytes());
        body.extend_from_slice(tail);
        body
    }

    fn reply_with(name: &str, tag: u8, value: &[u8]) -> Vec<u8> {
        let mut tail = Vec::new();
        tail.extend_from_slice(&(value.len() as u16).to_be_bytes());
        tail.extend_from_slice(value);
        reply_after_name(name, tag, &tail)
    }

    #[test]
    fn a_reply_truncated_inside_an_attribute_is_an_error_not_a_panic() {
        // The name ends exactly at the end of the buffer, so the value length that follows it is
        // not there. The name length was bounds-checked; the value length was read unchecked.
        let reply = reply_after_name("job-state", TAG_ENUM, &[]);
        let parsed = parse_ipp_response(&reply);
        assert!(
            parsed.is_err(),
            "a reply truncated inside an attribute parsed as a complete reply"
        );
    }

    #[test]
    fn a_reply_truncated_inside_a_value_is_an_error() {
        // The neighbouring branch: the value length is there, the value it promises is not.
        let reply = reply_after_name("job-state", TAG_ENUM, &[0x00, 0x04, 0x00]);
        assert!(parse_ipp_response(&reply).is_err());
    }

    #[test]
    fn job_state_is_read_by_tag_not_out_of_text() {
        // A device answering job-state as text: the bytes of "completed" read as an int32 are
        // 1702126948, which is not a job state and was reported as one.
        let reply = reply_with("job-state", TAG_TEXT_WITHOUT_LANGUAGE, b"completed");
        let parsed = parse_ipp_response(&reply).expect("the reply is well formed");
        assert_eq!(parsed.job_state, -1, "text was read as a job state");
        // The enum form RFC 8011 5.3.7 defines is still read.
        let reply = reply_with("job-state", TAG_ENUM, &5i32.to_be_bytes());
        assert_eq!(parse_ipp_response(&reply).expect("well formed").job_state, 5);
        // So is the integer tag, which some devices send instead of the enum.
        let reply = reply_with("job-state", TAG_INTEGER, &9i32.to_be_bytes());
        assert_eq!(parse_ipp_response(&reply).expect("well formed").job_state, 9);
    }

    #[test]
    fn a_zero_length_integer_does_not_become_zero() {
        // Nothing was sent, so nothing is reported: "0" is a value the device never gave.
        assert_eq!(decode_ipp_value(TAG_INTEGER, &[]), "");
        assert_eq!(decode_ipp_value(TAG_ENUM, &[]), "");
        // A real value is unchanged.
        assert_eq!(decode_ipp_value(TAG_ENUM, &5i32.to_be_bytes()), "5");
    }

    fn version_entry(value: &str) -> IppAttributeEntry {
        IppAttributeEntry {
            group: "printer-attributes".to_string(),
            name: "ipp-versions-supported".to_string(),
            value: value.to_string(),
            value_tag: "keyword".to_string(),
        }
    }

    fn print_request_head(uri: &str) -> [u8; 2] {
        let (request, _) = build_print_job_request(
            uri,
            7,
            "doc",
            "application/pdf",
            b"%PDF-1.4\n",
            1,
            &IppJobOptions::default(),
        );
        [request[0], request[1]]
    }

    /// The defect this closes: the app posted 1.1 to a printer that advertises 1.1 and 2.0, and no
    /// code anywhere read ipp-versions-supported. Now the answer decides the two bytes of the next
    /// request, while the probe that asked the question still goes out at 1.1.
    #[test]
    fn row_ipp_version_a_printer_listing_2_0_gets_2_0_after_the_probe() {
        let uri = "ipp://10.90.1.1:631/ipp/print";
        assert_eq!(request_version_bytes(uri), [0x01, 0x01]);
        adopt_ipp_version(uri, &[version_entry("1.1,2.0")]);
        assert_eq!(print_request_head(uri), [0x02, 0x00]);
        assert_eq!(&build_get_printer_attributes_request(uri, 8)[0..2], &[0x01, 0x01]);
    }

    /// A printer that lists only 1.1 must never see a 2.0 request: the fallback is silent, and it is
    /// the same two bytes the app has always sent.
    #[test]
    fn row_ipp_version_a_printer_listing_only_1_1_keeps_1_1() {
        let uri = "ipp://10.90.1.2:631/ipp/print";
        adopt_ipp_version(uri, &[version_entry("1.1")]);
        assert_eq!(print_request_head(uri), [0x01, 0x01]);
    }

    /// Absent, unreadable, and versions this engine does not speak all leave 1.1 in place. 3.0 is
    /// listed here because adopting it would be worse than the defect: the app would post a version
    /// no builder was written for.
    #[test]
    fn row_ipp_version_an_absent_unreadable_or_unknown_answer_keeps_1_1() {
        let uri = "ipp://10.90.1.3:631/ipp/print";
        adopt_ipp_version(uri, &[]);
        assert_eq!(request_version_bytes(uri), [0x01, 0x01]);
        adopt_ipp_version(uri, &[version_entry("two point zero")]);
        assert_eq!(request_version_bytes(uri), [0x01, 0x01]);
        adopt_ipp_version(uri, &[version_entry("3.0")]);
        assert_eq!(request_version_bytes(uri), [0x01, 0x01]);
    }

    /// One printer advertising 2.0 says nothing about the printer in the next room, so the answer is
    /// remembered per host and not in one global.
    #[test]
    fn row_ipp_version_one_printers_2_0_does_not_move_another_printer() {
        adopt_ipp_version("ipp://10.90.1.4:631/ipp/print", &[version_entry("1.1,2.0")]);
        assert_eq!(request_version_bytes("ipp://10.90.1.4/ipp/print"), [0x02, 0x00]);
        assert_eq!(request_version_bytes("ipp://10.90.1.5:631/ipp/print"), [0x01, 0x01]);
    }

    /// Two devices can answer on one address at different ports, and the version is the printer's,
    /// not the address's: a 2.0 answer from the printer on 631 must not move the printer on 632.
    /// The port-less spelling of an endpoint is the same printer as its explicit default port.
    #[test]
    fn row_ipp_version_two_printers_on_one_address_do_not_share_a_version() {
        adopt_ipp_version("ipp://10.91.1.9:631/ipp/print", &[version_entry("1.1,2.0")]);
        assert_eq!(print_request_head("ipp://10.91.1.9:631/ipp/print"), [0x02, 0x00]);
        assert_eq!(
            print_request_head("ipp://10.91.1.9:632/ipp/print"),
            [0x01, 0x01],
            "a 2.0 answer from the printer on port 631 must not send 2.0 to the printer on port 632"
        );
        assert_eq!(
            print_request_head("ipp://10.91.1.9/ipp/print"),
            [0x02, 0x00],
            "an ipp URI with no port is the printer on 631, not a third entry"
        );
    }

    /// A filtered reply carries only the attributes named in the request, so the probe has to ask for
    /// the one it negotiates on or the answer could never arrive.
    #[test]
    fn row_ipp_version_the_probe_asks_for_the_attribute_it_negotiates_on() {
        let request = build_get_printer_attributes_request("ipp://10.90.1.6:631/ipp/print", 9);
        let text = String::from_utf8_lossy(&request);
        assert!(
            text.contains("ipp-versions-supported"),
            "the Get-Printer-Attributes request does not name ipp-versions-supported, so a filtered \
reply can never carry it"
        );
    }
}
