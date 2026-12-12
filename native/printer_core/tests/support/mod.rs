//! Shared wire-level test support for the printer_core integration tests.
//!
//! Strategy: the engine modules are declared private in `src/lib.rs`
//! (`mod ipp;` / `mod net;`), so the rlib alone does not expose them to
//! integration tests. To keep `src/**` untouched, the real engine source
//! files are compiled into each test binary verbatim via `#[path]` — every
//! assertion runs the exact engine code that ships in the cdylib, over real
//! local TCP sockets on 127.0.0.1. There are no mocks of engine code here;
//! the only fakes are the *servers on the far end of the socket*.

#![allow(dead_code)]

// ipp.rs is declared once at each test binary root (it imports crate::capabilities), so the
// support module reuses that copy instead of compiling a second, type-incompatible one.
pub use crate::ipp as engine_ipp;

#[path = "../../src/net.rs"]
pub mod engine_net;

#[allow(unused_imports)] // each test binary uses a different subset
pub use engine_ipp::{get_job_attributes, get_printer_attributes, print_job, IppEndpointInput, IppJobOptions};
#[allow(unused_imports)]
pub use engine_net::{lpd_send, set_test_lpd_port, tcp_probe, tcp_send, tcp_send_with_cancel};

use socket2::{Domain, Protocol, Socket, Type};
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

// ---------------------------------------------------------------------------
// IPP wire format constants (RFC 8011 / RFC 2910 encodings)
// ---------------------------------------------------------------------------

pub const GROUP_OPERATION_ATTRIBUTES: u8 = 0x01;
pub const GROUP_JOB_ATTRIBUTES: u8 = 0x02;
pub const GROUP_PRINTER_ATTRIBUTES: u8 = 0x04;
pub const TAG_END_OF_ATTRIBUTES: u8 = 0x03;

pub const TAG_INTEGER: u8 = 0x21;
pub const TAG_ENUM: u8 = 0x23;
pub const TAG_RANGE_OF_INTEGER: u8 = 0x33;
pub const TAG_NAME_WITHOUT_LANGUAGE: u8 = 0x42;
pub const TAG_KEYWORD: u8 = 0x44;
pub const TAG_CHARSET: u8 = 0x47;
pub const TAG_NATURAL_LANGUAGE: u8 = 0x48;

pub const IPP_SUCCESSFUL_OK: u16 = 0x0000;
pub const IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED: u16 = 0x040B;
pub const IPP_SERVER_ERROR_INTERNAL: u16 = 0x0500;
pub const IPP_SERVER_ERROR_BUSY: u16 = 0x0507;

/// A named IPP attribute with a typed value, used by `build_ipp_body`.
pub struct IppAttrSpec {
    pub group: u8,
    pub tag: u8,
    pub name: &'static str,
    pub value: IppVal,
}

