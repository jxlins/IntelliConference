# -*- coding: utf-8 -*-
"""一键初始化 IEIR 2026 邀请函数据库。

完成三件事：
1. 写入 IEIR 2026 会议资料；
2. 把参会邀请信 Word 模板中的 "{}" 占位符转换为标准占位符
   （Dear {}, -> Dear {{姓名}}，"{}" -> "{{文章标题}}"），保存到数据库；
3. 读取《接收论文作者名单_Final.xlsx》，全部标记为已录用（ACCEPTED）后导入。

用法（在本目录执行）：
    python setup_ieir2026.py
    python setup_ieir2026.py --db invitation.sqlite3 --template assets/invitation_template.docx --excel assets/accepted_authors.xlsx
"""
import argparse
import io
import sqlite3
import sys
from pathlib import Path

from openpyxl import Workbook, load_workbook
from word_template import prepare_docx, validate_docx
from excel_import import import_excel

ROOT = Path(__file__).resolve().parent

CONFERENCE = {
    'name': 'The 5th International Conference on Intelligent Education and Intelligent Research (IEIR 2026)',
    'event_date': '4-7 November 2026',
    'location': 'Nilai University, Malaysia',
    'organizer': 'Organizing Committee of IEIR 2026',
}

# 用户模板中的占位符格式（{}/[People] 等）由 word_template.prepare_docx 统一转换

SCHEMA = '''
CREATE TABLE IF NOT EXISTS conferences (
  id INTEGER PRIMARY KEY, name TEXT NOT NULL, event_date TEXT NOT NULL,
  location TEXT NOT NULL, organizer TEXT NOT NULL, template TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS papers (
  id INTEGER PRIMARY KEY, conference_id INTEGER NOT NULL REFERENCES conferences(id),
  number TEXT NOT NULL, title TEXT NOT NULL,
  decision_status TEXT NOT NULL DEFAULT 'PENDING', UNIQUE(conference_id, number));
CREATE TABLE IF NOT EXISTS authors (
  id INTEGER PRIMARY KEY, paper_id INTEGER NOT NULL REFERENCES papers(id),
  name TEXT NOT NULL, affiliation TEXT NOT NULL DEFAULT '');
CREATE INDEX IF NOT EXISTS author_name_index ON authors(name);
CREATE TABLE IF NOT EXISTS word_templates (
  conference_id INTEGER PRIMARY KEY REFERENCES conferences(id),
  filename TEXT NOT NULL, document BLOB NOT NULL,
  template_type TEXT NOT NULL DEFAULT 'DOCX');
'''


class Connection(sqlite3.Connection):
    def __exit__(self, *args):
        try:
            return super().__exit__(*args)
        finally:
            self.close()


def connect(path):
    db = sqlite3.connect(path, factory=Connection)
    db.row_factory = sqlite3.Row
    db.execute('PRAGMA foreign_keys=ON')
    return db


def cell_text(value):
    if value is None:
        return ''
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def prepare_template(docx_path):
    """把用户 Word 模板中的占位符转换为标准 {{姓名}}/{{文章标题}} 并校验。"""
    data = Path(docx_path).read_bytes()
    prepared = prepare_docx(data)  # 兼容 {{}} / [People] / Dear {} / “{}” 格式
    fields = validate_docx(prepared)  # 校验必填占位符，失败会抛出 ValueError
    return prepared, fields


