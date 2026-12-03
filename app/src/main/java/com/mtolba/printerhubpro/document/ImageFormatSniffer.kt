package com.mtolba.printerhubpro.document

enum class SniffedImage { JPEG, PNG, WEBP, HEIC }

/** Spec 8.14: the format comes from the bytes, not from the file name or the mime type the sender claimed. */
object ImageFormatSniffer {
    fun sniff(head: ByteArray): SniffedImage? {
        fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
        if (at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF) return SniffedImage.JPEG
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return SniffedImage.PNG
        if (head.size >= 12 && String(head, 0, 4, Charsets.ISO_8859_1) == "RIFF" &&
            String(head, 8, 4, Charsets.ISO_8859_1) == "WEBP"
        ) return SniffedImage.WEBP
        if (head.size >= 12 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp") {
            val brand = String(head, 8, 4, Charsets.ISO_8859_1)
            if (brand in setOf("heic", "heix", "hevc", "mif1", "heif")) return SniffedImage.HEIC
        }
        return null
    }
}
