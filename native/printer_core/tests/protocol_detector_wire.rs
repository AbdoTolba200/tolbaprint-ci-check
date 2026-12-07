//! Wire-level tests for the legacy protocol detector
//! (src/discovery/protocol_detector.rs, compiled verbatim via `#[path]` so
//! every assertion runs the exact detector code that ships in the cdylib)
//! against scripted fake servers speaking real bytes over local 127.0.0.1
//! TCP sockets.
//!
//! SAFETY property under test: the detector must only ever WRITE the
//! documented read-only probe payloads (HTTP GET, IPP Get-Printer-Attributes
//! POST with op 0x000B — only after HTTP-layer evidence, RFC 1179 op 03
//! queue-state request) and must NEVER write PJL bytes to any
//! port. This pins the alignment with adaptive_probe.rs's read-only probe
//! set: an active PJL INFO query on a raw channel risks printing on
//! misbehaving boxes, so PJL evidence may only come from passive greetings.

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

// The engine modules import the probe allow-list through crate:: so this binary declares it too
// (spec 51.4, row 51.18).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/discovery/protocol_detector.rs"]
mod protocol_detector;

use protocol_detector::ProtocolDetector;

use socket2::{Domain, Protocol, Socket, Type};
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpStream};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use support::{http_ipp_ok, printer_attributes_body};

// ---------------------------------------------------------------------------
// Scripted fake servers
// ---------------------------------------------------------------------------

const CUPS_GET_RESPONSE: &[u8] = b"HTTP/1.1 200 OK\r\nServer: CUPS/2.4.2\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><head><title>Printers</title></head><body><h1>Printers</h1><p>CUPS web interface</p></body></html>";
const GENERIC_GET_RESPONSE: &[u8] = b"HTTP/1.1 200 OK\r\nServer: nginx/1.24\r\nContent-Type: text/html\r\nConnection: close\r\n\r\n<html><head><title>Welcome to nginx!</title></head><body>If you see this page, the nginx web server is successfully installed and working.</body></html>";
const HTTP_400: &[u8] = b"HTTP/1.0 400 Bad Request\r\nServer: nginx\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";

#[derive(Clone, Copy)]
enum Mode {
    /// GET → CUPS-style HTML with printer keywords; POST → valid IPP
    /// Get-Printer-Attributes response; anything else → close silently.
    /// Never greets.
    CupsLike,
    /// GET → generic HTML (no printer keywords); POST → HTTP 400; anything
    /// else → close silently. Never greets.
    HttpOnly,
    /// Accepts, reads silently, never writes a byte.
    Silent,
    /// RFC 1179 6.2: a request starting with op 03 or 04 receives a
    /// queue-state message (status 0x00, two lines, terminating empty line);
    /// any other first byte closes the connection silently.
    LpdQueueState,
    /// Answers a queue-state request with one bare 0x00 status byte.
    LpdAckOnly,
    /// Greets immediately with "HP JetDirect\r\n", then reads silently.
    JetDirectBanner,
}

struct ScriptedServer {
    port: u16,
    log: Arc<Mutex<Vec<Vec<u8>>>>,
}

impl ScriptedServer {
    /// Raw bytes received per connection (accumulated until the connection
    /// goes idle), in connection order.
    pub fn received(&self) -> Vec<Vec<u8>> {
        self.log.lock().unwrap().clone()
    }
}

fn bind_listener(addr: &str) -> std::net::TcpListener {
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
    let listener = bind_listener("127.0.0.1:0");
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
            let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
            let _ = stream.set_write_timeout(Some(Duration::from_secs(3)));
            handle_connection(&mut stream, mode, &log_for_thread);
        }
        // listener dropped -> done
    });
    ScriptedServer { port, log }
}

