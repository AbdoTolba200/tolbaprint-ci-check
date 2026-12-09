//! Wire-level tests for the adaptive protocol probe engine
//! (src/discovery/adaptive_probe.rs, compiled verbatim via #[path] so every
//! assertion runs the exact engine code that ships in the cdylib) against
//! scripted fake servers speaking real bytes over local 127.0.0.1 TCP sockets.
//!
//! SAFETY property under test: the engine must only ever WRITE the documented
//! read-only probe payloads (HTTP GET, IPP Get-Printer-Attributes POST with
//! op 0x000B, RFC 1179 op 03 queue-state request, the eSCL capability GET, the SLPv2 service
//! request datagram, TLS ClientHello only after a server-first 0x16 0x03
//! record) — no print data, ever.

mod support;

// Engine modules import each other through crate:: so this binary declares them too.
#[allow(dead_code)]
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;

// Phase 3 made the probe note each port's answer through crate::discovery::fingerprint_answers while
// a classification scan is open. The other include-based wire tests compile the whole discovery
// module; this one compiles adaptive_probe alone, so it re-exports the library's own module at the
// path the engine code expects. Nothing about the code under test changes: it is the same
// fingerprint_answers the shipped library uses.
pub mod discovery {
    pub use printer_core::discovery::fingerprint_answers;
}

// The engine modules import the probe allow-list through crate:: so this binary declares it too
// (spec 51.4, row 51.18).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/discovery/adaptive_probe.rs"]
mod adaptive_probe;

use adaptive_probe::{adaptive_probe, adaptive_probe_many};

use socket2::{Domain, Protocol, Socket, Type};
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use support::{
    attr, build_ipp_body, ipp_error_body, standard_operation_attrs, IppVal,
    GROUP_PRINTER_ATTRIBUTES, IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, IPP_SUCCESSFUL_OK,
    TAG_NAME_WITHOUT_LANGUAGE,
};

// ---------------------------------------------------------------------------
// Scripted fake servers
// ---------------------------------------------------------------------------

const GREET_TEXT: &[u8] = b"WELCOME TO MY SERVICE\r\n";
/// A TLS-record-SHAPED blob: record type 0x16 (handshake), version 0x03 0x01,
/// length 5, payload "HELLO" (which is NOT a valid handshake message — the
/// engine's rustls attempt must fail honestly while the record layer is
/// still detected).
const TLS_BLOB: &[u8] = &[0x16, 0x03, 0x01, 0x00, 0x05, b'H', b'E', b'L', b'L', b'O'];

const GET_RESPONSE: &[u8] = b"HTTP/1.1 200 OK\r\nServer: CUPS/2.4.2\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><head><title>CUPS</title></head><body><h1>Printers</h1><p>CUPS web interface</p></body></html>";

