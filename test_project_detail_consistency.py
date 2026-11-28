"""Milestone 20 project-detail isolation and audit response contracts."""
import unittest
from pathlib import Path
from app import app


class ProjectDetailConsistencyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.js = Path("static/dashboard.js").read_text(encoding="utf-8")

    def test_selected_project_activity_pages_enforce_identity(self):
        for snippet in (
            "function validProjectActivities(d, id, limit, offset)",
            'String(x["Project ID"] ?? "").trim() === id',
            "data.total >= offset + d.activities.length" if False else
            "d.total >= offset + d.activities.length",
            "validProjectActivities(data, id, 50, 0)",
            "validProjectActivities(data, selectedProjectId, 50, offset)",
        ):
            with self.subTest(snippet=snippet):
                self.assertIn(snippet, self.js)

    def test_project_operation_list_requires_readonly_and_identity(self):
        for snippet in (
            "function validProjectOperations(d, id)",
            "d.writes_enabled === false",
            "String(x.project_id) === id",
            "validProjectOperations(data, id)",
        ):
            with self.subTest(snippet=snippet):
                self.assertIn(snippet, self.js)

    def test_operation_audit_details_reject_bad_event_shapes(self):
        self.assertIn("!Array.isArray(data.audit_events)", self.js)
        self.assertIn("data.audit_events.length > 100", self.js)
        self.assertIn("data.audit_events.some(e =>", self.js)
        self.assertIn("const events = data.audit_events;", self.js)

    def test_project_pagination_total_covers_received_rows(self):
        self.assertIn("data.total < offset + data.projects.length", self.js)

    def test_readonly_boundary(self):
        self.assertNotIn("innerHTML", self.js)
        self.assertNotIn("localStorage", self.js)
        self.assertIs(app.test_client().get("/health").json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
