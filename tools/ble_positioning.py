"""BLE KNN positioning core shared by the PC training/evaluation tools.

Rules follow B_TASK.md section 2.2-2.4 and must match the phone estimator:
the shared fixture ``tools/fixtures/knn_cases.synthetic.json`` is read by both.
Standard library only (Python 3.10+). The model input is sensor IDs and RSSI
only; GPS coordinates are never used as model input.
"""

from __future__ import annotations

from dataclasses import dataclass, field
import math
import re
from typing import Any, Iterable, Mapping, Sequence

EARTH_RADIUS_M = 6_371_000.0
WINDOW_MS = 10_000
MIN_UNCERTAINTY_M = 10.0
MAX_VALID_UNCERTAINTY_M = 50.0
# Usable RSSI range, the same as server/knn/train.py (``-104 <= rssi <= 0``), which makes
# the published model. Packets outside it are dropped before the pattern is built (phone:
# positioning/RssiFilter.kt). The shared fixture declares the same range (``rssi_range``).
RSSI_MIN = -104
RSSI_MAX = 0

# Same patterns and aliases as android/.../SensorIdentity.java. Java's \s, \d
# and CASE_INSENSITIVE (without UNICODE_CASE) are ASCII-only, hence re.ASCII.
_LAB = re.compile(r"sensor\s*#?\s*(\d{1,2})", re.IGNORECASE | re.ASCII)
_OPEN = re.compile(r"opensrc([1-5])", re.IGNORECASE | re.ASCII)
_ALIASES = (7, 15, 31, 32, 33)
# Java String.trim() strips every char <= U+0020 from both ends.
_JAVA_TRIM = "".join(chr(code) for code in range(33))


def normalize_sensor_id(name: str | None) -> str | None:
    """Canonical ``sensor NN`` ID, or None when the name is not a known sensor."""
    if name is None:
        return None
    value = name.strip(_JAVA_TRIM)
    alias = _OPEN.fullmatch(value)
    if alias:
        return _canonical(_ALIASES[int(alias.group(1)) - 1])
    lab = _LAB.fullmatch(value)
    if not lab:
        return None
    number = int(lab.group(1))
    return _canonical(number) if 1 <= number <= 34 else None


def _canonical(number: int) -> str:
    return f"sensor {number:02d}"


def elapsed_ms(elapsed_ns: int) -> int:
    """Java ``long`` division by 1_000_000 (truncates toward zero)."""
    quotient = abs(elapsed_ns) // 1_000_000
    return quotient if elapsed_ns >= 0 else -quotient


def usable_rssi(rssi: Any) -> bool:
    """True when a packet RSSI is inside [RSSI_MIN, RSSI_MAX] (both ends included)."""
    return not isinstance(rssi, bool) and isinstance(rssi, (int, float)) and RSSI_MIN <= rssi <= RSSI_MAX


def keep_usable_rssi(observations: Iterable[Mapping[str, Any]]) -> list[Mapping[str, Any]]:
    """The step before build_pattern: drop packets whose RSSI is outside the usable range.

    A sensor heard only below RSSI_MIN is then absent from the pattern (unreceived), as in
    the model built by server/knn/train.py.
    """
    return [row for row in observations if usable_rssi(row.get("rssi"))]


