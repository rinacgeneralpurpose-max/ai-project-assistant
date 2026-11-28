"""Milestone 17 browser pagination and retry regression contracts."""
import unittest
from pathlib import Path
from app import app


class DashboardPaginationConsistencyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.js = Path("static/dashboard.js").read_text(encoding="utf-8")

    def test_project_pagination_is_serialized_and_offset_based(self):
        for fragment in (
            "if (projectPageLoading) return;",
            "projectPageLoading = true;",
            "const offset = nextOffset, loadId = ++projectLoadGeneration;",
            'get("/api/projects?limit=50&offset=" + offset, token)',
            "offset !== nextOffset",
            "offset + data.projects.length",
            "const seen = new Set(",
            "projectPageLoading = false;",
        ):
            with self.subTest(fragment=fragment):
                self.assertIn(fragment, self.js)

    def test_activity_pagination_is_serialized_and_retryable(self):
        for fragment in (
            "activityOffset >= activityTotal || activityPageLoading",
            "activityPageLoading = true;",
            "offset = activityOffset;",
            "offset !== activityOffset",
            "activityPageLoading = false;",
            "Retry using Load more activities.",
        ):
            with self.subTest(fragment=fragment):
                self.assertIn(fragment, self.js)

    def test_operation_refresh_disregards_stale_results(self):
        self.assertIn("operationsRefreshGeneration++", self.js)
        self.assertIn("refresh === operationsRefreshGeneration", self.js)
        self.assertIn("Operations unavailable; refresh to retry.", self.js)

    def test_read_only_security_contract(self):
        self.assertNotIn("innerHTML", self.js)
        self.assertNotIn("localStorage", self.js)
        self.assertNotIn("sessionStorage", self.js)
        response = app.test_client().get("/health")
        self.assertEqual(response.status_code, 200)
        self.assertIs(response.json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
