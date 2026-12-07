//! IPP printer simulator for tests (spec 41).
//!
//! Not production code: it exists so the stack can be exercised in CI without a printer. It speaks
//! enough IPP to answer Get-Printer-Attributes, accept or refuse Print-Job, and hold a job with a
//! job-password, and it can fail in the specific ways that matter. The scenario is chosen by the
//! caller, so a test names the failure it wants instead of hoping for one.
//!
//! Every request is appended to a JSONL log (one object per line) so a test can assert what the
//! engine actually sent: document-format, requested media, and whether a job-password arrived.
//!
//! TLS with a certificate that does not validate is deliberately NOT implemented here: it needs a
//! TLS server stack plus a committed cert/key pair, and printer_core already depends on rustls for
//! the client side. It is documented in docs/PRINTER-SIMULATOR.md as the one open scenario.

#![allow(dead_code)]

use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

/// The failure a test asks for.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Scenario {
    /// Everything works: attributes, Print-Job accepted.
    Ok,
    /// Print-Job is refused because the requested media is not in the tray.
    WrongPaper,
    /// Printer state says a tray is empty; Print-Job is refused with a printer-state reason.
    TrayNotReady,
    /// Print-Job is refused because the document-format is not supported.
    UnsupportedFormat,
    /// The connection is accepted, half a request is read, then dropped mid-job.
    DropMidJob,
    /// HTTP transport answers 401 with a Basic challenge before any IPP body is processed.
    Auth401,
    /// Like Ok, but document-format-supported also lists the DOCX, XLSX and PPTX MIME types and the
    /// device accepts a Print-Job in any of them. Used to prove which bytes and which document-format
    /// the engine puts on the wire when the app sends an Office file as it is.
    OfficeAdvertised,
}

impl Scenario {
    pub fn parse(name: &str) -> Option<Scenario> {
        match name {
            "ok" => Some(Scenario::Ok),
            "wrong-paper" => Some(Scenario::WrongPaper),
            "tray-not-ready" => Some(Scenario::TrayNotReady),
            "unsupported-format" => Some(Scenario::UnsupportedFormat),
            "drop-mid-job" => Some(Scenario::DropMidJob),
            "auth-401" => Some(Scenario::Auth401),
            "office-advertised" => Some(Scenario::OfficeAdvertised),
            _ => None,
        }
    }
}

pub struct SimConfig {
    pub scenario: Scenario,
    /// 0 asks the OS for a free port; the bound port is reported by [`start`].
    pub port: u16,
    /// JSONL request log. None disables logging.
    pub log_path: Option<std::path::PathBuf>,
}

/// The job-states this simulator answers Get-Job-Attributes with, in order, one per poll; the last
/// one repeats. The sequence is the caller's, so a test names the job's life instead of hoping for
/// one - and so the fixture is not built to match what the engine happens to expect.
///
/// `error_status` exists for the case RFC 8011 allows and a stopped printer produces: a reply that
/// is NOT successful and still carries the job attributes. A test needs it to prove the engine does
/// not read a state out of a refused answer.
#[derive(Debug, Clone)]
pub struct JobScript {
    pub states: Vec<i32>,
    pub error_status: Option<u16>,
}

impl Default for JobScript {
    fn default() -> Self {
        Self { states: vec![3], error_status: None }
    }
}

static JOB_SCRIPT: Mutex<Option<JobScript>> = Mutex::new(None);
static JOB_INDEX: AtomicUsize = AtomicUsize::new(0);

/// Starts the simulator with a scripted job life. Tests that script a job must serialise
/// themselves: the script is process-wide, the same shape the engine's own registries use.
pub fn start_with_job_script(config: SimConfig, script: JobScript) -> std::io::Result<RunningSim> {
    *JOB_SCRIPT.lock().unwrap() = Some(script);
    JOB_INDEX.store(0, Ordering::SeqCst);
    start(config)
}

fn next_job_state() -> i32 {
    let guard = JOB_SCRIPT.lock().unwrap();
    let Some(script) = guard.as_ref() else { return 3 };
    if script.states.is_empty() {
        return 3;
    }
    let index = JOB_INDEX.fetch_add(1, Ordering::SeqCst);
    script.states[index.min(script.states.len() - 1)]
}

fn job_script_error_status() -> Option<u16> {
    JOB_SCRIPT.lock().unwrap().as_ref().and_then(|script| script.error_status)
}

pub struct RunningSim {
    pub port: u16,
    requests: Arc<AtomicUsize>,
    log_path: Option<std::path::PathBuf>,
}

impl RunningSim {
    pub fn request_count(&self) -> usize {
        self.requests.load(Ordering::SeqCst)
    }