pub enum IppVal {
    Int(i32),
    Enum(i32),
    Range(i32, i32),
    Str(&'static str),
}

pub fn attr(group: u8, tag: u8, name: &'static str, value: IppVal) -> IppAttrSpec {
    IppAttrSpec { group, tag, name, value }
}

/// Builds an IPP response body: version 1.1 (0x01 0x01), status u16 BE,
/// request-id u32 BE, then attribute groups (group tag emitted when the group
/// changes), terminated by the end-of-attributes tag.
pub fn build_ipp_body(status: u16, request_id: u32, attrs: &[IppAttrSpec]) -> Vec<u8> {
    let mut out = Vec::new();
    out.extend_from_slice(&[0x01, 0x01]);
    out.extend_from_slice(&status.to_be_bytes());
    out.extend_from_slice(&request_id.to_be_bytes());
    let mut current_group = 0u8;
    for spec in attrs {
        if spec.group != current_group {
            out.push(spec.group);
            current_group = spec.group;
        }
        out.push(spec.tag);
        out.extend_from_slice(&(spec.name.len() as u16).to_be_bytes());
        out.extend_from_slice(spec.name.as_bytes());
        let value: Vec<u8> = match &spec.value {
            IppVal::Int(v) | IppVal::Enum(v) => v.to_be_bytes().to_vec(),
            IppVal::Range(start, end) => {
                let mut v = start.to_be_bytes().to_vec();
                v.extend_from_slice(&end.to_be_bytes());
                v
            }
            IppVal::Str(s) => s.as_bytes().to_vec(),
        };
        out.extend_from_slice(&(value.len() as u16).to_be_bytes());
        out.extend_from_slice(&value);
    }
    out.push(TAG_END_OF_ATTRIBUTES);
    out
}

pub fn standard_operation_attrs() -> Vec<IppAttrSpec> {
    vec![
        attr(
            GROUP_OPERATION_ATTRIBUTES,
            TAG_CHARSET,
            "attributes-charset",
            IppVal::Str("utf-8"),
        ),
        attr(
            GROUP_OPERATION_ATTRIBUTES,
            TAG_NATURAL_LANGUAGE,
            "attributes-natural-language",
            IppVal::Str("en"),
        ),
    ]
}

/// successful-ok Print-Job response carrying job-id (integer) and job-state
/// (enum) in a job-attributes group.
pub fn print_job_success_body(request_id: u32, job_id: i32, job_state: i32) -> Vec<u8> {
    let mut attrs = standard_operation_attrs();
    attrs.push(attr(GROUP_JOB_ATTRIBUTES, TAG_INTEGER, "job-id", IppVal::Int(job_id)));
    attrs.push(attr(GROUP_JOB_ATTRIBUTES, TAG_ENUM, "job-state", IppVal::Enum(job_state)));
    attrs.push(attr(
        GROUP_JOB_ATTRIBUTES,
        TAG_KEYWORD,
        "job-state-reasons",
        IppVal::Str("job-completed-successfully"),
    ));
    build_ipp_body(IPP_SUCCESSFUL_OK, request_id, &attrs)
}

/// IPP error response (status code + minimal operation-attributes group).
pub fn ipp_error_body(status: u16, request_id: u32) -> Vec<u8> {
    build_ipp_body(status, request_id, &standard_operation_attrs())
}

/// successful-ok Get-Printer-Attributes response with copies-supported encoded
/// as a range-of-integer 1-99 plus a printer-name text attribute.
pub fn printer_attributes_body(request_id: u32) -> Vec<u8> {
    let mut attrs = standard_operation_attrs();
    attrs.push(attr(
        GROUP_PRINTER_ATTRIBUTES,
        TAG_RANGE_OF_INTEGER,
        "copies-supported",
        IppVal::Range(1, 99),
    ));
    attrs.push(attr(
        GROUP_PRINTER_ATTRIBUTES,
        TAG_NAME_WITHOUT_LANGUAGE,
        "printer-name",
        IppVal::Str("FakeLaser 9000"),
    ));
    build_ipp_body(IPP_SUCCESSFUL_OK, request_id, &attrs)
}

// ---------------------------------------------------------------------------
// HTTP response builders
// ---------------------------------------------------------------------------

/// 200 OK with Content-Length framing.
pub fn http_ipp_ok(body: &[u8]) -> Vec<u8> {
    let mut out = format!(
        "HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    )
    .into_bytes();
    out.extend_from_slice(body);
    out
}

/// Non-200 response (e.g. 500) that still carries an IPP body.
pub fn http_ipp_error(http_status: u16, reason: &str, body: &[u8]) -> Vec<u8> {
    let mut out = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        http_status,
        reason,
        body.len()
    )
    .into_bytes();
    out.extend_from_slice(body);
    out
}

/// 200 OK with Transfer-Encoding: chunked (two data chunks + terminating 0 chunk).
pub fn http_ipp_ok_chunked(body: &[u8]) -> Vec<u8> {
    let split = body.len() / 2;
    let chunks: [&[u8]; 2] = [&body[..split], &body[split..]];
    let mut out =
        String::from("HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n")
            .into_bytes();
    for chunk in chunks {
        out.extend_from_slice(format!("{:x}\r\n", chunk.len()).as_bytes());
        out.extend_from_slice(chunk);
        out.extend_from_slice(b"\r\n");
    }
    out.extend_from_slice(b"0\r\n\r\n");
    out
}

/// 200 OK that DECLARES `body.len()` bytes via Content-Length but only sends
/// the first half before closing — a truncated response.
pub fn http_ipp_ok_truncated(body: &[u8]) -> Vec<u8> {
    let sent = &body[..body.len() / 2];
    let mut out = format!(
        "HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len() // declares MORE than will actually be sent
    )
    .into_bytes();
    out.extend_from_slice(sent);
    out
}

// ---------------------------------------------------------------------------
// Fake HTTP/IPP server (engine speaks HTTP/1.1 POST + IPP body)
// ---------------------------------------------------------------------------

#[derive(Clone)]
pub enum HttpBehavior {
    /// Write these bytes then close the connection.
    Respond(Vec<u8>),
    /// Sleep `delay_ms`, then write bytes, then close.
    RespondAfterDelay { delay_ms: u64, response: Vec<u8> },
    /// Read the full request, then close without sending any response bytes.
    CloseWithoutResponse,
}

#[derive(Clone)]
pub struct RequestRecord {
    pub header: Vec<u8>,
    pub body: Vec<u8>,
}

pub struct FakeServer {
    pub port: u16,
    log: Arc<Mutex<Vec<RequestRecord>>>,
    handle: Option<JoinHandle<()>>,
}

impl FakeServer {
    pub fn connections(&self) -> usize {
        self.log.lock().unwrap().len()
    }
    pub fn request(&self, index: usize) -> Option<RequestRecord> {
        self.log.lock().unwrap().get(index).cloned()
    }
    pub fn join(&mut self) {
        if let Some(handle) = self.handle.take() {
            let _ = handle.join();
        }
    }
}

/// Binds a listener on 127.0.0.1 with SO_REUSEADDR (needed for repeated binds
/// of the fixed LPD port 515 across tests/runs on Windows).
fn bind_reusable_listener(addr: SocketAddr) -> TcpListener {
    let socket = Socket::new(Domain::IPV4, Type::STREAM, Some(Protocol::TCP))
        .expect("create TCP socket");
    socket
        .set_reuse_address(true)
        .expect("set SO_REUSEADDR");
    socket.bind(&addr.into()).expect("bind");
    socket.listen(64).expect("listen");
    socket.into()
}

/// Spawns a fake HTTP server on 127.0.0.1:<ephemeral>. Accepts exactly
/// `capacity` connections; per connection it reads the full HTTP request
/// (headers + Content-Length body), records it, then applies `behavior`.
/// Closing the socket after a full read is a clean FIN, which the engine's
/// `read_to_end` sees as EOF.
pub fn spawn_fake_http_server(capacity: usize, behavior: HttpBehavior) -> FakeServer {
    let listener = bind_reusable_listener("127.0.0.1:0".parse().expect("addr"));
    let port = listener.local_addr().expect("local_addr").port();
    let log = Arc::new(Mutex::new(Vec::new()));
    let log_for_thread = Arc::clone(&log);
    let handle = std::thread::spawn(move || {
        for _ in 0..capacity {
            let (mut stream, _peer) = match listener.accept() {
                Ok(accepted) => accepted,
                Err(_) => break,
            };
            let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
            let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
            let record = read_http_request(&mut stream);
            log_for_thread.lock().unwrap().push(record);
            match &behavior {
                HttpBehavior::Respond(response) => {
                    let _ = stream.write_all(response);
                    let _ = stream.flush();
                }
                HttpBehavior::RespondAfterDelay { delay_ms, response } => {
                    std::thread::sleep(Duration::from_millis(*delay_ms));
                    let _ = stream.write_all(response);
                    let _ = stream.flush();
                }
                HttpBehavior::CloseWithoutResponse => {}
            }
            // Dropping `stream` closes the socket.
        }
        // listener dropped -> done
    });
    FakeServer { port, log, handle: Some(handle) }
}

/// Like `spawn_fake_http_server`, but connection N gets `responses[N]` (each a full HTTP
/// response). Accepts exactly `responses.len()` connections.
pub fn spawn_fake_http_server_sequence(responses: Vec<Vec<u8>>) -> FakeServer {
    let listener = bind_reusable_listener("127.0.0.1:0".parse().expect("addr"));
    let port = listener.local_addr().expect("local_addr").port();
    let log = Arc::new(Mutex::new(Vec::new()));
    let log_for_thread = Arc::clone(&log);
    let handle = std::thread::spawn(move || {
        for response in responses {
            let (mut stream, _peer) = match listener.accept() {
                Ok(accepted) => accepted,
                Err(_) => break,
            };
            let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
            let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
            let record = read_http_request(&mut stream);
            log_for_thread.lock().unwrap().push(record);
            let _ = stream.write_all(&response);
            let _ = stream.flush();
        }
    });
    FakeServer { port, log, handle: Some(handle) }
}

fn read_http_request(stream: &mut TcpStream) -> RequestRecord {
    let mut buf = Vec::new();
    let mut chunk = [0u8; 4096];
    let header_end = loop {
        if let Some(pos) = find(&buf, b"\r\n\r\n") {
            break pos + 4;
        }
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break buf.len(),
            Ok(n) => buf.extend_from_slice(&chunk[..n]),
        }
        if buf.len() > (1 << 20) {
            break buf.len();
        }
    };
    let header_end = header_end.min(buf.len());
    let header_text = String::from_utf8_lossy(&buf[..header_end]).to_ascii_lowercase();
    let content_length = header_text
        .lines()
        .find(|line| line.starts_with("content-length:"))
        .and_then(|line| line.split(':').nth(1))
        .and_then(|value| value.trim().parse::<usize>().ok())
        .unwrap_or(0);
    let mut body = buf[header_end..].to_vec();
    while body.len() < content_length {
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break,
            Ok(n) => body.extend_from_slice(&chunk[..n]),
        }
    }
    if body.len() > content_length {
        body.truncate(content_length);
    }
    RequestRecord { header: buf[..header_end].to_vec(), body }
}

