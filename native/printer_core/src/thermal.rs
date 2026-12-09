//! The thermal byte builders: ZPL, EPL2 and ESC/POS, and the printer's own command-set claim.
//!
//! Verbatim port of `network/ThermalPrint.kt`'s builders (`detectLanguage`, `languageFromDeviceId`,
//! `zplEscape`, `zplLabel`, `eplLabel`, `wrap`, `receipt`, `buildJob`), so the bytes a thermal
//! printer receives are the bytes the Kotlin builder produced. Pure functions: nothing here opens a
//! socket, and the RAW 9100 / USB / Bluetooth transports write what these return.
//!
//! What stays in Kotlin after this move is the on-screen preview (`previewLabel`, `previewReply`,
//! `preview`, `COMMON_LABEL_SIZES`): it is a sketch of the paper for the label editor, not a byte
//! stream, and it reads the same `wrap` rule through the bridge.
//!
//! Three rules are deliberate and were already the Kotlin builder's:
//!
//! * the command language comes from the printer's own IEEE 1284 `CMD:` field, never from a model
//!   name that happens to contain "ZPL" and never from a guess when the device said nothing;
//! * a receipt is one complete stream per copy, each with its own init and its own cut, because
//!   ESC/POS has no copy command - the printer prints exactly the stream it is handed;
//! * text that cannot be represented in the target language is escaped or replaced, never dropped:
//!   a ZPL label escapes `^ ~ _` and anything outside printable ASCII as `_XX`, an EPL label escapes
//!   quotes and backslashes and turns the rest into `?`, and an ESC/POS receipt writes ASCII lines.

use serde::{Deserialize, Serialize};

/// The three command languages this app can build bytes for.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ThermalLanguage {
    Zpl,
    Epl,
    EscPos,
}

impl ThermalLanguage {
    /// The Kotlin enum constant name, so the bridge can name the language without a second spelling.
    pub fn key(self) -> &'static str {
        match self {
            ThermalLanguage::Zpl => "ZPL",
            ThermalLanguage::Epl => "EPL",
            ThermalLanguage::EscPos => "ESC_POS",
        }
    }
}

/// A roll width and the text columns of font A that fit on it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Roll {
    /// 58 mm roll at 203 dpi: 384 printable dots, 32 columns.
    Mm58,
    /// 80 mm roll at 203 dpi: 576 printable dots, 48 columns.
    Mm80,
}

impl Roll {
    /// The text columns of font A that fit the roll, which is the only property the receipt builder
    /// needs. The printable-dot width and the millimetres stay in the Kotlin enum until the on-screen
    /// preview moves too.
    pub fn columns(self) -> usize {
        match self {
            Roll::Mm58 => 32,
            Roll::Mm80 => 48,
        }
    }
}

/// The refusal a caller can show: a code for the screen and a sentence for the person.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ThermalRefusal {
    pub code: &'static str,
    pub message: String,
}

/// One independent thermal job: the bytes for the RAW transport, or why there are none.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ThermalJob {
    Ready {
        language: ThermalLanguage,
        bytes: Vec<u8>,
    },
    Refused(ThermalRefusal),
}

const UNKNOWN_LANGUAGE_MESSAGE: &str =
    "لم تُعلن هذه الطابعة لغة أوامر نعرفها (ZPL أو EPL أو ESC/POS)، فلم يُرسل شيء. اختر نوع الطباعة بنفسك.";
const ZPL_LABEL_MESSAGE: &str = "مقاس الليبل أو عدد النسخ غير صالح لهذه الطباعة.";
const EPL_LABEL_MESSAGE: &str = "عدد النسخ غير صالح لهذه الطباعة.";

/// The printer's own command-set claim, read out of the IEEE 1284 device id it reported.
///
/// Only the `CMD` field decides. A model name that happens to contain "ZPL" is not a claim about the
/// command language, and a device id with no `CMD` field is silence, not a guess. Fields are
/// separated by ';' as every 1284 id is; a bare "CMD:ZPL" string answers the same way.
pub fn language_from_device_id(device_id: &str) -> Option<ThermalLanguage> {
    let cmd = device_id
        .split(';')
        .map(|field| field.trim())
        .find(|field| {
            field
                .get(..4)
                .map(|prefix| prefix.eq_ignore_ascii_case("CMD:"))
                .unwrap_or(false)
        })?;
    detect_language(cmd[4..].trim())
}

