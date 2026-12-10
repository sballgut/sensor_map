#!/usr/bin/env python3
"""BLE KNN model training and evaluation (B_TASK.md 2.5, 3.4; RF-60).

Two steps, standard library only (Python 3.10+):

  fetch  Download every observation and scan-window sample from the team
         server's admin API into a folder. The admin token is read from the
         ADMIN_TOKEN environment variable only; it is never printed or saved.
  train  Read the downloaded files (no network), split sessions into
         train/test, build 10 s windows and truth positions, write model.json
         from the train sessions and evaluate it on the test sessions.

The KNN rules and the RSSI pattern come from ble_positioning.py, which the
phone estimator matches through the shared fixture. GPS coordinates are used
only as fingerprint labels and evaluation truth, never as model input.
"""

from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import dataclass, field
import hashlib
import json
import math
import os
from pathlib import Path
import statistics
import sys
from typing import Any, Callable, Iterable, Mapping, Sequence
import urllib.error
import urllib.parse
import urllib.request

import ble_positioning as bp

# --- rules (B_TASK.md 2.5) ---------------------------------------------------
TRUTH_PROVIDER = "gps"
TRUTH_MAX_ACCURACY_M = 20.0
TRUTH_MAX_OBSERVATION_AGE_MS = 3_000   # observation label measured at most 3 s earlier
PAIR_MAX_OFFSET_MS = 2_000             # truth measured within 2 s of the window end
TRAINING_MODES = ("collection", "evaluation")
FULL_SCAN_MS = bp.WINDOW_MS
WINDOW_NS = bp.WINDOW_MS * 1_000_000
DEFAULT_TEST_FRACTION = 0.2
GOAL_MIN_PAIRS = 100
GOAL_MAX_MEDIAN_M = 30.0

MAX_RESPONSE_BYTES = 16 * 1024 * 1024
PAGE_SIZE = 50


# --- fetch -----------------------------------------------------------------------

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # Never forward the admin token to another location.
        return None


def atomic_json(path: Path, value: Any) -> None:
    temp = path.with_suffix(path.suffix + ".tmp")
    with temp.open("w", encoding="utf-8") as stream:
        json.dump(value, stream, ensure_ascii=False, allow_nan=False, indent=1)
        stream.flush()
        os.fsync(stream.fileno())
    os.replace(temp, path)


def http_getter(base_url: str, token: str, timeout: float = 30.0) -> Callable[[str], dict]:
    parts = urllib.parse.urlsplit(base_url)
    if parts.scheme not in ("http", "https") or not parts.netloc:
        raise ValueError("server URL must be http(s)://host[:port]")
    if not token.strip():
        raise ValueError("ADMIN_TOKEN is empty")
    root = base_url.rstrip("/")
    opener = urllib.request.build_opener(NoRedirect())

    def get(path: str) -> dict:
        request = urllib.request.Request(root + path, method="GET", headers={
            "Authorization": "Bearer " + token, "Accept": "application/json"})
        try:
            with opener.open(request, timeout=timeout) as response:
                raw = response.read(MAX_RESPONSE_BYTES + 1)
        except urllib.error.HTTPError as error:
            code = error.code
            error.close()
            raise RuntimeError(f"HTTP {code} for {path}") from None
        except (urllib.error.URLError, TimeoutError) as error:
            raise RuntimeError(f"network failure for {path}: {type(error).__name__}") from None
        if len(raw) > MAX_RESPONSE_BYTES:
            raise RuntimeError(f"response too large for {path}")
        return json.loads(raw.decode("utf-8"))
    return get


