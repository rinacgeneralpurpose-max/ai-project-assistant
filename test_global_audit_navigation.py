"""Milestone 16: global audit navigation and async response safety."""
import unittest
from pathlib import Path
from app import app


class GlobalAuditNavigationTests(unittest.TestCase):
    def setUp(self):
        self.html = app.test_client().get("/ui")
        self.script = Path("static/dashboard.js").read_text(encoding="utf-8")

    def test_global_audit_panel_exists(self):
        self.assertEqual(self.html.status_code, 200)
        for element in ("globalOperationPanel", "globalOperationSummary",
                        "globalOperationRecovery", "globalOperationEvents",
                        "globalOperationStatus", "closeGlobalOperation"):
            with self.subTest(element=element):
                self.assertIn(('id="' + element + '"').encode(), self.html.data)

    def test_global_operation_is_independent_of_project_pagination(self):
        self.assertIn('openOperation(operation, parent.id === "operations")', self.script)
        self.assertIn('if (!global && selectedProjectId !== String(operation.project_id)) return;', self.script)
        self.assertIn('const prefix = global ? "globalOperation" : "operation";', self.script)
        self.assertIn('data.operation_id !== operation.operation_id', self.script)
        self.assertIn('String(data.project_id) !== String(operation.project_id)', self.script)
        self.assertIn('data.writes_enabled !== false', self.script)

    def test_session_reset_invalidates_both_audit_panels(self):
        self.assertIn("globalOperationGeneration++", self.script)
        reset = self.script.split("  function reset() {", 1)[1]
        self.assertIn("closeOperation();", reset)
        self.assertIn("closeGlobalOperation();", reset)
        self.assertIn("generation++;", reset)

    def test_async_review_failures_cannot_overwrite_newer_draft(self):
        self.assertIn('rev === draftRevision)\n        discardReview("Review endpoint unavailable.', self.script)
        self.assertIn('rev === draftRevision)\n        discardReview("Approval validation unavailable.', self.script)
        self.assertIn('rev === draftRevision)\n        $("draftStatusMessage").textContent = "Preview service unavailable.', self.script)

    def test_safe_read_only_contract(self):
        self.assertIn('get("/api/operations/" + encodeURIComponent(operation.operation_id), token)', self.script)
        self.assertNotIn("innerHTML", self.script)
        self.assertNotIn("localStorage", self.script)
        self.assertNotIn("sessionStorage", self.script)
        self.assertIs(app.test_client().get("/health").json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
