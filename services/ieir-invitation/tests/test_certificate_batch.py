import csv
import sys
import tempfile
import unittest
from pathlib import Path

from pypdf import PdfReader
from reportlab.pdfgen import canvas

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import app
from generate_certificates import generate


class CertificateBatchTest(unittest.TestCase):
    def test_dry_run_and_confirmed_generation(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            db_path = root / 'test.sqlite3'
            app.initialize(db_path, demo=True)
            with app.connect(db_path) as db:
                db.execute("UPDATE authors SET name='Fang Liu' WHERE id=1")
                db.execute("UPDATE papers SET title='First Paper' WHERE id=1")
                db.commit()
            attendance = root / 'attendance.csv'
            with attendance.open('w', encoding='utf-8', newline='') as stream:
                writer = csv.writer(stream)
                writer.writerow(['Author Name', 'Paper ID', 'Attendance Confirmed'])
                writer.writerow(['  fang   liu  ', 'ai-001', 'Yes'])
                writer.writerow(['张三', 'AI-002', 'No'])
            template = root / 'certificate.pdf'
            drawing = canvas.Canvas(str(template))
            drawing.drawString(80, 700, 'Certificate')
            for name, y in [('name', 620), ('title', 570), ('paperid', 520)]:
                drawing.acroForm.textfield(name=name, x=80, y=y, width=350, height=30)
            drawing.showPage()
            drawing.save()
            output = root / 'private'
            with app.connect(db_path) as db:
                dry = generate(db, attendance, template, output, 1, 'attendance-sheet-1')
                self.assertEqual(dry, {'eligible_attendees': 1, 'issued': 0, 'dry_run': True})
                with self.assertRaises(ValueError):
                    generate(db, attendance, template, output, 1, 'attendance-sheet-1', apply=True)
                issued = generate(db, attendance, template, output, 1,
                                  'attendance-sheet-1', apply=True, confirm_release=True)
                self.assertEqual(issued['issued'], 1)
                row = db.execute('SELECT eligible,pdf_path,confirmed_at,downloaded_at,confirmation_source '
                                 'FROM certificates WHERE author_id=1').fetchone()
                self.assertEqual(row['eligible'], 1)
                self.assertIsNotNone(row['confirmed_at'])
                self.assertIsNone(row['downloaded_at'])
                self.assertEqual(row['confirmation_source'], 'attendance-sheet-1')
                pdf = output / row['pdf_path']
                text = PdfReader(str(pdf)).pages[0].extract_text()
                self.assertIn('Fang Liu', text)
                self.assertIn('First Paper', text)
                self.assertIn('AI-001', text)


if __name__ == '__main__':
    unittest.main()
