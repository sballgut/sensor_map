"""Local reference API for SensorAE. No public sensor endpoint is called."""
import argparse
import hashlib
import hmac
import json
import math
import os
from pathlib import Path
import re
import shutil
import sqlite3
import tempfile
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, unquote

import scan_windows
from shared_routes import Campus


class ApiError(Exception):
    def __init__(self, status, message):
        self.status, self.message = status, message


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)


def payload_hash(payload):
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def text(value, field, limit=256):
    if not isinstance(value, str) or not value.strip() or len(value) > limit:
        raise ValueError(f"{field}: nonempty string up to {limit} characters required")
    return value


def validate_release_assets(assets):
    """RF-65: check relationships on the exact asset bytes being published."""
    def rows(obj, key):
        value = obj.get(key)
        if not isinstance(value, list):
            raise ValueError(f"{key}: expected a list")
        return value

    def objects(obj, key):
        values = rows(obj, key)
        if any(not isinstance(item, dict) for item in values):
            raise ValueError(f"{key}: expected objects")
        return values

    if any(not isinstance(asset, dict) for asset in assets.values()):
        raise ValueError("each asset must be a JSON object")
    graph, destinations, model = assets["graph"], assets["destinations"], assets["model"]
    version = graph.get("version")
    if not isinstance(version, str) or not version.strip() or any(
            assets[name].get("version") != version for name in ("map", "destinations")):
        raise ValueError("map, graph and destinations must have the same non-empty version")

    nodes = objects(graph, "nodes")
    ids = {text(node.get("id"), "node id") for node in nodes}
    if not ids or len(ids) != len(nodes):
        raise ValueError("graph needs nodes with unique ids")
    for edge in objects(graph, "edges"):
        for end in ("from", "to"):
            if text(edge.get(end), end) not in ids:
                raise ValueError(f"edge {end} references an unknown node")
    for destination in objects(destinations, "destinations"):
        if text(destination.get("nodeId"), "nodeId") not in ids:
            raise ValueError("destination references an unknown node")
    sensors = rows(model, "sensor_order")
    for fingerprint in objects(model, "fingerprints"):
        if len(rows(fingerprint, "rssi")) != len(sensors):
            raise ValueError("rssi length differs from sensor_order")


def validate_record(record):
    if not isinstance(record, dict):
        raise ValueError("record must be an object")
    for key in ("record_id", "session_id", "device_id", "parse_status"):
        text(record.get(key), key)
    sensor = record.get("sensor_id")
    if sensor is not None:
        text(sensor, "sensor_id")
    for key in ("utc_ms", "elapsed_ns", "rssi"):
        if isinstance(record.get(key), bool) or not isinstance(record.get(key), int):
            raise ValueError(f"{key}: integer required")
    if record["utc_ms"] < 0 or record["elapsed_ns"] < 0:
        raise ValueError("timestamps must be nonnegative")
    raw = record.get("raw_hex")
    if not isinstance(raw, str) or len(raw) > 131070 or len(raw) % 2 or not re.fullmatch(r"[0-9a-fA-F]*", raw):
        raise ValueError("raw_hex: even length hex required (empty allowed for missing payload)")
    mode = text(record.get("mode"), "mode").lower()
    if mode not in ("guidance", "collection", "evaluation"):
        raise ValueError("unknown mode")
    lat, lon = record.get("gps_lat"), record.get("gps_lon")
    if mode == "guidance" and record.get("candidate_consent") is not True and any(
            value is not None for key, value in record.items() if key.startswith("gps_")):
        raise ValueError("guidance must keep all GPS fields null")
    if (lat is None) != (lon is None):
        raise ValueError("GPS latitude and longitude must both be present or both null")
    if lat is not None:
        if any(isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(v) for v in (lat, lon)):
            raise ValueError("invalid GPS coordinates")
        if not -90 <= lat <= 90 or not -180 <= lon <= 180:
            raise ValueError("GPS coordinates out of range")
    canonical(record)  # reject non-finite numbers anywhere in the payload


