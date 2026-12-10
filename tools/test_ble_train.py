"""Tests for ble_train.py. Every record here is SYNTHETIC test data (made-up
session/device IDs and positions); no real collection data is stored."""

import contextlib
import io
import json
import math
import os
from pathlib import Path
import socket
import sys
import tempfile
import unittest
from unittest import mock

import ble_positioning as bp
import ble_train as bt

REPO = Path(__file__).resolve().parents[1]
BUNDLE = REPO / "campus-route" / "data" / "bundle"
sys.path.insert(0, str(REPO / "server"))
from api import validate_record, validate_release_assets  # noqa: E402  (server/ is read-only, imported as is)
from scan_windows import validate_window  # noqa: E402

ORIGIN = bp.Origin(36.6285, 127.4565)
SEC = 1_000_000_000
# Three made-up places about 100 m apart and their made-up RSSI signatures.
PLACES = {
    "A": ((36.6290, 127.4560), {"sensor 01": -60, "sensor 02": -80}),
    "B": ((36.6299, 127.4570), {"sensor 02": -62, "sensor 07": -78}),
    "C": ((36.6280, 127.4575), {"sensor 07": -61, "sensor 01": -85}),
}


def gps(lat, lon, age_ms, provider="gps", accuracy=5.0):
    return {"gps_lat": lat, "gps_lon": lon, "gps_accuracy": accuracy,
            "gps_age_ms": age_ms, "gps_provider": provider}


def session(sid, place, windows=3, start_ns=100 * SEC, mode="collection", scan=True,
            obs_gps=None, window_gps=None, window_extra=None, signature=None):
    """Synthetic session: per 10 s window, 3 packets per sensor of the place signature."""
    (lat, lon), default_signature = PLACES[place]
    signature = default_signature if signature is None else signature
    observations, samples = [], []
    for index in range(windows):
        start = start_ns + index * 10 * SEC
        counts = {}
        for offset in (1, 4, 8):
            for sensor, rssi in signature.items():
                record = {"record_id": f"{sid}-{index}-{offset}-{sensor}", "session_id": sid,
                          "device_id": "synthetic-device", "sensor_id": sensor, "rssi": rssi + offset % 2,
                          "elapsed_ns": start + offset * SEC, "utc_ms": 1_700_000_000_000 + (start + offset * SEC) // 1_000_000,
                          "mode": mode, "parse_status": "ok"}
                record.update(gps(lat, lon, 500) if obs_gps is None else obs_gps(lat, lon))
                observations.append(record)
                counts[sensor] = counts.get(sensor, 0) + 1
        sample = {"window_id": f"{sid}-w{index}", "session_id": sid, "device_id": "synthetic-device",
                  "mode": mode, "interruption": "none", "start_utc_ms": 1, "end_utc_ms": 10_001,
                  "start_elapsed_ns": start, "end_elapsed_ns": start + 10 * SEC,
                  "scan_active_ms": 10_000, "packet_count": sum(counts.values()), "sensor_counts": counts}
        sample.update(gps(lat, lon, 1_000) if window_gps is None else window_gps(lat, lon))
        if window_extra and index in window_extra:
            sample.update(window_extra[index])
        samples.append(sample)
    return observations, (samples if scan else [])


@contextlib.contextmanager
def no_network():
    """Refuse every socket connection and name lookup; yields the list of attempts.

    Patches the socket layer itself, so any client (urllib opener, http.client,
    create_connection) is caught, not only urllib.request.urlopen.
    """
    attempts: list = []

    def refuse_connect(sock, address, *args, **kwargs):
        attempts.append(("connect", address))
        raise OSError("network blocked by test")

    def refuse_lookup(host, *args, **kwargs):
        attempts.append(("getaddrinfo", host))
        raise OSError("network blocked by test")

    with mock.patch.object(socket.socket, "connect", refuse_connect), \
            mock.patch.object(socket.socket, "connect_ex", refuse_connect), \
            mock.patch.object(socket, "getaddrinfo", refuse_lookup), \
            mock.patch.object(socket, "create_connection",
                              lambda address, *a, **k: refuse_connect(None, address)):
        yield attempts


def combine(*sessions):
    observations, windows = [], []
    for obs, win in sessions:
        observations += obs
        windows += win
    return observations, windows


