//! The PJL frame every framing transport puts around a job: RAW 9100, USB host and Bluetooth SPP.
//!
//! Verbatim port of `PrinterNetworkTools.buildPjlPrefix`, `buildPjlSuffix`, `pclTrayPrefix`,
//! `frameRawJobPayload` and the document-language sniff they depend on (`detectDocumentLanguage`,
//! `resolveDocumentLanguage`), with the same decisions in the same order, so the bytes on the wire
//! are the bytes the Kotlin builder produced:
//!
//! * the PJL SET lines are the session; a setting nobody chose is left out entirely, never sent with
//!   an empty value and never filled in with the setup default (`@PJL SET PAPER=` is a different
//!   command from no PAPER line, and `MEDIASOURCE=AUTO` is a decision the user did not make);
//! * a tray PJL has no name for is dropped rather than replaced by the nearest one;
//! * `ENTER LANGUAGE=PCL` and the PCL5 tray escape go out for plain PCL text only. A PDF stream is
//!   auto-detected by the printer's interpreter from its `%PDF-` header, and declaring PCL first
//!   corrupts the job on a PCL-honouring device. `ENTER LANGUAGE=PDF` is deliberately not declared
//!   either: explicit PDF entry support is printer-specific, so auto-detection is the safe default;
//! * copies are framed as separate self-contained segments (one per copy), which is how collation is
//!   achieved by construction rather than by trusting the printer's collate support. Each segment
//!   declares `COPIES=1` exactly once, because the repetition IS the copy count.
//!
//! Nothing here opens a socket: these are the bytes, and the transport that writes them is
//! `net::tcp_send` / the USB and Bluetooth paths.

use serde::{Deserialize, Serialize};

/// The UEL (Universal Exit Language) marker that closes a PJL job.
pub const UEL: &str = "\u{1B}%-12345X";

/// What the payload bytes are, as far as the frame is concerned.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DocumentLanguage {
    /// A PDF stream: PJL session only, no language declaration.
    Pdf,
    /// Plain PCL text: `ENTER LANGUAGE=PCL` plus the PCL5 tray escape.
    PclText,
    /// Unknown/octet-stream: no declaration, interpreter auto-detection.
    Unknown,
}

impl DocumentLanguage {
    /// Reads the Kotlin enum constant name the bridge passes ("PDF", "PCL_TEXT", "UNKNOWN"). The
    /// Kotlin side sends `DocumentLanguage.name`, so the two spellings are the same one and there is
    /// no second table to keep in step. Anything unrecognised is `Unknown`, the one value that means
    /// "let the bytes decide".
    pub fn parse(text: &str) -> Self {
        match text.trim().to_ascii_uppercase().as_str() {
            "PDF" => DocumentLanguage::Pdf,
            "PCL_TEXT" | "PCLTEXT" => DocumentLanguage::PclText,
            _ => DocumentLanguage::Unknown,
        }
    }
}

/// One job's settings, as the prefix builder reads them.
///
/// The fields carry the Kotlin names of the enums rather than Rust enums on purpose: the bridge
/// hands over what `PrintPayload` already holds, and a Rust enum with a different spelling would be
/// a second vocabulary for the same decision. A name this table does not know yields no line, which
/// is the same answer the Kotlin builder gave it.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct PjlJob {
    /// The media-source keyword the user chose, exactly as it goes on the wire, or blank for the
    /// automatic choice.
    pub paper_source_wire: String,
    /// The typed fallback for a payload that predates the wire keyword: the token
    /// `PaperSourceCatalog.pjlToken(paperSource)` produces ("tray-1", "multipurpose", "manual", ...).
    pub paper_source_token: String,
    pub copies: i32,
    /// "PORTRAIT" / "LANDSCAPE" when the user chose one, blank when nobody did.
    pub orientation_wire: String,
    /// The `PaperSize` constant name: A4, A3, A5, A6, B5, JIS_B5, LETTER, LEGAL, LEDGER, TABLOID,
    /// UNKNOWN.
    pub paper_size: String,
    /// The `PrintQuality` constant name: DRAFT, NORMAL, HIGH, UNKNOWN.
    pub quality: String,
    /// The `DuplexMode` constant name: AUTO, SIMPLEX, DUPLEX_LONG, DUPLEX_SHORT.
    pub duplex_mode: String,
    /// The `ColorMode` constant name: AUTO, MONO, COLOR.
    pub color_mode: String,
}

