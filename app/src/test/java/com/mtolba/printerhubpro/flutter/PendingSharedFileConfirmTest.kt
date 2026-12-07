package com.mtolba.printerhubpro.flutter

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class PendingSharedFileConfirmTest {
    private var pending: List<String> = listOf("a.pdf", "b.pdf")
    private fun confirm(prepare: suspend (String) -> String) = runBlocking {
        PendingSharedFileConfirm.confirm({ pending }, { done -> pending = pending.filterNot { it in done } }, prepare)
    }

    @Test fun `failed prepare keeps the file waiting and a retry succeeds`() {
        var fail = true
        val first = runCatching { confirm { if (fail) error("boom") else "ok:$it" } }
        assertTrue(first.isFailure)
        assertEquals(listOf("a.pdf", "b.pdf"), pending)
        fail = false
        assertEquals("ok:a.pdf", confirm { if (fail) error("boom") else "ok:$it" })
        assertEquals(emptyList<String>(), pending)
    }

    @Test fun `a file that arrives during preparation stays waiting`() {
        assertEquals("ok:a.pdf", confirm { pending = pending + "c.pdf"; "ok:$it" })
        assertEquals(listOf("c.pdf"), pending)
    }

    @Test fun `nothing waiting is an error`() {
        pending = emptyList()
        assertTrue(runCatching { confirm { it } }.exceptionOrNull()?.message == "No shared file is waiting")
    }
}