class SplitTests(unittest.TestCase):
    def test_hash_split_is_deterministic_disjoint_and_stable(self):
        ids = [f"synthetic-session-{n:03d}" for n in range(200)]
        train, test, method = bt.split_sessions(ids, None, 0.2)
        self.assertEqual((train, test), bt.split_sessions(reversed(ids), None, 0.2)[:2])
        self.assertFalse(set(train) & set(test))
        self.assertEqual(set(train) | set(test), set(ids))
        self.assertEqual(method["method"], "sha256_prefix")
        self.assertTrue(10 < len(test) < 70)
        # Adding sessions never moves an existing one.
        _, more_test, _ = bt.split_sessions(ids + [f"synthetic-extra-{n}" for n in range(50)], None, 0.2)
        self.assertEqual(set(more_test) & set(ids), set(test))

    def test_explicit_split_overrides_hash(self):
        train, test, method = bt.split_sessions(["s1", "s2", "s3"], ["s2", "missing"], 0.2)
        self.assertEqual(test, ["s2"])
        self.assertEqual(train, ["s1", "s3"])
        self.assertEqual(method["requested_not_found"], 1)

    def test_test_session_never_reaches_the_model(self):
        observations, windows = combine(session("train-a", "A"), session("train-b", "B"),
                                        session("test-c", "C"))
        model, report, split = bt.run(observations, windows, ORIGIN, "synthetic-001", ["test-c"])
        self.assertEqual(split["test"], ["test-c"])
        self.assertNotIn("test-c", split["train"])
        self.assertEqual(len(model["fingerprints"]), 6)
        c_lat, c_lon = PLACES["C"][0]
        for row in model["fingerprints"]:
            self.assertGreater(bp.haversine_m(row["lat"], row["lon"], c_lat, c_lon), 50)
        self.assertEqual(report["split"]["train_sessions"], 2)
        self.assertEqual(report["split"]["test_sessions"], 1)
        self.assertEqual(report["split"]["session_ids"], 3)


