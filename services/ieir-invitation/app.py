"""Standalone DOCX template -> database lookup -> downloadable PDF prototype."""
import argparse
import base64
import binascii
import hmac
import json
import os
import re
import secrets
import socket
import sqlite3
import threading
import time
import webbrowser
from datetime import date
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse, quote

import access_control as access

from word_template import MAX_UPLOAD, DOCX_TYPE, prepare_docx, fill_docx
from pdf_template import validate_pdf_template, fill_pdf_template
from pdf_export import export_pdf, engine_status, ExportError
from excel_import import import_excel

ROOT = Path(__file__).resolve().parent
DEFAULT_TEMPLATE = "尊敬的{{姓名}}：\n\n诚邀您携论文《{{文章标题}}》参加{{会议名称}}。\n\n会议时间：{{会议时间}}\n会议地点：{{会议地点}}\n\n期待您的莅临！\n\n{{组织者}}\n{{生成日期}}"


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


def initialize(path, demo=False):
    with connect(path) as db:
        db.executescript('''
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
        ''')
        paper_columns = {row['name'] for row in db.execute('PRAGMA table_info(papers)')}
        if 'decision_status' not in paper_columns:
            db.execute("ALTER TABLE papers ADD COLUMN decision_status TEXT NOT NULL DEFAULT 'PENDING'")
        template_columns = {row['name'] for row in db.execute('PRAGMA table_info(word_templates)')}
        if 'template_type' not in template_columns:
            db.execute("ALTER TABLE word_templates ADD COLUMN template_type TEXT NOT NULL DEFAULT 'DOCX'")
        if demo and not db.execute('SELECT 1 FROM conferences').fetchone():
            db.execute('INSERT INTO conferences VALUES (1,?,?,?,?,?)',
                       ('智能学术会议（演示）', '2026年10月20日', '上海 · 国际会议中心', '会议组委会', DEFAULT_TEMPLATE))
            db.executemany('INSERT INTO papers(id,conference_id,number,title,decision_status) VALUES (?,?,?,?,?)', [
                (1, 1, 'AI-001', '面向国际学术会议的智能会务系统研究', 'ACCEPTED'),
                (2, 1, 'AI-002', '大语言模型辅助的学术知识检索', 'ACCEPTED'),
                (3, 1, 'AI-003', '多模态信息融合方法研究', 'REJECTED')])
            db.executemany('INSERT INTO authors VALUES (?,?,?,?)', [
                (1, 1, '张三', '示例大学'), (2, 2, '张三', '示例大学'),
                (3, 3, '张三', '示例研究院'), (4, 1, '李四', '示例大学')])
        if demo:
            db.execute("UPDATE papers SET decision_status='ACCEPTED' WHERE conference_id=1 AND number IN ('AI-001','AI-002')")
            db.execute("UPDATE papers SET decision_status='REJECTED' WHERE conference_id=1 AND number='AI-003'")
        access.create_tables(db)


def list_conferences(db):
    return [dict(row) for row in db.execute('''
      SELECT c.id,c.name,c.event_date,c.location,c.organizer,t.filename AS template_filename,
             t.template_type
      FROM conferences c LEFT JOIN word_templates t ON t.conference_id=c.id ORDER BY c.id
    ''')]


def conference_stats(db, conference_id):
    conference = db.execute('SELECT id,name,event_date,location,organizer FROM conferences WHERE id=?',
                            (conference_id,)).fetchone()
    if not conference:
        return None
    template = db.execute('SELECT filename,template_type FROM word_templates WHERE conference_id=?',
                           (conference_id,)).fetchone()
    papers = db.execute('SELECT COUNT(*) AS n, '
                        "SUM(CASE WHEN decision_status='ACCEPTED' THEN 1 ELSE 0 END) AS accepted "
                        'FROM papers WHERE conference_id=?', (conference_id,)).fetchone()
    authors = db.execute('''SELECT COUNT(*) AS n FROM authors a
                            JOIN papers p ON a.paper_id=p.id WHERE p.conference_id=?''',
                         (conference_id,)).fetchone()
    return {
        'conference_id': conference['id'], 'name': conference['name'],
        'event_date': conference['event_date'], 'location': conference['location'],
        'organizer': conference['organizer'],
        'template_filename': template['filename'] if template else None,
        'template_type': template['template_type'] if template else None,
        'paper_count': papers['n'], 'accepted_count': papers['accepted'] or 0,
        'author_count': authors['n'],
    }


