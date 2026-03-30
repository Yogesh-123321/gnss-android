package com.technotrendz.technortk;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.location.Location;
import android.os.*;
import android.util.Base64;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.hoho.android.usbserial.driver.*;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.InputStream;
import java.util.UUID;
import java.io.OutputStream;
import java.net.Socket;

public class GnssMockService extends Service {

    private FusedLocationProviderClient fusedClient;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static final String CHANNEL_ID = "GNSS_MOCK_CHANNEL";

    private double currentLat = 0;
    private double currentLon = 0;

    private volatile boolean isReading = false;

    private String latestGGA = null;
    private int currentFix = 0;

    private UsbSerialPort usbPort;
    private UsbManager usbManager;

    public static final String ACTION_STOP_GNSS = "ACTION_STOP_GNSS";
    private static final String ACTION_USB_PERMISSION = "com.example.USB_PERMISSION";
    public static final String MODE_BLUETOOTH = "BLUETOOTH";
    public static final String MODE_USB = "USB";
    private boolean isUsbConnecting = false;
    private BluetoothSocket bluetoothSocket;
    private InputStream btInputStream;
    private OutputStream btOutputStream;
    private volatile boolean isBtReading = false;
    private long lastGgaSecond = -1;
    private volatile boolean isNtripRunning = false;
    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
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

        registerReceiver(usbReceiver, new IntentFilter(ACTION_USB_PERMISSION));