class TruthFilterTests(unittest.TestCase):
    def test_observation_labels_outside_the_rules_are_not_truth(self):
        cases = {
            "provider_not_gps": lambda la, lo: gps(la, lo, 500, provider="network"),
            "accuracy_missing_or_over_20m": lambda la, lo: gps(la, lo, 500, accuracy=20.5),
            "age_missing_or_over_3s": lambda la, lo: gps(la, lo, 3_001),
            "provider_missing": lambda la, lo: gps(la, lo, 500, provider=None),
        }
        for reason, label in cases.items():
            with self.subTest(reason):
                obs, _ = session("fallback", "A", windows=2, scan=False, obs_gps=label)
                data = bt.prepare(obs, [])
                windows = bt.build_windows(data, ["fallback"])
                self.assertTrue(windows)
                self.assertTrue(all(w.truth is None for w in windows))
                self.assertEqual(data.counters[f"observation_truth_excluded:{reason}"], len(obs))

    def test_observation_label_inside_the_rules_is_truth(self):
        # Labels 0 ms old at packets 101, 104, 108, 111, 114, 118 s. Windows start
        # at the first packet: [101, 111) pairs with the 111 s label (0 s off);
        # [111, 121) has the nearest label at 118 s (3 s off), so no truth.
        obs, _ = session("fallback", "A", windows=2, scan=False,
                         obs_gps=lambda la, lo: gps(la, lo, 0, accuracy=20.0))
        windows = bt.build_windows(bt.prepare(obs, []), ["fallback"])
        self.assertEqual([w.source for w in windows], ["observation_10s"] * 2)
        self.assertEqual([w.start_ns for w in windows], [101 * SEC, 111 * SEC])
        self.assertEqual(windows[0].truth.at_ms, 111_000)
        self.assertIsNone(windows[1].truth)
        self.assertTrue(all(w.full_scan is None for w in windows))

    def test_fallback_truth_more_than_2s_from_window_end_is_not_paired(self):
        # Labels measured 2.5 s before the last packet: at most 4.5 s before the end.
        obs, _ = session("fallback", "A", windows=1, scan=False,
                         obs_gps=lambda la, lo: gps(la, lo, 2_500))
        windows = bt.build_windows(bt.prepare(obs, []), ["fallback"])
        self.assertIsNone(windows[0].truth)
        self.assertEqual(windows[0].truth_reason, "no_truth_within_2s")

    def test_scan_window_uses_its_own_gps_label(self):
        bad = {
            "provider_not_gps": lambda la, lo: gps(la, lo, 1_000, provider="fused"),
            "accuracy_missing_or_over_20m": lambda la, lo: gps(la, lo, 1_000, accuracy=25.0),
            "age_missing_or_over_2s": lambda la, lo: gps(la, lo, 2_001),
            "no_gps": lambda la, lo: {"gps_lat": None, "gps_lon": None, "gps_accuracy": None,
                                      "gps_age_ms": None, "gps_provider": None},
        }
        for reason, label in bad.items():
            with self.subTest(reason):
                obs, win = session("scan", "A", windows=2, window_gps=label)
                data = bt.prepare(obs, win)
                windows = bt.build_windows(data, ["scan"])
                self.assertTrue(all(w.truth is None for w in windows))
                self.assertEqual(data.counters[f"window_truth_excluded:{reason}"], 2)

    def test_observation_truth_boundaries(self):
        # Age exactly 3000 ms and accuracy exactly 20 m are truth; one step past is not.
        over_20 = math.nextafter(20.0, math.inf)
        cases = [
            (lambda la, lo: gps(la, lo, 3_000), None),
            (lambda la, lo: gps(la, lo, 3_001), "age_missing_or_over_3s"),
            (lambda la, lo: gps(la, lo, 0, accuracy=20.0), None),
            (lambda la, lo: gps(la, lo, 0, accuracy=over_20), "accuracy_missing_or_over_20m"),
        ]
        for label, reason in cases:
            with self.subTest(reason=reason, label=label(0, 0)):
                obs, _ = session("fallback", "A", windows=2, scan=False, obs_gps=label)
                data = bt.prepare(obs, [])
                windows = bt.build_windows(data, ["fallback"])
                excluded = {k: v for k, v in data.counters.items() if k.startswith("observation_truth_excluded:")}
                if reason is None:
                    self.assertEqual(excluded, {})
                    # Labels at packets 101, 104, 108, 111 ... s minus the age: one
                    # lands within 2 s of the first window end (111 s).
                    self.assertIsNotNone(windows[0].truth)
                else:
                    self.assertEqual(excluded, {f"observation_truth_excluded:{reason}": len(obs)})
                    self.assertTrue(all(w.truth is None for w in windows))

    def test_scan_window_truth_boundaries(self):
        # Scan-window label: age exactly 2000 ms and accuracy exactly 20 m are truth.
        over_20 = math.nextafter(20.0, math.inf)
        cases = [
            (lambda la, lo: gps(la, lo, 2_000), None),
            (lambda la, lo: gps(la, lo, 2_001), "age_missing_or_over_2s"),
            (lambda la, lo: gps(la, lo, 1_000, accuracy=20.0), None),
            (lambda la, lo: gps(la, lo, 1_000, accuracy=over_20), "accuracy_missing_or_over_20m"),
        ]
        for label, reason in cases:
            with self.subTest(reason=reason, label=label(0, 0)):
                obs, win = session("scan", "A", windows=2, window_gps=label)
                data = bt.prepare(obs, win)
                windows = bt.build_windows(data, ["scan"])
                self.assertEqual([w.source for w in windows], ["scan_window"] * 2)
                if reason is None:
                    self.assertTrue(all(w.truth is not None for w in windows))
                    self.assertFalse([k for k in data.counters if k.startswith("window_truth_excluded:")])
                else:
                    self.assertTrue(all(w.truth is None for w in windows))
                    self.assertEqual(data.counters[f"window_truth_excluded:{reason}"], 2)

    def test_guidance_records_are_not_used(self):
        obs, win = session("guide", "A", mode="guidance")
        data = bt.prepare(obs, win)
        self.assertEqual(data.session_modes, {})
        self.assertEqual(data.counters["observation_excluded:mode_guidance"], len(obs))
        self.assertEqual(data.counters["scan_window_excluded:mode_guidance"], len(win))


