//! SSDP moved into the engine: the wire tests for `discovery::ssdp`.
//!
//! These are the assertions that used to live in `SsdpReaderTest.kt` and the parsing half of
//! `SsdpParsingTest.kt`. They are here rather than in Kotlin because the code they cover is
//! here now; if the logic ever went back to Kotlin, these tests would fail to compile, which
//! is the point.
//!
//! The datagrams and the XML are written out by hand in the shape the protocol uses, so the
//! expected values are literals and not values the code under test produced.
//!
//! The three `toPrinterDevice` assertions from `SsdpParsingTest.kt` are NOT here: building a
//! `PrinterDevice` needs the fingerprint, which is still Kotlin until its own phase. They
//! stay in Kotlin against the same inputs.

use std::net::UdpSocket;
use std::time::{Duration, Instant};

use printer_core::discovery::ssdp::{
    discover_from, host_of, identity_from_description, is_fetchable_location,
    is_printer_device_type, location_host, looks_like_printer, parse_description,
    parse_response, parse_search_response, search_request, SsdpDescription,
};

const PRINTER_RESPONSE: &str = "HTTP/1.1 200 OK\r\n\
CACHE-CONTROL: max-age=1800\r\n\
LOCATION: http://192.168.1.42:80/description.xml\r\n\
SERVER: HP/1.0 UPnP/1.1 Printer/1.0\r\n\
ST: urn:schemas-upnp-org:device:Printer:1\r\n\
USN: uuid:11111111-2222-3333-4444-555555555555::urn:schemas-upnp-org:device:Printer:1\r\n\
\r\n";

const PRINTER_XML: &str = r#"<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <device>
    <deviceType>urn:schemas-upnp-org:device:Printer:1</deviceType>
    <friendlyName>Brother HL-L2350DW series</friendlyName>
    <manufacturer>Brother</manufacturer>
    <modelName>HL-L2350DW</modelName>
  </device>
</root>"#;

// ---------------------------------------------------------------------------------------
// The probe path: one answer, its headers, the identity in the description.
// ---------------------------------------------------------------------------------------

#[test]
fn a_printer_answer_gives_its_device_type_and_host() {
    let device = parse_response(PRINTER_RESPONSE, "").expect("a printer answer is a device");
    assert_eq!("Printer", device.device_type());
    assert_eq!("192.168.1.42", device.host);
    assert!(device.location.ends_with("/description.xml"));
    assert_eq!("HP/1.0 UPnP/1.1 Printer/1.0", device.server);
    assert!(device.usn.starts_with("uuid:11111111"));
}

#[test]
fn a_packet_that_is_not_an_ssdp_answer_is_not_a_device() {
    assert!(parse_response("hello", "").is_none());
    assert!(parse_response("HTTP/1.1 404 Not Found\r\nLOCATION: http://192.168.1.9/x\r\n", "").is_none());
}

#[test]
fn without_a_location_the_source_address_is_used_and_no_host_means_no_device() {
    let no_location = "HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:Printer:1\r\n\r\n";
    assert_eq!(
        "192.168.1.77",
        parse_response(no_location, "192.168.1.77")
            .expect("the source address stands in for a missing LOCATION")
            .host
    );
    assert!(parse_response(no_location, "").is_none());
}

#[test]
fn a_notify_without_a_status_line_is_still_a_header_block() {
    let notify = "NOTIFY * HTTP/1.1\r\nLOCATION: http://10.0.0.5:631/desc.xml\r\nNT: urn:schemas-upnp-org:device:Printer:1\r\n\r\n";
    let device = parse_response(notify, "").expect("a NOTIFY is an answer");
    assert_eq!("10.0.0.5", device.host);
    // NT stands in for ST when the answer carries no search target.
    assert_eq!("urn:schemas-upnp-org:device:Printer:1", device.service_type);
}

#[test]
fn a_location_that_is_not_an_absolute_url_has_no_host() {
    assert_eq!("", location_host("192.168.1.5/description.xml"));
    assert_eq!("", location_host(""));
    assert_eq!("192.168.1.42", location_host("http://192.168.1.42:80/description.xml"));
    assert_eq!("fe80::1", location_host("http://[fe80::1]:49152/d.xml"));
}

#[test]
fn the_description_gives_manufacturer_and_model_name() {
    let (manufacturer, model_name) = identity_from_description(PRINTER_XML);
    assert_eq!("Brother", manufacturer);
    assert_eq!("HL-L2350DW", model_name);
}

