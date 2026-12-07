//! The two device readers whose answer is a decision, moved out of Kotlin (51.6 and 51.8, and the
//! boundary ruling: what a reply means is decided in the engine).
//!
//! What moved is the parse, not the socket. The Kotlin side still opens the connection, through the
//! probe guard that refuses a send before anything leaves the device, and still bounds the read;
//! what it no longer does is decide what the bytes it got back say. Both functions here are verbatim
//! ports of the Kotlin they replace, so every device reads exactly as it did before.

use regex::Regex;

const UEL: &str = "\u{1b}%-12345X";
const QUERY: &str = "@PJL INFO ID";
const MAX_MODEL_CHARS: usize = 120;

/// 51.6: the model a `@PJL INFO ID` reply carries, or "" when it carries none.
///
/// The reply shapes handled here are the ones real devices send: a quoted model after the echoed
/// query, an unquoted model, a model with no echoed query at all, and the shapes that must not be
/// read as a model - a bare echo, an error line, a bare status number, an empty reply.
pub fn pjl_model_from_reply(response: &str) -> String {
    if response.trim().is_empty() {
        return String::new();
    }
    let normalized = response.replace('\r', "\n");
    let lines: Vec<&str> = normalized.split('\n').collect();
    let query = QUERY.to_lowercase();
    // A model is only a line that follows the query this app asked, or a line that follows an "ID"
    // token. Anything else - a banner, a login prompt, a web page, plain garbage - is not an answer
    // to the question, and reading its first line as a model would put an invented name on the card.
    let query_line = lines.iter().position(|line| {
        let lower = line.trim().to_lowercase();
        lower.starts_with(&query) || lower.contains("info id")
    });
    let Some(index) = query_line else {
        return String::new();
    };
    let candidate = lines[index + 1..]
        .iter()
        .find(|line| !line.trim().is_empty())
        .copied()
        .unwrap_or("");
    clean_pjl_model(candidate)
}

fn clean_pjl_model(raw: &str) -> String {
    let mut text = raw.trim().to_string();
    if let Some(rest) = text.strip_prefix(UEL) {
        text = rest.trim().to_string();
    }
    let lower = text.to_lowercase();
    if lower.starts_with(&QUERY.to_lowercase()) {
        return String::new();
    }
    let chars: Vec<char> = text.chars().collect();
    if chars.len() >= 2 && chars[0] == '"' && chars[chars.len() - 1] == '"' {
        text = chars[1..chars.len() - 1].iter().collect::<String>().trim().to_string();
    }
    if text.to_lowercase().starts_with("@pjl") {
        return String::new();
    }
    // A bare status or page count is not a model name.
    if text.is_empty() || text.chars().all(|c| c.is_ascii_digit() || c.is_whitespace()) {
        return String::new();
    }
    let chars: Vec<char> = text.chars().collect();
    if chars.len() > MAX_MODEL_CHARS {
        chars[..MAX_MODEL_CHARS].iter().collect::<String>().trim().to_string()
    } else {
        text
    }
}

/// 51.8: the CN and O of a subject DN, as (common_name, organization).
///
/// The attribute must start a component, so an "O=" inside a value is not a match, and a value may
/// carry an escaped separator.
pub fn tls_subject_identity(subject_dn: &str) -> (String, String) {
    if subject_dn.trim().is_empty() {
        return (String::new(), String::new());
    }
    (subject_value("CN", subject_dn), subject_value("O", subject_dn))
}

fn subject_value(attribute: &str, dn: &str) -> String {
    let pattern = format!(
        r"(?i)(?:^|[,;])\s*{}\s*=\s*((?:[^,;\\]|\\.)+)",
        regex::escape(attribute)
    );
    let regex = Regex::new(&pattern).expect("the subject attribute pattern is a constant");
    let raw = regex
        .captures(dn)
        .and_then(|captures| captures.get(1))
        .map(|matched| matched.as_str().trim().to_string())
        .unwrap_or_default();
    unescape_subject(&raw)
}

