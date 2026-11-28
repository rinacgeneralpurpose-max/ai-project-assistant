"""Final, credential-safe acceptance for the read-only dashboard phase.

No writes, project records, credentials, URLs, or HTTP response bodies are printed.
Run privately after the merged commit is live and PROJECT_API_KEY is set locally.
"""
import json
import os
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

from live_readonly_acceptance import ORIGIN, verify_live

REQUIRED_API_ROUTES = ("projects", "dashboard", "activities", "operations")
EXPECTED_SCRIPTS = ("/static/dashboard_helpers.js", "/static/dashboard.js")


def _get(origin, path, *, opener, expected_type):
    req = Request(origin + path, method="GET", headers={"Accept": expected_type})
    with opener(req, timeout=20) as response:
        if response.status != 200:
            return None, {}
        headers = response.headers
        if expected_type not in headers.get("Content-Type", "").lower():
            return None, {}
        return response.read(262144), headers


def assess_dashboard(*, key, origin=ORIGIN, opener=urlopen, verify=verify_live):
    checks = {name: False for name in
              ("readonly_apis", "health", "ui_security", "helper_asset",
               "dashboard_asset", "unauthorized_denied")}
    parsed = urlsplit(origin)
    if (parsed.scheme != "https" or not parsed.hostname or parsed.username
            or parsed.password or parsed.query or parsed.fragment
            or parsed.path not in ("", "/") or not isinstance(key, str) or not key):
        return {"status": "fail", "checks": checks, "writes_enabled": False}
    origin = origin.rstrip("/")
    try:
        report = verify(origin=origin, key=key, opener=opener)
        checks["readonly_apis"] = (
            report.get("writes_enabled") is False
            and all(report.get("checks", {}).get(name) == "pass"
                    for name in REQUIRED_API_ROUTES))
    except (HTTPError, URLError, OSError, ValueError, TypeError):
        pass

    try:
        raw, _ = _get(origin, "/health", opener=opener,
                      expected_type="application/json")
        health = json.loads(raw) if raw is not None else {}
        checks["health"] = (health.get("status") == "ok"
                            and health.get("writes_enabled") is False)
    except (HTTPError, URLError, OSError, ValueError, TypeError):
        pass

    try:
        raw, headers = _get(origin, "/ui", opener=opener,
                            expected_type="text/html")
        html = raw.decode("utf-8") if raw is not None else ""
        csp = headers.get("Content-Security-Policy", "")
        positions = [html.find('src="' + src + '"') for src in EXPECTED_SCRIPTS]
        checks["ui_security"] = (bool(html)
            and all(position >= 0 for position in positions)
            and positions == sorted(positions)
            and "no-store" in headers.get("Cache-Control", "").lower()
            and "default-src 'none'" in csp
            and "connect-src 'self'" in csp)
    except (HTTPError, URLError, OSError, ValueError, TypeError, UnicodeDecodeError):
        pass

    for path, check, marker in [
        ("/static/dashboard_helpers.js", "helper_asset", b"DashboardHelpers"),
        ("/static/dashboard.js", "dashboard_asset", b"requestJson")
    ]:
        try:
            raw, _ = _get(origin, path, opener=opener,
                          expected_type="javascript")
            checks[check] = bool(raw and marker in raw)
        except (HTTPError, URLError, OSError, ValueError, TypeError):
            pass

    # A request lacking the API key must be denied. No project data is examined.
    req = Request(origin + "/api/projects?limit=1", method="GET")
    try:
        with opener(req, timeout=20) as response:
            checks["unauthorized_denied"] = response.status == 401
    except HTTPError as exc:
        checks["unauthorized_denied"] = exc.code == 401
        exc.close()
    except (URLError, OSError, ValueError, TypeError):
        pass

    return {"status": "pass" if all(checks.values()) else "fail",
            "checks": checks, "writes_enabled": False}


if __name__ == "__main__":
    result = assess_dashboard(key=os.environ.get("PROJECT_API_KEY"))
    print(json.dumps(result, sort_keys=True))
    sys.exit(0 if result["status"] == "pass" else 1)
