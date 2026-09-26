"""Create and verify a consistent SQLite runtime backup before a rollout."""

import argparse
import hashlib
import json
import sqlite3
from contextlib import closing
from datetime import datetime, timezone
from pathlib import Path


def backup(source, destination):
    source = Path(source).resolve()
    destination = Path(destination).resolve()
    manifest = destination.with_suffix(destination.suffix + '.json')
    if not source.is_file() or destination.exists() or manifest.exists():
        raise ValueError('源数据库必须存在，备份目标必须不存在。')
    destination.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    try:
        with closing(sqlite3.connect(source.as_uri() + '?mode=ro', uri=True)) as live:
            with closing(sqlite3.connect(destination)) as snapshot:
                live.backup(snapshot)
                check = snapshot.execute('PRAGMA integrity_check').fetchone()[0]
                if check != 'ok':
                    raise ValueError(f'SQLite 备份完整性检查失败：{check}')
        destination.chmod(0o600)
        digest = hashlib.sha256(destination.read_bytes()).hexdigest()
        report = {
            'created_utc': datetime.now(timezone.utc).isoformat(),
            'source': str(source), 'backup': str(destination),
            'bytes': destination.stat().st_size, 'sha256': digest,
            'integrity_check': 'ok',
        }
        with manifest.open('x', encoding='utf-8') as stream:
            json.dump(report, stream, ensure_ascii=False, indent=2)
        manifest.chmod(0o600)
        return report
    except Exception:
        destination.unlink(missing_ok=True)
        manifest.unlink(missing_ok=True)
        raise


def main():
    parser = argparse.ArgumentParser(description='Consistent IEIR SQLite backup')
    parser.add_argument('--db', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(backup(args.db, args.out), ensure_ascii=False))


if __name__ == '__main__':
    main()
