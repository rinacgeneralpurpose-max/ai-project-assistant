# Milestone 21 — Bounded API requests and dashboard recovery

This consolidated release addresses a practical reliability gap: a stalled API request could leave dashboard controls waiting indefinitely. The browser now uses a shared, bounded JSON transport for all read-only GETs and the three existing preview/review/approval-validation POSTs.

## Included changes

- All dashboard API requests time out after 15 seconds using AbortController.
- Every response must declare JSON content type; HTML proxy errors and malformed responses are rejected instead of being interpreted as application data.
- All GET requests retain same-origin credentials, no-store cache and the in-memory X-API-Key.
- Preview, signed review and approval validation use the same bounded transport. These POST routes remain **validation only**; no data is written.
- A closed project detail resets its activity pagination and disables Load more.
- Clearing a dashboard session also clears the project search filter, activity offsets and project-specific status messages.
- Regression tests cover request timeout, content-type validation, shared transport, session reset and the read-only health contract.

## Acceptance

1. Confirm Python, PostgreSQL and authenticated read-only CI checks pass.
2. Merge and deploy the exact commit SHA to Render.
3. Load the dashboard and verify project details, filters, activity history and operation audit.
4. In a test environment, simulate a stalled request; it must fail after approximately 15 seconds and allow the existing retry workflow.
5. Verify preview/review/approval-validation still report no saved changes.
6. Run `strict_production_acceptance.py`; verify `writes_enabled=false`.

No new endpoints, database migrations, environment variables or write privileges are required.
