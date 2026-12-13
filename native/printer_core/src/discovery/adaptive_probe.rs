//! Adaptive Protocol Discovery Intelligence for TolbaPrint.
//!
//! Algoritmic (behavioral) per-port service classification — NOT a fixed
//! port→protocol lookup table. Standard ports are *priors* (confidence hints
//! that add an evidence line and boost a matching classification); a strong
//! behavioral signature on ANY port still classifies.
//!
//! Probe ladder (every write is one of the documented read-only probes; print
//! data is NEVER sent anywhere during discovery):
//!   1. TCP connect + passive banner capture (listen without sending; services
//!      that greet — JetDirect boxes, TLS servers, banner services — are
//!      fingerprinted from what arrives).
//!   2. TLS: ONLY when the server spoke first with a 0x16 0x03 record header,
//!      a bounded rustls handshake is attempted. When the server is silent,
//!      TLS is honestly reported as "not tested".
//!   3. HTTP GET / HTTP/1.0 → status line, Server / WWW-Authenticate headers,
//!      Content-Type, body IPP magic → http / IPP-marker evidence + vendor
//!      identity hints.
//!   4. IPP POST (Content-Type: application/ipp, minimal Get-Printer-Attributes,
//!      op 0x000B, NO document, never Print-Job): a parseable IPP response
//!      (0x01 0x01 magic + status + attribute groups) CONFIRMS IPP on any port
//!      and yields printer-name / printer-make-and-model identity hints.
//!      The POST is withheld unless the GET stage proved an HTTP-layer service,
//!      so binary IPP bytes are never fed to a raw print channel.
//!   5. LPD queue state: RFC 1179 op 03 (send queue state, short) with a
//!      standard queue name - NEVER op 01, which is "print any waiting jobs" -
//!      and the reply parsed as a 6.2 message. A decoded queue state is LPD
//!      evidence; a bare status byte is an answer that identifies nothing.
//!   6. RAW/JetDirect candidate: port accepts TCP, stays open, no banner, no
//!      HTTP response, no LPD queue state, tolerates probe bytes silently → weak
//!      "raw-jetdirect-candidate" with honest caveat evidence; the 9100-9107
//!      port prior boosts it.
//!   7. Unknown: probes tried but nothing matched → honest "unknown" with the
//!      list of what was tried.
//!   8. eSCL / AirScan (§51.12): on a port whose GET already proved HTTP, one
//!      read-only GET per eSCL path (/eSCL/ScannerCapabilities,
//!      /eSCL/ScannerStatus). Only an HTTP 2xx carrying an eSCL document counts;
//!      a 404, an auth prompt, an HTML page or silence is recorded as "no
//!      scanner", never as a scanner.
//!   9. SLP (§51.5): port 427 answers over UDP, so a TCP connect to it proves
//!      nothing. `adaptive_probe_many` sends one bounded SLPv2 service request
//!      per host, beside the TCP workers, and records the reply host-wide.
//!      Stages 8 and 9 add capability evidence only — they never rename the
//!      classification, so an open port still cannot become a protocol.
//!
//! Hard timeouts everywhere: the whole probe runs under an overall deadline
//! (timeout_ms + grace); every socket read/write is bounded by the remaining
//! budget, so a slow/silent server can never make the probe hang.
//!
//! This file is intentionally self-contained (no crate-internal imports) so
//! the wire tests can compile it verbatim via `#[path]` — same strategy as
//! tests/support — and assert against the exact code that ships in the cdylib.

use serde::Serialize;
use std::io::{ErrorKind, Read, Write};
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use crate::probe_guard::{self, ProbeKind};

// ---------------------------------------------------------------------------
// Tunables
// ---------------------------------------------------------------------------

/// Classification confidence never reaches 100 — honest room for surprises.
const CONFIDENCE_CAP: u8 = 98;
/// Passive banner listen window (server-greeting capture, no bytes sent).
const BANNER_WINDOW: Duration = Duration::from_millis(350);
/// After the first received byte, wait this long for more before treating
/// the message as complete (small replies don't burn the whole window).
const SETTLE_WINDOW: Duration = Duration::from_millis(150);
/// Grace added on top of timeout_ms to form the overall probe deadline.
const BUDGET_GRACE: Duration = Duration::from_millis(600);
/// The eSCL / AirScan endpoints §51.12 names. A multifunction device answers one of
/// them with an eSCL document; a plain printer answers 404 or nothing, and both of those
/// are recorded as "no scanner" — a scanner is never shown as available unless it was
/// actually detected.
const ESCL_PATHS: [&str; 2] = ["/eSCL/ScannerCapabilities", "/eSCL/ScannerStatus"];

/// RFC 2608 SLPv2 runs on UDP 427. §51.5 names 427 among the ports whose answer must be
/// recorded, and 427 answers datagrams, not TCP connections.
const SLP_PORT: i32 = 427;

/// RFC 1179 5.1: op 01 is "print any waiting jobs ... This command starts the
/// printing process if it not already running", so a discovery scan that sent
/// it could put paper through a device that has a queue of that name. Discovery
/// sends only the read-only form: op 03, send queue state (short). No other LPD
/// operator byte may be written from this file.
const LPD_OP_SEND_QUEUE_STATE_SHORT: u8 = 0x03;
/// RFC 1179 6.2: 0x00 then the queue state, or 0x01 then a diagnostic line.
const LPD_STATUS_OK: u8 = 0x00;
const LPD_STATUS_DIAGNOSTIC: u8 = 0x01;
/// Standard RFC 1179 queue names, asked in this order. The app cannot know a
/// printer's queue name before the printer has spoken, so these are a
/// documented guess and not knowledge of this device: the reply decides, and
/// every evidence line names the queue that was asked. `lp` is RFC 1179's own
/// example. Asking again is bounded by the reply - see
/// `probe_lpd_queue_state`.
const LPD_QUEUE_NAMES: [&str; 5] = ["lp", "print", "PASSTHRU", "raw", "auto"];
/// Max ports probed concurrently by `adaptive_probe_many`.
const MAX_CONCURRENCY: usize = 8;
/// Hard sanity clamp on caller-provided timeouts.
const MAX_TIMEOUT_MS: i32 = 30_000;

// ---------------------------------------------------------------------------
// What a reply contained
// ---------------------------------------------------------------------------

/// Doc 08 section 1: what a probe answer actually contained.
///
/// `ProbeReport::protocol` is a label, and a label is not evidence. This is the
/// evidence: every variant is produced by a parser that read bytes off the
/// wire, and the variant names the one conclusion that parser was allowed to
/// draw from them. An open port produces exactly one variant, `ConnectOnly`,
/// and neither predicate below accepts it.
///
/// Two identifying variants can only be built through their constructors
/// ([`AnswerContent::printer_attributes`], [`AnswerContent::pjl_info_id`])
/// because their conditions are load-bearing: an identifying answer is the
/// only thing that may clear a not-a-printer label. `LpdQueueState`'s
/// condition is the shape of a multi-line RFC 1179 6.2 reply, which only the
/// parser that read it can witness, so that condition is stated where the
/// parser builds the value.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AnswerContent {
    /// An IPP/IPPS Get-Printer-Attributes reply: status 0x0000-0x00FF,
    /// attribute groups decoded, and at least one of `printer-name` or
    /// `printer-make-and-model` decoded non-empty. Those two are the only
    /// attributes the request asks for (`build_ipp_get_printer_attributes_request`).
    PrinterAttributes(PrinterAttributes),
    /// A parseable IPP header (0x01 0x01 or 0x01 0x02, at least 8 bytes) with
    /// no printer-description attribute decoded, or a non-success status.
    /// Answering as IPP is not describing a printer.
    IppStatusOnly(u16),
    /// An HTTP response that mentions IPP (content-type `application/ipp`,
    /// status 426, or an IPP-magic body) with no POST confirmation. Nothing was
    /// asked of the IPP layer, so nothing about a printer was answered.
    IppGetMarkers,
    /// A reply that parses as `@PJL INFO ID`, carrying the model string the
    /// device stated.
    PjlInfoReply(PjlInfoId),
    /// A well-formed RFC 1179 6.2 reply to op 03 or 04: a 0x00 status byte,
    /// then the queue-name line and zero or more job lines, each LF-terminated,
    /// ending with an empty line; or 0x01 followed by a diagnostic line.
    LpdQueueState(LpdQueueState),
    /// A bare status byte with no message: the whole of what the probe gets
    /// from an LPD-style service that will not say more. An answer that said
    /// nothing identifies nothing.
    ///
    /// This byte is read here and nowhere else. Decoding it in the app is what this boundary
    /// exists to stop - `PrinterNetworkTools.requireAck` used to read it in Kotlin and the engine
    /// never saw it. `fingerprint::signals_from_probe` is what turns it into a signal, so a second
    /// reader outside the engine would be a second rule about what the byte means.
    LpdAck(u8),
    /// HTTP body text naming a printer model.
    WebPageModelText(String),
    /// The device announced a raw print service about itself (mDNS
    /// `pdl-datastream` / `pdl=application/postscript`, or a protocol hint
    /// carried with the announcement). An announcement is a claim the device
    /// makes about itself, which is a different claim from an open port
    /// accepting a connection: it may add weight and may make a host
    /// printer-related when nothing contradicts it, and it is not an answer to
    /// a question, so it does not identify.
    PdlDatastreamAnnounced,
    /// Bytes the server sent unasked.
    Banner,
    /// TCP connect succeeded, with or without our probe bytes tolerated, and
    /// nothing decoded. An open port is not an answer.
    ConnectOnly,
    /// Bytes came back and nothing decoded.
    Unparsed,
}

/// A decoded IPP Get-Printer-Attributes answer. At least one of the two fields
/// is non-empty, and [`AnswerContent::printer_attributes`] is the only way to
/// build one: an empty attribute is an absent attribute, and a header with no
/// attribute groups is `IppStatusOnly`, never this.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PrinterAttributes {
    pub printer_name: Option<String>,
    pub make_and_model: Option<String>,
}

/// A decoded `@PJL INFO ID` answer: the model string the device stated,
/// non-empty and trimmed by construction.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PjlInfoId(pub String);

/// A decoded RFC 1179 6.2 queue-state reply.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LpdQueueState {
    /// The queue the reply describes, when the reply names one.
    pub queue: Option<String>,
    /// How many job lines the reply carried (zero is a valid, empty queue).
    pub job_lines: usize,
}

impl AnswerContent {
    /// The only way to build [`AnswerContent::PrinterAttributes`].
    ///
    /// Returns `None` unless at least one of the two attributes the request
    /// asked for came back non-empty. Values are trimmed, and a blank value is
    /// treated as absent, so a reply that echoes whitespace cannot become an
    /// identifying answer.
    pub fn printer_attributes(
        printer_name: Option<String>,
        make_and_model: Option<String>,
    ) -> Option<Self> {
        fn clean(value: Option<String>) -> Option<String> {
            value
                .map(|v| v.trim().to_string())
                .filter(|v| !v.is_empty())
        }
        let name = clean(printer_name);
        let model = clean(make_and_model);
        if name.is_none() && model.is_none() {
            return None;
        }
        Some(AnswerContent::PrinterAttributes(PrinterAttributes {
            printer_name: name,
            make_and_model: model,
        }))
    }

    /// The only way to build [`AnswerContent::PjlInfoReply`]. An empty or blank
    /// model string is not a reply, and an echo of our own bytes is not a reply
    /// at all - that decision belongs to the parser that read them.
    pub fn pjl_info_id(model: String) -> Option<Self> {
        let model = model.trim().to_string();
        if model.is_empty() {
            None
        } else {
            Some(AnswerContent::PjlInfoReply(PjlInfoId(model)))
        }
    }
}

/// Doc 08 section 0: the only thing that may clear a not-a-printer label, and
/// the only thing that may lift a device on the strength of one answer.
/// True for exactly the three variants a device produces by describing itself.
pub fn identifies_as_printer(content: &AnswerContent) -> bool {
    matches!(
        content,
        AnswerContent::PrinterAttributes(_)
            | AnswerContent::PjlInfoReply(_)
            | AnswerContent::LpdQueueState(_)
    )
}

/// Doc 08 section 0: may add evidence weight, and may make a host
/// printer-related when nothing contradicts it, and can never clear a verdict.
/// Every variant that identifies is also a signal; `ConnectOnly` and `Unparsed`
/// add nothing at all.
pub fn is_printer_signal(content: &AnswerContent) -> bool {
    identifies_as_printer(content)
        || matches!(
            content,
            AnswerContent::WebPageModelText(_)
                | AnswerContent::PdlDatastreamAnnounced
                | AnswerContent::Banner
                | AnswerContent::IppStatusOnly(_)
                | AnswerContent::LpdAck(_)
        )
}

/// Where a raw-channel support claim came from. Main's ruling (12:34): the flag
/// records its provenance, so a later scan that finds silence cannot quietly
/// overwrite a known-supported raw channel with unknown. The three states are
/// distinct on purpose - "we were told", "we asked and were answered", and
/// "nothing" - because collapsing the last two is how an unknown becomes a no.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum RawSupportSource {
    /// The device announced a raw print service about itself over mDNS
    /// (`pdl-datastream` / `pdl=application/postscript`). An announcement is
    /// the device declaring a capability unprompted, which is stronger evidence
    /// than an open port and weaker than an answer to our question. This probe
    /// cannot witness it; the mDNS path can.
    Announcement,
    /// A read-only `@PJL INFO ID` reply parsed on this port: we asked what the
    /// device is and it answered with its model.
    PjlInfoReply,
}

// ---------------------------------------------------------------------------
// Public report
// ---------------------------------------------------------------------------

