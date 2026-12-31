"""Unit tests for v0.9.1 backend pooling, session caching, and IST boundaries."""
import os
import sys
import unittest
from datetime import datetime, timezone
from unittest.mock import MagicMock, patch

import activity_sheets
import activity_store
import dashboard_readonly
import projects_readonly


class ActivityStorePoolingTests(unittest.TestCase):
    def tearDown(self):
        activity_store._POOLS.clear()

    def test_custom_connect_bypasses_pool(self):
        custom_conn = MagicMock()
        connect_fn = MagicMock(return_value=custom_conn)
        store = activity_store.ActivityStore("postgresql://example/db", connect=connect_fn)

        with patch.object(activity_store, "_get_pool") as mock_get_pool:
            conn = store.connection()

        self.assertIs(conn, custom_conn)
        connect_fn.assert_called_once_with(
            "postgresql://example/db", connect_timeout=5, autocommit=True
        )
        mock_get_pool.assert_not_called()

    def test_pool_reused_per_dsn(self):
        fake_pool = MagicMock()
        fake_module = MagicMock()
        fake_module.ConnectionPool.return_value = fake_pool

        with patch.dict(sys.modules, {"psycopg_pool": fake_module}):
            pool_a = activity_store._get_pool("postgresql://example/a")
            pool_a_again = activity_store._get_pool("postgresql://example/a")
            pool_b = activity_store._get_pool("postgresql://example/b")

        self.assertIs(pool_a, pool_a_again)
        self.assertIs(pool_b, fake_pool)
        self.assertEqual(fake_module.ConnectionPool.call_count, 2)

    def test_falls_back_to_psycopg_connect_when_pool_missing(self):
        fallback_conn = MagicMock()
        store = activity_store.ActivityStore("postgresql://example/db")
        store._connect = MagicMock(return_value=fallback_conn)

        with patch.object(activity_store, "_get_pool", side_effect=ImportError("no pool")):
            conn = store.connection()

        self.assertIs(conn, fallback_conn)
        store._connect.assert_called_once_with(
            "postgresql://example/db", connect_timeout=5, autocommit=True
        )


class ProjectsSessionCacheTests(unittest.TestCase):
    def setUp(self):
        projects_readonly._cached_session = None

    def tearDown(self):
        projects_readonly._cached_session = None

    def test_reuses_authorized_session_across_calls(self):
        mock_response = MagicMock()
        mock_response.json.return_value = {"values": [projects_readonly.HEADERS]}
        mock_response.raise_for_status.return_value = None

        mock_session = MagicMock()
        mock_session.get.return_value = mock_response

        with patch.dict(os.environ, {"GOOGLE_SHEET_ID": "sheet-123"}), \
                patch.object(projects_readonly, "default", return_value=(MagicMock(), "proj")) as mock_default, \
                patch.object(projects_readonly, "AuthorizedSession", return_value=mock_session) as mock_auth_session:
            first = projects_readonly.get_projects(limit=10, offset=0)
            second = projects_readonly.get_projects(limit=10, offset=0)

        self.assertEqual(first["status"], "ok")
        self.assertEqual(second["status"], "ok")
        mock_default.assert_called_once()
        mock_auth_session.assert_called_once()
        self.assertEqual(mock_session.get.call_count, 2)