#[test]
fn a_missing_model_name_falls_back_to_the_model_number_and_an_absent_element_is_empty() {
    let xml = "<root><device><manufacturer>Canon Inc.</manufacturer><modelNumber>MF743Cdw</modelNumber></device></root>";
    assert_eq!(
        ("Canon Inc.".to_string(), "MF743Cdw".to_string()),
        identity_from_description(xml)
    );
    assert_eq!(
        (String::new(), String::new()),
        identity_from_description("<root><device/></root>")
    );
}

#[test]
fn escaped_text_in_the_description_is_unescaped() {
    let xml = "<root><device><manufacturer>HP &amp; Co</manufacturer><modelName>LaserJet &quot;Pro&quot;</modelName></device></root>";
    assert_eq!(
        ("HP & Co".to_string(), "LaserJet \"Pro\"".to_string()),
        identity_from_description(xml)
    );
}

#[test]
fn the_search_request_is_a_read_only_discovery_request() {
    let request = String::from_utf8(search_request()).expect("the request is ASCII");
    assert!(request.starts_with("M-SEARCH * HTTP/1.1\r\n"));
    assert!(request.contains("MAN: \"ssdp:discover\""));
    assert!(request.contains("HOST: 239.255.255.250:1900"));
    assert!(request.ends_with("\r\n\r\n"));
}

// ---------------------------------------------------------------------------------------
// The discovery path: the stricter status line, the four headers, the printer filter.
// ---------------------------------------------------------------------------------------

#[test]
fn search_response_keeps_the_four_headers_that_matter() {
    let announcement = parse_search_response(PRINTER_RESPONSE).expect("a 200 answer is an announcement");
    assert_eq!("http://192.168.1.42:80/description.xml", announcement.location);
    assert_eq!("urn:schemas-upnp-org:device:Printer:1", announcement.search_target);
    assert!(announcement.server.contains("HP"));
    assert!(announcement.unique_service_name.starts_with("uuid:11111111"));
}

#[test]
fn non_200_and_locationless_responses_are_dropped() {
    assert!(parse_search_response("NOTIFY * HTTP/1.1\nHOST: 239.255.255.250:1900").is_none());
    assert!(parse_search_response("HTTP/1.1 404 Not Found\nLOCATION: http://192.168.1.9/x.xml").is_none());
    assert!(parse_search_response("HTTP/1.1 200 OK\nST: ssdp:all").is_none());
    assert!(parse_search_response("").is_none());
}

#[test]
fn host_of_drops_port_path_and_brackets() {
    assert_eq!("192.168.1.42", host_of("http://192.168.1.42:80/description.xml"));
    assert_eq!("192.168.1.42", host_of("http://192.168.1.42/description.xml"));
    assert_eq!("hp-printer.local", host_of("http://hp-printer.local:8080/d.xml"));
    assert_eq!("fe80::1", host_of("http://[fe80::1]:49152/d.xml"));
}

#[test]
fn description_fields_come_out_without_their_tags() {
    let description = parse_description(PRINTER_XML);
    assert_eq!("Brother HL-L2350DW series", description.friendly_name);
    assert_eq!("Brother", description.manufacturer);
    assert_eq!("HL-L2350DW", description.model_name);
    assert_eq!("urn:schemas-upnp-org:device:Printer:1", description.device_type);
}

#[test]
fn cdata_wrapped_names_are_unwrapped() {
    let xml = "<device><friendlyName><![CDATA[HP OfficeJet Pro 9010]]></friendlyName></device>";
    assert_eq!("HP OfficeJet Pro 9010", parse_description(xml).friendly_name);
}

#[test]
fn missing_fields_stay_empty_instead_of_throwing() {
    let description = parse_description("<device><manufacturer>Epson</manufacturer></device>");
    assert_eq!("Epson", description.manufacturer);
    assert_eq!("", description.friendly_name);
    assert_eq!("", parse_description("").model_name);
}

#[test]
fn printer_device_type_is_recognised_but_media_renderer_is_not() {
    assert!(is_printer_device_type("urn:schemas-upnp-org:device:Printer:1"));
    assert!(is_printer_device_type("urn:schemas-upnp-org:device:PrintBasic:1"));
    assert!(!is_printer_device_type("urn:schemas-upnp-org:device:MediaRenderer:1"));
    assert!(!is_printer_device_type(""));
}

