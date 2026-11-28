# Strict production read-only acceptance

The existing `live_readonly_acceptance.py` intentionally permits `operations=not_configured` for initial rollout. That is no longer sufficient once the PostgreSQL service is configured. Use `strict_production_acceptance.py` as the final operator gate.

Prerequisites: the database-owner password previously disclosed must be rotated; the Render web service must have `READONLY_DATABASE_URL` set to the dedicated `ai_assistant_readonly` user; all four tables must have SELECT and no mutation grants; the web service must be live on the intended commit. Do not use owner credentials in the web service.

On the operator's Windows PowerShell, privately load `PROJECT_API_KEY` and run:

```powershell
py strict_production_acceptance.py
```

Require `status=pass`, `operations=pass`, and `writes_enabled=false`. The command performs GET requests only and prints no secrets or API response data. It does not verify actual database role membership in the deployed service: verify the Render environment variable was configured from the dedicated account, and periodically run the separate `postgres_readonly_readiness.py` against that role. No Google Sheets writes are enabled.