fn ipp_post_response() -> Vec<u8> {
    let mut attrs = standard_operation_attrs();
    attrs.push(attr(
        GROUP_PRINTER_ATTRIBUTES,
        TAG_NAME_WITHOUT_LANGUAGE,
        "printer-name",
        IppVal::Str("HP LaserJet"),
    ));
    attrs.push(attr(
        GROUP_PRINTER_ATTRIBUTES,
        TAG_NAME_WITHOUT_LANGUAGE,
        "printer-make-and-model",
        IppVal::Str("HP LaserJet Pro M404"),
    ));
    let body = build_ipp_body(IPP_SUCCESSFUL_OK, 77, &attrs);
    let mut out = format!(
        "HTTP/1.1 200 OK\r\nServer: CUPS/2.4.2\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    )
    .into_bytes();
    out.extend_from_slice(&body);
    out
}

fn ipp_post_error_response() -> Vec<u8> {
    let body = ipp_error_body(IPP_CLIENT_ERROR_ATTRS_NOT_SUPPORTED, 91);
    let mut out = format!(
        "HTTP/1.1 200 OK\r\nServer: CUPS/2.4.2\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    )
    .into_bytes();
    out.extend_from_slice(&body);
    out
}

fn http_400() -> Vec<u8> {
    b"HTTP/1.0 400 Bad Request\r\nServer: CUPS/2.4.2\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        .to_vec()
}

fn http_404() -> Vec<u8> {
    b"HTTP/1.0 404 Not Found\r\nServer: CUPS/2.4.2\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        .to_vec()
}

/// A real eSCL ScannerCapabilities document (the shape HP/Mopria devices return).
const ESCL_CAPABILITIES_RESPONSE: &[u8] = b"HTTP/1.1 200 OK\r\nContent-Type: text/xml; charset=utf-8\r\nContent-Length: 236\r\nConnection: close\r\n\r\n<?xml version=\"1.0\" encoding=\"UTF-8\"?><scan:ScannerCapabilities xmlns:scan=\"http://schemas.hp.com/eSCL\" xmlns:pwg=\"http://www.pwg.org/schemas/2010/12/sm\"><pwg:Version>2.63</pwg:Version><scan:Flatbed><scan:Platen><scan:PlatenInputCaps/></scan:Platen></scan:Flatbed></scan:ScannerCapabilities>";

/// A device web page that names a printer vendor and offers no printing
/// service at all. This is the router-admin-page shape.
const VENDOR_WEB_PAGE: &[u8] = b"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 178\r\nConnection: close\r\n\r\n<html><head><title>HP LaserJet 4250 setup</title></head><body><p>HP LaserJet 4250</p><p>Toner level: 80%</p></body></html>";

#[derive(Clone, Copy)]
enum Mode {
    /// GET → CUPS-style HTML; POST → valid Get-Printer-Attributes IPP body;
    /// anything else → HTTP 400. Never greets.
    Cups,
    /// Same as Cups but the IPP body carries a client-error status — still an
    /// IPP endpoint, just rejecting the operation.
    CupsIppError,
    /// Accepts, reads silently, never writes a byte.
    Silent,
    /// RFC 1179 6.2: a request line starting with op 03 or 04 receives a
    /// queue-state message (status 0x00, two lines, the terminating empty
    /// line); any other first byte closes the connection silently.
    LpdQueueState,
    /// Answers a queue-state request with one bare 0x00 status byte and
    /// nothing else - an answer that says nothing.
    LpdAckOnly,
    /// Greets immediately with the TLS-record-shaped blob, then reads silently.
    TlsFirst,
    /// Greets with junk text and echoes the same junk to any received bytes.
    GreetText,
    /// Greets with "HP JetDirect\r\n", then reads silently.
    JetDirectBanner,
    /// Answers a read-only PJL INFO ID query with a real INFO ID reply; any
    /// other bytes are ignored and the connection closes.
    PjlInfoId,
    /// An HTTP page naming a printer vendor, with no IPP behind it: the router
    /// admin page that must never become a printer on the strength of the word.
    VendorWebPage,
    /// A multifunction device: GET / → CUPS HTML, GET /eSCL/ScannerCapabilities →
    /// a real eSCL document, any other eSCL path → 404, POST → 404. Never greets.
    EsclMfp,
    /// Sleeps `ms` before even reading — simulates an overloaded/slow host.
    Sleep(u64),
    /// Like Silent but bound to an explicit port (used for 127.0.0.1:9100).
    SilentOnPort(u16),
}

struct ScriptedServer {
    pub port: u16,
    log: Arc<Mutex<Vec<Vec<u8>>>>,
}

impl ScriptedServer {
    /// Raw bytes received per connection (accumulated until the connection
    /// goes idle), in connection order.
    pub fn received(&self) -> Vec<Vec<u8>> {
        self.log.lock().unwrap().clone()
    }
}

fn bind_listener(addr: &str) -> TcpListener {
    let socket =
        Socket::new(Domain::IPV4, Type::STREAM, Some(Protocol::TCP)).expect("create TCP socket");
    socket.set_reuse_address(true).expect("set SO_REUSEADDR");
    socket
        .bind(&addr.parse::<SocketAddr>().expect("addr").into())
        .expect("bind");
    socket.listen(64).expect("listen");
    socket.into()
}

fn spawn_scripted(capacity: usize, mode: Mode) -> ScriptedServer {
    let bind_addr = match mode {
        Mode::SilentOnPort(port) => format!("127.0.0.1:{port}"),
        _ => "127.0.0.1:0".to_string(),
    };
    let listener = bind_listener(&bind_addr);
    let port = listener.local_addr().expect("local_addr").port();
    let log: Arc<Mutex<Vec<Vec<u8>>>> = Arc::new(Mutex::new(Vec::new()));
    let log_for_thread = Arc::clone(&log);
    // Server threads are intentionally detached: probes never join them, and
    // the process exit reaps any handler still draining a socket.
    std::thread::spawn(move || {
        for _ in 0..capacity {
            let (mut stream, _peer) = match listener.accept() {
                Ok(accepted) => accepted,
                Err(_) => break,
            };
            // The probe's read window on a silent server IS its own timeout, so a
            // harness timeout shorter than the probe's turns "the server said
            // nothing" into "the server hung up", which is a different fact. 20s
            // is longer than any timeout a test passes, so a silent mode is
            // silent for as long as the probe is willing to listen.
            let _ = stream.set_read_timeout(Some(Duration::from_secs(20)));
            let _ = stream.set_write_timeout(Some(Duration::from_secs(3)));
            handle_connection(&mut stream, mode, &log_for_thread);
        }
        // listener dropped -> done
    });
    ScriptedServer { port, log }
}

fn handle_connection(stream: &mut TcpStream, mode: Mode, log: &Mutex<Vec<Vec<u8>>>) {
    if let Mode::Sleep(ms) = mode {
        std::thread::sleep(Duration::from_millis(ms));
    }

    // Immediate greetings (server-speaks-first scenarios).
    match mode {
        Mode::TlsFirst => {
            let _ = stream.write_all(TLS_BLOB);
            let _ = stream.flush();
        }
        Mode::GreetText => {
            let _ = stream.write_all(GREET_TEXT);
            let _ = stream.flush();
        }
        Mode::JetDirectBanner => {
            let _ = stream.write_all(b"HP JetDirect\r\n");
            let _ = stream.flush();
        }
        _ => {}
    }

    match mode {
        // Never writes anything: reads until the peer goes away.
        Mode::Silent | Mode::SilentOnPort(_) | Mode::Sleep(_) | Mode::TlsFirst
        | Mode::JetDirectBanner => {
            drain_read(stream);
        }
        Mode::LpdQueueState => {
            if let Some(line) = read_lpd_line(stream) {
                // Record what was sent, so a test can assert the probe asked a
                // question instead of inferring it from the answer.
                log.lock().unwrap().push(line.clone());
                if matches!(line.first(), Some(op) if (0x03..=0x04).contains(op)) {
                    let _ = stream.write_all(b"\x00lp is ready and printing\nno entries\n\n");
                    let _ = stream.flush();
                    drain_read(stream);
                }
                // Not a queue-state request (e.g. an HTTP GET): close silently.
            }
        }
        Mode::LpdAckOnly => {
            if let Some(line) = read_lpd_line(stream) {
                log.lock().unwrap().push(line.clone());
                if matches!(line.first(), Some(op) if (0x03..=0x04).contains(op)) {
                    let _ = stream.write_all(&[0x00u8]);
                    let _ = stream.flush();
                    drain_read(stream);
                }
            }
        }
        Mode::PjlInfoId => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            if find_sub(&request, b"@PJL INFO ID").is_some() {
                let _ = stream.write_all(
                    b"\x1b%-12345X@PJL INFO ID\r\nHP LaserJet 4250\r\n\x1b%-12345X\r\n\x0c",
                );
                let _ = stream.flush();
            }
            drain_read(stream);
        }
        Mode::VendorWebPage => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            if request.starts_with(b"GET") {
                let _ = stream.write_all(VENDOR_WEB_PAGE);
            } else {
                let _ = stream.write_all(&http_404());
            }
            let _ = stream.flush();
            drain_read(stream);
        }
        Mode::GreetText => {
            // Echo the junk greeting to whatever arrives, then close.
            let mut chunk = [0u8; 2048];
            loop {
                match stream.read(&mut chunk) {
                    Ok(0) | Err(_) => break,
                    Ok(_) => {
                        let _ = stream.write_all(GREET_TEXT);
                        let _ = stream.flush();
                    }
                }
            }
        }
        Mode::EsclMfp => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            let response: Vec<u8> = if request.starts_with(b"GET /eSCL/ScannerCapabilities") {
                ESCL_CAPABILITIES_RESPONSE.to_vec()
            } else if request.starts_with(b"GET /eSCL/") {
                http_404()
            } else if request.starts_with(b"GET") {
                GET_RESPONSE.to_vec()
            } else if request.starts_with(b"POST") {
                http_404()
            } else {
                http_400()
            };
            let _ = stream.write_all(&response);
            let _ = stream.flush();
            drain_read(stream);
        }
        Mode::Cups | Mode::CupsIppError => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            if request.starts_with(b"GET") {
                let _ = stream.write_all(GET_RESPONSE);
            } else if request.starts_with(b"POST") {
                let response = match mode {
                    Mode::CupsIppError => ipp_post_error_response(),
                    _ => ipp_post_response(),
                };
                let _ = stream.write_all(&response);
            } else {
                let _ = stream.write_all(&http_400());
            }
            let _ = stream.flush();
            drain_read(stream);
        }
    }
}

