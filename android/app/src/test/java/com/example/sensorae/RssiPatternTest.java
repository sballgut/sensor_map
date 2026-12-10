package com.example.sensorae;

import org.junit.Test;
import static org.junit.Assert.*;

public class RssiPatternTest {
    private Observation row(long ms, int rssi) {
        Observation o = new Observation();
        o.sensor_id = "sensor 01";
        o.elapsed_ns = ms * 1_000_000;
        o.rssi = rssi;
        return o;
    }
    @Test public void usesOnlyRecentValuesAndPreservesFractionalMedian() {
        TeamBridge bridge = new TeamBridge();
        bridge.accept(row(1, -110));
        bridge.accept(row(1000, -66));
        bridge.accept(row(10500, -65));
        RssiPattern.Sensor sensor = bridge.patternAt(11000).sensors.get(0);
        assertEquals(2, sensor.count);
        assertEquals(500, sensor.age_ms);
        assertEquals(-65.5, sensor.rssi_median, 0);
        bridge.accept(row(11000, -40));
        assertEquals(-65, bridge.patternAt(11000).sensors.get(0).rssi_median, 0);
        assertTrue(bridge.patternAt(22000).sensors.isEmpty());
    }
}
