use regex::Regex;
use serde::Serialize;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct IdentityAnalysis {
    pub normalized_identity: String,
    pub vendor: String,
    pub model_family: String,
    pub device_class: String,
    pub confidence_score: i32,
    pub is_legacy: bool,
    pub is_virtual: bool,
    pub alias_hits: Vec<String>,
    pub reasons: Vec<String>,
}

const VENDORS: [(&str, &[&str]); 14] = [
    (
        "HP",
        &[
            "hp",
            "hewlett packard",
            "laserjet",
            "officejet",
            "deskjet",
            "envy",
        ],
    ),
    ("Brother", &["brother", "mfc-", "hl-", "dcp-"]),
    ("Canon", &["canon", "pixma", "imagerunner", "ir-adv", "lbp"]),
    ("Epson", &["epson", "ecotank", "workforce"]),
    ("Xerox", &["xerox", "workcentre", "phaser", "versalink"]),
    ("Ricoh", &["ricoh", "mp c", "sp ", "aficio"]),
    ("Kyocera", &["kyocera", "ecosys", "taskalfa"]),
    ("Lexmark", &["lexmark", "ms", "cx", "mx"]),
    ("Zebra", &["zebra", "zpl", "zd", "zt", "gx"]),
    ("Dymo", &["dymo", "labelwriter"]),
    ("TSC", &["tsc", "te200", "tpp"]),
    ("Bixolon", &["bixolon", "srp", "spp"]),
    ("Star", &["star micronics", "tsp", "mcp"]),
    ("Samsung", &["samsung", "ml-", "scx-", "sl-"]),
];

const FAMILY_RULES: [(&str, &[&str]); 16] = [
    (
        "label_printer",
        &["label", "labelwriter", "zebra", "zpl", "dymo", "tsc"],
    ),
    (
        "thermal_receipt",
        &[
            "receipt", "esc/pos", "escpos", "thermal", "58mm", "80mm", "srp", "tsp",
        ],
    ),
    (
        "mfp",
        &[
            "multifunction",
            "mfp",
            "all-in-one",
            "imagerunner",
            "workcentre",
        ],
    ),
    ("dot_matrix", &["dot matrix", "lq-", "fx-"]),
    (
        "office_laser",
        &["laserjet", "phaser", "ecosys", "mono laser", "color laser"],
    ),
    (
        "office_ink",
        &["officejet", "ecotank", "inktank", "inkjet", "workforce"],
    ),
    (
        "mobile_printer",
        &[
            "airprint",
            "mopria",
            "virtual",
            "pdf",
            "cloud print",
            "mobile",
        ],
    ),
    (
        "legacy_printer",
        &[
            "pcl5",
            "postscript level 2",
            "parallel",
            "legacy",
            "old printer",
        ],
    ),
    ("hp_office", &["laserjet", "officejet", "deskjet"]),
    ("brother_office", &["brother", "mfc-", "hl-"]),
    ("canon_enterprise", &["imagerunner", "ir-adv"]),
    ("canon_photo", &["canon", "pixma"]),
    ("epson_ink", &["epson", "ecotank"]),
    ("xerox_workcentre", &["xerox", "workcentre", "phaser"]),
    ("ricoh_mp", &["ricoh", "mp c", "aficio"]),
    ("samsung_legacy", &["samsung", "ml-", "scx-"]),
];

pub fn normalize_identity(raw: &str) -> String {
    let lower = raw.to_lowercase().replace('\n', " ").replace('\r', " ");
    let regex = Regex::new(r"[^a-z0-9\-_/\.\s]").unwrap();
    let cleaned = regex.replace_all(&lower, " ");
    let multi = Regex::new(r"\s+").unwrap();
    multi.replace_all(&cleaned, " ").trim().to_string()
}

pub fn detect_vendor(normalized: &str) -> String {
    if normalized.trim().is_empty() {
        return String::new();
    }
    for (vendor, tokens) in VENDORS {
        if tokens.iter().any(|token| token_hit(normalized, token)) {
            return vendor.to_string();
        }
    }
    String::new()
}

pub fn detect_model_family(normalized: &str) -> String {
    if normalized.trim().is_empty() {
        return "generic_network".to_string();
    }
    for (family, tokens) in FAMILY_RULES {
        if tokens.iter().any(|token| token_hit(normalized, token)) {
            return family.to_string();
        }
    }
    "generic_network".to_string()
}

/// A token hit has to start and end at a word edge, so a category word cannot
/// fire inside an unrelated word: "label" no longer matches inside
/// "supportslabels" or "labelled". A plain plural ("labels" for "label") is
/// still a hit. A token that itself starts or ends with a non-word character
/// ("mfc-", "sp ") keeps that side open, because that edge is what it means.
pub fn token_hit(source: &str, token: &str) -> bool {
    if source.is_empty() || token.is_empty() {
        return false;
    }
    let open_start = !token.chars().next().map(is_word_char).unwrap_or(true);
    let open_end = !token.chars().last().map(is_word_char).unwrap_or(true);
    let mut from = 0usize;
    while let Some(offset) = source[from..].find(token) {
        let at = from + offset;
        let end = at + token.len();
        let start_ok = at == 0
            || open_start
            || source[..at]
                .chars()
                .next_back()
                .map(|prev| !is_word_char(prev))
                .unwrap_or(true);
        let mut end_ok = end >= source.len()
            || open_end
            || source[end..]
                .chars()
                .next()
                .map(|next| !is_word_char(next))
                .unwrap_or(true);
        if !end_ok {
            // A plain plural is the same word: "labels" still means label.
            let rest = &source[end..];
            if rest.starts_with('s') {
                end_ok = rest.len() == 1
                    || rest[1..]
                        .chars()
                        .next()
                        .map(|next| !is_word_char(next))
                        .unwrap_or(true);
            }
        }
        if start_ok && end_ok {
            return true;
        }
        from = at + 1;
    }
    false
}