/// Reads until 250ms after the last byte or 3s without any byte (whichever
/// comes first) — enough to coalesce a probe's header+body write.
fn read_settled(stream: &mut TcpStream) -> Vec<u8> {
    let mut buf = Vec::new();
    let mut chunk = [0u8; 4096];
    let deadline = Instant::now() + Duration::from_secs(3);
    let mut idle_deadline: Option<Instant> = None;
    loop {
        let hard = idle_deadline.unwrap_or(deadline).min(deadline);
        if Instant::now() >= hard || buf.len() > (1 << 20) {
            break;
        }
        let _ = stream.set_read_timeout(Some(hard.saturating_duration_since(Instant::now())));
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break,
            Ok(n) => {
                buf.extend_from_slice(&chunk[..n]);
                if idle_deadline.is_none() {
                    idle_deadline = Some(Instant::now() + Duration::from_millis(250));
                }
            }
        }
    }
    buf
}

fn drain_read(stream: &mut TcpStream) {
    // read_settled leaves its own (short) read timeout on the socket, so a
    // drain that relied on the listener's timeout would hang up on the first
    // tick and answer the probe with EOF instead of silence. Draining means
    // until the peer closes.
    let _ = stream.set_read_timeout(Some(Duration::from_secs(20)));
    let mut chunk = [0u8; 2048];
    loop {
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break,
            Ok(_) => continue,
        }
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

// ---------------------------------------------------------------------------
// Assertion helpers
// ---------------------------------------------------------------------------

fn evidence_contains(report: &adaptive_probe::ProbeReport, needle: &str) -> bool {
    report.evidence.iter().any(|line| line.contains(needle))
}

fn assert_probe_uses_only_safe_writes(server: &ScriptedServer, expect_ipp_post: bool) {
    for received in server.received() {
        if received.is_empty() {
            continue;
        }
        // §51.12: the eSCL capability GETs are the only two paths this engine may ask
        // for on an HTTP port, and both are plain read-only GETs.
        let is_safe = received.starts_with(b"GET / HTTP/1.0")
            || received.starts_with(b"GET /eSCL/ScannerCapabilities HTTP/1.0")
            || received.starts_with(b"GET /eSCL/ScannerStatus HTTP/1.0")
            || received.starts_with(b"POST /ipp/print HTTP/1.0")
            || received.starts_with(b"POST / HTTP/1.0")
            || is_lpd_probe(&received)
            || is_pjl_info_id_probe(&received);
        assert!(
            is_safe,
            "engine wrote a non-documented payload to the port: {:?}",
            sanitize_for_assert(&received)
        );
        if received.starts_with(b"POST") {
            assert!(
                expect_ipp_post,
                "IPP POST observed but this scenario must not produce one"
            );
            assert!(
                find_sub(&received, b"Content-Type: application/ipp").is_some(),
                "IPP POST must declare application/ipp"
            );
            // Body must start with IPP magic + op 0x000B (Get-Printer-Attributes).
            if let Some(pos) = find_sub(&received, b"\r\n\r\n") {
                let body = &received[pos + 4..];
                assert_eq!(
                    u16::from_be_bytes([body[2], body[3]]),
                    0x000B,
                    "IPP probe must be Get-Printer-Attributes (op 0x000B), never Print-Job"
                );
            }
        }
    }
}

/// RFC 1179 5.1: discovery may send op 03 (send queue state, short) or op 04
/// (long), with a standard queue name and a terminating LF. Op 01 is "print any
/// waiting jobs", so a probe that wrote it could put paper through a device.
fn is_lpd_probe(bytes: &[u8]) -> bool {
    let Some(&op) = bytes.first() else {
        return false;
    };
    if op != 0x03 && op != 0x04 {
        return false;
    }
    if bytes.last() != Some(&b'\n') {
        return false;
    }
    let queue = &bytes[1..bytes.len() - 1];
    ["lp", "print", "PASSTHRU", "raw", "auto"]
        .iter()
        .any(|name| queue == name.as_bytes())
}

/// Doc 08 section 3: the only bytes discovery may write to a raw channel are
/// UEL, the read-only `@PJL INFO ID` query, UEL. INFO ID asks the device what it
/// is; it prints nothing.
fn is_pjl_info_id_probe(bytes: &[u8]) -> bool {
    let Ok(text) = std::str::from_utf8(bytes) else {
        return false;
    };
    let stripped = text.replace("\u{1b}%-12345X", "");
    stripped.trim() == "@PJL INFO ID"
}

fn find_sub(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.len() > haystack.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|w| w == needle)
}

fn sanitize_for_assert(bytes: &[u8]) -> String {
    String::from_utf8_lossy(bytes).escape_default().to_string()
}

// ---------------------------------------------------------------------------
// Scenario (1): CUPS-style HTTP+IPP server → confirmed ipp + identity
// ---------------------------------------------------------------------------

#[test]
fn cups_server_is_confirmed_ipp_with_printer_identity() {
    let server = spawn_scripted(8, Mode::Cups);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "ipp", "evidence: {:?}", report.evidence);
    assert_eq!(report.protocol_family, "print");
    assert!(report.is_printer_related);
    assert!(report.confidence >= 85, "confirmed IPP must be high-confidence, got {}", report.confidence);
    assert!(report.supports_ipp);
    assert!(!report.supports_raw);
    assert!(!report.supports_lpd);
    assert!(
        !report.supports_pjl,
        "an IPP channel is never sent PJL bytes, so no INFO ID reply exists to set this"
    );
    assert!(!report.supports_tls);
    assert_eq!(report.endpoint_path.as_deref(), Some("/ipp/print"));

    // Identity fusion: vendor tokens from headers + real IPP attribute values.
    assert!(report.printer_identity_hints.iter().any(|h| h == "HP"), "hints: {:?}", report.printer_identity_hints);
    assert!(report.printer_identity_hints.iter().any(|h| h == "CUPS"));
    assert!(report
        .printer_identity_hints
        .iter()
        .any(|h| h == "HP LaserJet"), "printer-name must surface as an identity hint");

    // Evidence trail is honest and specific.
    assert!(evidence_contains(&report, "GET / → HTTP 200"));
    assert!(evidence_contains(&report, "Server: CUPS/2.4.2"));
    assert!(evidence_contains(&report, "POST /ipp/print"));
    assert!(evidence_contains(&report, "protocol confirmed"));
    assert!(evidence_contains(&report, "printer-name=\"HP LaserJet\""));
    assert!(evidence_contains(&report, "not tested (server did not speak first"));
    assert!(report.service_banner.is_empty(), "server never greeted");
    assert!(!report.raw_snippets.is_empty());

    // SAFETY: only documented read-only probes were written, and the IPP POST
    // was Get-Printer-Attributes (op 0x000B).
    assert_probe_uses_only_safe_writes(&server, true);
}

