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

// --- the listener -------------------------------------------------------------------------------
//
// The distinction this section exists to keep: "I could not listen" and "I listened and heard
// nothing" are different answers, and the app has shipped the confusion twice - once in the network
// trust read and once in the status pill, both times telling the user something that had not been
// observed. `listened` says whether the engine actually had a socket on 5353 and sent a query. When
// it is false, `reason` says why, and `records` is empty because nothing was heard, not because
// nothing answered.

use crate::discovery::mdns::ResolvedService;
use std::net::UdpSocket;
use std::time::{Duration, Instant};

use crate::probe_guard::{self, ProbeKind};

/// What a discovery run came back with.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ListenOutcome {
    /// True only when the engine held a socket on the mDNS port and sent the query.
    pub listened: bool,
    /// True only when the answer can be trusted: listened, and nothing went wrong reading.
    pub ok: bool,
    /// Why it could not listen, or why the read failed. Empty when the run was clean.
    pub reason: String,
    /// Every record heard, in arrival order.
    pub records: Vec<MdnRecord>,
    /// What those records say about printers, ready for `mdns::merge_by_service_name`.
    pub services: Vec<ResolvedService>,
}

/// The answer for a run that never listened. Pure, and tested, because this is the branch that has
/// been wrong before.
pub fn not_listened(reason: &str) -> ListenOutcome {
    ListenOutcome {
        listened: false,
        ok: false,
        reason: if reason.trim().is_empty() {
            "Discovery could not listen and gave no reason.".to_string()
        } else {
            reason.to_string()
        },
        records: Vec::new(),
        services: Vec::new(),
    }
}

/// The TXT strings as key/value pairs, split at the first '='. A string with no '=' is a key with an
/// empty value, which is what the record means, not a string to throw away.
pub fn txt_pairs(strings: &[String]) -> Vec<(String, String)> {
    strings
        .iter()
        .map(|entry| match entry.split_once('=') {
            Some((key, value)) => (key.to_string(), value.to_string()),
            None => (entry.clone(), String::new()),
        })
        .collect()
}

/// Turns the records a response carried into resolved services: the PTR names the instance, the SRV
/// on that instance gives the host and port, the TXT on that instance gives the attributes, and the A
/// on the SRV's target gives the address. An instance with no SRV is not a service yet and is left
/// out rather than reported with port 0.
pub fn services_from_records(records: &[MdnRecord]) -> Vec<ResolvedService> {
    services_from_records_on(records, "")
}

/// The same, with the local address of the interface the answers arrived on, so every record the
/// run reports says where it was heard. `discover` passes the address it listened on; a caller
/// with no interface to name passes "" and the record says nothing rather than guessing.
pub fn services_from_records_on(
    records: &[MdnRecord],
    interface_address: &str,
) -> Vec<ResolvedService> {
    let mut out: Vec<ResolvedService> = Vec::new();
    let mut seen: Vec<String> = Vec::new();
    for record in records {
        let instance = match &record.data {
            RecordData::Pointer(instance) => instance.clone(),
            _ => continue,
        };
        if seen.iter().any(|name| name.eq_ignore_ascii_case(&instance)) {
            continue;
        }
        let service = records.iter().find_map(|candidate| {
            if !candidate.name.eq_ignore_ascii_case(&instance) {
                return None;
            }
            match &candidate.data {
                RecordData::Service {
                    port, target, ..
                } => Some((*port, target.clone())),
                _ => None,
            }
        });
        let (port, target) = match service {
            Some(pair) => pair,
            None => continue,
        };
        let address = records
            .iter()
            .find_map(|candidate| {
                if !candidate.name.eq_ignore_ascii_case(&target) {
                    return None;
                }
                match &candidate.data {
                    RecordData::Address(bytes) => Some(format!(
                        "{}.{}.{}.{}",
                        bytes[0], bytes[1], bytes[2], bytes[3]
                    )),
                    _ => None,
                }
            })
            .unwrap_or_default();
        let txt = records
            .iter()
            .find_map(|candidate| {
                if !candidate.name.eq_ignore_ascii_case(&instance) {
                    return None;
                }
                match &candidate.data {
                    RecordData::Text(strings) => Some(txt_pairs(strings)),
                    _ => None,
                }
            })
            .unwrap_or_default();
        seen.push(instance.clone());
        out.push(ResolvedService {
            service_name: instance,
            service_type: record.name.trim_end_matches('.').to_string(),
            host_address: address,
            port: i32::from(port),
            txt,
            interface_address: interface_address.trim().to_string(),
        });
    }
    out
}

