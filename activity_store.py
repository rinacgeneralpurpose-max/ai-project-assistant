"""Durable, fail-closed PostgreSQL activity requests and immutable audit.

This repository never connects to the owner database URL from the web application.
Every mutation is transactional; no activity is applied by the store itself.
"""
import hashlib
import json
import uuid

STATES = frozenset(("pending_review", "approved", "rejected", "conflict",
                    "applying", "applied", "reconciliation_required"))
FIELDS = ("submission_id", "project_id", "requester_sub", "idempotency_key",
          "payload_hash", "transcript", "changes", "expected_values", "status",
          "reviewer_sub", "reviewer_note", "applier_sub", "reviewed_at",
          "created_at", "updated_at")


class ActivityConflict(ValueError):
    pass


class ActivityMissing(LookupError):
    pass


class ActivityForbidden(PermissionError):
    pass


def _json(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True,
                      separators=(",", ":"), allow_nan=False)


def payload_digest(project_id, transcript, changes):
    return hashlib.sha256(_json({"project_id": project_id,
        "transcript": transcript, "changes": changes}).encode("utf-8")).hexdigest()


def _uuid(value):
    try:
        return uuid.UUID(str(value))
    except (ValueError, TypeError, AttributeError):
        raise ValueError("Valid UUID required") from None


def _record(row):
    if row is None:
        raise ActivityMissing("Activity not found")
    data = dict(zip(FIELDS, row))
    for name in ("submission_id", "idempotency_key"):
        data[name] = str(data[name])
    for name in ("reviewed_at", "created_at", "updated_at"):
        if data[name] is not None:
            data[name] = data[name].isoformat()
    # Postgres adapters normally convert JSONB to dictionaries.
    for name in ("changes", "expected_values"):
        if isinstance(data[name], str):
            data[name] = json.loads(data[name])
    return data


def _event(cursor, submission_id, action, actor, details=None):
    cursor.execute(
        """INSERT INTO activity_submission_events
           (event_id,submission_id,action,actor_sub,detail_json)
           VALUES (%s,%s,%s,%s,%s::jsonb)""",
        (uuid.uuid4(), submission_id, action, actor, _json(details or {})),
    )


def _select(cursor, submission_id, *, lock=False):
    cursor.execute(
        """SELECT submission_id,project_id,requester_sub,idempotency_key,
                  payload_hash,transcript,changes,expected_values,status,
                  reviewer_sub,reviewer_note,applier_sub,reviewed_at,
                  created_at,updated_at FROM activity_submissions
           WHERE submission_id=%s""" + (" FOR UPDATE" if lock else ""),
        (_uuid(submission_id),),
    )
    return _record(cursor.fetchone())


_POOLS = {}


def _get_pool(dsn):
    pool = _POOLS.get(dsn)
    if pool is None:
        from psycopg_pool import ConnectionPool
        pool = ConnectionPool(
            conninfo=dsn,
            min_size=1,
            max_size=6,
            timeout=5,
            kwargs={"connect_timeout": 5, "autocommit": True},
            open=True,
        )
        _POOLS[dsn] = pool
    return pool


