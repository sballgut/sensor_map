#!/usr/bin/env python3
"""Build the SYNTHETIC app test bundle files from the B tools (no real data).

Writes campus-route/app/src/test/resources/b_bundle/:
  model.synthetic.json  ble_train.run on made-up observations and scan windows
  map.synthetic.json    ble_coverage.run on the same scan windows, applied to
                        campus-route/data/bundle/map.json (only coverage differs)

Every session, device, position and RSSI here is made up. Regenerate after
changing ble_train.py, ble_coverage.py, ble_positioning.py or the bundle map:

  python tools/make_b_bundle_fixture.py

tools/test_b_bundle_fixture.py fails while the stored files differ from a
fresh build; campus-route ... B BundleFixtureTest loads them in the app.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
from typing import Sequence

import ble_coverage as bc
import ble_positioning as bp
import ble_train as bt

REPO = Path(__file__).resolve().parents[1]
MAP = REPO / "campus-route" / "data" / "bundle" / "map.json"
OUTPUT = REPO / "campus-route" / "app" / "src" / "test" / "resources" / "b_bundle"
MODEL_NAME = "model.synthetic.json"
MAP_NAME = "map.synthetic.json"
MODEL_VERSION = "synthetic-b-bundle-001"
SEC = 1_000_000_000

# Grid cells (ix, iy) of the made-up survey and what each one is meant to become.
#   available: a 2 x 2 block (one rectangle), two sensors heard
#   none:      a 3-cell row (one rectangle), nothing heard
#   unstable:  a ㄱ-like 3-cell shape (two rectangles), two sensors 3 of 5 times
#   unsurveyed: 4 samples only (no shape)
SIGNATURES = [{"sensor 01": -60, "sensor 02": -78}, {"sensor 02": -64, "sensor 07": -80},
              {"sensor 07": -61, "sensor 01": -83}, {"sensor 03": -66, "sensor 04": -72}]
CELLS = (
    [((0, 0), "available", 0), ((1, 0), "available", 1), ((0, 1), "available", 2), ((1, 1), "available", 3)]
    + [((3, -2), "none", None), ((4, -2), "none", None), ((5, -2), "none", None)]
    + [((-2, 1), "unstable", 0), ((-1, 1), "unstable", 1), ((-1, 0), "unstable", 2)]
    + [((3, 1), "unsurveyed", 3)]
)
TEST_CELL = (1, 1)  # its session is the explicit test split


def _cell_center(cell: tuple[int, int], origin: bp.Origin) -> tuple[float, float]:
    return bp.from_local((cell[0] + 0.5) * bc.CELL_M, (cell[1] + 0.5) * bc.CELL_M, origin)


def synthetic_data(origin: bp.Origin) -> tuple[list[dict], list[dict]]:
    """Observations and scan windows: one made-up session per cell, 5 windows each."""
    observations, windows = [], []
    for number, (cell, kind, signature_index) in enumerate(CELLS):
        session = f"synthetic-session-{number:02d}"
        lat, lon = _cell_center(cell, origin)
        count = 4 if kind == "unsurveyed" else 5
        for index in range(count):
            start = (100 + 10 * index) * SEC
            if kind == "none":
                signature = {}
            elif kind == "unstable" and index >= 3:
                signature = dict(list(SIGNATURES[signature_index].items())[:1])  # one sensor only
            else:
                signature = SIGNATURES[signature_index]
            counts = {}
            # Even windows get a 4th packet, so the even-count median rule (mean of the two
            # middle values, e.g. -59.5) reaches the model.
            for offset in ((1, 4, 8, 9) if index % 2 == 0 else (1, 4, 8)):
                for sensor, rssi in signature.items():
                    at = start + offset * SEC
                    observations.append({
                        "record_id": f"{session}-{index}-{offset}-{sensor}", "session_id": session,
                        "device_id": "synthetic-device", "sensor_id": sensor, "rssi": rssi + offset % 2,
                        "elapsed_ns": at, "utc_ms": 1_700_000_000_000 + at // 1_000_000,
                        "mode": "collection", "parse_status": "ok", "gps_lat": lat, "gps_lon": lon,
                        "gps_accuracy": 5.0, "gps_age_ms": 500, "gps_provider": "gps"})
                    counts[sensor] = counts.get(sensor, 0) + 1
            windows.append({
                "window_id": f"{session}-w{index}", "session_id": session, "device_id": "synthetic-device",
                "mode": "collection", "interruption": "none", "start_utc_ms": 1_700_000_000_000 + start // 1_000_000,
                "end_utc_ms": 1_700_000_010_000 + start // 1_000_000, "start_elapsed_ns": start,
                "end_elapsed_ns": start + 10 * SEC, "scan_active_ms": 10_000,
                "packet_count": sum(counts.values()), "sensor_counts": counts, "gps_lat": lat, "gps_lon": lon,
                "gps_accuracy": 5.0, "gps_age_ms": 1_000, "gps_provider": "gps"})
        # A stopped window that would flip the cell if it were counted.
        windows.append(dict(windows[-1], window_id=f"{session}-stopped", interruption="scan_restart",
                            scan_active_ms=4_000, sensor_counts={}, packet_count=0,
                            start_elapsed_ns=1_000 * SEC, end_elapsed_ns=1_010 * SEC))
    return observations, windows


def test_session() -> str:
    return f"synthetic-session-{[c for c, _, _ in CELLS].index(TEST_CELL):02d}"


def build(map_path: Path = MAP) -> tuple[dict, dict]:
    """(model.json, map.json) exactly as the tools produce them today."""
    with map_path.open(encoding="utf-8") as stream:
        map_data = json.load(stream)
    origin = bp.Origin.from_dict(map_data["origin"])
    observations, windows = synthetic_data(origin)
    model, _, _ = bt.run(observations, windows, origin, MODEL_VERSION, [test_session()])
    map_copy, _, _ = bc.run(map_data, windows)
    return model, map_copy


def render(value: dict) -> str:
    return json.dumps(value, ensure_ascii=False, indent=1) + "\n"


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--output", type=Path, default=OUTPUT)
    args = parser.parse_args(argv)
    model, map_copy = build()
    args.output.mkdir(parents=True, exist_ok=True)
    for name, value in ((MODEL_NAME, model), (MAP_NAME, map_copy)):
        (args.output / name).write_text(render(value), encoding="utf-8", newline="\n")
    print(f"model: {len(model['fingerprints'])} fingerprints, sensors {model['sensor_order']}")
    print(f"coverage: {[shape['zone'] for shape in map_copy['coverage']]}")
    print(f"-> {args.output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