/// Evidence-fused classification result for one host:port.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProbeReport {
    pub port: u16,
    /// "ipp" | "http" | "lpd" | "raw-jetdirect-candidate" | "tls" | "unknown"
    /// | "closed" | "unreachable"
    pub protocol: String,
    /// "print" | "web" | "unknown" | "unreachable"
    pub protocol_family: String,
    pub is_printer_related: bool,
    /// 0-100, capped at 98: honest classification confidence.
    pub confidence: u8,
    /// Every probe step and its outcome, in order.
    pub evidence: Vec<String>,
    /// Sanitized passive greeting bytes ("" when the server stayed silent).
    pub service_banner: String,
    /// Vendor/feature tokens + IPP printer-name / make-and-model values.
    pub printer_identity_hints: Vec<String>,
    /// Confirmed IPP POST target, or "/" for HTTP, when known.
    pub endpoint_path: Option<String>,
    pub supports_ipp: bool,
    pub supports_raw: bool,
    /// Where `supports_raw` came from, or `None` when nothing claimed it. A
    /// scan that finds silence reports `None` and must not be read as "not
    /// supported": it is the absence of a claim, not a claim of absence.
    pub raw_support_source: Option<RawSupportSource>,
    pub supports_lpd: bool,
    /// True only when a read-only `@PJL INFO ID` reply parsed on a channel that
    /// was already known to be an open raw print channel. Never set from a port
    /// being open, and never set from the word "PJL" in text.
    pub supports_pjl: bool,
    pub supports_tls: bool,
    /// §51.12: an eSCL / AirScan endpoint answered with an eSCL document on this port.
    pub supports_escl: bool,
    /// The eSCL path that answered, when one did.
    pub escl_path: Option<String>,
    /// §51.5: the host answered an SLPv2 service request on UDP 427. This is a host-level
    /// fact stamped on every report of that host, never a per-port claim; a single-port
    /// `adaptive_probe` never sends the datagram, so it always reports false.
    pub slp_answered: bool,
    /// Truncated sanitized response snippets per probe stage.
    pub raw_snippets: Vec<String>,
    /// Doc 08 / doc 12 step 4: the verdict, and the only identity fact that crosses to
    /// Kotlin. True when the answer this port produced is one that describes the device
    /// ([`identifies_as_printer`]). A row adopts a device on this and on nothing else: not
    /// on `is_printer_related`, which a vendor OUI can set, and never on `confidence`,
    /// which is what let an open raw port stand in for an answer. The answer itself stays
    /// in Rust - [`ProbeReport::answer`] is skipped on the wire - so no Kotlin reader can
    /// re-decide the verdict.
    pub identifies_as_printer: bool,
    /// Doc 08 / doc 12 step 4: true on exactly the report `adoption::adopt_for_row` chose for
    /// this host, and false on every other one. The engine stamps it at the JNI boundary, so the
    /// ordering rule - variant order, then the lowest port - exists in one place and Kotlin
    /// receives an answer rather than a rule. A host that identified nothing has no adopted
    /// report at all.
    pub adopted: bool,
    /// Doc 08 / doc 12 step 2: the decoded answer this port produced, when one was
    /// decoded. Carried inside Rust only, and skipped on the wire on purpose: the
    /// content is what the verdict is computed from, and every field that crosses to
    /// Kotlin is a field Kotlin can re-decide. The classification above reads it; the
    /// verdict entry point reads it; nothing serialises it.
    #[serde(skip)]
    pub answer: Option<AnswerContent>,
}

/// The name of the answer kind, for the report's own label. "" when nothing was decoded.
pub fn answer_kind_name(answer: Option<&AnswerContent>) -> String {
    match answer {
        None => "",
        Some(AnswerContent::PrinterAttributes(_)) => "PrinterAttributes",
        Some(AnswerContent::IppStatusOnly(_)) => "IppStatusOnly",
        Some(AnswerContent::IppGetMarkers) => "IppGetMarkers",
        Some(AnswerContent::PjlInfoReply(_)) => "PjlInfoReply",
        Some(AnswerContent::LpdQueueState(_)) => "LpdQueueState",
        Some(AnswerContent::LpdAck(_)) => "LpdAck",
        Some(AnswerContent::WebPageModelText(_)) => "WebPageModelText",
        Some(AnswerContent::PdlDatastreamAnnounced) => "PdlDatastreamAnnounced",
        Some(AnswerContent::Banner) => "Banner",
        Some(AnswerContent::ConnectOnly) => "ConnectOnly",
        Some(AnswerContent::Unparsed) => "Unparsed",
    }
    .to_string()
}

impl ProbeReport {
    /// A report for one port with nothing observed yet. `pub(crate)` so the boundary's
    /// tests can build a report the way the ladder does instead of naming every field.
    pub(crate) fn empty(port: u16) -> Self {
        Self {
            port,
            protocol: "unknown".to_string(),
            protocol_family: "unknown".to_string(),
            is_printer_related: false,
            confidence: 0,
            evidence: Vec::new(),
            service_banner: String::new(),
            printer_identity_hints: Vec::new(),
            endpoint_path: None,
            supports_ipp: false,
            supports_raw: false,
            raw_support_source: None,
            supports_lpd: false,
            supports_pjl: false,
            supports_tls: false,
            supports_escl: false,
            escl_path: None,
            slp_answered: false,
            raw_snippets: Vec::new(),
            identifies_as_printer: false,
            adopted: false,
            answer: None,
        }
    }
}

// ---------------------------------------------------------------------------
// Entry points
// ---------------------------------------------------------------------------

/// Behaviorally classifies one host:port. Never panics, never hangs: the whole
/// ladder runs under `timeout_ms + grace` and every write is a documented
/// read-only probe (HTTP GET, IPP Get-Printer-Attributes POST, RFC 1179 op 03
/// queue state, TLS ClientHello only after a server-first 0x16 0x03 record).
pub fn adaptive_probe(host: &str, port: i32, timeout_ms: i32) -> ProbeReport {
    let started = Instant::now();
    let timeout = timeout_ms.clamp(100, MAX_TIMEOUT_MS) as u32;
    let host_clean = host.trim().trim_end_matches('.').to_string();
    let port_u16 = u16::try_from(port).ok().filter(|p| (1..=65535).contains(p));

    let mut report = ProbeReport::empty(port_u16.unwrap_or(0));

    if host_clean.is_empty() {
        report.protocol = "unreachable".to_string();
        report.protocol_family = "unreachable".to_string();
        report.evidence.push("host: empty — nothing to probe".to_string());
        return report;
    }
    let port_u16 = match port_u16 {
        Some(p) => p,
        None => {
            report.protocol = "closed".to_string();
            report.protocol_family = "unreachable".to_string();
            report
                .evidence
                .push(format!("port: {port} outside 1..=65535 — not probeable"));
            return report;
        }
    };
    report.port = port_u16;

    let addr: SocketAddr = match format!("{host_clean}:{port_u16}")
        .to_socket_addrs()
        .ok()
        .and_then(|mut addrs| addrs.next())
    {
        Some(addr) => addr,
        None => {
            report.protocol = "unreachable".to_string();
            report.protocol_family = "unreachable".to_string();
            report.evidence.push(format!(
                "dns: could not resolve host \"{host_clean}\" — nothing probed"
            ));
            return report;
        }
    };

    let budget_end = started + Duration::from_millis(timeout as u64) + BUDGET_GRACE;

    // ---- stage 1: connect + passive banner (no bytes sent) ----------------
    let mut stream = match connect_bounded(&addr, budget_end, timeout) {
        Ok(stream) => stream,
        Err(fail) => {
            match fail {
                ConnectFail::Refused => {
                    report.protocol = "closed".to_string();
                    report.protocol_family = "unreachable".to_string();
                    report
                        .evidence
                        .push("tcp: connect refused (port closed)".to_string());
                }
                other => {
                    report.protocol = "unreachable".to_string();
                    report.protocol_family = "unreachable".to_string();
                    report
                        .evidence
                        .push(format!("tcp: {}", other.describe()));
                }
            }
            finalize_report(&mut report, Vec::new());
            return report;
        }
    };
    report
        .evidence
        .push(format!("tcp: connected to {host_clean}:{port_u16} (port open)"));

    let banner_window = budget_end
        .saturating_duration_since(Instant::now())
        .min(BANNER_WINDOW);
    let (banner, banner_end) = read_settled(&mut stream, banner_window, SETTLE_WINDOW, 1024);

    let tls_shaped = banner.len() >= 2 && banner[0] == 0x16 && banner[1] == 0x03;
    report.service_banner = sanitize_snippet(&banner, 200);
    match banner_end {
        ReadEnd::Data => {
            report.evidence.push(format!(
                "banner: passive greeting received ({} bytes) — no probe bytes sent",
                banner.len()
            ));
        }
        ReadEnd::Eof => report
            .evidence
            .push("banner: server closed connection without greeting".to_string()),
        ReadEnd::Reset => report
            .evidence
            .push("banner: connection reset while waiting for greeting".to_string()),
        ReadEnd::Silence => report.evidence.push(
            "banner: no greeting within 350ms window (server silent on connect; connection stayed open)"
                .to_string(),
        ),
        ReadEnd::Error => report
            .evidence
            .push("banner: read error while waiting for greeting".to_string()),
    }
    if !banner.is_empty() {
        report.raw_snippets.push(format!("banner: {}", report.service_banner));
    }

    // ---- stage 2: TLS — only when the server spoke first ------------------
    if tls_shaped {
        report
            .evidence
            .push("tls: server-first TLS record detected (0x16 0x03...)".to_string());
        let note = attempt_tls_handshake(&mut stream, &banner, &host_clean, budget_end);
        report.evidence.push(format!("tls: {note}"));
        report.evidence.push(
            "http: GET probe skipped (TLS record detected; plaintext probes withheld)".to_string(),
        );
        report.evidence
            .push("ipp: POST probe skipped (TLS record detected)".to_string());
        report
            .evidence
            .push("lpd: probe skipped (TLS record detected)".to_string());
        drop(stream);
        let hints = scan_vendor_tokens(&report.service_banner);
        report.protocol = "tls".to_string();
        report.protocol_family = "web".to_string();
        report.supports_tls = true;
        report.is_printer_related = !hints.is_empty();
        report.confidence = clamp_conf(85 + if hints.is_empty() { 0 } else { 5 });
        apply_priors(&mut report, port_u16);
        finalize_report(&mut report, hints);
        return report;
    }
    drop(stream);
    report.evidence.push(
        "tls: not tested (server did not speak first; passive-only TLS check)".to_string(),
    );

    // ---- stage 3: HTTP GET ------------------------------------------------
    let mut get_view: Option<HttpView> = None;
    let mut get_junk: Option<(String, usize)> = None;
    let mut get_end = ReadEnd::Silence;

    if Instant::now() < budget_end {
        match connect_bounded(&addr, budget_end, timeout) {
            Ok(mut s) => {
                let request = build_get_request(&host_clean);
                match write_all_bounded(&mut s, ProbeKind::HttpRead, request.as_bytes(), budget_end) {
                    Ok(()) => {
                        // No stage may take more than half of what is left.
                        // The LPD and PJL stages run after this one, and a GET
                        // that consumed the whole budget would leave them no
                        // time to ask at all - which would make the PJL stage
                        // unreachable on exactly the silent channels it is for.
                        let remaining = budget_end.saturating_duration_since(Instant::now());
                        let window = remaining
                            .min(Duration::from_millis((timeout as u64).max(400)))
                            .min(remaining / 2);
                        let (resp, end) = read_settled(&mut s, window, SETTLE_WINDOW, 4096);
                        get_end = end;
                        match parse_http_view(&resp) {
                            Some(view) => get_view = Some(view),
                            None if !resp.is_empty() => {
                                get_junk = Some((sanitize_snippet(&resp, 160), resp.len()))
                            }
                            None => {}
                        }
                    }
                    Err(e) => report
                        .evidence
                        .push(format!("http: GET write failed ({e})")),
                }
            }
            Err(fail) => report
                .evidence
                .push(format!("http: GET probe {}", fail.describe())),
        }
    } else {
        report
            .evidence
            .push("http: GET probe skipped (time budget exhausted)".to_string());
    }

    let mut get_ipp_signals = false;
    // Doc 08: what the IPP answer contained, which is what the classification
    // reads. The protocol label and the identity hints are not the decision.
    let mut ipp_content: Option<AnswerContent> = None;
    match &get_view {
        Some(view) => {
            let server_part = view
                .server
                .as_ref()
                .map(|s| format!(", Server: {s}"))
                .unwrap_or_default();
            report
                .evidence
                .push(format!("http: GET / → HTTP {}{server_part}", view.status));
            report
                .raw_snippets
                .push(format!("http-get: {}", summarize_view(view)));
            if view.status == 426
                || view
                    .content_type
                    .as_deref()
                    .map(|ct| ct.to_ascii_lowercase().contains("application/ipp"))
                    .unwrap_or(false)
                || view.body_ipp_magic
            {
                get_ipp_signals = true;
                if ipp_content.is_none() {
                    ipp_content = Some(AnswerContent::IppGetMarkers);
                }
                report.evidence.push(
                    "ipp: GET response exhibits IPP markers (application/ipp content-type, 426 upgrade, or IPP magic body)"
                        .to_string(),
                );
            }
        }
        None => match &get_junk {
            Some((snippet, len)) => report.evidence.push(format!(
                "http: GET / → non-HTTP reply ({len} bytes): \"{snippet}\""
            )),
            None => match get_end {
                ReadEnd::Silence => report.evidence.push(
                    "http: GET / → no response within window (connection stayed open; probe bytes tolerated)"
                        .to_string(),
                ),
                ReadEnd::Eof => report
                    .evidence
                    .push("http: GET / → connection closed without response".to_string()),
                ReadEnd::Reset => report
                    .evidence
                    .push("http: GET / → connection reset after request".to_string()),
                ReadEnd::Error => report
                    .evidence
                    .push("http: GET / → read error".to_string()),
                ReadEnd::Data => {}
            },
        },
    }

    // ---- stage 4: IPP POST (Get-Printer-Attributes only) ------------------
    let mut post_confirm: Option<PostConfirm> = None;
    // Where the IPP question was asked. Separate from `post_confirm` because an
    // answer that does not identify still came from a path, and losing the path
    // would be losing a fact we observed.
    let mut post_path: Option<String> = None;

    if get_view.is_some() && Instant::now() < budget_end {
        let candidates: [&str; 2] = if get_ipp_signals {
            ["/", "/ipp/print"]
        } else {
            ["/ipp/print", "/"]
        };
        let ipp_body = build_ipp_get_printer_attributes_request(&host_clean, port_u16, "/ipp/print");
        for path in candidates {
            if Instant::now() >= budget_end {
                report
                    .evidence
                    .push("ipp: POST probe stopped (time budget exhausted)".to_string());
                break;
            }
            match probe_ipp_post(&addr, &host_clean, port_u16, path, &ipp_body, budget_end, timeout)
            {
                PostOutcome::Attributes(parsed) => {
                    report.evidence.push(format!(
                        "ipp: POST {path} → valid IPP response ({}) — protocol confirmed on any port",
                        ipp_status_text(parsed.status)
                    ));
                    if let Some(name) = &parsed.printer_name {
                        report
                            .evidence
                            .push(format!("ipp: printer-name=\"{name}\""));
                    }
                    if let Some(model) = &parsed.make_model {
                        report
                            .evidence
                            .push(format!("ipp: printer-make-and-model=\"{model}\""));
                    }
                    report.raw_snippets.push(format!(
                        "ipp-body: status=0x{:04X} printer-name={:?} make-model={:?}",
                        parsed.status, parsed.printer_name, parsed.make_model
                    ));
                    ipp_content = Some(ipp_answer_content(&parsed));
                    post_path = Some(path.to_string());
                    post_confirm = Some(PostConfirm {
                        status: parsed.status,
                        printer_name: parsed.printer_name,
                        make_model: parsed.make_model,
                    });
                    break;
                }
                PostOutcome::StatusOnly(parsed) => {
                    // Doc 08 section 1: it answered as IPP and described no
                    // printer. That is evidence the protocol is here and is not
                    // evidence of what the device is, so the line says exactly
                    // that and the ladder stops - another path would get the
                    // same header.
                    report.evidence.push(format!(
                        "ipp: POST {path} → IPP header parsed ({}) with no printer-name or printer-make-and-model — an answer that does not identify",
                        ipp_status_text(parsed.status)
                    ));
                    ipp_content = Some(ipp_answer_content(&parsed));
                    post_path = Some(path.to_string());
                    break;
                }
                PostOutcome::NoIpp(note) => {
                    report.evidence.push(format!("ipp: POST {path} → {note}"));
                    // Keep trying only while the server clearly answers HTTP
                    // with a routable "not here" — silence/junk stops the ladder.
                    if !note.starts_with("HTTP") {
                        break;
                    }
                }
            }
        }
    } else if get_view.is_none() {
        report.evidence.push(
            "ipp: POST probe skipped (no HTTP-layer evidence; binary IPP withheld from non-HTTP channel)"
                .to_string(),
        );
    }

    // ---- stage 5: LPD queue-state probe (read-only) ------------------------
    // RFC 1179 op 03 only: op 01 is "print any waiting jobs", so discovery may
    // never send it, on any port, for any reason.
    let lpd_content = probe_lpd_queue_state(&addr, budget_end, timeout, &mut report);

    // ---- stage 5b: eSCL / AirScan (read-only GET) -------------------------
    // §51.12: only a port that already proved it speaks HTTP is asked for a scanner
    // endpoint, so a path request never reaches a raw print channel. Two GETs at most,
    // both bounded by the same deadline as every other probe.
    let mut escl_confirmed: Option<String> = None;
    if get_view.is_some() {
        match probe_escl(&addr, &host_clean, port_u16, budget_end, timeout) {
            Some((path, note)) => {
                report.evidence.push(format!(
                    "escl: GET {path} → {note} — scanner endpoint confirmed"
                ));
                escl_confirmed = Some(path);
            }
            // A probe that ran out of time never asked, so it must not say the device
            // "did not answer": that would read as evidence of no scanner.
            None if Instant::now() + Duration::from_millis(80) >= budget_end => {
                report.evidence.push(
                    "escl: not probed, the time budget ran out before the eSCL GETs - scanner support unknown"
                        .to_string(),
                )
            }
            None => report.evidence.push(
                "escl: no eSCL endpoint answered (/eSCL/ScannerCapabilities, /eSCL/ScannerStatus) — no scanner claimed"
                    .to_string(),
            ),
        }
    } else {
        report
            .evidence
            .push("escl: probe skipped (no HTTP-layer evidence on this port)".to_string());
    }

    // ---- identity hints (read by stage 6's guard and by the ladder) --------
    let ipp_identity = post_confirm.as_ref().map(|p| (&p.printer_name, &p.make_model));
    let junk_text = get_junk.as_ref().map(|(snippet, _)| snippet.as_str());
    let mut hints = collect_identity_hints(
        &report.service_banner,
        get_view.as_ref(),
        junk_text,
        ipp_identity,
    );

    // ---- stage 6: PJL INFO ID (read-only, raw channels only) --------------
    // Doc 08 section 3: the stage runs only on a port already classified as an
    // open raw channel, so PJL bytes are never sent to a web, IPP or LPD
    // service. INFO ID is a query; it prints nothing.
    let mut pjl_content: Option<AnswerContent> = None;
    if get_view.is_none() && lpd_content.is_none() && is_open_raw_channel(&get_end, &banner_end, !hints.is_empty())
    {
        pjl_content = probe_pjl_info_id(&addr, budget_end, timeout, &mut report);
    } else {
        report.evidence.push(
            "pjl: not probed (this channel is not an open raw channel; PJL bytes are never sent to a web, IPP or LPD service)"
                .to_string(),
        );
    }
    if let Some(AnswerContent::PjlInfoReply(id)) = &pjl_content {
        if !hints.iter().any(|h| h.eq_ignore_ascii_case(&id.0)) {
            hints.push(id.0.clone());
        }
    }

    // ---- classification: behavioral evidence fusion -----------------------

    let (protocol, family, related, confidence, flags, endpoint_path) = classify_findings(
        &banner_end,
        get_view.as_ref(),
        &get_end,
        post_confirm.as_ref(),
        post_path.as_deref(),
        ipp_content.as_ref(),
        lpd_content.as_ref(),
        pjl_content.as_ref(),
        !hints.is_empty(),
    );

    report.protocol = protocol;
    report.protocol_family = family;
    report.is_printer_related = related;
    report.supports_ipp = flags.ipp;
    // One expression sets the boolean and its provenance, so the two cannot
    // drift. The probe can witness exactly one source: a PJL INFO ID reply.
    // `Announcement` is filled by the mDNS path, and adoption is where the two
    // meet and where "never overwrite a known support with unknown" is enforced.
    report.raw_support_source = if flags.raw {
        Some(RawSupportSource::PjlInfoReply)
    } else {
        None
    };
    report.supports_raw = report.raw_support_source.is_some();
    report.supports_lpd = flags.lpd;
    // Doc 08 section 4b: a flag may only be set from an answer that identifies,
    // and a PJL INFO ID reply is the device stating its own model.
    report.supports_pjl = matches!(pjl_content.as_ref(), Some(content) if identifies_as_printer(content));
    report.supports_tls = flags.tls;
    report.endpoint_path = endpoint_path;
    report.confidence = clamp_conf(confidence);

    // §51.12: an eSCL document is the device itself saying it can scan. It is a capability,
    // not a printing protocol, so it never renames the classification — it records the flag
    // and the path that answered, and lifts an otherwise weak host to printer-family
    // evidence. Nothing here is set unless a real eSCL document came back.
    if let Some(path) = escl_confirmed {
        report.supports_escl = true;
        report.escl_path = Some(path);
        if !report.is_printer_related {
            report.is_printer_related = true;
            report.evidence.push(
                "escl: an eSCL answer is a multifunction-device answer, so the host is printer-family"
                    .to_string(),
            );
        }
        if report.confidence < 70 {
            report.confidence = 70;
            report
                .evidence
                .push("escl: confidence raised to 70 by the scanner endpoint answer".to_string());
        }
    }

    // Honest caveat for the weakest classification in the ladder.
    if report.protocol == "raw-jetdirect-candidate" {
        report.evidence.push(
            "raw-jetdirect-candidate: open TCP port that stayed silent through all probe bytes — inherently weak evidence; confirm before printing"
                .to_string(),
        );
    }

    // Doc 08 / doc 12 step 2: the answer this port produced leaves the ladder with the
    // report, so the verdict is computed from the content rather than from the protocol
    // label. The three stages are mutually exclusive - PJL runs only when there is no
    // GET view and no LPD content - so at most one of these is set and this chain is not
    // a precedence rule. A host has many ports and the verdict folds over all of them.
    report.answer = lpd_content.or(pjl_content).or(ipp_content);
    stamp_identity_verdict(&mut report);

    // Priors last: they boost the already-computed confidence.
    apply_priors(&mut report, port_u16);
    finalize_report(&mut report, hints);
    // Doc 12 step 3: while a classification scan is open, the answer kind is noted in Rust so the
    // §51 entry points can read it. Nothing about the answer crosses to Kotlin.
    //
    // This is the only place in the crate that notes an answer. It used to live in the loop inside
    // adaptive_probe_many, which meant the single-port entry answered the same question and recorded
    // nothing - so a caller that reached for the obvious function got a report with no evidence in
    // it and a band of UNKNOWN_DEVICE that looked like the device's fault. Both entries now note,
    // under the same guard, with the same value.
    if crate::discovery::fingerprint_answers::is_open() {
        crate::discovery::fingerprint_answers::note(
            host,
            report.port,
            &answer_kind_name(report.answer.as_ref()),
        );
    }
    report
}

