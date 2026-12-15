"""Import accepted-paper records into the standalone invitation database."""
import argparse
import csv
import sys
from pathlib import Path

from app import ROOT, connect, initialize

REQUIRED_COLUMNS = {
    'conference_id', 'paper_number', 'paper_title',
    'decision_status', 'author_name', 'affiliation',
}
VALID_STATUSES = {'PENDING', 'ACCEPTED', 'REJECTED'}


def clean(value, label, limit=500):
    value = (value or '').strip()
    if not value:
        raise ValueError(f'{label}不能为空。')
    if len(value) > limit or any(ord(char) < 32 and char not in '\t' for char in value):
        raise ValueError(f'{label}格式无效或过长。')
    return value


def import_papers(database, csv_file):
    initialize(database)
    paper_ids = set()
    author_count = 0
    with Path(csv_file).open('r', encoding='utf-8-sig', newline='') as stream:
        reader = csv.DictReader(stream)
        missing = REQUIRED_COLUMNS - set(reader.fieldnames or [])
        if missing:
            raise ValueError('CSV缺少列：' + '、'.join(sorted(missing)))
        with connect(database) as db:
            for line_number, row in enumerate(reader, start=2):
                try:
                    conference_id = int(clean(row['conference_id'], '会议ID', 20))
                    number = clean(row['paper_number'], '论文编号', 100)
                    title = clean(row['paper_title'], '论文名称', 1000)
                    status = clean(row['decision_status'], '录用状态', 20).upper()
                    author = clean(row['author_name'], '作者姓名', 100)
                    affiliation = (row.get('affiliation') or '').strip()
                    if status not in VALID_STATUSES:
                        raise ValueError('录用状态只能是 PENDING、ACCEPTED 或 REJECTED。')
                    if len(affiliation) > 500:
                        raise ValueError('作者机构不能超过500字。')
                    if not db.execute('SELECT 1 FROM conferences WHERE id=?', (conference_id,)).fetchone():
                        raise ValueError(f'会议ID {conference_id} 不存在，请先在网页中创建会议。')
                    db.execute('''
                      INSERT INTO papers(conference_id,number,title,decision_status) VALUES (?,?,?,?)
                      ON CONFLICT(conference_id,number) DO UPDATE SET
                        title=excluded.title,decision_status=excluded.decision_status
                    ''', (conference_id, number, title, status))
                    paper_id = db.execute(
                        'SELECT id FROM papers WHERE conference_id=? AND number=?',
                        (conference_id, number)).fetchone()['id']
                    paper_ids.add(paper_id)
                    exists = db.execute(
                        'SELECT 1 FROM authors WHERE paper_id=? AND name=? AND affiliation=?',
                        (paper_id, author, affiliation)).fetchone()
                    if not exists:
                        db.execute('INSERT INTO authors(paper_id,name,affiliation) VALUES (?,?,?)',
                                   (paper_id, author, affiliation))
                        author_count += 1
                except (ValueError, TypeError) as exc:
                    raise ValueError(f'CSV第{line_number}行：{exc}') from exc
    return len(paper_ids), author_count


def list_data(database):
    initialize(database)
    with connect(database) as db:
        conferences = list(db.execute('SELECT id,name FROM conferences ORDER BY id'))
        papers = list(db.execute('''
          SELECT p.number,p.title,p.decision_status,c.name AS conference_name,
                 GROUP_CONCAT(a.name, ' / ') AS authors
          FROM papers p JOIN conferences c ON c.id=p.conference_id
          LEFT JOIN authors a ON a.paper_id=p.id
          GROUP BY p.id ORDER BY c.id,p.number
        '''))
    print('\n会议：')
    for row in conferences:
        print(f"  ID {row['id']}: {row['name']}")
    print('\n论文：')
    for row in papers:
        print(f"  {row['number']} | {row['decision_status']} | {row['title']} | {row['authors'] or '无作者'}")


def main():
    parser = argparse.ArgumentParser(description='邀请函生成器数据管理')
    parser.add_argument('--db', type=Path, default=ROOT / 'invitation.sqlite3')
    subparsers = parser.add_subparsers(dest='command', required=True)
    importer = subparsers.add_parser('import-papers', help='从CSV导入论文、作者和录用状态')
    importer.add_argument('csv_file', type=Path)
    subparsers.add_parser('list', help='查看会议、论文、作者和录用状态')
    args = parser.parse_args()
    try:
        if args.command == 'import-papers':
            papers, authors = import_papers(args.db, args.csv_file)
            print(f'导入完成：处理 {papers} 篇论文，新增 {authors} 条作者记录。')
        else:
            list_data(args.db)
        return 0
    except (OSError, ValueError) as exc:
        print(f'操作失败：{exc}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
