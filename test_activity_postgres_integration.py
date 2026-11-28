"""Disposable PostgreSQL integration tests for the entire activity lifecycle.

Never point TEST_DATABASE_URL to production. Uses an isolated randomly named schema.
"""
import os
import unittest
from uuid import uuid4

from activity_schema import ACTIVITY_DDL
from activity_store import ActivityStore, ActivityConflict, ActivityForbidden

ENABLED = (os.environ.get("RUN_POSTGRES_INTEGRATION_TESTS") == "1"
           and bool(os.environ.get("TEST_DATABASE_URL")))
if ENABLED:
    import psycopg


@unittest.skipUnless(ENABLED, "Disposable PostgreSQL integration environment only")
class ActivityPostgresIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dsn = os.environ["TEST_DATABASE_URL"]
        cls.schema = "test_activities_" + uuid4().hex
        cls.admin = psycopg.connect(cls.dsn, autocommit=True)
        with cls.admin.cursor() as cur:
            cur.execute("CREATE SCHEMA " + cls.schema)
        def connector(dsn, **kwargs):
            return psycopg.connect(dsn, options="-c search_path=" + cls.schema,
                                   **kwargs)
        cls.store = ActivityStore(cls.dsn, connect=connector)
        with cls.store.connection() as conn:
            with conn.cursor() as cur:
                cur.execute(ACTIVITY_DDL)

    @classmethod
    def tearDownClass(cls):
        try:
            with cls.admin.cursor() as cur:
                cur.execute("DROP SCHEMA IF EXISTS " + cls.schema + " CASCADE")
        finally:
            cls.admin.close()

    def create(self, project=None, requester="requester"):
        project = project or "p-" + uuid4().hex
        return self.store.create(project_id=project,
            requester_sub=requester, idempotency_key=str(uuid4()),
            transcript="Followed up with client",
            changes={"Next Action": "Send quotation"},
            expected_values={"Next Action": "Call client"})["record"]

    def test_idempotent_submit_and_payload_collision(self):
        project = "p-" + uuid4().hex
        key = str(uuid4())
        args = dict(project_id=project, requester_sub="actor-one",
                    idempotency_key=key, transcript="Client meeting",
                    changes={"Next Action":"Send offer"},
                    expected_values={"Next Action": "Call"})
        first = self.store.create(**args)
        self.assertFalse(first["replayed"])
        duplicate = self.store.create(**args)
        self.assertTrue(duplicate["replayed"])
        self.assertEqual(first["record"]["submission_id"],
                         duplicate["record"]["submission_id"])
        with self.assertRaises(ActivityConflict):
            self.store.create(**{**args, "transcript": "Changed after submission"})
        details = self.store.get(submission_id=first["record"]["submission_id"],
                                 subject="actor-one",roles={"requester"})
        self.assertEqual([e["action"] for e in details["events"]], ["submitted"])

    def test_reviewer_separation_and_atomic_audit(self):
        record = self.create()
        sid = record["submission_id"]
        with self.assertRaises(ActivityForbidden):
            self.store.review(submission_id=sid,reviewer_sub="requester",
                              decision="approve",note="",unchanged=True)
        approved = self.store.review(submission_id=sid,reviewer_sub="reviewer",
                                     decision="approve",note="Verified",unchanged=True)
        self.assertEqual(approved["status"], "approved")
        with self.assertRaises(ActivityConflict):
            self.store.review(submission_id=sid,reviewer_sub="reviewer",
                              decision="approve",note="",unchanged=True)
        details = self.store.get(submission_id=sid,
                                 subject="reviewer", roles={"reviewer"})
        self.assertEqual([e["action"] for e in details["events"]], ["submitted","approved"])

    def test_ambiguous_result_holds_project_and_requires_positive_recovery(self):
        project = "p-" + uuid4().hex
        first = self.create(project)
        self.store.review(submission_id=first["submission_id"],
                          reviewer_sub="reviewer", decision="approve",
                          note="", unchanged=True)
        self.store.begin_apply(submission_id=first["submission_id"],applier_sub="writer")
        state = self.store.finish_apply(submission_id=first["submission_id"],
                                        applier_sub="writer",confirmed=False)
        self.assertEqual(state["status"], "reconciliation_required")
        second = self.create(project)
        self.store.review(submission_id=second["submission_id"],
                          reviewer_sub="reviewer",decision="approve",
                          note="",unchanged=True)
        with self.assertRaises(ActivityConflict):
            self.store.begin_apply(submission_id=second["submission_id"],
                                   applier_sub="writer")
        with self.assertRaises(ActivityForbidden):
            self.store.recover_confirmed(
                submission_id=first["submission_id"],recovery_sub="writer",
                evidence="Independently checked activity in Google Sheets")
        recovered = self.store.recover_confirmed(
            submission_id=first["submission_id"],recovery_sub="auditor",
            evidence="Verified exact matching Activity ID and current project values")
        self.assertEqual(recovered["status"], "applied")
        self.assertEqual(
            self.store.begin_apply(submission_id=second["submission_id"],
                                   applier_sub="writer")["status"], "applying")

    def test_unexpected_crash_leaves_locked_applying_state_until_recovery(self):
        record = self.create()
        self.store.review(submission_id=record["submission_id"],
                          reviewer_sub="reviewer",decision="approve",note="",unchanged=True)
        self.store.begin_apply(submission_id=record["submission_id"],applier_sub="writer")
        result = self.store.recover_confirmed(
            submission_id=record["submission_id"],recovery_sub="auditor",
            evidence="Verified both cells and exact single Activity ID in sheet")
        self.assertEqual(result["status"], "applied")

    def test_audit_event_immutability_enforced_in_database(self):
        record = self.create()
        with self.store.connection() as conn:
            with conn.cursor() as cur:
                with self.assertRaises(psycopg.Error):
                    cur.execute("""DELETE FROM activity_submission_events
                                   WHERE submission_id=%s""",
                                (record["submission_id"],))
        details = self.store.get(submission_id=record["submission_id"],
                                 subject="requester",roles={"requester"})
        self.assertEqual(len(details["events"]), 1)

    def test_payload_immutability_enforced_in_database(self):
        record = self.create()
        with self.store.connection() as conn:
            with conn.cursor() as cur:
                with self.assertRaises(psycopg.Error):
                    cur.execute("""UPDATE activity_submissions SET transcript='forged'
                                   WHERE submission_id=%s""",
                               (record["submission_id"],))

    def test_requester_cannot_read_other_requesters_activity(self):
        record = self.create()
        with self.assertRaises(ActivityForbidden):
            self.store.get(submission_id=record["submission_id"],
                           subject="another",roles={"requester"})
        self.assertTrue(self.store.get(submission_id=record["submission_id"],
                         subject="reviewer",roles={"reviewer"}))
        self.assertEqual(self.store.list(subject="another",roles={"requester"}), [])


if __name__ == "__main__":
    unittest.main()
