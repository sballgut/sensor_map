import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import threading
import unittest
import uuid
from unittest.mock import patch
import urllib.request
from http.server import ThreadingHTTPServer

import api
import maintenance as m
from test_api import record
from test_scan_windows import window


class MaintenanceTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.path = self.root / "live" / "sensor.db"
        self.path.parent.mkdir()
        self.folder = self.root / "copies"
        self.live = api.Store(self.path, self.root / "maps")
        self.addCleanup(self.live.close)
        self.live.batch(dict(batch_id="obs", records=[record(candidate_consent=True)]))
        self.live.batch(dict(batch_id="win", windows=[window()]), windows=True)

    def command(self, *args):
        out = io.StringIO()
        with patch.object(sys, "argv", ["maintenance.py", *map(str, args)]), contextlib.redirect_stdout(out):
            m.main()
        return out.getvalue()

    def test_finish_requires_confirmation_and_clears_dependencies(self):
        cid = self.live.candidate(dict(session_id="s1", consent=True, description="sample",
                                       evidence_record_ids=["r1"]))["candidate_id"]
        with self.live.db:
            self.live.db.execute("INSERT INTO routes VALUES('r',?,'active','{}',0,0,NULL)", (cid,))
            self.live.db.execute("INSERT INTO releases VALUES('v','{}',?,0)", (json.dumps([cid]),))
        original = m.counts(self.live.db)
        for args in ([], ["--dry-run"]):
            preview = json.loads(self.command("finish", self.path, *args))
            self.assertEqual(original, m.counts(self.live.db))
            self.assertTrue(all(preview[t] == 1 for t in m.END_TABLES))
        self.command("finish", self.path, "--confirm", "DELETE-PROJECT-DATA")
        self.assertEqual({t: 0 for t in m.END_TABLES}, m.counts(self.live.db, m.END_TABLES))
        self.assertEqual("[]", self.live.db.execute("SELECT candidate_ids FROM releases").fetchone()[0])

    def test_legacy_expiry_and_latest_transition(self):
        with patch("api.now", return_value=0):
            cid = self.live.candidate(dict(session_id="s1", consent=True, description="sample",
                                           estimates=[dict(latitude=1)], evidence_record_ids=["r1"]))["candidate_id"]
            for state in ("under_review","rejected","under_review"):
                self.live.transition(cid, dict(status=state, reason="check"))
        with patch("api.now", return_value=m.MONTH_MS):
            self.live.transition(cid, dict(status="rejected", reason="again"))
        self.assertEqual(0, m.cleanup(self.path, now_ms=m.MONTH_MS+1, apply=True))
        self.assertEqual(1, m.cleanup(self.path, now_ms=2*m.MONTH_MS, apply=True))
        self.assertEqual([], self.live.detail(cid)["payload"]["estimates"])

    def test_rotation_and_verification(self):
        self.folder.mkdir()
        other = self.folder / "sensorae-manual.db"
        other.touch()
        copies = [m.backup(self.path, self.folder) for _ in range(8)]
        self.assertFalse(copies[0].exists())
        self.assertTrue(other.exists())
        self.assertTrue(all(p.exists() for p in copies[1:]))
        self.assertIn("observations 1 1", self.command("verify", self.path, copies[-1]))
        self.live.batch(dict(batch_id="another", records=[record("r2")]))
        with self.assertRaises(SystemExit):
            self.command("verify", self.path, copies[-1])

    def start(self, store):
        app = api.Application(store, "test-app", "test-admin")
        http = ThreadingHTTPServer(("127.0.0.1", 0), api.make_handler(app))
        thread = threading.Thread(target=http.serve_forever, args=(0.02,), daemon=True)
        thread.start()
        self.addCleanup(http.server_close)
        self.addCleanup(thread.join)
        self.addCleanup(http.shutdown)
        return "http://127.0.0.1:" + str(http.server_port)

    def test_http_status_and_withdraw(self):
        base = self.start(self.live)
        key = str(uuid.uuid4())
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

        def post(suffix, body):
            req = urllib.request.Request(base + "/v1/candidates" + suffix,
                                         data=json.dumps(body).encode(),
                                         headers={"Authorization":"Bearer test-app", "Content-Type":"application/json"})
            with opener.open(req, timeout=5) as response:
                self.assertEqual(200, response.status)
                return json.load(response)

        candidate = post("", dict(client_submission_id=key, session_id="s1", consent=True,
                                  description="private sample", evidence_record_ids=["r1"]))
        query = dict(client_submission_ids=[key])
        self.assertEqual("submitted", post("/status", query)["submissions"][0]["status"])
        result = post("/withdraw", dict(client_submission_id=key))
        self.assertEqual(candidate["candidate_id"], result["candidate_id"])
        self.assertEqual("withdrawn", post("/status", query)["submissions"][0]["status"])

    def test_live_backup_and_restored_http_counts(self):
        original = self.start(self.live)
        self.live.db.execute("PRAGMA journal_mode=WAL")
        with self.live.db:
            self.live.db.execute("INSERT INTO settings VALUES('pending','not committed')")
            snapshot = m.backup(self.path, self.folder)
        restored = api.Store(snapshot, self.root / "test-maps")
        self.addCleanup(restored.close)
        self.assertIsNone(restored.db.execute("SELECT * FROM settings WHERE key='pending'").fetchone())
        copy = self.start(restored)
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        for endpoint in ("observations", "scan-windows"):
            totals = []
            for base in (original, copy):
                req = urllib.request.Request(base + "/v1/admin/" + endpoint,
                                             headers={"Authorization":"Bearer test-admin"})
                with opener.open(req, timeout=5) as response:
                    totals.append(json.load(response)["total"])
            self.assertEqual([1, 1], totals)