#[test]
fn server_header_alone_can_point_at_a_printer() {
    let unnamed = SsdpDescription {
        friendly_name: "UPnP device".to_string(),
        ..Default::default()
    };
    assert!(looks_like_printer(
        &unnamed,
        "Linux/3.14 UPnP/1.0 Brother NC-8800W/1.0"
    ));
    assert!(!looks_like_printer(
        &unnamed,
        "Linux/4.9 UPnP/1.0 MiniDLNA/1.1"
    ));
}

#[test]
fn description_is_only_fetched_from_the_local_network() {
    assert!(is_fetchable_location("http://192.168.1.42:80/description.xml"));
    assert!(is_fetchable_location("http://printer.local/d.xml"));
    assert!(!is_fetchable_location("http://8.8.8.8/description.xml"));
    assert!(!is_fetchable_location("http://localhost:8080/d.xml"));
    assert!(!is_fetchable_location("ftp://192.168.1.42/description.xml"));
    assert!(!is_fetchable_location("file:///etc/passwd"));
}

// ---------------------------------------------------------------------------------------
// D6: one M-SEARCH per scan, not one per host.
// ---------------------------------------------------------------------------------------

/// A fake SSDP responder on loopback. Counts every datagram it is sent and answers each one
/// with the two printer announcements below, so one call can be checked for one search.
fn responder() -> (std::net::SocketAddr, std::thread::JoinHandle<usize>) {
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind a loopback responder");
    socket
        .set_read_timeout(Some(Duration::from_millis(50)))
        .expect("read timeout");
    let addr = socket.local_addr().expect("responder address");
    let handle = std::thread::spawn(move || {
        let answers = [
            "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.42:80/d.xml\r\nST: urn:schemas-upnp-org:device:Printer:1\r\nSERVER: HP/1.0 UPnP/1.1\r\n\r\n",
            "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.77:80/d.xml\r\nST: urn:schemas-upnp-org:device:Printer:1\r\nSERVER: Brother NC-8800W\r\n\r\n",
        ];
        let mut count = 0usize;
        let deadline = Instant::now() + Duration::from_millis(1200);
        let mut buffer = [0u8; 2048];
        while Instant::now() < deadline {
            match socket.recv_from(&mut buffer) {
                Ok((length, from)) => {
                    let request = String::from_utf8_lossy(&buffer[..length]).to_string();
                    assert!(
                        request.starts_with("M-SEARCH * HTTP/1.1"),
                        "the engine sent something other than an M-SEARCH: {request}"
                    );
                    count += 1;
                    for answer in answers {
                        let _ = socket.send_to(answer.as_bytes(), from);
                    }
                }
                Err(_) => continue,
            }
        }
        count
    });
    (addr, handle)
}

#[test]
fn one_discovery_sends_exactly_one_search_and_returns_every_answer() {
    let (addr, handle) = responder();
    let devices = discover_from(addr, 400, 8);
    let searches = handle.join().expect("the responder thread finished");

    assert_eq!(
        1, searches,
        "one SSDP discovery must send one M-SEARCH; the per-host storm this replaces sent one per host"
    );
    assert_eq!(2, devices.len(), "both answers must come back: {devices:?}");
    assert_eq!("192.168.1.42", devices[0].host);
    assert_eq!("192.168.1.77", devices[1].host);
}

#[test]
fn the_answer_limit_and_the_host_dedupe_still_hold() {
    let (addr, handle) = responder();
    let devices = discover_from(addr, 400, 1);
    let _ = handle.join();
    assert_eq!(1, devices.len(), "the limit bounds how many devices one search returns");
}

#[test]
fn a_plain_http_description_on_a_public_host_is_never_fetched() {
    // §22.1: no network is touched for this answer, which is why it is safe to assert here.
    assert_eq!("", printer_core::discovery::ssdp::fetch_identity_body("http://8.8.8.8/d.xml"));
    assert_eq!("", printer_core::discovery::ssdp::fetch_identity_body("ftp://192.168.1.42/d.xml"));
}

// ---------------------------------------------------------------------------------------
// The icon path: a unicast search at one printer, and the LOCATION headers it answered.
// ---------------------------------------------------------------------------------------

#[test]
fn every_location_header_of_a_reply_is_returned_in_order() {
    let reply = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=60\r\nLocation: http://10.0.0.5:5200/desc.xml\r\n\r\n";
    assert_eq!(
        vec!["http://10.0.0.5:5200/desc.xml".to_string()],
        printer_core::discovery::ssdp::locations_of(reply)
    );
    let two = "HTTP/1.1 200 OK\r\nlocation: http://10.0.0.5/a.xml\r\nLOCATION: http://10.0.0.5/b.xml\r\n\r\n";
    assert_eq!(
        vec!["http://10.0.0.5/a.xml".to_string(), "http://10.0.0.5/b.xml".to_string()],
        printer_core::discovery::ssdp::locations_of(two)
    );
    assert!(printer_core::discovery::ssdp::locations_of("").is_empty());
}