def fetch_all(get: Callable[[str], dict], kind: str) -> dict:
    """Follow ``next`` cursors to the end; the row count must equal ``total``.

    kind is ``observations`` (rows carry ``record``) or ``scan-windows``
    (rows carry ``window``). Pages come newest first; the result keeps that order.
    """
    field_name = {"observations": "record", "scan-windows": "window"}[kind]
    first_total = None
    rows: list[dict] = []
    seen_cursors: set[str] = set()
    path = f"/v1/admin/{kind}"
    while True:
        page = get(path)
        if not isinstance(page, dict) or not isinstance(page.get("rows"), list) \
                or isinstance(page.get("total"), bool) or not isinstance(page.get("total"), int):
            raise RuntimeError(f"unexpected {kind} page shape")
        if len(page["rows"]) > PAGE_SIZE:
            raise RuntimeError(f"{kind} page has more than {PAGE_SIZE} rows")
        for row in page["rows"]:
            if not isinstance(row, dict) or not isinstance(row.get(field_name), dict):
                raise RuntimeError(f"{kind} row without {field_name}")
        if first_total is None:
            first_total = page["total"]
        rows.extend(page["rows"])
        cursor = page.get("next")
        if cursor is None:
            break
        if not isinstance(cursor, str) or not cursor.isascii() or not cursor.isdigit():
            raise RuntimeError(f"invalid {kind} cursor")
        if cursor in seen_cursors:
            raise RuntimeError(f"repeated {kind} cursor; stopping to avoid a loop")
        seen_cursors.add(cursor)
        path = f"/v1/admin/{kind}/before/{cursor}"
    if len(rows) != first_total:
        raise RuntimeError(
            f"{kind}: received {len(rows)} rows but total was {first_total} "
            "(rows were deleted or changed while paging); run fetch again")
    return {"source": "campus-route-admin", "kind": kind, "total": first_total, "rows": rows}


def command_fetch(args: argparse.Namespace) -> int:
    token = os.environ.get("ADMIN_TOKEN", "")
    if not token.strip():
        print("Set the ADMIN_TOKEN environment variable (it is not stored).", file=sys.stderr)
        return 2
    try:
        get = http_getter(args.server, token)
        args.output.mkdir(parents=True, exist_ok=True)
        for kind, name in (("observations", "observations.json"), ("scan-windows", "scan_windows.json")):
            result = fetch_all(get, kind)
            atomic_json(args.output / name, result)
            print(f"{kind}: {result['total']} rows -> {args.output / name}")
    except (OSError, ValueError, RuntimeError) as error:
        print(f"Stopped: {error}", file=sys.stderr)
        return 1
    return 0


# --- loading -----------------------------------------------------------------------

def load_rows(path: Path, field_name: str) -> list[dict]:
    with path.open(encoding="utf-8") as stream:
        data = json.load(stream)
    rows = data.get("rows") if isinstance(data, dict) else data
    if not isinstance(rows, list):
        raise ValueError(f"{path}: expected an object with rows or a list")
    result = []
    for row in rows:
        item = row.get(field_name, row) if isinstance(row, dict) else None
        if not isinstance(item, dict):
            raise ValueError(f"{path}: row without {field_name}")
        result.append(item)
    return result


# --- sessions and split ---------------------------------------------------------------

def hash_is_test(session_id: str, fraction: float) -> bool:
    """First 8 bytes of SHA-256(session_id) as an unsigned integer < 2^64 * fraction."""
    value = int.from_bytes(hashlib.sha256(session_id.encode("utf-8")).digest()[:8], "big")
    return value < int((1 << 64) * fraction)


def split_sessions(session_ids: Iterable[str], test_sessions: Sequence[str] | None,
                   fraction: float) -> tuple[list[str], list[str], dict]:
    ids = sorted(set(session_ids))
    if test_sessions is not None:
        wanted = set(test_sessions)
        test = [s for s in ids if s in wanted]
        method = {"method": "explicit", "requested": len(wanted),
                  "requested_not_found": len(wanted - set(ids))}
    else:
        test = [s for s in ids if hash_is_test(s, fraction)]
        method = {"method": "sha256_prefix", "fraction": fraction,
                  "rule": "test when the first 8 bytes of SHA-256(session_id UTF-8), "
                          "read as an unsigned big-endian integer, are below 2^64 * fraction"}
    test_set = set(test)
    train = [s for s in ids if s not in test_set]
    return train, test, method


# --- truth -------------------------------------------------------------------------

