"""Offline activity domain, actor separation and Sheets atomicity tests."""
import os
import json
import unittest
from unittest.mock import patch
from uuid import uuid4

from activity_auth import Identity, IdentityDenied, verify_google_token
from activity_workflow import ActivityWorkflow, WorkflowDisabled
from activity_store import ActivityConflict, payload_digest
from activity_sheets import ActivitySheetWriter, SheetConflict
from projects_readonly import HEADERS
from sheets_readonly import REQUIRED


def actor(sub, *roles):
    return Identity(sub, frozenset(roles))


WRITER_TEST_EMAIL = "writer@sample-project.iam.gserviceaccount.com"
WRITER_TEST_ENV = {
    "ACTIVITY_WRITE_PROJECT_IDS": "1",
    "ACTIVITY_WRITE_GOOGLE_SHEET_ID": "test-sheet-id",
    "GOOGLE_SHEET_ID": "test-sheet-id",
    "ACTIVITY_WRITER_EXPECTED_EMAIL": WRITER_TEST_EMAIL,
    "ACTIVITY_WRITER_SERVICE_ACCOUNT_JSON": json.dumps({
        "type": "service_account",
        "client_email": WRITER_TEST_EMAIL,
        "token_uri": "https://oauth2.googleapis.com/token",
        "private_key": "-----BEGIN PRIVATE KEY-----\\nUNIT_TEST_ONLY\\n-----END PRIVATE KEY-----"
    }),
}

PROJECT = {"Project ID": "1", "Client": "Example", "Owner": "Asha",
           "Current Stage": "Design", "Next Action": "Call client"}
PAYLOAD = {"project_id": "1", "transcript": "Reviewed client meeting",
           "changes": {"Next Action": "Send quotation"},
           "idempotency_key": "344b3304-8ad0-4eef-9813-012d6e737876"}


class FakeStore:
    def __init__(self):
        self.record = None
        self.events = []

    def lookup_idempotency(self, **kwargs):
        if self.record and kwargs["digest"] == self.record["payload_hash"]:
            return dict(self.record)
        if self.record:
            raise ActivityConflict("Idempotency conflict")
        return None

    def create(self, **kwargs):
        self.record = {"submission_id": str(uuid4()), "project_id": kwargs["project_id"],
                       "requester_sub": kwargs["requester_sub"],
                       "transcript": kwargs["transcript"], "changes": kwargs["changes"],
                       "expected_values": kwargs["expected_values"],
                       "payload_hash": payload_digest(kwargs["project_id"],
                           kwargs["transcript"], kwargs["changes"]),
                       "status": "pending_review", "reviewer_sub": None,
                       "applier_sub": None}
        return {"record": dict(self.record), "replayed": False}

    def get(self, **kwargs):
        if self.record["requester_sub"] != kwargs["subject"] and not set(kwargs["roles"]).intersection(
                ("reviewer", "applier", "recovery")):
            raise ValueError("Not authorized")
        return {"record": dict(self.record), "events": list(self.events)}

    def review(self, **kwargs):
        if self.record["status"] != "pending_review":
            raise ActivityConflict("Already reviewed")
        self.record["status"] = ("rejected" if kwargs["decision"] == "reject"
                                 else "approved" if kwargs["unchanged"] else "conflict")
        self.record["reviewer_sub"] = kwargs["reviewer_sub"]
        return dict(self.record)

    def reject_stale(self, **kwargs):
        self.record["status"] = "conflict"
        return dict(self.record)

    def begin_apply(self, **kwargs):
        if self.record["status"] != "approved":
            raise ActivityConflict("Not approved")
        self.record["status"] = "applying"
        self.record["applier_sub"] = kwargs["applier_sub"]
        return dict(self.record)

    def finish_apply(self, **kwargs):
        self.record["status"] = ("applied" if kwargs["confirmed"]
                                 else "reconciliation_required")
        return dict(self.record)

    def recover_confirmed(self, **kwargs):
        self.record["status"] = "applied"
        return dict(self.record)


class FakeWriter:
    def __init__(self, *, outcome="success", match=True):
        self.outcome = outcome
        self.match = match
        self.calls = 0

    def verify_snapshot(self, record):
        if not self.match:
            raise SheetConflict("Changed")
        return PROJECT

    def batch_update(self, record):
        self.calls += 1
        if self.outcome == "ambiguous":
            raise TimeoutError("Uncertain outcome")
        return {"confirmed": True}

    def verify_applied(self, record):
        return self.match


