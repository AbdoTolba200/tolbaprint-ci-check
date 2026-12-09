//! classification_band: the ordinary probe, over a real socket, from "port open" to "the engine says
//! what this device is".
//!
//! The device here is shaped like a real IPP printer and like the rig: it answers an HTTP GET with an
//! HTML page and it answers the IPP Get-Printer-Attributes POST with printer attributes. That is what
//! makes this the path the app actually walks - no forcing, no seam, the generic probe as
//! probeProtocolReports calls it.
//!
//! What it would catch:
//!   - the IPP stage being skipped for a device that did answer HTTP, which would leave every such
//!     device at UNKNOWN_DEVICE with nothing in the log to say why;
//!   - the answer not being noted under the host and port, which the engine drops silently and which
//!     is how a decoded answer reaches no band at all;
//!   - a change to the evidence weight or the band thresholds that stopped an IPP attribute answer
//!     reaching the candidate band.
//!
//! The band half is also asserted, from hand-built signals, by s51_5_ipp_attributes_reach_the_candidate_band
//! at src/discovery/fingerprint.rs:2248-2260. This one earns the same signals over the wire.

mod support;

#[allow(dead_code)]
#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;

pub mod discovery {
    pub use printer_core::discovery::fingerprint_answers;
}

// The engine modules import the probe allow-list through crate:: so this binary declares it too
// (spec 51.4, row 51.18).
#[path = "../src/probe_guard.rs"]
pub mod probe_guard;

#[path = "../src/discovery/adaptive_probe.rs"]
mod adaptive_probe;

use adaptive_probe::{adaptive_probe_many, AnswerContent};
use printer_core::discovery::fingerprint::{
    evaluate, Band, DeviceAction, Signals, MAX_SCORE_WITHOUT_CROSS_LAYER,
};
use printer_core::discovery::fingerprint_answers;

use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::Duration;

use support::{
    attr, build_ipp_body, standard_operation_attrs, IppVal, GROUP_PRINTER_ATTRIBUTES,
    IPP_SUCCESSFUL_OK, TAG_NAME_WITHOUT_LANGUAGE,
};

const HOST: &str = "127.0.0.1";

/// The device's web page, which is what tells the probe this port speaks HTTP at all.
const WEB_PAGE: &[u8] = b"HTTP/1.1 200 OK\r\nServer: TolbaPrintSim/1.0\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><head><title>TolbaPrint Lab LP-100</title></head><body>idle</body></html>";