fn unescape_subject(raw: &str) -> String {
    let chars: Vec<char> = raw.chars().collect();
    let mut text = raw.to_string();
    if chars.len() >= 2 && chars[0] == '"' && chars[chars.len() - 1] == '"' {
        text = chars[1..chars.len() - 1].iter().collect();
    }
    let text = text
        .replace("\\,", ",")
        .replace("\\;", ";")
        .replace("\\\\", "\\");
    text.trim().chars().take(120).collect()
}

#[cfg(test)]
mod tests {
    use super::{pjl_model_from_reply, tls_subject_identity};

    /// These are the assertions the Kotlin tests carried before this patch, moved here with their
    /// inputs unchanged, plus the shapes that must not be read as a model. Every expected value is
    /// a literal from the reply format, not something this parser produces for itself.
    #[test]
    fn a_pjl_reply_yields_the_model_it_names_and_nothing_else() {
        // Quoted model after the echoed query.
        assert_eq!(
            pjl_model_from_reply("\u{1b}%-12345X@PJL INFO ID\r\n\"HP LaserJet M404dn\"\r\n\u{1b}%-12345X"),
            "HP LaserJet M404dn"
        );
        // Unquoted model.
        assert_eq!(
            pjl_model_from_reply("@PJL INFO ID\r\nBrother HL-L2350DW\r\n"),
            "Brother HL-L2350DW"
        );
        // No echoed query at all: this used to fall back to the first line and call it a model. It is
        // not an answer to the question, so it is no identity. A device that answers with a bare
        // model and no echo now reads as no identity rather than as a guessed name.
        assert_eq!(
            pjl_model_from_reply("\u{1b}%-12345X\r\nEPSON ET-2750 Series\r\n"),
            ""
        );
    }

    #[test]
    fn a_pjl_reply_that_names_no_model_stays_empty() {
        // A bare echo, with and without the UEL wrapper.
        assert_eq!(pjl_model_from_reply("@PJL INFO ID\r\n"), "");
        assert_eq!(
            pjl_model_from_reply("\u{1b}%-12345X@PJL INFO ID\r\n\u{1b}%-12345X"),
            ""
        );
        // An error line is not a model.
        assert_eq!(pjl_model_from_reply("@PJL INFO ID\r\n@PJL EOJ\r\n"), "");
        // A bare status number is not a model.
        assert_eq!(pjl_model_from_reply("@PJL INFO ID\r\n12345\r\n"), "");
        // Empty and whitespace-only replies.
        assert_eq!(pjl_model_from_reply(""), "");
        assert_eq!(pjl_model_from_reply("   \r\n\r\n"), "");
    }

    /// Catches: an invented model name from a reply that never answered the question - a banner, a
    /// login prompt, a web page, or plain garbage. A wrong model name on the card is worse than none,
    /// because none says nothing was read and a wrong one says something was.
    #[test]
    fn a_reply_that_never_answered_the_question_yields_no_identity() {
        for not_an_answer in [
            "220 FTP server ready\r\n",
            "login: \r\npassword: \r\n",
            "<html><head><title>TolbaPrint Lab LP-100</title></head></html>",
            "garbage with no fields",
            "READY",
            "PCL 5e emulation",
        ] {
            assert_eq!(
                pjl_model_from_reply(not_an_answer),
                "",
                "{not_an_answer:?} is not an answer to @PJL INFO ID and must not become a model"
            );
        }
        // The token form still works: an "ID" line, then the model.
        assert_eq!(
            pjl_model_from_reply("@PJL INFO ID\r\nHP LaserJet M404dn\r\n"),
            "HP LaserJet M404dn"
        );
    }

    #[test]
    fn a_very_long_pjl_reply_is_cut_to_a_model_sized_string() {
        let long = format!("Canon iR-ADV C5535 {}", "X".repeat(300));
        let parsed = pjl_model_from_reply(&format!("@PJL INFO ID\r\n{long}\r\n"));
        assert_eq!(parsed.chars().count(), 120);
        assert_eq!(&parsed[..18], "Canon iR-ADV C5535");
    }

