# IEIR 2026 invitation service

Standalone Python sidecar for IntelliConference. It owns invitation eligibility,
template rendering, PDF conversion, private proceedings delivery, and the
certificate release ledger. The Vue application provides stable public routes:
`/proceedings`, `/invitation-letter-download`, and `/certificate-download`.

## Data

Supply the following private assets locally before using setup_ieir2026.py. Tests generate a fictional roster.

- `assets/invitation_template.docx`: current IEIR 2026 template.
- `assets/accepted_authors.xlsx`: original deployment seed (78 papers / 210
  authors), **not the later Invitation Letter List**. Do not use the seed to
  overwrite an updated production roster.
- Runtime database: `/opt/intelliconf/shared/data/invitation/invitation.sqlite3` (generated, never committed).
- Current private `Invitation Letter List(1).xlsx`: 218 author rows; 213 have a
  Paper ID and can be imported for self-service verification. The 5 missing-ID
  rows are tracked as unresolved, not assigned invented IDs.

## Local verification

```powershell
python -m pip install -r requirements.txt
python setup_ieir2026.py --db invitation.sqlite3
python -m unittest discover -s tests -v
python app.py --port 8766 --db invitation.sqlite3
```

Author UI: `http://127.0.0.1:8766/author.html`
Admin UI: `http://127.0.0.1:8766/admin.html`

## Private roster, proceedings, and certificates

Before changing the roster, create and verify a consistent SQLite snapshot
with `backup_runtime.py` (online backup API), and retain the previous release
link for rollback. Dry-run the **private** latest workbook, then apply it
explicitly:

```text
python backup_runtime.py --db <runtime-db> --out <unique-backup.sqlite3>
python import_invitation_list.py --xlsx <private-list.xlsx> --db <runtime-db>
python import_invitation_list.py --xlsx <private-list.xlsx> --db <runtime-db> --apply --replace-existing
```

`--replace-existing` refuses to remove any author IDs once private invitation or
certificate file bindings exist. Five missing Paper IDs need source correction before self-service
can match those authors. No participant workbook is copied into this repository.

To serve the **reviewed one-author-one-PDF batch** rather than render the older
server template, bind its private ZIP to the just-imported roster. The ZIP's
`RowNNN` identifiers are cross-checked against the workbook and database:

```text
python import_invitation_pdfs.py --db <runtime-db> --xlsx <private-list.xlsx> \
  --zip <reviewed-author-pdfs.zip> --dir <private-invitations-dir>
```

The importer also checks extracted PDF text for that row's author name and
paper title before binding. The public `generate` endpoint then streams the matched private PDF. There is
no direct author-file URL, and repeat downloads remain allowed. A local trial
with `Invitation Letter List(1).xlsx` bound 213 PDFs; five rows with missing
Paper IDs cannot pass the requested name-plus-ID verification.

Set `IEIR_PROCEEDINGS_DIR` to a private directory outside the Nginx document
root. Place `manifest.json` there using `proceedings-manifest.example.json` as a
schema example, together with the full PDF, ZIP, and individual PDFs. Set a
strong `IEIR_PROCEEDINGS_PASSWORD` in the protected environment file. The page
never receives file paths: password verification issues a short-lived opaque
token, and downloads stream through the service only after validation. The
stable QR target is the public `/proceedings` URL; do not encode a PDF/ZIP URL.
With reviewed single-paper PDFs, the offline builder can create all three
deliverables from a UTF-8 CSV with `paper_id,title,authors,pdf_path` columns:

```text
python build_proceedings.py --index <reviewed-papers.csv> --out <private-proceedings-dir>
```

It validates PDFs and page counts, creates the merged PDF and ZIP, uses random
private names, and publishes `manifest.json` last. Do not run a large merge on
the small production host; transfer the validated artifacts instead.

After attendance has been confirmed and the PDF for a particular author has
been produced, register it privately:

```text
python certificates_admin.py --db <runtime-db> --dir <private-certificates-dir> register \
  --author <author-name> --paper-id <paper-id> --pdf <certificate.pdf> \
  --confirm-attendance --evidence <attendance-record-reference>
python certificates_admin.py --db <runtime-db> --dir <private-certificates-dir> status
```

The registration command copies the PDF under a random private filename and
marks the author `Not Downloaded`. Successful certificate verification returns
a five-minute token. First redemption atomically consumes the token and marks
the certificate `Downloaded`; subsequent attempts cannot retrieve it. A
partially interrupted transfer is still counted as the first redemption, so
operators must handle any exceptional reissue manually after checking logs.

For a confirmed attendee batch, provide a reviewed CSV/XLSX with columns
`Author Name`, `Paper ID`, and `Attendance Confirmed` (`Yes`/`No`). A PDF or
DOCX certificate template must contain author-name and paper-title fields;
the PDF template may additionally contain a `paperid` field. First dry-run,
then generate and register in one batch as the `intelliconf` user:

```text
python generate_certificates.py --db <runtime-db> --attendance <attendance.xlsx> \
  --template <certificate-template.pdf> --dir <private-certificates-dir> \
  --evidence-ref <attendance-register-id>
python generate_certificates.py --db <runtime-db> --attendance <attendance.xlsx> \
  --template <certificate-template.pdf> --dir <private-certificates-dir> \
  --evidence-ref <attendance-register-id> --apply --confirm-release
```

Only rows explicitly marked attended are generated. The database retains the
confirmation time and evidence reference; a previously downloaded certificate
cannot be silently regenerated or reset by a later batch.

## Production topology

The service listens only on `127.0.0.1:18766`. The IntelliConference gateway
proxies `/invitation/` to it and injects the public API key server-side. Admin
writes still require `X-Admin-Key`. The runtime SQLite database and secrets live
under `/opt/intelliconf/shared`, outside immutable release directories.
Run private-file import/registration commands as the `intelliconf` service user
and keep their directories restricted to that user; copying PDFs as root with
mode `0600` would prevent the service from reading them.

PDF export prefers Microsoft Word or LibreOffice when installed. A deterministic
ReportLab renderer is the production fallback, so PDF generation remains
available on a small server without installing a desktop office suite.

Author verification normalizes case and whitespace. Failures return the same
`信息不匹配` message; the fifth failure locks both the source IP and browser ID
for 30 minutes. The SQLite verification log records time, IP, Paper ID, purpose,
and outcome. The reverse proxy must replace any client-supplied
`X-Forwarded-For` with its observed address. Neither proceedings nor certificate
PDFs should be placed in `/usr/share/nginx/html` or in Git.