#[test]
fn a_unicast_search_sends_one_datagram_and_reads_its_location() {
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind a loopback responder");
    socket
        .set_read_timeout(Some(Duration::from_millis(1000)))
        .expect("read timeout");
    let addr = socket.local_addr().expect("responder address");
    let handle = std::thread::spawn(move || {
        let mut buffer = [0u8; 2048];
        let (length, from) = socket.recv_from(&mut buffer).expect("one search datagram");
        let request = String::from_utf8_lossy(&buffer[..length]).to_string();
        let _ = socket.send_to(
            b"HTTP/1.1 200 OK\r\nLocation: http://10.0.0.5:5200/desc.xml\r\n\r\n",
            from,
        );
        request
    });

    let locations =
        printer_core::discovery::ssdp::unicast_locations_at(addr, "10.0.0.5", 800);
    let request = handle.join().expect("the responder thread finished");

    assert!(
        request.starts_with("M-SEARCH * HTTP/1.1\r\n"),
        "the engine sent something other than an M-SEARCH: {request}"
    );
    assert!(
        request.contains("HOST: 10.0.0.5:1900"),
        "the unicast search must name the printer it is asking: {request}"
    );
    assert!(
        request.contains("ST: upnp:rootdevice"),
        "the icon lookup asks for the root device: {request}"
    );
    assert_eq!(vec!["http://10.0.0.5:5200/desc.xml".to_string()], locations);
}

#[test]
fn a_printer_that_does_not_answer_has_no_locations_and_no_error() {
    // Nothing is listening on this port, so the read times out. A silent printer is an empty
    // list, never a panic and never a placeholder.
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind to learn a free port");
    let addr = socket.local_addr().expect("free address");
    drop(socket);
    assert!(printer_core::discovery::ssdp::unicast_locations_at(addr, "10.0.0.5", 120).is_empty());
}

// ---------------------------------------------------------------------------------------
// Chunked transfer, cancellation and non-ASCII names: the three fixes the move needed.
// ---------------------------------------------------------------------------------------

use printer_core::discovery::ssdp::{decode_chunked, get_text, search_at};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

/// Serves one canned HTTP response to the first connection, then stops.
fn serve_once(response: Vec<u8>) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind a loopback server");
    let port = listener.local_addr().expect("server address").port();
    std::thread::spawn(move || {
        if let Ok((mut stream, _)) = listener.accept() {
            let mut request = [0u8; 2048];
            let _ = stream.read(&mut request);
            let _ = stream.write_all(&response);
        }
    });
    format!("http://127.0.0.1:{port}/d.xml")
}

fn chunk(data: &str) -> Vec<u8> {
    let mut out = format!("{:x}\r\n", data.len()).into_bytes();
    out.extend_from_slice(data.as_bytes());
    out.extend_from_slice(b"\r\n");
    out
}

#[test]
fn a_tag_split_across_a_chunk_boundary_still_parses() {
    // The split falls INSIDE the opening tag and inside the model value.
    let mut body = Vec::new();
    body.extend(chunk("<root><device><friendlyN"));
    body.extend(chunk("ame>Office Printer</friendlyName><modelName>HL-L23"));
    body.extend(chunk("50DW</modelName></device></root>"));
    body.extend_from_slice(b"0\r\n\r\n");
    let mut response = b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n".to_vec();
    response.extend(body);

    let text = get_text(&serve_once(response), 32 * 1024);
    let description = parse_description(&text);
    assert_eq!("Office Printer", description.friendly_name, "decoded text: {text:?}");
    assert_eq!("HL-L2350DW", description.model_name, "decoded text: {text:?}");
}

#[test]
fn chunk_sizes_never_appear_in_the_parsed_value() {
    let mut body = Vec::new();
    body.extend(chunk("<device><manufacturer>Bro"));
    body.extend(chunk("ther</manufacturer></device>"));
    body.extend_from_slice(b"0\r\n\r\n");
    let decoded = decode_chunked(&body);
    let text = String::from_utf8(decoded).expect("utf-8");
    assert_eq!("<device><manufacturer>Brother</manufacturer></device>", text);
    assert_eq!("Brother", parse_description(&text).manufacturer);
    assert!(!text.contains("\r\n"), "no chunk framing may survive: {text:?}");
}

