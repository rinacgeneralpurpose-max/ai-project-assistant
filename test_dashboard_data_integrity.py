"""Milestone 18: client-side read-only response integrity checks."""
import unittest
from pathlib import Path
from app import app


class DashboardDataIntegrityTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.script = Path("static/dashboard.js").read_text(encoding="utf-8")

    def test_project_page_request_is_generation_bound(self):
        for fragment in (
            "let projectLoadGeneration = 0;",
            "loadId = ++projectLoadGeneration",
            "gen !== generation || loadId !== projectLoadGeneration",
            "projectLoadGeneration++;",
            'String(item["Project ID"] ?? "").trim()',
            "if (!id || !seen.has(id))",
        ):
            with self.subTest(fragment=fragment):
                self.assertIn(fragment, self.script)

    def test_selected_project_rejects_cross_project_operations(self):
        self.assertIn("items.some(item => String(item.project_id) !== id)", self.script)
        self.assertIn("Invalid operation response. No operations displayed.", self.script)

    def test_initial_activity_response_validated(self):
        self.assertIn("Invalid activity response. No history displayed.", self.script)
        self.assertIn("Number.isSafeInteger(data.total)", self.script)
        self.assertIn("data.activities.length > 50", self.script)

    def test_operation_refresh_rejects_malformed_lists(self):
        self.assertIn('throw new Error("Invalid operation listing")', self.script)
        self.assertIn("data.operations.length > 20", self.script)
        self.assertIn("Array.isArray(results[3].value.operations)", self.script)

    def test_write_boundary_unchanged(self):
        self.assertNotIn("innerHTML", self.script)
        self.assertNotIn("localStorage", self.script)
        self.assertNotIn("sessionStorage", self.script)
        response = app.test_client().get("/health")
        self.assertEqual(response.status_code, 200)
        self.assertIs(response.json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
