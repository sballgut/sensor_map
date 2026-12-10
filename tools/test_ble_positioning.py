"""Tests for ble_positioning.py against the shared synthetic fixture."""

import json
import math
from pathlib import Path
import unittest

import ble_positioning as bp

FIXTURE = Path(__file__).resolve().parent / "fixtures" / "knn_cases.synthetic.json"


def load_fixture():
    with FIXTURE.open(encoding="utf-8") as handle:
        return json.load(handle)


class SharedKnnCaseTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fixture = load_fixture()
        cls.origin = bp.Origin.from_dict(cls.fixture["origin"])
        cls.tolerance = cls.fixture["tolerance"]

    def test_fixture_declares_synthetic(self):
        self.assertIn("synthetic", FIXTURE.name)
        self.assertIn("SYNTHETIC", self.fixture["_comment"])

    def test_knn_cases(self):
        for case in self.fixture["knn_cases"]:
            with self.subTest(case["name"]):
                model = bp.KnnModel.from_dict(self.fixture["models"][case["model"]])
                result = bp.estimate(model, {"sensors": case["pattern"]}, self.origin)
                expected = case["expected"]
                if expected["status"] == "no_model":
                    self.assertIsNone(result)
                    continue
                self.assertIsNotNone(result)
                self.assertEqual(result.status, expected["status"])
                self.assertEqual(result.model_version, model.model_version)
                self.assertEqual(list(result.neighbors), expected["neighbors"])
                self.assertEqual(result.received_count, expected["received_count"])
                self.assertEqual(result.ignored_sensor_count, expected["ignored_sensor_count"])
                if expected["distances_db"] is not None:
                    self.assertEqual(len(result.distances_db), len(expected["distances_db"]))
                    for actual, want in zip(result.distances_db, expected["distances_db"]):
                        self.assertAlmostEqual(actual, want, delta=self.tolerance["distance_db"])
                if expected["latitude"] is None:
                    self.assertIsNone(result.latitude)
                    self.assertIsNone(result.longitude)
                    self.assertIsNone(result.uncertainty_m)
                else:
                    error = bp.haversine_m(result.latitude, result.longitude,
                                           expected["latitude"], expected["longitude"])
                    self.assertLessEqual(error, self.tolerance["position_m"])
                    self.assertAlmostEqual(result.uncertainty_m, expected["uncertainty_m"],
                                           delta=self.tolerance["uncertainty_m"])

    def test_pattern_cases(self):
        for case in self.fixture["pattern_cases"]:
            with self.subTest(case["name"]):
                pattern = bp.build_pattern(case["observations"], case["end_ms"])
                self.assertEqual(pattern, case["expected"])

    def test_rssi_range_matches_the_fixture(self):
        declared = self.fixture["rssi_range"]
        self.assertEqual((declared["min"], declared["max"]), (bp.RSSI_MIN, bp.RSSI_MAX))

    def test_rssi_filter_cases(self):
        # Same steps as the phone: keep the usable RSSI range, then build the pattern.
        cases = self.fixture["rssi_filter_cases"]
        self.assertEqual(len(cases), 3)
        for case in cases:
            with self.subTest(case["name"]):
                pattern = bp.build_pattern(bp.keep_usable_rssi(case["observations"]), case["end_ms"])
                self.assertEqual(pattern, case["expected"])
                if "model" in case:
                    model = bp.KnnModel.from_dict(self.fixture["models"][case["model"]])
                    result = bp.estimate(model, pattern, self.origin)
                    self.assertEqual(result.status, case["expected_status"])
                    self.assertEqual(result.received_count, case["expected_received_count"])

    def test_usable_rssi_bounds(self):
        for value, kept in ((-104, True), (-105, False), (0, True), (1, False), (-104.5, False),
                            (True, False), (None, False), ("-60", False)):
            with self.subTest(value=value):
                self.assertIs(bp.usable_rssi(value), kept)

    def test_sensor_id_cases(self):
        for case in self.fixture["sensor_id_cases"]:
            with self.subTest(repr(case["input"])):
                self.assertEqual(bp.normalize_sensor_id(case["input"]), case["expected"])


class CoreRuleTests(unittest.TestCase):
    origin = bp.Origin(36.6285, 127.4565)

    def test_median_rule(self):
        self.assertEqual(bp.median([-71, -60]), -65.5)
        self.assertEqual(bp.median([-70, -80, -75]), -75.0)
        with self.assertRaises(ValueError):
            bp.median([])

    def test_elapsed_ms_truncates_like_java(self):
        self.assertEqual(bp.elapsed_ms(1_999_999), 1)
        self.assertEqual(bp.elapsed_ms(-1_999_999), -1)

    def test_local_projection_round_trip(self):
        x, y = bp.to_local(36.6299, 127.457, self.origin)
        self.assertGreater(x, 0)
        self.assertGreater(y, 0)
        latitude, longitude = bp.from_local(x, y, self.origin)
        self.assertAlmostEqual(latitude, 36.6299, places=10)
        self.assertAlmostEqual(longitude, 127.457, places=10)
        self.assertEqual(bp.to_local(36.6285, 127.4565, self.origin), (0.0, 0.0))

    def test_haversine_uses_6371000(self):
        self.assertAlmostEqual(bp.haversine_m(36.0, 127.0, 37.0, 127.0),
                               6_371_000 * math.pi / 180, places=6)
        self.assertEqual(bp.haversine_m(36.6, 127.4, 36.6, 127.4), 0.0)

    def test_no_model_means_no_estimate(self):
        pattern = {"sensors": [{"sensor_id": "sensor 01", "rssi_median": -60}]}
        self.assertIsNone(bp.estimate(None, pattern, self.origin))

    def test_empty_pattern_is_unknown(self):
        model = bp.KnnModel.from_dict(load_fixture()["models"]["spec_example"])
        result = bp.estimate(model, {"sensors": []}, self.origin)
        self.assertEqual(result.status, "unknown")
        self.assertEqual(result.received_count, 0)

    def test_model_validation(self):
        good = load_fixture()["models"]["spec_example"]
        self.assertEqual(bp.KnnModel.from_dict(good).k, 3)
        broken = [
            dict(good, type="svm"),
            dict(good, k=0),
            dict(good, k=1.5),
            dict(good, k=True),
            dict(good, sensor_order="sensor 01"),
            dict(good, fingerprints={}),
            dict(good, fingerprints=[{"lat": 36.6, "lon": 127.4, "rssi": [-60]}]),
            dict(good, fingerprints=[{"lat": "x", "lon": 127.4, "rssi": [-60, -60, -60]}]),
            dict(good, missing_rssi=None),
        ]
        for value in broken:
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    bp.KnnModel.from_dict(value)


if __name__ == "__main__":
    unittest.main()