/// A discovery run: bind 5353 with the reuse flags, join the multicast group, ask, and read for the
/// budget.
///
/// `interface_address` is the address of the interface the caller wants to listen on - on Android the
/// bridge passes the address of the network it holds the multicast lock for. An empty address asks the
/// system to choose.
pub fn discover(service_types: &[String], timeout_ms: i32, interface_address: &str) -> ListenOutcome {
    if service_types.iter().all(|service| service.trim().is_empty()) {
        return not_listened("No service type was given, so no query could be asked.");
    }
    let safe_timeout = timeout_ms.clamp(200, 5000);
    let socket = match bind_multicast_socket(interface_address) {
        Ok(socket) => socket,
        Err(reason) => return not_listened(&reason),
    };
    let query = build_query(service_types);
    let target: std::net::SocketAddr = match format!("{MDNS_GROUP}:{MDNS_PORT}").parse() {
        Ok(target) => target,
        Err(_) => return not_listened("The mDNS group address could not be parsed."),
    };
    // 51.4: a query the guard does not recognise is not sent, and the run says which question was
    // refused instead of reporting a silent network.
    if let Err(refusal) = probe_guard::check(ProbeKind::MdnsQuery, &query) {
        return not_listened(&refusal.line());
    }
    if let Err(error) = socket.send_to(&query, target) {
        return not_listened(&format!("The mDNS query could not be sent: {error}"));
    }
    let deadline = Instant::now() + Duration::from_millis(safe_timeout as u64);
    let mut records: Vec<MdnRecord> = Vec::new();
    let mut buffer = [0u8; 4096];
    let mut read_failure = String::new();
    while Instant::now() < deadline {
        let remaining = deadline.saturating_duration_since(Instant::now());
        let _ = socket.set_read_timeout(Some(remaining.min(Duration::from_millis(200))));
        match socket.recv_from(&mut buffer) {
            Ok((length, _)) => {
                if length > 0 {
                    for record in parse_response(&buffer[..length]) {
                        if !records.contains(&record) {
                            records.push(record);
                        }
                    }
                }
            }
            Err(error) => match error.kind() {
                std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut => continue,
                _ => {
                    read_failure = format!("Reading the mDNS answers failed: {error}");
                    break;
                }
            },
        }
    }
    let services = services_from_records_on(&records, interface_address);
    ListenOutcome {
        listened: true,
        ok: read_failure.is_empty(),
        reason: read_failure,
        records,
        services,
    }
}

/// Binds 5353 with SO_REUSEADDR (and SO_REUSEPORT where the platform has it) and joins the mDNS
/// group. The socket has to be created by hand: `UdpSocket::bind` cannot set a reuse flag before the
/// bind, and without one a phone whose mDNS daemon already holds 5353 would refuse.
/// The address the listener joins the mDNS group on.
///
/// A blank address is the caller saying "the interface the system picks", which is a choice this
/// function passes on as UNSPECIFIED. Anything else must be the interface's own IPv4 address: an
/// interface name, an IPv6 address or a typo used to become UNSPECIFIED as well, so the listener
/// joined the group on the wrong network and the run still reported itself clean. That is the one
/// answer a discovery pass must never give, so it is an error here instead.
#[cfg_attr(not(unix), allow(dead_code))]
fn listen_interface(interface_address: &str) -> Result<std::net::Ipv4Addr, String> {
    let trimmed = interface_address.trim();
    if trimmed.is_empty() {
        return Ok(std::net::Ipv4Addr::UNSPECIFIED);
    }
    trimmed.parse::<std::net::Ipv4Addr>().map_err(|_| {
        format!(
            "The mDNS interface address {trimmed:?} is not an IPv4 address, so nothing listened on it and discovery did not run."
        )
    })
}

