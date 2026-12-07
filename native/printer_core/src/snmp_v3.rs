//! SNMP v3 identity read, moved out of Kotlin (51.9, and the boundary ruling: the wire format is a
//! protocol decision, so it is the engine's).
//!
//! What is here: the BER writer, the bounded BER reader, the v3 GetRequest assembly and the response
//! parse. What is deliberately not here yet: the key derivation (RFC 3414 A.2) and the HMAC. The
//! crate has no MD5 and no SHA-1 (sha2 is SHA-256 only, ring exposes no SHA-1), so those three
//! functions stay in Kotlin behind JCE until that dependency is decided; the assembly takes the auth
//! field as an argument, which is the same two-step the Kotlin already ran (assemble with twelve zero
//! bytes, compute, assemble again).
//!
//! Every byte here is a verbatim port: same tag, same minimal integer, same length encoding, same
//! OID varints, same v3 message order.

use serde_json::{json, Value};

const MSG_FLAG_AUTH: u8 = 0x01;
const MSG_FLAG_REPORTABLE: u8 = 0x04;
const SECURITY_MODEL_USM: i32 = 3;
const MAX_MSG_SIZE: i32 = 65507;

// ---------------------------------------------------------------- BER writer

pub fn tlv(tag: u8, content: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(content.len() + 5);
    out.push(tag);
    let length = content.len();
    if length < 0x80 {
        out.push(length as u8);
    } else if length < 0x100 {
        out.push(0x81);
        out.push(length as u8);
    } else if length < 0x10000 {
        out.push(0x82);
        out.push((length >> 8) as u8);
        out.push((length & 0xFF) as u8);
    } else {
        out.push(0x83);
        out.push((length >> 16) as u8);
        out.push(((length >> 8) & 0xFF) as u8);
        out.push((length & 0xFF) as u8);
    }
    out.extend_from_slice(content);
    out
}

pub fn sequence(parts: &[Vec<u8>]) -> Vec<u8> {
    let mut content = Vec::new();
    for part in parts {
        content.extend_from_slice(part);
    }
    tlv(0x30, &content)
}

/// Minimal two's-complement INTEGER, sign byte kept.
pub fn integer(value: i32) -> Vec<u8> {
    let raw = value.to_be_bytes();
    let mut start = 0;
    while start < 3 {
        let current = raw[start];
        let next = raw[start + 1];
        if current == 0 && (next & 0x80) == 0 {
            start += 1;
        } else {
            break;
        }
    }
    tlv(0x02, &raw[start..])
}

pub fn octet_string_bytes(value: &[u8]) -> Vec<u8> {
    tlv(0x04, value)
}

pub fn octet_string(value: &str) -> Vec<u8> {
    octet_string_bytes(value.as_bytes())
}

pub fn null_value() -> Vec<u8> {
    tlv(0x05, &[])
}

/// Dotted OID, every subidentifier a base-128 varint including the first (40 * first + second).
pub fn oid(dotted: &str) -> Vec<u8> {
    let arcs: Vec<i64> = dotted
        .split('.')
        .filter_map(|arc| arc.parse::<i64>().ok())
        .collect();
    if arcs.len() < 2 {
        return tlv(0x06, &[]);
    }
    let mut out = Vec::new();
    write_subidentifier(&mut out, arcs[0] * 40 + arcs[1]);
    for arc in &arcs[2..] {
        write_subidentifier(&mut out, *arc);
    }
    tlv(0x06, &out)
}

fn write_subidentifier(out: &mut Vec<u8>, subidentifier: i64) {
    let mut stack: Vec<u8> = Vec::new();
    let mut value = subidentifier;
    stack.insert(0, (value & 0x7F) as u8);
    value >>= 7;
    while value > 0 {
        stack.insert(0, ((value & 0x7F) as u8) | 0x80);
        value >>= 7;
    }
    out.extend_from_slice(&stack);
}

// ---------------------------------------------------------------- BER reader

/// One TLV read back out of a buffer.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BerElement {
    pub tag: u8,
    pub content: Vec<u8>,
    pub end: usize,
}

/// Reads one TLV, or None when the buffer ends before it does.
///
/// The three bounds are the ones the Kotlin had, kept because a malformed reply is exactly the input
/// this function exists to survive: a header shorter than two bytes, a length-of-length that runs off
/// the buffer, and a declared length longer than the buffer.
pub fn read(bytes: &[u8], offset: usize) -> Option<BerElement> {
    if offset + 2 > bytes.len() {
        return None;
    }
    let tag = bytes[offset];
    let mut position = offset + 1;
    let mut length = bytes[position] as usize;
    position += 1;
    if length & 0x80 != 0 {
        let count = length & 0x7F;
        if count == 0 || position + count > bytes.len() {
            return None;
        }
        length = 0;
        for _ in 0..count {
            length = (length << 8) | bytes[position] as usize;
            position += 1;
        }
    }
    if position + length > bytes.len() {
        return None;
    }
    Some(BerElement {
        tag,
        content: bytes[position..position + length].to_vec(),
        end: position + length,
    })
}

pub fn children(content: &[u8]) -> Vec<BerElement> {
    let mut out = Vec::new();
    let mut offset = 0;
    while offset < content.len() {
        let Some(element) = read(content, offset) else {
            break;
        };
        offset = element.end;
        out.push(element);
    }
    out
}

pub fn integer_value(element: Option<&BerElement>) -> i32 {
    let Some(element) = element else {
        return 0;
    };
    let mut value: i32 = 0;
    for byte in &element.content {
        value = (value << 8) | (*byte as i32 & 0xFF);
    }
    value
}

/// Decodes a dotted OID. The first subidentifier is a varint too: below 40 is 0.x, below 80 is
/// 1.(x - 40), anything else is 2.(x - 80).
pub fn oid_value(element: Option<&BerElement>) -> String {
    let Some(element) = element else {
        return String::new();
    };
    if element.content.is_empty() {
        return String::new();
    }
    let mut arcs: Vec<i64> = Vec::new();
    let mut value: i64 = 0;
    let mut first_seen = false;
    for byte in &element.content {
        let b = *byte;
        value = (value << 7) | (b as i64 & 0x7F);
        if b & 0x80 == 0 {
            if !first_seen {
                first_seen = true;
                if value < 40 {
                    arcs.push(0);
                    arcs.push(value);
                } else if value < 80 {
                    arcs.push(1);
                    arcs.push(value - 40);
                } else {
                    arcs.push(2);
                    arcs.push(value - 80);
                }
            } else {
                arcs.push(value);
            }
            value = 0;
        }
    }
    arcs.iter()
        .map(|arc| arc.to_string())
        .collect::<Vec<String>>()
        .join(".")
}