        IntentFilter attachFilter = new IntentFilter();
        attachFilter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        registerReceiver(usbAttachReceiver, attachFilter);


    }
    private void enableMockMode() {
        try {
            fusedClient.setMockMode(true);
            Log.d("MOCK", "Mock mode ENABLED");
        } catch (Exception e) {
            Log.e("MOCK", "Failed to enable mock mode: " + e.getMessage());
        }
    }
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {

        if (intent != null && ACTION_STOP_GNSS.equals(intent.getAction())) {
            stopGnssService();
            return START_NOT_STICKY;
        }

        if (intent == null) return START_STICKY;
        stopCurrentConnection();
        enableMockMode();
        // 🔥 STEP 2: Mode extraction
        String mode = intent.getStringExtra("mode");

        if (MODE_USB.equals(mode)) {

            UsbDevice device = intent.getParcelableExtra("usbDevice");

            usbManager = (UsbManager) getSystemService(USB_SERVICE);

            if (device != null) {
                Log.d("GNSS", "USB mode → direct connect");
                connectToUsbDevice(device);
            } else {
                Log.d("GNSS", "USB mode → fallback scan");
                startUsbConnection();
            }

        } else if (MODE_BLUETOOTH.equals(mode)) {

            BluetoothDevice device = intent.getParcelableExtra("device");

            if (device != null) {
                Log.d("GNSS", "Bluetooth mode → connecting");
                startBluetooth(device);
            } else {
                Log.e("GNSS", "Bluetooth mode but no device passed");
            }
        } else {

            // 🔥 Safe fallback (important)
            Log.e("GNSS", "No mode provided → defaulting to USB");

            usbManager = (UsbManager) getSystemService(USB_SERVICE);
            startUsbConnection();
        }

        // 🔥 KEEP THIS EXACTLY
        handler.post(mockRunnable);

        return START_STICKY;
    }

    private void stopGnssService() {
        GnssStateHolder.isRunning = false;
        // 🔴 STOP USB READING
        isReading = false;

        try {
            if (usbPort != null) {
                usbPort.close();
                usbPort = null;
            }
        } catch (Exception ignored) {}

        // 🔴 STOP BLUETOOTH READING
        isBtReading = false;
        latestGGA = null;
        isNtripRunning = false;
        try {
            if (btInputStream != null) {
                btInputStream.close();
                btInputStream = null;
            }
            if (btOutputStream != null) {
                btOutputStream.close();
                btOutputStream = null;
            }
        } catch (Exception ignored) {}

        try {
            if (bluetoothSocket != null) {
                bluetoothSocket.close();
                bluetoothSocket = null;
            }
        } catch (Exception ignored) {}

        // 🔴 STOP MOCK LOCATION
        try {
            fusedClient.setMockMode(false);
        } catch (Exception ignored) {}

        // 🔴 STOP SERVICE
        stopForeground(true);
        stopSelf();
    }

    // =========================
    // 🔌 USB CONNECTION
    // =========================
    private void startUsbConnection() {

        new Thread(() -> {
            try {

                usbManager = (UsbManager) getSystemService(USB_SERVICE);

                Log.d("USB", "Device list size: " + usbManager.getDeviceList().size());

                for (UsbDevice device : usbManager.getDeviceList().values()) {

                    Log.d("USB", "Checking device: " +
                            device.getVendorId() + ":" + device.getProductId());

                    UsbSerialDriver driver =
                            UsbSerialProber.getDefaultProber().probeDevice(device);

                    if (driver != null) {

                        Log.d("USB", "✅ Serial device FOUND");

                        // 🔥 Prevent duplicate calls
                        if (isUsbConnecting) {
                            Log.d("USB", "Resetting stale connection state");
                            isUsbConnecting = false; // 🔥 FORCE RESET
                        }

                        isUsbConnecting = true;
                        isUsbConnecting = true;

// 🔥 If already has permission → connect directly
                        if (usbManager.hasPermission(device)) {
                            Log.d("USB", "Already have permission → connecting directly");
                            connectToUsbDevice(device);
                            return;
                        }

// 🔥 Proper permission request
                        Intent intent = new Intent(ACTION_USB_PERMISSION);
                        intent.setPackage(getPackageName());

                        PendingIntent permissionIntent = PendingIntent.getBroadcast(
                                this,
                                device.getDeviceId(), // ✅ UNIQUE request code
                                intent,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                        );

                        Log.d("USB", "Requesting permission...");
                        usbManager.requestPermission(device, permissionIntent);
                        return;
                    }
                }

                Log.e("USB", "❌ No supported USB device found");
                isUsbConnecting = false;
            } catch (Exception e) {
                Log.e("USB", "Error: " + e.getMessage());
                isUsbConnecting = false;
            }
        }).start();
    }

    // =========================
    // 🔌 CONNECT DEVICE
    // =========================
    private void connectToUsbDevice(UsbDevice device) {

        new Thread(() -> {
            try {

                UsbSerialDriver driver =
                        UsbSerialProber.getDefaultProber().probeDevice(device);

                if (driver == null) {
                    Log.e("USB", "No driver for device");
                    return;
                }

                UsbDeviceConnection connection = usbManager.openDevice(device);

                usbPort = driver.getPorts().get(0);
                usbPort.open(connection);
                usbPort.setParameters(115200, 8, 1, 0);

                Log.d("USB", "✅ USB Connected");
                GnssStateHolder.isRunning = true;
                Intent intent = new Intent("GNSS_CONNECTION_STATUS");
                intent.putExtra("status", "CONNECTED");
                sendBroadcast(intent);
                isUsbConnecting = false;
                isReading = true;

                // 🔥 READ LOOP THREAD
                new Thread(this::readUsbLoop).start();

                // 🔥 NTRIP THREAD
                new Thread(() -> {
                    while (latestGGA == null) {
                        try { Thread.sleep(500); } catch (Exception ignored) {}
                        Log.d("NTRIP", "Waiting for valid GGA...");
                    }

                    Log.d("NTRIP", "Starting NTRIP...");
                    startNtripClient();
                }).start();

            } catch (Exception e) {
                Log.e("USB", "Connection error: " + e.getMessage());
            }
        }).start();
    }

    // =========================
    // 📥 READ NMEA
    // =========================
    private void readUsbLoop() {

        byte[] buf = new byte[1024];
        StringBuilder sb = new StringBuilder();

        try {

            while (isReading && usbPort != null) {

                int n = usbPort.read(buf, 1000);

                if (n > 0) {

                    sb.append(new String(buf, 0, n));

                    int i;

                    while ((i = sb.indexOf("\n")) != -1) {

                        String line = sb.substring(0, i).trim();
                        sb.delete(0, i + 1);

                        Log.d("RAW_NMEA", line);

                        if (line.startsWith("$GNRMC")) {
                            parseRMC(line);
                        }

                        if (line.startsWith("$GNGGA") || line.startsWith("$GPGGA")) {
                            parseGGA(line);
                        }
                    }
                }
            }

        }catch (Exception e) {
            Log.e("USB", "Read error: " + e.getMessage());

            isReading = false;
            isNtripRunning = false;
            latestGGA = null;

            GnssStateHolder.isRunning = false;

            Intent intent = new Intent("GNSS_CONNECTION_STATUS");
            intent.putExtra("status", "DISCONNECTED");
            sendBroadcast(intent);
        }
    }

    // =========================
    // 📡 NTRIP CLIENT
    // =========================
    private void startNtripClient() {
        isNtripRunning = true;
        new Thread(() -> {

            try {

                // 🔌 CONNECT TO NTRIP CASTER
                Socket socket = new Socket("qrtksa1.quectel.com", 2101);

                String auth = Base64.encodeToString(
                        ("technotrendz_00_0000003:cx6a1h2z").getBytes(),
                        Base64.NO_WRAP
                );

                String request =
                        "GET /AUTO_WGS84 HTTP/1.1\r\n" +
                                "Host: qrtksa1.quectel.com\r\n" +
                                "Ntrip-Version: Ntrip/2.0\r\n" +   // 🔥 REQUIRED
                                "User-Agent: NTRIP Android\r\n" +
//                                "Connection: close\r\n" +          // 🔥 IMPORTANT
                                "Authorization: Basic " + auth + "\r\n\r\n";

                OutputStream os = socket.getOutputStream();
                os.write(request.getBytes());
                os.flush();

                InputStream is = socket.getInputStream();

                // =========================
                // 🔥 READ HEADER
                // =========================
                StringBuilder header = new StringBuilder();
                int c;
                while ((c = is.read()) != -1) {
                    header.append((char) c);
                    if (header.toString().endsWith("\r\n\r\n")) break;
                }

                Log.d("NTRIP", "✅ Connected");

                // =========================
                // 🔥 SEND INITIAL GGA (IMPORTANT)
                // =========================
                if (latestGGA != null) {
                    os.write((latestGGA + "\r\n").getBytes());
                    os.flush();
                    Log.d("NTRIP", "📡 Initial GGA sent: " + latestGGA);
                }

                // =========================
                // 🔥 STRICT 1Hz GGA THREAD
                // =========================
                new Thread(() -> {
                    try {
                        while (isNtripRunning) {
                            long nowSec = System.currentTimeMillis() / 1000;

                            if (latestGGA != null &&
                                    (nowSec - lastGgaSecond) < 2 &&
                                    os != null) {

                                os.write((latestGGA + "\r\n").getBytes());
                                os.flush();

                                Log.d("NTRIP", "📡 Sent GGA: " + latestGGA);

                            } else {
                                Log.e("NTRIP", "❌ Stale GGA — skipping send");
                            }

                            long start = System.currentTimeMillis();

                            long elapsed = System.currentTimeMillis() - start;
                            long sleep = 1000 - elapsed;

                            if (sleep > 0) Thread.sleep(sleep);
                        }
                    } catch (Exception e) {
                        Log.e("NTRIP", "GGA loop error: " + e.getMessage());
                    }
                }).start();

                // =========================
                // 📥 RTCM READ LOOP
                // =========================
                byte[] buffer = new byte[1024];

                while (isNtripRunning) {

                    int n = is.read(buffer);

                    if (n == -1) {
                        Log.e("NTRIP", "❌ Stream ended - no RTCM");
                        break;
                    }

                    if (n > 0) {

                        Log.d("RTCM_DEBUG", "Bytes received: " + n);

                        byte[] rtcmData = new byte[n];
                        System.arraycopy(buffer, 0, rtcmData, 0, n);

// 🔥 USB path
                        if (usbPort != null) {
                            usbPort.write(rtcmData, 1000);
                            Log.d("RTCM_WRITE", "USB RTCM: " + n);
                        }

// 🔥 BLUETOOTH path
                        if (btOutputStream != null) {
                            try {
                                btOutputStream.write(rtcmData);
                                btOutputStream.flush();
                                Log.d("RTCM_WRITE", "BT RTCM: " + n);
                            } catch (Exception e) {
                                Log.e("RTCM", "BT write failed: " + e.getMessage());
                            }
                        }
                    }
                }

            } catch (Exception e) {
                Log.e("NTRIP", "Error: " + e.getMessage(), e);
            }

        }).start();
    }

    // =========================
    // 📍 PARSING
    // =========================
    private void parseRMC(String rmc) {
        String[] f = rmc.split(",");
        if (f.length < 10) return;

        double lat = convert(f[3], f[4]);
        double lon = convert(f[5], f[6]);

        if ("A".equals(f[2]) && lat != 0 && lon != 0) {
            currentLat = lat;
            currentLon = lon;

            Intent update = new Intent("GNSS_UPDATE_UI");
            update.putExtra("lat", lat);
            update.putExtra("lon", lon);
            update.putExtra("fix", currentFix);
            sendBroadcast(update);
        }
    }

    private void parseGGA(String gga) {
        try {
            Log.d("GGA_DEBUG", "RAW: " + gga);

            String[] f = gga.split(",");

            // ✅ Basic validation
            if (f.length < 6) return;

            // ✅ Fix parsing safely
            try {
                currentFix = Integer.parseInt(f[6]);
            } catch (Exception e) {
                currentFix = 0;
            }

            // 🔥 MONOTONIC UTC TIME (NO DUPLICATES)
            long now = System.currentTimeMillis() / 1000;

// 🔥 FORCE STRICTLY INCREASING TIME
            if (now <= lastGgaSecond) {
                now = lastGgaSecond + 1;
            }

            lastGgaSecond = now;

            int h = (int)((now / 3600) % 24);
            int m = (int)((now / 60) % 60);
            int s = (int)(now % 60);

            String timeStr = String.format("%02d%02d%02d.000", h, m, s);
            // ✅ Safe field extraction
            String lat = (f.length > 2 && !f[2].isEmpty()) ? f[2] : "0000.0000";
            String ns  = (f.length > 3 && !f[3].isEmpty()) ? f[3] : "N";
            String lon = (f.length > 4 && !f[4].isEmpty()) ? f[4] : "00000.0000";
            String ew  = (f.length > 5 && !f[5].isEmpty()) ? f[5] : "E";
            String alt = (f.length > 9 && !f[9].isEmpty()) ? f[9] : "0";
            String sat = (f.length > 7 && !f[7].isEmpty()) ? f[7] : "0";
            String hdop = (f.length > 8 && !f[8].isEmpty()) ? f[8] : "1.0";
            String geoid = (f.length > 11 && !f[11].isEmpty()) ? f[11] : "0.0";
            // 🔥 CLEAN + STABLE GGA (IMPORTANT FOR RTK)
            String newGGA = "$GNGGA," + timeStr + "," +
                    lat + "," + ns + "," +
                    lon + "," + ew +
                    "," + currentFix + "," + sat + "," + hdop + "," +
                    alt + ",M,"+geoid+"M,,";

            latestGGA = addChecksum(newGGA);

            Log.d("GGA_DEBUG", "NEW: " + latestGGA);

        } catch (Exception e) {
            Log.e("GGA_DEBUG", "Error: " + e.getMessage());
        }
    }
    private String addChecksum(String sentence) {
        int checksum = 0;

        for (int i = 1; i < sentence.length(); i++) {
            checksum ^= sentence.charAt(i);
        }

        return sentence + "*" + String.format("%02X", checksum);
    }
    private double convert(String v, String d) {
        if (v == null || v.isEmpty()) return 0;

        double val = Double.parseDouble(v);
        int deg = (int) (val / 100);
        double min = val - deg * 100;
        double res = deg + min / 60;

        return ("S".equals(d) || "W".equals(d)) ? -res : res;
    }

    // =========================
    // 📍 MOCK LOCATION
    // =========================
    private final Runnable mockRunnable = new Runnable() {
        @Override
        public void run() {

            if (currentLat != 0 && currentLon != 0) {
                try {
                    Location mock = new Location("gps");
                    mock.setLatitude(currentLat);
                    mock.setLongitude(currentLon);
                    mock.setAccuracy(5f);
                    mock.setTime(System.currentTimeMillis());
                    mock.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());

                    fusedClient.setMockLocation(mock);

                    Log.d("MOCK", "Injected: " + currentLat + ", " + currentLon);

                } catch (Exception ignored) {}
            }

            handler.postDelayed(this, 500);
        }
    };

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch =
                    new NotificationChannel(CHANNEL_ID, "GNSS Mock",
                            NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class)
                    .createNotificationChannel(ch);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // =========================
    // 🔐 PERMISSION RECEIVER
    // =========================
    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if (ACTION_USB_PERMISSION.equals(intent.getAction())) {

                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                boolean granted = intent.getBooleanExtra(
                        UsbManager.EXTRA_PERMISSION_GRANTED, false);

                Log.d("USB_DEBUG", "Permission result: " + granted);
                Log.d("USB_DEBUG", "Device: " +
                        (device != null ? device.getDeviceName() : "NULL"));

                // 🔥 Reset flag
                isUsbConnecting = false;

                if (granted && device != null) {

                    Log.d("USB", "✅ Permission granted");
                    connectToUsbDevice(device);

                } else {

                    Log.e("USB", "❌ Permission denied (SYSTEM LEVEL)");
                }
            }
        }
    };
    // =========================
    // 🔌 ATTACH RECEIVER
    // =========================
    private final BroadcastReceiver usbAttachReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())) {

                Log.d("USB", "🔥 Device attached");

                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    if (!isUsbConnecting) {
                        startUsbConnection();
                    }
                }, 1000);
            }
        }
    };
    private void startBluetooth(BluetoothDevice device) {

        new Thread(() -> {
            try {

                BluetoothAdapter.getDefaultAdapter().cancelDiscovery();

                bluetoothSocket =
                        device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);

                bluetoothSocket.connect();

// 🔥 ADD THIS LINE
                Thread.sleep(500);

                btInputStream = bluetoothSocket.getInputStream();
                btOutputStream = bluetoothSocket.getOutputStream();
                isBtReading = true;

                Log.d("BT", "✅ Bluetooth Connected");
                GnssStateHolder.isRunning = true;
                Intent intent = new Intent("GNSS_CONNECTION_STATUS");
                intent.putExtra("status", "CONNECTED");
                sendBroadcast(intent);
                new Thread(this::readBluetoothLoop).start();
// 🔥 START NTRIP FOR BLUETOOTH
                new Thread(() -> {
                    while (latestGGA == null) {
                        try { Thread.sleep(500); } catch (Exception ignored) {}
                        Log.d("NTRIP", "Waiting for valid GGA (BT)...");
                    }

                    Log.d("NTRIP", "Starting NTRIP (BT)...");
                    startNtripClient();
                }).start();
            } catch (Exception e) {
                Log.e("BT", "Connection failed: " + e.getMessage());

                Intent intent = new Intent("GNSS_CONNECTION_STATUS");
                intent.putExtra("status", "FAILED");
                sendBroadcast(intent);
            }
        }).start();
    }
    private void readBluetoothLoop() {

        byte[] buf = new byte[1024];
        StringBuilder sb = new StringBuilder();

        while (isBtReading && btInputStream != null) {

            try {

                int n = btInputStream.read(buf);

                // 🔥 FIX: don't kill connection
                if (n <= 0) {
                    continue;
                }

                sb.append(new String(buf, 0, n));

                int i;

                while ((i = sb.indexOf("\n")) != -1) {

                    String line = sb.substring(0, i).trim();
                    sb.delete(0, i + 1);

                    Log.d("BT_NMEA", line);

                    if (line.startsWith("$GNRMC")) {
                        parseRMC(line);
                    }

                    if (line.startsWith("$GNGGA") || line.startsWith("$GPGGA")) {
                        parseGGA(line);
                    }
                }

            } catch (Exception e) {

                Log.e("BT", "Read error: " + e.getMessage(), e);

                // ✅ ONLY stop if real disconnect
                if (e.getMessage() != null &&
                        e.getMessage().contains("socket closed")) {

                    Log.e("BT", "Real disconnect → stopping loop");

                    isBtReading = false; // 🔥 stop loop safely

                    Intent intent = new Intent("GNSS_CONNECTION_STATUS");
                    intent.putExtra("status", "DISCONNECTED");
                    sendBroadcast(intent);

                    break; // ✅ NOW valid (inside while loop)
                }

                // 🔥 ignore temporary errors
                try {
                    Thread.sleep(300);
                } catch (Exception ignored) {}
            }
        }
    }
    @Override
    public void onDestroy() {
        super.onDestroy();

        try {
            unregisterReceiver(usbReceiver);
            unregisterReceiver(usbAttachReceiver);
        } catch (Exception ignored) {}
    }
    private void stopCurrentConnection() {

        Log.d("GNSS", "Stopping previous connection");

        // 🔴 Stop USB
        isReading = false;

        try {
            if (usbPort != null) {
                usbPort.close();
                usbPort = null;
            }
        } catch (Exception ignored) {}

        // 🔴 Stop Bluetooth
        isBtReading = false;
        isNtripRunning = false;
        latestGGA = null;
        try {
            if (btInputStream != null) {
                btInputStream.close();
                btInputStream = null;
            }
            if (btOutputStream != null) {
                btOutputStream.close();
                btOutputStream = null;
            }
        } catch (Exception ignored) {}

        try {
            if (bluetoothSocket != null) {
                bluetoothSocket.close();
                bluetoothSocket = null;
            }
        } catch (Exception ignored) {}
        GnssStateHolder.isRunning = false;
    }

}