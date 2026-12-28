"""One-request Google Sheets activity update, gated by the workflow service.

No automatic retry of an ambiguous Google API call. Activity History append and
Project Master edits use one Sheets spreadsheets.batchUpdate request.
"""
import os
from datetime import datetime, timezone
from zoneinfo import ZoneInfo
from urllib.parse import quote

from projects_readonly import HEADERS
from sheets_readonly import REQUIRED
from activity_write_security import (dedicated_writer_session, target_sheet,
                                     require_write_permission, project_allowlist)

IST = ZoneInfo("Asia/Kolkata")
ALLOWED_FIELDS = ("Current Stage", "Opportunity Status", "Latest Update",
                  "Next Action", "Next Due Date")


class SheetConflict(ValueError):
    pass


class SheetConfigurationError(RuntimeError):
    pass


def _read_response(response):
    response.raise_for_status()
    result = response.json()
    if not isinstance(result, dict):
        raise SheetConflict("Unexpected Sheets response")
    return result


class ActivitySheetWriter:
    def __init__(self, *, session=None, spreadsheet_id=None):
        self.spreadsheet_id = spreadsheet_id or target_sheet()
        self.session = session if session is not None else dedicated_writer_session()
        self.base = "https://sheets.googleapis.com/v4/spreadsheets/" + quote(
            self.spreadsheet_id, safe="")

    def _rows(self, range_text):
        url = self.base + "/values/" + quote(range_text, safe="!'!:")
        return _read_response(self.session.get(url, timeout=15)).get("values", [])

    def _sheets(self):
        data = _read_response(self.session.get(
            self.base, params={"fields": "sheets.properties(sheetId,title)"}, timeout=15))
        titles = {}
        for sheet in data.get("sheets", []):
            prop = sheet.get("properties", {})
            if isinstance(prop.get("sheetId"), int):
                titles[prop.get("title")] = prop["sheetId"]
        if "Project Master" not in titles or "Activity History" not in titles:
            raise SheetConflict("Required Sheets tabs not found")
        return titles

    def project_row(self, project_id):
        rows = self._rows("'Project Master'!A:N")
        if not rows or rows[0][:len(HEADERS)] != HEADERS:
            raise SheetConflict("Project Master schema changed")
        matches = []
        for index, row in enumerate(rows[1:], start=2):
            record = dict(zip(HEADERS, (row + [""] * len(HEADERS))[:len(HEADERS)]))
            if str(record.get("Project ID", "")).strip() == project_id:
                matches.append((index, record))
        if len(matches) != 1:
            raise SheetConflict("Project ID must have one unambiguous row")
        return matches[0]

    def verify_snapshot(self, record):
        _, current = self.project_row(record["project_id"])
        for field, expected in record["expected_values"].items():
            if current.get(field, "") != expected:
                raise SheetConflict("Project changed since activity was submitted")
        return current

    def preflight(self):
        """Read-only verification of the write identity, target, tab schemas and canaries.

        This method never sends a POST or modifies a spreadsheet.
        """
        if target_sheet() != self.spreadsheet_id:
            raise SheetConfigurationError("Unexpected target spreadsheet")
        sheet_ids = self._sheets()
        master = self._rows("'Project Master'!A:N")
        history = self._rows("'Activity History'!A1:K1")
        if not master or master[0][:len(HEADERS)] != HEADERS:
            raise SheetConflict("Project Master schema changed")
        if not history or history[0][:len(REQUIRED["Activity History"])] != REQUIRED["Activity History"]:
            raise SheetConflict("Activity History schema changed")
        allowlisted = project_allowlist()
        if not allowlisted:
            raise SheetConfigurationError("No project canary list configured")
        counts = {pid: 0 for pid in allowlisted}
        for row in master[1:]:
            if row and str(row[0]).strip() in counts:
                counts[str(row[0]).strip()] += 1
        if not all(count == 1 for count in counts.values()):
            raise SheetConflict("A canary Project ID is absent or duplicated")
        return {"status": "ready", "tab_schema": True, "canary_ids_valid": True,
                "writer_read_access": True, "external_writes_performed": False}

    def batch_update(self, record):
        try:
            if require_write_permission(record["project_id"]) != self.spreadsheet_id:
                raise SheetConfigurationError("Writer target mismatch")
        except (KeyError, TypeError):
            raise SheetConfigurationError("Invalid write request")
        sheets = self._sheets()
        row_number, current = self.project_row(record["project_id"])
        for field, expected in record["expected_values"].items():
            if current.get(field, "") != expected:
                raise SheetConflict("Project changed since activity was submitted")
        if not record["changes"] or set(record["changes"]) - set(ALLOWED_FIELDS):
            raise SheetConflict("Activity has invalid changes")
        activity_headers = self._rows("'Activity History'!A1:K1")
        if not activity_headers or activity_headers[0][:len(REQUIRED["Activity History"])] != REQUIRED["Activity History"]:
            raise SheetConflict("Activity History schema changed")
        changes = record["changes"]
        # A pre-existing activity ID is a possible old/in-flight write.
        # Fail closed without replay. The calling service retains a recovery lock.
        history_ids = self._rows("'Activity History'!A:A")
        if any(row and str(row[0]).strip() == str(record["submission_id"])
               for row in history_ids[1:]):
            raise SheetConflict("Activity ID already exists; reconciliation required")
        project = sheets["Project Master"]
        requests = []
        for field in ALLOWED_FIELDS:
            if field not in changes:
                continue
            requests.append({"updateCells": {
                "start": {"sheetId": project, "rowIndex": row_number - 1,
                          "columnIndex": HEADERS.index(field)},
                "rows": [{"values": [{"userEnteredValue": {"stringValue": changes[field]}}]}],
                "fields": "userEnteredValue"
            }})
        now = datetime.now(timezone.utc).isoformat()
        # This is system metadata, not a client-editable field. Keep the
        # dashboard's Last Updated column consistent in IST with the applied activity.
        requests.append({"updateCells": {
            "start": {"sheetId": project, "rowIndex": row_number - 1,
                      "columnIndex": HEADERS.index("Last Updated")},
            "rows": [{"values": [{"userEnteredValue": {
                "stringValue": datetime.now(IST).strftime("%d/%m/%Y")
            }}]}],
            "fields": "userEnteredValue"
        }})
        activity = {
            "Activity ID": record["submission_id"],
            "Timestamp": now,
            "Project ID": record["project_id"],
            "Stage": changes.get("Current Stage", current.get("Current Stage", "")),
            "Update Type": "Reviewed activity",
            "Voice Transcript": record["transcript"],
            "Outcome / Summary": changes.get("Latest Update", record["transcript"][:1000]),
            "Next Action": changes.get("Next Action", current.get("Next Action", "")),
            "Owner": current.get("Owner", ""),
            "Due Date": changes.get("Next Due Date", current.get("Next Due Date", "")),
            "Recorded By": record["requester_sub"],
        }
        requests.append({"appendCells": {
            "sheetId": sheets["Activity History"],
            "rows": [{"values": [{"userEnteredValue": {"stringValue": str(activity[h])}}
                                  for h in REQUIRED["Activity History"]]}],
            "fields": "userEnteredValue"
        }})
        # This is the ONLY external mutation. A timeout may mean success:
        # do not replay; caller must lock record for independent reconciliation.
        response = self.session.post(self.base + ":batchUpdate",
                                     json={"requests": requests}, timeout=25)
        result = _read_response(response)
        if not isinstance(result.get("replies"), list) or len(result["replies"]) != len(requests):
            raise SheetConflict("Unknown Sheets batch outcome; reconciliation required")
        return {"confirmed": True, "batch_requests": len(requests)}

    def verify_applied(self, record):
        # Recovery is positive-only. Absence does NOT prove an in-flight call
        # can no longer commit and must never unlock the project.
        rows = self._rows("'Activity History'!A:K")
        if not rows or rows[0][:len(REQUIRED["Activity History"])] != REQUIRED["Activity History"]:
            raise SheetConflict("Activity History schema changed")
        hits = [row for row in rows[1:]
                if row and str(row[0]).strip() == str(record["submission_id"])]
        if len(hits) != 1:
            return False
        row = (hits[0] + [""] * len(REQUIRED["Activity History"]))[
            :len(REQUIRED["Activity History"])]
        # Require a verifiable row from this exact activity submission.
        # Matching the UUID alone does not prove the intended changes landed.
        if (row[2] != record["project_id"] or
                row[4] != "Reviewed activity" or
                row[5] != record["transcript"] or
                row[10] != record["requester_sub"]):
            return False
        for field, index in (("Current Stage", 3), ("Latest Update", 6),
                             ("Next Action", 7), ("Next Due Date", 9)):
            if field in record["changes"] and row[index] != record["changes"][field]:
                return False
        _, current = self.project_row(record["project_id"])
        return all(current.get(field, "") == value
                   for field, value in record["changes"].items())