def save_conference(db, data):
    fields = [data[k].strip() for k in ('name', 'event_date', 'location', 'organizer')]
    if any(not value or len(value) > 500 for value in fields):
        raise ValueError('请填写完整会议资料，各字段最多500字。')
    document = None
    filename = None
    template_type = None
    if 'template_base64' in data:
        filename = data['template_filename'].replace('\\', '/').rsplit('/', 1)[-1]
        suffix = Path(filename).suffix.lower()
        if suffix not in ('.docx', '.pdf') or len(filename) > 255:
            raise ValueError('请上传 .docx 或 .pdf 模板；旧版 .doc 请先另存为 .docx。')
        try:
            document = base64.b64decode(data['template_base64'], validate=True)
        except (binascii.Error, ValueError) as exc:
            raise ValueError('模板上传不完整，请重新选择文件。') from exc
        if suffix == '.docx':
            document = prepare_docx(document)
            template_type = 'DOCX'
        else:
            validate_pdf_template(document)
            template_type = 'PDF'
    identifier = int(data.get('id') or 0)
    if identifier:
        if not db.execute('SELECT 1 FROM conferences WHERE id=?', (identifier,)).fetchone():
            raise ValueError('会议不存在。')
        if document is None and not db.execute('SELECT 1 FROM word_templates WHERE conference_id=?', (identifier,)).fetchone():
            raise ValueError('请先上传 Word 或 PDF 邀请函模板。')
        db.execute('UPDATE conferences SET name=?,event_date=?,location=?,organizer=? WHERE id=?', (*fields, identifier))
    else:
        if document is None:
            raise ValueError('请上传 Word 或 PDF 邀请函模板。')
        identifier = db.execute('INSERT INTO conferences(name,event_date,location,organizer,template) VALUES (?,?,?,?,?)',
                                (*fields, '')).lastrowid
    if document is not None:
        db.execute('INSERT INTO word_templates(conference_id,filename,document,template_type) VALUES (?,?,?,?) '
                   'ON CONFLICT(conference_id) DO UPDATE SET filename=excluded.filename,document=excluded.document,template_type=excluded.template_type',
                   (identifier, filename, document, template_type))
    return identifier


def eligibility(db, conference_id, name, paper_number):
    name = access.normalize_name(name)
    if not name or len(name) > 100:
        raise ValueError('请输入有效姓名（最多100字）。')
    paper_number = access.normalize_paper(paper_number)
    if not paper_number or len(paper_number) > 100 or any(ord(char) < 32 for char in paper_number):
        raise ValueError('请输入有效论文编号（最多100字）。')
    rows = db.execute('''
      SELECT a.name, a.affiliation, p.number, p.title, p.decision_status
      FROM authors a JOIN papers p ON a.paper_id=p.id
      WHERE p.conference_id=? AND LOWER(TRIM(p.number))=?
      ORDER BY a.id
    ''', (conference_id, paper_number)).fetchall()
    row = next((row for row in rows if access.normalize_name(row['name']) == name
                and row['decision_status'] == 'ACCEPTED'), None)
    if not row:
        return None
    return dict(row)


def prepare_invitation(db, conference_id, name, paper_number, selected=None):
    conference = db.execute('SELECT * FROM conferences WHERE id=?', (conference_id,)).fetchone()
    if not conference:
        raise ValueError('会议不存在。')
    selected = selected or eligibility(db, conference_id, name, paper_number)
    if not selected:
        raise ValueError(access.MISMATCH)
    template = db.execute('SELECT document,template_type FROM word_templates WHERE conference_id=?', (conference_id,)).fetchone()
    if not template:
        raise ValueError('组织者尚未上传 Word 或 PDF 模板，请先上传并保存。')
    values = dict(zip(['姓名', '文章标题', '文章编号', '会议名称', '会议时间', '会议地点', '组织者', '生成日期'],
                      [selected['name'], selected['title'], '', conference['name'],
                       conference['event_date'], conference['location'], conference['organizer'], date.today().isoformat()]))
    if template['template_type'] == 'PDF':
        return 'PDF', fill_pdf_template(template['document'], values), selected['number']
    return 'DOCX', fill_docx(template['document'], values), selected['number']


