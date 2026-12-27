package com.tomatolive.rider;

import com.tomatolive.common.BusinessException;
import com.tomatolive.common.GeoUtils;
import com.tomatolive.config.AppProperties;
import com.tomatolive.tracking.TrackingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RiderLocationService {

    private static final Logger log = LoggerFactory.getLogger(RiderLocationService.class);

    private final LocationStore locationStore;
    private final RiderRepository riderRepository;
    private final TrackingService trackingService;
    private final AppProperties props;
    private final TransactionTemplate txTemplate;
    // Buffer last DB snapshot timestamp per rider to avoid high-frequency PostgreSQL writes
    private final Map<String, Instant> lastDbSnapshotAt = new ConcurrentHashMap<>();

    public RiderLocationService(LocationStore locationStore,
                                RiderRepository riderRepository,
                                TrackingService trackingService,
                                AppProperties props,
                                PlatformTransactionManager txManager) {
        this.locationStore = locationStore;
        this.riderRepository = riderRepository;
        this.trackingService = trackingService;
        this.props = props;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    public LocationUpdateResult recordPing(String riderId, double lat, double lng, Boolean onlineFlag) {
        if (!GeoUtils.isValidCoord(lat, lng)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_COORDINATES",
                    "Latitude must be in [-90, 90] and longitude in [-180, 180].");
        }
        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND", "Rider not found."));

        boolean online = onlineFlag == null || onlineFlag;
        Instant now = Instant.now();
        locationStore.updateLocation(riderId, lat, lng, online, now);

        // Throttled DB snapshot (once per 60s or on online/offline transition) — zero DB write on every 5s ping!
        Instant lastSnap = lastDbSnapshotAt.get(riderId);
        boolean statusChanged = rider.isOnline() != online;
        boolean snapshotDue = lastSnap == null
                || now.toEpochMilli() - lastSnap.toEpochMilli() >= props.location().snapshotIntervalMs();
        if (statusChanged || snapshotDue) {
            txTemplate.executeWithoutResult(s -> persistSnapshot(riderId, lat, lng, online, now));
            lastDbSnapshotAt.put(riderId, now);
        }

        // Push real-time SSE update to any customer tracking an order carried by this rider
        trackingService.notifyRiderMoved(riderId);

        return new LocationUpdateResult(riderId, lat, lng, online, now);
    }

    private void persistSnapshot(String riderId, double lat, double lng, boolean online, Instant now) {
        riderRepository.findById(riderId).ifPresent(r -> {
            r.updateSnapshot(lat, lng, online, now);
            riderRepository.save(r);
        });
    }

    @Transactional
    public void setRiderOnline(String riderId, boolean online) {
        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "RIDER_NOT_FOUND", "Rider not found."));
        Instant now = Instant.now();
        if (!online) {
            locationStore.setOffline(riderId);
        } else if (rider.getLastLat() != null && rider.getLastLng() != null) {
            locationStore.updateLocation(riderId, rider.getLastLat(), rider.getLastLng(), true, now);
        }
        rider.setOnline(online);
        riderRepository.save(rider);
        lastDbSnapshotAt.put(riderId, now);
    }

    @Scheduled(fixedDelayString = "${app.location.sweep-interval-ms:15000}")
    public void sweepSilentRiders() {
        try {
            Instant cutoff = Instant.now().minusSeconds(props.location().offlineThresholdSeconds());
            int swept = locationStore.sweepOffline(cutoff);
            if (swept > 0) {
                log.info("Marked {} riders offline after {}s without location pings.",
                        swept, props.location().offlineThresholdSeconds());
            }
        } catch (Exception ex) {
            log.debug("Offline rider sweep failed: {}", ex.getMessage());
        }
    }

    public List<LocationStore.RiderLocationPoint> getOnlineRiders() {
        Instant minSeen = Instant.now().minusSeconds(props.location().offlineThresholdSeconds());
        return locationStore.getAllOnline(minSeen);
    }

    public record LocationUpdateResult(String riderId, double lat, double lng, boolean online, Instant recordedAt) {}
}
