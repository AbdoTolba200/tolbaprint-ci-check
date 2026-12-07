package com.mtolba.printerhubpro.printing

import java.io.File

/**
 * Spec §35.1 / §35.2: the jobs the app has actually run, kept on disk so the weights the decision
 * engine scores with are learned from them and not from a guess.
 *
 * The format is one tab-separated line per finished job, appended as the job ends. It is deliberately
 * not JSON: this file is read and written on the send path, and a line that is half written must cost
 * one sample, not the whole history. A line that does not parse is skipped and the rest still load.
 *
 * [PrintUsageLearning.adjust] owns the arithmetic and the 0.5-2.0 bound; this class only remembers
 * what happened and asks for the weights. Nothing here is inferred: an outcome exists because a send
 * finished, and its success is the transport's answer, not the app's hope.
 */
class PrintUsageStore(
    private val file: File,
    /** 35.1: enough recent jobs to learn from, and a file that cannot grow without end. */
    private val maxOutcomes: Int = 200
) {

    /** Oldest first, as they happened. */
    fun outcomes(): List<PrintUsageLearning.Outcome> {
        if (!file.exists()) return emptyList()
        return runCatching { file.readLines() }.getOrDefault(emptyList())
            .mapNotNull { parse(it) }
            .takeLast(maxOutcomes)
    }

    /**
     * Appends one finished job. Called from the send path after the queue entry closes, so it must
     * not throw: a learning sample that cannot be written is not a reason to fail a print.
     */
    fun record(outcome: PrintUsageLearning.Outcome) {
        runCatching {
            file.parentFile?.mkdirs()
            file.appendText(encode(outcome) + "\n")
            trim()
        }
    }

    /** 35.5: [enabled] is the user's switch; off means the base weights and a note that says so. */
    fun adjustment(
        base: DecisionWeights = DecisionWeights.DEFAULT,
        enabled: Boolean = true
    ): PrintUsageLearning.Adjustment = PrintUsageLearning.adjust(base, outcomes(), enabled = enabled)

    /** The weights to score with next: the learned ones, already inside the 0.5-2.0 bound. */
    fun weights(enabled: Boolean = true): DecisionWeights = adjustment(enabled = enabled).weights

    /** 35.7: the line the UI shows next to a learned weight, with how old its sample is when [nowMs] is known. */
    fun describe(enabled: Boolean = true, nowMs: Long = 0L): String =
        PrintUsageLearning.describe(adjustment(enabled = enabled), nowMs)

    /** 35.4: repeated failures, from the same outcomes. */
    fun anomalies(): List<PrintUsageLearning.Anomaly> = PrintUsageLearning.anomalies(outcomes())

    private fun trim() {
        val lines = file.readLines()
        if (lines.size <= maxOutcomes) return
        val kept = lines.takeLast(maxOutcomes)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(kept.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) {
            file.writeText(kept.joinToString("\n", postfix = "\n"))
            tmp.delete()
        }
    }

    private fun encode(o: PrintUsageLearning.Outcome): String = listOf(
        clean(o.jobId),
        clean(o.printerId),
        if (o.chosenByUser) "1" else "0",
        if (o.succeeded) "1" else "0",
        o.durationMs?.toString() ?: "-",
        o.pages?.toString() ?: "-",
        o.failureCode?.let { clean(it) } ?: "-",
        o.atMs.toString()
    ).joinToString("\t")

    private fun parse(line: String): PrintUsageLearning.Outcome? {
        if (line.isBlank()) return null
        val f = line.split("\t")
        if (f.size < 8) return null
        return PrintUsageLearning.Outcome(
            jobId = f[0],
            printerId = f[1],
            chosenByUser = f[2] == "1",
            succeeded = f[3] == "1",
            durationMs = f[4].toLongOrNull(),
            pages = f[5].toIntOrNull(),
            failureCode = f[6].takeIf { it != "-" },
            atMs = f[7].toLongOrNull() ?: 0L
        )
    }

    private fun clean(value: String): String = value.replace('\t', ' ').replace('\n', ' ')
}
