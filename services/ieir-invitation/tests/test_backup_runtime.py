import json
import sqlite3
from contextlib import closing
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from backup_runtime import backup


class BackupRuntimeTest(unittest.TestCase):
    def test_online_backup_is_consistent(self):
        with tempfile.TemporaryDirectory() as temp:
            source = Path(temp) / 'source.sqlite3'
            output = Path(temp) / 'backup.sqlite3'
            with closing(sqlite3.connect(source)) as db:
                db.execute('CREATE TABLE sample(value TEXT)')
                db.execute("INSERT INTO sample VALUES ('present')")
                db.commit()
            report = backup(source, output)
            self.assertEqual(report['integrity_check'], 'ok')
            with closing(sqlite3.connect(output)) as db:
                self.assertEqual(db.execute('SELECT value FROM sample').fetchone()[0], 'present')
            self.assertEqual(json.loads(output.with_suffix('.sqlite3.json').read_text())['sha256'],
                             report['sha256'])
            with self.assertRaises(ValueError):
                backup(source, output)


if __name__ == '__main__':
    unittest.main()
