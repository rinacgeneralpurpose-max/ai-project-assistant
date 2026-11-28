"""Opt-in additive migration for the activity workflow; never runs during app startup.

Apply with a separately managed migration/admin role on a reviewed database.
The runtime role must be granted only the activity tables and no existing operation tables.
"""
import argparse
import os
import sys

ACTIVITY_DDL = """
CREATE TABLE IF NOT EXISTS activity_submissions (
    submission_id UUID PRIMARY KEY,
    project_id TEXT NOT NULL CHECK (length(project_id) BETWEEN 1 AND 100),
    requester_sub TEXT NOT NULL CHECK (length(requester_sub) BETWEEN 1 AND 200),
    idempotency_key UUID NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    transcript TEXT NOT NULL CHECK (length(transcript) BETWEEN 1 AND 4000),
    changes JSONB NOT NULL,
    expected_values JSONB NOT NULL,
    status TEXT NOT NULL CHECK (status IN (
      'pending_review','approved','rejected','conflict',
      'applying','applied','reconciliation_required')),
    reviewer_sub TEXT,
    reviewer_note TEXT,
    applier_sub TEXT,
    reviewed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (requester_sub, idempotency_key)
);
CREATE UNIQUE INDEX IF NOT EXISTS activity_one_inflight_per_project
    ON activity_submissions(project_id)
    WHERE status IN ('applying','reconciliation_required');
CREATE INDEX IF NOT EXISTS activity_submissions_created
    ON activity_submissions(created_at DESC, submission_id DESC);
CREATE INDEX IF NOT EXISTS activity_submissions_project
    ON activity_submissions(project_id, created_at DESC);

CREATE TABLE IF NOT EXISTS activity_submission_events (
    event_id UUID PRIMARY KEY,
    submission_id UUID NOT NULL REFERENCES activity_submissions(submission_id),
    action TEXT NOT NULL CHECK (action IN (
      'submitted','approved','rejected','conflict','applying',
      'applied','reconciliation_required','recovered_applied')),
    actor_sub TEXT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    detail_json JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX IF NOT EXISTS activity_events_by_submission
    ON activity_submission_events(submission_id, occurred_at, event_id);

CREATE OR REPLACE FUNCTION forbid_activity_event_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'activity events are immutable';
END;
$$;
DROP TRIGGER IF EXISTS activity_events_immutable ON activity_submission_events;
CREATE TRIGGER activity_events_immutable
    BEFORE UPDATE OR DELETE ON activity_submission_events
    FOR EACH ROW EXECUTE FUNCTION forbid_activity_event_mutation();

CREATE OR REPLACE FUNCTION enforce_activity_state_transition()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.project_id IS DISTINCT FROM OLD.project_id
    OR NEW.requester_sub IS DISTINCT FROM OLD.requester_sub
    OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
    OR NEW.payload_hash IS DISTINCT FROM OLD.payload_hash
    OR NEW.transcript IS DISTINCT FROM OLD.transcript
    OR NEW.changes IS DISTINCT FROM OLD.changes
    OR NEW.expected_values IS DISTINCT FROM OLD.expected_values
    OR NEW.created_at IS DISTINCT FROM OLD.created_at
    OR NEW.submission_id IS DISTINCT FROM OLD.submission_id THEN
    RAISE EXCEPTION 'submitted activity content is immutable';
  END IF;
  IF NOT (
    (OLD.status='pending_review' AND NEW.status IN ('approved','rejected','conflict'))
    OR (OLD.status='approved' AND NEW.status IN ('applying','conflict'))
    OR (OLD.status='applying' AND NEW.status IN ('applied','reconciliation_required'))
    OR (OLD.status='reconciliation_required' AND NEW.status='applied')
  ) THEN
    RAISE EXCEPTION 'invalid activity transition from % to %', OLD.status, NEW.status;
  END IF;
  RETURN NEW;
END;
$$;
DROP TRIGGER IF EXISTS activity_state_guard ON activity_submissions;
CREATE TRIGGER activity_state_guard
    BEFORE UPDATE ON activity_submissions
    FOR EACH ROW EXECUTE FUNCTION enforce_activity_state_transition();
"""

TABLES = ("activity_submissions", "activity_submission_events")


def apply_activity_schema(dsn, *, confirmed=False, connect=None):
    if not confirmed:
        raise ValueError("Explicit --apply-reviewed-schema required")
    if not isinstance(dsn, str) or not dsn:
        raise ValueError("ACTIVITY_MIGRATION_DATABASE_URL required")
    if connect is None:
        import psycopg
        connect = psycopg.connect
    with connect(dsn, connect_timeout=5) as conn:
        with conn.transaction():
            with conn.cursor() as cur:
                cur.execute("SELECT pg_advisory_xact_lock(824617033)")
                cur.execute("SELECT current_schema()")
                if cur.fetchone()[0] != "public":
                    raise RuntimeError("Expected public schema")
                cur.execute(ACTIVITY_DDL)
                cur.execute("""SELECT count(*) FROM information_schema.tables
                               WHERE table_schema='public' AND table_name=ANY(%s)""",
                            (list(TABLES),))
                if cur.fetchone()[0] != len(TABLES):
                    raise RuntimeError("Incomplete activity schema")
    return {"status": "ready", "tables": len(TABLES), "sheets_writes_enabled": False}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply-reviewed-schema", action="store_true")
    args = parser.parse_args(argv)
    try:
        result = apply_activity_schema(os.environ.get("ACTIVITY_MIGRATION_DATABASE_URL"),
                                      confirmed=args.apply_reviewed_schema)
        print("Activity schema prepared: %d tables. External writes remain disabled."
              % result["tables"])
        return 0
    except Exception:
        print("Activity schema migration failed or was refused (secrets not displayed).",
              file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
