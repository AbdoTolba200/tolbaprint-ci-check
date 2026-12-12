package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.printing.PptxSlideMedia

/**
 * Row 8.37.m: the bytes behind each picture a slide draws, keyed the way the geometry model names them.
 *
 * [SlideGeometry] understands a picture shape and keeps its box and its relationship id, and it says plainly
 * that resolving that id to bytes out of the zip is not its job. [PptxSlideMedia] reads the zip and hands back
 * every picture a slide references, in the order its relationships list them. Neither of them can put a picture
 * in a box on its own: the geometry knows where, the media knows what, and the relationship id is the only key
 * that says which is which. This is that join, in one place, so the renderer does not parse the zip a second
 * time and so nothing has to guess by order - a slide with two pictures would swap them.
 *
 * The map is slide number -> relationship id -> bytes, and a picture the deck no longer holds is present with
 * null bytes rather than absent, so a caller can tell "this slide names a picture the file does not carry" from
 * "this slide names no picture at all".
 */
object SlidePictures {

    fun bySlide(deckBytes: ByteArray): Map<Int, Map<String, ByteArray?>> {
        val out = HashMap<Int, Map<String, ByteArray?>>()
        for (slide in PptxSlideMedia.read(deckBytes).slides) {
            val pictures = HashMap<String, ByteArray?>()
            for (picture in slide.pictures) {
                val relId = picture.relId?.takeIf { it.isNotBlank() } ?: continue
                pictures[relId] = picture.bytes
            }
            if (pictures.isNotEmpty()) out[slide.slideNumber] = pictures
        }
        return out
    }
}
