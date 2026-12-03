package com.example.sensorae;

import com.google.gson.JsonObject;

final class GuidanceRecording {
    static boolean allowsBle(String mode, boolean consent) {
        return !"guidance".equals(mode) || consent;
    }

    final long consentAt;
    private final long startedNs;
    private long lastMs = -1, lastNs = -1;
    private int segment;

    GuidanceRecording(long consentAt, long startedNs) {
        this.consentAt = consentAt;
        this.startedNs = startedNs;
    }

    JsonObject point(String session, String provider, long ms, long ns, double lat, double lon, double accuracy) {
        if (!"gps".equals(provider) || ns < startedNs || ns <= lastNs || ms < consentAt || ms < lastMs
                || !Double.isFinite(lat) || Math.abs(lat)>90 || !Double.isFinite(lon) || Math.abs(lon)>180
                || !Double.isFinite(accuracy) || accuracy < 0 || accuracy > 50) return null;
        if (lastMs >= 0 && (ms-lastMs > 10_000 || ns-lastNs > 10_000_000_000L)) segment++;
        lastMs = ms;
        lastNs = ns;
        JsonObject point = new JsonObject();
        point.addProperty("session_id", session);
        point.addProperty("consent_at_ms", consentAt);
        point.addProperty("utc_ms", ms);
        point.addProperty("elapsed_ns", ns);
        point.addProperty("latitude", lat);
        point.addProperty("longitude", lon);
        point.addProperty("uncertainty_m", accuracy);
        point.addProperty("source", "gps");
        point.addProperty("status", accuracy <= 30 ? "valid" : "uncertain");
        point.addProperty("segment", segment);
        return point;
    }
}
