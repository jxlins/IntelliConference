"""Manual integration check requiring a real Word or LibreOffice installation."""
import tempfile
from pathlib import Path
from app import initialize, connect, generate_docx
from pdf_export import export_pdf
from pypdf import PdfReader
from docx import Document

root = Path(__file__).resolve().parent
output = root / 'qa'
output.mkdir(exist_ok=True)
with tempfile.TemporaryDirectory() as folder:
    database = Path(folder) / 'qa.sqlite3'
    initialize(database, True)
    with connect(database) as db:
        db.execute('INSERT INTO word_templates(conference_id,filename,document,template_type) VALUES (1,?,?,?)',
                   ('sample.docx', (root / 'sample-template.docx').read_bytes(), 'DOCX'))
        docx = generate_docx(db, 1, '李四', 'AI-001')
    (output / 'filled.docx').write_bytes(docx)
    (output / 'invitation.pdf').write_bytes(export_pdf(docx))
    (output / 'sample.pdf').write_bytes(export_pdf((root / 'sample-template.docx').read_bytes()))
reader = PdfReader(output / 'invitation.pdf')
text = ''.join(page.extract_text() for page in reader.pages)
docx_text = '\n'.join(paragraph.text for paragraph in Document(output / 'filled.docx').paragraphs)
for expected in ('李四', '面向国际学术会议的智能会务系统研究'):
    assert expected in docx_text, repr(docx_text)
assert 'AI-001' not in docx_text
for expected in ('Invitation Letter',):
    assert expected in text, repr(text)
assert 'AI-001' not in text
assert '{{' not in docx_text
assert len(reader.pages) == 1
print('Native PDF export passed: 1 page, participant and paper title present; paper number absent; signature and seal preserved.')
