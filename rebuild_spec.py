from copy import deepcopy
import re
from pathlib import Path

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.style import WD_STYLE_TYPE
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_TABLE_ALIGNMENT, WD_CELL_VERTICAL_ALIGNMENT
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

SOURCE = Path(r"D:\TolbaPrint-Spec-v2.docx")
OUT = Path(r"D:\Projects\TolbaPrint\TolbaPrint_Final_Source_LiveMonitor_AIExpanded\TolbaPrint-Spec-v2-منظم.docx")

src = Document(SOURCE)
dst = Document()

section = dst.sections[0]
section.top_margin = Cm(2.2)
section.bottom_margin = Cm(2.1)
section.left_margin = Cm(2.3)
section.right_margin = Cm(2.3)

styles = dst.styles
normal = styles['Normal']
normal.font.name = 'Arial'
normal._element.rPr.rFonts.set(qn('w:ascii'), 'Arial')
normal._element.rPr.rFonts.set(qn('w:hAnsi'), 'Arial')
normal._element.rPr.rFonts.set(qn('w:cs'), 'Arial')
normal.font.size = Pt(10.5)
normal.paragraph_format.space_after = Pt(5)
normal.paragraph_format.line_spacing = 1.15

for name, size, before, after in [('Title', 22, 0, 12), ('Heading 1', 16, 18, 8), ('Heading 2', 13, 12, 5), ('Heading 3', 11.5, 8, 3)]:
    st = styles[name]
    st.font.name = 'Arial'
    st._element.rPr.rFonts.set(qn('w:ascii'), 'Arial')
    st._element.rPr.rFonts.set(qn('w:hAnsi'), 'Arial')
    st._element.rPr.rFonts.set(qn('w:cs'), 'Arial')
    st.font.size = Pt(size)
    st.font.bold = True
    st.font.color.rgb = RGBColor(0, 0, 0)
    st.paragraph_format.space_before = Pt(before)
    st.paragraph_format.space_after = Pt(after)
    st.paragraph_format.keep_with_next = True

# Word's built-in Title style can carry a theme border; remove it explicitly.
title_ppr = styles['Title']._element.get_or_add_pPr()
for border in list(title_ppr.findall(qn('w:pBdr'))):
    title_ppr.remove(border)

def set_rtl(paragraph, align=WD_ALIGN_PARAGRAPH.RIGHT):
    paragraph.alignment = align
    ppr = paragraph._p.get_or_add_pPr()
    bidi = OxmlElement('w:bidi')
    bidi.set(qn('w:val'), '1')
    ppr.append(bidi)

def set_cell_shading(cell, fill):
    tc_pr = cell._tc.get_or_add_tcPr()
    shd = OxmlElement('w:shd')
    shd.set(qn('w:fill'), fill)
    tc_pr.append(shd)

def set_cell_margins(cell, top=90, start=110, bottom=90, end=110):
    tc = cell._tc
    tcPr = tc.get_or_add_tcPr()
    tcMar = tcPr.first_child_found_in('w:tcMar')
    if tcMar is None:
        tcMar = OxmlElement('w:tcMar')
        tcPr.append(tcMar)
    for m, v in [('top', top), ('start', start), ('bottom', bottom), ('end', end)]:
        node = tcMar.find(qn(f'w:{m}'))
        if node is None:
            node = OxmlElement(f'w:{m}')
            tcMar.append(node)
        node.set(qn('w:w'), str(v))
        node.set(qn('w:type'), 'dxa')

def add_table_from(source_table):
    table = dst.add_table(rows=0, cols=len(source_table.columns))
    table.alignment = WD_TABLE_ALIGNMENT.CENTER
    table.style = 'Table Grid'
    for r_i, source_row in enumerate(source_table.rows):
        cells = table.add_row().cells
        for c_i, source_cell in enumerate(source_row.cells):
            cell = cells[c_i]
            cell.text = source_cell.text
            cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER
            set_cell_margins(cell)
            if r_i == 0:
                set_cell_shading(cell, '1F4E78')
            elif r_i % 2 == 0:
                set_cell_shading(cell, 'F2F7FB')
            for p in cell.paragraphs:
                set_rtl(p)
                p.paragraph_format.space_after = Pt(0)
                for run in p.runs:
                    run.font.name = 'Arial'
                    run._element.rPr.rFonts.set(qn('w:cs'), 'Arial')
                    run.font.size = Pt(9.5)
                    if r_i == 0:
                        run.font.bold = True
                        run.font.color.rgb = RGBColor(255, 255, 255)
    dst.add_paragraph().paragraph_format.space_after = Pt(2)

# Read source body in its true document order so both tables remain with their section.
items = []
table_by_id = {id(t._tbl): t for t in src.tables}
for child in src.element.body.iterchildren():
    tag = child.tag.rsplit('}', 1)[-1]
    if tag == 'p':
        text = ''.join(node.text or '' for node in child.iter() if node.tag.rsplit('}', 1)[-1] == 't')
        items.append(('p', text))
    elif tag == 'tbl':
        items.append(('t', table_by_id.get(id(child))))

