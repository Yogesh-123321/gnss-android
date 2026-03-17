package com.example.gnssbluetoothviewer;

import java.io.File;

public class GalleryItem {

    public File mediaFile;
    public boolean isVideo;
    public double latitude;
    public double longitude;
    public long timestamp;

    public GalleryItem(File mediaFile,
                       boolean isVideo,
                       double latitude,
                       double longitude,
                       long timestamp) {

        this.mediaFile = mediaFile;
        this.isVideo = isVideo;
        this.latitude = latitude;
        this.longitude = longitude;
        this.timestamp = timestamp;
    }
}
