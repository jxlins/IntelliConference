"""Validate and fill static or AcroForm PDF invitation templates."""
import io
import re
from pathlib import Path
from statistics import median

import pdfplumber
from pypdf import PdfReader, PdfWriter
from pypdf.errors import PdfReadError
from pypdf.generic import NameObject
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

MAX_PDF_UPLOAD = 10 * 1024 * 1024
MAX_PAGES = 20
MIN_FONT_SIZE = 6.0

TEXT_MARKERS = {
    '{{姓名}}': '姓名',
    '{{文章标题}}': '文章标题',
    '{{文章编号}}': '文章编号',
    '[People]': '姓名',
    '[Paper Title]': '文章标题',
    '[Paper Title / Paper ID]': '文章标题',
}
MARKER_PATTERN = re.compile('|'.join(re.escape(marker) for marker in sorted(TEXT_MARKERS, key=len, reverse=True)))
UNKNOWN_MARKER_PATTERN = re.compile(r'\{\{([^{}]+)\}\}')
FIELD_ALIASES = {
    '姓名': {'姓名', 'name', 'participantname', 'authorname', 'people'},
    '文章标题': {'文章标题', 'papertitle', 'title'},
    '文章编号': {'文章编号', 'papernumber', 'paperid', 'submissionid'},
}
_CJK_FONT = None


def _object(value):
    return value.get_object() if hasattr(value, 'get_object') else value


def _normalized_field_name(value):
    return re.sub(r'[\s_\-{}\[\]]+', '', str(value)).casefold()


def _semantic_field_name(value):
    normalized = _normalized_field_name(value)
    for semantic, aliases in FIELD_ALIASES.items():
        if normalized in {_normalized_field_name(alias) for alias in aliases}:
            return semantic
    return None


def _reader(data):
    if not isinstance(data, bytes) or not 0 < len(data) <= MAX_PDF_UPLOAD or not data.startswith(b'%PDF-'):
        raise ValueError('请上传不超过10MB的有效 PDF 模板。')
    try:
        reader = PdfReader(io.BytesIO(data), strict=False)
    except (PdfReadError, OSError, ValueError) as exc:
        raise ValueError('无法读取 PDF 模板，请确认文件未损坏。') from exc
    if reader.is_encrypted:
        raise ValueError('请上传未加密的 PDF 模板。')
    if not 0 < len(reader.pages) <= MAX_PAGES:
        raise ValueError(f'PDF 模板页数必须在1到{MAX_PAGES}页之间。')
    root = _object(reader.trailer['/Root'])
    if root.get('/OpenAction') or root.get('/AA'):
        raise ValueError('PDF 模板不能包含自动执行动作。')
    names = _object(root.get('/Names', {}))
    if names and (names.get('/JavaScript') or names.get('/EmbeddedFiles')):
        raise ValueError('PDF 模板不能包含脚本或嵌入附件。')
    fields = reader.get_fields() or {}
    if any(_object(field).get('/FT') == '/Sig' for field in fields.values()):
        raise ValueError('已签名或包含签名字段的 PDF 不能作为可修改模板。')
    for page in reader.pages:
        if int(page.get('/Rotate', 0) or 0) % 360:
            raise ValueError('暂不支持旋转页面的 PDF 模板，请先将页面旋转归零。')
        for reference in page.get('/Annots', []) or []:
            annotation = _object(reference)
            action = _object(annotation.get('/A', {}))
            if action and action.get('/S') in ('/JavaScript', '/Launch'):
                raise ValueError('PDF 模板不能包含脚本或启动程序动作。')
    return reader


def _form_slots(reader):
    slots = {}
    for field_name in (reader.get_fields() or {}):
        semantic = _semantic_field_name(field_name)
        if semantic:
            slots.setdefault(semantic, []).append(field_name)
    return slots


def _page_text_and_map(page):
    text_parts = []
    character_map = []
    for item in page.chars:
        value = item.get('text') or ''
        text_parts.append(value)
        character_map.extend([item] * len(value))
    return ''.join(text_parts), character_map


