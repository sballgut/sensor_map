package com.example.sensorae;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * RF-49: the collection side asks the location providers for one update per second.
 * The request itself needs a device; this checks the constant and that every request in the engine passes it.
 */
public class LocationIntervalTest {
    @Test public void theIntervalIsOneSecond() {
        assertEquals(1000L, CollectionEngine.LOCATION_INTERVAL_MS);
    }

    @Test public void everyLocationRequestInTheEngineUsesTheNamedInterval() throws Exception {
        // android/ alone runs in android/app; the integrated app compiles the same test and runs in campus-route/app.
        File source = null;
        for (String root : new String[]{"src/main/java", "../../android/app/src/main/java"}) {
            File candidate = new File(root, "com/example/sensorae/CollectionEngine.java");
            if (candidate.isFile()) { source = candidate; break; }
        }
        assertNotNull("CollectionEngine.java not found from " + new File("").getAbsolutePath(), source);
        String text = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
        Matcher request = Pattern.compile("requestLocationUpdates\\(\\s*[^,]+,\\s*([^,]+),").matcher(text);
        int requests = 0;
        while (request.find()) {
            requests++;
            assertEquals("LOCATION_INTERVAL_MS", request.group(1).trim());
        }
        assertTrue("the engine requests location updates", requests > 0);
    }
}
