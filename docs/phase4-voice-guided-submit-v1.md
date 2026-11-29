# Phase 4 — First working version: bilingual guided “Submit an Update”

## Included

This release adds a **guided conversational submit workflow** inside the existing authenticated Activity Management page. It deliberately reuses the working Google OAuth requester role, PostgreSQL submission API, idempotency/independent-review queue, and existing security controls. No new database, credentials, API keys, LLM usage, or Google Sheets write permissions are required.

Open:
- `https://ai-project-assistant-0u1f.onrender.com/ui` → **Voice Assistant — Submit Update**
- Or `https://ai-project-assistant-0u1f.onrender.com/activity#guidedAssistant`

The assistant asks one question at a time in Hindi (default) or English:
1. Exact **Project ID**
2. **Activity notes** (full meeting/follow-up explanation)
3. Which of the five permitted Project Master fields to propose updating
4. The proposed value, with strict date validation for due dates
5. **Summary and explicit confirmation**; add or edit more fields if needed
6. Only upon click and confirmation: `POST /api/activity/requests`, using the current authenticated requester and a stable idempotency key

After successful submission the record is **pending_review** in PostgreSQL, visible in Activity Queue and subject to independent approval. Google Sheets remains unchanged. The voice assistant never calls the `/apply` or `/reconcile` endpoints.

## Voice and gender

- Prompt text is written with consistent Hindi feminine first-person grammar (e.g., “मैं ... करूँगी”).
- Press **Speak assistant reply** to hear a prompt. Speech playback occurs **only** when the browser reports a known female-named voice in the chosen language (examples: Microsoft Swara). Where none is identified, the assistant stays **text-only** rather than claiming that an arbitrary voice is female.
- **Microphone** uses browser-provided SpeechRecognition after explicit consent. It **only fills** the answer field and never advances a step or submits.
- Brave may not be able to reach speech recognition; Chrome or Edge often works better. Typed answers, Windows + H voice typing, and the guided conversation work without browser SpeechRecognition.
- The browser may send audio to its voice service. This application does **not** record or upload raw audio.
- This v1 is a **rule-based guided voice workflow**, not a free-form, multi-turn generative LLM; no AI model/API billing is introduced. Future natural-language extraction can be added only after requirements and cost controls are approved.

## Production safety

- No client-side localStorage, browser session persistence, service keys, or additional credentials.
- The existing server independently verifies Google ID tokens, requester allowlist, field constraints, Project ID existence and durable PostgreSQL idempotency.
- Unauthorized users may inspect the guided interface but cannot submit.
- Users must explicitly confirm before the POST; speech never constitutes approval.
- A network timeout retains the same UUID for safe retry. On success the submit button is disabled until a new guided draft is started.
- Signing out clears guided notes and the summary. No external writes are enabled.
- `ACTIVITY_SHEETS_WRITE_ENABLED` must remain `false`.

## Acceptance gate

The existing Python Automated Tests workflow now runs `tests/guided_update.test.cjs` via `node --test tests/*.test.cjs`. Tests cover Hindi prompts, confirmation, requester role, multiple fields, date validation, idempotent retry, reset on sign-out, microphone fallback and selected female-name text-to-speech voice. PostgreSQL Integration Tests and Authenticated Read-Only Acceptance must remain green.

After PR merge and Render deploy:
1. Visit `/activity#guidedAssistant` and sign in with a verified requester.
2. Start in Hindi, type or dictate one noncritical update for an existing Project ID.
3. Add a second proposed field, review all values and click **Submit for independent review**.
4. Verify a single `pending_review` activity in the queue; confirm no Google Sheet change.
5. Sign in with an independent reviewer and approve through the existing queue.
6. Test Sign out / clear session, typed fallback in Brave and optional spoken reply where a female voice is installed.

**Phase boundary:** This release implements the first guided conversational submission path. It does not claim full intelligent free-form voice conversation, autonomous project identification, or hands-free write approval. Those are separate capabilities.
