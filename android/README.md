# Phase 5 — Native Android Offline-First Project Assistant

This is a development prototype on the feature branch, not a production-approved application.

## Goals implemented in source
- Kotlin / Jetpack Compose: compact home screen with New Update and expandable project → stage → task tree.
- Room/SQLite local projects, tasks, update drafts and an idempotent outbox. Local data survives restart and is usable offline.
- Android's installed speech recognizer invoked by New Update; user can always type. Speech recognition offline availability depends on the device/model installed. No audio recordings are saved by this app.
- Android TextToSpeech only speaks when a recognizable Hindi female-named voice is installed; otherwise text remains visible.
- Deterministic Hindi-English extraction of project ID, natural dates and next action, with editable confirmation.
- Verified Google requester tokens (Credential Manager) are kept only in process memory. Cloud project cache is read from /api/activity/projects, which must be deployed alongside this app.
- Optional, explicit queuing to the existing POST /api/activity/requests; stable UUID per local update, WorkManager network constraints and independent review.
- No embedded PROJECT_API_KEY, no Google Sheets write endpoint and no automatic approval.

## Compile
JDK 17, Android SDK platform 35 and Gradle 8.9:

  cd android
  gradle :app:assembleDebug :app:testDebugUnitTest

The GitHub Android CI workflow runs the same build and uploads a *debug-signed* APK artifact (not a production release) only after a successful compile. Production requires a separately verified signed release build.

## Cloud integration and credentials
The mobile app retrieves the **public** Web OAuth client ID from /api/activity/config and requests a Google ID token using Android Credential Manager. The Google Cloud project may also need an Android OAuth client configured with the package name and release/debug signing SHA-1. Actual sign-in must be tested on an Android device. Never embed service account credentials or the dashboard's PROJECT_API_KEY.

Render must deploy the restricted GET /api/activity/projects before project synchronization can work. A fresh offline installation has no existing Project Master cache; user can add local-only projects/tasks. Sign-in is required for remote sync; queued drafts remain on the phone until verified requester authentication succeeds.

## Known limits / remaining acceptance gates
- Android offline Room storage uses the application's private SQLite database, not SQLCipher encryption yet. Local device security/at-rest encryption and account-bound cache controls require review before production rollout; auto-backup is disabled.
- Google's installed speech engine may require internet; fully offline Hindi/English dictation needs validated on-device language packs or optional Vosk integration and device testing.
- Local task completion and local-only project creation are not sent to the server because the existing backend only accepts approved Project Master field changes. No app-only task edit is silently represented as server-approved.
- Submitted updates should refresh final review states by the authenticated queue; cloud statuses remain server authoritative.
- Backend's Project Master does not have a dedicated Task/Stage table. The task tree initially maps the existing Next Action into a pending task; additional tasks exist locally until a reviewed task-specific sync contract is approved.
- An unclear or multiple-project phrase requires selecting a cached project before saving. Never fabricate IDs.
- Android CI / physical-device smoke tests must pass; there has been no real APK install or live device test at source-commit time.
- Google Sheets production writing remains OFF. Reviewer and requester are independent accounts.

## Acceptance manual sequence
1. Build APK; install on Android 8+.
2. Airplane mode: add a project and task; reopen app; confirm they are still present.
3. Tap New Update; dictate or type "Project ID 1, next meeting 20 December 2026"; preview exact project/date.
4. Save on phone, check outbox indicator; offline edits survive restart.
5. Sign in with a verified requester; sync only after endpoint is deployed and role returned.
6. Confirm one PostgreSQL pending-review ID; separate reviewer approves through existing web UI.
7. Ensure no Google Sheets change and no unauthorized or duplicated submissions.