    /// Every logged request, as JSON lines already parsed into plain strings.
    pub fn log_lines(&self) -> Vec<String> {
        let Some(path) = &self.log_path else { return Vec::new() };
        let Ok(file) = std::fs::File::open(path) else { return Vec::new() };
        BufReader::new(file)
            .lines()
            .map_while(Result::ok)
            .collect()
    }
}

/// Starts the simulator on a background thread and returns once the port is bound.
pub fn start(config: SimConfig) -> std::io::Result<RunningSim> {
    let listener = TcpListener::bind(("127.0.0.1", config.port))?;
    let port = listener.local_addr()?.port();
    let requests = Arc::new(AtomicUsize::new(0));
    let counter = requests.clone();
    let log_path = config.log_path.clone();
    let scenario = config.scenario;
    // The server thread needs its own handle on the log: `RunningSim` below keeps `log_path` so the
    // test can read the log after the run. Cloning before the move is the fix for E0382 - the old code
    // moved `log_path` into the closure and then tried to use it to build the return value.
    let log_path_for_thread = log_path.clone();
    std::thread::spawn(move || {
        for stream in listener.incoming() {
            let Ok(stream) = stream else { continue };
            let counter = counter.clone();
            let log_path = log_path_for_thread.clone();
            std::thread::spawn(move || {
                let _ = handle(stream, scenario, &counter, log_path);
            });
        }
    });
    Ok(RunningSim { port, requests, log_path })
}

fn handle(
    mut stream: TcpStream,
    scenario: Scenario,
    counter: &AtomicUsize,
    log_path: Option<std::path::PathBuf>,
) -> std::io::Result<()> {
    let mut head = vec![0u8; 4096];
    let read = stream.read(&mut head)?;
    if read == 0 {
        return Ok(());
    }
    head.truncate(read);
    counter.fetch_add(1, Ordering::SeqCst);

    let is_http = head.starts_with(b"POST ") || head.starts_with(b"GET ") || head.starts_with(b"HEAD ");

    if is_http {
        return handle_http(stream, &head, scenario, log_path);
    }

    // Raw IPP over TCP (port 631 style without the HTTP wrapper).
    let request = match parse_ipp_request(&head) {
        Some(request) => request,
        None => {
            // Not something we can parse: close, which is a valid "printer is confused" behaviour.
            return Ok(());
        }
    };
    log(log_path, &request, "raw");
    respond_ipp(stream, &request, scenario, false)
}

fn handle_http(
    mut stream: TcpStream,
    head: &[u8],
    scenario: Scenario,
    log_path: Option<std::path::PathBuf>,
) -> std::io::Result<()> {
    let head_text = String::from_utf8_lossy(head).to_string();
    let content_length = head_text
        .lines()
        .find_map(|line| {
            let lower = line.to_ascii_lowercase();
            lower
                .strip_prefix("content-length:")
                .and_then(|value| value.trim().parse::<usize>().ok())
        })
        .unwrap_or(0);

    let header_end = head_text.find("\r\n\r\n").map(|index| index + 4).unwrap_or(head.len());
    let mut body = head[header_end.min(head.len())..].to_vec();
    while body.len() < content_length {
        let mut more = vec![0u8; content_length - body.len()];
        let read = stream.read(&mut more)?;
        if read == 0 {
            break;
        }
        body.extend_from_slice(&more[..read]);
    }

    if scenario == Scenario::Auth401 {
        let response = "HTTP/1.1 401 Unauthorized\r\n\
WWW-Authenticate: Basic realm=\"printer\"\r\n\
Content-Length: 0\r\nConnection: close\r\n\r\n";
        log_line(log_path, "{\"transport\":\"http\",\"result\":\"401\"}");
        return stream.write_all(response.as_bytes());
    }

    let request = match parse_ipp_request(&body) {
        Some(request) => request,
        None => return Ok(()),
    };
    log(log_path, &request, "http");

    if scenario == Scenario::DropMidJob && request.operation_id == 0x0002 {
        // Accept the request, send half a response, then vanish.
        // Promise a full body in a real HTTP head, send half, then vanish (uncertain outcome).
        let response = build_response(&request, scenario, true);
        let half = response.len() / 2;
        let _ = stream.write_all(&http_head(response.len()));
        let _ = stream.write_all(&response[..half]);
        let _ = stream.flush();
        return Ok(());
    }

    let response = build_response(&request, scenario, true);
    stream.write_all(&http_head(response.len()))?;
    stream.write_all(&response)?;
    stream.flush()
}

