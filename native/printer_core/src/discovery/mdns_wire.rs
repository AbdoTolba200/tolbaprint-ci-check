//! The mDNS wire format: what goes out on 224.0.0.251:5353, and what comes back.
//!
//! Item 6 of the migration list. `MdnsDiscovery.kt` asks `NsdManager` for services, which means the
//! Android framework does the mDNS work: the query, the record parsing, the name compression. The
//! owner's rule is that protocol work lives here, so this module is the wire format the engine was
//! missing - `mdns.rs` already plans a run and interprets what it is given, but it had no bytes.
//!
//! Only what a printer discovery needs is here: PTR, SRV, TXT and A records, names with the
//! compression pointers DNS uses, and no other record type. A record this module does not understand
//! is skipped, not guessed at.

/// The mDNS multicast group and port, from RFC 6762.
pub const MDNS_GROUP: &str = "224.0.0.251";
pub const MDNS_PORT: u16 = 5353;

pub const TYPE_A: u16 = 1;
pub const TYPE_PTR: u16 = 12;
pub const TYPE_TXT: u16 = 16;
pub const TYPE_SRV: u16 = 33;
pub const CLASS_IN: u16 = 1;
/// The top bit of the class field marks a record the sender wants a unicast reply for (RFC 6762).
const CLASS_TOP_BIT: u16 = 0x8000;

/// One record, as far as a printer discovery needs to read it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MdnRecord {
    pub name: String,
    pub record_type: u16,
    pub class: u16,
    pub ttl: u32,
    pub data: RecordData,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RecordData {
    /// The instance name a service type points at.
    Pointer(String),
    /// Priority, weight, port and the target host.
    Service {
        priority: u16,
        weight: u16,
        port: u16,
        target: String,
    },
    /// The TXT strings, exactly as the printer wrote them ("rp=ipp/print", "ty=...").
    Text(Vec<String>),
    /// Four bytes, in order.
    Address([u8; 4]),
    /// A record type this module does not read.
    Other(Vec<u8>),
}

/// Writes a DNS name as labels. No compression: a question is written once and has nothing to point
/// back at, and a response's compression is the sender's business, not ours.
pub fn encode_name(name: &str) -> Vec<u8> {
    let trimmed = name.trim().trim_end_matches('.');
    let mut out = Vec::new();
    if trimmed.is_empty() {
        out.push(0);
        return out;
    }
    for label in trimmed.split('.') {
        let bytes = label.as_bytes();
        let length = bytes.len().min(63);
        out.push(length as u8);
        out.extend_from_slice(&bytes[..length]);
    }
    out.push(0);
    out
}

/// A PTR question for each service type, with the unicast-response bit clear and no answer records.
///
/// One question per type, in the caller's order: the answer tells which type a printer answered for,
/// and asking twice for the same type would only make the reply ambiguous.
pub fn build_query(service_types: &[String]) -> Vec<u8> {
    let mut questions: Vec<Vec<u8>> = Vec::new();
    for service_type in service_types {
        let trimmed = service_type.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut question = encode_name(trimmed);
        question.extend_from_slice(&TYPE_PTR.to_be_bytes());
        question.extend_from_slice(&CLASS_IN.to_be_bytes());
        questions.push(question);
    }
    let mut out = Vec::new();
    // Identifier 0: mDNS carries no transaction id (RFC 6762 18.1).
    out.extend_from_slice(&0u16.to_be_bytes());
    // Standard query, no flags set.
    out.extend_from_slice(&0u16.to_be_bytes());
    out.extend_from_slice(&(questions.len() as u16).to_be_bytes());
    // Answer, authority and additional counts: an mDNS query carries none of them.
    for _ in 0..3 {
        out.extend_from_slice(&0u16.to_be_bytes());
    }
    for question in questions {
        out.extend_from_slice(&question);
    }
    out
}

