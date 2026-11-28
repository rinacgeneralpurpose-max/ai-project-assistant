# Milestone 13 — Consolidated activity workspace and dashboard upgrades

This milestone combines related work in one deployment:

1. Project activity draft editor for the selected project, supporting notes/transcript and proposed stage, opportunity status, latest update, next action and due date.
2. The existing authenticated `POST /api/updates/preview` validates the draft against the current Project Master record and shows current/proposed values. **POST here is validation-only and never persists data.** No approval or submission button is provided.
3. Filter loaded projects by text, stage and owner.
4. Export **filtered, currently loaded** projects as a CSV file. Export is client-side; it does not export unloaded project pages. CSV formula-like values are escaped before download. This export includes project data, so handle the file as confidential.
5. Display due-today and upcoming action lists alongside overdue actions.
6. Paginate project-specific Activity History in batches of 50.

## Operator acceptance

After CI, merge and live deployment, open `/ui` and authenticate with `PROJECT_API_KEY`. Verify the stage/owner filters, export loaded CSV, open a Project ID, enter activity notes plus at least one proposed change, select **Validate draft (no save)**, and confirm the proposed/current comparison appears. Confirm the Google Sheet and activity count are unchanged after preview. Test **Load more activities** when a project has more than 50 activity records. Clear the session.

## Explicit boundaries

The Google Sheets credential retains read-only scope. PostgreSQL remains read-only. The draft is held in browser memory and transmitted to the existing preview endpoint; it is not persisted. No new write API, migration, database permission, service credential, or background job is introduced. The interface does not create an activity record. A later write milestone requires separate explicit approval and a production-safe authenticated, audited workflow.

Security: Do not paste database passwords into the dashboard. The API key is not stored in browser storage. Client-side CSV files contain potentially confidential project data. A shared API key is not multi-user identity or role-based authorization.
