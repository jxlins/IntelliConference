import base64
import io
import json
import sqlite3
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path
from zipfile import ZipFile
from unittest.mock import patch
from app import Handler, LocalServer, initialize, connect, eligibility, generate_docx, prepare_invitation, save_conference, list_conferences
from word_template import validate_docx, fill_docx, parse_xml, NS
from pdf_template import validate_pdf_template, fill_pdf_template
from manage_data import import_papers
from excel_import import import_excel
from pypdf import PdfReader
from reportlab.pdfgen import canvas

SAMPLE = Path(__file__).with_name('sample-template.docx').read_bytes()
PDF_SAMPLE = Path(__file__).with_name('sample-template.pdf').read_bytes()
EXCEL_SAMPLE = Path(__file__).with_name('papers-example.xlsx').read_bytes()


def changed_docx(data, part, modify):
    output = io.BytesIO()
    with ZipFile(io.BytesIO(data)) as source, ZipFile(output, 'w') as dest:
        for info in source.infolist():
            content = source.read(info.filename)
            dest.writestr(info, modify(content) if info.filename == part else content)
    return output.getvalue()


def document_text(data, part='word/document.xml'):
    with ZipFile(io.BytesIO(data)) as source:
        return ''.join(parse_xml(source.read(part)).xpath('//w:t/text()', namespaces=NS))


class InvitationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.path = Path(self.temp.name) / 'test.sqlite3'
        initialize(self.path, True)
        self.db = connect(self.path)
        self.db.execute('INSERT INTO word_templates(conference_id,filename,document,template_type) VALUES (1,?,?,?)',
                        ('sample.docx', SAMPLE, 'DOCX'))
        self.db.commit()

    def tearDown(self):
        self.db.close()
        self.temp.cleanup()

    def test_accepted_paper_matches_name_and_number(self):
        self.assertEqual(eligibility(self.db, 1, ' 李四 ', ' ai-001 ')['number'], 'AI-001')
        self.assertEqual(eligibility(self.db, 1, '张三', 'AI-001')['number'], 'AI-001')
        self.assertEqual(eligibility(self.db, 1, '张三', 'AI-002')['number'], 'AI-002')
        document = document_text(generate_docx(self.db, 1, '李四', 'AI-001'))
        self.assertIn('李四', document)
        self.assertIn('面向国际学术会议的智能会务系统研究', document)
        self.assertNotIn('AI-001', document)
        self.assertNotIn('{{', document)

    def test_no_match_and_sql_injection(self):
        self.assertIsNone(eligibility(self.db, 1, "' OR 1=1 --", 'AI-001'))
        self.assertIsNone(eligibility(self.db, 1, '张', 'AI-001'))
        self.assertIsNone(eligibility(self.db, 99, '张三', 'AI-001'))
        self.assertIsNone(eligibility(self.db, 1, '张三', "' OR 1=1 --"))

    def test_generation_requires_accepted_matching_paper(self):
        self.assertIsNone(eligibility(self.db, 1, '张三', 'AI-003'))
        for conference, name, number in [(1, '李四', 'AI-002'), (99, '张三', 'AI-001'), (1, '张三', 'AI-003')]:
            with self.assertRaises(ValueError):
                generate_docx(self.db, conference, name, number)

    def test_template_validation(self):
        for template in [b'', b'not a zip', changed_docx(SAMPLE, 'word/document.xml', lambda x: x.replace('文章标题'.encode(), '未知字段'.encode())),
                         changed_docx(SAMPLE, 'word/document.xml', lambda x: x.replace('文章标题}}'.encode(), '文章标题'.encode()))]:
            with self.assertRaises(ValueError):
                validate_docx(template)

    def test_untrusted_values_escape_and_single_pass(self):
        self.db.execute('UPDATE papers SET title=? WHERE id=1', ('<script>alert(1)</script>{{姓名}}',))
        result = generate_docx(self.db, 1, '李四', 'AI-001')
        document = document_text(result)
        self.assertIn('<script>alert(1)</script>', document)
        self.assertIn('{{姓名}}', document)
        with ZipFile(io.BytesIO(result)) as archive:
            self.assertIn(b'&lt;script&gt;', archive.read('word/document.xml'))

    def test_persistence_and_idempotent_seed(self):
        initialize(self.path, True)
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM authors').fetchone()[0], 4)
        self.assertEqual(self.db.execute("SELECT decision_status FROM papers WHERE number='AI-001'").fetchone()[0], 'ACCEPTED')

    def test_legacy_database_adds_decision_status_without_losing_papers(self):
        legacy = Path(self.temp.name) / 'legacy.sqlite3'
        db = sqlite3.connect(legacy)
        try:
            db.execute('CREATE TABLE papers(id INTEGER PRIMARY KEY, conference_id INTEGER NOT NULL, number TEXT NOT NULL, title TEXT NOT NULL, UNIQUE(conference_id,number))')
            db.execute("INSERT INTO papers VALUES (7,2,'OLD-7','Existing paper')")
            db.execute('CREATE TABLE word_templates(conference_id INTEGER PRIMARY KEY, filename TEXT NOT NULL, document BLOB NOT NULL)')
            db.execute("INSERT INTO word_templates VALUES (2,'old.docx',X'504B')")
            db.commit()
        finally:
            db.close()
        initialize(legacy)
        with connect(legacy) as db:
            row = db.execute("SELECT id,number,title,decision_status FROM papers WHERE id=7").fetchone()
            self.assertEqual(tuple(row), (7, 'OLD-7', 'Existing paper', 'PENDING'))
            template = db.execute('SELECT filename,document,template_type FROM word_templates WHERE conference_id=2').fetchone()
            self.assertEqual(tuple(template), ('old.docx', b'PK', 'DOCX'))

    def test_reference_header_images_and_styles_survive(self):
        result = generate_docx(self.db, 1, '李四', 'AI-001')
        self.assertNotIn('AI-001', document_text(result))
        self.assertIn('International Conference | Organizing Committee', document_text(result, 'word/header1.xml'))
        with ZipFile(io.BytesIO(SAMPLE)) as original, ZipFile(io.BytesIO(result)) as output:
            self.assertEqual(original.read('word/styles.xml'), output.read('word/styles.xml'))
            self.assertEqual(original.read('word/header1.xml'), output.read('word/header1.xml'))
            images = [name for name in original.namelist() if name.startswith('word/media/')]
            self.assertEqual(len(images), 2)
            for image in images:
                self.assertEqual(original.read(image), output.read(image))

    def test_static_pdf_template_generation(self):
        info = validate_pdf_template(PDF_SAMPLE)
        self.assertEqual(info['mode'], 'TEXT')
        self.db.execute('UPDATE word_templates SET filename=?,document=?,template_type=? WHERE conference_id=1',
                        ('template.pdf', PDF_SAMPLE, 'PDF'))
        template_type, result, number = prepare_invitation(self.db, 1, '李四', 'AI-001')
        self.assertEqual((template_type, number), ('PDF', 'AI-001'))
        self.assertTrue(result.startswith(b'%PDF-'))
        reader = PdfReader(io.BytesIO(result))
        self.assertEqual(len(reader.pages), 1)
        self.assertNotIn('AI-001', ''.join(page.extract_text() or '' for page in reader.pages))

    def test_fillable_pdf_form_is_flattened(self):
        stream = io.BytesIO()
        form = canvas.Canvas(stream, pagesize=(400, 300))
        form.drawString(30, 250, 'Name')
        form.acroForm.textfield(name='name', x=100, y=235, width=200, height=24)
        form.drawString(30, 190, 'Paper title')
        form.acroForm.textfield(name='paper_title', x=100, y=175, width=250, height=24)
        form.drawString(30, 130, 'Paper ID')
        form.acroForm.textfield(name='paper_number', x=100, y=115, width=160, height=24)
        form.save()
        template = stream.getvalue()
        self.assertEqual(validate_pdf_template(template)['mode'], 'FORM')
        result = fill_pdf_template(template, {'姓名': '张三', '文章标题': 'Accepted Paper', '文章编号': 'A-1'})
        reader = PdfReader(io.BytesIO(result))
        self.assertFalse(reader.get_fields())
        self.assertNotIn('A-1', ''.join(page.extract_text() or '' for page in reader.pages))
        self.assertFalse(any(ref.get_object().get('/Subtype') == '/Widget'
                             for page in reader.pages for ref in (page.get('/Annots', []) or [])))

    def test_upload_and_metadata_only_update(self):
        source = changed_docx(SAMPLE, 'word/document.xml', lambda x: x.replace(
            '{{姓名}}'.encode(), b'[People]').replace('{{文章标题}}'.encode(), b'[Paper Title / Paper ID]'))
        data = {'name': '新会议', 'event_date': '明年', 'location': '北京', 'organizer': '组委会',
                'template_filename': '参会邀请信_en.docx', 'template_base64': base64.b64encode(source).decode()}
        identifier = save_conference(self.db, data)
        self.db.commit()
        self.assertEqual(list_conferences(self.db)[-1]['template_filename'], '参会邀请信_en.docx')
        data.pop('template_base64')
        data.update(id=identifier, name='更新会议')
        save_conference(self.db, data)
        stored = self.db.execute('SELECT document FROM word_templates WHERE conference_id=?', (identifier,)).fetchone()[0]
        self.assertEqual(document_text(stored), document_text(SAMPLE))

    def test_pdf_upload_and_metadata_only_update(self):
        data = {'name': 'PDF会议', 'event_date': '明年', 'location': '北京', 'organizer': '组委会',
                'template_filename': '模板.pdf', 'template_base64': base64.b64encode(PDF_SAMPLE).decode()}
        identifier = save_conference(self.db, data)
        row = self.db.execute('SELECT filename,template_type,document FROM word_templates WHERE conference_id=?',
                              (identifier,)).fetchone()
        self.assertEqual((row['filename'], row['template_type'], row['document']), ('模板.pdf', 'PDF', PDF_SAMPLE))

    def test_csv_import_updates_paper_and_authors(self):
        csv_file = Path(self.temp.name) / 'papers.csv'
        csv_file.write_text(
            'conference_id,paper_number,paper_title,decision_status,author_name,affiliation\n'
            '1,NEW-1,新论文,ACCEPTED,王五,示例大学\n'
            '1,NEW-1,新论文,ACCEPTED,赵六,示例研究院\n', encoding='utf-8')
        papers, authors = import_papers(self.path, csv_file)
        self.assertEqual((papers, authors), (1, 2))
        row = self.db.execute("SELECT title,decision_status FROM papers WHERE number='NEW-1'").fetchone()
        self.assertEqual(tuple(row), ('新论文', 'ACCEPTED'))

    def test_excel_import_replaces_papers_and_authors(self):
        result = import_excel(self.db, 1, EXCEL_SAMPLE, True)
        self.db.commit()
        self.assertEqual((result['paper_count'], result['author_count']), (2, 3))
        self.assertIsNotNone(eligibility(self.db, 1, '李四', 'AI-001'))
        self.assertIsNone(eligibility(self.db, 1, '王五', 'AI-002'))

    def test_public_api_key_and_cors(self):
        server = LocalServer(('127.0.0.1', 0), Handler)
        server.database = self.path
        server.public_api_key = 'public-test-key'
        server.admin_api_key = 'admin-test-key'
        server.allowed_origins = {'https://conference.example.org'}
        server.rate_limit = 10
        server.rate_windows = {}
        server.rate_lock = threading.Lock()
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            url = f'http://127.0.0.1:{server.server_port}/api/eligibility'
            body = json.dumps({'conference_id': 1, 'name': '李四', 'paper_number': 'AI-001'}).encode()
            request = urllib.request.Request(url, data=body, method='POST', headers={
                'Content-Type': 'application/json',
                'Origin': 'https://conference.example.org',
                'X-Invitation-Key': 'public-test-key',
            })
            with urllib.request.urlopen(request) as response:
                self.assertEqual(response.status, 200)
                self.assertEqual(response.headers['Access-Control-Allow-Origin'], 'https://conference.example.org')
            bad = urllib.request.Request(url, data=body, method='POST', headers={
                'Content-Type': 'application/json', 'X-Invitation-Key': 'wrong',
            })
            with self.assertRaises(urllib.error.HTTPError) as raised:
                urllib.request.urlopen(bad)
            self.assertEqual(raised.exception.code, 401)
        finally:
            server.shutdown()
            server.server_close()

    def test_invalid_upload_does_not_overwrite(self):
        data = {'id': 1, 'name': 'should not save', 'event_date': 'date', 'location': 'x', 'organizer': 'x',
                'template_filename': 'bad.docx', 'template_base64': 'not base64'}
        with self.assertRaises(ValueError):
            save_conference(self.db, data)
        self.assertNotEqual(self.db.execute('SELECT name FROM conferences WHERE id=1').fetchone()[0], 'should not save')
        self.assertEqual(self.db.execute('SELECT document FROM word_templates WHERE conference_id=1').fetchone()[0], SAMPLE)

    def test_legacy_meeting_requires_word_upload(self):
        self.db.execute('DELETE FROM word_templates')
        with self.assertRaisesRegex(ValueError, 'Word'):
            generate_docx(self.db, 1, '李四', 'AI-001')

    def test_image_and_textbox_preserved(self):
        def insert(xml):
            block = '<w:p><w:r><w:pict><w:txbxContent><w:p><w:r><w:t>{{姓名}}</w:t></w:r></w:p></w:txbxContent></w:pict></w:r></w:p>'
            return xml.replace(b'<w:sectPr', block.encode() + b'<w:sectPr')
        fixture = changed_docx(SAMPLE, 'word/document.xml', insert)
        output = io.BytesIO()
        with ZipFile(io.BytesIO(fixture)) as source, ZipFile(output, 'w') as dest:
            for info in source.infolist():
                dest.writestr(info, source.read(info.filename))
            dest.writestr('word/media/image1.png', b'opaque-image-bytes')
        fixture = output.getvalue()
        values = {field: 'example' for field in validate_docx(fixture)}
        result = fill_docx(fixture, values)
        self.assertNotIn('{{', document_text(result))
        with ZipFile(io.BytesIO(result)) as archive:
            self.assertEqual(archive.read('word/media/image1.png'), b'opaque-image-bytes')

    def test_repeated_tokens_in_one_run(self):
        fixture = changed_docx(SAMPLE, 'word/document.xml', lambda x: x.replace('{{文章标题}}'.encode(), '{{文章标题}} / {{文章标题}} {{姓名}}'.encode()))
        values = {field: 'A&B <C>' for field in validate_docx(fixture)}
        result = fill_docx(fixture, values)
        self.assertIn('A&B <C> / A&B <C> A&B <C>', document_text(result))

    def test_pdf_engine_failure_is_explicit(self):
        from pdf_export import export_pdf, ExportError
        with patch('pdf_export.engine_status', return_value={'available': False}):
            with self.assertRaises(ExportError):
                export_pdf(SAMPLE)


if __name__ == '__main__':
    unittest.main()
