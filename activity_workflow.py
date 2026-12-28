"""Controlled activity workflow: verified actors, review, opt-in Sheets apply and recovery.

All persistent changes are audited in PostgreSQL. Sheets writes require an
additional explicit opt-in and a dedicated writer credential.
"""
import os
import uuid
from datetime import datetime

from activity_auth import require_role
from activity_store import ActivityStore, ActivityConflict, payload_digest
from activity_sheets import ActivitySheetWriter, SheetConflict
from activity_write_security import (write_switches_configured,
                                     require_write_permission, WriterConfigurationError)
from update_preview import preview_update

MAX_NOTE = 1000


class WorkflowDisabled(RuntimeError):
    pass


def write_enabled():
    # A boolean switch alone is never sufficient to make writes possible.
    return write_switches_configured()


class ActivityWorkflow:
    def __init__(self, *, store=None, writer_factory=None, preview=None):
        self.store = store or ActivityStore(os.environ.get("ACTIVITY_DATABASE_URL", ""))
        self.writer_factory = writer_factory or ActivitySheetWriter
        self.preview = preview or preview_update

    @staticmethod
    def _changes(payload):
        if not isinstance(payload, dict):
            raise ValueError("JSON object required")
        project_id = payload.get("project_id")
        transcript = payload.get("transcript")
        changes = payload.get("changes")
        if not isinstance(project_id, str) or not project_id.strip() or len(project_id) > 100:
            raise ValueError("Explicit project ID required")
        if not isinstance(transcript, str) or not transcript.strip() or len(transcript) > 4000:
            raise ValueError("Activity notes must be 1-4000 characters")
        allowed = {"Current Stage", "Opportunity Status", "Latest Update",
                   "Next Action", "Next Due Date"}
        if not isinstance(changes, dict) or not changes or set(changes) - allowed:
            raise ValueError("Invalid project change fields")
        if any(not isinstance(value, str) or len(value) > 1000
               for value in changes.values()):
            raise ValueError("Invalid change values")
        if changes.get("Next Due Date"):
            parsed_date = None
            for fmt in ("%d/%m/%Y", "%d-%m-%Y", "%Y-%m-%d"):
                try:
                    parsed_date = datetime.strptime(changes["Next Due Date"], fmt)
                    break
                except ValueError:
                    pass
            if parsed_date is None:
                raise ValueError("Next Due Date must be a valid DD/MM/YYYY or YYYY-MM-DD date")
            changes = {**changes, "Next Due Date": parsed_date.strftime("%d/%m/%Y")}
        return project_id.strip(), transcript.strip(), changes

    def submit(self, identity, payload):
        require_role(identity, "requester")
        project_id, transcript, changes = self._changes(payload)
        try:
            idempotency = str(uuid.UUID(str(payload.get("idempotency_key"))))
        except (ValueError, AttributeError, TypeError):
            raise ValueError("idempotency_key must be a UUID") from None
        digest = payload_digest(project_id, transcript, changes)
        existing = self.store.lookup_idempotency(
            requester_sub=identity.subject, idempotency_key=idempotency,
            digest=digest)
        if existing:
            return {"status": existing["status"], "submission_id": existing["submission_id"],
                    "replayed": True, "sheet_write_performed": False}
        preview, code = self.preview({"project_id": project_id,
                                      "transcript": transcript, "changes": changes})
        if code != 200:
            raise ActivityConflict("Project unavailable or invalid for activity submission")
        expected = {field: item["current"]
                    for field, item in preview["proposed_changes"].items()}
        outcome = self.store.create(project_id=project_id,
                                    requester_sub=identity.subject,
                                    idempotency_key=idempotency,
                                    transcript=transcript, changes=changes,
                                    expected_values=expected)
        record = outcome["record"]
        return {"status": record["status"], "submission_id": record["submission_id"],
                "replayed": outcome["replayed"], "sheet_write_performed": False}

    def list(self, identity, *, state=None, limit=50):
        return {"status": "ok", "records": self.store.list(
            subject=identity.subject, roles=identity.roles, state=state, limit=limit),
            "sheets_writes_enabled": write_enabled()}

    def detail(self, identity, submission_id):
        result = self.store.get(submission_id=submission_id, subject=identity.subject,
                                roles=identity.roles)
        result["sheets_writes_enabled"] = write_enabled()
        return result

    def _matches(self, record):
        snapshot, code = self.preview({
            "project_id": record["project_id"],
            "transcript": record["transcript"],
            "changes": record["changes"],
        })
        if code != 200:
            return False
        return all(snapshot["proposed_changes"].get(field, {}).get("current") == value
                   for field, value in record["expected_values"].items())

    def decide(self, identity, submission_id, payload):
        require_role(identity, "reviewer")
        if not isinstance(payload, dict) or payload.get("decision") not in ("approve", "reject"):
            raise ValueError("Explicit approve or reject decision required")
        note = payload.get("note", "")
        if not isinstance(note, str) or len(note) > MAX_NOTE:
            raise ValueError("Review note too long")
        record = self.store.get(submission_id=submission_id, subject=identity.subject,
                                roles=identity.roles)["record"]
        if record["requester_sub"] == identity.subject:
            raise ActivityConflict("Self-approval is forbidden")
        # Revalidate current values before the approval transaction. This
        # does not promise Sheets CAS; every apply rechecks again.
        unchanged = (payload["decision"] == "reject" or self._matches(record))
        updated = self.store.review(
            submission_id=submission_id, reviewer_sub=identity.subject,
            decision=payload["decision"], note=note, unchanged=unchanged)
        return {"status": updated["status"], "submission_id": updated["submission_id"],
                "sheet_write_performed": False}

    def apply(self, identity, submission_id):
        require_role(identity, "applier")
        if not write_enabled():
            raise WorkflowDisabled("Production Sheets writing is disabled")
        record = self.store.get(submission_id=submission_id, subject=identity.subject,
                                roles=identity.roles)["record"]
        if record["status"] != "approved":
            raise ActivityConflict("Activity not approved or already being processed")
        if record["requester_sub"] == identity.subject:
            raise ActivityConflict("Requester cannot apply own activity")
        try:
            require_write_permission(record["project_id"])
        except WriterConfigurationError:
            raise WorkflowDisabled("Project is not authorized for activity writing") from None
        # Snapshot recheck occurs before acquiring the permanent in-flight
        # project fence. This stage has not sent any external mutation.
        writer = self.writer_factory()
        try:
            writer.verify_snapshot(record)
        except SheetConflict:
            self.store.reject_stale(submission_id=submission_id,
                                    actor_sub=identity.subject)
            raise
        self.store.begin_apply(submission_id=submission_id,
                               applier_sub=identity.subject)
        try:
            # One Sheets batchUpdate. Unknown HTTP outcome = reconciliation_required;
            # no automatic retry, ever.
            writer.batch_update(record)
        except Exception:
            self.store.finish_apply(submission_id=submission_id,
                                    applier_sub=identity.subject,
                                    confirmed=False)
            return {"status": "reconciliation_required",
                    "submission_id": submission_id,
                    "reason": "Uncertain external outcome; do not retry"}
        updated = self.store.finish_apply(submission_id=submission_id,
                                          applier_sub=identity.subject,
                                          confirmed=True)
        return {"status": updated["status"], "submission_id": updated["submission_id"],
                "sheet_write_performed": True}

    def recover(self, identity, submission_id, payload):
        require_role(identity, "recovery")
        if not write_enabled():
            raise WorkflowDisabled("Production Sheets writing is disabled")
        if not isinstance(payload, dict) or payload.get("decision") != "confirm_applied":
            raise ValueError("Only positive confirmation of existing Sheets write is permitted")
        evidence = payload.get("evidence", "")
        if not isinstance(evidence, str) or not 20 <= len(evidence.strip()) <= 2000:
            raise ValueError("Documented recovery evidence required")
        record = self.store.get(submission_id=submission_id, subject=identity.subject,
                                roles=identity.roles)["record"]
        if identity.subject in (record["requester_sub"], record["applier_sub"]):
            raise ActivityConflict("Independent recovery reviewer required")
        if record["status"] not in ("applying", "reconciliation_required"):
            raise ActivityConflict("Activity has no unresolved external outcome")
        try:
            require_write_permission(record["project_id"])
        except WriterConfigurationError:
            raise WorkflowDisabled("Project is not authorized for recovery") from None
        if not self.writer_factory().verify_applied(record):
            raise ActivityConflict("Google Sheets does not positively confirm application")
        updated = self.store.recover_confirmed(submission_id=submission_id,
                                               recovery_sub=identity.subject,
                                               evidence=evidence)
        return {"status": updated["status"], "submission_id": submission_id,
                "reconciled": True}
