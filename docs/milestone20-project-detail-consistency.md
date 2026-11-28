# Milestone 20 — Project detail and audit consistency

This release hardens selected-project data isolation and operation audit integrity in the existing read-only browser dashboard.

## Consolidated changes

- The initial project activity page and subsequent pages reject rows whose `Project ID` differs from the selected project.
- Activity pagination rejects inconsistent totals, invalid row types, and unexpected empty pages; failed pages do not advance offsets.
- Selected-project PostgreSQL operation lists require explicit `writes_enabled=false`, valid operation identifiers and exact project identity.
- Operation audit detail rejects malformed audit event collections, event objects and recovery review payloads rather than showing incomplete audit evidence as valid.
- Project pagination rejects a server total smaller than the rows returned for the requested offset.
- Regression tests cover each new validation boundary and update the prior pagination assertion.

## Production release gate

1. Pass all three GitHub Actions workflows.
2. Merge and deploy the exact commit to Render.
3. Verify `/health` reports `writes_enabled=false`.
4. Open a project, inspect activity history and any available PostgreSQL operations.
5. Test the global operation audit detail independently.
6. Run `strict_production_acceptance.py`.

No database migrations, additional credentials, new endpoints or write permissions are introduced.
