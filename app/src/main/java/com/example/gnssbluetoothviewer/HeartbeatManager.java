package com.example.gnssbluetoothviewer;

import android.content.Context;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.example.gnssbluetoothviewer.network.ApiClient;
import com.example.gnssbluetoothviewer.network.AuthService;
import com.google.android.gms.location.*;

import java.util.HashMap;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class HeartbeatManager {

    private static final String TAG = "HEARTBEAT";
    private static final long INTERVAL = 10000; // 10 seconds

    private static Handler handler = new Handler(Looper.getMainLooper());
    private static Runnable runnable;
    private static boolean running = false;

    private static String sessionToken;

    // Phone location (Fused)
    private static double phoneLat = 0;
    private static double phoneLon = 0;
    private static boolean phoneHasFix = false;

    private static FusedLocationProviderClient fusedClient;
    private static LocationCallback locationCallback;

    /* ================= START ================= */

    public static void start(Context context, String token) {

        if (running) return;

        sessionToken = token;
        running = true;

        fusedClient = LocationServices.getFusedLocationProviderClient(context);

        LocationRequest locationRequest =
                new LocationRequest.Builder(
                        Priority.PRIORITY_HIGH_ACCURACY,
                        3000
                )
                        .setMinUpdateIntervalMillis(2000)
                        .build();

        locationCallback = new LocationCallback() {
            @Override
            public void onLocationResult(LocationResult result) {
                if (result == null) return;

                Location location = result.getLastLocation();
                if (location != null) {
                    phoneLat = location.getLatitude();
                    phoneLon = location.getLongitude();
                    phoneHasFix = true;

                    Log.d(TAG, "FUSED updated: " + phoneLat + ", " + phoneLon);
                }
            }
        };

        try {
            fusedClient.requestLocationUpdates(
                    locationRequest,
                    locationCallback,
                    Looper.getMainLooper()
            );
        } catch (SecurityException e) {
            Log.e(TAG, "Location permission missing");
        }

        runnable = new Runnable() {
            @Override
            public void run() {

                if (!running) return;

                double lat = 0;
                double lon = 0;
                boolean hasLocation = false;

                // 🔵 1️⃣ Prefer external GNSS device
                if (GnssStateHolder.hasFix()) {
                    lat = GnssStateHolder.getLat();
                    lon = GnssStateHolder.getLon();
                    hasLocation = true;
                    Log.d(TAG, "Using GNSS device location");
                }

                // 🟢 2️⃣ Fallback to fused phone location
                else if (phoneHasFix) {
                    lat = phoneLat;
                    lon = phoneLon;
                    hasLocation = true;
                    Log.d(TAG, "Using FUSED phone location");
                }

                if (hasLocation) {
                    sendLocation(lat, lon);
                } else {
                    Log.d(TAG, "No valid location available");
                }

                handler.postDelayed(this, INTERVAL);
            }
        };

        handler.post(runnable);
        Log.d(TAG, "Heartbeat started");
    }

    /* ================= STOP ================= */

    public static void stop() {

        running = false;

        if (runnable != null) {
            handler.removeCallbacks(runnable);
        }

        if (fusedClient != null && locationCallback != null) {
            fusedClient.removeLocationUpdates(locationCallback);
        }

        phoneHasFix = false;

        Log.d(TAG, "Heartbeat stopped");
    }

    /* ================= SEND LOCATION ================= */

    private static void sendLocation(double lat, double lon) {

        AuthService service =
                ApiClient.getClient().create(AuthService.class);

        Map<String, Double> body = new HashMap<>();
        body.put("lat", lat);
        body.put("lng", lon);

        service.updateLocation(
                "Bearer " + sessionToken,
                body
        ).enqueue(new Callback<Void>() {

            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {

                if (response.isSuccessful()) {
                    Log.d(TAG, "Location sent: " + lat + ", " + lon);
                } else {
                    Log.e(TAG, "Server rejected location: " + response.code());
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                Log.e(TAG, "Location send failed: " + t.getMessage());
            }
        });
    }
}