package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 34.26: the whole margin path, from what the printer advertised to the bytes of the job options.
 *
 * One case, the one that matters: a printer advertising 4.23 mm and 8.47 mm on every edge, a person
 * choosing 8.47 mm on all four, and the job that results. What this pins is that the number survives
 * every step in hundredths - it is never rounded to 8 or 9 mm on the way - that the paper travels with
 * it in millimetres, and that the two old keys are gone rather than merely unused.
 *
 * Its first run is the CI run: this machine cannot compile Kotlin.
 */
@RunWith(RobolectricTestRunner::class)
class Row34_26MarginPayloadTest {
    /** Resets the engine's rule before and after every test, so a lost finally cannot leak a stub. */
    @get:Rule
    val marginRule = MarginRuleStub()


    private val advertised = MarginValues.everywhere(listOf(423, 847))
    private val paperRow = ReportedMediaSizes.withMillimetres(
        "{}",
        listOf(MediaSizeMillimetres("iso_a4_210x297mm", 210, 297)),
        at = 1
    )!!

    @Test
    fun `an 8_47 mm margin on every edge is sent as 847 four times, with the paper in millimetres`() {
        // The rule is the engine's. This test is about the number surviving every step in hundredths,
        // so the engine's answer is stubbed to the answer a printer advertising 423 and 847 gives for
        // 847: the same value on all four edges and nothing moved.
        val previousRule = MarginPolicy.marginRule
        MarginPolicy.marginRule = MarginRule { _, _, _, _, _ ->
            RustNetBridge.MarginResolution(
                top = 847,
                bottom = 847,
                left = 847,
                right = 847,
                moved = emptyList(),
                sentence = "",
                refusal = ""
            )
        }
        val chosen = try {
            MarginPolicy.describe(MarginPath.IPP, advertised, MarginValues.hundredthsOf(8.47))
        } finally {
            MarginPolicy.marginRule = previousRule
        }
        assertEquals(847, chosen.appliedHundredths)
        assertEquals("847 is a value the printer advertised, so nothing is moved", false, chosen.clamped)

        val fields = IppMarginFields.of(chosen.appliedHundredths, "iso_a4_210x297mm", "A4", paperRow)
        assertEquals("", fields.refusal)
        assertEquals(847, fields.marginTop)
        assertEquals(847, fields.marginBottom)
        assertEquals(847, fields.marginLeft)
        assertEquals(847, fields.marginRight)
        // The engine multiplies media-size by 100 itself, so these are MILLIMETRES: 210, not 21000.
        assertEquals(210, fields.mediaWidthMm)
        assertEquals(297, fields.mediaHeightMm)

        val json = RustNetBridge.ippJobOptionsJson(
            RustNetBridge.IppJobOptions(
                marginTop = fields.marginTop,
                marginBottom = fields.marginBottom,
                marginLeft = fields.marginLeft,
                marginRight = fields.marginRight,
                mediaWidthMm = fields.mediaWidthMm,
                mediaHeightMm = fields.mediaHeightMm
            )
        )
        val sent = JSONObject(json)
        assertEquals(847, sent.getInt("marginTop"))
        assertEquals(847, sent.getInt("marginBottom"))
        assertEquals(847, sent.getInt("marginLeft"))
        assertEquals(847, sent.getInt("marginRight"))
        assertEquals(210, sent.getInt("mediaWidthMm"))
        assertEquals(297, sent.getInt("mediaHeightMm"))
        assertFalse("marginMm must not travel", json.contains("marginMm"))
        assertFalse("marginsPreset must not travel", json.contains("marginsPreset"))
    }

    @Test
    fun `a job with no margin sends none of the six keys`() {
        val fields = IppMarginFields.of(null, "iso_a4_210x297mm", "A4", paperRow)
        assertNull(fields.marginTop)
        val json = RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions())
        for (key in listOf("marginTop", "marginBottom", "marginLeft", "marginRight", "mediaWidthMm", "mediaHeightMm")) {
            assertFalse("$key must not travel when no margin was chosen", json.contains(key))
        }
    }

    @Test
    fun `a margin with no millimetres for its paper is refused by name, not sent without its paper`() {
        val fields = IppMarginFields.of(847, "custom_100x150mm", "A4", paperRow)
        assertTrue(
            "the refusal must name the engine's own case: ${fields.refusal}",
            fields.refusal.startsWith("MARGIN_NEEDS_MEDIA_SIZE")
        )
        assertNull("nothing may be sent when the paper's size is unknown", fields.marginTop)
        assertNull(fields.mediaWidthMm)
    }
}
