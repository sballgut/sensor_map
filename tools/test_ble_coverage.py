"""Tests for ble_coverage.py. Every scan-window sample here is SYNTHETIC test
data (made-up session/device IDs, positions and counts); no real collection
data is stored."""

from collections import Counter
import contextlib
import csv
import io
import json
import math
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import ble_coverage as bc
import ble_positioning as bp
import ble_train as bt
from test_ble_train import no_network

REPO = Path(__file__).resolve().parents[1]
BUNDLE = REPO / "campus-route" / "data" / "bundle"
sys.path.insert(0, str(REPO / "server"))
from api import validate_release_assets  # noqa: E402  (server/ is read-only, imported as is)

with (BUNDLE / "map.json").open(encoding="utf-8") as _stream:
    MAP = json.load(_stream)
ORIGIN = bp.Origin.from_dict(MAP["origin"])

TWO = {"sensor 01": 3, "sensor 02": 1}   # two sensors received
ONE = {"sensor 07": 2}                   # one sensor received
NONE = {}                                # nothing received
_ids = iter(range(1_000_000))


def sample(cell, counts, **extra):
    """A synthetic full-scan sample with a good GPS label at the centre of a grid cell."""
    ix, iy = cell
    lat, lon = bp.from_local((ix + 0.5) * bc.CELL_M, (iy + 0.5) * bc.CELL_M, ORIGIN)
    window = {"window_id": f"synthetic-w{next(_ids)}", "session_id": "synthetic-session",
              "device_id": "synthetic-device", "mode": "collection", "interruption": "none",
              "start_utc_ms": 1, "end_utc_ms": 10_001, "start_elapsed_ns": 0,
              "end_elapsed_ns": 10_000_000_000, "scan_active_ms": 10_000,
              "packet_count": sum(v for v in counts.values() if isinstance(v, int)),
              "sensor_counts": dict(counts), "gps_lat": lat, "gps_lon": lon,
              "gps_accuracy": 5.0, "gps_age_ms": 1_000, "gps_provider": "gps"}
    window.update(extra)
    return window


def many(cell, *groups):
    """groups: (count, sensor_counts) pairs."""
    return [sample(cell, counts) for number, counts in groups for _ in range(number)]


# Fixed fixture for the four zones of the 2.6 table (cells far enough apart not to merge).
FOUR_ZONES = {
    (0, 0): (many((0, 0), (4, TWO)), bc.UNSURVEYED),                     # 4 samples < 5
    (2, 0): (many((2, 0), (4, NONE), (1, TWO)), "none"),                 # exactly 80 % no reception
    (4, 0): (many((4, 0), (4, TWO), (1, ONE)), "available"),             # exactly 80 % two or more
    (0, 2): (many((0, 2), (3, NONE), (2, TWO)), "unstable"),             # 60 % / 40 %
    (2, 2): (many((2, 2), (3, TWO), (2, ONE)), "unstable"),              # 60 % two, none 0 %
    (4, 2): (many((4, 2), (5, NONE)), "none"),                           # 100 % no reception
    (0, -2): (many((0, -2), (4, NONE)), bc.UNSURVEYED),                  # 4 x none: still unsurveyed
    (2, -2): (many((2, -2), (4, ONE), (1, TWO)), "unstable"),            # one sensor is not "two or more"
}


def cell_zones(windows):
    _, rows, _ = bc.run(MAP, windows)
    return {(row["cell_x"], row["cell_y"]): row["zone"] for row in rows}


