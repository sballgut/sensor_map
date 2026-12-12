#!/usr/bin/env python3
"""BLE reception coverage per 25 m grid cell (B_TASK.md 2.6, 3.5; RF-61).

Reads the scan-window samples downloaded by ``ble_train.py fetch`` (no network)
and the bundle ``map.json``, judges every grid cell, and writes:

  map.json   a copy of the input map with only ``coverage`` replaced
  cells.csv  one row per grid cell that has at least one counted sample
  summary.json  counts of used/excluded samples, cells and shapes per zone
  summary.md    the same counts as tables (excluded samples by reason, including
                samples outside the campus boundary)

Rules (2.6, plus user decisions of 2026-12-10):
  * counted samples: interruption ``none``, scan_active_ms 10000, gps_provider
    ``gps``, gps_accuracy <= 20 m, gps_age_ms <= 2000 (measured at most 2 s
    before the window end; same rule as the ble_train scan-window truth), and
    the position inside the campus boundary;
  * sensor names in ``sensor_counts`` go through the SensorIdentity rule
    (ble_positioning.normalize_sensor_id); names outside sensor 01..34 are
    dropped and counted; a sensor is received when its packet count is >= 1;
  * per cell, first match wins: fewer than 5 samples -> unsurveyed (no shape),
    >= 80 % with no sensor -> none, >= 80 % with 2+ sensors -> available,
    otherwise unstable;
  * cells of one zone are merged into rectangles: horizontal runs per row, then
    runs of equal extent in consecutive rows. The grid origin is map.json origin.
"""

from __future__ import annotations

import argparse
from collections import Counter
import csv
from dataclasses import dataclass
import json
import math
from pathlib import Path
import sys
from typing import Any, Iterable, Mapping, Sequence

import ble_positioning as bp
import ble_train as bt

CELL_M = 25.0
MIN_SAMPLES = 5
SHARE_NUM, SHARE_DEN = 4, 5          # 80 %, compared as integers
FULL_SCAN_MS = bp.WINDOW_MS
MAX_GPS_AGE_MS = bt.PAIR_MAX_OFFSET_MS  # 2 s (user decision)
ZONES = ("available", "unstable", "none")  # order of shapes in map.json
UNSURVEYED = "unsurveyed"
DEFAULT_OUTPUT = Path("history_ble") / "coverage"
OUTLINE_DIGITS = 7


@dataclass(frozen=True)
class Sample:
    cell: tuple[int, int]
    received: int  # distinct known sensors with at least one packet


@dataclass
class CellStats:
    samples: int = 0
    no_reception: int = 0
    two_or_more: int = 0

    def zone(self) -> str:
        if self.samples < MIN_SAMPLES:
            return UNSURVEYED
        if self.no_reception * SHARE_DEN >= self.samples * SHARE_NUM:
            return "none"
        if self.two_or_more * SHARE_DEN >= self.samples * SHARE_NUM:
            return "available"
        return "unstable"


# --- geometry -------------------------------------------------------------------------

def boundary_points(map_data: Mapping[str, Any]) -> list[tuple[float, float]]:
    rows = map_data.get("boundary")
    if not isinstance(rows, list) or len(rows) < 3:
        raise ValueError("map.json boundary must be a list of at least 3 points")
    return [(float(p["x"]), float(p["y"])) for p in rows]


