# Phase 4 voice input, dates, and submit diagnostics

This patch updates the Phase 4 guided workflow without granting any new
privileges or enabling Google Sheets writing.

## Date dictation

The **Next Due Date** value accepts ordinary English and Hindi dates embedded
in a sentence. Examples:

- `reschedule a meeting for 20 December 2026`
- `20 दिसंबर 2026` / `२० दिसम्बर २०२६`
- `twentieth December 2026`
- `December 20, 2026`

The client normalizes accepted dates to `DD/MM/YYYY` for the existing server
validator. The user reviews the normalized date before any submission.
Invalid dates, incomplete dates without a year, and phrases containing two
distinct dates are rejected rather than silently guessing. A range such as
`15-16 December 2026` is not a single due date and must be represented in
the activity notes or as a separate supported field in a later release.
This is deterministic parsing, not a general-purpose natural-language AI.

## Speech output and mobile input

Clicking **Start guided update** automatically attempts to speak the first
prompt. The subsequent wizard steps attempt to speak their prompts too.
This uses browser `speechSynthesis` and a known female-named voice matching
the selected Hindi/English language. If such a voice is unavailable, text
remains visible; the app cannot guarantee a female voice on every browser.

The **Phone keyboard / फ़ोन कीबोर्ड** button focuses the answer field in a
direct user gesture. The operating system may show the installed keyboard;
users can then tap the **keyboard's** microphone (for example, Gboard).
Ordinary web pages cannot invoke or force-start Android's keyboard voice typing
or a particular phone TTS engine. Browser microphone dictation remains a
separate, optional path.

## Submission troubleshooting and safety

The review button is available only after Google authentication returns
the `requester` role. Server failures show an actionable HTTP error:
authorization (401/403), invalid request (400), project/reference conflict
(409), unavailable workflow/database (503), or unexpected server failure.

Successful submission still requires explicit confirmation and returns a
durable PostgreSQL submission ID with `pending_review`. Browser recognition
must never submit, approval remains independent, and Google Sheets writes
remain disabled. Render deployment and live end-to-end testing are separate
from this code change.
