# Rinac Project Assistant Android v0.2.0

Android wrapper for the deployed activity workflow: https://ai-project-assistant-0u1f.onrender.com/activity

The native speech-recognition intent supports Hindi/English answer dictation, with manual typing fallback. Transcripts populate a field only; the user must explicitly review and submit. No direct Google Sheets writes occur.

Build: from the android/ folder, using Android SDK 35, JDK 17 and Gradle 8.10.2: `gradle :app:assembleDebug`. The GitHub Actions workflow builds and uploads the debug APK artifact.

Known constraints:
- Existing v0.1.0 APK package name and signing certificate are unavailable; this APK may install separately and cannot be guaranteed as an in-place update.
- Google Identity Services may block embedded WebViews. Open /activity in Chrome for authenticated submissions until a production-approved OAuth integration is implemented.
- Debug APK is not release-signed. Authentication, speech, version migration and on-device tests are still required before production use.
- POST_NOTIFICATIONS is declared but not requested; native reminders are not yet implemented.

This test build uses package com.rinac.projectassistant.v2, allowing side-by-side installation with the original app. It is NOT an in-place update and does not migrate local data.
