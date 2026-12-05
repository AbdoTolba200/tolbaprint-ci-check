package com.mtolba.printerhubpro.camera

import android.graphics.Bitmap
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** Pure rules that decide what a recognizer answer means. No Android types: unit-testable. */
object ScreenTextRules {
    /** Mean line confidence under this is reported as "not clear", not as text. A heuristic, not a measurement. */
    const val LOW_CONFIDENCE = 0.5f

    /** A line needs at least this many letters or digits to count as text. */
    const val MIN_ALNUM = 2

    data class Line(val text: String, val confidence: Float)

    enum class Outcome(val wire: String) { READ("read"), NO_TEXT("no_text"), NOT_CLEAR("not_clear") }

    fun usable(lines: List<Line>): List<Line> =
        lines.map { it.copy(text = it.text.trim()) }
            .filter { l -> l.text.count { it.isLetterOrDigit() } >= MIN_ALNUM }

    fun classify(lines: List<Line>): Outcome {
        val u = usable(lines)
        if (u.isEmpty()) return Outcome.NO_TEXT
        // A reader that reports 0 for every line gave no confidence at all; that is "unknown", not "low".
        val known = u.map { it.confidence }.filter { it > 0f }
        if (known.isNotEmpty() && known.average() < LOW_CONFIDENCE) return Outcome.NOT_CLEAR
        return Outcome.READ
    }

    fun toWire(lines: List<Line>): Map<String, Any?> {
        val outcome = classify(lines)
        val u = usable(lines)
        return if (outcome == Outcome.READ) mapOf(
            "ok" to true,
            "outcome" to outcome.wire,
            "text" to u.joinToString("\n") { it.text },
            "lines" to u.map { mapOf("text" to it.text, "confidence" to it.confidence.toDouble()) }
        ) else mapOf("ok" to true, "outcome" to outcome.wire)
    }

    fun failure(code: String): Map<String, Any?> = mapOf("ok" to false, "errorCode" to code)

    fun failureCode(isModelUnavailable: Boolean): String =
        if (isModelUnavailable) "ocr_model_unavailable" else "ocr_failed"
}

/**
 * On-device Latin text recognition (bundled ML Kit model: offline, no Play services).
 * Answers exactly once through [onDone] on the calling thread's looper (main).
 */
class ScreenTextReader {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun read(bitmap: Bitmap, onDone: (Map<String, Any?>) -> Unit) {
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    val lines = text.textBlocks.flatMap { b ->
                        b.lines.map { ScreenTextRules.Line(it.text, it.confidence) }
                    }
                    onDone(ScreenTextRules.toWire(lines))
                }
                .addOnFailureListener { e ->
                    android.util.Log.w("ScreenText", "recognition failed: ${e.javaClass.simpleName}")
                    val unavailable = e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE
                    onDone(ScreenTextRules.failure(ScreenTextRules.failureCode(unavailable)))
                }
        } catch (e: Throwable) {
            android.util.Log.w("ScreenText", "recognizer did not start: ${e.javaClass.simpleName}")
            onDone(ScreenTextRules.failure("ocr_failed"))
        }
    }
}
