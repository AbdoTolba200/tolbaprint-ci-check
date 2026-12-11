// Protocol detection module (legacy per-port classifier).
// Uses behavioral probing (not only static ports) and host-level evidence
// classification.
//
// READ-ONLY PROBE SET (aligned with adaptive_probe.rs — every write is one of
// the documented read-only probes; print data is NEVER sent anywhere during
// discovery):
//   1. Passive banner capture: the first connection listens WITHOUT sending
//      (server-greeting window). PJL/JetDirect evidence is derived ONLY from
//      what the server greets with — never from an active write.
//   2. HTTP GET / HTTP/1.1 → status line, headers, body printer-keywords.
//   3. IPP POST (Content-Type: application/ipp, minimal Get-Printer-Attributes,
//      op 0x000B, NO document, never Print-Job): the POST is WITHHELD unless
//      the GET stage proved an HTTP-layer service OR the port is the standard
//      IPP port (631), so binary IPP bytes are never fed to a raw print
//      channel. The request body is byte-identical to the adaptive engine's
//      `build_ipp_get_printer_attributes_request` (version 1.1, operation
//      attributes only).
//   4. LPD queue-state probe (RFC 1179 op 03, "send queue state, short", for
//      the standard queue "lp"): a reply that parses as an RFC 1179 6.2
//      message is LPD evidence, scored BELOW banner/IPP evidence because the
//      pattern is inherently weaker. Op 01 is "print any waiting jobs" and is
//      never written here; a bare status byte says nothing and is not
//      evidence. Raw channels stay silent under it.
//   5. RAW/JetDirect: JetDirect port-range prior + passive greeting only.
//
// PJL is not actively probed by THIS detector. adaptive_probe.rs now does send
// the read-only `@PJL INFO ID` query on a channel it has already found to be an
// open raw print channel (doc 08 section 3), and sets `supports_pjl` only when
// a reply parses. The two ladders therefore disagree here, as they do
// elsewhere; the disagreement is recorded rather than papered over, and this
// detector's banner-only PJL rule is not evidence that PJL is unprobed.

use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use crate::probe_guard::{self, ProbeKind};

/// Passive banner listen window (server-greeting capture, no bytes sent) —
/// mirrors adaptive_probe.rs's BANNER_WINDOW. Clamped by the caller's
/// timeout_ms so a short-budget probe never waits longer than it was granted.
const BANNER_WINDOW_MS: u64 = 350;

/// RFC 1179 5.1 op 03, "send queue state (short)", for the standard queue name
/// "lp". Op 01 is "print any waiting jobs ... This command starts the printing
/// process if it not already running", so it is never written from this module:
/// a device with a queue by that name would print. The operator byte, not the
/// absence of job data, is what makes this a query - an earlier comment here
/// claimed nothing could be printed because no data was attached, and that is
/// exactly the reasoning that let the print op stay.
const LPD_QUEUE_STATE_PROBE: &[u8] = b"\x03lp\n";