pub fn string_value(element: Option<&BerElement>) -> String {
    let Some(element) = element else {
        return String::new();
    };
    match element.tag {
        0x04 => String::from_utf8_lossy(&element.content).trim().to_string(),
        0x02 | 0x41 | 0x42 | 0x43 | 0x46 => integer_value(Some(element)).to_string(),
        _ => String::new(),
    }
}

// ---------------------------------------------------------------- the v3 message

/// The whole v3 GetRequest, with the auth field the caller computed. `authenticated` decides the auth
/// flag; the caller passes it because it is the same condition that produced the key.
#[allow(clippy::too_many_arguments)]
pub fn get_request(
    msg_id: i32,
    engine_id: &[u8],
    engine_boots: i32,
    engine_time: i32,
    user: &str,
    auth_field: &[u8],
    authenticated: bool,
    reportable: bool,
    oids: &[String],
    request_id: i32,
) -> Vec<u8> {
    let mut varbinds = Vec::new();
    for oid_text in oids {
        varbinds.extend_from_slice(&sequence(&[oid(oid_text), null_value()]));
    }
    let mut pdu_content = Vec::new();
    pdu_content.extend_from_slice(&integer(request_id));
    pdu_content.extend_from_slice(&integer(0));
    pdu_content.extend_from_slice(&integer(0));
    pdu_content.extend_from_slice(&sequence(&[varbinds]));
    let pdu = tlv(0xA0, &pdu_content);
    let scoped_pdu = sequence(&[octet_string_bytes(engine_id), octet_string(""), pdu]);

    let usm = sequence(&[
        octet_string_bytes(engine_id),
        integer(engine_boots),
        integer(engine_time),
        octet_string(user),
        octet_string_bytes(auth_field),
        octet_string_bytes(&[]),
    ]);
    let mut flags = 0u8;
    if authenticated {
        flags |= MSG_FLAG_AUTH;
    }
    if reportable {
        flags |= MSG_FLAG_REPORTABLE;
    }
    let global_data = sequence(&[
        integer(msg_id),
        integer(MAX_MSG_SIZE),
        octet_string_bytes(&[flags]),
        integer(SECURITY_MODEL_USM),
    ]);
    sequence(&[
        integer(3),
        global_data,
        octet_string_bytes(&usm),
        scoped_pdu,
    ])
}

#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct ParsedResponse {
    pub engine_id: Vec<u8>,
    pub engine_boots: i32,
    pub engine_time: i32,
    pub values: Vec<(String, String)>,
    pub is_report: bool,
    pub reason: String,
}

/// Reads a response: engine id, the values it carried, and what kind of PDU it was.
pub fn parse_response(bytes: &[u8]) -> ParsedResponse {
    let Some(outer) = read(bytes, 0) else {
        return ParsedResponse {
            reason: "not a BER message".to_string(),
            ..Default::default()
        };
    };
    if outer.tag != 0x30 {
        return ParsedResponse {
            reason: "not a sequence".to_string(),
            ..Default::default()
        };
    }
    let parts = children(&outer.content);
    if parts.len() < 4 {
        return ParsedResponse {
            reason: "short v3 message".to_string(),
            ..Default::default()
        };
    }
    let version = integer_value(parts.get(0));
    if version != 3 {
        return ParsedResponse {
            reason: format!("not SNMP v3 (version {version})"),
            ..Default::default()
        };
    }
    let usm = read(&parts[2].content, 0)
        .map(|security_parameters| children(&security_parameters.content))
        .unwrap_or_default();
    let engine_id = usm.get(0).map(|item| item.content.clone()).unwrap_or_default();
    let boots = integer_value(usm.get(1));
    let time = integer_value(usm.get(2));

    if parts[3].tag != 0x30 {
        return ParsedResponse {
            reason: "scoped PDU is not a sequence".to_string(),
            engine_id,
            ..Default::default()
        };
    }
    let scoped_parts = children(&parts[3].content);
    let Some(pdu) = scoped_parts.last() else {
        return ParsedResponse {
            reason: "empty scoped PDU".to_string(),
            engine_id,
            ..Default::default()
        };
    };
    let is_report = pdu.tag == 0xA8;
    let pdu_parts = children(&pdu.content);
    let mut values: Vec<(String, String)> = Vec::new();
    if let Some(varbinds) = pdu_parts.last() {
        for varbind in children(&varbinds.content) {
            let pair = children(&varbind.content);
            let oid_text = oid_value(pair.get(0));
            let value = string_value(pair.get(1));
            if !oid_text.trim().is_empty() {
                values.push((oid_text, value));
            }
        }
    }
    ParsedResponse {
        engine_id,
        engine_boots: boots,
        engine_time: time,
        values,
        is_report,
        reason: if is_report {
            "device answered with a REPORT".to_string()
        } else {
            String::new()
        },
    }
}

/// The JSON the bridge hands to Kotlin for one parse.
pub fn parse_response_json(bytes: &[u8]) -> Value {
    let parsed = parse_response(bytes);
    let mut values = serde_json::Map::new();
    for (oid_text, value) in &parsed.values {
        values.insert(oid_text.clone(), Value::String(value.clone()));
    }
    json!({
        "engineId": hex(&parsed.engine_id),
        "engineBoots": parsed.engine_boots,
        "engineTime": parsed.engine_time,
        "values": Value::Object(values),
        "isReport": parsed.is_report,
        "reason": parsed.reason,
    })
}

pub fn hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        out.push_str(&format!("{byte:02x}"));
    }
    out
}

pub fn from_hex(text: &str) -> Vec<u8> {
    let chars: Vec<char> = text.chars().collect();
    let mut out = Vec::new();
    let mut index = 0;
    while index + 1 < chars.len() {
        let pair: String = chars[index..index + 2].iter().collect();
        match u8::from_str_radix(&pair, 16) {
            Ok(byte) => out.push(byte),
            Err(_) => break,
        }
        index += 2;
    }
    out
}

// ---------------------------------------------------------------- the exchange

use crate::snmp_keys::{auth_parameter, localized_key, AuthProtocol};
use std::net::UdpSocket;
use std::sync::atomic::{AtomicI32, Ordering};
use std::time::Duration;

pub const DEFAULT_PORT: i32 = 161;
pub const IDENTITY_OIDS: [(&str, &str); 4] = [
    ("sysDescr", "1.3.6.1.2.1.1.1.0"),
    ("sysObjectID", "1.3.6.1.2.1.1.2.0"),
    ("hrDeviceDescr", "1.3.6.1.2.1.25.3.2.1.3.1"),
    ("prtGeneralPrinterName", "1.3.6.1.2.1.43.5.1.1.16.1"),
];

/// The credentials as the settings screen stores them. `is_usable` is the same test the Kotlin
/// made: a user name, and either no auth or a passphrase of at least eight characters, which is the
/// RFC 3414 minimum and the reason a short passphrase is refused before any network call.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SnmpV3Credentials {
    pub user: String,
    pub auth_protocol: AuthProtocol,
    pub auth_passphrase: String,
}

