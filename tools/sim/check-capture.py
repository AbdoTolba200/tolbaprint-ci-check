#!/usr/bin/env python3
"""Read what the app actually sent, and say what it is.

The simulator can keep the bytes the app sends (cli.py serve --capture-dir): the IPP
request body, the document, its format, its size and its sha256. This reads that
directory and answers the questions a row asks about produced bytes - what format is
it, how many pages, was it truncated - so a row about the conversion can be closed
without a printer.

What it will not do: judge whether a page looks like the slide it came from. That is a
comparison against the source, and a tolerance invented here would close a fidelity
row that nobody had looked at.

    python3 check-capture.py --capture-dir artifacts/capture --out artifacts/capture-report.json

Exit codes: 0 when a document was found and read, 2 when the directory holds no
document at all (nothing was sent, or the capture flag was not on), 3 on a bad
argument. A missing document is not a pass: a report that says "no document" is the
only honest output when there is no document.
"""

import argparse
import glob
import hashlib
import json
import os
import sys

MAGIC = [
    (b"%PDF-", "pdf"),
    (b"\xff\xd8\xff", "jpeg"),
    (b"\x89PNG\r\n\x1a\n", "png"),
    (b"GIF87a", "gif"),
    (b"GIF89a", "gif"),
    (b"PK\x03\x04", "zip-container"),   # docx, pptx, odt: a container, not a page
    (b"%!PS", "postscript"),
]


def sniff(data):
    for magic, name in MAGIC:
        if data.startswith(magic):
            return name, magic.decode("latin-1")
    return "unknown", data[:8].hex()


def pdf_pages(data):
    """Pages, counted from the PDF's own page objects.

    A generated PDF lists one /Type /Page object per page. A PDF that compresses its
    object stream hides them, and then this returns None rather than a number: a wrong
    page count would close a row about page counts with a guess.
    """
    if not data.startswith(b"%PDF-"):
        return None
    pages = data.count(b"/Type /Page") + data.count(b"/Type/Page")
    nested = data.count(b"/Type /Pages") + data.count(b"/Type/Pages")
    total = pages - nested
    return total if total > 0 else None


def siblings(path):
    """The parsed sidecar the capture writes next to each payload, when there is one."""
    base = os.path.splitext(path)[0]
    for candidate in (base + ".json", os.path.splitext(path)[0] + ".json"):
        if os.path.exists(candidate):
            try:
                with open(candidate, encoding="utf-8") as handle:
                    return json.load(handle)
            except (OSError, ValueError):
                return {}
    return {}


def collect(capture_dir):
    found = []
    for pattern in ("ipp/*.document", "raw/*.bin", "lpd/*.bin"):
        for path in sorted(glob.glob(os.path.join(capture_dir, pattern))):
            with open(path, "rb") as handle:
                data = handle.read()
            if not data:
                continue
            sidecar = siblings(path)
            found.append({
                "path": os.path.relpath(path, capture_dir),
                "bytes": len(data),
                "sha256": hashlib.sha256(data).hexdigest(),
                "format": sniff(data)[0],
                "magic": sniff(data)[1],
                "pdf_pages": pdf_pages(data),
                "truncated": bool(sidecar.get("truncated", False)),
                "sidecar": {key: sidecar[key] for key in
                            ("operation", "document-format", "job-id")
                            if key in sidecar},
            })
    return found


def pick(documents):
    """The document a print job carried: the last one, since a run may send several."""
    for entry in reversed(documents):
        if entry["format"] in ("pdf", "jpeg", "png", "postscript"):
            return entry
    return documents[-1] if documents else None


def render(report):
    out = ["# What the app sent", ""]
    if not report["documents"]:
        out.append("No document was captured. Either the run sent nothing, or the "
                   "simulator was started without --capture-dir. This is not a pass.")
        return "\n".join(out) + "\n"
    out.append("| file | bytes | format | pages | truncated | sha256 |")
    out.append("|---|---|---|---|---|---|")
    for entry in report["documents"]:
        out.append("| `%s` | %d | %s | %s | %s | `%s` |" % (
            entry["path"], entry["bytes"], entry["format"],
            entry["pdf_pages"] if entry["pdf_pages"] is not None else "not readable",
            "yes" if entry["truncated"] else "no", entry["sha256"][:16]))
    out.append("")
    out.append("A page count comes from the PDF's own page objects. It is a count, not a "
               "comparison: nothing here says a page looks like the slide it came from.")
    return "\n".join(out) + "\n"