def _finite_number(value: Any) -> bool:
    return not isinstance(value, bool) and isinstance(value, (int, float)) and math.isfinite(value)


def truth_reason(item: Mapping[str, Any], max_age_ms: int) -> str | None:
    """None when the GPS label is usable as truth, otherwise the exclusion reason."""
    if not _finite_number(item.get("gps_lat")) or not _finite_number(item.get("gps_lon")):
        return "no_gps"
    provider = item.get("gps_provider")
    if provider is None:
        return "provider_missing"
    if provider != TRUTH_PROVIDER:
        return "provider_not_gps"
    accuracy = item.get("gps_accuracy")
    if not _finite_number(accuracy) or accuracy < 0 or accuracy > TRUTH_MAX_ACCURACY_M:
        return "accuracy_missing_or_over_20m"
    age = item.get("gps_age_ms")
    if not _finite_number(age) or age < 0 or age > max_age_ms:
        return f"age_missing_or_over_{max_age_ms // 1000}s"
    return None


@dataclass(frozen=True)
class Fix:
    at_ms: int  # elapsed clock of the session's device
    latitude: float
    longitude: float


# --- windows -------------------------------------------------------------------------

@dataclass
class Window:
    session_id: str
    source: str              # scan_window / observation_10s
    start_ns: int
    end_ns: int
    full_scan: bool | None   # None: unknown (no scan-window sample)
    truth: Fix | None
    truth_reason: str | None
    pattern: dict = field(default_factory=dict)

    @property
    def received(self) -> int:
        return len(self.pattern.get("sensors", []))


def _pattern(observations: Sequence[Mapping[str, Any]], start_ns: int, end_ns: int) -> dict:
    # Half-open [start, end) like ScanWindowRecorder, so adjacent windows never
    # share an observation; the pattern itself follows bp.build_pattern.
    inside = [o for o in observations if start_ns <= int(o["elapsed_ns"]) < end_ns]
    return bp.build_pattern(inside, bp.elapsed_ms(end_ns))


def session_windows(session_id: str, observations: Sequence[Mapping[str, Any]],
                    scan_windows: Sequence[Mapping[str, Any]], counters: Counter) -> list[Window]:
    """Windows of one session.

    With scan-window samples, their boundaries and their own GPS label are used
    (provider gps, accuracy <= 20 m, measured <= 2 s before the window end).
    Without them, non-overlapping 10 s windows start at the first observation and
    the truth is the observation label (3 s rule) measured closest to the window
    end, at most 2 s away; the scan state of those windows is unknown.
    """
    windows: list[Window] = []
    if scan_windows:
        for sample in sorted(scan_windows, key=lambda w: (int(w["start_elapsed_ns"]), str(w.get("window_id")))):
            start, end = int(sample["start_elapsed_ns"]), int(sample["end_elapsed_ns"])
            full = sample.get("interruption") == "none" and sample.get("scan_active_ms") == FULL_SCAN_MS
            reason = truth_reason(sample, PAIR_MAX_OFFSET_MS)
            truth = None
            if reason is None:
                truth = Fix(bp.elapsed_ms(end) - int(sample["gps_age_ms"]),
                            float(sample["gps_lat"]), float(sample["gps_lon"]))
            else:
                counters[f"window_truth_excluded:{reason}"] += 1
            if not full:
                counters["window_scan_not_full"] += 1
            windows.append(Window(session_id, "scan_window", start, end, full, truth, reason,
                                  _pattern(observations, start, end)))
        return windows

    fixes: list[Fix] = []
    for obs in observations:
        if truth_reason(obs, TRUTH_MAX_OBSERVATION_AGE_MS) is None:
            fixes.append(Fix(bp.elapsed_ms(int(obs["elapsed_ns"])) - int(obs["gps_age_ms"]),
                             float(obs["gps_lat"]), float(obs["gps_lon"])))
    fixes = sorted(set(fixes), key=lambda f: (f.at_ms, f.latitude, f.longitude))
    if not observations:
        return windows
    first = min(int(o["elapsed_ns"]) for o in observations)
    last = max(int(o["elapsed_ns"]) for o in observations)
    start = first
    while start <= last:
        end = start + WINDOW_NS
        end_ms = bp.elapsed_ms(end)
        near = [f for f in fixes if abs(f.at_ms - end_ms) <= PAIR_MAX_OFFSET_MS]
        truth = min(near, key=lambda f: (abs(f.at_ms - end_ms), f.at_ms)) if near else None
        reason = None if truth else "no_truth_within_2s"
        if reason:
            counters[f"window_truth_excluded:{reason}"] += 1
        windows.append(Window(session_id, "observation_10s", start, end, None, truth, reason,
                              _pattern(observations, start, end)))
        start = end
    return windows