def preview(payload):
    return {"status": "review_required",
            "proposed_changes": {field: {"current": PROJECT.get(field, ""),
                                         "proposed": value}
                                 for field, value in payload["changes"].items()}}, 200


class ActivityWorkflowDomainTests(unittest.TestCase):
    def setUp(self):
        self.write_env = patch.dict(os.environ, WRITER_TEST_ENV)
        self.write_env.start()
        self.addCleanup(self.write_env.stop)
        self.store = FakeStore()
        self.writer = FakeWriter()
        self.workflow = ActivityWorkflow(
            store=self.store, writer_factory=lambda: self.writer, preview=preview)

    def submit_and_approve(self):
        first = self.workflow.submit(actor("requester", "requester"), PAYLOAD)
        self.workflow.decide(actor("reviewer", "reviewer"),
                             first["submission_id"], {"decision": "approve"})
        return first

    def test_invalid_due_date_is_rejected_before_persistence(self):
        with self.assertRaises(ValueError):
            self.workflow.submit(actor("requester", "requester"), {
                **PAYLOAD, "changes": {"Next Due Date": "31/02/2026"}})
        self.assertIsNone(self.store.record)

    def test_stable_idempotency_and_self_review_denied(self):
        first = self.workflow.submit(actor("requester", "requester"), PAYLOAD)
        replay = self.workflow.submit(actor("requester", "requester"), PAYLOAD)
        self.assertEqual(first["submission_id"], replay["submission_id"])
        self.assertTrue(replay["replayed"])
        with self.assertRaises(ActivityConflict):
            self.workflow.decide(actor("requester", "reviewer"),
                                 first["submission_id"], {"decision": "approve"})
        self.assertEqual(self.store.record["status"], "pending_review")

    def test_independent_approval_does_not_touch_sheets(self):
        first = self.submit_and_approve()
        self.assertEqual(self.store.record["status"], "approved")
        self.assertEqual(self.writer.calls, 0)
        self.assertFalse(first["sheet_write_performed"])

    def test_sheet_apply_fails_closed_by_default(self):
        first = self.submit_and_approve()
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaises(WorkflowDisabled):
                self.workflow.apply(actor("applier", "applier"),
                                    first["submission_id"])
        self.assertEqual(self.writer.calls, 0)
        self.assertEqual(self.store.record["status"], "approved")

    def test_single_ambiguous_apply_requires_positive_reconciliation(self):
        first = self.submit_and_approve()
        self.writer.outcome = "ambiguous"
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "true",
                                     "ACTIVITY_SHEETS_WRITE_ENABLED": "true"}):
            result = self.workflow.apply(actor("applier", "applier"),
                                         first["submission_id"])
            self.assertEqual(result["status"], "reconciliation_required")
            self.assertEqual(self.writer.calls, 1)
            with self.assertRaises(ActivityConflict):
                self.workflow.apply(actor("applier", "applier"),
                                    first["submission_id"])
            with self.assertRaises(ActivityConflict):
                self.workflow.recover(actor("applier", "recovery"),
                                      first["submission_id"],
                                      {"decision": "confirm_applied",
                                       "evidence": "Independent record confirmation"})
            self.writer.match = False
            with self.assertRaises(ActivityConflict):
                self.workflow.recover(actor("recovery", "recovery"),
                                      first["submission_id"],
                                      {"decision": "confirm_applied",
                                       "evidence": "Independent record confirmation"})
            self.writer.match = True
            result = self.workflow.recover(actor("recovery", "recovery"),
                                           first["submission_id"],
                                           {"decision": "confirm_applied",
                                            "evidence": "Verified matching Activity ID in Sheets"})
            self.assertEqual(result["status"], "applied")
            self.assertEqual(self.writer.calls, 1)

    def test_successful_apply_once_and_no_self_apply(self):
        first = self.submit_and_approve()
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "true",
                                     "ACTIVITY_SHEETS_WRITE_ENABLED": "true"}):
            with self.assertRaises(ActivityConflict):
                self.workflow.apply(actor("requester", "applier"),
                                    first["submission_id"])
            self.assertEqual(self.workflow.apply(
                actor("applier", "applier"), first["submission_id"])["status"], "applied")
            self.assertEqual(self.writer.calls, 1)

    def test_stale_approval_blocks_external_write(self):
        first = self.submit_and_approve()
        self.writer.match = False
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "true",
                                     "ACTIVITY_SHEETS_WRITE_ENABLED": "true"}):
            with self.assertRaises(SheetConflict):
                self.workflow.apply(actor("applier", "applier"), first["submission_id"])
        self.assertEqual(self.store.record["status"], "conflict")
        self.assertEqual(self.writer.calls, 0)


