//! The device card's make, decided in the engine (spec 51.2, and the boundary ruling: a decision
//! lives in Rust).
//!
//! This is not `identity::VENDORS`. That table answers "which catalog vendor is this", and its
//! tokens feed the catalog lookup (`DiscoveryCoreEngine` -> `catalog.findByVendor`). This one
//! answers "what does the card print as the make", and it is a verbatim copy of the Kotlin table it
//! replaced - `PrinterNetworkTools.detectBrand` before this patch - with the same order, the same
//! tokens and the same match rule, so no card changes value when the table moves. The two tables
//! stay separate on purpose: folding a display table into a catalog table is how the two questions
//! get confused, and it would drop Konica Minolta and newly brand a Dymo as a printer.

/// The card's make for one joined identity string, or "" when nothing matched.
///
/// The match rule is Kotlin's, line for line: lowercase the whole text once, then substring-test in
/// this order, first match wins. The HP test pads the haystack so a bare "hp" matches and "hpxyz"
/// does not.
pub fn display_brand(raw: &str) -> String {
    let text = raw.to_lowercase();
    let padded = format!(" {} ", text);
    let brand = if text.contains("samsung") || text.contains("syncthru") {
        "Samsung"
    } else if text.contains("hewlett-packard")
        || padded.contains(" hp ")
        || text.contains("laserjet")
        || text.contains("officejet")
        || text.contains("hp ews")
    {
        "HP"
    } else if text.contains("brother") || text.contains("bradmin") {
        "Brother"
    } else if text.contains("canon") || text.contains("ir-adv") || text.contains("imageclass") {
        "Canon"
    } else if text.contains("epson") || text.contains("esc/pr") {
        "Epson"
    } else if text.contains("xerox") || text.contains("centreware") {
        "Xerox"
    } else if text.contains("ricoh") || text.contains("lanier") {
        "Ricoh"
    } else if text.contains("kyocera") || text.contains("utax") {
        "Kyocera"
    } else if text.contains("lexmark") {
        "Lexmark"
    } else if text.contains("konica") || text.contains("bizhub") {
        "Konica Minolta"
    } else {
        ""
    };
    brand.to_string()
}

#[cfg(test)]
mod tests {
    use super::display_brand;

    /// Every expectation here is the value the Kotlin table produced for the same text, so this is
    /// a value-identity test, not a table-copy test: if the port changes what a card shows, one of
    /// these fails.
    fn check(input: &str, expected: &str) {
        assert_eq!(display_brand(input), expected, "input {input:?}");
    }

    #[test]
    fn every_token_the_kotlin_table_carried_still_names_its_brand() {
        check("", "");
        check("samsung ml-1640 series", "Samsung");
        // Kotlin-only token: identity::VENDORS has no syncthru, so reusing it would drop this.
        check("Samsung SyncThru 6.0", "Samsung");
        check("Hewlett-Packard LaserJet 400", "HP");
        // Kotlin-only token.
        check("HP EWS web console", "HP");
        // Matched only because the text is lowercased first.
        check("LASERJET PRO 400", "HP");
        check("Brother MFC-L2710DW", "Brother");
        // Kotlin-only token.
        check("BRAdmin Professional", "Brother");
        check("Canon iR-ADV C5535", "Canon");
        // Kotlin-only token.
        check("Canon imageCLASS MF743", "Canon");
        check("EPSON ET-2750", "Epson");
        // Kotlin-only token.
        check("ESC/PR ready", "Epson");
        // Kotlin-only token.
        check("Xerox CentreWare 5.3", "Xerox");
        // Kotlin-only token.
        check("Ricoh Lanier MP C300", "Ricoh");
        // Kotlin-only token.
        check("Kyocera UTAX 2508ci", "Kyocera");
        check("Lexmark MX611", "Lexmark");
        check("konica minolta bizhub C300", "Konica Minolta");
        // Kotlin-only token, and Konica Minolta is absent from identity::VENDORS entirely.
        check("bizhub C300", "Konica Minolta");
    }

    #[test]
    fn the_kotlin_order_decides_when_two_brands_appear() {
        // Kotlin tests Samsung first; identity::VENDORS tests it last, behind Ricoh and Lexmark.
        check("samsung sp 200 series", "Samsung");
        check("samsung lexmark shared chassis", "Samsung");
        check("canon lexmark", "Canon");
    }

    #[test]
    fn a_token_from_the_catalog_table_never_brands_a_card() {
        // Each of these matches identity::VENDORS and must not match here. A Dymo branded as a
        // printer, or a Lexmark read out of a bare "mx", is the exact class of change the card
        // must not take inside a port.
        check("MX490 series", "");
        check("CX-8250", "");
        check("PIXMA MG3620", "");
        check("workcentre 7855", "");
        check("eCosys M3655", "");
        check("Zebra ZPL label stock", "");
        check("Dymo LabelWriter 450", "");
        // " hp " is padded: a bare contains("hp") would answer HP here.
        check("hpxyz device", "");
    }
}
