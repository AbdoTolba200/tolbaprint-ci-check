package com.mtolba.printerhubpro.core

import java.util.Locale

/**
 * §51.4 ARP + MAC OUI: the first three bytes of a device's MAC address name its
 * manufacturer. It is the strongest single signal in §51.2's list because it exists even
 * when the device answers no protocol at all.
 *
 * Scope, stated honestly: this is a curated table of printer vendors, not the full IEEE
 * registry (which is ~35k entries and changes every week). An unknown prefix returns an
 * empty vendor instead of a guess, so a device never gets a brand it did not prove. The
 * table is one map, so updating it means adding entries here and nowhere else.
 *
 * Two facts this table keeps straight:
 *  - a locally administered MAC (the 0x02 bit of the first octet) is a randomized or
 *    virtual address, so its prefix names no vendor at all;
 *  - a vendor that makes printers and also makes other things (Samsung, Dell, HP) is
 *    marked as a printer vendor, but §51.27 still keeps its MAC at candidate level on
 *    its own. Only the fingerprint's cross-layer rule can confirm a printer.
 */
object MacOuiTable {

    data class Vendor(val name: String, val isPrinterVendor: Boolean)

    /** Number of prefixes this build knows. Shown in diagnostics so the table's age is visible. */
    val size: Int get() = TABLE.size

    private val TABLE: Map<String, Vendor> = mapOf(
        // --- HP
        "001B63" to Vendor("HP", true),
        "3C5282" to Vendor("HP", true),
        "3CD92B" to Vendor("HP", true),
        "001F29" to Vendor("HP", true),
        // --- Brother
        "008077" to Vendor("Brother", true),
        "0026AB" to Vendor("Brother", true),
        "001BA9" to Vendor("Brother", true),
        // --- Canon
        "001E8F" to Vendor("Canon", true),
        "000085" to Vendor("Canon", true),
        // --- Epson
        "000048" to Vendor("Epson", true),
        // --- Samsung
        "288088" to Vendor("Samsung", true),
        "A47733" to Vendor("Samsung", true),
        "001599" to Vendor("Samsung", true),
        // --- Xerox / Fuji Xerox
        "0000AA" to Vendor("Xerox", true),
        // --- Ricoh
        "000074" to Vendor("Ricoh", true),
        // --- Toshiba
        "000039" to Vendor("Toshiba", true),
        // --- Kyocera
        "0017C8" to Vendor("Kyocera", true),
        // --- Lexmark
        "0021B7" to Vendor("Lexmark", true),
        // --- Konica Minolta
        "00206B" to Vendor("Konica Minolta", true),
        // --- Oki
        "008087" to Vendor("Oki", true),
        // --- Zebra (label printers)
        "00074D" to Vendor("Zebra", true),
        // --- Dell
        "001422" to Vendor("Dell", true),
        // --- Vendors that are known and are not printer vendors. Kept so §51.17 can
        // show a contradiction instead of silently ignoring a conflicting signal.
        "00000C" to Vendor("Cisco", false),
        "00146C" to Vendor("Netgear", false),
        "001D0F" to Vendor("TP-Link", false),
        "B827EB" to Vendor("Raspberry Pi", false),
        "000393" to Vendor("Apple", false),
        "3C22FB" to Vendor("Apple", false)
    )

    /**
     * The first three bytes as six uppercase hex digits, or empty when the input is not a
     * MAC at all. Accepts "00:1b:63:aa:bb:cc", "00-1B-63-AA-BB-CC", "001b63aabbcc" and a
     * bare six-digit prefix.
     */
    fun normalize(mac: String): String {
        val digits = mac.filter { it.isLetterOrDigit() }.uppercase(Locale.US)
        if (digits.length < 6) return ""
        val prefix = digits.take(6)
        return if (prefix.all { it in '0'..'9' || it in 'A'..'F' }) prefix else ""
    }

    /** §51.4: true when the 0x02 bit of the first octet is set (randomized or virtual MAC). */
    fun isLocallyAdministered(mac: String): Boolean {
        val prefix = normalize(mac)
        if (prefix.length < 2) return false
        val firstOctet = prefix.take(2).toIntOrNull(16) ?: return false
        return firstOctet and 0x02 != 0
    }

    /** The vendor for this MAC, or null when the prefix is unknown or randomized. */
    fun lookup(mac: String): Vendor? {
        if (isLocallyAdministered(mac)) return null
        return TABLE[normalize(mac)]
    }

    /** Vendor name, or empty string when nothing is known. Never a guess. */
    fun vendorName(mac: String): String = lookup(mac)?.name.orEmpty()

    /** §51.4/§51.27: the prefix belongs to a company that makes printers. */
    fun isPrinterVendor(mac: String): Boolean = lookup(mac)?.isPrinterVendor == true
}
