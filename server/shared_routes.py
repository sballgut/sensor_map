"""Validate public route geometry against the installed campus map."""
import json
import math


RADIUS = 6371000


def coordinate(value):
    if not isinstance(value, list) or len(value) != 2:
        raise ValueError("expected [latitude, longitude]")
    if any(type(v) not in (int, float) or not -bound <= v <= bound
           for v, bound in zip(value, (90, 180))):
        raise ValueError("invalid latitude or longitude")
    return value


def distance(a, b):
    lat, lon = map(math.radians, a)
    lat2, lon2 = map(math.radians, b)
    h = math.sin((lat2-lat)/2)**2 + math.cos(lat)*math.cos(lat2)*math.sin((lon2-lon)/2)**2
    return 2 * RADIUS * math.asin(math.sqrt(min(1, h)))


def cross(x, y, u, v):
    return x*v - y*u


def inside(point, edges):
    x, y = point
    odd = False
    for (a, b), (c, d) in edges:
        if min(a,c) <= x <= max(a,c) and min(b,d) <= y <= max(b,d):
            if abs(cross(c-a, d-b, x-a, y-b)) <= 1e-8:
                return True
        if (b > y) != (d > y) and x < a + (y-b)*(c-a)/(d-b):
            odd = not odd
    return odd


def segment_inside(start, end, edges):
    # Split at boundary intersections and test each open interval, including
    # passages through polygon vertices and segments collinear with an edge.
    x, y = start
    dx, dy = end[0]-x, end[1]-y
    if dx == dy == 0:
        return True
    cuts = {0, 1}
    for (a,b), (c,d) in edges:
        ex, ey = c-a, d-b
        denom = cross(dx, dy, ex, ey)
        if denom:
            t = cross(a-x, b-y, ex, ey) / denom
            u = cross(a-x, b-y, dx, dy) / denom
            if 0 < t < 1 and 0 <= u <= 1:
                cuts.add(t)
        elif abs(cross(dx, dy, a-x, b-y)) <= 1e-8:
            for px, py in ((a,b), (c,d)):
                t = (px-x)/dx if abs(dx) >= abs(dy) else (py-y)/dy
                if 0 < t < 1:
                    cuts.add(t)
    ordered = sorted(cuts)
    for left, right in zip(ordered, ordered[1:]):
        mid = (left+right)/2
        if not inside((x+mid*dx, y+mid*dy), edges):
            return False
    return True


class Campus:
    def __init__(self, directory):
        def load(name):
            return json.loads((directory / (name + ".json")).read_text(encoding="utf-8"))
        graph, destinations, campus = load("graph"), load("destinations"), load("map")
        self.version = graph["version"]
        if not self.version or not self.version == destinations["version"] == campus["version"]:
            raise ValueError("inconsistent map versions")
        self.nodes = {n["id"]: coordinate([n["latitude"], n["longitude"]]) for n in graph["nodes"]}
        self.walk = {}
        for edge in graph["edges"]:
            a, b, length = edge["from"], edge["to"], edge["distance"]
            if type(length) not in (int, float) or not math.isfinite(length) or length < 0:
                raise ValueError("invalid edge distance")
            self.walk[a,b] = min(length, self.walk.get((a,b), length))
            if not edge["directed"]:
                self.walk[b,a] = min(length, self.walk.get((b,a), length))
        self.destinations = {d["id"]: d["nodeId"] for d in destinations["destinations"]}
        self.origin = coordinate([campus["origin"]["latitude"], campus["origin"]["longitude"]])
        boundary = [(p["x"], p["y"]) for p in campus["boundary"]]
        if len(boundary) < 3 or any(not math.isfinite(v) for p in boundary for v in p):
            raise ValueError("invalid campus boundary")
        self.edges = list(zip(boundary, boundary[1:] + boundary[:1]))

    def geometry(self, kind, points, destination):
        if not isinstance(points, list) or not 2 <= len(points) <= 5000:
            raise ValueError("2..5000 ordered points required")
        target = self.destinations.get(destination)
        if target not in self.nodes:
            raise ValueError("unknown destination: " + destination)
        if kind == "graph":
            for node in points:
                if not isinstance(node, str) or node not in self.nodes:
                    raise ValueError(f"unknown node: {node}")
            length = 0
            for a,b in zip(points, points[1:]):
                if (a,b) not in self.walk:
                    raise ValueError(f"no walkable edge: {a} -> {b}")
                length += self.walk[a,b]
            if points[-1] != target:
                raise ValueError(f"route must end at {target}")
            return self.nodes[points[0]], self.nodes[target], round(length, 1)
        projected = []
        lat0, lon0 = self.origin
        for point in points:
            lat, lon = coordinate(point)
            xy = (RADIUS * math.cos(math.radians(lat0)) * math.radians(lon-lon0),
                  RADIUS * math.radians(lat-lat0))
            if not inside(xy, self.edges) or (projected and not segment_inside(projected[-1], xy, self.edges)):
                raise ValueError("polyline leaves campus boundary")
            projected.append(xy)
        gap = distance(points[-1], self.nodes[target])
        if gap > 30:
            raise ValueError(f"endpoint is {gap:.2f} m from destination (limit 30 m)")
        length = sum(distance(a,b) for a,b in zip(points, points[1:]))
        return points[0], points[-1], round(length, 1)
