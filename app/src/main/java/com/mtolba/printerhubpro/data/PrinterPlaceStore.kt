package com.mtolba.printerhubpro.data

import java.io.File

/** Where one printer stands, as the user set it from this device's location (spec 50.26-50.31). */
data class PrinterPlace(
    val printerId: String,
    val lat: Double,
    val lon: Double,
    /** The user's own name for the spot ("المكتب", "الطابق الثاني"); null when they gave none. */
    val label: String? = null
)

/**
 * Spec 50.27: the place saved for each printer, so a distance can be shown later without asking for
 * the location again.
 *
 * One tab-separated line per printer, rewritten whole on every change: the file holds one entry per
 * saved printer, so it stays small, and a rewrite cannot leave half an entry behind the way an
 * append-and-truncate would. Nothing here is inferred - a place exists because the user set one - and
 * a coordinate outside the valid range is dropped rather than stored as if it were a place.
 */
class PrinterPlaceStore(private val file: File) {

    fun all(): Map<String, PrinterPlace> {
        if (!file.exists()) return emptyMap()
        val out = LinkedHashMap<String, PrinterPlace>()
        runCatching { file.readLines() }.getOrDefault(emptyList()).forEach { line ->
            val place = parse(line) ?: return@forEach
            out[place.printerId] = place
        }
        return out
    }

    fun get(printerId: String): PrinterPlace? = all()[printerId]

    /** Saves or replaces the place for one printer. Returns false when the coordinates are not a place. */
    fun put(place: PrinterPlace): Boolean {
        if (!valid(place.lat, place.lon)) return false
        val entries = all().toMutableMap()
        entries[place.printerId] = place.copy(label = place.label?.trim()?.takeIf { it.isNotEmpty() })
        return write(entries.values)
    }

    fun clear(printerId: String): Boolean {
        val entries = all().toMutableMap()
        if (entries.remove(printerId) == null) return false
        return write(entries.values)
    }

    private fun write(places: Collection<PrinterPlace>): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val body = places.joinToString("") { encode(it) + "\n" }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(body)
        if (!tmp.renameTo(file)) {
            file.writeText(body)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    private fun encode(p: PrinterPlace): String = listOf(
        clean(p.printerId),
        p.lat.toString(),
        p.lon.toString(),
        p.label?.let { clean(it) } ?: "-"
    ).joinToString("\t")

    private fun parse(line: String): PrinterPlace? {
        if (line.isBlank()) return null
        val f = line.split("\t")
        if (f.size < 4) return null
        val lat = f[1].toDoubleOrNull() ?: return null
        val lon = f[2].toDoubleOrNull() ?: return null
        if (!valid(lat, lon)) return null
        return PrinterPlace(f[0], lat, lon, f[3].takeIf { it != "-" })
    }

    private fun valid(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0

    private fun clean(value: String): String = value.replace('\t', ' ').replace('\n', ' ')
}
