"""Persistent access controls shared by invitation and certificate downloads.

The browser never receives a path to a private file.  Tokens are opaque random
values; only their SHA-256 digests are stored in SQLite.
"""

import hashlib
import hmac
import secrets
import time


MISMATCH = '信息不匹配'
LOCK_SECONDS = 30 * 60
MAX_FAILURES = 5
TOKEN_SECONDS = 5 * 60


def normalize_name(value):
    """Case-fold and collapse all Unicode whitespace for author matching."""
    return ' '.join(str(value or '').split()).casefold()


def normalize_paper(value):
    return str(value or '').strip().casefold()


def token_digest(token):
    return hashlib.sha256(token.encode('ascii')).hexdigest()


def create_tables(db):
    db.executescript('''
      CREATE TABLE IF NOT EXISTS verification_failures (
        scope TEXT NOT NULL, subject TEXT NOT NULL, failures INTEGER NOT NULL DEFAULT 0,
        locked_until INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY(scope, subject));
      CREATE TABLE IF NOT EXISTS verification_log (
        id INTEGER PRIMARY KEY, attempted_at INTEGER NOT NULL, purpose TEXT NOT NULL,
        ip TEXT NOT NULL, browser_id TEXT NOT NULL, paper_number TEXT NOT NULL,
        success INTEGER NOT NULL, outcome TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS verification_log_time ON verification_log(attempted_at);
      CREATE TABLE IF NOT EXISTS access_tokens (
        digest TEXT PRIMARY KEY, purpose TEXT NOT NULL, author_id INTEGER,
        expires_at INTEGER NOT NULL, used_at INTEGER);
      CREATE INDEX IF NOT EXISTS access_tokens_expiry ON access_tokens(expires_at);
      CREATE TABLE IF NOT EXISTS certificates (
        author_id INTEGER PRIMARY KEY REFERENCES authors(id) ON DELETE CASCADE,
        eligible INTEGER NOT NULL DEFAULT 0, pdf_path TEXT,
        downloaded_at INTEGER, confirmed_at INTEGER,
        confirmation_source TEXT);
      CREATE TABLE IF NOT EXISTS invitation_files (
        author_id INTEGER PRIMARY KEY REFERENCES authors(id) ON DELETE CASCADE,
        pdf_path TEXT NOT NULL);
    ''')
    columns = {row['name'] for row in db.execute('PRAGMA table_info(certificates)')}
    if 'confirmed_at' not in columns:
        db.execute('ALTER TABLE certificates ADD COLUMN confirmed_at INTEGER')
    if 'confirmation_source' not in columns:
        db.execute('ALTER TABLE certificates ADD COLUMN confirmation_source TEXT')


def _subjects(ip, browser_id):
    # A client-controlled browser id cannot evade the IP limiter.
    return [('ip', ip), ('browser', browser_id)]


def _locked(db, subjects, now):
    return any((db.execute(
        'SELECT locked_until FROM verification_failures WHERE scope=? AND subject=?',
        subject).fetchone() or {'locked_until': 0})['locked_until'] > now
        for subject in subjects)


def _record_failure(db, subjects, now):
    for subject in subjects:
        db.execute('''
          INSERT INTO verification_failures(scope,subject,failures,locked_until)
          VALUES (?,?,1,0)
          ON CONFLICT(scope,subject) DO UPDATE SET
            failures=CASE WHEN locked_until<=? AND locked_until>0
                          THEN 1 ELSE failures+1 END,
            locked_until=CASE WHEN locked_until<=? AND locked_until>0
                              THEN 0 WHEN failures+1>=? THEN ?
                              ELSE locked_until END
        ''', (*subject, now, now, MAX_FAILURES, now + LOCK_SECONDS))


