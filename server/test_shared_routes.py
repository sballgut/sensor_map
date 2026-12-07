import json
import tempfile
import unittest
from pathlib import Path

from api import ApiError, Application, Store


class SharedRouteTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.stage = root / "stage"
        self.stage.mkdir()
        self.store = Store(root / "sensor.db", root / "releases")
        self.addCleanup(self.store.close)
        self.api = Application(self.store, "app", "admin")
        self.nodes = [dict(id=id_, latitude=0, longitude=lon)
                      for id_, lon in (("a", 0), ("b", 0.0001), ("c", 0.0002))]
        self.edges = [dict(distance=10, directed=True, **{"from": a, "to": b})
                      for a, b in (("a","b"), ("b","c"), ("a","c"))]

    def publish(self, version):
        # A notch in the northern boundary permits two in-bounds endpoints
        # to have an out-of-bounds connecting segment.
        polygon = [(-100,-100),(100,-100),(100,100),(10,100),(10,5),(-10,5),(-10,100),(-100,100)]
        assets = dict(graph=dict(nodes=self.nodes, edges=self.edges),
                      map=dict(origin=dict(latitude=0, longitude=0), boundary=[dict(x=x,y=y) for x,y in polygon]),
                      destinations=dict(destinations=[dict(id="dest",nodeId="c")]), model=dict(sensor_order=[], fingerprints=[]))
        for name, data in assets.items():
            (self.stage / (name+".json")).write_text(json.dumps(dict(data, version=version)))
        return self.store.publish(dict(version="bundle-"+version, compatibility=1, source_dir=str(self.stage)))

    def candidate(self):
        import uuid
        point = dict(latitude=0, longitude=0, utc_ms=1, segment=0, source="gps", uncertainty_m=2, status="valid")
        body = dict(session_id="private", title="Walk", destination_id="dest", map_version="v1", consent=True,
                    consent_at_ms=0, client_submission_id=str(uuid.uuid4()), evidence_record_ids=[],
                    position_estimates=[point, dict(point, utc_ms=2)])
        cid = self.store.candidate(body)["candidate_id"]
        for status in ("under_review","approved"):
            self.store.transition(cid, dict(status=status,reason="checked"))
        return cid

    def create(self, body):
        return self.api.route("POST", "/v1/admin/routes", "Bearer admin", body)

    def get(self, path="/v1/routes"):
        return self.api.route("GET", path, "Bearer app")

    def test_manager_lists_and_withdraws_active_and_invalidated_routes(self):
        path = "/v1/admin/routes"
        def manage(method="GET", suffix="", body=None):
            return self.api.route(method, path + suffix, "Bearer admin", body)

        self.assertEqual({"routes": []}, manage())
        self.publish("v1")
        cid = self.candidate()
        base = dict(kind="graph", map_version="v1", start_label="gate")
        first = self.create(dict(base, candidate_id=cid, node_ids=["a","b","c"]))["route_id"]
        second = self.create(dict(base, candidate_id=self.candidate(), node_ids=["a","c"]))["route_id"]
        self.edges.pop(0)
        self.publish("v2")
        rows = manage()["routes"]
        self.assertEqual([second, first], [row["route_id"] for row in rows])
        self.assertEqual(["active","needs_review"], [row["status"] for row in rows])
        self.assertIn("a -> b", rows[1]["last_reason"])
        self.assertEqual(set(rows[0]), set("route_id candidate_id title kind status destination_id map_version "
                                           "start_label length_m created_ms updated_ms last_reason".split()))
        body = dict(status="withdrawn", reason="공사")
        for method, suffix, token, data, code in [
                ("GET", "", "Bearer app", None, 401),
                ("POST", "/"+first, "Bearer app", body, 401),
                ("POST", "/missing", "Bearer admin", body, 404),
                ("POST", "/"+second, "Bearer admin", dict(body, status="active"), 400),
                ("POST", "/"+second, "Bearer admin", dict(body, reason="  "), 400),
                ("POST", "/"+second, "Bearer admin", dict(body, reason="x"*2001), 400)]:
            with self.assertRaises(ApiError) as error:
                self.api.route(method, path+suffix, token, data)
            self.assertEqual(code, error.exception.status)
        for rid in (first, second):
            self.assertEqual(dict(status="withdrawn", route_id=rid), manage("POST", "/"+rid, body))
            with self.assertRaises(ApiError) as error:
                manage("POST", "/"+rid, dict(body, reason="another reason"))
            self.assertEqual(409, error.exception.status)
            with self.assertRaises(ApiError) as error:
                self.get("/v1/routes/"+rid)
            self.assertEqual(404, error.exception.status)
        self.assertEqual("approved", self.store.detail(cid)["status"])
        self.assertEqual([], self.get()["routes"])
        self.assertCountEqual([first, second], self.get()["withdrawn_route_ids"])
        for row in manage()["routes"]:
            self.assertEqual(("withdrawn", "공사"), (row["status"], row["last_reason"]))

    def test_admin_release_list_tracks_rollback_and_route_recheck(self):
        path = "/v1/admin/releases"
        def listing():
            return self.api.route("GET", path, "Bearer admin")

        for token in (None, "Bearer app"):
            with self.assertRaises(ApiError) as error:
                self.api.route("GET", path, token)
            self.assertEqual(401, error.exception.status)
        self.assertEqual(dict(current_version=None, releases=[], history=[]), listing())
        edge = self.edges.pop(0)
        self.publish("old-map")
        self.edges.append(edge)
        self.publish("new-map")
        rid = self.create(dict(candidate_id=self.candidate(), kind="graph", map_version="new-map",
                               start_label="gate", node_ids=["a","b","c"]))["route_id"]
        self.assertEqual("bundle-new-map", listing()["current_version"])
        result = self.api.route("POST", path + "/rollback", "Bearer admin",
                                dict(version="bundle-old-map", reason="restore"))
        self.assertEqual([rid], result["route_recheck"]["needs_review_route_ids"])
        data = listing()
        self.assertEqual("bundle-old-map", data["current_version"])
        self.assertEqual([("bundle-new-map","new-map",False), ("bundle-old-map","old-map",True)],
                         [(r["version"],r["map_version"],r["current"]) for r in data["releases"]])
        self.assertEqual([("rollback","bundle-old-map","restore"), ("publish","bundle-new-map","approved release"),
                          ("publish","bundle-old-map","approved release")],
                         [(r["action"],r["version"],r["reason"]) for r in data["history"]])
        (self.store.root / "bundle-new-map" / "graph.json").unlink()
        self.assertIsNone(listing()["releases"][0]["map_version"])

    def test_graph_lifecycle(self):
        cid = self.candidate()
        body = dict(candidate_id=cid, kind="graph", map_version="v1", node_ids=["a","b","c"], start_label="gate")
        with self.assertRaises(ApiError) as error:
            self.create(body)
        self.assertEqual(error.exception.status, 409)
        self.publish("v1")
        with self.assertRaises(ApiError) as error:
            self.api.route("POST", "/v1/admin/routes", "Bearer app", body)
        self.assertEqual(error.exception.status, 401)
        with self.assertRaises(ApiError) as error:
            self.create(dict(body, node_ids=["b","a","c"]))
        self.assertIn("b -> a", error.exception.message)
        route = self.create(body)
        self.assertTrue(route["created"])
        self.assertFalse(self.create(body)["created"])
        other = self.create(dict(body, candidate_id=self.candidate(), node_ids=["a","c"]))
        self.assertNotEqual(other["route_id"], route["route_id"])
        self.assertEqual(len(self.get()["routes"]), 2)
        path = "/v1/routes/"+route["route_id"]
        detail = self.get(path)
        self.assertEqual(detail["length_m"], 20)
        self.assertEqual(detail["node_ids"], ["a","b","c"])
        self.assertNotIn("candidate_id", detail)
        self.edges.pop(0)
        result = self.publish("v2")
        self.assertEqual(result["route_recheck"]["needs_review_route_ids"], [route["route_id"]])
        self.assertEqual(self.get()["routes"][0]["map_version"], "v2")
        with self.assertRaises(ApiError) as error:
            self.get(path)
        self.assertEqual(error.exception.status, 404)
        self.store.transition(cid, dict(status="withdrawn", reason="closed"))
        self.assertIn(route["route_id"], self.get()["withdrawn_route_ids"])

    def test_polyline_boundary_and_endpoint(self):
        self.publish("v1")
        body = dict(candidate_id=self.candidate(), kind="polyline", start_label="gate")
        for points, message in [
                ([[0.0004,-0.0004],[0.0004,0.0004],[0,0.0002]], "boundary"),
                ([[0,0],[0,-0.0006]], " m from destination"),
                ([[0,0],[91,0]], "latitude")]:
            with self.subTest(points=points), self.assertRaises(ApiError) as error:
                self.create(dict(body, polyline=points))
            self.assertIn(message, error.exception.message)
        points = [[0,0],[0,0.0002]]
        route = self.create(dict(body, polyline=points))
        detail = self.get("/v1/routes/"+route["route_id"])
        self.assertEqual(detail["polyline"], points)
        self.assertIsNone(detail["map_version"])
        self.assertAlmostEqual(detail["length_m"], 22.2)
