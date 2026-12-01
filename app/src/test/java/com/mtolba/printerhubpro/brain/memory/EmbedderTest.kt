package com.mtolba.printerhubpro.brain.memory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedderTest {
    private val e = HashedNgramEmbedder()

    @Test fun foldingMakesArabicVariantsIdentical() {
        // alef with hamza vs plain alef, ta marbuta vs ha, tashkeel and tatweel removed
        val a = e.embed("\u0623\u0637\u0628\u0639 \u0646\u0633\u062E\u0629 \u0645\u0644\u0648\u0651\u0646\u0629")
        val b = e.embed("\u0627\u0637\u0628\u0639 \u0646\u0633\u062E\u0647 \u0645\u0644\u0648\u0646\u0647")
        assertEquals(1.0f, VecMath.cosine(a, b), 1e-5f)
    }

    @Test fun similarBeatsDissimilar() {
        val q = e.embed("print 2 copies double sided A4")
        val near = e.embed("print 3 copies double sided A4 paper")
        val far = e.embed("printer offline wifi disconnected")
        assertTrue(VecMath.cosine(q, near) > VecMath.cosine(q, far) + 0.3f)
    }

    @Test fun vectorsAreUnitLengthAndBytesRoundTrip() {
        val v = e.embed("hello printer")
        assertEquals(1.0f, VecMath.cosine(v, v), 1e-5f)
        assertArrayEquals(v, VecMath.fromBytes(VecMath.toBytes(v)), 0f)
        assertEquals(256 * 4, VecMath.toBytes(v).size)
    }

    @Test fun emptyTextGivesZeroVectorAndZeroCosine() {
        val z = e.embed("   ")
        assertEquals(0f, VecMath.cosine(z, e.embed("x")), 0f)
    }

    @Test fun deterministic() {
        assertArrayEquals(e.embed("\u0637\u0628\u0627\u0639\u0629"), e.embed("\u0637\u0628\u0627\u0639\u0629"), 0f)
    }
}
