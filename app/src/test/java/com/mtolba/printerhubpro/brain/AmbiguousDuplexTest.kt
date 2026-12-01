package com.mtolba.printerhubpro.brain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbiguousDuplexTest {
    private fun d(s: String) = AmbiguousDuplex.detect(s)

    @Test fun bareDuplexNeedsTheEdge() {
        listOf(
            "print duplex", "duplex please", "print 2 copies duplex", "double sided",
            "double-sided please", "two sided", "2 sided", "دوبلكس لو سمحت", "عايز دوبلكس",
            "اطبع نسختين دوبلكس"
        ).forEach { assertTrue(it, d(it)) }
    }

    @Test fun anEdgeWordLetsItThrough() {
        listOf(
            "duplex long edge", "duplex short edge", "print duplex, both sides",
            "double sided on the long edge", "دوبلكس طويل", "عايز دوبلكس على الوشين",
            "دوبلكس وش واحد", "دوبلكس وش وضهر", "دوبلكس على الوجهين"
        ).forEach { assertFalse(it, d(it)) }
    }

    @Test fun negatedDuplexIsSimplexNotAQuestion() {
        listOf("بدون دوبلكس", "مش عايز دوبلكس", "no duplex", "without duplex").forEach {
            assertFalse(it, d(it))
        }
    }

    @Test fun ordinaryRequestsAreNotQuestions() {
        listOf(
            "print 2 copies", "اطبع نسختين", "ابيض واسود", "على الوشين", "وجه واحد",
            "staple it please", "high quality photo"
        ).forEach { assertFalse(it, d(it)) }
    }

    @Test fun blankIsFalse() {
        assertFalse(d(""))
        assertFalse(d("   "))
    }
}