class ZoneTests(unittest.TestCase):
    def test_four_zones_of_the_table(self):
        windows = [w for group, _ in FOUR_ZONES.values() for w in group]
        expected = {cell: zone for cell, (_, zone) in FOUR_ZONES.items()}
        self.assertEqual(cell_zones(windows), expected)
        self.assertEqual(set(expected.values()), {bc.UNSURVEYED, "none", "available", "unstable"})

    def test_shapes_cover_the_judged_cells_only(self):
        windows = [w for group, _ in FOUR_ZONES.values() for w in group]
        output, _, summary = bc.run(MAP, windows)
        zones = [shape["zone"] for shape in output["coverage"]]
        self.assertEqual(zones, ["available", "unstable", "unstable", "unstable", "none", "none"])
        self.assertEqual(summary["cells_by_zone"],
                         {"available": 1, "unstable": 3, "none": 2, "unsurveyed": 2})
        for shape in output["coverage"]:
            self.assertIn(shape["zone"], bc.ZONES)
            self.assertEqual(len(shape["outline"]), 4)

    def test_outline_corners_are_the_cell_edges(self):
        output, _, _ = bc.run(MAP, many((4, 0), (5, TWO)))
        corners = [bp.to_local(lat, lon, ORIGIN) for lat, lon in output["coverage"][0]["outline"]]
        expected = [(100, 0), (125, 0), (125, 25), (100, 25)]
        for (x, y), (ex, ey) in zip(corners, expected):
            self.assertAlmostEqual(x, ex, delta=0.02)
            self.assertAlmostEqual(y, ey, delta=0.02)

    def test_cell_index_floors_from_the_map_origin(self):
        self.assertEqual(bc.cell_of(0.0, 0.0), (0, 0))
        self.assertEqual(bc.cell_of(24.99, 49.99), (0, 1))
        self.assertEqual(bc.cell_of(25.0, 50.0), (1, 2))
        self.assertEqual(bc.cell_of(-0.01, -25.0), (-1, -1))


class SampleFilterTests(unittest.TestCase):
    def test_stopped_scan_windows_are_not_counted(self):
        good = many((0, 0), (5, TWO))
        stopped = [sample((0, 0), NONE, interruption=reason) for reason in
                   ("scan_restart", "service_stopped", "bluetooth_off", "permission_denied")]
        stopped += [sample((0, 0), NONE, scan_active_ms=9_999), sample((0, 0), NONE, scan_active_ms=0)]
        # The stopped windows alone would make the cell "none" if they were counted.
        _, rows, summary = bc.run(MAP, good + stopped)
        self.assertEqual([(r["samples"], r["no_reception"], r["zone"]) for r in rows], [(5, 0, "available")])
        self.assertEqual(summary["samples"]["excluded:scan_not_full"], 6)
        # A cell with only stopped windows is not surveyed at all.
        _, rows, _ = bc.run(MAP, [sample((2, 0), NONE, interruption="scan_restart") for _ in range(6)])
        self.assertEqual(rows, [])

    def test_gps_label_rules(self):
        cell = (0, 0)
        cases = [
            (sample(cell, TWO, gps_provider="network"), "excluded:provider_not_gps"),
            (sample(cell, TWO, gps_provider=None), "excluded:provider_missing"),
            (sample(cell, TWO, gps_accuracy=math.nextafter(20.0, math.inf)), "excluded:accuracy_missing_or_over_20m"),
            (sample(cell, TWO, gps_accuracy=None), "excluded:accuracy_missing_or_over_20m"),
            (sample(cell, TWO, gps_age_ms=2_001), "excluded:age_missing_or_over_2s"),
            (sample(cell, TWO, gps_age_ms=29_000), "excluded:age_missing_or_over_2s"),
            (sample(cell, TWO, gps_lat=None, gps_lon=None, gps_accuracy=None, gps_age_ms=None),
             "excluded:no_gps"),
        ]
        no_provider = sample(cell, TWO)
        del no_provider["gps_provider"]  # old samples without the field
        cases.append((no_provider, "excluded:provider_missing"))
        for window, reason in cases:
            with self.subTest(reason=reason, window=window):
                _, rows, summary = bc.run(MAP, [window])
                self.assertEqual(rows, [])
                self.assertEqual(summary["samples"][reason], 1)
        edge = [sample(cell, TWO, gps_accuracy=20.0, gps_age_ms=2_000)]
        _, rows, _ = bc.run(MAP, edge)
        self.assertEqual(rows[0]["samples"], 1)

    def test_outside_boundary_is_excluded_and_counted(self):
        lat, lon = bp.from_local(5_000.0, 0.0, ORIGIN)
        far = [sample((0, 0), TWO, gps_lat=lat, gps_lon=lon) for _ in range(5)]
        _, rows, summary = bc.run(MAP, far)
        self.assertEqual(rows, [])
        self.assertEqual(summary["samples"]["excluded:outside_campus_boundary"], 5)

    def test_duplicate_window_ids_count_once(self):
        window = sample((0, 0), TWO)
        _, rows, summary = bc.run(MAP, [window, dict(window)])
        self.assertEqual(rows[0]["samples"], 1)
        self.assertEqual(summary["samples"]["excluded:duplicate_window_id"], 1)

    def test_sensor_names_follow_sensor_identity(self):
        cases = [
            ({"sensor 35": 4, "sensor 01": 1}, 1),          # out of range dropped
            ({"opensrc1": 1, "sensor 07": 2}, 1),           # alias of sensor 07: same sensor
            ({"Sensor #3": 1, "sensor 04": 1}, 2),          # normalised spelling
            ({"sensor 01": 0, "sensor 02": 1}, 1),          # zero packets is not received
            ({"beacon": 9, "sensor 00": 2}, 0),             # nothing known
        ]
        for counts, expected in cases:
            with self.subTest(counts=counts):
                counters = Counter()
                self.assertEqual(bc.received_sensors(counts, counters), expected)
        counters = Counter()
        bc.received_sensors({"sensor 35": 1, "beacon": 1, "sensor 01": 1}, counters)
        self.assertEqual(counters["sensor_name_outside_01_34_dropped"], 2)
        # A cell whose only "sensors" are unknown names is a no-reception cell.
        _, rows, _ = bc.run(MAP, many((0, 0), (5, {"sensor 35": 3, "beacon": 1})))
        self.assertEqual(rows[0]["zone"], "none")


