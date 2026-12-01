package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.brain.UnsupportedFinishing.Feature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnsupportedFinishingTest {
    private fun d(s: String) = UnsupportedFinishing.detect(s)

    @Test fun englishStaple() {
        listOf("print 2 copies and staple them", "Stapled please", "use the stapler", "needs a finisher").forEach {
            assertEquals(it, Feature.STAPLE, d(it))
        }
    }

    @Test fun arabicAndEgyptianStaple() {
        listOf("اطبع نسختين ودبسهم", "عايز تدبيس", "بالدباسة لو سمحت", "مدبّس", "ابيض واسود ودبّسه").forEach {
            assertEquals(it, Feature.STAPLE, d(it))
        }
    }

    @Test fun punchAndBind() {
        assertEquals(Feature.PUNCH, d("with a hole punch"))
        assertEquals(Feature.PUNCH, d("عايز تخريم"))
        assertEquals(Feature.BIND, d("binding please"))
        assertEquals(Feature.BIND, d("عايزه تجليد"))
    }

    @Test fun ordinarySettingsRequestsAreNotRefused() {
        listOf(
            "print 3 copies in black and white", "اطبع نسختين على الوجهين", "ابيض واسود", "double sided A4",
            "high quality photo", "اطبعه", "the staples diner menu".replace("staples", "menu")
        ).forEach { assertNull(it, d(it)) }
    }

    @Test fun wholeWordOnlyForEnglish() {
        assertNull(d("rebind"))
        assertNull(d("punchline"))
    }

    @Test fun blankIsNull() {
        assertNull(d(""))
        assertNull(d("   "))
    }
}
