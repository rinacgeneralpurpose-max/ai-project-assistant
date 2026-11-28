"""Phase 3: enforce dedicated writer identity, canary scope, safe preflight and recovery."""
import json
import os
import unittest
from unittest.mock import patch
from uuid import uuid4

from activity_write_security import (
    dedicated_writer_session, project_allowlist, require_write_permission,
    safe_status, target_sheet, write_switches_configured, writer_account_info,
    WriterConfigurationError,
)
from activity_sheets import ActivitySheetWriter, SheetConflict
from activity_writer_preflight import assess
from projects_readonly import HEADERS
from sheets_readonly import REQUIRED

WRITER_EMAIL = "ai-activity-writer@sample-project.iam.gserviceaccount.com"
READER_EMAIL = "ai-activity-reader@sample-project.iam.gserviceaccount.com"
WRITER_INFO = {
    "type": "service_account",
    "client_email": WRITER_EMAIL,
    "token_uri": "https://oauth2.googleapis.com/token",
    "private_key": "-----BEGIN PRIVATE KEY-----\nUNIT_TEST_ONLY\n-----END PRIVATE KEY-----\n",
}
ENV = {
    "ACTIVITY_WORKFLOW_ENABLED": "true",
    "ACTIVITY_SHEETS_WRITE_ENABLED": "true",
    "GOOGLE_SHEET_ID": "read-only-project-sheet",
    "ACTIVITY_WRITE_GOOGLE_SHEET_ID": "read-only-project-sheet",
    "ACTIVITY_WRITE_PROJECT_IDS": "1",
    "ACTIVITY_WRITER_EXPECTED_EMAIL": WRITER_EMAIL,
    "ACTIVITY_WRITER_SERVICE_ACCOUNT_JSON": json.dumps(WRITER_INFO),
}


class FakeResponse:
    def __init__(self, value):
        self.value = value
    def raise_for_status(self):
        pass
    def json(self):
        return self.value


class AuditSession:
    def __init__(self, *, duplicate=False, mismatch=False):
        self.posts = []
        self.reads = []
        self.duplicate = duplicate
        self.mismatch = mismatch
        self.applied = False
        self.record = None
    def get(self, url, **kwargs):
        self.reads.append(url)
        if kwargs.get("params"):
            return FakeResponse({"sheets": [
                {"properties": {"sheetId": 1, "title": "Project Master"}},
                {"properties": {"sheetId": 2, "title": "Activity History"}},
            ]})
        if "Project%20Master" in url or "Project Master" in url:
            row = {key: "" for key in HEADERS}
            row.update({"Project ID": "1", "Client": "Client A",
                        "Current Stage": "Design", "Next Action": "Send offer" if self.applied else "Call"})
            return FakeResponse({"values": [HEADERS, [row[key] for key in HEADERS]]})
        if "Activity%20History" in url or "Activity History" in url:
            if "A1:K1" in url or "A1%3AK1" in url:
                return FakeResponse({"values": [REQUIRED["Activity History"]]})
            if "A:A" in url or "A%3AA" in url:
                return FakeResponse({"values": [
                    ["Activity ID"]] + ([[self.record["submission_id"]]]
                                       if self.duplicate and self.record else [])})
            if "A:K" in url or "A%3AK" in url:
                row = [
                    self.record["submission_id"], "2026-11-29", "1",
                    "Design", "Reviewed activity", "Called client",
                    "Called client", "Send offer", "Asha", "", "requester",
                ] if self.record else []
                if self.mismatch and row:
                    row[2] = "different-project"
                return FakeResponse({"values": [REQUIRED["Activity History"]] +
                                    ([row] if row else [])})
        raise AssertionError("Unexpected read")
    def post(self, url, **kwargs):
        self.posts.append((url, kwargs))
        return FakeResponse({"replies": [{} for _ in kwargs["json"]["requests"]]})


def record():
    return {
        "submission_id": str(uuid4()),
        "project_id": "1", "transcript": "Called client",
        "requester_sub": "requester",
        "expected_values": {"Next Action": "Call"},
        "changes": {"Next Action": "Send offer"},
    }