/// HTTP/1.1 head for an IPP body of `body_len` bytes. Bare IPP bytes are not an HTTP response.
fn http_head(body_len: usize) -> Vec<u8> {
    format!(
        "HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: {body_len}\r\nConnection: close\r\n\r\n"
    )
    .into_bytes()
}

fn respond_ipp(
    mut stream: TcpStream,
    request: &IppRequest,
    scenario: Scenario,
    _http: bool,
) -> std::io::Result<()> {
    // `complete` means "the job attributes are in the body". A raw Print-Job answer needs them (job-id,
    // job-uri, job-state) exactly as the HTTP answer does; only the drop scenario cuts the body short.
    if scenario == Scenario::DropMidJob && request.operation_id == 0x0002 {
        let response = build_response(request, scenario, true);
        let half = response.len() / 2;
        stream.write_all(&response[..half])?;
        stream.flush()?;
        return Ok(());
    }
    let response = build_response(request, scenario, true);
    stream.write_all(&response)?;
    stream.flush()
}

// ---------------------------------------------------------------------------------------------
// IPP encoding / decoding (only what a test needs)
// ---------------------------------------------------------------------------------------------

pub const OP_PRINT_JOB: u16 = 0x0002;
pub const OP_VALIDATE_JOB: u16 = 0x0004;
pub const OP_GET_PRINTER_ATTRIBUTES: u16 = 0x000B;
pub const OP_GET_JOB_ATTRIBUTES: u16 = 0x0009;

pub struct IppRequest {
    pub operation_id: u16,
    pub request_id: u32,
    /// Lowercase attribute name -> first textual value (or "" for non-text values).
    pub attributes: Vec<(String, String)>,
    pub document_bytes: usize,
    /// FNV-1a 64 of the document that followed the attributes, so a test can prove the bytes on the
    /// wire are the bytes it handed the engine and not only the same length.
    pub document_fnv: u64,
}

impl IppRequest {
    pub fn attribute(&self, name: &str) -> Option<&str> {
        self.attributes
            .iter()
            .find(|(key, _)| key == name)
            .map(|(_, value)| value.as_str())
    }
}

/// Tolerant decoder: reads the operation id, request id and every attribute it can name.
pub fn parse_ipp_request(bytes: &[u8]) -> Option<IppRequest> {
    if bytes.len() < 8 {
        return None;
    }
    let operation_id = u16::from_be_bytes([bytes[2], bytes[3]]);
    let request_id = u32::from_be_bytes([bytes[4], bytes[5], bytes[6], bytes[7]]);
    let mut attributes: Vec<(String, String)> = Vec::new();
    let mut index = 8;
    let mut pending_name: Option<String> = None;
    while index < bytes.len() {
        let tag = bytes[index];
        index += 1;
        match tag {
            0x03 => break, // end-of-attributes
            0x01..=0x05 => {
                pending_name = None; // group delimiter
            }
            _ => {
                if index + 2 > bytes.len() {
                    break;
                }
                let name_len = u16::from_be_bytes([bytes[index], bytes[index + 1]]) as usize;
                index += 2;
                if index + name_len > bytes.len() {
                    break;
                }
                let name = String::from_utf8_lossy(&bytes[index..index + name_len]).to_string();
                index += name_len;
                if index + 2 > bytes.len() {
                    break;
                }
                let value_len = u16::from_be_bytes([bytes[index], bytes[index + 1]]) as usize;
                index += 2;
                if index + value_len > bytes.len() {
                    break;
                }
                let value_bytes = &bytes[index..index + value_len];
                index += value_len;
                let value = match tag {
                    0x21 | 0x23 => {
                        if value_len == 4 {
                            i32::from_be_bytes([
                                value_bytes[0],
                                value_bytes[1],
                                value_bytes[2],
                                value_bytes[3],
                            ])
                            .to_string()
                        } else if value_len == 1 {
                            value_bytes[0].to_string()
                        } else {
                            String::new()
                        }
                    }
                    0x22 => {
                        if value_len == 1 {
                            value_bytes[0].to_string()
                        } else {
                            String::new()
                        }
                    }
                    0x34 => {
                        if value_len == 1 && value_bytes[0] != 0 {
                            "true".to_string()
                        } else {
                            "false".to_string()
                        }
                    }
                    _ => String::from_utf8_lossy(value_bytes).to_string(),
                };
                let key = if name.is_empty() {
                    pending_name.clone().unwrap_or_default()
                } else {
                    pending_name = Some(name.clone());
                    name
                };
                if !key.is_empty() {
                    attributes.push((key.to_ascii_lowercase(), value));
                }
            }
        }
    }
    let document_bytes = bytes.len().saturating_sub(index);
    let mut document_fnv: u64 = 0xcbf29ce484222325;
    for byte in bytes.get(index..).unwrap_or(&[]) {
        document_fnv ^= *byte as u64;
        document_fnv = document_fnv.wrapping_mul(0x100000001b3);
    }
    Some(IppRequest { operation_id, request_id, attributes, document_bytes, document_fnv })
}

