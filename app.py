import os
import hmac
from flask import Flask, jsonify, request, send_from_directory
from sheets_readonly import verify_schema
from projects_readonly import get_projects
from dashboard_readonly import dashboard, activity_history
from update_preview import preview_update
from approval_readonly import create_review, validate_approval
from operations_readonly import list_operations, operation_detail
from activity_auth import enabled as activity_enabled, verify_google_token, verify_google_subject, require_role, IdentityDenied
from activity_workflow import ActivityWorkflow, write_enabled, WorkflowDisabled
from activity_store import ActivityConflict, ActivityMissing, ActivityForbidden
from activity_sheets import SheetConflict, SheetConfigurationError
from activity_writer_preflight import assess as activity_writer_preflight
from daily_update_store import DailyUpdateStore, DailyUpdateConflict

app = Flask(__name__)

@app.get("/ui")
def read_only_dashboard_ui():
    response = send_from_directory(app.static_folder, "dashboard.html")
    response.headers["Cache-Control"] = "no-store"
    response.headers["Content-Security-Policy"] = (
        "default-src 'none'; script-src 'self'; style-src 'self'; "
        "connect-src 'self'; img-src 'self'; base-uri 'none'; "
        "form-action 'none'; frame-ancestors 'none'")
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["Referrer-Policy"] = "no-referrer"
    return response