class ActivityStore:
    def __init__(self, dsn, *, connect=None):
        if not isinstance(dsn, str) or not dsn:
            raise RuntimeError("Dedicated activity database URL not configured")
        self._custom_connect = connect is not None
        if connect is None:
            import psycopg
            connect = psycopg.connect
        self._dsn = dsn
        self._connect = connect

    def connection(self):
        if not self._custom_connect:
            try:
                return _get_pool(self._dsn).connection()
            except ImportError:
                pass
        return self._connect(self._dsn, connect_timeout=5, autocommit=True)

    def lookup_idempotency(self, *, requester_sub, idempotency_key, digest):
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute("SET TRANSACTION READ ONLY")
                    cur.execute("""SELECT submission_id FROM activity_submissions
                                   WHERE requester_sub=%s AND idempotency_key=%s""",
                                (requester_sub, _uuid(idempotency_key)))
                    row = cur.fetchone()
                    if row is None:
                        return None
                    existing = _select(cur, row[0])
                    if existing["payload_hash"] != digest:
                        raise ActivityConflict("Idempotency key reused for different content")
                    return existing

    def create(self, *, project_id, requester_sub, idempotency_key, transcript,
               changes, expected_values):
        idempotency_key = _uuid(idempotency_key)
        digest = payload_digest(project_id, transcript, changes)
        new_id = uuid.uuid4()
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute(
                        """INSERT INTO activity_submissions
                           (submission_id,project_id,requester_sub,idempotency_key,
                            payload_hash,transcript,changes,expected_values,status)
                           VALUES (%s,%s,%s,%s,%s,%s,%s::jsonb,%s::jsonb,'pending_review')
                           ON CONFLICT (requester_sub,idempotency_key) DO NOTHING
                           RETURNING submission_id""",
                        (new_id, project_id, requester_sub, idempotency_key, digest,
                         transcript, _json(changes), _json(expected_values)),
                    )
                    inserted = cur.fetchone()
                    if inserted:
                        _event(cur, new_id, "submitted", requester_sub)
                        record = _select(cur, new_id)
                        return {"record": record, "replayed": False}
                    cur.execute(
                        """SELECT submission_id FROM activity_submissions
                           WHERE requester_sub=%s AND idempotency_key=%s""",
                        (requester_sub, idempotency_key),
                    )
                    existing = cur.fetchone()
                    if not existing:
                        raise ActivityConflict("Idempotency collision; retry later")
                    record = _select(cur, existing[0])
                    if record["payload_hash"] != digest:
                        raise ActivityConflict("Idempotency key reused for different content")
                    return {"record": record, "replayed": True}

    def get(self, *, submission_id, subject, roles):
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute("SET TRANSACTION READ ONLY")
                    record = _select(cur, submission_id)
                    if record["requester_sub"] != subject and not set(roles).intersection(
                            ("reviewer", "applier", "recovery")):
                        raise ActivityForbidden("Not authorized to inspect this activity")
                    cur.execute(
                        """SELECT action,actor_sub,occurred_at,detail_json
                           FROM activity_submission_events
                           WHERE submission_id=%s
                           ORDER BY occurred_at,event_id LIMIT 100""",
                        (_uuid(submission_id),),
                    )
                    events = [
                        {"action": row[0], "actor_sub": row[1],
                         "occurred_at": row[2].isoformat(), "details": row[3]}
                        for row in cur.fetchall()
                    ]
        return {"record": record, "events": events}

    def list(self, *, subject, roles, state=None, limit=50):
        if state is not None and state not in STATES:
            raise ValueError("Invalid activity status")
        try:
            limit = int(limit)
        except (TypeError, ValueError):
            raise ValueError("Invalid limit") from None
        if not 1 <= limit <= 100:
            raise ValueError("Limit must be 1-100")
        can_review = bool(set(roles).intersection(("reviewer", "applier", "recovery")))
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    cur.execute("SET TRANSACTION READ ONLY")
                    cur.execute(
                        """SELECT submission_id,project_id,requester_sub,
                                  status,created_at,reviewed_at
                           FROM activity_submissions
                           WHERE (%s OR requester_sub=%s)
                             AND (%s::text IS NULL OR status=%s)
                           ORDER BY created_at DESC, submission_id DESC LIMIT %s""",
                        (can_review, subject, state, state, limit),
                    )
                    rows = cur.fetchall()
        return [{"submission_id": str(r[0]), "project_id": r[1],
                 "requester_sub": r[2], "status": r[3],
                 "created_at": r[4].isoformat(),
                 "reviewed_at": r[5].isoformat() if r[5] else None}
                for r in rows]

    def review(self, *, submission_id, reviewer_sub, decision, note, unchanged):
        if decision not in ("approve", "reject"):
            raise ValueError("Approve or reject explicitly")
        if not isinstance(note, str) or len(note) > 1000:
            raise ValueError("Review note exceeds limit")
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    record = _select(cur, submission_id, lock=True)
                    if record["requester_sub"] == reviewer_sub:
                        raise ActivityForbidden("Requesters cannot review their own activity")
                    if record["status"] != "pending_review":
                        raise ActivityConflict("Activity already reviewed")
                    outcome = ("rejected" if decision == "reject" else
                               "approved" if unchanged else "conflict")
                    cur.execute(
                        """UPDATE activity_submissions
                           SET status=%s, reviewer_sub=%s, reviewer_note=%s,
                               reviewed_at=now(), updated_at=now()
                           WHERE submission_id=%s AND status='pending_review'""",
                        (outcome, reviewer_sub, note, _uuid(submission_id)),
                    )
                    if cur.rowcount != 1:
                        raise ActivityConflict("Activity state changed")
                    _event(cur, _uuid(submission_id), outcome, reviewer_sub)
                    return _select(cur, submission_id)

    def reject_stale(self, *, submission_id, actor_sub):
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    record = _select(cur, submission_id, lock=True)
                    if record["status"] != "approved":
                        raise ActivityConflict("Activity is not approved")
                    cur.execute(
                        """UPDATE activity_submissions
                           SET status='conflict',updated_at=now()
                           WHERE submission_id=%s AND status='approved'""",
                        (_uuid(submission_id),),
                    )
                    _event(cur, _uuid(submission_id), "conflict", actor_sub,
                           {"reason": "Project changed since review"})
                    return _select(cur, submission_id)

    def begin_apply(self, *, submission_id, applier_sub):
        with self.connection() as conn:
            try:
                with conn.transaction():
                    with conn.cursor() as cur:
                        record = _select(cur, submission_id, lock=True)
                        if record["status"] != "approved":
                            raise ActivityConflict("Only approved activities can be applied")
                        if record["requester_sub"] == applier_sub:
                            raise ActivityForbidden("Requester cannot apply their own activity")
                        cur.execute(
                            """UPDATE activity_submissions
                               SET status='applying',applier_sub=%s,updated_at=now()
                               WHERE submission_id=%s AND status='approved'""",
                            (applier_sub, _uuid(submission_id)),
                        )
                        if cur.rowcount != 1:
                            raise ActivityConflict("Activity changed")
                        _event(cur, _uuid(submission_id), "applying", applier_sub)
                        return _select(cur, submission_id)
            except Exception as exc:
                if "activity_one_inflight_per_project" in str(exc):
                    raise ActivityConflict("Project blocked by an applying or recovery operation") from None
                raise

    def finish_apply(self, *, submission_id, applier_sub, confirmed, detail=None):
        outcome = "applied" if confirmed else "reconciliation_required"
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    record = _select(cur, submission_id, lock=True)
                    if record["status"] != "applying" or record["applier_sub"] != applier_sub:
                        raise ActivityConflict("Applying operation not owned by actor")
                    cur.execute(
                        """UPDATE activity_submissions SET status=%s,updated_at=now()
                           WHERE submission_id=%s AND status='applying'""",
                        (outcome, _uuid(submission_id)),
                    )
                    _event(cur, _uuid(submission_id), outcome, applier_sub,
                           detail or {})
                    return _select(cur, submission_id)

    def recover_confirmed(self, *, submission_id, recovery_sub, evidence):
        if not isinstance(evidence, str) or len(evidence.strip()) < 20 or len(evidence) > 2000:
            raise ValueError("Recovery evidence must be 20-2000 characters")
        with self.connection() as conn:
            with conn.transaction():
                with conn.cursor() as cur:
                    record = _select(cur, submission_id, lock=True)
                    if record["status"] not in ("applying", "reconciliation_required"):
                        raise ActivityConflict("Activity not awaiting reconciliation")
                    if recovery_sub in (record["requester_sub"], record["applier_sub"]):
                        raise ActivityForbidden("Independent recovery reviewer required")
                    cur.execute(
                        """UPDATE activity_submissions SET status='applied',updated_at=now()
                           WHERE submission_id=%s
                             AND status IN ('applying','reconciliation_required')""",
                        (_uuid(submission_id),),
                    )
                    if cur.rowcount != 1:
                        raise ActivityConflict("Recovery state changed")
                    _event(cur, _uuid(submission_id), "recovered_applied",
                           recovery_sub, {"evidence": evidence})
                    return _select(cur, submission_id)