fn find(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.len() > haystack.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|window| window == needle)
}

// ---------------------------------------------------------------------------
// Fake raw byte server (for tcp_send / tcp_probe)
// ---------------------------------------------------------------------------

#[derive(Clone)]
pub enum ByteServerBehavior {
    /// Read exactly `expected` bytes, then close.
    ReadExactThenClose { expected: usize },
    /// Read up to `read_some` bytes, wait, then close while data is still
    /// unread — forces a TCP RST against a sender mid-write.
    ReadSomeThenClose { read_some: usize, delay_before_close_ms: u64 },
}

#[derive(Default)]
struct ByteLog {
    connections: usize,
    received: Vec<u8>,
}

pub struct ByteServer {
    pub port: u16,
    log: Arc<Mutex<ByteLog>>,
    handle: Option<JoinHandle<()>>,
}

impl ByteServer {
    pub fn connections(&self) -> usize {
        self.log.lock().unwrap().connections
    }
    pub fn received(&self) -> Vec<u8> {
        self.log.lock().unwrap().received.clone()
    }
    pub fn join(&mut self) {
        if let Some(handle) = self.handle.take() {
            let _ = handle.join();
        }
    }
}

pub fn spawn_fake_byte_server(behavior: ByteServerBehavior) -> ByteServer {
    let listener = bind_reusable_listener("127.0.0.1:0".parse().expect("addr"));
    let port = listener.local_addr().expect("local_addr").port();
    let log = Arc::new(Mutex::new(ByteLog::default()));
    let log_for_thread = Arc::clone(&log);
    let handle = std::thread::spawn(move || {
        if let Ok((mut stream, _peer)) = listener.accept() {
            let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
            let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
            log_for_thread.lock().unwrap().connections += 1;
            match behavior {
                ByteServerBehavior::ReadExactThenClose { expected } => {
                    if expected > 0 {
                        let mut buf = vec![0u8; expected];
                        if stream.read_exact(&mut buf).is_ok() {
                            log_for_thread.lock().unwrap().received = buf;
                        }
                    }
                }
                ByteServerBehavior::ReadSomeThenClose { read_some, delay_before_close_ms } => {
                    let mut buf = vec![0u8; read_some];
                    let _ = stream.read(&mut buf);
                    std::thread::sleep(Duration::from_millis(delay_before_close_ms));
                    // Drop with unread data pending -> TCP RST to the sender.
                }
            }
        }
    });
    ByteServer { port, log, handle: Some(handle) }
}

