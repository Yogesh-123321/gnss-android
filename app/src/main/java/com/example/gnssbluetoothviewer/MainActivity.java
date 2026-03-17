package com.example.gnssbluetoothviewer;

import android.Manifest;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.preference.PreferenceManager;
import android.provider.MediaStore;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import org.osmdroid.api.IMapController;
import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import android.widget.Toast;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.util.Log;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import android.view.WindowManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import androidx.exifinterface.media.ExifInterface;
import android.graphics.Matrix;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import android.location.Location;
import android.location.LocationManager;
import android.util.Log;

import com.example.gnssbluetoothviewer.network.ApiClient;
import com.example.gnssbluetoothviewer.network.AuthService;
import com.example.gnssbluetoothviewer.network.LoginRequest;
import com.example.gnssbluetoothviewer.network.LoginResponse;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

import java.io.*;
import java.util.*;

public class MainActivity extends AppCompatActivity {

    /* ================= UI ================= */

    private TextView statusText, rawText, validText;
    private TextView timeText, dateText, latText, lonText, speedText;

    /* ================= BLUETOOTH ================= */

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothDevice gnssDevice;
    private BluetoothSocket bluetoothSocket;
    private InputStream inputStream;

    private static final String GNSS_MAC = "00:4B:12:8F:BE:EE";
    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private BluetoothDevice selectedGnssDevice = null;

    private boolean bluetoothStarted = false;
    private boolean btEnableRequested = false;
    private final List<MediaPoint> capturedMedia = new ArrayList<>();
    private static final String ACTION_GNSS_UPDATE = "ACTION_GNSS_UPDATE";
    private boolean forceNewTrack = false;
    @Override
    protected void onStop() {
        super.onStop();
        forceNewTrack = true;
    }

    private ActivityResultLauncher<String> bluetoothPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    isGranted -> {
                        if (isGranted) {
                            Toast.makeText(this,
                                    "Bluetooth permission granted",
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(this,
                                    "Bluetooth permission required",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
            );

    private boolean hasBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    /* ================= MAP ================= */

    private MapView mapView;
    private IMapController mapController;
    private Marker liveMarker;
//    private Polyline polyline;
//    private final List<GeoPoint> trackPoints = new ArrayList<>();
    private boolean autoFollowEnabled = true;
    // Holds all track segments for the current device
    private final List<Polyline> trackSegments = new ArrayList<>();

    // Active polyline for the current connection session
    private Polyline currentTrack = null;
    /* ================= GNSS STATE ================= */

    private double lastLat = 0.0;
    private double lastLon = 0.0;
    private boolean hasValidFix = false;

    private long lastGnssTimeMillis = 0;     // continuously updated
    private long captureTimestamp = 0;       // ⭐ frozen for each capture
    /* ================= MOCK GPS ================= */
    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED;
    }

    /* ================= MEDIA ================= */

    private File currentMediaFile;

    private ActivityResultLauncher<Intent> photoLauncher;
    private ActivityResultLauncher<Intent> videoLauncher;

    private final ActivityResultLauncher<Intent> enableBluetoothLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    r -> {}
            );
    private static class MediaPoint {
        double lat;
        double lon;
        long timestamp;
        boolean isVideo;
        String mediaPath;
    }

    /* ================= LIFECYCLE ================= */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Context ctx = getApplicationContext();
        Configuration.getInstance().load(
                ctx,
                PreferenceManager.getDefaultSharedPreferences(ctx)
        );

        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        /* UI binding */
        timeText = findViewById(R.id.timeText);
        dateText = findViewById(R.id.dateText);
        latText = findViewById(R.id.latText);
        lonText = findViewById(R.id.lonText);
        speedText = findViewById(R.id.speedText);

        statusText = findViewById(R.id.statusText);
        rawText = findViewById(R.id.rawText);
        validText = findViewById(R.id.validText);

        /* Map */
        mapView = findViewById(R.id.map);
        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(true);
        mapView.setOnTouchListener((v, event) -> {
            autoFollowEnabled = false;
            return false; // allow normal map handling
        });

        mapController = mapView.getController();
        mapController.setZoom(18.0);

        liveMarker = new Marker(mapView);
        liveMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        mapView.getOverlays().add(liveMarker);



        /* Camera launchers */
        photoLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                r -> {
                    if (r.getResultCode() == RESULT_OK) {
                        try {
                            // 🔽 Downscale the captured photo to ~2MP
                            downscaleImageTo2MP(currentMediaFile);
                        } catch (Exception e) {
                            Log.e("IMG_DOWNSCALE", "Downscale failed", e);
                        }
                        saveMeta("GNSS_PHOTOS");
                    }
                }
        );


        videoLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                r -> {
                    if (r.getResultCode() == RESULT_OK) saveMeta("GNSS_VIDEOS");
                }
        );

        findViewById(R.id.btnCamera).setOnClickListener(v -> showCaptureDialog());
        findViewById(R.id.btnGallery).setOnClickListener(v ->
                startActivity(new Intent(this, GalleryActivity.class)));
        findViewById(R.id.btnSelectDevice).setOnClickListener(v -> {
            if (!hasBluetoothPermission()) {
                bluetoothPermissionLauncher.launch(
                        Manifest.permission.BLUETOOTH_CONNECT
                );
            } else {
                showPairedDevicesDialog();
            }
        });
        findViewById(R.id.btnFocusMap).setOnClickListener(v -> {

            if (!hasValidFix) return;

            autoFollowEnabled = !autoFollowEnabled;   // 🔁 TOGGLE

            if (autoFollowEnabled) {
                GeoPoint gp = new GeoPoint(lastLat, lastLon);
                mapController.animateTo(gp);
                statusText.setText("Map Follow ON");
            } else {
                statusText.setText("Map Follow OFF");
            }
        });

        findViewById(R.id.btnCaptureKmz).setOnClickListener(v -> {
            try {
                File kmz = createKmzFile();

                Uri uri = FileProvider.getUriForFile(
                        this,
                        getPackageName() + ".provider",
                        kmz
                );

                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("application/vnd.google-earth.kmz");
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

                startActivity(Intent.createChooser(share, "Share KMZ"));

            } catch (Exception e) {
                Toast.makeText(
                        this,
                        "KMZ error: " + e.getMessage(),
                        Toast.LENGTH_LONG
                ).show();
            }
        });

        findViewById(R.id.btnStopGnss).setOnClickListener(v -> {

            Intent stop = new Intent(this, GnssMockService.class);
            stop.setAction(GnssMockService.ACTION_STOP_GNSS);
            startService(stop);

            // UI reset (minimal for now)
            statusText.setText("GNSS Stopped");
            hasValidFix = false;
        });

        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (!hasPermissions()) {
            requestPermissions();
        }
        loadAllMediaDots();
        testLoginApi();
        SharedPreferences prefs = getSharedPreferences("auth", MODE_PRIVATE);
        Log.d("SESSION_CHECK", "Token: " + prefs.getString("token", "none"));

    }
    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == 1) {
            boolean granted = true;
            for (int r : grantResults) {
                if (r != PackageManager.PERMISSION_GRANTED) {
                    granted = false;
                    break;
                }
            }

            if (granted) {
                 // 🔥 THIS is what you’re missing
            }
        }
    }
    private void ensureActiveTrack() {

        if (currentTrack == null || forceNewTrack) {

            currentTrack = new Polyline();
            currentTrack.setWidth(6f);
            currentTrack.setGeodesic(true);

            mapView.getOverlays().add(currentTrack);
            trackSegments.add(currentTrack);

            forceNewTrack = false; // reset
        }
    }


    @Override
    protected void onResume() {
        super.onResume();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(
                    gnssReceiver,
                    new IntentFilter("GNSS_UPDATE_UI"),
                    Context.RECEIVER_NOT_EXPORTED
            );
        } else {
            registerReceiver(
                    gnssReceiver,
                    new IntentFilter("GNSS_UPDATE_UI")
            );
        }
        if (!bluetoothStarted && hasPermissions()) {
            bluetoothStarted = true;
        }
        ensureActiveTrack();
    }
    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(gnssReceiver);
        } catch (Exception ignored) {}
    }

    private final BroadcastReceiver gnssReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            double lat = intent.getDoubleExtra("lat", 0);
            double lon = intent.getDoubleExtra("lon", 0);
            long time = intent.getLongExtra("time", 0);
            double speed = intent.getDoubleExtra("speed", 0.0);

            if (lat == 0 || lon == 0) return;

            hasValidFix = true;
            lastLat = lat;
            lastLon = lon;
            lastGnssTimeMillis = time;

            runOnUiThread(() -> {
                statusText.setText("GNSS Connected");

                latText.setText(String.format(Locale.US, "Latitude: %.6f", lat));
                lonText.setText(String.format(Locale.US, "Longitude: %.6f", lon));
                timeText.setText("Time: " + formatTime(time));
                dateText.setText("Date: " + formatDate(time));
                speedText.setText(
                        String.format(Locale.US, "Speed: %.2f km/h", speed)
                );

                GeoPoint gp = new GeoPoint(lat, lon);
                liveMarker.setPosition(gp);

                ensureActiveTrack();
                currentTrack.addPoint(gp);
                if (autoFollowEnabled) mapController.setCenter(gp);

                mapView.invalidate();
            });
        }
    };

    /* ================= CAMERA FLOW ================= */

    private void showCaptureDialog() {
        if (!hasValidFix || lastGnssTimeMillis == 0) {
            new AlertDialog.Builder(this)
                    .setTitle("GNSS Not Ready")
                    .setMessage("Wait for valid GNSS fix before capturing media.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        // ⭐ FREEZE GNSS STATE HERE
        captureTimestamp = lastGnssTimeMillis;

        new AlertDialog.Builder(this)
                .setItems(new String[]{"Photo", "Video"}, (d, i) -> {
                    openCamera(i == 1);
                }).show();
    }

    private void openCamera(boolean isVideo) {
        try {
            File dir = new File(
                    getExternalFilesDir(isVideo ?
                            Environment.DIRECTORY_MOVIES :
                            Environment.DIRECTORY_PICTURES),
                    isVideo ? "media/videos" : "media/images"
            );

            if (!dir.exists()) dir.mkdirs();

            currentMediaFile = new File(
                    dir,
                    (isVideo ? "vid_" : "img_") + captureTimestamp +
                            (isVideo ? ".mp4" : ".jpg")
            );

            Uri uri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".provider",
                    currentMediaFile
            );

            Intent intent = new Intent(isVideo ?
                    MediaStore.ACTION_VIDEO_CAPTURE :
                    MediaStore.ACTION_IMAGE_CAPTURE);

            intent.putExtra(MediaStore.EXTRA_OUTPUT, uri);

            if (isVideo) videoLauncher.launch(intent);
            else photoLauncher.launch(intent);

        } catch (Exception e) {
            statusText.setText("Camera error");
        }
    }

    private void saveMeta(String folder) {
        try {
            File dir = new File(getExternalFilesDir(null), folder);
            if (!dir.exists()) dir.mkdirs();

            File meta = new File(dir, captureTimestamp + ".txt");

            FileWriter w = new FileWriter(meta);
            w.write(
                    "Latitude:" + lastLat + "\n" +
                            "Longitude:" + lastLon + "\n" +
                            "Time:" + captureTimestamp
            );
            w.close();
            MediaPoint p = new MediaPoint();
            p.lat = lastLat;
            p.lon = lastLon;
            p.timestamp = captureTimestamp;
            capturedMedia.add(p);

            File img = new File(getExternalFilesDir(
                    Environment.DIRECTORY_PICTURES),
                    "media/images/img_" + captureTimestamp + ".jpg");

            File vid = new File(getExternalFilesDir(
                    Environment.DIRECTORY_MOVIES),
                    "media/videos/vid_" + captureTimestamp + ".mp4");

            if (img.exists()) {
                p.mediaPath = img.getAbsolutePath();
                p.isVideo = false;
            } else if (vid.exists()) {
                p.mediaPath = vid.getAbsolutePath();
                p.isVideo = true;
            } else {
                return;
            }

            addMediaDot(p);
            mapView.invalidate();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /* ================= GNSS ================= */

//    private void parseRMC(String rmc) {
//        String[] f = rmc.split(",");
//        if (f.length < 10) return;
//
//        double lat = convert(f[3], f[4]);
//        double lon = convert(f[5], f[6]);
//        double speedKnots = 0.0;
//        try {
//            speedKnots = Double.parseDouble(f[7]);
//        } catch (Exception ignored) {}
//        double speedKmh = speedKnots * 1.852;
//
//        boolean valid = "A".equals(f[2]) && lat != 0.0 && lon != 0.0;
//
//        if (valid) {
//            hasValidFix = true;
//            lastLat = lat;
//            lastLon = lon;
//            lastGnssTimeMillis = parseGnssDateTime(f[1], f[9]);
//            Intent i = new Intent(this, GnssMockService.class);
//            i.setAction(ACTION_GNSS_UPDATE);
//            i.putExtra("lat", lastLat);
//            i.putExtra("lon", lastLon);
//            i.putExtra("time", lastGnssTimeMillis);
//
//            startService(i);
//
//            // 🔥 ACTUAL MOCK GPS INJECTION
//            pushMockLocation(lastLat, lastLon, lastGnssTimeMillis);
//        }
//        else {
//            hasValidFix = false;
//        }
//
//        runOnUiThread(() -> {
//            rawText.setText(rmc);
//            validText.setText(valid ? "FIX VALID" : "NO FIX");
//
//            timeText.setText("Time: " + formatTime(lastGnssTimeMillis));
//            dateText.setText("Date: " + formatDate(lastGnssTimeMillis));
//            latText.setText(String.format(
//                    Locale.US,
//                    "Latitude: %.6f",
//                    lat
//            ));
//
//            lonText.setText(String.format(
//                    Locale.US,
//                    "Longitude: %.6f",
//                    lon
//            ));
//
//            speedText.setText(String.format(
//                    Locale.US,
//                    "Speed: %.2f km/h",
//                    speedKmh
//            ));
//
//            if (valid) {
//                GeoPoint gp = new GeoPoint(lat, lon);
//                liveMarker.setPosition(gp);
//
//                if (currentTrack != null) {
//                    currentTrack.addPoint(gp);
//                }
//
//                if (autoFollowEnabled) {
//                    mapController.setCenter(gp);
//                }
//                mapView.invalidate();
//
//            }
//
//        });
//
//    }

    private long parseGnssDateTime(String t, String d) {
        try {
            int h = Integer.parseInt(t.substring(0, 2));
            int m = Integer.parseInt(t.substring(2, 4));
            int s = Integer.parseInt(t.substring(4, 6));

            int day = Integer.parseInt(d.substring(0, 2));
            int mon = Integer.parseInt(d.substring(2, 4)) - 1;
            int year = 2000 + Integer.parseInt(d.substring(4, 6));

            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.set(year, mon, day, h, m, s);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    private String formatTime(long ms) {
        return new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                .format(new Date(ms));
    }

    private String formatDate(long ms) {
        return new java.text.SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
                .format(new Date(ms));
    }

    private double convert(String v, String d) {
        if (v.isEmpty()) return 0;
        double val = Double.parseDouble(v);
        int deg = (int) (val / 100);
        double min = val - deg * 100;
        return ("S".equals(d) || "W".equals(d)) ?
                -(deg + min / 60) :
                (deg + min / 60);
    }

    /* ================= BLUETOOTH ================= */
    private boolean hasPermissions() {
        boolean btConnect =
                ContextCompat.checkSelfPermission(this,
                        Manifest.permission.BLUETOOTH_CONNECT)
                        == PackageManager.PERMISSION_GRANTED;

        boolean btScan =
                ContextCompat.checkSelfPermission(this,
                        Manifest.permission.BLUETOOTH_SCAN)
                        == PackageManager.PERMISSION_GRANTED;

        boolean camera =
                ContextCompat.checkSelfPermission(this,
                        Manifest.permission.CAMERA)
                        == PackageManager.PERMISSION_GRANTED;

        return btConnect && btScan && camera;
    }



    private void requestPermissions() {
        ActivityCompat.requestPermissions(
                this,
                new String[]{
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.CAMERA,
                        Manifest.permission.ACCESS_FINE_LOCATION
                },
                1
        );
    }


//    private void startBluetoothFlow() {
//        if (!bluetoothAdapter.isEnabled()) {
//            if (!btEnableRequested) {
//                btEnableRequested = true;
//                enableBluetoothLauncher.launch(
//                        new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
//            }
//            return;
//        }
//        findDevice();
//    }

//    private void findDevice() {
//        for (BluetoothDevice d : bluetoothAdapter.getBondedDevices()) {
//            if (GNSS_MAC.equals(d.getAddress())) {
//                gnssDevice = d;
//                break;
//            }
//        }
//        if (gnssDevice != null) connect();
//    }

//    private void connect() {
//        new Thread(() -> {
//            try {
//                bluetoothSocket =
//                        gnssDevice.createRfcommSocketToServiceRecord(SPP_UUID);
//                bluetoothSocket.connect();
//                inputStream = bluetoothSocket.getInputStream();
//                readLoop();
//            } catch (Exception ignored) {}
//        }).start();
//    }
//
//    private void readLoop() {
//        byte[] buf = new byte[1024];
//        StringBuilder sb = new StringBuilder();
//
//        while (true) {
//            try {
//                int n = inputStream.read(buf);
//                sb.append(new String(buf, 0, n));
//                int i;
//                while ((i = sb.indexOf("\n")) != -1) {
//                    String line = sb.substring(0, i).trim();
//                    sb.delete(0, i + 1);
//                    if (line.startsWith("$GNRMC")) parseRMC(line);
//                }
//            } catch (IOException e) {
//            runOnUiThread(() -> {
//                statusText.setText("Disconnected");
//                endTrackSession();
//            });
//            break;
//        }
//
//    }
//    }
    private void showPairedDevicesDialog() {
        if (bluetoothAdapter == null) {
            Toast.makeText(this,
                    "Bluetooth not supported",
                    Toast.LENGTH_LONG).show();
            return;
        }

        Set<BluetoothDevice> pairedDevices = bluetoothAdapter.getBondedDevices();

        if (pairedDevices == null || pairedDevices.isEmpty()) {
            Toast.makeText(this,
                    "No paired Bluetooth devices found",
                    Toast.LENGTH_LONG).show();
            return;
        }

        List<BluetoothDevice> deviceList = new ArrayList<>();

        for (BluetoothDevice d : pairedDevices) {
            String name = d.getName();
            if (name != null && name.startsWith("TECHNO")) {
                deviceList.add(d);
            }
        }
        if (deviceList.isEmpty()) {
            Toast.makeText(
                    this,
                    "No TECHNO devices found",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        String[] displayList = new String[deviceList.size()];

        for (int i = 0; i < deviceList.size(); i++) {
            BluetoothDevice d = deviceList.get(i);
            displayList[i] = d.getName() + "\n" + d.getAddress();
        }

        String connectedMac =
                selectedGnssDevice != null ? selectedGnssDevice.getAddress() : null;

        DeviceAdapter adapter =
                new DeviceAdapter(this, deviceList, connectedMac);


        new AlertDialog.Builder(this)
                .setTitle("Select GNSS Device")
                .setAdapter(adapter, (dialog, which) -> {
                    BluetoothDevice selected = deviceList.get(which);

                    selectedGnssDevice = selected;

                    Toast.makeText(
                            this,
                            "Connecting to " + selected.getName(),
                            Toast.LENGTH_SHORT
                    ).show();

                    connectSelectedDevice();
                })
                .show();

    }
    private void connectSelectedDevice() {

        if (selectedGnssDevice == null) return;

        Intent i = new Intent(this, GnssMockService.class);
        i.putExtra("device", selectedGnssDevice);
        startForegroundService(i);

        runOnUiThread(() ->
                statusText.setText("GNSS Service Connecting…")
        );

        startNewTrackSession();
    }


    private MediaPoint parseMetaFile(File metaFile) {
        try {
            BufferedReader br = new BufferedReader(new FileReader(metaFile));

            double lat = 0, lon = 0;
            long time = 0;

            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("Latitude:"))
                    lat = Double.parseDouble(line.split(":")[1]);
                else if (line.startsWith("Longitude:"))
                    lon = Double.parseDouble(line.split(":")[1]);
                else if (line.startsWith("Time:"))
                    time = Long.parseLong(line.split(":")[1]);
            }
            br.close();

            if (lat == 0 || lon == 0 || time == 0) return null;

            MediaPoint p = new MediaPoint();
            p.lat = lat;
            p.lon = lon;
            p.timestamp = time;

            File img = new File(getExternalFilesDir(
                    Environment.DIRECTORY_PICTURES),
                    "media/images/img_" + time + ".jpg");

            File vid = new File(getExternalFilesDir(
                    Environment.DIRECTORY_MOVIES),
                    "media/videos/vid_" + time + ".mp4");

            if (img.exists()) {
                p.mediaPath = img.getAbsolutePath();
                p.isVideo = false;
            } else if (vid.exists()) {
                p.mediaPath = vid.getAbsolutePath();
                p.isVideo = true;
            } else {
                return null;
            }

            return p;

        } catch (Exception e) {
            return null;
        }
    }
    private void addMediaDot(MediaPoint p) {
        Marker m = new Marker(mapView);
        m.setPosition(new GeoPoint(p.lat, p.lon));

        m.setIcon(ContextCompat.getDrawable(
                this,
                p.isVideo ? R.drawable.dot_video : R.drawable.dot_image
        ));

        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);

        m.setOnMarkerClickListener((marker, map) -> {
            openMedia(p);
            return true;
        });

        mapView.getOverlays().add(m);
    }
    private void startNewTrackSession() {
        currentTrack = new Polyline();
        currentTrack.setWidth(6f);
        currentTrack.setGeodesic(true);

        mapView.getOverlays().add(currentTrack);
        trackSegments.add(currentTrack);
    }


    private void openMedia(MediaPoint p) {
    Intent intent = new Intent(this, FullscreenMediaActivity.class);
    intent.putExtra("mediaPath", p.mediaPath);
    intent.putExtra("isVideo", p.isVideo);
    intent.putExtra("lat", p.lat);
    intent.putExtra("lon", p.lon);
    intent.putExtra("time", p.timestamp);
    startActivity(intent);
}


private void loadAllMediaDots() {
    File root = getExternalFilesDir(null);
    if (root == null) return;

    File[] metaFolders = {
            new File(root, "GNSS_PHOTOS"),
            new File(root, "GNSS_VIDEOS")
    };

    for (File folder : metaFolders) {
        if (!folder.exists()) continue;

        File[] files = folder.listFiles();
        if (files == null) continue;

        for (File meta : files) {

            MediaPoint p = parseMetaFile(meta);
            if (p != null) addMediaDot(p);
        }
    }

    mapView.invalidate();
}
    private static class DeviceAdapter extends ArrayAdapter<BluetoothDevice> {
        private final String connectedMac;

        public DeviceAdapter(Context context,
                             List<BluetoothDevice> devices,
                             String connectedMac) {
            super(context, 0, devices);
            this.connectedMac = connectedMac;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(getContext())
                        .inflate(R.layout.item_bt_device, parent, false);
            }

            BluetoothDevice device = getItem(position);

            TextView index = convertView.findViewById(R.id.txtIndex);
            TextView name = convertView.findViewById(R.id.txtDeviceName);
            TextView mac = convertView.findViewById(R.id.txtDeviceMac);
            TextView connected = convertView.findViewById(R.id.txtConnected);

            index.setText((position + 1) + ".");
            name.setText(device.getName() != null ? device.getName() : "Unknown Device");
            mac.setText(device.getAddress());
            if (connectedMac != null && device.getAddress().equals(connectedMac)) {
                connected.setVisibility(View.VISIBLE);
            } else {
                connected.setVisibility(View.GONE);
            }

            return convertView;
        }
    }
    private void endTrackSession() {
        currentTrack = null;
    }
    private String buildTracksKml() {
        StringBuilder kml = new StringBuilder();

        kml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        kml.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n");
        kml.append("<Document>\n");
        kml.append("<name>GNSS Track + Media Export</name>\n");

        // ----- TRACKS -----
        int trackIndex = 1;
        for (Polyline segment : trackSegments) {
            if (segment.getActualPoints().size() < 2) continue;

            kml.append("<Placemark>\n");
            kml.append("<name>Track Session ").append(trackIndex++).append("</name>\n");
            kml.append("<Style><LineStyle><color>ffff0000</color><width>6</width></LineStyle></Style>\n");
            kml.append("<LineString><tessellate>1</tessellate><coordinates>\n");

            for (GeoPoint p : segment.getActualPoints()) {
                kml.append(p.getLongitude()).append(",")
                        .append(p.getLatitude()).append(",0 ");
            }

            kml.append("</coordinates></LineString>\n");
            kml.append("</Placemark>\n");
        }

        // ----- IMAGES -----
        for (MediaPoint p : capturedMedia) {
            if (p.isVideo) continue; // Skip videos for KMZ

            String fileName = new File(p.mediaPath).getName();

            kml.append("<Placemark>\n");
            kml.append("<name>Photo @ ").append(p.timestamp).append("</name>\n");

            kml.append("<description><![CDATA[");
            kml.append("<h3>Captured Photo</h3>");
            kml.append("<img src=\"images/")
                    .append(fileName)
                    .append("\" width=\"400\"/>");
            kml.append("]]></description>\n");

            kml.append("<Point><coordinates>")
                    .append(p.lon).append(",")
                    .append(p.lat).append(",0</coordinates></Point>\n");

// Optional: use a simple camera icon instead of photo
            kml.append("<Style><IconStyle>");
            kml.append("<scale>1.1</scale>");
            kml.append("<Icon><href>http://maps.google.com/mapfiles/kml/shapes/camera.png</href></Icon>");
            kml.append("</IconStyle></Style>\n");

            kml.append("</Placemark>\n");

        }

        kml.append("</Document>\n</kml>");
        return kml.toString();
    }
    private File createKmzFile() throws IOException {

        File kmzDir = new File(getExternalFilesDir(null), "kmz_temp");
        if (kmzDir.exists()) deleteRecursive(kmzDir);
        kmzDir.mkdirs();

        // 1. Write KML
        File kmlFile = new File(kmzDir, "doc.kml");
        FileWriter writer = new FileWriter(kmlFile);
        writer.write(buildTracksKml());
        writer.close();

        // 2. Copy images
        File imagesDir = new File(kmzDir, "images");
        imagesDir.mkdirs();

        for (MediaPoint p : capturedMedia) {
            if (p.isVideo) continue;

            File src = new File(p.mediaPath);
            File dst = new File(imagesDir, src.getName());
            copyFile(src, dst);
        }

        // 3. Zip to KMZ
        File kmzFile = new File(
                getExternalFilesDir(null),
                "GNSS_TRACE_" + System.currentTimeMillis() + ".kmz"
        );

        zipDirectory(kmzDir, kmzFile);

        return kmzFile;
    }
    private void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[1024];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
        }
    }


    private void zipDirectory(File sourceDir, File zipFile) throws IOException {
        ZipOutputStream zos = null;
        try {
            zos = new ZipOutputStream(new FileOutputStream(zipFile));

            for (File file : sourceDir.listFiles()) {
                zipFileRecursive(file, file.getName(), zos);
            }

        } finally {
            if (zos != null) {
                zos.finish();   // ⭐ IMPORTANT
                zos.close();    // ⭐ IMPORTANT
            }
        }
    }


    private void zipFileRecursive(File file, String entryName, ZipOutputStream zos)
            throws IOException {

        if (file.isDirectory()) {
            for (File child : file.listFiles()) {
                zipFileRecursive(child,
                        entryName + "/" + child.getName(),
                        zos);
            }
        } else {
            FileInputStream fis = new FileInputStream(file);
            zos.putNextEntry(new ZipEntry(entryName));
            byte[] buf = new byte[1024];
            int len;
            while ((len = fis.read(buf)) > 0) {
                zos.write(buf, 0, len);
            }
            zos.closeEntry();
            fis.close();
        }
    }

    private void deleteRecursive(File file) {
        if (file.isDirectory()) {
            for (File child : file.listFiles()) deleteRecursive(child);
        }
        file.delete();
    }
    private void downscaleImageTo2MP(File imageFile) throws IOException {

        final int TARGET_WIDTH = 1920;
        final int TARGET_HEIGHT = 1080;

        // ---------- Read EXIF orientation ----------
        ExifInterface exif = new ExifInterface(imageFile.getAbsolutePath());
        int orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
        );

        int rotationDegrees = 0;
        if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
            rotationDegrees = 90;
        } else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
            rotationDegrees = 180;
        } else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
            rotationDegrees = 270;
        }

        // ---------- Decode bounds ----------
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(imageFile.getAbsolutePath(), options);

        int photoW = options.outWidth;
        int photoH = options.outHeight;

        int scaleFactor = Math.max(
                photoW / TARGET_WIDTH,
                photoH / TARGET_HEIGHT
        );

        options.inJustDecodeBounds = false;
        options.inSampleSize = Math.max(1, scaleFactor);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;

        Bitmap bitmap = BitmapFactory.decodeFile(imageFile.getAbsolutePath(), options);
        if (bitmap == null) return;

        // ---------- Apply rotation if needed ----------
        if (rotationDegrees != 0) {
            Matrix matrix = new Matrix();
            matrix.postRotate(rotationDegrees);

            bitmap = Bitmap.createBitmap(
                    bitmap,
                    0,
                    0,
                    bitmap.getWidth(),
                    bitmap.getHeight(),
                    matrix,
                    true
            );
        }

        // ---------- Save corrected bitmap ----------
        FileOutputStream out = new FileOutputStream(imageFile);
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out);
        out.flush();
        out.close();

        bitmap.recycle();

        // ---------- Reset EXIF to NORMAL ----------
        exif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                String.valueOf(ExifInterface.ORIENTATION_NORMAL)
        );
        exif.saveAttributes();
    }
    private void saveSession(LoginResponse res) {

        SharedPreferences prefs =
                getSharedPreferences("auth", MODE_PRIVATE);

        prefs.edit()
                .putString("token", res.token)
                .putString("username", res.username)
                .putString("role", res.role)
                .apply();
    }

    private void testLoginApi() {

        AuthService authService = ApiClient
                .getClient()
                .create(AuthService.class);

        LoginRequest request = new LoginRequest(
                "admin",       // replace if needed
                "admin123"     // replace if needed
        );

        authService.login(request).enqueue(new Callback<LoginResponse>() {
            @Override
            public void onResponse(Call<LoginResponse> call, Response<LoginResponse> response) {

                if (response.isSuccessful()) {
                    LoginResponse res = response.body();

                    Log.d("LOGIN_TEST", "Success: " + res.token);

                    saveSession(res);

                } else {
                    Log.d("LOGIN_TEST", "Failed: " + response.code());
                }
            }

            @Override
            public void onFailure(Call<LoginResponse> call, Throwable t) {
                Log.e("LOGIN_TEST", "Error: " + t.getMessage());
            }
        });
    }


}
