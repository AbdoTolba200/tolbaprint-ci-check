package com.mtolba.printerhubpro.document

/**
 * What a slide actually contains, in the terms a renderer needs.
 *
 * Row 8.55 asks the host to draw slides into images. [PptxSlideReader] answers "which slides, in what order,
 * which are hidden, and what is the first line of text" - it reads no geometry at all. This file is the model
 * between the two: the slide size, every shape in document order with its box, its solid fill, its paragraphs
 * and runs, and a picture's relationship id.
 *
 * The model is deliberately narrow. Anything outside that set is kept and named in [SlideShape.notes] or as an
 * [SlideShape.Unmodelled], never dropped, because the renderer's approximate mark depends on knowing what it did
 * not get: a page that silently loses a chart looks finished and is not.
 */
data class SlideRect(val xEmu: Int, val yEmu: Int, val widthEmu: Int, val heightEmu: Int) {
    val widthPt: Float get() = widthEmu / EMU_PER_POINT
    val heightPt: Float get() = heightEmu / EMU_PER_POINT
    val leftPt: Float get() = xEmu / EMU_PER_POINT
    val topPt: Float get() = yEmu / EMU_PER_POINT

    companion object {
        /** 914400 EMU per inch, 72 points per inch. */
        const val EMU_PER_POINT = 12700f
        val ZERO = SlideRect(0, 0, 0, 0)
    }
}

enum class SlideAlign { LEFT, CENTER, RIGHT, JUSTIFY, UNKNOWN }

/** One run of text with the formatting it carries, or null where the file did not say. */
data class SlideRun(val text: String, val sizePt: Float?, val colorArgb: Int?)

/** One paragraph. Alignment belongs to the paragraph, not to its runs. */
data class SlideParagraph(val align: SlideAlign, val runs: List<SlideRun>) {
    val text: String get() = runs.joinToString("") { it.text }
}

sealed class SlideShape {
    abstract val name: String?
    abstract val rect: SlideRect

    /** What this shape carried that the model does not represent, in words, for the renderer's mark. */
    abstract val notes: List<String>

    /** A shape whose box, solid fill and paragraphs the model understands. */
    data class Text(
        override val name: String?,
        override val rect: SlideRect,
        val fillArgb: Int?,
        val paragraphs: List<SlideParagraph>,
        override val notes: List<String> = emptyList(),
    ) : SlideShape()

    /** A picture, kept by relationship id; resolving it to bytes is the renderer's job. */
    data class Picture(
        override val name: String?,
        override val rect: SlideRect,
        val relId: String?,
        override val notes: List<String> = emptyList(),
    ) : SlideShape()

    /**
     * A shape the model does not draw - a group, a table or chart frame, a connector - kept with whatever text it
     * carried, so the renderer can put that text on the page under its approximate mark instead of a blank area.
     */
    data class Unmodelled(
        override val name: String?,
        override val rect: SlideRect,
        val why: String,
        val paragraphs: List<SlideParagraph> = emptyList(),
    ) : SlideShape() {
        override val notes: List<String> get() = listOf(why)
    }
}

data class SlidePage(
    val number: Int,
    val partName: String,
    val hidden: Boolean,
    val widthEmu: Int,
    val heightEmu: Int,
    val shapes: List<SlideShape>,
) {
    /** Every shape that lost something, named with what it lost. Empty means the page was fully understood. */
    val unmodelled: List<String>
        get() = shapes.filter { it.notes.isNotEmpty() }
            .map { shape -> "${shape.name ?: "unnamed shape"}: ${shape.notes.joinToString(", ")}" }

    val approximate: Boolean get() = unmodelled.isNotEmpty()
}

/** The parse result. A deck that cannot be read says why; it never throws and never returns a half deck. */
sealed class SlideGeometry {
    data class Deck(val widthEmu: Int, val heightEmu: Int, val slides: List<SlidePage>) : SlideGeometry()
    data class Failed(val reason: String) : SlideGeometry()

    companion object {
        /** PowerPoint's own default for a 4:3 deck, used when presentation.xml states no sldSz. */
        const val DEFAULT_WIDTH_EMU = 9144000
        const val DEFAULT_HEIGHT_EMU = 6858000
    }
}
