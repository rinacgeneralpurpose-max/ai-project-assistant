# Phase 3 — Controlled Google Sheets write readiness (single consolidated release)

**Outcome:** Complete the protection and operational acceptance path for applying independently reviewed activity requests. Merging this PR does **not** authorize or activate writes. `ACTIVITY_SHEETS_WRITE_ENABLED=false` remains the production setting until a separate, explicit decision to run a single noncritical canary.

## Why this release is necessary

The previous implementation obtained Google Sheets write-scoped credentials through `google.auth.default()`. That could reuse the identity serving the existing read-only project APIs, which is not an acceptable boundary for production mutation.

This release removes that default-credential writer fallback and introduces three independent requirements:

1. A separate, explicitly configured **writer service account**. The writer's identity must match a separately specified expected email and differ from the actual read-only Google account resolved at runtime. If the read-only identity cannot be verified, writes fail closed.
2. An exact-match **target spreadsheet ID**, which must equal the currently configured Project Master sheet.
3. An explicit **project allowlist**. Even a valid applier cannot update projects outside `ACTIVITY_WRITE_PROJECT_IDS`.

Both activity feature switches must be true before an actual write is possible. The application uses only the dedicated writer's service-account credential for Sheets mutations. The shared dashboard API key never authorizes writes.

## One-time Google Cloud setup (do not change the existing reader account)

- In the same Google Cloud project, enable the Google Sheets API if needed.
- Create a new service account **ai-activity-writer**. Do not grant unnecessary project-wide IAM editor/owner privileges. Google Sheets access is controlled by sharing the **specific spreadsheet** with the writer service-account email as Editor.
- If your organization permits service-account JSON keys, create a **dedicated** JSON key for this writer. Keep the key outside Git, emails, screenshots, logs and this chat. Rotate/revoke old keys as appropriate. If policy prohibits JSON keys, do not weaken this implementation or reuse the read-only credential; a separately reviewed keyless/impersonation integration would be required.
- Keep the existing read-only service account, Google ADC configuration and read-only Sheets scopes unchanged.

## Render environment — staging with mutations OFF

In the existing `ai-project-assistant` web service, add or check:

| Variable | Required value |
|---|---|
| `ACTIVITY_WORKFLOW_ENABLED` | `true` |
| `ACTIVITY_SHEETS_WRITE_ENABLED` | **`false`** throughout this stage |
| `ACTIVITY_DATABASE_URL` | Previously verified dedicated `ai_activity_runtime` database role |
| `ACTIVITY_GOOGLE_CLIENT_ID` | Existing Google OAuth client |
| `ACTIVITY_REQUESTER_SUBJECTS` | Existing verified requester subject |
| `ACTIVITY_REVIEWER_SUBJECTS` | Different approved reviewer's subject |
| `ACTIVITY_APPLIER_SUBJECTS` | Verified subject of an authorized operator distinct from requester |
| `ACTIVITY_RECOVERY_SUBJECTS` | Independent recovery reviewer distinct from requester and applier |
| `GOOGLE_SHEET_ID` | Existing Project Master spreadsheet ID (unchanged) |
| `ACTIVITY_WRITE_GOOGLE_SHEET_ID` | **Exact same spreadsheet ID** as `GOOGLE_SHEET_ID` |
| `ACTIVITY_WRITE_PROJECT_IDS` | **One approved, noncritical canary Project ID**, e.g. a purpose-created test project. Never assume ID `1` is safe |
| `ACTIVITY_WRITER_EXPECTED_EMAIL` | Dedicated new writer's service-account email |
| `ACTIVITY_WRITER_SERVICE_ACCOUNT_JSON` | Complete, private writer service-account JSON credential |

The credential JSON must be kept only in Render's protected environment/secret facility. **Never set `GOOGLE_APPLICATION_CREDENTIALS` to the writer key**, as this would replace the ambient read-only identity. The dedicated writer is constructed directly from its own credential.

Save and redeploy the matching Git commit. No PostgreSQL schema migration, new table, or additional activity database privilege is needed for this release.