impl Default for SnmpV3Credentials {
    fn default() -> Self {
        SnmpV3Credentials {
            user: String::new(),
            auth_protocol: AuthProtocol::None,
            auth_passphrase: String::new(),
        }
    }
}

impl SnmpV3Credentials {
    pub fn is_usable(&self) -> bool {
        !self.user.trim().is_empty()
            && (self.auth_protocol == AuthProtocol::None || self.auth_passphrase.chars().count() >= 8)
    }
}

/// The result the bridge hands to Kotlin: the same four fields, the same reason strings.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SnmpV3Result {
    pub ok: bool,
    pub engine_id: String,
    pub values: Vec<(String, String)>,
    pub reason: String,
}

impl SnmpV3Result {
    pub fn value(&self, name: &str) -> String {
        self.values
            .iter()
            .find(|(key, _)| key == name)
            .map(|(_, value)| value.clone())
            .unwrap_or_default()
    }
}

pub fn probe_result_json(result: &SnmpV3Result) -> Value {
    let mut values = serde_json::Map::new();
    for (name, value) in &result.values {
        values.insert(name.clone(), Value::String(value.clone()));
    }
    json!({
        "ok": result.ok,
        "engineId": result.engine_id,
        "values": Value::Object(values),
        "reason": result.reason,
    })
}

static NEXT_MSG_ID: AtomicI32 = AtomicI32::new(1);

/// A message id per exchange, as the Kotlin took one from the clock. A counter keeps two probes in
/// the same millisecond apart, which the clock-based id could not.
fn next_msg_id() -> i32 {
    NEXT_MSG_ID.fetch_add(1, Ordering::Relaxed) & 0x7FFF_FFFF
}

/// One request and its answer. An error is the exchange failing, which is what the Kotlin's
/// runCatching caught; it is not the same thing as a device that answers with something unusable.
fn exchange(
    socket: &UdpSocket,
    host: &str,
    port: i32,
    payload: &[u8],
) -> Result<ParsedResponse, std::io::Error> {
    socket.send_to(payload, (host, port as u16))?;
    let mut buffer = [0u8; 2048];
    let (length, _) = socket.recv_from(&mut buffer)?;
    Ok(parse_response(&buffer[..length]))
}

/// The Kotlin's reason for a failed exchange names the exception class. Kept as the same string,
/// because it is what the app shows: a timeout is "SocketTimeoutException", anything else on the
/// socket is "IOException".
fn exchange_failure(error: &std::io::Error) -> String {
    let name = match error.kind() {
        std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut => "SocketTimeoutException",
        _ => "IOException",
    };
    format!("SNMP v3 exchange failed: {name}")
}

/// Full exchange: discover the engine id, then read the identity OIDs.
///
/// The two steps are the Kotlin's: discovery is noAuthNoPriv with an empty engine id, because the
/// localized key cannot exist before the engine id is known; the identity request then carries the
/// key localized against that engine id and the HMAC over the message with the auth field zeroed.
/// Why a credentialed v3 probe may not run. Named rather than boolean, so the reason a printer's
/// identity was not read can be logged as which condition failed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CredentialRefusal {
    NotPrivateLan,
    NoPrinterEvidence,
}

impl CredentialRefusal {
    pub fn reason(&self) -> &'static str {
        match self {
            CredentialRefusal::NotPrivateLan => {
                "SNMP v3 refused: host is not on the private LAN"
            }
            CredentialRefusal::NoPrinterEvidence => {
                "SNMP v3 refused: host has shown no printer evidence (no IPP, 631 or 9100 answer)"
            }
        }
    }
}

/// What a host has already shown about itself. `ports` are the ports this scan saw open; `band` is
/// the fingerprint verdict when one has been reached.
#[derive(Debug, Clone, Default)]
pub struct PrinterEvidence {
    pub ports: Vec<u16>,
    pub band: Option<crate::discovery::fingerprint::Band>,
}

/// §51.9: who may receive a v3 credential.
///
/// authNoPriv is not encrypted: the user name travels in the clear and the auth parameter is an HMAC
/// keyed by the localized key, which is an offline guessing oracle for anyone who collects it. So the
/// credential goes only to a host that is both on the private LAN and has already shown it is a
/// printer. Unauthenticated SNMP is untouched by this rule: identification stays as broad as it is.
///
/// The LAN test is `PrivateNetworkGuard.isPrivateLanHost`'s, rule for rule, including its refusal of
/// loopback: this device is never a printer.
pub fn credential_access(host: &str, evidence: &PrinterEvidence) -> Result<(), CredentialRefusal> {
    if !is_private_lan_host(host) {
        return Err(CredentialRefusal::NotPrivateLan);
    }
    let band_says_printer = matches!(
        evidence.band,
        Some(crate::discovery::fingerprint::Band::PrinterCandidate)
            | Some(crate::discovery::fingerprint::Band::ConfirmedPrinter)
    );
    let port_says_printer = evidence.ports.iter().any(|port| *port == 631 || *port == 9100);
    // An answer this scan already recorded counts too: the probe notes every decoded answer under
    // host:port, so a printer that answered IPP has shown itself even when the caller passes no ports.
    let answered = [631u16, 9100u16]
        .iter()
        .chain(evidence.ports.iter())
        .any(|port| {
            let kind = crate::discovery::fingerprint_answers::kind_for(host, *port);
            !kind.is_empty() && kind != "None"
        });
    if band_says_printer || port_says_printer || answered {
        Ok(())
    } else {
        Err(CredentialRefusal::NoPrinterEvidence)
    }
}

fn is_private_lan_host(raw_host: &str) -> bool {
    let host = raw_host
        .trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.')
        .to_ascii_lowercase();
    if host.is_empty() {
        return false;
    }
    if let Some(octets) = parse_ipv4(&host) {
        return matches!(
            octets,
            [10, ..] | [172, 16..=31, ..] | [192, 168, ..] | [169, 254, ..]
        );
    }
    if host.contains(':') {
        let bare = host.split('%').next().unwrap_or("");
        if bare == "::1" {
            return false;
        }
        let first = bare.split(':').next().unwrap_or("");
        if first.is_empty() {
            return false;
        }
        return match u16::from_str_radix(first, 16) {
            Ok(word) => (word & 0xFE00) == 0xFC00 || (word & 0xFFC0) == 0xFE80,
            Err(_) => false,
        };
    }
    if host == "localhost" {
        return false;
    }
    if host.ends_with(".local") || host.ends_with(".lan") || host.ends_with(".home.arpa") {
        return true;
    }
    !host.contains('.')
}

fn parse_ipv4(host: &str) -> Option<[u8; 4]> {
    let parts: Vec<&str> = host.split('.').collect();
    if parts.len() != 4 {
        return None;
    }
    let mut out = [0u8; 4];
    for (index, part) in parts.iter().enumerate() {
        if part.is_empty() || part.len() > 3 {
            return None;
        }
        out[index] = part.parse::<u8>().ok()?;
    }
    Some(out)
}

