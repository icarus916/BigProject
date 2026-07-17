from pathlib import Path

from pypdf import PdfReader


pdf_path = Path(__file__).resolve().parents[2] / "output" / "pdf" / "project_training_report.pdf"
reader = PdfReader(pdf_path)
text = "\n".join(page.extract_text() or "" for page in reader.pages)
keys = [
    "项目实训项目报告",
    "小蓝书",
    "陈剑明",
    "缪延瑞",
    "内容服务与智能推荐模块",
]

print(f"pages={len(reader.pages)}")
print(f"media_box={list(reader.pages[0].mediabox)}")
print("key_checks=" + ",".join(str(key in text) for key in keys))
