import tempfile
from openpyxl import Workbook
import unittest
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import app
import setup_ieir2026


class InvitationServiceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.db_path = Path(self.temp.name) / 'invitation.sqlite3'
        prepared, _ = setup_ieir2026.prepare_template(ROOT.parent / 'invitation' / 'sample-template.docx')
        roster = self.db_path.with_suffix('.xlsx')
        book = Workbook()
        book.active.append(['作者名字', '作者单位', '论文ID', '论文名字'])
        for i in range(210):
            number = str(i % 78 + 1)
            book.active.append([f'Author {i}', 'Example University', number, f'Paper {number}'])
        book.save(roster)
        excel_data, row_count = setup_ieir2026.build_normalized_excel(roster)
        self.assertEqual(row_count, 210)
        with setup_ieir2026.connect(self.db_path) as db:
            db.executescript(setup_ieir2026.SCHEMA)
            db.execute(
                'INSERT INTO conferences(id,name,event_date,location,organizer,template) VALUES (?,?,?,?,?,?)',
                (1, *setup_ieir2026.CONFERENCE.values(), ''),
            )
            db.execute(
                'INSERT INTO word_templates(conference_id,filename,document,template_type) VALUES (?,?,?,?)',
                (1, 'invitation_template.docx', prepared, 'DOCX'),
            )
            result = setup_ieir2026.import_excel(db, 1, excel_data, replace_existing=True)
            db.commit()
        self.assertEqual(result['paper_count'], 78)
        self.assertEqual(result['author_count'], 210)

    def tearDown(self):
        self.temp.cleanup()

    def test_eligibility_requires_matching_author_and_paper(self):
        with app.connect(self.db_path) as db:
            accepted = app.eligibility(db, 1, 'Author 0', '1')
            rejected = app.eligibility(db, 1, 'Author 0', '2')
        self.assertEqual(accepted['number'], '1')
        self.assertIsNone(rejected)

    def test_template_fill_produces_docx(self):
        with app.connect(self.db_path) as db:
            kind, document, paper_number = app.prepare_invitation(db, 1, 'Author 0', '1')
        self.assertEqual(kind, 'DOCX')
        self.assertEqual(paper_number, '1')
        self.assertTrue(document.startswith(b'PK'))
        self.assertGreater(len(document), 10_000)

    def test_reportlab_fallback_generates_pdf(self):
        with app.connect(self.db_path) as db:
            _, document, _ = app.prepare_invitation(db, 1, 'Author 0', '1')
        original_status = app.engine_status
        try:
            app.engine_status = lambda: {'available': True, 'engine': 'ReportLab', 'executable': None}
            pdf = app.export_pdf(document)
        finally:
            app.engine_status = original_status
        self.assertTrue(pdf.startswith(b'%PDF-'))
        self.assertGreater(len(pdf), 2_000)

    def test_conference_metadata_uses_current_location(self):
        self.assertEqual(setup_ieir2026.CONFERENCE['location'], 'Nilai University, Malaysia')


if __name__ == '__main__':
    unittest.main()