class ModeRuleTests(unittest.TestCase):
    CANDIDATES = ["collection", "evaluation", "Collection", "EVALUATION", "guidance", "Guidance",
                  " collection", "collection ", "", "walking", None, 1]

    @staticmethod
    def server_accepts(validate, item):
        try:
            validate(item)
        except ValueError:
            return False
        return True

    def pair(self, mode):
        obs, win = session("mode-check", "A", windows=1)
        record = dict(obs[0], raw_hex="", mode=mode, candidate_consent=True)
        window = dict(win[0], mode=mode)
        return record, window

    def test_observations_and_scan_windows_share_one_mode_rule(self):
        for mode in self.CANDIDATES:
            with self.subTest(mode=mode):
                record, window = self.pair(mode)
                data = bt.prepare([record], [window])
                obs_used = "mode-check" in data.observations
                win_used = "mode-check" in data.scan_windows
                self.assertEqual(obs_used, win_used)
                self.assertEqual(bt.record_mode(record), bt.record_mode(window))

    def test_rule_matches_the_server_checks(self):
        # Every mode the server stores is used exactly when it is not guidance.
        for mode in self.CANDIDATES:
            record, window = self.pair(mode)
            for kind, validate, item, used in (
                    ("observation", validate_record, record,
                     lambda d: "mode-check" in d.observations),
                    ("scan_window", validate_window, window,
                     lambda d: "mode-check" in d.scan_windows)):
                if not self.server_accepts(validate, item):
                    continue
                with self.subTest(kind=kind, mode=mode):
                    data = bt.prepare([item] if kind == "observation" else [],
                                      [item] if kind == "scan_window" else [])
                    self.assertEqual(used(data), mode.lower() != "guidance")
        # Sanity: the server really is case-insensitive for observations only.
        self.assertTrue(self.server_accepts(validate_record, self.pair("Collection")[0]))
        self.assertFalse(self.server_accepts(validate_window, self.pair("Collection")[1]))

    def test_mixed_case_observation_mode_is_used_and_counted_lowercase(self):
        obs, win = session("upper", "A", windows=1, mode="Evaluation")
        data = bt.prepare(obs, [])
        self.assertEqual(data.session_modes, {"upper": {"evaluation"}})
        obs, _ = session("upper", "A", windows=1, mode="GUIDANCE")
        data = bt.prepare(obs, [])
        self.assertEqual(data.counters["observation_excluded:mode_guidance"], len(obs))
        obs, _ = session("bad", "A", windows=1, mode=None)
        data = bt.prepare([dict(o, mode=1) for o in obs], [dict(w, mode=None) for w in win])
        self.assertEqual(data.counters["observation_excluded:mode_missing"], len(obs))
        self.assertEqual(data.counters["scan_window_excluded:mode_missing"], len(win))


class WindowTests(unittest.TestCase):
    def test_windows_are_half_open_and_do_not_share_observations(self):
        obs = [{"record_id": "r1", "session_id": "s", "sensor_id": "sensor 01", "rssi": -60,
                "elapsed_ns": 10 * SEC, "mode": "collection"},
               {"record_id": "r2", "session_id": "s", "sensor_id": "sensor 01", "rssi": -70,
                "elapsed_ns": 20 * SEC, "mode": "collection"}]
        windows = bt.build_windows(bt.prepare(obs, []), ["s"])
        self.assertEqual([(w.start_ns, w.end_ns) for w in windows], [(10 * SEC, 20 * SEC), (20 * SEC, 30 * SEC)])
        self.assertEqual([[s["rssi_median"] for s in w.pattern["sensors"]] for w in windows], [[-60.0], [-70.0]])

    def test_stopped_scan_windows_are_not_counted(self):
        extra = {0: {"interruption": "scan_restart"}, 1: {"scan_active_ms": 9_000}}
        observations, windows = combine(session("train-a", "A"),
                                        session("train-x", "A", window_extra=extra),
                                        session("test-a", "A", window_extra=extra, start_ns=900 * SEC))
        model, report, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", ["test-a"])
        self.assertEqual(report["windows"]["train_skipped"], {"scan_not_full": 2})
        self.assertEqual(len(model["fingerprints"]), 4)
        self.assertEqual(report["evaluation"]["predictable_windows"], 1)
        # Span covers all 3 test windows; only the one full-scan window was scored.
        self.assertEqual(report["summary"]["walking_time_s"], 30.0)
        self.assertEqual(report["summary"]["evaluated_window_time_s"], 10.0)
        self.assertEqual(report["evaluation"]["pairs"], 1)


