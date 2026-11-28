# Milestone 12 — Project detail drilldown

The read-only dashboard now allows selecting a Project ID in the loaded Projects table. The selected project panel shows all fields from the existing Project Master row and fetches the project's recent activity history and PostgreSQL operations through the existing authenticated GET endpoints.

The UI limits each project-specific history to 50 records and labels that limit. This is a read-only operational view, not a full audit export. A project must first appear in a loaded Projects page to be selected. No new API endpoint or database permission is required.

Project IDs are URL-encoded. All displayed values are inserted with textContent, not HTML. The API key remains in memory and is never placed in URLs. Clearing the session or closing details invalidates outstanding detail requests, preventing stale responses from reopening the view.

After CI, merge and deployment, open /ui, enter PROJECT_API_KEY, load data, select a Project ID, verify matching activities and operations, close details and clear session. All writes remain disabled.
