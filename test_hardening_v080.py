"""Unit tests for v0.8.0 security and IST normalization fixes."""
import os
import unittest
from unittest.mock import patch

import app as web_app
from activity_auth import Identity
from activity_workflow import ActivityWorkflow


class VerifySheetsAuthTests(unittest.TestCase):
    def setUp(self):
        self.client = web_app.app.test_client()

    def test_verify_sheets_unavailable_without_api_key(self):
        with patch.dict(os.environ, {}, clear=True):
            resp = self.client.get("/verify-sheets")
            self.assertEqual(resp.status_code, 503)
            self.assertEqual(resp.headers.get("X-Content-Type-Options"), "nosniff")

    def test_verify_sheets_unauthorized_without_valid_header(self):
        with patch.dict(os.environ, {"PROJECT_API_KEY": "secret-key"}):
            resp = self.client.get("/verify-sheets", headers={"X-API-Key": "wrong"})
            self.assertEqual(resp.status_code, 401)
            self.assertEqual(resp.headers.get("X-Content-Type-Options"), "nosniff")

    def test_verify_sheets_allows_valid_api_key(self):
        with patch.dict(os.environ, {"PROJECT_API_KEY": "secret-key"}):
            with patch("app.verify_schema", return_value={"status": "verified"}):
                resp = self.client.get("/verify-sheets", headers={"X-API-Key": "secret-key"})
                self.assertEqual(resp.status_code, 200)
                self.assertEqual(resp.get_json(), {"status": "verified"})


class DateNormalizationTests(unittest.TestCase):
    def test_normalizes_due_dates_to_dd_mm_yyyy(self):
        _, _, changes_iso = ActivityWorkflow._changes({
            "project_id": "P-1",
            "transcript": "Follow up scheduled",
            "changes": {"Next Due Date": "2026-12-31"},
        })
        self.assertEqual(changes_iso["Next Due Date"], "31/12/2026")

        _, _, changes_dash = ActivityWorkflow._changes({
            "project_id": "P-1",
            "transcript": "Follow up scheduled",
            "changes": {"Next Due Date": "05-01-2027"},
        })
        self.assertEqual(changes_dash["Next Due Date"], "05/01/2027")


if __name__ == "__main__":
    unittest.main()
