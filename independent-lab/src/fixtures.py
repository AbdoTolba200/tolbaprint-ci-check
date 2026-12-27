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
# Synthetic bilingual content with independently extractable per-page Latin
# markers and actual shaped Arabic image. No real documents or external data.
from PIL import Image,ImageDraw,ImageFont,features
from reportlab.lib.utils import ImageReader
from reportlab.lib.pagesizes import A4
def make_mixed(path):
    font_path=Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")
    font=ImageFont.truetype(str(font_path),36)
    c=Canvas(str(path),pagesize=A4)
    for i in range(1,8):
        c.setFont("Helvetica",25)
        c.drawString(72,760,f"SYNTHETIC MIXED PAGE {i}")
        img=Image.new("RGB",(700,90),"white")
        draw=ImageDraw.Draw(img)
        if features.check("raqm"):
            draw.text((650,20),"صفحة اختبار عربية "+str(i),fill="black",font=font,direction="rtl",language="ar",anchor="ra")
        else:
            draw.text((20,20),str(i)+" ﺔﻴﺑﺮﻋ ﺭﺎﺒﺘﺧﺍ ﺔﺤﻔﺻ",fill="black",font=font)
        c.drawImage(ImageReader(img),72,660,width=450,height=58)
        c.setFillColorRGB((i%3)/2,((i+1)%3)/2,((i+2)%3)/2)
        c.rect(72,580,40*i,50,fill=1,stroke=0)
        c.showPage()
    c.save()
make_mixed(p/"mixed-seven.pdf")
w=PdfWriter(clone_from=p/"seven-pages.pdf");w.encrypt("lab-only-password")
with (p/"encrypted.pdf").open("wb") as f:w.write(f)
(p/"truncated.pdf").write_bytes((p/"seven-pages.pdf").read_bytes()[:256])
(p/"empty.pdf").touch()
(p/"manifest.json").write_text(json.dumps({str(f.relative_to(p)):{"bytes":f.stat().st_size,"sha256":hashlib.sha256(f.read_bytes()).hexdigest()} for f in sorted(p.rglob("*.pdf"))},indent=2))