def inside(x: float, y: float, polygon: Sequence[tuple[float, float]]) -> bool:
    """Even-odd ray casting; works for open or closed rings."""
    result = False
    j = len(polygon) - 1
    for i, (xi, yi) in enumerate(polygon):
        xj, yj = polygon[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            result = not result
        j = i
    return result


def cell_of(x: float, y: float) -> tuple[int, int]:
    return math.floor(x / CELL_M), math.floor(y / CELL_M)


def merge_cells(cells: Iterable[tuple[int, int]]) -> list[tuple[int, int, int, int]]:
    """Rectangles (ix0, iy0, ix1, iy1), inclusive cell indices, covering the cells exactly.

    Horizontal runs per row (south to north, west to east); a run extends the
    rectangle that ended on the previous row with the same west/east cells.
    Sorted by (iy0, ix0). Deterministic for the same set of cells.
    """
    rows: dict[int, list[int]] = {}
    for ix, iy in set(cells):
        rows.setdefault(iy, []).append(ix)
    open_rects: dict[tuple[int, int], list[int]] = {}  # (ix0, ix1) -> [iy0, iy1]
    done: list[tuple[int, int, int, int]] = []
    for iy in sorted(rows):
        xs = sorted(rows[iy])
        runs = []
        start = prev = xs[0]
        for ix in xs[1:]:
            if ix != prev + 1:
                runs.append((start, prev))
                start = ix
            prev = ix
        runs.append((start, prev))
        next_open: dict[tuple[int, int], list[int]] = {}
        for run in runs:
            rect = open_rects.pop(run, None)
            if rect is not None and rect[1] == iy - 1:
                rect[1] = iy
                next_open[run] = rect
            else:
                if rect is not None:
                    done.append((run[0], rect[0], run[1], rect[1]))
                next_open[run] = [iy, iy]
        for run, rect in open_rects.items():
            done.append((run[0], rect[0], run[1], rect[1]))
        open_rects = next_open
    for run, rect in open_rects.items():
        done.append((run[0], rect[0], run[1], rect[1]))
    return sorted(done, key=lambda r: (r[1], r[0], r[3], r[2]))


def outline(rect: tuple[int, int, int, int], origin: bp.Origin) -> list[list[float]]:
    """Four corners [lat, lon], counter-clockwise from the south-west corner."""
    ix0, iy0, ix1, iy1 = rect
    x0, y0, x1, y1 = ix0 * CELL_M, iy0 * CELL_M, (ix1 + 1) * CELL_M, (iy1 + 1) * CELL_M
    corners = ((x0, y0), (x1, y0), (x1, y1), (x0, y1))
    return [[round(v, OUTLINE_DIGITS) for v in bp.from_local(x, y, origin)] for x, y in corners]


# --- samples ----------------------------------------------------------------------------

def received_sensors(counts: Any, counters: Counter) -> int:
    if not isinstance(counts, Mapping):
        counters["sensor_counts_not_object"] += 1
        return 0
    seen = set()
    for name, count in counts.items():
        sensor = bp.normalize_sensor_id(name if isinstance(name, str) else None)
        if sensor is None:
            counters["sensor_name_outside_01_34_dropped"] += 1
            continue
        if isinstance(count, bool) or not isinstance(count, int) or count < 0:
            counters["sensor_count_invalid_dropped"] += 1
            continue
        if count >= 1:
            seen.add(sensor)
    return len(seen)


def collect(scan_windows: Sequence[Mapping[str, Any]], origin: bp.Origin,
            boundary: Sequence[tuple[float, float]]) -> tuple[list[Sample], Counter]:
    counters: Counter = Counter()
    counters["scan_windows_total"] = len(scan_windows)
    seen: set = set()
    samples: list[Sample] = []
    for window in scan_windows:
        window_id = window.get("window_id")
        if window_id in seen:
            counters["excluded:duplicate_window_id"] += 1
            continue
        seen.add(window_id)
        if window.get("interruption") != "none" or window.get("scan_active_ms") != FULL_SCAN_MS:
            counters["excluded:scan_not_full"] += 1
            continue
        reason = bt.truth_reason(window, MAX_GPS_AGE_MS)
        if reason is not None:
            counters[f"excluded:{reason}"] += 1
            continue
        x, y = bp.to_local(float(window["gps_lat"]), float(window["gps_lon"]), origin)
        if not inside(x, y, boundary):
            counters["excluded:outside_campus_boundary"] += 1
            continue
        samples.append(Sample(cell_of(x, y), received_sensors(window.get("sensor_counts"), counters)))
    counters["samples_counted"] = len(samples)
    counters.setdefault("excluded:outside_campus_boundary", 0)  # always reported
    return samples, counters


def cell_stats(samples: Iterable[Sample]) -> dict[tuple[int, int], CellStats]:
    cells: dict[tuple[int, int], CellStats] = {}
    for sample in samples:
        stats = cells.setdefault(sample.cell, CellStats())
        stats.samples += 1
        stats.no_reception += int(sample.received == 0)
        stats.two_or_more += int(sample.received >= 2)
    return cells


def coverage(cells: Mapping[tuple[int, int], CellStats], origin: bp.Origin) -> list[dict]:
    result = []
    for zone in ZONES:
        members = [cell for cell, stats in cells.items() if stats.zone() == zone]
        if members:
            result += [{"zone": zone, "outline": outline(rect, origin)} for rect in merge_cells(members)]
    return result


def run(map_data: Mapping[str, Any], scan_windows: Sequence[Mapping[str, Any]]) -> tuple[dict, list[dict], dict]:
    """Returns (map copy with coverage, CSV rows, summary)."""
    origin = bp.Origin.from_dict(map_data["origin"])
    boundary = boundary_points(map_data)
    samples, counters = collect(scan_windows, origin, boundary)
    cells = cell_stats(samples)
    shapes = coverage(cells, origin)
    output = json.loads(json.dumps(map_data))  # deep copy; every other key unchanged
    output["coverage"] = shapes
    rows = []
    for (ix, iy), stats in sorted(cells.items(), key=lambda item: (item[0][1], item[0][0])):
        lat, lon = bp.from_local((ix + 0.5) * CELL_M, (iy + 0.5) * CELL_M, origin)
        rows.append({"cell_x": ix, "cell_y": iy, "x_min_m": ix * CELL_M, "y_min_m": iy * CELL_M,
                     "center_lat": round(lat, OUTLINE_DIGITS), "center_lon": round(lon, OUTLINE_DIGITS),
                     "samples": stats.samples, "no_reception": stats.no_reception,
                     "two_or_more_sensors": stats.two_or_more, "zone": stats.zone()})
    zone_cells = Counter(row["zone"] for row in rows)
    summary = {
        "map_version": map_data.get("version"),
        "rules": {
            "cell_m": CELL_M, "min_samples": MIN_SAMPLES, "share": SHARE_NUM / SHARE_DEN,
            "scan": "interruption none and scan_active_ms 10000",
            "gps": f"provider gps, accuracy <= {bt.TRUTH_MAX_ACCURACY_M:g} m, age <= {MAX_GPS_AGE_MS} ms",
            "sensor_names": "SensorIdentity rule; names outside sensor 01..34 dropped",
            "order": "unsurveyed (< 5) -> none -> available -> unstable",
            "grid_origin": dict(map_data["origin"]),
        },
        "samples": dict(sorted(counters.items())),
        "cells_by_zone": {zone: zone_cells.get(zone, 0) for zone in ZONES + (UNSURVEYED,)},
        "shapes_by_zone": dict(Counter(shape["zone"] for shape in shapes)),
    }
    return output, rows, summary


# --- CLI -------------------------------------------------------------------------------

CSV_FIELDS = ("cell_x", "cell_y", "x_min_m", "y_min_m", "center_lat", "center_lon",
              "samples", "no_reception", "two_or_more_sensors", "zone")


def write_outputs(output_dir: Path, map_copy: dict, rows: list[dict], summary: dict) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    temp = output_dir / "map.json.tmp"
    temp.write_text(json.dumps(map_copy, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp.replace(output_dir / "map.json")
    with (output_dir / "cells.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=CSV_FIELDS)
        writer.writeheader()
        writer.writerows(rows)
    bt.atomic_json(output_dir / "summary.json", summary)
    (output_dir / "summary.md").write_text(summary_markdown(summary), encoding="utf-8")


SAMPLE_LABELS = {
    "scan_windows_total": "받은 수신 창",
    "samples_counted": "셈에 넣은 표본",
    "excluded:outside_campus_boundary": "제외: 캠퍼스 경계 밖",
    "excluded:scan_not_full": "제외: 스캔이 10초 내내 돌지 않음",
    "excluded:duplicate_window_id": "제외: 같은 window_id 중복",
}


def summary_markdown(summary: Mapping[str, Any]) -> str:
    samples = summary["samples"]
    # The boundary row is always shown, even when nothing was outside.
    keys = ["scan_windows_total", "samples_counted", "excluded:outside_campus_boundary"]
    keys += [key for key in samples if key not in keys]
    lines = [f"# BLE 수신 구역 요약 (지도 {summary.get('map_version')})", "",
             "## 표본", "", "| 항목 | 건수 |", "|---|---|"]
    lines += [f"| {SAMPLE_LABELS.get(key, key)} | {samples.get(key, 0)} |" for key in keys]
    lines += ["", "## 구역", "", "| 구역 | 칸 수 | 도형 수 |", "|---|---|---|"]
    for zone, cells in summary["cells_by_zone"].items():
        lines.append(f"| {zone} | {cells} | {summary['shapes_by_zone'].get(zone, 0)} |")
    lines += ["", "미조사(unsurveyed) 칸은 도형으로 내지 않는다. 표본이 하나도 없는 칸은 칸 수에 들지 않는다.",
              "", "## 규칙", "", "```json", json.dumps(summary["rules"], ensure_ascii=False, indent=2), "```", ""]
    return "\n".join(lines)


USAGE_EXAMPLE = r"""
example (from the repository root, after ble_train.py fetch):

  python tools/ble_coverage.py --data history_ble/data `
    --map campus-route/data/bundle/map.json

The output (default history_ble/coverage) is ignored by the repository
.gitignore (history_*/). It is derived from real collection data: do not
commit it. Copy map.json into the release bundle folder only when publishing;
the committed data/bundle/map.json stays unchanged.
"""


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, epilog=USAGE_EXAMPLE,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--data", required=True, type=Path, help="folder written by ble_train.py fetch")
    parser.add_argument("--map", required=True, type=Path, help="bundle map.json to copy")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT,
                        help=f"output folder (default {DEFAULT_OUTPUT.as_posix()})")
    args = parser.parse_args(argv)
    try:
        if (args.output / "map.json").resolve() == args.map.resolve():
            print("Stopped: the output would overwrite the input map.json", file=sys.stderr)
            return 2
        scan_windows = bt.load_rows(args.data / "scan_windows.json", "window")
        with args.map.open(encoding="utf-8") as stream:
            map_data = json.load(stream)
        map_copy, rows, summary = run(map_data, scan_windows)
        write_outputs(args.output, map_copy, rows, summary)
    except (OSError, ValueError, KeyError, TypeError) as error:
        print(f"Stopped: {error}", file=sys.stderr)
        return 1
    print(f"samples counted {summary['samples']['samples_counted']} of {summary['samples']['scan_windows_total']}")
    print(f"outside campus boundary {summary['samples']['excluded:outside_campus_boundary']}")
    print(f"cells by zone {summary['cells_by_zone']}, shapes {summary['shapes_by_zone']}")
    print(f"-> {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
