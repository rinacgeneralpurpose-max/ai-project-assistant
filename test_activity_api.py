"""HTTP and browser boundary for the controlled activity workflow."""
import os
import unittest
from unittest.mock import patch

from app import app
from activity_auth import Identity


IDENTITY = Identity("signed-google-subject", frozenset(("requester", "reviewer", "applier", "recovery")))


class FakeWorkflow:
    def __init__(self):
        self.calls = []

    def list(self, actor, **kwargs):
        self.calls.append(("list",actor.subject))
        return {"status": "ok", "records": [], "sheets_writes_enabled": False}

    def submit(self, actor, payload):
        self.calls.append(("submit",actor.subject,payload))
        return {"status": "pending_review", "submission_id": "test-id",
                "replayed": False, "sheet_write_performed": False}

    def detail(self, actor, id):
        return {"record": {"submission_id": id}, "events": []}

    def decide(self, actor, id, payload):
        return {"status": "approved", "submission_id": id,
                "sheet_write_performed": False}

    def apply(self, actor, id):
        return {"status": "applied", "submission_id": id,
                "sheet_write_performed": True}

    def recover(self, actor, id, payload):
        return {"status": "applied", "reconciled": True}


class ActivityApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.workflow = FakeWorkflow()

    def enable(self):
        return patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED": "true",
            "ACTIVITY_DATABASE_URL": "postgresql://readonly-test-fake",
            "ACTIVITY_GOOGLE_CLIENT_ID": "public-test-client",
            "ACTIVITY_SHEETS_WRITE_ENABLED": "false",
        })

    def mock_backends(self):
        return patch.multiple("app", ActivityWorkflow=lambda: self.workflow,
                              verify_google_token=lambda token: IDENTITY)

    def auth(self):
        return {"Authorization": "Bearer verified-in-tests"}

    def test_new_endpoints_fail_closed_before_configuration(self):
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "false"},
                        clear=True):
            for path in ("/api/activity/requests", "/api/activity/me"):
                with self.subTest(path=path):
                    response = self.client.get(path)
                    self.assertEqual(response.status_code, 503)
            self.assertFalse(self.client.get("/health").json["writes_enabled"])

    def test_google_authentication_required_not_project_api_key(self):
        with self.enable():
            response = self.client.get("/api/activity/requests",
                                       headers={"X-API-Key":"legacy-api-key"})
            self.assertEqual(response.status_code, 403)
            self.assertEqual(response.json["status"], "forbidden")

    def test_allowlisted_google_identity_drives_verified_workflow(self):
        with self.enable(), self.mock_backends():
            headers = self.auth()
            response = self.client.get("/api/activity/me", headers=headers)
            self.assertEqual(response.status_code, 200)
            self.assertIn("requester", response.json["roles"])
            self.assertEqual(
                self.client.get("/api/activity/requests", headers=headers).status_code, 200)
            payload = {"project_id": "1", "transcript": "Meeting",
                       "changes":{"Next Action":"Call"},"idempotency_key": "uuid"}
            result = self.client.post("/api/activity/requests", json=payload,headers=headers)
            self.assertEqual(result.status_code, 200)
            self.assertEqual(self.workflow.calls[-1][1], IDENTITY.subject)
            self.assertEqual(
                self.client.post("/api/activity/requests/uuid/review",
                    json={"decision":"approve"},headers=headers).json["status"],
                "approved")
            self.assertEqual(
                self.client.get("/api/activity/requests/uuid",headers=headers).status_code, 200)

    def test_production_sheets_writes_blocked_even_for_applier(self):
        with self.enable(), self.mock_backends():
            result = self.client.post("/api/activity/requests/uuid/apply",
                        json={},headers=self.auth())
            self.assertEqual(result.status_code, 503)
            self.assertEqual(self.workflow.calls, [])

    def test_writer_preflight_rejects_missing_google_auth(self):
        with self.enable():
            result = self.client.get("/api/activity/writer-preflight",
                                      headers={"X-API-Key": "legacy-api-key"})
            self.assertEqual(result.status_code, 403)

    def test_writer_preflight_uses_verified_applier_and_never_writes(self):
        with self.enable(), self.mock_backends(), patch(
            "app.activity_writer_preflight",
            return_value={"status": "pass", "checks": {"writer_read_access": True},
                          "external_writes_performed": False}
        ) as inspection:
            response = self.client.get("/api/activity/writer-preflight",
                                       headers=self.auth())
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.json["status"], "pass")
            self.assertFalse(response.json["external_writes_performed"])
            inspection.assert_called_once()
            self.assertEqual(self.workflow.calls, [])

    def test_malformed_json_rejected_before_any_mutation(self):
        with self.enable(), self.mock_backends():
            result = self.client.post("/api/activity/requests",data="not json",
                                      headers=self.auth())
            self.assertEqual(result.status_code, 400)
            self.assertEqual(self.workflow.calls, [])

    def test_activity_ui_and_public_config(self):
        with self.enable():
            html = self.client.get("/activity")
            self.assertEqual(html.status_code,200)
            self.assertIn(b"Activity Management",html.data)
            self.assertIn("no-store",html.headers["Cache-Control"])
            self.assertIn("accounts.google.com/gsi/client",
                          html.headers["Content-Security-Policy"])
            self.assertIn(b"static/activity.js",html.data)
            config = self.client.get("/api/activity/config")
            self.assertEqual(config.json["google_client_id"],"public-test-client")
            self.assertFalse(config.json["sheets_writes_enabled"])
            self.assertEqual(self.client.get("/static/activity.js").status_code,200)

    def test_health_reports_sheets_write_flag_truthfully(self):
        with self.enable():
            self.assertFalse(self.client.get("/health").json["writes_enabled"])
        from test_activity_workflow_domain import WRITER_TEST_ENV
        with patch.dict(os.environ, {**WRITER_TEST_ENV,
                                     "ACTIVITY_WORKFLOW_ENABLED": "true",
                                     "ACTIVITY_SHEETS_WRITE_ENABLED": "true"}):
            self.assertTrue(self.client.get("/health").json["writes_enabled"])


if __name__ == "__main__":
    unittest.main()