# The first 59 paragraphs are the old cover and obsolete contents list.
content_items = items[59:]
main_re = re.compile(r'^(\d+)\.\s+(?!\d)')
sub_re = re.compile(r'^\d+\.\d+')
sections = {}
current = None
for kind, value in content_items:
    if kind == 'p' and value.strip():
        m = main_re.match(value.strip())
        if m:
            current = int(m.group(1))
            sections[current] = [('heading', value.strip())]
            continue
    if current is not None:
        sections[current].append((kind, value))

# Topic-based reassembly. Testing and acceptance stay last by explicit requirement.
groups = [
    ('1. الرؤية والحوكمة المعمارية', [0, 1, 2, 47, 48, 49]),
    ('2. الطابعات واكتشاف الأجهزة وإدارتها', [3, 4, 5, 6, 15, 46, 51]),
    ('3. المستندات والإعدادات وتجربة الطباعة', [7, 8, 9, 10, 11, 14, 16, 17, 18, 29, 30, 31, 32, 33, 34]),
    ('4. التشخيص والمساعدة الذكية', [12, 13, 35]),
    ('5. تجربة المستخدم والإعدادات والتكامل', [19, 20, 21, 36, 45, 50, 52]),
    ('6. الأمان والطباعة المتخصصة', [22, 42, 43, 44]),
    ('7. الإطلاق والتشغيل والتقارير', [23, 25, 27, 28, 39, 40]),
    ('8. الاختبارات وضمان الجودة ومعايير القبول', [24, 26, 37, 38, 41]),
]

def clean_heading(text):
    return re.sub(r'^\d+\.\s*', '', text).strip()

def looks_like_label(text):
    return text.endswith(':') or text in {'المشكلة', 'الحل المقترح', 'معيار القبول', 'حدود ما يجوز ادعاؤه', 'مسؤولياتها:', 'مسؤول عن:', 'يجب توفير:'}

# Title page
p = dst.add_paragraph(style='Title')
p.add_run('مواصفة TolbaPrint للمنتج والهندسة')
set_rtl(p, WD_ALIGN_PARAGRAPH.CENTER)
for border in list(p._p.get_or_add_pPr().findall(qn('w:pBdr'))):
    p._p.get_or_add_pPr().remove(border)
p = dst.add_paragraph('منصة طباعة محمولة موحدة لنظام Android')
set_rtl(p, WD_ALIGN_PARAGRAPH.CENTER)
p.paragraph_format.space_after = Pt(18)

p = dst.add_paragraph('الغرض من هذا المستند')
p.style = 'Heading 1'
set_rtl(p)
p = dst.add_paragraph('يوحّد هذا المستند متطلبات المنتج والهندسة والتنفيذ في بنية مترابطة. جُمعت البنود المتداخلة داخل أقسامها الوظيفية، ونُقلت جميع متطلبات الاختبار والتحقق ومعايير القبول إلى القسم الأخير لتكون مرجع التسليم النهائي.')
set_rtl(p)

p = dst.add_paragraph('هيكل المستند')
p.style = 'Heading 1'
set_rtl(p)
for title, _ in groups:
    p = dst.add_paragraph(style='List Bullet')
    p.add_run(title)
    set_rtl(p)

for group_title, nums in groups:
    p = dst.add_paragraph(group_title, style='Heading 1')
    set_rtl(p)
    for num in nums:
        block = sections.get(num)
        if not block:
            continue
        original_heading = block[0][1]
        p = dst.add_paragraph(clean_heading(original_heading), style='Heading 2')
        set_rtl(p)
        for kind, value in block[1:]:
            if kind == 't':
                if value is not None:
                    add_table_from(value)
                continue
            text = value.strip()
            if not text:
                continue
            if sub_re.match(text):
                p = dst.add_paragraph(clean_heading(text), style='Heading 3')
                set_rtl(p)
            elif looks_like_label(text):
                p = dst.add_paragraph()
                p.add_run(text).bold = True
                set_rtl(p)
            else:
                # Compact source fragments read naturally as bullets; full statements stay as prose.
                style = 'List Bullet' if len(text) < 85 and not text.endswith(('.', '؟', '!', '…')) else 'Normal'
                p = dst.add_paragraph(style=style)
                p.add_run(text)
                set_rtl(p)

# Footer page number field.
footer = section.footer.paragraphs[0]
set_rtl(footer, WD_ALIGN_PARAGRAPH.CENTER)
footer.add_run('TolbaPrint  |  ')
fld = OxmlElement('w:fldSimple')
fld.set(qn('w:instr'), 'PAGE')
footer._p.append(fld)

dst.core_properties.title = 'مواصفة TolbaPrint للمنتج والهندسة'
dst.core_properties.subject = 'مواصفة منتج وهندسة مرتبة'
dst.save(OUT)
print(OUT)
