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
        }
    }
}

/// The most a probe may put on the wire. The Kotlin guard's cap, for the same reason: a probe is a
/// question, and a question that needs more than this is a document.
pub const MAX_PAYLOAD_BYTES: usize = 2048;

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
    const INFO_KINDS: [&str; 6] = ["ID", "STATUS", "CONFIG", "MEMORY", "PAGECOUNT", "FILESYS"];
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
        ] {
            let refusal = check(kind, b"\x01").expect_err("one byte is not any of these reads");
            assert_eq!(refusal.probe, kind.name());
            assert!(!refusal.code.is_empty());
            assert!(refusal.line().starts_with("probe "), "{}", refusal.line());
        }
    }
}