def rect_cells(rect):
    ix0, iy0, ix1, iy1 = rect
    return [(ix, iy) for ix in range(ix0, ix1 + 1) for iy in range(iy0, iy1 + 1)]


def overlaps(a, b):
    """True when two inclusive cell rectangles share any cell (positive area)."""
    return not (a[2] < b[0] or b[2] < a[0] or a[3] < b[1] or b[3] < a[1])


def rect_from_outline(outline):
    """Cell rectangle back from an output outline (corners on the 25 m grid)."""
    xs, ys = zip(*(bp.to_local(lat, lon, ORIGIN) for lat, lon in outline))
    for value in xs + ys:
        assert abs(value / bc.CELL_M - round(value / bc.CELL_M)) < 1e-3, value
    return (round(min(xs) / bc.CELL_M), round(min(ys) / bc.CELL_M),
            round(max(xs) / bc.CELL_M) - 1, round(max(ys) / bc.CELL_M) - 1)


# Shapes for the merge tests (ix, iy). ㄱ: top row west to east, then down the east side.
HORIZONTAL = {(0, 0), (1, 0), (2, 0)}
VERTICAL = {(0, 0), (1, 0), (0, 1), (1, 1), (0, 2), (1, 2)}
GIYEOK = {(0, 2), (1, 2), (2, 2), (2, 1), (2, 0)}


