# Activity workflow onboarding and browser dictation

The controlled activity interface can be deployed while the workflow remains disabled. This is intentional: **deployment does not grant write access**. The old page hid Google Sign-In until the whole workflow was enabled, which also prevented administrators from obtaining their verified Google account identifiers to provision the allowlists.

This fix exposes a **verified identity enrollment mode** without enabling the workflow, and makes dictation errors diagnostic rather than generic.

## Activate Google Sign-In safely

1. In Google Cloud Console, configure the Google Auth Platform OAuth consent screen and any required test users. Create an OAuth **Web application** client ID under **Clients** (or APIs & Services → Credentials).
2. Under **Authorized JavaScript origins**, add exactly:
   `https://ai-project-assistant-0u1f.onrender.com`
   Do not append `/activity`. This application uses the browser Google Identity Services ID-token callback, not an OAuth redirect callback.
3. In the existing Render **ai-project-assistant** web service, add:
   `ACTIVITY_GOOGLE_CLIENT_ID=<public OAuth web-client ID>`.
   This client ID is not a secret, but it must be correct. Save and deploy.
4. Visit `/activity`. The **Sign in with Google** button now appears even if `ACTIVITY_WORKFLOW_ENABLED=false`. Sign in with each intended user account.
5. The app verifies each ID token server-side and displays **that signed-in user's own Google subject (`sub`)**. Copy the subject privately into the appropriate comma-separated Render allowlist:
   `ACTIVITY_REQUESTER_SUBJECTS`, `ACTIVITY_REVIEWER_SUBJECTS`, `ACTIVITY_APPLIER_SUBJECTS` or `ACTIVITY_RECOVERY_SUBJECTS`. Do not use email addresses in these subject allowlists. A requester cannot independently approve or apply their own request.
6. Provision the reviewed activity PostgreSQL schema and dedicated least-privilege `ai_activity_runtime` login as detailed in `docs/activity-workflow-end-to-end.md`. Configure **ACTIVITY_DATABASE_URL** with the runtime account's private connection URL, not the database owner's connection.
7. With `ACTIVITY_GOOGLE_CLIENT_ID`, `ACTIVITY_DATABASE_URL`, and requester/reviewer allowlists set, configure:
   - `ACTIVITY_WORKFLOW_ENABLED=true`
   - `ACTIVITY_SHEETS_WRITE_ENABLED=false`

This enables activity submissions and independent reviews but **does not enable Google Sheets writes**. Run `py .\activity_readiness.py` with the private dedicated runtime PostgreSQL URL before testing authenticated operations.

### Identity enrollment security

`GET /api/activity/identity` requires a valid Google-signed ID token as a Bearer header and returns only the verified **caller's own** Google subject. It does not query PostgreSQL, return any project data, accept arbitrary user identity claims or grant roles. The old privileged `/api/activity/me` and mutation endpoints still require the workflow switch, runtime database and verified allowlists.

`/api/activity/config` exposes only non-secret readiness booleans and the public Google OAuth client ID. It never exposes database URLs, credentials, allowlist subject values or tokens.

## Dictation troubleshooting — Brave and Windows

Browser speech recognition is not guaranteed to be supported by Brave. The new status displays the underlying reason:

- **network / service-not-allowed**: the browser's speech provider was unreachable or blocked. Try Chrome or Edge, or Windows + H.
- **not-allowed**: permit the site to access the microphone in the browser address-bar site settings; also enable microphone access under Windows Settings → Privacy & security → Microphone.
- **audio-capture**: verify Windows microphone input device and sound permissions.
- **no-speech**: speak clearly or try a different microphone.
- **language-not-supported**: switch the speech language between English (India) and Hindi (India).
- **unavailable**: this browser has no usable SpeechRecognition API; use Windows voice typing.

For a browser-independent Windows workaround, click **Activity notes / voice transcript** and press **Windows + H** to dictate into the text field. Verify the resulting text before submitting. No raw audio is uploaded to this Flask application; browser voice recognition or Windows voice typing may rely on third-party cloud services.

## CI and deployment

Both the Python API test suite and Node browser-interaction tests run in the existing Python Automated Tests job; the separate PostgreSQL and authenticated-contract workflows must also pass before merge.

Deploy only the reviewed merge commit. The server's activity-write configuration remains disabled. No database migrations or environment changes are made automatically by this PR.