def selftest():
    import tempfile
    failures = []
    ran = []

    def check(name, ok, detail=""):
        ran.append(name)
        print("  %s  %s%s" % ("PASS" if ok else "FAIL", name, "" if ok else "  " + str(detail)))
        if not ok:
            failures.append(name)

    root = tempfile.mkdtemp(prefix="capture-selftest-")
    ipp = os.path.join(root, "ipp")
    os.makedirs(ipp)

    three_page = (b"%PDF-1.7\n1 0 obj\n<< /Type /Pages /Count 3 >>\nendobj\n"
                  + b"2 0 obj\n<< /Type /Page /Parent 1 0 R >>\nendobj\n" * 3
                  + b"%%EOF\n")
    with open(os.path.join(ipp, "003-Print-Job.document"), "wb") as handle:
        handle.write(three_page)
    with open(os.path.join(ipp, "003-Print-Job.json"), "w", encoding="utf-8") as handle:
        json.dump({"operation": "Print-Job", "document-format": "application/pdf",
                   "truncated": False}, handle)

    report = {"documents": collect(root)}
    report["picked"] = pick(report["documents"])
    check("a PDF document is found and named a PDF",
          report["picked"]["format"] == "pdf", report["picked"]["format"])
    check("its page count is the three pages it declares",
          report["picked"]["pdf_pages"] == 3, report["picked"]["pdf_pages"])
    check("a /Pages node is not counted as a page",
          report["picked"]["pdf_pages"] != 4, report["picked"]["pdf_pages"])
    check("its sha256 is the sha256 of the bytes",
          report["picked"]["sha256"] == hashlib.sha256(three_page).hexdigest())
    page = render(report)
    check("the page names the format and the count", "pdf" in page and "| 3 |" in page)

    jpeg = b"\xff\xd8\xff\xe0" + b"\x00" * 40
    with open(os.path.join(ipp, "004-Print-Job.document"), "wb") as handle:
        handle.write(jpeg)
    report = {"documents": collect(root)}
    report["picked"] = pick(report["documents"])
    check("a JPEG document is named a JPEG",
          report["picked"]["format"] == "jpeg", report["picked"]["format"])
    check("a JPEG has no page count to report",
          report["picked"]["pdf_pages"] is None, report["picked"]["pdf_pages"])

    with open(os.path.join(ipp, "005-Print-Job.document"), "wb") as handle:
        handle.write(b"")
    report = {"documents": collect(root)}
    report["picked"] = pick(report["documents"])
    check("an empty payload is not reported as a document",
          report["picked"]["bytes"] > 0 and report["picked"]["path"].endswith("004-Print-Job.document"),
          report["picked"]["path"])

    empty = tempfile.mkdtemp(prefix="capture-selftest-empty-")
    report = {"documents": collect(empty)}
    report["picked"] = pick(report["documents"])
    check("no document gives no pick, not a guess", report["picked"] is None)
    check("the page says so in words",
          "not a pass" in render({"documents": []}))

    with open(os.path.join(ipp, "003-Print-Job.json"), "w", encoding="utf-8") as handle:
        json.dump({"truncated": True}, handle)
    report = {"documents": collect(root)}
    flagged = [entry for entry in report["documents"] if entry["path"].endswith("003-Print-Job.document")]
    check("a capture the sidecar marks truncated is reported truncated",
          bool(flagged) and flagged[0]["truncated"] is True, flagged)

    hidden = b"%PDF-1.7\n<< /Type /ObjStm >>\n%%EOF\n"
    check("a PDF with no readable page objects reports no count, not zero",
          pdf_pages(hidden) is None, pdf_pages(hidden))

    print("\n%d checks, %d failed" % (len(ran), len(failures)))
    return 0 if not failures else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--capture-dir", default="artifacts/capture")
    parser.add_argument("--out", default=None, help="write the report here as JSON")
    parser.add_argument("--summary", action="store_true", help="print the markdown page")
    parser.add_argument("--selftest", action="store_true")
    args = parser.parse_args()

    if args.selftest:
        return selftest()

    documents = collect(args.capture_dir)
    report = {"capture_dir": args.capture_dir, "documents": documents,
              "picked": pick(documents)}
    page = render(report)
    if args.out:
        os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as handle:
            json.dump(report, handle, indent=2, sort_keys=True)
            handle.write("\n")
    print(page if args.summary else json.dumps(report, indent=2, sort_keys=True))
    return 0 if documents else 2


if __name__ == "__main__":
    sys.exit(main())