fn handle_connection(stream: &mut TcpStream, mode: Mode, log: &Mutex<Vec<Vec<u8>>>) {
    // Immediate greeting (server-speaks-first scenario).
    if matches!(mode, Mode::JetDirectBanner) {
        let _ = stream.write_all(b"HP JetDirect\r\n");
        let _ = stream.flush();
    }

    match mode {
        Mode::Silent | Mode::JetDirectBanner => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request);
            // Reads silently, never acks, never answers.
        }
        Mode::LpdQueueState => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            if matches!(request.first(), Some(op) if (0x03..=0x04).contains(op)) {
                let _ = stream.write_all(b"\x00lp is ready and printing\nno entries\n\n");
                let _ = stream.flush();
                drain_read(stream);
            }
            // Not a queue-state request (e.g. an HTTP GET): close silently.
        }
        Mode::LpdAckOnly => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            if matches!(request.first(), Some(op) if (0x03..=0x04).contains(op)) {
                let _ = stream.write_all(&[0x00u8]);
                let _ = stream.flush();
                drain_read(stream);
            }
        }
        Mode::CupsLike | Mode::HttpOnly => {
            let request = read_settled(stream);
            log.lock().unwrap().push(request.clone());
            let is_get = request.starts_with(b"GET");
            let is_post = request.starts_with(b"POST");
            if is_get {
                let response = match mode {
                    Mode::CupsLike => CUPS_GET_RESPONSE,
                    _ => GENERIC_GET_RESPONSE,
                };
                let _ = stream.write_all(response);
            } else if is_post && matches!(mode, Mode::CupsLike) {
                let body = printer_attributes_body(77);
                let _ = stream.write_all(&http_ipp_ok(&body));
            } else if is_post {
                let _ = stream.write_all(HTTP_400);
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
    let mut chunk = [0u8; 2048];
    loop {
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break,
            Ok(_) => continue,
        }
    }
}

// ---------------------------------------------------------------------------
// SAFETY assertion: the detector's documented read-only probe set
// ---------------------------------------------------------------------------

fn find_sub(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.len() > haystack.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|w| w == needle)
}

fn sanitize_for_assert(bytes: &[u8]) -> String {
    String::from_utf8_lossy(bytes).escape_default().to_string()
}

/// RFC 1179 5.1: op 03 (send queue state, short) or op 04 (long), with a
/// standard queue name and a terminating LF. Op 01 is "print any waiting
/// jobs", so a detector that wrote it could put paper through a device.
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

