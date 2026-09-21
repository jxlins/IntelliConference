"""Replace DOCX placeholders without rebuilding paragraphs, styles, or images."""
import io
import re
from zipfile import ZipFile, BadZipFile

from lxml import etree

MAX_UPLOAD = 10 * 1024 * 1024
MAX_EXPANDED = 50 * 1024 * 1024
FIELDS = {'姓名', '文章标题', '文章编号', '会议名称', '会议时间', '会议地点', '组织者', '生成日期'}
NS = {'w': 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'}
W = '{' + NS['w'] + '}'
TOKEN = re.compile(r'\{\{([^{}]*)\}\}')
LEGACY_TOKEN = re.compile(r'\[People\]|\[Paper Title / Paper ID\]')
# IEIR 原始模板的单花括号占位符：仅转换这两个明确上下文，避免误伤其他 {}
SINGLE_BRACE_NAME = re.compile(r'Dear\s*\{\}')
SINGLE_BRACE_TITLE = re.compile(r'[“"]\{\}[”"]')
DOCX_TYPE = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'


def parse_xml(data):
    tree = etree.fromstring(data, etree.XMLParser(resolve_entities=False, no_network=True))
    if tree.getroottree().docinfo.doctype:
        raise ValueError('模板 XML 不允许包含 DTD。')
    return tree


def text_parts(archive):
    for name in archive.namelist():
        if re.fullmatch(r'word/(document|header\d+|footer\d+|footnotes|endnotes)\.xml', name):
            yield name, parse_xml(archive.read(name))


def paragraph_nodes(root):
    for paragraph in root.iter(W + 'p'):
        # Text boxes can contain nested paragraphs: each text node belongs to its nearest paragraph.
        nodes = [node for node in paragraph.iter(W + 't')
                 if next(node.iterancestors(W + 'p'), None) is paragraph]
        if nodes:
            yield nodes


def validate_docx(data, require_fields=True):
    if not isinstance(data, bytes) or not 0 < len(data) <= MAX_UPLOAD:
        raise ValueError('请上传不超过10MB的 Word .docx 模板。')
    try:
        with ZipFile(io.BytesIO(data)) as archive:
            infos = archive.infolist()
            names = [info.filename for info in infos]
            if len(infos) > 2000 or sum(info.file_size for info in infos) > MAX_EXPANDED:
                raise ValueError('模板解压后过大，请减少图片或压缩文件。')
            if len(names) != len(set(names)) or not {'[Content_Types].xml', 'word/document.xml'} <= set(names):
                raise ValueError('文件不是有效的 Word .docx 模板。')
            if any(info.flag_bits & 1 for info in infos):
                raise ValueError('请使用未加密的 Word 模板。')
            types = parse_xml(archive.read('[Content_Types].xml'))
            if not any(node.get('ContentType') == DOCX_TYPE + '.main+xml' and node.get('PartName') == '/word/document.xml' for node in types):
                raise ValueError('仅支持普通 .docx 文件，请将 .doc/.docm 另存为 .docx。')
            for name in names:
                if any(part in name.lower() for part in ('vbaproject', 'activex/', 'embeddings/')):
                    raise ValueError('模板不能包含宏、ActiveX 或嵌入附件。')
                if name.endswith('.rels'):
                    for relation in parse_xml(archive.read(name)):
                        if relation.get('TargetMode') == 'External' and not relation.get('Type', '').endswith('/hyperlink'):
                            raise ValueError('请将外部链接图片等内容嵌入 Word 后重新上传。')
            fields = set()
            for _, root in text_parts(archive):
                if root.xpath('//w:ins | //w:del', namespaces=NS):
                    raise ValueError('请先在 Word 中接受或拒绝所有修订，再上传模板。')
                for instruction in root.xpath('//w:instrText/text() | //w:fldSimple/@w:instr', namespaces=NS):
                    if re.search(r'\b(DDE[AUTO]*|INCLUDETEXT|INCLUDEPICTURE|LINK|DATABASE)\b', instruction, re.I):
                        raise ValueError('模板含外部数据域，请在 Word 中转为普通文本。')
                for nodes in paragraph_nodes(root):
                    text = ''.join(node.text or '' for node in nodes)
                    found = set(TOKEN.findall(text))
                    fields.update(found)
                    remainder = TOKEN.sub('', text)
                    if '{{' in remainder or '}}' in remainder:
                        raise ValueError('占位符不完整，请在同一段落中输入 {{姓名}} 等完整字段。')
            if fields - FIELDS:
                raise ValueError('不支持的占位符：' + '、'.join(sorted(fields - FIELDS)))
            if require_fields and not {'姓名', '文章标题'} <= fields:
                raise ValueError('Word 模板必须包含 {{姓名}} 和 {{文章标题}}。')
            return sorted(fields)
    except (BadZipFile, etree.XMLSyntaxError, KeyError, RuntimeError) as exc:
        raise ValueError('无法读取 Word 模板，请使用未加密、未损坏的 .docx 文件。') from exc


def replace_docx_text(data, pattern, replacement_for_match):
    output = io.BytesIO()
    with ZipFile(io.BytesIO(data)) as source, ZipFile(output, 'w') as destination:
        replacements = {}
        for name, root in text_parts(source):
            changed = False
            for nodes in paragraph_nodes(root):
                original = [node.text or '' for node in nodes]
                full = ''.join(original)
                positions = []
                offset = 0
                for text in original:
                    positions.append((offset, offset + len(text)))
                    offset += len(text)
                # Right to left means earlier offsets remain valid, even when replacements grow.
                for match in reversed(list(pattern.finditer(full))):
                    first = next(i for i, (start, end) in enumerate(positions) if start <= match.start() < end)
                    last = next(i for i, (start, end) in enumerate(positions) if start < match.end() <= end)
                    left = match.start() - positions[first][0]
                    right = match.end() - positions[last][0]
                    replacement = str(replacement_for_match(match))
                    if first == last:
                        text = nodes[first].text or ''
                        nodes[first].text = text[:left] + replacement + text[right:]
                    else:
                        nodes[first].text = (nodes[first].text or '')[:left] + replacement
                        for i in range(first + 1, last):
                            nodes[i].text = ''
                        nodes[last].text = (nodes[last].text or '')[right:]
                    for i in range(first, last + 1):
                        nodes[i].set('{http://www.w3.org/XML/1998/namespace}space', 'preserve')
                    changed = True
            if changed:
                replacements[name] = etree.tostring(root, xml_declaration=True, encoding='UTF-8', standalone=True)
        for info in source.infolist():
            destination.writestr(info, replacements.get(info.filename, source.read(info.filename)))
    return output.getvalue()


def prepare_docx(data):
    """Accept standard placeholders or normalize IEIR bracket / single-brace placeholders."""
    validate_docx(data, require_fields=False)
    prepared = replace_docx_text(data, LEGACY_TOKEN, lambda match: {
        '[People]': '{{姓名}}',
        '[Paper Title / Paper ID]': '{{文章标题}}',
    }[match[0]])
    prepared = replace_docx_text(prepared, SINGLE_BRACE_NAME, lambda match: 'Dear {{姓名}}')
    prepared = replace_docx_text(prepared, SINGLE_BRACE_TITLE, lambda match: '“{{文章标题}}”')
    validate_docx(prepared)
    return prepared


def fill_docx(data, values):
    validate_docx(data)
    return replace_docx_text(data, TOKEN, lambda match: values[match[1]])
