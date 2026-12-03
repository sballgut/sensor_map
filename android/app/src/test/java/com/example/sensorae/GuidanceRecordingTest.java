package com.example.sensorae;

import com.google.gson.JsonObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class GuidanceRecordingTest {
    @Test public void bleRequiresConsentOnlyDuringGuidance() {
        assertFalse(GuidanceRecording.allowsBle("guidance",false));
        assertTrue(GuidanceRecording.allowsBle("guidance",true));
        assertTrue(GuidanceRecording.allowsBle("collection",false));
        assertTrue(GuidanceRecording.allowsBle("evaluation",false));
    }

    @Test public void onlyNewGpsFixesBecomeOrderedSegments() {
        GuidanceRecording recording=new GuidanceRecording(1000,100);
        assertNull(recording.point("s","network",2000,101,36,127,3));
        assertNull(recording.point("s","gps",999,101,36,127,3));
        assertNull(recording.point("s","gps",2000,99,36,127,3));
        assertNull(recording.point("s","gps",2000,101,36,127,51));
        JsonObject first=recording.point("s","gps",2000,101,36,127,30);
        assertEquals("valid",first.get("status").getAsString());
        assertEquals(1000,first.get("consent_at_ms").getAsLong());
        assertEquals(0,first.get("segment").getAsInt());
        assertNull(recording.point("s","gps",2000,101,36,127,30));
        JsonObject second=recording.point("s","gps",12000,10_000_000_101L,36,127,50);
        assertEquals(0,second.get("segment").getAsInt());
        assertEquals("uncertain",second.get("status").getAsString());
        assertEquals(1,recording.point("s","gps",22001,20_001_000_101L,36,127,10).get("segment").getAsInt());
    }
}
