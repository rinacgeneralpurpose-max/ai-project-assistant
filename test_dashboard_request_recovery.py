"""Milestone 21: dashboard request timeout and session reset contracts."""
import unittest
from pathlib import Path
from app import app


class DashboardRecoveryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.script = Path("static/dashboard.js").read_text(encoding="utf-8")

    def test_all_api_requests_use_bounded_json_transport(self):
        for fragment in (
            "const REQUEST_TIMEOUT_MS = 15000;",
            "async function requestJson(path, token, options = {})",
            "const controller = new AbortController();",
            "setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS)",
            "signal: controller.signal",
            'contentType.toLowerCase().includes("application/json")',
            "clearTimeout(timeout);",
            "return {code: response.status, body: await response.json()};",
        ):
            with self.subTest(fragment=fragment):
                self.assertIn(fragment, self.script)

    def test_review_preview_and_approval_share_bounded_transport(self):
        self.assertIn('return requestJson(path, token, {method: "POST", payload});', self.script)
        self.assertIn('await reviewRequest("/api/updates/preview",', self.script)
        self.assertIn('await reviewRequest("/api/updates/review",', self.script)
        self.assertIn('await reviewRequest("/api/updates/validate-approval",', self.script)
        self.assertIn("code !== 200 || result.status", self.script)

    def test_reset_clears_filters_and_project_activity_pagination(self):
        reset = self.script.split("  function reset() {", 1)[1]
        self.assertIn('$("filter").value = "";', reset)
        self.assertIn("activityOffset = 0; activityTotal = 0;", reset)
        self.assertIn('$("detailStatus").textContent = "";', reset)
        self.assertIn("generation++;", reset)

    def test_readonly_boundary(self):
        for forbidden in ("innerHTML", "localStorage", "sessionStorage"):
            self.assertNotIn(forbidden, self.script)
        self.assertIs(app.test_client().get("/health").json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
