import unittest
from app import app


class DashboardPageTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_dashboard_is_readonly_and_no_store(self):
        response = self.client.get("/ui")
        self.assertEqual(response.status_code, 200)
        self.assertIn(b"AI Project Assistant", response.data)
        self.assertIn(b"Controlled activity workflow", response.data)
        self.assertIn("no-store", response.headers["Cache-Control"])
        self.assertIn("default-src 'none'", response.headers["Content-Security-Policy"])
        self.assertIn("connect-src 'self'", response.headers["Content-Security-Policy"])

    def test_static_dashboard_assets_exist(self):
        for name in ("dashboard.js", "dashboard.css"):
            with self.subTest(name=name):
                response = self.client.get("/static/" + name)
                self.assertEqual(response.status_code, 200)

    def test_dashboard_script_has_no_browser_persistence(self):
        with open("static/dashboard.js", encoding="utf-8") as stream:
            script = stream.read()
        self.assertNotIn("localStorage", script)
        self.assertNotIn("sessionStorage", script)
        self.assertNotIn("innerHTML", script)
        self.assertIn('method: "POST"', script)
        self.assertIn('"/api/updates/preview"', script)
        self.assertIn('"/api/updates/review"', script)
        self.assertIn('"/api/updates/validate-approval"', script)
        self.assertIn('method: "GET"', script)
        self.assertIn("Promise.allSettled", script)

    def test_health_remains_readonly(self):
        response = self.client.get("/health")
        self.assertEqual(response.status_code, 200)
        self.assertIs(response.json["writes_enabled"], False)


if __name__ == "__main__":
    unittest.main()