// ---------------------------------------------------------------------------
// Scenario (2): same server on a non-standard port → STILL ipp (port-agnostic)
// ---------------------------------------------------------------------------

#[test]
fn ipp_signature_is_port_agnostic() {
    let server = spawn_scripted(8, Mode::Cups);
    assert_ne!(server.port, 631);
    assert_ne!(server.port, 80);
    assert_ne!(server.port, 443);
    assert_ne!(server.port, 515);
    assert_ne!(server.port, 9100);

    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);
    assert_eq!(report.protocol, "ipp", "IPP on a random port must still classify");
    assert!(report.is_printer_related);
    assert!(report.confidence >= 85);
    assert!(evidence_contains(&report, "port-agnostic"), "evidence: {:?}", report.evidence);
    assert!(!evidence_contains(&report, "prior: port"), "no port prior applies here");
    assert_eq!(report.endpoint_path.as_deref(), Some("/ipp/print"));
}

// ---------------------------------------------------------------------------
// Scenario (3): silent TCP server → raw-jetdirect-candidate, honest evidence
// ---------------------------------------------------------------------------

#[test]
fn t_content_raw_open_silent_is_port_answered_and_not_printer_related() {
    let server = spawn_scripted(8, Mode::Silent);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "raw-jetdirect-candidate");
    assert_eq!(report.protocol_family, "print");
    // Doc 08 section 0: an open port is not an answer. Nothing identified this
    // channel - the PJL query was asked and answered with silence - so the raw
    // capability flag is not set and the host is not claimed printer-related.
    assert!(
        !report.supports_raw,
        "an open port that said nothing may not set supports_raw"
    );
    assert_eq!(
        report.raw_support_source, None,
        "silence is the absence of a claim, not a claim of absence"
    );
    assert!(!report.is_printer_related);
    assert!(
        (30..=65).contains(&report.confidence),
        "raw candidate is moderate-confidence, got {}",
        report.confidence
    );

    // The evidence must say exactly what was observed, including the weakness.
    assert!(evidence_contains(&report, "no greeting"));
    assert!(evidence_contains(&report, "no response within window"));
    assert!(evidence_contains(&report, "probe bytes tolerated"));
    assert!(evidence_contains(
        &report,
        "op 03 for queue \"lp\" → no reply within the window (silent)"
    ));
    assert!(evidence_contains(
        &report,
        "pjl: @PJL INFO ID → no reply within the window (silent)"
    ));
    assert!(evidence_contains(&report, "weak evidence"));
    assert!(evidence_contains(&report, "POST probe skipped"));
    assert!(evidence_contains(&report, "tls: not tested"));
    assert!(report.printer_identity_hints.is_empty());
    assert!(report.service_banner.is_empty());

    assert_probe_uses_only_safe_writes(&server, false);
}

// ---------------------------------------------------------------------------
// Scenario (4): silent server on 9100 → the port prior boosts confidence and
// decides nothing
// ---------------------------------------------------------------------------

#[test]
fn port_prior_boosts_confidence_and_never_decides_the_verdict() {
    let server = spawn_scripted(8, Mode::SilentOnPort(9100));
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "raw-jetdirect-candidate");
    assert_eq!(report.port, 9100);
    assert!(evidence_contains(&report, "prior:"));
    assert!(evidence_contains(&report, "JetDirect RAW range"));
    assert!(
        report.confidence >= 55,
        "9100 prior must boost the raw candidate above base, got {}",
        report.confidence
    );
    // Doc 08 section 4d: the 9100 prior informs and does not decide. Zero
    // answers means not printer-related, whatever port it answered nothing on.
    assert!(
        !report.is_printer_related,
        "a port number is a prior, not an answer: {:?}",
        report.evidence
    );
}

// ---------------------------------------------------------------------------
// Scenario (5): LPD queue-state server -> lpd evidence, and the bytes we send
// ---------------------------------------------------------------------------

/// Doc 08 section 5: the probe asks for queue state (op 03/04) and never sends
/// op 01, which tells a device to print whatever is already queued.
#[test]
fn t_content_lpd_probe_sends_op_03_or_04_and_never_op_01() {
    let server = spawn_scripted(8, Mode::LpdQueueState);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);
    let received = server.received();
    let lpd_payloads: Vec<&Vec<u8>> = received
        .iter()
        .filter(|payload| !payload.starts_with(b"GET"))
        .collect();

    assert!(!lpd_payloads.is_empty(), "the probe must have asked for the queue state");
    for payload in lpd_payloads {
        assert_ne!(
            payload.first(),
            Some(&0x01u8),
            "op 01 is 'print any waiting jobs', never a probe: {:?}",
            sanitize_for_assert(payload)
        );
        assert!(
            is_lpd_probe(payload),
            "not an RFC 1179 queue-state request: {:?}",
            sanitize_for_assert(payload)
        );
    }

    assert_eq!(report.protocol, "lpd", "evidence: {:?}", report.evidence);
    assert_eq!(report.protocol_family, "print");
    assert!(report.is_printer_related);
    assert!(report.supports_lpd);
    assert!(evidence_contains(&report, "op 03"));
    assert!(evidence_contains(&report, "RFC 1179 6.2 queue state"));
    assert_probe_uses_only_safe_writes(&server, false);
}

/// The same server answering one bare status byte: an answer that said nothing
/// must not become a protocol, however convenient the port number is.
#[test]
fn lpd_bare_status_byte_does_not_classify_as_lpd() {
    let server = spawn_scripted(8, Mode::LpdAckOnly);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_ne!(report.protocol, "lpd", "evidence: {:?}", report.evidence);
    assert!(!report.supports_lpd);
    assert!(evidence_contains(&report, "identifies nothing"));
    assert_probe_uses_only_safe_writes(&server, false);
}

// ---------------------------------------------------------------------------
// Scenario (6): queue-state server on a non-standard port -> lpd, no prior
// ---------------------------------------------------------------------------

#[test]
fn lpd_queue_state_on_a_non_standard_port_classifies_without_the_515_prior() {
    // The server binds an ephemeral port, so this suite runs unprivileged. The 515 prior is a
    // property of the port number, not of a socket: it is asserted where it lives, in
    // src/discovery/adaptive_probe.rs `port_prior_tests`, not by binding the privileged port here.
    let server = spawn_scripted(8, Mode::LpdQueueState);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "lpd", "evidence: {:?}", report.evidence);
    assert!(report.is_printer_related);
    assert!(report.supports_lpd);
    assert!(
        evidence_contains(&report, &format!("none for port {}", server.port)),
        "a non-standard port must record that it carries no prior: {:?}",
        report.evidence
    );
    assert!(
        !evidence_contains(&report, "standard LPD port"),
        "a non-standard port claimed the 515 prior: {:?}",
        report.evidence
    );
    assert_probe_uses_only_safe_writes(&server, false);
}

