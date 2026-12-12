"""Checks server/knn/train.py (the team's model.json and official-error tool) against
B's rules. server/ is only imported, never changed. Every record here is SYNTHETIC
(made-up session/device IDs, positions and RSSI); no real collection data is stored.

Known differences are asserted as they are, so a change on either side is noticed
(docs/B_HANDOFF.md section 11).
"""

import contextlib
import importlib.util
import io
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import types
import unittest

import ble_positioning as bp
import ble_train as bt
from test_ble_train import no_network

REPO = Path(__file__).resolve().parents[1]
BUNDLE = REPO / "campus-route" / "data" / "bundle"
FIXTURE = Path(__file__).resolve().parent / "fixtures" / "knn_cases.synthetic.json"
sys.path.insert(0, str(REPO / "server"))
from api import Store, validate_release_assets  # noqa: E402  (server/ is read-only, imported as is)


def load_server_train():
    # Loaded under its own name so it cannot clash with any other module called "train".
    spec = importlib.util.spec_from_file_location("server_knn_train", REPO / "server" / "knn" / "train.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


st = load_server_train()

with (BUNDLE / "map.json").open(encoding="utf-8") as _stream:
    MAP = json.load(_stream)
ORIGIN = bp.Origin.from_dict(MAP["origin"])

# Three made-up places inside the campus boundary and their made-up RSSI signatures.
PLACES = {
    "A": (bp.from_local(10.0, 10.0, ORIGIN), {"sensor 01": -60, "sensor 02": -80}),
    "B": (bp.from_local(110.0, 60.0, ORIGIN), {"sensor 02": -62, "sensor 07": -78}),
    "C": (bp.from_local(-90.0, 40.0, ORIGIN), {"sensor 07": -61, "sensor 01": -85}),
}
SLOT_MS = 10_000
BASE_SLOT = 170_000_000  # utc 1_700_000_000_000 ms


def record(sid, index, sensor, rssi, utc_ms, place, mode="collection"):
    (lat, lon), _ = PLACES[place]
    return {"record_id": f"{sid}-{index}", "session_id": sid, "device_id": "synthetic-device",
            "sensor_id": sensor, "rssi": rssi, "utc_ms": utc_ms, "elapsed_ns": utc_ms * 1_000_000,
            "raw_hex": "", "mode": mode, "parse_status": "ok",
            "gps_lat": lat, "gps_lon": lon, "gps_accuracy": 5.0, "gps_age_ms": 0, "gps_provider": "gps"}


def session(sid, place, slots=3, first_slot=BASE_SLOT, extra=None):
    """Per utc 10 s slot, packets at +1.0, +4.0 and +8.5 s; the +8.5 s label is 1.5 s from the slot end."""
    _, signature = PLACES[place]
    signature = dict(signature, **(extra or {}))
    rows, n = [], 0
    for slot in range(first_slot, first_slot + slots):
        for offset in (1_000, 4_000, 8_500):
            for sensor, rssi in signature.items():
                rows.append(record(sid, n, sensor, rssi, slot * SLOT_MS + offset, place))
                n += 1
    return rows


def store_rows(store, rows, windows=()):
    """Stores rows (validate_record) and scan windows (validate_window) through Store.batch."""
    for kind, items, field in (("records", rows, "records"), ("windows", list(windows), "windows")):
        for start in range(0, len(items), 200):
            response = store.batch({"batch_id": f"synthetic-{kind}-{start}", field: items[start:start + 200]},
                                   windows=kind == "windows")
            bad = [r for r in response["results"] if r["status"] != "stored"]
            if bad:
                raise AssertionError(f"server rejected synthetic {kind}: {bad[:3]}")


def store_db(folder, rows):
    """A real server Store database holding the rows (each one passes validate_record)."""
    store = Store(folder / "server.db", folder / "releases")
    try:
        store_rows(store, rows)
    finally:
        store.db.close()
    return folder / "server.db"


def ascii_map(folder):
    # ASCII copy of the bundle map: train.py reads it with the platform default encoding.
    path = folder / "map.ascii.json"
    path.write_text(json.dumps(MAP, ensure_ascii=True), encoding="ascii")
    return path


def server_train(db, folder, out_name="out", version="synthetic-server-001", k=3):
    out = folder / out_name
    with contextlib.redirect_stdout(io.StringIO()):  # train.py prints a summary line
        st.run(types.SimpleNamespace(db=str(db), map=str(ascii_map(folder)), out=str(out), version=version, k=k,
                                     seed=42, allow_unverified_provider=False))
    return out


def run_server_train(rows, version="synthetic-server-001", k=3):
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        out = server_train(store_db(folder, rows), folder, version=version, k=k)
        model = json.loads((out / "model.json").read_text(encoding="utf-8"))
        report = json.loads((out / "report.json").read_text(encoding="utf-8"))
    return model, report


def assets(model):
    result = {"model": model}
    for name in ("map", "graph", "destinations"):
        with (BUNDLE / f"{name}.json").open(encoding="utf-8") as stream:
            result[name] = json.load(stream)
    return result


class ServerTrainModelTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        rows = []
        for n, place in enumerate("ABCABC"):
            rows += session(f"synthetic-session-{n}", place, first_slot=BASE_SLOT + 100 * n)
        rows.append(record("synthetic-guide", 0, "sensor 01", -60, BASE_SLOT * SLOT_MS + 8_500, "A", mode="guidance")
                    | {"gps_lat": None, "gps_lon": None, "gps_accuracy": None, "gps_age_ms": None,
                       "gps_provider": None})
        cls.model, cls.report = run_server_train(rows)

    def test_model_passes_our_parser_and_the_release_check(self):
        self.assertGreater(len(self.model["fingerprints"]), 0)
        parsed = bp.KnnModel.from_dict(self.model)
        self.assertEqual(parsed.k, 3)
        validate_release_assets(assets(self.model))

    def test_model_is_usable_by_our_estimator(self):
        parsed = bp.KnnModel.from_dict(self.model)
        (lat, lon), signature = PLACES["B"]
        pattern = {"sensors": [{"sensor_id": s, "rssi_median": v} for s, v in signature.items()]}
        result = bp.estimate(parsed, pattern, ORIGIN)
        self.assertEqual(result.status, "valid")
        self.assertLess(bp.haversine_m(result.latitude, result.longitude, lat, lon), 0.5)

    def test_report_shape_used_by_the_handoff(self):
        # Facts the handoff relies on: one test session in six, guidance excluded, and the
        # two NRF-11 numbers left empty by train.py.
        self.assertEqual(len(self.report["test_sessions"]), 2)
        self.assertEqual(self.report["excluded_modes"], {"guidance": 1})
        self.assertIsNone(self.report["walking_duration_seconds"])
        self.assertIsNone(self.report["official_prediction_availability"])
        self.assertFalse(self.report["deployable"])

    def test_empty_training_set_still_passes_the_checks(self):
        # Only guidance rows: no collection session, zero fingerprints.
        model, _ = run_server_train([record("synthetic-guide", 0, "sensor 01", -60, BASE_SLOT * SLOT_MS, "A",
                                            mode="guidance") | {"gps_lat": None, "gps_lon": None,
                                                                "gps_accuracy": None, "gps_age_ms": None,
                                                                "gps_provider": None}])
        self.assertEqual(model["fingerprints"], [])
        self.assertEqual(bp.KnnModel.from_dict(model).fingerprints, ())
        validate_release_assets(assets(model))


class ServerTrainRuleDifferenceTests(unittest.TestCase):
    """Known differences between train.py and the phone, asserted as they are now."""

    def test_rssi_below_minus_104_is_dropped_before_the_median(self):
        # sensor 03 is heard in every window, but only at -110: train.py drops those packets,
        # so its fingerprint value is the missing value. The phone would count it as received.
        rows = []
        for n, place in enumerate("AAAAA"):
            rows += session(f"synthetic-session-{n}", place, first_slot=BASE_SLOT + 100 * n,
                            extra={"sensor 03": -110})
        model, _ = run_server_train(rows)
        column = model["sensor_order"].index("sensor 03")
        self.assertTrue(model["fingerprints"])
        self.assertEqual({fp["rssi"][column] for fp in model["fingerprints"]}, {-105})

    def test_train_py_keeps_exactly_the_shared_rssi_range(self):
        # The phone and PC filter (fixture rssi_range, bp.RSSI_MIN/MAX) equals train.py's own check.
        with FIXTURE.open(encoding="utf-8") as stream:
            declared = json.load(stream)["rssi_range"]
        low, high = declared["min"], declared["max"]
        self.assertEqual((low, high), (bp.RSSI_MIN, bp.RSSI_MAX))
        sensors = {"sensor 01": low, "sensor 02": low - 1, "sensor 03": high, "sensor 04": high + 1}
        rows = [record("synthetic-session-0", n, sensor, rssi, BASE_SLOT * SLOT_MS + 8_500, "A")
                for n, (sensor, rssi) in enumerate(sensors.items())]
        windows, _ = st.windows(rows, {"synthetic-session-0"}, MAP, False)
        vector = dict(zip(st.ORDER, windows[0]["rssi"]))
        self.assertEqual([vector[s] for s in sensors], [low, -105, high, -105])

    def test_sensor_order_is_always_all_34_sensors(self):
        rows = []
        for n, place in enumerate("ABABA"):
            rows += session(f"synthetic-session-{n}", place, first_slot=BASE_SLOT + 100 * n)
        model, _ = run_server_train(rows)
        self.assertEqual(model["sensor_order"], [f"sensor {i:02d}" for i in range(1, 35)])
        self.assertEqual((model["missing_rssi"], model["max_distance_db"], model["window_s"]), (-105, 12, 10))


class ServerPredictFixtureTests(unittest.TestCase):
    """train.py predict on the shared fixture (the same file the phone and PC tests read)."""

    @classmethod
    def setUpClass(cls):
        with FIXTURE.open(encoding="utf-8") as stream:
            cls.fixture = json.load(stream)
        cls.origin = cls.fixture["origin"]
        cls.tolerance = cls.fixture["tolerance"]

    def predict(self, case, drop_missing_value_inputs=False):
        model = self.fixture["models"][case["model"]]
        readings = {s["sensor_id"]: s["rssi_median"] for s in case["pattern"]}
        if drop_missing_value_inputs:
            readings = {k: v for k, v in readings.items() if v != model["missing_rssi"]}
        vector = [readings.get(sensor, model["missing_rssi"]) for sensor in model["sensor_order"]]
        return st.predict(vector, model, self.origin), model, readings

    def assert_same(self, name, result, expected):
        if expected["latitude"] is None:
            self.assertIsNone(result, name)
            return
        self.assertIsNotNone(result, name)
        self.assertEqual(result["status"], expected["status"], name)
        offset = bp.haversine_m(result["lat"], result["lon"], expected["latitude"], expected["longitude"])
        self.assertLessEqual(offset, self.tolerance["position_m"], name)
        self.assertAlmostEqual(result["radius_m"], expected["uncertainty_m"], delta=self.tolerance["uncertainty_m"],
                               msg=name)

    def test_cases_without_a_known_difference_match(self):
        for case in self.fixture["knn_cases"]:
            name, expected = case["name"], case["expected"]
            if name.startswith("input received at -105") or expected["status"] == "no_model":
                continue
            with self.subTest(name):
                result, _, _ = self.predict(case)
                self.assert_same(name, result, expected)

    def test_difference_input_at_missing_value_is_unreceived(self):
        # Phone and PC: a sensor in the pattern is received whatever its value (fixture: distances
        # 2.08/4.51/..., range 12.14 m, 3 received). train.py reads -105 as "not received", so it
        # equals our estimate without that sensor (range 12.26 m), outside the 0.1 m tolerance.
        # Since phone and PC drop RSSI below -104 before the pattern, a -105 median no longer
        # comes from real packets; the case stays as a rule check of the KNN step alone.
        case = next(c for c in self.fixture["knn_cases"] if c["name"].startswith("input received at -105"))
        result, model, readings = self.predict(case)
        expected = case["expected"]
        self.assertGreater(abs(result["radius_m"] - expected["uncertainty_m"]), self.tolerance["uncertainty_m"])
        without, _, kept = self.predict(case, drop_missing_value_inputs=True)
        self.assertEqual(result, without)
        ours = bp.estimate(bp.KnnModel.from_dict(model),
                           {"sensors": [{"sensor_id": s, "rssi_median": v} for s, v in kept.items()]},
                           bp.Origin.from_dict(self.origin))
        self.assertLess(bp.haversine_m(result["lat"], result["lon"], ours.latitude, ours.longitude), 1e-6)
        self.assertAlmostEqual(result["radius_m"], ours.uncertainty_m, places=6)

    def test_difference_empty_model_is_unknown_not_model_missing(self):
        # Phone and PC: zero fingerprints means "model missing" (no estimate, nothing submitted).
        # train.py returns None, the same value it uses for unknown. periodic.py removes such a
        # model.json, so it is not published by that path.
        case = next(c for c in self.fixture["knn_cases"] if c["expected"]["status"] == "no_model")
        result, _, _ = self.predict(case)
        self.assertIsNone(result)


def scan_window(sid, slot, place, counts, **extra):
    (lat, lon), _ = PLACES[place]
    window = {"window_id": f"{sid}-w{slot}", "session_id": sid, "device_id": "synthetic-device",
              "mode": "collection", "interruption": "none",
              "start_utc_ms": slot * SLOT_MS, "end_utc_ms": (slot + 1) * SLOT_MS,
              "start_elapsed_ns": slot * SLOT_MS * 1_000_000, "end_elapsed_ns": (slot + 1) * SLOT_MS * 1_000_000,
              "scan_active_ms": 10_000, "packet_count": sum(counts.values()), "sensor_counts": dict(counts),
              "gps_lat": lat, "gps_lon": lon, "gps_accuracy": 5.0, "gps_age_ms": 1_000, "gps_provider": "gps"}
    window.update(extra)
    return window


def session_windows(sid, place, slots=3, first_slot=BASE_SLOT, **extra):
    _, signature = PLACES[place]
    counts = {sensor: 3 for sensor in signature}
    return [scan_window(sid, slot, place, counts, **extra) for slot in range(first_slot, first_slot + slots)]


def fetch_from_store(store, kind):
    """The admin download (ble_train.fetch_all) served by the real Store pages, without HTTP."""
    page = store.observation_page if kind == "observations" else store.scan_window_page

    def get(path):
        prefix = f"/v1/admin/{kind}"
        return page(None) if path == prefix else page(path[len(prefix + "/before/"):])
    field = "record" if kind == "observations" else "window"
    return [row[field] for row in bt.fetch_all(get, kind)["rows"]]


class EvaluateServerModelTests(unittest.TestCase):
    """ble_train evaluate-server-model on a real manual train.py run over a Store database."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        folder = Path(self.tmp.name)
        rows, windows = [], []
        for n, place in enumerate("ABCABC"):
            sid, first = f"synthetic-session-{n}", BASE_SLOT + 100 * n
            rows += session(sid, place, first_slot=first)
            # One stopped-scan window per session: in the walking time, not in the ratio.
            windows += session_windows(sid, place, first_slot=first)
            windows.append(scan_window(sid, first + 3, place, {}, interruption="scan_restart"))
        store = Store(folder / "server.db", folder / "releases")
        try:
            store_rows(store, rows, windows)
            self.server_out = server_train(folder / "server.db", folder)
            self.observations = fetch_from_store(store, "observations")
            self.scan_windows = fetch_from_store(store, "scan-windows")
        finally:
            store.db.close()
        self.model = json.loads((self.server_out / "model.json").read_text(encoding="utf-8"))
        self.server_report = json.loads((self.server_out / "report.json").read_text(encoding="utf-8"))

    def evaluate(self, observations=None, report=None, model=None):
        return bt.evaluate_server_model(self.observations if observations is None else observations,
                                        self.scan_windows, ORIGIN, model or self.model,
                                        report or self.server_report)

    def test_same_data_is_confirmed_by_input_sha256(self):
        self.assertEqual(bt.server_input_sha256(self.observations), self.server_report["input_sha256"])
        report = self.evaluate()
        self.assertEqual(report["data_check"]["method"], "input_sha256")
        self.assertTrue(report["data_check"]["input_sha256_match"])
        self.assertFalse(any("did not match" in item for item in report["limitations"]))

    def test_four_numbers_on_the_train_py_test_sessions(self):
        report = self.evaluate()
        s = report["summary"]
        tests = len(self.server_report["test_sessions"])
        self.assertEqual(tests, 2)
        self.assertEqual(s["test_sessions"], tests)
        self.assertEqual(s["official_error_median_m"], self.server_report["median_error_m"])
        self.assertEqual(s["official_pairs"], self.server_report["predicted_windows"])
        # 4 windows of 10 s per test session (3 full + 1 stopped); ratio over the 3 full ones.
        self.assertEqual(s["walking_time_s"], 40.0 * tests)
        self.assertEqual(report["evaluation"]["predictable_windows"], 3 * tests)
        self.assertEqual(s["predictable_ratio"], 1.0)
        self.assertLess(s["phone_rule_error_median_m"], 0.5)
        self.assertEqual(s["phone_rule_pairs"], 3 * tests)
        self.assertFalse(report["goal"]["met"])  # fewer than 100 official pairs
        self.assertTrue(any("Only for a manual server/knn/train.py run" in item for item in report["limitations"]))

    def test_changed_data_falls_back_to_session_checks(self):
        extra = dict(self.observations[0], record_id="synthetic-extra-row")
        report = self.evaluate(observations=self.observations + [extra])
        check = report["data_check"]
        self.assertEqual(check["method"], "sessions_only")
        self.assertFalse(check["input_sha256_match"])
        self.assertEqual(check["test_sessions_in_download"], 2)
        self.assertEqual(check["train_test_overlap"], 0)
        self.assertIn("input_sha256 did not match", report["limitations"][0])

    def test_missing_test_session_stops(self):
        gone = self.server_report["test_sessions"][0]
        with self.assertRaisesRegex(ValueError, "test sessions are not in the downloaded"):
            self.evaluate(observations=[o for o in self.observations if o["session_id"] != gone])

    def test_overlapping_sessions_or_other_run_stop(self):
        overlap = dict(self.server_report, train_sessions=self.server_report["train_sessions"]
                       + self.server_report["test_sessions"][:1])
        with self.assertRaisesRegex(ValueError, "both train_sessions and test_sessions"):
            self.evaluate(report=overlap)
        with self.assertRaisesRegex(ValueError, "different train.py runs"):
            self.evaluate(model=dict(self.model, model_version="synthetic-other"))

    def test_periodic_and_exploratory_runs_are_flagged(self):
        periodic = dict(self.server_report, model_version="packet-1000", kind="exploratory_unverified_provider")
        report = self.evaluate(report=periodic, model=dict(self.model, model_version="packet-1000"))
        self.assertTrue(any("periodic.py" in item and "packet-N" in item for item in report["limitations"]))
        self.assertTrue(any("not 'strict'" in item for item in report["limitations"]))

    def test_report_has_no_session_ids(self):
        text = json.dumps(self.evaluate()) + bt.server_report_markdown(self.evaluate())
        for sid in self.server_report["train_sessions"] + self.server_report["test_sessions"]:
            self.assertNotIn(sid, text)

    def test_cli_runs_offline_and_names_the_sources(self):
        data, out = Path(self.tmp.name) / "data", Path(self.tmp.name) / "server_eval"
        data.mkdir()
        bt.atomic_json(data / "observations.json",
                       {"total": len(self.observations), "rows": [{"received_ms": 1, "record": r} for r in self.observations]})
        bt.atomic_json(data / "scan_windows.json",
                       {"total": len(self.scan_windows), "rows": [{"received_ms": 1, "window": w} for w in self.scan_windows]})
        with no_network() as attempts, contextlib.redirect_stdout(io.StringIO()):
            code = bt.main(["evaluate-server-model", "--data", str(data), "--server-out", str(self.server_out),
                            "--map", str(BUNDLE / "map.json"), "--output", str(out)])
        self.assertEqual(attempts, [])
        self.assertEqual(code, 0)
        self.assertEqual(sorted(p.name for p in out.iterdir()), ["report.json", "report.md"])
        text = (out / "report.md").read_text(encoding="utf-8")
        for label in ("오차 중앙값(공식)", "train.py", "시험 세션 수", "보행 시간", "예측 가능 비율",
                      "폰 규칙 기준 오차 중앙값", "input_sha256 일치", "Only for a manual server/knn/train.py run"):
            self.assertIn(label, text)


if __name__ == "__main__":
    unittest.main()
