# Milestone 17 — Dashboard pagination and refresh consistency

This consolidated release improves browser reliability without changing backend APIs or production privileges.

- Serializes Project Master page requests and snapshots the requested offset, preventing duplicate in-flight pagination and offset drift.
- Deduplicates project rows by Project ID when overlapping pages are returned; pagination still advances by the server page length, not the deduplicated visible count.
- Rejects malformed project pages and activity pages, and bounds accepted page lengths.
- Serializes per-project Activity History pagination and ignores stale responses after project changes.
- Restores the Load more controls after network failures so users can retry without reloading or re-entering credentials.
- Prevents older manual PostgreSQL operation refreshes from overwriting newer results; provides a refresh recovery path when the initial operation load fails.
- Clears pagination and refresh guards when a session is cleared.

## Acceptance

1. All GitHub CI checks pass before merge.
2. Deploy exact merged SHA to Render; verify `/health` remains `writes_enabled=false`.
3. Load `/ui` and verify first project page, stage/owner filters and CSV export.
4. With more than 50 projects, rapidly click Load more: no duplicate page fetches or duplicate Project IDs.
5. With more than 50 activities for a selected project, rapidly click Load more activities: no duplicated page.
6. Simulate a temporary failed request; retry without clearing session.
7. Refresh PostgreSQL operations and verify the list updates without reloading the entire dashboard.
8. Run `strict_production_acceptance.py`.

The existing production Sheets and PostgreSQL connections remain read-only. No migrations, new secrets or mutation routes.
