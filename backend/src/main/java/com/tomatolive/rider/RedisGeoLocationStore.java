package com.tomatolive.rider;

import com.tomatolive.common.GeoUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Primary high-throughput location store backed by Redis GEO + Sorted Set heartbeat index.
 * Avoids hitting PostgreSQL on every 5-second rider GPS ping.
 */
@Component
@ConditionalOnProperty(name = "app.location.store-mode", havingValue = "redis", matchIfMissing = true)
public class RedisGeoLocationStore implements LocationStore {

    private static final Logger log = LoggerFactory.getLogger(RedisGeoLocationStore.class);
    static final String GEO_KEY = "tomato:riders:geo";
    static final String LAST_SEEN_KEY = "tomato:riders:last_seen";
    static final String META_PREFIX = "tomato:rider:meta:";

    private final StringRedisTemplate redis;

    public RedisGeoLocationStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void updateLocation(String riderId, double lat, double lng, boolean online, Instant timestamp) {
        String metaKey = META_PREFIX + riderId;
        long epochMs = timestamp.toEpochMilli();
        if (!online) {
            setOffline(riderId);
            redis.opsForHash().putAll(metaKey, Map.of(
                    "lat", String.valueOf(lat),
                    "lng", String.valueOf(lng),
                    "online", "false",
                    "ts", String.valueOf(epochMs)
            ));
            return;
        }
        // Geo Point takes (longitude, latitude)
        redis.opsForGeo().add(GEO_KEY, new Point(lng, lat), riderId);
        redis.opsForZSet().add(LAST_SEEN_KEY, riderId, epochMs);
        redis.opsForHash().putAll(metaKey, Map.of(
                "lat", String.valueOf(lat),
                "lng", String.valueOf(lng),
                "online", "true",
                "ts", String.valueOf(epochMs)
        ));
    }

    @Override
    public void setOffline(String riderId) {
        redis.opsForGeo().remove(GEO_KEY, riderId);
        redis.opsForZSet().remove(LAST_SEEN_KEY, riderId);
        redis.opsForHash().put(META_PREFIX + riderId, "online", "false");
    }

    @Override
    public Optional<RiderLocationPoint> getLocation(String riderId) {
        Map<Object, Object> entries = redis.opsForHash().entries(META_PREFIX + riderId);
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        try {
            double lat = Double.parseDouble(String.valueOf(entries.get("lat")));
            double lng = Double.parseDouble(String.valueOf(entries.get("lng")));
            boolean online = Boolean.parseBoolean(String.valueOf(entries.get("online")));
            long ts = Long.parseLong(String.valueOf(entries.get("ts")));
            return Optional.of(new RiderLocationPoint(riderId, lat, lng, online, Instant.ofEpochMilli(ts)));
        } catch (RuntimeException ex) {
            log.debug("Failed to parse rider meta for {}: {}", riderId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<NearbyRider> findNearestOnline(double lat, double lng, double radiusKm, int limit, Instant minLastSeen) {
        Circle circle = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                .newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(Math.max(limit * 2, 20));
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().radius(GEO_KEY, circle, args);
        if (results == null || results.getContent().isEmpty()) {
            return List.of();
        }

        List<NearbyRider> eligible = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : results.getContent()) {
            String riderId = r.getContent().getName();
            Optional<RiderLocationPoint> pointOpt = getLocation(riderId);
            if (pointOpt.isEmpty()) {
                continue;
            }
            RiderLocationPoint p = pointOpt.get();
            if (!p.online() || p.lastSeenAt() == null || p.lastSeenAt().isBefore(minLastSeen)) {
                continue;
            }
            double distKm = r.getDistance() != null
                    ? Math.round(r.getDistance().getValue() * 1000.0) / 1000.0
                    : GeoUtils.haversineKm(lat, lng, p.lat(), p.lng());
            eligible.add(new NearbyRider(riderId, p.lat(), p.lng(), distKm, p.lastSeenAt()));
            if (eligible.size() >= limit) {
                break;
            }
        }
        eligible.sort(Comparator.comparingDouble(NearbyRider::distanceKm));
        return eligible;
    }

    @Override
    public List<RiderLocationPoint> getAllOnline(Instant minLastSeen) {
        Set<String> ids = redis.opsForZSet().rangeByScore(LAST_SEEN_KEY, minLastSeen.toEpochMilli(), Double.POSITIVE_INFINITY);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<RiderLocationPoint> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            getLocation(id).filter(p -> p.online() && !p.lastSeenAt().isBefore(minLastSeen)).ifPresent(out::add);
        }
        return out;
    }

    @Override
    public int countOnline(Instant minLastSeen) {
        Long count = redis.opsForZSet().count(LAST_SEEN_KEY, minLastSeen.toEpochMilli(), Double.POSITIVE_INFINITY);
        return count == null ? 0 : count.intValue();
    }

    @Override
    public int sweepOffline(Instant cutoff) {
        Set<String> stale = redis.opsForZSet().rangeByScore(LAST_SEEN_KEY, Double.NEGATIVE_INFINITY, cutoff.toEpochMilli() - 1);
        if (stale == null || stale.isEmpty()) {
            return 0;
        }
        for (String riderId : stale) {
            setOffline(riderId);
        }
        return stale.size();
    }
}