class MergeTests(unittest.TestCase):
    def assert_partition(self, rects, cells):
        """No two rectangles overlap and together they are exactly the cells."""
        for i, a in enumerate(rects):
            for b in rects[i + 1:]:
                self.assertFalse(overlaps(a, b), (a, b))
        covered = [cell for rect in rects for cell in rect_cells(rect)]
        self.assertEqual(len(covered), len(set(covered)))
        self.assertEqual(set(covered), set(cells))

    def test_horizontal_run_vertical_merge_and_giyeok(self):
        cases = [
            ("horizontal run", HORIZONTAL, [(0, 0, 2, 0)]),
            ("same width rows merge vertically", VERTICAL, [(0, 0, 1, 2)]),
            ("giyeok is two rectangles", GIYEOK, [(2, 0, 2, 1), (0, 2, 2, 2)]),
        ]
        for name, cells, expected in cases:
            with self.subTest(name):
                rects = bc.merge_cells(cells)
                self.assertEqual(rects, expected)
                self.assert_partition(rects, cells)
                self.assertEqual(bc.merge_cells(sorted(cells, reverse=True)), rects)

    def test_irregular_shapes_partition_exactly(self):
        shapes = [
            GIYEOK | {(3, 0), (4, 0)},                        # ㄱ with a foot to the east
            {(0, 0), (1, 0), (1, 1), (2, 1), (2, 2), (3, 2)},  # staircase
            {(0, 0), (2, 0), (0, 1), (1, 1), (2, 1), (1, 3)},  # gaps in rows and columns
            {(x, y) for x in range(-2, 3) for y in range(-2, 3)} - {(0, 0)},  # ring
        ]
        for cells in shapes:
            with self.subTest(cells=sorted(cells)):
                self.assert_partition(bc.merge_cells(cells), cells)

    def test_tool_output_shapes_partition_the_zone_cells(self):
        available = {(x, y) for x, y in GIYEOK}
        none = {(x + 3, y - 2) for x, y in HORIZONTAL}          # (3..5, -2)
        unstable = {(x - 2, y - 2) for x, y in VERTICAL}       # (-2..-1, -2..0)
        windows = []
        for cell in available:
            windows += many(cell, (5, TWO))
        for cell in none:
            windows += many(cell, (5, NONE))
        for cell in unstable:
            windows += many(cell, (3, TWO), (2, ONE))
        output, _, _ = bc.run(MAP, windows)
        by_zone = {}
        for shape in output["coverage"]:
            by_zone.setdefault(shape["zone"], []).append(rect_from_outline(shape["outline"]))
        self.assertEqual(by_zone, {"available": [(2, 0, 2, 1), (0, 2, 2, 2)],
                                   "none": [(3, -2, 5, -2)],
                                   "unstable": [(-2, -2, -1, 0)]})
        self.assert_partition(by_zone["available"], available)
        self.assert_partition(by_zone["none"], none)
        self.assert_partition(by_zone["unstable"], unstable)
        everything = [rect for rects in by_zone.values() for rect in rects]
        self.assert_partition(everything, available | none | unstable)

    def test_rectangles_cover_each_cell_exactly_once(self):
        cells = {(0, 0), (1, 0), (2, 0), (0, 1), (1, 1), (2, 1), (0, 2), (2, 2), (5, 0), (5, 2), (-3, -1)}
        rects = bc.merge_cells(cells)
        covered = [(ix, iy) for ix0, iy0, ix1, iy1 in rects
                   for ix in range(ix0, ix1 + 1) for iy in range(iy0, iy1 + 1)]
        self.assertEqual(sorted(covered), sorted(cells))
        self.assertEqual(rects, [(-3, -1, -3, -1), (0, 0, 2, 1), (5, 0, 5, 0), (0, 2, 0, 2),
                                 (2, 2, 2, 2), (5, 2, 5, 2)])
        self.assertEqual(rects, bc.merge_cells(reversed(sorted(cells))))

    def test_same_width_rows_merge_only_when_consecutive(self):
        self.assertEqual(bc.merge_cells({(0, 0), (1, 0), (0, 1), (1, 1), (0, 3), (1, 3)}),
                         [(0, 0, 1, 1), (0, 3, 1, 3)])


class BundleTests(unittest.TestCase):
    def assets(self, map_data):
        result = {"map": map_data}
        for name in ("graph", "destinations"):
            with (BUNDLE / f"{name}.json").open(encoding="utf-8") as stream:
                result[name] = json.load(stream)
        result["model"], _, _ = bt.run([], [], ORIGIN, "synthetic-001")
        return result

    def test_output_changes_only_coverage_and_passes_server_check(self):
        windows = [w for group, _ in FOUR_ZONES.values() for w in group]
        output, _, _ = bc.run(MAP, windows)
        self.assertTrue(output["coverage"])
        self.assertEqual({k: v for k, v in output.items() if k != "coverage"},
                         {k: v for k, v in MAP.items() if k != "coverage"})
        self.assertEqual(list(output), list(MAP))
        validate_release_assets(self.assets(output))

    def test_input_map_is_not_modified(self):
        before = json.dumps(MAP, sort_keys=True)
        bc.run(MAP, many((0, 0), (5, TWO)))
        self.assertEqual(json.dumps(MAP, sort_keys=True), before)

    def test_no_samples_gives_empty_coverage(self):
        output, rows, _ = bc.run(MAP, [])
        self.assertEqual((output["coverage"], rows), ([], []))