// ---------------------------------------------------------------------------
// Fake LPD server (RFC 1179) — the engine hardcodes port 515
// ---------------------------------------------------------------------------

#[derive(Clone, Copy)]
pub enum LpdScript {
    /// Full RFC-1179 style exchange; every ack is 0x00.
    HappyPath,
    /// Reject the initial receive-job command with ack=1.
    RejectReceiveJob,
    /// Ack the receive-job command, then reject after the control-file header.
    RejectControlHeader,
    /// Ack everything, then answer the FINAL data-file ack with 1.
    RejectDataAck,
    /// Read the data body then close without sending the final ack.
    DropAfterData,
}

#[derive(Default, Clone)]
pub struct LpdLog {
    pub receive_job_line: Vec<u8>,
    pub control_header_line: Vec<u8>,
    pub control_body: Vec<u8>,
    pub data_header_line: Vec<u8>,
    pub data_body: Vec<u8>,
    pub acks_sent: Vec<u8>,
}

pub struct FakeLpdServer {
    pub port: u16,
    log: Arc<Mutex<LpdLog>>,
    handle: Option<JoinHandle<()>>,
}

impl Drop for FakeLpdServer {
    fn drop(&mut self) {
        // Leave the thread's LPD port where it was found, so a later test in the same thread does
        // not inherit this server's ephemeral port.
        set_test_lpd_port(None);
    }
}

