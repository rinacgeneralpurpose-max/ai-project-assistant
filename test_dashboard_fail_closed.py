"""Milestone 19: fail-closed dashboard API contract regression tests."""
import unittest
from pathlib import Path
from app import app


class DashboardFailClosedTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.js = Path("static/dashboard.js").read_text(encoding="utf-8")

    def test_initial_load_validates_each_response_before_success(self):
        for snippet in (
            "function validDashboard(d)",
            "function validActivities(d)",
            "function validOperations(d)",
            'results[1].status === "fulfilled" && validDashboard(results[1].value)',
            'results[2].status === "fulfilled" && validActivities(results[2].value)',
            'results[3].status === "fulfilled" && validOperations(results[3].value)',
            '.filter((_, i) => !valid[i])',
            "Unavailable or invalid:",
        ):
            with self.subTest(snippet=snippet):
                self.assertIn(snippet, self.js)

    def test_operations_are_never_rendered_without_readonly_flag(self):
        self.assertIn("d.writes_enabled === false", self.js)
        self.assertIn('typeof x.operation_id === "string"', self.js)
        self.assertIn('throw new Error("Invalid operation listing")', self.js)

    def test_pagination_rejects_bad_rows_and_inconsistent_empty_pages(self):
        self.assertIn('data.projects.some(p => !p || typeof p !== "object"', self.js)
        self.assertIn('(data.projects.length === 0 && offset < data.total)', self.js)
        self.assertIn('data.total < offset', self.js)
        self.assertNotIn('if (!data.projects.length) nextOffset = projectTotal;', self.js)

    def test_blank_project_ids_cannot_open_details(self):
        self.assertIn('if (i === 0 && String(p[f] ?? "").trim())', self.js)

    def test_no_credential_persistence_or_writes(self):
        for forbidden in ("localStorage", "sessionStorage", "innerHTML"):
            self.assertNotIn(forbidden, self.js)
        self.assertIs(app.test_client().get("/health").json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
