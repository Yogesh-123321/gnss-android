package com.example.gnssbluetoothviewer;

public class GnssStateHolder {

    private static double lat = 0;
    private static double lon = 0;
    private static boolean hasFix = false;

    public static void update(double latitude, double longitude) {
        lat = latitude;
        lon = longitude;
        hasFix = true;
    }

    public static boolean hasFix() {
        return hasFix;
    }

    public static double getLat() {
        return lat;
    }

    public static double getLon() {
        return lon;
    }
}