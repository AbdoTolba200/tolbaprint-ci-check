package com.mtolba.printerhubpro.network

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 43.1: the release description has to be reachable from the app, and it has to be built from the
 * printer's own declaration. The defect this row names is a description nothing calls, and the one
 * next to it is a description the screen builds from booleans it sent itself, so both are checked
 * on the call chain in the source. The reach is a property of the source, so the test reads it.
 */
class Row43_1DescribeReleaseReachTest {

    private fun mainDir(): File {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"))
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("cannot find app/src/main/java from " + File(".").absolutePath)
    }

    private fun read(relative: String): String {
        val file = File(mainDir(), relative)
        assertTrue("missing " + file.path, file.isFile)
        return file.readText()
    }

    @Test
    fun theReleaseHandlerAsksTheRepositoryInsteadOfTheCaller() {
        val activity = read("com/mtolba/printerhubpro/FlutterFrontendActivity.kt")
        val start = activity.indexOf("METHOD_DESCRIBE_RELEASE ->")
        assertTrue("no describeRelease handler in the activity", start >= 0)
        val block = activity.substring(start, minOf(activity.length, start + 1500))
        assertTrue(
            "the handler still takes the printer's declaration from the call arguments",
            !block.contains("printerDeclaresRelease")
        )
        assertTrue("the handler does not go through the repository", block.contains("repo.describeRelease("))
    }

    @Test
    fun theRepositoryMethodIsTheOneThatAsksThePrinter() {
        val repo = read("com/mtolba/printerhubpro/repo/PrinterRepository.kt")
        val at = repo.indexOf("suspend fun describeRelease(")
        assertTrue("PrinterRepository.describeRelease is gone", at >= 0)
        val body = repo.substring(at, minOf(repo.length, at + 3000))
        assertTrue("describeRelease never asks the printer", body.contains("ippGetPrinterAttributes("))
        assertTrue("describeRelease does not read the declaration", body.contains("ReleaseCapabilities.from("))
        assertTrue("describeRelease does not describe the outcome", body.contains("ReleaseModel.describe("))
    }
}
