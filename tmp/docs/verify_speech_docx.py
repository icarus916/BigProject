from pathlib import Path
import sys

from docx import Document
from docx.oxml.ns import qn


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_speech_docx import SPEAKERS  # noqa: E402


path = ROOT / "output" / "小蓝书项目答辩汇报稿.docx"
doc = Document(path)
section = doc.sections[0]

assert section.page_width.twips == 12240
assert section.page_height.twips == 15840
assert all(
    value.twips == 1440
    for value in (section.top_margin, section.right_margin, section.bottom_margin, section.left_margin)
)
assert section.header_distance.twips in (708, 709)
assert section.footer_distance.twips in (708, 709)

assert doc.styles["Normal"].font.size.pt == 11
assert doc.styles["Heading 1"].font.size.pt == 16
assert doc.styles["Heading 2"].font.size.pt == 13

assert len(doc.tables) == 1
table = doc.tables[0]
assert len(table.rows) == 7
assert len(table.columns) == 3
tblpr = table._tbl.tblPr
assert tblpr.find(qn("w:tblW")).get(qn("w:w")) == "9360"
assert tblpr.find(qn("w:tblInd")).get(qn("w:w")) == "120"
grid = [int(col.get(qn("w:w"))) for col in table._tbl.tblGrid]
assert grid == [2160, 1152, 6048]
for row in table.rows:
    widths = [int(cell._tc.get_or_add_tcPr().find(qn("w:tcW")).get(qn("w:w"))) for cell in row.cells]
    assert widths == grid

document_text = "\n".join(p.text for p in doc.paragraphs)
for name in ("陈剑明", "赵杰", "胡竞文", "时政峰", "缪延瑞", "谷炳桥"):
    assert name in document_text
assert ":codex-file-citation" not in document_text
assert "PLACEHOLDER" not in document_text

speech_text = "".join(
    paragraph
    for speaker in SPEAKERS
    for paragraph in speaker["paragraphs"] + ([speaker["transition"]] if speaker["transition"] else [])
)
assert 1600 <= len(speech_text) <= 1800

print(f"audit=pass")
print(f"speech_chars={len(speech_text)}")
print(f"tables={len(doc.tables)}")
print(f"paragraphs={len(doc.paragraphs)}")