/// Behaviorally classifies many ports with bounded concurrency (std threads,
/// cap 8). Ports come from the caller (e.g. port-scan results) — never
/// hardcoded. Duplicates and out-of-range ports are dropped, order preserved.
pub fn adaptive_probe_many(host: &str, ports: &[i32], timeout_ms: i32) -> Vec<ProbeReport> {
    let mut unique: Vec<i32> = Vec::new();
    let mut seen = std::collections::BTreeSet::new();
    for port in ports {
        if (1..=65535).contains(port) && seen.insert(*port) {
            unique.push(*port);
        }
    }
    if unique.is_empty() {
        return Vec::new();
    }

    let results: Arc<Vec<std::sync::Mutex<Option<ProbeReport>>>> = Arc::new(
        (0..unique.len())
            .map(|_| std::sync::Mutex::new(None))
            .collect(),
    );
    let next_index = Arc::new(AtomicUsize::new(0));
    let host = host.to_string();
    let worker_count = MAX_CONCURRENCY.min(unique.len());

    // §51.5: 427 answers over UDP, so the TCP workers never reach it. One datagram, one
    // bounded reply, run beside the workers so it adds no wall time; the bound is small
    // because an SLP answer arrives in milliseconds or not at all.
    let slp_host = host.clone();
    let slp_timeout = timeout_ms.clamp(200, 700);
    let slp_worker = std::thread::spawn(move || slp_probe(&slp_host, slp_timeout));

    let mut handles = Vec::with_capacity(worker_count);
    for _ in 0..worker_count {
        let host = host.clone();
        let ports = unique.clone();
        let results = Arc::clone(&results);
        let next_index = Arc::clone(&next_index);
        handles.push(std::thread::spawn(move || loop {
            let index = next_index.fetch_add(1, Ordering::SeqCst);
            if index >= ports.len() {
                break;
            }
            let report = adaptive_probe(&host, ports[index], timeout_ms);
            if let Ok(slot) = results[index].lock() {
                // &mut through Mutex — safe: one worker per index.
                let mut slot = slot;
                *slot = Some(report);
            }
        }));
    }
    for handle in handles {
        let _ = handle.join();
    }
    let slp_answered = slp_worker.join().unwrap_or(false);

    let mut out = Vec::with_capacity(unique.len());
    for slot in results.iter() {
        if let Ok(guard) = slot.lock() {
            if let Some(report) = guard.as_ref() {
                let mut report = report.clone();
                report.slp_answered = slp_answered;
                if slp_answered {
                    report.evidence.push(
                        "slp: UDP 427 answered an SLPv2 service request (host-level answer, not a TCP port)"
                            .to_string(),
                    );
                }
                out.push(report);
            }
        }
    }
    out
}

// ---------------------------------------------------------------------------
// Probe step helpers
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq)]
enum ReadEnd {
    /// Got at least one byte.
    Data,
    /// Peer closed (EOF).
    Eof,
    /// Window expired with no bytes (connection still open).
    Silence,
    Reset,
    Error,
}

enum ConnectFail {
    Refused,
    TimedOut,
    Other(String),
}

impl ConnectFail {
    fn describe(&self) -> String {
        match self {
            ConnectFail::Refused => "connect refused (port closed)".to_string(),
            ConnectFail::TimedOut => "connect timed out".to_string(),
            ConnectFail::Other(m) => format!("connect failed ({m})"),
        }
    }
}

fn connect_bounded(
    addr: &SocketAddr,
    budget_end: Instant,
    timeout_ms: u32,
) -> Result<TcpStream, ConnectFail> {
    let remaining = budget_end.saturating_duration_since(Instant::now());
    if remaining < Duration::from_millis(50) {
        return Err(ConnectFail::TimedOut);
    }
    let timeout = remaining.min(Duration::from_millis((timeout_ms as u64).max(300)));
    match TcpStream::connect_timeout(addr, timeout) {
        Ok(stream) => Ok(stream),
        Err(e) => match e.kind() {
            ErrorKind::ConnectionRefused => Err(ConnectFail::Refused),
            ErrorKind::TimedOut => Err(ConnectFail::TimedOut),
            _ => Err(ConnectFail::Other(e.to_string())),
        },
    }
}

/// Spec 51.4 (row 51.18): the only place this module writes to a socket. The bytes are checked
/// against the read-only probe list first, so a probe that is not on it is refused and nothing is
/// written; the error the caller records names the probe and the reason.
fn write_all_bounded(
    stream: &mut TcpStream,
    kind: ProbeKind,
    payload: &[u8],
    budget_end: Instant,
) -> Result<(), String> {
    if let Err(refusal) = probe_guard::check(kind, payload) {
        return Err(refusal.line());
    }
    let remaining = budget_end.saturating_duration_since(Instant::now());
    let _ = stream.set_write_timeout(Some(remaining.max(Duration::from_millis(50))));
    stream
        .write_all(payload)
        .and_then(|()| stream.flush())
        .map_err(|e| e.to_string())
}

/// Reads until the window expires, EOF/reset, `max_bytes`, or the stream goes
/// idle for `settle` after its first byte. Distinguishes silence (peer still
/// there, said nothing) from EOF (peer closed) — that difference drives the
/// raw-candidate heuristic and honest evidence lines.
fn read_settled(
    stream: &mut TcpStream,
    window: Duration,
    settle: Duration,
    max_bytes: usize,
) -> (Vec<u8>, ReadEnd) {
    let window_end = Instant::now() + window;
    let mut out: Vec<u8> = Vec::new();
    let mut settle_end: Option<Instant> = None;
    let end;
    let mut chunk = [0u8; 2048];

    loop {
        let now = Instant::now();
        let hard_end = settle_end.unwrap_or(window_end).min(window_end);
        if now >= hard_end || out.len() >= max_bytes {
            end = if out.is_empty() { ReadEnd::Silence } else { ReadEnd::Data };
            break;
        }
        let wait = hard_end.saturating_duration_since(now).max(Duration::from_millis(1));
        let _ = stream.set_read_timeout(Some(wait));
        match stream.read(&mut chunk) {
            Ok(0) => {
                end = if out.is_empty() { ReadEnd::Eof } else { ReadEnd::Data };
                break;
            }
            Ok(n) => {
                out.extend_from_slice(&chunk[..n]);
                if settle_end.is_none() {
                    settle_end = Some(Instant::now() + settle);
                }
                if out.len() >= max_bytes {
                    end = ReadEnd::Data;
                    break;
                }
            }
            Err(e) => match e.kind() {
                ErrorKind::WouldBlock | ErrorKind::TimedOut => {
                    end = if out.is_empty() { ReadEnd::Silence } else { ReadEnd::Data };
                    break;
                }
                ErrorKind::ConnectionReset => {
                    end = if out.is_empty() { ReadEnd::Reset } else { ReadEnd::Data };
                    break;
                }
                ErrorKind::Interrupted => continue,
                _ => {
                    end = if out.is_empty() { ReadEnd::Error } else { ReadEnd::Data };
                    break;
                }
            },
        }
    }
    (out, end)
}

