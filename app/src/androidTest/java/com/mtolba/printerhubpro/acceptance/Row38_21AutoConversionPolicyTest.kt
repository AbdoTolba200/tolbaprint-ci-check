package com.mtolba.printerhubpro.acceptance

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.printing.DocumentTypeRouter
import com.mtolba.printerhubpro.printing.FormatClaims
import com.mtolba.printerhubpro.printing.FormatRequirements
import com.mtolba.printerhubpro.printing.SourceFormatPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec row 38.21: automatic conversion happens only under the user's policy - the file is
 * named, the conversion is announced with what it costs, the device requirements are stated
 * up front, and nothing is claimed about the result that the route cannot keep.
 *
 * The emulator test pins the policy surface the flow consults. The hardware test checks the
 * gate against the actual device API level; the visual half (the conversion note is shown
 * before the user commits) is human-verified.
 * Exact observation: docs/ACCEPTANCE_HARNESS.md, 38.21.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped).
 */
@RunWith(AndroidJUnit4::class)
class Row38_21AutoConversionPolicyTest {

    @Test
    fun conversionIsNamedAndAnnouncedBeforeItHappens() {
        val verdict = SourceFormatPolicy.classify("photo.heic", "image/heic")
        assertEquals("a HEIC photo is routed to conversion, not silently printed or refused",
            SourceFormatPolicy.Status.NEEDS_CONVERSION, verdict.status)
        assertEquals("the user is told what conversion costs before committing",
            SourceFormatPolicy.CONVERSION_NOTE, verdict.note)
        assertTrue(verdict.note.isNotEmpty())

        assertFalse("HEIC decoding needs API 26; on 24 the requirement is unmet and named",
            FormatRequirements.satisfiedOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 24))
        assertTrue(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 24).isNotEmpty())
        assertTrue(FormatRequirements.satisfiedOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 26))

        assertTrue("nothing is claimed whole that loses something on the way",
            FormatClaims.claimsAreHonest())
    }

    @Ignore(
        "Requires a physical device with a HEIC photo picked through the app's UI: choose the " +
            "photo, read the conversion note on the confirm screen, and print. The human " +
            "observation is in docs/ACCEPTANCE_HARNESS.md (38.21); this asserts the device " +
            "half of the gate."
    )
    @Test
    fun conversionGateMatchesTheActualDevice() {
        val satisfied = FormatRequirements.satisfiedOn(DocumentTypeRouter.Kind.HEIC_IMAGE, Build.VERSION.SDK_INT)
        val unmet = FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, Build.VERSION.SDK_INT)
        assertEquals("the requirements the flow consults agree with this device", satisfied, unmet.isEmpty())
    }
}
