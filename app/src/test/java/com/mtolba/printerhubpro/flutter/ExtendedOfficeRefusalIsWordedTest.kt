package com.mtolba.printerhubpro.flutter

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Office note sentence's {why} slot is exact, and nothing shows that today.
 *
 * An Office refusal carries a note key - the sentence - and a code, which is its identity. The {why}
 * slot inside that sentence takes a code, and OfficeNoteText.whyClause looks it up exactly, answering
 * "the reader did not say why" for anything the table does not hold. The table holds the 19 reader
 * codes and none of the four bridge codes in either form, so NO_TEXT_IN is unworded there as well as
 * NO_TEXT_IN_PDF: the extension the plan appends only decides which token would be shown.
 *
 * Nothing shows it today, and the reason is one line at a call site: exactly one site sets a why param,
 * OfficePrintPlan.kt:314, and it sets the reader's own extraction code with a fallback to
 * NO_PRINTABLE_TEXT. The screen never builds the sentence - print_confirm_screen.dart hands the host's
 * params straight to OfficeNoteText.resolve - so the bridge code travels beside the note key, not
 * inside it. This guards a contract rather than a defect: a future caller that hands a refusal's
 * identity into {why} would tell the person "the reader did not say why" about a reason the app had.
 *
 * The codes are enumerated from the builder (OfficePrintPlan's four appending sites), not from a list
 * kept here, and every form - including an extension nobody has anticipated - must be wordable: a
 * literal entry, or a family the table strips the extension from.
 *
 * What this does NOT prove: that Dart evaluates the matcher, nor that any caller passes a bridge code
 * into {why}. It is a source-coverage test on the slot's contract, and it says so.
 */
class ExtendedOfficeRefusalIsWordedTest {

    private val repoRoot: File = File("").absoluteFile.let { start ->
        generateSequence(start) { it.parentFile }.first { File(it, "settings.gradle").exists() }
    }

    private fun text(path: String): String {
        val f = File(repoRoot, path)
        assertTrue("must exist: ${f.path}", f.isFile)
        return f.readText()
    }

    private val planPath = "app/src/main/java/com/mtolba/printerhubpro/printing/OfficePrintPlan.kt"
    private val bridgePath = "app/src/main/java/com/mtolba/printerhubpro/flutter/BridgeErrors.kt"
    private val notePath = "flutter_ui/lib/src/screens/office_note_text.dart"

    /** The base codes the plan builds with an extension appended, read from the builder's own sites. */
    private fun extendedBaseCodes(): Set<String> {
        val plan = text(planPath)
        val bases = Regex(""""(NO_EXTRACTOR_FOR|POLICY_REFUSES_TEXT_ONLY|TEXT_ROUTE_NOT_APPROVED|NO_TEXT_IN)_" \+""")
            .findAll(plan).map { it.groupValues[1] }.toSet()
        assertTrue("no extended refusal site in $planPath - the builder changed shape, not the app", bases.isNotEmpty())
        return bases
    }

    @Test
    fun everyExtendedBaseCodeIsADeclaredBridgeCode() {
        val declared = Regex("""const val [A-Z_]+ = "([A-Z][A-Z0-9_]+)"""")
            .findAll(text(bridgePath)).map { it.groupValues[1] }.toSet()
        val undeclared = extendedBaseCodes().filter { it !in declared }
        assertEquals("built by the plan, declared nowhere in BridgeErrors: $undeclared", emptyList<String>(), undeclared)
    }

    @Test
    fun everyExtendedCodeCanBeWordedIncludingOneNobodyAnticipated() {
        val note = text(notePath)
        val worded = Regex("""^\s{4}'([A-Z][A-Z0-9_]+)': \{""", RegexOption.MULTILINE)
            .findAll(note).map { it.groupValues[1] }.toSet()
        assertTrue("whyClauses must hold codes - read ${worded.size}", worded.size >= 19)

        val unwordable = mutableListOf<String>()
        extendedBaseCodes().forEach { base ->
            listOf("PDF", "DOCX", "ZZZ").forEach { ext ->
                val code = "${base}_$ext"
                if (code !in worded && base !in worded) unwordable.add(code)
            }
        }
        assertEquals(
            "the reader is told 'the reader did not say why' for: $unwordable",
            emptyList<String>(),
            unwordable
        )

        assertTrue(
            "whyClause must strip a trailing extension and retry, or a new file type loses its sentence",
            note.contains("whyFamilies") && note.contains("startsWith(")
        )
    }
}
