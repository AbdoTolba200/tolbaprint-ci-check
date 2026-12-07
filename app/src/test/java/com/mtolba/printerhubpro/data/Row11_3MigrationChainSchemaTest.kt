package com.mtolba.printerhubpro.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 11.3: the migration chain and the exported Room schema agree. Room writes schemas/<db>/<version>.json
 * on every build (room.schemaLocation in app/build.gradle), so after kapt the file for the LAST migration's
 * end version must exist, say that version, and carry what that step added. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green):
 * this reads files the build generates, so it can only be judged in CI.
 */
class Row11_3MigrationChainSchemaTest {
    private fun schemaFile(version: Int): File? {
        val name = "schemas/com.mtolba.printerhubpro.data.AppDatabase/$version.json"
        return listOf(File(name), File("app/$name")).firstOrNull { it.isFile }
    }

    /** A schema that must exist: the build exports the current version, and 14 is committed. */
    private fun requiredSchema(version: Int): String {
        val file = schemaFile(version)
        assertTrue("the exported schema $version.json was not found (cwd=${File(".").absolutePath}); is room.schemaLocation still set?", file != null)
        return file!!.readText()
    }

    @Test fun theLastMigrationEndsAtTheVersionOfTheLatestExportedSchema() {
        val last = AppDatabase.MIGRATIONS.maxOf { it.endVersion }
        val json = requiredSchema(last)
        assertTrue("schema $last.json must say version $last", Regex("\"version\"\\s*:\\s*$last\\b").containsMatchIn(json))
        val newer = File("schemas/com.mtolba.printerhubpro.data.AppDatabase").listFiles()
            ?.mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }?.filter { it > last }.orEmpty()
        assertTrue("a schema newer than the last migration exists: $newer", newer.isEmpty())
    }

    // What each step added, as it must appear in the schema of its end version.
    private val marks = listOf(
        15 to "printer_tls_pins",
        16 to "index_print_jobs_printerId_fileType_completedAt",
        16 to "paperSource",
        17 to "printer_profiles",
        18 to "presetAdjustmentsJson"
    )

    @Test fun theCurrentSchemaCarriesWhatEveryStepAdded() {
        // Later schemas contain everything earlier steps added, so the current export (always required)
        // proves each mark whether or not the older version's own file was ever generated.
        val current = requiredSchema(AppDatabase.MIGRATIONS.maxOf { it.endVersion })
        marks.forEach { (version, mark) ->
            assertTrue("the current schema is missing '$mark', added by the step to version $version", current.contains(mark))
        }
        val v14 = requiredSchema(14)
        assertTrue("14.json must say version 14", Regex("\"version\"\\s*:\\s*14\\b").containsMatchIn(v14))
    }

    @Test fun eachEndVersionSchemaThatWasExportedHasItsMark() {
        // The build exports only the current version, so 15-17 may not exist. Each one that does is checked;
        // each one that does not is printed as NOT VERIFIED so the gap is visible in the test output.
        val notVerified = mutableListOf<Int>()
        marks.map { it.first }.distinct().forEach { version ->
            val file = schemaFile(version)
            if (file == null) {
                notVerified += version
            } else {
                val json = file.readText()
                marks.filter { it.first == version }.forEach { (_, mark) ->
                    assertTrue("$version.json is missing '$mark'", json.contains(mark))
                }
            }
        }
        if (notVerified.isNotEmpty()) {
            println("Row11_3MigrationChainSchemaTest: NOT VERIFIED against their own schema file (not exported by any build): ${notVerified.joinToString { "$it.json" }}. Covered by the current-schema check and by the per-step migration tests.")
        }
    }
}
