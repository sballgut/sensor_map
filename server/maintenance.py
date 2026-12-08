"""Offline administration commands. Never print records or identifiers."""
import argparse
from contextlib import closing
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import sqlite3
import tempfile
import time

END_TABLES = ("routes", "reviews", "candidates", "scan_window_batches", "scan_windows",
              "batches", "observations")
TABLES = END_TABLES + ("settings", "releases", "deployment_history")
MONTH_MS = 30 * 86400 * 1000


def connect(path, write=False):
    mode = "rw" if write else "ro"
    db = sqlite3.connect(Path(path).resolve().as_uri() + "?mode=" + mode, uri=True, timeout=30)
    db.execute("PRAGMA foreign_keys=ON")
    return db


def counts(db, tables=TABLES):
    return {t: db.execute(f"SELECT count(*) FROM {t}").fetchone()[0] for t in tables}


def cleanup(path, *, finish=False, apply=False, now_ms=None):
    cutoff = (int(time.time() * 1000) if now_ms is None else now_ms) - MONTH_MS
    with closing(connect(path, apply)) as db:
        if apply:
            db.execute("PRAGMA secure_delete=ON")
        with db:
            db.execute("BEGIN IMMEDIATE" if apply else "BEGIN")
            if finish:
                result = counts(db, END_TABLES)
                if apply:
                    for table in END_TABLES:
                        db.execute(f"DELETE FROM {table}")
                    db.execute("UPDATE releases SET candidate_ids='[]'")
            else:
                # Match only the latest transition. Preserve the pre-redaction hash.
                rows = db.execute("""
                    SELECT c.candidate_id,c.payload,c.payload_hash FROM candidates c
                    JOIN reviews r ON r.id=(SELECT id FROM reviews WHERE candidate_id=c.candidate_id
                                            ORDER BY id DESC LIMIT 1)
                    WHERE c.status IN ('rejected','withdrawn') AND r.new_status=c.status
                    AND r.at_ms<=? AND (json_array_length(c.payload,'$.position_estimates')>0
                                     OR json_array_length(c.payload,'$.estimates')>0)""", (cutoff,))
                result = 0
                for cid, raw, digest in rows:
                    if not digest:
                        raise ValueError("Run the server migration before cleanup")
                    data = json.loads(raw)
                    for key in ("position_estimates", "estimates"):
                        if key in data:
                            data[key] = []
                    if apply:
                        db.execute("UPDATE candidates SET payload=? WHERE candidate_id=?",
                                   (json.dumps(data, ensure_ascii=False, separators=(",", ":")), cid))
                    result += 1
        if apply and db.execute("PRAGMA wal_checkpoint(TRUNCATE)").fetchone()[0]:
            raise RuntimeError("Cleanup committed but WAL busy. Retry after readers exit.")
        return result


def inspect_db(db):
    if db.execute("PRAGMA integrity_check").fetchall() != [("ok",)] or db.execute("PRAGMA foreign_key_check").fetchone():
        raise ValueError("SQLite integrity check failed")
    return counts(db)


def backup(path, directory):
    directory = Path(directory).resolve()
    if directory == Path(path).resolve().parent:
        raise ValueError("Use a separate backup directory")
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=directory) as staging:
        tmp = Path(staging) / "snapshot.db"
        tmp.touch(mode=0o600)
        with closing(connect(path)) as source, closing(sqlite3.connect(tmp)) as target:
            source.backup(target, pages=256, sleep=0.1)
            inspect_db(target)
        stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
        final = directory / f"sensorae-{stamp}.db"
        tmp.rename(final)
    snapshots = sorted(p for p in directory.iterdir() if
                       re.fullmatch(r"sensorae-[0-9]{8}T[0-9]{12}Z\.db", p.name)
                       and p.is_file() and not p.is_symlink() and p.resolve() != Path(path).resolve())
    for old in snapshots[:-7]:
        old.unlink()
    return final


def verify(path, snapshot):
    if Path(path).samefile(snapshot):
        raise ValueError("Choose two different files")
    with closing(connect(path)) as source, closing(connect(snapshot)) as copy:
        source.execute("BEGIN")
        copy.execute("BEGIN")
        original, saved = counts(source), inspect_db(copy)
    print("table source backup")
    for table in TABLES:
        print(table, original[table], saved[table])
    return original == saved


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("expire", "finish", "backup", "verify"):
        sub = commands.add_parser(name)
        sub.add_argument("db", type=Path)
        if name in ("expire", "finish"):
            mode = sub.add_mutually_exclusive_group()
            mode.add_argument("--dry-run", action="store_true")
            if name == "finish":
                mode.add_argument("--confirm", choices=["DELETE-PROJECT-DATA"])
            else:
                mode.add_argument("--apply", action="store_true")
        else:
            sub.add_argument("target", type=Path)
    args = parser.parse_args()
    if args.command == "backup":
        print(backup(args.db, args.target))
    elif args.command == "verify":
        if not verify(args.db, args.target):
            raise SystemExit("Counts differ. Check for writes since snapshot.")
    elif args.command == "finish":
        print(json.dumps(cleanup(args.db, finish=True, apply=bool(args.confirm))))
    else:
        print(cleanup(args.db, apply=args.apply))


if __name__ == "__main__":
    main()
