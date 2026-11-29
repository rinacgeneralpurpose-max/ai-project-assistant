# Phase 5 — Natural-language project updates (implementation contract)

Status: STARTED. Work branch: `feature/phase5-natural-language-updates`.
This is a new phase after the accepted Phase 4 guided Submit an Update workflow.

## Goal
Let an authorized user describe a project update in one ordinary Hindi or English utterance, without requiring the speaker to use database field names, slash-formatted dates, or a fixed question sequence.

Example: "Sun Pharma, Project ID 1 की अगली मीटिंग 20 दिसंबर 2026 कर दो और क्लाइंट को revised offer भेजने का next action डालो."

## Required end-to-end behavior
1. A user-initiated microphone, native keyboard dictation, or plain text produces the same editable transcript.
2. Extract explicit Project ID; resolve against the read-only Project Master snapshot. Do **not** assume that a client name alone uniquely identifies a project. Show client/project metadata from the verified project row, not from a guess.
3. Identify proposed changes only for the existing allowlisted fields: Current Stage, Opportunity Status, Latest Update, Next Action, Next Due Date.
4. Normalize unambiguous Hindi/English calendar dates automatically to DD/MM/YYYY. Never silently interpret a range as one due date, or assume missing years, relative dates or multiple candidates without clarification.
5. Present the original transcript, extracted project ID, individual proposed changes, and current vs proposed values. Uncertain values stay editable; present a targeted clarification, never fabricate.
6. Require a signed-in `requester` Google subject and **explicit confirmation** before an idempotent POST to `/api/activity/requests` using the existing authenticated workflow.
7. A successful response shows the authoritative PostgreSQL submission ID and `pending_review` status; separate Google subject reviews it. No speech event or TTS callback submits a request.
8. Keep the activity queue, audit immutability, request/reviewer segregation, and no-retry-on-unknown-outcome guarantees.

## Engineering gates
- Existing Phase 4 wizard remains functional and usable as fallback.
- No new server write endpoint, elevated database privilege, API-key bypass, or client-side token persistence.
- `ACTIVITY_SHEETS_WRITE_ENABLED=false` remains unchanged. Approval does not itself modify Google Sheets.
- The first implementation should be deterministic and auditable; any future LLM extraction must have explicit cost controls, data-handling approval, and additional tests before activation.
- Voice playback is optional and must respect available language/voice capabilities. Standard web pages cannot programmatically start the phone's keyboard microphone.
- Add executable tests for Hindi/English mixed utterances, different word orders, repeated or missing project IDs, ambiguous/multiple/invalid dates, unsupported fields, malformed text, requester-gated submission, cancellation, retry/idempotency, no direct Sheet writes.
- Preserve all existing Python, Node and PostgreSQL CI checks.

## Delivery
Make one integrated Phase 5 pull request with implementation, automated tests, user documentation, and security review. Keep it unmerged until CI passes and the authenticated read-only acceptance is complete. Render deployment and live user validation are subsequent steps; the branch is not production.
