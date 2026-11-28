# Milestone 11 — Read-only browser dashboard

After this PR passes CI, is merged and deployed, visit `https://ai-project-assistant-0u1f.onrender.com/ui`.

The dashboard presents project totals, stage breakdown, overdue actions, a filterable paginated project table, recent activity and PostgreSQL operations. It calls the existing four authenticated GET APIs. Project filtering covers only the records already loaded; **Load more** fetches additional pages. Activities and operations show the latest 20 records. The overdue list displays up to 30 items.

The API key is entered into the page and held only in JavaScript memory until **Clear session** or page closure; it is not stored in cookies, localStorage or sessionStorage. It is sent only to same-origin API endpoints in the X-API-Key header. Use only a trusted personal browser, not a shared computer. This is a minimal internal interface, **not** a multi-user login, RBAC, or production identity system. A single shared API key remains a security limitation.

The page is served with no-store, restrictive Content Security Policy, and no external JavaScript. Dynamic values use textContent rather than HTML injection. No write requests, approvals, schema changes or Sheets mutations are implemented.

Operator acceptance: confirm the latest Render commit is live, open /ui, enter the existing PROJECT_API_KEY, confirm all four data sections load, confirm filter/pagination work, and clear session. The existing `strict_production_acceptance.py` must still pass. Do not enter database credentials in the browser.
