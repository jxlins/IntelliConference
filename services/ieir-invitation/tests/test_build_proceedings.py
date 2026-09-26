import csv
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

from pypdf import PdfReader
from reportlab.pdfgen import canvas

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from build_proceedings import build


class ProceedingsBuilderTest(unittest.TestCase):
    def test_builds_reviewable_private_bundle(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            for number in (1, 2):
                pdf = base / f'paper{number}.pdf'
                drawing = canvas.Canvas(str(pdf))
                drawing.drawString(100, 700, f'Paper {number}')
                drawing.showPage()
                drawing.save()
            index = base / 'papers.csv'
            with index.open('w', encoding='utf-8', newline='') as stream:
                writer = csv.DictWriter(stream, fieldnames=['paper_id', 'title', 'authors', 'pdf_path'])
                writer.writeheader()
                writer.writerow({'paper_id': '1', 'title': 'First', 'authors': 'Author A', 'pdf_path': 'paper1.pdf'})
                writer.writerow({'paper_id': '2', 'title': 'Second', 'authors': 'Author B', 'pdf_path': 'paper2.pdf'})
            output = base / 'private'
            result = build(index, output)
            self.assertEqual((result['papers'], result['pages']), (2, 2))
            manifest = json.loads((output / 'manifest.json').read_text(encoding='utf-8'))
            self.assertEqual(len(PdfReader(str(output / manifest['full_pdf'])).pages), 2)
            with zipfile.ZipFile(output / manifest['papers_zip']) as archive:
                self.assertEqual(len(archive.namelist()), 2)
            self.assertTrue(all((output / paper['file']).is_file() for paper in manifest['papers']))
            with self.assertRaises(ValueError):
                build(index, output)


if __name__ == '__main__':
    unittest.main()
