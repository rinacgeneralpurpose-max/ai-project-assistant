# Milestone 19 — Fail-closed dashboard API contracts

The browser previously marked all four APIs as successfully loaded whenever HTTP requests resolved, even if a response contained invalid or incomplete JSON. This release validates each API payload before rendering and before reporting success.

## Consolidated safeguards

- Dashboard totals must be nonnegative safe integers; stage breakdown must be an object; due-date groups must be arrays.
- Recent activities must contain an array no longer than the requested 20 rows, with a nonnegative total.
- Global PostgreSQL operation responses must explicitly report `writes_enabled=false`, include an array within the requested limit, and have usable operation IDs and project IDs.
- Both initial operation load and manual refresh use the same validator.
- A malformed response appears as unavailable/invalid rather than an all-success banner.
- Project pagination rejects malformed records and inconsistent empty pages instead of silently skipping all remaining pages.
- Project rows with missing IDs remain visible but cannot be opened as if they represented a valid project.
- Existing data-integrity tests are updated to check the new shared validator.

## Release acceptance

1. All three GitHub Actions workflows must pass before merge.
2. Deploy the exact merged SHA and verify `/health` has `writes_enabled=false`.
3. Verify normal `/ui` loading, project detail, activity history and operations refresh.
4. Simulate malformed API responses in a test environment; confirm an error is shown and no misleading success banner appears.
5. Run `strict_production_acceptance.py` against the deployed service.

No new endpoints, environment variables, database migrations, or write permissions are introduced. Google Sheets and PostgreSQL remain read-only.
