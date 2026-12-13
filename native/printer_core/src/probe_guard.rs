//! Spec 51.4 (rows 51.18, 51.19): during discovery verification only queries that produce no
//! printing may be sent - IPP property reads, SNMP reads, HTTP read requests and certificate
//! reads. Nothing may carry a document, a print command or a state change.
//!
//! One allow-list over the bytes a probe is about to write. Anything this list cannot recognise as
//! a read is refused; it never guesses.
//!
//! The Kotlin guard (`app/src/main/java/com/mtolba/printerhubpro/network/DiscoveryProbeGuard.kt`)
//! is the same rule for the probes the app builds, and it is not a mirror of this one: Kotlin builds
//! HTTP, TLS and PJL probes, and never builds an IPP, SNMP or LPD probe, so those three kinds are
//! this guard's alone. What the two sides share is pinned in `tools/fixtures/probe_allow_list.json`,
//! which both sides' tests read: the cap, the kinds each side covers, and the PJL commands that are
//! reads and the ones that are not. Payload tolerance is not shared and is not pinned there: Kotlin
//! strips only the UEL wrapper and refuses a line it does not recognise, so a CRLF-wrapped or
//! UEL-separated payload this guard accepts is refused by the app. That direction is safe - nothing
//! the app allows is refused here for a wrapper reason - but it is a difference, and this comment
//! says so instead of claiming the two lists are one.
//!
//! A refusal means no bytes are written: every caller of this guard checks here before its write,
//! and SNMP asks before the request can be built at all.
//!
//! What this does not cover, said plainly:
//!  - `SnmpRead` has no caller at a write site: the engine's SNMP reads are built in `snmp.rs`,
//!    which asks this guard inside `build_snmp_request`, so a message that is not a read cannot be
//!    constructed and the refusal happens before any socket exists. Its only production write site
//!    is the send in `snmp_request`, which can only send a message this guard has passed. The check
//!    sits in the builder rather than at that send because the send loops over resolved addresses,
//!    and a check per attempt would run after a bind with part of the deadline already spent.
//!  - `TlsCertRead` has no caller in this crate yet. The engine's TLS check is passive (it reads a
//!    greeting and writes nothing). Its rule is here so the list is one list, and so the first
//!    sender that uses it cannot skip it.
//!  - SLP's UDP 427 service request is not one of the kinds and does not pass through here.
//!  - `SsdpSearch` and `MdnsQuery` are asked at every write in `discovery/ssdp.rs` and
//!    `discovery/mdns_wire.rs`: the three M-SEARCH sends and the LOCATION GET in `ssdp.rs`, and the
//!    query in `mdns_wire.rs`. A refusal there is a device that does not appear, never a packet on
//!    the wire.
//!  - `LpdQueueState` is one of the kinds and does pass through here; its sender is
//!    `discovery/adaptive_probe.rs`, which asks before it writes.
//!  - `snmp_v3.rs`'s `probe_guarded` guards credential access, not the wire; its one send is
//!    classified out of scope below with the rest.
//!  - The crate's other writers - seven files that put bytes on a socket without asking - are named
//!    with a reason each in `every_socket_write_in_the_crate_is_classified` below. This guard is not
//!    the crate's only writer, and the comment that read as if it were is why that test exists.

/// The probes the engine may send, spelled as the Kotlin enum spells them.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProbeKind {
    IppGetPrinterAttributes,
    SnmpRead,
    HttpRead,
    TlsCertRead,
    PjlRead,
    /// RFC 1179 op 03, the queue-state query. Not in the Kotlin enum: the engine is the only side
    /// that speaks LPD, and op 03 is the one LPD request that cannot start a print.
    LpdQueueState,
    /// One SSDP `M-SEARCH`. A search asks the multicast group who is there; it carries no document
    /// bytes and no print command.
    SsdpSearch,
    /// One mDNS query. The same question as the SSDP search over a different wire: a question, and
    /// no answers.
    MdnsQuery,
    /// One SLPv2 service request (RFC 2608 function 1) on UDP 427. §51.5 asks the printer service
    /// directory who is there; the request carries no attributes to register, no document bytes and
    /// no print command. Row 51.75: the SLP datagram used to leave the socket without passing this
    /// list, so the one write in the module that never asked was the one nobody could see.
    SlpServiceRequest,
}

impl ProbeKind {
    /// The name a refusal carries, spelled as the Kotlin enum spells it.
    pub fn name(self) -> &'static str {
        match self {
            ProbeKind::IppGetPrinterAttributes => "IPP_GET_PRINTER_ATTRIBUTES",
            ProbeKind::SnmpRead => "SNMP_READ",
            ProbeKind::HttpRead => "HTTP_READ",
            ProbeKind::TlsCertRead => "TLS_CERT_READ",
            ProbeKind::PjlRead => "PJL_READ",
            ProbeKind::LpdQueueState => "LPD_QUEUE_STATE",
            ProbeKind::SsdpSearch => "SSDP_SEARCH",
            ProbeKind::MdnsQuery => "MDNS_QUERY",
            ProbeKind::SlpServiceRequest => "SLP_SERVICE_REQUEST",
        }
    }
}

/// The most a probe may put on the wire. The Kotlin guard's cap, for the same reason: a probe is a
/// question, and a question that needs more than this is a document.
pub const MAX_PAYLOAD_BYTES: usize = 2048;

/// RFC 2608 header: version, function, then a three-byte length.
const SLP_HEADER_BYTES: usize = 5;
const SLP_VERSION: u8 = 2;
/// RFC 2608 §8.1: a Service Request. The only SLP function this app may send.
const SLP_FUNCTION_SERVICE_REQUEST: u8 = 1;

const IPP_GET_PRINTER_ATTRIBUTES_OP: u16 = 0x000B;
const IPP_END_OF_ATTRIBUTES: u8 = 0x03;
const LPD_OP_SEND_QUEUE_STATE_SHORT: u8 = 0x03;
const UEL: [u8; 9] = [0x1B, 0x25, 0x2D, 0x31, 0x32, 0x33, 0x34, 0x35, 0x58]; // ESC%-12345X

/// A probe that will not be sent, and why. [`ProbeRefusal::line`] is the one line a caller records:
/// it names the probe and the reason, so a record says which question was refused instead of
/// "probe failed".
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProbeRefusal {
    pub probe: &'static str,
    pub code: &'static str,
}

impl ProbeRefusal {
    pub fn line(&self) -> String {
        format!("probe {} refused: {}", self.probe, self.code)
    }
}

