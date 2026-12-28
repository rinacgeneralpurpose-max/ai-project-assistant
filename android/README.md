# R-assist — R-assist — native Android management pilot v0.7.0

This is a **debug-signed evaluation build**, not a security-certified, managed enterprise release.

## What is included
- Native Kotlin / Jetpack Compose, not WebView.
- Primary Add / Update starts a microphone recording session (up to 3 minutes; provider dependent), with partial recognition, Finish / Review / Cancel and correction.
- Hindi/Hinglish/English recognition hints; English reviewed transcript using ML Kit translation where available.
- Local Room database with non-destructive migration from schema 1 to schema 2.
- Automatic internal project UUID and all 20 Lead / Opportunity / Project tasks, with stage gates (General Enquiry, Closed Lost, confirmed order + PO + advance before Project, and JTS handover).
- Stage-aware next question and conservative extraction of labeled PO/ORIS/JTS/PSS/offer/value fields.
- Project search, Active/Closed filters, stage/task tree, activity history, Excel report (four sheets), backup and restore through Android document picker.
- **Four fictional DEMO projects are seeded automatically on a clean pilot install** (80 predefined tasks), and a visible Home **Load demos** action can reload absent demonstrations without altering real projects.
- **Sequential task carry-forward:** completing step N marks earlier ordinary tasks complete and makes the next open step the active reminder. Completing a stage auto-closes prior normal tasks; classification, confirmed order, PO, advance and JTS still require explicit confirmation.
- **Customizable daily reminder time** (default 10:00 IST) via a visible Home time picker and optional WorkManager notifications.

## Data handling and limitations
- **No Google Sign-In, company server sync or Google Sheets updates.**
- Project records remain in the app's local SQLite database. Android/Google speech recognition **may process spoken audio online**; model download can require internet.
- Backup JSON and exported Excel files are **not encrypted**. Protect them under the company policy.
- Auto-backup is disabled; local app data can be lost if uninstalled. Pilot backup/restore uses explicit file selection.
- Speech service behavior, code/date extraction and 3-minute capture must be tested on actual intended Android devices; provider hints are best effort.
- The local rule-based stage assistant is **not a full conversational LLM**. Companywide shared visibility, centralized audit, device management, governance and production release signing are **future controlled work**.

## Build and test
CI: `gradle :app:assembleDebug :app:testDebugUnitTest` from `android/`.
Emulator CI: Android API 35, `connectedDebugAndroidTest` with four fictional customers through actual repository stage transitions. Unit tests cover parser, workflow, long-speech segment aggregation, structured facts, reminder time and XLSX structure.

## Evaluation installation
Application ID: `com.rinac.projectassistant.rassistpilot`, version `0.6.0`.
It installs alongside earlier previews and does **not migrate data across different application IDs**.
Download the debug APK from this PR's successful Android GitHub Actions artifact. Keep pilot testers on company-approved devices.

## Suggested field acceptance
1. Load synthetic demo; verify 4 projects and 80 seeded tasks, stage spread and history.
2. Speak 60-90 seconds with pauses; verify no truncation and accurate English review.
3. Check project match/new lead; verify scope, next question and gated transitions.
4. Export XLSX, backup JSON, restore without overwriting data.
5. Opt in to 10 AM IST reminder and verify arrival (Android may defer).
6. Measure mean/median update time, transcript corrections and crash rate before approval.

Release-governance decisions should be based on test evidence, not simulated demo figures.