class WriterGateTests(unittest.TestCase):
    def test_write_disabled_by_default_and_missing_credentials(self):
        with patch.dict(os.environ, {}, clear=True):
            self.assertFalse(write_switches_configured())
            self.assertFalse(safe_status()["dedicated_writer_configured"])
            with self.assertRaises(WriterConfigurationError):
                require_write_permission("1")
        with patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED": "true",
            "ACTIVITY_SHEETS_WRITE_ENABLED": "true",
        }, clear=True):
            self.assertFalse(write_switches_configured())

    def test_canary_exact_project_and_target_match(self):
        with patch.dict(os.environ, ENV, clear=True):
            self.assertTrue(write_switches_configured())
            self.assertEqual(project_allowlist(), frozenset({"1"}))
            self.assertEqual(require_write_permission("1"), ENV["GOOGLE_SHEET_ID"])
            with self.assertRaises(WriterConfigurationError):
                require_write_permission("2")
        with patch.dict(os.environ, {
            **ENV, "ACTIVITY_WRITE_GOOGLE_SHEET_ID": "a-different-sheet"
        }, clear=True):
            self.assertFalse(write_switches_configured())
        with patch.dict(os.environ, {
            **ENV, "ACTIVITY_WRITE_PROJECT_IDS": "1,1"
        }, clear=True):
            self.assertFalse(write_switches_configured())

    def test_account_email_must_match_and_be_a_service_account(self):
        with patch.dict(os.environ, ENV, clear=True):
            self.assertEqual(writer_account_info()["client_email"], WRITER_EMAIL)
        with patch.dict(os.environ, {
            **ENV, "ACTIVITY_WRITER_EXPECTED_EMAIL": READER_EMAIL
        }, clear=True):
            with self.assertRaises(WriterConfigurationError):
                writer_account_info()

    def test_ambient_google_identity_never_accepted_as_writer(self):
        with patch.dict(os.environ, ENV, clear=True):
            with self.assertRaises(WriterConfigurationError):
                dedicated_writer_session(
                    reader_email_factory=lambda: WRITER_EMAIL,
                    credentials_factory=lambda *a, **k:
                        self.fail("Same-identity credential factory was called"),
                    session_factory=lambda creds: creds,
                )
            seen = []
            session = dedicated_writer_session(
                reader_email_factory=lambda: READER_EMAIL,
                credentials_factory=lambda info, scopes: (
                    seen.append(scopes), object())[1],
                session_factory=lambda creds: "separate-session",
            )
            self.assertEqual(session, "separate-session")
            self.assertEqual(seen, [
                ["https://www.googleapis.com/auth/spreadsheets"]
            ])

    def test_batch_refuses_unallowlisted_project_before_any_google_request(self):
        session = AuditSession()
        writer = ActivitySheetWriter(session=session,
                                     spreadsheet_id=ENV["GOOGLE_SHEET_ID"])
        with patch.dict(os.environ, ENV, clear=True):
            wrong = {**record(), "project_id": "2"}
            with self.assertRaises(WriterConfigurationError):
                writer.batch_update(wrong)
        self.assertEqual(session.reads, [])
        self.assertEqual(session.posts, [])

    def test_batch_uses_exactly_one_external_mutation(self):
        session = AuditSession()
        writer = ActivitySheetWriter(session=session,
                                     spreadsheet_id=ENV["GOOGLE_SHEET_ID"])
        with patch.dict(os.environ, ENV, clear=True):
            result = writer.batch_update(record())
        self.assertTrue(result["confirmed"])
        self.assertEqual(len(session.posts), 1)
        self.assertEqual(len(session.posts[0][1]["json"]["requests"]), 3)

    def test_duplicate_activity_history_id_fails_closed_without_mutation(self):
        session = AuditSession(duplicate=True)
        activity = record()
        session.record = activity
        writer = ActivitySheetWriter(session=session,
                                     spreadsheet_id=ENV["GOOGLE_SHEET_ID"])
        with patch.dict(os.environ, ENV, clear=True):
            with self.assertRaises(SheetConflict):
                writer.batch_update(activity)
        self.assertEqual(session.posts, [])

    def test_recovery_requires_exact_activity_payload(self):
        session = AuditSession()
        activity = record()
        session.record = activity
        session.applied = True
        writer = ActivitySheetWriter(session=session,
                                     spreadsheet_id=ENV["GOOGLE_SHEET_ID"])
        self.assertTrue(writer.verify_applied(activity))
        session.mismatch = True
        self.assertFalse(writer.verify_applied(activity))

    def test_readonly_preflight_never_posts(self):
        session = AuditSession()
        with patch.dict(os.environ, {
            **ENV, "ACTIVITY_SHEETS_WRITE_ENABLED": "false"
        }, clear=True):
            def factory():
                return ActivitySheetWriter(session=session,
                                           spreadsheet_id=ENV["GOOGLE_SHEET_ID"])
            result = assess(writer_factory=factory)
            self.assertEqual(result["status"], "pass")
            self.assertFalse(result["external_writes_performed"])
            self.assertEqual(session.posts, [])


if __name__ == "__main__":
    unittest.main()
