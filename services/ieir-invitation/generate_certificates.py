"""Batch-generate certificates only for confirmed attendees.

Input attendance CSV/XLSX columns: Author Name, Paper ID, Attendance Confirmed.
The template must provide name and paper-title placeholders/form fields.
"""

import argparse
import csv
import io
import secrets
import time
from datetime import date
from pathlib import Path

from openpyxl import load_workbook
from pypdf import PdfReader

import access_control as access
from app import connect, initialize
from pdf_export import export_pdf
from pdf_template import fill_pdf_template, validate_pdf_template
from word_template import fill_docx, prepare_docx


ALIASES = {
    'name': {'author name', 'author', '作者姓名', '作者名字'},
    'paper': {'paper id', 'paperid', '论文id', '论文编号'},
    'attendance': {'attendance confirmed', 'attended', 'actual attendance', '实际参会', '已参会'},
}
YES = {'yes', 'y', 'true', '1', 'confirmed', '是', '已参会', '已签到'}
NO = {'no', 'n', 'false', '0', '否', '未参会', '未签到'}


def text(value):
    if value is None:
        return ''
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def attendance_rows(path):
    path = Path(path)
    if path.suffix.lower() == '.xlsx':
        workbook = load_workbook(path, read_only=True, data_only=True)
        try:
            records = list(workbook.active.iter_rows(values_only=True))
        finally:
            workbook.close()
    elif path.suffix.lower() == '.csv':
        with path.open('r', encoding='utf-8-sig', newline='') as stream:
            records = list(csv.reader(stream))
    else:
        raise ValueError('参会名单只支持 .csv 或 .xlsx。')
    if not records:
        raise ValueError('参会名单为空。')
    header = [text(value).casefold() for value in records[0]]
    columns = {}
    for key, names in ALIASES.items():
        matching = [index for index, value in enumerate(header) if value in names]
        if len(matching) != 1:
            raise ValueError(f'参会名单缺少或重复字段：{key}')
        columns[key] = matching[0]
    result, seen = [], set()
    for source_row, row in enumerate(records[1:], start=2):
        if not any(text(value) for value in row):
            continue
        def field(key):
            index = columns[key]
            return text(row[index]) if index < len(row) else ''
        name, paper, status = field('name'), field('paper'), field('attendance').casefold()
        if status not in YES | NO or not name or not paper:
            raise ValueError(f'参会名单第 {source_row} 行内容不完整或状态不明确。')
        if status in YES:
            identity = (access.normalize_name(name), access.normalize_paper(paper))
            if identity in seen:
                raise ValueError(f'参会名单第 {source_row} 行重复作者与 Paper ID。')
            seen.add(identity)
            result.append((source_row, name, paper))
    return result


def resolve_attendees(db, conference_id, rows):
    resolved = []
    for source_row, name, paper_number in rows:
        candidates = db.execute('''
          SELECT a.id,a.name,p.number,p.title FROM authors a
          JOIN papers p ON p.id=a.paper_id
          WHERE p.conference_id=? AND LOWER(TRIM(p.number))=?
                AND p.decision_status='ACCEPTED'
        ''', (conference_id, access.normalize_paper(paper_number))).fetchall()
        matches = [candidate for candidate in candidates
                   if access.normalize_name(candidate['name']) == access.normalize_name(name)]
        if len(matches) != 1:
            raise ValueError(f'参会名单第 {source_row} 行未唯一匹配已接收作者。')
        existing = db.execute('SELECT downloaded_at FROM certificates WHERE author_id=?',
                              (matches[0]['id'],)).fetchone()
        if existing and existing['downloaded_at']:
            raise ValueError(f'参会名单第 {source_row} 行证明已下载，禁止覆盖。')
        resolved.append(dict(matches[0]))
    return resolved


def render(template_path, template, author, conference):
    values = {
        '姓名': author['name'], '文章标题': author['title'],
        '文章编号': author['number'], '会议名称': conference['name'],
        '会议时间': conference['event_date'], '会议地点': conference['location'],
        '组织者': conference['organizer'], '生成日期': date.today().isoformat(),
    }
    if Path(template_path).suffix.lower() == '.pdf':
        result = fill_pdf_template(template, values, blank_paper_number=False)
    else:
        result = export_pdf(fill_docx(template, values))
    if not result.startswith(b'%PDF-') or not PdfReader(io.BytesIO(result)).pages:
        raise ValueError('参会证明 PDF 生成失败。')
    return result


def generate(db, attendance_path, template_path, output_dir, conference_id,
             evidence_ref, apply=False, confirm_release=False):
    if not evidence_ref or not evidence_ref.strip():
        raise ValueError('必须填写签到表或审批记录的依据编号。')
    rows = attendance_rows(attendance_path)
    authors = resolve_attendees(db, conference_id, rows)
    conference = db.execute('SELECT * FROM conferences WHERE id=?', (conference_id,)).fetchone()
    if not conference:
        raise ValueError('会议不存在。')
    suffix = Path(template_path).suffix.lower()
    template = Path(template_path).read_bytes()
    if suffix == '.pdf':
        validate_pdf_template(template)
    elif suffix == '.docx':
        template = prepare_docx(template)
    else:
        raise ValueError('证明模板只支持 .pdf 或 .docx。')
    if not apply:
        return {'eligible_attendees': len(authors), 'issued': 0, 'dry_run': True}
    if not confirm_release:
        raise ValueError('正式生成必须指定 --confirm-release。')
    output = Path(output_dir)
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    created, bindings = [], []
    try:
        for author in authors:
            document = render(template_path, template, author, conference)
            file = output / (secrets.token_hex(24) + '.pdf')
            with file.open('xb') as stream:
                stream.write(document)
            file.chmod(0o600)
            created.append(file)
            bindings.append((author['id'], file.name, int(time.time()), evidence_ref.strip()[:500]))
        db.execute('BEGIN IMMEDIATE')
        for author_id, filename, confirmed_at, source in bindings:
            existing = db.execute('SELECT downloaded_at FROM certificates WHERE author_id=?',
                                  (author_id,)).fetchone()
            if existing and existing['downloaded_at']:
                raise ValueError('生成期间有证明已下载；本批次未发放。')
            db.execute('''
              INSERT INTO certificates(author_id,eligible,pdf_path,downloaded_at,
                                       confirmed_at,confirmation_source)
              VALUES (?,1,?,NULL,?,?)
              ON CONFLICT(author_id) DO UPDATE SET eligible=1,pdf_path=excluded.pdf_path,
                confirmed_at=excluded.confirmed_at,
                confirmation_source=excluded.confirmation_source
            ''', (author_id, filename, confirmed_at, source))
        db.commit()
    except Exception:
        db.rollback()
        for file in created:
            file.unlink(missing_ok=True)
        raise
    return {'eligible_attendees': len(authors), 'issued': len(bindings), 'dry_run': False}


def main():
    parser = argparse.ArgumentParser(description='Generate confirmed IEIR participant certificates')
    parser.add_argument('--db', type=Path, required=True)
    parser.add_argument('--attendance', type=Path, required=True)
    parser.add_argument('--template', type=Path, required=True)
    parser.add_argument('--dir', type=Path, required=True)
    parser.add_argument('--conference-id', type=int, default=1)
    parser.add_argument('--evidence-ref', required=True)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--confirm-release', action='store_true')
    args = parser.parse_args()
    initialize(args.db)
    with connect(args.db) as db:
        print(generate(db, args.attendance, args.template, args.dir,
                       args.conference_id, args.evidence_ref,
                       args.apply, args.confirm_release))


if __name__ == '__main__':
    main()
