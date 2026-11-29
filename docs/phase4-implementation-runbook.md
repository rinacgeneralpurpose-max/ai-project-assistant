# Phase 4 daily update MVP — developer and operations runbook

**Status: DEVELOPMENT BRANCH ONLY. NOT PRODUCTION-READY.** This release adds a guided four-question user-initiated interview, typed or optional browser dictation, Google requester identity, confirmation, a separate PostgreSQL daily-updates table and an authenticated API. It **does not** contain a conversational TTS engine, exact existing project matching, Google Sheets daily export, or reminders. A user typing a Project ID must verify it manually until project matching is added. Never describe this as a complete voice agent or a deployed MVP.

## Current user journey
Navigate from /ui or /activity to /daily-update. Sign in with an existing allowlisted requester Google account. Choose Hindi/English. Answer: (1) exact Project ID, (2) today's update, (3) next action and when, (4) concerned person. The next action and person may be omitted. Review the summary and optionally select an exact next-action date. Confirm to save. A unique ID is returned for an authenticated PostgreSQL save; refresh shows only the current user's records. Browser speech recognition transcribes one response at a time and requires consent. It is not a conversation or speech synthesis service.

## New files and responsibilities
- `daily_update_schema.py`: explicit additive migration, no app-startup DDL.
- `daily_update_store.py`: input validation, UUID idempotency, per-subject inserts/listing and stored status.
- `static/daily-update.html`, `daily-update.js`, `daily-update.css`: guided interview, speech dictation and save receipt.
- `app.py`: `GET /daily-update`; authenticated `GET/POST /api/daily-updates`.
- `test_daily_updates.py`: server-side authorization and validation coverage.

## Deployment checklist — not yet performed
1. Review schema and back up database. Use dedicated migration/admin connection to run `python daily_update_schema.py --apply-reviewed-schema` with `ACTIVITY_MIGRATION_DATABASE_URL` set in a protected session. **Do not paste a URL into chat or logs.**
2. Using PostgreSQL administrator, grant `SELECT, INSERT` on `public.daily_project_updates` to the existing restricted `ai_activity_runtime` role. Do not grant DELETE, UPDATE, TRUNCATE, REFERENCES, TRIGGER or permissions on legacy operations tables. Keep existing rights unchanged.
3. Confirm Google OAuth client origin and requester allowlist. Keep existing workflow and user permissions.
4. Keep `DAILY_UPDATES_ENABLED=false` by default; enable only after migration, role grants, tests and reviewed deployment. This switch is independent of `ACTIVITY_SHEETS_WRITE_ENABLED`.
5. Explicitly preserve `ACTIVITY_SHEETS_WRITE_ENABLED=false` in Render. Phase 4 does not edit the Project Master sheet.
6. Run `python -m unittest test_daily_updates -v`, existing CI workflows and a browser smoke test with Hindi/English, microphone permission denied, repeat submit, sign-out/sign-in and data persistence.
7. Rollback: set `DAILY_UPDATES_ENABLED=false` before reverting application code; preserve the additive table and back up data. Do not drop the table in an incident.
8. Sheets export is NOT implemented. No credentials, spreadsheet IDs or changes to the Project Master are authorized by this phase.

## Security and known limitations
- Daily updates are scoped to the verified Google requester subject, never a user-provided actor ID.
- API rejects missing authentication and defaults unavailable unless both the activity workflow and the separate daily-update feature are enabled.
- JSON payload limited by existing `_activity_payload` to 12 KB.
- The UI keeps Google ID token in memory, no browser local-storage persistence.
- A retry with same key and same content returns previous record; same key with changed content is a conflict.
- Raw audio is not stored; browser recognition may be processed by the browser vendor.
- When browser speech fails, the user can type. Real assistant-generated voice, project lookup and Sheet sync require subsequent implementation and independent tests.
- `created_at` is UTC-backed PostgreSQL timestamptz. Present users' daily dates in Asia/Kolkata for final production views.
- Incident triage: inspect Render deployment/commit and redacted logs, verify flag, migration, role grants and OAuth; never print secrets. A database save response must not be mistaken for successful Sheets export.

## Handover acceptance
This branch is an incremental implementation only. The original Phase 4 acceptance requires an accessible end-of-day Sheet, tested project matching and a voice-driven flow. These are explicitly pending. Do not merge to production until the release scope and migration plan are reviewed.
