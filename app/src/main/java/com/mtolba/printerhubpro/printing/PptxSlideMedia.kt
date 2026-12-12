package com.mtolba.printerhubpro.printing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** One picture a slide carries: the part it came from, its bytes when the deck still holds them, and the
 * relationship id the slide's own shape names it by - the only key that joins a picture to the box it sits in. */
data class SlidePicture(val path: String, val bytes: ByteArray?, val relId: String? = null) {
    // ByteArray in a data class: equals/hashCode by content, so two decks that hold the same picture compare
    // equal and a test can assert on the bytes rather than on identity.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SlidePicture) return false
        return path == other.path && (bytes?.contentEquals(other.bytes) ?: (other.bytes == null))
    }

    override fun hashCode(): Int = 31 * path.hashCode() + (bytes?.contentHashCode() ?: 0)
}

/** One slide in deck order, with the pictures it carries. An empty list means the slide is not a picture. */
data class SlideMedia(val slideNumber: Int, val pictures: List<SlidePicture>)

/**
 * Rows 8.37 / 8.39: what a deck can actually give a preview, read from the pptx itself, offline.
 *
 * The app has no slide renderer, and this does not pretend to be one. What a .pptx does carry is each
 * slide's own embedded pictures (ppt/media, referenced from ppt/slides/_rels/slideN.xml.rels), and for the
 * usual exported deck that picture IS the slide. So:
 *
 *  * [slides] is the deck in slide order, each with the pictures that slide references.
 *  * [previewable] is true only when EVERY slide carries at least one picture. That is the only case where
 *    showing the pictures is showing the deck.
 *  * A deck built from text boxes and shapes references no pictures, so [previewable] is false and the
 *    screen shows its absence sentence instead of a blank page pretending to be a slide. This class never
 *    invents a picture and never renders a slide.
 *
 * 8.39 (several slides on one sheet) composes from [slides] once a sheet exists to compose onto; the
 * ordering and the per-slide pictures are the part that has to be right first.
 *
 * Pure Kotlin over java.util.zip, no Android and no network: the same reader works on a phone with no
 * connection, and the test builds its own deck instead of shipping a binary.
 */
data class DeckMedia(val slides: List<SlideMedia>) {
    val slideCount: Int get() = slides.size
    val slidesWithPictures: Int get() = slides.count { it.pictures.isNotEmpty() }
    val slidesWithoutPictures: Int get() = slides.count { it.pictures.isEmpty() }

    /** Every slide carries a picture: the pictures ARE the deck, so a preview of them is a preview of it. */
    val previewable: Boolean get() = slides.isNotEmpty() && slidesWithoutPictures == 0

    /** A picture a slide references that the deck no longer holds: counted, never silently dropped. */
    val missingPictures: Int get() = slides.sumOf { slide -> slide.pictures.count { it.bytes == null } }

    companion object {
        val EMPTY = DeckMedia(emptyList())
    }
}

object PptxSlideMedia {

    private val SLIDE = Regex("""^ppt/slides/slide(\d+)\.xml$""")
    private val SLIDE_RELS = Regex("""^ppt/slides/_rels/slide(\d+)\.xml\.rels$""")
    private const val MEDIA_PREFIX = "ppt/media/"
    private val RELATIONSHIP = Regex("""<Relationship\b[^>]*>""")
    private val ATTR = Regex("""(\w+)="([^"]*)"""")
    private const val IMAGE_TYPE_SUFFIX = "/image"

    /**
     * The deck's slides in order, or [DeckMedia.EMPTY] when these bytes are not a pptx at all. A file this
     * build cannot read is an empty deck, never an exception: the caller shows its absence sentence.
     */
    fun read(bytes: ByteArray): DeckMedia {
        val media = HashMap<String, ByteArray>()
        val rels = HashMap<Int, String>()
        val slideNumbers = ArrayList<Int>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    when {
                        SLIDE.matches(name) -> slideNumbers += SLIDE.matchEntire(name)!!.groupValues[1].toInt()
                        SLIDE_RELS.matches(name) -> rels[SLIDE_RELS.matchEntire(name)!!.groupValues[1].toInt()] =
                            readText(zip)
                        name.startsWith(MEDIA_PREFIX) && !entry.isDirectory -> media[name] = readBytes(zip)
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (_: Exception) {
            return DeckMedia.EMPTY
        }
        if (slideNumbers.isEmpty()) return DeckMedia.EMPTY
        val slides = slideNumbers.sorted().map { number ->
            SlideMedia(number, picturesOf(rels[number].orEmpty(), media))
        }
        return DeckMedia(slides)
    }

    /** The pictures one slide references, in the order its rels list them. */
    private fun picturesOf(relsXml: String, media: Map<String, ByteArray>): List<SlidePicture> {
        if (relsXml.isBlank()) return emptyList()
        val out = ArrayList<SlidePicture>()
        for (tag in RELATIONSHIP.findAll(relsXml)) {
            val attrs = HashMap<String, String>()
            for (m in ATTR.findAll(tag.value)) attrs[m.groupValues[1]] = m.groupValues[2]
            val type = attrs["Type"].orEmpty()
            if (!type.endsWith(IMAGE_TYPE_SUFFIX)) continue
            val target = attrs["Target"].orEmpty()
            val path = resolve(target)
            if (path.isEmpty()) continue
            out += SlidePicture(path, media[path], attrs["Id"])
        }
        return out
    }

    /** A rels Target is relative to ppt/slides ("../media/image1.png"); normalise it to a zip path. */
    private fun resolve(target: String): String {
        if (target.isBlank()) return ""
        val parts = ArrayDeque<String>()
        for (part in ("ppt/slides/$target").split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun readText(zip: ZipInputStream): String {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var read: Int
        while (zip.read(chunk).also { read = it } != -1) out.write(chunk, 0, read)
        return out.toString("UTF-8")
    }

    private fun readBytes(zip: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var read: Int
        while (zip.read(chunk).also { read = it } != -1) out.write(chunk, 0, read)
        return out.toByteArray()
    }
}