fn refuse(kind: ProbeKind, code: &'static str) -> ProbeRefusal {
    ProbeRefusal {
        probe: kind.name(),
        code,
    }
}

/// The allow-list. `Ok` means these bytes are a read and may be written; `Err` names the probe and
/// the reason it may not be.
pub fn check(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    if payload.len() > MAX_PAYLOAD_BYTES {
        return Err(refuse(kind, "PAYLOAD_TOO_LARGE"));
    }
    match kind {
        ProbeKind::TlsCertRead => {
            if payload.is_empty() {
                Ok(())
            } else {
                Err(refuse(kind, "TLS_PAYLOAD_NOT_ALLOWED"))
            }
        }
        ProbeKind::HttpRead => check_http(kind, payload),
        ProbeKind::IppGetPrinterAttributes => check_ipp(kind, payload),
        ProbeKind::SnmpRead => check_snmp(kind, payload),
        ProbeKind::PjlRead => check_pjl(kind, payload),
        ProbeKind::LpdQueueState => check_lpd(kind, payload),
        ProbeKind::SsdpSearch => check_ssdp(kind, payload),
        ProbeKind::MdnsQuery => check_mdns(kind, payload),
        ProbeKind::SlpServiceRequest => check_slp(kind, payload),
    }
}

/// An HTTP read is a GET or a HEAD, and nothing after its blank line. The method is read from the
/// bytes that would go out rather than from a parameter, because a caller that passes "GET" and
/// writes a POST is exactly the mistake this list exists to catch.
fn check_http(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    let text = String::from_utf8_lossy(payload);
    let method = text
        .split_whitespace()
        .next()
        .unwrap_or("")
        .to_ascii_uppercase();
    if method != "GET" && method != "HEAD" {
        return Err(refuse(kind, "HTTP_METHOD_NOT_READ"));
    }
    if let Some(at) = find(payload, b"\r\n\r\n") {
        if at + 4 != payload.len() {
            return Err(refuse(kind, "HTTP_BODY_NOT_ALLOWED"));
        }
    }
    Ok(())
}

/// The IPP body is what is checked: version(2) + operation-id(2), ending at the end-of-attributes
/// tag, because a document would follow it. When the payload carries an HTTP wrapper the body is
/// taken from after the blank line, and a declared Content-Length that is not the body's own length
/// is refused too - otherwise a document is riding behind the attributes with the header covering
/// only the question.
fn check_ipp(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    let split = find(payload, b"\r\n\r\n").map(|at| at + 4).unwrap_or(0);
    let (head, body) = payload.split_at(split);
    if body.len() < 8 {
        return Err(refuse(kind, "IPP_TOO_SHORT"));
    }
    let op = u16::from_be_bytes([body[2], body[3]]);
    if op != IPP_GET_PRINTER_ATTRIBUTES_OP {
        return Err(refuse(kind, "IPP_OPERATION_NOT_READ"));
    }
    if body[body.len() - 1] != IPP_END_OF_ATTRIBUTES {
        return Err(refuse(kind, "IPP_TRAILING_DATA"));
    }
    if let Some(declared) = content_length(head) {
        if declared != body.len() {
            return Err(refuse(kind, "IPP_TRAILING_DATA"));
        }
    }
    Ok(())
}

/// SNMPv1/v2c: SEQUENCE { INTEGER version, OCTET STRING community, PDU }. Only Get, GetNext and
/// GetBulk are reads; a Set changes the device and v3 is refused because its PDU cannot be reached
/// without walking the message security model, and a guard that cannot see the PDU must not guess.
fn check_snmp(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    fn read_len(p: &[u8], i: &mut usize) -> Option<usize> {
        let first = *p.get(*i)?;
        *i += 1;
        if first < 0x80 {
            return Some(first as usize);
        }
        let n = (first & 0x7F) as usize;
        if n == 0 || n > 2 || *i + n > p.len() {
            return None;
        }
        let mut len = 0usize;
        for _ in 0..n {
            len = (len << 8) | *p.get(*i)? as usize;
            *i += 1;
        }
        Some(len)
    }

    let mut i = 0usize;
    if payload.first() != Some(&0x30) {
        return Err(refuse(kind, "SNMP_NOT_SEQUENCE"));
    }
    i += 1;
    if read_len(payload, &mut i).is_none() {
        return Err(refuse(kind, "SNMP_BAD_LENGTH"));
    }
    if payload.get(i) != Some(&0x02) {
        return Err(refuse(kind, "SNMP_NO_VERSION"));
    }
    i += 1;
    match read_len(payload, &mut i) {
        Some(1) => {}
        Some(_) => return Err(refuse(kind, "SNMP_BAD_VERSION")),
        None => return Err(refuse(kind, "SNMP_BAD_LENGTH")),
    }
    let version = match payload.get(i) {
        Some(v) => *v,
        None => return Err(refuse(kind, "SNMP_BAD_VERSION")),
    };
    i += 1;
    if version != 0 && version != 1 {
        return Err(refuse(kind, "SNMP_VERSION_NOT_INSPECTABLE"));
    }
    if payload.get(i) != Some(&0x04) {
        return Err(refuse(kind, "SNMP_NO_COMMUNITY"));
    }
    i += 1;
    let community_len = match read_len(payload, &mut i) {
        Some(len) => len,
        None => return Err(refuse(kind, "SNMP_BAD_LENGTH")),
    };
    i += community_len;
    let pdu = match payload.get(i) {
        Some(tag) => *tag,
        None => return Err(refuse(kind, "SNMP_NO_PDU")),
    };
    match pdu {
        0xA0 | 0xA1 | 0xA5 => Ok(()),
        0xA3 => Err(refuse(kind, "SNMP_SET_REFUSED")),
        _ => Err(refuse(kind, "SNMP_PDU_NOT_READ")),
    }
}