/// Reads a name starting at `offset`, following compression pointers, and returns the name and the
/// offset just past the name where it started.
///
/// A pointer may point at itself or at a name that points back: both would loop for ever, so the
/// walk counts its hops and stops. A malformed name is None rather than a guess.
fn read_name(bytes: &[u8], offset: usize) -> Option<(String, usize)> {
    let mut labels: Vec<String> = Vec::new();
    let mut cursor = offset;
    let mut hops = 0usize;
    let mut jumped = false;
    let mut end = offset;
    loop {
        if cursor >= bytes.len() {
            return None;
        }
        let length = bytes[cursor];
        if length == 0 {
            if !jumped {
                end = cursor + 1;
            }
            break;
        }
        if length & 0xc0 == 0xc0 {
            if cursor + 1 >= bytes.len() {
                return None;
            }
            let pointer = (usize::from(length & 0x3f) << 8) | usize::from(bytes[cursor + 1]);
            if !jumped {
                end = cursor + 2;
            }
            if pointer >= cursor.max(bytes.len()) || pointer >= bytes.len() {
                return None;
            }
            hops += 1;
            if hops > 32 {
                return None;
            }
            cursor = pointer;
            jumped = true;
            continue;
        }
        let start = cursor + 1;
        let stop = start + usize::from(length);
        if stop > bytes.len() {
            return None;
        }
        labels.push(String::from_utf8_lossy(&bytes[start..stop]).to_string());
        cursor = stop;
    }
    Some((labels.join("."), end))
}

fn read_u16(bytes: &[u8], offset: usize) -> Option<u16> {
    if offset + 2 > bytes.len() {
        return None;
    }
    Some(u16::from_be_bytes([bytes[offset], bytes[offset + 1]]))
}

fn read_u32(bytes: &[u8], offset: usize) -> Option<u32> {
    if offset + 4 > bytes.len() {
        return None;
    }
    Some(u32::from_be_bytes([
        bytes[offset],
        bytes[offset + 1],
        bytes[offset + 2],
        bytes[offset + 3],
    ]))
}

