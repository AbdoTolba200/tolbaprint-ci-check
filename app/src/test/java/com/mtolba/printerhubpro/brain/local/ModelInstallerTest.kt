package com.mtolba.printerhubpro.brain.local

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelInstallerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val data = ByteArray(300_000) { (it * 31).toByte() }

    private fun dir() = File(tmp.root, "llm")

    @Test fun copiesAndVerifies() {
        val loc = MemoryLocation(data)
        val r = ModelInstaller(loc, dir()).ensureInstalled()
        assertTrue(r is InstallResult.Installed)
        r as InstallResult.Installed
        assertTrue(r.copied)
        assertEquals(data.size.toLong(), r.file.length())
        assertEquals(1, loc.opens.get())
    }

    @Test fun secondStartDoesNotRecopy() {
        val loc = MemoryLocation(data)
        val inst = ModelInstaller(loc, dir())
        inst.ensureInstalled()
        val r = inst.ensureInstalled() as InstallResult.Installed
        assertFalse(r.copied)
        assertEquals(1, loc.opens.get())
        assertTrue(inst.verifyFull())
    }

    @Test fun checksumMismatchFailsAndLeavesNoModel() {
        val good = MemoryLocation(data)
        val d = good.descriptor()!!
        val corrupt = data.copyOf().also { it[100] = (it[100] + 1).toByte() }
        val loc = MemoryLocation(corrupt, descriptorOverride = d)
        val r = ModelInstaller(loc, dir()).ensureInstalled()
        assertTrue(r is InstallResult.Failure)
        assertEquals(FailReason.CHECKSUM_MISMATCH, (r as InstallResult.Failure).reason)
        assertFalse(File(dir(), "m.gguf").exists())
        assertFalse(File(dir(), "m.gguf.part").exists())
    }

    @Test fun truncatedAssetFails() {
        val d = MemoryLocation(data).descriptor()!!
        val loc = MemoryLocation(data.copyOf(1000), descriptorOverride = d)
        val r = ModelInstaller(loc, dir()).ensureInstalled()
        assertTrue(r is InstallResult.Failure)
    }

    @Test fun notPackagedIsNotAnError() {
        val r = ModelInstaller(MemoryLocation(data, packaged = false), dir()).ensureInstalled()
        assertTrue(r === InstallResult.NotPackaged)
    }

    @Test fun tamperedInstalledFileIsRecopied() {
        val loc = MemoryLocation(data)
        val inst = ModelInstaller(loc, dir())
        inst.ensureInstalled()
        File(dir(), "m.gguf").writeBytes(ByteArray(10)) // length no longer matches
        val r = inst.ensureInstalled() as InstallResult.Installed
        assertTrue(r.copied)
        assertEquals(2, loc.opens.get())
    }

    @Test fun staleModelsAreRemovedOnNewVersion() {
        val d = dir().also { it.mkdirs() }
        File(d, "old.gguf").writeBytes(ByteArray(5))
        File(d, "old.gguf.ok").writeText("x")
        ModelInstaller(MemoryLocation(data), d).ensureInstalled()
        assertFalse(File(d, "old.gguf").exists())
        assertFalse(File(d, "old.gguf.ok").exists())
    }

    @Test fun descriptorParsing() {
        val sha = "a".repeat(64)
        val ok = "id=jais3\nfileName=m.gguf\nsizeBytes=10\nsha256=$sha\nquant=Q4_K_M\n"
        assertNotNull(ModelDescriptor.parse(ok))
        assertNull(ModelDescriptor.parse(ok.replace("m.gguf", "../m.gguf")))
        assertNull(ModelDescriptor.parse(ok.replace("m.gguf", "a/b.gguf")))
        assertNull(ModelDescriptor.parse(ok.replace(sha, "zz")))
        assertNull(ModelDescriptor.parse("id=x"))
    }
}