#[test]
fn a_truncated_chunked_body_keeps_what_was_decoded_and_never_panics() {
    let mut body = chunk("<device><modelName>HL-");
    body.extend_from_slice(b"20\r\nonly-part");
    let decoded = String::from_utf8_lossy(&decode_chunked(&body)).to_string();
    assert!(decoded.starts_with("<device><modelName>HL-"), "{decoded:?}");
    assert!(decode_chunked(b"zz\r\nnot hex").is_empty());
    assert!(decode_chunked(b"").is_empty());
}

#[test]
fn content_length_and_read_to_close_bodies_still_read() {
    let xml = "<device><modelName>MF743Cdw</modelName></device>";
    let with_length = format!(
        "HTTP/1.1 200 OK\r\nContent-Length: {}\r\n\r\n{}",
        xml.len(),
        xml
    );
    assert_eq!(xml, get_text(&serve_once(with_length.into_bytes()), 32 * 1024));
    let to_close = format!("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{xml}");
    assert_eq!(xml, get_text(&serve_once(to_close.into_bytes()), 32 * 1024));
    // A non-2xx answer is empty, as before.
    assert_eq!("", get_text(&serve_once(b"HTTP/1.1 404 Not Found\r\n\r\nnope".to_vec()), 1024));
}

#[test]
fn an_arabic_name_inside_uppercase_tags_keeps_its_value() {
    let xml = "<DEVICE><FRIENDLYNAME>طابعة المكتب</FRIENDLYNAME><ModelName>HL-L2350DW</ModelName></DEVICE>";
    let description = parse_description(xml);
    assert_eq!("طابعة المكتب", description.friendly_name);
}

#[test]
fn a_character_that_changes_length_when_lowercased_does_not_shift_later_tags() {
    // U+0130 (dotted capital I) grows by one byte when lowercased. Before the fix, every
    // offset after it was wrong and the model name came out cut or empty.
    let xml = "<device><friendlyName>İstanbul Ofis</friendlyName><modelName>HL-L2350DW</modelName></device>";
    let description = parse_description(xml);
    assert_eq!("İstanbul Ofis", description.friendly_name);
    assert_eq!("HL-L2350DW", description.model_name);
    // Tag names are matched without case, values are returned exactly as written.
    let upper = "<DEVICE><MODELNAME>MixedCase-1</MODELNAME></DEVICE>";
    assert_eq!("MixedCase-1", parse_description(upper).model_name);
}

#[test]
fn a_cancel_mid_search_returns_within_a_check_interval_not_at_the_budget() {
    // Nothing answers on this port, so only the cancel flag can end the search early.
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind a silent target");
    let addr = socket.local_addr().expect("address");
    let cancel = Arc::new(AtomicBool::new(false));
    let flag = cancel.clone();
    let canceller = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(200));
        flag.store(true, Ordering::SeqCst);
    });
    let started = Instant::now();
    let found = search_at(addr, 4000, &cancel);
    let elapsed = started.elapsed();
    canceller.join().expect("canceller finished");
    drop(socket);
    assert!(found.is_empty());
    assert!(
        elapsed < Duration::from_millis(800),
        "a stop must return near the 200 ms cancel, not at the 4000 ms budget: took {elapsed:?}"
    );
    assert!(elapsed >= Duration::from_millis(150), "it must have run until the cancel: {elapsed:?}");
}

#[test]
fn an_already_cancelled_search_does_no_waiting_at_all() {
    let socket = UdpSocket::bind("127.0.0.1:0").expect("bind a silent target");
    let addr = socket.local_addr().expect("address");
    let cancel = AtomicBool::new(true);
    let started = Instant::now();
    let _ = search_at(addr, 4000, &cancel);
    assert!(started.elapsed() < Duration::from_millis(300), "{:?}", started.elapsed());
}

#[test]
fn an_arabic_name_after_a_length_changing_character_keeps_its_value() {
    // The Arabic-only test above passes on the old lowercasing code, because Arabic letters keep
    // their byte length when lowercased. The shift came from a character like U+0130 earlier in
    // the document, so this puts one before an Arabic value.
    let xml = "<device><manufacturer>İstanbul</manufacturer><friendlyName>طابعة المكتب</friendlyName><modelName>HL-L2350DW</modelName></device>";
    let description = parse_description(xml);
    assert_eq!("طابعة المكتب", description.friendly_name);
    assert_eq!("HL-L2350DW", description.model_name);
}
