# Milestone 16 — Global audit navigation and asynchronous safety

## Defect fixed

The Milestone 15 global PostgreSQL operations list displayed clickable operation IDs but attempted to select a Project Master row before opening the audit panel. Because Project Master is paginated, an operation for a project outside the currently loaded rows could not be inspected.

The global list now opens a **separate global audit panel** that reads the existing authenticated `GET /api/operations/<operation_id>` endpoint without requiring a Project Master match. Project-specific operations continue to use the selected-project audit panel.

## Consolidated changes

- Global operation detail is available for projects not yet loaded into the browser.
- Both global and project-specific audit panels display operation metadata, up to 100 audit events and recovery review information.
- Independent request generations discard stale responses after close, selection change or session clear.
- Session reset clears and invalidates both audit panels; global operations cannot leak from an earlier session.
- Preview, signed-review and approval-validation network errors no longer overwrite a newer draft's status.
- Regression tests verify UI IDs, authenticated GET paths, read-only checks, identity checks and stale-response guards.

## Acceptance

1. Pass all three GitHub Actions checks.
2. Merge and deploy to Render; confirm exact commit and `/health` reports `writes_enabled=false`.
3. Load `/ui` with a valid API key.
4. Open a global operation belonging to a project not present in the currently loaded project page; the global audit panel should load without selecting a project.
5. Open a selected project's operation and verify its independent audit panel.
6. Clear session while a detail request is in flight; no stale audit data should appear.
7. Run `strict_production_acceptance.py`. No new environment variables, database migrations or write permissions are required.

**Read-only boundary:** No new API endpoints, mutation credentials, Sheets writes or persistent browser storage.