def generate_docx(db, conference_id, name, paper_number):
    template_type, document, _ = prepare_invitation(db, conference_id, name, paper_number)
    if template_type != 'DOCX':
        raise ValueError('当前会议使用 PDF 模板。')
    return document


class LocalServer(ThreadingHTTPServer):
    allow_reuse_address = False

    def server_bind(self):
        if hasattr(socket, 'SO_EXCLUSIVEADDRUSE'):
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        super().server_bind()


class Handler(BaseHTTPRequestHandler):
    PUBLIC_POST_PATHS = {
        '/api/eligibility', '/api/generate', '/api/certificate/verify',
        '/api/certificate/download', '/api/proceedings/unlock',
        '/api/proceedings/catalog', '/api/proceedings/download',
    }
    ADMIN_POST_PATHS = {'/api/conferences', '/api/import-excel'}
    ADMIN_GET_PATHS = {'/api/stats', '/api/conferences'}

    def public_path(self):
        return urlparse(self.path).path in self.PUBLIC_POST_PATHS

    def origin_allowed(self, public=False):
        origin = self.headers.get('Origin')
        if not origin:
            return True
        host = self.headers.get('Host')
        if origin in (f'http://{host}', f'https://{host}'):
            return True
        return public and ('*' in self.server.allowed_origins or origin in self.server.allowed_origins)

    def key_allowed(self, header, expected):
        return not expected or (header and hmac.compare_digest(header.strip(), expected))

    def rate_allowed(self):
        client = self.client_ip()
        key = f'{client}:{urlparse(self.path).path}'
        now = time.monotonic()
        with self.server.rate_lock:
            started, count = self.server.rate_windows.get(key, (now, 0))
            if now - started >= 60:
                started, count = now, 0
            count += 1
            self.server.rate_windows[key] = (started, count)
            return count <= self.server.rate_limit

    def client_ip(self):
        peer = self.client_address[0]
        if peer in ('127.0.0.1', '::1'):
            forwarded = self.headers.get('X-Forwarded-For', '').split(',', 1)[0].strip()
            if forwarded:
                return forwarded[:64]
        return peer

    def browser_id(self):
        cookie = self.headers.get('Cookie', '')
        match = re.search(r'(?:^|;\s*)ieir_browser=([0-9a-f]{32})(?:;|$)', cookie)
        if match:
            return match.group(1)
        self.new_browser_id = secrets.token_hex(16)
        return self.new_browser_id

    def authorize_get(self, path):
        if path in self.ADMIN_GET_PATHS and not self.key_allowed(
                self.headers.get('X-Admin-Key'), self.server.admin_api_key):
            self.reply(401, {'error': '管理员接口密钥无效。'})
            return False
        return True

    def authorize_post(self):
        path = urlparse(self.path).path
        public = path in self.PUBLIC_POST_PATHS
        if not self.origin_allowed(public):
            self.reply(403, {'error': '请求来源不在允许列表中。'})
            return False
        if public:
            if not self.key_allowed(self.headers.get('X-Invitation-Key'), self.server.public_api_key):
                self.reply(401, {'error': '邀请函接口密钥无效。'})
                return False
            if not self.rate_allowed():
                self.reply(429, {'error': '请求过于频繁，请稍后再试。'})
                return False
        elif path in self.ADMIN_POST_PATHS:
            if not self.key_allowed(self.headers.get('X-Admin-Key'), self.server.admin_api_key):
                self.reply(401, {'error': '管理员接口密钥无效。'})
                return False
        return True

    def reply(self, status, body, content_type='application/json; charset=utf-8', filename=None):
        data = body if isinstance(body, bytes) else (json.dumps(body, ensure_ascii=False) if isinstance(body, (dict, list)) else body).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', content_type)
        self.send_header('Content-Length', str(len(data)))
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Robots-Tag', 'noindex, nofollow')
        if getattr(self, 'new_browser_id', None):
            cookie = f'ieir_browser={self.new_browser_id}; HttpOnly; SameSite=Lax; Path=/; Max-Age=2592000'
            if self.headers.get('X-Forwarded-Proto') == 'https':
                cookie += '; Secure'
            self.send_header('Set-Cookie', cookie)
        origin = self.headers.get('Origin')
        if origin and self.public_path() and self.origin_allowed(True):
            self.send_header('Access-Control-Allow-Origin', origin)
            self.send_header('Vary', 'Origin')
        if filename:
            self.send_header('Content-Disposition', "attachment; filename*=UTF-8''" + quote(filename))
        self.end_headers()
        self.wfile.write(data)

    def reply_file(self, path, content_type, filename):
        self.send_response(200)
        self.send_header('Content-Type', content_type)
        self.send_header('Content-Length', str(path.stat().st_size))
        self.send_header('Content-Disposition', "attachment; filename*=UTF-8''" + quote(filename))
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('X-Robots-Tag', 'noindex, nofollow')
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        with path.open('rb') as source:
            while chunk := source.read(1024 * 1024):
                self.wfile.write(chunk)

    def do_OPTIONS(self):
        if not self.public_path() or not self.origin_allowed(True):
            return self.reply(403, {'error': '不允许跨站请求。'})
        self.send_response(204)
        self.send_header('Access-Control-Allow-Origin', self.headers.get('Origin'))
        self.send_header('Access-Control-Allow-Methods', 'POST, OPTIONS')
        self.send_header('Access-Control-Allow-Headers', 'Content-Type, X-Invitation-Key')
        self.send_header('Access-Control-Max-Age', '3600')
        self.send_header('Vary', 'Origin')
        self.end_headers()

    def do_GET(self):
        url = urlparse(self.path)
        if not self.authorize_get(url.path):
            return
        try:
            with connect(self.server.database) as db:
                if url.path == '/':
                    return self.reply(200, (ROOT / 'author.html').read_text(encoding='utf-8'), 'text/html; charset=utf-8')
                if url.path == '/author.html':
                    return self.reply(200, (ROOT / 'author.html').read_text(encoding='utf-8'), 'text/html; charset=utf-8')
                if url.path == '/admin.html':
                    return self.reply(200, (ROOT / 'admin.html').read_text(encoding='utf-8'), 'text/html; charset=utf-8')
                if url.path == '/certificate.html':
                    return self.reply(200, (ROOT / 'certificate.html').read_text(encoding='utf-8'), 'text/html; charset=utf-8')
                if url.path == '/proceedings.html':
                    return self.reply(200, (ROOT / 'proceedings.html').read_text(encoding='utf-8'), 'text/html; charset=utf-8')
                if url.path == '/api/stats':
                    conference_id = int(url.query.split('=', 1)[1]) if '=' in url.query else 1
                    stats = conference_stats(db, conference_id)
                    if stats is None:
                        return self.reply(404, {'error': '会议不存在。'})
                    return self.reply(200, stats)
                if url.path == '/api/conferences':
                    return self.reply(200, list_conferences(db))
                if url.path == '/api/health':
                    engine = engine_status()
                    certificates_ready = bool(db.execute('''
                        SELECT 1 FROM certificates WHERE eligible=1 AND confirmed_at IS NOT NULL
                        LIMIT 1
                    ''').fetchone())
                    return self.reply(200, {
                        'pdf_available': engine['available'], 'engine': engine['engine'],
                        'public_api_key_required': bool(self.server.public_api_key),
                        'admin_api_key_required': bool(self.server.admin_api_key),
                        'proceedings_ready': proceedings_ready(
                            self.server.proceedings_dir, self.server.proceedings_password),
                        'certificates_ready': certificates_ready,
                    })
            self.reply(404, {'error': '未找到页面。'})
        except ValueError as exc:
            self.reply(400, {'error': str(exc)})

    def do_POST(self):
        path = urlparse(self.path).path
        if not self.authorize_post():
            return
        if self.headers.get('Content-Type', '').split(';')[0] != 'application/json':
            return self.reply(415, {'error': '请使用JSON请求。'})
        try:
            length = int(self.headers.get('Content-Length', '0'))
            if not 0 < length <= MAX_UPLOAD * 4 // 3 + 10000:
                raise ValueError('请求过大，请上传不超过10MB的 Word 模板。')
            data = json.loads(self.rfile.read(length))
            if not isinstance(data, dict):
                raise ValueError('请求必须是JSON对象。')
            with connect(self.server.database) as db:
                if path == '/api/conferences':
                    identifier = save_conference(db, data)
                    # Commit before reporting a successfully saved template.
                    db.commit()
                    return self.reply(200, {'id': identifier})
                if path == '/api/import-excel':
                    conference_id = int(data['conference_id'])
                    if not db.execute('SELECT 1 FROM conferences WHERE id=?', (conference_id,)).fetchone():
                        raise ValueError('会议不存在，请先保存会议。')
                    filename = str(data.get('filename') or '')
                    if not filename.lower().endswith('.xlsx'):
                        raise ValueError('仅支持 .xlsx Excel文件。')
                    try:
                        excel_data = base64.b64decode(data['excel_base64'], validate=True)
                    except (binascii.Error, ValueError) as exc:
                        raise ValueError('Excel上传不完整，请重新选择文件。') from exc
                    result = import_excel(db, conference_id, excel_data,
                                          bool(data.get('replace_existing', True)))
                    db.commit()
                    return self.reply(200, result)
                if path == '/api/eligibility':
                    paper, outcome = access.verify_author(
                        db, int(data['conference_id']), data.get('name'), data.get('paper_number'),
                        self.client_ip(), self.browser_id(), 'invitation')
                    if not paper:
                        return self.reply(200, {'eligible': False, 'error': access.MISMATCH})
                    return self.reply(200, {'eligible': True, 'paper_number': paper['number'], 'paper_title': paper['title']})
                if path == '/api/generate':
                    paper, outcome = access.verify_author(
                        db, int(data['conference_id']), data.get('name'), data.get('paper_number'),
                        self.client_ip(), self.browser_id(), 'invitation')
                    if not paper:
                        return self.reply(403, {'error': access.MISMATCH})
                    registered = db.execute('SELECT pdf_path FROM invitation_files WHERE author_id=?',
                                            (paper['author_id'],)).fetchone()
                    if registered:
                        private_pdf = private_path(self.server.invitations_dir, registered['pdf_path'], '.pdf')
                        return self.reply_file(private_pdf, 'application/pdf',
                                               f'IEIR2026_Invitation_{paper["number"]}.pdf')
                    template_type, document, paper_number = prepare_invitation(
                        db, int(data['conference_id']), data['name'], data['paper_number'], paper)
                if path == '/api/certificate/verify':
                    paper, outcome = access.verify_author(
                        db, int(data['conference_id']), data.get('name'), data.get('paper_number'),
                        self.client_ip(), self.browser_id(), 'certificate')
                    if not paper:
                        return self.reply(403, {'error': access.MISMATCH})
                    certificate = db.execute('SELECT eligible,pdf_path,downloaded_at,confirmed_at FROM certificates WHERE author_id=?',
                                             (paper['author_id'],)).fetchone()
                    if not certificate or not certificate['eligible'] or not certificate['pdf_path'] or not certificate['confirmed_at']:
                        return self.reply(200, {'status': 'Not Eligible'})
                    if certificate['downloaded_at']:
                        return self.reply(200, {'status': 'Downloaded'})
                    token = access.issue_token(db, 'certificate', paper['author_id'])
                    return self.reply(200, {'status': 'Not Downloaded', 'token': token, 'expires_in': access.TOKEN_SECONDS})
                if path == '/api/certificate/download':
                    return self.download_certificate(db, data)
                if path == '/api/proceedings/unlock':
                    if not access.verify_proceedings_password(
                            db, data.get('password'), self.server.proceedings_password,
                            self.client_ip(), self.browser_id()):
                        return self.reply(403, {'error': access.MISMATCH})
                    if not proceedings_ready(self.server.proceedings_dir, self.server.proceedings_password):
                        return self.reply(503, {'error': '论文集尚未发布。'})
                    token = access.issue_token(db, 'proceedings', lifetime=30 * 60)
                    return self.reply(200, {'token': token, 'expires_in': 30 * 60})
                if path == '/api/proceedings/catalog':
                    return self.proceedings_catalog(db, data)
                if path == '/api/proceedings/download':
                    return self.download_proceedings(db, data)
            if path == '/api/generate':
                result = export_pdf(document) if template_type == 'DOCX' else document
                return self.reply(200, result, 'application/pdf', f'会议邀请函_{paper_number}.pdf')
            self.reply(404, {'error': '接口不存在。'})
        except (ValueError, KeyError, TypeError, AttributeError) as exc:
            self.reply(400, {'error': str(exc)})
        except (OSError, json.JSONDecodeError):
            self.reply(503, {'error': '文件尚未发布或暂时不可用。'})
        except sqlite3.Error:
            self.reply(500, {'error': '数据库操作失败，请检查数据文件。'})
        except ExportError as exc:
            self.reply(503, {'error': str(exc)})

    def download_certificate(self, db, data):
        token = data.get('token')
        now = int(time.time())
        if not isinstance(token, str) or len(token) > 256:
            return self.reply(403, {'error': access.MISMATCH})
        db.execute('BEGIN IMMEDIATE')
        try:
            row = db.execute('''
              SELECT t.digest,t.author_id,c.pdf_path,c.downloaded_at,c.eligible,c.confirmed_at
              FROM access_tokens t JOIN certificates c ON c.author_id=t.author_id
              WHERE t.digest=? AND t.purpose='certificate' AND t.expires_at>?
                    AND t.used_at IS NULL
            ''', (access.token_digest(token), now)).fetchone()
            if not row or row['downloaded_at'] or not row['eligible'] or not row['confirmed_at']:
                db.rollback()
                return self.reply(403, {'error': access.MISMATCH})
            pdf = private_file(self.server.certificates_dir, row['pdf_path'], '.pdf')
            db.execute('UPDATE access_tokens SET used_at=? WHERE digest=?', (now, row['digest']))
            db.execute('UPDATE certificates SET downloaded_at=? WHERE author_id=? AND downloaded_at IS NULL',
                       (now, row['author_id']))
            db.commit()
        except Exception:
            db.rollback()
            raise
        return self.reply(200, pdf, 'application/pdf', 'IEIR2026_Certificate.pdf')

    def proceedings_catalog(self, db, data):
        if not access.redeem_token(db, data.get('token'), 'proceedings'):
            return self.reply(403, {'error': access.MISMATCH})
        manifest = load_proceedings(self.server.proceedings_dir)
        return self.reply(200, {'papers': [
            {'id': paper['id'], 'title': paper['title'], 'authors': paper['authors']}
            for paper in manifest['papers']]})

    def download_proceedings(self, db, data):
        if not access.redeem_token(db, data.get('token'), 'proceedings'):
            return self.reply(403, {'error': access.MISMATCH})
        manifest = load_proceedings(self.server.proceedings_dir)
        kind = data.get('kind')
        if kind == 'full':
            filename, mime = manifest['full_pdf'], 'application/pdf'
        elif kind == 'zip':
            filename, mime = manifest['papers_zip'], 'application/zip'
        elif kind == 'paper':
            paper = next((item for item in manifest['papers'] if item['id'] == data.get('paper_id')), None)
            if not paper:
                return self.reply(404, {'error': '文件不存在'})
            filename, mime = paper['file'], 'application/pdf'
        else:
            return self.reply(400, {'error': '下载类型无效'})
        path = private_path(self.server.proceedings_dir, filename,
                            '.zip' if kind == 'zip' else '.pdf')
        return self.reply_file(path, mime, Path(filename).name)