// Scenario (7): server speaking first with 0x16 0x03 → tls evidence
// ---------------------------------------------------------------------------

#[test]
fn tls_first_server_records_tls_evidence() {
    let server = spawn_scripted(8, Mode::TlsFirst);
    let started = Instant::now();
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);
    let elapsed = started.elapsed();

    assert_eq!(report.protocol, "tls", "evidence: {:?}", report.evidence);
    assert_eq!(report.protocol_family, "web");
    assert!(report.supports_tls);
    assert!(!report.supports_ipp);
    assert!(!report.is_printer_related, "TLS alone is not printer evidence");
    assert!(report.service_banner.starts_with("\\x16\\x03"), "banner: {}", report.service_banner);
    assert!(evidence_contains(&report, "server-first TLS record detected"));
    assert!(evidence_contains(&report, "0x16 0x03"));
    // The rustls attempt outcome must be reported honestly — the scripted
    // server's blob is not a valid TLS flight, so the note says so instead of
    // claiming a completed handshake.
    assert!(
        evidence_contains(&report, "record-layer detection stands"),
        "evidence: {:?}",
        report.evidence
    );
    assert!(evidence_contains(&report, "GET probe skipped"));
    assert!(evidence_contains(&report, "POST probe skipped"));
    // Bounded: no handshake hang.
    assert!(elapsed < Duration::from_secs(4), "TLS attempt must stay inside the budget, took {elapsed:?}");
}

// ---------------------------------------------------------------------------
// Scenario (8): junk text server → unknown, not printer-related, honest trail
// ---------------------------------------------------------------------------

#[test]
fn junk_text_server_is_unknown_and_not_printer_related() {
    let server = spawn_scripted(8, Mode::GreetText);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "unknown");
    assert_eq!(report.protocol_family, "unknown");
    assert!(!report.is_printer_related);
    assert!(report.confidence <= 20);
    assert!(!report.supports_ipp);
    assert!(!report.supports_raw);
    assert!(!report.supports_lpd);
    assert!(!report.supports_tls);

    // Evidence lists what was tried (the honest unknown trail).
    assert!(report.service_banner.contains("WELCOME TO MY SERVICE") || evidence_contains(&report, "WELCOME TO MY SERVICE"));
    assert!(evidence_contains(&report, "non-HTTP reply"));
    assert!(evidence_contains(&report, "POST probe skipped"));
    assert!(evidence_contains(
        &report,
        "bytes that are not an RFC 1179 6.2 message — not LPD"
    ));
    assert!(evidence_contains(&report, "not probed"));
}

// ---------------------------------------------------------------------------
// Scenario (9): JetDirect banner server → identity hints + printer-related
// ---------------------------------------------------------------------------

#[test]
fn jetdirect_banner_server_yields_identity_hints() {
    let server = spawn_scripted(8, Mode::JetDirectBanner);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    // The banner IS printer evidence even though the port stays silent after.
    assert!(report.is_printer_related, "evidence: {:?}", report.evidence);
    assert_eq!(
        report.protocol, "raw-jetdirect-candidate",
        "a vendor-identified banner on a silent print channel is a raw candidate"
    );
    assert!(report.printer_identity_hints.iter().any(|h| h == "HP"), "hints: {:?}", report.printer_identity_hints);
    assert!(report.printer_identity_hints.iter().any(|h| h == "JetDirect"));
    assert!(report.service_banner.contains("HP JetDirect"));
    assert!(evidence_contains(&report, "banner: passive greeting received"));
    // Banner hints lift the raw-candidate base (45) well above the silent case.
    assert!(
        report.confidence >= 55,
        "vendor banner must boost the silent-port classification, got {}",
        report.confidence
    );
}

// ---------------------------------------------------------------------------
// Scenario (10): sleeping server → probe returns within timeout budget
// ---------------------------------------------------------------------------

#[test]
fn sleeping_server_returns_within_timeout_budget() {
    let server = spawn_scripted(4, Mode::Sleep(4000));
    let timeout_ms = 1200;
    let started = Instant::now();
    let report = adaptive_probe("127.0.0.1", server.port as i32, timeout_ms);
    let elapsed = started.elapsed();

    // timeout + grace(600) + assertion slack — but NEVER a hang.
    assert!(
        elapsed <= Duration::from_millis(timeout_ms as u64 + 600 + 600),
        "probe must respect the timeout budget, took {elapsed:?}"
    );
    // Everything looked silent → honest raw candidate (server accepted, then
    // ignored the probe bytes).
    assert_eq!(report.protocol, "raw-jetdirect-candidate");
    assert!(evidence_contains(&report, "no greeting"));
    assert!(evidence_contains(&report, "no response within window"));
    assert!(!report.is_printer_related, "ephemeral port, no hints: not claimed printer-related");
}

// ---------------------------------------------------------------------------
// Scenario (11): IPP client-error body proves the protocol, not the printer
// ---------------------------------------------------------------------------

#[test]
fn ipp_error_status_proves_the_protocol_and_not_the_printer() {
    let server = spawn_scripted(8, Mode::CupsIppError);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "ipp", "an IPP error response still proves IPP speaks");
    assert!(report.supports_ipp);
    assert!(evidence_contains(&report, "IPP error status 0x040B"));
    // Doc 08: the device refused the question, so it described nothing, and an
    // answer that does not identify may not carry a device into adoption.
    assert!(
        !report.is_printer_related,
        "a client-error status is not an identification: {:?}",
        report.evidence
    );
    assert!(evidence_contains(&report, "does not identify"));
    assert_eq!(report.endpoint_path.as_deref(), Some("/ipp/print"));
}

// ---------------------------------------------------------------------------
// Doc 08 section 3: a PJL INFO ID reply identifies a raw channel
// ---------------------------------------------------------------------------

#[test]
fn t_content_pjl_info_id_reply_identifies_a_raw_channel() {
    let server = spawn_scripted(8, Mode::PjlInfoId);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(
        report.protocol, "raw-jetdirect-candidate",
        "evidence: {:?}",
        report.evidence
    );
    assert!(
        report.is_printer_related,
        "the device stated its own model: {:?}",
        report.evidence
    );
    assert!(
        report.supports_raw,
        "an INFO ID reply is an answer about the channel, so the flag may be set"
    );
    assert!(
        report.supports_pjl,
        "a parsed INFO ID reply is the only thing that may set supports_pjl"
    );
    assert_eq!(
        report.raw_support_source,
        Some(adaptive_probe::RawSupportSource::PjlInfoReply),
        "the raw claim must record that an answer produced it"
    );
    assert!(evidence_contains(&report, "HP LaserJet 4250"));
    assert!(
        report
            .printer_identity_hints
            .iter()
            .any(|hint| hint.contains("HP LaserJet 4250")),
        "the stated model is an identity hint: {:?}",
        report.printer_identity_hints
    );
    assert_probe_uses_only_safe_writes(&server, false);
}

