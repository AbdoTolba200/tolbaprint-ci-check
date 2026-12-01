//! Drives the IPP simulator fixture directly, so the fixture itself is covered by CI: each test names
//! the failure it wants and asserts the response the engine would meet.

#[path = "support/ipp_sim.rs"]
mod ipp_sim;

use ipp_sim::{Scenario, SimConfig};
use std::io::{Read, Write};
use std::net::TcpStream;

fn ipp_request(operation_id: u16, attributes: &[(&str, &str)], document: &[u8]) -> Vec<u8> {
    let mut bytes = Vec::new();
    bytes.extend_from_slice(&[0x02, 0x00]);
    bytes.extend_from_slice(&operation_id.to_be_bytes());
    bytes.extend_from_slice(&7u32.to_be_bytes());
    bytes.push(0x01); // operation attributes
    push_text(&mut bytes, 0x47, "attributes-charset", "utf-8");
    push_text(&mut bytes, 0x48, "attributes-natural-language", "en");
    push_text(&mut bytes, 0x45, "printer-uri", "ipp://127.0.0.1/ipp/print");
    for (name, value) in attributes {
        push_text(&mut bytes, 0x42, name, value);
    }
    bytes.push(0x03);
    bytes.extend_from_slice(document);
    bytes
}

fn push_text(bytes: &mut Vec<u8>, tag: u8, name: &str, value: &str) {
    bytes.push(tag);
    bytes.extend_from_slice(&(name.len() as u16).to_be_bytes());
    bytes.extend_from_slice(name.as_bytes());
    bytes.extend_from_slice(&(value.len() as u16).to_be_bytes());
    bytes.extend_from_slice(value.as_bytes());
}

fn round_trip(scenario: Scenario, request: Vec<u8>) -> Vec<u8> {
    let sim = ipp_sim::start(SimConfig { scenario, port: 0, log_path: None }).expect("simulator starts");
    let mut stream = TcpStream::connect(("127.0.0.1", sim.port)).expect("connect");
    stream.write_all(&request).expect("write request");
    let mut response = Vec::new();
    stream.read_to_end(&mut response).expect("read response");
    response
}

fn status(response: &[u8]) -> u16 {
    assert!(response.len() >= 4, "response too short: {response:?}");
    u16::from_be_bytes([response[2], response[3]])
}

fn contains(response: &[u8], needle: &str) -> bool {
    String::from_utf8_lossy(response).contains(needle)
}

#[test]
fn get_printer_attributes_returns_capabilities() {
    let response = round_trip(Scenario::Ok, ipp_request(ipp_sim::OP_GET_PRINTER_ATTRIBUTES, &[], &[]));
    assert_eq!(0x0000, status(&response));
    assert!(contains(&response, "media-ready"));
    assert!(contains(&response, "job-password-supported"));
}

#[test]
fn print_job_is_accepted_when_everything_matches() {
    let response = round_trip(
        Scenario::Ok,
        ipp_request(
            ipp_sim::OP_PRINT_JOB,
            &[("media", "iso_a4_210x297mm"), ("document-format", "application/pdf"), ("job-password", "4321")],
            b"%PDF-1.4 test",
        ),
    );
    assert_eq!(0x0000, status(&response));
    assert!(contains(&response, "job-id"));
    assert!(contains(&response, "job-uri"));
    assert!(contains(&response, "job-state-reasons"));
}

#[test]
fn wrong_paper_is_refused() {
    let response = round_trip(
        Scenario::WrongPaper,
        ipp_request(
            ipp_sim::OP_PRINT_JOB,
            &[("media", "na_letter_8.5x11in"), ("document-format", "application/pdf")],
            b"%PDF-1.4",
        ),
    );
    assert_eq!(0x040B, status(&response));
    assert!(contains(&response, "media not supported"));
    assert!(!contains(&response, "job-uri"), "a refused job has no job-uri");
}