fn build_get_request(host: &str) -> String {
    format!("GET / HTTP/1.0\r\nHost: {host}\r\nUser-Agent: TolbaPrintProbe/1.0\r\n\r\n")
}

// ---------------------------------------------------------------------------
// Stage 5: RFC 1179 queue state, read-only
// ---------------------------------------------------------------------------

// The acknowledgement byte of an LPD reply is read here, as the status byte of the 6.2 answer,
// and nowhere else. Kotlin used to carry its own `requireAck` that read the byte and threw on a
// non-zero; it had no caller and was deleted with the rest of the dead private members in
// PrinterNetworkTools.kt. That deletion was not because nothing called it - protocol bytes are the
// engine's, and a second reader of the same byte in Kotlin is the thing the boundary check exists
// to prevent. If an LPD acknowledgement ever needs reading for a print, it is read here.

/// The bytes of an RFC 1179 5.1 op 03 request: the operator byte, the queue
/// name, an LF. This and nothing else is what discovery may write to an LPD
/// port; op 01 is an instruction to print, not a query.
fn lpd_queue_state_request(queue: &str) -> Vec<u8> {
    let mut request = Vec::with_capacity(queue.len() + 2);
    request.push(LPD_OP_SEND_QUEUE_STATE_SHORT);
    request.extend_from_slice(queue.as_bytes());
    request.push(b'\n');
    request
}

/// Doc 08 section 1: what an RFC 1179 6.2 reply contained.
///
/// `None` means these bytes are not a 6.2 reply at all: a status byte other
/// than 0x00 or 0x01, or lines that never reach the terminating empty line.
/// `LpdAck` means a status byte with no message, which is an answer that said
/// nothing and therefore identifies nothing.
fn parse_lpd_queue_state(reply: &[u8]) -> Option<AnswerContent> {
    let (&status, rest) = reply.split_first()?;
    if status != LPD_STATUS_OK && status != LPD_STATUS_DIAGNOSTIC {
        return None;
    }
    if rest.is_empty() {
        return Some(AnswerContent::LpdAck(status));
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
        lines.push(sanitize_snippet(line, 120));
    }
    if !terminated {
        // A 0x01 diagnostic is one LF-terminated line. A 0x00 queue state is a
        // listing that only ends with an empty line, so without that terminator
        // the message is incomplete and is not a reply we may act on.
        if status == LPD_STATUS_DIAGNOSTIC && !lines.is_empty() {
            return Some(AnswerContent::LpdQueueState(LpdQueueState {
                queue: None,
                // A diagnostic is one line about our queue, not a listing.
                job_lines: 0,
            }));
        }
        return None;
    }
    if lines.is_empty() {
        // A status byte and the terminator, with nothing in between.
        return Some(AnswerContent::LpdAck(status));
    }
    let queue = if status == LPD_STATUS_OK {
        lines[0]
            .split_whitespace()
            .next()
            .map(|name| name.to_string())
    } else {
        None
    };
    // `LpdQueueState` counts job lines rather than carrying them, so the count
    // is what the reply's listing held after the queue-name line. Zero is a
    // real answer (an empty queue), which is why this is a count and not a bool.
    let job_lines = if status == LPD_STATUS_OK {
        lines.len().saturating_sub(1)
    } else {
        0
    };
    Some(AnswerContent::LpdQueueState(LpdQueueState {
        queue,
        job_lines,
    }))
}

/// Stage 5: ask for the queue state and read the answer.
///
/// The app cannot know a printer's queue name before the printer has spoken,
/// so the names asked are the standard RFC 1179 names in `LPD_QUEUE_NAMES`, in
/// order, and every evidence line names the queue that was asked. The next
/// name is tried only when the port answered and the answer was not a queue
/// state: silence ends the stage, because a channel that says nothing to op 03
/// will say nothing to a different name and asking again only spends the
/// sweep's budget; a decoded queue state ends it because the reply decided.
fn probe_lpd_queue_state(
    addr: &SocketAddr,
    budget_end: Instant,
    timeout_ms: u32,
    report: &mut ProbeReport,
) -> Option<AnswerContent> {
    let mut content: Option<AnswerContent> = None;
    for queue in LPD_QUEUE_NAMES {
        if Instant::now() + Duration::from_millis(100) >= budget_end {
            report
                .evidence
                .push("lpd: probe skipped (time budget exhausted)".to_string());
            return content;
        }
        let request = lpd_queue_state_request(queue);
        let mut stream = match connect_bounded(addr, budget_end, timeout_ms) {
            Ok(stream) => stream,
            Err(fail) => {
                report.evidence.push(format!(
                    "lpd: op 03 probe for queue \"{queue}\" {}",
                    fail.describe()
                ));
                return content;
            }
        };
        if let Err(e) = write_all_bounded(&mut stream, ProbeKind::LpdQueueState, &request, budget_end) {
            report.evidence.push(format!(
                "lpd: op 03 write for queue \"{queue}\" failed ({e})"
            ));
            return content;
        }
        let window = budget_end
            .saturating_duration_since(Instant::now())
            .min(Duration::from_millis(400));
        let (reply, end) = read_settled(&mut stream, window, SETTLE_WINDOW, 256);
        match parse_lpd_queue_state(&reply) {
            Some(AnswerContent::LpdQueueState(state)) => {
                // The count is lines of listing, not jobs: a device reports an
                // empty queue as a line of text ("no entries"), so calling this
                // a job count would tell the user work is waiting when it is
                // not. The field is named job_lines and the line says what it
                // actually counted.
                report.evidence.push(format!(
                    "lpd: op 03 for queue \"{queue}\" → RFC 1179 6.2 queue state ({} line(s) of listing after the queue name)",
                    state.job_lines
                ));
                // The listing text itself is not carried in the type, so what
                // the device actually said is kept where raw answers are kept.
                report
                    .raw_snippets
                    .push(format!("lpd: {}", sanitize_snippet(&reply, 120)));
                return Some(AnswerContent::LpdQueueState(state));
            }
            Some(AnswerContent::LpdAck(status)) => {
                report.evidence.push(format!(
                    "lpd: op 03 for queue \"{queue}\" → status 0x{status:02X} with no message — an answer that identifies nothing"
                ));
                content = Some(AnswerContent::LpdAck(status));
            }
            _ if reply.is_empty() => {
                report.evidence.push(match end {
                    ReadEnd::Silence => format!(
                        "lpd: op 03 for queue \"{queue}\" → no reply within the window (silent)"
                    ),
                    ReadEnd::Eof => format!(
                        "lpd: op 03 for queue \"{queue}\" → connection closed without a reply"
                    ),
                    ReadEnd::Reset => {
                        format!("lpd: op 03 for queue \"{queue}\" → connection reset")
                    }
                    _ => format!("lpd: op 03 for queue \"{queue}\" → read error"),
                });
                return content;
            }
            _ => {
                report.evidence.push(format!(
                    "lpd: op 03 for queue \"{queue}\" → {} bytes that are not an RFC 1179 6.2 message — not LPD",
                    reply.len()
                ));
                report
                    .raw_snippets
                    .push(format!("lpd: {}", sanitize_snippet(&reply, 120)));
            }
        }
    }
    content
}

// ---------------------------------------------------------------------------
// Stage 6: PJL INFO ID, read-only
// ---------------------------------------------------------------------------

/// The query, as PJL spells it.
const PJL_INFO_ID_QUERY: &str = "@PJL INFO ID";

/// The universal exit language token that opens and closes a PJL job.
const PJL_UEL: &[u8] = b"\x1b%-12345X";

/// Doc 08 section 3: UEL, `@PJL INFO ID`, UEL. INFO ID is a query: it asks the
/// device what it is and prints nothing.
fn pjl_info_id_request() -> Vec<u8> {
    let mut request = Vec::with_capacity(PJL_UEL.len() * 2 + 16);
    request.extend_from_slice(PJL_UEL);
    request.extend_from_slice(b"@PJL INFO ID\r\n");
    request.extend_from_slice(PJL_UEL);
    request.extend_from_slice(b"\r\n");
    request
}

/// A model string the device stated: printable, short, and not one of its own
/// commands. A device that answers with a command or with binary is not
/// stating a model, and we do not turn its bytes into one.
fn is_model_string(text: &str) -> bool {
    !text.is_empty()
        && text.len() <= 64
        && !text.to_ascii_uppercase().starts_with("@PJL")
        && text
            .chars()
            .all(|c| c.is_ascii_graphic() || c == ' ')
}

/// Strip the UEL and surrounding whitespace from one line of a PJL reply.
fn strip_pjl_line(line: &[u8]) -> String {
    let text = String::from_utf8_lossy(line);
    let mut cleaned = String::new();
    let mut rest = text.as_ref();
    while let Some(pos) = rest.find('\u{1b}') {
        cleaned.push_str(&rest[..pos]);
        match rest[pos..].find('X') {
            Some(end) => rest = &rest[pos + end + 1..],
            None => {
                rest = "";
            }
        }
    }
    cleaned.push_str(rest);
    cleaned.trim().to_string()
}

/// Doc 08 section 3: what a PJL reply contained.
///
/// The reply must parse as an INFO ID response: the query line, then a model
/// line, both LF-terminated. An echo of our own bytes has the query and no
/// model, so it is not a reply; a partial match (`@PJL INFO` with no `ID`) is
/// not a reply either; and a model line with no terminator is an incomplete
/// answer, which is not a reply we may act on.
fn parse_pjl_info_id_reply(reply: &[u8]) -> Option<AnswerContent> {
    let mut query_seen = false;
    let mut remaining = reply;
    while let Some(end) = remaining.iter().position(|byte| *byte == b'\n') {
        let line = &remaining[..end];
        remaining = &remaining[end + 1..];
        let text = strip_pjl_line(line);
        if text.is_empty() {
            continue;
        }
        if text.eq_ignore_ascii_case(PJL_INFO_ID_QUERY) {
            query_seen = true;
            continue;
        }
        if query_seen {
            if !is_model_string(&text) {
                return None;
            }
            return AnswerContent::pjl_info_id(text);
        }
    }
    None
}

/// Stage 6: ask the device what it is, on a channel that is already known to be
/// an open raw print channel. Returns what the reply contained, never a guess.
fn probe_pjl_info_id(
    addr: &SocketAddr,
    budget_end: Instant,
    timeout_ms: u32,
    report: &mut ProbeReport,
) -> Option<AnswerContent> {
    if Instant::now() + Duration::from_millis(100) >= budget_end {
        report
            .evidence
            .push("pjl: INFO ID probe skipped (time budget exhausted)".to_string());
        return None;
    }
    let request = pjl_info_id_request();
    let mut stream = match connect_bounded(addr, budget_end, timeout_ms) {
        Ok(stream) => stream,
        Err(fail) => {
            report
                .evidence
                .push(format!("pjl: INFO ID probe {}", fail.describe()));
            return None;
        }
    };
    if let Err(e) = write_all_bounded(&mut stream, ProbeKind::PjlRead, &request, budget_end) {
        report
            .evidence
            .push(format!("pjl: INFO ID write failed ({e})"));
        return None;
    }
    let window = budget_end
        .saturating_duration_since(Instant::now())
        .min(Duration::from_millis(400));
    let (reply, end) = read_settled(&mut stream, window, SETTLE_WINDOW, 512);
    if let Some(AnswerContent::PjlInfoReply(id)) = parse_pjl_info_id_reply(&reply) {
        report.evidence.push(format!(
            "pjl: @PJL INFO ID → \"{}\" — the device stated its model",
            id.0
        ));
        return Some(AnswerContent::PjlInfoReply(id));
    }
    if reply.is_empty() {
        report.evidence.push(match end {
            ReadEnd::Silence => {
                "pjl: @PJL INFO ID → no reply within the window (silent)".to_string()
            }
            ReadEnd::Eof => {
                "pjl: @PJL INFO ID → connection closed without a reply".to_string()
            }
            ReadEnd::Reset => "pjl: @PJL INFO ID → connection reset".to_string(),
            _ => "pjl: @PJL INFO ID → read error".to_string(),
        });
        return None;
    }
    report.evidence.push(format!(
        "pjl: @PJL INFO ID → {} bytes that do not parse as an INFO ID reply — not a PJL identity",
        reply.len()
    ));
    report
        .raw_snippets
        .push(format!("pjl: {}", sanitize_snippet(&reply, 120)));
    None
}

// ---------------------------------------------------------------------------
// eSCL / AirScan (§51.12)
// ---------------------------------------------------------------------------

/// One read-only GET per eSCL path, on connections to a port that already proved it speaks
/// HTTP. Returns the path that answered with an eSCL document, and what the answer was.
fn probe_escl(
    addr: &SocketAddr,
    host: &str,
    port: u16,
    budget_end: Instant,
    timeout_ms: u32,
) -> Option<(String, String)> {
    for path in ESCL_PATHS {
        if Instant::now() + Duration::from_millis(80) >= budget_end {
            return None;
        }
        let mut stream = match connect_bounded(addr, budget_end, timeout_ms) {
            Ok(stream) => stream,
            Err(_) => return None,
        };
        let request = format!(
            "GET {path} HTTP/1.0\r\nHost: {host}\r\nUser-Agent: TolbaPrintProbe/1.0\r\n\r\n"
        );
        if write_all_bounded(&mut stream, ProbeKind::HttpRead, request.as_bytes(), budget_end).is_err() {
            continue;
        }
        let window = budget_end
            .saturating_duration_since(Instant::now())
            .min(Duration::from_millis((timeout_ms as u64).max(400)));
        let (response, _) = read_settled(&mut stream, window, SETTLE_WINDOW, 8192);
        if let Some(note) = escl_answer_note(&response) {
            return Some((path.to_string(), note));
        }
    }
    None
}

/// An eSCL answer is an HTTP 2xx whose body carries the eSCL/Scan schema. A 404, an auth
/// prompt, an HTML page or silence all mean "no scanner here", and none of them may read
/// as one.
fn escl_answer_note(response: &[u8]) -> Option<String> {
    let view = parse_http_view(response)?;
    if !(200..300).contains(&view.status) {
        return None;
    }
    let body = String::from_utf8_lossy(&view.body).to_ascii_lowercase();
    let marker = if body.contains("scan:scannercapabilities") {
        "ScannerCapabilities"
    } else if body.contains("scan:scannerstatus") {
        "ScannerStatus"
    } else if body.contains("schemas.hp.com/escl") {
        "eSCL namespace"
    } else {
        return None;
    };
    Some(format!("HTTP {} with an eSCL {marker} document", view.status))
}

