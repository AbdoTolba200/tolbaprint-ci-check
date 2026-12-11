package com.mtolba.printerhubpro.printing

import java.io.File

/**
 * Was the document this app just rendered the document it was asked for?
 *
 * The page-range filter renders each selected page of a source into a new file: a person who asks for pages 2 to
 * 6 of a twelve-page document asked for five pages, and a render that writes four has spent paper and lost a
 * page. Nothing asked that question before. The count the person asked for is known without reading anything -
 * it is how many pages the filter was told to copy - and the count the file really holds is read back out of the
 * bytes that were just written, so a writer that starts five pages and finishes four is caught at the moment it
 * happens rather than on the paper.
 *
 * Why a separate door from [DocumentIdentity.verifyPageCount]: that one answers the same question for a file the
 * app is about to send, and this one is called at the moment of writing, by the code that did the writing, with
 * the number it intended. Same reader, same answer type, same policy - [DocumentSendPolicy] decides, and only a
 * short count refuses.
 *
 * A file this reader cannot read is [DocumentIdentity.Check.Unreadable], which the policy turns into a warning:
 * a render this app made and cannot parse is worth saying out loud, and it is not a page that went missing. It
 * is never a pass.
 */
object RenderedDocumentCheck {

    fun of(rendered: File, expectedPages: Int): DocumentIdentity.Check {
        if (!rendered.isFile) return DocumentIdentity.Check.Unreadable(DocumentIdentity.UNREADABLE_NO_PAGE_OBJECTS)
        val bytes = runCatching { rendered.readBytes() }.getOrNull()
            ?: return DocumentIdentity.Check.Unreadable(DocumentIdentity.UNREADABLE_NO_PAGE_OBJECTS)
        return DocumentIdentity.verifyPageCount(bytes, expectedPages)
    }
}