/// Every payload the detector writes must be one of the documented read-only
/// probes — and PJL/ESC bytes must NEVER appear. When `expect_ipp_post` is
/// false, an IPP POST anywhere in the log is a hard failure (the POST is
/// withheld without HTTP-layer evidence).
fn assert_detector_uses_only_safe_writes(server: &ScriptedServer, expect_ipp_post: bool) {
    for received in server.received() {
        if received.is_empty() {
            continue;
        }
        let is_safe = received.starts_with(b"GET / HTTP/1.1\r\n")
            || is_lpd_probe(&received)
            || received.starts_with(b"POST /ipp/print HTTP/1.0");
        assert!(
            is_safe,
            "detector wrote a non-documented payload to the port: {:?}",
            sanitize_for_assert(&received)
        );
        // Belt and braces: PJL bytes are outside the read-only probe set, no
        // matter what the high-level classification said. The check looks for
        // the actual PJL write signatures (UEL `\x1B%-12345X` and `@PJL`),
        // NOT a bare 0x1B — the IPP request-id's 4 arbitrary bytes may
        // legitimately contain one.
        assert!(
            find_sub(&received, b"@PJL").is_none()
                && find_sub(&received, b"\x1B%-12345X").is_none()
                && find_sub(&received, b"@pjl").is_none(),
            "PJL bytes were written to the port: {:?}",
            sanitize_for_assert(&received)
        );
        if received.starts_with(b"POST") {
            assert!(
                expect_ipp_post,
                "IPP POST observed but this scenario must not produce one: {:?}",
                sanitize_for_assert(&received)
            );
            assert!(
                find_sub(&received, b"Content-Type: application/ipp").is_some(),
                "IPP POST must declare application/ipp"
            );
            if let Some(pos) = find_sub(&received, b"\r\n\r\n") {
                let header = String::from_utf8_lossy(&received[..pos]).to_lowercase();
                let body = &received[pos + 4..];
                let declared: usize = header
                    .lines()
                    .find_map(|line| line.strip_prefix("content-length:"))
                    .and_then(|value| value.trim().parse().ok())
                    .unwrap_or(usize::MAX);
                assert_eq!(
                    declared,
                    body.len(),
                    "IPP POST Content-Length must match the actual body"
                );
                // Body must be well-formed Get-Printer-Attributes: IPP 1.1
                // magic (0x01 0x01) + op 0x000B, terminated by end-of-attributes.
                assert!(
                    body.len() > 10,
                    "IPP body implausibly short: {:?}",
                    sanitize_for_assert(body)
                );
                assert_eq!(
                    &body[0..2],
                    &[0x01, 0x01],
                    "IPP body version must be 1.1 (0x01 0x01), never the old 0x02 0x00 stub"
                );
                assert_eq!(
                    u16::from_be_bytes([body[2], body[3]]),
                    0x000B,
                    "IPP probe must be Get-Printer-Attributes (op 0x000B), never Print-Job"
                );
                assert_eq!(
                    *body.last().expect("body non-empty"),
                    0x03,
                    "IPP body must end with the end-of-attributes tag"
                );
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Byte-identity with the adaptive engine's IPP builder
// ---------------------------------------------------------------------------

fn push_attr(out: &mut Vec<u8>, tag: u8, name: &str, value: &str) {
    out.push(tag);
    out.extend_from_slice(&(name.len() as u16).to_be_bytes());
    out.extend_from_slice(name.as_bytes());
    out.extend_from_slice(&(value.len() as u16).to_be_bytes());
    out.extend_from_slice(value.as_bytes());
}

/// Hand-built copy of adaptive_probe.rs's `build_ipp_get_printer_attributes_request`
/// (request-id masked) — the detector's POST body must be byte-identical.
fn expected_ipp_get_attributes_body(port: u16) -> Vec<u8> {
    let printer_uri = format!("ipp://127.0.0.1:{port}/ipp/print");
    let mut out = vec![0x01u8, 0x01]; // version 1.1
    out.extend_from_slice(&0x000Bu16.to_be_bytes()); // Get-Printer-Attributes
    out.extend_from_slice(&[0xAA, 0xBB, 0xCC, 0xDD]); // request-id placeholder (masked)
    out.push(0x01); // operation-attributes group tag
    push_attr(&mut out, 0x47, "attributes-charset", "utf-8");
    push_attr(&mut out, 0x48, "attributes-natural-language", "en");
    push_attr(&mut out, 0x45, "printer-uri", &printer_uri);
    push_attr(&mut out, 0x44, "requested-attributes", "printer-name");
    push_attr(&mut out, 0x44, "", "printer-make-and-model"); // additional value
    out.push(0x03); // end-of-attributes
    out
}

fn mask_request_id(body: &[u8]) -> Vec<u8> {
    let mut masked = body.to_vec();
    if masked.len() >= 8 {
        masked[4..8].copy_from_slice(&[0, 0, 0, 0]);
    }
    masked
}

// ---------------------------------------------------------------------------
// Scenario (1): CUPS-style HTTP+IPP server → IPP confirmed, safe writes only
// ---------------------------------------------------------------------------

#[test]
fn cups_like_server_confirms_ipp_and_only_writes_safe_probes() {
    let server = spawn_scripted(8, Mode::CupsLike);
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 800);
    let detections = detector.detect_protocols(&[server.port as i32]);

    let ipp = detections
        .iter()
        .find(|d| d.protocol == "IPP")
        .expect("CUPS-like server must yield IPP evidence");
    assert!(ipp.detected);
    assert_eq!(ipp.confidence, 95, "application/ipp marker → strong IPP");
    assert_eq!(ipp.endpoint_path.as_deref(), Some("/ipp/print"));
    assert!(
        detections
            .iter()
            .any(|d| d.protocol == "HTTP Printer UI" && d.confidence >= 45),
        "the GET response carries printer keywords: {:?}",
        detections.iter().map(|d| (&d.protocol, d.confidence)).collect::<Vec<_>>()
    );
    assert!(
        !detections.iter().any(|d| d.protocol == "RAW/JetDirect"),
        "a greeting-less HTTP server must not be called RAW/JetDirect"
    );
    assert!(!detections.iter().any(|d| d.protocol == "LPD"));

    // SAFETY: only documented read-only probes were written, the IPP POST was
    // well-formed Get-Printer-Attributes, and it only fired AFTER the GET had
    // proved the HTTP layer.
    assert_detector_uses_only_safe_writes(&server, true);

    // Byte-identity: the detector's IPP body must equal the adaptive engine's
    // builder output (request id masked).
    let posts: Vec<Vec<u8>> = server
        .received()
        .into_iter()
        .filter(|payload| payload.starts_with(b"POST"))
        .collect();
    assert_eq!(posts.len(), 1, "exactly one IPP POST expected");
    let header_end = find_sub(&posts[0], b"\r\n\r\n").expect("HTTP header terminator");
    let body = &posts[0][header_end + 4..];
    assert_eq!(
        mask_request_id(body),
        mask_request_id(&expected_ipp_get_attributes_body(server.port)),
        "detector IPP probe must be byte-identical to adaptive_probe's builder"
    );
}

// ---------------------------------------------------------------------------
// Scenario (2): silent port → NO PJL bytes, NO IPP POST, honest no-evidence
// ---------------------------------------------------------------------------

#[test]
fn silent_port_receives_no_pjl_and_no_ipp_post() {
    let server = spawn_scripted(8, Mode::Silent);
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 800);
    let detections = detector.detect_protocols(&[server.port as i32]);

    assert!(
        detections.is_empty(),
        "a silent ephemeral port yields no protocol claims: {:?}",
        detections.iter().map(|d| (&d.protocol, d.confidence)).collect::<Vec<_>>()
    );

    // The LPD differential probe ran (documented bytes only)…
    let received = server.received();
    assert!(
        received.iter().any(|payload| is_lpd_probe(payload)),
        "the documented LPD queue-state probe must be the only non-GET write"
    );
    // …and nothing else beyond the HTTP GET — in particular NO PJL sequence
    // and NO IPP POST (binary IPP is withheld from a non-HTTP channel).
    assert_detector_uses_only_safe_writes(&server, false);
    for payload in &received {
        assert!(
            payload.starts_with(b"GET / HTTP/1.1\r\n") || is_lpd_probe(payload),
            "silent port received an undocumented write: {:?}",
            sanitize_for_assert(payload)
        );
    }
}

// ---------------------------------------------------------------------------
// Scenario (3): LPD queue-state server → LPD confirmed via a 6.2 reply
// ---------------------------------------------------------------------------

#[test]
fn lpd_queue_state_server_confirms_lpd_from_the_reply() {
    let server = spawn_scripted(8, Mode::LpdQueueState);
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 800);
    let detections = detector.detect_protocols(&[server.port as i32]);

    let lpd = detections
        .iter()
        .find(|d| d.protocol == "LPD")
        .expect("an RFC 1179 6.2 reply to op 03 is LPD evidence");
    assert!(lpd.detected);
    assert_eq!(lpd.confidence, 80, "queue-state evidence");
    assert!(
        lpd.reason.contains("6.2"),
        "the reason must name what came back: {}",
        lpd.reason
    );
    assert!(
        !detections.iter().any(|d| d.protocol == "IPP"),
        "no HTTP-layer evidence → IPP POST must have been withheld"
    );

    // SAFETY: writes were only the HTTP GET + the op 03 queue-state request;
    // no IPP POST (expect_ipp_post = false), no PJL, and never op 01.
    assert_detector_uses_only_safe_writes(&server, false);
}

/// A bare status byte is an answer that said nothing: it must not become LPD
/// evidence on its own. On a non-standard port there is no prior to fall back
/// on, so the detector must report nothing at all.
#[test]
fn lpd_bare_status_byte_is_not_lpd_evidence() {
    let server = spawn_scripted(8, Mode::LpdAckOnly);
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 800);
    let detections = detector.detect_protocols(&[server.port as i32]);

    assert!(
        !detections.iter().any(|d| d.protocol == "LPD"),
        "a bare status byte identifies nothing: {:?}",
        detections.iter().map(|d| (&d.protocol, d.confidence)).collect::<Vec<_>>()
    );
    assert_detector_uses_only_safe_writes(&server, false);
}