impl FakeLpdServer {
    pub fn snapshot(&self) -> LpdLog {
        self.log.lock().unwrap().clone()
    }
    pub fn join(&mut self) {
        if let Some(handle) = self.handle.take() {
            let _ = handle.join();
        }
    }
}

/// Spawns the fake LPD server on an ephemeral loopback port and points this thread's `lpd_send`
/// at it through the test-only port seam (src/net.rs). Production still resolves LPD at 515; the
/// port number is injectable only in a test build, so these tests no longer need port 515 and no
/// longer need root.
///
/// Ack protocol matches the real engine's expectations (one 1-byte ack after
/// each sub-step): receive-job command, control-file header, control body+NUL,
/// data-file header, data body+NUL.
pub fn spawn_fake_lpd_server(capacity: usize, script: LpdScript) -> FakeLpdServer {
    let listener = bind_reusable_listener("127.0.0.1:0".parse().expect("addr"));
    let port = listener.local_addr().expect("local_addr").port();
    // Aim this thread's lpd_send at the port this server actually got. The constructor runs on the
    // test's own thread, which is the thread that will send, and Drop puts it back.
    set_test_lpd_port(Some(port));
    let log = Arc::new(Mutex::new(LpdLog::default()));
    let log_for_thread = Arc::clone(&log);
    let handle = std::thread::spawn(move || {
        for _ in 0..capacity {
            let (mut stream, _peer) = match listener.accept() {
                Ok(accepted) => accepted,
                Err(_) => break,
            };
            let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
            let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
            run_lpd_script(&mut stream, script, &log_for_thread);
        }
    });
    FakeLpdServer { port, log, handle: Some(handle) }
}

fn run_lpd_script(stream: &mut TcpStream, script: LpdScript, log: &Mutex<LpdLog>) {
    // 1. receive-job command: 0x02 <queue> \n  -> ack
    let line = match read_lpd_line(stream) {
        Some(line) => line,
        None => return,
    };
    log.lock().unwrap().receive_job_line = line;
    let ack: u8 = if matches!(script, LpdScript::RejectReceiveJob) { 1 } else { 0 };
    log.lock().unwrap().acks_sent.push(ack);
    if stream.write_all(&[ack]).is_err() {
        return;
    }
    if ack != 0 {
        return;
    }

    // 2. control-file header: 0x02 <size> <name> \n  -> ack
    let control_header = match read_lpd_line(stream) {
        Some(line) => line,
        None => return,
    };
    log.lock().unwrap().control_header_line = control_header.clone();
    let ack: u8 = if matches!(script, LpdScript::RejectControlHeader) { 1 } else { 0 };
    log.lock().unwrap().acks_sent.push(ack);
    if stream.write_all(&[ack]).is_err() {
        return;
    }
    if ack != 0 {
        return;
    }

    // 3. control body + trailing NUL  -> ack
    let control_size = header_size(&control_header);
    let mut control = vec![0u8; control_size + 1];
    if stream.read_exact(&mut control).is_err() {
        return;
    }
    log.lock().unwrap().control_body = control;
    log.lock().unwrap().acks_sent.push(0);
    if stream.write_all(&[0u8]).is_err() {
        return;
    }

    // 4. data-file header: 0x03 <size> <name> \n  -> ack
    let data_header = match read_lpd_line(stream) {
        Some(line) => line,
        None => return,
    };
    log.lock().unwrap().data_header_line = data_header.clone();
    log.lock().unwrap().acks_sent.push(0);
    if stream.write_all(&[0u8]).is_err() {
        return;
    }

    // 5. data body + trailing NUL  -> final ack depends on the script
    let data_size = header_size(&data_header);
    let mut data = vec![0u8; data_size + 1];
    if stream.read_exact(&mut data).is_err() {
        return;
    }
    log.lock().unwrap().data_body = data;
    match script {
        LpdScript::HappyPath => {
            log.lock().unwrap().acks_sent.push(0);
            let _ = stream.write_all(&[0u8]);
        }
        LpdScript::RejectDataAck => {
            log.lock().unwrap().acks_sent.push(1);
            let _ = stream.write_all(&[1u8]);
        }
        LpdScript::DropAfterData => {
            // Close without any ack: the engine's 1-byte read sees EOF/RST.
        }
        _ => {}
    }
}