def private_path(root, name, suffix):
    if not isinstance(name, str) or not name.lower().endswith(suffix):
        raise ValueError('文件不存在')
    base = Path(root).resolve()
    candidate = (base / name).resolve()
    if not candidate.is_relative_to(base) or not candidate.is_file():
        raise ValueError('文件不存在')
    return candidate


def private_file(root, name, suffix):
    return private_path(root, name, suffix).read_bytes()


def load_proceedings(root):
    manifest = Path(root) / 'manifest.json'
    data = json.loads(manifest.read_text(encoding='utf-8'))
    if not isinstance(data.get('papers'), list) or not data.get('full_pdf') or not data.get('papers_zip'):
        raise ValueError('论文集尚未发布')
    return data


def proceedings_ready(root, password):
    if not password:
        return False
    try:
        manifest = load_proceedings(root)
        private_path(root, manifest['full_pdf'], '.pdf')
        private_path(root, manifest['papers_zip'], '.zip')
        for paper in manifest['papers']:
            private_path(root, paper['file'], '.pdf')
        return True
    except (OSError, ValueError, KeyError, TypeError, json.JSONDecodeError):
        return False


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description='独立邀请函生成器')
    parser.add_argument('--db', type=Path, default=ROOT / 'invitation.sqlite3')
    parser.add_argument('--host', default='127.0.0.1', help='监听地址；跨主机部署可设为0.0.0.0')
    parser.add_argument('--port', type=int, default=8766)
    parser.add_argument('--demo', action='store_true', help='空数据库中插入演示数据')
    parser.add_argument('--open-browser', action='store_true', help='启动后自动打开浏览器')
    parser.add_argument('--public-api-key', default=os.getenv('INVITATION_PUBLIC_API_KEY', ''),
                        help='远程官网请求头 X-Invitation-Key 使用的密钥')
    parser.add_argument('--admin-api-key', default=os.getenv('INVITATION_ADMIN_API_KEY', ''),
                        help='模板和Excel写入接口请求头 X-Admin-Key 使用的密钥')
    parser.add_argument('--allowed-origins', default=os.getenv('INVITATION_ALLOWED_ORIGINS', ''),
                        help='允许的远程前端Origin，多个用逗号分隔')
    parser.add_argument('--rate-limit', type=int, default=int(os.getenv('INVITATION_RATE_LIMIT', '30')),
                        help='每个IP每分钟每个公开接口的最大请求数')
    parser.add_argument('--certificates-dir', type=Path,
                        default=Path(os.getenv('IEIR_CERTIFICATES_DIR', ROOT / 'private-certificates')))
    parser.add_argument('--invitations-dir', type=Path,
                        default=Path(os.getenv('IEIR_INVITATIONS_DIR', ROOT / 'private-invitations')))
    parser.add_argument('--proceedings-dir', type=Path,
                        default=Path(os.getenv('IEIR_PROCEEDINGS_DIR', ROOT / 'private-proceedings')))
    parser.add_argument('--proceedings-password', default=os.getenv('IEIR_PROCEEDINGS_PASSWORD', ''))
    args = parser.parse_args()
    initialize(args.db, args.demo)
    server = LocalServer((args.host, args.port), Handler)
    server.database = args.db
    server.public_api_key = args.public_api_key.strip()
    server.admin_api_key = args.admin_api_key.strip()
    server.allowed_origins = {item.strip() for item in args.allowed_origins.split(',') if item.strip()}
    server.rate_limit = max(1, args.rate_limit)
    server.rate_windows = {}
    server.rate_lock = threading.Lock()
    server.certificates_dir = args.certificates_dir
    server.invitations_dir = args.invitations_dir
    server.proceedings_dir = args.proceedings_dir
    server.proceedings_password = args.proceedings_password
    browser_host = '127.0.0.1' if args.host in ('0.0.0.0', '::') else args.host
    print(f'Invitation generator: http://{browser_host}:{args.port}', flush=True)
    if args.host not in ('127.0.0.1', 'localhost', '::1') and not server.public_api_key:
        print('WARNING: remote listening is enabled without INVITATION_PUBLIC_API_KEY.', flush=True)
    if args.open_browser:
        threading.Timer(0.8, lambda: webbrowser.open(f'http://{browser_host}:{args.port}')).start()
    server.serve_forever()