def validate_gps_submission(body):
    submission_id = text(body.get("client_submission_id"), "client_submission_id")
    if str(uuid.UUID(submission_id)) != submission_id.lower():
        raise ValueError("client_submission_id must be a hyphenated UUID")
    text(body.get("title"), "title", 100)
    for field in ("destination_id", "map_version"):
        if not isinstance(body.get(field), str) or not body[field].strip():
            raise ValueError(f"{field} is required")
    description = body.get("description", "")
    if not isinstance(description, str) or len(description) > 10000:
        raise ValueError("description must be a string up to 10000 characters")
    previous_time = body.get("consent_at_ms")
    if type(previous_time) is not int or previous_time < 0:
        raise ValueError("consent_at_ms must be a nonnegative integer")
    points = body.get("position_estimates")
    if not isinstance(points, list) or not 2 <= len(points) <= 5000:
        raise ValueError("2..5000 GPS points required")
    previous_segment = 0
    for index, point in enumerate(points):
        if not isinstance(point, dict) or point.get("source") != "gps":
            raise ValueError("each point must have GPS source")
        for field, low, high in (("latitude", -90, 90), ("longitude", -180, 180), ("uncertainty_m", 0, 50)):
            value = point.get(field)
            if type(value) not in (int, float) or not low <= value <= high:
                raise ValueError(f"{field} out of range")
        expected = "valid" if point["uncertainty_m"] <= 30 else "uncertain"
        if point.get("status") != expected:
            raise ValueError("status must match uncertainty_m")
        timestamp, segment = point.get("utc_ms"), point.get("segment")
        if type(timestamp) is not int or timestamp < previous_time:
            raise ValueError("points must follow consent and be in time order")
        if type(segment) is not int or segment < previous_segment or (index == 0 and segment != 0):
            raise ValueError("segments must start at zero and never decrease")
        if index and timestamp - previous_time > 10000 and segment == previous_segment:
            raise ValueError("a gap over 10 seconds requires a new segment")
        previous_time, previous_segment = timestamp, segment


