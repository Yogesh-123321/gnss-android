package com.example.gnssbluetoothviewer;

public class MediaPoint {
    public double latitude;
    public double longitude;
    public String filePath;
    public boolean isVideo;
    public long timestamp;

    public MediaPoint(double latitude, double longitude,
                      String filePath, boolean isVideo, long timestamp) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.filePath = filePath;
        this.isVideo = isVideo;
        this.timestamp = timestamp;
    }
}