def build_normalized_excel(excel_path):
    """读取作者名单 Excel，补上“录用状态=已录用”列，生成标准化内存 Excel。"""
    source = load_workbook(excel_path, read_only=True, data_only=True)
    try:
        sheet = source.active
        rows = list(sheet.iter_rows(values_only=True))
    finally:
        source.close()
    if not rows:
        raise ValueError('Excel 文件为空。')
    header = [cell_text(cell) for cell in rows[0]]
    try:
        col_name = header.index('作者名字')
        col_affiliation = header.index('作者单位')
        col_paper_id = header.index('论文ID')
        col_title = header.index('论文名字')
    except ValueError as exc:
        raise ValueError(
            f'Excel 表头缺少必需列（需要：作者名字、作者单位、论文ID、论文名字；实际：{header}）') from exc

    workbook = Workbook()
    target = workbook.active
    target.title = '作者名单'
    target.append(['论文编号', '论文名称', '录用状态', '作者姓名', '作者单位'])
    count = 0
    for row in rows[1:]:
        if not any(value not in (None, '') for value in row):
            continue
        target.append([
            cell_text(row[col_paper_id]),
            cell_text(row[col_title]),
            '已录用',
            cell_text(row[col_name]),
            cell_text(row[col_affiliation]),
        ])
        count += 1
    if not count:
        raise ValueError('Excel 中没有数据行。')
    buffer = io.BytesIO()
    workbook.save(buffer)
    return buffer.getvalue(), count


def main():
    parser = argparse.ArgumentParser(description='初始化 IEIR 2026 邀请函数据库')
    parser.add_argument('--db', type=Path, default=ROOT / 'invitation.sqlite3')
    parser.add_argument('--template', type=Path, default=ROOT / 'assets' / 'invitation_template.docx')
    parser.add_argument('--excel', type=Path, default=ROOT / 'assets' / 'accepted_authors.xlsx')
    parser.add_argument('--conference-id', type=int, default=1)
    args = parser.parse_args()

    try:
        prepared, fields = prepare_template(args.template)
        excel_data, row_count = build_normalized_excel(args.excel)
    except (OSError, ValueError) as exc:
        print(f'准备数据失败：{exc}', file=sys.stderr)
        return 1

    conference_id = args.conference_id
    with connect(args.db) as db:
        db.executescript(SCHEMA)
        exists = db.execute('SELECT 1 FROM conferences WHERE id=?', (conference_id,)).fetchone()
        if exists:
            db.execute('UPDATE conferences SET name=?,event_date=?,location=?,organizer=? WHERE id=?',
                       (*CONFERENCE.values(), conference_id))
        else:
            db.execute('INSERT INTO conferences(id,name,event_date,location,organizer,template) '
                       'VALUES (?,?,?,?,?,?)',
                       (conference_id, *CONFERENCE.values(), ''))
        db.execute('INSERT INTO word_templates(conference_id,filename,document,template_type) VALUES (?,?,?,?) '
                   'ON CONFLICT(conference_id) DO UPDATE SET '
                   'filename=excluded.filename,document=excluded.document,template_type=excluded.template_type',
                   (conference_id, Path(args.template).name, prepared, 'DOCX'))
        result = import_excel(db, conference_id, excel_data, replace_existing=True)
        db.commit()

        papers = db.execute('SELECT COUNT(*) AS n FROM papers WHERE conference_id=?',
                            (conference_id,)).fetchone()['n']
        authors = db.execute('''SELECT COUNT(*) AS n FROM authors a
                                JOIN papers p ON a.paper_id=p.id WHERE p.conference_id=?''',
                             (conference_id,)).fetchone()['n']
        sample = db.execute('''SELECT p.number,p.title,a.name FROM papers p
                               JOIN authors a ON a.paper_id=p.id
                               WHERE p.conference_id=? ORDER BY p.id LIMIT 1''',
                            (conference_id,)).fetchone()

    print('IEIR 2026 邀请函数据库初始化完成')
    print(f'  数据库文件     : {args.db}')
    print(f'  会议           : {CONFERENCE["name"]} (conference_id={conference_id})')
    print(f'  模板           : {Path(args.template).name}')
    print(f'  模板占位符     : {", ".join(fields)}')
    print(f'  Excel 原始行数 : {row_count}')
    print(f'  导入论文数     : {papers}')
    print(f'  导入作者记录数 : {authors}')
    if sample:
        print(f'  示例           : {sample["name"]} / 论文ID {sample["number"]} / {sample["title"][:60]}…')
    print('示例验证（作者端输入）：姓名 Fang Liu，论文ID 1')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
