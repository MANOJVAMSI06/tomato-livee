package com.tomatolive.rider;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LocationStore {

    void updateLocation(String riderId, double lat, double lng, boolean online, Instant timestamp);

    void setOffline(String riderId);

    Optional<RiderLocationPoint> getLocation(String riderId);

    List<NearbyRider> findNearestOnline(double lat, double lng, double radiusKm, int limit, Instant minLastSeen);

    List<RiderLocationPoint> getAllOnline(Instant minLastSeen);

    int countOnline(Instant minLastSeen);

    int sweepOffline(Instant cutoff);

    record RiderLocationPoint(String riderId, double lat, double lng, boolean online, Instant lastSeenAt) {
        public boolean isOnlineAt(Instant now, long offlineThresholdSeconds) {
            return online && lastSeenAt != null && !lastSeenAt.isBefore(now.minusSeconds(offlineThresholdSeconds));
        }
    }

    record NearbyRider(String riderId, double lat, double lng, double distanceKm, Instant lastSeenAt) {}
}