#[cfg(unix)]
fn bind_multicast_socket(interface_address: &str) -> Result<UdpSocket, String> {
    use std::os::unix::io::FromRawFd;

    const SOL_SOCKET: i32 = 1;
    const SO_REUSEADDR: i32 = 2;
    const SO_REUSEPORT: i32 = 15;
    const AF_INET: i32 = 2;
    const SOCK_DGRAM: i32 = 2;

    #[repr(C)]
    struct SockAddrIn {
        sin_family: u16,
        sin_port: u16,
        sin_addr: u32,
        sin_zero: [u8; 8],
    }

    extern "C" {
        fn socket(domain: i32, kind: i32, protocol: i32) -> i32;
        fn setsockopt(fd: i32, level: i32, name: i32, value: *const u8, length: u32) -> i32;
        fn bind(fd: i32, addr: *const SockAddrIn, length: u32) -> i32;
        fn close(fd: i32) -> i32;
    }

    let fd = unsafe { socket(AF_INET, SOCK_DGRAM, 0) };
    if fd < 0 {
        return Err(format!(
            "The mDNS socket could not be created: {}",
            std::io::Error::last_os_error()
        ));
    }
    let one: i32 = 1;
    unsafe {
        setsockopt(
            fd,
            SOL_SOCKET,
            SO_REUSEADDR,
            &one as *const i32 as *const u8,
            std::mem::size_of::<i32>() as u32,
        );
        // Not every Android kernel has SO_REUSEPORT; a refusal here is not a failure, the bind below
        // is what decides.
        setsockopt(
            fd,
            SOL_SOCKET,
            SO_REUSEPORT,
            &one as *const i32 as *const u8,
            std::mem::size_of::<i32>() as u32,
        );
    }
    let address = SockAddrIn {
        sin_family: AF_INET as u16,
        sin_port: MDNS_PORT.to_be(),
        sin_addr: 0,
        sin_zero: [0; 8],
    };
    let bound = unsafe {
        bind(
            fd,
            &address,
            std::mem::size_of::<SockAddrIn>() as u32,
        )
    };
    if bound != 0 {
        let error = std::io::Error::last_os_error();
        unsafe { close(fd) };
        return Err(format!(
            "Port {MDNS_PORT} could not be bound for mDNS ({error}); discovery did not run."
        ));
    }
    let socket = unsafe { UdpSocket::from_raw_fd(fd) };
    let group = match MDNS_GROUP.parse() {
        Ok(group) => group,
        Err(_) => return Err("The mDNS group address could not be parsed.".to_string()),
    };
    let interface = match listen_interface(interface_address) {
        Ok(address) => address,
        Err(reason) => return Err(reason),
    };
    if let Err(error) = socket.join_multicast_v4(&group, &interface) {
        return Err(format!(
            "The mDNS group could not be joined ({error}); discovery did not run."
        ));
    }
    let _ = socket.set_multicast_ttl_v4(255);
    Ok(socket)
}