class CliTests(unittest.TestCase):
    def write_data(self, folder, windows):
        folder.mkdir(parents=True)
        bt.atomic_json(folder / "scan_windows.json",
                       {"total": len(windows), "rows": [{"received_ms": 1, "window": w} for w in windows]})

    def test_runs_offline_and_writes_map_csv_summary(self):
        windows = [w for group, _ in FOUR_ZONES.values() for w in group]
        with tempfile.TemporaryDirectory() as tmp:
            data, out = Path(tmp) / "data", Path(tmp) / "out"
            self.write_data(data, windows)
            with no_network() as attempts, contextlib.redirect_stdout(io.StringIO()):
                code = bc.main(["--data", str(data), "--map", str(BUNDLE / "map.json"), "--output", str(out)])
            self.assertEqual(attempts, [])
            self.assertEqual(code, 0)
            self.assertEqual(sorted(p.name for p in out.iterdir()),
                             ["cells.csv", "map.json", "summary.json", "summary.md"])
            written = json.loads((out / "map.json").read_text(encoding="utf-8"))
            self.assertEqual({k: v for k, v in written.items() if k != "coverage"},
                             {k: v for k, v in MAP.items() if k != "coverage"})
            with (out / "cells.csv").open(encoding="utf-8", newline="") as stream:
                rows = list(csv.DictReader(stream))
            self.assertEqual({(int(r["cell_x"]), int(r["cell_y"])): r["zone"] for r in rows},
                             {cell: zone for cell, (_, zone) in FOUR_ZONES.items()})

    def test_outside_boundary_count_is_in_summary_and_table(self):
        # Just east of the easternmost boundary vertex, and 5 km away.
        east = max(MAP["boundary"], key=lambda p: p["x"])
        near = bp.from_local(east["x"] + 30.0, east["y"], ORIGIN)
        far = bp.from_local(5_000.0, 0.0, ORIGIN)
        windows = many((0, 0), (5, TWO))
        windows += [sample((0, 0), TWO, gps_lat=near[0], gps_lon=near[1]) for _ in range(2)]
        windows += [sample((0, 0), NONE, gps_lat=far[0], gps_lon=far[1])]
        with tempfile.TemporaryDirectory() as tmp:
            data, out = Path(tmp) / "data", Path(tmp) / "out"
            self.write_data(data, windows)
            with contextlib.redirect_stdout(io.StringIO()) as printed:
                self.assertEqual(bc.main(["--data", str(data), "--map", str(BUNDLE / "map.json"),
                                          "--output", str(out)]), 0)
            summary = json.loads((out / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(summary["samples"]["excluded:outside_campus_boundary"], 3)
            self.assertEqual(summary["samples"]["samples_counted"], 5)
            table = (out / "summary.md").read_text(encoding="utf-8")
            self.assertIn("| 제외: 캠퍼스 경계 밖 | 3 |", table)
            self.assertIn("| 셈에 넣은 표본 | 5 |", table)
            self.assertIn("outside campus boundary 3", printed.getvalue())
            with (out / "cells.csv").open(encoding="utf-8", newline="") as stream:
                rows = list(csv.DictReader(stream))
            self.assertEqual([(r["cell_x"], r["cell_y"], r["samples"]) for r in rows], [("0", "0", "5")])

    def test_boundary_row_is_shown_even_when_zero(self):
        _, _, summary = bc.run(MAP, many((0, 0), (5, TWO)))
        self.assertEqual(summary["samples"]["excluded:outside_campus_boundary"], 0)
        self.assertIn("| 제외: 캠퍼스 경계 밖 | 0 |", bc.summary_markdown(summary))

    def test_refuses_to_overwrite_the_input_map(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / "map.json").write_text(json.dumps(MAP), encoding="utf-8")
            self.write_data(folder / "data", [])
            with contextlib.redirect_stderr(io.StringIO()):
                code = bc.main(["--data", str(folder / "data"), "--map", str(folder / "map.json"),
                                "--output", str(folder)])
            self.assertEqual(code, 2)
            self.assertEqual(json.loads((folder / "map.json").read_text(encoding="utf-8")), MAP)

    def test_default_output_is_ignored_by_git(self):
        self.assertEqual(bc.DEFAULT_OUTPUT.as_posix(), "history_ble/coverage")
        ignore = (REPO / ".gitignore").read_text(encoding="utf-8").splitlines()
        self.assertIn("history_*/", ignore)
        try:
            result = subprocess.run(["git", "check-ignore", "-q", "history_ble/coverage/map.json"],
                                    cwd=REPO, capture_output=True, timeout=30)
        except (OSError, subprocess.TimeoutExpired):
            self.skipTest("git not available")
        self.assertEqual(result.returncode, 0)


if __name__ == "__main__":
    unittest.main()