#[test]
fn tray_not_ready_is_refused_with_the_reason() {
    let response = round_trip(
        Scenario::TrayNotReady,
        ipp_request(
            ipp_sim::OP_PRINT_JOB,
            &[("media", "iso_a4_210x297mm"), ("document-format", "application/pdf")],
            b"%PDF-1.4",
        ),
    );
    assert_eq!(0x0506, status(&response));
    assert!(contains(&response, "media-empty"));
}

#[test]
fn unsupported_format_is_refused() {
    let response = round_trip(
        Scenario::UnsupportedFormat,
        ipp_request(
            ipp_sim::OP_PRINT_JOB,
            &[("media", "iso_a4_210x297mm"), ("document-format", "application/octet-stream")],
            b"not a pdf",
        ),
    );
    assert_eq!(0x040A, status(&response));
}

#[test]
fn connection_drops_mid_job() {
    let sim = ipp_sim::start(SimConfig { scenario: Scenario::DropMidJob, port: 0, log_path: None })
        .expect("simulator starts");
    let mut stream = TcpStream::connect(("127.0.0.1", sim.port)).expect("connect");
    stream
        .write_all(&ipp_request(
            ipp_sim::OP_PRINT_JOB,
            &[("media", "iso_a4_210x297mm"), ("document-format", "application/pdf")],
            b"%PDF-1.4",
        ))
        .expect("write");
    let mut response = Vec::new();
    let _ = stream.read_to_end(&mut response);
    // A half response must never look like a complete one.
    assert!(!response.is_empty(), "expected a partial response before the drop");
    assert_ne!(0x03, *response.last().unwrap(), "response must not be terminated");
}

#[test]
fn http_transport_can_demand_auth() {
    let sim = ipp_sim::start(SimConfig { scenario: Scenario::Auth401, port: 0, log_path: None })
        .expect("simulator starts");
    let mut stream = TcpStream::connect(("127.0.0.1", sim.port)).expect("connect");
    let body = ipp_request(ipp_sim::OP_GET_PRINTER_ATTRIBUTES, &[], &[]);
    let head = format!(
        "POST /ipp/print HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/ipp\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    );
    stream.write_all(head.as_bytes()).expect("write head");
    stream.write_all(&body).expect("write body");
    let mut response = Vec::new();
    let _ = stream.read_to_end(&mut response);
    let text = String::from_utf8_lossy(&response);
    assert!(text.starts_with("HTTP/1.1 401"), "got: {text}");
    assert!(text.to_ascii_lowercase().contains("www-authenticate: basic"));
}

#[test]
fn the_log_records_that_a_job_password_arrived() {
    let path = std::env::temp_dir().join(format!("ipp-sim-log-{}.jsonl", std::process::id()));
    let _ = std::fs::remove_file(&path);
    let sim = ipp_sim::start(SimConfig {
        scenario: Scenario::Ok,
        port: 0,
        log_path: Some(path.clone()),
    })
    .expect("simulator starts");
    let mut stream = TcpStream::connect(("127.0.0.1", sim.port)).expect("connect");
    stream
        .write_all(&ipp_request(
            ipp_sim::OP_PRINT_JOB,
            &[("media", "iso_a4_210x297mm"), ("document-format", "application/pdf"), ("job-password", "9999")],
            b"%PDF-1.4",
        ))
        .expect("write");
    let mut response = Vec::new();
    let _ = stream.read_to_end(&mut response);
    // Give the writer thread a moment before reading the log.
    std::thread::sleep(std::time::Duration::from_millis(100));
    let lines = sim.log_lines();
    assert!(!lines.is_empty(), "expected at least one logged request");
    assert!(
        lines.iter().any(|line| line.contains("\"jobPassword\":true")),
        "log did not record the job password: {lines:?}"
    );
    let _ = std::fs::remove_file(&path);
}

#[test]
fn tray_not_ready_lists_no_ready_media() {
    let response = round_trip(Scenario::TrayNotReady, ipp_request(ipp_sim::OP_GET_PRINTER_ATTRIBUTES, &[], &[]));
    assert!(contains(&response, "media-empty-error"));
    assert!(!contains(&response, "iso_a4_210x297mm"), "an empty tray must not list ready media");
}
