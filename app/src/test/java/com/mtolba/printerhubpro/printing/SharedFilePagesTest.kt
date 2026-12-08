package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 50.34: the page answer the share card gets at intake.
 *
 * Routing and the three answers are pure, so they are tested here without a device. What this does
 * NOT prove: that a real PDF's pageCount matches what the user sees, and that the card renders the
 * answer - printer-sim run 43 and the card's own widget tests cover those.
 */
class SharedFilePagesTest {
    @Test fun `a pdf is routed to the pdf read whatever the mime says`() {
        assertEquals(SharedFilePages.Route.PDF, SharedFilePages.route("a.pdf", ""))
        assertEquals(SharedFilePages.Route.PDF, SharedFilePages.route("A.PDF", "application/octet-stream"))
        assertEquals(SharedFilePages.Route.PDF, SharedFilePages.route("", "application/pdf"))
    }

    @Test fun `an image is one page`() {
        assertEquals(SharedFilePages.Route.IMAGE, SharedFilePages.route("photo.png", ""))
        assertEquals(SharedFilePages.Route.IMAGE, SharedFilePages.route("photo.HEIC", ""))
        assertEquals(SharedFilePages.Route.IMAGE, SharedFilePages.route("", "image/jpeg"))
    }

    @Test fun `a format whose count needs layout is not counted at intake`() {
        assertEquals(SharedFilePages.Route.LAYOUT, SharedFilePages.route("report.docx", ""))
        assertEquals(SharedFilePages.Route.LAYOUT, SharedFilePages.route("notes.txt", "text/plain"))
    }

    @Test fun `zero pages is unreadable, never a count of zero`() {
        assertEquals(SharedFilePages.STATUS_COUNTED, SharedFilePages.PageCount.counted(3).status)
        assertEquals(3, SharedFilePages.PageCount.counted(3).count)
        assertEquals(SharedFilePages.STATUS_UNREADABLE, SharedFilePages.PageCount.counted(0).status)
        assertNull(SharedFilePages.PageCount.counted(0).count)
    }

    @Test fun `a deferred answer carries no number`() {
        val d = SharedFilePages.PageCount.deferred("layout")
        assertEquals(SharedFilePages.STATUS_DEFERRED, d.status)
        assertNull(d.count)
    }
}
