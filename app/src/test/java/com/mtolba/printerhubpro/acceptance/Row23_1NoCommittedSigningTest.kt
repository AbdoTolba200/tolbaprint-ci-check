package com.mtolba.printerhubpro.acceptance

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 23.1: no dummy keystore and no signing data fixed inside the repository. Walks the
 * repo checkout (the parent of the module dir Gradle runs unit tests from) and asserts:
 * no keystore-type files, and app/build.gradle reads every signing value from the
 * environment instead of a literal. Proves only those two things; it says nothing about
 * whether a signed release builds.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row23_1NoCommittedSigningTest {

    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle").exists() || File(it, "settings.gradle.kts").exists() }

    @Test
    fun noKeystoreFilesAreCommitted() {
        val skip = setOf(".git", "build", ".gradle", ".dart_tool", "node_modules", ".android")
        val found = repoRoot.walkTopDown()
            .onEnter { it.name !in skip }
            .filter { it.isFile && it.extension.lowercase() in setOf("jks", "keystore", "p12", "pfx") }
            .map { it.relativeTo(repoRoot).path }
            .toList()
        assertEquals("keystore-type files in the repository: $found", emptyList<String>(), found)
    }

    @Test
    fun releaseSigningValuesComeFromTheEnvironmentNotLiterals() {
        val gradle = File(repoRoot, "app/build.gradle").readText()
        for (key in listOf("TOLBAPRINT_KEYSTORE_PASSWORD", "TOLBAPRINT_KEY_ALIAS", "TOLBAPRINT_KEY_PASSWORD")) {
            assertTrue("$key is read from System.getenv", gradle.contains("System.getenv(\"$key\")"))
        }
        val literal = Regex("""(storePassword|keyPassword|keyAlias)\s*[= ]\s*["'][^"']+["']""")
        val hits = literal.findAll(gradle).map { it.value }.toList()
        assertTrue("literal signing value in app/build.gradle: $hits", hits.isEmpty())
    }
}
