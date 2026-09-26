"""Import conference paper, acceptance and author records from Excel."""
import io
import re

from openpyxl import load_workbook

MAX_EXCEL_BYTES = 10 * 1024 * 1024
MAX_ROWS = 20000

COLUMN_ALIASES = {
    'paper_number': {'论文编号', '文章编号', '论文id', '文章id', '稿件编号', 'paperid', 'papernumber', 'submissionid'},
    'paper_title': {'论文名称', '文章名称', '论文名字', '文章名字', '论文题目', '论文标题', '文章标题', '文章题目', '题目', 'papertitle', 'title'},
    'decision_status': {'录用状态', '论文状态', '文章状态', '状态', 'decisionstatus', 'status'},
    'author_name': {'作者姓名', '作者名字', '作者', '姓名', 'authorname', 'author', 'name'},
    'affiliation': {'作者单位', '作者机构', '单位', '机构', 'affiliation', 'organization'},
}
STATUS_ALIASES = {
    'ACCEPTED': {'ACCEPTED', 'ACCEPT', 'YES', 'Y', '1', '是', '已录用', '录用', '接收'},
    'REJECTED': {'REJECTED', 'REJECT', 'NO', 'N', '0', '否', '未录用', '拒稿', '拒绝'},
    'PENDING': {'PENDING', 'REVIEW', 'UNDERREVIEW', '待定', '待审核', '审核中', '评审中'},
}


def normalized(value):
    return re.sub(r'[\s_\-（）()]+', '', str(value or '')).casefold()


def cell_text(value):
    if value is None:
        return ''
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def resolve_columns(header):
    normalized_aliases = {
        key: {normalized(alias) for alias in aliases}
        for key, aliases in COLUMN_ALIASES.items()
    }
    result = {}
    for index, value in enumerate(header):
        name = normalized(value)
        for key, aliases in normalized_aliases.items():
            if name in aliases and key not in result:
                result[key] = index
    # 录用状态列可省略：省略时全部按已录用（ACCEPTED）处理，方便直接导入接收名单。
    required = {'paper_number', 'paper_title', 'author_name'}
    missing = required - set(result)
    if missing:
        labels = {'paper_number': '论文编号', 'paper_title': '论文名称',
                  'decision_status': '录用状态', 'author_name': '作者姓名'}
        raise ValueError('Excel缺少列：' + '、'.join(labels[key] for key in sorted(missing)))
    return result


def status_value(value):
    candidate = cell_text(value)
    normalized_candidate = normalized(candidate).upper()
    for status, aliases in STATUS_ALIASES.items():
        if normalized_candidate in {normalized(alias).upper() for alias in aliases}:
            return status
    raise ValueError(f'无法识别录用状态“{candidate}”')


def split_values(value):
    return [item.strip() for item in re.split(r'[;；、,，]+', cell_text(value)) if item.strip()]


def import_excel(db, conference_id, data, replace_existing=True):
    if not isinstance(data, bytes) or not 0 < len(data) <= MAX_EXCEL_BYTES:
        raise ValueError('请上传不超过10MB的 .xlsx 文件。')
    try:
        workbook = load_workbook(io.BytesIO(data), read_only=True, data_only=True)
    except Exception as exc:
        raise ValueError('无法读取Excel，请确认文件为未加密的 .xlsx。') from exc
    try:
        sheet = workbook.active
        rows = sheet.iter_rows(values_only=True)
        columns = None
        header_row_number = 0
        for header_row_number, candidate in enumerate(rows, start=1):
            if header_row_number > 20:
                break
            try:
                columns = resolve_columns(candidate)
                break
            except ValueError:
                continue
        if columns is None:
            raise ValueError('前20行中没有找到有效表头。')
        records = []
        for row_number, row in enumerate(rows, start=header_row_number + 1):
            if row_number > header_row_number + MAX_ROWS:
                raise ValueError(f'Excel最多支持{MAX_ROWS}行数据。')
            if not any(value not in (None, '') for value in row):
                continue
            def value(key):
                index = columns.get(key)
                return row[index] if index is not None and index < len(row) else None
            number = cell_text(value('paper_number'))
            title = cell_text(value('paper_title'))
            authors = split_values(value('author_name'))
            affiliations = split_values(value('affiliation'))
            if not number or len(number) > 100:
                raise ValueError(f'第{row_number}行论文编号为空或超过100字。')
            if not title or len(title) > 1000:
                raise ValueError(f'第{row_number}行论文名称为空或超过1000字。')
            if not authors:
                raise ValueError(f'第{row_number}行作者姓名为空。')
            # 无录用状态列时默认 ACCEPTED（导入的即接收名单）
            status = 'ACCEPTED' if 'decision_status' not in columns else status_value(value('decision_status'))
            for index, author in enumerate(authors):
                if len(author) > 100:
                    raise ValueError(f'第{row_number}行作者姓名超过100字。')
                affiliation = affiliations[index] if index < len(affiliations) else (affiliations[0] if affiliations else '')
                if len(affiliation) > 500:
                    raise ValueError(f'第{row_number}行作者机构超过500字。')
                records.append((number, title, status, author, affiliation))
        if not records:
            raise ValueError('Excel中没有可导入的数据。')
        if replace_existing:
            # Replacing author IDs after certificate release would erase the
            # one-time download ledger and could allow another download.
            for table in ('certificates', 'invitation_files'):
                exists = db.execute('SELECT 1 FROM sqlite_master WHERE type=? AND name=?',
                                    ('table', table)).fetchone()
                if exists and db.execute(f'''
                    SELECT 1 FROM {table} c JOIN authors a ON a.id=c.author_id
                    JOIN papers p ON p.id=a.paper_id WHERE p.conference_id=? LIMIT 1
                ''', (conference_id,)).fetchone():
                    raise ValueError('已有邀请函或参会证明关联文件，禁止覆盖作者名单；请先执行数据迁移。')
            db.execute('DELETE FROM authors WHERE paper_id IN (SELECT id FROM papers WHERE conference_id=?)',
                       (conference_id,))
            db.execute('DELETE FROM papers WHERE conference_id=?', (conference_id,))
        paper_ids = set()
        author_count = 0
        for number, title, status, author, affiliation in records:
            db.execute('''
              INSERT INTO papers(conference_id,number,title,decision_status) VALUES (?,?,?,?)
              ON CONFLICT(conference_id,number) DO UPDATE SET
                title=excluded.title,decision_status=excluded.decision_status
            ''', (conference_id, number, title, status))
            paper_id = db.execute('SELECT id FROM papers WHERE conference_id=? AND number=?',
                                  (conference_id, number)).fetchone()['id']
            paper_ids.add(paper_id)
            exists = db.execute('SELECT 1 FROM authors WHERE paper_id=? AND name=? AND affiliation=?',
                                (paper_id, author, affiliation)).fetchone()
            if not exists:
                db.execute('INSERT INTO authors(paper_id,name,affiliation) VALUES (?,?,?)',
                           (paper_id, author, affiliation))
                author_count += 1
        return {'paper_count': len(paper_ids), 'author_count': author_count,
                'row_count': len(records), 'sheet_name': sheet.title}
    finally:
        workbook.close()