def _text_slots(data):
    placements = []
    found = set()
    extracted = []
    try:
        with pdfplumber.open(io.BytesIO(data)) as pdf:
            for page_index, page in enumerate(pdf.pages):
                text, character_map = _page_text_and_map(page)
                extracted.append(text)
                for match in MARKER_PATTERN.finditer(text):
                    characters = character_map[match.start():match.end()]
                    if not characters:
                        continue
                    marker = match.group(0)
                    semantic = TEXT_MARKERS[marker]
                    found.add(semantic)
                    x0 = min(float(char['x0']) for char in characters)
                    x1 = max(float(char['x1']) for char in characters)
                    y0 = min(float(char['y0']) for char in characters)
                    y1 = max(float(char['y1']) for char in characters)
                    line_midpoint = (y0 + y1) / 2
                    has_text_to_right = any(
                        (char.get('text') or '').strip()
                        and float(char['x0']) > x1 + 1
                        and float(char['y0']) <= line_midpoint <= float(char['y1'])
                        for char in page.chars
                    )
                    placements.append({
                        'page': page_index,
                        'marker': marker,
                        'semantic': semantic,
                        'x0': x0,
                        # A marker alone on its line reserves the remaining printable width.
                        'x1': x1 if has_text_to_right else max(x1, float(page.width) - 42),
                        'erase_x1': x1,
                        'y0': y0,
                        'y1': y1,
                        'size': median(float(char.get('size') or 12) for char in characters),
                        'align': 'right' if semantic == '姓名' and has_text_to_right else 'left',
                    })
    except Exception as exc:
        raise ValueError('无法解析 PDF 模板中的文字占位符。') from exc
    unknown = set(UNKNOWN_MARKER_PATTERN.findall('\n'.join(extracted))) - {'姓名', '文章标题', '文章编号'}
    if unknown:
        raise ValueError('PDF 模板含不支持的占位符：' + '、'.join(sorted(unknown)))
    return placements, found


def validate_pdf_template(data):
    reader = _reader(data)
    form_slots = _form_slots(reader)
    if {'姓名', '文章标题'} <= set(form_slots):
        return {'mode': 'FORM', 'fields': sorted(form_slots), 'pages': len(reader.pages)}
    placements, found = _text_slots(data)
    if not {'姓名', '文章标题'} <= found:
        raise ValueError('PDF 模板必须包含姓名和文章标题字段。请使用表单字段，或放置 {{姓名}}、{{文章标题}} 占位符。')
    return {'mode': 'TEXT', 'fields': sorted(found), 'pages': len(reader.pages), 'placements': len(placements)}


def _font_for(text):
    global _CJK_FONT
    if all(ord(char) < 128 for char in text):
        return 'Times-Roman'
    if _CJK_FONT:
        return _CJK_FONT
    candidates = [
        Path('C:/Windows/Fonts/simhei.ttf'),
        Path('C:/Windows/Fonts/msyh.ttc'),
        Path('/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc'),
        Path('/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc'),
    ]
    for path in candidates:
        if path.is_file():
            try:
                pdfmetrics.registerFont(TTFont('InvitationCJK', str(path)))
                _CJK_FONT = 'InvitationCJK'
                return _CJK_FONT
            except Exception:
                continue
    raise ValueError('PDF 模板需要填写中文，但服务器未安装可用中文字体。')


def _fit_size(text, font, preferred_size, width, height):
    if not text:
        return min(preferred_size, max(MIN_FONT_SIZE, height * 0.7))
    unit_width = pdfmetrics.stringWidth(text, font, 1)
    fitted = min(preferred_size, width / unit_width if unit_width else preferred_size, height * 0.82)
    if fitted < MIN_FONT_SIZE:
        raise ValueError('内容超出 PDF 模板预留空间。请扩大占位区域或改用 Word 模板以自动换行。')
    return fitted