class EndToEndTests(unittest.TestCase):
    def test_metrics_and_predictable_ratio(self):
        silent = {"sensor 30": -60}  # a sensor the model never saw
        observations, windows = combine(
            session("train-a", "A"), session("train-b", "B"), session("train-c", "C"),
            session("test-a", "A", windows=2, start_ns=500 * SEC),
            session("test-silent", "B", windows=1, start_ns=800 * SEC, signature=silent))
        # A test window with no packets at all: still in the denominator.
        empty = dict(windows[-1], window_id="test-empty", session_id="test-empty",
                     sensor_counts={}, packet_count=0)
        windows.append(empty)
        model, report, _ = bt.run(observations, windows, ORIGIN, "synthetic-001",
                                  ["test-a", "test-silent", "test-empty"])
        e = report["evaluation"]
        self.assertEqual(e["predictable_windows"], 4)
        self.assertEqual(e["predicted_windows"], 2)
        self.assertAlmostEqual(report["summary"]["predictable_ratio"], 0.5)
        self.assertEqual(e["pairs"], 2)
        self.assertLess(report["summary"]["error_median_m"], 1.0)
        self.assertEqual(e["windows_with_sensors_outside_model"], 1)
        self.assertEqual(report["summary"]["test_sessions"], 3)
        self.assertEqual(report["summary"]["walking_time_s"], 40.0)
        self.assertEqual(e["evaluated_windows"], 4)
        self.assertEqual(report["summary"]["evaluated_window_time_s"], 40.0)
        self.assertFalse(report["goal"]["met"])  # fewer than 100 pairs
        self.assertEqual(report["windows"]["test_by_method"], {"scan_window": 4})
        self.assertEqual(model["sensor_order"], ["sensor 01", "sensor 02", "sensor 07"])
        self.assertEqual(model["missing_rssi"], -105)
        self.assertEqual((model["k"], model["max_distance_db"], model["window_s"]), (3, 12, 10))

    def test_model_reproduces_training_positions(self):
        observations, windows = combine(session("train-a", "A"), session("train-b", "B"))
        model_json, _, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", [])
        model = bp.KnnModel.from_dict(model_json)
        pattern = {"sensors": [{"sensor_id": "sensor 02", "rssi_median": -62},
                               {"sensor_id": "sensor 07", "rssi_median": -78}]}
        result = bp.estimate(model, pattern, ORIGIN)
        self.assertEqual(result.status, "valid")
        self.assertLess(bp.haversine_m(result.latitude, result.longitude, *PLACES["B"][0]), 0.5)

    def test_values_at_or_below_missing_rssi_are_kept_and_reported(self):
        # With the default -105 the RSSI range (-104..0) keeps every median above it; a
        # custom --missing-rssi inside the range can still meet received medians.
        observations, windows = combine(
            session("train-weak", "A", signature={"sensor 01": -100, "sensor 02": -103}))
        model, report, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", [], missing_rssi=-100)
        # rssi + offset % 2 over offsets 1, 4, 8 gives medians equal to the base value.
        self.assertEqual({tuple(f["rssi"]) for f in model["fingerprints"]}, {(-100.0, -103.0)})
        self.assertEqual(report["limits"], {"received_median_equal_to_missing_rssi": 3,
                                            "received_median_below_missing_rssi": 3})

    def test_rssi_outside_the_range_is_dropped_before_the_pattern(self):
        # sensor 03 heard only at -110/-109: never in a pattern, so not in the model.
        observations, windows = combine(
            session("train-a", "A", signature={"sensor 01": -60, "sensor 03": -110}),
            session("train-weak-only", "B", signature={"sensor 07": -106}, start_ns=500 * SEC))
        model, report, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", [])
        self.assertEqual(model["sensor_order"], ["sensor 01"])
        self.assertEqual(len(model["fingerprints"]), 3)
        self.assertEqual(report["windows"]["train_skipped"], {"no_sensor_received": 3})
        self.assertEqual(report["excluded"]["observation_rssi_outside_-104_0_not_in_patterns"], 18)
        self.assertEqual(report["rules"]["rssi_range"], [-104, 0])

    def test_weak_only_test_window_is_unknown_and_stays_in_the_denominator(self):
        observations, windows = combine(
            session("train-a", "A"), session("train-b", "B"),
            session("test-weak", "A", windows=1, start_ns=900 * SEC, signature={"sensor 01": -110}))
        _, report, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", ["test-weak"])
        e = report["evaluation"]
        self.assertEqual(e["status_counts"], {"scan_window:unknown": 1})
        self.assertEqual((e["predictable_windows"], e["predicted_windows"], e["pairs"]), (1, 0, 0))

    def test_empty_data_gives_an_empty_valid_model(self):
        model, report, _ = bt.run([], [], ORIGIN, "synthetic-001")
        self.assertEqual(model["fingerprints"], [])
        self.assertIsNone(report["summary"]["predictable_ratio"])
        self.assertEqual(report["evaluation"]["pairs"], 0)


