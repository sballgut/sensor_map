package com.example.sensorae;

import java.util.*;

/** Window measured on the Android elapsed-realtime clock, in milliseconds. */
public final class RssiPattern {
    public final long window_end_ms;
    public final List<Sensor> sensors;
    public static final class Sensor {
        public final String sensor_id;
        public final int count;
        public final double rssi_median;
        public final long age_ms;
        private Sensor(String id, List<Observation> rows, long end) {
            rows.sort(Comparator.comparingInt(row -> row.rssi));
            sensor_id = id;
            count = rows.size();
            rssi_median = (rows.get((count-1)/2).rssi + rows.get(count/2).rssi) / 2.0;
            age_ms = end - rows.stream().mapToLong(row -> row.elapsed_ns / 1_000_000L).max().getAsLong();
        }
    }
    private RssiPattern(long end, List<Sensor> values) {
        window_end_ms = end;
        sensors = Collections.unmodifiableList(values);
    }
    public static RssiPattern from(List<Observation> observations, long endMs) {
        Map<String,List<Observation>> groups = new TreeMap<>();
        for (Observation row : observations) {
            long age = endMs - row.elapsed_ns / 1_000_000L;
            String id = SensorIdentity.normalize(row.sensor_id);
            if (id != null && age >= 0 && age <= 10_000)
                groups.computeIfAbsent(id, key -> new ArrayList<>()).add(row);
        }
        List<Sensor> values = new ArrayList<>();
        groups.forEach((id, rows) -> values.add(new Sensor(id, rows, endMs)));
        return new RssiPattern(endMs, values);
    }
}
