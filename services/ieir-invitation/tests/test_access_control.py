import sys
import tempfile
import unittest
import sqlite3
from contextlib import closing
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import access_control as access
import app


class AccessControlTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.db_path = Path(self.temp.name) / 'test.sqlite3'
        app.initialize(self.db_path, demo=True)

    def tearDown(self):
        self.temp.cleanup()

    def verify(self, name, paper, ip='192.0.2.1', browser='browser-1', now=1000):
        with app.connect(self.db_path) as db:
            return access.verify_author(db, 1, name, paper, ip, browser, now=now)

    def test_name_case_and_whitespace_are_normalized(self):
        author, outcome = self.verify('  张三  ', 'ai-001')
        self.assertEqual(outcome, 'ok')
        self.assertEqual(author['number'], 'AI-001')
        with app.connect(self.db_path) as db:
            db.execute("UPDATE authors SET name='Fang   Liu' WHERE id=1")
            db.commit()
        author, outcome = self.verify(' fang  LIU ', 'AI-001')
        self.assertEqual(outcome, 'ok')
        self.assertEqual(author['name'], 'Fang   Liu')

    def test_fifth_failure_locks_ip_and_browser_for_thirty_minutes(self):
        for _ in range(5):
            self.assertEqual(self.verify('wrong', 'AI-001')[1], 'mismatch')
        self.assertEqual(self.verify('张三', 'AI-001')[1], 'locked')
        self.assertEqual(self.verify('张三', 'AI-001', browser='another-browser')[1], 'locked')
        self.assertEqual(self.verify('张三', 'AI-001', ip='192.0.2.2')[1], 'locked')
        self.assertEqual(self.verify('张三', 'AI-001', ip='192.0.2.2', browser='new-browser', now=2800)[1], 'ok')
        self.assertEqual(self.verify('张三', 'AI-001', now=2800)[1], 'ok')
        with app.connect(self.db_path) as db:
            events = db.execute('SELECT purpose,ip,paper_number,outcome FROM verification_log').fetchall()
            self.assertEqual(len(events), 10)
            self.assertEqual(events[0]['paper_number'], 'AI-001')

    def test_success_resets_failure_count(self):
        for _ in range(4):
            self.verify('wrong', 'AI-001')
        self.assertEqual(self.verify('张三', 'AI-001')[1], 'ok')
        self.assertEqual(self.verify('wrong', 'AI-001')[1], 'mismatch')
        self.assertEqual(self.verify('张三', 'AI-001')[1], 'ok')

    def test_one_time_token(self):
        with app.connect(self.db_path) as db:
            token = access.issue_token(db, 'certificate', 1, now=1000)
            self.assertIsNotNone(access.redeem_token(db, token, 'certificate', one_time=True, now=1001))
            self.assertIsNone(access.redeem_token(db, token, 'certificate', one_time=True, now=1002))

    def test_proceedings_password_is_rate_limited_separately(self):
        with app.connect(self.db_path) as db:
            for _ in range(5):
                self.assertFalse(access.verify_proceedings_password(
                    db, 'wrong', 'correct', '192.0.2.1', 'browser-1', now=1000))
            self.assertFalse(access.verify_proceedings_password(
                db, 'correct', 'correct', '192.0.2.1', 'browser-2', now=1001))
            self.assertTrue(access.verify_proceedings_password(
                db, 'correct', 'correct', '192.0.2.1', 'browser-1', now=2800))

    def test_private_file_rejects_traversal(self):
        root = Path(self.temp.name) / 'private'
        root.mkdir()
        (root / 'good.pdf').write_bytes(b'%PDF-test')
        self.assertEqual(app.private_file(root, 'good.pdf', '.pdf'), b'%PDF-test')
        with self.assertRaises(ValueError):
            app.private_file(root, '../outside.pdf', '.pdf')

    def test_existing_certificate_table_adds_confirmation_columns(self):
        old_db = Path(self.temp.name) / 'old.sqlite3'
        with closing(sqlite3.connect(old_db)) as db:
            db.execute('''CREATE TABLE certificates (
                author_id INTEGER PRIMARY KEY, eligible INTEGER NOT NULL DEFAULT 0,
                pdf_path TEXT, downloaded_at INTEGER)''')
            db.commit()
        app.initialize(old_db)
        with app.connect(old_db) as db:
            columns = {row['name'] for row in db.execute('PRAGMA table_info(certificates)')}
        self.assertIn('confirmed_at', columns)
        self.assertIn('confirmation_source', columns)


if __name__ == '__main__':
    unittest.main()
