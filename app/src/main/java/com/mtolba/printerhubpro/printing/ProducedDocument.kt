package com.mtolba.printerhubpro.printing

import java.security.MessageDigest

/** A page size in PDF points (1/72 inch), as the document declares it. */
data class PageSizePt(val widthPt: Double, val heightPt: Double) {

    /**
     * Same size, allowing [tolerancePt] of rounding, and allowing the two sides to be swapped: a page the
     * render turned has its width and height exchanged in the file, and that is a turn, not a different
     * paper. A real size change (A4 to Letter) differs by tens of points and in both dimensions at once.
     */
    fun isSamePaperAs(other: PageSizePt, tolerancePt: Double = 1.0): Boolean {
        val same = kotlin.math.abs(widthPt - other.widthPt) <= tolerancePt &&
            kotlin.math.abs(heightPt - other.heightPt) <= tolerancePt
        val turned = kotlin.math.abs(widthPt - other.heightPt) <= tolerancePt &&
            kotlin.math.abs(heightPt - other.widthPt) <= tolerancePt
        return same || turned
    }
}

/**
 * What a document was, and what the file that came out of it is.
 *
 * The whole point is that [sourcePages] and [pageSizesPt] come from the SOURCE - the page count the reader
 * reports, the sizes the layout asked for - and never from the document object that wrote the file. A
 * writer's own page count is the same fact as the model's, so comparing it to the model proves nothing; the
 * only thing worth comparing it to is the file, read back out of its bytes. That comparison lives in
 * [DocumentIdentity].
 *
 * [bytesSha1] and [bytesLength] are the file as it was produced. They are what makes the second question
 * answerable later: are the bytes now in hand still those bytes? A producer that checks itself immediately
 * will always find them equal, and that is not a defect - it is why the check is worth running again at the
 * last door, on a copy that travelled.
 */
data class ProducedDocument(
    val sourcePages: Int,
    val pageSizesPt: List<PageSizePt>,
    val bytesSha1: String,
    val bytesLength: Long,
) {
    companion object {

        /** The claim for a file just written, with its own digest and length read from the bytes. */
        fun of(
            sourcePages: Int,
            pageSizesPt: List<PageSizePt>,
            produced: ByteArray,
        ): ProducedDocument = ProducedDocument(
            sourcePages = sourcePages,
            pageSizesPt = pageSizesPt,
            bytesSha1 = sha1Hex(produced),
            bytesLength = produced.size.toLong(),
        )

        fun sha1Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
            val out = StringBuilder(digest.size * 2)
            for (byte in digest) out.append("%02x".format(byte.toInt() and 0xFF))
            return out.toString()
        }
    }
}