/// The standard IPP port (RFC 2910/8011 prior): on this port the IPP POST may
/// fire without prior HTTP-layer evidence, because an IPP speaker is the
/// overwhelming prior for anything listening here.
const IPP_STANDARD_PORT: u16 = 631;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProtocolDetection {
    pub protocol: String,
    pub detected: bool,
    pub port: u16,
    pub confidence: i32,
    pub reason: String,
    pub endpoint_path: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DetectedEndpoint {
    pub protocol: String,
    pub port: u16,
    pub path: String,
    pub confidence: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HostClassification {
    pub classification: String,
    pub confidence_score: i32,
    pub is_likely_printer: bool,
    pub why_classified: Vec<String>,
    pub rejected_reasons: Vec<String>,
    pub detected_endpoints: Vec<DetectedEndpoint>,
}

/// How this detector opens a connection. Passed in rather than reached for: this file is compiled
/// verbatim by `#[path]` into `tests/protocol_detector_wire.rs` and `tests/row10_protocol_engine.rs`,
/// and those crates have no `crate::net`, so a direct call to it here is E0433 there. The lib
/// installs `net::connect_tcp_from`, the one implementation that ships; the included crates keep
/// `connect_bounded_default`, which does the same bind.
pub type Connector = fn(
    std::net::SocketAddr,
    i32,
    Option<std::net::IpAddr>,
) -> std::io::Result<std::net::TcpStream>;

/// The fallback connector: bind the local address, then connect with a deadline. Same logic as
/// `net::connect_tcp_from`, kept here so the included test crates have a working bind path.
fn connect_bounded_default(
    target: std::net::SocketAddr,
    timeout_ms: i32,
    local_address: Option<std::net::IpAddr>,
) -> std::io::Result<std::net::TcpStream> {
    let timeout = Duration::from_millis(timeout_ms.max(100) as u64);
    let local = match local_address {
        None => return std::net::TcpStream::connect_timeout(&target, timeout),
        Some(address) => address,
    };
    if local.is_ipv4() != target.is_ipv4() {
        return Err(std::io::Error::new(
            std::io::ErrorKind::AddrNotAvailable,
            format!("{local} is not an address this connection could leave from"),
        ));
    }
    let domain = if local.is_ipv4() {
        socket2::Domain::IPV4
    } else {
        socket2::Domain::IPV6
    };
    let socket = socket2::Socket::new(domain, socket2::Type::STREAM, Some(socket2::Protocol::TCP))?;
    socket
        .bind(&std::net::SocketAddr::new(local, 0).into())
        .map_err(|error| {
            std::io::Error::new(
                std::io::ErrorKind::AddrNotAvailable,
                format!("could not bind to {local}: {error}"),
            )
        })?;
    socket.connect_timeout(&target.into(), timeout)?;
    Ok(socket.into())
}

/// What one connect said, in the five names the reply carries: "open", "refused", "timedOut",
/// "unreachable", "couldNotSend". A classifier function rather than a call into `net`, for the same
/// reason [`Connector`] is: this file is compiled by `#[path]` into test crates that have no `net`
/// module. `net::connect_state_of` is the implementation that ships; lib.rs installs it.
pub type StateClassifier = fn(&std::io::Error) -> &'static str;

/// The fallback classifier, so the included test crates have a working one. It answers with the
/// same five names as `net::connect_state_of`, and a test in lib.rs holds the two against each
/// other error kind by error kind, so the two cannot drift apart in silence.
pub fn classify_state_default(error: &std::io::Error) -> &'static str {
    match error.kind() {
        std::io::ErrorKind::ConnectionRefused => "refused",
        std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock => "timedOut",
        std::io::ErrorKind::HostUnreachable | std::io::ErrorKind::NetworkUnreachable => "unreachable",
        std::io::ErrorKind::AddrNotAvailable
        | std::io::ErrorKind::AddrInUse
        | std::io::ErrorKind::PermissionDenied
        | std::io::ErrorKind::NetworkDown => "couldNotSend",
        _ => "timedOut",
    }
}

pub struct ProtocolDetector {
    host: String,
    timeout_ms: u32,
    /// Spec 51.4 (row 51.18): every probe this detector refused to send, in the order it tried
    /// them. A refusal is not a detection, so it is kept here and reported as a rejected reason
    /// rather than as a protocol the device speaks.
    refusals: std::cell::RefCell<Vec<String>>,
    /// Every port this detector asked and what the connect to it said, once per port. This is the
    /// difference a stage's `None` could not carry: "asked and the reply did not match" against
    /// "could not ask at all".
    port_states: std::cell::RefCell<Vec<(u16, String)>>,
    classify_state: StateClassifier,
    /// Where this detector's connections leave from, chosen once for the whole request. `None`
    /// means the caller had no interface fact and the route table decides, exactly as before.
    local_address: Option<std::net::IpAddr>,
    /// How a connection is opened, so this file never names `net` directly.
    connect: Connector,
}

/// RFC 1179 6.2: a status byte, then LF-terminated lines, the message ending
/// with an empty line; a 0x01 diagnostic is a single LF-terminated line.
///
/// Returns the confidence a decoded reply earns and a line saying what came
/// back, or `None` when these bytes are not a queue-state message. A bare
/// status byte returns `None` on purpose: it is an answer that said nothing,
/// and an answer that said nothing is not evidence of a protocol.
fn lpd_queue_state_evidence(reply: &[u8]) -> Option<(i32, String)> {
    let (&status, rest) = reply.split_first()?;
    if status != 0x00 && status != 0x01 {
        return None;
    }
    if rest.is_empty() {
        return None;
    }
    let mut lines: Vec<String> = Vec::new();
    let mut terminated = false;
    let mut remaining = rest;
    while let Some(end) = remaining.iter().position(|byte| *byte == b'\n') {
        let line = &remaining[..end];
        remaining = &remaining[end + 1..];
        if line.is_empty() {
            terminated = true;
            break;
        }
        lines.push(String::from_utf8_lossy(line).trim().to_string());
    }
    if lines.is_empty() {
        return None;
    }
    if !terminated && status != 0x01 {
        // A 0x00 listing only ends with an empty line, so without it the
        // message is incomplete and is not a reply we may act on.
        return None;
    }
    // 80 for any decoded 6.2 reply, the same number adaptive_probe scores the
    // same evidence. A 0x00 queue listing and a 0x01 diagnostic differ in what
    // the device says, not in how sure we are that it speaks LPD, and two
    // numbers for one answer is how the ack ended up worth 80 here and 62
    // there. Both ladders still need to become one; until they do, the one
    // thing that must agree is this.
    Some((
        80,
        format!(
            "RFC 1179 6.2 reply to op 03 ({} line(s)): {}",
            lines.len(),
            lines.join(" | ")
        ),
    ))
}

impl ProtocolDetector {
    pub fn new(host: String, timeout_ms: u32) -> Self {
        Self {
            host,
            timeout_ms,
            refusals: std::cell::RefCell::new(Vec::new()),
            port_states: std::cell::RefCell::new(Vec::new()),
            classify_state: classify_state_default,
            local_address: None,
            connect: connect_bounded_default,
        }
    }

    /// The same detector, leaving by `local_address` when one was chosen for the request.
    pub fn leaving_by(mut self, local_address: Option<std::net::IpAddr>) -> Self {
        self.local_address = local_address;
        self
    }

    /// Install the connector the caller owns. The lib passes `net::connect_tcp_from`, so the
    /// implementation that ships is the one in `net`; the fallback stays for the included test
    /// crates, which cannot see that module.
    /// The classifier that names a connect failure. lib.rs installs `net::connect_state_of`; the
    /// included test crates keep the fallback.
    pub fn classifying_with(mut self, classify: StateClassifier) -> Self {
        self.classify_state = classify;
        self
    }

    pub fn connect_with(mut self, connect: Connector) -> Self {
        self.connect = connect;
        self
    }

    /// Detect available protocols using read-only behavior probes for every
    /// open port (see the module header for the documented probe set).
    pub fn detect_protocols(&self, open_ports: &[i32]) -> Vec<ProtocolDetection> {
        let mut detections = Vec::new();
        let mut ports = BTreeSet::new();
        for raw in open_ports {
            if let Ok(port) = u16::try_from(*raw) {
                if port > 0 {
                    ports.insert(port);
                }
            }
        }

        for port in ports {
            // Stage 1+2 (one connection): passive banner capture, then the
            // documented HTTP GET probe.
            let (banner, http_response) = self.probe_http_stage(port);

            if let Some(http) = Self::classify_http_traits(port, http_response.as_deref()) {
                Self::push_detection(&mut detections, http);
            }

            // Stage 3: IPP POST — withheld unless the GET proved an
            // HTTP-layer service or the port is the standard IPP port, so
            // binary IPP bytes are never fed to a raw print channel.
            let http_layer_proved = http_response
                .as_deref()
                .map(|bytes| {
                    String::from_utf8_lossy(bytes)
                        .to_lowercase()
                        .starts_with("http/")
                })
                .unwrap_or(false);
            if Self::ipp_probe_allowed(port, http_layer_proved) {
                if let Some(ipp) = self.detect_ipp(port) {
                    Self::push_detection(&mut detections, ipp);
                }
            }

            // Stage 4: LPD differential probe (documented read-only bytes).
            if let Some(lpd) = self.detect_lpd(port) {
                Self::push_detection(&mut detections, lpd);
            }

            // Stage 5: RAW/JetDirect — passive greeting + port prior ONLY.
            // Never writes anything to the channel.
            if let Some(raw) = Self::detect_raw(port, &banner) {
                Self::push_detection(&mut detections, raw);
            }

            if matches!(port, 161 | 162) {
                Self::push_detection(
                    &mut detections,
                    ProtocolDetection {
                        protocol: "SNMP".to_string(),
                        detected: true,
                        port,
                        confidence: 55,
                        reason:
                            "SNMP port is reachable. Needs printer-specific OID confirmation for strong proof."
                                .to_string(),
                        endpoint_path: None,
                    },
                );
            }
        }

        detections.sort_by(|a, b| b.confidence.cmp(&a.confidence).then(a.port.cmp(&b.port)));
        detections
    }

    pub fn classify_host(
        &self,
        open_ports: &[i32],
        detections: &[ProtocolDetection],
    ) -> HostClassification {
        let printer_detections: Vec<&ProtocolDetection> = detections
            .iter()
            .filter(|d| d.detected && Self::is_printer_protocol(&d.protocol))
            .collect();
        let strong: Vec<&ProtocolDetection> = printer_detections
            .iter()
            .copied()
            .filter(|d| d.confidence >= 80)
            .collect();
        let medium: Vec<&ProtocolDetection> = printer_detections
            .iter()
            .copied()
            .filter(|d| (60..80).contains(&d.confidence))
            .collect();
        let weak: Vec<&ProtocolDetection> = printer_detections
            .iter()
            .copied()
            .filter(|d| (40..60).contains(&d.confidence))
            .collect();

        let only_generic_http = Self::is_only_generic_web_surface(open_ports, detections);
        let has_http_printer_ui = detections
            .iter()
            .any(|d| d.protocol == "HTTP Printer UI" && d.confidence >= 45);

        let avg = |items: &[&ProtocolDetection]| -> i32 {
            if items.is_empty() {
                0
            } else {
                (items.iter().map(|d| d.confidence).sum::<i32>() / items.len() as i32).clamp(0, 100)
            }
        };

        let confidence_score = if !strong.is_empty() {
            (72 + (avg(&strong) / 4)).clamp(0, 100)
        } else if !medium.is_empty() {
            (56 + (avg(&medium) / 5)).clamp(0, 100)
        } else if !weak.is_empty() && has_http_printer_ui {
            (46 + (avg(&weak) / 7)).clamp(0, 100)
        } else if !weak.is_empty() {
            (34 + (avg(&weak) / 8)).clamp(0, 100)
        } else if has_http_printer_ui {
            42
        } else if only_generic_http {
            16
        } else {
            20
        };

        let mut rejected_reasons = Vec::new();
        if only_generic_http {
            rejected_reasons.push(
                "Generic web service detected without protocol-level print evidence.".to_string(),
            );
        }
        // Spec 51.4 (row 51.18): a probe the guard refused is a reason this host was not confirmed,
        // and it is reported as one - a refused question is not evidence the device is not a
        // printer, and it is not a protocol the device speaks either.
        for refusal in self.refusals() {
            rejected_reasons.push(refusal);
        }

        let classification = if confidence_score >= 70 && (!strong.is_empty() || medium.len() >= 2)
        {
            "PrinterConfirmed".to_string()
        } else if confidence_score >= 55
            && (!medium.is_empty() || weak.len() >= 2 || has_http_printer_ui)
        {
            "PrinterLikely".to_string()
        } else if only_generic_http {
            "NotPrinter".to_string()
        } else if detections.is_empty() {
            "Unknown".to_string()
        } else {
            "InsufficientEvidence".to_string()
        };

        let is_likely_printer = matches!(
            classification.as_str(),
            "PrinterConfirmed" | "PrinterLikely"
        ) && !only_generic_http;

        let mut why_classified: Vec<String> = detections
            .iter()
            .filter(|d| d.detected)
            .filter(|d| d.confidence >= 40)
            .take(6)
            .map(|d| {
                format!(
                    "{} on {} ({}%): {}",
                    d.protocol, d.port, d.confidence, d.reason
                )
            })
            .collect();

        if why_classified.is_empty() {
            why_classified.push(
                "No strong protocol fingerprint matched. Classification remains conservative."
                    .to_string(),
            );
        }

        let detected_endpoints = detections
            .iter()
            .filter(|d| d.detected && Self::is_printer_protocol(&d.protocol) && d.confidence >= 45)
            .map(|d| DetectedEndpoint {
                protocol: d.protocol.clone(),
                port: d.port,
                path: d.endpoint_path.clone().unwrap_or_else(|| {
                    if d.protocol == "IPP" {
                        "/ipp/print".to_string()
                    } else {
                        "/".to_string()
                    }
                }),
                confidence: d.confidence,
            })
            .collect::<Vec<_>>();

        HostClassification {
            classification,
            confidence_score,
            is_likely_printer,
            why_classified,
            rejected_reasons,
            detected_endpoints,
        }
    }

    fn push_detection(target: &mut Vec<ProtocolDetection>, candidate: ProtocolDetection) {
        if let Some(existing) = target
            .iter_mut()
            .find(|item| item.protocol == candidate.protocol && item.port == candidate.port)
        {
            if candidate.confidence > existing.confidence {
                *existing = candidate;
            }
            return;
        }
        target.push(candidate);
    }

    /// Gate for the IPP POST: it fires only after the HTTP GET proved an
    /// HTTP-layer service, or on the standard IPP port (631) — never against
    /// an unclassified raw channel.
    fn ipp_probe_allowed(port: u16, http_layer_proved: bool) -> bool {
        http_layer_proved || port == IPP_STANDARD_PORT
    }

    /// Stage 1+2 on a single connection: listen passively for a server
    /// greeting (banner, no bytes written), then send the documented HTTP GET
    /// probe. Returns `(banner, http_response)`; both are empty/None when the
    /// connect or the exchange failed.
    fn probe_http_stage(&self, port: u16) -> (Vec<u8>, Option<Vec<u8>>) {
        let addr = format!("{}:{}", self.host, port);
        let socket_addr = match addr.parse::<std::net::SocketAddr>() {
            Ok(addr) => addr,
            Err(_) => {
                self.record_port_state(port, "couldNotSend");
                return (Vec::new(), None);
            }
        };
        let mut stream = match (self.connect)(
            socket_addr,
            self.timeout_ms as i32,
            self.local_address,
        ) {
            Ok(stream) => {
                self.record_port_state(port, "open");
                stream
            }
            Err(error) => {
                self.record_port_state(port, (self.classify_state)(&error));
                return (Vec::new(), None);
            }
        };
        let _ = stream.set_read_timeout(Some(Duration::from_millis(self.timeout_ms as u64)));
        let _ = stream.set_write_timeout(Some(Duration::from_millis(self.timeout_ms as u64)));

        // Passive banner window: listen WITHOUT writing. Services that greet
        // (JetDirect boxes, banner services) are fingerprinted from what
        // arrives; silent servers just burn the (bounded) window.
        let banner_window =
            Duration::from_millis((self.timeout_ms as u64).min(BANNER_WINDOW_MS));
        let banner = Self::read_once(&mut stream, banner_window);

        // Documented read-only HTTP GET probe, checked against the probe list before it is
        // written (spec 51.4, row 51.18).
        let request = Self::http_get_request(&self.host);
        if self
            .write_probe(&mut stream, ProbeKind::HttpRead, request.as_bytes())
            .is_err()
        {
            return (banner, None);
        }
        let response = Self::read_once(&mut stream, Duration::from_millis(self.timeout_ms as u64));
        let response = if response.is_empty() { None } else { Some(response) };

        (banner, response)
    }

    fn http_get_request(host: &str) -> String {
        format!(
            "GET / HTTP/1.1\r\nHost: {}\r\nConnection: close\r\nUser-Agent: TolbaPrint-Detector/1.0\r\n\r\n",
            host
        )
    }

    /// One bounded read; empty on timeout/error. (Never panics, never blocks
    /// beyond `window`.)
    fn read_once(stream: &mut TcpStream, window: Duration) -> Vec<u8> {
        let _ = stream.set_read_timeout(Some(window));
        let mut buffer = vec![0u8; 4096];
        match stream.read(&mut buffer) {
            Ok(read) => {
                buffer.truncate(read);
                buffer
            }
            Err(_) => Vec::new(),
        }
    }

    /// Stage 3: IPP POST with a well-formed Get-Printer-Attributes request
    /// (op 0x000B). The caller must have gated this behind HTTP-layer
    /// evidence via `ipp_probe_allowed`.
    fn detect_ipp(&self, port: u16) -> Option<ProtocolDetection> {
        let request = self.ipp_probe_payload(port);
        let response = self.send_and_receive(ProbeKind::IppGetPrinterAttributes, port, &request)?;
        let text = String::from_utf8_lossy(&response).to_lowercase();
        let has_http_status = text.starts_with("http/");
        let has_ipp_signature = text.contains("application/ipp")
            || text.contains("printer-uri")
            || text.contains("attributes-charset")
            || text.contains("cups")
            || text.contains(" ipp ");

        if has_ipp_signature {
            return Some(ProtocolDetection {
                protocol: "IPP".to_string(),
                detected: true,
                port,
                confidence: if text.contains("application/ipp") {
                    95
                } else {
                    86
                },
                reason: "IPP behavior fingerprint matched in HTTP response.".to_string(),
                endpoint_path: Some("/ipp/print".to_string()),
            });
        }

        if has_http_status && Self::looks_like_ipp_status_line(&text) {
            return Some(ProtocolDetection {
                protocol: "IPP".to_string(),
                detected: true,
                port,
                confidence: 62,
                reason:
                    "HTTP IPP endpoint appears reachable but response is partial/guarded (auth or policy)."
                        .to_string(),
                endpoint_path: Some("/ipp/print".to_string()),
            });
        }

        None
    }

    /// Stage 5: RAW/JetDirect evidence WITHOUT any active write. Passive
    /// greeting content is the only "confirmed" signal; otherwise only the
    /// JetDirect port-range prior applies (weak). PJL bytes are never sent —
    /// PJL is outside the documented read-only probe set.
    fn detect_raw(port: u16, banner: &[u8]) -> Option<ProtocolDetection> {
        let text = String::from_utf8_lossy(banner).to_lowercase();
        let has_pjl_banner =
            text.contains("@pjl") || text.contains("pjl") || text.contains("jetdirect");

        if has_pjl_banner {
            return Some(ProtocolDetection {
                protocol: "RAW/JetDirect".to_string(),
                detected: true,
                port,
                confidence: 85,
                reason:
                    "PJL/JetDirect marker matched in the passive greeting (no probe bytes written to this channel)."
                        .to_string(),
                endpoint_path: None,
            });
        }

        if (9100..=9107).contains(&port) || matches!(port, 19100 | 29100) {
            return Some(ProtocolDetection {
                protocol: "RAW/JetDirect".to_string(),
                detected: true,
                port,
                confidence: 44,
                reason:
                    "JetDirect-like socket reachable but greeting evidence absent; no active PJL probe is sent (read-only probe policy)."
                        .to_string(),
                endpoint_path: None,
            });
        }

        None
    }

    /// Stage 4: LPD queue-state probe. Writes only an RFC 1179 5.1 op 03
    /// request for the standard queue name "lp" - never op 01, which is an
    /// instruction to print. A reply that parses as an RFC 1179 6.2 message is
    /// LPD evidence; a bare status byte says nothing, and raw channels stay
    /// silent.
    fn detect_lpd(&self, port: u16) -> Option<ProtocolDetection> {
        let response = self.send_and_receive(ProbeKind::LpdQueueState, port, LPD_QUEUE_STATE_PROBE)?;
        if let Some((confidence, reason)) = lpd_queue_state_evidence(&response) {
            return Some(ProtocolDetection {
                protocol: "LPD".to_string(),
                detected: true,
                port,
                confidence,
                reason,
                endpoint_path: None,
            });
        }

        None
    }

    /// Classifies an already-captured HTTP GET response (the GET itself is
    /// sent by `probe_http_stage` — this only reads the evidence).
    fn classify_http_traits(port: u16, response: Option<&[u8]>) -> Option<ProtocolDetection> {
        let response = response?;
        let text = String::from_utf8_lossy(response).to_lowercase();
        if !text.starts_with("http/") {
            return None;
        }

        if Self::response_has_printer_keywords(&text) {
            return Some(ProtocolDetection {
                protocol: "HTTP Printer UI".to_string(),
                detected: true,
                port,
                confidence: 57,
                reason: "HTTP interface exposes printer-specific traits.".to_string(),
                endpoint_path: Some("/".to_string()),
            });
        }

        Some(ProtocolDetection {
            protocol: "HTTP Service".to_string(),
            detected: true,
            port,
            confidence: 18,
            reason: "Generic HTTP surface detected without printer-specific fingerprint."
                .to_string(),
            endpoint_path: Some("/".to_string()),
        })
    }

    /// Spec 51.4 (row 51.18): the only place this module writes to a socket. The bytes are checked
    /// against the read-only probe list first, so a probe that is not on it is refused and nothing
    /// is written - a refusal after a write would be decoration.
    fn write_probe(
        &self,
        stream: &mut TcpStream,
        kind: ProbeKind,
        payload: &[u8],
    ) -> Result<(), String> {
        if let Err(refusal) = probe_guard::check(kind, payload) {
            self.refusals.borrow_mut().push(refusal.line());
            return Err(refusal.line());
        }
        stream
            .write_all(payload)
            .map_err(|e| format!("write failed ({e})"))?;
        let _ = stream.flush();
        Ok(())
    }

    /// Every probe this detector refused, oldest first. One line each, naming the probe and why.
    pub fn refusals(&self) -> Vec<String> {
        self.refusals.borrow().clone()
    }

    /// Every port this detector asked and what the connect to it said, in the order asked, one
    /// entry per port. A stage that returns `None` for a port whose state is "open" asked and got
    /// no matching reply; for any other state it never got to ask. That difference used to be
    /// destroyed at the connect.
    pub fn port_states(&self) -> Vec<(u16, String)> {
        self.port_states.borrow().clone()
    }

    /// Records what the connect to `port` said. The first answer for a port stands, so a port that
    /// refused stays refused whatever a later stage does with it.
    fn record_port_state(&self, port: u16, state: &'static str) {
        let mut states = self.port_states.borrow_mut();
        if !states.iter().any(|(asked, _)| *asked == port) {
            states.push((port, state.to_string()));
        }
    }

    fn send_and_receive(&self, kind: ProbeKind, port: u16, payload: &[u8]) -> Option<Vec<u8>> {
        let addr = format!("{}:{}", self.host, port);
        let socket_addr = match addr.parse::<std::net::SocketAddr>() {
            Ok(addr) => addr,
            Err(_) => {
                // The address itself would not parse, so nothing was asked.
                self.record_port_state(port, "couldNotSend");
                return None;
            }
        };
        let mut stream =
            match (self.connect)(socket_addr, self.timeout_ms as i32, self.local_address) {
                Ok(stream) => {
                    self.record_port_state(port, "open");
                    stream
                }
                Err(error) => {
                    // The connect error is kept instead of dropped: "no answer" and "no protocol"
                    // are different findings, and this was the only place the difference existed.
                    self.record_port_state(port, (self.classify_state)(&error));
                    return None;
                }
            };
        let _ = stream.set_read_timeout(Some(Duration::from_millis(self.timeout_ms as u64)));
        let _ = stream.set_write_timeout(Some(Duration::from_millis(self.timeout_ms as u64)));

        self.write_probe(&mut stream, kind, payload).ok()?;

        let mut buffer = vec![0u8; 1024];
        let read = stream.read(&mut buffer).ok()?;
        buffer.truncate(read);
        Some(buffer)
    }

    /// Full IPP POST probe payload: HTTP wrapper + the well-formed
    /// Get-Printer-Attributes body. Byte-identical (modulo the request id) to
    /// the adaptive engine's `probe_ipp_post` request so both probe paths put
    /// the same bytes on the wire.
    fn ipp_probe_payload(&self, port: u16) -> Vec<u8> {
        let body = Self::build_ipp_get_printer_attributes_request(&self.host, port, "/ipp/print");
        let mut request = format!(
            "POST /ipp/print HTTP/1.0\r\nHost: {}:{}\r\nUser-Agent: TolbaPrintProbe/1.0\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
            self.host,
            port,
            body.len()
        )
        .into_bytes();
        request.extend_from_slice(&body);
        request
    }

    /// Minimal RFC 8011 Get-Printer-Attributes request: version 1.1, op
    /// 0x000B, operation attributes only, requested attributes limited to
    /// printer-name + printer-make-and-model. No document, no job group — a
    /// pure query. Byte-identical to `build_ipp_get_printer_attributes_request`
    /// in adaptive_probe.rs so both paths emit identical probe bytes.
    fn build_ipp_get_printer_attributes_request(host: &str, port: u16, path: &str) -> Vec<u8> {
        let printer_uri = format!("ipp://{host}:{port}{path}");
        let request_id = next_request_id();
        let mut out = Vec::with_capacity(160);
        out.push(0x01); // version major
        out.push(0x01); // version minor
        out.extend_from_slice(&0x000Bu16.to_be_bytes()); // Get-Printer-Attributes
        out.extend_from_slice(&request_id.to_be_bytes());
        out.push(0x01); // operation-attributes group tag
        push_ipp_attr(&mut out, 0x47, "attributes-charset", "utf-8");
        push_ipp_attr(&mut out, 0x48, "attributes-natural-language", "en");
        push_ipp_attr(&mut out, 0x45, "printer-uri", &printer_uri);
        push_ipp_attr(&mut out, 0x44, "requested-attributes", "printer-name");
        push_ipp_attr(&mut out, 0x44, "", "printer-make-and-model"); // additional value
        out.push(0x03); // end-of-attributes
        out
    }

    fn looks_like_ipp_status_line(text: &str) -> bool {
        // Printer endpoints often return auth/unsupported method responses on probe requests.
        text.starts_with("http/")
            && (text.contains("401")
                || text.contains("403")
                || text.contains("405")
                || text.contains("426")
                || text.contains("unauthorized")
                || text.contains("method not allowed"))
            && (text.contains("/ipp")
                || text.contains("printer")
                || text.contains("print")
                || text.contains("cups"))
    }

    fn response_has_printer_keywords(text: &str) -> bool {
        const KEYWORDS: [&str; 14] = [
            "printer",
            "print queue",
            "print server",
            "cups",
            "airprint",
            "ipp",
            "jetdirect",
            "pjl",
            "toner",
            "cartridge",
            "duplex",
            "media-size",
            "tray",
            "scanner",
        ];
        KEYWORDS.iter().any(|kw| text.contains(kw))
    }

    fn is_printer_protocol(protocol: &str) -> bool {
        matches!(
            protocol,
            "IPP" | "RAW/JetDirect" | "LPD" | "SNMP" | "HTTP Printer UI"
        )
    }

    fn is_only_generic_web_surface(open_ports: &[i32], detections: &[ProtocolDetection]) -> bool {
        let web_ports_only = open_ports.iter().all(|port| {
            matches!(
                *port,
                80 | 443 | 7443 | 8443 | 8000 | 8008 | 8080 | 8081 | 8181 | 8888 | 10080 | 12080
            )
        });
        let has_non_http_printer_evidence = detections.iter().any(|d| {
            d.detected
                && d.confidence >= 45
                && matches!(
                    d.protocol.as_str(),
                    "IPP" | "RAW/JetDirect" | "LPD" | "SNMP"
                )
        });
        let has_http_printer_ui = detections
            .iter()
            .any(|d| d.protocol == "HTTP Printer UI" && d.confidence >= 45);
        web_ports_only && !has_non_http_printer_evidence && !has_http_printer_ui
    }
}

fn push_ipp_attr(out: &mut Vec<u8>, tag: u8, name: &str, value: &str) {
    out.push(tag);
    out.extend_from_slice(&(name.len() as u16).to_be_bytes());
    out.extend_from_slice(name.as_bytes());
    out.extend_from_slice(&(value.len() as u16).to_be_bytes());
    out.extend_from_slice(value.as_bytes());
}

fn next_request_id() -> u32 {
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_else(|_| Duration::from_secs(0));
    (now.as_millis() as u32).wrapping_add(now.subsec_nanos())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The row this exists for: a port that could not be asked must not read as a port that
    /// answered nothing. The detector keeps the connect's answer per port now, so a stage's `None`
    /// can be read for what it is.
    #[test]
    fn a_port_that_could_not_be_asked_is_not_a_port_that_answered_nothing() {
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 200);

        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let closed_port = listener.local_addr().expect("addr").port();
        drop(listener);
        let _ = detector.detect_lpd(closed_port);
        assert!(
            detector
                .port_states()
                .iter()
                .any(|(port, state)| *port == closed_port && state == "refused"),
            "a closed port is a refusal, and it is recorded: {:?}",
            detector.port_states()
        );

        // A port that accepts but says nothing: the connect succeeded, so the port WAS asked and
        // the stage's None means "no matching reply", not "no answer".
        let live = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let open_port = live.local_addr().expect("addr").port();
        let _ = detector.detect_lpd(open_port);
        assert!(
            detector
                .port_states()
                .iter()
                .any(|(port, state)| *port == open_port && state == "open"),
            "an open port that stayed silent was still asked: {:?}",
            detector.port_states()
        );
    }

    /// The fallback classifier answers with the five names and nothing else.
    #[test]
    fn the_fallback_classifier_speaks_the_five_names() {
        let refused = std::io::Error::from(std::io::ErrorKind::ConnectionRefused);
        let unreachable = std::io::Error::from(std::io::ErrorKind::HostUnreachable);
        let bind = std::io::Error::from(std::io::ErrorKind::AddrNotAvailable);
        assert_eq!(classify_state_default(&refused), "refused");
        assert_eq!(classify_state_default(&unreachable), "unreachable");
        assert_eq!(classify_state_default(&bind), "couldNotSend");
        assert_ne!(classify_state_default(&refused), classify_state_default(&unreachable));
    }

    /// Spec 51.4 (row 51.18): the bytes this detector really sends are on the read-only list.
    /// Catches a guard so strict that it blinds discovery - a refused GET or Get-Printer-Attributes
    /// would leave every device unclassified while looking like a quiet network.
    #[test]
    fn the_probes_this_detector_really_sends_pass_the_list() {
        let detector = ProtocolDetector::new("10.0.0.5".to_string(), 200);
        let get = ProtocolDetector::http_get_request(&detector.host);
        assert_eq!(
            probe_guard::check(ProbeKind::HttpRead, get.as_bytes()),
            Ok(()),
            "the HTTP GET probe must stay on the list"
        );
        let ipp = detector.ipp_probe_payload(631);
        assert_eq!(
            probe_guard::check(ProbeKind::IppGetPrinterAttributes, &ipp),
            Ok(()),
            "the IPP Get-Printer-Attributes probe must stay on the list"
        );
        assert_eq!(
            probe_guard::check(ProbeKind::LpdQueueState, LPD_QUEUE_STATE_PROBE),
            Ok(()),
            "the LPD op 03 probe must stay on the list"
        );
    }

    /// Spec 51.4 (row 51.18): a refusal is recorded, names the probe, and puts no bytes on the
    /// wire. Catches a guard called after the write, and a refusal swallowed so the caller cannot
    /// tell a blocked probe from a closed port.
    #[test]
    fn a_refused_probe_writes_nothing_and_is_recorded_by_name() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let addr = listener.local_addr().expect("addr");
        let accepted = std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().expect("accept");
            let _ = socket.set_read_timeout(Some(Duration::from_millis(400)));
            let mut buffer = [0u8; 64];
            socket.read(&mut buffer).unwrap_or(0)
        });
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 300);
        let mut stream = TcpStream::connect(addr).expect("connect");
        let error = detector
            .write_probe(&mut stream, ProbeKind::LpdQueueState, b"\x01lp\n")
            .expect_err("op 01 is a print command, not a read");
        assert!(error.contains("LPD_OPERATION_NOT_READ"), "{error}");
        assert!(error.contains("LPD_QUEUE_STATE"), "{error}");
        assert_eq!(accepted.join().expect("join"), 0, "a refused probe wrote bytes");
        assert_eq!(detector.refusals(), vec![error]);
    }

    /// Spec 51.4 (row 51.18): a refused probe reaches the classification as a rejected reason and
    /// never as a protocol the device speaks. Catches a refusal that either disappears or is read
    /// as evidence about the device.
    #[test]
    fn a_refusal_is_a_rejected_reason_and_not_a_detection() {
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 300);
        let print_job = [0x01u8, 0x01, 0x00, 0x02, 0x00, 0x00, 0x00, 0x01, 0x01, 0x03];
        let refused = probe_guard::check(ProbeKind::IppGetPrinterAttributes, &print_job)
            .expect_err("Print-Job is not a read");
        detector.refusals.borrow_mut().push(refused.line());
        let classification = detector.classify_host(&[], &[]);
        assert!(
            classification
                .rejected_reasons
                .iter()
                .any(|reason| reason.contains("IPP_GET_PRINTER_ATTRIBUTES")),
            "{:?}",
            classification.rejected_reasons
        );
        assert!(
            classification.detected_endpoints.is_empty(),
            "a refused probe is not an endpoint"
        );
    }

    /// Spec 51.4 (row 51.18): every write in this module is the one guarded function. Catches a
    /// probe added later that calls the socket directly and so never reaches the list.
    #[test]
    fn every_socket_write_in_this_module_goes_through_the_guard() {
        let source = include_str!("protocol_detector.rs");
        // Built from two pieces so this test's own source is not one of the matches it counts.
        let needle = concat!("write", "_all(");
        assert_eq!(
            source.matches(needle).count(),
            1,
            "one write in this module, inside write_probe"
        );
        let guarded = source
            .split("fn write_probe(")
            .nth(1)
            .expect("write_probe exists");
        let body = &guarded[..guarded.find("\n    }").unwrap_or(guarded.len())];
        assert!(
            body.contains("probe_guard::check("),
            "write_probe must check the probe list before writing"
        );
    }

    fn fake_detection(protocol: &str, port: u16, confidence: i32) -> ProtocolDetection {
        ProtocolDetection {
            protocol: protocol.to_string(),
            detected: true,
            port,
            confidence,
            reason: "test".to_string(),
            endpoint_path: None,
        }
    }

    #[test]
    fn test_classify_ipp_on_nonstandard_port() {
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 50);
        let detections = vec![fake_detection("IPP", 2525, 92)];
        let classification = detector.classify_host(&[2525], &detections);
        assert!(classification.is_likely_printer);
        assert!(classification.confidence_score >= 70);
        assert_eq!(classification.classification, "PrinterConfirmed");
        assert!(
            classification
                .why_classified
                .iter()
                .any(|line| line.contains("IPP") && line.contains("2525"))
        );
        assert!(
            classification
                .detected_endpoints
                .iter()
                .any(|ep| ep.protocol == "IPP" && ep.port == 2525)
        );
    }

    #[test]
    fn test_classify_raw_on_nonstandard_port() {
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 50);
        let detections = vec![fake_detection("RAW/JetDirect", 7777, 88)];
        let classification = detector.classify_host(&[7777], &detections);
        assert!(classification.is_likely_printer);
        assert!(classification.confidence_score >= 70);
        assert!(
            classification
                .why_classified
                .iter()
                .any(|line| line.contains("RAW/JetDirect") && line.contains("7777"))
        );
    }

    #[test]
    fn test_generic_http_not_printer() {
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 50);
        let detections = vec![fake_detection("HTTP Service", 80, 18)];
        let classification = detector.classify_host(&[80], &detections);
        assert!(!classification.is_likely_printer);
        assert_eq!(classification.classification, "NotPrinter");
        assert!(
            classification
                .rejected_reasons
                .iter()
                .any(|line| line.contains("Generic web service"))
        );
    }

    #[test]
    fn test_printer_keyword_matcher() {
        assert!(ProtocolDetector::response_has_printer_keywords(
            "embedded web server - printer status - toner"
        ));
        assert!(!ProtocolDetector::response_has_printer_keywords(
            "nginx default welcome page"
        ));
    }

    // -- Read-only probe policy contract (safety) ---------------------------

    #[test]
    fn lpd_probe_is_a_queue_state_query_and_never_a_print_job() {
        // RFC 1179 5.1: op 03 is "send queue state (short)"; op 01 is "print
        // any waiting jobs", which on a device with a queue of that name
        // starts printing. The op 01 start-print payload is retired for that
        // reason, not because it was unclear.
        assert_eq!(LPD_QUEUE_STATE_PROBE, b"\x03lp\n");
        assert_ne!(LPD_QUEUE_STATE_PROBE.first(), Some(&0x01u8));
    }

    #[test]
    fn lpd_evidence_needs_a_six_two_reply_and_a_bare_status_byte_is_not_one() {
        assert!(lpd_queue_state_evidence(b"\x00lp is ready and printing\nno entries\n\n").is_some());
        assert!(lpd_queue_state_evidence(b"\x01queue lp is not accepting jobs\n").is_some());
        // An answer that said nothing is not evidence of a protocol.
        assert!(lpd_queue_state_evidence(b"\x00").is_none());
        assert!(lpd_queue_state_evidence(b"\x00lp is ready").is_none(), "unterminated");
        assert!(lpd_queue_state_evidence(b"\x07junk\n\n").is_none());
        assert!(lpd_queue_state_evidence(b"").is_none());
    }

    #[test]
    fn ipp_probe_body_is_wellformed_get_printer_attributes() {
        let body = ProtocolDetector::build_ipp_get_printer_attributes_request(
            "127.0.0.1",
            6310,
            "/ipp/print",
        );
        // Version must be IPP 1.1 (0x01 0x01) — the old stub's 0x02 0x00 /
        // 8-byte-body malformation must never come back.
        assert_eq!(&body[0..2], &[0x01, 0x01]);
        assert_eq!(u16::from_be_bytes([body[2], body[3]]), 0x000B);
        // operation-attributes group, then the canonical attribute set.
        assert_eq!(body[8], 0x01);
        let text = String::from_utf8_lossy(&body).to_lowercase();
        assert!(text.contains("attributes-charset"));
        assert!(text.contains("utf-8"));
        assert!(text.contains("attributes-natural-language"));
        assert!(text.contains("printer-uri"));
        assert!(text.contains("ipp://127.0.0.1:6310/ipp/print"));
        assert!(text.contains("requested-attributes"));
        assert!(text.contains("printer-name"));
        assert!(text.contains("printer-make-and-model"));
        // Terminated by end-of-attributes, never a job/document group.
        assert_eq!(*body.last().expect("body non-empty"), 0x03);
        assert!(!text.contains("print-job"));
    }

    #[test]
    fn ipp_post_framing_declares_exact_body_length() {
        let detector = ProtocolDetector::new("127.0.0.1".to_string(), 50);
        let payload = detector.ipp_probe_payload(6310);
        let header_end = payload
            .windows(4)
            .position(|w| w == b"\r\n\r\n")
            .expect("HTTP header terminator");
        let header = String::from_utf8_lossy(&payload[..header_end]).to_lowercase();
        let declared: usize = header
            .lines()
            .find_map(|line| line.strip_prefix("content-length:"))
            .expect("Content-Length header")
            .trim()
            .parse()
            .expect("numeric Content-Length");
        let body = &payload[header_end + 4..];
        assert_eq!(declared, body.len(), "Content-Length must match the body");
        assert_eq!(&body[0..2], &[0x01, 0x01], "binary body must survive framing");
    }

    #[test]
    fn ipp_probe_gating_requires_http_evidence_or_ipp_port() {
        // Without HTTP-layer evidence the POST must stay withheld…
        assert!(!ProtocolDetector::ipp_probe_allowed(8080, false));
        assert!(!ProtocolDetector::ipp_probe_allowed(9100, false));
        // …unless the port is the standard IPP port.
        assert!(ProtocolDetector::ipp_probe_allowed(631, false));
        // Any port with HTTP-layer evidence may receive the POST.
        assert!(ProtocolDetector::ipp_probe_allowed(8080, true));
    }

    #[test]
    fn raw_detection_is_passive_only() {
        // A PJL/JetDirect greeting is honest passive evidence.
        let banner_hit =
            ProtocolDetector::detect_raw(9100, b"HP JetDirect\r\n\x1B%-12345X@PJL INFO ID");
        let hit = banner_hit.expect("banner evidence");
        assert_eq!(hit.protocol, "RAW/JetDirect");
        assert_eq!(hit.port, 9100);
        assert!(hit.confidence >= 80, "passive banner is strong evidence");
        assert!(hit.reason.contains("passive"));

        // Empty greeting on a non-JetDirect port: NO evidence at all.
        assert!(ProtocolDetector::detect_raw(8080, b"").is_none());

        // JetDirect-range port with no greeting: weak prior only.
        let weak = ProtocolDetector::detect_raw(9101, b"").expect("port prior");
        assert_eq!(weak.confidence, 44);
        assert!(weak.reason.contains("no active PJL probe"));

        // A random port with a non-printer greeting: no evidence.
        assert!(ProtocolDetector::detect_raw(8080, b"nginx welcome").is_none());
    }

    #[test]
    fn http_traits_classification_is_read_only() {
        // The classifier must never need to write: it consumes a captured
        // response and returns None for non-HTTP evidence.
        assert!(ProtocolDetector::classify_http_traits(8080, None).is_none());
        assert!(ProtocolDetector::classify_http_traits(8080, Some(b"\x00\x01binary junk")).is_none());
        let generic = ProtocolDetector::classify_http_traits(8080, Some(b"HTTP/1.1 200 OK\r\n\r\nhi"))
            .expect("generic http");
        assert_eq!(generic.protocol, "HTTP Service");
        assert_eq!(generic.confidence, 18);
        let ui = ProtocolDetector::classify_http_traits(
            8080,
            Some(b"HTTP/1.1 200 OK\r\n\r\n<h1>Printer Status</h1>"),
        )
        .expect("printer ui");
        assert_eq!(ui.protocol, "HTTP Printer UI");
        assert_eq!(ui.confidence, 57);
    }
}
