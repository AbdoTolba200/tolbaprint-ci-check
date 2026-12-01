package com.mtolba.printerhubpro.brain

import org.junit.Assert.assertEquals
import org.junit.Test

class FileKindReaderTest {
    @Test fun submittedFileFormatFromTheName() {
        assertEquals(FileFormat.PDF, FileKindReader.formatOf("report.pdf", "application/octet-stream"))
        assertEquals(FileFormat.PDF, FileKindReader.formatOf("Report.PDF", null))
        assertEquals(FileFormat.IMAGE, FileKindReader.formatOf("photo.JPG", null))
        assertEquals(FileFormat.IMAGE, FileKindReader.formatOf("scan.heic", null))
        assertEquals(FileFormat.XLSX, FileKindReader.formatOf("sheet.xlsx", null))
        assertEquals(FileFormat.PPTX, FileKindReader.formatOf("deck.pptx", null))
        assertEquals(FileFormat.DOCX, FileKindReader.formatOf("letter.docx", null))
        assertEquals(FileFormat.TEXT, FileKindReader.formatOf("notes.txt", null))
    }

    @Test fun mimeTypeIsTheFallback() {
        assertEquals(FileFormat.PDF, FileKindReader.formatOf(null, "application/pdf"))
        assertEquals(FileFormat.PDF, FileKindReader.formatOf("scan", "application/pdf"))
        assertEquals(FileFormat.IMAGE, FileKindReader.formatOf("scan", "image/jpeg"))
        assertEquals(FileFormat.XLSX, FileKindReader.formatOf(null, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertEquals(FileFormat.PPTX, FileKindReader.formatOf(null, "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertEquals(FileFormat.DOCX, FileKindReader.formatOf(null, "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals(FileFormat.OTHER, FileKindReader.formatOf(null, "application/octet-stream"))
        assertEquals(FileFormat.OTHER, FileKindReader.formatOf(null, null))
    }

    @Test fun theAppsShortHintStillReadsTheSameWay() {
        // These are the values the suggestion path already received before this reader existed.
        assertEquals(FileFormat.PDF, FileKindReader.formatOfToken("pdf"))
        assertEquals(FileFormat.IMAGE, FileKindReader.formatOfToken("jpg"))
        assertEquals(FileFormat.IMAGE, FileKindReader.formatOfToken("image/jpeg"))
        assertEquals(FileFormat.DOCX, FileKindReader.formatOfToken("docx"))
        assertEquals(FileFormat.DOCX, FileKindReader.formatOfToken("msword"))
        assertEquals(FileFormat.DOCX, FileKindReader.formatOfToken("vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals(FileFormat.XLSX, FileKindReader.formatOfToken("xlsx"))
        assertEquals(FileFormat.XLSX, FileKindReader.formatOfToken("vnd.ms-excel"))
        assertEquals(FileFormat.PPTX, FileKindReader.formatOfToken("pptx"))
        assertEquals(FileFormat.PPTX, FileKindReader.formatOfToken("vnd.ms-powerpoint"))
        assertEquals(FileFormat.TEXT, FileKindReader.formatOfToken("txt"))
        assertEquals(FileFormat.TEXT, FileKindReader.formatOfToken("plain"))
        assertEquals(FileFormat.TEXT, FileKindReader.formatOfToken("text/plain"))
        assertEquals(FileFormat.OTHER, FileKindReader.formatOfToken("../x y"))
        assertEquals(FileFormat.OTHER, FileKindReader.formatOfToken(""))
        assertEquals(FileFormat.OTHER, FileKindReader.formatOfToken(null))
    }

    @Test fun extensionOnly() {
        assertEquals("pdf", FileKindReader.extensionOf("a.b/report.PDF"))
        assertEquals("pdf", FileKindReader.extensionOf("C:\\scans\\report.pdf"))
        assertEquals("", FileKindReader.extensionOf("noext"))
        assertEquals("", FileKindReader.extensionOf(".hidden"))
        assertEquals("", FileKindReader.extensionOf("trailing."))
        assertEquals("", FileKindReader.extensionOf(null))
    }

    @Test fun kindComesFromTheFormat() {
        assertEquals(DocKind.PHOTO, RulesProvider.kindOf(FileKindReader.formatOf("photo.jpg", null)))
        assertEquals(DocKind.TEXT_DOCUMENT, RulesProvider.kindOf(FileKindReader.formatOf("report.pdf", null)))
        assertEquals(DocKind.SPREADSHEET, RulesProvider.kindOf(FileKindReader.formatOf("sheet.xlsx", null)))
        assertEquals(DocKind.SLIDES, RulesProvider.kindOf(FileKindReader.formatOf("deck.pptx", null)))
        assertEquals(DocKind.OTHER, RulesProvider.kindOf(FileKindReader.formatOf("blob", "application/octet-stream")))
    }
}