class Store:
    def __init__(self, db_path, release_root):
        self.lock = threading.RLock()
        self.db = sqlite3.connect(db_path, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.root = Path(release_root).resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.db.executescript("""
        PRAGMA foreign_keys=ON;
        CREATE TABLE IF NOT EXISTS observations(record_id TEXT PRIMARY KEY, session_id TEXT NOT NULL,
          device_id TEXT NOT NULL, payload TEXT NOT NULL, received_ms INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS batches(batch_id TEXT PRIMARY KEY, request_hash TEXT NOT NULL,
          response TEXT NOT NULL, received_ms INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS candidates(candidate_id TEXT PRIMARY KEY, session_id TEXT NOT NULL,
          status TEXT NOT NULL, payload TEXT NOT NULL, created_ms INTEGER NOT NULL, client_submission_id TEXT);
        CREATE TABLE IF NOT EXISTS reviews(id INTEGER PRIMARY KEY, candidate_id TEXT NOT NULL,
          old_status TEXT, new_status TEXT NOT NULL, reason TEXT NOT NULL, actor TEXT NOT NULL,
          at_ms INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS routes(route_id TEXT PRIMARY KEY, candidate_id TEXT NOT NULL
          REFERENCES candidates(candidate_id), status TEXT NOT NULL, detail TEXT NOT NULL,
          created_ms INTEGER NOT NULL, updated_ms INTEGER NOT NULL, last_reason TEXT);
        CREATE UNIQUE INDEX IF NOT EXISTS active_candidate_route ON routes(candidate_id) WHERE status='active';
        CREATE TABLE IF NOT EXISTS releases(version TEXT PRIMARY KEY, manifest TEXT NOT NULL,
          candidate_ids TEXT NOT NULL, created_ms INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS settings(key TEXT PRIMARY KEY, value TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS deployment_history(id INTEGER PRIMARY KEY, version TEXT NOT NULL,
          action TEXT NOT NULL, reason TEXT NOT NULL, at_ms INTEGER NOT NULL);
        """)
        self.db.executescript(scan_windows.SCHEMA)
        with self.db:
            self.db.execute("BEGIN IMMEDIATE")
            columns = {row["name"] for row in self.db.execute("PRAGMA table_info(candidates)")}
            if "client_submission_id" not in columns:
                self.db.execute("ALTER TABLE candidates ADD COLUMN client_submission_id TEXT")
            if "payload_hash" not in columns:
                self.db.execute("ALTER TABLE candidates ADD COLUMN payload_hash TEXT")
            self.db.create_function("payload_sha256", 1, payload_hash)
            self.db.execute("UPDATE candidates SET payload_hash=payload_sha256(payload) WHERE payload_hash IS NULL")
            self.db.execute("CREATE INDEX IF NOT EXISTS review_latest ON reviews(candidate_id,id DESC)")
            self.db.execute("CREATE INDEX IF NOT EXISTS route_latest ON routes(candidate_id,created_ms DESC)")
            self.db.execute("CREATE UNIQUE INDEX IF NOT EXISTS candidate_submission_id "
                            "ON candidates(client_submission_id) WHERE client_submission_id IS NOT NULL")

    def close(self):
        self.db.close()

    def batch(self, body, *, windows=False):
        if windows:
            field, id_key = "windows", "window_id"
            item_table, batch_table, validate = "scan_windows", "scan_window_batches", scan_windows.validate_window
        else:
            field, id_key = "records", "record_id"
            item_table, batch_table, validate = "observations", "batches", validate_record
        if not isinstance(body, dict):
            raise ApiError(400, "object required")
        try:
            batch_id = text(body.get("batch_id"), "batch_id")
            request_hash = hashlib.sha256(canonical(body).encode()).hexdigest()
        except (ValueError, TypeError) as exc:
            raise ApiError(400, str(exc))
        records = body.get(field)
        if not isinstance(records, list) or not 1 <= len(records) <= 200:
            raise ApiError(400, f"{field} must contain 1..200 items")
        with self.lock, self.db:
            self.db.execute("BEGIN IMMEDIATE")
            prior = self.db.execute(f"SELECT * FROM {batch_table} WHERE batch_id=?", (batch_id,)).fetchone()
            if prior:
                if prior["request_hash"] != request_hash:
                    raise ApiError(409, "batch_id reused with different content")
                return json.loads(prior["response"])
            results = []
            for record in records:
                rid = record.get(id_key) if isinstance(record, dict) else None
                try:
                    validate(record)
                    payload = canonical(record)
                    existing = self.db.execute(f"SELECT payload FROM {item_table} WHERE {id_key}=?", (rid,)).fetchone()
                    if existing and existing[0] != payload:
                        raise ValueError(f"{id_key} content conflict")
                    if existing:
                        status = "duplicate"
                    else:
                        self.db.execute(f"INSERT INTO {item_table}({id_key},session_id,device_id,payload,received_ms) "
                                        "VALUES(?,?,?,?,?)",
                                        (rid, record["session_id"], record["device_id"], payload, now()))
                        status = "stored"
                    results.append({id_key: rid, "status": status})
                except (ValueError, TypeError) as exc:
                    results.append({id_key: rid if isinstance(rid, str) else None,
                                    "status": "error", "error": str(exc)})
            response = {"batch_id": batch_id, "results": results}
            self.db.execute(f"INSERT INTO {batch_table}(batch_id,request_hash,response,received_ms) VALUES(?,?,?,?)",
                            (batch_id, request_hash, canonical(response), now()))
            return response

    def candidate(self, body):
        try:
            if not isinstance(body, dict) or body.get("consent") is not True:
                raise ValueError("explicit recording consent is required")
            sid = text(body.get("session_id"), "session_id")
            submission_id = None
            if "client_submission_id" in body:
                submission_id = text(body["client_submission_id"], "client_submission_id")
            ids = body.get("evidence_record_ids")
            estimates = body.get("position_estimates", body.get("estimates", []))
            if not isinstance(estimates, list) or len(estimates) > 5000 or any(not isinstance(v, dict) for v in estimates):
                raise ValueError("position_estimates must contain at most 5000 objects")
            gps_submission = any(key in body for key in ("title", "destination_id", "map_version", "consent_at_ms"))
            if gps_submission or any(point.get("source") == "gps" for point in estimates):
                validate_gps_submission(body)
                body = {"description": "", **body}
            else:
                text(body.get("description"), "description", 10000)
                if not ids:
                    raise ValueError("legacy submissions require evidence records")
            if not isinstance(ids, list) or len(ids) > 5000 or any(not isinstance(v, str) for v in ids):
                raise ValueError("evidence_record_ids must contain at most 5000 strings")
            photos = body.get("photo_refs", [])
            if not isinstance(photos, list) or len(photos) > 50 or any(not isinstance(v, str) or len(v) > 2048 for v in photos):
                raise ValueError("photo_refs must contain at most 50 string references")
            payload = canonical(body)
        except (TypeError, ValueError) as exc:
            raise ApiError(400, str(exc))
        with self.lock, self.db:
            self.db.execute("BEGIN IMMEDIATE")
            if submission_id is not None:
                existing = self.db.execute(
                    "SELECT candidate_id,status,payload_hash FROM candidates WHERE client_submission_id=?",
                    (submission_id,)).fetchone()
                if existing:
                    if existing["payload_hash"] != payload_hash(payload):
                        raise ApiError(409, "client_submission_id reused with different content")
                    return {"candidate_id": existing["candidate_id"], "status": existing["status"]}
            for rid in set(ids):
                row = self.db.execute("SELECT session_id,payload FROM observations WHERE record_id=?", (rid,)).fetchone()
                if row is None or row[0] != sid:
                    raise ApiError(400, "evidence records must exist in the same session")
                if json.loads(row[1]).get("candidate_consent") is not True:
                    raise ApiError(400, "each evidence record must have recording-time candidate consent")
            cid = str(uuid.uuid4())
            self.db.execute("INSERT INTO candidates(candidate_id,session_id,status,payload,created_ms,client_submission_id,payload_hash) "
                            "VALUES(?,?,?,?,?,?,?)", (cid, sid, "submitted", payload, now(), submission_id, payload_hash(payload)))
            self.db.execute("INSERT INTO reviews(candidate_id,old_status,new_status,reason,actor,at_ms) VALUES(?,?,?,?,?,?)",
                            (cid, None, "submitted", "consented submission", "app", now()))
            return {"candidate_id": cid, "status": "submitted"}

    def observation_page(self, before=None):
        return self._sample_page("observations", "record", before)

    def scan_window_page(self, before=None):
        return self._sample_page("scan_windows", "window", before)

    def _sample_page(self, table, field, before):
        where, args = "", ()
        if before is not None:
            if not before.isascii() or not before.isdigit() or len(before) > 19 or int(before) > 2**63-1:
                raise ApiError(400, "invalid observation cursor" if field == "record" else "invalid scan window cursor")
            where, args = "WHERE rowid < ?", (int(before),)
        with self.lock:
            rows = self.db.execute(
                f"SELECT rowid, received_ms, payload FROM {table} {where} ORDER BY rowid DESC LIMIT 51",
                args).fetchall()
            total = self.db.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]
        return {"total": total, "next": str(rows[49][0]) if len(rows) > 50 else None,
                "rows": [{"received_ms": row[1], field: json.loads(row[2])} for row in rows[:50]]}

    def list_candidates(self):
        with self.lock:
            rows = self.db.execute("""
                SELECT candidate_id, session_id, status, created_ms,
                       json_extract(payload, '$.title') AS title,
                       CASE WHEN json_extract(payload, '$.title') IS NOT NULL
                            THEN json_extract(payload, '$.destination_id') END AS destination_id
                FROM candidates
                ORDER BY created_ms DESC, rowid DESC
            """)
            return [dict(row) for row in rows]

    def detail(self, cid):
        with self.lock:
            row = self.db.execute("SELECT candidate_id,session_id,status,payload,created_ms FROM candidates WHERE candidate_id=?",
                                  (cid,)).fetchone()
            if row is None:
                raise ApiError(404, "candidate not found")
            result = dict(row)
            result["payload"] = json.loads(result["payload"])
            result["reviews"] = [dict(r) for r in self.db.execute("SELECT * FROM reviews WHERE candidate_id=? ORDER BY id", (cid,))]
            return result

    def submission_status(self, body):
        ids = body.get("client_submission_ids") if isinstance(body, dict) else None
        if (not isinstance(ids, list) or not 1 <= len(ids) <= 50
                or any(not isinstance(key, str) or not key.strip() for key in ids)):
            raise ApiError(400, "expected 1..50 submission IDs")
        submissions, unknown = [], []
        with self.lock, self.db:
            self.db.execute("BEGIN")
            for key in dict.fromkeys(ids):
                row = self.db.execute("""
                    SELECT c.client_submission_id,c.candidate_id,c.status,r.reason,
                           coalesce(r.at_ms,c.created_ms) AS updated_ms
                    FROM candidates c LEFT JOIN reviews r ON r.id=(
                        SELECT id FROM reviews WHERE candidate_id=c.candidate_id ORDER BY id DESC LIMIT 1)
                    WHERE c.client_submission_id=?""", (key,)).fetchone()
                if row is None:
                    unknown.append(key)
                    continue
                route = self.db.execute("""
                    SELECT route_id,status FROM routes WHERE candidate_id=?
                    AND status IN ('active','withdrawn')
                    ORDER BY status='active' DESC,created_ms DESC,rowid DESC LIMIT 1""",
                    (row["candidate_id"],)).fetchone()
                submissions.append(dict(row, route=dict(route) if route else None))
        return dict(submissions=submissions, unknown=unknown)

    def withdraw_submission(self, body):
        if not isinstance(body, dict):
            raise ApiError(400, "object required")
        key = body.get("client_submission_id")
        reason = body.get("reason", "withdrawn by submitter")
        if not isinstance(key, str) or not key.strip() or not isinstance(reason, str) or len(reason) > 2000:
            raise ApiError(400, "invalid submission ID or reason")
        with self.lock, self.db:
            self.db.execute("BEGIN IMMEDIATE")
            row = self.db.execute("SELECT candidate_id FROM candidates WHERE client_submission_id=?", (key,)).fetchone()
            if row is None:
                raise ApiError(404, "submission not found")
            return self._transition(row[0], "withdrawn", reason, "app")

    def transition(self, cid, body):
        status, reason = body.get("status"), body.get("reason")
        try:
            text(reason, "reason", 2000)
        except ValueError as exc:
            raise ApiError(400, str(exc))
        with self.lock, self.db:
            self.db.execute("BEGIN IMMEDIATE")
            return self._transition(cid, status, reason, "admin")

    def _transition(self, cid, status, reason, actor):
        # Both callers hold the lock and an immediate transaction.
        allowed = {"submitted": {"under_review", "withdrawn"}, "under_review": {"approved", "rejected", "withdrawn"},
                   "approved": {"withdrawn"}, "rejected": {"under_review", "withdrawn"}, "published": {"withdrawn"}, "withdrawn": set()}
        row = self.db.execute("SELECT status FROM candidates WHERE candidate_id=?", (cid,)).fetchone()
        if not row:
            raise ApiError(404, "candidate not found")
        current = row[0]
        result = dict(candidate_id=cid, status=status,
                      deployment_action_required=current == "published" and status == "withdrawn")
        if actor == "app":
            result["withdrawn_route_id"] = None
            if current == "withdrawn":
                previous = self.db.execute("SELECT old_status FROM reviews WHERE candidate_id=? "
                                           "AND new_status='withdrawn' ORDER BY id DESC LIMIT 1", (cid,)).fetchone()
                result["deployment_action_required"] = bool(previous and previous[0] == "published")
                return result
        if status not in allowed[current]:
            raise ApiError(409, "invalid candidate transition")
        stamp = now()
        self.db.execute("UPDATE candidates SET status=? WHERE candidate_id=?", (status, cid))
        if status == "withdrawn":
            if actor == "app":
                route = self.db.execute("SELECT route_id FROM routes WHERE candidate_id=? AND status='active'",
                                        (cid,)).fetchone()
                result["withdrawn_route_id"] = route[0] if route else None
            self.db.execute("UPDATE routes SET status='withdrawn',updated_ms=?,last_reason=? "
                            "WHERE candidate_id=? AND status!='withdrawn'", (stamp, reason, cid))
        self.db.execute("INSERT INTO reviews(candidate_id,old_status,new_status,reason,actor,at_ms) VALUES(?,?,?,?,?,?)",
                        (cid, current, status, reason, actor, stamp))
        return result

    def campus(self, version):
        try:
            return Campus(self.root / version)
        except (OSError, KeyError, ValueError, TypeError, OverflowError) as exc:
            raise ApiError(409, "published campus map is unavailable or invalid") from exc

    def create_route(self, body):
        cid = text(body.get("candidate_id"), "candidate_id")
        with self.lock, self.db:
            self.db.execute("BEGIN IMMEDIATE")
            candidate = self.detail(cid)
            if candidate["status"] not in ("approved", "published"):
                raise ApiError(409, "candidate must be approved")
            prior = self.db.execute("SELECT detail FROM routes WHERE candidate_id=? AND status='active'",
                                    (cid,)).fetchone()
            if prior:
                route = json.loads(prior["detail"])
            else:
                kind = body.get("kind")
                if kind not in ("graph", "polyline"):
                    raise ValueError("kind must be graph or polyline")
                field = "node_ids" if kind == "graph" else "polyline"
                if ("polyline" if kind == "graph" else "node_ids") in body:
                    raise ValueError("supply only the geometry for the selected kind")
                label = text(body.get("start_label"), "start_label", 100)
                title = text(body.get("title", candidate["payload"].get("title")), "title", 100)
                dest = text(body.get("destination_id", candidate["payload"].get("destination_id")), "destination_id")
                note = body.get("note", "")
                if not isinstance(note, str) or len(note) > 2000:
                    raise ValueError("note must be a string up to 2000 characters")
                release = self.db.execute("SELECT value FROM settings WHERE key='current_release'").fetchone()
                if not release:
                    raise ApiError(409, "publish a campus map before creating a route")
                campus = self.campus(release[0])
                if kind == "graph" and text(body.get("map_version"), "map_version") != campus.version:
                    raise ApiError(409, "map_version differs from current map")
                points = body.get(field)
                start, end, length = campus.geometry(kind, points, dest)
                route = dict(route_id="r-" + uuid.uuid4().hex, kind=kind, title=title, destination_id=dest,
                             schema_version=1, start_label=label, start=start, end=end, length_m=length,
                             map_version=campus.version if kind == "graph" else None, note=note)
                route[field] = points
                stamp = now()
                self.db.execute("INSERT INTO routes VALUES(?,?,'active',?,?,?,NULL)",
                                (route["route_id"], cid, canonical(route), stamp, stamp))
            response = {key: route[key] for key in ("route_id","kind","start_label","start","end","length_m")}
            return dict(response, candidate_id=cid, status="active", created=prior is None)

    def admin_routes(self):
        with self.lock:
            rows = self.db.execute("""
                SELECT route_id, candidate_id, status, created_ms, updated_ms, last_reason,
                       json_extract(detail, '$.title') AS title, json_extract(detail, '$.kind') AS kind,
                       json_extract(detail, '$.destination_id') AS destination_id,
                       json_extract(detail, '$.map_version') AS map_version,
                       json_extract(detail, '$.start_label') AS start_label,
                       json_extract(detail, '$.length_m') AS length_m
                FROM routes ORDER BY created_ms DESC, rowid DESC
            """)
            return {"routes": [dict(row) for row in rows]}

    def withdraw_route(self, rid, body):
        if not isinstance(body, dict) or body.get("status") != "withdrawn":
            raise ApiError(400, "status must be withdrawn")
        try:
            reason = text(body.get("reason"), "reason", 2000)
        except ValueError as exc:
            raise ApiError(400, str(exc)) from exc
        with self.lock, self.db:
            changed = self.db.execute(
                "UPDATE routes SET status='withdrawn', last_reason=?, updated_ms=? "
                "WHERE route_id=? AND status IN ('active','needs_review')", (reason, now(), rid))
            if not changed.rowcount:
                if self.db.execute("SELECT 1 FROM routes WHERE route_id=?", (rid,)).fetchone() is None:
                    raise ApiError(404, "route not found")
                raise ApiError(409, "route already withdrawn")
        return {"route_id": rid, "status": "withdrawn"}

    def route_list(self):
        with self.lock:
            release = self.db.execute("SELECT value FROM settings WHERE key='current_release'").fetchone()
            version = self.campus(release[0]).version if release else None
            rows = self.db.execute("SELECT route_id,status,detail,created_ms FROM routes ORDER BY created_ms,route_id")
            routes, withdrawn = [], []
            for row in rows:
                if row["status"] == "withdrawn":
                    withdrawn.append(row["route_id"])
                elif row["status"] == "active":
                    detail = json.loads(row["detail"])
                    keys = ("route_id","title","kind","destination_id","map_version","start_label","start","length_m")
                    routes.append(dict({k: detail[k] for k in keys}, created_ms=row["created_ms"]))
            return dict(current_map_version=version, routes=routes, withdrawn_route_ids=withdrawn)

    def public_route(self, rid):
        with self.lock:
            row = self.db.execute("SELECT detail FROM routes WHERE route_id=? AND status='active'", (rid,)).fetchone()
            if not row:
                raise ApiError(404, "route not found")
            return json.loads(row[0])

    def recheck_routes(self, version):
        rows = self.db.execute("SELECT route_id,detail FROM routes WHERE status='active' "
                               "AND json_extract(detail,'$.kind')='graph'").fetchall()
        kept, invalid = 0, []
        if rows:
            campus = self.campus(version)
        for rid, payload in rows:
            route = json.loads(payload)
            try:
                start, end, length = campus.geometry("graph", route["node_ids"], route["destination_id"])
            except ValueError as exc:
                self.db.execute("UPDATE routes SET status='needs_review',last_reason=?,updated_ms=? WHERE route_id=?",
                                (str(exc), now(), rid))
                invalid.append(rid)
            else:
                route.update(map_version=campus.version, start=start, end=end, length_m=length)
                self.db.execute("UPDATE routes SET detail=?,updated_ms=? WHERE route_id=?", (canonical(route), now(), rid))
                kept += 1
        return dict(kept=kept, needs_review_route_ids=invalid)

    def publish(self, body):
        """Admin provides a local staging directory populated by B/C. No arbitrary URL downloads."""
        try:
            version = text(body.get("version"), "version", 64)
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", version) or ".." in version or version.endswith('.'):
                raise ValueError("invalid version")
            if body.get("compatibility") != 1:
                raise ValueError("only compatibility 1 supported")
            source = Path(text(body.get("source_dir"), "source_dir", 2048)).resolve()
            candidate_ids = body.get("candidate_ids", [])
            if not isinstance(candidate_ids, list) or len(candidate_ids) > 1000 or any(not isinstance(v, str) for v in candidate_ids):
                raise ValueError("invalid candidate_ids")
            filenames = {"map": "map.json", "graph": "graph.json", "destinations": "destinations.json", "model": "model.json"}
            for name in filenames.values():
                file = source / name
                if not file.is_file() or file.stat().st_size > 20 * 1024 * 1024:
                    raise ValueError(f"missing/oversized asset: {name}")
        except (ValueError, TypeError, OSError) as exc:
            raise ApiError(400, str(exc))
        with self.lock:
            if (self.root / version).exists() or self.db.execute("SELECT 1 FROM releases WHERE version=?", (version,)).fetchone():
                raise ApiError(409, "version already exists; versions are immutable")
            for cid in candidate_ids:
                if self.detail(cid)["status"] != "approved":
                    raise ApiError(409, "all candidate_ids must be approved")
            temp = Path(tempfile.mkdtemp(prefix=".staging-", dir=self.root))
            try:
                assets = []
                parsed = {}
                for logical, name in filenames.items():
                    try:
                        with (source / name).open("rb") as stream:
                            data = stream.read(20 * 1024 * 1024 + 1)
                        if len(data) > 20 * 1024 * 1024:
                            raise ValueError("asset exceeds size limit")
                        parsed[logical] = json.loads(data.decode("utf-8"))
                    except (OSError, ValueError, RecursionError) as exc:
                        raise ApiError(400, f"{name}: {exc}") from exc
                    (temp / name).write_bytes(data)
                    assets.append({"name": logical, "url": f"/v1/assets/{version}/{name}",
                                   "sha256": hashlib.sha256(data).hexdigest(), "size": len(data)})
                try:
                    validate_release_assets(parsed)
                except ValueError as exc:
                    raise ApiError(400, str(exc)) from exc
                manifest = {"version": version, "compatibility": 1, "assets": assets}
                (temp / "manifest.json").write_text(canonical(manifest), encoding="utf-8")
                # Validate route dependencies before installing the immutable release directory.
                if self.db.execute("SELECT 1 FROM routes WHERE status='active' AND json_extract(detail,'$.kind')='graph' LIMIT 1").fetchone():
                    self.campus(temp.name)
                temp.rename(self.root / version)
                with self.db:
                    self.db.execute("INSERT INTO releases VALUES(?,?,?,?)", (version, canonical(manifest), canonical(candidate_ids), now()))
                    self.db.execute("INSERT OR REPLACE INTO settings VALUES('current_release',?)", (version,))
                    self.db.execute("INSERT INTO deployment_history(version,action,reason,at_ms) VALUES(?,?,?,?)", (version, "publish", "approved release", now()))
                    for cid in candidate_ids:
                        self.db.execute("UPDATE candidates SET status='published' WHERE candidate_id=?", (cid,))
                        self.db.execute("INSERT INTO reviews(candidate_id,old_status,new_status,reason,actor,at_ms) VALUES(?,?,?,?,?,?)",
                                        (cid, "approved", "published", version, "admin", now()))
                    recheck = self.recheck_routes(version)
                return dict(manifest, route_recheck=recheck)
            finally:
                if temp.exists():
                    shutil.rmtree(temp)

    def release_list(self):
        with self.lock:
            active = self.db.execute("SELECT value FROM settings WHERE key='current_release'").fetchone()
            current = active[0] if active else None
            versions = self.db.execute("SELECT version, created_ms FROM releases "
                                       "ORDER BY created_ms DESC, rowid DESC").fetchall()
            history = self.db.execute("SELECT version, action, reason, at_ms FROM deployment_history "
                                      "ORDER BY at_ms DESC, id DESC").fetchall()
        releases = []
        for version, created_ms in versions:
            # Previously published bundles may lack a graph version or an intact asset.
            try:
                graph = json.loads((self.root / version / "graph.json").read_text(encoding="utf-8"))
                map_version = graph.get("version") if isinstance(graph, dict) else None
            except (OSError, ValueError):
                map_version = None
            releases.append(dict(version=version, created_ms=created_ms, current=version == current,
                                 map_version=map_version if isinstance(map_version, str) else None))
        return dict(current_version=current, releases=releases, history=[dict(row) for row in history])

    def current(self):
        with self.lock:
            row = self.db.execute("SELECT r.manifest FROM releases r JOIN settings s ON r.version=s.value WHERE s.key='current_release'").fetchone()
            if row is None:
                raise ApiError(404, "no release published")
            return json.loads(row[0])

    def rollback(self, body):
        version = body.get("version")
        try:
            text(body.get("reason"), "reason", 2000)
        except ValueError as exc:
            raise ApiError(400, str(exc))
        with self.lock, self.db:
            row = self.db.execute("SELECT manifest FROM releases WHERE version=?", (version,)).fetchone()
            if not row:
                raise ApiError(404, "release not found")
            manifest = json.loads(row[0])
            for asset in manifest["assets"]:
                path = self.root / version / (asset["name"] + ".json")
                if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != asset["sha256"]:
                    raise ApiError(409, "release integrity check failed")
            self.db.execute("INSERT OR REPLACE INTO settings VALUES('current_release',?)", (version,))
            self.db.execute("INSERT INTO deployment_history(version,action,reason,at_ms) VALUES(?,?,?,?)", (version, "rollback", body["reason"], now()))
            return dict(manifest, route_recheck=self.recheck_routes(version))


