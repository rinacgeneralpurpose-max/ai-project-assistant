# Phase 5 — Android-first, offline-first Project Task Assistant

Status: DESIGN / IMPLEMENTATION CONTRACT UPDATED. This is not shipped Android software.
Branch: `feature/phase5-natural-language-updates`.
Retain Phase 4 web application and PostgreSQL independent-review backend as a compatibility and sync path.

## Product objective

A field user should be able to open the app, tap **New Update**, speak or type one ordinary Hindi/English statement, verify a concise interpretation and save. Home shows only the primary action and pending tasks grouped by project. The application must be useful without a network connection.

Example input: "Sun Pharma Project ID 1, next meeting 20 December 2026 and send revised offer to client."

## Mobile-first navigation and UX

- **Home**: one dominant **New Update** button; beneath it, a simple scrollable list of **pending tasks grouped under projects**, with counts and due dates. Keep settings/sync/review secondary, accessible but not visually competing.
- **Project detail**: expandable tree: Project → Stages (optional) → Tasks. Each task exposes concise title, status, due date, most recent update and next action. Support local complete/edit/reschedule with an auditable event. Prefer simple expandable rows over a complex graph.
- **New Update**: tap → begin an accessible voice interaction where the installed voice recognition service permits, otherwise open the keyboard. A transcript is always visible and editable. Prefer **one utterance**, not a multi-screen wizard. Ask only for missing/ambiguous details.
- **Confirm**: short review preview with project, task, proposed change and recognized date; explicit **Save locally**. Submitting to independent server review is separate and clearly labeled.
- Minimum comfortable touch targets, readable type, large controls, fast startup, Hindi/English support and contrast suitable for field/mobile use. Keep the existing desktop web dashboard accessible, but do not copy its form-heavy layout to Android.
- Device offline state and queue count should be clear, unobtrusive text (e.g. "Saved on phone · 2 waiting to sync"). No false claim that pending local drafts are reviewed or cloud-saved.

## Architecture decision

- **Native Android first** (Kotlin + Jetpack Compose), with Android **Room/SQLite** for local structured data and **WorkManager** for resumable network synchronization. This is the preferred route to a reliable phone-local database and OS voice services.
- Reuse the existing Flask/Render application, PostgreSQL activity/audit records, Google OIDC authentication, independent reviewer and server-side project validation. Do not replace them or let the Android client connect directly to PostgreSQL.
- Local entities: Project (stable server ID and snapshot version), Stage, Task, ActivityUpdate, OutboxEvent, SyncCursor and Conflict (subject to schema review). Model stages as optional: Project → Task remains valid.
- Record immutable local event IDs (UUID), creation timestamps, device-side status and parent IDs. The **server** remains authoritative for approved, cross-device state.
- Cache project/task snapshots locally and offer offline project browsing, task editing and unsynced update creation. A fresh install cannot populate unseen projects without a prior sync or authorized import.
- Each queued mutation gets an idempotency key and sync status: `local_only`, `waiting_for_sync`, `submitted_pending_review`, `approved`, `rejected`, `conflict`. Do not mark a local save as remotely submitted.
- Sync is explicit or automatically triggered when online; retries preserve IDs and payloads. Handle server validation and concurrent changes as conflicts requiring review; never blindly overwrite. Preserve network indeterminate outcomes for verification, not duplicate writes.
- Protect phone data with Android Keystore-backed encryption for sensitive local content where feasible, secure backups and logout controls. Credentials must not be committed or logged; tokens stored with OS-protected facilities only as required for authenticated sync. Avoid storing raw audio by default.
- Signed-in identity is required for server submission. Allow pre-auth/offline local drafts, but restrict authenticated server submissions to verified requester subject. Independent review and Sheets apply remain server-gated.
- Google Sheets production writes stay OFF: `ACTIVITY_SHEETS_WRITE_ENABLED=false`; no direct client Sheets API calls.

## Voice and language strategy

- **Text-to-Speech** (app speaks): prefer Android `TextToSpeech` with installed Google Speech Services or another selected compatible on-device voice. Check `hi-IN`/`en-IN` voice availability, offline support and installed voice quality; never promise a specific gender without verified voice metadata.
- **Speech-to-Text** (user speaks): Android `SpeechRecognizer`/device recognition where installed and supported, with explicit microphone permission and clear on-device vs online behavior. Android STT might still need network depending on installed language packages and device.
- If fully offline dictation must work on supported devices, evaluate bundling an **on-device recognition model** such as Vosk (licenses, Hindi/English model quality, app size, speed and device memory to be measured). Do not describe TTS as the input engine; these are distinct.
- **NLP**: deterministic Hindi/English intent/entity extraction for basic tasks (project ID/name, create task, mark done, set stage, next action, date), operating locally. No remote LLM or recurring paid model cost in v1. Voice and text use the same parser.
- Unknown/ambiguous project, multiple projects, unclear date, task name collision or unsupported instruction → one concise clarification. Never infer a destructive edit or fabricated project.
- Only unambiguous dates may be normalized automatically; dates inside a range are not converted to one due date. Relative phrases require a clearly defined device-local reference date and user-visible preview.

## Android v1 scope (one integrated Phase 5 delivery)

1. Compose home with **New Update** and expandable pending project/task tree.
2. Room local database, seed/authorized cache import, and offline CRUD for tasks and update drafts.
3. One-shot text/voice capture, native TTS prompts, deterministic bilingual intent extraction, and confirmation preview.
4. Offline outbox, safe sync using the existing authenticated backend where supported; any required read/sync endpoints must be least-privilege, audited, and covered by tests. Server approval is not bypassed.
5. Offline-mode and reconnection tests, auth/security tests, multi-device conflict handling, and end-to-end review submission regression checks.
6. Buildable Android project + source and APK only after toolchain/build verification. Do not claim compiled APK based on repository code alone.

## Acceptance scenarios

- Open app offline after a prior sync: instantly see pending tasks grouped by project.
- Add a task/update and change a due date offline; it survives app restart and is labeled `Saved locally`.
- Tap New Update and say "Project 1 की meeting 20 दिसंबर 2026 रखो"; recognize date 20/12/2026 in preview without special spoken punctuation.
- A second utterance such as "Mark quotation follow-up complete" resolves the intended task or asks one targeted clarification.
- Requester confirms local update; when internet returns it submits once to PostgreSQL with stable idempotency; UI shows `pending_review`, not `approved`.
- Independent reviewer approves on server; Android refresh reflects authoritative status. The requesting identity cannot self-review.
- Offline speech input works only on devices/models where on-device support is actually available; otherwise keyboard remains fully usable.
- Direct Sheet writes remain disabled; no Android bypass, no silent role elevation, no duplicate updates on retries.

## Delivery and safety gates

One integrated Phase 5 PR containing the Android implementation, schema/API adjustments if needed, documentation, tests and security review. Preserve existing Python/Node/PostgreSQL checks. Do not merge or deploy Android builds before acceptance and explicit instruction. Phase 4 web app remains operational. Avoid a chain of small user-facing PRs.