// ---------------------------------------------------------------------------
// Doc 08 section 3: a page naming a vendor is a signal and not a printer
// ---------------------------------------------------------------------------

/// The Rust half of the label rule. A vendor token in a page may add weight to
/// a fresh scan; it may not make the host printer-related, and it may never
/// clear a not-a-printer label. The label itself lives in the verification
/// path, which is not in this tree yet (doc 12 step 1's Kotlin half), so what
/// this test pins is that the probe hands the verdict nothing identifying.
#[test]
fn t_content_http_vendor_token_never_clears_a_not_a_printer_label() {
    let server = spawn_scripted(8, Mode::VendorWebPage);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);

    assert_eq!(report.protocol, "http", "evidence: {:?}", report.evidence);
    assert!(
        !report.is_printer_related,
        "a page naming HP LaserJet is a router page as often as a printer: {:?}",
        report.evidence
    );
    assert!(!report.supports_ipp);
    assert!(!report.supports_raw);
    assert!(!report.supports_lpd);
    assert!(!report.supports_pjl);
}

// ---------------------------------------------------------------------------
// Scenario (12): closed port → honest closed report
// ---------------------------------------------------------------------------

#[test]
fn closed_port_reports_honest_closed() {
    // A fixed port BELOW the Windows ephemeral range (49152+): parallel tests
    // binding :0 can never be assigned it, so the race that made the
    // ephemeral variant flaky (another test's server grabbing the just-freed
    // port) is gone.
    const CLOSED_TEST_PORT: u16 = 45666;
    let occupied = TcpStream::connect_timeout(
        &"127.0.0.1:45666".parse::<SocketAddr>().expect("addr"),
        Duration::from_millis(300),
    );
    assert!(
        occupied.is_err(),
        "port 45666 is occupied on this machine — pick another closed-test port"
    );

    let report = adaptive_probe("127.0.0.1", CLOSED_TEST_PORT as i32, 1000);

    // The engine honestly distinguishes what it can observe: ConnectionRefused
    // → "closed"; a connect timeout (which a silently-filtering host also
    // produces — this box drops RSTs for unbound loopback ports) →
    // "unreachable". Both are non-printer verdicts with zero confidence.
    assert!(
        report.protocol == "closed" || report.protocol == "unreachable",
        "evidence: {:?}",
        report.evidence
    );
    assert_eq!(report.protocol_family, "unreachable");
    assert!(!report.is_printer_related);
    assert_eq!(report.confidence, 0);
    assert!(
        evidence_contains(&report, "refused") || evidence_contains(&report, "timed out"),
        "evidence: {:?}",
        report.evidence
    );
    assert!(!report.supports_ipp);
}

// ---------------------------------------------------------------------------
// Scenario (13): adaptive_probe_many — mixed ports, dedup, bounded concurrency
// ---------------------------------------------------------------------------

#[test]
fn probe_many_handles_mixed_ports_and_dedups() {
    let cups = spawn_scripted(8, Mode::Cups);
    let silent = spawn_scripted(8, Mode::Silent);
    let greet = spawn_scripted(8, Mode::GreetText);

    let started = Instant::now();
    let reports = adaptive_probe_many(
        "127.0.0.1",
        &[
            cups.port as i32,
            silent.port as i32,
            greet.port as i32,
            cups.port as i32, // duplicate — must be dropped
            0,                // invalid — dropped
            -7,               // invalid — dropped
            70_000,           // invalid — dropped
        ],
        1500,
    );
    let elapsed = started.elapsed();

    assert_eq!(reports.len(), 3, "dedup + validity filter");
    assert_eq!(reports[0].port, cups.port);
    assert_eq!(reports[0].protocol, "ipp");
    assert_eq!(reports[1].port, silent.port);
    assert_eq!(reports[1].protocol, "raw-jetdirect-candidate");
    assert_eq!(reports[2].port, greet.port);
    assert_eq!(reports[2].protocol, "unknown");
    // 3 probes share the budget across up to 8 workers: must be far below
    // the sequential worst case.
    assert!(elapsed < Duration::from_millis(5000), "took {elapsed:?}");
}

// ---------------------------------------------------------------------------
// Scenario (14): empty port list and single-port list
// ---------------------------------------------------------------------------

#[test]
fn probe_many_empty_and_single() {
    assert!(adaptive_probe_many("127.0.0.1", &[], 500).is_empty());
    let silent = spawn_scripted(8, Mode::Silent);
    let reports = adaptive_probe_many("127.0.0.1", &[silent.port as i32], 1500);
    assert_eq!(reports.len(), 1);
    assert_eq!(reports[0].protocol, "raw-jetdirect-candidate");
}

// ---------------------------------------------------------------------------
// Scenario (15): serialization contract — camelCase JSON for the JNI bridge
// ---------------------------------------------------------------------------

#[test]
fn report_serialization_is_camel_case_json() {
    let server = spawn_scripted(8, Mode::Cups);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);
    let json = serde_json::to_string(&report).expect("ProbeReport must serialize");

    for field in [
        "\"protocol\"",
        "\"protocolFamily\"",
        "\"isPrinterRelated\"",
        "\"confidence\"",
        "\"evidence\"",
        "\"serviceBanner\"",
        "\"printerIdentityHints\"",
        "\"endpointPath\"",
        "\"supportsIpp\"",
        "\"supportsRaw\"",
        "\"rawSupportSource\"",
        "\"supportsLpd\"",
        "\"supportsPjl\"",
        "\"supportsTls\"",
        "\"supportsEscl\"",
        "\"esclPath\"",
        "\"slpAnswered\"",
        "\"rawSnippets\"",
    ] {
        assert!(json.contains(field), "missing {field} in {json}");
    }
    assert!(json.contains("\"supportsIpp\":true"));
    assert!(json.contains("\"isPrinterRelated\":true"));
}

// ---------------------------------------------------------------------------
// Scenario (16): eSCL / AirScan (§51.12) — a scanner is claimed only when the
// device actually answered with an eSCL document
// ---------------------------------------------------------------------------