def now():
    return int(time.time() * 1000)


class Application:
    def __init__(self, store, app_token, admin_token):
        if not app_token or not admin_token or app_token == admin_token:
            raise ValueError("different nonempty APP_TOKEN and ADMIN_TOKEN are required")
        self.store, self.app_token, self.admin_token = store, app_token, admin_token

    def authorize(self, token, admin=False):
        expected = self.admin_token if admin else self.app_token
        if not hmac.compare_digest(token or "", "Bearer " + expected):
            raise ApiError(401, "unauthorized")

    def route(self, method, path, token=None, body=None):
        if method == "GET" and path == "/health":
            return {"status": "ok", "candidate_submission_idempotency": True}
        if method == "GET" and path == "/v1/releases/current":
            return self.store.current()
        if path.startswith("/v1/admin/"):
            self.authorize(token, True)
            if method == "GET" and path == "/v1/admin/scan-windows":
                return self.store.scan_window_page()
            if method == "GET" and path.startswith("/v1/admin/scan-windows/before/"):
                return self.store.scan_window_page(path.removeprefix("/v1/admin/scan-windows/before/"))
            if method == "GET" and path == "/v1/admin/observations":
                return self.store.observation_page()
            if method == "GET" and path.startswith("/v1/admin/observations/before/"):
                return self.store.observation_page(path.rsplit("/", 1)[1])
            if method == "GET" and path == "/v1/admin/candidates":
                return {"candidates": self.store.list_candidates()}
            if method == "POST" and path == "/v1/admin/routes":
                try:
                    return self.store.create_route(body or {})
                except ValueError as exc:
                    raise ApiError(400, str(exc)) from exc
            if method == "GET" and path == "/v1/admin/routes":
                return self.store.admin_routes()
            if method == "POST" and path.startswith("/v1/admin/routes/"):
                return self.store.withdraw_route(path.removeprefix("/v1/admin/routes/"), body)
            if path.startswith("/v1/admin/candidates/"):
                cid = path.removeprefix("/v1/admin/candidates/")
                if method == "GET":
                    return self.store.detail(cid)
                if method == "POST":
                    return self.store.transition(cid, body or {})
            if method == "GET" and path == "/v1/admin/releases":
                return self.store.release_list()
            if method == "POST" and path == "/v1/admin/releases":
                return self.store.publish(body or {})
            if method == "POST" and path == "/v1/admin/releases/rollback":
                return self.store.rollback(body or {})
        elif method == "GET" and (path == "/v1/routes" or path.startswith("/v1/routes/")):
            self.authorize(token)
            return self.store.route_list() if path == "/v1/routes" else self.store.public_route(path[len("/v1/routes/"):])
        elif method == "POST":
            self.authorize(token)
            if path == "/v1/observations/batch":
                return self.store.batch(body)
            if path == "/v1/scan-windows/batch":
                return self.store.batch(body, windows=True)
            if path == "/v1/candidates/status":
                return self.store.submission_status(body)
            if path == "/v1/candidates/withdraw":
                return self.store.withdraw_submission(body)
            if path == "/v1/candidates":
                return self.store.candidate(body)
        raise ApiError(404, "not found")