// ---------------------------------------------------------------------------
// SLP on UDP 427 (§51.5)
// ---------------------------------------------------------------------------

/// One SLPv2 Service Request (RFC 2608 §8.1) for the printer service type in the DEFAULT
/// scope. Read-only: a service request asks what is registered and changes nothing on the
/// device, and no SLP function this app sends ever does.
fn build_slp_service_request() -> Vec<u8> {
    let mut payload: Vec<u8> = Vec::new();
    payload.extend_from_slice(&0u16.to_be_bytes()); // no previous responders
    push_slp_string(&mut payload, "service:printer");
    let mut scopes: Vec<u8> = Vec::new();
    push_slp_string(&mut scopes, "DEFAULT");
    payload.extend_from_slice(&(scopes.len() as u16).to_be_bytes());
    payload.extend_from_slice(&scopes);

    let mut out: Vec<u8> = Vec::with_capacity(payload.len() + 18);
    out.push(2); // version
    out.push(1); // function: service request
    let body_len = 13 + payload.len(); // flags, next-ext, xid, language tag length + tag
    out.push(((body_len >> 16) & 0xFF) as u8);
    out.push(((body_len >> 8) & 0xFF) as u8);
    out.push((body_len & 0xFF) as u8);
    out.extend_from_slice(&[0, 0, 0]); // flags: none
    out.extend_from_slice(&[0, 0, 0]); // next extension offset: none
    out.extend_from_slice(&[0x54, 0x42, 0x50]); // xid
    out.extend_from_slice(&2u16.to_be_bytes()); // language tag length
    out.extend_from_slice(b"en");
    out.extend_from_slice(&payload);
    out
}

fn push_slp_string(out: &mut Vec<u8>, value: &str) {
    out.extend_from_slice(&(value.len() as u16).to_be_bytes());
    out.extend_from_slice(value.as_bytes());
}

/// A Service Reply (function 7) or Directory Agent Advertisement (8) with version 2 is the
/// host answering the request. An error reply, an HTTP banner or a stray datagram is not,
/// and none of them counts as a printer statement.
fn slp_reply_confirms(response: &[u8]) -> bool {
    response.len() >= 5 && response[0] == 2 && matches!(response[1], 7 | 8)
}

/// §51.5: one datagram out, one bounded reply in, no retransmission — a silent host costs
/// one timeout and nothing more.
pub fn slp_probe(host: &str, timeout_ms: i32) -> bool {
    slp_probe_on(host, SLP_PORT, timeout_ms)
}

/// The same probe on an explicit port, so the wire tests can run it against a local UDP
/// socket instead of privileged 427.
pub fn slp_probe_on(host: &str, port: i32, timeout_ms: i32) -> bool {
    let request = build_slp_service_request();
    match udp_exchange(host, port, ProbeKind::SlpServiceRequest, &request, timeout_ms) {
        Some(response) => slp_reply_confirms(&response),
        None => false,
    }
}

/// Row 51.75: the one datagram this module sends, and it asks the guard first.
///
/// The UDP path used to write the datagram without asking the guard, while every other write in the
/// crate went through probe_guard::check. The module-wide write test counted the TCP write only, so
/// the second write was invisible to it as well - which is how a hole stays open with a green suite.
/// A refusal here sends nothing and returns the reason, the same shape as the TCP path.
fn udp_send_bounded(
    socket: &std::net::UdpSocket,
    kind: ProbeKind,
    payload: &[u8],
) -> Result<usize, String> {
    if let Err(refusal) = probe_guard::check(kind, payload) {
        return Err(refusal.line());
    }
    socket.send(payload).map_err(|error| format!("udp send failed: {error}"))
}

/// One UDP datagram out, one bounded reply in.
fn udp_exchange(
    host: &str,
    port: i32,
    kind: ProbeKind,
    payload: &[u8],
    timeout_ms: i32,
) -> Option<Vec<u8>> {
    use std::net::UdpSocket;
    let host_clean = host.trim().trim_end_matches('.');
    if host_clean.is_empty() || !(1..=65535).contains(&port) {
        return None;
    }
    let addr: SocketAddr = format!("{host_clean}:{port}").to_socket_addrs().ok()?.next()?;
    let bind = if addr.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" };
    let socket = UdpSocket::bind(bind).ok()?;
    let wait = Duration::from_millis((timeout_ms.max(100) as u64).min(2000));
    let _ = socket.set_read_timeout(Some(wait));
    let _ = socket.set_write_timeout(Some(wait));
    socket.connect(addr).ok()?;
    udp_send_bounded(&socket, kind, payload).ok()?;
    let mut buffer = vec![0u8; 1400];
    match socket.recv(&mut buffer) {
        Ok(read) => {
            buffer.truncate(read);
            Some(buffer)
        }
        Err(_) => None,
    }
}

// ---------------------------------------------------------------------------
// HTTP view
// ---------------------------------------------------------------------------

struct HttpView {
    status: u16,
    server: Option<String>,
    content_type: Option<String>,
    www_authenticate: Option<String>,
    body: Vec<u8>,
    body_ipp_magic: bool,
}

impl HttpView {
    fn text_for_scan(&self) -> String {
        // headers were lossy-decoded once already; keep body head bounded
        let mut text = String::new();
        if let Some(server) = &self.server {
            text.push_str(server);
            text.push(' ');
        }
        if let Some(www) = &self.www_authenticate {
            text.push_str(www);
            text.push(' ');
        }
        let head: Vec<u8> = self.body.iter().copied().take(2048).collect();
        text.push_str(&String::from_utf8_lossy(&head));
        text
    }
}

fn parse_http_view(raw: &[u8]) -> Option<HttpView> {
    if raw.len() < 5 || !raw[..5].eq_ignore_ascii_case(b"HTTP/") {
        return None;
    }
    let split = find_sub(raw, b"\r\n\r\n")?;
    let header_text = String::from_utf8_lossy(&raw[..split]).to_string();
    let mut lines = header_text.split("\r\n");
    let status_line = lines.next().unwrap_or_default();
    let status = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|v| v.parse::<u16>().ok())?;

    let mut server = None;
    let mut content_type = None;
    let mut www_authenticate = None;
    let mut chunked = false;
    let mut content_length: Option<usize> = None;
    for line in lines {
        let lower = line.to_ascii_lowercase();
        if let Some(rest) = lower.strip_prefix("server:") {
            let _ = rest;
            server = Some(line["server:".len()..].trim().to_string());
        } else if lower.starts_with("content-type:") {
            content_type = Some(line["content-type:".len()..].trim().to_string());
        } else if lower.starts_with("www-authenticate:") {
            www_authenticate = Some(line["www-authenticate:".len()..].trim().to_string());
        } else if lower.starts_with("transfer-encoding:") && lower.contains("chunked") {
            chunked = true;
        } else if lower.starts_with("content-length:") {
            content_length = lower
                .split(':')
                .nth(1)
                .and_then(|v| v.trim().parse::<usize>().ok());
        }
    }

    let mut body = raw[split + 4..].to_vec();
    if chunked {
        if let Some(decoded) = decode_chunked(&body) {
            body = decoded;
        }
    } else if let Some(len) = content_length {
        if body.len() > len {
            body.truncate(len);
        }
    }
    let body_ipp_magic = body.len() >= 2 && body[0] == 0x01 && body[1] == 0x01;

    Some(HttpView {
        status,
        server,
        content_type,
        www_authenticate,
        body,
        body_ipp_magic,
    })
}

fn summarize_view(view: &HttpView) -> String {
    let mut head: Vec<u8> = Vec::new();
    head.extend_from_slice(format!("HTTP {} ", view.status).as_bytes());
    if let Some(server) = &view.server {
        head.extend_from_slice(format!("Server: {server} ").as_bytes());
    }
    let body_head: Vec<u8> = view.body.iter().copied().take(96).collect();
    head.extend_from_slice(&sanitize_snippet(&body_head, 96).as_bytes());
    sanitize_snippet(&head, 160)
}

fn decode_chunked(source: &[u8]) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let mut index = 0usize;
    while index < source.len() {
        let line_end = find_sub(&source[index..], b"\r\n").map(|pos| pos + index)?;
        let size_line = String::from_utf8_lossy(&source[index..line_end]).to_string();
        let size_hex = size_line.split(';').next().unwrap_or("").trim();
        let size = usize::from_str_radix(size_hex, 16).ok()?;
        index = line_end + 2;
        if size == 0 {
            break;
        }
        if index + size > source.len() {
            return None;
        }
        out.extend_from_slice(&source[index..index + size]);
        index += size;
        if index + 2 <= source.len() && &source[index..index + 2] == b"\r\n" {
            index += 2;
        }
    }
    Some(out)
}

fn find_sub(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || needle.len() > haystack.len() {
        return None;
    }
    haystack
        .windows(needle.len())
        .position(|window| window == needle)
}

// ---------------------------------------------------------------------------
// IPP probe (Get-Printer-Attributes ONLY — never Print-Job)
// ---------------------------------------------------------------------------

struct PostConfirm {
    status: u16,
    printer_name: Option<String>,
    make_model: Option<String>,
}

struct IppParsed {
    status: u16,
    printer_name: Option<String>,
    make_model: Option<String>,
}

/// Doc 08 section 1: what an IPP POST answer contained. Three outcomes, not
/// two, because "the device answered as IPP" and "the device described itself"
/// are different facts and only the second one identifies a printer.
enum PostOutcome {
    /// Attributes decoded with a success status, including at least one of the
    /// two attributes the request asked for.
    Attributes(IppParsed),
    /// A parseable IPP header with no printer-description attribute decoded,
    /// or a non-success status. It answered as IPP and said nothing about
    /// itself.
    StatusOnly(IppParsed),
    NoIpp(String),
}

/// Doc 08 section 1: the content of an IPP answer. A success status with no
/// decoded printer-description attribute is `IppStatusOnly`, never
/// `PrinterAttributes`: `AnswerContent::printer_attributes` refuses an empty
/// pair, so the header-only reply cannot become an identifying answer by
/// accident.
fn ipp_answer_content(parsed: &IppParsed) -> AnswerContent {
    if parsed.status <= 0x00FF {
        if let Some(content) =
            AnswerContent::printer_attributes(parsed.printer_name.clone(), parsed.make_model.clone())
        {
            return content;
        }
    }
    AnswerContent::IppStatusOnly(parsed.status)
}

/// Minimal RFC 8011 Get-Printer-Attributes request: version 1.1, op 0x000B,
/// operation attributes only, requested attributes limited to printer-name +
/// printer-make-and-model. No document, no job group — a pure query.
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

fn probe_ipp_post(
    addr: &SocketAddr,
    host: &str,
    port: u16,
    path: &str,
    ipp_body: &[u8],
    budget_end: Instant,
    timeout_ms: u32,
) -> PostOutcome {
    let stream = match connect_bounded(addr, budget_end, timeout_ms) {
        Ok(s) => s,
        Err(fail) => return PostOutcome::NoIpp(format!("connect failed ({})", fail.describe())),
    };
    let mut stream = stream;
    let header = format!(
        "POST {path} HTTP/1.0\r\nHost: {host}:{port}\r\nUser-Agent: TolbaPrintProbe/1.0\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        ipp_body.len()
    );
    let mut request = header.into_bytes();
    request.extend_from_slice(ipp_body);
    if let Err(e) = write_all_bounded(&mut stream, ProbeKind::IppGetPrinterAttributes, &request, budget_end) {
        return PostOutcome::NoIpp(format!("write failed ({e})"));
    }
    let window = budget_end
        .saturating_duration_since(Instant::now())
        .min(Duration::from_millis((timeout_ms as u64).max(400)));
    let (resp, _end) = read_settled(&mut stream, window, SETTLE_WINDOW, 8192);

    // HTTP-wrapped or raw IPP on the socket — both count as IPP evidence.
    let looks_http = resp.len() >= 5 && resp[..5].eq_ignore_ascii_case(b"HTTP/");
    let http_view = if looks_http { parse_http_view(&resp) } else { None };
    let body_candidate: Vec<u8> = match &http_view {
        Some(view) => view.body.clone(),
        None => resp.clone(),
    };

    if body_candidate.len() >= 2 && body_candidate[0] == 0x01 && body_candidate[1] <= 0x02 {
        if let Some(parsed) = parse_ipp_response(&body_candidate) {
            let content = ipp_answer_content(&parsed);
            return if identifies_as_printer(&content) {
                PostOutcome::Attributes(parsed)
            } else {
                PostOutcome::StatusOnly(parsed)
            };
        }
    }

    if let Some(view) = http_view {
        PostOutcome::NoIpp(format!("HTTP {} (no IPP magic in body)", view.status))
    } else if resp.is_empty() {
        PostOutcome::NoIpp("no response".to_string())
    } else {
        PostOutcome::NoIpp(format!(
            "non-IPP reply: \"{}\"",
            sanitize_snippet(&resp, 80)
        ))
    }
}

/// Walks the IPP attribute stream (bounded) extracting status and the two
/// identity attributes this probe asked for.
fn parse_ipp_response(body: &[u8]) -> Option<IppParsed> {
    if body.len() < 8 || body[0] != 0x01 || body[1] > 0x02 {
        return None;
    }
    let status = u16::from_be_bytes([body[2], body[3]]);
    let mut index = 8usize;
    let mut last_name = String::new();
    let mut printer_name: Option<String> = None;
    let mut make_model: Option<String> = None;
    let mut attributes_seen = 0usize;

    while index < body.len() && attributes_seen < 200 {
        let tag = body[index];
        index += 1;
        if tag == 0x03 {
            break;
        }
        if matches!(tag, 0x01 | 0x02 | 0x04 | 0x05) {
            last_name.clear();
            continue;
        }
        if index + 2 > body.len() {
            break;
        }
        let name_len = u16::from_be_bytes([body[index], body[index + 1]]) as usize;
        index += 2;
        if index + name_len > body.len() {
            break;
        }
        let parsed_name = String::from_utf8_lossy(&body[index..index + name_len]).to_string();
        index += name_len;
        if index + 2 > body.len() {
            break;
        }
        let value_len = u16::from_be_bytes([body[index], body[index + 1]]) as usize;
        index += 2;
        if index + value_len > body.len() {
            break;
        }
        let value = String::from_utf8_lossy(&body[index..index + value_len])
            .trim()
            .to_string();
        index += value_len;
        attributes_seen += 1;

        if name_len > 0 {
            last_name = parsed_name;
        }
        match last_name.as_str() {
            "printer-name" if printer_name.is_none() && !value.is_empty() => {
                printer_name = Some(value)
            }
            "printer-make-and-model" if make_model.is_none() && !value.is_empty() => {
                make_model = Some(value)
            }
            _ => {}
        }
    }

    Some(IppParsed {
        status,
        printer_name,
        make_model,
    })
}