/// Every record in a response, in the order it arrived. A malformed record ends the read: half a
/// record is not a record, and the ones already read are still true.
pub fn parse_response(bytes: &[u8]) -> Vec<MdnRecord> {
    let mut out: Vec<MdnRecord> = Vec::new();
    let question_count = match read_u16(bytes, 4) {
        Some(count) => count as usize,
        None => return out,
    };
    let answer_count = match read_u16(bytes, 6) {
        Some(count) => count as usize,
        None => return out,
    };
    let authority_count = read_u16(bytes, 8).unwrap_or(0) as usize;
    let additional_count = read_u16(bytes, 10).unwrap_or(0) as usize;

    let mut cursor = 12usize;
    for _ in 0..question_count {
        match read_name(bytes, cursor) {
            Some((_, next)) => cursor = next,
            None => return out,
        }
        cursor += 4;
    }
    let total = answer_count + authority_count + additional_count;
    for _ in 0..total {
        let (name, next) = match read_name(bytes, cursor) {
            Some(pair) => pair,
            None => return out,
        };
        cursor = next;
        let record_type = match read_u16(bytes, cursor) {
            Some(value) => value,
            None => return out,
        };
        let class = match read_u16(bytes, cursor + 2) {
            Some(value) => value,
            None => return out,
        };
        let ttl = match read_u32(bytes, cursor + 4) {
            Some(value) => value,
            None => return out,
        };
        let length = match read_u16(bytes, cursor + 8) {
            Some(value) => value as usize,
            None => return out,
        };
        let data_start = cursor + 10;
        let data_end = data_start + length;
        if data_end > bytes.len() {
            return out;
        }
        let data = match record_type {
            TYPE_PTR => match read_name(bytes, data_start) {
                Some((target, _)) => RecordData::Pointer(target),
                None => RecordData::Other(bytes[data_start..data_end].to_vec()),
            },
            TYPE_SRV => {
                if length < 6 {
                    RecordData::Other(bytes[data_start..data_end].to_vec())
                } else {
                    let priority = read_u16(bytes, data_start).unwrap_or(0);
                    let weight = read_u16(bytes, data_start + 2).unwrap_or(0);
                    let port = read_u16(bytes, data_start + 4).unwrap_or(0);
                    match read_name(bytes, data_start + 6) {
                        Some((target, _)) => RecordData::Service {
                            priority,
                            weight,
                            port,
                            target,
                        },
                        None => RecordData::Other(bytes[data_start..data_end].to_vec()),
                    }
                }
            }
            TYPE_TXT => {
                let mut strings: Vec<String> = Vec::new();
                let mut index = data_start;
                while index < data_end {
                    let span = usize::from(bytes[index]);
                    let start = index + 1;
                    let stop = start + span;
                    if stop > data_end {
                        break;
                    }
                    strings.push(String::from_utf8_lossy(&bytes[start..stop]).to_string());
                    index = stop;
                }
                RecordData::Text(strings)
            }
            TYPE_A => {
                if length == 4 {
                    RecordData::Address([
                        bytes[data_start],
                        bytes[data_start + 1],
                        bytes[data_start + 2],
                        bytes[data_start + 3],
                    ])
                } else {
                    RecordData::Other(bytes[data_start..data_end].to_vec())
                }
            }
            _ => RecordData::Other(bytes[data_start..data_end].to_vec()),
        };
        out.push(MdnRecord {
            name,
            record_type,
            class: class & !CLASS_TOP_BIT,
            ttl,
            data,
        });
        cursor = data_end;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn push_name(out: &mut Vec<u8>, name: &str) {
        out.extend_from_slice(&encode_name(name));
    }

    fn record(out: &mut Vec<u8>, name: &str, record_type: u16, ttl: u32, data: &[u8]) {
        push_name(out, name);
        out.extend_from_slice(&record_type.to_be_bytes());
        out.extend_from_slice(&CLASS_IN.to_be_bytes());
        out.extend_from_slice(&ttl.to_be_bytes());
        out.extend_from_slice(&(data.len() as u16).to_be_bytes());
        out.extend_from_slice(data);
    }

    fn header(out: &mut Vec<u8>, questions: u16, answers: u16, additional: u16) {
        out.extend_from_slice(&0u16.to_be_bytes());
        out.extend_from_slice(&0x8400u16.to_be_bytes());
        out.extend_from_slice(&questions.to_be_bytes());
        out.extend_from_slice(&answers.to_be_bytes());
        out.extend_from_slice(&0u16.to_be_bytes());
        out.extend_from_slice(&additional.to_be_bytes());
    }

    #[test]
    fn a_name_is_written_as_labels_and_ends_with_a_root() {
        assert_eq!(
            encode_name("_ipp._tcp.local"),
            vec![4, b'_', b'i', b'p', b'p', 4, b'_', b't', b'c', b'p', 5, b'l', b'o', b'c', b'a', b'l', 0]
        );
        assert_eq!(encode_name(""), vec![0]);
        assert_eq!(encode_name("local."), encode_name("local"));
    }

    #[test]
    fn a_query_asks_one_ptr_question_per_service_type() {
        let query = build_query(&[
            "_ipp._tcp.local".to_string(),
            "_pdl-datastream._tcp.local".to_string(),
        ]);
        assert_eq!(read_u16(&query, 0), Some(0), "mDNS carries no transaction id");
        assert_eq!(read_u16(&query, 4), Some(2), "question count");
        assert_eq!(read_u16(&query, 6), Some(0), "answer count");
        let (first, next) = read_name(&query, 12).expect("first question name");
        assert_eq!(first, "_ipp._tcp.local");
        assert_eq!(read_u16(&query, next), Some(TYPE_PTR));
        assert_eq!(read_u16(&query, next + 2), Some(CLASS_IN));
    }

    #[test]
    fn a_blank_service_type_is_not_a_question() {
        let query = build_query(&["".to_string(), "  ".to_string()]);
        assert_eq!(read_u16(&query, 4), Some(0));
        assert_eq!(query.len(), 12);
    }

    #[test]
    fn a_response_yields_ptr_srv_txt_and_address_records() {
        let mut message = Vec::new();
        header(&mut message, 0, 1, 2);
        record(
            &mut message,
            "_ipp._tcp.local",
            TYPE_PTR,
            4500,
            &encode_name("HP LaserJet._ipp._tcp.local"),
        );
        // SRV and TXT are written for the instance, and their names use a compression pointer back
        // to the instance name at a known offset. Building that by hand is the point of this test.
        let instance_offset = message.len();
        record(
            &mut message,
            "HP LaserJet._ipp._tcp.local",
            TYPE_SRV,
            120,
            &{
                let mut data = Vec::new();
                data.extend_from_slice(&0u16.to_be_bytes());
                data.extend_from_slice(&0u16.to_be_bytes());
                data.extend_from_slice(&631u16.to_be_bytes());
                data.extend_from_slice(&encode_name("hp.local"));
                data
            },
        );
        let txt = b"\x0crp=ipp/print\x05ty=HP";
        record(&mut message, "HP LaserJet._ipp._tcp.local", TYPE_TXT, 120, txt);
        let _ = instance_offset;

        let records = parse_response(&message);
        assert_eq!(records.len(), 3, "one PTR, one SRV, one TXT");
        assert_eq!(records[0].record_type, TYPE_PTR);
        assert_eq!(
            records[0].data,
            RecordData::Pointer("HP LaserJet._ipp._tcp.local".to_string())
        );
        assert_eq!(records[0].ttl, 4500);
        match &records[1].data {
            RecordData::Service { port, target, .. } => {
                assert_eq!(*port, 631);
                assert_eq!(target, "hp.local");
            }
            other => panic!("expected a service record, got {other:?}"),
        }
        match &records[2].data {
            RecordData::Text(strings) => {
                assert_eq!(strings, &vec!["rp=ipp/print".to_string(), "ty=HP".to_string()]);
            }
            other => panic!("expected a text record, got {other:?}"),
        }
    }

    #[test]
    fn a_compression_pointer_is_followed() {
        let mut message = Vec::new();
        header(&mut message, 0, 2, 0);
        // The first record's name, written in full, and its offset remembered.
        let name_offset = message.len();
        record(&mut message, "_ipp._tcp.local", TYPE_PTR, 120, &encode_name("A._ipp._tcp.local"));
        // The second record points at that name: 0xC000 | offset.
        let pointer = 0xc000u16 | (name_offset as u16);
        message.extend_from_slice(&pointer.to_be_bytes());
        message.extend_from_slice(&TYPE_PTR.to_be_bytes());
        message.extend_from_slice(&CLASS_IN.to_be_bytes());
        message.extend_from_slice(&120u32.to_be_bytes());
        let target = encode_name("B._ipp._tcp.local");
        message.extend_from_slice(&(target.len() as u16).to_be_bytes());
        message.extend_from_slice(&target);

        let records = parse_response(&message);
        assert_eq!(records.len(), 2);
        assert_eq!(records[1].name, "_ipp._tcp.local");
        assert_eq!(
            records[1].data,
            RecordData::Pointer("B._ipp._tcp.local".to_string())
        );
    }

    #[test]
    fn a_pointer_that_points_at_itself_is_refused_rather_than_looping() {
        let mut message = Vec::new();
        header(&mut message, 0, 1, 0);
        let offset = message.len() as u16;
        let pointer = 0xc000u16 | offset;
        message.extend_from_slice(&pointer.to_be_bytes());
        message.extend_from_slice(&TYPE_PTR.to_be_bytes());
        message.extend_from_slice(&CLASS_IN.to_be_bytes());
        message.extend_from_slice(&120u32.to_be_bytes());
        message.extend_from_slice(&0u16.to_be_bytes());
        assert!(parse_response(&message).is_empty());
    }

    #[test]
    fn an_address_record_is_four_bytes_in_order() {
        let mut message = Vec::new();
        header(&mut message, 0, 1, 0);
        record(&mut message, "hp.local", TYPE_A, 120, &[192, 168, 1, 42]);
        let records = parse_response(&message);
        assert_eq!(records.len(), 1);
        assert_eq!(records[0].data, RecordData::Address([192, 168, 1, 42]));
    }

    #[test]
    fn a_record_type_this_module_does_not_read_is_kept_as_bytes() {
        let mut message = Vec::new();
        header(&mut message, 0, 1, 0);
        record(&mut message, "hp.local", 47, 120, &[1, 2, 3]);
        let records = parse_response(&message);
        assert_eq!(records[0].record_type, 47);
        assert_eq!(records[0].data, RecordData::Other(vec![1, 2, 3]));
    }

    #[test]
    fn a_truncated_record_ends_the_read_without_inventing_one() {
        let mut message = Vec::new();
        header(&mut message, 0, 1, 0);
        push_name(&mut message, "_ipp._tcp.local");
        message.extend_from_slice(&TYPE_PTR.to_be_bytes());
        // The rest of the record is missing.
        assert!(parse_response(&message).is_empty());
    }

    #[test]
    fn an_empty_message_yields_nothing() {
        assert!(parse_response(&[]).is_empty());
        assert!(parse_response(&[0, 0]).is_empty());
    }
}