class BackendIstTimezoneTests(unittest.TestCase):
    def test_dashboard_uses_ist_date_at_midnight_boundary(self):
        # 2026-12-30 20:00 UTC is 2026-12-31 01:30 IST.
        fake_now_utc = datetime(2026, 12, 30, 20, 0, tzinfo=timezone.utc)
        projects = [
            {
                "Project ID": "P-1", "Client": "A", "Project Name": "Due Today IST",
                "Current Stage": "Lead", "Opportunity Status": "Open",
                "Next Action": "Call client", "Next Due Date": "31/12/2026", "Owner": "Rep",
            },
            {
                "Project ID": "P-2", "Client": "B", "Project Name": "Overdue IST",
                "Current Stage": "Lead", "Opportunity Status": "Open",
                "Next Action": "Follow up", "Next Due Date": "30/12/2026", "Owner": "Rep",
            },
        ]

        class FakeDatetime(datetime):
            @classmethod
            def now(cls, tz=None):
                return fake_now_utc.astimezone(tz) if tz else fake_now_utc.replace(tzinfo=None)

        with patch.object(dashboard_readonly, "datetime", FakeDatetime), \
                patch.object(dashboard_readonly, "get_projects", return_value={"total": 2, "projects": projects}):
            result = dashboard_readonly.dashboard()

        self.assertEqual(result["due_today_count"], 1)
        self.assertEqual(result["due_today"][0]["project_id"], "P-1")
        self.assertEqual(result["overdue_count"], 1)
        self.assertEqual(result["overdue"][0]["project_id"], "P-2")

    def test_activity_sheet_writer_writes_last_updated_in_ist(self):
        # 2026-12-30 20:00 UTC is 2026-12-31 01:30 IST.
        fake_now_utc = datetime(2026, 12, 30, 20, 0, tzinfo=timezone.utc)

        class FakeDatetime(datetime):
            @classmethod
            def now(cls, tz=None):
                return fake_now_utc.astimezone(tz) if tz else fake_now_utc.replace(tzinfo=None)

        master_headers = list(activity_sheets.HEADERS)
        master_row = [""] * len(master_headers)
        master_row[0] = "P-CANARY"
        master_row[master_headers.index("Current Stage")] = "Lead"
        master_row[master_headers.index("Next Action")] = "Old"
        history_headers = list(activity_sheets.REQUIRED["Activity History"])

        posted = {}
        fake_session = MagicMock()

        def fake_get(url, params=None, timeout=None):
            resp = MagicMock()
            resp.raise_for_status.return_value = None
            if params:
                resp.json.return_value = {
                    "sheets": [
                        {"properties": {"sheetId": 1, "title": "Project Master"}},
                        {"properties": {"sheetId": 2, "title": "Activity History"}},
                    ]
                }
            elif "Activity%20History" in url and "A1" in url:
                resp.json.return_value = {"values": [history_headers]}
            elif "Activity%20History" in url:
                resp.json.return_value = {"values": [["Activity ID"]]}
            else:
                resp.json.return_value = {"values": [master_headers, master_row]}
            return resp

        def fake_post(url, json=None, timeout=None):
            posted["requests"] = json["requests"]
            resp = MagicMock()
            resp.raise_for_status.return_value = None
            resp.json.return_value = {"replies": [{} for _ in json["requests"]]}
            return resp

        fake_session.get.side_effect = fake_get
        fake_session.post.side_effect = fake_post

        writer = activity_sheets.ActivitySheetWriter(
            session=fake_session, spreadsheet_id="sheet-123"
        )
        record = {
            "submission_id": "sub-1",
            "project_id": "P-CANARY",
            "requester_sub": "user-1",
            "transcript": "Updated next action",
            "changes": {"Next Action": "New"},
            "expected_values": {"Next Action": "Old"},
        }
        with patch.object(activity_sheets, "require_write_permission", return_value="sheet-123"), \
                patch.object(activity_sheets, "datetime", FakeDatetime):
            outcome = writer.batch_update(record)

        self.assertTrue(outcome["confirmed"])
        last_updated_col = master_headers.index("Last Updated")
        last_updated_reqs = [
            req["updateCells"] for req in posted["requests"]
            if "updateCells" in req and req["updateCells"]["start"]["columnIndex"] == last_updated_col
        ]
        self.assertEqual(len(last_updated_reqs), 1)
        written_value = last_updated_reqs[0]["rows"][0]["values"][0]["userEnteredValue"]["stringValue"]
        self.assertEqual(written_value, "31/12/2026")


if __name__ == "__main__":
    unittest.main()
