# IEIR 2026 invitation service

Standalone Python sidecar for IntelliConference. It owns invitation eligibility,
template rendering, PDF conversion, and roster administration; the Vue application
only embeds the author page at `/invitation-letter`.

## Data

- `assets/invitation_template.docx`: current IEIR 2026 template.
- `assets/accepted_authors.xlsx`: 78 accepted papers and 210 author rows.
- Runtime database: `/opt/intelliconf/shared/data/invitation/invitation.sqlite3` (generated, never committed).

## Local verification

```powershell
python -m pip install -r requirements.txt
python setup_ieir2026.py --db invitation.sqlite3
python -m unittest discover -s tests -v
python app.py --port 8766 --db invitation.sqlite3
```

Author UI: `http://127.0.0.1:8766/author.html`
Admin UI: `http://127.0.0.1:8766/admin.html`

## Production topology

The service listens only on `127.0.0.1:18766`. The IntelliConference gateway
proxies `/invitation/` to it and injects the public API key server-side. Admin
writes still require `X-Admin-Key`. The runtime SQLite database and secrets live
under `/opt/intelliconf/shared`, outside immutable release directories.

PDF export prefers Microsoft Word or LibreOffice when installed. A deterministic
ReportLab renderer is the production fallback, so PDF generation remains
available on a small server without installing a desktop office suite.
