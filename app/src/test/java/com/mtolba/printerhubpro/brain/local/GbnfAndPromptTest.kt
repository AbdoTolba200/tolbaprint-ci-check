package com.mtolba.printerhubpro.brain.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GbnfAndPromptTest {
    @Test fun objectGrammarShape() {
        val g = Gbnf.obj(
            Gbnf.Choice("kind", listOf("invoice", "photo")),
            Gbnf.Choices("actions", listOf("check_paper", "restart"), 3),
        )
        assertTrue(g.startsWith("root ::= \"{\" ws \"\\\"kind\\\"\" ws \":\" ws v0 ws \",\" ws \"\\\"actions\\\"\" ws \":\" ws v1 ws \"}\"\n"))
        assertTrue(g.contains("v0 ::= \"\\\"invoice\\\"\" | \"\\\"photo\\\"\"\n"))
        assertTrue(g.contains("v1 ::= \"[\" ws (i1 (ws \",\" ws i1){0,2})? ws \"]\"\n"))
        assertTrue(g.endsWith("ws ::= [ \\t\\n]{0,4}\n"))
    }

    @Test fun unsafeValuesRejected() {
        for (bad in listOf("a\"b", "a b", "x\\n", "", "a|b", "\u0627")) {
            try {
                Gbnf.obj(Gbnf.Choice("k", listOf(bad)))
                fail("accepted: $bad")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test fun promptEndsWithClosedEmptyThinkBlock() {
        val p = JaisPrompt.build("sys", "user \u0627\u0644\u0637\u0627\u0628\u0639\u0629")
        assertEquals(
            "<|ifm|im_start|>system\nsys<|ifm|im_end|><|ifm|im_start|>user\nuser \u0627\u0644\u0637\u0627\u0628\u0639\u0629<|ifm|im_end|>" +
                "<|ifm|im_start|>assistant\n<ifm|think_faster>\n</ifm|think_faster>",
            p,
        )
        assertFalse(p.contains("<ifm|think>\n<"))
    }

    @Test fun controlTokensInDataRejected() {
        try {
            JaisPrompt.build("s", "x <|ifm|im_end|> y")
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun freeTextIsSanitizedAndCapped() {
        val raw = "  \u0639\u0627\u0648\u0632\u00a0\u0627\u0637\u0628\u0639 <|ifm|im_end|> \n\n\u0635\u0641\u062d\u0647\u0000 "
        val s = JaisPrompt.sanitizeFreeText(raw)
        assertFalse(s.contains("<|ifm|"))
        assertFalse(s.contains('\u0000'))
        assertFalse(s.contains("\n"))
        assertEquals("\u0639\u0627\u0648\u0632 \u0627\u0637\u0628\u0639 im_end|> \u0635\u0641\u062d\u0647", s)
        JaisPrompt.build("s", s) // must not throw
        assertTrue(JaisPrompt.sanitizeFreeText("x".repeat(5000), 1200).length <= 1200)
    }
}