fn is_word_char(c: char) -> bool {
    c.is_ascii_alphanumeric()
}

pub fn detect_device_class(normalized: &str, family: &str) -> String {
    if family == "label_printer" || family == "thermal_receipt" {
        return "LabelOrThermal".to_string();
    }
    if family == "mfp" {
        return "Multifunction".to_string();
    }
    if family == "mobile_printer" {
        return "VirtualOrMobile".to_string();
    }
    if family == "dot_matrix" || family == "legacy_printer" || family == "samsung_legacy" {
        return "Legacy".to_string();
    }
    if normalized.contains("scanner") && normalized.contains("printer") {
        return "Multifunction".to_string();
    }
    if normalized.contains("printer") {
        return "Printer".to_string();
    }
    "Unknown".to_string()
}

pub fn confidence_score(normalized: &str) -> i32 {
    if normalized.trim().is_empty() {
        return 0;
    }
    let mut score = 0;

    if contains_any(
        normalized,
        &[
            "printer",
            "laserjet",
            "officejet",
            "mfc-",
            "ipp",
            "pcl",
            "postscript",
        ],
    ) {
        score += 35;
    }
    if contains_any(
        normalized,
        &[
            "_ipp._tcp",
            "_printer._tcp",
            "mdns",
            "bonjour",
            "snmp",
            "pjl",
        ],
    ) {
        score += 25;
    }
    if !detect_vendor(normalized).is_empty() {
        score += 25;
    }
    if contains_any(
        normalized,
        &[
            "tray",
            "duplex",
            "media",
            "print-color-mode",
            "copies-supported",
        ],
    ) {
        score += 15;
    }

    score.clamp(0, 100)
}

pub fn analyze_identity(raw: &str) -> IdentityAnalysis {
    let normalized = normalize_identity(raw);
    let vendor = detect_vendor(&normalized);
    let family = detect_model_family(&normalized);
    let device_class = detect_device_class(&normalized, &family);
    let score = confidence_score(&normalized);

    let is_legacy = contains_any(
        &normalized,
        &[
            "legacy",
            "dot matrix",
            "parallel",
            "pcl5",
            "postscript level 2",
            "lq-",
            "fx-",
            "samsung ml-",
            "scx-",
        ],
    ) || family == "legacy_printer"
        || family == "samsung_legacy";

    let is_virtual = contains_any(
        &normalized,
        &[
            "virtual",
            "pdf",
            "cloud print",
            "mopria",
            "airprint",
            "android print",
            "mobile",
        ],
    ) || family == "mobile_printer";

    let mut alias_hits = Vec::new();
    for (_, tokens) in VENDORS {
        for token in tokens {
            if normalized.contains(token) {
                alias_hits.push((*token).to_string());
            }
        }
    }
    alias_hits.sort();
    alias_hits.dedup();

    let mut reasons = Vec::new();
    if !vendor.is_empty() {
        reasons.push(format!("Vendor match: {}", vendor));
    } else {
        reasons.push("Vendor unknown; keeping classification safe".to_string());
    }
    reasons.push(format!("Family: {}", family));
    reasons.push(format!("Class: {}", device_class));
    reasons.push(format!("Confidence score: {}", score));
    if is_legacy {
        reasons.push("Legacy hint detected".to_string());
    }
    if is_virtual {
        reasons.push("Virtual/mobile hint detected".to_string());
    }

    IdentityAnalysis {
        normalized_identity: normalized,
        vendor,
        model_family: family,
        device_class,
        confidence_score: score,
        is_legacy,
        is_virtual,
        alias_hits,
        reasons,
    }
}

#[cfg(test)]
mod token_tests {
    use super::*;

    #[test]
    fn a_category_word_inside_another_word_does_not_claim_the_category() {
        // The shape that mislabelled a modern A4 toner device: an app-side
        // capability key ("supportsLabels"), never a word the device used.
        let analysis = analyze_identity(
            "tolbasim-ipp tolbasim ipp printer supportslabels false media-a4 media-letter",
        );
        assert_ne!(analysis.model_family, "label_printer");
        assert_eq!(analysis.device_class, "Printer");
    }

    #[test]
    fn real_label_devices_still_match() {
        assert_eq!(
            detect_model_family(&normalize_identity("DYMO LabelWriter 450")),
            "label_printer"
        );
        assert_eq!(
            detect_model_family(&normalize_identity("Zebra ZT411 ZPL")),
            "label_printer"
        );
        assert_eq!(
            detect_model_family(&normalize_identity("labels only")),
            "label_printer"
        );
    }

    #[test]
    fn an_office_device_is_not_a_label_printer() {
        let analysis =
            analyze_identity("tolbasim ipp printer iso_a4_210x297mm na_letter 24 ipm toner");
        assert_ne!(analysis.model_family, "label_printer");
        assert_ne!(analysis.device_class, "LabelOrThermal");
    }

    #[test]
    fn tokens_do_not_fire_inside_unrelated_words() {
        assert!(!token_hit("supportslabels", "label"));
        assert!(!token_hit("labelled", "label"));
        assert!(!token_hit("xhp400", "hp"));
        assert!(token_hit("label", "label"));
        assert!(token_hit("labels", "label"));
        assert!(token_hit("mfc-9340cdw", "mfc-"));
        assert!(token_hit("hp laserjet 400", "hp"));
    }
}
fn contains_any(source: &str, words: &[&str]) -> bool {
    words.iter().any(|w| source.contains(w))
}