/// Kotlin's `String.trim()`: Java's `Character.isWhitespace` does not count the no-break spaces
/// (U+00A0, U+2007, U+202F) or NEL (U+0085), and a keyword padded with one of those must not start
/// matching a tray the job never asked for.
fn kotlin_trim(text: &str) -> &str {
    text.trim_matches(|c: char| {
        !matches!(c, '\u{00A0}' | '\u{2007}' | '\u{202F}' | '\u{0085}') && c.is_whitespace()
    })
}

impl PjlJob {
    /// The keyword the tray tables are read from: what the user chose, or the typed fallback for a
    /// payload that has none.
    fn media_source_keyword(&self) -> &str {
        let wire = kotlin_trim(&self.paper_source_wire);
        if wire.is_empty() {
            kotlin_trim(&self.paper_source_token)
        } else {
            wire
        }
    }

    /// PJL's own name for the chosen feed, or "" when PJL has none for it.
    pub fn media_source(&self) -> &'static str {
        match self.media_source_keyword() {
            "tray-1" => "TRAY1",
            "tray-2" => "TRAY2",
            // The stored token is "multipurpose"; the keyword a user's choice now carries is
            // "by-pass-tray". Both select the same PJL command.
            "multipurpose" | "by-pass-tray" => "MPTRAY",
            "manual" => "MANUAL",
            "tray-3" => "TRAY3",
            // The picker's roll wire value is the registry's roll-1 (PWG 5101.1-2023 Table 10);
            // PJL's own name for the feed is ROLL. Any roll-N selects it.
            other if other.starts_with("roll") => "ROLL",
            _ => "",
        }
    }

    /// The PCL5 paper-source escape (`ESC&l#H`), or "" for a source the PCL5 table has no code for.
    /// A wrong tray is worse than an unselected one: the app would be claiming a tray the job does
    /// not use.
    pub fn pcl_tray_escape(&self) -> &'static str {
        match self.media_source_keyword() {
            "tray-1" => "\u{1B}&l1H",
            "tray-2" => "\u{1B}&l4H",
            "multipurpose" | "by-pass-tray" => "\u{1B}&l5H",
            "manual" => "\u{1B}&l2H",
            _ => "",
        }
    }

    /// PJL's own PAPER token for the size, or "" for a size PJL cannot name.
    ///
    /// A6, JISB5 and the ledger/tabloid names are an enumerated set printers disagree about. The
    /// token is sent anyway: a device that does not know it falls back to its own default, which is
    /// what sending nothing would have done too, so the two failure modes are the same and one of
    /// them sometimes works.
    pub fn paper_token(&self) -> &'static str {
        match self.paper_size.trim() {
            "A4" => "A4",
            "A3" => "A3",
            "A5" => "A5",
            "A6" => "A6",
            "B5" => "B5",
            "JIS_B5" => "JISB5",
            "LETTER" => "LETTER",
            "LEGAL" => "LEGAL",
            "LEDGER" => "LEDGER",
            "TABLOID" => "TABLOID",
            _ => "",
        }
    }

    /// PJL's RESOLUTION value for the chosen quality, or "" for none.
    pub fn resolution_token(&self) -> &'static str {
        match self.quality.trim() {
            "DRAFT" => "FASTRES1200",
            "NORMAL" => "600",
            "HIGH" => "1200",
            _ => "",
        }
    }

    /// The ORIENTATION line, or "" when nobody chose one.
    ///
    /// PORTRAIT is the setup default, not a decision: forcing it overrode the printer's panel
    /// setting and turned landscape documents sideways on the one transport that frames every job
    /// this app sends.
    fn orientation_line(&self) -> String {
        let chosen = self.orientation_wire.trim().to_uppercase();
        match chosen.as_str() {
            "PORTRAIT" | "LANDSCAPE" => format!("@PJL SET ORIENTATION={chosen}\r\n"),
            _ => String::new(),
        }
    }

    /// The DUPLEX/BINDING lines for the chosen mode, or "" for AUTO.
    fn duplex_lines(&self) -> &'static str {
        match self.duplex_mode.trim() {
            "SIMPLEX" => "@PJL SET DUPLEX=OFF\r\n",
            "DUPLEX_LONG" => "@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=LONGEDGE\r\n",
            "DUPLEX_SHORT" => "@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=SHORTEDGE\r\n",
            _ => "",
        }
    }

    /// The RENDERMODE line for the chosen colour mode, or "" for AUTO.
    fn color_line(&self) -> &'static str {
        match self.color_mode.trim() {
            "MONO" => "@PJL SET RENDERMODE=GRAYSCALE\r\n",
            "COLOR" => "@PJL SET RENDERMODE=COLOR\r\n",
            _ => "",
        }
    }
}

