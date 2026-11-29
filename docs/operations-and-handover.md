# Operations and Handover Guide — AI Project Assistant

**Status:** Living documentation, started 2026-11-29. This guide distinguishes existing capabilities from planned Phase 4 features. Update it in the same pull request as any behavior, configuration, schema, or operational change.

## 1. New-user quick start (current application)

- Production web app: https://ai-project-assistant-0u1f.onrender.com
- Read-only project dashboard: `/ui`
- Controlled activity management: `/activity`
- Sign in on the activity page with an authorized Google account. Permissions are determined by verified Google subject IDs and separately configured requester, reviewer and applier roles.
- Requesters enter an exact Project ID, activity notes, and any proposed changes. Submission creates a PostgreSQL review request; it does **not** directly edit the Project Master sheet.
- Independent reviewers approve/reject; Google Sheets application remains a separately controlled, gated operation.
- `Dictate (optional)` records **transcribed text** using browser speech recognition, not a full conversational voice agent. Chrome/Edge are practical test browsers; Windows + H is an alternative for text input.

### Current behavior vs Phase 4 (planned)

**Existing:** read-only dashboard, Google sign-in, typed/optional dictated activity submission, review, PostgreSQL audit and disabled-by-default controlled Sheet write path.

**Planned, not yet deployed:** a Hindi/English conversational assistant (female synthesized voice with consistent Hindi grammatical gender), a guided daily update interview, structured daily-update storage, and a separately authorized nightly-viewable daily-update sheet. No daily-update sync, autonomous interviewer or reminders should be represented as operational until independently tested.

**Priority order:** (1) user-initiated daily voice update, (2) durable structured record, (3) accessible end-of-day daily update sheet, (4) separate later phase for scheduled reminders and proactive follow-ups.

## 2. Repository and architecture orientation

Repository: https://github.com/rinacgeneralpurpose-max/ai-project-assistant

Production host: Render web service `ai-project-assistant`.

- `app.py`: Flask server; inspect routes, service configuration and access checks before modifying endpoints.
- `static/dashboard.html`: read-only user interface.
- `static/activity.html`, `static/activity.js`, `static/activity.css`: activity user interface and optional dictation.
- `activity_schema.py`: reviewed migration path for the activity submission schema.
- `activity_readiness.py`: database and permissions readiness checks.
- `docs/activity-workflow-end-to-end.md`: role setup, submission/review flow and DB permissions.
- `docs/activity-onboarding-and-dictation.md`: OAuth onboarding and speech troubleshooting.
- `docs/phase3-controlled-write-readiness.md`: isolated writer, canary gates, preflight, recovery and rollout rules.

This is an orientation, **not** a complete inventory of all files. Check current code and deployment configuration before changing it.

## 3. Safe production operations

**Do not paste secrets, passwords, OAuth tokens or service-account JSON into GitHub issues, logs, screenshots or chats.** Store them in the approved Render secret/environment facility. Do not copy production keys into test files.

- `ACTIVITY_WORKFLOW_ENABLED` controls availability of the activity workflow.
- `ACTIVITY_SHEETS_WRITE_ENABLED=false` is the safe baseline. Enabling it requires **separate explicit authorization**, successful preflight, a dedicated writer account, exact spreadsheet matching and a narrow project allowlist.
- `ACTIVITY_DATABASE_URL` must use the restricted activity runtime PostgreSQL account; migrations use a separate, temporary administrator connection.
- `ACTIVITY_GOOGLE_CLIENT_ID` identifies the Google OAuth web client.
- `ACTIVITY_REQUESTER_SUBJECTS`, `ACTIVITY_REVIEWER_SUBJECTS`, `ACTIVITY_APPLIER_SUBJECTS` authorize distinct duties; use verified Google **subject IDs**, not Gmail addresses.
- Writer settings are documented in `docs/phase3-controlled-write-readiness.md`; never reuse the read-only Sheets identity as the writer.
- A future **daily-update sheet** must be treated as a separately scoped output, not as permission to enable Project Master sheet edits.

For migration commands, role grants, preflight steps and recovery rules, follow the specific reviewed docs above. Make a backup and determine the rollback path before a production migration.

## 4. Troubleshooting and incident response

1. Identify whether the failure affects `/ui`, `/activity`, identity, the PostgreSQL activity queue, dictation, or Sheets access. Record timestamp, Render deployment ID/commit and redacted error message.
2. Check Render service state and deployment logs. Confirm the running commit before assuming a GitHub merge is deployed.
3. For disabled **Submit for independent review**, verify successful sign-in, an active `requester` role, and an enabled/configured workflow; do not turn on Sheets writes as a workaround.
4. For OAuth errors, check the authorized JavaScript origin, OAuth audience/test users, browser popup rules and signed-in account.
5. For activity DB errors, run `activity_readiness.py` using the dedicated runtime connection in an approved environment. Never expose the URL in output. A `not_configured` response means the local URL is absent, not necessarily that the database is broken.
6. For dictation failures, check browser support/microphone permission and test Chrome/Edge or Windows + H. Browser dictation depends on browser speech services.
7. If a Sheets application has an uncertain outcome, **do not blindly retry**. Follow the recovery and exact-match evidence procedures in the Phase 3 guide; keep the project blocked until reconciled.

## 5. Required documentation for every Phase 4 change

The implementation PR must update the relevant sections of this guide and include:
- End-user walkthrough with screenshots or exact control labels, including first-run permission and language setup.
- Architecture/data-flow diagram: microphone → recognition → transcript → structured extraction → user confirmation → PostgreSQL → restricted daily-update sheet export → readback.
- Data dictionary: record IDs, Project ID, date/time and timezone, source transcript, normalized notes, owner, next action, follow-up date, statuses and audit fields. Clearly distinguish required from optional fields.
- Database migration, backups, retention and rollback plan.
- Authentication, user roles, consent, privacy and dedicated credentials; whether audio is stored (default: no raw audio).
- Configuration table with variable name, purpose, safe default, secret/nonsecret classification and environment.
- Runbook for local setup, unit/integration tests, deployment, health checks, monitoring, incident triage and recovery.
- Acceptance tests for Hindi/English transcription, female voice/grammar consistency, correction of recognized text, offline/network failure, duplicate prevention, and confirming a daily update appears in the end-of-day sheet.
- A changelog entry and known limitations.

## 6. Handover and quality gate

A feature is **not complete** merely because code merged. Require: tests passed, deployed revision confirmed, end-user instructions updated, maintenance/recovery instructions updated, no secret leakage, and acceptance evidence recorded. Keep production Sheets writes disabled unless an authorized operator separately approves a narrowly scoped live test.

Any engineer inheriting the project should be able to locate code, run tests, diagnose a reported failure and identify safe rollback steps without access to the original assistant conversation.
