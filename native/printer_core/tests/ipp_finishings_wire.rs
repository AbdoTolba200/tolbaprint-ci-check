//! 6.27 (Collate) - the WIRE half of finishing and collation, against a fake IPP printer
//! speaking real HTTP/1.1 + IPP binary over 127.0.0.1.
//!
//! The row's sentence is "Collate", and the crate could already READ a device's finishing
//! capabilities (`finishings-supported`, capabilities/ipp_extractor.rs) while having no way to
//! ask for one: `IppJobOptions` carried eleven option fields and neither `finishings` nor
//! collation. These tests pin the write side:
//!   * a job that asks for a finishing sends the RFC 8011 5.2.6 enum the capability reader reads
//!     back as the same option,
//!   * a job that asks for collated copies sends `multiple-document-handling`,
//!   * a job that asks for nothing sends NEITHER attribute (no default, no "none"),
//!   * a name or a collation word this app cannot map is dropped and reported, never guessed.
//! The app-side transport of the setting is a Kotlin row and is not claimed here.

mod support;

#[allow(dead_code)]
#[path = "../src/capabilities/mod.rs"]
pub mod capabilities;
#[path = "../src/ipp.rs"]
pub mod ipp;
#[path = "../src/snmp.rs"]
pub mod snmp;

#[path = "../src/duplicate_suppression.rs"]
pub mod duplicate_suppression;

use support::{
    http_ipp_ok, ipp_endpoint, print_job, print_job_success_body, spawn_fake_http_server,
    HttpBehavior, IppJobOptions,
};

const TRACE: &str = "finishings-wire";
const DOC: &[u8] = b"%PDF-1.7 finishings-wire";

const TAG_END_OF_ATTRIBUTES: u8 = 0x03;
const TAG_JOB_ATTRIBUTES: u8 = 0x02;
const TAG_ENUM: u8 = 0x23;
const TAG_KEYWORD: u8 = 0x44; // RFC 8011 4.1.4 keyword

#[derive(Debug)]
struct Attr {
    tag: u8,
    name: String,
    value: Vec<u8>,
}

impl Attr {
    fn enum_value(&self) -> i32 {
        i32::from_be_bytes([self.value[0], self.value[1], self.value[2], self.value[3]])
    }
    fn text(&self) -> String {
        String::from_utf8_lossy(&self.value).to_string()
    }
}

/// Walks a real engine-built Print-Job body and returns its JOB attributes, in wire order.
/// A 1setOf value whose name is empty belongs to the attribute before it, which is why the name
/// is kept verbatim instead of being invented here.
fn job_attributes(body: &[u8]) -> Vec<Attr> {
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
        if tag == 0x01 || tag == TAG_JOB_ATTRIBUTES {
            in_job_attributes = tag == TAG_JOB_ATTRIBUTES;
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

fn print_with(options: IppJobOptions, copies: i32) -> (support::engine_ipp::IppOperationResult, Vec<Attr>) {
    let body = print_job_success_body(7, 42, 9);
    let mut server = spawn_fake_http_server(1, HttpBehavior::Respond(http_ipp_ok(&body)));
    let result = print_job(
        ipp_endpoint(server.port, 2000),
        "Finishings.pdf",
        "application/pdf",
        DOC,
        copies,
        options,
        TRACE,
    );
    server.join();
    assert!(result.ok, "expected success, reason={} error={}", result.reason, result.error);
    let request = server.request(0).expect("one request recorded");
    (result, job_attributes(&request.body))
}

/// What it would catch: the engine accepting a finishing request and sending nothing, which is
/// the exact defect this row names - the app asks the device to staple and the paper comes out
/// plain. Also catches the wrong enum: 4 is staple, and the capability reader maps 4 back to
/// Staple (capabilities/models.rs finishing_table_tests).
#[test]
fn a_requested_finishing_reaches_the_wire_as_its_rfc8011_enum() {
    let options = IppJobOptions {
        finishings: vec!["staple".to_string(), "punch".to_string()],
        ..IppJobOptions::default()
    };
    let (result, attrs) = print_with(options, 1);

    assert!(result.request_has_finishings, "the result must say a finishing was sent");
    let finishing_values: Vec<i32> = attrs
        .iter()
        .filter(|a| a.tag == TAG_ENUM && (a.name == "finishings" || a.name.is_empty()))
        .map(|a| a.enum_value())
        .collect();
    assert_eq!(
        finishing_values,
        vec![4, 5],
        "finishings must be a 1setOf enum carrying staple (4) then punch (5), got {:?}",
        attrs
    );
    assert!(
        result.finishings_note.is_empty(),
        "nothing was unmapped, so there must be no note: {}",
        result.finishings_note
    );
}

/// What it would catch: collation being accepted by the app and never sent, so a job the user
/// asked to collate comes out uncollated - the other half of the row's sentence.
#[test]
fn collated_copies_send_multiple_document_handling() {
    let options = IppJobOptions {
        collate: "collated".to_string(),
        ..IppJobOptions::default()
    };
    let (result, attrs) = print_with(options, 3);

    assert!(
        result.request_has_multiple_document_handling,
        "the result must say collation was sent"
    );
    let handling = attrs
        .iter()
        .find(|a| a.name == "multiple-document-handling")
        .expect("multiple-document-handling must be on the wire");
    assert_eq!(handling.tag, TAG_KEYWORD);
    assert_eq!(handling.text(), "separate-documents-collated-copies");
}

/// What it would catch: the two failure shapes that make a request lie - sending `finishings`
/// with the "none" enum, or sending a collation word for a job that asked for nothing. A job
/// that asked for nothing must look like one that asked for nothing.
#[test]
fn a_job_that_asked_for_nothing_sends_neither_attribute() {
    let (result, attrs) = print_with(IppJobOptions::default(), 1);

    assert!(!result.request_has_finishings);
    assert!(!result.request_has_multiple_document_handling);
    assert!(
        !attrs.iter().any(|a| a.name == "finishings" || a.name == "multiple-document-handling"),
        "no finishing and no collation were asked for, so neither may be sent: {:?}",
        attrs
    );
}

/// What it would catch: a word the app does not model being mapped to a nearby enum, so the
/// printer performs an operation nobody asked for. The job still prints - a finishing the engine
/// cannot express is not a reason to refuse the paper - and the note is what the caller reads.
#[test]
fn an_unmapped_finishing_or_collation_word_is_dropped_and_reported() {
    let options = IppJobOptions {
        finishings: vec!["unicorn".to_string(), "STAPLE".to_string()],
        collate: "sometimes".to_string(),
        ..IppJobOptions::default()
    };
    let (result, attrs) = print_with(options, 2);

    // The name it does know still travels, upper case or not.
    let finishing_values: Vec<i32> = attrs
        .iter()
        .filter(|a| a.tag == TAG_ENUM && (a.name == "finishings" || a.name.is_empty()))
        .map(|a| a.enum_value())
        .collect();
    assert_eq!(finishing_values, vec![4], "only the staple is expressible here");
    assert!(
        !attrs.iter().any(|a| a.name == "multiple-document-handling"),
        "an unknown collation word must send no attribute at all"
    );
    assert!(
        result.finishings_note.contains("unicorn"),
        "the dropped name must be reported: {}",
        result.finishings_note
    );
    assert!(
        result.collate_note.contains("sometimes"),
        "the dropped collation word must be reported: {}",
        result.collate_note
    );
}
