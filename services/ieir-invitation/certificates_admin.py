"""Register approved participant PDFs without exposing the private files online.

An operator must confirm attendance explicitly.  A PDF is copied into the
service's private data directory under an unpredictable filename.
"""

import argparse
import secrets
import shutil
import time
from pathlib import Path

import access_control as access
from app import connect, initialize


def find_author(db, conference_id, name, paper_number):
    rows = db.execute('''
      SELECT a.id,a.name,p.number FROM authors a JOIN papers p ON p.id=a.paper_id
      WHERE p.conference_id=? AND LOWER(TRIM(p.number))=?
            AND p.decision_status='ACCEPTED'
    ''', (conference_id, access.normalize_paper(paper_number))).fetchall()
    matching = [row for row in rows if access.normalize_name(row['name']) == access.normalize_name(name)]
    if len(matching) != 1:
        raise ValueError('作者与 Paper ID 未唯一匹配；请核对名单。')
    return matching[0]


def register(db, root, conference_id, name, paper_number, pdf, confirmed, evidence):
    if not confirmed:
        raise ValueError('必须明确确认实际参会后才能登记证明。')
    if not evidence or not evidence.strip():
        raise ValueError('必须记录参会确认依据。')
    source = Path(pdf)
    if not source.is_file() or source.suffix.lower() != '.pdf':
        raise ValueError('请指定存在的 PDF 文件。')
    with source.open('rb') as stream:
        if stream.read(5) != b'%PDF-':
            raise ValueError('文件不是有效 PDF。')
    author = find_author(db, conference_id, name, paper_number)
    previous = db.execute('SELECT downloaded_at FROM certificates WHERE author_id=?', (author['id'],)).fetchone()
    if previous and previous['downloaded_at']:
        raise ValueError('该作者已经下载过证明；不得覆盖已发放记录。')
    root = Path(root)
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    destination = root / (secrets.token_hex(24) + '.pdf')
    with source.open('rb') as input_file, destination.open('xb') as output_file:
        shutil.copyfileobj(input_file, output_file)
    destination.chmod(0o600)
    try:
        db.execute('''
          INSERT INTO certificates(author_id,eligible,pdf_path,downloaded_at,confirmed_at,confirmation_source)
          VALUES (?,1,?,NULL,?,?)
          ON CONFLICT(author_id) DO UPDATE SET eligible=1,pdf_path=excluded.pdf_path,
            confirmed_at=excluded.confirmed_at,confirmation_source=excluded.confirmation_source
        ''', (author['id'], destination.name, int(time.time()), evidence.strip()[:500]))
        db.commit()
    except Exception:
        destination.unlink(missing_ok=True)
        raise
    return {'author': author['name'], 'paper_id': author['number'], 'status': 'Not Downloaded'}


def list_status(db, conference_id):
    return [dict(row) for row in db.execute('''
      SELECT p.number AS paper_id,a.name,
             CASE WHEN c.downloaded_at IS NOT NULL THEN 'Downloaded'
                  ELSE 'Not Downloaded' END AS status,
             c.downloaded_at
      FROM certificates c JOIN authors a ON a.id=c.author_id
      JOIN papers p ON p.id=a.paper_id WHERE p.conference_id=?
      ORDER BY p.number,a.name
    ''', (conference_id,))]


def main():
    parser = argparse.ArgumentParser(description='IEIR certificate release administration')
    parser.add_argument('--db', type=Path, required=True)
    parser.add_argument('--dir', type=Path, required=True, help='private certificate directory')
    parser.add_argument('--conference-id', type=int, default=1)
    commands = parser.add_subparsers(dest='command', required=True)
    issue = commands.add_parser('register')
    issue.add_argument('--author', required=True)
    issue.add_argument('--paper-id', required=True)
    issue.add_argument('--pdf', type=Path, required=True)
    issue.add_argument('--confirm-attendance', action='store_true')
    issue.add_argument('--evidence', required=True, help='attendance register reference or approval record')
    commands.add_parser('status')
    args = parser.parse_args()
    initialize(args.db)
    with connect(args.db) as db:
        if args.command == 'register':
            print(register(db, args.dir, args.conference_id, args.author, args.paper_id,
                           args.pdf, args.confirm_attendance, args.evidence))
        else:
            for row in list_status(db, args.conference_id):
                print(f"{row['paper_id']}\t{row['name']}\t{row['status']}\t{row['downloaded_at'] or ''}")


if __name__ == '__main__':
    main()