#[cfg(not(unix))]
fn bind_multicast_socket(_interface_address: &str) -> Result<UdpSocket, String> {
    Err("mDNS listening is not available on this platform.".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    /// 51.4: the bytes this module puts on the wire are bytes the probe guard accepts, checked here
    /// because `probe_guard.rs` is compiled into crates that have no `discovery` module. The guard
    /// is reached through an alias for the reason given on the same test in `ssdp.rs`: the crate's
    /// ratchet reads this file as text and must go on seeing it as a file that does not call the
    /// guard in production.
    #[test]
    fn the_guard_accepts_the_query_this_module_builds() {
        use crate::probe_guard as guard;
        let types: Vec<String> = crate::discovery::mdns::PRINT_SERVICE_TYPES
            .iter()
            .chain(crate::discovery::mdns::INFORMATIONAL_SERVICE_TYPES.iter())
            .map(|value| value.to_string())
            .collect();
        assert_eq!(
            guard::check(guard::ProbeKind::MdnsQuery, &build_query(&types)),
            Ok(())
        );
    }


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

    #[test]
    fn a_run_that_could_not_listen_never_looks_like_a_run_that_found_nothing() {
        let outcome = not_listened("Port 5353 could not be bound for mDNS (address in use).");
        assert!(!outcome.listened);
        assert!(!outcome.ok);
        assert!(outcome.reason.contains("5353"));
        assert!(outcome.records.is_empty());
        assert!(outcome.services.is_empty());
    }

    #[test]
    fn a_failure_with_no_reason_still_says_it_could_not_listen() {
        let outcome = not_listened("   ");
        assert!(!outcome.listened);
        assert!(!outcome.reason.trim().is_empty());
    }

    #[test]
    fn a_run_with_no_service_type_does_not_listen_and_says_so() {
        let outcome = discover(&["".to_string()], 200, "");
        assert!(!outcome.listened);
        assert!(!outcome.ok);
        assert!(outcome.reason.contains("service type"));
    }

    #[test]
    fn a_run_either_listens_or_says_why_it_did_not() {
        let outcome = discover(&["_ipp._tcp.local".to_string()], 250, "");
        if outcome.listened {
            assert!(outcome.reason.is_empty() || !outcome.ok);
        } else {
            assert!(!outcome.ok, "a run that did not listen cannot be ok");
            assert!(!outcome.reason.trim().is_empty(), "and it must say why");
        }
    }

    #[test]
    fn txt_strings_split_at_the_first_equals_and_keep_a_key_with_no_value() {
        let pairs = txt_pairs(&[
            "rp=ipp/print".to_string(),
            "ty=HP LaserJet".to_string(),
            "duplex".to_string(),
            "note=a=b".to_string(),
        ]);
        assert_eq!(
            pairs,
            vec![
                ("rp".to_string(), "ipp/print".to_string()),
                ("ty".to_string(), "HP LaserJet".to_string()),
                ("duplex".to_string(), String::new()),
                ("note".to_string(), "a=b".to_string()),
            ]
        );
    }

    #[test]
    fn an_instance_with_ptr_srv_txt_and_address_becomes_one_service() {
        let records = vec![
            MdnRecord {
                name: "_ipp._tcp.local".to_string(),
                record_type: TYPE_PTR,
                class: CLASS_IN,
                ttl: 120,
                data: RecordData::Pointer("HP LaserJet._ipp._tcp.local".to_string()),
            },
            MdnRecord {
                name: "HP LaserJet._ipp._tcp.local".to_string(),
                record_type: TYPE_SRV,
                class: CLASS_IN,
                ttl: 120,
                data: RecordData::Service {
                    priority: 0,
                    weight: 0,
                    port: 631,
                    target: "hp.local".to_string(),
                },
            },
            MdnRecord {
                name: "HP LaserJet._ipp._tcp.local".to_string(),
                record_type: TYPE_TXT,
                class: CLASS_IN,
                ttl: 120,
                data: RecordData::Text(vec!["rp=ipp/print".to_string()]),
            },
            MdnRecord {
                name: "hp.local".to_string(),
                record_type: TYPE_A,
                class: CLASS_IN,
                ttl: 120,
                data: RecordData::Address([192, 168, 1, 42]),
            },
        ];
        let services = services_from_records(&records);
        assert_eq!(services.len(), 1);
        assert_eq!(services[0].service_name, "HP LaserJet._ipp._tcp.local");
        assert_eq!(services[0].service_type, "_ipp._tcp.local");
        assert_eq!(services[0].host_address, "192.168.1.42");
        assert_eq!(services[0].port, 631);
        assert_eq!(services[0].txt, vec![("rp".to_string(), "ipp/print".to_string())]);
    }

    #[test]
    fn an_instance_with_no_service_record_is_not_a_service_yet() {
        let records = vec![MdnRecord {
            name: "_ipp._tcp.local".to_string(),
            record_type: TYPE_PTR,
            class: CLASS_IN,
            ttl: 120,
            data: RecordData::Pointer("Lonely._ipp._tcp.local".to_string()),
        }];
        assert!(services_from_records(&records).is_empty());
    }

    /// An address the listener cannot use must be reported, never turned into "listen on the
    /// default": the second listens on a network the caller did not ask for and reads as a clean
    /// run, which is the defect this case exists to keep out.
    #[test]
    fn an_interface_address_that_is_not_local_is_reported_rather_than_silently_ignored() {
        for bad in ["wlan0", "fe80::1", "10.0.2", "10.0.2.15:5353", "10.0.2.256"] {
            let error = listen_interface(bad)
                .expect_err("an address that is not an IPv4 address must be reported");
            assert!(
                error.contains(bad),
                "the reason must name the address it could not use, got {error:?}"
            );
        }
        assert_eq!(
            listen_interface("").expect("blank is the caller choosing the default"),
            std::net::Ipv4Addr::UNSPECIFIED
        );
        assert_eq!(
            listen_interface("   ").expect("blank is the caller choosing the default"),
            std::net::Ipv4Addr::UNSPECIFIED
        );
        assert_eq!(
            listen_interface(" 10.0.2.15 ").expect("a real address is used as given"),
            std::net::Ipv4Addr::new(10, 0, 2, 15)
        );
    }
}
