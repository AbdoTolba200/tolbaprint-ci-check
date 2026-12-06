package com.mtolba.printerhubpro.camera

/**
 * Row 52.26 (section 52, group 4: copy): the pages the camera collected, sent as one ordinary print job.
 *
 * [ScanPageSet] already refused an empty set and every choice the printer did not report, and it already
 * handed the accepted pages to a [PrintEngineGate]. Nothing in the app called it: the copy screen was only
 * ever built in tests and no bridge op reached the engine. This is the caller's decision half - the op
 * `submitCopyPages` asks it first, and only an accepted set is composed and sent, so a refused choice
 * cannot reach the printer.
 */
object CopyJob {

    sealed class Decision {
        /** The set and the choice passed every check; [pages] is what the engine is given, in order. */
        data class Accepted(val pages: List<ScanPage>, val choice: CopyChoice) : Decision()

        /** Nothing is composed and nothing is sent. [code] is the reason the screen shows. */
        data class Refused(val code: String) : Decision()
    }

    /** The gate's only job here is to record what [ScanPageSet.submit] accepted, so the op sends exactly that. */
    private class Recorder : PrintEngineGate {
        var acceptedPages: List<ScanPage>? = null
        var acceptedChoice: CopyChoice? = null

        override fun submit(pages: List<ScanPage>, choice: CopyChoice): String? {
            acceptedPages = pages
            acceptedChoice = choice
            return null
        }
    }

    /**
     * [pagePaths] are the photos the camera saved, in the order the user arranged them. Blank entries are
     * dropped rather than becoming an unreadable page; a set that ends up empty is refused by the set itself.
     */
    fun decide(
        pagePaths: List<String>,
        choice: CopyChoice,
        caps: ReportedCopyCapabilities?
    ): Decision {
        val pages = pagePaths.map { it.trim() }.filter { it.isNotEmpty() }
            .mapIndexed { index, path -> ScanPage(id = "copy-$index", path = path) }
        val recorder = Recorder()
        return when (val submitted = ScanPageSet(pages).submit(choice, caps, recorder)) {
            CopySubmit.Sent -> Decision.Accepted(recorder.acceptedPages ?: pages, recorder.acceptedChoice ?: choice)
            is CopySubmit.Rejected -> Decision.Refused(submitted.code)
        }
    }
}