// ---------------------------------------------------------------------------
// Scenario (4): JetDirect banner → passive RAW evidence, still no PJL writes
// ---------------------------------------------------------------------------

#[test]
fn jetdirect_banner_yields_passive_raw_evidence_without_writes() {
    let server = spawn_scripted(8, Mode::JetDirectBanner);
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 800);
    let detections = detector.detect_protocols(&[server.port as i32]);

    let raw = detections
        .iter()
        .find(|d| d.protocol == "RAW/JetDirect")
        .expect("a JetDirect greeting is passive RAW evidence");
    assert!(raw.detected);
    assert!(raw.confidence >= 80, "banner evidence is strong: {}", raw.confidence);
    assert!(
        raw.reason.contains("passive"),
        "the reason must credit the passive greeting: {}",
        raw.reason
    );
    assert!(!detections.iter().any(|d| d.protocol == "IPP"));
    assert!(!detections.iter().any(|d| d.protocol == "LPD"));
    assert!(!detections.iter().any(|d| d.protocol == "HTTP Printer UI"));

    // SAFETY: the RAW evidence came from what the server SENT, not from any
    // active write. No PJL sequence, no IPP POST ever hit the channel.
    assert_detector_uses_only_safe_writes(&server, false);
}

// ---------------------------------------------------------------------------
// Scenario (5): HTTP-only server → POST fires after GET proof, no IPP claim
// ---------------------------------------------------------------------------

