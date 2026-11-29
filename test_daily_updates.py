"""Phase 4 daily-update unit and authorization tests; no external DB/Sheet writes."""
import os
import unittest
import uuid
from unittest.mock import patch
from daily_update_store import validate, digest, DailyUpdateConflict
from activity_auth import Identity
from app import app

def payload(**extra):
    value = {
        "idempotency_key": str(uuid.uuid4()),
        "project_id": "P-101",
        "update_text": "Met consultant; drawings pending",
        "next_action": "Call client",
        "next_action_date": "2026-12-01",
        "concerned_person": "Project manager",
        "source_language": "hi-IN",
    }
    value.update(extra)
    return value

class ValidationTests(unittest.TestCase):
    def test_minimum_only(self):
        row = validate({"idempotency_key":str(uuid.uuid4()),
                        "project_id":" 1 ", "update_text":" आज बैठक हुई "})
        self.assertEqual(row["project_id"], "1")
        self.assertEqual(row["update_text"], "आज बैठक हुई")
        self.assertIsNone(row["next_action_date"])

    def test_reject_bad_project(self):
        with self.assertRaises(ValueError):
            validate(payload(project_id=""))

    def test_reject_date(self):
        with self.assertRaises(ValueError):
            validate(payload(next_action_date="2026-02-30"))

    def test_reject_unknown_language(self):
        with self.assertRaises(ValueError):
            validate(payload(source_language="xx-XX"))

    def test_same_digest_ignores_idempotency_uuid(self):
        first = validate(payload())
        second = dict(first, idempotency_key=uuid.uuid4())
        self.assertEqual(digest(first), digest(second))

    def test_different_content_changes_digest(self):
        first = validate(payload())
        self.assertNotEqual(digest(first), digest(dict(first, update_text="Different")))

class ApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.env = patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED":"true",
            "ACTIVITY_DATABASE_URL":"postgresql://placeholder",
            "DAILY_UPDATES_ENABLED":"true",
        })
        self.env.start()
        self.addCleanup(self.env.stop)

    def test_missing_auth_forbidden(self):
        response = self.client.post("/api/daily-updates", json=payload())
        self.assertEqual(response.status_code, 403)

    def test_feature_flag_fail_closed(self):
        with patch.dict(os.environ, {"DAILY_UPDATES_ENABLED":"false"}):
            response = self.client.post("/api/daily-updates", json=payload())
        self.assertEqual(response.status_code, 503)

    def test_post_requires_role(self):
        with patch("app._activity_identity", side_effect=__import__("activity_auth").IdentityDenied()):
            response = self.client.post("/api/daily-updates", json=payload(),
                headers={"Authorization":"Bearer demo"})
            self.assertEqual(response.status_code, 403)

    def test_save_calls_database_only(self):
        fake = {"status":"saved","record":{"update_id":str(uuid.uuid4())},
                "sheet_export":"not_configured"}
        with patch("app._activity_identity", return_value=Identity("user1",frozenset({"requester"}))), \
             patch("app.DailyUpdateStore") as store:
            store.return_value.save.return_value = fake
            response = self.client.post("/api/daily-updates", json=payload())
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.json["sheet_export"], "not_configured")
            self.assertEqual(store.return_value.save.call_args.args[0], "user1")

    def test_list_scoped_to_subject(self):
        with patch("app._activity_identity", return_value=Identity("user1",frozenset({"requester"}))), \
             patch("app.DailyUpdateStore") as store:
            store.return_value.list.return_value = {"status":"ok","records":[]}
            response = self.client.get("/api/daily-updates")
            self.assertEqual(response.status_code, 200)
            store.return_value.list.assert_called_once_with("user1", "50")

if __name__ == "__main__":
    unittest.main()
