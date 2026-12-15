"""Build a static PDF template with text markers and enough room for long titles."""
from pathlib import Path

from reportlab.lib.pagesizes import A4
from reportlab.lib.units import mm
from reportlab.pdfgen import canvas


def build(path):
    width, height = A4
    pdf = canvas.Canvas(str(path), pagesize=A4, pageCompression=1)
    pdf.setTitle('Conference Invitation Letter PDF Template')
    pdf.setAuthor('')
    pdf.setStrokeColorRGB(0.15, 0.28, 0.38)
    pdf.setLineWidth(1)
    pdf.line(24 * mm, height - 26 * mm, width - 24 * mm, height - 26 * mm)
    pdf.setFillColorRGB(0.08, 0.18, 0.26)
    pdf.setFont('Helvetica-Bold', 22)
    pdf.drawCentredString(width / 2, height - 45 * mm, 'Invitation Letter')
    pdf.setFillColorRGB(0, 0, 0)
    pdf.setFont('Times-Roman', 14)
    y = height - 70 * mm
    pdf.drawString(28 * mm, y, 'Dear [People]')
    y -= 18 * mm
    pdf.setFont('Times-Roman', 12)
    pdf.drawString(28 * mm, y, 'We are pleased to invite you to present your accepted paper at our conference.')
    y -= 14 * mm
    pdf.setFont('Times-Bold', 11)
    pdf.drawString(28 * mm, y, 'Accepted paper title')
    y -= 9 * mm
    pdf.setFont('Times-Roman', 12)
    pdf.drawString(28 * mm, y, '[Paper Title]')
    pdf.setLineWidth(0.5)
    pdf.setStrokeColorRGB(0.55, 0.6, 0.64)
    pdf.line(28 * mm, y - 2 * mm, width - 28 * mm, y - 2 * mm)
    y -= 20 * mm
    pdf.setFillColorRGB(0, 0, 0)
    pdf.setFont('Times-Roman', 12)
    for line in (
        'This PDF template demonstrates fixed-position replacement.',
        'Place the paper-title marker on a line of its own so long titles have enough room.',
        'For automatic paragraph reflow, use the Word template instead.',
    ):
        pdf.drawString(28 * mm, y, line)
        y -= 8 * mm
    y -= 24 * mm
    pdf.drawString(28 * mm, y, 'Sincerely,')
    y -= 9 * mm
    pdf.drawString(28 * mm, y, 'Conference Organizing Committee')
    pdf.showPage()
    pdf.save()


if __name__ == '__main__':
    build(Path(__file__).with_name('sample-template.pdf'))
