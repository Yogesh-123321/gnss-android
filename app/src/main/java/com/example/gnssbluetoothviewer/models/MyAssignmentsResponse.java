package com.example.gnssbluetoothviewer.models;

import java.util.List;

public class MyAssignmentsResponse {

    public Stats stats;
    public List<Assignment> assignments;

    public static class Stats {
        public int assigned;
        public int pending;
        public int completed;
        public int in_progress;
    }
}
