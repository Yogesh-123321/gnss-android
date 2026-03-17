package com.example.gnssbluetoothviewer.models;

import com.google.gson.annotations.SerializedName;

public class TrackPoint {

    @SerializedName("lat")
    private double lat;

    @SerializedName("lon")
    private double lon;

    public TrackPoint(double lat, double lon) {
        this.lat = lat;
        this.lon = lon;
    }

    public double getLat() {
        return lat;
    }

    public double getLon() {
        return lon;
    }
}