class BundleCheckTests(unittest.TestCase):
    def assets(self, model):
        result = {"model": model}
        for name in ("map", "graph", "destinations"):
            with (BUNDLE / f"{name}.json").open(encoding="utf-8") as stream:
                result[name] = json.load(stream)
        return result

    def test_trained_model_passes_server_release_check(self):
        observations, windows = combine(session("train-a", "A"), session("train-b", "B"))
        model, _, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", [])
        validate_release_assets(self.assets(model))
        empty, _, _ = bt.run([], [], ORIGIN, "synthetic-001")
        validate_release_assets(self.assets(empty))

    def test_server_check_is_really_applied(self):
        observations, windows = combine(session("train-a", "A"))
        model, _, _ = bt.run(observations, windows, ORIGIN, "synthetic-001", [])
        model["fingerprints"][0]["rssi"].pop()
        with self.assertRaises(ValueError):
            validate_release_assets(self.assets(model))


class CliTests(unittest.TestCase):
    def test_train_runs_offline_from_downloaded_files(self):
        observations, windows = combine(session("train-a", "A"), session("test-a", "A", start_ns=900 * SEC))
        with tempfile.TemporaryDirectory() as tmp:
            data, out = Path(tmp) / "data", Path(tmp) / "out"
            data.mkdir()
            bt.atomic_json(data / "observations.json", {"total": len(observations),
                                                        "rows": [{"received_ms": 1, "record": r} for r in observations]})
            bt.atomic_json(data / "scan_windows.json", {"total": len(windows),
                                                        "rows": [{"received_ms": 1, "window": w} for w in windows]})
            with no_network() as attempts, contextlib.redirect_stdout(io.StringIO()):
                code = bt.main(["train", "--data", str(data), "--map", str(BUNDLE / "map.json"),
                                "--output", str(out), "--model-version", "synthetic-001",
                                "--test-sessions", "test-a"])
            self.assertEqual(attempts, [])
            self.assertEqual(code, 0)
            self.assertEqual(sorted(p.name for p in out.iterdir()),
                             ["model.json", "report.json", "report.md", "split.json"])
            report = json.loads((out / "report.json").read_text(encoding="utf-8"))
            self.assertEqual(report["split"]["method"], "explicit")
            text = (out / "report.md").read_text(encoding="utf-8")
            for label in ("오차 중앙값", "시험 세션 수", "보행 시간", "평가에 쓴 창 시간", "예측 가능 비율"):
                self.assertIn(label, text)

    def test_network_guard_catches_the_fetch_client(self):
        # Control for no_network(): the real fetch path is stopped at the socket layer.
        with no_network() as attempts:
            get = bt.http_getter("http://127.0.0.1:9", "synthetic-token", timeout=1)
            with self.assertRaises(RuntimeError):
                get("/v1/admin/observations")
            with self.assertRaises(OSError):
                socket.create_connection(("127.0.0.1", 9), timeout=1)
            with self.assertRaises(OSError):
                socket.socket().connect(("127.0.0.1", 9))
        self.assertGreaterEqual(len(attempts), 3)

    def test_help_example_keeps_token_and_data_out_of_history_and_git(self):
        text = bt.USAGE_EXAMPLE
        self.assertIn("Read-Host -AsSecureString", text)
        self.assertIn("Remove-Item Env:ADMIN_TOKEN", text)
        self.assertNotIn("$env:ADMIN_TOKEN = '", text)  # no literal token in a command line
        self.assertIn("--output history_ble/data", text)
        self.assertIn("--output history_ble/out", text)
        self.assertIn("split.json", text)
        ignore = (REPO / ".gitignore").read_text(encoding="utf-8").splitlines()
        self.assertIn("history_*/", ignore)

    def test_fetch_requires_token_from_environment(self):
        with mock.patch.dict(os.environ, {}, clear=True), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(bt.main(["fetch", "--server", "http://127.0.0.1:9", "--output", "unused"]), 2)


