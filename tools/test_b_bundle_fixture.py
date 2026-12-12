"""The stored SYNTHETIC app test bundle (campus-route/app/src/test/resources/b_bundle)
must equal what the B tools produce today. Regenerate with:

  python tools/make_b_bundle_fixture.py
"""

import json
from pathlib import Path
import sys
import unittest
from unittest import mock

import ble_coverage as bc
import ble_train as bt
import make_b_bundle_fixture as fixture

REPO = Path(__file__).resolve().parents[1]
BUNDLE = REPO / "campus-route" / "data" / "bundle"
sys.path.insert(0, str(REPO / "server"))
from api import validate_release_assets  # noqa: E402  (server/ is read-only, imported as is)

HINT = "stored b_bundle fixture differs from the tools; run: python tools/make_b_bundle_fixture.py"


def stored(name):
    with (fixture.OUTPUT / name).open(encoding="utf-8") as stream:
        return json.load(stream)


class FixtureTests(unittest.TestCase):
    def test_stored_files_equal_a_fresh_build(self):
        model, map_copy = fixture.build()
        self.assertEqual(stored(fixture.MODEL_NAME), model, HINT)
        self.assertEqual(stored(fixture.MAP_NAME), map_copy, HINT)

    def test_a_tool_change_without_regenerating_is_detected(self):
        with mock.patch.object(bc, "MIN_SAMPLES", 6):        # coverage rule changed
            _, map_copy = fixture.build()
        self.assertNotEqual(stored(fixture.MAP_NAME), map_copy)
        with mock.patch.object(bt, "PAIR_MAX_OFFSET_MS", 500):  # truth rule changed
            model, _ = fixture.build()
        self.assertNotEqual(stored(fixture.MODEL_NAME), model)

    def test_files_are_synthetic_and_cover_every_zone(self):
        self.assertTrue(all("synthetic" in name for name in (fixture.MODEL_NAME, fixture.MAP_NAME)))
        model = stored(fixture.MODEL_NAME)
        self.assertIn("synthetic", model["model_version"])
        self.assertGreater(len(model["fingerprints"]), 0)
        zones = [shape["zone"] for shape in stored(fixture.MAP_NAME)["coverage"]]
        self.assertEqual(zones, ["available", "unstable", "unstable", "none"])

    def test_map_differs_from_the_bundle_map_only_in_coverage(self):
        with (BUNDLE / "map.json").open(encoding="utf-8") as stream:
            original = json.load(stream)
        copy = stored(fixture.MAP_NAME)
        self.assertEqual({k: v for k, v in copy.items() if k != "coverage"},
                         {k: v for k, v in original.items() if k != "coverage"})

    def test_stored_bundle_passes_server_release_check(self):
        assets = {"map": stored(fixture.MAP_NAME), "model": stored(fixture.MODEL_NAME)}
        for name in ("graph", "destinations"):
            with (BUNDLE / f"{name}.json").open(encoding="utf-8") as stream:
                assets[name] = json.load(stream)
        validate_release_assets(assets)

    def test_test_session_stays_out_of_the_model(self):
        model = stored(fixture.MODEL_NAME)
        lat, lon = fixture._cell_center(fixture.TEST_CELL, bt.bp.Origin(36.6285, 127.4565))
        self.assertFalse(any(abs(f["lat"] - lat) < 1e-9 and abs(f["lon"] - lon) < 1e-9
                             for f in model["fingerprints"]))


if __name__ == "__main__":
    unittest.main()