/// The command language a claim names. Unknown stays `None`, never a guess.
pub fn detect_language(command_set: &str) -> Option<ThermalLanguage> {
    let normalised: String = command_set
        .to_uppercase()
        .replace('/', "")
        .replace('-', "")
        .replace(' ', "");
    if normalised.contains("ZPL") {
        return Some(ThermalLanguage::Zpl);
    }
    if normalised.contains("EPL") {
        return Some(ThermalLanguage::Epl);
    }
    // The second spelling is what a device id sometimes carries instead of the letter O.
    if normalised.contains("ESCPOS") || normalised.contains("ESCP0S") {
        return Some(ThermalLanguage::EscPos);
    }
    None
}

/// One line of text the way a thermal printer's own font can take it: newlines folded to spaces and
/// everything outside printable ASCII replaced by '?'.
fn ascii_line(text: &str) -> String {
    text.chars()
        .map(|c| match c {
            '\r' | '\n' => ' ',
            other if (' '..='~').contains(&other) => other,
            _ => '?',
        })
        .collect()
}

/// `^FH_` escapes: control characters, `^`, `~`, `_` and anything outside printable ASCII become
/// `_XX` of the UTF-8 byte, so text can never inject a ZPL command.
pub fn zpl_escape(text: &str) -> String {
    let folded = text.replace(['\r', '\n'], " ");
    let mut out = String::new();
    for byte in folded.as_bytes() {
        let value = *byte;
        if (0x20..=0x7E).contains(&value) && value != b'^' && value != b'~' && value != b'_' {
            out.push(value as char);
        } else {
            out.push_str(&format!("_{value:02X}"));
        }
    }
    out
}

/// A ZPL text label, or `None` for a size or copy count no printer could take.
pub fn zpl_label(width_dots: i32, height_dots: i32, copies: i32, text: &str) -> Option<String> {
    if !(1..=20_000).contains(&width_dots)
        || !(1..=20_000).contains(&height_dots)
        || !(1..=999).contains(&copies)
    {
        return None;
    }
    Some(format!(
        "^XA\n^CI28\n^PW{width_dots}\n^LL{height_dots}\n^FO20,20^A0N,40,40^FH_^FD{}^FS\n^PQ{copies}\n^XZ\n",
        zpl_escape(text)
    ))
}

/// An EPL2 text label: quotes and backslashes are escaped, non-ASCII becomes '?' (EPL2 has no
/// UTF-8), or `None` for a copy count no printer could take.
pub fn epl_label(copies: i32, text: &str) -> Option<String> {
    if !(1..=999).contains(&copies) {
        return None;
    }
    let safe = ascii_line(text).replace('\\', "\\\\").replace('"', "\\\"");
    Some(format!("\nN\nA20,20,0,3,1,1,N,\"{safe}\"\nP{copies}\n"))
}

/// Wraps `text` to `width` columns on spaces; a word longer than a line is split rather than lost.
pub fn wrap(text: &str, width: usize) -> Vec<String> {
    if width == 0 {
        return Vec::new();
    }
    let mut out: Vec<String> = Vec::new();
    for raw in ascii_line(text).split(' ').filter(|word| !word.is_empty()) {
        let mut word = raw.to_string();
        while word.len() > width {
            out.push(word[..width].to_string());
            word = word[width..].to_string();
        }
        if word.is_empty() {
            continue;
        }
        let fits = match out.last() {
            Some(last) => last.len() + 1 + word.len() <= width,
            None => false,
        };
        if fits {
            let last = out.last_mut().expect("checked above");
            last.push(' ');
            last.push_str(&word);
        } else {
            out.push(word);
        }
    }
    out
}

