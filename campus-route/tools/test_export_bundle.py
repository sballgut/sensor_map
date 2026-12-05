import json
import tempfile
import unittest
from pathlib import Path
from export_bundle import export, OUTPUT, SOURCE

NAMES = {'map.json', 'graph.json', 'destinations.json'}

def read(path): return json.loads(path.read_text(encoding='utf-8'))

class ExportTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.output = Path(directory.name) / 'bundle'
        export(SOURCE, self.output)
        self.source = read(SOURCE)

    def test_writes_exactly_the_three_map_files(self):
        self.assertEqual({p.name for p in self.output.iterdir()}, NAMES)

    def test_fields_and_shared_version(self):
        files = {name: read(self.output / name) for name in NAMES}
        self.assertEqual({data['version'] for data in files.values()}, {self.source['version']})
        self.assertEqual(set(files['graph.json']), {'version', 'nodes', 'edges'})
        self.assertEqual(set(files['destinations.json']), {'version', 'destinations'})
        self.assertLessEqual({'version', 'name', 'origin', 'boundary', 'buildings', 'coverage'}, set(files['map.json']))
        self.assertEqual(files['map.json']['coverage'], [])
        self.assertEqual(files['map.json']['license'], 'ODbL-1.0')
        self.assertIn('OpenStreetMap', files['map.json']['attribution'])

    def test_nothing_but_the_start_node_is_lost_or_changed(self):
        merged = {}
        for name in NAMES: merged.update(read(self.output / name))
        merged.pop('coverage')
        self.assertEqual(merged, {k: v for k, v in self.source.items() if k != 'startNodeId'})

    def test_committed_bundle_matches_the_packaged_map(self):
        """The app's Kotlin tests check data/bundle, so it must not drift. Fix: python tools/export_bundle.py"""
        for name in NAMES:
            self.assertEqual(read(OUTPUT / name), read(self.output / name), name)

if __name__ == '__main__': unittest.main()
