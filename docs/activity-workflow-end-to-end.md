# Phase 2 — Complete controlled activity workflow (single release)

**Scope:** one integrated activity lifecycle, from typed notes or optional browser dictation through verified requester submission, independent approval, a single controlled Sheets batch, immutable audit and positive-only recovery. This phase is delivered in **one PR**, not sequential small dashboard PRs. Production write activation is deliberately separate from the code merge.

## End-user workflow

1. Open `/activity` from the existing `/ui` dashboard.
2. Sign in with an allowlisted Google account (Google Identity Services OIDC; verified server-side, no shared dashboard API key grants write authority).
3. A requester enters **exact Project ID**, notes/transcript and at least one proposed field change. The server validates the live Project Master row and creates one durable PostgreSQL request with a client-generated idempotency UUID.
4. A **different allowlisted reviewer** examines the original current values and proposes **approve** or **reject**. Approvals are recorded transactionally alongside immutable audit events. A stale Project Master row becomes `conflict`.
5. With the separate `ACTIVITY_SHEETS_WRITE_ENABLED=true` switch activated by an administrator, an allowlisted applier (not the requester) can click **Apply to Google Sheets**. The server rechecks current Sheet values and reserves an exclusive per-project in-flight operation in PostgreSQL.
6. Exactly one `spreadsheets.batchUpdate` request updates explicitly approved Project Master columns and appends one Activity History row using the request UUID as its Activity ID. Data are sent as literal `stringValue`, not formulas.
7. A positive Google response moves the request to `applied`. An error or unknown outcome moves it to `reconciliation_required`; the project remains blocked from further apply attempts. **No automatic retries** of an unknown Sheets outcome.
8. A distinct allowlisted recovery actor can confirm `applied` **only after the server positively sees exactly one matching Activity ID and the expected project values**. Mere absence is not proof that a delayed in-flight request has finished. An unresolved or partially applied result stays blocked and must be escalated manually.

No audio file is stored by this app. Optional speech recognition is initiated only by the browser user's explicit action and may use the browser vendor's speech processor. The resulting text is submitted only on explicit form submission.

## Critical deployment separation

**A code merge does NOT enable writing.** Both feature switches default to false.

First deploy with:
- `ACTIVITY_WORKFLOW_ENABLED=false`
- `ACTIVITY_SHEETS_WRITE_ENABLED=false`

Then provision the additive schema privately with a migration-only PostgreSQL URL:

```powershell
$secureUrl = Read-Host "Paste migration-only PostgreSQL URL" -AsSecureString
$env:ACTIVITY_MIGRATION_DATABASE_URL = [System.Net.NetworkCredential]::new("", $secureUrl).Password
Remove-Variable secureUrl
py .\activity_schema.py --apply-reviewed-schema
Remove-Item Env:ACTIVITY_MIGRATION_DATABASE_URL
```

Migration creates exactly two new tables: `activity_submissions` and `activity_submission_events`. The existing operational tables and Google Sheets are not modified. The migration applies immutable-content/state-transition and immutable-event database triggers. Never execute this CLI against an unreviewed environment.

### Least-privilege runtime role

Create **a new PostgreSQL login** separate from the database owner and separate from the existing `ai_assistant_readonly` role. Use a unique random password through a private `psql \password` prompt.

Run the following reviewed privileges as the database administrator, replacing `ai_activity_runtime` only if your designated role differs:

```sql
CREATE ROLE ai_activity_runtime LOGIN;
GRANT CONNECT ON DATABASE ai_project_assistant_db TO ai_activity_runtime;
GRANT USAGE ON SCHEMA public TO ai_activity_runtime;
GRANT SELECT, INSERT ON public.activity_submissions TO ai_activity_runtime;
GRANT UPDATE (status, reviewer_sub, reviewer_note, applier_sub, reviewed_at, updated_at)
  ON public.activity_submissions TO ai_activity_runtime;
GRANT SELECT, INSERT ON public.activity_submission_events TO ai_activity_runtime;
REVOKE DELETE, TRUNCATE, REFERENCES, TRIGGER ON public.activity_submissions FROM ai_activity_runtime;
REVOKE UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER
  ON public.activity_submission_events FROM ai_activity_runtime;
```

**Do not grant anything on** `sheet_operations`, `project_write_gates`, `operation_audit_events` or `recovery_reviews`. Never use the database owner's connection string as `ACTIVITY_DATABASE_URL`. Confirm that no broad or inherited privileges permit legacy-table mutations.

## Required server configuration

