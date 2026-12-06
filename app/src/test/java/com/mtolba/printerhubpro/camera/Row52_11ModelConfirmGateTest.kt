package com.mtolba.printerhubpro.camera

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.11: nothing is a confirmed model until the user confirms one of the candidates the screen showed.
 *
 * [ModelIdentificationSession] had its own behaviour tests in Row52CameraTests; what was missing was a
 * caller, and this is the guard on that caller. The last test reads the bridge op and fails if it stops
 * going through the gate, which is the state this row was in before: the photo screen's pick reached the
 * binder directly and any name at all would bind.
 */
class Row52_11ModelConfirmGateTest {

    private fun shown(id: String, c: Float, image: String? = null, exact: Boolean = false) =
        ModelConfirmGate.Shown(modelId = id, name = "name-$id", confidence = c, imageId = image, imageIsExactModel = exact)

    @Test
    fun `the picked candidate is the model that is linked`() {
        val out = ModelConfirmGate.confirm(
            "dev-1", "b",
            listOf(shown("a", 0.3f), shown("b", 0.9f), shown("c", 0.5f))
        )
        val linked = out as ModelConfirmGate.Outcome.Linked
        assertEquals("dev-1", linked.deviceId)
        assertEquals("b", linked.modelId)
        assertNull("no catalog picture was shown for this candidate, so none is offered", linked.imageForComponentView)
    }

    @Test
    fun `an exact model's picture is offered, a near model's picture never is`() {
        val exact = ModelConfirmGate.confirm("d", "a", listOf(shown("a", 0.9f, image = "img-a", exact = true)))
        assertEquals("img-a", (exact as ModelConfirmGate.Outcome.Linked).imageForComponentView)

        val near = ModelConfirmGate.confirm("d", "a", listOf(shown("a", 0.9f, image = "img-near", exact = false)))
        assertNull(
            "a near model's picture must not be shown as this model's",
            (near as ModelConfirmGate.Outcome.Linked).imageForComponentView
        )
    }

    @Test
    fun `a model the screen did not show is refused`() {
        val out = ModelConfirmGate.confirm("d", "zzz", listOf(shown("a", 0.9f)))
        assertEquals(ModelConfirmGate.Outcome.NotACandidate, out)
    }

    @Test
    fun `a screen that showed nothing confirms nothing`() {
        assertEquals(ModelConfirmGate.Outcome.NothingWasShown, ModelConfirmGate.confirm("d", "a", emptyList()))
    }

    @Test
    fun `only the best three candidates can be confirmed`() {
        val four = listOf(shown("a", 0.9f), shown("b", 0.8f), shown("c", 0.7f), shown("d", 0.1f))
        assertTrue(ModelConfirmGate.confirm("x", "c", four) is ModelConfirmGate.Outcome.Linked)
        assertEquals(
            "the fourth suggestion is not a candidate the user could have confirmed",
            ModelConfirmGate.Outcome.NotACandidate,
            ModelConfirmGate.confirm("x", "d", four)
        )
    }

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val found = candidates.flatMap { listOf("app/$it", it) }.map(::File).firstOrNull { it.isFile }
        requireNotNull(found) { "guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}" }
        return found
    }

    @Test
    fun `the bind op goes through the gate, not straight to the binder`() {
        val activity = source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        val block = activity.substringAfter("METHOD_BIND_PRINTER_MODEL", "")
            .substringBefore("METHOD_SET_DEFAULT_PRINTER")
        assertTrue(
            "bindPrinterModel must run the confirm gate before it writes; without it any model name binds",
            block.contains("ModelConfirmGate.confirm(")
        )
        assertTrue(
            "the op must carry the candidates the screen showed",
            block.contains("\"candidates\"")
        )
        assertTrue(
            "a model the screen did not show is refused by name",
            block.contains("MODEL_NOT_A_CANDIDATE")
        )
    }
}
