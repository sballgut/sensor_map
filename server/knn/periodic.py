"""Run from cron once per minute; one cumulative model per 1000 unique collection packets."""
import argparse
import fcntl
import json
import os
from pathlib import Path
import sqlite3
import tempfile
from train import run

STEP = 1000

def tick(db, campus, out):
    out.mkdir(parents=True, exist_ok=True)
    with (out / '.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return
        with sqlite3.connect(db.resolve().as_uri() + '?mode=ro', uri=True) as source:
            count = source.execute("select count(*) from observations where json_extract(payload,'$.mode')='collection'").fetchone()[0]
        previous = max((int(p.name[7:]) for p in out.glob('packet-*') if p.name[7:].isdigit() and p.is_dir()), default=None)
        # First installation evaluates the most recent complete cohort.
        start = previous + STEP if previous is not None else max(STEP, count // STEP * STEP)
        for threshold in range(start, count+1, STEP):
            version = f'packet-{threshold}'
            with tempfile.TemporaryDirectory(dir=out) as staging:
                result = Path(staging) / 'result'
                run(argparse.Namespace(db=db, map=campus, out=result, version=version, k=7,
                                       seed=42, allow_unverified_provider=False, packet_limit=threshold))
                report = json.loads((result/'report.json').read_text())
                if report['observations_total'] != threshold:
                    raise RuntimeError('Observation count changed during training')
                if report['train_fingerprints'] == 0:
                    (result/'model.json').unlink()
                os.rename(result, out/version)

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    for name in ('db','map','out'):
        parser.add_argument('--'+name, type=Path, required=True)
    args = parser.parse_args()
    tick(args.db, args.map, args.out)
