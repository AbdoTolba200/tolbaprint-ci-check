"""What a document's own bytes say about it.

One counting rule, used by the simulator's job record and by the capture reader, so
the number a witness compares is the same number whichever side produced it.

The rule refuses rather than guesses. A generated PDF lists one /Type /Page object per
page; a PDF that compresses its object stream hides them, and then this returns None
instead of a count. A wrong page count would close a row about page counts with a
guess, which is worse than leaving the row open.
"""


def pdf_pages(data):
    """Pages, counted from the PDF's own page objects. None when they are not visible."""
    if not data or not data.startswith(b"%PDF-"):
        return None
    pages = data.count(b"/Type /Page") + data.count(b"/Type/Page")
    nested = data.count(b"/Type /Pages") + data.count(b"/Type/Pages")
    total = pages - nested
    return total if total > 0 else None
