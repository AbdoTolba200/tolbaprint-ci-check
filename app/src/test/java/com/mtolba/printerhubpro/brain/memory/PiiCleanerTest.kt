package com.mtolba.printerhubpro.brain.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiCleanerTest {
    private val c = PiiCleaner()

    private fun clean(s: String) = c.clean(s) as CleanResult.Clean
    private fun refused(s: String) = (c.clean(s) as CleanResult.Refused).reason

    @Test fun benignTextKeepsMeaningAndAsciiDigits() {
        val r = clean("\u0637\u0628\u0627\u0639\u0629 \u0648\u0634 \u0648\u0627\u062D\u062F A4 \u0639\u062F\u062F \u0663 \u0646\u0633\u062E")
        assertTrue(r.text.contains("A4"))
        assertTrue(r.text.contains(" 3 "))
        assertTrue(r.replacements.isEmpty())
    }

    @Test fun emailUrlIpMacBecomeTypedPlaceholders() {
        val r = clean("send to a.b@mail.com see https://x.io/a?b=1 printer 192.168.1.20 mac aa:bb:cc:dd:ee:ff")
        assertEquals("send to <EMAIL> see <URL> printer <IP> mac <MAC>", r.text)
        assertEquals(1, r.replacements["EMAIL"])
    }

    @Test fun arabicDigitPhoneIsRedacted() {
        val r = clean("\u0627\u062A\u0635\u0644 \u0628\u064A\u0627 \u0660\u0661\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668 \u0644\u0648 \u0633\u0645\u062D\u062A")
        assertTrue(r.text.contains("<PHONE>"))
        assertFalse(r.text.any { it.isDigit() })
    }

    @Test fun egyptianNationalIdIsRefusedNotStored() {
        assertEquals(RefuseReason.NATIONAL_ID, refused("\u0662\u0669\u0669\u0660\u0661\u0660\u0661\u0660\u0661\u0662\u0663\u0664\u0665\u0666"))
        assertEquals(RefuseReason.NATIONAL_ID, refused("id 29901010123456 please"))
    }

    @Test fun cardNumberWithValidLuhnIsRefused() {
        assertEquals(RefuseReason.CARD_NUMBER, refused("card 4111 1111 1111 1111 exp"))
    }

    @Test fun secretsAreRefused() {
        assertEquals(RefuseReason.SECRET, refused("my key is sk-abcdefghijklmnop1234"))
        assertEquals(RefuseReason.SECRET, refused("password: hunter22"))
        assertEquals(RefuseReason.SECRET, refused("\u0643\u0644\u0645\u0629 \u0627\u0644\u0633\u0631: abc123"))
        assertEquals(RefuseReason.SECRET, refused("use Zm9vYmFyMTIzNDU2Nzg5MGFiY2RlZg"))
    }

    @Test fun isoDatesAndTimesSurvive() {
        val r = clean("scan 2026-12-01 at 14:30")
        assertEquals("scan 2026-12-01 at 14:30", r.text)
    }

    @Test fun namesAfterCuesAndInGazetteer() {
        assertEquals("<NAME>", clean("\u0627\u0633\u0645\u064A \u0645\u062D\u0645\u062F \u0639\u0644\u064A").text.substringAfter("\u0627\u0633\u0645\u064A ").trim())
        assertTrue(clean("Dear Mr Hassan Ibrahim please print").text.contains("<NAME>"))
        assertFalse(clean("Dear Mr Hassan Ibrahim please print").text.contains("Hassan"))
        assertTrue(clean("\u0637\u0628\u0627\u0639\u0629 \u0645\u0644\u0641 \u0639\u0628\u062F \u0627\u0644\u0631\u062D\u0645\u0646").text.contains("<NAME>"))
        assertFalse(clean("\u0645\u062D\u0645\u062F").let { it.text.contains("\u0645\u062D\u0645\u062F") })
    }

    @Test fun pathAndFileNames() {
        val r = clean("please open /storage/emulated/0/Download/Ahmed CV.pdf and then report_final.docx on A4 paper")
        assertTrue(r.text.contains("<PATH>"))
        assertTrue(r.text.contains("<FILE>.docx"))
        assertFalse(r.text.contains("report_final"))
    }

    @Test fun longOrMostlyRedactedTextIsRefused() {
        assertEquals(RefuseReason.TOO_LONG, refused("a ".repeat(400)))
        assertEquals(RefuseReason.EMPTY, refused("   "))
        assertEquals(RefuseReason.TOO_MUCH_REDACTED, refused("a@b.co c@d.co e@f.co g@h.co"))
    }

    @Test fun placeholderOnlyRulesNeverLeakOriginalValuesIntoCounts() {
        val r = clean("mail a@b.co and 01012345678")
        assertTrue(r.replacements.keys.all { it.all { ch -> ch.isUpperCase() } })
    }
}
