"""Operational audit dashboard contract and protected API tests."""
import unittest
from pathlib import Path
from unittest.mock import patch
from app import app


OP_ID = "a1e6bd7b-8895-4f5d-95bc-4ef0d979cc13"


class OperationAuditWorkspaceTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_audit_ui_controls_present(self):
        response = self.client.get("/ui")
        self.assertEqual(response.status_code, 200)
        for control in ("operationDetailPanel", "operationSummary", "operationEvents",
                        "operationRecovery", "closeOperationDetail", "operationFilter",
                        "refreshOperations", "operationFilterMeta"):
            with self.subTest(control=control):
                self.assertIn(('id="' + control + '"').encode(), response.data)

    def test_detail_api_rejects_unauthenticated_requests(self):
        with patch.dict("os.environ", {"PROJECT_API_KEY": "secret",
                                       "READONLY_DATABASE_URL": "postgresql://example"}, clear=False):
            response = self.client.get("/api/operations/" + OP_ID)
        self.assertEqual(response.status_code, 401)
        self.assertEqual(response.json["status"], "unauthorized")

    def test_detail_api_returns_audit_and_recovery_readonly(self):
        detail = {
            "operation_id": OP_ID, "project_id": "1", "state": "ambiguous",
            "recovery_required": True, "audit_events": [
                {"event_type": "started", "occurred_at": "2026-11-28T10:00:00+00:00"}],
            "recovery_review": {"decision": "investigate",
                                "created_at": "2026-11-28T11:00:00+00:00"},
            "writes_enabled": False,
        }
        with patch.dict("os.environ", {"PROJECT_API_KEY": "secret",
                                       "READONLY_DATABASE_URL": "postgresql://example"}, clear=False), \
             patch("app.operation_detail", return_value=detail) as lookup:
            response = self.client.get("/api/operations/" + OP_ID,
                                       headers={"X-API-Key": "secret"})
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json, detail)
        self.assertIn("no-store", response.headers["Cache-Control"])
        lookup.assert_called_once()

    def test_dashboard_uses_detail_get_and_safe_rendering(self):
        script = Path("static/dashboard.js").read_text(encoding="utf-8")
        self.assertIn('get("/api/operations/" + encodeURIComponent(operation.operation_id), token)', script)
        self.assertIn("operationGeneration", script)
        self.assertIn("data.writes_enabled !== false", script)
        self.assertIn("data.operation_id !== operation.operation_id", script)
        self.assertIn("renderOperationFilter()", script)
        self.assertNotIn("innerHTML", script)
        self.assertNotIn("localStorage", script)
        self.assertNotIn("sessionStorage", script)


if __name__ == "__main__":
    unittest.main()