| Environment variable | Meaning |
|---|---|
| `ACTIVITY_DATABASE_URL` | Private PostgreSQL URL of the dedicated `ai_activity_runtime` account |
| `ACTIVITY_GOOGLE_CLIENT_ID` | Public Google OAuth **Web application** client ID configured with `https://ai-project-assistant-0u1f.onrender.com` as an Authorized JavaScript origin |
| `ACTIVITY_REQUESTER_SUBJECTS` | Comma-separated, allowlisted Google `sub` identifiers of permitted submitters |
| `ACTIVITY_REVIEWER_SUBJECTS` | Comma-separated, allowlisted Google `sub` identifiers of reviewers; self-approval denied |
| `ACTIVITY_APPLIER_SUBJECTS` | Comma-separated Google `sub` identifiers of operators allowed to apply reviewed requests |
| `ACTIVITY_RECOVERY_SUBJECTS` | Comma-separated Google `sub` identifiers of independent recovery reviewers |
| `ACTIVITY_WORKFLOW_ENABLED` | `true` enables the PostgreSQL request/review workflow, with **no Sheets writes** |
| `ACTIVITY_SHEETS_WRITE_ENABLED` | Default `false`; set to `true` only following explicit, separate production-write authorization |
| `ACTIVITY_WRITE_GOOGLE_SHEET_ID` | Explicit exact Sheet target, which must equal existing `GOOGLE_SHEET_ID` when writing |

Google ID tokens are verified for issuer, signature/expiry (Google library), audience and verified account, and the immutable Google subject `sub` is matched against the appropriate role allowlist. Clients never choose their own server role. All workflow requests use a `Bearer` ID token in the Authorization header and have separate server-side permission checks.

The Google credentials used for applying changes must have the Google Sheets write scope and explicit Sheet-sharing permissions **only after authorization**. The existing read-only application credentials should remain read-only for the initial staging/review rollout.

### Staging validation (no Sheets writes)

Set `ACTIVITY_DATABASE_URL` and OIDC settings privately in Render, then `ACTIVITY_WORKFLOW_ENABLED=true` while keeping `ACTIVITY_SHEETS_WRITE_ENABLED=false`. With the dedicated DB URL configured locally in a private PowerShell session, run:

```powershell
py .\activity_readiness.py
```

The script reports only boolean role, table, trigger and privilege checks, not secrets. Sign in at `/activity` using allowlisted accounts. Submit a test activity, verify an independent reviewer can approve/reject, verify idempotency, and confirm the Sheet data remains unchanged. Applying must return 503 while disabled. The existing `final_dashboard_acceptance.py` must still pass while Sheets writes are disabled.

### Controlled production activation (explicit approval required)

Only after all GitHub CI checks, real PostgreSQL readiness, authenticated multi-account review, and the production acceptance of the read-only dashboard pass should a designated administrator approve enabling Sheets writing. The application must have dedicated write-capable Google credentials and `ACTIVITY_WRITE_GOOGLE_SHEET_ID`. Activation is a **configuration change**, not another PR.

Test one noncritical, explicitly authorized project through request → independent approval → apply → verify exactly one Activity History row and the specified changed Project Master columns. An ambiguous response must stay locked. Never retry it blindly. The preexisting strict read-only acceptance is intentionally expected to fail once actual Sheets writing is enabled; the health endpoint then truthfully reports `writes_enabled=true`.

## Safety / exclusions

- This release does not silently execute migrations, create roles, grant privileges, alter Google Sheet sharing, enable writing or schedule background writes.
- No autonomous LLM project matching or unattended inference; requests identify an explicit project, and changes are human-reviewed. Browser dictation is user-initiated only.
- Only five Project Master columns can be updated: Current Stage, Opportunity Status, Latest Update, Next Action, Next Due Date.
- A signed preview from the legacy read-only dashboard remains **validation-only**. It is not durable approval; the new OIDC workflow is authoritative.
- A crash after sending a Sheets request is not safely auto-retryable. Request remains in `applying` or `reconciliation_required`, blocking another apply for that project until independent positive verification.
- Editing a project externally after preflight but before the Sheets request remains a concurrency limitation because Google Sheets does not provide compare-and-swap for arbitrary cell contents. Restrict external editing during controlled application. This design prevents concurrent app writers but cannot control independent human editors.
- Independent remediation of a failed/partial Sheets batch that never wrote a matching activity is **not automated**; retain the lock and escalate. Releasing on absence would be unsafe.

## One-PR release gate

The PR must pass all three existing GitHub Actions workflows. The Python job exercises OIDC, Flask authentication, offline workflow and atomic batch tests. The PostgreSQL job additionally exercises real disposable-schema persistence, immutable audit, concurrent-state fences and positive recovery. Only merge after all tests pass.

Once staging acceptance is successful, this **activity management and controlled write implementation phase is complete**. No repeated PRs are required for basic functionality. Production activation remains a separate authorized operational decision, not an additional development milestone.