def verify_author(db, conference_id, name, paper_number, ip, browser_id,
                  purpose='invitation', now=None):
    """Verify and record one attempt atomically; return (author row, outcome).

    outcome is 'ok', 'mismatch', or 'locked'.  The caller uses the same public
    message for all three non-success conditions.
    """
    now = int(time.time() if now is None else now)
    name_key = normalize_name(name)
    paper_key = normalize_paper(paper_number)
    db.execute('BEGIN IMMEDIATE')
    try:
        subjects = _subjects(ip, browser_id)
        locked = _locked(db, subjects, now)
        author = None
        if not locked and name_key and paper_key and len(name_key) <= 100 and len(paper_key) <= 100:
            candidates = db.execute('''
              SELECT a.id AS author_id, a.name, a.affiliation, p.number, p.title,
                     p.decision_status
              FROM authors a JOIN papers p ON p.id=a.paper_id
              WHERE p.conference_id=? AND LOWER(TRIM(p.number))=?
              ORDER BY a.id
            ''', (conference_id, paper_key)).fetchall()
            author = next((row for row in candidates
                           if normalize_name(row['name']) == name_key
                           and row['decision_status'] == 'ACCEPTED'), None)
        outcome = 'locked' if locked else ('ok' if author else 'mismatch')
        if outcome == 'ok':
            for subject in subjects:
                db.execute('DELETE FROM verification_failures WHERE scope=? AND subject=?', subject)
        elif outcome == 'mismatch':
            _record_failure(db, subjects, now)
        db.execute('''
          INSERT INTO verification_log(attempted_at,purpose,ip,browser_id,
                                       paper_number,success,outcome)
          VALUES (?,?,?,?,?,?,?)
        ''', (now, purpose, ip, browser_id, str(paper_number or '')[:100],
              int(outcome == 'ok'), outcome))
        db.commit()
        return (dict(author) if author else None), outcome
    except Exception:
        db.rollback()
        raise


def issue_token(db, purpose, author_id=None, lifetime=TOKEN_SECONDS, now=None):
    now = int(time.time() if now is None else now)
    token = secrets.token_urlsafe(32)
    db.execute('INSERT INTO access_tokens(digest,purpose,author_id,expires_at) VALUES (?,?,?,?)',
               (token_digest(token), purpose, author_id, now + lifetime))
    db.commit()
    return token


def redeem_token(db, token, purpose, one_time=False, now=None):
    now = int(time.time() if now is None else now)
    if not isinstance(token, str) or len(token) > 256:
        return None
    db.execute('BEGIN IMMEDIATE')
    try:
        row = db.execute('''
          SELECT digest,author_id FROM access_tokens
          WHERE digest=? AND purpose=? AND expires_at>? AND used_at IS NULL
        ''', (token_digest(token), purpose, now)).fetchone()
        if row and one_time:
            db.execute('UPDATE access_tokens SET used_at=? WHERE digest=? AND used_at IS NULL',
                       (now, row['digest']))
        db.commit()
        return dict(row) if row else None
    except Exception:
        db.rollback()
        raise


def check_password(candidate, expected):
    return bool(expected) and hmac.compare_digest(str(candidate or '').encode(), expected.encode())


def verify_proceedings_password(db, candidate, expected, ip, browser_id, now=None):
    now = int(time.time() if now is None else now)
    subjects = [('proceedings-ip', ip), ('proceedings-browser', browser_id)]
    db.execute('BEGIN IMMEDIATE')
    try:
        locked = _locked(db, subjects, now)
        correct = not locked and check_password(candidate, expected)
        outcome = 'locked' if locked else ('ok' if correct else 'mismatch')
        if correct:
            for subject in subjects:
                db.execute('DELETE FROM verification_failures WHERE scope=? AND subject=?', subject)
        elif not locked:
            _record_failure(db, subjects, now)
        db.execute('''INSERT INTO verification_log(attempted_at,purpose,ip,browser_id,
                                                   paper_number,success,outcome)
                      VALUES (?,?,?,?,?,?,?)''',
                   (now, 'proceedings', ip, browser_id, '', int(correct), outcome))
        db.commit()
        return correct
    except Exception:
        db.rollback()
        raise