fn ipp_status_text(status: u16) -> String {
    if status <= 0x00FF {
        "successful-ok".to_string()
    } else {
        format!("IPP error status 0x{status:04X}")
    }
}

// ---------------------------------------------------------------------------
// TLS (server-speaks-first only)
// ---------------------------------------------------------------------------

#[derive(Debug)]
struct AcceptAnyServerCert;

impl rustls::client::danger::ServerCertVerifier for AcceptAnyServerCert {
    fn verify_server_cert(
        &self,
        _end_entity: &rustls::pki_types::CertificateDer<'_>,
        _intermediates: &[rustls::pki_types::CertificateDer<'_>],
        _server_name: &rustls::pki_types::ServerName<'_>,
        _ocsp_response: &[u8],
        _now: rustls::pki_types::UnixTime,
    ) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        Ok(rustls::client::danger::ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _message: &[u8],
        _cert: &rustls::pki_types::CertificateDer<'_>,
        _dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        Ok(rustls::client::danger::HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _message: &[u8],
        _cert: &rustls::pki_types::CertificateDer<'_>,
        _dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        Ok(rustls::client::danger::HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        rustls::crypto::ring::default_provider()
            .signature_verification_algorithms
            .supported_schemes()
    }
}

/// Bounded rustls handshake attempt, reached ONLY when the server greeted us
/// with a 0x16 0x03 record (server-speaks-first). Every failure becomes an
/// honest note; the record-layer detection stands regardless.
fn attempt_tls_handshake(
    stream: &mut TcpStream,
    banner: &[u8],
    host: &str,
    budget_end: Instant,
) -> String {
    let builder = match rustls::ClientConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()
    {
        Ok(builder) => builder,
        Err(e) => return format!("client config unavailable ({e}); record-layer detection stands"),
    };
    let config = builder
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(AcceptAnyServerCert))
        .with_no_client_auth();
    let server_name = match rustls::pki_types::ServerName::try_from(host) {
        Ok(name) => name.to_owned(),
        Err(e) => return format!("invalid server name ({e}); record-layer detection stands"),
    };
    let mut conn = match rustls::ClientConnection::new(Arc::new(config), server_name) {
        Ok(conn) => conn,
        Err(e) => return format!("tls connection setup failed ({e}); record-layer detection stands"),
    };

    let _ = stream.set_write_timeout(Some(Duration::from_millis(400).min(
        budget_end.saturating_duration_since(Instant::now()).max(Duration::from_millis(50)),
    )));
    if let Err(e) = conn.write_tls(stream) {
        return format!("ClientHello write failed ({e}); record-layer detection stands");
    }

    if !banner.is_empty() {
        let mut cursor = std::io::Cursor::new(banner.to_vec());
        match conn.read_tls(&mut cursor) {
            Ok(_) => {
                if let Err(e) = conn.process_new_packets() {
                    return format!(
                        "server greeting rejected as a TLS flight ({e}); record-layer detection stands"
                    );
                }
                if !conn.is_handshaking() {
                    return "handshake completed".to_string();
                }
            }
            Err(e) => return format!("greeting failed TLS record parse ({e})"),
        }
    }

    loop {
        let now = Instant::now();
        if now >= budget_end {
            return "handshake did not complete within probe budget".to_string();
        }
        let wait = Duration::from_millis(300)
            .min(budget_end.saturating_duration_since(now))
            .max(Duration::from_millis(1));
        let _ = stream.set_read_timeout(Some(wait));
        match conn.read_tls(stream) {
            Ok(0) => return "server closed during handshake".to_string(),
            Ok(_) => {
                if let Err(e) = conn.process_new_packets() {
                    return format!("handshake rejected ({e}); record-layer detection stands");
                }
                if !conn.is_handshaking() {
                    return "handshake completed".to_string();
                }
            }
            Err(ref e)
                if e.kind() == ErrorKind::WouldBlock || e.kind() == ErrorKind::TimedOut =>
            {
                continue
            }
            Err(e) => return format!("tls read failed ({e}); record-layer detection stands"),
        }
    }
}

// ---------------------------------------------------------------------------
// Vendor / identity intelligence
// ---------------------------------------------------------------------------

/// (token, canonical label). Tokens of <= 5 chars require word-boundary
/// matches ("hp" must not hit "php").
const VENDOR_TOKENS: &[(&str, &str)] = &[
    ("hewlett-packard", "HP"),
    ("hewlettpackard", "HP"),
    ("laserjet", "HP"),
    ("jetdirect", "JetDirect"),
    ("hp", "HP"),
    ("canon", "Canon"),
    ("epson", "Epson"),
    ("brother", "Brother"),
    ("kyocera", "Kyocera"),
    ("xerox", "Xerox"),
    ("lexmark", "Lexmark"),
    ("ricoh", "Ricoh"),
    ("samsung", "Samsung"),
    ("dell", "Dell"),
    ("oki", "OKI"),
    ("pantum", "Pantum"),
    ("sharp", "Sharp"),
    ("konica", "KonicaMinolta"),
    ("minolta", "KonicaMinolta"),
    ("zebra", "Zebra"),
    ("bixolon", "BIXOLON"),
    ("cups", "CUPS"),
    ("ipp everywhere", "IPP Everywhere"),
    ("airprint", "AirPrint"),
];

const PRINTER_KEYWORDS: &[&str] = &[
    "printer",
    "print queue",
    "print server",
    "cups",
    "airprint",
    "ipp",
    "jetdirect",
    "toner",
    "cartridge",
    "duplex",
    "tray",
    "scanner",
    "fax",
];

fn contains_word(text_lower: &str, token: &str) -> bool {
    let mut from = 0usize;
    while let Some(pos) = text_lower[from..].find(token) {
        let start = from + pos;
        let end = start + token.len();
        let before_ok = text_lower[..start]
            .chars()
            .next_back()
            .map_or(true, |c| !c.is_ascii_alphanumeric());
        let after_ok = text_lower[end..]
            .chars()
            .next()
            .map_or(true, |c| !c.is_ascii_alphanumeric());
        if before_ok && after_ok {
            return true;
        }
        from = end;
    }
    false
}

/// The one definition of "an open raw channel": the port answered nothing to
/// our probe bytes, and it either stayed silent from the first connection or
/// identified itself as a print vendor first. Both the ladder and the PJL
/// stage read this, so PJL bytes can never reach a web, IPP or LPD service.
fn is_open_raw_channel(get_end: &ReadEnd, banner_end: &ReadEnd, has_hints: bool) -> bool {
    matches!(get_end, ReadEnd::Silence)
        && (matches!(banner_end, ReadEnd::Silence) || has_hints)
}

fn scan_vendor_tokens(text: &str) -> Vec<String> {
    let lower = text.to_ascii_lowercase();
    let mut found: Vec<String> = Vec::new();
    for (token, label) in VENDOR_TOKENS {
        if found.iter().any(|f| f == label) {
            continue;
        }
        let matched = if token.len() <= 5 && !token.contains(' ') {
            contains_word(&lower, token)
        } else {
            lower.contains(token)
        };
        if matched {
            found.push((*label).to_string());
        }
    }
    found
}

fn text_has_printer_keywords(text: &str) -> bool {
    let lower = text.to_ascii_lowercase();
    PRINTER_KEYWORDS
        .iter()
        .any(|kw| contains_word(&lower, kw))
}

fn collect_identity_hints(
    banner: &str,
    get_view: Option<&HttpView>,
    get_junk_text: Option<&str>,
    ipp_identity: Option<(&Option<String>, &Option<String>)>,
) -> Vec<String> {
    let mut hints: Vec<String> = Vec::new();
    let push_hint = |hints: &mut Vec<String>, value: String| {
        let value = value.trim().to_string();
        if value.is_empty() || hints.iter().any(|h| h.eq_ignore_ascii_case(&value)) {
            return;
        }
        if hints.len() < 8 {
            hints.push(value);
        }
    };

    for token in scan_vendor_tokens(banner) {
        push_hint(&mut hints, token);
    }
    if let Some(junk) = get_junk_text {
        for token in scan_vendor_tokens(junk) {
            push_hint(&mut hints, token);
        }
    }
    if let Some(view) = get_view {
        let scan_text = view.text_for_scan();
        for token in scan_vendor_tokens(&scan_text) {
            push_hint(&mut hints, token);
        }
    }
    if let Some((printer_name, make_model)) = ipp_identity {
        if let Some(name) = printer_name {
            push_hint(&mut hints, name.clone());
            for token in scan_vendor_tokens(name) {
                push_hint(&mut hints, token);
            }
        }
        if let Some(model) = make_model {
            push_hint(&mut hints, model.clone());
            for token in scan_vendor_tokens(model) {
                push_hint(&mut hints, token);
            }
        }
    }
    hints
}

// ---------------------------------------------------------------------------
// Classification + priors
// ---------------------------------------------------------------------------

struct Flags {
    ipp: bool,
    raw: bool,
    lpd: bool,
    tls: bool,
}

#[allow(clippy::too_many_arguments)]
/// The ladder reads what the port answered and nothing else. The port number
/// is not a parameter: a prior that cannot reach this function cannot decide
/// the classification.
fn classify_findings(
    banner_end: &ReadEnd,
    get_view: Option<&HttpView>,
    get_end: &ReadEnd,
    post_confirm: Option<&PostConfirm>,
    post_path: Option<&str>,
    ipp_content: Option<&AnswerContent>,
    lpd_content: Option<&AnswerContent>,
    pjl_content: Option<&AnswerContent>,
    has_hints: bool,
) -> (String, String, bool, u32, Flags, Option<String>) {
    let mut flags = Flags { ipp: false, raw: false, lpd: false, tls: false };

    // 1) IPP markers from the GET stage. This is checked first because
    // `ipp_content` only still holds markers when the POST asked the IPP layer
    // nothing and got nothing: a POST answer replaces the value. The word "ipp"
    // in a page is a label, not an identification, so `related` is false here;
    // it can add weight and cannot carry a device by itself.
    if matches!(ipp_content, Some(AnswerContent::IppGetMarkers)) {
        flags.ipp = true;
        return (
            "ipp".to_string(),
            "print".to_string(),
            false,
            78,
            flags,
            Some("/".to_string()),
        );
    }

    // 2) IPP answered: the content decides, never the protocol word.
    if let Some(content) = ipp_content {
        flags.ipp = true;
        if identifies_as_printer(content) {
            let confidence = match post_confirm {
                Some(confirm) if confirm.status <= 0x00FF => 92,
                Some(_) => 88,
                None => 92,
            } + if get_view.is_some() { 3 } else { 0 };
            return (
                "ipp".to_string(),
                "print".to_string(),
                true,
                confidence,
                flags,
                post_path.map(|path| path.to_string()),
            );
        }
        // It answered as IPP and described nothing: the protocol is here, the
        // device is not identified. 78 is this ladder's existing "IPP is
        // present, nothing was described" number, and `related` stays false
        // because an answer that does not identify may not carry a device into
        // adoption on its own.
        return (
            "ipp".to_string(),
            "print".to_string(),
            false,
            78,
            flags,
            post_path.map(|path| path.to_string()),
        );
    }

    // 3) Plain HTTP service. Doc 08 section 3: HTTP stays a signal and stops
    // being an identification. A page naming a vendor is a router's admin page
    // as often as a printer's, so it may add weight to a fresh scan and may not
    // make the host printer-related on its own. The page text that names a
    // model becomes `WebPageModelText` where the text is scored (the verdict
    // path); this ladder does not claim identity from page text at all.
    if let Some(view) = get_view {
        let text = view.text_for_scan();
        let hints = scan_vendor_tokens(&text);
        let keywords = text_has_printer_keywords(&text);
        let mut confidence: u32 = 88;
        if !hints.is_empty() {
            confidence += 4;
        }
        if keywords {
            confidence += 3;
        }
        return (
            "http".to_string(),
            "web".to_string(),
            false,
            confidence,
            flags,
            Some("/".to_string()),
        );
    }

    // 4) LPD queue state. Only a decoded RFC 1179 6.2 reply is LPD evidence: a
    // bare status byte is an answer that said nothing, so it falls through
    // instead of naming a protocol.
    //
    // 80, not the 62 the ack used to earn. 62 was calibrated for one byte,
    // which is a guess; a decoded 6.2 message is a structured answer to a
    // question we asked, so it ranks above "the page mentions IPP" (78) and
    // below "IPP attributes were decoded" (92), which is the only evidence in
    // this ladder that also carries identity. protocol_detector scores the same
    // evidence the same way; the two ladders still disagree about everything
    // else, which is the duplicate this migration exists to end.
    if let Some(content) = lpd_content {
        if identifies_as_printer(content) {
            flags.lpd = true;
            return (
                "lpd".to_string(),
                "print".to_string(),
                true,
                80,
                flags,
                None,
            );
        }
    }

    // 4b) PJL INFO ID reply: the device stated its model on an open raw
    // channel. That is the only thing in this ladder that identifies a raw
    // channel, so it is the only thing here that sets the raw flag.
    if let Some(content) = pjl_content {
        if identifies_as_printer(content) {
            flags.raw = true;
            // 60 is this ladder's existing "raw channel plus identity" number
            // (45 for the channel, 15 for the identity). A PJL model is the
            // same identity the hints carry, so it reuses that number instead
            // of minting a new one.
            return (
                "raw-jetdirect-candidate".to_string(),
                "print".to_string(),
                true,
                60,
                flags,
                None,
            );
        }
    }

    // 5) RAW/JetDirect candidate: open + silent + tolerated probe bytes.
    // A vendor banner (e.g. "HP JetDirect") substitutes for banner silence:
    // the channel stayed silent to every probe AFTER identifying itself.
    // Doc 08 section 0: an open port is not an answer, so nothing here sets the
    // raw flag, and the port number is a prior that informs and never decides.
    // A vendor banner is a signal, so it may make the host printer-related
    // when nothing contradicts it; a silent port on 9100 may not.
    if is_open_raw_channel(&get_end, &banner_end, has_hints) {
        let confidence = 45 + if has_hints { 15 } else { 0 };
        return (
            "raw-jetdirect-candidate".to_string(),
            "print".to_string(),
            has_hints,
            confidence,
            flags,
            None,
        );
    }

    // 5b) Vendor-identified banner but nothing else matched: a JetDirect-style
    // box that greets every connection and then ignores probe bytes (junk
    // replies that carry no protocol). The banner is real printer evidence and
    // is a signal, not an answer: it may make the host printer-related and it
    // does not set the raw flag.
    if has_hints {
        return (
            "raw-jetdirect-candidate".to_string(),
            "print".to_string(),
            true,
            45 + 15,
            flags,
            None,
        );
    }

    // 6) Something answered but nothing matched → honest unknown.
    (
        "unknown".to_string(),
        "unknown".to_string(),
        false,
        8,
        flags,
        None,
    )
}

/// Port priors: confidence HINTS, never gates. A prior adds an evidence line
/// and boosts confidence only when the behavioral classification matches the
/// port's usual service; a strong signature on any other port still classifies.
fn apply_priors(report: &mut ProbeReport, port: u16) {
    let (description, boost) = match report.protocol.as_str() {
        "ipp" if port == 631 => ("port 631 is the standard IPP port", 15u32),
        "raw-jetdirect-candidate" if (9100..=9107).contains(&port) => {
            ("port 9100-9107 is the standard JetDirect RAW range", 15)
        }
        "lpd" if port == 515 => ("port 515 is the standard LPD port", 15),
        "tls" if port == 443 => ("port 443 is the standard TLS port", 10),
        "http" if port == 80 => ("port 80 is the standard HTTP port", 10),
        _ => {
            // Mismatched / non-standard ports: record the honest context.
            match report.protocol.as_str() {
                "ipp" | "lpd" | "raw-jetdirect-candidate" if !(port == 631
                    || port == 515
                    || (9100..=9107).contains(&port)) =>
                {
                    report
                        .evidence
                        .push(format!("prior: none for port {port} — signature-based classification is port-agnostic"));
                }
                "http" if port == 443 => {
                    report.evidence.push(
                        "prior: port 443 normally serves TLS; plaintext HTTP observed (unusual)"
                            .to_string(),
                    );
                }
                _ => {}
            }
            return;
        }
    };
    report.evidence.push(format!(
        "prior: {description} (+{boost} confidence)"
    ));
    let boosted = (report.confidence as u32 + boost).min(CONFIDENCE_CAP as u32) as u8;
    report.confidence = boosted;
}

/// Doc 08 / doc 12 step 4: the one place the wire verdict is set, from the answer and from
/// nothing else. Called once, after the ladder has attached the answer. A report for a port
/// that answered nothing, or whose answer decoded into nothing, keeps `false`: that is what
/// "nothing identified it" means, and it is a fact about the device rather than a failure.
fn stamp_identity_verdict(report: &mut ProbeReport) {
    let verdict = report
        .answer
        .as_ref()
        .map(identifies_as_printer)
        .unwrap_or(false);
    report.identifies_as_printer = verdict;
}

fn finalize_report(report: &mut ProbeReport, hints: Vec<String>) {
    report.printer_identity_hints = hints;
    if report.raw_snippets.len() > 6 {
        report.raw_snippets.truncate(6);
    }
}

/// Escapes non-printable bytes so banners/snippets are safe to embed in JSON
/// and logs, truncated to `max` chars.
fn sanitize_snippet(bytes: &[u8], max: usize) -> String {
    let mut out = String::new();
    for &b in bytes.iter().take(max) {
        match b {
            0x20..=0x7E => out.push(b as char),
            b'\r' => out.push_str("\\r"),
            b'\n' => out.push_str("\\n"),
            b'\t' => out.push_str("\\t"),
            _ => out.push_str(&format!("\\x{b:02X}")),
        }
    }
    if bytes.len() > max {
        out.push_str("...");
    }
    out
}

fn clamp_conf(value: u32) -> u8 {
    value.clamp(0, CONFIDENCE_CAP as u32) as u8
}

// ---------------------------------------------------------------------------
// Unit tests (no sockets — wire behavior is covered by tests/adaptive_probe_wire.rs)
// ---------------------------------------------------------------------------

#[cfg(test)]
mod port_prior_tests {
    use super::*;

    /// Spec 24.38: the standard LPD port keeps its prior. Asserted here, next to `apply_priors`,
    /// because the prior belongs to the port number and not to a socket: the wire suite cannot
    /// bind 515 without root, and a test that needs root fails for the wrong reason.
    #[test]
    fn the_515_prior_lifts_an_lpd_classification_and_only_on_515() {
        let mut on_515 = ProbeReport::empty(515);
        on_515.protocol = "lpd".to_string();
        on_515.confidence = 80;
        apply_priors(&mut on_515, 515);
        assert_eq!(on_515.confidence, 95, "the 515 prior did not add its 15 points");
        assert!(
            on_515
                .evidence
                .iter()
                .any(|line| line.contains("port 515 is the standard LPD port")),
            "the 515 prior recorded no evidence: {:?}",
            on_515.evidence
        );

        let mut elsewhere = ProbeReport::empty(9999);
        elsewhere.protocol = "lpd".to_string();
        elsewhere.confidence = 80;
        apply_priors(&mut elsewhere, 9999);
        assert_eq!(
            elsewhere.confidence, 80,
            "a non-standard port collected the LPD prior"
        );
        assert!(
            elsewhere
                .evidence
                .iter()
                .any(|line| line.contains("none for port 9999")),
            "a non-standard port recorded no honest context: {:?}",
            elsewhere.evidence
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Spec 51.4 (row 51.18): a refused probe puts nothing on the wire. Catches a guard placed
    /// after the write, which would record a refusal for bytes the device already received.
    #[test]
    fn t_a_refused_probe_writes_nothing_to_the_socket() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        let addr = listener.local_addr().expect("addr");
        let accepted = std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().expect("accept");
            let _ = socket.set_read_timeout(Some(Duration::from_millis(400)));
            let mut buffer = [0u8; 64];
            socket.read(&mut buffer).unwrap_or(0)
        });
        let mut stream = TcpStream::connect(addr).expect("connect");
        let error = write_all_bounded(
            &mut stream,
            ProbeKind::LpdQueueState,
            b"\x01lp\n",
            Instant::now() + Duration::from_millis(800),
        )
        .expect_err("op 01 is not a read");
        assert!(error.contains("LPD_OPERATION_NOT_READ"), "{error}");
        assert!(
            error.contains("LPD_QUEUE_STATE"),
            "the refusal names the probe: {error}"
        );
        assert_eq!(accepted.join().expect("join"), 0, "a refused probe wrote bytes");
    }

    /// Row 51.75: a refused datagram puts nothing on the wire.
    ///
    /// Fails without the guard: before udp_send_bounded, the SLP path wrote to the socket directly, so
    /// these bytes would have reached the socket and the receiver would read them. The payload here is
    /// an SLP function 9 - a registration - which is exactly what this app must never send, and the
    /// refusal names the probe the way the TCP one does.
    #[test]
    fn t_a_refused_datagram_writes_nothing_to_the_socket() {
        use std::net::UdpSocket;
        let receiver = UdpSocket::bind("127.0.0.1:0").expect("bind receiver");
        receiver
            .set_read_timeout(Some(Duration::from_millis(300)))
            .expect("read timeout");
        let target = receiver.local_addr().expect("addr");
        let sender = UdpSocket::bind("127.0.0.1:0").expect("bind sender");
        sender.connect(target).expect("connect");

        // Version 2, function 9: an SLP service registration, not a service request.
        let registration = [2u8, 9, 0, 0, 0];
        let error = udp_send_bounded(&sender, ProbeKind::SlpServiceRequest, &registration)
            .expect_err("function 9 is not a service request");
        assert!(error.contains("SLP_FUNCTION_NOT_A_REQUEST"), "{error}");
        assert!(error.contains("SLP_SERVICE_REQUEST"), "the refusal names the probe: {error}");

        let mut buffer = [0u8; 32];
        match receiver.recv(&mut buffer) {
            Err(_) => {}
            Ok(read) => panic!("a refused datagram wrote {read} byte(s)"),
        }
    }

    /// Spec 51.4 (row 51.18): every write in this module is the one guarded function. Catches a
    /// probe added later that calls the socket directly and so never reaches the list.
    #[test]
    fn t_every_socket_write_in_this_module_goes_through_the_guard() {
        let source = include_str!("adaptive_probe.rs");
        // Built from two pieces so this test's own source is not one of the matches it counts.
        let needle = concat!("write", "_all(");
        let writes = source.matches(needle).count();
        assert_eq!(writes, 1, "one TCP write in this module, inside write_all_bounded");
        // Row 51.75: the datagram is the second write, and this test used to count only the first -
        // which is how it stayed green while the UDP path sent without asking.
        let datagram_needle = concat!(".send", "(");
        let datagrams = source.matches(datagram_needle).count();
        assert_eq!(datagrams, 1, "one UDP send in this module, inside udp_send_bounded");
        for (function, why) in [
            ("fn write_all_bounded(", "write_all_bounded must check the probe list before writing"),
            ("fn udp_send_bounded(", "udp_send_bounded must check the probe list before sending"),
        ] {
            let body = source
                .split(function)
                .nth(1)
                .unwrap_or_else(|| panic!("{function} exists"));
            let body = &body[..body.find("\n}").unwrap_or(body.len())];
            assert!(body.contains("probe_guard::check("), "{why}");
        }
    }

    /// Doc 08 section 5: a decoded RFC 1179 6.2 queue state identifies a
    /// printer, a bare status byte does not, and neither does a message that
    /// never reached its terminator.
    #[test]
    fn t_content_lpd_queue_state_identifies_and_a_single_byte_ack_does_not() {
        // SAFETY: RFC 1179 5.1 op 03 is "send queue state (short)". Op 01 is
        // "print any waiting jobs", so the request must never start with 0x01.
        assert_eq!(lpd_queue_state_request("lp"), b"\x03lp\n");
        for queue in LPD_QUEUE_NAMES {
            assert_eq!(lpd_queue_state_request(queue).first(), Some(&0x03u8));
        }

        let queue_state = parse_lpd_queue_state(b"\x00lp is ready and printing\nno entries\n\n")
            .expect("a 6.2 queue-state reply must parse");
        assert!(identifies_as_printer(&queue_state), "{queue_state:?}");
        assert!(is_printer_signal(&queue_state));
        match &queue_state {
            AnswerContent::LpdQueueState(state) => {
                assert_eq!(state.queue.as_deref(), Some("lp"));
                // The reply names the queue on the first line and lists one
                // line after it. The type counts the listing; the text itself
                // travels in raw_snippets.
                assert_eq!(state.job_lines, 1);
            }
            other => panic!("expected LpdQueueState, got {other:?}"),
        }

        // A diagnostic is the device answering in 6.2 form about our queue.
        let diagnostic = parse_lpd_queue_state(b"\x01queue lp is not accepting jobs\n")
            .expect("a 0x01 diagnostic must parse");
        assert!(identifies_as_printer(&diagnostic), "{diagnostic:?}");

        // A bare status byte is an answer that says nothing.
        let ack = parse_lpd_queue_state(b"\x00").expect("a bare status byte is an ack");
        assert_eq!(ack, AnswerContent::LpdAck(0x00));
        assert!(!identifies_as_printer(&ack), "a bare status byte identifies nothing");
        assert!(is_printer_signal(&ack));

        // Not a 6.2 reply at all: an unterminated listing, an unknown status
        // byte, or nothing back. None of these may become evidence of LPD.
        assert!(parse_lpd_queue_state(b"\x00lp is ready").is_none());
        assert!(parse_lpd_queue_state(b"\x07anything\n\n").is_none());
        assert!(parse_lpd_queue_state(b"").is_none());

        // The ladder follows the content: one status byte is not an LPD
        // classification and does not make the host printer-related.
        let (protocol, _, related, _, _, _) = classify_findings(
            &ReadEnd::Silence,
            None,
            &ReadEnd::Silence,
            None,
            None,
            None,
            Some(&ack),
            None,
            false,
        );
        assert_ne!(protocol, "lpd", "one byte is not an LPD classification");
        assert!(!related);
    }

    /// Doc 08 section 0: the two predicates ARE the rule, so they are asserted
    /// over every variant rather than over the ones a probe happens to produce
    /// today. A variant that moves from signal to identifying changes what the
    /// system is willing to believe about a device, and this is the test that
    /// fails when it moves.
    #[test]
    fn answer_content_predicates_are_the_rule_for_every_variant() {
        let attributes =
            AnswerContent::printer_attributes(Some("HP LaserJet 400".to_string()), None)
                .expect("one non-empty attribute must build PrinterAttributes");
        let pjl = AnswerContent::pjl_info_id("HP LaserJet 400".to_string())
            .expect("a non-empty model must build PjlInfoReply");

        // (content, identifies as a printer, counts as a printer signal)
        let table = vec![
            (attributes, true, true),
            (AnswerContent::IppStatusOnly(0x0000), false, true),
            (AnswerContent::IppGetMarkers, false, false),
            (pjl, true, true),
            (
                AnswerContent::LpdQueueState(LpdQueueState {
                    queue: Some("lp".to_string()),
                    job_lines: 0,
                }),
                true,
                true,
            ),
            (AnswerContent::LpdAck(0x00), false, true),
            (
                AnswerContent::WebPageModelText("HP LaserJet 400".to_string()),
                false,
                true,
            ),
            // Doc 12 step 1, owner addition: an mDNS `pdl-datastream`
            // announcement is the device describing its own service, which is a
            // different claim from a port accepting a connection. It is a
            // signal, it does not identify, and it is its own variant rather
            // than being folded into ConnectOnly.
            (AnswerContent::PdlDatastreamAnnounced, false, true),
            (AnswerContent::Banner, false, true),
            (AnswerContent::ConnectOnly, false, false),
            (AnswerContent::Unparsed, false, false),
        ];

        for (content, identifies, signal) in table {
            assert_eq!(
                identifies_as_printer(&content),
                identifies,
                "identifies_as_printer is wrong for {content:?}"
            );
            assert_eq!(
                is_printer_signal(&content),
                signal,
                "is_printer_signal is wrong for {content:?}"
            );
            if identifies {
                assert!(signal, "an identifying answer is always a signal: {content:?}");
            }
        }

        // An open port is not an answer: the one variant a bare connection
        // produces satisfies neither predicate.
        assert!(!identifies_as_printer(&AnswerContent::ConnectOnly));
        assert!(!is_printer_signal(&AnswerContent::ConnectOnly));

        // An empty value is an absent value, so it cannot build an identifying
        // answer at all - not even a value that is only whitespace.
        assert!(AnswerContent::printer_attributes(None, None).is_none());
        assert!(AnswerContent::printer_attributes(Some("   ".to_string()), None).is_none());
        assert!(AnswerContent::printer_attributes(None, Some("\t\n ".to_string())).is_none());
        assert!(AnswerContent::pjl_info_id(String::new()).is_none());
        assert!(AnswerContent::pjl_info_id(" \r\n ".to_string()).is_none());
    }

    #[test]
    fn vendor_tokens_use_word_boundaries_for_short_tokens() {
        assert!(!contains_word("php-fpm server", "hp"), "php must not match hp");
        assert!(contains_word("hp laserjet", "hp"));
        assert!(contains_word("hp/laserjet", "hp"));
        assert!(!contains_word("sharpening", "sharp"));
        assert!(contains_word("sharp mx-4071", "sharp"));
        assert!(!contains_word("dellusions", "dell"));
        assert!(contains_word("dell 1250c", "dell"));
        assert!(!contains_word("okidata-old", "oki"));
        assert!(contains_word("oki b412", "oki"));
    }

    #[test]
    fn vendor_scan_finds_printer_and_feature_tokens() {
        let found = scan_vendor_tokens("Server: CUPS/2.4.2 HP JetDirect AirPrint");
        assert!(found.contains(&"CUPS".to_string()));
        assert!(found.contains(&"HP".to_string()));
        assert!(found.contains(&"JetDirect".to_string()));
        assert!(found.contains(&"AirPrint".to_string()));
        assert!(!scan_vendor_tokens("nginx welcome page").contains(&"HP".to_string()));
    }

    #[test]
    fn printer_keywords_need_word_boundaries_too() {
        assert!(text_has_printer_keywords("Embedded Web Server — Printer Status"));
        assert!(text_has_printer_keywords("attributes-charset utf-8 ipp everywhere"));
        assert!(!text_has_printer_keywords("whipped cream recipes"), "\"whipped\" must not match ipp");
        assert!(!text_has_printer_keywords("welcome to my generic service"));
    }

    #[test]
    fn ipp_probe_request_encodes_get_printer_attributes() {
        let request = build_ipp_get_printer_attributes_request("127.0.0.1", 631, "/ipp/print");
        assert_eq!(&request[0..2], &[0x01, 0x01], "IPP version 1.1");
        assert_eq!(
            u16::from_be_bytes([request[2], request[3]]),
            0x000B,
            "op-code must be Get-Printer-Attributes"
        );
        assert!(request.ends_with(&[0x03]), "end-of-attributes terminator");
        let text = String::from_utf8_lossy(&request);
        assert!(text.contains("printer-name"));
        assert!(text.contains("printer-make-and-model"));
        assert!(!text.contains("Print-Job") && !text.contains("job-name"), "query-only request");
    }

    #[test]
    fn ipp_response_parser_extracts_identity_attributes() {
        let mut body = Vec::new();
        body.extend_from_slice(&[0x01, 0x01, 0x00, 0x00]);
        body.extend_from_slice(&7u32.to_be_bytes());
        body.push(0x01); // operation group
        push_ipp_attr(&mut body, 0x47, "attributes-charset", "utf-8");
        body.push(0x04); // printer group
        push_ipp_attr(&mut body, 0x42, "printer-name", "HP LaserJet");
        push_ipp_attr(&mut body, 0x42, "printer-make-and-model", "HP LaserJet Pro M404");
        body.push(0x03);

        let parsed = parse_ipp_response(&body).expect("valid body must parse");
        assert_eq!(parsed.status, 0x0000);
        assert_eq!(parsed.printer_name.as_deref(), Some("HP LaserJet"));
        assert_eq!(parsed.make_model.as_deref(), Some("HP LaserJet Pro M404"));
    }

    #[test]
    fn ipp_response_parser_rejects_non_ipp_bodies() {
        assert!(parse_ipp_response(b"HTTP/1.1 200 OK").is_none());
        assert!(parse_ipp_response(&[0x01]).is_none());
        // The parser still accepts a bare header, and that is no longer a
        // decision: parsing is not identifying. What the header means is
        // asserted in t_content_ipp_attributes_identify_and_an_ipp_header_alone_does_not.
        assert!(parse_ipp_response(&[0x01, 0x01, 0x00, 0x00, 0, 0, 0, 7]).is_some());
    }

    /// Doc 08 section 5: a decoded printer-description attribute identifies a
    /// printer; a bare IPP header does not, however parseable it is, and
    /// neither does an error status carrying attributes.
    #[test]
    fn t_content_ipp_attributes_identify_and_an_ipp_header_alone_does_not() {
        let with_attributes = IppParsed {
            status: 0x0000,
            printer_name: Some("HP LaserJet".to_string()),
            make_model: None,
        };
        let attributes = ipp_answer_content(&with_attributes);
        assert!(identifies_as_printer(&attributes), "{attributes:?}");

        let header_only = IppParsed {
            status: 0x0000,
            printer_name: None,
            make_model: None,
        };
        let bare = ipp_answer_content(&header_only);
        assert_eq!(bare, AnswerContent::IppStatusOnly(0x0000));
        assert!(
            !identifies_as_printer(&bare),
            "a header with no attribute groups described nothing"
        );
        assert!(is_printer_signal(&bare), "it is still evidence the protocol is here");

        // A non-success status is not an identification even when attributes
        // are present: the device refused the question.
        let refused = IppParsed {
            status: 0x040B,
            printer_name: Some("HP LaserJet".to_string()),
            make_model: None,
        };
        assert!(!identifies_as_printer(&ipp_answer_content(&refused)));

        // And the classification follows the content, not the word "ipp".
        let (protocol, _, related, confidence, flags, _) = classify_findings(
            &ReadEnd::Silence,
            None,
            &ReadEnd::Silence,
            None,
            None,
            Some(&attributes),
            None,
            None,
            false,
        );
        assert_eq!(protocol, "ipp");
        assert!(related);
        assert!(flags.ipp);
        assert!(confidence >= 85, "attributes are the strong IPP evidence, got {confidence}");

        let (protocol, _, related, confidence, flags, _) = classify_findings(
            &ReadEnd::Silence,
            None,
            &ReadEnd::Silence,
            None,
            None,
            Some(&bare),
            None,
            None,
            false,
        );
        assert_eq!(protocol, "ipp", "it answered as IPP");
        assert!(flags.ipp, "supports_ipp stays true: the protocol is here");
        assert!(!related, "an answer that does not identify may not carry a device");
        assert_eq!(confidence, 78, "the ladder's 'IPP is present, nothing described' number");
    }

    /// Doc 08 section 3: an echo of our own bytes is not a reply, a partial
    /// match is not a reply, and a model line with no terminator is an
    /// incomplete answer, which is not a reply we may act on.
    #[test]
    fn t_content_pjl_echo_of_our_own_bytes_is_not_a_reply() {
        assert_eq!(
            parse_pjl_info_id_reply(&pjl_info_id_request()),
            None,
            "the device echoing the query told us nothing"
        );
        assert_eq!(
            parse_pjl_info_id_reply(b"@PJL INFO\r\nHP LaserJet\r\n"),
            None,
            "a partial match is not an INFO ID response"
        );
        assert_eq!(
            parse_pjl_info_id_reply(b"@PJL INFO ID\r\nHP LaserJet 4250"),
            None,
            "an unterminated model line is an incomplete answer"
        );
        assert_eq!(
            parse_pjl_info_id_reply(b"\x1b%-12345X@PJL INFO ID\r\nHP LaserJet 4250\r\n\x1b%-12345X\r\n"),
            Some(AnswerContent::PjlInfoReply(PjlInfoId(
                "HP LaserJet 4250".to_string()
            )))
        );
    }

    /// Doc 08 section 5: IPP markers found by the GET stage never identify.
    /// The word "ipp" in a page is a label, and a label is not evidence.
    #[test]
    fn t_content_ipp_get_markers_never_identify() {
        let (protocol, _, related, _, flags, _) = classify_findings(
            &ReadEnd::Silence,
            None,
            &ReadEnd::Silence,
            None,
            None,
            Some(&AnswerContent::IppGetMarkers),
            None,
            None,
            true,
        );
        assert_eq!(protocol, "ipp");
        assert!(flags.ipp, "supports_ipp may be true: the service mentioned IPP");
        assert!(
            !related,
            "markers are a signal and cannot make a host printer-related on their own"
        );
    }

    #[test]
    fn slp_service_request_is_a_well_formed_read_only_service_request() {
        let request = build_slp_service_request();
        assert_eq!(request[0], 2, "SLPv2 version");
        assert_eq!(request[1], 1, "function must be a service request");
        let declared = ((request[2] as usize) << 16) | ((request[3] as usize) << 8) | request[4] as usize;
        assert_eq!(declared, request.len() - 5, "length field covers the rest of the message");
        let text = String::from_utf8_lossy(&request);
        assert!(text.contains("service:printer"), "asks for the printer service type");
        assert!(text.contains("DEFAULT"), "uses the default scope");
        // Nothing in an SLP service request registers, deregisters or changes a service.
        assert!(!text.contains("service:register") && !text.contains("service:deregister"));
    }

    #[test]
    fn only_a_version_2_service_reply_or_advert_counts_as_an_answer() {
        assert!(slp_reply_confirms(&[2, 7, 0, 0, 0]));
        assert!(slp_reply_confirms(&[2, 8, 0, 0, 0, 1, 2]));
        assert!(!slp_reply_confirms(&[]), "silence is not an answer");
        assert!(!slp_reply_confirms(&[2, 9, 0, 0, 0]), "an error reply is not an answer");
        assert!(
            !slp_reply_confirms(b"HTTP/1.1 200 OK\r\n\r\n"),
            "an HTTP banner on the datagram port is not an SLP answer"
        );
        assert!(!slp_reply_confirms(&[1, 7, 0, 0, 0]), "SLPv1 is not SLPv2");
    }

    #[test]
    fn an_escl_answer_needs_a_200_and_an_escl_document() {
        let escl_doc = b"HTTP/1.1 200 OK\r\nContent-Type: text/xml\r\n\r\n<scan:ScannerCapabilities xmlns:scan=\"http://schemas.hp.com/eSCL\"/>";
        let note = escl_answer_note(escl_doc).expect("a real eSCL document must confirm");
        assert!(note.contains("ScannerCapabilities"), "note names what answered: {note}");

        let not_found = b"HTTP/1.1 404 Not Found\r\nContent-Type: text/html\r\n\r\n<html>no eSCL here</html>";
        assert!(escl_answer_note(not_found).is_none(), "a 404 page is not a scanner");

        let html_ok = b"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n\r\n<html><title>Printer</title></html>";
        assert!(escl_answer_note(html_ok).is_none(), "a 200 HTML page is not a scanner");

        let unauthorized = b"HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic\r\n\r\n<scan:ScannerCapabilities/>";
        assert!(escl_answer_note(unauthorized).is_none(), "an auth prompt is not a scanner");

        assert!(escl_answer_note(b"").is_none(), "silence is not a scanner");
    }

    #[test]
    fn sanitize_snippet_escapes_control_bytes_and_truncates() {
        assert_eq!(sanitize_snippet(b"HP JetDirect\r\n", 200), "HP JetDirect\\r\\n");
        assert_eq!(sanitize_snippet(&[0x01, 0x01, b'A'], 200), "\\x01\\x01A");
        let long = vec![b'x'; 300];
        let sanitized = sanitize_snippet(&long, 100);
        assert!(sanitized.starts_with('x') && sanitized.ends_with("..."));
        assert!(sanitized.len() < 120);
    }

    #[test]
    fn confidence_clamp_respects_cap() {
        assert_eq!(clamp_conf(120), CONFIDENCE_CAP);
        assert_eq!(clamp_conf(50), 50);
        assert_eq!(clamp_conf(0), 0);
    }

    #[test]
    fn chunked_decoder_handles_two_chunks() {
        let payload = b"0123456789ABCDEF";
        let mut wire = format!("{:x}\r\n", payload.len() / 2).into_bytes();
        wire.extend_from_slice(&payload[..payload.len() / 2]);
        wire.extend_from_slice(b"\r\n");
        wire.extend_from_slice(&format!("{:x}\r\n", payload.len() / 2).into_bytes());
        wire.extend_from_slice(&payload[payload.len() / 2..]);
        wire.extend_from_slice(b"\r\n0\r\n\r\n");
        assert_eq!(decode_chunked(&wire).as_deref(), Some(&payload[..]));
    }

    #[test]
    fn priors_boost_matching_protocol_but_never_gate() {
        let mut report = ProbeReport::empty(631);
        report.protocol = "ipp".to_string();
        report.confidence = 92;
        apply_priors(&mut report, 631);
        // +15 boost, clamped at the 98 honesty cap.
        assert_eq!(report.confidence, CONFIDENCE_CAP);
        assert!(report.evidence.iter().any(|l| l.contains("standard IPP port")));

        // IPP confirmed on 8080: no boost, still classified.
        let mut report = ProbeReport::empty(8080);
        report.protocol = "ipp".to_string();
        report.confidence = 92;
        apply_priors(&mut report, 8080);
        assert_eq!(report.confidence, 92);
        assert!(report
            .evidence
            .iter()
            .any(|l| l.contains("port-agnostic")));

        // Raw candidate on 9100 gets the JetDirect prior.
        let mut report = ProbeReport::empty(9100);
        report.protocol = "raw-jetdirect-candidate".to_string();
        report.confidence = 45;
        apply_priors(&mut report, 9100);
        assert_eq!(report.confidence, 60);
    }

    /// Doc 08 / doc 12 step 4: the verdict that crosses to Kotlin is computed from the
    /// answer and from nothing else, so neither the legacy score nor the printer-related
    /// flag can stand in for an answer.
    #[test]
    fn doc12_step4_the_wire_verdict_comes_from_the_answer_alone() {
        let mut identified = ProbeReport::empty(631);
        identified.answer = AnswerContent::printer_attributes(
            Some("OfficeJet Pro 9010".to_string()),
            None,
        );
        identified.is_printer_related = false;
        identified.confidence = 0;
        stamp_identity_verdict(&mut identified);
        assert!(identified.identifies_as_printer, "the answer identifies it");

        let mut open_only = ProbeReport::empty(9100);
        open_only.answer = Some(AnswerContent::ConnectOnly);
        open_only.is_printer_related = true;
        open_only.confidence = 70;
        stamp_identity_verdict(&mut open_only);
        assert!(
            !open_only.identifies_as_printer,
            "an open raw port identifies nothing, whatever it is worth to the legacy score"
        );

        let mut silent = ProbeReport::empty(80);
        silent.is_printer_related = true;
        silent.confidence = 95;
        stamp_identity_verdict(&mut silent);
        assert!(!silent.identifies_as_printer, "no answer, no verdict");
    }
}
