"""Strict production acceptance: all read-only APIs, including PostgreSQL, required.

No mutations, secrets, URLs, project data or response bodies are printed.
"""
import json
import os
import sys

from live_readonly_acceptance import verify_live


def assess_strict(*, key=None, verify=verify_live):
    if not key:
        return {"status": "fail", "reason": "PROJECT_API_KEY_missing",
                "writes_enabled": False}
    report = verify(key=key)
    checks = report.get("checks", {})
    required = ("projects", "dashboard", "activities", "operations")
    passed = (report.get("writes_enabled") is False
              and all(checks.get(name) == "pass" for name in required))
    return {"status": "pass" if passed else "fail",
            "checks": {name: checks.get(name, "missing") for name in required},
            "writes_enabled": False}


if __name__ == "__main__":
    report = assess_strict(key=os.environ.get("PROJECT_API_KEY"))
    print(json.dumps(report, sort_keys=True))
    sys.exit(0 if report["status"] == "pass" else 1)
