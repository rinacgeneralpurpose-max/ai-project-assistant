# Milestone 18 — Dashboard data integrity

The prior release made pagination retryable. This batch hardens the data-integrity boundary between authenticated read-only APIs and the dashboard.

## Changes

- Project page responses are bound to a session and page-request generation, preventing an old request from updating the new session.
- Duplicate Project IDs are compared after trimming whitespace. Rows with blank IDs are retained rather than silently collapsing unrelated rows.
- Selected-project operation lists reject malformed payloads and any operation whose project ID differs from the selected project.
- Initial activity-history responses are checked for array shape, nonnegative integer total and page-size limits before rendering.
- Subsequent activity pages verify total and size before changing offsets.
- Global operation list initial load and manual refresh reject malformed or oversized results.

## Release acceptance

1. Confirm Python, PostgreSQL and authenticated contract CI pass.
2. Merge and deploy the exact SHA to Render.
3. Verify `/health` returns `writes_enabled=false`.
4. Load the dashboard; inspect a project, its activity history and operation audit trail.
5. Test load-more pagination and operation refresh.
6. Run `strict_production_acceptance.py` and verify all checks pass.

This batch changes browser validation only. No API contract changes, new secrets, database migrations, elevated privileges or write activation.
