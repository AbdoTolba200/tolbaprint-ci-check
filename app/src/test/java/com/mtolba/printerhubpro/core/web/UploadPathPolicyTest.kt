package com.mtolba.printerhubpro.core.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class UploadPathPolicyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun layout(): Pair<File, File> {
        val root = tmp.newFolder("uploads")
        val outside = tmp.newFile("secret.txt").apply { writeText("s") }
        File(root, "doc.pdf").writeText("d")
        return root to outside
    }

    @Test fun `a file inside the root resolves, by absolute and by relative path`() {
        val (root, _) = layout()
        assertEquals(File(root, "doc.pdf").canonicalFile, UploadPathPolicy.resolveInside(root, File(root, "doc.pdf").absolutePath))
        assertEquals(File(root, "doc.pdf").canonicalFile, UploadPathPolicy.resolveInside(root, "doc.pdf"))
    }

    @Test fun `a file outside the root is refused`() {
        val (root, outside) = layout()
        assertNull(UploadPathPolicy.resolveInside(root, outside.absolutePath))
    }

    @Test fun `a dot-dot segment is refused even when it lands back inside the root`() {
        val (root, _) = layout()
        assertNull(UploadPathPolicy.resolveInside(root, "../uploads/doc.pdf"))
        assertNull(UploadPathPolicy.resolveInside(root, root.absolutePath + "/../uploads/doc.pdf"))
        assertNull(UploadPathPolicy.resolveInside(root, "..\\secret.txt"))
    }

    @Test fun `blank, NUL, the root itself, a directory and a missing file are refused`() {
        val (root, _) = layout()
        File(root, "sub").mkdir()
        assertNull(UploadPathPolicy.resolveInside(root, ""))
        assertNull(UploadPathPolicy.resolveInside(root, "  "))
        assertNull(UploadPathPolicy.resolveInside(root, "doc.pdf\u0000.txt"))
        assertNull(UploadPathPolicy.resolveInside(root, root.absolutePath))
        assertNull(UploadPathPolicy.resolveInside(root, "sub"))
        assertNull(UploadPathPolicy.resolveInside(root, "missing.pdf"))
    }

    @Test fun `a sibling directory sharing the root's name prefix is not inside it`() {
        val (root, _) = layout()
        val sibling = tmp.newFolder("uploads_evil")
        File(sibling, "x.pdf").writeText("x")
        assertNull(UploadPathPolicy.resolveInside(root, File(sibling, "x.pdf").absolutePath))
    }

    @Test fun `a symlink inside the root that points outside is refused`() {
        val (root, outside) = layout()
        val link = File(root, "link.txt")
        val made = runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.isSuccess
        assumeTrue("symlinks not supported here", made)
        assertNull(UploadPathPolicy.resolveInside(root, link.absolutePath))
    }

    @Test fun `listInside returns the real files and drops a symlink pointing out`() {
        val (root, outside) = layout()
        val made = runCatching { Files.createSymbolicLink(File(root, "link.txt").toPath(), outside.toPath()) }.isSuccess
        assumeTrue("symlinks not supported here", made)
        assertEquals(listOf("doc.pdf"), UploadPathPolicy.listInside(root).map { it.name })
    }
}