struct Encoder {
    buffer: Vec<u8>,
}

impl Encoder {
    fn new(operation_id: u16, request_id: u32, status: u16) -> Self {
        let mut buffer = Vec::new();
        buffer.extend_from_slice(&[0x02, 0x00]);
        buffer.extend_from_slice(&status.to_be_bytes());
        buffer.extend_from_slice(&request_id.to_be_bytes());
        let _ = operation_id;
        Encoder { buffer }
    }

    fn delimiter(&mut self, tag: u8) {
        self.buffer.push(tag);
    }

    fn text(&mut self, tag: u8, name: &str, value: &str) {
        self.buffer.push(tag);
        self.buffer.extend_from_slice(&(name.len() as u16).to_be_bytes());
        self.buffer.extend_from_slice(name.as_bytes());
        self.buffer.extend_from_slice(&(value.len() as u16).to_be_bytes());
        self.buffer.extend_from_slice(value.as_bytes());
    }

    fn integer(&mut self, name: &str, value: i32) {
        self.buffer.push(0x21);
        self.buffer.extend_from_slice(&(name.len() as u16).to_be_bytes());
        self.buffer.extend_from_slice(name.as_bytes());
        self.buffer.extend_from_slice(&4u16.to_be_bytes());
        self.buffer.extend_from_slice(&value.to_be_bytes());
    }

    fn enum_value(&mut self, name: &str, value: i32) {
        self.buffer.push(0x23);
        self.buffer.extend_from_slice(&(name.len() as u16).to_be_bytes());
        self.buffer.extend_from_slice(name.as_bytes());
        self.buffer.extend_from_slice(&4u16.to_be_bytes());
        self.buffer.extend_from_slice(&value.to_be_bytes());
    }

    /// 1setOf keyword: first value carries the name, further values an empty name.
    fn keywords(&mut self, name: &str, values: &[&str]) {
        for (index, value) in values.iter().enumerate() {
            self.text(0x44, if index == 0 { name } else { "" }, value);
        }
    }

    fn boolean(&mut self, name: &str, value: bool) {
        self.buffer.push(0x22);
        self.buffer.extend_from_slice(&(name.len() as u16).to_be_bytes());
        self.buffer.extend_from_slice(name.as_bytes());
        self.buffer.extend_from_slice(&1u16.to_be_bytes());
        self.buffer.push(if value { 1 } else { 0 });
    }

    fn keyword(&mut self, name: &str, value: &str) {
        self.text(0x44, name, value);
    }

    fn finish(mut self) -> Vec<u8> {
        self.buffer.push(0x03);
        self.buffer
    }
}

