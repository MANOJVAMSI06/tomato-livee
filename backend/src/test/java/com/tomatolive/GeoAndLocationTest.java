package com.tomatolive;

import com.tomatolive.common.GeoUtils;
import com.tomatolive.rider.InMemoryGeoLocationStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class GeoAndLocationTest {

    @Test
    void haversineAndEtaAreSensible() {
        // ~1.1 km between nearby HITEC City coordinates
        double km = GeoUtils.haversineKm(17.4483, 78.3915, 17.4583, 78.3915);
        assertTrue(km > 1.0 && km < 1.25, "Expected ~1.11 km, got " + km);
        long etaSec = GeoUtils.estimateEtaSeconds(km, 24.0);
        assertTrue(etaSec >= 180 && etaSec <= 300, "Expected sensible ETA in seconds, got " + etaSec);
    }

    @Test
    void offlineDetectionExcludesSilentRidersAfter60Seconds() {
        InMemoryGeoLocationStore store = new InMemoryGeoLocationStore();
        Instant now = Instant.now();

        store.updateLocation("near-silent", 17.4484, 78.3916, true, now.minusSeconds(65));
        store.updateLocation("mid-active", 17.4510, 78.3930, true, now.minusSeconds(10));
        store.updateLocation("far-active", 17.4700, 78.4100, true, now.minusSeconds(5));
        store.updateLocation("offline-flag", 17.4483, 78.3915, false, now);

        Instant cutoff = now.minusSeconds(60);
        var nearest = store.findNearestOnline(17.4483, 78.3915, 10.0, 5, cutoff);

        assertEquals(2, nearest.size());
        assertEquals("mid-active", nearest.get(0).riderId());
        assertEquals("far-active", nearest.get(1).riderId());

        int swept = store.sweepOffline(cutoff);
        assertEquals(1, swept);
        assertFalse(store.getLocation("near-silent").orElseThrow().online());
    }
}