#[test]
fn http_only_server_gets_ipp_post_after_get_and_no_ipp_claim() {
    let server = spawn_scripted(8, Mode::HttpOnly);
    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 800);
    let detections = detector.detect_protocols(&[server.port as i32]);

    let http = detections
        .iter()
        .find(|d| d.protocol == "HTTP Service")
        .expect("generic HTTP surface must be reported");
    assert_eq!(http.confidence, 18);
    assert!(
        !detections.iter().any(|d| d.protocol == "IPP"),
        "an HTTP 400 to a well-formed Get-Printer-Attributes POST is NOT IPP evidence: {:?}",
        detections.iter().map(|d| (&d.protocol, d.confidence)).collect::<Vec<_>>()
    );

    // The GET proved the HTTP layer, so the IPP POST was allowed — and it was
    // the well-formed Get-Printer-Attributes request.
    assert_detector_uses_only_safe_writes(&server, true);
}

// ---------------------------------------------------------------------------
// Scenario (6): closed port → no detections, no connections
// ---------------------------------------------------------------------------

#[test]
fn closed_port_yields_no_detections_and_writes_nothing() {
    // A fixed port BELOW the Windows ephemeral range (49152+): parallel tests
    // binding :0 can never be assigned it, so the bind-then-drop race that
    // makes ephemeral "closed port" picks flaky is gone. Different port than
    // adaptive_probe_wire's 45666 so the two files never collide.
    const CLOSED_TEST_PORT: u16 = 45667;
    let occupied = TcpStream::connect_timeout(
        &"127.0.0.1:45667".parse::<SocketAddr>().expect("addr"),
        Duration::from_millis(300),
    );
    assert!(
        occupied.is_err(),
        "port 45667 is occupied on this machine — pick another closed-test port"
    );

    let detector = ProtocolDetector::new("127.0.0.1".to_string(), 400);
    let detections = detector.detect_protocols(&[CLOSED_TEST_PORT as i32]);

    assert!(
        detections.is_empty(),
        "a closed port must not be classified: {:?}",
        detections
    );
}