class FetchTests(unittest.TestCase):
    def pages(self, total, chunks, field="record"):
        responses, cursor = {}, None
        for index, size in enumerate(chunks):
            path = "/v1/admin/observations" if cursor is None else f"/v1/admin/observations/before/{cursor}"
            cursor = str(1000 - index) if index < len(chunks) - 1 else None
            responses[path] = {"total": total, "next": cursor,
                               "rows": [{"received_ms": 1, field: {"n": index * 100 + n}} for n in range(size)]}
        return responses

    def test_follows_cursors_to_the_end(self):
        responses = self.pages(120, [50, 50, 20])
        calls = []
        result = bt.fetch_all(lambda path: calls.append(path) or responses[path], "observations")
        self.assertEqual(len(result["rows"]), 120)
        self.assertEqual(result["total"], 120)
        self.assertEqual(calls, ["/v1/admin/observations", "/v1/admin/observations/before/1000",
                                 "/v1/admin/observations/before/999"])

    def test_count_must_match_total(self):
        responses = self.pages(121, [50, 50, 20])
        with self.assertRaisesRegex(RuntimeError, "total was 121"):
            bt.fetch_all(responses.__getitem__, "observations")

    def test_repeated_cursor_stops(self):
        page = {"total": 100, "next": "7", "rows": [{"received_ms": 1, "record": {}}]}
        with self.assertRaisesRegex(RuntimeError, "repeated"):
            bt.fetch_all(lambda path: page, "observations")

    def test_scan_window_rows_need_window(self):
        with self.assertRaises(RuntimeError):
            bt.fetch_all(lambda path: {"total": 1, "next": None, "rows": [{"record": {}}]}, "scan-windows")

    def test_redirect_is_not_followed_and_token_is_not_resent(self):
        # Two local servers record every request (path, Authorization header).
        # "origin" redirects; "elsewhere" stands for another host. The token is synthetic.
        import http.server
        import threading

        token = "synthetic-admin-token"
        log: list[tuple[str, str, str | None]] = []

        def server(name, handle):
            class Handler(http.server.BaseHTTPRequestHandler):
                def do_GET(self):
                    log.append((name, self.path, self.headers.get("Authorization")))
                    handle(self)

                def log_message(self, *args):
                    pass
            httpd = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
            threading.Thread(target=httpd.serve_forever, daemon=True).start()
            self.addCleanup(httpd.server_close)
            self.addCleanup(httpd.shutdown)
            return httpd, f"http://127.0.0.1:{httpd.server_address[1]}"

        def ok(handler):
            body = b'{"total": 0, "next": null, "rows": []}'
            handler.send_response(200)
            handler.send_header("Content-Type", "application/json")
            handler.send_header("Content-Length", str(len(body)))
            handler.end_headers()
            handler.wfile.write(body)

        _, elsewhere = server("elsewhere", ok)
        target = {}

        def origin_handle(handler):
            if handler.path == "/ok":
                ok(handler)
                return
            handler.send_response(int(handler.path.rsplit("/", 1)[1]))
            handler.send_header("Location", target["url"])
            handler.send_header("Content-Length", "0")
            handler.end_headers()
        _, origin = server("origin", origin_handle)

        get = bt.http_getter(origin, token, timeout=5)
        # Control: a normal response works and the recorder sees the token.
        self.assertEqual(get("/ok")["rows"], [])
        self.assertEqual(log, [("origin", "/ok", "Bearer " + token)])

        for location in (elsewhere + "/v1/admin/observations", origin + "/ok"):
            for code in (301, 302, 303, 307, 308):
                with self.subTest(location=location, code=code):
                    log.clear()
                    target["url"] = location
                    with self.assertRaisesRegex(RuntimeError, f"HTTP {code}"):
                        get(f"/redirect/{code}")
                    # Exactly one request was made: the redirect was not followed,
                    # so no second request (with or without the token) went anywhere.
                    self.assertEqual(log, [("origin", f"/redirect/{code}", "Bearer " + token)])

    def test_getter_rejects_non_http_and_empty_token(self):
        with self.assertRaises(ValueError):
            bt.http_getter("file:///etc/passwd", "synthetic-token")
        with self.assertRaises(ValueError):
            bt.http_getter("http://127.0.0.1:9", " ")


if __name__ == "__main__":
    unittest.main()
