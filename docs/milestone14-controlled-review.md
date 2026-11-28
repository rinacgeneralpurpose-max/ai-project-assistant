# Milestone 14 — Controlled review workspace (non-persistent)

This release completes the existing review/approval **validation** path in the browser, while preserving the production read-only boundary.

## Workflow

1. Open `/ui`, enter the existing `PROJECT_API_KEY`, and select a project.
2. Enter activity notes and at least one proposed change.
3. Select **Validate draft (no save)**. This invokes `POST /api/updates/preview`, which reads the current Project Master record and compares values.
4. Select **Prepare signed review**. This invokes `POST /api/updates/review` and issues a signed, 10-minute review token. The token is kept in JavaScript memory, not in browser storage or URLs.
5. Select **Validate approval (no save)** and confirm. This invokes `POST /api/updates/validate-approval` with explicit approval. The server checks token integrity, expiration and concurrent project changes.
6. The browser discards the token after validation. Any draft edit, project change, session clear or detail close invalidates the current token. The operator may discard the review manually.

**No step creates an activity record, operation, audit event or Google Sheets write.** A successful `approval_validated` response does not authorize a later write or constitute an immutable approval record. Tokens are short-lived but not one-time-use server-side because this release intentionally adds no persistent state. This must not be used as a production write authorization.

## Deployment prerequisite

The existing `APPROVAL_SIGNING_KEY` environment variable must be configured in Render with a random value of at least 32 characters, separately from `PROJECT_API_KEY`. Do not put either secret in the browser except the Project API key. Do not print signing keys, commit them, or put them in URLs. If not configured, the review endpoint will return an error and the UI will fail closed. No new database permissions or migrations are needed.

## Acceptance

Run all Python and PostgreSQL CI. After merge and live deployment, use a non-sensitive test project and exercise preview → signed review → approval validation; confirm that the Project Master row and Activity History remain unchanged. Then edit the draft and confirm the old signed review cannot be used from the UI. Verify the read-only production acceptance script still passes.

## Future write milestone

Before any real submission, implement a distinct authenticated requester identity (not a shared API key), durable idempotency, immutable approval/audit records, least-privilege mutation credentials, and explicit deployment authorization. Keep all writes disabled until these controls pass integration tests and separate approval.
