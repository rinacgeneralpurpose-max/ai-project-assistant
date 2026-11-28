"""Fail-closed activation controls for separately credentialed Google Sheets writes.

No runtime credential is taken from the ambient read-only Google application
identity for mutation. Every permitted project must be explicitly allowlisted.
"""
import json
import os
import re


class WriterConfigurationError(RuntimeError):
    pass


WRITE_SCOPES = ("https://www.googleapis.com/auth/spreadsheets",)
READ_SCOPES = ("https://www.googleapis.com/auth/spreadsheets.readonly",)


def _true(name):
    return os.environ.get(name, "").strip().lower() == "true"


def project_allowlist():
    raw = os.environ.get("ACTIVITY_WRITE_PROJECT_IDS", "")
    ids = [item.strip() for item in raw.split(",")]
    if not raw.strip() or any(not item or len(item) > 100 for item in ids):
        return frozenset()
    if len(ids) != len(set(ids)) or len(ids) > 100:
        return frozenset()
    return frozenset(ids)


def target_sheet():
    reader = os.environ.get("GOOGLE_SHEET_ID", "").strip()
    writer = os.environ.get("ACTIVITY_WRITE_GOOGLE_SHEET_ID", "").strip()
    if not reader or not writer or reader != writer:
        raise WriterConfigurationError("Write target does not match the read-only project sheet")
    if len(writer) > 200 or not re.fullmatch(r"[A-Za-z0-9_-]+", writer):
        raise WriterConfigurationError("Invalid target spreadsheet ID")
    return writer


def writer_account_info():
    raw = os.environ.get("ACTIVITY_WRITER_SERVICE_ACCOUNT_JSON", "")
    expected = os.environ.get("ACTIVITY_WRITER_EXPECTED_EMAIL", "").strip()
    if not raw or len(raw) > 20000 or not expected:
        raise WriterConfigurationError("Dedicated writer credentials not configured")
    try:
        info = json.loads(raw)
    except (TypeError, ValueError):
        raise WriterConfigurationError("Dedicated writer credentials are malformed") from None
    if not isinstance(info, dict):
        raise WriterConfigurationError("Dedicated writer credentials are malformed")
    if (info.get("type") != "service_account" or
            info.get("client_email") != expected or
            not isinstance(info.get("private_key"), str) or
            "BEGIN PRIVATE KEY" not in info["private_key"] or
            info.get("token_uri") != "https://oauth2.googleapis.com/token"):
        raise WriterConfigurationError("Dedicated writer identity is invalid")
    if not expected.endswith(".gserviceaccount.com"):
        raise WriterConfigurationError("Writer must use a Google service account")
    return info


def write_switches_configured():
    """Configuration display only; actual write identity must also verify."""
    if not _true("ACTIVITY_WORKFLOW_ENABLED") or not _true("ACTIVITY_SHEETS_WRITE_ENABLED"):
        return False
    if not project_allowlist():
        return False
    try:
        target_sheet()
        writer_account_info()
        return True
    except WriterConfigurationError:
        return False


def require_write_permission(project_id):
    if not write_switches_configured():
        raise WriterConfigurationError("Activity writing is disabled or incomplete")
    if not isinstance(project_id, str) or project_id not in project_allowlist():
        raise WriterConfigurationError("Project is not allowlisted for Sheets writing")
    return target_sheet()


def _ambient_reader_email():
    from google.auth import default
    creds, _ = default(scopes=list(READ_SCOPES))
    email = getattr(creds, "service_account_email", None)
    if not isinstance(email, str) or not email.endswith(".gserviceaccount.com"):
        raise WriterConfigurationError("Read-only Google identity cannot be verified")
    return email


def dedicated_writer_session(*, credentials_factory=None, session_factory=None,
                             reader_email_factory=None):
    """Create a separate identity with explicit Sheets scope.

    Requires independently identifiable read-only and writer accounts. No
    fallback to google.auth.default(scopes=WRITE_SCOPES) is permitted.
    """
    info = writer_account_info()
    reader_email_factory = reader_email_factory or _ambient_reader_email
    try:
        reader_email = reader_email_factory()
    except WriterConfigurationError:
        raise
    except Exception:
        raise WriterConfigurationError("Read-only account verification failed") from None
    if not reader_email or info["client_email"] == reader_email:
        raise WriterConfigurationError("Writer and read-only Google identities must differ")
    if credentials_factory is None:
        from google.oauth2 import service_account
        credentials_factory = service_account.Credentials.from_service_account_info
    if session_factory is None:
        from google.auth.transport.requests import AuthorizedSession
        session_factory = AuthorizedSession
    try:
        credentials = credentials_factory(info, scopes=list(WRITE_SCOPES))
        return session_factory(credentials)
    except Exception:
        raise WriterConfigurationError("Dedicated writer credentials could not be initialized") from None


def safe_status():
    checks = {
        "workflow_switch": _true("ACTIVITY_WORKFLOW_ENABLED"),
        "sheets_write_switch": _true("ACTIVITY_SHEETS_WRITE_ENABLED"),
        "project_allowlist": bool(project_allowlist()),
        "target_match": False,
        "dedicated_writer_configured": False,
    }
    try:
        target_sheet()
        checks["target_match"] = True
    except WriterConfigurationError:
        pass
    try:
        writer_account_info()
        checks["dedicated_writer_configured"] = True
    except WriterConfigurationError:
        pass
    return checks
