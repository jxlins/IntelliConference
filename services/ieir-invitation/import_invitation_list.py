"""Import the current private Invitation Letter List without committing PII.

Only the Author List sheet is used. Rows with no Paper ID remain unresolved and
cannot pass the public Name + Paper ID verification until corrected in source.
"""

import argparse
from pathlib import Path

from openpyxl import load_workbook

from app import connect, initialize
from setup_ieir2026 import CONFERENCE


HEADERS = ('Title', 'Author Name', 'Affiliation', 'Paper ID', 'Paper Title')


def cell(value):
    if value is None:
        return ''
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def read_roster(path):
    workbook = load_workbook(path, read_only=True, data_only=True)
    try:
        if 'Author List' not in workbook:
            raise ValueError('缺少 Author List 工作表。')
        sheet = workbook['Author List']
        rows = sheet.iter_rows(values_only=True)
        header = tuple(cell(value) for value in next(rows)[:5])
        if header != HEADERS:
            raise ValueError(f'Author List 表头不符：{header}')
        valid, unresolved, titles = [], [], {}
        for number, values in enumerate(rows, start=2):
            title, name, affiliation, paper_id, paper_title = (cell(value) for value in values[:5])
            if not any((title, name, affiliation, paper_id, paper_title)):
                continue
            if not name or not paper_title:
                raise ValueError(f'第 {number} 行缺少作者姓名或论文标题。')
            if not paper_id:
                unresolved.append((number, name, affiliation, paper_title))
                continue
            if paper_id in titles and titles[paper_id] != paper_title:
                raise ValueError(f'Paper ID {paper_id} 对应多个不同标题。')
            titles[paper_id] = paper_title
            valid.append((paper_id, paper_title, name, affiliation))
        return valid, unresolved, len(titles)
    finally:
        workbook.close()


def import_roster(db, conference_id, valid, unresolved, replace_existing):
    if replace_existing:
        for table in ('certificates', 'invitation_files'):
            existing = db.execute(f'''SELECT 1 FROM {table} f JOIN authors a ON a.id=f.author_id
                                     JOIN papers p ON p.id=a.paper_id
                                     WHERE p.conference_id=? LIMIT 1''',
                                  (conference_id,)).fetchone()
            if existing:
                raise ValueError('已有邀请函或参会证明关联文件，不可直接替换作者 ID。')
        db.execute('DELETE FROM authors WHERE paper_id IN (SELECT id FROM papers WHERE conference_id=?)',
                   (conference_id,))
        db.execute('DELETE FROM papers WHERE conference_id=?', (conference_id,))
    db.execute('''CREATE TABLE IF NOT EXISTS unresolved_author_list (
        conference_id INTEGER NOT NULL, source_row INTEGER NOT NULL,
        name TEXT NOT NULL, affiliation TEXT NOT NULL, paper_title TEXT NOT NULL,
        PRIMARY KEY(conference_id,source_row))''')
    db.execute('DELETE FROM unresolved_author_list WHERE conference_id=?', (conference_id,))
    db.executemany('''INSERT INTO unresolved_author_list
                     (conference_id,source_row,name,affiliation,paper_title)
                     VALUES (?,?,?,?,?)''',
                   [(conference_id, *row) for row in unresolved])
    for number, title, name, affiliation in valid:
        db.execute('''INSERT INTO papers(conference_id,number,title,decision_status)
                      VALUES (?,?,?,'ACCEPTED')
                      ON CONFLICT(conference_id,number) DO UPDATE SET
                        title=excluded.title,decision_status='ACCEPTED' ''',
                   (conference_id, number, title))
        paper_id = db.execute('SELECT id FROM papers WHERE conference_id=? AND number=?',
                              (conference_id, number)).fetchone()['id']
        exists = db.execute('SELECT 1 FROM authors WHERE paper_id=? AND name=? AND affiliation=?',
                            (paper_id, name, affiliation)).fetchone()
        if not exists:
            db.execute('INSERT INTO authors(paper_id,name,affiliation) VALUES (?,?,?)',
                       (paper_id, name, affiliation))
    db.commit()


def main():
    parser = argparse.ArgumentParser(description='Import current IEIR Invitation Letter List')
    parser.add_argument('--xlsx', type=Path, required=True)
    parser.add_argument('--db', type=Path, required=True)
    parser.add_argument('--conference-id', type=int, default=1)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--replace-existing', action='store_true')
    args = parser.parse_args()
    valid, unresolved, papers = read_roster(args.xlsx)
    print(f'Author List: {len(valid) + len(unresolved)} rows, {len(valid)} with Paper ID, '
          f'{papers} papers, {len(unresolved)} unresolved rows')
    if unresolved:
        print('Missing Paper ID source rows:', ', '.join(str(row[0]) for row in unresolved))
    if not args.apply:
        print('Dry run only. Use --apply --replace-existing after backing up the database.')
        return
    initialize(args.db)
    with connect(args.db) as db:
        exists = db.execute('SELECT 1 FROM conferences WHERE id=?', (args.conference_id,)).fetchone()
        if not exists:
            db.execute('''INSERT INTO conferences(id,name,event_date,location,organizer,template)
                          VALUES (?,?,?,?,?,?)''', (args.conference_id, *CONFERENCE.values(), ''))
        import_roster(db, args.conference_id, valid, unresolved, args.replace_existing)
    print('Import committed.')


if __name__ == '__main__':
    main()
