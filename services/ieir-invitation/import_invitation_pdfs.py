"""Bind the reviewed per-author invitation PDFs to the private author roster.

The ZIP comes from the offline one-author-one-PDF batch. Its RowNNN filename
component is matched to the workbook's Author List row, then to a DB author.
"""

import argparse
import io
import re
import secrets
import zipfile
from pathlib import Path

from openpyxl import load_workbook
from pypdf import PdfReader

import access_control as access
from app import connect, initialize
from import_invitation_list import HEADERS, cell


def row_index(xlsx):
    workbook = load_workbook(xlsx, read_only=True, data_only=True)
    try:
        sheet = workbook['Author List']
        rows = sheet.iter_rows(values_only=True)
        if tuple(cell(value) for value in next(rows)[:5]) != HEADERS:
            raise ValueError('Author List 表头不符。')
        return [(number, cell(row[1]), cell(row[2]), cell(row[3]), cell(row[4]))
                for number, row in enumerate(rows, start=2)
                if cell(row[1]) and cell(row[3])]
    finally:
        workbook.close()


def match_author(db, conference_id, name, affiliation, paper_number):
    rows = db.execute('''
      SELECT a.id,a.name,a.affiliation FROM authors a JOIN papers p ON p.id=a.paper_id
      WHERE p.conference_id=? AND LOWER(TRIM(p.number))=?
    ''', (conference_id, access.normalize_paper(paper_number))).fetchall()
    matches = [row for row in rows
               if access.normalize_name(row['name']) == access.normalize_name(name)
               and row['affiliation'].strip() == affiliation]
    if len(matches) != 1:
        raise ValueError(f'作者记录未唯一匹配：Paper ID {paper_number} / 源表行待核对。')
    return matches[0]['id']


def import_pdfs(db, xlsx, archive_path, output_dir, conference_id=1, replace=False):
    rows = row_index(xlsx)
    output = Path(output_dir)
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    created, bindings = [], []
    try:
        with zipfile.ZipFile(archive_path) as archive:
            pdfs = [item for item in archive.infolist()
                    if not item.is_dir() and item.filename.lower().endswith('.pdf')]
            by_row = {}
            for item in pdfs:
                match = re.search(r'Row(\d{3})_', Path(item.filename).name)
                if match:
                    by_row.setdefault(int(match.group(1)), []).append(item)
            for source_row, name, affiliation, paper_number, paper_title in rows:
                candidates = by_row.get(source_row, [])
                if len(candidates) != 1:
                    raise ValueError(f'源表第 {source_row} 行在 ZIP 中未唯一匹配 PDF。')
                author_id = match_author(db, conference_id, name, affiliation, paper_number)
                if not replace and db.execute('SELECT 1 FROM invitation_files WHERE author_id=?',
                                              (author_id,)).fetchone():
                    raise ValueError('已有邀请函文件；覆盖时需显式指定 --replace。')
                document = archive.read(candidates[0])
                if not document.startswith(b'%PDF-'):
                    raise ValueError(f'源表第 {source_row} 行对应文件不是 PDF。')
                reader = PdfReader(io.BytesIO(document), strict=False)
                if reader.is_encrypted or not reader.pages:
                    raise ValueError(f'源表第 {source_row} 行对应 PDF 无法读取。')
                extracted = ''.join(''.join(page.extract_text().split()) for page in reader.pages).casefold()
                if ''.join(name.split()).casefold() not in extracted or \
                        ''.join(paper_title.split()).casefold() not in extracted:
                    raise ValueError(f'源表第 {source_row} 行的 PDF 姓名或论文标题不匹配。')
                destination = output / (secrets.token_hex(24) + '.pdf')
                with destination.open('xb') as stream:
                    stream.write(document)
                destination.chmod(0o600)
                created.append(destination)
                bindings.append((author_id, destination.name))
        if len({row[0] for row in bindings}) != len(rows):
            raise ValueError('多个 Excel 行对应同一作者数据库记录。')
        db.executemany('''INSERT INTO invitation_files(author_id,pdf_path) VALUES (?,?)
                          ON CONFLICT(author_id) DO UPDATE SET pdf_path=excluded.pdf_path''', bindings)
        db.commit()
    except Exception:
        db.rollback()
        for path in created:
            path.unlink(missing_ok=True)
        raise
    return len(bindings)


def main():
    parser = argparse.ArgumentParser(description='Import reviewed author invitation PDFs')
    parser.add_argument('--db', type=Path, required=True)
    parser.add_argument('--xlsx', type=Path, required=True)
    parser.add_argument('--zip', type=Path, required=True)
    parser.add_argument('--dir', type=Path, required=True)
    parser.add_argument('--conference-id', type=int, default=1)
    parser.add_argument('--replace', action='store_true')
    args = parser.parse_args()
    initialize(args.db)
    with connect(args.db) as db:
        count = import_pdfs(db, args.xlsx, args.zip, args.dir,
                            args.conference_id, args.replace)
    print(f'Bound {count} reviewed invitation PDFs to authors.')


if __name__ == '__main__':
    main()