/// The PJL session prefix for one framed segment.
///
/// Callers that repeat a job per copy pass `copies = 1` for each segment: the repetition is the copy
/// count, so a segment must never also ask the printer for several copies.
pub fn pjl_prefix(job: &PjlJob, language: DocumentLanguage) -> Vec<u8> {
    let mut out = String::new();
    out.push_str(UEL);
    out.push_str("@PJL JOB NAME=\"TolbaPrint\"\r\n");
    out.push_str(&format!("@PJL SET COPIES={}\r\n", job.copies.max(1)));
    out.push_str(&job.orientation_line());
    let paper = job.paper_token();
    if !paper.is_empty() {
        out.push_str(&format!("@PJL SET PAPER={paper}\r\n"));
    }
    let resolution = job.resolution_token();
    if !resolution.is_empty() {
        out.push_str(&format!("@PJL SET RESOLUTION={resolution}\r\n"));
    }
    let media_source = job.media_source();
    if !media_source.is_empty() {
        out.push_str(&format!("@PJL SET MEDIASOURCE={media_source}\r\n"));
    }
    out.push_str(job.duplex_lines());
    out.push_str(job.color_line());
    match language {
        DocumentLanguage::PclText => {
            out.push_str("@PJL ENTER LANGUAGE=PCL\r\n");
            out.push_str(job.pcl_tray_escape());
        }
        // PDF and unknown/octet-stream: interpreter auto-detection. See the module doc.
        DocumentLanguage::Pdf | DocumentLanguage::Unknown => {}
    }
    out.into_bytes()
}

/// The UEL end-of-job marker shared by every framed segment (RAW/USB/BT).
pub fn pjl_suffix() -> Vec<u8> {
    b"\r\n\x1B%-12345X".to_vec()
}

/// The `%PDF-` header search window, in bytes (ISO 32000-1 locates the header inside it).
const PDF_SNIFF_WINDOW: usize = 1024;
/// How much of the payload is examined to decide whether it is plain text.
const TEXT_SNIFF_LIMIT_BYTES: usize = 64 * 1024;

fn is_iso_control(c: char) -> bool {
    matches!(c, '\u{0000}'..='\u{001F}' | '\u{007F}'..='\u{009F}')
}

fn looks_like_plain_text(bytes: &[u8]) -> bool {
    if bytes.is_empty() {
        return false;
    }
    let window = &bytes[..bytes.len().min(TEXT_SNIFF_LIMIT_BYTES)];
    // Bounded strict decode: binary formats contain non-UTF-8 sequences or control bytes well
    // before 64 KiB, so a bounded sniff is enough and keeps framing O(1)-ish.
    let text = match std::str::from_utf8(window) {
        Ok(text) => text,
        Err(_) => return false,
    };
    !text
        .chars()
        .any(|c| is_iso_control(c) && !matches!(c, '\t' | '\n' | '\u{000C}' | '\r'))
}

/// The language the payload bytes themselves claim: `%PDF-` in the first KiB, else strictly
/// decodable UTF-8 carrying only benign whitespace control characters, else unknown.
pub fn detect_document_language(bytes: &[u8]) -> DocumentLanguage {
    let window_end = bytes.len().min(PDF_SNIFF_WINDOW);
    if bytes[..window_end]
        .windows(b"%PDF-".len())
        .any(|slice| slice == b"%PDF-")
    {
        return DocumentLanguage::Pdf;
    }
    if looks_like_plain_text(bytes) {
        return DocumentLanguage::PclText;
    }
    DocumentLanguage::Unknown
}

/// A caller's explicit language wins; `Unknown` means "derive it from the bytes", so a generic send
/// path that does not know the document kind gets correct framing by construction.
pub fn resolve_document_language(requested: DocumentLanguage, bytes: &[u8]) -> DocumentLanguage {
    match requested {
        DocumentLanguage::Unknown => detect_document_language(bytes),
        explicit => explicit,
    }
}

/// The whole frame for one copy: prefix, the payload bytes verbatim (never re-encoded), suffix.
pub fn frame_one_copy(payload: &[u8], job: &PjlJob, language: DocumentLanguage) -> Vec<u8> {
    let mut segment = job.clone();
    segment.copies = 1;
    let mut out = pjl_prefix(&segment, language);
    out.extend_from_slice(payload);
    out.extend_from_slice(&pjl_suffix());
    out
}

