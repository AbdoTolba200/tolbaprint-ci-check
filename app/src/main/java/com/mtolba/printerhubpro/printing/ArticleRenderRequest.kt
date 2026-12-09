package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.ReaderLayout

/**
 * 52.19b: the reader's page settings, read from the bridge call and carried to the renderer.
 *
 * Before this, the op `renderArticleToPdf` took a title and the paragraphs and nothing else, so
 * [ArticlePdfRenderer.render] always ran on its default layout: the page width the person chose reached
 * `ArticleExtractor.estimatePages` and never reached the file. The card could promise a page count for a
 * page the PDF would never have, because the PDF was always A4.
 *
 * The argument names are the ones `estimateArticlePages` already uses - marginMm, fontPt, pageWidthMm - so
 * the estimate and the file are told the same thing by the same caller.
 */
data class ArticleRenderRequest(
    val title: String,
    val paragraphs: List<String>,
    val layout: ReaderLayout
)

/** A rendered article as the bridge reports it, kept free of Android types so the handler can be tested on a JVM. */
data class ArticleRenderReply(val path: String, val pages: Int)

/** What a `renderArticleToPdf` call asked for: a page to lay out, or the reason nothing will be laid out. */
sealed interface ArticleRenderAsk {
    data class Render(val request: ArticleRenderRequest) : ArticleRenderAsk

    data class Refuse(val reason: String) : ArticleRenderAsk

    companion object {
        const val NO_TEXT = "NO_TEXT"
        const val BAD_LAYOUT = "BAD_LAYOUT"

        fun of(args: Map<String, *>): ArticleRenderAsk {
            val paragraphs = ((args["paragraphs"] as? List<*>) ?: emptyList<Any?>())
                .filterIsInstance<String>()
                .filter { it.isNotBlank() }
            if (paragraphs.isEmpty()) return Refuse(NO_TEXT)
            val layout = layoutFrom(args) ?: return Refuse(BAD_LAYOUT)
            return Render(ArticleRenderRequest((args["title"] as? String).orEmpty(), paragraphs, layout))
        }

        /**
         * The layout the call asked for: its own numbers where it sent them, the model's defaults where it did
         * not. Null when a number is not a number, or when the numbers describe a page the engine would refuse
         * ([ReaderLayout.valid]) - the call is refused rather than printed at A4, because a person who asked
         * for a narrower page and got A4 has been told something untrue about their own print.
         */
        fun layoutFrom(args: Map<String, *>): ReaderLayout? {
            val defaults = ReaderLayout()
            val layout = ReaderLayout(
                marginMm = intArg(args, "marginMm", defaults.marginMm) ?: return null,
                fontPt = intArg(args, "fontPt", defaults.fontPt) ?: return null,
                pageWidthMm = intArg(args, "pageWidthMm", defaults.pageWidthMm) ?: return null
            )
            return if (layout.valid) layout else null
        }

        /** A channel can send 150.0 for 150; a string is not a number the host should guess at. */
        private fun intArg(args: Map<String, *>, name: String, fallback: Int): Int? =
            when (val value = args[name]) {
                null -> fallback
                is Int -> value
                is Number -> value.toInt()
                else -> null
            }
    }
}

/**
 * The body of the `renderArticleToPdf` op, with the renderer handed in.
 *
 * The renderer is a parameter rather than a direct call so this exact path can be driven on a JVM: a test
 * hands in a renderer that records the [ArticleRenderRequest] it was given, which is how "the width the
 * person chose reaches the file" is witnessed without producing PDF bytes (PdfDocument cannot start a page
 * in a JVM test - ArabicRenderArtifactTest.kt:21). Reading the MediaBox out of the produced bytes is the
 * instrumented lane's witness, not this one.
 */
object ArticleRenderBridge {
    fun handle(
        args: Map<String, *>,
        render: (ArticleRenderRequest) -> ArticleRenderReply
    ): Map<String, Any?> = when (val ask = ArticleRenderAsk.of(args)) {
        is ArticleRenderAsk.Refuse -> mapOf("ok" to false, "reason" to ask.reason)
        is ArticleRenderAsk.Render -> {
            val rendered = render(ask.request)
            mapOf(
                "ok" to true,
                "outputPath" to rendered.path,
                "pages" to rendered.pages
            )
        }
    }
}