@app.get("/activity")
def activity_workspace_ui():
    response = send_from_directory(app.static_folder, "activity.html")
    response.headers["Cache-Control"] = "no-store"
    response.headers["Content-Security-Policy"] = (
        "default-src 'none'; script-src 'self' https://accounts.google.com/gsi/client; "
        "style-src 'self' https://accounts.google.com; "
        "connect-src 'self' https://accounts.google.com; "
        "frame-src https://accounts.google.com; "
        "img-src 'self' data: https://*.googleusercontent.com; "
        "base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["Referrer-Policy"] = "no-referrer"
    return response


@app.get("/health")
def health():
    return jsonify(status="ok", service="ai-project-assistant",
                   writes_enabled=write_enabled(),
                   activity_workflow_enabled=activity_enabled())

@app.get("/")
def index():
    return jsonify(service="ai-project-assistant",
                   mode="controlled-activity" if write_enabled() else "read-only-verification",
                   writes_enabled=write_enabled())

@app.get("/verify-sheets")
def verify_sheets():
    try:
        return jsonify(verify_schema())
    except Exception:
        app.logger.exception("Google Sheets verification failed")
        return jsonify(status="error", reason="Verification failed. Check Render logs."), 500

@app.get("/api/projects")
def projects():
    secret = os.environ.get("PROJECT_API_KEY", "")
    supplied = request.headers.get("X-API-Key", "")
    if not secret:
        return jsonify(status="unavailable", reason="PROJECT_API_KEY not configured"), 503
    if not supplied or not hmac.compare_digest(secret, supplied):
        return jsonify(status="unauthorized"), 401
    try:
        limit = int(request.args.get("limit", "50"))
        offset = int(request.args.get("offset", "0"))
    except ValueError:
        return jsonify(status="invalid_request", reason="limit and offset must be integers"), 400
    if not (1 <= limit <= 100) or offset < 0:
        return jsonify(status="invalid_request", reason="limit must be 1-100 and offset >= 0"), 400
    try:
        result = get_projects(limit=limit, offset=offset)
        response = jsonify(result)
        response.headers["Cache-Control"] = "no-store"
        return response
    except Exception:
        app.logger.exception("Project data read failed")
        return jsonify(status="error", reason="Unable to read projects. Check Render logs."), 500


def _authorized():
    secret = os.environ.get("PROJECT_API_KEY", "")
    supplied = request.headers.get("X-API-Key", "")
    return bool(secret and supplied and hmac.compare_digest(secret, supplied))

def _api_response(payload):
    response = jsonify(payload)
    response.headers["Cache-Control"] = "no-store"
    return response

@app.get("/api/dashboard")
def dashboard_api():
    if not os.environ.get("PROJECT_API_KEY"):
        return _api_response({"status": "unavailable"}), 503
    if not _authorized():
        return _api_response({"status": "unauthorized"}), 401
    try:
        return _api_response(dashboard())
    except Exception:
        app.logger.exception("Dashboard read failed")
        return _api_response({"status": "error", "reason": "Dashboard unavailable. Check Render logs."}), 500

@app.get("/api/activities")
def activities_api():
    if not os.environ.get("PROJECT_API_KEY"):
        return _api_response({"status": "unavailable"}), 503
    if not _authorized():
        return _api_response({"status": "unauthorized"}), 401
    try:
        limit = int(request.args.get("limit", "50"))
        offset = int(request.args.get("offset", "0"))
    except ValueError:
        return _api_response({"status": "invalid_request", "reason": "limit and offset must be integers"}), 400
    if not (1 <= limit <= 100) or offset < 0:
        return _api_response({"status": "invalid_request", "reason": "limit must be 1-100 and offset >= 0"}), 400
    try:
        return _api_response(activity_history(
            project_id=request.args.get("project_id"), limit=limit, offset=offset))
    except Exception:
        app.logger.exception("Activity History read failed")
        return _api_response({"status": "error", "reason": "Activity History unavailable. Check Render logs."}), 500

@app.post("/api/updates/preview")
def update_preview_api():
    if not os.environ.get("PROJECT_API_KEY"):
        return _api_response({"status": "unavailable"}), 503
    if not _authorized():
        return _api_response({"status": "unauthorized"}), 401
    if not request.is_json or request.content_length is not None and request.content_length > 12000:
        return _api_response({"status": "invalid_request", "reason": "JSON body required (max 12 KB)"}), 400
    try:
        payload, status_code = preview_update(request.get_json(silent=True))
        return _api_response(payload), status_code
    except Exception:
        app.logger.exception("Update preview failed")
        return _api_response({"status": "error", "reason": "Preview unavailable. Check Render logs."}), 500


def _approval_request(handler):
    if not os.environ.get("PROJECT_API_KEY"):
        return _api_response({"status": "unavailable"}), 503
    if not _authorized():
        return _api_response({"status": "unauthorized"}), 401
    if not request.is_json or request.content_length is None or request.content_length > 12000:
        return _api_response({"status": "invalid_request", "reason": "JSON body with Content-Length required (max 12 KB)"}), 400
    try:
        payload, code = handler(request.get_json(silent=True))
        return _api_response(payload), code
    except Exception:
        app.logger.exception("Approval validation failed")
        return _api_response({"status": "error", "reason": "Approval validation unavailable. Check Render logs."}), 500

@app.post("/api/updates/review")
def review_api():
    return _approval_request(create_review)

@app.post("/api/updates/validate-approval")
def validate_approval_api():
    return _approval_request(validate_approval)


def _read_only_db_configured():
    return bool(os.environ.get("READONLY_DATABASE_URL", ""))


@app.get("/api/operations")
def operations_api():
    if not os.environ.get("PROJECT_API_KEY"):
        return _api_response({"status": "unavailable"}), 503
    if not _authorized():
        return _api_response({"status": "unauthorized"}), 401
    if not _read_only_db_configured():
        return _api_response({"status": "unavailable", "reason": "Read-only database not configured"}), 503
    try:
        limit = request.args.get("limit", "50")
        project_id = request.args.get("project_id")
        result = list_operations(
            dsn=os.environ["READONLY_DATABASE_URL"],
            project_id=project_id, limit=limit)
        return _api_response(result)
    except ValueError:
        return _api_response({"status": "invalid_request"}), 400
    except Exception:
        app.logger.exception("Read-only operation listing failed")
        return _api_response({"status": "error", "reason": "Operation status unavailable"}), 500


@app.get("/api/operations/<operation_id>")
def operation_detail_api(operation_id):
    if not os.environ.get("PROJECT_API_KEY"):
        return _api_response({"status": "unavailable"}), 503
    if not _authorized():
        return _api_response({"status": "unauthorized"}), 401
    if not _read_only_db_configured():
        return _api_response({"status": "unavailable", "reason": "Read-only database not configured"}), 503
    try:
        result = operation_detail(
            dsn=os.environ["READONLY_DATABASE_URL"],
            operation_id=operation_id)
        if result is None:
            return _api_response({"status": "not_found"}), 404
        return _api_response(result)
    except ValueError:
        return _api_response({"status": "invalid_request"}), 400
    except Exception:
        app.logger.exception("Read-only operation detail failed")
        return _api_response({"status": "error", "reason": "Operation detail unavailable"}), 500

# Phase 2: OIDC-authenticated activity intake, review, applying and recovery.
# This does not use the legacy shared PROJECT_API_KEY as write authorization.
@app.get("/api/activity/config")
def activity_config_api():
    # The OAuth client ID is public; database URLs, OIDC tokens and allowlist
    # membership are not. Readiness flags contain no secret values.
    return _api_response({
        "status": "ok",
        "enabled": activity_enabled(),
        "sheets_writes_enabled": write_enabled(),
        "google_client_id": os.environ.get("ACTIVITY_GOOGLE_CLIENT_ID", ""),
        "database_configured": bool(os.environ.get("ACTIVITY_DATABASE_URL")),
        "requester_allowlist_configured": bool(os.environ.get(
            "ACTIVITY_REQUESTER_SUBJECTS", "").strip()),
        "reviewer_allowlist_configured": bool(os.environ.get(
            "ACTIVITY_REVIEWER_SUBJECTS", "").strip()),
    })


@app.get("/api/activity/identity")
def activity_identity_enrollment_api():
    # Enrollment-only endpoint: verifies the caller's Google ID token and
    # returns just its subject. Never grants roles or activity DB access.
    authorization = request.headers.get("Authorization", "")
    if not authorization.startswith("Bearer ") or len(authorization) > 12007:
        return _api_response({"status": "forbidden"}), 403
    try:
        subject = verify_google_subject(authorization[7:])
    except IdentityDenied:
        return _api_response({"status": "forbidden"}), 403
    return _api_response({"status": "verified", "subject": subject})



def _activity_identity(role=None):
    if not activity_enabled() or not os.environ.get("ACTIVITY_DATABASE_URL"):
        raise WorkflowDisabled("Activity workflow unavailable")
    auth = request.headers.get("Authorization", "")
    if not auth.startswith("Bearer ") or len(auth) > 12007:
        raise IdentityDenied("Verified Google ID token required")
    identity = verify_google_token(auth[7:])
    if role:
        require_role(identity, role)
    return identity


def _activity_payload():
    if (not request.is_json or request.content_length is None
            or request.content_length > 12000):
        raise ValueError("JSON request body with Content-Length up to 12 KB required")
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        raise ValueError("JSON object required")
    return data


def _activity_call(handler):
    if not activity_enabled() or not os.environ.get("ACTIVITY_DATABASE_URL"):
        return _api_response({"status": "unavailable"}), 503
    try:
        return _api_response(handler())
    except WorkflowDisabled:
        return _api_response({"status": "unavailable"}), 503
    except (IdentityDenied, ActivityForbidden):
        return _api_response({"status": "forbidden"}), 403
    except ActivityMissing:
        return _api_response({"status": "not_found"}), 404
    except (ActivityConflict, SheetConflict):
        return _api_response({"status": "conflict"}), 409
    except (ValueError, SheetConfigurationError):
        return _api_response({"status": "invalid_request"}), 400
    except Exception:
        app.logger.exception("Controlled activity operation failed")
        return _api_response({"status": "error"}), 500


@app.get("/api/activity/me")
def activity_me_api():
    def details():
        identity = _activity_identity()
        return {"status": "ok", "subject": identity.subject,
                "roles": sorted(identity.roles),
                "sheets_writes_enabled": write_enabled()}
    return _activity_call(details)


@app.get("/api/activity/writer-preflight")
def activity_writer_preflight_api():
    """Authenticated, read-only inspection of dedicated writer configuration."""
    def inspect():
        _activity_identity("applier")
        return activity_writer_preflight()
    return _activity_call(inspect)


@app.get("/api/activity/requests")
def activity_list_api():
    return _activity_call(lambda: ActivityWorkflow().list(
        _activity_identity(), state=request.args.get("status"),
        limit=request.args.get("limit", "50")))


@app.post("/api/activity/requests")
def activity_submit_api():
    def submit():
        result = ActivityWorkflow().submit(_activity_identity("requester"),
                                            _activity_payload())
        return result
    return _activity_call(submit)


@app.get("/api/activity/requests/<submission_id>")
def activity_detail_api(submission_id):
    return _activity_call(lambda: ActivityWorkflow().detail(
        _activity_identity(), submission_id))


@app.post("/api/activity/requests/<submission_id>/review")
def activity_review_api(submission_id):
    return _activity_call(lambda: ActivityWorkflow().decide(
        _activity_identity("reviewer"), submission_id, _activity_payload()))


@app.post("/api/activity/requests/<submission_id>/apply")
def activity_apply_api(submission_id):
    def apply():
        identity = _activity_identity("applier")
        if not write_enabled():
            raise WorkflowDisabled("Sheets write switch is disabled")
        _activity_payload()
        return ActivityWorkflow().apply(identity, submission_id)
    return _activity_call(apply)


@app.post("/api/activity/requests/<submission_id>/reconcile")
def activity_reconcile_api(submission_id):
    def reconcile():
        identity = _activity_identity("recovery")
        if not write_enabled():
            raise WorkflowDisabled("Sheets write switch is disabled")
        return ActivityWorkflow().recover(identity, submission_id,
                                          _activity_payload())
    return _activity_call(reconcile)



@app.get("/daily-update")
def daily_update_ui():
    response = send_from_directory(app.static_folder, "daily-update.html")
    response.headers["Cache-Control"] = "no-store"
    response.headers["Content-Security-Policy"] = (
        "default-src 'none'; script-src 'self' https://accounts.google.com/gsi/client; "
        "style-src 'self' https://accounts.google.com; "
        "connect-src 'self' https://accounts.google.com; "
        "frame-src https://accounts.google.com; "
        "img-src 'self' data: https://*.googleusercontent.com; "
        "base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["Referrer-Policy"] = "no-referrer"
    return response


@app.route("/api/daily-updates", methods=["GET", "POST"])
def daily_updates_api():
    # Phase 4 daily notes are separate from reviewed Project Master mutations.
    # No schema change runs at startup; the restricted runtime role needs
    # explicit SELECT/INSERT on the new daily_project_updates table.
    if not activity_enabled() or not os.environ.get("ACTIVITY_DATABASE_URL"):
        return _api_response({"status": "unavailable"}), 503
    if os.environ.get("DAILY_UPDATES_ENABLED", "").lower() != "true":
        return _api_response({"status": "unavailable"}), 503
    try:
        identity = _activity_identity("requester")
        store = DailyUpdateStore(os.environ["ACTIVITY_DATABASE_URL"])
        if request.method == "POST":
            return _api_response(store.save(identity.subject, _activity_payload()))
        return _api_response(store.list(identity.subject, request.args.get("limit", "50")))
    except (IdentityDenied, ActivityForbidden):
        return _api_response({"status": "forbidden"}), 403
    except DailyUpdateConflict:
        return _api_response({"status": "conflict"}), 409
    except ValueError:
        return _api_response({"status": "invalid_request"}), 400
    except Exception:
        app.logger.exception("Daily update database operation failed")
        return _api_response({"status": "error"}), 500


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=int(os.environ.get("PORT", "10000")))
