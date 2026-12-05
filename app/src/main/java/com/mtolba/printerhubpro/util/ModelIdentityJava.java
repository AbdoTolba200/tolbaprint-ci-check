package com.mtolba.printerhubpro.util;

import java.util.Locale;

public final class ModelIdentityJava {
    private ModelIdentityJava() {}

    public static String normalizeIdentity(String raw) {
        if (raw == null) return "";
        String value = raw.toLowerCase(Locale.US);
        value = value.replace('\n', ' ').replace('\r', ' ');
        value = value.replaceAll("[^a-z0-9\\-_/\\.\\s]", " ");
        value = value.replaceAll("\\s+", " ").trim();
        return value;
    }

    public static int confidenceScore(String normalizedIdentity) {
        if (normalizedIdentity == null || normalizedIdentity.isBlank()) return 0;
        String t = normalizedIdentity;
        int score = 0;
        if (containsAny(t, "printer", "laserjet", "officejet", "deskjet", "mfc-", "hl-")) score += 35;
        if (containsAny(t, "ipp", "pcl", "postscript", "duplex", "tray")) score += 25;
        if (containsAny(t, "hp", "brother", "canon", "epson", "xerox", "ricoh")) score += 20;
        if (containsAny(t, "snmp", "mdns", "bonjour", "network")) score += 20;
        return Math.max(0, Math.min(100, score));
    }

    public static String detectVendor(String normalizedIdentity) {
        if (normalizedIdentity == null) return "";
        String t = normalizedIdentity;
        if (hasToken(t, "hp") || hasToken(t, "laserjet") || hasToken(t, "officejet")) return "HP";
        if (hasToken(t, "brother") || hasToken(t, "mfc-") || hasToken(t, "hl-")) return "Brother";
        if (hasToken(t, "canon") || hasToken(t, "imagerunner")) return "Canon";
        if (hasToken(t, "epson") || hasToken(t, "ecotank")) return "Epson";
        if (hasToken(t, "xerox")) return "Xerox";
        if (hasToken(t, "ricoh")) return "Ricoh";
        return "";
    }

    public static String detectModelFamily(String normalizedIdentity) {
        if (normalizedIdentity == null) return "generic_network";
        String t = normalizedIdentity;
        if (hasToken(t, "laserjet") || hasToken(t, "officejet")) return "hp_office";
        if (hasToken(t, "brother") || hasToken(t, "mfc-") || hasToken(t, "hl-")) return "brother_office";
        if (hasToken(t, "imagerunner") || hasToken(t, "ir-adv")) return "canon_enterprise";
        if (hasToken(t, "canon") || hasToken(t, "pixma")) return "canon_photo";
        if (hasToken(t, "epson") || hasToken(t, "ecotank")) return "epson_ink";
        if (hasToken(t, "xerox") || hasToken(t, "workcentre") || hasToken(t, "phaser")) return "xerox_workcentre";
        if (hasToken(t, "ricoh") || hasToken(t, "mp c") || hasToken(t, "sp ")) return "ricoh_mp";
        if (hasToken(t, "kyocera") || hasToken(t, "ecosys")) return "kyocera_ecosys";
        if (hasToken(t, "lexmark") || hasToken(t, " ms") || hasToken(t, " cx")) return "lexmark_ms_cx";
        if (hasToken(t, "zebra") || hasToken(t, "dymo") || hasToken(t, "labelwriter") || hasToken(t, "label")) return "label_printer";
        if (hasToken(t, "samsung") || hasToken(t, "ml-") || hasToken(t, "scx-")) return "samsung_legacy";
        return "generic_network";
    }

    private static boolean containsAny(String source, String... tokens) {
        for (String token : tokens) {
            if (source.contains(token)) return true;
        }
        return false;
    }

    /**
     * A token hit has to start and end at a word edge, so a category word cannot
     * fire inside an unrelated word: "label" no longer matches inside
     * "supportsLabels" or "labelled". A plain plural ("labels" for "label") is
     * still a hit. A token that itself starts or ends with a non-word character
     * ("mfc-", "sp ") keeps its open side, because that edge is the point of it.
     */
    static boolean hasToken(String source, String token) {
        if (source == null || token == null || token.isEmpty()) return false;
        boolean openStart = !isWordChar(token.charAt(0));
        boolean openEnd = !isWordChar(token.charAt(token.length() - 1));
        int from = 0;
        while (true) {
            int at = source.indexOf(token, from);
            if (at < 0) return false;
            int end = at + token.length();
            boolean startOk = at == 0 || openStart || !isWordChar(source.charAt(at - 1));
            boolean endOk = end >= source.length() || openEnd || !isWordChar(source.charAt(end));
            if (!endOk && end < source.length() && source.charAt(end) == 's') {
                endOk = end + 1 >= source.length() || !isWordChar(source.charAt(end + 1));
            }
            if (startOk && endOk) return true;
            from = at + 1;
        }
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c);
    }
}