def median(values: Sequence[float]) -> float:
    """Middle value; mean of the two middle values for an even count. No rounding."""
    if not values:
        raise ValueError("median of empty sequence")
    ordered = sorted(values)
    count = len(ordered)
    return (ordered[(count - 1) // 2] + ordered[count // 2]) / 2.0


def build_pattern(observations: Iterable[Mapping[str, Any]], end_ms: int,
                  window_ms: int = WINDOW_MS) -> dict[str, Any]:
    """RSSI pattern with the same meaning as RssiPattern.java (aa548b5).

    Window is ``end_ms - window_ms <= elapsed_ms <= end_ms`` (both ends
    included). Unknown sensor names are dropped; sensors without packets are
    omitted. Sensors are sorted by canonical ID.
    """
    groups: dict[str, list[tuple[int, int]]] = {}
    for row in observations:
        sensor = normalize_sensor_id(row.get("sensor_id"))
        at = elapsed_ms(int(row["elapsed_ns"]))
        age = end_ms - at
        if sensor is not None and 0 <= age <= window_ms:
            groups.setdefault(sensor, []).append((int(row["rssi"]), at))
    sensors = []
    for sensor in sorted(groups):
        rows = groups[sensor]
        sensors.append({
            "sensor_id": sensor,
            "rssi_median": median([rssi for rssi, _ in rows]),
            "count": len(rows),
            "age_ms": end_ms - max(at for _, at in rows),
        })
    return {"window_end_ms": end_ms, "sensors": sensors}


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    dphi = phi2 - phi1
    dlambda = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlambda / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(min(1.0, math.sqrt(a)))


@dataclass(frozen=True)
class Origin:
    latitude: float
    longitude: float

    @classmethod
    def from_dict(cls, value: Mapping[str, Any]) -> "Origin":
        return cls(float(value["latitude"]), float(value["longitude"]))


def to_local(latitude: float, longitude: float, origin: Origin) -> tuple[float, float]:
    """Local metres: x east, y north. R = 6,371,000 m."""
    phi0 = math.radians(origin.latitude)
    x = EARTH_RADIUS_M * math.cos(phi0) * math.radians(longitude - origin.longitude)
    y = EARTH_RADIUS_M * math.radians(latitude - origin.latitude)
    return x, y


def from_local(x: float, y: float, origin: Origin) -> tuple[float, float]:
    phi0 = math.radians(origin.latitude)
    latitude = origin.latitude + math.degrees(y / EARTH_RADIUS_M)
    longitude = origin.longitude + math.degrees(x / (EARTH_RADIUS_M * math.cos(phi0)))
    return latitude, longitude


@dataclass(frozen=True)
class Fingerprint:
    latitude: float
    longitude: float
    rssi: tuple[float, ...]


@dataclass(frozen=True)
class KnnModel:
    model_version: str | None
    k: int
    missing_rssi: float
    max_distance_db: float
    sensor_order: tuple[str, ...]
    fingerprints: tuple[Fingerprint, ...]

    @classmethod
    def from_dict(cls, value: Mapping[str, Any]) -> "KnnModel":
        if value.get("type") != "knn":
            raise ValueError("type must be knn")
        k = value.get("k")
        if isinstance(k, bool) or not isinstance(k, (int, float)) or k < 1 or k != int(k):
            raise ValueError("k must be an integer of at least 1")
        order = value.get("sensor_order")
        if not isinstance(order, list) or not all(isinstance(s, str) for s in order):
            raise ValueError("sensor_order must be a list of strings")
        rows = value.get("fingerprints")
        if not isinstance(rows, list):
            raise ValueError("fingerprints must be a list")
        fingerprints = []
        for index, row in enumerate(rows):
            rssi = row.get("rssi") if isinstance(row, Mapping) else None
            if not isinstance(rssi, list) or len(rssi) != len(order):
                raise ValueError(f"fingerprint at index {index} rssi length differs from sensor_order")
            fingerprints.append(Fingerprint(_number(row, "lat"), _number(row, "lon"),
                                            tuple(float(v) for v in rssi)))
        return cls(
            model_version=value.get("model_version"),
            k=int(k),
            missing_rssi=_number(value, "missing_rssi"),
            max_distance_db=_number(value, "max_distance_db"),
            sensor_order=tuple(order),
            fingerprints=tuple(fingerprints),
        )


def _number(value: Mapping[str, Any], key: str) -> float:
    item = value.get(key)
    if isinstance(item, bool) or not isinstance(item, (int, float)):
        raise ValueError(f"{key} must be a number")
    return float(item)


@dataclass(frozen=True)
class Estimate:
    status: str  # valid / uncertain / unknown
    latitude: float | None
    longitude: float | None
    uncertainty_m: float | None
    model_version: str | None
    received_count: int
    ignored_sensor_count: int
    distances_db: tuple[float | None, ...] = field(default=())
    neighbors: tuple[int, ...] = field(default=())


def estimate(model: KnnModel | None, pattern: Mapping[str, Any], origin: Origin) -> Estimate | None:
    """Apply the KNN rules of B_TASK.md section 2.4.

    Returns None ("no model") when there is no model or it has no fingerprints.
    An input sensor counts as received when it is in the pattern (whatever its
    value); a fingerprint sensor counts as unreceived when its value equals
    ``missing_rssi``. ``distances_db`` has None for fingerprints with no
    compared sensor.
    """
    if model is None or not model.fingerprints:
        return None
    readings: dict[str, float] = {}
    for sensor in pattern.get("sensors", []):
        readings[sensor["sensor_id"]] = float(sensor["rssi_median"])
    order = model.sensor_order
    received = [sensor in readings for sensor in order]
    vector = [readings[sensor] if seen else model.missing_rssi for sensor, seen in zip(order, received)]
    received_count = sum(received)
    ignored = sum(1 for sensor in readings if sensor not in order)

    def unknown(distances: tuple[float | None, ...] = ()) -> Estimate:
        return Estimate("unknown", None, None, None, model.model_version, received_count, ignored, distances)

    if received_count == 0:
        return unknown()

    distances: list[float | None] = []
    for fingerprint in model.fingerprints:
        total = 0.0
        compared = 0
        for index, value in enumerate(fingerprint.rssi):
            if received[index] or value != model.missing_rssi:
                diff = vector[index] - value
                total += diff * diff
                compared += 1
        distances.append(math.sqrt(total / compared) if compared else None)

    candidates = [(d, i) for i, d in enumerate(distances) if d is not None and d <= model.max_distance_db]
    candidates.sort()  # by distance, then fingerprint index
    chosen = candidates[:model.k]
    if not chosen:
        return unknown(tuple(distances))

    weight_sum = sx = sy = 0.0
    for distance, index in chosen:
        fingerprint = model.fingerprints[index]
        x, y = to_local(fingerprint.latitude, fingerprint.longitude, origin)
        weight = 1.0 / (distance + 1.0)
        weight_sum += weight
        sx += weight * x
        sy += weight * y
    latitude, longitude = from_local(sx / weight_sum, sy / weight_sum, origin)
    spread = max(haversine_m(latitude, longitude, model.fingerprints[i].latitude,
                             model.fingerprints[i].longitude) for _, i in chosen)
    uncertainty = max(spread, MIN_UNCERTAINTY_M)
    status = "uncertain" if received_count == 1 or uncertainty > MAX_VALID_UNCERTAINTY_M else "valid"
    return Estimate(status, latitude, longitude, uncertainty, model.model_version, received_count,
                    ignored, tuple(distances), tuple(i for _, i in chosen))
