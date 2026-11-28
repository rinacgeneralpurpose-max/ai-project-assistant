"""One-request Google Sheets activity update, gated by the workflow service.

No automatic retry of an ambiguous Google API call. Activity History append and
Project Master edits use one Sheets spreadsheets.batchUpdate request.
"""
import os
from datetime import datetime, timezone
from urllib.parse import quote

from projects_readonly import HEADERS
from sheets_readonly import REQUIRED

SCOPE = ("https://www.googleapis.com/auth/spreadsheets",)
ALLOWED_FIELDS = ("Current Stage", "Opportunity Status", "Latest Update",
                  "Next Action", "Next Due Date")


class SheetConflict(ValueError):
    pass


class SheetConfigurationError(RuntimeError):
    pass


def _require_sheet():
    expected = os.environ.get("GOOGLE_SHEET_ID", "")
    writer_sheet = os.environ.get("ACTIVITY_WRITE_GOOGLE_SHEET_ID", "")
    if not expected or not writer_sheet or expected != writer_sheet:
        raise SheetConfigurationError("Dedicated write target must match existing read-only Sheet")
    return writer_sheet


def _client():
    from google.auth import default
    from google.auth.transport.requests import AuthorizedSession
    credentials, _ = default(scopes=list(SCOPE))
    return AuthorizedSession(credentials)


def _read_response(response):
    response.raise_for_status()
    result = response.json()
    if not isinstance(result, dict):
        raise SheetConflict("Unexpected Sheets response")
    return result


class ActivitySheetWriter:
    def __init__(self, *, session=None, spreadsheet_id=None):
        self.spreadsheet_id = spreadsheet_id or _require_sheet()
        self.session = session if session is not None else _client()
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

    def batch_update(self, record):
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
        # dashboard's Last Updated column consistent with the applied activity.
        requests.append({"updateCells": {
            "start": {"sheetId": project, "rowIndex": row_number - 1,
                      "columnIndex": HEADERS.index("Last Updated")},
            "rows": [{"values": [{"userEnteredValue": {
                "stringValue": datetime.now(timezone.utc).strftime("%d/%m/%Y")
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
        hits = sum(1 for row in rows[1:] if row and str(row[0]) == record["submission_id"])
        if hits != 1:
            return False
        _, current = self.project_row(record["project_id"])
        return all(current.get(field, "") == value
                   for field, value in record["changes"].items())
