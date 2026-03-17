package com.example.gnssbluetoothviewer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import android.content.Intent;

import android.location.Location;
import android.location.LocationManager;

import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import org.json.JSONObject;
import org.osmdroid.util.GeoPoint;

import java.io.InputStream;
import java.io.OutputStream;

import java.net.HttpURLConnection;
import java.net.URL;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.net.Socket;

public class GnssMockService extends Service {

    private FusedLocationProviderClient fusedClient;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static final String CHANNEL_ID = "GNSS_MOCK_CHANNEL";

    private double currentLat = 0;
    private double currentLon = 0;
    private long currentTime = 0;

    private BluetoothSocket bluetoothSocket;
    private InputStream inputStream;

    private volatile boolean isReading = false;

    // ⭐ track connected device
    private String connectedDeviceName = null;

    public static final String ACTION_STOP_GNSS = "ACTION_STOP_GNSS";

    public static final String ACTION_GNSS_CONNECTION = "GNSS_CONNECTION_STATUS";
    public static final String STATUS_CONNECTED = "CONNECTED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_DISCONNECTED = "DISCONNECTED";

    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private OutputStream bluetoothOutputStream;

    private Socket ntripSocket;
    private OutputStream ntripOut;
    private InputStream ntripIn;

    private volatile boolean isNtripRunning = false;
    @Override
    public void onCreate() {
        super.onCreate();

        createChannel();

        Notification notification =
                new NotificationCompat.Builder(this, CHANNEL_ID)
                        .setContentTitle("Techno GNSS Survey ON")
                        .setContentText("External GNSS active")
                        .setSmallIcon(R.mipmap.ic_gnss)
                        .setOngoing(true)
                        .build();

        startForeground(101, notification);

        fusedClient = LocationServices.getFusedLocationProviderClient(this);

        try {
            fusedClient.setMockMode(true);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void sendConnectionStatus(String status) {
        Intent i = new Intent(ACTION_GNSS_CONNECTION);
        i.putExtra("status", status);
        sendBroadcast(i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent != null && ACTION_STOP_GNSS.equals(intent.getAction())) {
            stopGnssService();
            return START_NOT_STICKY;
        }

        if (intent != null && intent.hasExtra("device")) {
            BluetoothDevice device =
                    intent.getParcelableExtra("device");

            startBluetooth(device);
        }

        handler.removeCallbacks(mockRunnable);
        handler.post(mockRunnable);

        return START_STICKY;
    }

    private void stopGnssService() {

        // ⭐ notify backend device disconnected
        if (connectedDeviceName != null) {
            disconnectDeviceFromServer(connectedDeviceName);
            connectedDeviceName = null;
        }

        handler.removeCallbacksAndMessages(null);

        try {
            if (inputStream != null) {
                inputStream.close();
                inputStream = null;
            }
        } catch (Exception ignored) {}

        try {
            if (bluetoothSocket != null) {
                bluetoothSocket.close();
                bluetoothSocket = null;
            }
        } catch (Exception ignored) {}

        try {
            fusedClient.setMockMode(false);
        } catch (Exception ignored) {}

        try {
            LocationManager lm =
                    (LocationManager) getSystemService(LOCATION_SERVICE);

            lm.removeTestProvider(LocationManager.GPS_PROVIDER);

        } catch (Exception ignored) {}

        stopForeground(true);
        stopSelf();
    }

    private void startBluetooth(BluetoothDevice device) {

        new Thread(() -> {

            try {

                stopCurrentConnection();

                BluetoothAdapter
                        .getDefaultAdapter()
                        .cancelDiscovery();

                bluetoothSocket =
                        device.createRfcommSocketToServiceRecord(SPP_UUID);

                bluetoothSocket.connect();

                inputStream = bluetoothSocket.getInputStream();

                isReading = true;

                // ⭐ remember device name
                connectedDeviceName = device.getName();

                // ⭐ register device
                registerDeviceToServer(connectedDeviceName);

                sendConnectionStatus(STATUS_CONNECTED);

                readLoop();

            } catch (Exception e) {

                e.printStackTrace();

                sendConnectionStatus(STATUS_FAILED);

                stopCurrentConnection();
            }

        }).start();
    }

    private void stopCurrentConnection() {

        isReading = false;

        try {
            if (inputStream != null) {
                inputStream.close();
                inputStream = null;
            }
        } catch (Exception ignored) {}

        try {
            if (bluetoothSocket != null) {
                bluetoothSocket.close();
                bluetoothSocket = null;
            }
        } catch (Exception ignored) {}
    }

    private void readLoop() {

        byte[] buf = new byte[1024];
        StringBuilder sb = new StringBuilder();

        try {

            while (isReading) {

                int n = inputStream.read(buf);

                if (n == -1) {
                    throw new Exception("Stream closed");
                }

                sb.append(new String(buf, 0, n));

                int i;

                while ((i = sb.indexOf("\n")) != -1) {

                    String line = sb.substring(0, i).trim();
                    sb.delete(0, i + 1);

                    if (line.startsWith("$GNRMC")) {
                        parseRMC(line);
                    }
                }
            }

        } catch (Exception e) {

            if (isReading) {

                sendConnectionStatus(STATUS_DISCONNECTED);

                // ⭐ backend disconnect
                if (connectedDeviceName != null) {
                    disconnectDeviceFromServer(connectedDeviceName);
                    connectedDeviceName = null;
                }
            }

        } finally {

            stopCurrentConnection();
        }
    }

    private void parseRMC(String rmc) {

        String[] f = rmc.split(",");

        if (f.length < 10) return;

        double lat = convert(f[3], f[4]);
        double lon = convert(f[5], f[6]);

        boolean valid =
                "A".equals(f[2]) &&
                        lat != 0.0 &&
                        lon != 0.0;

        if (valid) {

            currentLat = lat;
            currentLon = lon;
            currentTime =
                    parseGnssDateTime(f[1], f[9]);

            Intent update =
                    new Intent("GNSS_UPDATE_UI");

            update.putExtra("lat", currentLat);
            update.putExtra("lon", currentLon);
            update.putExtra("time", currentTime);

            sendBroadcast(update);
        }
    }

    private long parseGnssDateTime(String t, String d) {

        try {

            int h = Integer.parseInt(t.substring(0, 2));
            int m = Integer.parseInt(t.substring(2, 4));
            int s = Integer.parseInt(t.substring(4, 6));

            int day = Integer.parseInt(d.substring(0, 2));
            int mon = Integer.parseInt(d.substring(2, 4)) - 1;
            int year = 2000 + Integer.parseInt(d.substring(4, 6));

            Calendar c =
                    Calendar.getInstance(TimeZone.getTimeZone("UTC"));

            c.set(year, mon, day, h, m, s);

            return c.getTimeInMillis();

        } catch (Exception e) {

            return System.currentTimeMillis();
        }
    }

    private double convert(String v, String d) {

        if (v == null || v.isEmpty()) return 0;

        double val = Double.parseDouble(v);

        int deg = (int) (val / 100);

        double min = val - deg * 100;

        double res = deg + min / 60;

        return ("S".equals(d) || "W".equals(d))
                ? -res
                : res;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {

        if (Build.VERSION.SDK_INT >= 26) {

            NotificationChannel ch =
                    new NotificationChannel(
                            CHANNEL_ID,
                            "GNSS Mock",
                            NotificationManager.IMPORTANCE_LOW
                    );

            getSystemService(NotificationManager.class)
                    .createNotificationChannel(ch);
        }
    }

    private final Runnable mockRunnable = new Runnable() {

        @Override
        public void run() {

            if (currentLat == 0 || currentLon == 0) {

                handler.postDelayed(this, 1000);
                return;
            }

            try {

                LocationManager lm =
                        (LocationManager) getSystemService(LOCATION_SERVICE);

                try {

                    lm.addTestProvider(
                            LocationManager.GPS_PROVIDER,
                            false, false, false, false,
                            true, true, true,
                            0, 5
                    );

                } catch (Exception ignored) {}

                lm.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true);

                Location mock =
                        new Location(LocationManager.GPS_PROVIDER);

                mock.setLatitude(currentLat);
                mock.setLongitude(currentLon);
                mock.setAccuracy(1.0f);
                mock.setTime(currentTime);
                mock.setElapsedRealtimeNanos(
                        SystemClock.elapsedRealtimeNanos()
                );

                lm.setTestProviderLocation(LocationManager.GPS_PROVIDER, mock);

            } catch (Exception e) {

                e.printStackTrace();
            }

            handler.postDelayed(this, 1000);
        }
    };

    private void registerDeviceToServer(String deviceName) {

        new Thread(() -> {

            try {

                URL url = new URL(
                        "https://embattled-marylee-unwed.ngrok-free.dev/api/devices/connect"
                );

                HttpURLConnection conn =
                        (HttpURLConnection) url.openConnection();

                conn.setRequestMethod("POST");

                conn.setRequestProperty(
                        "Content-Type",
                        "application/json"
                );

                String token =
                        LoginViewsActivity.SESSION_TOKEN;

                conn.setRequestProperty(
                        "Authorization",
                        "Bearer " + token
                );

                conn.setDoOutput(true);

                JSONObject body = new JSONObject();
                body.put("deviceId", deviceName);

                OutputStream os =
                        conn.getOutputStream();

                os.write(body.toString().getBytes());

                os.close();

                conn.getResponseCode();

            } catch (Exception e) {

                Log.e("DEVICE_REGISTER",
                        "Failed: " + e.toString());
            }

        }).start();
    }

    private void disconnectDeviceFromServer(String deviceName) {

        new Thread(() -> {

            try {

                URL url = new URL(
                        "https://embattled-marylee-unwed.ngrok-free.dev/api/devices/disconnect"
                );

                HttpURLConnection conn =
                        (HttpURLConnection) url.openConnection();

                conn.setRequestMethod("POST");

                conn.setRequestProperty(
                        "Content-Type",
                        "application/json"
                );

                String token =
                        LoginViewsActivity.SESSION_TOKEN;

                conn.setRequestProperty(
                        "Authorization",
                        "Bearer " + token
                );

                conn.setDoOutput(true);

                JSONObject body = new JSONObject();
                body.put("deviceId", deviceName);

                OutputStream os =
                        conn.getOutputStream();

                os.write(body.toString().getBytes());

                os.close();

                conn.getResponseCode();

            } catch (Exception e) {

                Log.e("DEVICE_DISCONNECT",
                        "Failed: " + e.toString());
            }

        }).start();
    }
}