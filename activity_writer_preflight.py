"""Secret-safe read-only canary preflight for Google Sheets writer activation.

No spreadsheet mutations are performed. This does NOT prove that the writer
has edit rights; actual write capability must be exercised only after explicit
authorization against an approved test project.
"""
import json
import os
import sys

from activity_write_security import safe_status


def assess(*, writer_factory=None):
    checks = safe_status()
    checks.update({"separate_writer_identity_and_read_access": False,
                   "sheet_headers": False, "canary_project_ids_unique": False})
    try:
        if not all((checks["project_allowlist"],
                    checks["target_match"],
                    checks["dedicated_writer_configured"])):
            return {"status": "fail", "checks": checks,
                    "external_writes_performed": False}
        if writer_factory is None:
            from activity_sheets import ActivitySheetWriter
            writer_factory = ActivitySheetWriter
        # Real session uses a separately identified service account.
        writer = writer_factory()
        result = writer.preflight()
        checks["separate_writer_identity_and_read_access"] = bool(
            result.get("writer_read_access"))
        checks["sheet_headers"] = bool(result.get("tab_schema"))
        checks["canary_project_ids_unique"] = bool(result.get("canary_ids_valid"))
    except Exception:
        # Never print credentials, spreadsheet IDs, raw HTTP errors or data.
        pass
    required = ("project_allowlist", "target_match",
                "dedicated_writer_configured",
                "separate_writer_identity_and_read_access",
                "sheet_headers", "canary_project_ids_unique")
    return {"status": "pass" if all(checks[key] for key in required) else "fail",
            "checks": checks, "external_writes_performed": False}


def main():
    result = assess()
    print(json.dumps(result, sort_keys=True))
    return 0 if result["status"] == "pass" else 1


if __name__ == "__main__":
    sys.exit(main())
