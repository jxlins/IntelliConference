"""Build private proceedings artifacts from a reviewed paper index CSV.

CSV columns: paper_id,title,authors,pdf_path.  Run on a build machine, then
transfer the output directory into IEIR_PROCEEDINGS_DIR outside the web root.
"""

import argparse
import csv
import json
import os
import re
import secrets
import shutil
import zipfile
from pathlib import Path

from pypdf import PdfReader, PdfWriter


FIELDS = ('paper_id', 'title', 'authors', 'pdf_path')


def read_index(path):
    base = Path(path).resolve().parent
    with Path(path).open('r', encoding='utf-8-sig', newline='') as stream:
        reader = csv.DictReader(stream)
        if not reader.fieldnames or not set(FIELDS) <= set(reader.fieldnames):
            raise ValueError('CSV 必须包含 paper_id,title,authors,pdf_path 四列。')
        rows, seen = [], set()
        for line, item in enumerate(reader, start=2):
            paper_id = (item['paper_id'] or '').strip()
            title = (item['title'] or '').strip()
            authors = (item['authors'] or '').strip()
            file_name = (item['pdf_path'] or '').strip()
            if not all((paper_id, title, authors, file_name)) or len(paper_id) > 100:
                raise ValueError(f'CSV 第 {line} 行有空值或 Paper ID 过长。')
            if paper_id.casefold() in seen:
                raise ValueError(f'重复 Paper ID：{paper_id}')
            seen.add(paper_id.casefold())
            pdf = (base / file_name).resolve()
            if not pdf.is_file() or pdf.suffix.lower() != '.pdf':
                raise ValueError(f'CSV 第 {line} 行 PDF 不存在：{file_name}')
            source = PdfReader(str(pdf), strict=False)
            if source.is_encrypted or not source.pages:
                raise ValueError(f'CSV 第 {line} 行 PDF 已加密或没有页面。')
            rows.append({'id': paper_id, 'title': title, 'authors': authors,
                         'source': pdf, 'pages': len(source.pages)})
    if not rows:
        raise ValueError('CSV 没有论文记录。')
    return rows


def build(index_path, output_dir, replace=False):
    rows = read_index(index_path)
    output = Path(output_dir).resolve()
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    manifest_file = output / 'manifest.json'
    if manifest_file.exists() and not replace:
        raise ValueError('目录中已有 manifest.json；更新时需显式指定 --replace。')
    full_name = secrets.token_hex(24) + '.pdf'
    zip_name = secrets.token_hex(24) + '.zip'
    full_tmp = output / (full_name + '.tmp')
    zip_tmp = output / (zip_name + '.tmp')
    manifest_tmp = output / 'manifest.json.tmp'
    manifest = {'full_pdf': full_name, 'papers_zip': zip_name, 'papers': []}
    writer = PdfWriter()
    created = []
    try:
        with zipfile.ZipFile(zip_tmp, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
            for index, row in enumerate(rows, start=1):
                private_name = secrets.token_hex(24) + '.pdf'
                target = output / private_name
                shutil.copyfile(row['source'], target)
                target.chmod(0o600)
                created.append(target)
                safe_id = re.sub(r'[^A-Za-z0-9_-]+', '_', row['id'])[:80]
                archive.write(target, f'Paper_{index:03d}_{safe_id}.pdf')
                writer.append(str(target))
                manifest['papers'].append({
                    'id': row['id'], 'title': row['title'],
                    'authors': row['authors'], 'file': private_name,
                })
        with full_tmp.open('wb') as stream:
            writer.write(stream)
        writer.close()
        if len(PdfReader(str(full_tmp)).pages) != sum(row['pages'] for row in rows):
            raise ValueError('完整论文集页数校验失败。')
        with zipfile.ZipFile(zip_tmp) as archive:
            if len(archive.namelist()) != len(rows) or archive.testzip() is not None:
                raise ValueError('单篇论文 ZIP 校验失败。')
        manifest_tmp.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')
        os.replace(full_tmp, output / full_name)
        os.replace(zip_tmp, output / zip_name)
        (output / full_name).chmod(0o600)
        (output / zip_name).chmod(0o600)
        # Manifest is the publication switch and is written last.
        os.replace(manifest_tmp, manifest_file)
    except Exception:
        writer.close()
        for path in (full_tmp, zip_tmp, manifest_tmp, *created):
            path.unlink(missing_ok=True)
        raise
    return {'papers': len(rows), 'pages': sum(row['pages'] for row in rows),
            'manifest': str(manifest_file)}


def main():
    parser = argparse.ArgumentParser(description='Build private IEIR proceedings')
    parser.add_argument('--index', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--replace', action='store_true')
    args = parser.parse_args()
    print(build(args.index, args.out, args.replace))


if __name__ == '__main__':
    main()
