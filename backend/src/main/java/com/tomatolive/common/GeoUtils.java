package com.tomatolive.common;

public final class GeoUtils {

    private static final double EARTH_RADIUS_KM = 6371.0088;

    private GeoUtils() {
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return Math.round(EARTH_RADIUS_KM * c * 1000.0) / 1000.0;
    }

    public static boolean isValidCoord(double lat, double lng) {
        return !Double.isNaN(lat) && !Double.isNaN(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    /**
     * Straight-line Haversine ETA estimate assuming average urban speed.
     * Clearly documented as an estimate, not a live road-routing ETA.
     */
    public static long estimateEtaSeconds(double distanceKm, double avgSpeedKmh) {
        double safeSpeed = Math.max(avgSpeedKmh, 5.0);
        double hours = distanceKm / safeSpeed;
        // Add 60s handling buffer for handoff/traffic
        return Math.max(30L, Math.round(hours * 3600.0) + 60L);
    }
}
