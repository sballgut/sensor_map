import sqlite3
import tempfile
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch

import api
import test_shared_routes
from maintenance import cleanup, MONTH_MS


class SubmissionTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.path = self.root / "sensor.db"
        self.store = api.Store(self.path, self.root / "releases")
        self.addCleanup(lambda: self.store.close())
        self.app = api.Application(self.store, "app", "admin")

    def submit(self, state="submitted"):
        point = dict(source="gps", utc_ms=10, segment=0, status="valid",
                     latitude=0, longitude=0, uncertainty_m=1)
        body = dict(session_id="session", consent=True, consent_at_ms=1, title="private",
                    destination_id="dest", map_version="v1", evidence_record_ids=[],
                    client_submission_id=str(uuid.uuid4()), position_estimates=[point, dict(point, utc_ms=11)])
        cid = self.store.candidate(body)["candidate_id"]
        if state != "submitted":
            self.move(cid, "under_review")
        if state in ("approved", "published", "rejected"):
            self.move(cid, "rejected" if state == "rejected" else "approved")
        if state == "published":
            self.store.publish(dict(version="bundle-new", compatibility=1, source_dir=str(self.stage),
                                    candidate_ids=[cid]))
        return body, cid

    def move(self, cid, state):
        return self.store.transition(cid, dict(status=state, reason="review " + state))

    def post(self, action, body, token="Bearer app"):
        return self.app.route("POST", "/v1/candidates/" + action, token, body)

    def status(self, *ids):
        return self.post("status", dict(client_submission_ids=list(ids)))

    def withdraw(self, key):
        return self.post("withdraw", dict(client_submission_id=key))

    def error(self, code, *args):
        with self.assertRaises(api.ApiError) as err:
            self.post(*args)
        self.assertEqual(code, err.exception.status)

    def map_fixture(self):
        self.stage = self.root / "stage"
        self.stage.mkdir()
        self.nodes = [dict(id=key, latitude=0, longitude=lon) for key, lon in (("a",0),("c",0.0002))]
        self.edges = [{"from":"a", "to":"c", "distance":22, "directed":True}]
        test_shared_routes.SharedRouteTests.publish(self, "v1")

    def test_mixed_status_order_privacy_and_unknown(self):
        a, cid = self.submit("rejected")
        b, _ = self.submit()
        x, y = a["client_submission_id"], b["client_submission_id"]
        result = self.status("bad2", y, x, "bad1", y, "bad2")
        self.assertEqual(["bad2", "bad1"], result["unknown"])
        first, last = result["submissions"]
        self.assertEqual((y, "submitted"), (first["client_submission_id"], first["status"]))
        self.assertEqual(dict(client_submission_id=x, candidate_id=cid, status="rejected",
                              reason="review rejected", updated_ms=self.store.detail(cid)["reviews"][-1]["at_ms"],
                              route=None), last)
        self.assertEqual(set(first), set(last))
        self.assertEqual(50, len(self.status(*map(str, range(50)))["unknown"]))

    def test_errors_and_auth(self):
        for action in ("status", "withdraw"):
            for token in (None, "Bearer admin"):
                self.error(401, action, {}, token)
        for bad in ([], ["a"]*51, 1, {}, "x", [None], [1], [""]):
            self.error(400, "status", dict(client_submission_ids=bad))
        for bad in ({}, None, [], dict(client_submission_id=7),
                    dict(client_submission_id="x", reason="x"*2001)):
            self.error(400, "withdraw", bad)
        _, cid = self.submit()
        self.error(404, "withdraw", dict(client_submission_id=cid))
        self.error(404, "withdraw", dict(client_submission_id="unknown"))

    def test_all_states_and_repeat(self):
        self.map_fixture()
        for state in ("submitted", "under_review", "approved", "rejected", "published"):
            with self.subTest(state=state):
                body, cid = self.submit(state)
                key = body["client_submission_id"]
                result = self.withdraw(key)
                self.assertEqual(dict(candidate_id=cid, status="withdrawn", withdrawn_route_id=None,
                                      deployment_action_required=state=="published"), result)
                reviews = self.store.detail(cid)["reviews"]
                self.assertEqual(("app", "withdrawn by submitter"), (reviews[-1]["actor"], reviews[-1]["reason"]))
                self.assertEqual(result, self.withdraw(key))
                self.assertEqual(reviews, self.store.detail(cid)["reviews"])

    def test_active_route_and_withdrawal(self):
        self.map_fixture()
        body, cid = self.submit("approved")
        key = body["client_submission_id"]
        rid = self.store.create_route(dict(candidate_id=cid, kind="graph", node_ids=["a","c"],
                                           map_version="v1", start_label="start"))["route_id"]
        row = self.status(key)["submissions"][0]
        self.assertEqual("approved", row["status"])
        self.assertEqual(dict(route_id=rid, status="active"), row["route"])
        self.assertEqual(rid, self.post("withdraw", dict(client_submission_id=key,reason="stop"))["withdrawn_route_id"])
        self.assertIsNone(self.withdraw(key)["withdrawn_route_id"])
        self.assertEqual([], self.store.route_list()["routes"])
        row = self.status(key)["submissions"][0]
        self.assertEqual("stop", row["reason"])
        self.assertEqual(dict(route_id=rid, status="withdrawn"), row["route"])

    def test_route_priority_and_review_only(self):
        body, cid = self.submit("approved")
        key = body["client_submission_id"]
        def route():
            return self.status(key)["submissions"][0]["route"]
        for i, state in enumerate(("needs_review","withdrawn","withdrawn","active","withdrawn")):
            with self.store.db:
                self.store.db.execute("INSERT INTO routes VALUES(?,?,?,'{}',?,?,NULL)", (str(i),cid,state,i,i))
            self.assertEqual((None,"1","2","3","3")[i], (route() or {}).get("route_id"))

    def test_admin_contract(self):
        body, cid = self.submit()
        self.assertEqual(dict(candidate_id=cid, status="withdrawn", deployment_action_required=False),
                         self.move(cid, "withdrawn"))
        self.withdraw(body["client_submission_id"])
        self.assertEqual("admin", self.store.detail(cid)["reviews"][-1]["actor"])
        with self.assertRaises(api.ApiError):
            self.move(cid, "withdrawn")

    def test_expiry_replay_and_reopened(self):
        with patch("api.now", return_value=100):
            body, cid = self.submit("rejected")
            old, wid = self.submit()
            self.withdraw(old["client_submission_id"])
            _, reopened = self.submit("rejected")
            self.move(reopened, "under_review")
        at = 100 + MONTH_MS
        self.assertEqual(0, cleanup(self.path, now_ms=at-86400000, apply=True))
        self.assertEqual(2, cleanup(self.path, now_ms=at))
        self.assertEqual(2, cleanup(self.path, now_ms=at, apply=True))
        self.assertEqual(0, cleanup(self.path, now_ms=at, apply=True))
        for c in (cid, wid):
            self.assertEqual([], self.store.detail(c)["payload"]["position_estimates"])
        self.assertTrue(self.store.detail(reopened)["payload"]["position_estimates"])
        self.assertEqual("rejected", self.status(body["client_submission_id"])["submissions"][0]["status"])
        self.assertEqual(dict(candidate_id=cid, status="rejected"), self.store.candidate(body))
        with self.assertRaises(api.ApiError) as error:
            self.store.candidate(dict(body, position_estimates=[dict(p, latitude=1) for p in body["position_estimates"]]))
        self.assertEqual(409, error.exception.status)

    def test_legacy_hash_backfill_and_no_review(self):
        body, cid = self.submit()
        old = self.root / "old.db"
        with sqlite3.connect(old) as db:
            db.execute("CREATE TABLE candidates(candidate_id TEXT PRIMARY KEY, session_id TEXT, status TEXT, "
                       "payload TEXT, created_ms INTEGER, client_submission_id TEXT)")
            db.execute("INSERT INTO candidates VALUES(?,?,?,?,?,?)",
                       (cid,"session","submitted",api.canonical(dict(body,description="")),42,body["client_submission_id"]))
        db.close()
        migrated = api.Store(old, self.root / "other")
        self.addCleanup(migrated.close)
        self.assertEqual(cid, migrated.candidate(body)["candidate_id"])
        row = migrated.submission_status(dict(client_submission_ids=[body["client_submission_id"]]))["submissions"][0]
        self.assertEqual((None,42), (row["reason"],row["updated_ms"]))
