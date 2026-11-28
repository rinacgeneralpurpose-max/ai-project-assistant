"""End-to-end signed review validation contract; all flows remain non-persistent."""
import unittest
from pathlib import Path
from unittest.mock import patch
from app import app

PROJECT = {
    "Project ID": "1", "Client": "Example", "Project Name": "Trial",
    "Next Action": "Old action", "Current Stage": "Open"
}
BASE = {
    "project_id": "1", "transcript": "Client meeting follow-up",
    "changes": {"Next Action": "Send quotation"}
}


class SignedReviewWorkspaceTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.env = patch.dict("os.environ", {
            "PROJECT_API_KEY": "private-api-key",
            "APPROVAL_SIGNING_KEY": "s" * 64,
        })
        self.env.start()
        self.projects = patch("update_preview.get_projects",
                              return_value={"projects": [dict(PROJECT)], "total": 1})
        self.projects.start()

    def tearDown(self):
        self.projects.stop()
        self.env.stop()

    def post(self, path, payload, authorized=True):
        headers = {"X-API-Key": "private-api-key"} if authorized else {}
        return self.client.post(path, json=payload, headers=headers)

    def test_signed_review_validates_without_persistence(self):
        preview = self.post("/api/updates/preview", BASE)
        self.assertEqual(preview.status_code, 200)
        self.assertIs(preview.json["writes_enabled"], False)
        review = self.post("/api/updates/review", BASE)
        self.assertEqual(review.status_code, 200)
        self.assertIs(review.json["writes_enabled"], False)
        self.assertTrue(review.json["review_token"])
        result = self.post("/api/updates/validate-approval", {
            "approve": True, "review_token": review.json["review_token"]
        })
        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.json["status"], "approval_validated")
        self.assertIs(result.json["writes_enabled"], False)
        self.assertEqual(PROJECT["Next Action"], "Old action")

    def test_review_requires_api_key(self):
        self.assertEqual(self.post("/api/updates/review", BASE, authorized=False).status_code, 401)
        self.assertEqual(self.post("/api/updates/validate-approval", {
            "approve": True, "review_token": "invalid"
        }, authorized=False).status_code, 401)

    def test_explicit_approval_required(self):
        review = self.post("/api/updates/review", BASE)
        result = self.post("/api/updates/validate-approval", {
            "approve": False, "review_token": review.json["review_token"]
        })
        self.assertEqual(result.status_code, 400)

    def test_conflict_after_project_changed(self):
        review = self.post("/api/updates/review", BASE)
        self.projects.stop()
        self.projects = patch("update_preview.get_projects",
            return_value={"projects": [{**PROJECT, "Next Action": "Changed"}], "total": 1})
        self.projects.start()
        result = self.post("/api/updates/validate-approval", {
            "approve": True, "review_token": review.json["review_token"]
        })
        self.assertEqual(result.status_code, 409)
        self.assertEqual(result.json["status"], "conflict")

    def test_review_ui_does_not_persist_credentials_or_tokens(self):
        html = self.client.get("/ui")
        self.assertEqual(html.status_code, 200)
        for control in ("createReview", "validateReview", "discardReview", "reviewStatus"):
            self.assertIn(('id="' + control + '"').encode(), html.data)
        js = Path("static/dashboard.js").read_text(encoding="utf-8")
        for endpoint in ("/api/updates/preview", "/api/updates/review",
                         "/api/updates/validate-approval"):
            self.assertIn(endpoint, js)
        self.assertNotIn("localStorage", js)
        self.assertNotIn("sessionStorage", js)
        self.assertNotIn("innerHTML", js)
        self.assertIn("draftRevision", js)
        self.assertIn("discardReview(", js)


if __name__ == "__main__":
    unittest.main()
