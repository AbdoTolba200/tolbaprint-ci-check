//! The device card's model phrase, decided in the engine.
//!
//! Verbatim port of `PrinterNetworkTools.detectModel`: the same ten patterns, in the same order,
//! with the same first-match-wins rule and the same trim, so no card's model string changes when the
//! table moves. It is a display phrase, not a family key - `identity::detect_model_family` answers
//! "which catalog family is this", and folding the two together would change what the card prints.
//!
//! Two details are Java's, kept on purpose:
//!
//! * `\s` in Java is ASCII whitespace only (`[ \t\n\u{0B}\f\r]`), while Rust's `\s` is Unicode
//!   whitespace. The classes below spell the ASCII set out, so a device name padded with a
//!   no-break space cannot match where Kotlin did not match.
//! * the match is trimmed with Java's `String.trim`, which strips every char at or below U+0020,
//!   not with Rust's Unicode trim.
//!
//! The brand table that sits beside this one is `discovery::display_brand`; the two are separate
//! because they answer different questions, exactly as they were separate in Kotlin.

use regex::Regex;
use std::sync::OnceLock;

/// The ten patterns, in the order Kotlin tested them. `{2,40}` is greedy and the class includes a
/// space, which is why a long name can stop at 40 characters and then be trimmed.
const MODEL_PATTERNS: [&str; 10] = [
    r"(Samsung[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/]+)",
    r"(HP[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/ ]{2,40})",
    r"(Brother[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/]+)",
    r"(Canon[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/ ]{2,40})",
    r"(Xerox[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/ ]{2,40})",
    r"(Ricoh[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/ ]{2,40})",
    r"(Kyocera[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/ ]{2,40})",
    r"(MFC-[A-Za-z0-9\-]+)",
    r"(HL-[A-Za-z0-9\-]+)",
    r"(imageRUNNER[ \t\n\x0B\f\r]+[A-Za-z0-9\-_/ ]{2,40})",
];

fn patterns() -> &'static Vec<Regex> {
    static COMPILED: OnceLock<Vec<Regex>> = OnceLock::new();
    COMPILED.get_or_init(|| {
        MODEL_PATTERNS
            .iter()
            .map(|pattern| {
                Regex::new(&format!("(?i){pattern}"))
                    .unwrap_or_else(|error| panic!("static model pattern {pattern}: {error}"))
            })
            .collect()
    })
}

/// Java's `String.trim`: every char at or below U+0020 at either end, nothing else.
fn java_trim(text: &str) -> &str {
    text.trim_matches(|c: char| c <= ' ')
}

/// The model phrase the card shows for one joined identity string, or "" when nothing matched.
pub fn display_model(raw: &str) -> String {
    for pattern in patterns() {
        if let Some(captures) = pattern.captures(raw) {
            if let Some(group) = captures.get(1) {
                return java_trim(group.as_str()).to_string();
            }
        }
    }
    String::new()
}

#[cfg(test)]
mod tests {
    use super::display_model;

    /// Every expectation is the phrase the Kotlin table produced for the same text (the patterns are
    /// Java's own regex engine, cross-checked against this port), so this is a value-identity test:
    /// if the port changes what a card shows, one of these fails.
    const CASES: &[(&str, &str)] = &[
        ("Samsung Xpress M2020W Series", "Samsung Xpress"),
        ("samsung xpress m2020", "samsung xpress"),
        ("Samsung Xpress M2020W", "Samsung Xpress"),
        ("MFG:Samsung;MDL:Xpress M2020W;CMD:PCL", ""),
        ("MFG:Samsung MDL:Xpress", "Samsung MDL"),
        ("HP LaserJet Pro M404dn", "HP LaserJet Pro M404dn"),
        ("hp officejet 250 mobile", "hp officejet 250 mobile"),
        ("Brother MFC-L2710DW", "Brother MFC-L2710DW"),
        ("Brother HL-L2350DW series", "Brother HL-L2350DW"),
        ("MFC-L2710DW", "MFC-L2710DW"),
        ("HL-L2350DW", "HL-L2350DW"),
        ("Canon iR-ADV C5535", "Canon iR-ADV C5535"),
        ("Canon imageCLASS MF743Cdw", "Canon imageCLASS MF743Cdw"),
        ("Canon imageRUNNER 2530", "Canon imageRUNNER 2530"),
        ("Xerox VersaLink C405", "Xerox VersaLink C405"),
        ("Ricoh IM C3000", "Ricoh IM C3000"),
        ("Kyocera ECOSYS M5521cdn", "Kyocera ECOSYS M5521cdn"),
        ("imageRUNNER 2530", "imageRUNNER 2530"),
        ("nothing here", ""),
        ("", ""),
        ("HP", ""),
        ("Samsung", ""),
        ("HP  A", "HP  A"),
    ];

    #[test]
    fn every_case_is_the_phrase_the_kotlin_table_produced() {
        for (input, expected) in CASES {
            assert_eq!(*expected, display_model(input), "input {input:?}");
        }
    }

    #[test]
    fn the_first_matching_pattern_wins_in_the_kotlin_order() {
        // "Brother MFC-L2710DW" is a Brother phrase, not the bare MFC- one, because the Brother
        // pattern is tested first.
        assert_eq!("Brother MFC-L2710DW", display_model("Brother MFC-L2710DW"));
        // With no brand word in front, the bare series pattern is what answers.
        assert_eq!("MFC-L2710DW", display_model("device MFC-L2710DW ready"));
    }

    #[test]
    fn nothing_matched_is_the_empty_string_never_a_guess() {
        assert_eq!("", display_model(""));
        assert_eq!("", display_model("unknown device on 192.0.2.10"));
        // HP alone cannot fill the {2,40} run, so it is not a model.
        assert_eq!("", display_model("HP"));
    }

    #[test]
    fn a_name_longer_than_the_run_stops_at_forty_characters_and_is_trimmed() {
        let long = format!("HP {}", "A".repeat(50));
        assert_eq!(40, display_model(&long).len() - 3);
        // A space landing on the boundary is trimmed away rather than printed at the end.
        let spaced = format!("HP {} {}", "A".repeat(20), "B".repeat(30));
        assert!(!display_model(&spaced).ends_with(' '), "{:?}", display_model(&spaced));
    }
}
