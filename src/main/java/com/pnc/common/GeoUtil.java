package com.pnc.common;

public final class GeoUtil {

    private static final double EARTH_RADIUS_M = 6_371_000d;

    private GeoUtil() {
    }

    /** 두 좌표 사이의 거리(m) - 하버사인 공식 */
    public static double distanceMeters(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return EARTH_RADIUS_M * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** 반경(m)에 해당하는 위도 차이 */
    public static double latDelta(double radiusMeters) {
        return radiusMeters / 111_320d;
    }

    /** 반경(m)에 해당하는 경도 차이 (위도 보정) */
    public static double lngDelta(double lat, double radiusMeters) {
        double cos = Math.cos(Math.toRadians(lat));
        if (cos < 0.01) cos = 0.01;
        return radiusMeters / (111_320d * cos);
    }
}
