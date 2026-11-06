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
        if (t.contains("hp") || t.contains("laserjet") || t.contains("officejet")) return "HP";
        if (t.contains("brother") || t.contains("mfc-") || t.contains("hl-")) return "Brother";
        if (t.contains("canon") || t.contains("imagerunner")) return "Canon";
        if (t.contains("epson") || t.contains("ecotank")) return "Epson";
        if (t.contains("xerox")) return "Xerox";
        if (t.contains("ricoh")) return "Ricoh";
        return "";
    }

    public static String detectModelFamily(String normalizedIdentity) {
        if (normalizedIdentity == null) return "generic_network";
        String t = normalizedIdentity;
        if (t.contains("laserjet") || t.contains("officejet")) return "hp_office";
        if (t.contains("brother") || t.contains("mfc-") || t.contains("hl-")) return "brother_office";
        if (t.contains("imagerunner") || t.contains("ir-adv")) return "canon_enterprise";
        if (t.contains("canon") || t.contains("pixma")) return "canon_photo";
        if (t.contains("epson") || t.contains("ecotank")) return "epson_ink";
        if (t.contains("xerox") || t.contains("workcentre") || t.contains("phaser")) return "xerox_workcentre";
        if (t.contains("ricoh") || t.contains("mp c") || t.contains("sp ")) return "ricoh_mp";
        if (t.contains("kyocera") || t.contains("ecosys")) return "kyocera_ecosys";
        if (t.contains("lexmark") || t.contains(" ms") || t.contains(" cx")) return "lexmark_ms_cx";
        if (t.contains("zebra") || t.contains("dymo") || t.contains("labelwriter") || t.contains("label")) return "label_printer";
        if (t.contains("samsung") || t.contains("ml-") || t.contains("scx-")) return "samsung_legacy";
        return "generic_network";
    }

    private static boolean containsAny(String source, String... tokens) {
        for (String token : tokens) {
            if (source.contains(token)) return true;
        }
        return false;
    }
}
