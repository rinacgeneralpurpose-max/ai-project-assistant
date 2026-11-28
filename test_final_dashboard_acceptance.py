"""Offline acceptance tests: never contact live Render or print private data."""
import io
import json
import unittest
from urllib.error import HTTPError

from final_dashboard_acceptance import assess_dashboard


class Response:
    def __init__(self, data, *, mime="application/json", csp="", cache="no-store"):
        self.status = 200
        self.headers = {
            "Content-Type": mime,
            "Content-Security-Policy": csp,
            "Cache-Control": cache,
        }
        self.body = io.BytesIO(data if isinstance(data, bytes)
                               else json.dumps(data).encode())

    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False

    def read(self, size=-1):
        return self.body.read(size)


class FinalDashboardAcceptanceTests(unittest.TestCase):
    def setUp(self):
        self.requests = []

    def opener(self, request, timeout):
        self.requests.append((request.full_url, request.get_header("X-api-key")))
        self.assertIn(timeout, (20, 30))
        path = request.full_url
        key = request.get_header("X-api-key")
        if "/api/projects" in path and key is None:
            raise HTTPError(path, 401, "Unauthorized", {}, io.BytesIO(b""))
        if "/health" in path:
            return Response({"status": "ok", "writes_enabled": False})
        if "/ui" in path:
            return Response(
                b'<script src="/static/dashboard_helpers.js" defer></script>'
                b'<script src="/static/dashboard.js" defer></script>',
                mime="text/html; charset=utf-8",
                csp="default-src 'none'; connect-src 'self'")
        if "dashboard_helpers.js" in path:
            return Response(b"DashboardHelpers", mime="text/javascript")
        if "dashboard.js" in path:
            return Response(b"requestJson", mime="text/javascript")
        raise AssertionError("Unexpected URL: " + path)

    def verify(self, **kwargs):
        self.assertEqual(kwargs["key"], "private-key")
        return {"checks": {"projects": "pass", "dashboard": "pass",
                           "activities": "pass", "operations": "pass"},
                "writes_enabled": False}

    def test_complete_phase_can_pass_without_exposing_secrets(self):
        result = assess_dashboard(key="private-key", opener=self.opener,
                                  verify=self.verify)
        self.assertEqual(result["status"], "pass")
        self.assertEqual(len(result["checks"]), 6)
        self.assertNotIn("private-key", json.dumps(result))
        self.assertTrue(all(not key for _, key in self.requests))

    def test_unconfigured_database_fails_final_gate(self):
        def incomplete(**kwargs):
            result = self.verify(**kwargs)
            result["checks"]["operations"] = "not_configured"
            return result
        result = assess_dashboard(key="private-key", opener=self.opener,
                                  verify=incomplete)
        self.assertEqual(result["status"], "fail")
        self.assertFalse(result["checks"]["readonly_apis"])

    def test_missing_api_key_fails_without_network(self):
        result = assess_dashboard(key="", opener=self.opener, verify=self.verify)
        self.assertEqual(result["status"], "fail")
        self.assertEqual(self.requests, [])

    def test_untrusted_http_origin_fails_without_network(self):
        result = assess_dashboard(key="private-key", origin="http://example.org",
                                  opener=self.opener, verify=self.verify)
        self.assertEqual(result["status"], "fail")
        self.assertEqual(self.requests, [])

    def test_public_endpoint_exposing_data_fails(self):
        def exposed(request, timeout):
            if "/api/projects" in request.full_url:
                return Response({"projects": [{"Client": "secret"}]})
            return self.opener(request, timeout)
        result = assess_dashboard(key="private-key", opener=exposed, verify=self.verify)
        self.assertFalse(result["checks"]["unauthorized_denied"])
        self.assertEqual(result["status"], "fail")

    def test_ui_missing_security_headers_fails(self):
        def no_csp(request, timeout):
            if request.full_url.endswith("/ui"):
                return Response(b'<script src="/static/dashboard_helpers.js"></script>'
                    b'<script src="/static/dashboard.js"></script>',
                    mime="text/html", csp="")
            return self.opener(request, timeout)
        result = assess_dashboard(key="private-key", opener=no_csp, verify=self.verify)
        self.assertFalse(result["checks"]["ui_security"])


if __name__ == "__main__":
    unittest.main()