/// Only UEL and the read-only INFO/INQUIRE commands, as printable ASCII lines. A PJL line the list
/// does not name is refused, which is what keeps `@PJL SET` and `@PJL ENTER LANGUAGE` off the wire.
fn check_pjl(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    if payload.is_empty() {
        return Err(refuse(kind, "PJL_EMPTY"));
    }
    // The engine wraps the command as UEL + command + UEL + CRLF, so the line ending is trimmed
    // before the wrapper: otherwise the trailing UEL is left inside the payload and read as a
    // command of its own.
    let mut start = 0usize;
    let mut end = payload.len();
    while start < end && (payload[start] == 0x0A || payload[start] == 0x0D) {
        start += 1;
    }
    while end > start && (payload[end - 1] == 0x0A || payload[end - 1] == 0x0D) {
        end -= 1;
    }
    while end - start >= UEL.len() && payload[start..start + UEL.len()] == UEL {
        start += UEL.len();
    }
    while end - start >= UEL.len() && payload[end - UEL.len()..end] == UEL {
        end -= UEL.len();
    }
    let rest = &payload[start..end];
    if rest
        .iter()
        .any(|b| !(*b == 0x0A || *b == 0x0D || (0x20..=0x7E).contains(b)))
    {
        return Err(refuse(kind, "PJL_NON_TEXT_BYTES"));
    }
    let text = String::from_utf8_lossy(rest);
    let lines: Vec<&str> = text
        .split(['\r', '\n'])
        .map(|line| line.trim())
        .filter(|line| !line.is_empty())
        .collect();
    if lines.is_empty() {
        return Err(refuse(kind, "PJL_NO_COMMAND"));
    }
    let uel_text = String::from_utf8_lossy(&UEL).to_string();
    for line in lines {
        if line == uel_text {
            continue; // the wrapper between two commands, not a command
        }
        if !pjl_line_is_a_read(line) {
            return Err(refuse(kind, "PJL_COMMAND_NOT_READ"));
        }
    }
    Ok(())
}

fn pjl_line_is_a_read(line: &str) -> bool {
    // The six kinds this guard has always accepted, plus VARIABLES, which
    // `capabilities/pjl_extractor.rs` sends during a capability read. `@PJL INFO` asks a question
    // and changes nothing, and VARIABLES is one more question of that kind. It was missing until
    // row 51.4's discovery path was traced writer by writer, and the guard would have refused a
    // read the crate itself sends.
    const INFO_KINDS: [&str; 7] = [
        "ID",
        "STATUS",
        "CONFIG",
        "MEMORY",
        "PAGECOUNT",
        "FILESYS",
        "VARIABLES",
    ];
    if let Some(rest) = line.strip_prefix("@PJL INFO ") {
        return INFO_KINDS.contains(&rest.trim());
    }
    for verb in ["@PJL INQUIRE ", "@PJL DINQUIRE "] {
        if let Some(rest) = line.strip_prefix(verb) {
            let value = rest.trim();
            return !value.is_empty()
                && value
                    .chars()
                    .all(|c| c.is_ascii_uppercase() || c.is_ascii_digit() || c == '_');
        }
    }
    false
}

/// RFC 1179 5.1: op 03 asks for the queue state and cannot start a print. Op 01 ("print any waiting
/// jobs") and op 02 are refused, and so is an empty payload, which would be a connect and nothing
/// else.
fn check_lpd(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    match payload.first() {
        None => Err(refuse(kind, "LPD_EMPTY")),
        Some(&LPD_OP_SEND_QUEUE_STATE_SHORT) => Ok(()),
        Some(_) => Err(refuse(kind, "LPD_OPERATION_NOT_READ")),
    }
}

/// A DNS header is twelve bytes. Anything shorter is not a question anyone can answer.
const MDNS_HEADER_BYTES: usize = 12;

/// The QR bit, set on a response and clear on a query.
const MDNS_QR_BIT: u16 = 0x8000;

/// The opcode field. Opcode 0 is a standard query; every other value asks for something to change.
const MDNS_OPCODE_MASK: u16 = 0x7800;

/// SSDP's read is one `M-SEARCH`. Everything else on that port asks the group to act - a `NOTIFY`
/// announces this device to it, a `SUBSCRIBE` asks to be told about others - so the method is the
/// whole rule, and the `MAN` header is what makes a search a discovery rather than something else.
/// Asked at every write in `discovery/ssdp.rs`: the three M-SEARCH sends and the LOCATION GET
/// reach this guard before the bytes go out, so a refusal is a device that does not appear and
/// never a packet on the wire.
fn check_ssdp(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    let text = String::from_utf8_lossy(payload);
    let mut lines = text.split("\r\n");
    let request_line = lines.next().unwrap_or("");
    let mut parts = request_line.split(' ');
    let method = parts.next().unwrap_or("");
    let target = parts.next().unwrap_or("");
    if method != "M-SEARCH" || target != "*" {
        return Err(refuse(kind, "SSDP_REQUEST_NOT_A_SEARCH"));
    }
    let mut man_is_discover = false;
    let mut has_st = false;
    let mut has_host = false;
    for line in lines {
        let lower = line.to_ascii_lowercase();
        if let Some(value) = lower.strip_prefix("man:") {
            man_is_discover = value.trim() == "\"ssdp:discover\"";
        } else if lower.starts_with("st:") {
            has_st = true;
        } else if lower.starts_with("host:") {
            has_host = true;
        }
    }
    if !(man_is_discover && has_st && has_host) {
        return Err(refuse(kind, "SSDP_NOT_A_DISCOVERY_SEARCH"));
    }
    if let Some(at) = find(payload, b"\r\n\r\n") {
        if at + 4 != payload.len() {
            return Err(refuse(kind, "SSDP_BODY_NOT_ALLOWED"));
        }
    }
    Ok(())
}

/// mDNS's read is a query: the standard header, the QR bit clear, at least one question, and no
/// answers. A packet with QR set is a response, which only ever answers somebody else's question,
/// and one with answers attached is a response whose flag was lost.
/// Asked at every write in `discovery/mdns_wire.rs`: the query reaches this guard before the
/// bytes go out, so a refusal is a device that does not appear and never a packet on the wire.
/// An SLPv2 service request is version 2, function 1, and nothing else is sent on that socket.
///
/// The function byte is read from the bytes that would go out, not from a parameter: functions 2 to 8
/// are replies, and 9 to 11 register, deregister and acknowledge a service - the three SLP functions
/// that change state on someone else's network. A caller that passes "service request" and writes a
/// registration is exactly the mistake this list exists to catch.
fn check_slp(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    if payload.len() < SLP_HEADER_BYTES {
        return Err(refuse(kind, "SLP_HEADER_TRUNCATED"));
    }
    if payload[0] != SLP_VERSION {
        return Err(refuse(kind, "SLP_VERSION_NOT_ALLOWED"));
    }
    if payload[1] != SLP_FUNCTION_SERVICE_REQUEST {
        return Err(refuse(kind, "SLP_FUNCTION_NOT_A_REQUEST"));
    }
    Ok(())
}

