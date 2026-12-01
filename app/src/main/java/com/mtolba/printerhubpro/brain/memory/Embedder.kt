package com.mtolba.printerhubpro.brain.memory

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Text to vector. Swappable: the built-in [HashedNgramEmbedder] needs no model file and works with
 * rules-only. A neural embedder (multilingual-e5-small, MIT) can be plugged in behind the same
 * interface later; vectors are only comparable within one [id], so rows remember the id that made them.
 */
interface Embedder {
    val id: String
    val dim: Int
    fun embed(text: String): FloatArray
}

/**
 * Deterministic, dependency-free embedder: hashed word unigrams, word bigrams and character 3..5-grams
 * over Arabic-folded text, signed feature hashing, L2 normalised. Lexical, not semantic: it matches
 * spelling variants and dialect/MSA overlap, it does not know that two different words mean the same.
 */
class HashedNgramEmbedder(override val dim: Int = 256) : Embedder {
    override val id: String = "hng-v1-$dim"

    override fun embed(text: String): FloatArray {
        val v = FloatArray(dim)
        val toks = TextNorm.tokens(text)
        for (t in toks) {
            add(v, "w:$t", 1.0f)
            val padded = "#$t#"
            for (n in 3..5) {
                if (padded.length < n) continue
                for (i in 0..padded.length - n) add(v, "c:" + padded.substring(i, i + n), 0.4f)
            }
        }
        for (i in 0 until toks.size - 1) add(v, "b:${toks[i]}_${toks[i + 1]}", 0.7f)
        return VecMath.normalize(v)
    }

    private fun add(v: FloatArray, feature: String, w: Float) {
        val h = fnv1a(feature)
        val idx = ((h ushr 1) % dim).toInt()
        v[idx] += if (h and 1L == 0L) w else -w
    }

    private fun fnv1a(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in s.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return h
    }
}

object VecMath {
    fun normalize(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x * x
        if (s == 0.0) return v
        val n = sqrt(s).toFloat()
        for (i in v.indices) v[i] = v[i] / n
        return v
    }

    /** Cosine of two vectors; 0 when either is zero or sizes differ. Brute force, no index. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    fun toBytes(v: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in v) bb.putFloat(x)
        return bb.array()
    }

    fun fromBytes(b: ByteArray): FloatArray {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { bb.getFloat() }
    }
}
