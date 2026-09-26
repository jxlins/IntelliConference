import http.cookiejar
import json
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import app


class PublicHttpTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        root = Path(self.temp.name)
        self.db_path = root / 'test.sqlite3'
        app.initialize(self.db_path, demo=True)
        self.certificates = root / 'certificates'
        self.certificates.mkdir()
        (self.certificates / 'private.pdf').write_bytes(b'%PDF-1.4 certificate test')
        self.invitations = root / 'invitations'
        self.invitations.mkdir()
        (self.invitations / 'author.pdf').write_bytes(b'%PDF-1.4 matched invitation')
        with app.connect(self.db_path) as db:
            db.execute("INSERT INTO certificates(author_id,eligible,pdf_path,confirmed_at,confirmation_source) "
                       "VALUES (1,1,'private.pdf',1000,'test-register')")
            db.execute("INSERT INTO certificates(author_id,eligible,pdf_path) VALUES (2,1,'private.pdf')")
            db.execute("INSERT INTO invitation_files(author_id,pdf_path) VALUES (1,'author.pdf')")
            db.commit()
        self.proceedings = root / 'proceedings'
        self.proceedings.mkdir()
        (self.proceedings / 'full.pdf').write_bytes(b'%PDF-1.4 proceedings test')
        (self.proceedings / 'papers.zip').write_bytes(b'PK\x03\x04test')
        (self.proceedings / 'paper.pdf').write_bytes(b'%PDF-1.4 paper test')
        (self.proceedings / 'manifest.json').write_text(json.dumps({
            'full_pdf': 'full.pdf', 'papers_zip': 'papers.zip',
            'papers': [{'id': 'AI-001', 'title': 'Test paper',
                        'authors': 'Author One', 'file': 'paper.pdf'}],
        }), encoding='utf-8')
        self.server = app.LocalServer(('127.0.0.1', 0), app.Handler)
        self.server.database = self.db_path
        self.server.public_api_key = ''
        self.server.admin_api_key = 'admin-secret'
        self.server.allowed_origins = set()
        self.server.rate_limit = 100
        self.server.rate_windows = {}
        self.server.rate_lock = threading.Lock()
        self.server.certificates_dir = self.certificates
        self.server.invitations_dir = self.invitations
        self.server.proceedings_dir = self.proceedings
        self.server.proceedings_password = 'local-password'
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.base = f'http://127.0.0.1:{self.server.server_port}'
        self.opener = build_opener(HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)
        self.temp.cleanup()

    def post(self, path, data):
        request = Request(self.base + path, json.dumps(data).encode(),
                          {'Content-Type': 'application/json'}, method='POST')
        return self.opener.open(request)

    def test_health_reports_only_released_public_services(self):
        with self.opener.open(self.base + '/api/health') as response:
            status = json.load(response)
        self.assertTrue(status['proceedings_ready'])
        self.assertTrue(status['certificates_ready'])

        self.server.proceedings_password = ''
        with app.connect(self.db_path) as db:
            db.execute('UPDATE certificates SET confirmed_at=NULL')
            db.commit()
        with self.opener.open(self.base + '/api/health') as response:
            status = json.load(response)
        self.assertFalse(status['proceedings_ready'])
        self.assertFalse(status['certificates_ready'])

    def test_certificate_credential_and_one_time_download(self):
        request = {'conference_id': 1, 'name': '  张三 ', 'paper_number': 'ai-001'}
        with self.post('/api/certificate/verify', request) as response:
            result = json.load(response)
        self.assertEqual(result['status'], 'Not Downloaded')
        with self.post('/api/certificate/verify', request) as response:
            second = json.load(response)['token']
        with self.post('/api/certificate/download', {'token': result['token']}) as response:
            self.assertTrue(response.read().startswith(b'%PDF-'))
        with self.assertRaises(HTTPError) as error:
            self.post('/api/certificate/download', {'token': second})
        self.assertEqual(error.exception.code, 403)
        with self.post('/api/certificate/verify', request) as response:
            self.assertEqual(json.load(response)['status'], 'Downloaded')
        with app.connect(self.db_path) as db:
            self.assertIsNotNone(db.execute('SELECT downloaded_at FROM certificates WHERE author_id=1').fetchone()[0])

    def test_certificate_requires_recorded_attendance_confirmation(self):
        with self.post('/api/certificate/verify', {
            'conference_id': 1, 'name': '张三', 'paper_number': 'AI-002'
        }) as response:
            self.assertEqual(json.load(response)['status'], 'Not Eligible')

    def test_proceedings_gate_and_private_download(self):
        with self.assertRaises(HTTPError) as error:
            self.post('/api/proceedings/catalog', {'token': 'guessed'})
        self.assertEqual(error.exception.code, 403)
        with self.assertRaises(HTTPError) as error:
            self.post('/api/proceedings/unlock', {'password': 'wrong'})
        self.assertEqual(error.exception.code, 403)
        with self.post('/api/proceedings/unlock', {'password': 'local-password'}) as response:
            token = json.load(response)['token']
        with self.post('/api/proceedings/catalog', {'token': token}) as response:
            self.assertEqual(json.load(response)['papers'][0]['id'], 'AI-001')
        with self.post('/api/proceedings/download', {'token': token, 'kind': 'full'}) as response:
            self.assertTrue(response.read().startswith(b'%PDF-'))
        with self.post('/api/proceedings/download', {'token': token, 'kind': 'zip'}) as response:
            self.assertTrue(response.read().startswith(b'PK'))
        with self.post('/api/proceedings/download', {
            'token': token, 'kind': 'paper', 'paper_id': 'AI-001'
        }) as response:
            self.assertEqual(response.read(), b'%PDF-1.4 paper test')
        with self.opener.open(self.base + '/proceedings.html') as response:
            self.assertIn('noindex', response.headers['X-Robots-Tag'])

    def test_five_wrong_invitation_attempts_lock_correct_one(self):
        for _ in range(5):
            with self.post('/api/eligibility', {
                'conference_id': 1, 'name': 'wrong', 'paper_number': 'AI-001'
            }) as response:
                self.assertEqual(json.load(response), {'eligible': False, 'error': '信息不匹配'})
        with self.post('/api/eligibility', {
            'conference_id': 1, 'name': '张三', 'paper_number': 'AI-001'
        }) as response:
            self.assertEqual(json.load(response), {'eligible': False, 'error': '信息不匹配'})

    def test_matched_author_receives_only_registered_pdf_repeatedly(self):
        for _ in range(2):
            with self.post('/api/generate', {
                'conference_id': 1, 'name': '  张三 ', 'paper_number': 'ai-001'
            }) as response:
                self.assertEqual(response.read(), b'%PDF-1.4 matched invitation')
        with self.assertRaises(HTTPError) as error:
            self.post('/api/generate', {
                'conference_id': 1, 'name': '李四', 'paper_number': 'AI-002'
            })
        self.assertEqual(error.exception.code, 403)


if __name__ == '__main__':
    unittest.main()