#[test]
fn escl_capabilities_confirm_a_scanner_and_only_gets_are_written() {
    let server = spawn_scripted(12, Mode::EsclMfp);
    // 6000 ms: this scripted server is single-threaded and settles on every connection, so the
    // earlier probe stages use up a 1500 ms budget before the eSCL GETs are reached.
    let report = adaptive_probe("127.0.0.1", server.port as i32, 6000);

    assert!(
        report.supports_escl,
        "an eSCL document must set the flag: {:?}",
        report.evidence
    );
    assert_eq!(
        report.escl_path.as_deref(),
        Some("/eSCL/ScannerCapabilities"),
        "the path that answered is the path reported"
    );
    assert!(evidence_contains(
        &report,
        "escl: GET /eSCL/ScannerCapabilities"
    ));
    assert!(report.is_printer_related, "an eSCL answer is printer-family evidence");
    // The GET / before it returned HTTP, so the engine also sent its documented
    // Get-Printer-Attributes POST; that is allowed and checked inside the helper.
    assert_probe_uses_only_safe_writes(&server, true);
}

#[test]
fn a_host_that_answers_html_instead_of_escl_does_not_claim_a_scanner() {
    // §51.12/§16: the CUPS server answers 200 HTML to every GET, including both eSCL
    // paths. A 200 is not a scanner; only an eSCL document is.
    let server = spawn_scripted(12, Mode::Cups);
    // 6000 ms so the eSCL GETs are really sent (a 1500 ms budget runs out first on this
    // single-threaded server, and the probe then correctly says "not probed").
    let report = adaptive_probe("127.0.0.1", server.port as i32, 6000);

    assert!(!report.supports_escl, "no eSCL document answered, so no scanner");
    assert!(report.escl_path.is_none());
    assert!(evidence_contains(&report, "escl: no eSCL endpoint answered"));
    assert_probe_uses_only_safe_writes(&server, true);
}

#[test]
fn a_port_without_http_evidence_is_never_asked_for_a_scanner() {
    let server = spawn_scripted(8, Mode::Silent);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 800);

    assert!(!report.supports_escl);
    assert!(evidence_contains(
        &report,
        "escl: probe skipped (no HTTP-layer evidence on this port)"
    ));
    for received in server.received() {
        assert!(
            !received.starts_with(b"GET /eSCL/"),
            "an eSCL path must never reach a channel that did not prove HTTP"
        );
    }
}

// ---------------------------------------------------------------------------
// Scenario (17): SLP on UDP 427 (§51.5) — one datagram, one bounded reply, and
// only a real SLPv2 reply counts as an answer
// ---------------------------------------------------------------------------

#[test]
fn slp_service_request_is_answered_by_a_real_slpv2_reply() {
    use std::net::UdpSocket;
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind udp");
    let port = socket.local_addr().expect("local_addr").port();
    let seen: Arc<Mutex<Vec<Vec<u8>>>> = Arc::new(Mutex::new(Vec::new()));
    let seen_for_thread = Arc::clone(&seen);
    std::thread::spawn(move || {
        let mut buf = [0u8; 1400];
        if let Ok((n, peer)) = socket.recv_from(&mut buf) {
            seen_for_thread.lock().unwrap().push(buf[..n].to_vec());
            // SLPv2 Service Reply: version 2, function 7, empty body.
            let _ = socket.send_to(&[2u8, 7, 0, 0, 0], peer);
        }
    });

    assert!(adaptive_probe::slp_probe_on("127.0.0.1", port as i32, 600));

    let requests = seen.lock().unwrap().clone();
    assert_eq!(requests.len(), 1, "one datagram, never a retransmission storm");
    let request = &requests[0];
    assert_eq!(request[0], 2, "SLPv2");
    assert_eq!(request[1], 1, "service request");
    assert!(
        find_sub(request, b"service:printer").is_some(),
        "asks for the printer service type"
    );
}

#[test]
fn a_non_slp_datagram_is_not_an_slp_answer() {
    use std::net::UdpSocket;
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind udp");
    let port = socket.local_addr().expect("local_addr").port();
    std::thread::spawn(move || {
        let mut buf = [0u8; 1400];
        if let Ok((_n, peer)) = socket.recv_from(&mut buf) {
            let _ = socket.send_to(b"HTTP/1.1 200 OK\r\n\r\n", peer);
        }
    });
    assert!(
        !adaptive_probe::slp_probe_on("127.0.0.1", port as i32, 600),
        "a stray datagram is not an SLPv2 reply"
    );
}

#[test]
fn a_silent_udp_port_is_not_an_slp_answer_and_does_not_hang() {
    use std::net::UdpSocket;
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind udp");
    let port = socket.local_addr().expect("local_addr").port();
    let started = Instant::now();
    assert!(!adaptive_probe::slp_probe_on("127.0.0.1", port as i32, 300));
    assert!(
        started.elapsed() < Duration::from_secs(3),
        "the wait is bounded by the timeout, not by the socket"
    );
    drop(socket);
}

#[test]
fn escl_never_claims_no_answer_when_the_time_budget_stopped_the_asking() {
    // A tight budget on a slow, single-threaded server. If the eSCL GETs were never sent,
    // the evidence must not say the device "did not answer": that reads as "no scanner".
    let server = spawn_scripted(12, Mode::EsclMfp);
    let report = adaptive_probe("127.0.0.1", server.port as i32, 1500);
    let asked = server
        .log
        .lock()
        .unwrap()
        .iter()
        .any(|req| req.starts_with(b"GET /eSCL/"));
    if !asked {
        assert!(
            !evidence_contains(&report, "escl: no eSCL endpoint answered"),
            "eSCL was never asked, yet the evidence says it did not answer: {:?}",
            report.evidence
        );
        assert!(
            evidence_contains(&report, "escl: not probed"),
            "an unasked eSCL probe must say it was not probed: {:?}",
            report.evidence
        );
    }
}

// ---------------------------------------------------------------------------
// The GET stage's half-window cap, and the stage it exists for
// ---------------------------------------------------------------------------

