"""Google sign-in enrollment works before activity permission activation."""
import os
import unittest
from unittest.mock import patch

from app import app
from activity_auth import IdentityDenied, verify_google_subject, verify_google_token


def mock_google(token, audience):
    return {
        "sub": "google-subject-verified",
        "iss": "https://accounts.google.com",
        "aud": audience,
        "email_verified": True,
    }


class ActivityOnboardingTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_public_config_has_flags_not_database_secrets(self):
        with patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED": "false",
            "ACTIVITY_GOOGLE_CLIENT_ID": "public-client-id",
            "ACTIVITY_DATABASE_URL": "postgresql://private-secret",
            "ACTIVITY_REQUESTER_SUBJECTS": "subject-1",
            "ACTIVITY_REVIEWER_SUBJECTS": "subject-2",
            "ACTIVITY_SHEETS_WRITE_ENABLED": "false",
        }, clear=True):
            result = self.client.get("/api/activity/config")
            self.assertEqual(result.status_code, 200)
            self.assertFalse(result.json["enabled"])
            self.assertFalse(result.json["sheets_writes_enabled"])
            self.assertEqual(result.json["google_client_id"], "public-client-id")
            self.assertTrue(result.json["database_configured"])
            self.assertTrue(result.json["requester_allowlist_configured"])
            self.assertTrue(result.json["reviewer_allowlist_configured"])
            self.assertNotIn("private-secret", result.get_data(as_text=True))
            self.assertIn("no-store", result.headers["Cache-Control"])

    def test_identity_endpoint_requires_google_token(self):
        with patch.dict(os.environ, {"ACTIVITY_GOOGLE_CLIENT_ID": "client"}, clear=True):
            self.assertEqual(self.client.get("/api/activity/identity").status_code, 403)
            self.assertEqual(self.client.get("/api/activity/identity",
                headers={"X-API-Key": "old-key"}).status_code, 403)

    def test_verified_identity_enrollment_does_not_require_activity_roles(self):
        with patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED": "false",
            "ACTIVITY_GOOGLE_CLIENT_ID": "public-client-id",
        }, clear=True):
            self.assertEqual(verify_google_subject(
                "signed-token", verifier=mock_google), "google-subject-verified")
            with self.assertRaises(IdentityDenied):
                verify_google_token("signed-token", verifier=mock_google)
            with patch("app.verify_google_subject", return_value="google-subject-verified") as verifier:
                response = self.client.get("/api/activity/identity",
                    headers={"Authorization": "Bearer signed-token"})
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.json, {
                "status": "verified", "subject": "google-subject-verified"
            })
            verifier.assert_called_once_with("signed-token")
            self.assertIn("no-store", response.headers["Cache-Control"])

    def test_bad_issuer_and_unverified_email_denied(self):
        with patch.dict(os.environ, {"ACTIVITY_GOOGLE_CLIENT_ID": "client"}, clear=True):
            with self.assertRaises(IdentityDenied):
                verify_google_subject("token", verifier=lambda t, a: {
                    **mock_google(t, a), "iss": "https://example.com"})
            with self.assertRaises(IdentityDenied):
                verify_google_subject("token", verifier=lambda t, a: {
                    **mock_google(t, a), "email_verified": False})

    def test_authorized_role_requirements_unchanged(self):
        with patch.dict(os.environ, {
            "ACTIVITY_WORKFLOW_ENABLED": "true",
            "ACTIVITY_GOOGLE_CLIENT_ID": "public-client-id",
            "ACTIVITY_REQUESTER_SUBJECTS": "google-subject-verified",
        }, clear=True):
            result = verify_google_token("token", verifier=mock_google)
            self.assertEqual(result.roles, frozenset({"requester"}))
            self.assertEqual(result.subject, "google-subject-verified")

    def test_ui_has_setup_and_microphone_accessibility(self):
        response = self.client.get("/activity")
        self.assertEqual(response.status_code, 200)
        for name in ["setupHelp", "identityHelp", "speechStatus",
                     "googleButton", "dictate"]:
            self.assertIn(('id="' + name + '"').encode(), response.data)


if __name__ == "__main__":
    unittest.main()