# --- dataset ---------------------------------------------------------------------------

def record_mode(item: Mapping[str, Any]) -> str | None:
    """Mode of an observation or a scan-window sample, one rule for both.

    Follows the server: validate_record accepts a string whose ``lower()`` is a
    known mode (stored as sent, so ``Collection`` can come back), and
    validate_window accepts only exact ``collection``/``evaluation``, which
    ``lower()`` leaves unchanged. No stripping, as the server does not strip.
    None when the mode is not a string.
    """
    value = item.get("mode")
    return value.lower() if isinstance(value, str) else None


@dataclass
class Dataset:
    observations: dict[str, list[dict]]
    scan_windows: dict[str, list[dict]]
    counters: Counter
    session_modes: dict[str, set[str]]


def prepare(observations: Sequence[Mapping[str, Any]], scan_windows: Sequence[Mapping[str, Any]]) -> Dataset:
    counters: Counter = Counter()
    by_session: dict[str, list[dict]] = {}
    modes: dict[str, set[str]] = {}
    seen_records: set[str] = set()
    counters["observations_total"] = len(observations)
    for obs in observations:
        record_id = obs.get("record_id")
        if record_id in seen_records:
            counters["observation_excluded:duplicate_record_id"] += 1
            continue
        seen_records.add(record_id)
        mode = record_mode(obs)
        if mode not in TRAINING_MODES:
            counters[f"observation_excluded:mode_{mode or 'missing'}"] += 1
            continue
        session = obs.get("session_id")
        if not isinstance(session, str) or not session:
            counters["observation_excluded:no_session"] += 1
            continue
        if not isinstance(obs.get("elapsed_ns"), int) or isinstance(obs.get("rssi"), bool) \
                or not isinstance(obs.get("rssi"), int):
            counters["observation_excluded:bad_elapsed_or_rssi"] += 1
            continue
        if bp.normalize_sensor_id(obs.get("sensor_id")) is None:
            # Kept for the session but contributes no sensor to any pattern.
            counters["observation_unknown_sensor_id"] += 1
        reason = truth_reason(obs, TRUTH_MAX_OBSERVATION_AGE_MS)
        if reason:
            counters[f"observation_truth_excluded:{reason}"] += 1
        by_session.setdefault(session, []).append(dict(obs))
        modes.setdefault(session, set()).add(mode)

    windows_by_session: dict[str, list[dict]] = {}
    seen_windows: set[str] = set()
    counters["scan_windows_total"] = len(scan_windows)
    for sample in scan_windows:
        window_id = sample.get("window_id")
        if window_id in seen_windows:
            counters["scan_window_excluded:duplicate_window_id"] += 1
            continue
        seen_windows.add(window_id)
        mode = record_mode(sample)
        if mode not in TRAINING_MODES:
            counters[f"scan_window_excluded:mode_{mode or 'missing'}"] += 1
            continue
        session = sample.get("session_id")
        if not isinstance(session, str) or not session:
            counters["scan_window_excluded:no_session"] += 1
            continue
        windows_by_session.setdefault(session, []).append(dict(sample))
        modes.setdefault(session, set()).add(mode)
    return Dataset(by_session, windows_by_session, counters, modes)


