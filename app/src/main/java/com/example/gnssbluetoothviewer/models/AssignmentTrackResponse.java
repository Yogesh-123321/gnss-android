package com.example.gnssbluetoothviewer.models;

import com.google.gson.annotations.SerializedName;
import java.util.List;

public class AssignmentTrackResponse {

    @SerializedName("referenceTrack")
    private List<List<TrackPoint>> referenceTrack;

    @SerializedName("segmentReferenceTracks")
    private List<List<TrackPoint>> segmentReferenceTracks;

    @SerializedName("recordedTrack")
    private List<List<TrackPoint>> recordedTrack;

    @SerializedName("segmentIndex")
    private int segmentIndex;

    @SerializedName("totalSegments")
    private int totalSegments;

    public List<List<TrackPoint>> getReferenceTrack() {
        return referenceTrack;
    }

    public List<List<TrackPoint>> getSegmentReferenceTracks() {
        return segmentReferenceTracks;
    }

    public List<List<TrackPoint>> getRecordedTrack() {
        return recordedTrack;
    }

    public int getSegmentIndex() {
        return segmentIndex;
    }

    public int getTotalSegments() {
        return totalSegments;
    }
}