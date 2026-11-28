import unittest
from pathlib import Path
from app import app


class ProjectDrilldownTests(unittest.TestCase):
    def test_detail_panel_is_hidden_by_default(self):
        response = app.test_client().get("/ui")
        self.assertEqual(response.status_code, 200)
        self.assertIn(b'id="detailPanel" hidden', response.data)
        self.assertIn(b'id="projectActivities"', response.data)
        self.assertIn(b'id="projectOperations"', response.data)

    def test_project_drilldown_uses_authenticated_readonly_endpoints(self):
        js = Path("static/dashboard.js").read_text(encoding="utf-8")
        self.assertIn('get("/api/activities?limit=50&offset=0&project_id=" + encoded, token)', js)
        self.assertIn('get("/api/operations?limit=50&project_id=" + encoded, token)', js)
        self.assertIn("encodeURIComponent(id)", js)
        self.assertIn("selectionGeneration", js)
        self.assertNotIn("innerHTML", js)
        self.assertNotIn("localStorage", js)
        self.assertNotIn("sessionStorage", js)

    def test_readonly_get_boundary_and_preview_only_post(self):
        js = Path("static/dashboard.js").read_text(encoding="utf-8")
        self.assertIn('method: "GET"', js)
        self.assertIn('method: "POST"', js)
        self.assertIn('"/api/updates/preview"', js)
        self.assertNotIn('"/api/updates/review"', js)


if __name__ == "__main__":
    unittest.main()
