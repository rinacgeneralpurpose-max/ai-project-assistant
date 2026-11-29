"""Independent daily update records. Does not mutate Project Master or invoke Sheets."""
import hashlib
import json
import uuid
from datetime import date, datetime

class DailyUpdateConflict(ValueError):
    pass

def validate(payload):
    if not isinstance(payload, dict):
        raise ValueError("JSON object required")
    try:
        key = uuid.UUID(str(payload.get("idempotency_key", "")))
    except (ValueError, TypeError, AttributeError):
        raise ValueError("Valid idempotency UUID required") from None
    project = payload.get("project_id")
    notes = payload.get("update_text")
    if not isinstance(project, str) or not (1 <= len(project.strip()) <= 100):
        raise ValueError("Project ID required (max 100)")
    if not isinstance(notes, str) or not (1 <= len(notes.strip()) <= 4000):
        raise ValueError("Update text required (max 4000)")
    action = payload.get("next_action") or None
    person = payload.get("concerned_person") or None
    if action is not None and (not isinstance(action, str) or len(action) > 1000):
        raise ValueError("Invalid next action")
    if person is not None and (not isinstance(person, str) or len(person) > 200):
        raise ValueError("Invalid concerned person")
    day = payload.get("next_action_date") or None
    if day is not None:
        if not isinstance(day, str):
            raise ValueError("Invalid next action date")
        try:
            if date.fromisoformat(day).isoformat() != day:
                raise ValueError()
        except ValueError:
            raise ValueError("Next action date must be YYYY-MM-DD") from None
    language = payload.get("source_language", "hi-IN")
    if language not in ("hi-IN", "en-IN"):
        raise ValueError("Unsupported language")
    return {"idempotency_key": key, "project_id": project.strip(),
            "update_text": notes.strip(), "next_action": action.strip() if action else None,
            "next_action_date": day,
            "concerned_person": person.strip() if person else None,
            "source_language": language}

def digest(data):
    content = {k: (str(v) if isinstance(v, uuid.UUID) else v)
               for k, v in data.items() if k != "idempotency_key"}
    return hashlib.sha256(json.dumps(content, ensure_ascii=False, sort_keys=True,
                           separators=(",", ":")).encode("utf-8")).hexdigest()

def record(row):
    cols = ("update_id", "project_id", "update_text", "next_action",
            "next_action_date", "concerned_person", "source_language", "created_at")
    result = dict(zip(cols, row))
    result["update_id"] = str(result["update_id"])
    for name in ("next_action_date", "created_at"):
        if result[name] is not None:
            result[name] = result[name].isoformat()
    return result

SELECT = """SELECT update_id,project_id,update_text,next_action,next_action_date,
                   concerned_person,source_language,created_at FROM daily_project_updates"""

class DailyUpdateStore:
    def __init__(self, dsn, connect=None):
        if not dsn:
            raise RuntimeError("Daily update database connection missing")
        if connect is None:
            import psycopg
            connect = psycopg.connect
        self.dsn = dsn
        self.connect = connect

    def save(self, actor_sub, payload):
        data = validate(payload)
        sha = digest(data)
        with self.connect(self.dsn, connect_timeout=5) as conn:
            with conn.cursor() as cur:
                cur.execute(
                    """INSERT INTO daily_project_updates
                       (update_id,idempotency_key,actor_sub,project_id,update_text,
                        next_action,next_action_date,concerned_person,source_language,payload_hash)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                       ON CONFLICT(actor_sub,idempotency_key) DO NOTHING
                       RETURNING update_id""",
                    (uuid.uuid4(), data["idempotency_key"], actor_sub, data["project_id"],
                     data["update_text"], data["next_action"], data["next_action_date"],
                     data["concerned_person"], data["source_language"], sha))
                inserted = cur.fetchone()
                if inserted:
                    update_id = inserted[0]
                else:
                    cur.execute("""SELECT update_id,payload_hash FROM daily_project_updates
                                   WHERE actor_sub=%s AND idempotency_key=%s""",
                                (actor_sub, data["idempotency_key"]))
                    existing = cur.fetchone()
                    if existing is None or existing[1] != sha:
                        raise DailyUpdateConflict("Idempotency collision")
                    update_id = existing[0]
                cur.execute(SELECT + " WHERE actor_sub=%s AND update_id=%s",
                            (actor_sub, update_id))
                result = record(cur.fetchone())
        return {"status": "saved", "record": result, "replayed": not bool(inserted),
                "sheet_export": "not_configured"}

    def list(self, actor_sub, limit=50):
        try:
            limit = int(limit)
        except (ValueError, TypeError):
            raise ValueError("Invalid limit") from None
        if not 1 <= limit <= 100:
            raise ValueError("Limit must be 1-100")
        with self.connect(self.dsn, connect_timeout=5) as conn:
            with conn.cursor() as cur:
                cur.execute(SELECT + """ WHERE actor_sub=%s
                        ORDER BY created_at DESC, update_id DESC LIMIT %s""",
                            (actor_sub, limit))
                rows = cur.fetchall()
        return {"status": "ok", "records": [record(row) for row in rows],
                "sheet_export": "not_configured"}
