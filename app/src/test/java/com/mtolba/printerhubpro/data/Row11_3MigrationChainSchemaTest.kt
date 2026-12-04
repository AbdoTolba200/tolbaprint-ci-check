package com.mtolba.printerhubpro.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 11.3: the migration chain and the exported Room schema agree. Room writes schemas/<db>/<version>.json
 * on every build (room.schemaLocation in app/build.gradle), so after kapt the file for the LAST migration's
 * end version must exist, say that version, and carry what that step added. Written, not compiled, not run:
 * this reads files the build generates, so it can only be judged in CI.
 */
class Row11_3MigrationChainSchemaTest {
    private fun schema(version: Int): String {
        val name = "schemas/com.mtolba.printerhubpro.data.AppDatabase/$version.json"
        val file = listOf(File(name), File("app/$name")).firstOrNull { it.isFile }
        assertTrue("the exported schema $name was not found (cwd=${File(".").absolutePath}); is room.schemaLocation still set?", file != null)
        return file!!.readText()
    }

    @Test fun theLastMigrationEndsAtTheVersionOfTheLatestExportedSchema() {
        val last = AppDatabase.MIGRATIONS.maxOf { it.endVersion }
        val json = schema(last)
        assertTrue("schema $last.json must say version $last", Regex("\"version\"\\s*:\\s*$last\\b").containsMatchIn(json))
        val newer = File("schemas/com.mtolba.printerhubpro.data.AppDatabase").listFiles()
            ?.mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }?.filter { it > last }.orEmpty()
        assertTrue("a schema newer than the last migration exists: $newer", newer.isEmpty())
    }

    @Test fun eachRegisteredStepLeftItsMarkInTheSchemaOfItsEndVersion() {
        assertTrue(schema(15).contains("printer_tls_pins"))
        assertTrue(schema(16).contains("index_print_jobs_printerId_fileType_completedAt"))
        assertTrue(schema(16).contains("paperSource"))
        assertTrue(schema(17).contains("printer_profiles"))
        assertTrue(schema(18).contains("presetAdjustmentsJson"))
    }
}