/// ESC/POS receipt: init, wrapped ASCII lines, feed, then feed-and-partial-cut when `auto_cut`.
///
/// `copies` complete receipts are written one after another, each with its own init and its own cut,
/// because ESC/POS has no copy command. A count below one is one receipt, never zero, so a bad
/// number cannot turn a print into silence.
pub fn receipt(roll: Roll, text: &str, auto_cut: bool, copies: i32) -> Vec<u8> {
    let mut out: Vec<u8> = Vec::new();
    for _ in 0..copies.max(1) {
        out.extend_from_slice(&[0x1B, 0x40]);
        for line in wrap(text, roll.columns()) {
            out.extend_from_slice(line.as_bytes());
            out.push(0x0A);
        }
        out.extend_from_slice(&[0x1B, 0x64, 0x03]);
        if auto_cut {
            out.extend_from_slice(&[0x1D, 0x56, 0x42, 0x00]);
        }
    }
    out
}

/// The whole decision for one thermal job, in one pure place.
///
/// `kind` is the language the caller asked for: "receipt" (ESC/POS), "zpl", "epl", or "auto" to take
/// it from `device_id_claim`, the printer's own CMD field. ESC/POS is also accepted spelled "escpos",
/// "esc/pos" and "esc_pos", because the same language arrives spelled differently from different
/// callers. An unknown kind and a label with no usable size are refused with a code; nothing is
/// guessed into a byte stream.
#[allow(clippy::too_many_arguments)]
pub fn build_job(
    kind: &str,
    text: &str,
    copies: i32,
    roll_width_mm: i32,
    auto_cut: bool,
    label_width_mm: i32,
    label_height_mm: i32,
    device_id_claim: &str,
) -> ThermalJob {
    let language = match kind.trim().to_lowercase().as_str() {
        "receipt" | "escpos" | "esc/pos" | "esc_pos" => ThermalLanguage::EscPos,
        "zpl" => ThermalLanguage::Zpl,
        "epl" => ThermalLanguage::Epl,
        "auto" => match language_from_device_id(device_id_claim) {
            Some(language) => language,
            None => {
                return ThermalJob::Refused(ThermalRefusal {
                    code: "UNKNOWN_THERMAL_LANGUAGE",
                    message: UNKNOWN_LANGUAGE_MESSAGE.to_string(),
                })
            }
        },
        _ => {
            return ThermalJob::Refused(ThermalRefusal {
                code: "UNKNOWN_KIND",
                message: format!("نوع الطباعة الحرارية غير معروف: {kind}"),
            })
        }
    };
    match language {
        ThermalLanguage::EscPos => {
            let roll = if roll_width_mm >= 80 { Roll::Mm80 } else { Roll::Mm58 };
            ThermalJob::Ready {
                language,
                bytes: receipt(roll, text, auto_cut, copies),
            }
        }
        ThermalLanguage::Zpl => match zpl_label(label_width_mm * 8, label_height_mm * 8, copies, text) {
            Some(label) => ThermalJob::Ready {
                language,
                bytes: label.into_bytes(),
            },
            None => ThermalJob::Refused(ThermalRefusal {
                code: "INVALID_LABEL",
                message: ZPL_LABEL_MESSAGE.to_string(),
            }),
        },
        ThermalLanguage::Epl => match epl_label(copies, text) {
            Some(label) => ThermalJob::Ready {
                language,
                bytes: label.into_bytes(),
            },
            None => ThermalJob::Refused(ThermalRefusal {
                code: "INVALID_LABEL",
                message: EPL_LABEL_MESSAGE.to_string(),
            }),
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ORDER: &str = "TolbaPrint market order 12: 4 items Total: 25.00 EGP";

    fn ready(job: ThermalJob) -> (ThermalLanguage, Vec<u8>) {
        match job {
            ThermalJob::Ready { language, bytes } => (language, bytes),
            other => panic!("expected a ready job, got {other:?}"),
        }
    }

    fn refused(job: ThermalJob) -> ThermalRefusal {
        match job {
            ThermalJob::Refused(refusal) => refusal,
            other => panic!("expected a refusal, got {other:?}"),
        }
    }

    fn count_of(haystack: &[u8], needle: &[u8]) -> usize {
        if needle.is_empty() || haystack.len() < needle.len() {
            return 0;
        }
        let mut count = 0;
        let mut index = 0;
        while index + needle.len() <= haystack.len() {
            if &haystack[index..index + needle.len()] == needle {
                count += 1;
                index += needle.len();
            } else {
                index += 1;
            }
        }
        count
    }

    // ---- the printer's own claim -------------------------------------------------------------

    #[test]
    fn the_language_comes_from_the_cmd_field_of_the_device_id() {
        assert_eq!(
            Some(ThermalLanguage::Zpl),
            language_from_device_id("MFG:Zebra;MDL:ZD410;CMD:ZPL")
        );
        assert_eq!(
            Some(ThermalLanguage::Epl),
            language_from_device_id("MFG:Generic;CMD:EPL2;")
        );
        assert_eq!(
            Some(ThermalLanguage::EscPos),
            language_from_device_id("mfg:Epson;cmd:ESC/POS")
        );
        assert_eq!(
            Some(ThermalLanguage::Zpl),
            language_from_device_id("CMD:ZPL")
        );
    }

    #[test]
    fn a_model_name_that_mentions_a_language_is_not_a_claim_about_it() {
        assert_eq!(
            None,
            language_from_device_id("MFG:ZPLTech;MDL:ZPL-900;CMD:PCL")
        );
        assert_eq!(None, language_from_device_id("MFG:Zebra;MDL:ZPL-900"));
        assert_eq!(None, language_from_device_id(""));
    }

    #[test]
    fn the_command_set_is_read_through_the_spellings_that_mean_the_same_language() {
        assert_eq!(Some(ThermalLanguage::Zpl), detect_language("ZPL"));
        assert_eq!(Some(ThermalLanguage::Epl), detect_language("EPL2"));
        assert_eq!(Some(ThermalLanguage::EscPos), detect_language("ESC/POS"));
        assert_eq!(Some(ThermalLanguage::EscPos), detect_language("ESC-POS"));
        assert_eq!(Some(ThermalLanguage::EscPos), detect_language("esc pos"));
        assert_eq!(None, detect_language("PCL,PJL"));
        assert_eq!(None, detect_language(""));
    }

    // ---- the kind the caller asked for -------------------------------------------------------

    #[test]
    fn a_receipt_is_esc_pos_at_the_roll_the_caller_named() {
        let (language, bytes) = ready(build_job("receipt", ORDER, 2, 58, true, 0, 0, ""));
        assert_eq!(ThermalLanguage::EscPos, language);
        assert_eq!(receipt(Roll::Mm58, ORDER, true, 2), bytes);
    }

    #[test]
    fn the_same_language_spelled_differently_is_the_same_language() {
        for kind in ["escpos", "ESC/POS", "esc_pos", " Receipt "] {
            let (language, _) = ready(build_job(kind, ORDER, 1, 58, false, 0, 0, ""));
            assert_eq!(ThermalLanguage::EscPos, language, "kind {kind}");
        }
    }

    #[test]
    fn a_roll_at_or_over_80_mm_gets_the_wider_line_and_anything_below_it_the_58_mm_one() {
        let (_, narrow) = ready(build_job("receipt", ORDER, 1, 58, false, 0, 0, ""));
        let (_, wide) = ready(build_job("receipt", ORDER, 1, 80, false, 0, 0, ""));
        let (_, seventy_nine) = ready(build_job("receipt", ORDER, 1, 79, false, 0, 0, ""));
        assert_eq!(receipt(Roll::Mm58, ORDER, false, 1), narrow);
        assert_eq!(receipt(Roll::Mm80, ORDER, false, 1), wide);
        assert_eq!(receipt(Roll::Mm58, ORDER, false, 1), seventy_nine);
    }

    #[test]
    fn a_zpl_label_carries_its_size_and_its_copy_count() {
        let (language, bytes) = ready(build_job("zpl", "Shelf A3", 2, 58, false, 40, 30, ""));
        let text = String::from_utf8(bytes).expect("ZPL is UTF-8");
        assert_eq!(ThermalLanguage::Zpl, language);
        assert!(text.starts_with("^XA"));
        assert!(text.contains("^PW320"));
        assert!(text.contains("^LL240"));
        assert!(text.contains("^PQ2"));
    }

    #[test]
    fn an_epl_label_carries_its_copy_count() {
        let (language, bytes) = ready(build_job("epl", "Shelf A3", 3, 58, false, 40, 30, ""));
        assert_eq!(ThermalLanguage::Epl, language);
        assert!(String::from_utf8(bytes).expect("EPL is ASCII").contains("P3"));
    }

    #[test]
    fn auto_takes_the_language_from_the_printer_and_refuses_when_it_never_said() {
        let (zpl, _) = ready(build_job(
            "auto",
            "Shelf A3",
            1,
            58,
            false,
            40,
            30,
            "MFG:Zebra;CMD:ZPL",
        ));
        assert_eq!(ThermalLanguage::Zpl, zpl);
        let (escpos, _) = ready(build_job(
            "auto",
            ORDER,
            1,
            58,
            false,
            0,
            0,
            "MFG:Epson;CMD:ESCPOS",
        ));
        assert_eq!(ThermalLanguage::EscPos, escpos);
        let silent = refused(build_job("auto", ORDER, 1, 58, false, 0, 0, ""));
        assert_eq!("UNKNOWN_THERMAL_LANGUAGE", silent.code);
        assert!(!silent.message.trim().is_empty());
    }

    #[test]
    fn an_unknown_kind_and_an_unusable_label_are_refused_by_name() {
        assert_eq!(
            "UNKNOWN_KIND",
            refused(build_job("tspl", ORDER, 1, 58, false, 0, 0, "")).code
        );
        assert_eq!(
            "INVALID_LABEL",
            refused(build_job("zpl", ORDER, 1, 58, false, 0, 30, "")).code
        );
        assert_eq!(
            "INVALID_LABEL",
            refused(build_job("epl", ORDER, 0, 58, false, 0, 0, "")).code
        );
    }

    #[test]
    fn a_receipt_with_no_copy_count_still_prints_once() {
        let (_, bytes) = ready(build_job("receipt", ORDER, 0, 58, true, 0, 0, ""));
        assert_eq!(receipt(Roll::Mm58, ORDER, true, 1), bytes);
    }

    // ---- the receipt stream, byte for byte ---------------------------------------------------

    #[test]
    fn a_58_mm_receipt_is_init_32_column_lines_feed_and_cut() {
        let mut expected: Vec<u8> = vec![0x1B, 0x40];
        expected.extend_from_slice(b"TolbaPrint market order 12: 4");
        expected.push(0x0A);
        expected.extend_from_slice(b"items Total: 25.00 EGP");
        expected.push(0x0A);
        expected.extend_from_slice(&[0x1B, 0x64, 0x03]);
        expected.extend_from_slice(&[0x1D, 0x56, 0x42, 0x00]);
        assert_eq!(expected, receipt(Roll::Mm58, ORDER, true, 1));
    }

    #[test]
    fn the_same_receipt_on_an_80_mm_roll_keeps_the_wider_line() {
        let mut expected: Vec<u8> = vec![0x1B, 0x40];
        expected.extend_from_slice(b"TolbaPrint market order 12: 4 items Total: 25.00");
        expected.push(0x0A);
        expected.extend_from_slice(b"EGP");
        expected.push(0x0A);
        expected.extend_from_slice(&[0x1B, 0x64, 0x03]);
        expected.extend_from_slice(&[0x1D, 0x56, 0x42, 0x00]);
        assert_eq!(expected, receipt(Roll::Mm80, ORDER, true, 1));
    }

    #[test]
    fn three_copies_are_three_complete_receipts_not_one_with_three_feeds() {
        let one = receipt(Roll::Mm58, ORDER, true, 1);
        let three = receipt(Roll::Mm58, ORDER, true, 3);
        assert_eq!(one.len() * 3, three.len());
        let mut expected = Vec::new();
        for _ in 0..3 {
            expected.extend_from_slice(&one);
        }
        assert_eq!(expected, three);
        assert_eq!(3, count_of(&three, &[0x1B, 0x40]));
        assert_eq!(3, count_of(&three, &[0x1D, 0x56, 0x42, 0x00]));
        assert_eq!(3, count_of(&three, &[0x1B, 0x64, 0x03]));
    }

    #[test]
    fn a_copy_count_below_one_is_one_receipt_never_silence() {
        let one = receipt(Roll::Mm58, ORDER, true, 1);
        assert_eq!(one, receipt(Roll::Mm58, ORDER, true, 0));
        assert_eq!(one, receipt(Roll::Mm58, ORDER, true, -3));
    }

    #[test]
    fn no_cut_means_no_cut_bytes_in_any_copy() {
        let plain = receipt(Roll::Mm58, ORDER, false, 2);
        assert_eq!(0, count_of(&plain, &[0x1D, 0x56, 0x42, 0x00]));
        assert_eq!(2, count_of(&plain, &[0x1B, 0x40]));
        assert_eq!(2, count_of(&plain, &[0x1B, 0x64, 0x03]));
    }

    #[test]
    fn auto_cut_is_appended_only_when_asked() {
        let with_cut = receipt(Roll::Mm80, "Hi", true, 1);
        let no_cut = receipt(Roll::Mm80, "Hi", false, 1);
        assert_eq!(
            &[0x1D, 0x56, 0x42, 0x00],
            &with_cut[with_cut.len() - 4..]
        );
        assert_eq!(with_cut.len() - 4, no_cut.len());
        assert_eq!(&[0x1B, 0x40], &with_cut[..2]);
    }

    // ---- wrapping ----------------------------------------------------------------------------

    #[test]
    fn the_roll_widths_decide_the_line_length() {
        assert_eq!(32, Roll::Mm58.columns());
        assert_eq!(48, Roll::Mm80.columns());
        let long = "word ".repeat(30);
        let narrow = wrap(&long, Roll::Mm58.columns());
        assert!(narrow.iter().all(|line| line.len() <= 32));
        let wide = wrap(&long, Roll::Mm80.columns());
        assert!(wide.iter().all(|line| line.len() <= 48));
        assert!(wide.len() < narrow.len());
    }

    #[test]
    fn a_long_word_is_split_not_lost() {
        let lines = wrap(&"x".repeat(70), 32);
        assert_eq!(70, lines.iter().map(|line| line.len()).sum::<usize>());
        assert!(lines.iter().all(|line| line.len() <= 32));
    }

    #[test]
    fn a_line_that_still_fits_is_filled_before_a_new_one_starts() {
        assert_eq!(vec!["a b c".to_string()], wrap("a b c", 5));
        assert_eq!(
            vec!["aa bb".to_string(), "cc".to_string()],
            wrap("aa bb cc", 5)
        );
        assert_eq!(vec!["abc".to_string()], wrap("abc", 3));
    }

    // ---- ZPL / EPL escaping ------------------------------------------------------------------

    #[test]
    fn zpl_escapes_control_characters_so_text_cannot_inject_commands() {
        let label = zpl_label(406, 203, 1, "a^XZ~b_c").expect("a valid label");
        assert!(label.contains("^FDa_5EXZ_7Eb_5Fc^FS"), "{label}");
        assert!(label.starts_with("^XA") && label.trim_end().ends_with("^XZ"));
    }

    #[test]
    fn bad_zpl_and_epl_input_is_refused() {
        assert_eq!(None, zpl_label(0, 100, 1, "x"));
        assert_eq!(None, zpl_label(100, 100, 0, "x"));
        assert_eq!(None, zpl_label(100, 100, 1000, "x"));
        assert_eq!(None, epl_label(1000, "x"));
        assert_eq!(None, epl_label(0, "x"));
    }

    #[test]
    fn epl_escapes_quotes_and_drops_non_ascii() {
        let label = epl_label(2, "say \"hi\" ع").expect("a valid label");
        assert!(label.contains("\"say \\\"hi\\\" ?\""), "{label}");
        assert!(label.contains("P2"));
    }

    #[test]
    fn non_ascii_text_reaches_an_epl_label_as_question_marks_not_as_bytes_it_cannot_read() {
        assert_eq!("????", ascii_line("عربى"));
        // A ZPL label keeps the text as escaped UTF-8 bytes, which is what ^CI28 declares: ع is
        // U+0639, two UTF-8 bytes, each escaped on its own, so it travels as _D8_B9 rather than as
        // a character the printer's font may not have.
        assert_eq!("_D8_B9", zpl_escape("ع"));
    }
}
