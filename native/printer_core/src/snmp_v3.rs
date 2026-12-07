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

#[cfg(test)]
mod tests {
    use super::*;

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
        assert_eq!(hex_of(&oid("2.100.3")), "0603813403");
        assert_eq!(hex_of(&oid("2.48.51")), "0603810033");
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
}
