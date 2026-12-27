package com.tomatolive.rider;

import com.tomatolive.common.GeoUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory spatial store used ONLY when app.location.store-mode=memory (e.g. unit/CI tests without Redis).
 * Production and Docker Compose run RedisGeoLocationStore backed by Redis GEO.
 */
@Component
@ConditionalOnProperty(name = "app.location.store-mode", havingValue = "memory")
public class InMemoryGeoLocationStore implements LocationStore {

    private final Map<String, RiderLocationPoint> points = new ConcurrentHashMap<>();

    @Override
    public void updateLocation(String riderId, double lat, double lng, boolean online, Instant timestamp) {
        points.put(riderId, new RiderLocationPoint(riderId, lat, lng, online, timestamp));
    }

    @Override
    public void setOffline(String riderId) {
        points.computeIfPresent(riderId, (id, p) -> new RiderLocationPoint(id, p.lat(), p.lng(), false, p.lastSeenAt()));
    }

    @Override
    public Optional<RiderLocationPoint> getLocation(String riderId) {
        return Optional.ofNullable(points.get(riderId));
    }

    @Override
    public List<NearbyRider> findNearestOnline(double lat, double lng, double radiusKm, int limit, Instant minLastSeen) {
        return points.values().stream()
                .filter(p -> p.online() && p.lastSeenAt() != null && !p.lastSeenAt().isBefore(minLastSeen))
                .map(p -> new NearbyRider(p.riderId(), p.lat(), p.lng(),
                        GeoUtils.haversineKm(lat, lng, p.lat(), p.lng()), p.lastSeenAt()))
                .filter(nr -> nr.distanceKm() <= radiusKm)
                .sorted(Comparator.comparingDouble(NearbyRider::distanceKm))
                .limit(limit)
                .toList();
    }

    @Override
    public List<RiderLocationPoint> getAllOnline(Instant minLastSeen) {
        return points.values().stream()
                .filter(p -> p.online() && p.lastSeenAt() != null && !p.lastSeenAt().isBefore(minLastSeen))
                .toList();
    }

    @Override
    public int countOnline(Instant minLastSeen) {
        return (int) points.values().stream()
                .filter(p -> p.online() && p.lastSeenAt() != null && !p.lastSeenAt().isBefore(minLastSeen))
                .count();
    }

    @Override
    public int sweepOffline(Instant cutoff) {
        int swept = 0;
        for (Map.Entry<String, RiderLocationPoint> e : points.entrySet()) {
            RiderLocationPoint p = e.getValue();
            if (p.online() && p.lastSeenAt() != null && p.lastSeenAt().isBefore(cutoff)) {
                points.put(e.getKey(), new RiderLocationPoint(e.getKey(), p.lat(), p.lng(), false, p.lastSeenAt()));
                swept++;
            }
        }
        return swept;
    }

    public void clear() {
        points.clear();
    }
}
