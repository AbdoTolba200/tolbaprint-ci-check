from pathlib import Path
from reportlab.pdfgen.canvas import Canvas
from pypdf import PdfReader, PdfWriter
import hashlib, json
p=Path(__file__).resolve().parents[1]/"fixtures"
p.mkdir(exist_ok=True)
def make(path,label,pages=1):
    path.parent.mkdir(parents=True,exist_ok=True)
    c=Canvas(str(path))
    for i in range(pages):
        c.setFont("Helvetica",24);c.drawString(72,720,f"{label} PAGE {i+1}")
        c.rect(72,600,100+i*10,80);c.showPage()
    c.save()
make(p/"A"/"same.pdf","SYNTHETIC DOC A")
make(p/"B"/"same.pdf","SYNTHETIC DOC B")
make(p/"seven-pages.pdf","SYNTHETIC ORDER",7)
w=PdfWriter(clone_from=p/"seven-pages.pdf");w.encrypt("lab-only-password")
with (p/"encrypted.pdf").open("wb") as f:w.write(f)
(p/"truncated.pdf").write_bytes((p/"seven-pages.pdf").read_bytes()[:256])
(p/"empty.pdf").touch()
(p/"manifest.json").write_text(json.dumps({str(f.relative_to(p)):{"bytes":f.stat().st_size,"sha256":hashlib.sha256(f.read_bytes()).hexdigest()} for f in sorted(p.rglob("*.pdf"))},indent=2))