## Read-only writer preflight — no Sheets changes

1. Keep `ACTIVITY_SHEETS_WRITE_ENABLED=false`.
2. Open `https://ai-project-assistant-0u1f.onrender.com/activity`.
3. Sign in as an allowlisted **applier**. Open any submitted activity.
4. Select **Check Sheets writer readiness (no write)**.
5. Require `Read-only writer preflight PASSED`. The test verifies distinct Google identities, dedicated writer authentication, spreadsheet access, both expected tab schemas and a unique matching row for each permitted canary Project ID.

The new `GET /api/activity/writer-preflight` requires the applier's verified Google ID token, returns **only booleans**, performs **GET requests only**, and does not expose secrets or project data. A missing writer key, same reader/writer account, inaccessible Sheet, duplicated/missing canary ID or wrong headers causes failure.

Alternatively, on a **trusted** machine configured with both read-only ADC and the private dedicated writer key, execute `py .\activity_writer_preflight.py`. The output is redacted and reports `external_writes_performed: false`.

**Important:** A successful preflight proves that the writer can **read** the intended spreadsheet. It does **not** prove that the writer has Editor privileges or that a Sheets write will succeed. That requires a controlled, separately approved canary.

## Automated regression coverage

Python Automated Tests and PostgreSQL Integration Tests remain required. The new test suite verifies:

- Two independent switches plus complete writer credentials are required; no ambient-credential fallback.
- Reader and writer service accounts cannot match.
- Exact Sheet target identity and an explicit Project ID allowlist.
- Non-allowlisted projects are rejected **before any external Google request**.
- One Sheets batch for the selected Project Master updates, automatic Last Updated timestamp and Activity History append.
- Pre-existing Activity IDs block potential duplicate submissions.
- Recovery requires exactly one matching Activity ID, correct project ID, transcript, author and intended changed values.
- Read-only writer preflight issues no POST and the endpoint requires a verified applier.
- Existing PostgreSQL idempotency, immutable audit, conflict, approved transitions and reconciliation fences remain tested.

## Separate, explicitly authorized production canary

**Do not perform this step as part of merge or deployment.** It requires a deliberate go-live authorization after the preflight and CI checks pass.

The authorized administrator first chooses an expendable test project and documents its existing fields. Temporarily set `ACTIVITY_SHEETS_WRITE_ENABLED=true`, leave `ACTIVITY_WRITE_PROJECT_IDS` restricted to **that one project**, and deploy the reviewed configuration. A verified requester submits exactly one request, a different reviewer approves, and an authorized applier performs exactly one apply. Confirm:

- Exactly one changed Project Master row with only the reviewed fields and `Last Updated`.
- Exactly one Activity History row using the request UUID, with matching author and activity content.
- PostgreSQL status `applied` and corresponding append-only audit trail.
- The same request cannot be applied a second time.
- Attempts on a non-allowlisted project are rejected before Google is contacted.

If the Sheets response is unknown, the request remains `applying` or `reconciliation_required`; **never retry it**. A different recovery account may release the lock only after positive read-only verification of the exact resulting Activity History and Project Master records. Absence of an Activity ID is insufficient.

After the canary, revert `ACTIVITY_SHEETS_WRITE_ENABLED=false` while evaluating results. No Google Sheets data is automatically rolled back; inspect and remediate incorrect values manually under an authorized change process. The system cannot guarantee compare-and-swap against independent human edits between the last read and the Sheets batch. Restrict human edits during the controlled canary.

## Phase exit criteria

- All three GitHub workflows green on the reviewed release commit.
- Identical commit deployed to Render, activity submission and independent approval unaffected.
- `activity_readiness.py` still reports `status=pass` using the dedicated activity database user.
- Google writer preflight passes with mutations off.
- No unintended Google Sheets changes.

At that point **Phase 3 development is complete**. The remaining decision is explicit operational approval for a single canary, not more development PRs.

**Security note:** Rotate any database owner URL, Google private key or other secret that has appeared in previous chat messages, screenshots or public material before a production write canary.
