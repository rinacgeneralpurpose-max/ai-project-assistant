# Read-only dashboard phase — final release and acceptance

**Scope decision:** This is the final planned PR for the authenticated **read-only dashboard** phase. Further routine dashboard hardening is not a new milestone. Open a future PR only for an actual reported defect, an explicitly requested feature, or the separately authorized activity-write phase.

## Delivered end-user capability

- Authenticated read-only project list and detailed Project Master view
- Stage, owner, opportunity status and full-field text filtering
- Sorting by client, next due date (ascending/descending), latest update and approximate order value in INR (including lakh/crore notation); unparseable values sort last
- **Load all (up to 1,000)** — sequentially retrieves additional project pages; manually load further pages if the dataset exceeds the cap. Filters, sorting and CSV export always apply to the currently loaded subset
- CSV export of the filtered, loaded projects, preserving the 14 Project Master headers and escaping spreadsheet-formula-like values
- Dashboard totals and due-date action queues, with due dates sorted chronologically and truncated-list counts made explicit
- Recent Activity History and project activity views using the **actual Google Sheets headers**: Timestamp, Project ID, Update Type, Outcome / Summary, Next Action, Owner, Due Date
- Project detail and PostgreSQL operation/audit/recovery drilldowns
- Preview-only project activity draft, signed review and approval **validation without saving**
- In-memory API key, session clear, bounded API requests, fail-closed API response validation

## Automated release gate (single CI run)

The Python Automated Tests workflow runs:
1. Node 24 executable business helper tests (dates, lakh/crore sorting, filters, activity labels, CSV formula prevention)
2. Dependency-free synthetic DOM tests that execute the actual browser JS (authenticated loading, Load all, filtering, CSV, project drilldown, preview/review/approval validation, session clear, malformed API rejection)
3. The existing Python unit/regression suite and new final production acceptance tests

Separate required workflows retain PostgreSQL Integration Tests and Authenticated Read-Only Acceptance.

The tests use synthetic data and no production credentials. No npm install, new service, database migration or write permission is required.

## Production operator acceptance

After all three CI workflows pass and the merge commit is live on Render, run privately from the repository directory in PowerShell:

```powershell
$secureKey = Read-Host "PROJECT_API_KEY" -AsSecureString
$env:PROJECT_API_KEY = [System.Net.NetworkCredential]::new("", $secureKey).Password
Remove-Variable secureKey
py .\final_dashboard_acceptance.py
Remove-Item Env:PROJECT_API_KEY
```

Require `status: pass`, all six named checks true and `writes_enabled: false`. The test verifies protected Projects/Dashboard/Activities/Operations APIs; `/health`; dashboard CSP and no-store; both JS assets; and denial of unauthenticated project access. It never prints secrets or project data.

In the browser, open `https://ai-project-assistant-0u1f.onrender.com/ui`. Authenticate using the existing API key, verify initial project load and activity labels, select a project, check the detail and draft preview, test sort/filter, load all if more than 50 projects, export filtered CSV and clear the session. Where no activity or operation records exist, empty lists are expected, not proof that record-detail navigation has been exercised.

## Explicit exclusions and safeguards

- **Writes remain disabled** for Google Sheets and PostgreSQL. There is no activity submission or save.
- Signed review validates current data but is not durable approval or write authorization.
- The shared API key is not per-user identity, SSO, or RBAC. Use in a trusted browser only.
- The client-side CSV contains confidential project information; distribute appropriately.
- If the database-owner password previously exposed has not been rotated, rotate it before considering production security complete. The app must use only the dedicated SELECT-only PostgreSQL account.
- This release does not claim live verification before the operator runs the command on the deployed commit.

## Exit condition

Once the three GitHub workflows are green, the matching Render deploy is Live, and `final_dashboard_acceptance.py` passes, **mark the read-only dashboard phase complete**. Stop issuing incremental dashboard PRs. The separate activity-write/voice automation phase requires a new, explicit authorization and a defined end-to-end design with identity, idempotency, audit and recovery.