/// The gated entry the bridge calls: the same exchange as [`probe`], refused before any datagram when
/// the host has not earned a credential.
pub fn probe_guarded(
    host: &str,
    credentials: &SnmpV3Credentials,
    timeout_ms: i32,
    port: i32,
    evidence: &PrinterEvidence,
) -> SnmpV3Result {
    match credential_access(host, evidence) {
        Ok(()) => probe(host, credentials, timeout_ms, port),
        Err(refusal) => SnmpV3Result {
            ok: false,
            engine_id: String::new(),
            values: Vec::new(),
            reason: refusal.reason().to_string(),
        },
    }
}

pub fn probe(host: &str, credentials: &SnmpV3Credentials, timeout_ms: i32, port: i32) -> SnmpV3Result {
    if !credentials.is_usable() {
        return SnmpV3Result {
            reason: "SNMP v3 credentials incomplete".to_string(),
            ..Default::default()
        };
    }
    let timeout = timeout_ms.clamp(300, 5000) as u64;
    let socket = match UdpSocket::bind("0.0.0.0:0") {
        Ok(socket) => socket,
        Err(error) => {
            return SnmpV3Result {
                reason: exchange_failure(&error),
                ..Default::default()
            }
        }
    };
    let _ = socket.set_read_timeout(Some(Duration::from_millis(timeout)));

    // Engine discovery: empty engine id, no auth, reportable.
    let discovery_msg_id = next_msg_id();
    let discovery_request = get_request(
        discovery_msg_id,
        &[],
        0,
        0,
        &credentials.user,
        &[],
        false,
        true,
        &[],
        discovery_msg_id,
    );
    let discovery = match exchange(&socket, host, port, &discovery_request) {
        Ok(parsed) => parsed,
        Err(error) => {
            return SnmpV3Result {
                reason: exchange_failure(&error),
                ..Default::default()
            }
        }
    };
    if discovery.engine_id.is_empty() {
        return SnmpV3Result {
            reason: "device did not return an engine id".to_string(),
            ..Default::default()
        };
    }

    let oids: Vec<String> = IDENTITY_OIDS
        .iter()
        .map(|(_, oid_text)| oid_text.to_string())
        .collect();
    let identity_msg_id = next_msg_id();
    let authenticated =
        credentials.auth_protocol != AuthProtocol::None && !discovery.engine_id.is_empty();
    let localized = if authenticated {
        localized_key(
            &credentials.auth_passphrase,
            &discovery.engine_id,
            credentials.auth_protocol,
        )
    } else {
        Vec::new()
    };
    let assemble = |auth_field: &[u8]| {
        get_request(
            identity_msg_id,
            &discovery.engine_id,
            discovery.engine_boots,
            discovery.engine_time,
            &credentials.user,
            auth_field,
            authenticated,
            true,
            &oids,
            identity_msg_id,
        )
    };
    let auth_field = if authenticated {
        let zeroed = assemble(&[0u8; 12]);
        let mut field = auth_parameter(credentials.auth_protocol, &localized, &zeroed);
        field.resize(12, 0);
        field
    } else {
        Vec::new()
    };
    let identity_request = assemble(&auth_field);

    let response = match exchange(&socket, host, port, &identity_request) {
        Ok(parsed) => parsed,
        Err(error) => {
            return SnmpV3Result {
                reason: exchange_failure(&error),
                ..Default::default()
            }
        }
    };

    let mut values: Vec<(String, String)> = Vec::new();
    for (name, oid_text) in IDENTITY_OIDS.iter() {
        let value = response
            .values
            .iter()
            .find(|(key, _)| key == oid_text)
            .map(|(_, value)| value.clone())
            .unwrap_or_default();
        if !value.trim().is_empty() {
            values.push((name.to_string(), value));
        }
    }
    let reason = if !values.is_empty() {
        String::new()
    } else if response.is_report {
        "device answered with a REPORT (check user/auth)".to_string()
    } else {
        "device answered without identity values".to_string()
    };
    SnmpV3Result {
        ok: !values.is_empty(),
        engine_id: hex(&discovery.engine_id),
        values,
        reason,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::discovery::fingerprint::Band;

    fn hex_of(bytes: &[u8]) -> String {
        hex(bytes)
    }

    /// The RFC 3414 test engine id, the same one the Kotlin test used.
    fn rfc_engine_id() -> Vec<u8> {
        from_hex("8000000001020304")
    }

    // ------------------------------------------------------------ the writer

    /// Catches: an INTEGER encoded with a sign byte it does not need (02020003) or one it does need
    /// dropped (02010080 for 128), either of which shifts every later field by a byte.
    #[test]
    fn integer_uses_minimal_twos_complement() {
        assert_eq!(hex_of(&integer(0)), "020100");
        assert_eq!(hex_of(&integer(3)), "020103");
        assert_eq!(hex_of(&integer(128)), "02020080");
        assert_eq!(hex_of(&integer(255)), "020200ff");
        assert_eq!(hex_of(&integer(256)), "02020100");
    }

    /// Catches: an OID whose subidentifiers are written as raw bytes instead of base-128 varints, or
    /// whose first two arcs are not folded into one subidentifier - both of which produce a request
    /// the printer answers with a malformed-PDU report instead of a value.
    #[test]
    fn oids_encode_to_the_bytes_the_kotlin_pinned() {
        assert_eq!(hex_of(&oid("1.3.6.1.2.1.1.1.0")), "06082b06010201010100");
        assert_eq!(hex_of(&oid("1.3.6.1.2.1.1.2.0")), "06082b06010201010200");
        assert_eq!(
            hex_of(&oid("1.3.6.1.2.1.25.3.2.1.3.1")),
            "060b2b06010201190302010301"
        );
        assert_eq!(
            hex_of(&oid("1.3.6.1.2.1.43.5.1.1.16.1")),
            "060b2b060102012b0501011001"
        );
        // A vendor enterprise number above 127, and the 2.x arc that needs a second byte.
        assert_eq!(hex_of(&oid("1.3.6.1.4.1.2435")), "06072b060104019303");
        // 9999 = 78 * 128 + 15, the two-byte varint shape a large enterprise number takes.
        assert_eq!(hex_of(&oid("1.3.6.1.4.1.9999")), "06072b06010401ce0f");
        assert_eq!(hex_of(&oid("2.100.3")), "0603813403");
        assert_eq!(hex_of(&oid("2.48.51")), "0603810033");
    }

    /// Catches: an encoder and a decoder that disagree on any identity OID, which would send a
    /// request for a value and then fail to find the answer under the name it asked for.
    #[test]
    fn every_identity_oid_survives_an_encode_decode_round_trip() {
        for (name, dotted) in IDENTITY_OIDS {
            let encoded = oid(dotted);
            let decoded = read(&encoded, 0);
            assert_eq!(decoded.as_ref().map(|element| element.tag), Some(0x06), "{name}");
            assert_eq!(oid_value(decoded.as_ref()), dotted, "{name}");
        }
    }

    /// Catches: a decoder that splits the first subidentifier on the first byte, which reads 0.39,
    /// 1.39 and 2.39 as three different shapes instead of one rule.
    #[test]
    fn oid_value_splits_the_first_subidentifier_by_value() {
        assert_eq!(oid_value(read(&from_hex("060127"), 0).as_ref()), "0.39");
        assert_eq!(oid_value(read(&from_hex("06014f"), 0).as_ref()), "1.39");
        assert_eq!(oid_value(read(&from_hex("060177"), 0).as_ref()), "2.39");
    }

    // ------------------------------------------------------------ the reader bounds

    /// Catches: a reader that indexes past a one-byte header - the smallest malformed reply a device
    /// can send, and the one that would panic instead of answering "nothing here".
    #[test]
    fn reader_refuses_a_header_shorter_than_two_bytes() {
        assert_eq!(read(&[], 0), None);
        assert_eq!(read(&[0x30], 0), None);
        assert_eq!(read(&[0x30, 0x00], 1), None);
    }

    /// Catches: a length-of-length that runs off the buffer, including the indefinite length 0x80,
    /// which has no length at all. Both must answer None rather than reading whatever follows.
    #[test]
    fn reader_refuses_a_length_of_length_that_runs_off_the_buffer() {
        assert_eq!(read(&[0x30, 0x82, 0x01], 0), None);
        assert_eq!(read(&[0x30, 0x80, 0x00, 0x00], 0), None);
        assert_eq!(read(&[0x30, 0x84, 0x00, 0x00, 0x00], 0), None);
    }

    /// Catches: a declared length longer than the buffer - the over-read shape. A reply claiming four
    /// gigabytes must be refused, not sliced.
    #[test]
    fn reader_refuses_a_declared_length_longer_than_the_buffer() {
        assert_eq!(read(&[0x30, 0x05, 0x00], 0), None);
        assert_eq!(read(&[0x30, 0x84, 0x7f, 0xff, 0xff, 0xff], 0), None);
        assert_eq!(read(&[0x04, 0x03, 0x41], 0), None);
        // And a well-formed one still reads, so the bounds did not turn into "always None".
        let element = read(&[0x04, 0x02, 0x41, 0x42], 0).expect("a two-byte string reads");
        assert_eq!(element.tag, 0x04);
        assert_eq!(element.content, b"AB");
        assert_eq!(element.end, 4);
    }

    // ------------------------------------------------------------ the v3 message

    /// The full message for one fixed input, byte for byte, so the port cannot drift from the Kotlin
    /// writer: version 3, the auth and reportable flags, the USM with the auth field the caller
    /// passed in, and the scoped PDU with one varbind.
    #[test]
    fn an_authenticated_request_is_the_same_bytes_as_the_kotlin_writer() {
        let engine_id = rfc_engine_id();
        let auth_field = from_hex("a0a1a2a3a4a5a6a7a8a9aaab");
        let message = get_request(
            7,
            &engine_id,
            1,
            100,
            "monitor",
            &auth_field,
            true,
            true,
            &["1.3.6.1.2.1.1.1.0".to_string()],
            7,
        );
        // 65507 is 0xffe3, and as a signed 16-bit value that is negative, so the minimal encoding
        // keeps a leading zero byte: 02 03 00 ff e3. That is what makes the outer length 0x69 and
        // not 0x65, and it is the same rule the 255 -> 020200ff vector pins.
        let expected = concat!(
            "3069",
            "020103",
            "300e",
            "020107",
            "020300ffe3",
            "040105",
            "020103",
            "042b",
            "3029",
            "04088000000001020304",
            "020101",
            "020164",
            "04076d6f6e69746f72",
            "040ca0a1a2a3a4a5a6a7a8a9aaab",
            "0400",
            "3027",
            "04088000000001020304",
            "0400",
            "a019",
            "020107",
            "020100",
            "020100",
            "300e",
            "300c",
            "06082b06010201010100",
            "0500",
        );
        assert_eq!(hex_of(&message), expected);
    }

    /// Catches: an auth field that is rebuilt, zeroed or dropped instead of carried - the caller
    /// computes it, so the assembly must put exactly those bytes on the wire.
    #[test]
    fn the_auth_field_on_the_wire_is_the_one_passed_in() {
        let auth_field = from_hex("0102030405060708090a0b0c");
        let message = get_request(
            7,
            &rfc_engine_id(),
            1,
            100,
            "monitor",
            &auth_field,
            true,
            true,
            &[],
            7,
        );
        let outer = read(&message, 0).expect("message reads");
        let parts = children(&outer.content);
        let usm = children(&read(&parts[2].content, 0).expect("usm reads").content);
        assert_eq!(usm[4].content, auth_field);
        assert_eq!(usm[3].content, b"monitor");
        let flags = children(&parts[1].content)[2].content[0];
        assert_eq!(flags, 0x05, "auth and reportable");
    }

    /// Catches: a request that sets the auth flag while sending an empty auth field, which the
    /// printer answers with a REPORT and no values.
    #[test]
    fn a_no_auth_request_leaves_the_auth_field_empty_and_the_flag_clear() {
        let message = get_request(9, &rfc_engine_id(), 0, 0, "monitor", &[], false, true, &[], 9);
        let outer = read(&message, 0).expect("message reads");
        let parts = children(&outer.content);
        let usm = children(&read(&parts[2].content, 0).expect("usm reads").content);
        assert_eq!(usm[4].content.len(), 0);
        let flags = children(&parts[1].content)[2].content[0];
        assert_eq!(flags, 0x04, "reportable only");
    }

    /// Catches: discovery asking with an engine id or varbinds it does not have yet, which is how a
    /// v3 probe fails before it learns the engine id it needs for the key.
    #[test]
    fn engine_discovery_asks_with_an_empty_engine_id_and_no_varbinds() {
        let message = get_request(11, &[], 0, 0, "monitor", &[], false, true, &[], 11);
        let outer = read(&message, 0).expect("message reads");
        let parts = children(&outer.content);
        let usm = children(&read(&parts[2].content, 0).expect("usm reads").content);
        assert_eq!(usm[0].content.len(), 0);
        assert_eq!(usm[4].content.len(), 0);
        let scoped = children(&parts[3].content);
        let pdu = scoped.last().expect("scoped PDU");
        assert_eq!(pdu.tag, 0xA0);
        let pdu_parts = children(&pdu.content);
        let varbinds = children(&pdu_parts.last().expect("varbind list").content);
        assert_eq!(varbinds.len(), 0);
    }

    // ------------------------------------------------------------ the response

    fn response_with(pdu_tag: u8, values: &[(&str, &str)]) -> Vec<u8> {
        let mut varbinds = Vec::new();
        for (oid_text, value) in values {
            varbinds.extend_from_slice(&sequence(&[oid(oid_text), octet_string(value)]));
        }
        let pdu = tlv(
            pdu_tag,
            &[
                integer(5),
                integer(0),
                integer(0),
                sequence(&[varbinds]),
            ]
            .concat(),
        );
        let engine_id = rfc_engine_id();
        let scoped = sequence(&[octet_string_bytes(&engine_id), octet_string(""), pdu]);
        let usm = sequence(&[
            octet_string_bytes(&engine_id),
            integer(2),
            integer(345),
            octet_string("monitor"),
            octet_string_bytes(&[0u8; 12]),
            octet_string_bytes(&[]),
        ]);
        sequence(&[
            integer(3),
            sequence(&[
                integer(1),
                integer(MAX_MSG_SIZE),
                octet_string_bytes(&[0x04]),
                integer(SECURITY_MODEL_USM),
            ]),
            octet_string_bytes(&usm),
            scoped,
        ])
    }

    /// Catches: a parse that drops values, keeps the BER-encoded OID instead of the dotted text, or
    /// loses the engine boots/time the caller needs before its next request.
    #[test]
    fn a_response_is_parsed_into_named_values() {
        let message = response_with(
            0xA2,
            &[
                ("1.3.6.1.2.1.1.1.0", "Brother NC-8800W"),
                ("1.3.6.1.2.1.43.5.1.1.16.1", "Office Printer"),
            ],
        );
        let parsed = parse_response(&message);
        assert_eq!(parsed.reason, "");
        assert!(!parsed.is_report);
        assert_eq!(parsed.engine_id, rfc_engine_id());
        assert_eq!(parsed.engine_boots, 2);
        assert_eq!(parsed.engine_time, 345);
        assert_eq!(
            parsed.values,
            vec![
                ("1.3.6.1.2.1.1.1.0".to_string(), "Brother NC-8800W".to_string()),
                (
                    "1.3.6.1.2.1.43.5.1.1.16.1".to_string(),
                    "Office Printer".to_string()
                ),
            ]
        );

        let json = parse_response_json(&message);
        assert_eq!(json["engineBoots"], 2);
        assert_eq!(json["engineTime"], 345);
        assert_eq!(json["isReport"], false);
        assert_eq!(json["values"]["1.3.6.1.2.1.1.1.0"], "Brother NC-8800W");
        assert_eq!(json["engineId"], "8000000001020304");
    }

    /// Catches: a REPORT PDU parsed as an ordinary answer with no values, which would read as "the
    /// device has nothing" instead of "the device refused the credentials".
    #[test]
    fn a_report_pdu_is_flagged_as_a_report() {
        let message = response_with(0xA8, &[]);
        let parsed = parse_response(&message);
        assert!(parsed.is_report);
        assert_eq!(parsed.reason, "device answered with a REPORT");
        assert!(parsed.values.is_empty());
    }

    /// Catches: a truncated or non-BER reply panicking the engine, and a wrong version being read as
    /// a v3 answer.
    #[test]
    fn a_bad_reply_comes_back_as_a_reason_not_a_panic() {
        assert_eq!(parse_response(&[0x30, 0x05, 0x00]).reason, "not a BER message");
        assert_eq!(parse_response(&[0x04, 0x00]).reason, "not a sequence");
        assert_eq!(
            parse_response(&sequence(&[integer(1), null_value(), null_value(), null_value()]))
                .reason,
            "not SNMP v3 (version 1)"
        );
        assert_eq!(
            parse_response(&sequence(&[integer(3), null_value()])).reason,
            "short v3 message"
        );
    }

    /// Catches: hex helpers that drop a nibble or stop at the first odd pair, which would silently
    /// shorten an engine id on its way to or from Kotlin.
    #[test]
    fn hex_and_from_hex_round_trip() {
        assert_eq!(hex(&[0x80, 0x00, 0xff]), "8000ff");
        assert_eq!(from_hex("8000ff"), vec![0x80, 0x00, 0xff]);
        assert_eq!(from_hex(""), Vec::<u8>::new());
        assert_eq!(from_hex("zz"), Vec::<u8>::new());
    }

    // ------------------------------------------------------------ the credential gate

    fn evidence(ports: &[u16], band: Option<Band>) -> PrinterEvidence {
        PrinterEvidence {
            ports: ports.to_vec(),
            band,
        }
    }

    /// Catches: a gate that reads a public address, loopback or a bare hostname as "the LAN", which
    /// would let a credential leave for a host this device has no business talking to.
    #[test]
    fn only_a_private_lan_host_may_receive_a_credential() {
        let open = evidence(&[9100], None);
        for private in ["192.168.1.20", "10.0.0.5", "172.16.4.4", "172.31.255.1", "169.254.3.3", "hp-office.local", "printer", "[fd00::5]", "fe80::1%wlan0"] {
            assert_eq!(
                credential_access(private, &open),
                Ok(()),
                "{private} is on the private LAN and has printer evidence"
            );
        }
        for public in ["8.8.8.8", "172.32.0.1", "192.169.1.1", "127.0.0.1", "::1", "localhost", "printer.example.com", "", "   "] {
            assert_eq!(
                credential_access(public, &open),
                Err(CredentialRefusal::NotPrivateLan),
                "{public} must never receive a credential"
            );
        }
    }

    /// Catches: the gate being satisfied by "the host answered something", which is the shape that
    /// leaks the user name and the HMAC to a web server on the LAN.
    #[test]
    fn printer_evidence_is_a_print_port_a_band_or_a_recorded_answer() {
        let private = "192.168.1.20";
        assert_eq!(
            credential_access(private, &evidence(&[631], None)),
            Ok(()),
            "631 is an IPP port"
        );
        assert_eq!(
            credential_access(private, &evidence(&[9100], None)),
            Ok(()),
            "9100 is a print port"
        );
        assert_eq!(
            credential_access(private, &evidence(&[80, 443, 161], None)),
            Err(CredentialRefusal::NoPrinterEvidence),
            "a web page and an SNMP port are not printer evidence"
        );
        assert_eq!(
            credential_access(private, &evidence(&[], Some(Band::PrinterCandidate))),
            Ok(()),
            "a candidate band is printer evidence"
        );
        assert_eq!(
            credential_access(private, &evidence(&[], Some(Band::ConfirmedPrinter))),
            Ok(()),
            "a confirmed band is printer evidence"
        );
        assert_eq!(
            credential_access(private, &evidence(&[], Some(Band::UnknownDevice))),
            Err(CredentialRefusal::NoPrinterEvidence),
            "an unknown band is not printer evidence"
        );
    }

    /// Catches: a refusal that reads as "no identity" instead of naming the condition, which is the
    /// message that costs an hour of someone's day.
    #[test]
    fn a_refusal_names_the_condition_that_failed() {
        let refused_public = probe_guarded(
            "8.8.8.8",
            &SnmpV3Credentials {
                user: "operator".to_string(),
                auth_protocol: crate::snmp_keys::AuthProtocol::Sha1,
                auth_passphrase: "authpass1".to_string(),
            },
            200,
            161,
            &evidence(&[9100], None),
        );
        assert_eq!(
            refused_public.reason,
            "SNMP v3 refused: host is not on the private LAN"
        );
        assert!(!refused_public.ok);

        let refused_evidence = probe_guarded(
            "192.168.1.20",
            &SnmpV3Credentials {
                user: "operator".to_string(),
                auth_protocol: crate::snmp_keys::AuthProtocol::Sha1,
                auth_passphrase: "authpass1".to_string(),
            },
            200,
            161,
            &evidence(&[80], None),
        );
        assert_eq!(
            refused_evidence.reason,
            "SNMP v3 refused: host has shown no printer evidence (no IPP, 631 or 9100 answer)"
        );
    }

    /// Catches: a gate that decides after the socket is open, which is the whole leak with a nicer
    /// log line. A refused probe must send nothing at all.
    #[test]
    fn a_refused_probe_sends_no_datagram() {
        let device = spawn_device(vec![]);
        let credentials = SnmpV3Credentials {
            user: "operator".to_string(),
            auth_protocol: crate::snmp_keys::AuthProtocol::Sha1,
            auth_passphrase: "authpass1".to_string(),
        };
        // Loopback is refused by the LAN rule, and the device is listening on it: if the gate ran
        // after the socket, this datagram would arrive.
        let refused = probe_guarded("127.0.0.1", &credentials, 300, device.port as i32, &evidence(&[9100], None));
        assert_eq!(
            refused.reason,
            "SNMP v3 refused: host is not on the private LAN"
        );
        let seen = device.handle.join().expect("the fake device thread ends");
        assert!(
            seen.is_empty(),
            "a refused probe sent {} datagram(s) to the device",
            seen.len()
        );
    }

    // ------------------------------------------------------------ the exchange

    use std::net::UdpSocket;
    use std::sync::mpsc;
    use std::thread;
    use std::time::Duration;

    struct FakeDevice {
        port: u16,
        handle: thread::JoinHandle<Vec<Vec<u8>>>,
    }

    /// A UDP device on loopback that answers each datagram with the next scripted reply, and hands
    /// back every request it saw. `None` means "receive this one and say nothing".
    fn spawn_device(replies: Vec<Option<Vec<u8>>>) -> FakeDevice {
        let socket = UdpSocket::bind("127.0.0.1:0").expect("bind the fake device");
        let port = socket.local_addr().expect("local addr").port();
        let handle = thread::spawn(move || {
            let _ = socket.set_read_timeout(Some(Duration::from_millis(1200)));
            let mut seen = Vec::new();
            let mut buffer = [0u8; 4096];
            for reply in replies {
                match socket.recv_from(&mut buffer) {
                    Ok((length, peer)) => {
                        seen.push(buffer[..length].to_vec());
                        if let Some(payload) = reply {
                            let _ = socket.send_to(&payload, peer);
                        }
                    }
                    Err(_) => break,
                }
            }
            seen
        });
        FakeDevice { port, handle }
    }

    fn sha1_credentials() -> SnmpV3Credentials {
        SnmpV3Credentials {
            user: "monitor".to_string(),
            auth_protocol: AuthProtocol::Sha1,
            auth_passphrase: "maplesyrup".to_string(),
        }
    }

    fn identity_response(values: &[(&str, &str)]) -> Vec<u8> {
        response_with(0xA2, values)
    }

    /// Catches: a probe that reads the discovery answer and never asks for the identity OIDs, or
    /// that keeps the BER OIDs instead of the four names the caller looks up by.
    #[test]
    fn probe_reads_the_identity_values_from_a_device_that_answers() {
        let device = spawn_device(vec![
            Some(response_with(0xA8, &[])),
            Some(identity_response(&[
                ("1.3.6.1.2.1.1.1.0", "Brother NC-8800W"),
                ("1.3.6.1.2.1.43.5.1.1.16.1", "Office Printer"),
            ])),
        ]);
        let result = probe("127.0.0.1", &sha1_credentials(), 1500, device.port as i32);
        let seen = device.handle.join().expect("device thread");

        assert!(result.ok, "reason={}", result.reason);
        assert_eq!(result.reason, "");
        assert_eq!(result.engine_id, "8000000001020304");
        assert_eq!(result.value("sysDescr"), "Brother NC-8800W");
        assert_eq!(result.value("prtGeneralPrinterName"), "Office Printer");
        assert_eq!(result.values.len(), 2, "an absent OID is absent, not blank");
        assert_eq!(seen.len(), 2, "discovery, then identity");
    }

    /// A reply with no engine id at all: the shape a v3 device sends before it is configured, and
    /// the one case where the probe must stop rather than localize a key against nothing.
    fn response_without_engine_id() -> Vec<u8> {
        let pdu = tlv(
            0xA2,
            &[integer(5), integer(0), integer(0), sequence(&[])].concat(),
        );
        let scoped = sequence(&[octet_string_bytes(&[]), octet_string(""), pdu]);
        let usm = sequence(&[
            octet_string_bytes(&[]),
            integer(0),
            integer(0),
            octet_string("monitor"),
            octet_string_bytes(&[]),
            octet_string_bytes(&[]),
        ]);
        sequence(&[
            integer(3),
            sequence(&[
                integer(1),
                integer(MAX_MSG_SIZE),
                octet_string_bytes(&[0x04]),
                integer(SECURITY_MODEL_USM),
            ]),
            octet_string_bytes(&usm),
            scoped,
        ])
    }

    /// Catches: a probe that goes on to the identity request with an empty engine id, where the
    /// localized key cannot exist, and reports "no values" instead of what went wrong.
    #[test]
    fn probe_reports_a_device_that_returns_no_engine_id() {
        let device = spawn_device(vec![Some(response_without_engine_id())]);
        let result = probe("127.0.0.1", &sha1_credentials(), 1500, device.port as i32);
        device.handle.join().expect("device thread");

        assert!(!result.ok);
        assert_eq!(result.reason, "device did not return an engine id");
        assert_eq!(result.engine_id, "");
    }

    /// Catches: a REPORT on the identity request read as "the device has nothing", which hides a
    /// credentials problem behind an empty result.
    #[test]
    fn probe_reports_a_report_on_the_identity_request() {
        let device = spawn_device(vec![
            Some(response_with(0xA8, &[])),
            Some(response_with(0xA8, &[])),
        ]);
        let result = probe("127.0.0.1", &sha1_credentials(), 1500, device.port as i32);
        device.handle.join().expect("device thread");

        assert!(!result.ok);
        assert_eq!(result.reason, "device answered with a REPORT (check user/auth)");
    }

    /// Catches: a GetResponse with no values being reported as a success with an empty map.
    #[test]
    fn probe_reports_a_device_that_answers_without_identity_values() {
        let device = spawn_device(vec![
            Some(response_with(0xA8, &[])),
            Some(identity_response(&[])),
        ]);
        let result = probe("127.0.0.1", &sha1_credentials(), 1500, device.port as i32);
        device.handle.join().expect("device thread");

        assert!(!result.ok);
        assert_eq!(result.reason, "device answered without identity values");
    }

    /// Catches: a short passphrase reaching the network, where it produces a REPORT that reads like
    /// a device fault instead of a settings mistake.
    #[test]
    fn probe_refuses_incomplete_credentials_before_any_datagram() {
        let device = spawn_device(vec![None]);
        let credentials = SnmpV3Credentials {
            user: "monitor".to_string(),
            auth_protocol: AuthProtocol::Sha1,
            auth_passphrase: "short".to_string(),
        };
        let result = probe("127.0.0.1", &credentials, 1000, device.port as i32);
        let seen = device.handle.join().expect("device thread");

        assert!(!result.ok);
        assert_eq!(result.reason, "SNMP v3 credentials incomplete");
        assert!(seen.is_empty(), "no datagram may leave the app for unusable credentials");
    }

    /// The Kotlin's exchange() never returned null: a silent device threw a SocketTimeoutException,
    /// which the outer catch turned into this reason. So the "no response to engine discovery"
    /// branch was unreachable there, and the port keeps the reason the app actually shows.
    #[test]
    fn probe_reports_a_timeout_as_the_same_reason_the_kotlin_did() {
        let device = spawn_device(vec![None]);
        let started = std::time::Instant::now();
        let result = probe("127.0.0.1", &sha1_credentials(), 300, device.port as i32);
        device.handle.join().expect("device thread");

        assert!(!result.ok);
        assert_eq!(result.reason, "SNMP v3 exchange failed: SocketTimeoutException");
        assert!(
            started.elapsed() < Duration::from_secs(3),
            "a silent device must not hang the probe"
        );
    }

    /// Catches: an identity request whose auth field is not the HMAC of the zeroed message - a wrong
    /// key, a wrong engine id, or the field computed over a message that already carried the zeros.
    /// A printer answers such a request with a REPORT and the identity silently never arrives.
    #[test]
    fn the_identity_request_carries_a_verifiable_hmac_over_the_zeroed_message() {
        let device = spawn_device(vec![
            Some(response_with(0xA8, &[])),
            Some(identity_response(&[("1.3.6.1.2.1.1.1.0", "Brother NC-8800W")])),
        ]);
        let credentials = sha1_credentials();
        let result = probe("127.0.0.1", &credentials, 1500, device.port as i32);
        let seen = device.handle.join().expect("device thread");
        assert!(result.ok, "reason={}", result.reason);

        let identity_request = seen.get(1).expect("the identity request");
        let outer = read(identity_request, 0).expect("the request reads");
        let parts = children(&outer.content);
        let msg_id = integer_value(children(&parts[1].content).first());
        let usm = children(&read(&parts[2].content, 0).expect("usm reads").content);
        let on_the_wire = usm[4].content.clone();
        assert_eq!(on_the_wire.len(), 12, "an auth parameter is twelve bytes");
        assert!(on_the_wire.iter().any(|byte| *byte != 0), "not the zeroed field");

        let scoped = children(&parts[3].content);
        let pdu = scoped.last().expect("the PDU");
        let request_id = integer_value(children(&pdu.content).first());

        let oids: Vec<String> = IDENTITY_OIDS
            .iter()
            .map(|(_, oid_text)| oid_text.to_string())
            .collect();
        let zeroed = get_request(
            msg_id,
            &rfc_engine_id(),
            2,
            345,
            "monitor",
            &[0u8; 12],
            true,
            true,
            &oids,
            request_id,
        );
        let key = crate::snmp_keys::localized_key(
            &credentials.auth_passphrase,
            &rfc_engine_id(),
            credentials.auth_protocol,
        );
        let expected = crate::snmp_keys::auth_parameter(credentials.auth_protocol, &key, &zeroed);
        assert_eq!(
            on_the_wire,
            expected[..12].to_vec(),
            "the field must be the HMAC of the zeroed message under the localized key"
        );

        // And a different passphrase gives a different field: this is what a printer checks, and a
        // wrong key is the failure that is silent on the wire.
        let other_key = crate::snmp_keys::localized_key("maple-syrup", &rfc_engine_id(), credentials.auth_protocol);
        let other = crate::snmp_keys::auth_parameter(credentials.auth_protocol, &other_key, &zeroed);
        assert_ne!(on_the_wire, other[..12].to_vec());
    }

    /// Catches: a noAuthNoPriv request that sets the auth flag over an empty field, which a v3
    /// printer answers with a REPORT.
    #[test]
    fn no_auth_credentials_send_an_empty_auth_field_and_clear_the_flag() {
        let device = spawn_device(vec![
            Some(response_with(0xA8, &[])),
            Some(identity_response(&[("1.3.6.1.2.1.1.1.0", "Brother NC-8800W")])),
        ]);
        let credentials = SnmpV3Credentials {
            user: "monitor".to_string(),
            auth_protocol: AuthProtocol::None,
            auth_passphrase: String::new(),
        };
        let result = probe("127.0.0.1", &credentials, 1500, device.port as i32);
        let seen = device.handle.join().expect("device thread");
        assert!(result.ok, "reason={}", result.reason);

        let outer = read(seen.get(1).expect("identity request"), 0).expect("reads");
        let parts = children(&outer.content);
        let usm = children(&read(&parts[2].content, 0).expect("usm reads").content);
        assert_eq!(usm[4].content.len(), 0);
        assert_eq!(children(&parts[1].content)[2].content[0], 0x04, "reportable only");
    }

    /// Catches: a discovery step that carries an engine id, an auth field or varbinds it cannot have
    /// yet - and pins that the probe uses the ported writer rather than its own assembly.
    #[test]
    fn the_discovery_request_is_the_ported_writer_with_an_empty_engine_id() {
        let device = spawn_device(vec![Some(response_with(0xA8, &[])), Some(identity_response(&[]))]);
        let result = probe("127.0.0.1", &sha1_credentials(), 1500, device.port as i32);
        let seen = device.handle.join().expect("device thread");
        assert!(!result.ok, "this device returns an engine id but no values");

        let discovery = seen.get(0).expect("the discovery request");
        let outer = read(discovery, 0).expect("reads");
        let parts = children(&outer.content);
        let msg_id = integer_value(children(&parts[1].content).first());
        let expected = get_request(msg_id, &[], 0, 0, "monitor", &[], false, true, &[], msg_id);
        assert_eq!(discovery, &expected);
    }
}