class IdentityTests(unittest.TestCase):
    def claims(self, token, audience):
        return {"iss": "https://accounts.google.com", "aud": audience,
                "email_verified": True, "sub": "google-sub-1"}

    def test_verified_allowlisted_actor_roles(self):
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "true",
                                     "ACTIVITY_GOOGLE_CLIENT_ID": "public-google-client",
                                     "ACTIVITY_REQUESTER_SUBJECTS": "google-sub-1",
                                     "ACTIVITY_REVIEWER_SUBJECTS": "another-sub"}):
            verified = verify_google_token("test-token", verifier=self.claims)
            self.assertEqual(verified.subject, "google-sub-1")
            self.assertEqual(verified.roles, frozenset(("requester",)))

    def test_disabled_or_unallowlisted_is_denied(self):
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "false",
                                     "ACTIVITY_GOOGLE_CLIENT_ID": "public-client"}):
            with self.assertRaises(IdentityDenied):
                verify_google_token("test-token", verifier=self.claims)
        with patch.dict(os.environ, {"ACTIVITY_WORKFLOW_ENABLED": "true",
                                     "ACTIVITY_GOOGLE_CLIENT_ID": "public-client",
                                     "ACTIVITY_REQUESTER_SUBJECTS": "",
                                     "ACTIVITY_REVIEWER_SUBJECTS": ""}, clear=True):
            with self.assertRaises(IdentityDenied):
                verify_google_token("test-token", verifier=self.claims)


class FakeResponse:
    def __init__(self, data):
        self.data = data

    def raise_for_status(self):
        pass

    def json(self):
        return self.data


class FakeSheets:
    def __init__(self):
        self.post_body = None
        self.post_calls = 0

    def get(self, url, **kwargs):
        if kwargs.get("params"):
            return FakeResponse({"sheets": [
                {"properties": {"sheetId": 11, "title": "Project Master"}},
                {"properties": {"sheetId": 22, "title": "Activity History"}}]})
        if "Project%20Master" in url or "Project Master" in url:
            row = [PROJECT.get(key, "") for key in HEADERS]
            return FakeResponse({"values": [HEADERS, row]})
        if "Activity%20History" in url or "Activity History" in url:
            return FakeResponse({"values": [REQUIRED["Activity History"]]})
        raise AssertionError("Unexpected Sheets GET URL")

    def post(self, url, **kwargs):
        self.post_calls += 1
        self.post_body = kwargs["json"]
        return FakeResponse({"replies": [{} for _ in self.post_body["requests"]]})


class SheetsBatchTests(unittest.TestCase):
    def test_one_batch_contains_only_changed_cell_and_activity_append(self):
        session = FakeSheets()
        writer = ActivitySheetWriter(session=session, spreadsheet_id="test-sheet-id")
        record = {"submission_id": str(uuid4()), "project_id": "1",
                  "transcript": "Client meeting", "requester_sub": "requester",
                  "changes": {"Next Action": "Send quotation"},
                  "expected_values": {"Next Action": "Call client"}}
        with patch.dict(os.environ, {**WRITER_TEST_ENV, "ACTIVITY_WORKFLOW_ENABLED": "true", "ACTIVITY_SHEETS_WRITE_ENABLED": "true"}):
            result = writer.batch_update(record)
        self.assertTrue(result["confirmed"])
        self.assertEqual(session.post_calls, 1)
        requests = session.post_body["requests"]
        self.assertEqual(len(requests), 3)
        self.assertIn("updateCells", requests[0])
        self.assertIn("updateCells", requests[1])
        self.assertIn("appendCells", requests[2])
        self.assertEqual(requests[0]["updateCells"]["rows"][0]["values"][0][
            "userEnteredValue"]["stringValue"], "Send quotation")
        self.assertEqual(requests[2]["appendCells"]["rows"][0]["values"][0][
            "userEnteredValue"]["stringValue"], record["submission_id"])
        self.assertNotIn("valueInputOption", str(session.post_body))


if __name__ == "__main__":
    unittest.main()
