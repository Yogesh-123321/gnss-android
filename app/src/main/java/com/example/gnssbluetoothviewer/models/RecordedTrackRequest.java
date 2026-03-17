package com.example.gnssbluetoothviewer.models;
import java.util.List;
import com.google.gson.annotations.SerializedName;
public class RecordedTrackRequest {

    @SerializedName("recordedTrack")
    private List<List<TrackPoint>> recordedTrack;

    public RecordedTrackRequest(List<List<TrackPoint>> recordedTrack) {
        this.recordedTrack = recordedTrack;
    }

    public List<List<TrackPoint>> getRecordedTrack() {
        return recordedTrack;
    }
}