def _overlay(page_width, page_height, drawings):
    stream = io.BytesIO()
    painter = canvas.Canvas(stream, pagesize=(page_width, page_height), pageCompression=1)
    for drawing in drawings:
        value = drawing['value']
        font = _font_for(value)
        width = drawing['x1'] - drawing['x0']
        height = drawing['y1'] - drawing['y0']
        size = _fit_size(value, font, drawing['size'], width, height)
        if drawing.get('erase'):
            painter.setFillColorRGB(1, 1, 1)
            erase_width = drawing.get('erase_x1', drawing['x1']) - drawing['x0']
            painter.rect(drawing['x0'] - 0.75, drawing['y0'] - 0.75,
                         erase_width + 1.5, height + 1.5, stroke=0, fill=1)
        painter.setFillColorRGB(0, 0, 0)
        painter.setFont(font, size)
        baseline = drawing['y0'] + max(0, (height - size) * 0.2)
        text_x = drawing['x0']
        if drawing.get('align') == 'right':
            text_x = drawing['x1'] - pdfmetrics.stringWidth(value, font, size)
        painter.drawString(text_x, baseline, value)
    painter.save()
    stream.seek(0)
    return PdfReader(stream).pages[0]


def _form_placements(reader, values):
    placements = [[] for _ in reader.pages]
    matched = set()
    for page_index, page in enumerate(reader.pages):
        for reference in page.get('/Annots', []) or []:
            annotation = _object(reference)
            if annotation.get('/Subtype') != '/Widget':
                continue
            parent = _object(annotation.get('/Parent', {}))
            field_name = annotation.get('/T') or (parent.get('/T') if parent else None)
            semantic = _semantic_field_name(field_name) if field_name else None
            if not semantic:
                continue
            rect = [float(value) for value in annotation['/Rect']]
            x0, y0, x1, y1 = min(rect[0], rect[2]), min(rect[1], rect[3]), max(rect[0], rect[2]), max(rect[1], rect[3])
            placements[page_index].append({
                'value': values[semantic], 'x0': x0 + 2, 'x1': x1 - 2,
                'y0': y0 + 1, 'y1': y1 - 1, 'size': max(MIN_FONT_SIZE, (y1 - y0) * 0.65),
                'erase': False,
            })
            matched.add(semantic)
    if not {'姓名', '文章标题'} <= matched:
        raise ValueError('PDF 表单字段缺少可定位的姓名或文章标题控件。')
    return placements


def fill_pdf_template(data, values, blank_paper_number=True):
    if blank_paper_number:
        values = {**values, '文章编号': ''}
    info = validate_pdf_template(data)
    reader = _reader(data)
    writer = PdfWriter()
    writer.clone_document_from_reader(reader)
    if info['mode'] == 'FORM':
        page_drawings = _form_placements(reader, values)
    else:
        placements, _ = _text_slots(data)
        page_drawings = [[] for _ in reader.pages]
        for placement in placements:
            semantic = placement['semantic']
            value = values[semantic]
            page_drawings[placement['page']].append({**placement, 'value': value, 'erase': True})
    for index, drawings in enumerate(page_drawings):
        if drawings:
            page = writer.pages[index]
            page.merge_page(_overlay(float(page.mediabox.width), float(page.mediabox.height), drawings))
    if info['mode'] == 'FORM':
        writer.remove_annotations(subtypes='/Widget')
        writer.root_object.pop(NameObject('/AcroForm'), None)
    output = io.BytesIO()
    writer.write(output)
    result = output.getvalue()
    check = PdfReader(io.BytesIO(result))
    if len(check.pages) != len(reader.pages) or not result.startswith(b'%PDF-'):
        raise ValueError('PDF 模板填充失败，请检查模板。')
    if info['mode'] == 'FORM':
        if check.get_fields() or any(_object(ref).get('/Subtype') == '/Widget' for page in check.pages for ref in (page.get('/Annots', []) or [])):
            raise ValueError('PDF 表单未能安全转为静态邀请函。')
    return result