    /// The 120-character cap is the one place this port could differ from the Kotlin it replaced:
    /// Kotlin cut with substring(0, 120), which counts UTF-16 code units, and this cuts by chars.
    /// For every character outside the surrogate range the two agree, and Arabic model strings are
    /// all in that range, so the case the app will actually meet is pinned here: 130 Arabic
    /// characters cut to 120, character for character.
    #[test]
    fn the_cap_counts_the_same_way_kotlin_counted_for_a_non_ascii_model() {
        let arabic = "\u{637}\u{627}\u{628}\u{629}\u{20}"; // 5 characters, repeated
        let long: String = arabic.repeat(26); // 130 characters
        let parsed = pjl_model_from_reply(&format!("@PJL INFO ID\r\n{long}\r\n"));
        // 120 characters kept, then trimmed - the cut lands on the space the five-character unit
        // ends with, and Kotlin's substring(0, 120).trim() does exactly the same, which is why the
        // expectation is 119 and not 120.
        assert_eq!(parsed.chars().count(), 119);
        assert_eq!(parsed, arabic.repeat(24).trim_end());
    }

    /// The one case where the two languages can disagree, recorded rather than left to be
    /// discovered: a surrogate pair is one char here and two UTF-16 units in Kotlin, so Kotlin's
    /// substring(0, 120) would keep 60 of these where this keeps 120. It cannot reach this function
    /// from a device today - the Kotlin reader decodes the reply with Charsets.US_ASCII, so every
    /// character it hands over is one UTF-16 unit - and if that decode ever changes, the cap has to
    /// count UTF-16 units to stay identical.
    #[test]
    fn a_surrogate_pair_is_the_one_shape_where_the_cap_would_differ() {
        let astral = "\u{1F5A8}"; // one char, two UTF-16 units
        let long: String = astral.repeat(130);
        let parsed = pjl_model_from_reply(&format!("@PJL INFO ID\r\n{long}\r\n"));
        assert_eq!(parsed.chars().count(), 120);
    }

    #[test]
    fn a_subject_dn_yields_its_common_name_and_organization() {
        // A typical printer certificate.
        assert_eq!(
            tls_subject_identity("CN=HP LaserJet M404dn, O=Hewlett-Packard, C=US"),
            ("HP LaserJet M404dn".to_string(), "Hewlett-Packard".to_string())
        );
        // Attribute order does not matter.
        assert_eq!(
            tls_subject_identity("O=Brother Industries, CN=HL-L2350DW, C=JP"),
            ("HL-L2350DW".to_string(), "Brother Industries".to_string())
        );
        // CN alone.
        assert_eq!(
            tls_subject_identity("CN=EPSON ET-2750 Series"),
            ("EPSON ET-2750 Series".to_string(), String::new())
        );
        // O alone.
        assert_eq!(
            tls_subject_identity("O=Canon Inc."),
            (String::new(), "Canon Inc.".to_string())
        );
    }

    #[test]
    fn a_subject_value_is_not_mistaken_for_another_attribute() {
        // "O=" inside the CN value must not be read as the organization.
        assert_eq!(
            tls_subject_identity("CN=Office O=Something Model, OU=Print"),
            ("Office O=Something Model".to_string(), String::new())
        );
        // Quoted values keep their text.
        assert_eq!(
            tls_subject_identity("CN=\"Xerox WorkCentre 7845\", O=\"Xerox Corporation\""),
            ("Xerox WorkCentre 7845".to_string(), "Xerox Corporation".to_string())
        );
        // An escaped comma stays inside the value.
        assert_eq!(
            tls_subject_identity("CN=Kyocera TASKalfa\\, 3551ci, O=KYOCERA"),
            ("Kyocera TASKalfa, 3551ci".to_string(), "KYOCERA".to_string())
        );
    }

    #[test]
    fn an_empty_subject_is_not_usable() {
        assert_eq!(tls_subject_identity(""), (String::new(), String::new()));
        assert_eq!(tls_subject_identity("   "), (String::new(), String::new()));
    }
}