def build_windows(data: Dataset, sessions: Iterable[str]) -> list[Window]:
    result: list[Window] = []
    for session in sorted(sessions):
        result.extend(session_windows(session, data.observations.get(session, []),
                                      data.scan_windows.get(session, []), data.counters))
    return result


# --- training ---------------------------------------------------------------------------

def training_windows(windows: Sequence[Window]) -> tuple[list[Window], Counter]:
    """Train windows need a truth position, at least one received sensor and,
    when the scan state is known, a full 10 s scan."""
    reasons: Counter = Counter()
    used = []
    for window in windows:
        if window.truth is None:
            reasons["no_truth"] += 1
        elif window.full_scan is False:
            reasons["scan_not_full"] += 1
        elif window.received == 0:
            reasons["no_sensor_received"] += 1
        else:
            used.append(window)
    return used, reasons


def train_model(windows: Sequence[Window], model_version: str, k: int, missing_rssi: float,
                max_distance_db: float) -> tuple[dict, dict]:
    order = sorted({s["sensor_id"] for w in windows for s in w.pattern["sensors"]})
    fingerprints = []
    equal_missing = below_missing = 0
    for window in windows:
        values = {s["sensor_id"]: s["rssi_median"] for s in window.pattern["sensors"]}
        for value in values.values():
            if value == missing_rssi:
                equal_missing += 1
            elif value < missing_rssi:
                below_missing += 1
        fingerprints.append({
            "lat": window.truth.latitude,
            "lon": window.truth.longitude,
            "rssi": [values.get(sensor, missing_rssi) for sensor in order],
        })
    model = {
        "model_version": model_version,
        "type": "knn",
        "k": k,
        "window_s": bp.WINDOW_MS // 1000,
        "missing_rssi": missing_rssi,
        "max_distance_db": max_distance_db,
        "sensor_order": order,
        "fingerprints": fingerprints,
    }
    limits = {
        # Kept as measured (user decision). A received median equal to
        # missing_rssi is read as "not received" by the KNN rule; one below it
        # stays "received" although it is weaker than the missing value.
        "received_median_equal_to_missing_rssi": equal_missing,
        "received_median_below_missing_rssi": below_missing,
    }
    return model, limits


# --- evaluation ---------------------------------------------------------------------------

def evaluate(model: bp.KnnModel, windows: Sequence[Window], origin: bp.Origin) -> dict:
    eligible = 0          # scan-window samples: full scan and a gps truth
    eligible_estimated = 0
    statuses: Counter = Counter()
    errors: list[float] = []
    valid_errors: list[float] = []
    ignored_sensor_windows = 0
    evaluated = 0         # windows passed to the estimator (scored windows)
    for window in windows:
        if window.truth is None:
            continue
        is_eligible = window.source == "scan_window" and window.full_scan is True
        if window.source == "scan_window" and not is_eligible:
            continue  # stopped scans are neither pairs nor in the denominator
        evaluated += 1
        result = bp.estimate(model, window.pattern, origin)
        status = "no_model" if result is None else result.status
        statuses[f"{window.source}:{status}"] += 1
        if result is not None and result.ignored_sensor_count:
            ignored_sensor_windows += 1
        estimated = result is not None and result.latitude is not None
        if is_eligible:
            eligible += 1
            eligible_estimated += int(estimated)
        if estimated:
            error = bp.haversine_m(result.latitude, result.longitude,
                                   window.truth.latitude, window.truth.longitude)
            errors.append(error)
            if status == "valid":
                valid_errors.append(error)
    return {
        "pairs": len(errors),
        "error_median_m": statistics.median(errors) if errors else None,
        "error_median_valid_only_m": statistics.median(valid_errors) if valid_errors else None,
        "pairs_valid_only": len(valid_errors),
        "evaluated_windows": evaluated,
        "predictable_windows": eligible,
        "predicted_windows": eligible_estimated,
        "predictable_ratio": eligible_estimated / eligible if eligible else None,
        "status_counts": dict(sorted(statuses.items())),
        "windows_with_sensors_outside_model": ignored_sensor_windows,
    }


