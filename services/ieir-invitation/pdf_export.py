"""Export filled DOCX invitations to PDF.

Uses native Word/LibreOffice when available and falls back to a deterministic
ReportLab renderer so the production sidecar does not depend on a desktop office
suite.
"""
import html
import io
import os
import shutil
import subprocess
import tempfile
import threading
import zipfile
from pathlib import Path

from lxml import etree
from reportlab.lib.enums import TA_CENTER, TA_LEFT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer

ROOT = Path(__file__).resolve().parent
EXPORT_LOCK = threading.Lock()
WORD_NS = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'


class ExportError(RuntimeError):
    pass


def engine_status():
    configured = os.environ.get('INVITATION_SOFFICE')
    office = configured or shutil.which('soffice') or shutil.which('libreoffice')
    if office and Path(office).is_file():
        return {'available': True, 'engine': 'LibreOffice', 'executable': office}
    if os.name == 'nt':
        import winreg
        try:
            with winreg.OpenKey(winreg.HKEY_CLASSES_ROOT, r'Word.Application\CLSID'):
                return {'available': True, 'engine': 'Microsoft Word'}
        except OSError:
            pass
    return {'available': True, 'engine': 'ReportLab', 'executable': None}


def _docx_paragraphs(docx):
    try:
        with zipfile.ZipFile(io.BytesIO(docx)) as archive:
            root = etree.fromstring(archive.read('word/document.xml'))
    except (OSError, KeyError, zipfile.BadZipFile, etree.XMLSyntaxError) as exc:
        raise ExportError('邀请函 Word 文档结构无效。') from exc
    paragraphs = []
    for paragraph in root.xpath('//w:body/w:p | //w:body/w:tbl//w:p', namespaces={'w': WORD_NS}):
        parts = []
        for node in paragraph.iter():
            if node.tag == f'{{{WORD_NS}}}t':
                parts.append(node.text or '')
            elif node.tag == f'{{{WORD_NS}}}tab':
                parts.append('    ')
            elif node.tag in (f'{{{WORD_NS}}}br', f'{{{WORD_NS}}}cr'):
                parts.append('\n')
        text = ''.join(parts).strip()
        if text:
            paragraphs.append(text)
    if not paragraphs:
        raise ExportError('邀请函 Word 文档没有可渲染的正文。')
    return paragraphs


def _reportlab_pdf(docx):
    paragraphs = _docx_paragraphs(docx)
    output = io.BytesIO()
    document = SimpleDocTemplate(
        output,
        pagesize=A4,
        leftMargin=25 * mm,
        rightMargin=25 * mm,
        topMargin=22 * mm,
        bottomMargin=22 * mm,
        title='IEIR 2026 Invitation Letter',
        author='IEIR 2026 Organizing Committee',
    )
    sample = getSampleStyleSheet()
    body = ParagraphStyle(
        'InvitationBody', parent=sample['BodyText'], fontName='Times-Roman',
        fontSize=11, leading=17, alignment=TA_LEFT, spaceAfter=8,
    )
    centered = ParagraphStyle(
        'InvitationCentered', parent=body, alignment=TA_CENTER, fontName='Times-Bold',
    )
    subject = ParagraphStyle(
        'InvitationSubject', parent=body, fontName='Times-Bold', spaceBefore=5, spaceAfter=12,
    )
    signature_started = False
    story = []
    for index, text in enumerate(paragraphs):
        escaped = html.escape(text).replace('\n', '<br/>')
        if index == 0:
            style = centered
            story.append(Paragraph(escaped, style))
            story.append(Spacer(1, 8 * mm))
            continue
        if text.lower().startswith('subject:'):
            style = subject
        else:
            style = body
        if text.lower().startswith('yours sincerely'):
            signature_started = True
            story.append(Spacer(1, 5 * mm))
        if signature_started and not text.lower().startswith('yours sincerely'):
            style = ParagraphStyle('Signature', parent=body, spaceAfter=2)
        story.append(Paragraph(escaped, style))
        if text.startswith('Dear '):
            story.append(Spacer(1, 3 * mm))
    document.build(story)
    result = output.getvalue()
    if not result.startswith(b'%PDF-'):
        raise ExportError('PDF 渲染结果无效。')
    return result


def export_pdf(docx):
    engine = engine_status()
    if not EXPORT_LOCK.acquire(timeout=2):
        raise ExportError('正在生成其他邀请函，请稍后重试。')
    try:
        if engine['engine'] == 'ReportLab':
            return _reportlab_pdf(docx)
        with tempfile.TemporaryDirectory(prefix='invitation-pdf-') as folder:
            work = Path(folder)
            source, output = work / 'invitation.docx', work / 'invitation.pdf'
            source.write_bytes(docx)
            if engine['engine'] == 'Microsoft Word':
                command = ['powershell.exe', '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass',
                           '-File', str(ROOT / 'word_to_pdf.ps1'), '-InputPath', str(source),
                           '-OutputPath', str(output), '-PidPath', str(work / 'word.pid')]
            else:
                command = [engine['executable'], '-env:UserInstallation=' + (work / 'profile').as_uri(),
                           '--headless', '--convert-to', 'pdf:writer_pdf_Export', '--outdir', str(work), str(source)]
            try:
                result = subprocess.run(command, capture_output=True, timeout=90,
                                        creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
            except subprocess.TimeoutExpired:
                return _reportlab_pdf(docx)
            except OSError:
                return _reportlab_pdf(docx)
            if result.returncode or not output.exists():
                return _reportlab_pdf(docx)
            pdf = output.read_bytes()
            return pdf if pdf.startswith(b'%PDF-') else _reportlab_pdf(docx)
    finally:
        EXPORT_LOCK.release()