fn check_mdns(kind: ProbeKind, payload: &[u8]) -> Result<(), ProbeRefusal> {
    if payload.len() < MDNS_HEADER_BYTES {
        return Err(refuse(kind, "MDNS_HEADER_TRUNCATED"));
    }
    let flags = u16::from_be_bytes([payload[2], payload[3]]);
    if flags & MDNS_QR_BIT != 0 || flags & MDNS_OPCODE_MASK != 0 {
        return Err(refuse(kind, "MDNS_NOT_A_QUERY"));
    }
    let questions = u16::from_be_bytes([payload[4], payload[5]]);
    let answers = u16::from_be_bytes([payload[6], payload[7]]);
    if questions == 0 || answers != 0 {
        return Err(refuse(kind, "MDNS_NOT_A_QUERY"));
    }
    Ok(())
}

fn find(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || haystack.len() < needle.len() {
        return None;
    }
    (0..=haystack.len() - needle.len()).find(|&i| haystack[i..i + needle.len()] == *needle)
}

fn content_length(head: &[u8]) -> Option<usize> {
    let text = String::from_utf8_lossy(head).to_ascii_lowercase();
    for line in text.split("\r\n") {
        if let Some(rest) = line.strip_prefix("content-length:") {
            return rest.trim().parse::<usize>().ok();
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::{Path, PathBuf};

    /// The engine's own HTTP probe bytes, built the way `build_get_request` builds them.
    fn http_get() -> Vec<u8> {
        b"GET / HTTP/1.0\r\nHost: 10.0.0.5\r\nUser-Agent: TolbaPrintProbe/1.0\r\n\r\n".to_vec()
    }

    /// An IPP POST the way `probe_ipp_payload` writes it: header, blank line, the question.
    fn ipp_post(op: u16, trailing: &[u8]) -> Vec<u8> {
        let mut body = vec![0x01, 0x01];
        body.extend_from_slice(&op.to_be_bytes());
        body.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x01]); // request id, operation group
        body.extend_from_slice(trailing);
        body.push(IPP_END_OF_ATTRIBUTES);
        let mut out = format!(
            "POST /ipp/print HTTP/1.0\r\nHost: 10.0.0.5:631\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\n\r\n",
            body.len()
        )
        .into_bytes();
        out.extend_from_slice(&body);
        out
    }

    fn snmp(version: u8, pdu: u8) -> Vec<u8> {
        vec![
            0x30, 0x1A, 0x02, 0x01, version, 0x04, 0x06, 0x70, 0x75, 0x62, 0x6C, 0x69, 0x63, pdu,
            0x0D,
        ]
    }

    fn pjl(command: &str) -> Vec<u8> {
        let mut out = UEL.to_vec();
        out.extend_from_slice(command.as_bytes());
        out.extend_from_slice(b"\r\n");
        out.extend_from_slice(&UEL);
        out
    }

    #[test]
    fn the_shared_vocabulary_is_the_fixture_and_not_a_comment() {
        // 51.4: the app's guard and this one are two implementations, so what they share is pinned in
        // a file both sides read rather than in a comment claiming agreement. What the fixture does
        // not pin is payload tolerance, which the module comment states instead of papering over.
        let fixture: serde_json::Value =
            serde_json::from_str(include_str!("../../../tools/fixtures/probe_allow_list.json"))
                .expect("the shared allow-list is JSON");

        let mut engine: Vec<&str> = [
            ProbeKind::IppGetPrinterAttributes,
            ProbeKind::SnmpRead,
            ProbeKind::HttpRead,
            ProbeKind::TlsCertRead,
            ProbeKind::PjlRead,
            ProbeKind::LpdQueueState,
            ProbeKind::SsdpSearch,
            ProbeKind::MdnsQuery,
        ]
        .iter()
        .map(|kind| kind.name())
        .collect();
        engine.sort_unstable();
        let mut named: Vec<&str> = fixture["engineKinds"]
            .as_array()
            .expect("engineKinds is a list")
            .iter()
            .map(|value| value.as_str().expect("a kind name"))
            .collect();
        named.sort_unstable();
        assert_eq!(
            named, engine,
            "the engine's kind list changed; the fixture has to change with it"
        );

        let app: Vec<&str> = fixture["appKinds"]
            .as_array()
            .expect("appKinds is a list")
            .iter()
            .map(|value| value.as_str().expect("a kind name"))
            .collect();
        for kind in &app {
            assert!(
                engine.contains(kind),
                "{kind} is in the app's list and not in the engine's"
            );
        }

        assert_eq!(
            fixture["maxPayloadBytes"].as_u64().expect("a number") as usize,
            MAX_PAYLOAD_BYTES,
            "the two guards have to cap a probe at the same size"
        );

        for command in fixture["pjlReadCommands"]
            .as_array()
            .expect("pjlReadCommands is a list")
        {
            let command = command.as_str().expect("a command");
            assert_eq!(
                check(ProbeKind::PjlRead, &pjl(command)),
                Ok(()),
                "{command} is a read on both sides"
            );
        }
        // The commands only the engine sends. They are kept out of the shared list because the app
        // never builds them, and the engine's guard still has to accept them - a command that works
        // today and is refused after a change is a capability read that disappears without an
        // error.
        for command in fixture["engineOnlyReadCommands"]
            .as_array()
            .expect("engineOnlyReadCommands is a list")
        {
            let command = command.as_str().expect("a command");
            assert_eq!(
                check(ProbeKind::PjlRead, &pjl(command)),
                Ok(()),
                "{command} is a read the engine sends, even though the app never does"
            );
        }
        for command in fixture["pjlPrintCommands"]
            .as_array()
            .expect("pjlPrintCommands is a list")
        {
            let command = command.as_str().expect("a command");
            let refusal = check(ProbeKind::PjlRead, &pjl(command))
                .expect_err("a command in this list must never be sent");
            assert_eq!(refusal.code, "PJL_COMMAND_NOT_READ", "{command}");
        }
    }

    /// The PJL commands `source` passes to `call`, in source order. A line that calls `call` without
    /// a string literal fails rather than being skipped: a command this test cannot read is a
    /// command the guard is never checked against.
    fn pjl_commands_passed_to(source: &str, call: &str) -> Vec<String> {
        let mut commands = Vec::new();
        for line in source.lines() {
            let trimmed = line.trim_start();
            if trimmed.starts_with("fn ") || trimmed.starts_with("pub fn ") {
                continue; // the definition, which has no command to read
            }
            if !line.contains(call) {
                continue;
            }
            let Some(quoted) = line.rsplit('"').nth(1) else {
                panic!("this line passes a PJL command this test cannot read as a literal: {line}");
            };
            commands.push(quoted.to_string());
        }
        commands
    }

    /// Spec 51.4: every PJL command the capability extractor sends is one this guard accepts as a
    /// read, taken from the extractor's own source rather than from a list typed here.
    ///
    /// A hand-typed list is how this went wrong in the first place: the guard accepted six INFO
    /// kinds, `capabilities/pjl_extractor.rs` sent a seventh, and nothing compared the two. Wiring
    /// the extractor through this guard would then have cost the app a capability source with no
    /// error at all - `query_pjl_info` returns `Option` and its caller does `.ok()?`, so a refusal
    /// reads as "the printer did not answer".
    #[test]
    fn every_pjl_command_the_capability_extractor_sends_is_a_read() {
        let source = include_str!("capabilities/pjl_extractor.rs");
        let commands = pjl_commands_passed_to(source, "query_pjl_info(");
        assert!(
            !commands.is_empty(),
            "the extractor sends at least one PJL command; if it stopped, this test checks nothing"
        );
        for command in &commands {
            // The shape the extractor actually writes: the command and a line ending, no wrapper.
            let bare = format!("{command}\r\n");
            assert_eq!(
                check(ProbeKind::PjlRead, bare.as_bytes()),
                Ok(()),
                "{command} is sent by capabilities/pjl_extractor.rs and has to be accepted as a \
                 read: it is a question, and a refusal here would drop a capability source silently"
            );
            // And the wrapped shape, so the two ways this crate writes a PJL line agree.
            assert_eq!(
                check(ProbeKind::PjlRead, &pjl(command)),
                Ok(()),
                "{command} has to be a read in the engine's own wrapper too"
            );
        }
    }

    /// The two discovery questions, spelled here rather than called out of the modules that build
    /// them. This file is compiled into integration-test crates that carry no `discovery` module -
    /// `tests/adaptive_probe_wire.rs` and its siblings include it by path - so a
    /// `crate::discovery::...` call does not compile there. What ties these bytes to the builders is
    /// the source check at the end of the test: the modules' own literals have to still say the same
    /// thing, or it fails here rather than letting the guard and the builder drift apart.
    fn ssdp_search() -> Vec<u8> {
        b"M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n"
            .to_vec()
    }

    fn mdns_query() -> Vec<u8> {
        // One PTR question for `_ipp._tcp.local`, with the header `build_query` writes: no id, no
        // flags, one question, and no answer, authority or additional records.
        let mut query: Vec<u8> = Vec::new();
        for count in [0u16, 0, 1, 0, 0, 0] {
            query.extend_from_slice(&count.to_be_bytes());
        }
        query.push(4);
        query.extend_from_slice(b"_ipp");
        query.push(4);
        query.extend_from_slice(b"_tcp");
        query.push(5);
        query.extend_from_slice(b"local");
        query.push(0);
        query.extend_from_slice(&12u16.to_be_bytes());
        query.extend_from_slice(&1u16.to_be_bytes());
        query
    }

    #[test]
    fn the_two_discovery_searches_the_crate_builds_are_reads() {
        // 51.4: SSDP and mDNS are questions the scan asks. The guard accepts them, and the builders
        // that produce them are held to these bytes by reading their own source below.
        assert_eq!(check(ProbeKind::SsdpSearch, &ssdp_search()), Ok(()));
        assert_eq!(check(ProbeKind::MdnsQuery, &mdns_query()), Ok(()));

        let ssdp = std::fs::read_to_string("src/discovery/ssdp.rs")
            .expect("ssdp.rs is readable from the crate root");
        assert!(
            ssdp.contains(
                r#"M-SEARCH * HTTP/1.1\r\nHOST: {host}:{port}\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n"#
            ),
            "ssdp::search_request no longer builds the request this test checks"
        );
        let mdns = std::fs::read_to_string("src/discovery/mdns_wire.rs")
            .expect("mdns_wire.rs is readable from the crate root");
        for line in [
            "out.extend_from_slice(&0u16.to_be_bytes());",
            "out.extend_from_slice(&(questions.len() as u16).to_be_bytes());",
        ] {
            assert!(
                mdns.contains(line),
                "mdns_wire::build_query no longer writes `{line}`"
            );
        }
    }

    #[test]
    fn a_notify_and_an_mdns_answer_are_refused() {
        // The two packets that look like these reads and are not: a NOTIFY announces this device to
        // the group, and a response answers somebody else's question.
        let notify = b"NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nNT: upnp:rootdevice\r\n\
                       NTS: ssdp:alive\r\n\r\n";
        assert_eq!(
            check(ProbeKind::SsdpSearch, notify).unwrap_err().code,
            "SSDP_REQUEST_NOT_A_SEARCH"
        );

        let mut answer = mdns_query();
        answer[2] = 0x84;
        answer[3] = 0x00;
        assert_eq!(
            check(ProbeKind::MdnsQuery, &answer).unwrap_err().code,
            "MDNS_NOT_A_QUERY"
        );

        let bare = b"M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n\r\n";
        assert_eq!(
            check(ProbeKind::SsdpSearch, bare).unwrap_err().code,
            "SSDP_NOT_A_DISCOVERY_SEARCH"
        );

        let mut with_answer = mdns_query();
        with_answer[7] = 1;
        assert_eq!(
            check(ProbeKind::MdnsQuery, &with_answer).unwrap_err().code,
            "MDNS_NOT_A_QUERY"
        );

        assert_eq!(
            check(ProbeKind::MdnsQuery, b"\x00\x00").unwrap_err().code,
            "MDNS_HEADER_TRUNCATED"
        );
    }

    #[test]
    fn every_read_the_row_names_is_allowed() {
        // Catches a guard that refuses the probes the app really sends, which would blind discovery
        // instead of protecting the device.
        assert_eq!(check(ProbeKind::HttpRead, &http_get()), Ok(()));
        assert_eq!(
            check(ProbeKind::IppGetPrinterAttributes, &ipp_post(0x000B, b"")),
            Ok(())
        );
        assert_eq!(check(ProbeKind::SnmpRead, &snmp(0, 0xA0)), Ok(()));
        assert_eq!(check(ProbeKind::SnmpRead, &snmp(1, 0xA1)), Ok(()));
        assert_eq!(check(ProbeKind::TlsCertRead, b""), Ok(()));
        assert_eq!(check(ProbeKind::PjlRead, &pjl("@PJL INFO ID")), Ok(()));
        assert_eq!(check(ProbeKind::LpdQueueState, b"\x03lp\n"), Ok(()));
    }

    #[test]
    fn an_ipp_print_job_is_refused_and_the_refusal_names_the_probe() {
        // Catches the one that prints: op 0x0002 is Print-Job, and a detector that sent it would
        // make a discovery sweep print whatever the body carried.
        let refusal = check(ProbeKind::IppGetPrinterAttributes, &ipp_post(0x0002, b""))
            .expect_err("Print-Job is not a read");
        assert_eq!(refusal.code, "IPP_OPERATION_NOT_READ");
        assert!(refusal.line().contains("IPP_GET_PRINTER_ATTRIBUTES"), "{}", refusal.line());
    }

    #[test]
    fn an_ipp_document_behind_the_attributes_is_refused() {
        // Catches a payload that answers the question and then sends a document after the
        // end-of-attributes tag.
        let mut with_document = ipp_post(0x000B, b"");
        with_document.extend_from_slice(b"%PDF-1.4\n");
        let refusal = check(ProbeKind::IppGetPrinterAttributes, &with_document)
            .expect_err("a document behind the question is not a read");
        assert_eq!(refusal.code, "IPP_TRAILING_DATA");
    }

    #[test]
    fn an_ipp_content_length_that_hides_a_document_is_refused() {
        // Catches a header that covers only the question while the body carries more, which is how
        // a document rides through a check that only looks at the declared length.
        let body = {
            let mut b = vec![0x01, 0x01, 0x00, 0x0B, 0x00, 0x00, 0x00, 0x01, 0x01];
            b.push(IPP_END_OF_ATTRIBUTES);
            b.extend_from_slice(b"%PDF-1.4\x03");
            b
        };
        let mut out = format!(
            "POST /ipp/print HTTP/1.0\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\n\r\n",
            body.len() - 9
        )
        .into_bytes();
        out.extend_from_slice(&body);
        let refusal = check(ProbeKind::IppGetPrinterAttributes, &out)
            .expect_err("a body longer than its declared length is a document");
        assert_eq!(refusal.code, "IPP_TRAILING_DATA");
    }

    #[test]
    fn a_short_or_bare_ipp_body_is_refused() {
        // Catches a payload too short to carry an operation id, which a length-blind reader would
        // index past the end of.
        assert_eq!(
            check(ProbeKind::IppGetPrinterAttributes, &[0x01, 0x01, 0x00]).unwrap_err().code,
            "IPP_TOO_SHORT"
        );
    }

    #[test]
    fn an_http_write_or_a_body_is_refused() {
        // Catches a POST/PUT/DELETE reaching a device through the read path, and a GET that carries
        // a body - the two ways an HTTP probe stops being a question.
        let post = b"POST /ipp/print HTTP/1.0\r\nHost: 10.0.0.5\r\n\r\n".to_vec();
        assert_eq!(
            check(ProbeKind::HttpRead, &post).unwrap_err().code,
            "HTTP_METHOD_NOT_READ"
        );
        let get_with_body =
            b"GET / HTTP/1.0\r\nHost: 10.0.0.5\r\n\r\n%PDF-1.4\n".to_vec();
        assert_eq!(
            check(ProbeKind::HttpRead, &get_with_body).unwrap_err().code,
            "HTTP_BODY_NOT_ALLOWED"
        );
    }

    #[test]
    fn an_snmp_set_is_refused_and_v3_is_not_guessed_at() {
        // Catches a Set reaching a device (it changes the device's state) and a v3 message being
        // waved through by a guard that cannot see its PDU.
        assert_eq!(
            check(ProbeKind::SnmpRead, &snmp(0, 0xA3)).unwrap_err().code,
            "SNMP_SET_REFUSED"
        );
        assert_eq!(
            check(ProbeKind::SnmpRead, &snmp(3, 0xA0)).unwrap_err().code,
            "SNMP_VERSION_NOT_INSPECTABLE"
        );
    }

    #[test]
    fn the_engines_own_pjl_wrapper_is_a_read() {
        // Catches a guard that reads the trailing UEL of the engine's real request as a command and
        // so refuses the one PJL probe the app actually sends.
        let mut request = UEL.to_vec();
        request.extend_from_slice(b"@PJL INFO ID\r\n");
        request.extend_from_slice(&UEL);
        request.extend_from_slice(b"\r\n");
        assert_eq!(check(ProbeKind::PjlRead, &request), Ok(()));
    }

    #[test]
    fn a_pjl_set_or_a_document_is_refused() {
        // Catches `@PJL SET` (a state change) and a document appended after the trailing UEL, the
        // two ways a PJL read becomes a write.
        assert_eq!(
            check(ProbeKind::PjlRead, &pjl("@PJL SET PAPER=A4")).unwrap_err().code,
            "PJL_COMMAND_NOT_READ"
        );
        let mut with_document = pjl("@PJL INFO ID");
        with_document.extend_from_slice(b"%PDF-1.4\n");
        assert_eq!(
            check(ProbeKind::PjlRead, &with_document).unwrap_err().code,
            "PJL_NON_TEXT_BYTES"
        );
    }

    #[test]
    fn an_lpd_print_operation_is_refused() {
        // Catches op 01, "print any waiting jobs", which starts the printing process on a device
        // that has a queue by that name.
        assert_eq!(
            check(ProbeKind::LpdQueueState, b"\x01lp\n").unwrap_err().code,
            "LPD_OPERATION_NOT_READ"
        );
        assert_eq!(
            check(ProbeKind::LpdQueueState, b"\x02lp\n").unwrap_err().code,
            "LPD_OPERATION_NOT_READ"
        );
    }

    #[test]
    fn a_payload_over_the_cap_is_refused() {
        // Catches a probe that grew into a document upload without anyone changing a kind.
        let big = vec![b'A'; MAX_PAYLOAD_BYTES + 1];
        assert_eq!(
            check(ProbeKind::HttpRead, &big).unwrap_err().code,
            "PAYLOAD_TOO_LARGE"
        );
    }

    #[test]
    fn a_refusal_always_names_its_probe_and_a_code() {
        // Catches a refusal that reads as "probe failed": the record has to say which question was
        // refused, or nobody can tell a blocked document from a closed port.
        for kind in [
            ProbeKind::IppGetPrinterAttributes,
            ProbeKind::SnmpRead,
            ProbeKind::HttpRead,
            ProbeKind::TlsCertRead,
            ProbeKind::PjlRead,
            ProbeKind::LpdQueueState,
            ProbeKind::SsdpSearch,
            ProbeKind::MdnsQuery,
        ] {
            let refusal = check(kind, b"\x01").expect_err("one byte is not any of these reads");
            assert_eq!(refusal.probe, kind.name());
            assert!(!refusal.code.is_empty());
            assert!(refusal.line().starts_with("probe "), "{}", refusal.line());
        }
    }

    /// Every file in the crate that puts bytes on a socket, how many writes it has outside
    /// `#[cfg(test)]`, and why it may write without asking [`check`] first.
    ///
    /// Two lists, because the two answers are different claims. A `GUARDED` file asks this module
    /// before it writes, and that is checkable, so the test checks it. An `OUT_OF_SCOPE` file does
    /// not ask, and the line has to say what it is doing instead.
    ///
    /// The counts are production writes only. A test double that answers a probe is not a socket
    /// writer this guard should ever see, and a ratchet that flags one is a ratchet somebody
    /// silences by widening the list rather than by fixing anything. So `production_lines` skips
    /// every item carrying `#[cfg(test)]`, and the test doubles in this crate - the fake eSCL
    /// servers, the two fake PJL responders, the fake SNMP agent and its v3 twin - are invisible
    /// here by design.
    ///
    /// That skip is where this could become a hole, so it is narrow and it fails rather than
    /// guesses. It recognises only a `#[cfg(test)]` that starts at column 0, and it ends the region
    /// at the next line that is exactly `}` - where rustfmt closes a top-level item. If it reaches
    /// the end of the file without finding one, the test fails and names the file: a `#[cfg(test)]`
    /// region it cannot bound is a region that could swallow production code. And it does not stop
    /// at the first `#[cfg(test)]`: `ipp.rs` opens one at line 649 and writes at 3793, `net.rs`
    /// opens one at 251 and writes at 399, so a walker that truncated there would drop six of this
    /// crate's twenty-seven writes without a word.
    ///
    /// The numbers are not targets. When a file legitimately gains or loses a write, change the
    /// number and say why in the commit.
    const GUARDED: &[(&str, usize, &str)] = &[
        (
            "discovery/adaptive_probe.rs",
            2,
            "two production writes, and both ask the guard: the TCP write in write_all_bounded \
             after probe_guard::check, and the UDP datagram in udp_send_bounded after the same \
             check, which is row 51.75. Before that row the SLP datagram left without asking and \
             this table said so - the count stays 2 so the second write stays visible instead of \
             being implied",
        ),
        (
            "discovery/mdns_wire.rs",
            1,
            "the one write is the query in discover, after probe_guard::check",
        ),
        (
            "discovery/ssdp.rs",
            4,
            "the three M-SEARCH sends and the LOCATION GET, each after probe_guard::check",
        ),
        (
            "discovery/protocol_detector.rs",
            1,
            "the one write is inside write_probe, after probe_guard::check",
        ),
        (
            "snmp.rs",
            1,
            "the guard is called from build_snmp_request on the assembled message, not at the send \
             site: the send loops over resolved addresses, so a per-attempt check would run after a \
             bind with part of the deadline already gone",
        ),
    ];

    /// Files that put bytes on a socket without asking [`check`], and why each one is outside 51.4
    /// rather than a hole in it. Every reason names what the bytes are, so a reader can go and look.
    const OUT_OF_SCOPE: &[(&str, usize, &str)] = &[
        (
            "capabilities/http_extractor.rs",
            1,
            "capability read: one GET built in this file, a read by construction and not a probe kind",
        ),
        (
            "capabilities/pjl_extractor.rs",
            1,
            "capability read: one PJL query, a read by construction and not a probe kind",
        ),
        (
            "escl.rs",
            2,
            "printing: one eSCL request plus its body, in http_request",
        ),
        (
            "ipp.rs",
            4,
            "printing: the print job's HTTP header and body, once plain and once over TLS, in send_http_ipp",
        ),
        (
            "net.rs",
            8,
            "transport: the raw socket framing the print paths are built on",
        ),
        (
            "pjl.rs",
            2,
            "printing: the PJL identity request and the PJL INFO probe query",
        ),
        (
            "snmp_v3.rs",
            1,
            "engine-built read: one send in exchange; probe_guarded in that file guards credential \
             access, not the probe list",
        ),
    ];

    /// Files whose write-shaped calls are queue sends rather than socket writes, and how many of
    /// each file's candidates are the queue.
    ///
    /// This list exists because `send` is one shape with two meanings. `socket.send(&packet)` on a
    /// connected UDP socket and `tx.send(msg)` on a channel are the same text, and a scan that reads
    /// lines cannot see a receiver's type. The scan therefore counts both, and this list says which
    /// matches are the queue so they can be subtracted before the socket count is compared.
    ///
    /// What the test proves, with this list: every `send` in the crate's production source sits in a
    /// list a person put it in, and an unclassified one fails the test. What it does not prove: that
    /// the person was right about which receiver is a socket. That limit is the reason for a list
    /// rather than a wider needle, and the reason a queue send is recorded here instead of being
    /// left out of the count - a scan that silently dropped it would be agreeing with itself.
    const QUEUE_SENDS: &[(&str, usize, &str)] = &[
        (
            "capabilities/mod.rs",
            1,
            "the one send is on an mpsc Sender handing a finished result back to the caller",
        ),
        (
            "lib.rs",
            1,
            "the one send is on an mpsc Sender handing a job to a worker",
        ),
    ];

    /// Every `.rs` file under `dir`, in a stable order. A directory it cannot read fails the walk
    /// instead of being skipped, because a partial walk would under-count the writers silently.
    fn collect_sources(dir: &Path, out: &mut Vec<PathBuf>) -> std::io::Result<()> {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)?
            .map(|entry| entry.map(|entry| entry.path()))
            .collect::<std::io::Result<Vec<_>>>()?;
        entries.sort();
        for path in entries {
            if path.is_dir() {
                collect_sources(&path, out)?;
            } else if path.extension().map_or(false, |extension| extension == "rs") {
                out.push(path);
            }
        }
        Ok(())
    }

    /// The file's lines with every `#[cfg(test)]` item removed, as `(line number, text)`.
    ///
    /// See the comment on `GUARDED` for what this recognises and why it refuses to guess.
    fn production_lines<'a>(name: &str, source: &'a str) -> Vec<(usize, &'a str)> {
        let lines: Vec<&str> = source.lines().collect();
        let mut kept = Vec::new();
        let mut index = 0;
        while index < lines.len() {
            if lines[index] == "#[cfg(test)]" {
                let mut end = index + 1;
                while end < lines.len() && lines[end] != "}" {
                    end += 1;
                }
                assert!(
                    end < lines.len(),
                    "{name}: the #[cfg(test)] at line {} never closes at column 0, so this test \
                     cannot tell test code from production code there. It will not guess, because \
                     guessing is how a production write ends up invisible.",
                    index + 1
                );
                index = end + 1;
                continue;
            }
            kept.push((index + 1, lines[index]));
            index += 1;
        }
        kept
    }

    /// Spec 51.4 (rows 51.18, 51.19): the crate writes to sockets in exactly the files named above,
    /// and each of them is either guarded or says why it is not.
    ///
    /// This fails when a file writes and is in neither list, when a listed file writes a different
    /// number of times than the list says, when a listed file has stopped writing, and when a
    /// `GUARDED` file does not call the guard. All four matter: a stale entry reads as coverage.
    ///
    /// The needles include `.send(`, which is why `QUEUE_SENDS` exists. Before that needle, snmp.rs's
    /// one write - `socket.send(&packet)` on a connected socket, not `send_to` - was invisible to
    /// this test, and the test failed by contradicting its own list: the count said 0 and the list
    /// said 1. The lesson is in the list rather than in a wider regex: a class the scan cannot see
    /// is a class that has to be counted and classified.
    ///
    /// When it cannot read `src` from the test's working directory it fails, with the directory it
    /// was looking in. It must never return early instead: a check that cannot run in the
    /// environment CI uses has to be reported, never left green, and a `return` here would turn
    /// every claim below into one nobody verifies. That is the "fix" this paragraph forbids.
    #[test]
    fn every_socket_write_in_the_crate_is_classified() {
        // Built from pieces so this test's own source is not one of the matches it counts.
        let needles = [
            concat!("write", "_all("),
            concat!(".wr", "ite("),
            concat!("send", "_to("),
            concat!(".se", "nd("),
        ];
        let guard_call = concat!("probe_guard", "::check(");
        let mut sources: Vec<PathBuf> = Vec::new();
        collect_sources(Path::new("src"), &mut sources).unwrap_or_else(|error| {
            panic!(
                "cannot read src from {}: {error}. This test does not skip when it cannot see the \
                 sources, it fails - see the comment on this test.",
                std::env::current_dir()
                    .map(|dir| dir.display().to_string())
                    .unwrap_or_else(|_| "a directory it could not name".to_string())
            )
        });
        assert!(!sources.is_empty(), "src has no Rust files");

        let mut seen: Vec<String> = Vec::new();
        for path in &sources {
            let name = path
                .strip_prefix("src")
                .unwrap_or(path)
                .to_string_lossy()
                .replace('\\', "/");
            let name = name.trim_start_matches('/').to_string();
            let source = std::fs::read_to_string(path)
                .unwrap_or_else(|error| panic!("cannot read {}: {error}", path.display()));
            let writes: Vec<String> = production_lines(&name, &source)
                .into_iter()
                .filter(|(_, line)| !line.trim_start().starts_with("//"))
                .filter(|(_, line)| needles.iter().any(|needle| line.contains(needle)))
                .map(|(line, text)| format!("line {line}: {}", text.trim()))
                .collect();
            if !writes.is_empty() {
                seen.push(name.clone());
            }
            let guarded = GUARDED.iter().find(|(file, _, _)| *file == name);
            let outside = OUT_OF_SCOPE.iter().find(|(file, _, _)| *file == name);
            let queued = QUEUE_SENDS.iter().find(|(file, _, _)| *file == name);
            let queue_sends = queued.map_or(0, |(_, count, _)| *count);
            assert!(
                writes.len() >= queue_sends,
                "{name} has {} write candidates and QUEUE_SENDS says {queue_sends} of them are \
                 queue sends. The queue count cannot be larger than the candidates: a queue send was \
                 removed, or the needles stopped seeing one.",
                writes.len()
            );
            let socket_writes = writes.len() - queue_sends;
            match (guarded, outside) {
                (Some(_), Some(_)) => panic!("{name} is in both lists"),
                (Some((_, expected, reason)), None) => {
                    assert_eq!(
                        socket_writes,
                        *expected,
                        "{name} has {socket_writes} production socket writes ({} candidates, \
                         {queue_sends} of them queue sends), the list says {expected} ({reason}). \
                         Found: {}",
                        writes.len(),
                        writes.join("; ")
                    );
                    assert!(
                        source.contains(guard_call),
                        "{name} is listed as guarded and never calls {guard_call}. Either the call \
                         was removed, or the guard lives somewhere else now - in which case say \
                         where on the list's line rather than dropping the entry."
                    );
                }
                (None, Some((_, expected, reason))) => {
                    assert_eq!(
                        socket_writes,
                        *expected,
                        "{name} has {socket_writes} production socket writes ({} candidates, \
                         {queue_sends} of them queue sends), the list says {expected} ({reason}). \
                         Found: {}",
                        writes.len(),
                        writes.join("; ")
                    );
                    assert!(
                        !source.contains(guard_call),
                        "{name} is listed as out of scope and now calls {guard_call}; move it to \
                         GUARDED, where the count and the call are checked together."
                    );
                }
                (None, None) => {
                    let first = writes.first().map_or_else(String::new, |line| line.clone());
                    if queued.is_some() {
                        assert_eq!(
                            socket_writes, 0,
                            "{name} is on QUEUE_SENDS for {queue_sends} queue sends and has \
                             {socket_writes} further write candidates that no list classifies, the \
                             first at {first}. Add it to GUARDED if it asks the guard first, or to \
                             OUT_OF_SCOPE with the reason it does not."
                        );
                    } else {
                        assert!(
                            socket_writes == 0,
                            "{name} writes to a socket at {first} and is in neither list. Add it \
                             to GUARDED if it asks probe_guard::check first, or to OUT_OF_SCOPE \
                             with the reason it does not."
                        );
                    }
                }
            }
        }

        for (file, _, _) in GUARDED.iter().chain(OUT_OF_SCOPE.iter()) {
            assert!(
                seen.iter().any(|name| name == file),
                "{file} is listed and no longer writes; remove the entry"
            );
        }
        for (file, _, _) in QUEUE_SENDS.iter() {
            assert!(
                seen.iter().any(|name| name == file),
                "{file} is on QUEUE_SENDS and no longer matches a send; remove the entry"
            );
        }
        let mut listed: Vec<&str> = GUARDED
            .iter()
            .chain(OUT_OF_SCOPE.iter())
            .map(|(file, _, _)| *file)
            .collect();
        let count = listed.len();
        listed.sort_unstable();
        listed.dedup();
        assert_eq!(count, listed.len(), "a file is listed twice");
        let mut queued: Vec<&str> = QUEUE_SENDS.iter().map(|(file, _, _)| *file).collect();
        let queued_count = queued.len();
        queued.sort_unstable();
        queued.dedup();
        assert_eq!(queued_count, queued.len(), "a file is on QUEUE_SENDS twice");
    }
}
