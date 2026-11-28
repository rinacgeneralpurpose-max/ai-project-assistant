"""Milestone batch contract tests: UI wiring and existing preview security boundary."""
import unittest
from pathlib import Path
from unittest.mock import patch
from app import app
from update_preview import preview_update


class ActivityWorkspaceTests(unittest.TestCase):
    def test_all_controls_exist(self):
        response = app.test_client().get("/ui")
        self.assertEqual(response.status_code, 200)
        for identifier in (
            "stageFilter", "ownerFilter", "exportProjects", "draftTranscript",
            "draftStage", "draftStatus", "draftLatest", "draftAction",
            "draftDue", "previewDraft", "clearDraft", "draftPreview",
            "dueToday", "upcomingActions", "moreProjectActivities"
        ):
            with self.subTest(identifier=identifier):
                self.assertIn(('id="' + identifier + '"').encode(), response.data)

    def test_preview_requires_api_key(self):
        with patch.dict("os.environ", {"PROJECT_API_KEY": "secret"}):
            response = app.test_client().post("/api/updates/preview", json={
                "project_id": "1", "transcript": "Meeting",
                "changes": {"Next Action": "Call client"}})
        self.assertEqual(response.status_code, 401)

    def test_preview_is_non_persistent(self):
        project = {"Project ID": "1", "Client": "Test", "Project Name": "Example",
                   "Next Action": "Old"}
        with patch("update_preview.get_projects", return_value={
            "projects": [project], "total": 1}):
            result, code = preview_update({
                "project_id": "1", "transcript": "Meeting notes",
                "changes": {"Next Action": "Call client"}})
        self.assertEqual(code, 200)
        self.assertEqual(result["status"], "review_required")
        self.assertIs(result["writes_enabled"], False)
        self.assertEqual(result["proposed_changes"]["Next Action"]["current"], "Old")

    def test_browser_key_is_not_persisted(self):
        script = Path("static/dashboard.js").read_text(encoding="utf-8")
        self.assertNotIn("localStorage", script)
        self.assertNotIn("sessionStorage", script)
        self.assertNotIn("innerHTML", script)
        self.assertIn('"/api/updates/preview"', script)
        self.assertIn("selectedProjectId", script)
        self.assertIn("encodeURIComponent(selectedProjectId)", script)
        self.assertIn("URL.createObjectURL", script)
        self.assertIn("visibleProjects()", script)
        self.assertIn("formula execution", script)


if __name__ == "__main__":
    unittest.main()
