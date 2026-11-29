# Phase 4 MVP — Guided Daily Project Update (Approved Product Requirements)

**Captured:** 2026-11-29. **Status:** requirements specification only; implementation and deployment NOT complete.

## Primary user outcome
From the AI Project Assistant landing screen, the user selects **Submit an Update**. The assistant conducts a brief guided spoken Hindi/English conversation, captures the essential facts, confirms them, and durably saves a dated project update. The user can view that day's updates in a separate accessible sheet by evening. Do not require project budget, location or lengthy fields to complete the initial update.

## Minimum interview, in this order
1. **Which project?** Ask for the project name or ID. Resolve a spoken name to the existing project list; when there is no confident unique match, show possible matches or ask for an ID. Never silently attach an update to the wrong project.
2. **What is today's update?** Capture the user's free-form account of a meeting, visit, progress, challenge, decision or other work; preserve original meaning.
3. **What is the next action, and when is it expected?** Capture next action and its anticipated date/time. Permit 'not yet decided' and retain explicit unknown rather than fabricating a date.
4. **Who is the concerned person?** Capture person name and, where spoken, their role or organization; permit 'not known yet'.

A user may correct any answer, skip unknown details, and add more than one activity for the same project in a day. Maintain the user's preferred language; synthesized female voice should use gender-consistent Hindi self-reference.

## Confirmation and save
Present the recognized/normalized values and **Save Update / Edit** controls. Don't write anything until the user confirms. Show a concrete save receipt with the date/time (Asia/Kolkata), unique update ID, matched Project ID/name and durable saved status; a failed write must not be shown as success. Prevent duplicate updates from repeat presses/network retries via an idempotency key.

Use server-side authenticated access and durable PostgreSQL storage with a dedicated additive schema and reviewed least-privilege migration. Store who submitted, timestamps, source language, confirmed notes, next action, target date/time (nullable), concerned person (nullable), record source (voice/typed), project ID, change history and export state. Do not store raw audio by default. Access to updates must be limited to authorized users. Make daily updates distinct from existing independently reviewed proposals to change Project Master data.

## Nightly review / Sheet
Show an in-app read-only list of saved daily updates, including a date filter. Make the same entries available in a **separate Daily Project Updates spreadsheet**, not via the Project Master write path. Define/validate its exact target spreadsheet ID, columns, access permissions and dedicated scoped writer; support safe retry and deduplication (unique update ID) for syncing. A PostgreSQL save and a successful Sheet export are separate statuses; show pending/failed export and support reconciliation. Never label a database save as confirmed Sheet export.

Existing `ACTIVITY_SHEETS_WRITE_ENABLED=false` remains unchanged; it governs legacy Project Master writes. A separate new daily-update export gate must default OFF until authorized and preflighted. No permission to enable Project Master mutations is implied.

## Deferred / follow-on details
Offer later **Add Project Details / Enrich Project** functionality. Optional fields may include location, estimated budget, client, consultant, decision makers, stage, contact details, scope, value, likelihood, risks, and other project intelligence. Ask only when the user opts to enrich; do not delay or block saving a daily update.

Scheduled reminders, proactive daily prompts, automatic follow-ups, and general project Q&A are subsequent phases, not MVP dependencies. MVP prompt is user-initiated by tapping **Submit an Update**.

## Implementation & handover acceptance
- Primary entry point is clearly visible in the deployed application.
- Hindi and English microphone flows work in a supported browser; keyboard fallback works.
- Exact project matching prevents wrong-project writes.
- Four basic interview prompts, skip/edit/correction and confirmation work.
- Authenticated save persists after reload and produces an auditable ID.
- Nightly list shows records; separately scoped spreadsheet sync is tested and accurately reports status.
- No production Project Master sheet changes.
- Unit/integration and browser tests cover blank/partial input, unknown project, duplicate submit, failed database save, failed Sheet export, permissions and timezones.
- User manual, architecture, database schema, environment-variable reference, operational troubleshooting, secrets handling, rollback and acceptance evidence updated with implementation.
- The user is needed only for essential provider permissions, credentials through protected channels, feature decisions, and final acceptance.

**Release discipline:** do not claim the feature is ready until deployed revision, successful end-to-end test and documentation are confirmed.