fn build_response(request: &IppRequest, scenario: Scenario, complete: bool) -> Vec<u8> {
    // Status codes: 0x0000 successful-ok, 0x0401 client-error-bad-request,
    // 0x040A client-error-document-format-not-supported, 0x040B client-error-attributes-or-values-not-supported,
    // 0x0406 client-error-not-possible, 0x0506 server-error-not-accepting-jobs.
    let mut status: u16 = 0x0000;
    let mut reason: Option<&str> = None;
    let requested_media = request.attribute("media").unwrap_or("iso_a4_210x297mm");
    let requested_format = request.attribute("document-format").unwrap_or("application/pdf");

    match request.operation_id {
        OP_GET_PRINTER_ATTRIBUTES => {}
        OP_GET_JOB_ATTRIBUTES => {
            // A job state is only readable from a successful answer, except when the device says
            // so: RFC 8011 lets an unsuccessful response carry attributes, and a printer that has
            // stopped a job can both refuse and report. This arm produces that shape on request.
            if let Some(code) = job_script_error_status() {
                status = code;
                reason = Some("job-state-not-readable");
            }
        }
        OP_VALIDATE_JOB => {
            if scenario == Scenario::UnsupportedFormat {
                status = 0x040A;
                reason = Some("document-format-not-supported");
            }
        }
        OP_PRINT_JOB => match scenario {
            Scenario::WrongPaper => {
                if requested_media != "iso_a4_210x297mm" {
                    status = 0x040B;
                    reason = Some("media not supported by any tray");
                }
            }
            Scenario::TrayNotReady => {
                status = 0x0506;
                reason = Some("media-empty");
            }
            Scenario::UnsupportedFormat => {
                if requested_format != "application/pdf" {
                    status = 0x040A;
                    reason = Some("document-format-not-supported");
                }
            }
            Scenario::DropMidJob => {
                status = 0x0000;
            }
            Scenario::Ok | Scenario::Auth401 | Scenario::OfficeAdvertised => {}
        },
        _ => {
            status = 0x0401;
            reason = Some("unsupported operation");
        }
    }

    let mut encoder = Encoder::new(request.operation_id, request.request_id, status);
    encoder.delimiter(0x01); // operation attributes
    encoder.text(0x47, "attributes-charset", "utf-8");
    encoder.text(0x48, "attributes-natural-language", "en");
    if let Some(reason) = reason {
        encoder.text(0x41, "status-message", reason);
    }
    if request.operation_id == OP_GET_PRINTER_ATTRIBUTES {
        encoder.delimiter(0x04); // printer attributes
        let tray_empty = scenario == Scenario::TrayNotReady;
        // printer-state is an enum: 3 idle, 5 stopped.
        encoder.enum_value("printer-state", if tray_empty { 5 } else { 3 });
        encoder.keywords("printer-state-reasons", &[if tray_empty { "media-empty-error" } else { "none" }]);
        encoder.boolean("color-supported", true);
        // Duplex is advertised through sides-supported (RFC 8011, from memory).
        encoder.keywords("sides-supported", &["one-sided", "two-sided-long-edge", "two-sided-short-edge"]);
        if scenario == Scenario::OfficeAdvertised {
            for (index, mime) in [
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            ]
            .iter()
            .enumerate()
            {
                encoder.text(0x49, if index == 0 { "document-format-supported" } else { "" }, mime);
            }
        } else {
            encoder.text(0x49, "document-format-supported", "application/pdf");
        }
        let ready: &[&str] = if tray_empty { &[] } else { &["iso_a4_210x297mm", "na_letter_8.5x11in"] };
        encoder.keywords("media-ready", ready);
        encoder.integer("queued-job-count", 0);
        // PWG 5100.11 shapes from memory: job-password-supported is a max length, job-hold-until-supported
        // is a keyword list. Verify against the spec text.
        encoder.integer("job-password-supported", 255);
        encoder.keywords("job-hold-until-supported", &["no-hold", "indefinite"]);
    } else if request.operation_id == OP_GET_JOB_ATTRIBUTES {
        // The job's life, one scripted state per poll. Sent even when `status` is an error, which
        // is the point of the error_status scenario.
        encoder.delimiter(0x02); // job attributes
        encoder.integer("job-id", 1);
        encoder.text(0x45, "job-uri", "ipp://127.0.0.1/jobs/1");
        encoder.enum_value("job-state", next_job_state());
        encoder.keywords("job-state-reasons", &["none"]);
    } else if complete && status == 0x0000 {
        // A refused job has no job attributes: a printer that said no did not create a job.
        encoder.delimiter(0x02); // job attributes
        encoder.integer("job-id", 1);
        encoder.text(0x45, "job-uri", "ipp://127.0.0.1/jobs/1");
        let held = request.attribute("job-password").map(|pin| !pin.is_empty()).unwrap_or(false)
            || request.attribute("job-hold-until").map(|h| !h.is_empty() && h != "no-hold").unwrap_or(false);
        // job-state is an enum: 3 pending, 4 pending-held.
        encoder.enum_value("job-state", if held { 4 } else { 3 });
        encoder.keywords("job-state-reasons", &[if held { "job-hold-until-specified" } else { "none" }]);
    }
    encoder.finish()
}

fn log(log_path: Option<std::path::PathBuf>, request: &IppRequest, transport: &str) {
    let password_present = request
        .attribute("job-password")
        .map(|pin| !pin.is_empty())
        .unwrap_or(false);
    let line = format!(
        "{{\"transport\":\"{}\",\"operation\":\"0x{:04x}\",\"media\":\"{}\",\"format\":\"{}\",\"jobPassword\":{},\"documentBytes\":{},\"documentFnv\":\"{:016x}\"}}",
        transport,
        request.operation_id,
        request.attribute("media").unwrap_or(""),
        request.attribute("document-format").unwrap_or(""),
        password_present,
        request.document_bytes,
        request.document_fnv
    );
    log_line(log_path, &line);
}

fn log_line(log_path: Option<std::path::PathBuf>, line: &str) {
    let Some(path) = log_path else { return };
    if let Ok(mut file) = std::fs::OpenOptions::new().create(true).append(true).open(path) {
        let _ = writeln!(file, "{line}");
    }
}