/// The IPP answer, as bytes on the wire: a Get-Printer-Attributes response naming the printer.
fn ipp_attributes_response() -> Vec<u8> {
    let mut attrs = standard_operation_attrs();
    attrs.push(attr(
        GROUP_PRINTER_ATTRIBUTES,
        TAG_NAME_WITHOUT_LANGUAGE,
        "printer-name",
        IppVal::Str("TolbaPrint Lab LP-100"),
    ));
    attrs.push(attr(
        GROUP_PRINTER_ATTRIBUTES,
        TAG_NAME_WITHOUT_LANGUAGE,
        "printer-make-and-model",
        IppVal::Str("TolbaPrint Lab LP-100"),
    ));
    let body = build_ipp_body(IPP_SUCCESSFUL_OK, 77, &attrs);
    let mut out = format!(
        "HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    )
    .into_bytes();
    out.extend_from_slice(&body);
    out
}

/// An IPP printer with a web page: the shape the rig and a real device both have.
fn serve(listener: TcpListener, posts: Arc<AtomicUsize>) {
    for stream in listener.incoming() {
        let Ok(mut stream) = stream else { return };
        let posts = Arc::clone(&posts);
        thread::spawn(move || {
            let _ = stream.set_read_timeout(Some(Duration::from_millis(1500)));
            let mut head = [0u8; 2048];
            let Ok(read) = stream.read(&mut head) else { return };
            if read == 0 {
                return;
            }
            let request = &head[..read];
            if request.starts_with(b"POST ") {
                posts.fetch_add(1, Ordering::SeqCst);
                let _ = stream.write_all(&ipp_attributes_response());
            } else if request.starts_with(b"GET ") || request.starts_with(b"HEAD ") {
                let _ = stream.write_all(WEB_PAGE);
            }
            let _ = stream.flush();
        });
    }
}

/// The engine's answer registry is process-global (fingerprint_answers::begin / end) and cargo runs a
/// binary's tests on parallel threads, so one test's end() can clear the registry between another's
/// probe and its lookup. Gate run 48287191688 failed exactly that way: the probe's own evidence showed
/// the IPP answer had arrived and had been posted to, and the lookup then found no kind for the port.
/// The three tests that drive the registry hold this lock for their whole body.
fn registry_lock() -> std::sync::MutexGuard<'static, ()> {
    static LOCK: std::sync::OnceLock<std::sync::Mutex<()>> = std::sync::OnceLock::new();
    LOCK.get_or_init(|| std::sync::Mutex::new(()))
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

#[test]
fn an_ipp_printer_with_a_web_page_is_asked_noted_and_banded_by_the_ordinary_probe() {
    let _registry = registry_lock();
    let listener = TcpListener::bind((HOST, 0)).expect("a free port on loopback");
    let port = listener.local_addr().expect("a bound address").port();
    let posts = Arc::new(AtomicUsize::new(0));
    let server = {
        let posts = Arc::clone(&posts);
        thread::spawn(move || serve(listener, posts))
    };

    // adaptive_probe_many, not adaptive_probe: the many entry is the one that notes each port's answer
    // (adaptive_probe.rs:944-958), and it is the one the app calls (PrinterNetworkTools.kt:1078). The
    // single-port entry answers the same question and notes nothing, so a test written against it would
    // prove the probe works and the engine hears nothing.
    fingerprint_answers::begin();
    let reports = adaptive_probe_many(HOST, &[port as i32], 1500);
    let kind = fingerprint_answers::kind_for(HOST, port);
    fingerprint_answers::end();
    let report = reports.into_iter().next().expect("one report for one port");

    assert!(
        matches!(report.answer, Some(AnswerContent::PrinterAttributes(_))),
        "the ordinary probe must ask IPP once the port has answered HTTP, got {:?}; evidence: {:?}",
        report.answer,
        report.evidence
    );
    assert!(
        posts.load(Ordering::SeqCst) > 0,
        "an IPP POST must have reached the device; evidence: {:?}",
        report.evidence
    );
    assert_eq!(
        kind, "PrinterAttributes",
        "the answer must be noted under the host and port or the engine never hears it; evidence: {:?}",
        report.evidence
    );

    // The signal below is the one fingerprint.rs:539 derives from that note: ipp_attributes_answered
    // is true only for an attributes answer, so the note above is exactly what turns it on.
    let mut signals = Signals::default();
    signals.ip = HOST.to_string();
    signals.responding_ports = vec![port];
    signals.ipp_attributes_answered = kind == "PrinterAttributes";
    let verdict = evaluate(&signals);

    assert_eq!(
        verdict.band,
        Band::PrinterCandidate,
        "an IPP attribute answer is evidence a printer exists, and one layer cannot confirm it; got {:?} at confidence {}",
        verdict.band,
        verdict.confidence
    );
    assert!(
        verdict.needs_active_verification(),
        "a candidate is a device to verify, not a device to print to; got {:?}",
        verdict.primary_action()
    );
    // 55 is what this run produced: the probe asks an OS-assigned port, so no print-range port prior
    // applies and the score is the IPP evidence alone. The same device on 631 in a real scan scores
    // 84 - the port prior adds its weight and the single-layer cap holds the total at
    // MAX_SCORE_WITHOUT_CROSS_LAYER - and is still a candidate, because one layer cannot confirm.
    assert_eq!(
        verdict.confidence, 55,
        "the score is the IPP attribute evidence alone; if this moved, the weight or the cap changed"
    );

    drop(server);
}

/// A device that accepts the connection and says nothing at all: the shape of a socket that is open
/// because something else on the network answers for it, or a printer that is asleep behind a proxy.
fn serve_silently(listener: TcpListener) {
    for stream in listener.incoming() {
        let Ok(stream) = stream else { return };
        // Accepted and held open, never written to. Dropping it immediately would look like a reset,
        // which is a different answer from silence.
        thread::spawn(move || {
            let _ = stream.set_read_timeout(Some(Duration::from_millis(1500)));
            thread::sleep(Duration::from_millis(1200));
        });
    }
}

/// A device with a web page that is not a printer: GET answers HTML, anything else is refused.
fn serve_web_only(listener: TcpListener) {
    for stream in listener.incoming() {
        let Ok(mut stream) = stream else { return };
        thread::spawn(move || {
            let _ = stream.set_read_timeout(Some(Duration::from_millis(1500)));
            let mut head = [0u8; 2048];
            let Ok(read) = stream.read(&mut head) else { return };
            if read == 0 {
                return;
            }
            if head[..read].starts_with(b"GET ") || head[..read].starts_with(b"HEAD ") {
                let _ = stream.write_all(WEB_PAGE);
            } else {
                // No IPP answer: a plain 404 for everything else, which is what a web server that
                // knows nothing about IPP does with a POST to an unknown path.
                let _ = stream.write_all(
                    b"HTTP/1.1 404 Not Found\r\nContent-Type: text/plain\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                );
            }
            let _ = stream.flush();
        });
    }
}

#[test]
fn a_device_that_answers_nothing_is_unknown_and_is_not_offered_as_a_printer() {
    let _registry = registry_lock();
    // The other side of the band boundary from the IPP case above. A socket that is open and silent
    // is the commonest thing a scan meets, and it must not read as a printer: no answer is noted, no
    // IPP evidence is claimed, and the band stays UNKNOWN_DEVICE.
    //
    // What it would catch: a probe that turns "the port accepted a connection" into printer evidence,
    // and a note written for an answer that never arrived (which would band a silent host as a
    // candidate on evidence nobody produced).
    let listener = TcpListener::bind((HOST, 0)).expect("a free port on loopback");
    let port = listener.local_addr().expect("a bound address").port();
    let server = thread::spawn(move || serve_silently(listener));

    fingerprint_answers::begin();
    let reports = adaptive_probe_many(HOST, &[port as i32], 1500);
    let kind = fingerprint_answers::kind_for(HOST, port);
    fingerprint_answers::end();
    let report = reports.into_iter().next().expect("one report for one port");

    assert!(
        report.answer.is_none(),
        "a silent port produced an answer: {:?}; evidence: {:?}",
        report.answer,
        report.evidence
    );
    assert!(
        kind.is_empty() || kind == "None",
        "an answer was noted for a port that never answered: {kind:?}"
    );

    // 9100 is a print-range port, so the port prior is exactly the evidence in play: an open port
    // with nothing behind it. It is fed as signals rather than probed, because the point is what the
    // engine does with a prior and not what the probe does with a socket.
    let mut signals = Signals::default();
    signals.ip = HOST.to_string();
    signals.responding_ports = Vec::new();
    signals.open_ports = vec![9100];
    signals.ipp_attributes_answered = kind == "PrinterAttributes";
    let verdict = evaluate(&signals);

    assert_eq!(
        verdict.band,
        Band::UnknownDevice,
        "an open, silent port is not a printer; got {:?} at confidence {}",
        verdict.band,
        verdict.confidence
    );
    assert_eq!(
        verdict.confidence, 25,
        "an open print-range port is worth its prior weight (25) and no more; if this moved, a port \
         prior started counting as proof"
    );
    // needs_active_verification is "not confirmed", which is true of an unknown device too, so the
    // claim that matters here is the offering one: a silent device must never be offered for print,
    // and the action the app takes is Ignore.
    assert!(
        !verdict.may_be_offered_for_printing(),
        "a silent device must never be offered for printing"
    );
    assert_eq!(
        verdict.primary_action(),
        DeviceAction::Ignore,
        "a silent device is ignored, not verified: there is nothing to verify"
    );

    drop(server);
}

#[test]
fn a_web_page_without_an_ipp_answer_is_not_a_printer_band() {
    let _registry = registry_lock();
    // The state the "real printer state" claim rests on besides silence: a device that answers HTTP
    // and nothing else. It must not be banded as a printer and must not carry an IPP attribute
    // answer, because a web server that 404s a POST has told us nothing about printing.
    //
    // What it would catch: an IPP stage that reads any HTTP 200 as an IPP answer, and a band that
    // treats "answered something" as "is a printer".
    let listener = TcpListener::bind((HOST, 0)).expect("a free port on loopback");
    let port = listener.local_addr().expect("a bound address").port();
    let server = thread::spawn(move || serve_web_only(listener));

    fingerprint_answers::begin();
    let reports = adaptive_probe_many(HOST, &[port as i32], 1500);
    let kind = fingerprint_answers::kind_for(HOST, port);
    fingerprint_answers::end();
    let report = reports.into_iter().next().expect("one report for one port");

    assert!(
        !matches!(report.answer, Some(AnswerContent::PrinterAttributes(_))),
        "a 404 for the IPP POST was read as printer attributes: {:?}",
        report.answer
    );
    assert_ne!(
        kind, "PrinterAttributes",
        "an IPP attribute answer was noted for a device that refused the POST"
    );

    let mut signals = Signals::default();
    signals.ip = HOST.to_string();
    signals.responding_ports = vec![port];
    signals.http_server = "TolbaPrintSim/1.0".to_string();
    signals.http_title = "TolbaPrint Lab LP-100".to_string();
    signals.ipp_attributes_answered = kind == "PrinterAttributes";
    let verdict = evaluate(&signals);

    assert_ne!(
        verdict.band,
        Band::ConfirmedPrinter,
        "a web page alone confirmed a printer; got {:?} at confidence {}",
        verdict.band,
        verdict.confidence
    );

    drop(server);
}

#[test]
fn a_631_port_prior_reaches_the_cap_and_stays_a_candidate() {
    // The boundary the existing test only describes in a comment (classification_band.rs:167-169):
    // the same IPP answer on 631 instead of an OS-assigned port. The port prior adds its weight to
    // the IPP evidence and the single-layer cap holds the total at MAX_SCORE_WITHOUT_CROSS_LAYER, so
    // the device is one point short of CONFIRMED_THRESHOLD and stays a candidate.
    //
    // No socket: evaluate is a pure function of the signals, so this needs no second listener.
    //
    // What it would catch: the cap being raised to or past CONFIRMED_THRESHOLD (which would confirm a
    // printer from one protocol layer and delete the "verify before printing" step), and the 631 prior
    // being dropped or reweighted.
    let mut signals = Signals::default();
    signals.ip = HOST.to_string();
    signals.open_ports = vec![631];
    signals.responding_ports = vec![631];
    signals.ipp_attributes_answered = true;
    let verdict = evaluate(&signals);

    assert_eq!(
        verdict.confidence, MAX_SCORE_WITHOUT_CROSS_LAYER,
        "631 plus an IPP attribute answer must sit exactly on the single-layer cap; got {}",
        verdict.confidence
    );
    assert_eq!(
        verdict.band,
        Band::PrinterCandidate,
        "one protocol layer cannot confirm a printer, however loud; got {:?} at confidence {}",
        verdict.band,
        verdict.confidence
    );
    assert!(
        verdict.needs_active_verification(),
        "a 631 candidate is a device to verify, not one to print to"
    );
}