def make_handler(app):
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            self.handle_request()

        def do_POST(self):
            self.handle_request()

        def handle_request(self):
            try:
                path = unquote(urlsplit(self.path).path)
                if self.command == "GET" and path == "/admin":
                    self.respond(200, Path(__file__).with_name("admin.html").read_bytes(), "text/html; charset=utf-8")
                    return
                if self.command == "GET" and path.startswith("/v1/assets/"):
                    parts = path.split("/")
                    if len(parts) != 5 or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", parts[3]) or parts[4] not in {"map.json", "graph.json", "destinations.json", "model.json"}:
                        raise ApiError(404, "asset not found")
                    with app.store.lock:
                        row = app.store.db.execute("SELECT manifest FROM releases WHERE version=?", (parts[3],)).fetchone()
                    if not row:
                        raise ApiError(404, "release not found")
                    data = (app.store.root / parts[3] / parts[4]).read_bytes()
                    self.respond(200, data, "application/json")
                    return
                body = None
                if self.command == "POST":
                    size = int(self.headers.get("Content-Length", "0"))
                    if not 0 < size <= 4_000_000:
                        raise ApiError(413, "body must be 1..4000000 bytes")
                    body = json.loads(self.rfile.read(size))
                    if not isinstance(body, dict):
                        raise ApiError(400, "JSON object required")
                result = app.route(self.command, path, self.headers.get("Authorization"), body)
                self.respond(200, canonical(result).encode())
            except ApiError as exc:
                self.respond(exc.status, canonical({"error": exc.message}).encode())
            except (ValueError, TypeError, json.JSONDecodeError):
                self.respond(400, b'{"error":"invalid request"}')
            except Exception:
                self.respond(500, b'{"error":"internal error; inspect server environment"}')

        def respond(self, status, data, content_type="application/json; charset=utf-8"):
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *_):
            pass  # do not log bearer tokens or raw candidate records
    return Handler


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--data", default="data")
    args = parser.parse_args()
    directory = Path(args.data)
    directory.mkdir(parents=True, exist_ok=True)
    store = Store(directory / "sensor.db", directory / "releases")
    app = Application(store, os.environ.get("APP_TOKEN"), os.environ.get("ADMIN_TOKEN"))
    server = ThreadingHTTPServer((args.host, args.port), make_handler(app))
    print(f"SensorAE reference server: http://{args.host}:{args.port}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        store.close()
