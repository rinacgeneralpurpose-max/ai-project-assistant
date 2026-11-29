"""Additive Phase 4 daily updates schema. Never run as part of app startup."""
import argparse
import os
import sys

DDL = """
CREATE TABLE IF NOT EXISTS daily_project_updates (
  update_id UUID PRIMARY KEY,
  idempotency_key UUID NOT NULL,
  actor_sub TEXT NOT NULL CHECK (length(actor_sub) BETWEEN 1 AND 200),
  project_id TEXT NOT NULL CHECK (length(project_id) BETWEEN 1 AND 100),
  update_text TEXT NOT NULL CHECK (length(update_text) BETWEEN 1 AND 4000),
  next_action TEXT CHECK (next_action IS NULL OR length(next_action) <= 1000),
  next_action_date DATE,
  concerned_person TEXT CHECK (concerned_person IS NULL OR length(concerned_person) <= 200),
  source_language TEXT NOT NULL CHECK (source_language IN ('hi-IN','en-IN')),
  payload_hash CHAR(64) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE(actor_sub, idempotency_key)
);
CREATE INDEX IF NOT EXISTS daily_project_updates_recent
  ON daily_project_updates(actor_sub, created_at DESC, update_id DESC);
"""

def apply_schema(dsn, *, confirmed=False, connect=None):
    if not confirmed:
        raise ValueError("Explicit --apply-reviewed-schema required")
    if not dsn:
        raise ValueError("ACTIVITY_MIGRATION_DATABASE_URL required")
    if connect is None:
        import psycopg
        connect = psycopg.connect
    with connect(dsn, connect_timeout=5) as conn:
        with conn.transaction():
            with conn.cursor() as cur:
                cur.execute("SELECT pg_advisory_xact_lock(824617034)")
                cur.execute("SELECT current_schema()")
                if cur.fetchone()[0] != "public":
                    raise RuntimeError("Expected public schema")
                cur.execute(DDL)
    return {"status": "ready", "table": "daily_project_updates"}

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply-reviewed-schema", action="store_true")
    args = parser.parse_args(argv)
    try:
        print(apply_schema(os.environ.get("ACTIVITY_MIGRATION_DATABASE_URL"),
                           confirmed=args.apply_reviewed_schema))
        return 0
    except Exception:
        print("Daily-update schema migration failed; details withheld to protect secrets.",
              file=sys.stderr)
        return 1

if __name__ == "__main__":
    sys.exit(main())
