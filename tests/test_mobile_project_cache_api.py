"""Phase 5 mobile project-cache API must not accept shared dashboard API keys."""
import os
import unittest
from unittest.mock import patch

from activity_auth import Identity, IdentityDenied
import app as application


class MobileProjectsTests(unittest.TestCase):
    def setUp(self):
        self.client = application.app.test_client()
        self.env = patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED": "true",
            "ACTIVITY_DATABASE_URL": "test-only-not-a-real-dsn",
        })
        self.env.start()

    def tearDown(self):
        self.env.stop()

    def test_requester_only_and_private_fields_stripped(self):
        data = {"total": 1, "projects": [{
            "Project ID": "1", "Client": "Sun Pharma",
            "Project Name": "Expansion", "Next Action": "Send quote",
            "Current Stage": "Discussion", "Next Due Date": "20/12/2026",
            "Order Value INR": "PRIVATE"
        }]}
        with patch.object(application, "_activity_identity",
                          return_value=Identity("requester-1", frozenset({"requester"}))), \
             patch.object(application, "get_projects", return_value=data):
            response = self.client.get("/api/activity/projects?limit=10&offset=0")
        self.assertEqual(response.status_code, 200)
        payload = response.get_json()
        self.assertEqual(payload["projects"][0]["Project ID"], "1")
        self.assertNotIn("Order Value INR", payload["projects"][0])

    def test_anonymous_or_unauthorized_blocked(self):
        with patch.object(application, "_activity_identity",
                          side_effect=IdentityDenied("not authorized")), \
             patch.object(application, "get_projects") as get_projects:
            response = self.client.get("/api/activity/projects",
                headers={"X-API-Key": "dashboard-key-not-accepted"})
        self.assertEqual(response.status_code, 403)
        get_projects.assert_not_called()

    def test_bad_pagination_rejected_before_google_sheets_call(self):
        with patch.object(application, "_activity_identity",
                          return_value=Identity("requester", frozenset({"requester"}))), \
             patch.object(application, "get_projects") as get_projects:
            response = self.client.get("/api/activity/projects?limit=999")
        self.assertEqual(response.status_code, 400)
        get_projects.assert_not_called()


if __name__ == "__main__":
    unittest.main()