def walking_time_s(data: Dataset, sessions: Iterable[str]) -> float:
    """Sum over sessions of the elapsed span covered by scan windows (or observations)."""
    total_ns = 0
    for session in sessions:
        samples = data.scan_windows.get(session, [])
        if samples:
            total_ns += max(int(w["end_elapsed_ns"]) for w in samples) - min(int(w["start_elapsed_ns"]) for w in samples)
            continue
        times = [int(o["elapsed_ns"]) for o in data.observations.get(session, [])]
        if times:
            total_ns += max(times) - min(times)
    return total_ns / 1e9


def window_method_counts(windows: Sequence[Window]) -> dict:
    return dict(sorted(Counter(w.source for w in windows).items()))


# --- run -------------------------------------------------------------------------------------

def run(observations: Sequence[Mapping[str, Any]], scan_windows: Sequence[Mapping[str, Any]],
        origin: bp.Origin, model_version: str, test_sessions: Sequence[str] | None = None,
        test_fraction: float = DEFAULT_TEST_FRACTION, k: int = 3, missing_rssi: float = -105,
        max_distance_db: float = 12) -> tuple[dict, dict, dict]:
    """Returns (model.json content, report, split with session IDs)."""
    data = prepare(observations, scan_windows)
    train_ids, test_ids, split_method = split_sessions(data.session_modes, test_sessions, test_fraction)
    if set(train_ids) & set(test_ids):
        raise AssertionError("a session is in both train and test")
    train_all = build_windows(data, train_ids)
    test_all = build_windows(data, test_ids)
    used, train_skipped = training_windows(train_all)
    model_json, limits = train_model(used, model_version, k, missing_rssi, max_distance_db)
    model = bp.KnnModel.from_dict(model_json)
    metrics = evaluate(model, test_all, origin)
    goal_met = (metrics["pairs"] >= GOAL_MIN_PAIRS and metrics["error_median_m"] is not None
                and metrics["error_median_m"] <= GOAL_MAX_MEDIAN_M)
    report = {
        "model_version": model_version,
        "parameters": {"k": k, "missing_rssi": missing_rssi, "max_distance_db": max_distance_db,
                       "window_s": bp.WINDOW_MS // 1000},
        "rules": {
            "truth_provider": TRUTH_PROVIDER,
            "truth_max_accuracy_m": TRUTH_MAX_ACCURACY_M,
            "observation_truth_max_age_ms": TRUTH_MAX_OBSERVATION_AGE_MS,
            "pair_max_offset_ms": PAIR_MAX_OFFSET_MS,
            "modes": list(TRAINING_MODES),
            "truth_source": "scan-window GPS label when the session has scan windows, "
                            "otherwise the observation GPS label closest to the window end",
        },
        "split": dict(split_method, train_sessions=len(train_ids), test_sessions=len(test_ids),
                      session_ids=len(train_ids) + len(test_ids)),
        "summary": {
            "error_median_m": metrics["error_median_m"],
            "test_sessions": len(test_ids),
            "walking_time_s": walking_time_s(data, test_ids),
            "evaluated_window_time_s": metrics["evaluated_windows"] * bp.WINDOW_MS / 1000,
            "predictable_ratio": metrics["predictable_ratio"],
        },
        "goal": {"min_pairs": GOAL_MIN_PAIRS, "max_error_median_m": GOAL_MAX_MEDIAN_M, "met": goal_met},
        "evaluation": metrics,
        "windows": {
            "train_by_method": window_method_counts(train_all),
            "test_by_method": window_method_counts(test_all),
            "train_used": len(used),
            "train_skipped": dict(sorted(train_skipped.items())),
        },
        "model": {"fingerprints": len(model_json["fingerprints"]),
                  "sensors": len(model_json["sensor_order"])},
        "limits": limits,
        "excluded": dict(sorted(data.counters.items())),
    }
    split = {"_comment": "Real session IDs. Keep outside the repository.",
             "train": train_ids, "test": test_ids}
    return model_json, report, split


def _fmt(value: Any, digits: int = 1, unit: str = "") -> str:
    if value is None:
        return "없음"
    if isinstance(value, float):
        return f"{value:.{digits}f}{unit}"
    return f"{value}{unit}"


def report_markdown(report: dict) -> str:
    s, e, w = report["summary"], report["evaluation"], report["windows"]
    ratio = s["predictable_ratio"]
    lines = [
        f"# BLE KNN 평가 보고서 ({report['model_version']})",
        "",
        "## 네 수치",
        "",
        "| 항목 | 값 |",
        "|---|---|",
        f"| 오차 중앙값 | {_fmt(s['error_median_m'], 1, ' m')} (쌍 {e['pairs']}개) |",
        f"| 시험 세션 수 | {s['test_sessions']} |",
        f"| 보행 시간 | {_fmt(s['walking_time_s'] / 60, 1, ' 분')} "
        f"(평가에 쓴 창 시간 {_fmt(s['evaluated_window_time_s'] / 60, 1, ' 분')}, "
        f"창 {e['evaluated_windows']}개 × {report['parameters']['window_s']}초) |",
        f"| 예측 가능 비율 | {'없음' if ratio is None else f'{ratio * 100:.1f}%'} "
        f"({e['predicted_windows']}/{e['predictable_windows']}) |",
        "",
        f"목표(쌍 {report['goal']['min_pairs']}개 이상, 오차 중앙값 {report['goal']['max_error_median_m']:.0f} m 이내): "
        f"{'달성' if report['goal']['met'] else '미달'}",
        "",
        "- 보행 시간: 시험 세션마다 수신 창(없으면 관측)의 첫 시작부터 마지막 끝까지의 범위를 더한 값(멈춘 구간·뺀 창 포함).",
        "- 평가에 쓴 창 시간: 추정기에 넣어 채점한 시험 창 수 × 10초(정상 스캔·정답 있는 수신 창 + 정답 있는 관측 기준 창).",
        "",
        "오차는 BLE 추정 위치와 GPS 정답 위치의 차이이며 GPS 자체의 오차가 섞여 있다.",
        f"valid 상태만의 오차 중앙값: {_fmt(e['error_median_valid_only_m'], 1, ' m')} (쌍 {e['pairs_valid_only']}개)",
        "",
        "## 세션 분할",
        "",
        "```json",
        json.dumps(report["split"], ensure_ascii=False, indent=2),
        "```",
        "",
        "## 창",
        "",
        f"- 학습 창(방식별): {w['train_by_method']}, 학습에 쓴 창: {w['train_used']}, 뺀 창: {w['train_skipped']}",
        f"- 시험 창(방식별): {w['test_by_method']}",
        f"- 상태별 시험 창: {e['status_counts']}",
        f"- 모델에 없는 센서를 받은 시험 창: {e['windows_with_sensors_outside_model']}",
        "",
        "## 모델",
        "",
        f"- 패턴 {report['model']['fingerprints']}개, 센서 {report['model']['sensors']}개, 설정 {report['parameters']}",
        f"- 한계(그대로 둔 값): {report['limits']}",
        "",
        "## 걸러 낸 자료와 이유",
        "",
        "| 항목 | 건수 |",
        "|---|---|",
    ]
    lines += [f"| {key} | {value} |" for key, value in report["excluded"].items()]
    lines += ["", "## 규칙", "", "```json", json.dumps(report["rules"], ensure_ascii=False, indent=2), "```", ""]
    return "\n".join(lines)


def _session_list(value: str) -> list[str]:
    return [item.strip() for item in value.split(",") if item.strip()]


def command_train(args: argparse.Namespace) -> int:
    try:
        observations = load_rows(args.data / "observations.json", "record")
        scan_windows = load_rows(args.data / "scan_windows.json", "window")
        with args.map.open(encoding="utf-8") as stream:
            origin = bp.Origin.from_dict(json.load(stream)["origin"])
        test_sessions = None
        if args.test_sessions is not None:
            test_sessions = _session_list(args.test_sessions)
        elif args.test_sessions_file is not None:
            test_sessions = [line.strip() for line in args.test_sessions_file.read_text(encoding="utf-8").splitlines()
                             if line.strip() and not line.startswith("#")]
        model, report, split = run(observations, scan_windows, origin, args.model_version, test_sessions,
                                   args.test_fraction, args.k, args.missing_rssi, args.max_distance_db)
        args.output.mkdir(parents=True, exist_ok=True)
        atomic_json(args.output / "model.json", model)
        atomic_json(args.output / "report.json", report)
        atomic_json(args.output / "split.json", split)
        (args.output / "report.md").write_text(report_markdown(report), encoding="utf-8")
    except (OSError, ValueError, KeyError) as error:
        print(f"Stopped: {error}", file=sys.stderr)
        return 1
    summary = report["summary"]
    print(f"model.json: {report['model']['fingerprints']} fingerprints, {report['model']['sensors']} sensors")
    print(f"test sessions {summary['test_sessions']}, pairs {report['evaluation']['pairs']}, "
          f"error median {_fmt(summary['error_median_m'], 1, ' m')}, "
          f"predictable ratio {_fmt(summary['predictable_ratio'], 3)}")
    print(f"-> {args.output}")
    return 0


USAGE_EXAMPLE = r"""
example (Windows PowerShell, from the repository root):

  # The token is typed at a hidden prompt, so it never reaches the
  # PowerShell history file, and it is removed from the environment afterwards.
  $secure = Read-Host -AsSecureString 'ADMIN_TOKEN'
  $env:ADMIN_TOKEN = [System.Net.NetworkCredential]::new('', $secure).Password
  try {
    python tools/ble_train.py fetch --server http://<server-in-VPN>:8080 --output history_ble/data
  } finally {
    Remove-Item Env:ADMIN_TOKEN
    Remove-Variable secure
  }

  python tools/ble_train.py train --data history_ble/data --output history_ble/out `
    --map campus-route/data/bundle/map.json --model-version team-release-002

WARNING: history_ble/ is ignored by the repository .gitignore (history_*/).
Never commit real collection data (observations.json, scan_windows.json),
split.json (real session IDs) or report files with real data; outside
history_*/ git would not ignore them.
"""


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, epilog=USAGE_EXAMPLE,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)

    fetch = sub.add_parser("fetch", help="download observations and scan windows (ADMIN_TOKEN env)",
                           epilog=USAGE_EXAMPLE, formatter_class=argparse.RawDescriptionHelpFormatter)
    fetch.add_argument("--server", required=True, help="team server base URL, e.g. http://10.0.0.2:8080")
    fetch.add_argument("--output", required=True, type=Path)
    fetch.set_defaults(func=command_fetch)

    train = sub.add_parser("train", help="train model.json and evaluate it from downloaded files",
                           epilog=USAGE_EXAMPLE, formatter_class=argparse.RawDescriptionHelpFormatter)
    train.add_argument("--data", required=True, type=Path, help="folder written by fetch")
    train.add_argument("--map", required=True, type=Path, help="bundle map.json (origin)")
    train.add_argument("--output", required=True, type=Path)
    train.add_argument("--model-version", required=True)
    group = train.add_mutually_exclusive_group()
    group.add_argument("--test-sessions", help="comma-separated test session IDs (overrides the hash split)")
    group.add_argument("--test-sessions-file", type=Path, help="one test session ID per line")
    train.add_argument("--test-fraction", type=float, default=DEFAULT_TEST_FRACTION)
    train.add_argument("--k", type=int, default=3)
    train.add_argument("--missing-rssi", type=float, default=-105)
    train.add_argument("--max-distance-db", type=float, default=12)
    train.set_defaults(func=command_train)

    args = parser.parse_args(argv)
    if args.command == "train":
        if not 0 < args.test_fraction < 1:
            parser.error("--test-fraction must be between 0 and 1")
        if args.k < 1:
            parser.error("--k must be at least 1")
        if not args.model_version.strip():
            parser.error("--model-version must not be empty")
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
