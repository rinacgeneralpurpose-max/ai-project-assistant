# Milestone 15 — Operations audit workspace

One consolidated read-only release adds:

- Recent PostgreSQL operation filtering by recovery-required or recovery-reviewed state. Filters apply only to the latest 20 records returned by the existing API.
- Manual refresh of the recent operations list without reloading the whole dashboard.
- Clickable operation IDs in the global operations list and selected-project operation history.
- A per-operation audit panel showing operation ID, project ID, state, recovery-required status, up to 100 audit events and the recovery-review decision and timestamp.
- Cross-checks between the selected project and returned operation identity; the UI rejects mismatches.
- Cancellation guards against stale operation details after project selection changes, session clear or audit-panel close.
- Corrected dashboard footer to distinguish validation-only POST requests from actual writes.

## Acceptance

After Python, authenticated-contract and PostgreSQL CI pass, merge and deploy. Open `/ui` with the existing API key. Open a project with an operational record, click its operation, and verify audit events and recovery details. Verify filter and refresh behavior. Close the panel and clear the session. Run `strict_production_acceptance.py` and verify `writes_enabled=false`.

If no operations exist, the UI correctly displays an empty list; this does **not** exercise the detail API. The automated test verifies the authenticated API boundary using a mocked read-only response. A live operation detail requires a real existing operation and must not be fabricated in production.

No new database roles, migrations, Google Sheets scopes, write endpoints, or secrets are required. The existing `READONLY_DATABASE_URL` must continue using the dedicated least-privilege role. No production writes are activated.
