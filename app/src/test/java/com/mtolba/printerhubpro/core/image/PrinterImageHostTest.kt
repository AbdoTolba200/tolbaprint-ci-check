package com.mtolba.printerhubpro.core.image

import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 46.4's host half. Every test here is a refusal or a tie, because the whole point of the component is that a
 * photograph of a different model never reaches the frame and a cached photo never needs a network.
 */
class PrinterImageHostTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val vendor = "Canon"
    private val model = "i-SENSYS MF743Cdw"
    private val domain = "canon.com"

    private fun store(cap: Long = 20L * 1024L * 1024L) = PrinterImageStore(tmp.newFolder(), cap)

    private fun png(w: Int, h: Int, fill: Int = 512): ByteArray {
        val bytes = ByteArray(maxOf(24, fill))
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(bytes)
        bytes[12] = 'I'.code.toByte(); bytes[13] = 'H'.code.toByte(); bytes[14] = 'D'.code.toByte(); bytes[15] = 'R'.code.toByte()
        bytes[16] = (w shr 24).toByte(); bytes[17] = (w shr 16).toByte(); bytes[18] = (w shr 8).toByte(); bytes[19] = w.toByte()
        bytes[20] = (h shr 24).toByte(); bytes[21] = (h shr 16).toByte(); bytes[22] = (h shr 8).toByte(); bytes[23] = h.toByte()
        return bytes
    }

    private fun jpeg(w: Int, h: Int, fill: Int = 512): ByteArray {
        val bytes = ByteArray(maxOf(20, fill))
        bytes[0] = 0xFF.toByte(); bytes[1] = 0xD8.toByte()
        bytes[2] = 0xFF.toByte(); bytes[3] = 0xC0.toByte()
        bytes[4] = 0x00; bytes[5] = 0x11
        bytes[6] = 0x08
        bytes[7] = (h shr 8).toByte(); bytes[8] = h.toByte()
        bytes[9] = (w shr 8).toByte(); bytes[10] = w.toByte()
        return bytes
    }

    private fun webp(w: Int, h: Int, fill: Int = 512): ByteArray {
        val bytes = ByteArray(maxOf(30, fill))
        "RIFF".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        "WEBP".toByteArray(Charsets.US_ASCII).copyInto(bytes, 8)
        "VP8 ".toByteArray(Charsets.US_ASCII).copyInto(bytes, 12)
        bytes[23] = 0x9D.toByte(); bytes[24] = 0x01; bytes[25] = 0x2A
        bytes[26] = (w and 0xFF).toByte(); bytes[27] = ((w shr 8) and 0x3F).toByte()
        bytes[28] = (h and 0xFF).toByte(); bytes[29] = ((h shr 8) and 0x3F).toByte()
        return bytes
    }

    private fun entry(bytes: ByteArray, mime: String = "image/png", checkedAt: String = "2026-12-01T00:00:00Z", key: String? = null) =
        PrinterImageEntry(
            modelKey = key ?: PrinterImageRules.modelKey(vendor, model),
            bytes = bytes,
            mimeType = mime,
            sourceUrl = "https://www.canon.com/mf743cdw",
            sourceTitle = "i-SENSYS MF743Cdw",
            tiedBy = "MF743Cdw",
            licence = "CC BY-SA 4.0",
            checkedAt = checkedAt,
            lastUsedAt = 1L
        )

    private class RecordingFetch(private val result: (() -> PrinterImageFetchResult)?) : PrinterImageFetch {
        var calls = 0
        override fun get(url: String, vendorDomain: String): PrinterImageFetchResult {
            calls++
            return result?.invoke() ?: throw IllegalStateException("no network allowed in this test")
        }
    }

    private fun curated(
        pageUrl: String = "https://www.canon.com/mf743cdw",
        vendorDomain: String = domain,
        licence: String = "CC BY-SA 4.0"
    ) = object : PrinterImageCuratedSource {
        override fun candidateFor(vendor: String, model: String, familyKey: String) =
            PrinterImageCandidate(pageUrl, vendorDomain, licence)
    }

    private fun request(allowNetwork: Boolean) = PrinterImageRequest("p1", vendor, model, "laser-office", allowNetwork)

    private fun page(text: String, title: String = "Canon i-SENSYS MF743Cdw") =
        PrinterImageFetchResult("https://www.canon.com/mf743cdw", "image/png", png(1200, 900), text, title)

    // --- the cache comes first, and no network with it ---------------------------------------------------------

    @Test
    fun aCachedPhotoAnswersWithNoSocket() {
        val store = store()
        store.write(entry(png(1200, 900)))
        val fetch = RecordingFetch(null)
        val answer = PrinterImageResolver(store, fetch = fetch).resolve(request(allowNetwork = false))
        assertEquals("photo", answer.status)
        assertEquals(0, fetch.calls)
        assertNotNull(answer.imagePath)
        assertEquals("MF743Cdw", answer.tiedBy)
        assertTrue(File(answer.imagePath!!).isFile)
    }

    @Test
    fun aCacheMissWithNetworkOffIsNoneAndOpensNothing() {
        val fetch = RecordingFetch(null)
        val answer = PrinterImageResolver(store(), fetch = fetch).resolve(request(allowNetwork = false))
        assertEquals("none", answer.status)
        assertNull(answer.imagePath)
        assertEquals(0, fetch.calls)
    }

    @Test
    fun anEntryMissingItsVerificationDateIsDroppedWhenRead() {
        val store = store()
        store.write(entry(png(1200, 900), checkedAt = ""))
        assertNull(store.read(PrinterImageRules.modelKey(vendor, model)))
        val answer = PrinterImageResolver(store, fetch = RecordingFetch(null)).resolve(request(allowNetwork = false))
        assertEquals("none", answer.status)
    }

    @Test
    fun anEntryOlderThanThirtyDaysIsFlaggedStaleButStillShown() {
        val store = store()
        store.write(entry(png(1200, 900), checkedAt = "2026-10-01T00:00:00Z"))
        val answer = PrinterImageResolver(store, now = { java.time.Instant.parse("2026-12-09T00:00:00Z").toEpochMilli() })
            .resolve(request(allowNetwork = false))
        assertEquals("photo", answer.status)
        assertTrue(answer.stale)
    }

    @Test
    fun aFailedRefreshLeavesTheCachedPhotoExactlyAsItWas() {
        val store = store()
        val before = png(1200, 900)
        store.write(entry(before, checkedAt = "2026-10-01T00:00:00Z"))
        val fetch = RecordingFetch { throw java.io.IOException("no route to host") }
        val answer = PrinterImageResolver(store, curatedSource = curated(), fetch = fetch, now = { System.currentTimeMillis() })
            .refresh(request(allowNetwork = true))
        assertEquals("photo", answer.status)
        assertTrue(store.read(PrinterImageRules.modelKey(vendor, model))!!.bytes.contentEquals(before))
    }

    // --- what a candidate has to be ---------------------------------------------------------------------------

    @Test
    fun svgIsRefusedEvenWhenTheServerCallsItAnImage() {
        val bytes = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray()
        assertNull(PrinterImageRules.mimeAccepted("image/svg+xml", bytes))
        assertNull(PrinterImageRules.mimeAccepted("image/png", bytes))
    }

    @Test
    fun avifIsRefused() {
        val bytes = ByteArray(600)
        "ftypavif".toByteArray(Charsets.US_ASCII).copyInto(bytes, 4)
        assertNull(PrinterImageRules.mimeAccepted("image/avif", bytes))
        assertNull(PrinterImageRules.sniffMime(bytes))
    }

    @Test
    fun aContentTypeThatDisagreesWithTheBytesIsRefused() {
        assertNull(PrinterImageRules.mimeAccepted("image/png", jpeg(1200, 900)))
        assertNull(PrinterImageRules.mimeAccepted("image/jpeg", png(1200, 900)))
    }

    @Test
    fun theThreeAcceptedFormatsAreReadForTheirSize() {
        assertEquals(1200 to 900, PrinterImageRules.dimensions(png(1200, 900)))
        assertEquals(1200 to 900, PrinterImageRules.dimensions(jpeg(1200, 900)))
        assertEquals(1200 to 900, PrinterImageRules.dimensions(webp(1200, 900)))
        assertEquals("image/webp", PrinterImageRules.mimeAccepted("image/webp", webp(1200, 900)))
    }

    @Test
    fun anImageUnderFourHundredOnItsShortSideIsRefused() {
        assertFalse(PrinterImageRules.shortSideAtLeast(png(2000, 399)))
        assertTrue(PrinterImageRules.shortSideAtLeast(png(2000, 400)))
    }

    @Test
    fun anOffDomainPageWithoutTheVendorsOwnWordIsRefused() {
        val page = PrinterImageFetchResult("https://cdn.example.net/pic.png", "image/png", png(1200, 900),
            "i-SENSYS MF743Cdw front view", "MF743Cdw")
        val answer = PrinterImageResolver(store(), curatedSource = curated("https://cdn.example.net/pic.png"), fetch = RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals("none", answer.status)
    }

    @Test
    fun aModelNumberThatIsOnlyAPrefixOfThePageTextIsRefused() {
        val page = PrinterImageFetchResult("https://www.canon.com/x", "image/png", png(1200, 900),
            "Canon MF7430Cdw and MF7440", "Canon MF7430Cdw")
        val answer = PrinterImageResolver(store(), curatedSource = curated("https://www.canon.com/x"), fetch = RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals("none", answer.status)
    }

    @Test
    fun aVendorStringThatOnlyAppearsInsideAnotherWordIsRefused() {
        assertNull(PrinterImageRules.tieString("Canonical listing of MF743Cdw", "", "Canon", model, domain, "https://elsewhere.test/p"))
        assertNull(PrinterImageRules.tieString("Canon MF7430Cdw", "", "Canon", model, domain, "https://elsewhere.test/p"))
    }

    @Test
    fun anAcceptedOffDomainPageRecordsBothStringsThatTiedIt() {
        val page = PrinterImageFetchResult("https://cdn.example.net/pic.png", "image/png", png(1200, 900),
            "Canon i-SENSYS MF743Cdw front view", "MF743Cdw")
        val answer = PrinterImageResolver(store(), curatedSource = curated("https://cdn.example.net/pic.png"), fetch = RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals("photo", answer.status)
        assertEquals("MF743Cdw + Canon", answer.tiedBy)
        assertEquals("https://cdn.example.net/pic.png", answer.sourceUrl)
    }

    @Test
    fun aRedirectThatLeavesTheAcceptedDomainIsRefused() {
        val page = PrinterImageFetchResult("https://evil.example.net/pic.png", "image/png", png(1200, 900),
            "Canon i-SENSYS MF743Cdw", "MF743Cdw")
        val answer = PrinterImageResolver(store(), curatedSource = curated(), fetch = RecordingFetch { page }).resolve(request(allowNetwork = true))
        assertEquals("none", answer.status)
    }

    @Test
    fun aPlainHttpUrlIsRefused() {
        assertFalse(PrinterImageRules.urlAllowed("http://www.canon.com/pic.png", domain))
        assertTrue(PrinterImageRules.urlAllowed("https://www.canon.com/pic.png", domain))
    }

    @Test
    fun theDeviceItsOwnServerIsAskedBeforeTheCatalog() {
        val device = object : PrinterImageDeviceSource {
            var asked = 0
            override fun candidateFor(vendor: String, model: String): PrinterImageCandidate? {
                asked++
                return PrinterImageCandidate("https://192.168.1.40/photo.jpg", "")
            }
        }
        val curatedAsked = object : PrinterImageCuratedSource {
            var asked = 0
            override fun candidateFor(vendor: String, model: String, familyKey: String): PrinterImageCandidate? {
                asked++
                return PrinterImageCandidate("https://www.canon.com/mf743cdw", domain)
            }
        }
        val page = PrinterImageFetchResult("https://192.168.1.40/photo.jpg", "image/jpeg", jpeg(1200, 900),
            "Canon i-SENSYS MF743Cdw", "MF743Cdw")
        val answer = PrinterImageResolver(store(), device, curatedAsked, RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals("photo", answer.status)
        assertEquals(1, device.asked)
        assertEquals(0, curatedAsked.asked)
    }

    @Test
    fun aDeviceThatCannotServeFallsThroughToTheCatalogPage() {
        val device = object : PrinterImageDeviceSource {
            override fun candidateFor(vendor: String, model: String): PrinterImageCandidate? = null
        }
        val page = page("Canon i-SENSYS MF743Cdw")
        val answer = PrinterImageResolver(store(), deviceSource = device, curatedSource = curated(), fetch = RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals("photo", answer.status)
        assertEquals("https://www.canon.com/mf743cdw", answer.sourceUrl)
    }

    @Test
    fun anAcceptedPhotoIsWrittenWithItsProvenanceAndReadsBackOffTheDisk() {
        val store = store()
        val page = page("Canon i-SENSYS MF743Cdw")
        val first = PrinterImageResolver(store, curatedSource = curated(), fetch = RecordingFetch { page }).resolve(request(allowNetwork = true))
        assertEquals("photo", first.status)
        val second = PrinterImageResolver(store, fetch = RecordingFetch(null)).resolve(request(allowNetwork = false))
        assertEquals("photo", second.status)
        assertEquals(first.checkedAt, second.checkedAt)
        assertEquals("https://www.canon.com/mf743cdw", second.sourceUrl)
        assertEquals("Canon i-SENSYS MF743Cdw", second.sourceTitle)
    }

    @Test
    fun anOversizedImageIsRefused() {
        val big = png(1200, 900, fill = (5 * 1024 * 1024) + 1)
        val page = PrinterImageFetchResult("https://www.canon.com/mf743cdw", "image/png", big,
            "Canon i-SENSYS MF743Cdw", "MF743Cdw")
        val answer = PrinterImageResolver(store(), curatedSource = curated(), fetch = RecordingFetch { page }).resolve(request(allowNetwork = true))
        assertEquals("none", answer.status)
    }

    @Test
    fun theStorePrunesLeastRecentlyUsedUntilItFitsItsCap() {
        val store = store(cap = 3000)
        store.write(entry(png(1200, 900, 1024), key = "canon|old", checkedAt = "2026-11-01T00:00:00Z").copy(lastUsedAt = 10L))
        store.write(entry(png(1200, 900, 1024), key = "canon|mid", checkedAt = "2026-11-01T00:00:00Z").copy(lastUsedAt = 20L))
        store.write(entry(png(1200, 900, 1024), key = "canon|new", checkedAt = "2026-11-01T00:00:00Z").copy(lastUsedAt = 30L))
        store.prune()
        assertNull(store.read("canon|old"))
        assertNotNull(store.read("canon|new"))
        val total = tmp.root.listFiles()!!.flatMap { it.listFiles()!!.toList() }.sumOf { it.length() }
        assertTrue("store holds $total bytes, cap is 3000", total <= 3000)
    }

    @Test
    fun aStaleEntryIsRefreshedInTheBackgroundAndOnlyOnSuccess() {
        val store = store()
        val old = png(1200, 900)
        store.write(entry(old, checkedAt = "2026-10-01T00:00:00Z"))
        val fresh = jpeg(1600, 1200)
        val page = PrinterImageFetchResult("https://www.canon.com/mf743cdw", "image/jpeg", fresh,
            "Canon i-SENSYS MF743Cdw", "MF743Cdw")
        val inline = Executor { it.run() }
        val resolver = PrinterImageResolver(
            store,
            curatedSource = curated(),
            fetch = RecordingFetch { page },
            background = inline,
            now = { java.time.Instant.parse("2026-12-09T00:00:00Z").toEpochMilli() }
        )
        val answer = resolver.resolve(request(allowNetwork = true))
        assertEquals("photo", answer.status)
        assertTrue("the answer itself is the cached photo", answer.mimeType == "image/png")
        val stored = store.read(PrinterImageRules.modelKey(vendor, model))!!
        assertEquals("image/jpeg", stored.mimeType)
        assertTrue(stored.bytes.contentEquals(fresh))
    }

    // --- an absence is a state with a name, never an empty string ---------------------------------------------

    @Test
    fun `an empty catalogue says it holds nothing for this model`() {
        val empty = object : PrinterImageCuratedSource {
            override fun candidateFor(vendor: String, model: String, familyKey: String) = null
        }
        val answer = PrinterImageResolver(store(), curatedSource = empty, fetch = RecordingFetch(null))
            .resolve(request(allowNetwork = true))
        assertEquals("none", answer.status)
        assertEquals(PrinterImageAnswer.ABSENT_NO_CANDIDATE, answer.absent)
    }

    @Test
    fun `a catalogue that cannot be reached is a different sentence`() {
        val fetch = RecordingFetch { throw java.io.IOException("connect timed out") }
        val answer = PrinterImageResolver(store(), curatedSource = curated(), fetch = fetch)
            .resolve(request(allowNetwork = true))
        assertEquals("none", answer.status)
        assertEquals(PrinterImageAnswer.ABSENT_REFUSED, answer.absent)
    }

    @Test
    fun `an answer found and refused is named as refused`() {
        val page = PrinterImageFetchResult("https://www.canon.com/x", "image/png", png(2000, 399),
            "Canon i-SENSYS MF743Cdw", "MF743Cdw")
        val answer = PrinterImageResolver(store(), curatedSource = curated("https://www.canon.com/x"), fetch = RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals(PrinterImageAnswer.ABSENT_REFUSED, answer.absent)
    }

    @Test
    fun `a cache-only answer that never looked up says so rather than blaming the catalogue`() {
        val answer = PrinterImageResolver(store(), fetch = RecordingFetch(null)).resolve(request(allowNetwork = false))
        assertEquals("none", answer.status)
        assertEquals(PrinterImageAnswer.ABSENT_NOT_LOOKED_UP, answer.absent)
    }

    @Test
    fun `the licence travels with the photo and comes back off the disk`() {
        val store = store()
        val page = page("Canon i-SENSYS MF743Cdw")
        val first = PrinterImageResolver(store, curatedSource = curated(licence = "CC BY 4.0"), fetch = RecordingFetch { page })
            .resolve(request(allowNetwork = true))
        assertEquals("CC BY 4.0", first.licence)
        val second = PrinterImageResolver(store, fetch = RecordingFetch(null)).resolve(request(allowNetwork = false))
        assertEquals("CC BY 4.0", second.licence)
    }
}
