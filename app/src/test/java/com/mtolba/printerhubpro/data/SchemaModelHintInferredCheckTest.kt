package com.mtolba.printerhubpro.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A SCHEMA CHECK, not a migration run.
 *
 * It compares the exported schemas 12 and 13 and the SQL the migration declares, which catches the
 * one failure that matters here: a column default Room disagrees with, which passes every test that
 * only builds a fresh database and fails at runtime on an existing install. There is no instrumented
 * test in this project and the 12 -> 13 upgrade has NOT been executed against a real database.
 */
class SchemaModelHintInferredCheckTest {

    private fun schema(version: Int): String {
        val f = File("schemas/com.mtolba.printerhubpro.data.AppDatabase/$version.json")
        assertTrue("schema $version.json is missing", f.exists())
        return f.readText()
    }

    private fun printerFields(version: Int): List<String> {
        val text = schema(version)
        val start = text.indexOf("\"tableName\": \"printers\"")
        assertTrue("printers table not found in $version.json", start >= 0)
        val next = text.indexOf("\"tableName\":", start + 10)
        val block = if (next < 0) text.substring(start) else text.substring(start, next)
        return Regex("\"fieldPath\": \"([^\"]+)\"").findAll(block).map { it.groupValues[1] }.toList()
    }

    @Test
    fun v13AddsExactlyOneColumnToPrinters() {
        val v12 = printerFields(12).toSet()
        val v13 = printerFields(13).toSet()
        assertEquals(setOf("modelHintInferred"), v13 - v12)
        assertEquals(emptySet<String>(), v12 - v13)
    }

    @Test
    fun theNewColumnIsTextNotNullWithTheDefaultTheMigrationDeclares() {
        val text = schema(13)
        val i = text.indexOf("\"fieldPath\": \"modelHintInferred\"")
        assertTrue("modelHintInferred is not in 13.json", i >= 0)
        val block = text.substring(i, minOf(text.length, i + 400))
        assertTrue("column must be TEXT", block.contains("\"affinity\": \"TEXT\""))
        assertTrue("column must be NOT NULL", block.contains("\"notNull\": true"))
        assertTrue("column default must match the migration", block.contains("\"defaultValue\": \"''\""))
    }

    @Test
    fun theMigrationSqlNamesTheSameColumnTypeAndDefault() {
        assertEquals(
            "ALTER TABLE printers ADD COLUMN modelHintInferred TEXT NOT NULL DEFAULT ''",
            AppDatabase.SQL_12_13_ADD_MODEL_HINT_INFERRED
        )
    }
}
