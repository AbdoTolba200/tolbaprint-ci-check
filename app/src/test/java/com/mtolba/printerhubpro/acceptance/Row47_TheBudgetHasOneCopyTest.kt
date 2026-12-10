package com.mtolba.printerhubpro.acceptance

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Spec 47.2 / 47.3: the budget lives in the engine, `native/printer_core/src/field_budget.rs`, and
 * nowhere in the app. The Kotlin copy that used to sit in `data/PerformanceBudget.kt` was deleted
 * for that reason, and it had already drifted from the engine on two of its five limits: it read
 * "less than 300 MB" as strict while the engine read every limit as inclusive.
 *
 * This test fails if a second copy comes back, by name. It looks for the constant names rather than
 * for bare numbers, so it does not fire on unrelated code that happens to contain 300 or 40.
 */
class Row47_TheBudgetHasOneCopyTest {

    private val budgetNames = listOf(
        "DISCOVERY_MAX_MS",
        "APP_OPEN_MAX_MS",
        "FIRST_PREVIEW_PAGE_MAX_MS",
        "MEMORY_UNDER_MIB",
        "PACKAGE_UNDER_MIB_PER_ABI",
        "DISCOVERY_SUCCESS_MIN_PERCENT",
        "MODEL_IDENTIFICATION_MIN_PERCENT"
    )

    /** Unit tests run with the app module as the working directory, as `PrivateLanHostCorpus` assumes. */
    private fun moduleRoot(): File = if (File("src/main").isDirectory) File(".") else File("..")

    @Test
    fun noBudgetConstantIsDeclaredInTheApp() {
        val root = moduleRoot()
        val main = File(root, "src/main/java")
        assertTrue("app sources not found at ${main.absolutePath}", main.isDirectory)
        val offenders = main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                val text = file.readText()
                budgetNames.filter { text.contains(it) }.map { "${file.relativeTo(root)}: $it" }
            }
            .toList()
        assertTrue(
            "the budget has a second copy in the app, and the engine's copy is the only one: $offenders",
            offenders.isEmpty()
        )
    }
}
