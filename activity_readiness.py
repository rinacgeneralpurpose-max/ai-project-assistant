"""Read-only privilege, schema and configuration preflight for the controlled workflow.

Prints boolean diagnostics only; never prints role names, URLs or credentials.
"""
import json
import os
import sys


def assess(*, dsn=None, connect=None):
    checks = {"dedicated_db": False, "activity_tables": False,
              "activity_permissions": False, "no_legacy_mutation": False,
              "audit_immutability": False}
    configured = os.environ.get("ACTIVITY_WORKFLOW_ENABLED", "").lower() == "true"
    sheet_writes = os.environ.get("ACTIVITY_SHEETS_WRITE_ENABLED", "").lower() == "true"
    dsn = dsn or os.environ.get("ACTIVITY_DATABASE_URL")
    if not dsn:
        return {"status": "not_configured", "checks": checks,
                "workflow_enabled": configured, "sheets_writes_enabled": sheet_writes}
    if connect is None:
        import psycopg
        connect = psycopg.connect
    try:
        with connect(dsn, connect_timeout=5) as conn:
            with conn.cursor() as cur:
                cur.execute("SET TRANSACTION READ ONLY")
                cur.execute("SELECT current_schema()")
                checks["dedicated_db"] = cur.fetchone()[0] == "public"
                cur.execute("""SELECT count(*) FROM information_schema.tables
                               WHERE table_schema='public'
                                 AND table_name IN ('activity_submissions',
                                                    'activity_submission_events')""")
                checks["activity_tables"] = cur.fetchone()[0] == 2
                if checks["activity_tables"]:
                    cur.execute("""SELECT
                         has_table_privilege(current_user,'public.activity_submissions','SELECT'),
                         has_table_privilege(current_user,'public.activity_submissions','INSERT'),
                         has_column_privilege(current_user,'public.activity_submissions','status','UPDATE'),
                         has_table_privilege(current_user,'public.activity_submission_events','SELECT'),
                         has_table_privilege(current_user,'public.activity_submission_events','INSERT'),
                         has_table_privilege(current_user,'public.activity_submissions','DELETE'),
                         has_table_privilege(current_user,'public.activity_submission_events','DELETE')""")
                    r = cur.fetchone()
                    checks["activity_permissions"] = all(r[:5]) and not any(r[5:])
                    cur.execute("""SELECT count(*) FROM pg_trigger t
                                   JOIN pg_class c ON c.oid=t.tgrelid
                                   JOIN pg_namespace n ON n.oid=c.relnamespace
                                   WHERE n.nspname='public'
                                     AND t.tgname IN ('activity_state_guard',
                                                      'activity_events_immutable')
                                     AND NOT t.tgisinternal""")
                    checks["audit_immutability"] = cur.fetchone()[0] == 2
                cur.execute("""SELECT count(*) FROM information_schema.tables
                               WHERE table_schema='public'
                                 AND table_name='sheet_operations'""")
                if cur.fetchone()[0] == 1:
                    cur.execute("""SELECT
                        has_table_privilege(current_user,'public.sheet_operations','INSERT'),
                        has_table_privilege(current_user,'public.sheet_operations','UPDATE'),
                        has_table_privilege(current_user,'public.sheet_operations','DELETE')""")
                    checks["no_legacy_mutation"] = not any(cur.fetchone())
                else:
                    checks["no_legacy_mutation"] = True
    except Exception:
        return {"status": "fail", "checks": checks,
                "workflow_enabled": configured, "sheets_writes_enabled": sheet_writes}
    return {"status": "pass" if all(checks.values()) else "fail",
            "checks": checks, "workflow_enabled": configured,
            "sheets_writes_enabled": sheet_writes}


if __name__ == "__main__":
    report = assess()
    print(json.dumps(report, sort_keys=True))
    sys.exit(0 if report["status"] == "pass" else 1)