/// The wire stream for a job on a framing transport: one self-contained segment per copy, so the
/// printer emits copy 1 completely before copy 2 whatever it thinks of collation.
pub fn frame_raw_job(payload: &[u8], job: &PjlJob, requested: DocumentLanguage) -> Vec<u8> {
    let language = resolve_document_language(requested, payload);
    let copies = job.copies.max(1);
    let mut out = Vec::with_capacity(payload.len() + 256);
    for _ in 0..copies {
        out.extend_from_slice(&frame_one_copy(payload, job, language));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pdf_bytes() -> Vec<u8> {
        b"%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF".to_vec()
    }

    fn text_bytes() -> Vec<u8> {
        "Hello TolbaPrint\nPage 1\n\n\u{000C}".as_bytes().to_vec()
    }

    /// The payload the Kotlin `RawFramingTest` builds: RAW, A4, NORMAL, MONO, SIMPLEX, no tray, no
    /// orientation choice.
    fn job(copies: i32) -> PjlJob {
        PjlJob {
            paper_source_wire: String::new(),
            paper_source_token: String::new(),
            copies,
            orientation_wire: String::new(),
            paper_size: "A4".to_string(),
            quality: "NORMAL".to_string(),
            duplex_mode: "SIMPLEX".to_string(),
            color_mode: "MONO".to_string(),
        }
    }

    fn ascii(bytes: &[u8]) -> String {
        String::from_utf8_lossy(bytes).into_owned()
    }

    fn occurrences(haystack: &[u8], needle: &[u8]) -> usize {
        if needle.is_empty() {
            return 0;
        }
        let mut count = 0;
        let mut from = 0;
        while from + needle.len() <= haystack.len() {
            match haystack[from..]
                .windows(needle.len())
                .position(|slice| slice == needle)
            {
                Some(at) => {
                    count += 1;
                    from += at + needle.len();
                }
                None => break,
            }
        }
        count
    }

    // ---- the exact prefix, byte for byte ----------------------------------------------------

    #[test]
    fn the_whole_prefix_is_the_bytes_the_kotlin_builder_wrote() {
        let expected = "\u{1B}%-12345X@PJL JOB NAME=\"TolbaPrint\"\r\n\
@PJL SET COPIES=1\r\n\
@PJL SET PAPER=A4\r\n\
@PJL SET RESOLUTION=600\r\n\
@PJL SET DUPLEX=OFF\r\n\
@PJL SET RENDERMODE=GRAYSCALE\r\n";
        assert_eq!(
            expected.as_bytes().to_vec(),
            pjl_prefix(&job(1), DocumentLanguage::Pdf)
        );
        assert_eq!(b"\r\n\x1B%-12345X".to_vec(), pjl_suffix());
    }

    // ---- (a) PDF payload framing -------------------------------------------------------------

    #[test]
    fn a_pdf_payload_is_framed_with_the_pjl_session_but_no_pcl_declaration() {
        let frame = ascii(&frame_raw_job(&pdf_bytes(), &job(1), DocumentLanguage::Unknown));
        assert!(frame.contains("@PJL JOB NAME=\"TolbaPrint\""));
        assert!(frame.contains("@PJL SET COPIES=1"));
        assert!(!frame.contains("ENTER LANGUAGE=PCL"));
        // Deliberately no explicit PDF entry either: auto-detection is the safe default.
        assert!(!frame.contains("ENTER LANGUAGE=PDF"));
        assert!(frame.contains("@PJL SET PAPER=A4\r\n"));
        // This payload chose no orientation, so no ORIENTATION line goes out at all.
        assert!(!frame.contains("@PJL SET ORIENTATION"));
    }

    #[test]
    fn a_pdf_frame_is_exactly_prefix_plus_verbatim_payload_plus_suffix() {
        let payload = pdf_bytes();
        let framed = frame_raw_job(&payload, &job(1), DocumentLanguage::Pdf);
        let prefix = pjl_prefix(&job(1), DocumentLanguage::Pdf);
        let suffix = pjl_suffix();
        let mut expected = prefix.clone();
        expected.extend_from_slice(&payload);
        expected.extend_from_slice(&suffix);
        assert_eq!(expected, framed);
        assert_eq!(prefix.len(), framed.len() - payload.len() - suffix.len());
    }

    #[test]
    fn a_pdf_frame_never_carries_the_pcl_tray_escape_even_with_a_tray_selected() {
        let mut chosen = job(1);
        chosen.paper_source_wire = "tray-1".to_string();
        let framed = ascii(&frame_raw_job(&pdf_bytes(), &chosen, DocumentLanguage::Unknown));
        // The PJL MEDIASOURCE stays (session-level); the PCL escape is PCL syntax and must not
        // precede a PDF stream.
        assert!(framed.contains("@PJL SET MEDIASOURCE=TRAY1\r\n"));
        assert!(!framed.contains("\u{1B}&l1H"));
    }

    // ---- (b) plain-text payload framing ------------------------------------------------------

    #[test]
    fn a_text_payload_keeps_the_pcl_language_framing() {
        let explicit = frame_raw_job(&text_bytes(), &job(1), DocumentLanguage::PclText);
        // UNKNOWN defers to byte sniffing: plain UTF-8 text resolves to PCL_TEXT, so a text job
        // arriving through a generic send path keeps PCL framing.
        let derived = frame_raw_job(&text_bytes(), &job(1), DocumentLanguage::Unknown);
        assert!(ascii(&explicit).contains("@PJL ENTER LANGUAGE=PCL\r\n"));
        assert!(ascii(&derived).contains("@PJL ENTER LANGUAGE=PCL\r\n"));
        assert_eq!(explicit, derived);
    }

    #[test]
    fn a_text_payload_with_a_tray_keeps_the_pcl_tray_escape() {
        let mut chosen = job(1);
        chosen.paper_source_wire = "tray-1".to_string();
        let framed = ascii(&frame_raw_job(&text_bytes(), &chosen, DocumentLanguage::PclText));
        assert!(framed.contains("@PJL ENTER LANGUAGE=PCL\r\n"));
        assert!(framed.contains("\u{1B}&l1H"));
    }

    #[test]
    fn an_unknown_binary_payload_omits_any_language_declaration() {
        let jpeg = [0xFFu8, 0xD8, 0xFF, 0xE0];
        let framed = ascii(&frame_raw_job(&jpeg, &job(1), DocumentLanguage::Unknown));
        assert!(framed.contains("@PJL JOB NAME=\"TolbaPrint\""));
        assert!(!framed.contains("ENTER LANGUAGE=PCL"));
        assert!(!framed.contains("ENTER LANGUAGE=PDF"));
    }

    #[test]
    fn the_document_language_is_derived_from_the_payload_bytes() {
        assert_eq!(DocumentLanguage::Pdf, detect_document_language(&pdf_bytes()));
        assert_eq!(
            DocumentLanguage::PclText,
            detect_document_language(&text_bytes())
        );
        assert_eq!(
            DocumentLanguage::Unknown,
            detect_document_language(&[0x1B, 0x45, 0x00])
        );

        // %PDF- within the first 1024 bytes is found even after leading junk (ISO 32000-1).
        let mut with_junk = vec![0u8; 600];
        with_junk.extend_from_slice(b"%PDF-1.4");
        assert_eq!(DocumentLanguage::Pdf, detect_document_language(&with_junk));

        // Just past the window is not the header: the sniff is bounded on purpose.
        let mut past_window = vec![b'x'; 1024];
        past_window.extend_from_slice(b"%PDF-1.4");
        assert_eq!(
            DocumentLanguage::PclText,
            detect_document_language(&past_window)
        );

        // UNKNOWN defers to the bytes; an explicit language overrides the sniff.
        assert_eq!(
            DocumentLanguage::Pdf,
            resolve_document_language(DocumentLanguage::Unknown, &pdf_bytes())
        );
        assert_eq!(
            DocumentLanguage::PclText,
            resolve_document_language(DocumentLanguage::PclText, &pdf_bytes())
        );
    }

    // ---- (c) copies are separate framed segments --------------------------------------------

    #[test]
    fn three_copies_are_three_framed_segments() {
        let payload = pdf_bytes();
        let framed = frame_raw_job(&payload, &job(3), DocumentLanguage::Unknown);
        assert_eq!(
            3,
            occurrences(&framed, b"@PJL JOB NAME=\"TolbaPrint\"")
        );
        assert_eq!(3, occurrences(&framed, &payload));
        assert_eq!(3, occurrences(&framed, &pjl_suffix()));
        // Each segment declares COPIES=1 exactly once: the repetition IS the copy count, so the
        // printer must never apply copies a second time.
        assert_eq!(3, occurrences(&framed, b"@PJL SET COPIES=1\r\n"));

        // The segment is one copy: COPIES=1, because the repetition is the copy count.
        let mut segment = pjl_prefix(&job(1), DocumentLanguage::Pdf);
        segment.extend_from_slice(&payload);
        segment.extend_from_slice(&pjl_suffix());
        assert_eq!(segment.len() * 3, framed.len());
        for copy in 0..3 {
            let start = copy * segment.len();
            assert_eq!(
                segment.as_slice(),
                &framed[start..start + segment.len()],
                "copy {} must be byte-identical",
                copy + 1
            );
        }
    }

    #[test]
    fn a_copy_count_below_one_is_one_frame_never_silence() {
        assert_eq!(
            frame_raw_job(&pdf_bytes(), &job(1), DocumentLanguage::Pdf),
            frame_raw_job(&pdf_bytes(), &job(0), DocumentLanguage::Pdf)
        );
        assert_eq!(
            frame_raw_job(&pdf_bytes(), &job(1), DocumentLanguage::Pdf),
            frame_raw_job(&pdf_bytes(), &job(-4), DocumentLanguage::Pdf)
        );
    }

    // ---- (d) duplex --------------------------------------------------------------------------

    #[test]
    fn duplex_long_edge_is_declared_identically_for_both_payload_kinds() {
        let mut duplex = job(1);
        duplex.duplex_mode = "DUPLEX_LONG".to_string();
        let declared = "@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=LONGEDGE\r\n";
        assert!(ascii(&frame_raw_job(&pdf_bytes(), &duplex, DocumentLanguage::Unknown))
            .contains(declared));
        assert!(ascii(&frame_raw_job(&text_bytes(), &duplex, DocumentLanguage::PclText))
            .contains(declared));
    }

    #[test]
    fn short_edge_duplex_and_colour_are_the_kotlin_lines() {
        let mut chosen = job(1);
        chosen.duplex_mode = "DUPLEX_SHORT".to_string();
        chosen.color_mode = "COLOR".to_string();
        let prefix = ascii(&pjl_prefix(&chosen, DocumentLanguage::Pdf));
        assert!(prefix.contains("@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=SHORTEDGE\r\n"));
        assert!(prefix.contains("@PJL SET RENDERMODE=COLOR\r\n"));
    }

    // ---- paper sizes -------------------------------------------------------------------------

    #[test]
    fn every_size_the_enum_names_goes_out_under_its_own_pjl_token() {
        let expected = [
            ("A4", "A4"),
            ("A3", "A3"),
            ("A5", "A5"),
            ("A6", "A6"),
            ("B5", "B5"),
            ("JIS_B5", "JISB5"),
            ("LETTER", "LETTER"),
            ("LEGAL", "LEGAL"),
            ("LEDGER", "LEDGER"),
            ("TABLOID", "TABLOID"),
        ];
        for (name, token) in expected {
            let mut sized = job(1);
            sized.paper_size = name.to_string();
            let text = ascii(&pjl_prefix(&sized, DocumentLanguage::Unknown));
            let line = format!("@PJL SET PAPER={token}");
            assert!(text.contains(&format!("{line}\r\n")), "{name}: {text}");
            // Exactly one line: a second one would be a second decision about the same sheet.
            assert_eq!(1, text.matches("@PJL SET PAPER=").count(), "{name}: {text}");
        }
    }

    #[test]
    fn the_printer_default_sends_no_paper_line_not_an_empty_one() {
        let mut unknown = job(1);
        unknown.paper_size = "UNKNOWN".to_string();
        let text = ascii(&pjl_prefix(&unknown, DocumentLanguage::Unknown));
        assert!(!text.contains("@PJL SET PAPER"), "{text}");
    }

    #[test]
    fn a_quality_nobody_chose_sends_no_resolution_line() {
        let mut unknown = job(1);
        unknown.quality = "UNKNOWN".to_string();
        assert!(!ascii(&pjl_prefix(&unknown, DocumentLanguage::Unknown))
            .contains("@PJL SET RESOLUTION"));
        let mut draft = job(1);
        draft.quality = "DRAFT".to_string();
        assert!(ascii(&pjl_prefix(&draft, DocumentLanguage::Unknown))
            .contains("@PJL SET RESOLUTION=FASTRES1200\r\n"));
        let mut high = job(1);
        high.quality = "HIGH".to_string();
        assert!(ascii(&pjl_prefix(&high, DocumentLanguage::Unknown))
            .contains("@PJL SET RESOLUTION=1200\r\n"));
    }

    // ---- orientation -------------------------------------------------------------------------

    #[test]
    fn a_job_that_chose_no_orientation_does_not_force_portrait() {
        let text = ascii(&pjl_prefix(&job(1), DocumentLanguage::Unknown));
        assert!(!text.contains("@PJL SET ORIENTATION"), "{text}");
        // The rest of the prefix is still there: this is a prefix without a decision nobody made.
        assert!(text.contains("@PJL SET COPIES=1"));
    }

    #[test]
    fn a_chosen_orientation_is_sent_in_the_printers_own_word() {
        let mut landscape = job(1);
        landscape.orientation_wire = "LANDSCAPE".to_string();
        assert!(ascii(&pjl_prefix(&landscape, DocumentLanguage::Unknown))
            .contains("@PJL SET ORIENTATION=LANDSCAPE"));
        // The wire value is read case-insensitively, as the Kotlin builder uppercased it.
        let mut lower = job(1);
        lower.orientation_wire = " landscape ".to_string();
        assert!(ascii(&pjl_prefix(&lower, DocumentLanguage::Unknown))
            .contains("@PJL SET ORIENTATION=LANDSCAPE"));
        // A word that is not an orientation is not a decision either.
        let mut nonsense = job(1);
        nonsense.orientation_wire = "SIDEWAYS".to_string();
        assert!(!ascii(&pjl_prefix(&nonsense, DocumentLanguage::Unknown))
            .contains("@PJL SET ORIENTATION"));
    }

    // ---- trays -------------------------------------------------------------------------------

    #[test]
    fn a_job_that_chose_no_tray_does_not_tell_the_printer_to_pick_automatically() {
        let text = ascii(&pjl_prefix(&job(1), DocumentLanguage::Unknown));
        assert!(!text.contains("@PJL SET MEDIASOURCE"), "{text}");
        // AUTO is a decision nobody made, in the typed fallback as well as the wire value.
        let mut auto = job(1);
        auto.paper_source_token = "".to_string();
        assert!(!ascii(&pjl_prefix(&auto, DocumentLanguage::Unknown))
            .contains("@PJL SET MEDIASOURCE"));
    }

    #[test]
    fn a_chosen_tray_is_sent_as_the_pjl_name_for_it() {
        let mut third = job(1);
        third.paper_source_token = "tray-1".to_string();
        third.paper_source_wire = "tray-3".to_string();
        assert!(ascii(&pjl_prefix(&third, DocumentLanguage::Unknown))
            .contains("@PJL SET MEDIASOURCE=TRAY3"));
    }

    #[test]
    fn a_tray_pjl_has_no_name_for_is_left_out_rather_than_replaced_by_auto() {
        let mut fifth = job(1);
        fifth.paper_source_wire = "tray-5".to_string();
        let text = ascii(&pjl_prefix(&fifth, DocumentLanguage::Unknown));
        assert!(!text.contains("@PJL SET MEDIASOURCE=AUTO"), "{text}");
        assert!(!text.contains("@PJL SET MEDIASOURCE"), "{text}");
    }

    #[test]
    fn the_roll_keyword_the_picker_sends_still_selects_the_roll_feed() {
        let mut roll = job(1);
        roll.paper_source_wire = "roll-1".to_string();
        assert!(ascii(&pjl_prefix(&roll, DocumentLanguage::Unknown))
            .contains("@PJL SET MEDIASOURCE=ROLL"));
    }

    #[test]
    fn the_typed_token_is_used_only_when_the_wire_value_is_blank() {
        let mut stored = job(1);
        stored.paper_source_token = "tray-2".to_string();
        assert!(ascii(&pjl_prefix(&stored, DocumentLanguage::Unknown))
            .contains("@PJL SET MEDIASOURCE=TRAY2"));
        let mut both = job(1);
        both.paper_source_token = "tray-2".to_string();
        both.paper_source_wire = "manual".to_string();
        assert!(ascii(&pjl_prefix(&both, DocumentLanguage::Unknown))
            .contains("@PJL SET MEDIASOURCE=MANUAL"));
    }

    // ---- the PCL5 tray escape ----------------------------------------------------------------

    #[test]
    fn a_manual_feed_is_manual_in_pjl_and_the_manual_feed_escape_in_pcl() {
        let mut manual = job(1);
        manual.paper_source_wire = "manual".to_string();
        let prefix = ascii(&pjl_prefix(&manual, DocumentLanguage::PclText));
        assert!(prefix.contains("@PJL SET MEDIASOURCE=MANUAL\r\n"));
        assert!(prefix.contains("\u{1B}&l2H"));
    }

    #[test]
    fn the_multipurpose_tray_keeps_its_own_escape_and_never_the_manual_one() {
        let mut mp = job(1);
        mp.paper_source_wire = "multipurpose".to_string();
        let prefix = ascii(&pjl_prefix(&mp, DocumentLanguage::PclText));
        assert!(prefix.contains("@PJL SET MEDIASOURCE=MPTRAY\r\n"));
        assert!(prefix.contains("\u{1B}&l5H"));
        assert!(!prefix.contains("\u{1B}&l2H"));
        // The registry's own keyword for the same feed selects the same two commands.
        let mut bypass = job(1);
        bypass.paper_source_wire = "by-pass-tray".to_string();
        assert_eq!(
            ascii(&pjl_prefix(&mp, DocumentLanguage::PclText)),
            ascii(&pjl_prefix(&bypass, DocumentLanguage::PclText))
        );
    }

    #[test]
    fn a_third_tray_has_a_pjl_token_but_no_pcl_escape() {
        let mut third = job(1);
        third.paper_source_wire = "tray-3".to_string();
        let prefix = ascii(&pjl_prefix(&third, DocumentLanguage::PclText));
        assert!(prefix.contains("@PJL SET MEDIASOURCE=TRAY3\r\n"));
        assert!(!prefix.contains("\u{1B}&l"), "{prefix}");
    }

    #[test]
    fn an_automatic_source_sends_no_media_source_line_and_no_escape() {
        let prefix = ascii(&pjl_prefix(&job(1), DocumentLanguage::PclText));
        assert!(!prefix.contains("@PJL SET MEDIASOURCE"));
        assert!(!prefix.contains("\u{1B}&l"));
    }

    #[test]
    fn the_first_two_trays_keep_the_tokens_and_codes_they_had() {
        let mut first = job(1);
        first.paper_source_wire = "tray-1".to_string();
        let one = ascii(&pjl_prefix(&first, DocumentLanguage::PclText));
        assert!(one.contains("@PJL SET MEDIASOURCE=TRAY1\r\n"));
        assert!(one.contains("\u{1B}&l1H"));
        let mut second = job(1);
        second.paper_source_wire = "tray-2".to_string();
        let two = ascii(&pjl_prefix(&second, DocumentLanguage::PclText));
        assert!(two.contains("@PJL SET MEDIASOURCE=TRAY2\r\n"));
        assert!(two.contains("\u{1B}&l4H"));
    }

    // ---- the language contract ---------------------------------------------------------------

    #[test]
    fn the_language_is_read_under_the_kotlin_enum_spelling_the_bridge_sends() {
        // DocumentLanguage.name in Kotlin is exactly these three strings.
        assert_eq!(DocumentLanguage::Pdf, DocumentLanguage::parse("PDF"));
        assert_eq!(DocumentLanguage::PclText, DocumentLanguage::parse("PCL_TEXT"));
        assert_eq!(DocumentLanguage::Unknown, DocumentLanguage::parse("UNKNOWN"));
        // Anything else is the value that lets the bytes decide, never a fourth language.
        assert_eq!(DocumentLanguage::Unknown, DocumentLanguage::parse(""));
        assert_eq!(DocumentLanguage::Unknown, DocumentLanguage::parse("jpeg"));
    }

    #[test]
    fn the_job_reads_the_camel_case_fields_the_bridge_sends() {
        let json = r#"{"paperSourceWire":"tray-2","paperSourceToken":"tray-1","copies":2,
            "orientationWire":"","paperSize":"LETTER","quality":"HIGH",
            "duplexMode":"DUPLEX_SHORT","colorMode":"MONO"}"#;
        let parsed: PjlJob = serde_json::from_str(json).expect("the bridge payload parses");
        assert_eq!(2, parsed.copies);
        assert_eq!("TRAY2", parsed.media_source());
        assert_eq!("LETTER", parsed.paper_token());
        assert_eq!("1200", parsed.resolution_token());
        // A field the caller omits is empty, never a value nobody chose.
        let sparse: PjlJob = serde_json::from_str("{}").expect("an empty job parses");
        assert_eq!("", sparse.media_source());
        assert_eq!("", sparse.paper_token());
        assert_eq!(0, sparse.copies);
        // A sparse job still frames: the session lines are there, the unchosen settings are not.
        let framed = ascii(&pjl_prefix(&sparse, DocumentLanguage::Unknown));
        assert!(framed.contains("@PJL JOB NAME=\"TolbaPrint\"\r\n"));
        assert!(framed.contains("@PJL SET COPIES=1\r\n"));
        assert!(!framed.contains("@PJL SET PAPER"));
    }
}