fn read_lpd_line(stream: &mut TcpStream) -> Option<Vec<u8>> {
    let mut line = Vec::new();
    let mut byte = [0u8; 1];
    loop {
        match stream.read(&mut byte) {
            Ok(0) | Err(_) => return None,
            Ok(_) => {
                line.push(byte[0]);
                if byte[0] == b'\n' {
                    return Some(line);
                }
                if line.len() > 1024 {
                    return None;
                }
            }
        }
    }
}

/// Parses "<op><decimal-size> <name>\n" -> decimal size.
fn header_size(line: &[u8]) -> usize {
    let text = String::from_utf8_lossy(line);
    let without_op = text.strip_prefix(|c: char| c.is_ascii()).unwrap_or(&text);
    without_op
        .split(' ')
        .next()
        .unwrap_or("0")
        .trim()
        .parse::<usize>()
        .unwrap_or(0)
}

// ---------------------------------------------------------------------------
// Print-Job request body walker
// ---------------------------------------------------------------------------

/// A named attribute exactly as the engine wrote it into a request body.
#[derive(Debug)]
pub struct Attr {
    pub tag: u8,
    pub name: String,
    pub value: Vec<u8>,
}

impl Attr {
    pub fn enum_value(&self) -> i32 {
        i32::from_be_bytes([self.value[0], self.value[1], self.value[2], self.value[3]])
    }
    pub fn text(&self) -> String {
        String::from_utf8_lossy(&self.value).to_string()
    }
}

/// Walks a real engine-built Print-Job body and returns its JOB attributes, in wire order.
/// A 1setOf value whose name is empty belongs to the attribute before it, which is why the name
/// is kept verbatim instead of being invented here.
///
/// Shared by every test that has to prove what went out on the wire rather than what the engine
/// meant to send: the finishing tests and the job-options seam test read the same bytes the same
/// way, so neither can drift into a byte scan that would pass on bytes which are not the attribute
/// it claims to find.
pub fn job_attributes(body: &[u8]) -> Vec<Attr> {
    assert_eq!(
        &body[0..2],
        &[0x01, 0x01],
        "the engine writes IPP 1.1 (IPP_VERSION_MAJOR/MINOR)"
    );
    assert_eq!(
        u16::from_be_bytes([body[2], body[3]]),
        0x0002,
        "Print-Job is operation 0x0002"
    );
    let mut index = 8usize; // version(2) + operation(2) + request-id(4)
    let mut out = Vec::new();
    let mut in_job_attributes = false;
    loop {
        let tag = body[index];
        if tag == TAG_END_OF_ATTRIBUTES {
            break;
        }
        if tag == GROUP_OPERATION_ATTRIBUTES || tag == GROUP_JOB_ATTRIBUTES {
            in_job_attributes = tag == GROUP_JOB_ATTRIBUTES;
            index += 1;
            continue;
        }
        let name_len = u16::from_be_bytes([body[index + 1], body[index + 2]]) as usize;
        let name_start = index + 3;
        let name = String::from_utf8_lossy(&body[name_start..name_start + name_len]).to_string();
        let value_len_pos = name_start + name_len;
        let value_len =
            u16::from_be_bytes([body[value_len_pos], body[value_len_pos + 1]]) as usize;
        let value_start = value_len_pos + 2;
        let value = body[value_start..value_start + value_len].to_vec();
        if in_job_attributes {
            out.push(Attr { tag, name, value });
        }
        index = value_start + value_len;
    }
    out
}

// ---------------------------------------------------------------------------
// Misc helpers
// ---------------------------------------------------------------------------

pub fn ipp_endpoint(port: u16, timeout_ms: i32) -> IppEndpointInput {
    IppEndpointInput {
        host: "127.0.0.1".to_string(),
        port: port as i32,
        path: "/ipp/print".to_string(),
        service_type: "_ipp._tcp.local".to_string(),
        protocol_hint: "ipp".to_string(),
        timeout_ms,
        allow_self_signed_tls: false,
    }
}

/// Returns a loopback port that (almost certainly) has no listener: bind an
/// ephemeral listener, read its port, drop it.
pub fn find_closed_loopback_port() -> u16 {
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind to find a free port");
    let port = listener.local_addr().expect("local_addr").port();
    drop(listener);
    port
}
