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

#[path = "../src/discovery/adaptive_probe.rs"]
mod adaptive_probe;

use adaptive_probe::{adaptive_probe_many, AnswerContent};
use printer_core::discovery::fingerprint::{evaluate, Band, Signals};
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

#[test]
fn an_ipp_printer_with_a_web_page_is_asked_noted_and_banded_by_the_ordinary_probe() {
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