/// A channel that is silent on connect and silent to the GET, closes at once on an RFC 1179 op 03
/// request, and answers a read-only PJL INFO ID query. That is the shape of a raw print channel: it
/// says nothing to HTTP, nothing to LPD, and everything to PJL.
fn spawn_pjl_after_slow_get() -> u16 {
    let listener = bind_listener("127.0.0.1:0");
    let port = listener.local_addr().expect("local_addr").port();
    std::thread::spawn(move || {
        for _ in 0..8 {
            let (mut stream, _peer) = match listener.accept() {
                Ok(accepted) => accepted,
                Err(_) => break,
            };
            let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
            let mut buf = [0u8; 512];
            let n = stream.read(&mut buf).unwrap_or(0);
            if n == 0 {
                // The passive banner connection: no bytes were sent, the probe gave up and dropped it.
                continue;
            }
            let bytes = &buf[..n];
            if bytes.starts_with(b"GET ") {
                // Silent for the GET stage's whole window. The probe drops the connection when it
                // gives up, and that is what this read waits for: the stage must spend its window,
                // not be told the server hung up (Eof is a different answer from Silence).
                let mut sink = [0u8; 64];
                let _ = stream.read(&mut sink);
                continue;
            }
            if bytes[0] == 0x04 {
                // RFC 1179 op 03: close at once. The LPD stage ends on an empty reply instead of
                // spending its own window, so the budget the test is about is the GET stage's.
                continue;
            }
            if bytes.windows(b"@PJL INFO ID".len()).any(|window| window == b"@PJL INFO ID") {
                let _ = stream.write_all(b"@PJL INFO ID\r\nHP LaserJet 4000\r\n");
                let _ = stream.flush();
                std::thread::sleep(Duration::from_millis(20));
            }
        }
    });
    port
}

/// The claim the half-window cap was added for, and the one the patch was for: after the GET stage
/// has spent its half of the budget on a silent channel, the PJL stage still runs and still asks.
///
/// The numbers, so this test cannot pass for the wrong reason. Timeout 100ms gives a budget of
/// 100 + BUDGET_GRACE(600) = 700ms, and the passive banner window takes the first 350ms of it.
/// Before the cap the GET window was min(remaining, max(timeout, 400)) = the whole 350ms that was
/// left, so stage 6 found the budget gone and wrote "pjl: INFO ID probe skipped (time budget
/// exhausted)". With the cap the GET takes min(remaining, 400, remaining/2) = 175ms and leaves the
/// same again, which is where the PJL query goes out. The stage-6 skip line is asserted absent, so a
/// PJL stage that did not run cannot pass this by finding nothing.
#[test]
fn pjl_is_still_asked_after_the_get_stage_spends_its_half_of_the_budget() {
    let port = spawn_pjl_after_slow_get();
    let started = Instant::now();
    let report = adaptive_probe("127.0.0.1", port as i32, 100);
    let evidence = report.evidence.join("\n");

    // The GET stage ran and got silence, so this channel was judged raw-open and stage 6 applies.
    assert!(
        !evidence.contains("http: GET / → HTTP"),
        "the GET stage must not have produced a view on a silent channel: {evidence}"
    );
    // The stage was reached, not skipped: this is the line that used to appear instead of a query.
    assert!(
        !evidence.contains("pjl: INFO ID probe skipped"),
        "the PJL stage was skipped for want of budget, which is the defect the cap removes: {evidence}"
    );
    assert!(
        evidence.contains("pjl: @PJL INFO ID → \"HP LaserJet 4000\""),
        "the PJL stage did not get its reply: {evidence}"
    );
    assert!(
        report.supports_pjl,
        "a device that stated its model must set supports_pjl: {evidence}"
    );
    assert!(
        started.elapsed() < Duration::from_secs(2),
        "the probe overran its budget: {:?}",
        started.elapsed()
    );
}

// ---------------------------------------------------------------------------
// §51.18: verification may send only queries that produce no printing
// ---------------------------------------------------------------------------

/// The kind of a write the engine is allowed to make during verification, named.
///
/// The row's sentence is «يُسمح فقط بالاستعلامات التي لا تُنتج طباعة» - only queries that produce
/// no printing are allowed - and its colon list names four: IPP property reads, SNMP reads, HTTP
/// read requests, certificate reads. The ladder sends three more writes that produce no printing
/// and are not named there: the LPD queue-state probe (RFC 1179 op 03), the read-only PJL INFO ID
/// query, and the SLPv2 service request. The rule is the heading, the list is illustrative, and
/// they are therefore allowed - but each is labelled as outside the list so a later reader can see
/// the difference instead of assuming the four are exhaustive. Trimming the ladder to exactly four
/// would be a change to the ladder and its own row, not a change here.
///
/// A certificate read is not a write: it is the bounded TLS handshake in stage 2, which happens only
/// when the server spoke first.
fn probe_write_kind(bytes: &[u8]) -> Option<&'static str> {
    if bytes.starts_with(b"GET /") {
        return Some("http read");
    }
    if bytes.starts_with(b"POST ") {
        let position = find_sub(bytes, b"\r\n\r\n")?;
        let body = &bytes[position + 4..];
        if body.len() >= 4 && body[0] == 0x01 && body[1] == 0x01 {
            if u16::from_be_bytes([body[2], body[3]]) == 0x000B {
                return Some("ipp property read");
            }
        }
        return None;
    }
    if is_lpd_probe(bytes) {
        return Some("lpd queue state (read-only, outside the enumerated list)");
    }
    if is_pjl_info_id_probe(bytes) {
        return Some("pjl info id (read-only, outside the enumerated list)");
    }
    None
}

/// Catches: any write during verification that is not a read, and any read whose kind is not one
/// the row allows. Every captured byte is classified; an unclassified write fails with its bytes.
/// The PJL INFO ID write is captured by the PJL scenarios (its own test asserts the UEL/INFO ID
/// shape), the SLPv2 request by `slp_service_request_is_a_well_formed_read_only_service_request`,
/// and the SNMP read is `snmp.rs`'s GetRequest (op 0xA0) - none of the three travels over the TCP
/// port this test captures.
#[test]
fn s51_18_every_write_during_verification_is_a_read_and_its_kind_is_named() {
    let cups = spawn_scripted(12, Mode::Cups);
    let _ = adaptive_probe("127.0.0.1", cups.port as i32, 4000);
    let lpd = spawn_scripted(8, Mode::LpdQueueState);
    let _ = adaptive_probe("127.0.0.1", lpd.port as i32, 1500);

    let mut kinds: Vec<&'static str> = Vec::new();
    for server in [&cups, &lpd] {
        for write in server.received() {
            if write.is_empty() {
                continue;
            }
            let kind = probe_write_kind(&write);
            assert!(
                kind.is_some(),
                "a write that is not one of the permitted reads: {:?}",
                sanitize_for_assert(&write)
            );
            kinds.push(kind.expect("checked"));
        }
    }
    kinds.sort_unstable();
    kinds.dedup();

    assert!(
        kinds.contains(&"http read"),
        "the HTTP read stage must be exercised: {kinds:?}"
    );
    assert!(
        kinds.contains(&"ipp property read"),
        "the IPP property read must be exercised: {kinds:?}"
    );
    assert!(
        kinds.iter().any(|kind| kind.starts_with("lpd queue state")),
        "the LPD queue-state read must be exercised: {kinds:?}"
    );
    assert!(
        !kinds.iter().any(|kind| kind.contains("print")),
        "no kind may be a print: {kinds:?}"
    );
}
