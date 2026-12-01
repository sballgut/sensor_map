#!/usr/bin/env python3
"""Split the packaged campus map into the three map files of a server bundle.
The output is ODbL 1.0 like its source; see data/bundle/README.md. model.json is not produced here.
"""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / 'app/src/main/assets/gaesin_campus.json'
OUTPUT = ROOT / 'data/bundle'
# OSM source and licence fields travel with the map file.
ATTRIBUTION = ('source', 'license', 'attribution', 'sourceUrl', 'downloadedAt')

def split(campus):
    def pick(*names): return {name: campus[name] for name in ('version', *names)}
    return {
        # No surveyed reception zones yet, so coverage is empty.
        'map.json': dict(pick('name', *ATTRIBUTION, 'origin', 'boundary', 'buildings'), coverage=[]),
        'graph.json': pick('nodes', 'edges'),
        'destinations.json': pick('destinations'),
    }

def export(source, output):
    files = split(json.loads(Path(source).read_text(encoding='utf-8')))
    output = Path(output)
    output.mkdir(parents=True, exist_ok=True)
    for name, data in files.items():
        (output / name).write_text(json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + '\n', encoding='utf-8', newline='\n')
    return files

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--source', default=SOURCE)
    parser.add_argument('--output', default=OUTPUT)
    args = parser.parse_args()
    result = export(args.source, args.output)
    print(json.dumps(dict(version=result['graph.json']['version'], nodes=len(result['graph.json']['nodes']), edges=len(result['graph.json']['edges']),
                          destinations=len(result['destinations.json']['destinations']), output=str(args.output)), ensure_ascii=False))
