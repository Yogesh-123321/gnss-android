package com.example.gnssbluetoothviewer;
import android.view.WindowManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import org.osmdroid.config.Configuration;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import com.example.gnssbluetoothviewer.models.AssignmentTrackResponse;
import com.example.gnssbluetoothviewer.models.TrackPoint;
import com.example.gnssbluetoothviewer.network.ApiClient;
import com.example.gnssbluetoothviewer.network.AuthService;
import android.util.Log;

import java.io.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.example.gnssbluetoothviewer.models.TrackPoint;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import okhttp3.RequestBody;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import com.example.gnssbluetoothviewer.models.RecordedTrackRequest;
import com.example.gnssbluetoothviewer.GnssStateHolder;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;
import android.speech.tts.TextToSpeech;
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay;
import java.util.Locale;
import android.os.Build;

public class SurveyActivity extends AppCompatActivity {


    MapView map;
    Marker liveMarker;

    Polyline currentTrack = null;
    List<Polyline> trackSegments = new ArrayList<>();
    List<Polyline> referenceTracks = new ArrayList<>();

    private BroadcastReceiver gnssReceiver;

    String assignmentId;

    Button connectGnssBtn, startBtn, pauseBtn, completeBtn;
    ImageButton focusBtn;
    ImageButton captureBtn;

    BluetoothDevice selectedDevice = null;

    boolean autoFollowEnabled = true;
    boolean isRecording = false;

    /* MEDIA */
    private final List<MediaPoint> capturedMedia = new ArrayList<>();
    private File currentMediaFile;
    private long mediaId = 0;
    private long captureGnssTime = 0;

    private ActivityResultLauncher<Intent> photoLauncher;
    private ActivityResultLauncher<Intent> videoLauncher;
    /* ===== MEDIA SUPPORT ===== */
    private float lastBearing = 0f;
    private boolean hasBearing = false;
    private double lastLat = 0;
    private double lastLon = 0;
    private boolean hasValidFix = false;
    private static class MediaPoint {
        double lat;
        double lon;
        long mediaId;      // file identity
        long gnssTime;     // real device time
        boolean isVideo;
        String mediaPath;
        String description;
    }
    private BroadcastReceiver connectionReceiver;
    private String selectedDeviceAddress = null;
    private String selectedDeviceName = null;
    private long lastGnssTimeMillis = 0;
    private long sessionStartTime = 0;
    private File currentSegmentFile = null;
    private GeoPoint previousPoint = null;
    private float filteredBearing = 0f;
    private float currentOrientation = 0f;
    private double currentSpeedKmh = 0.0;
    Button breakBtn, logoutBtn;
    boolean isOnBreak = false;
    private TextToSpeech tts;
    int segmentIndex = 0;
    int totalSegments = 1;
    TextView title;
    private void playBeep(boolean connected) {
        ToneGenerator toneGen = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100);

        if (connected) {
            // Higher pitch short beep
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 200);
        } else {
            // Lower pitch longer beep
            toneGen.startTone(ToneGenerator.TONE_PROP_NACK, 400);
        }
    }
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_survey);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Configuration.getInstance().load(
                getApplicationContext(),
                getSharedPreferences("osmdroid", MODE_PRIVATE)
        );

        String surveyName = getIntent().getStringExtra("surveyName");
        assignmentId = getIntent().getStringExtra("assignmentId");


        title = findViewById(R.id.surveyTitle);
        TextView id = findViewById(R.id.assignmentId);

        connectGnssBtn = findViewById(R.id.connectGnssBtn);
        startBtn = findViewById(R.id.startRecordingBtn);
//        pauseBtn = findViewById(R.id.pauseBtn);
        completeBtn = findViewById(R.id.completeBtn);
        focusBtn = findViewById(R.id.btnFocusMap);

        title.setText(
                "Survey: " + surveyName +
                        "  (Segment " + (segmentIndex + 1) +
                        " / " + totalSegments + ")"
        );        id.setText("Assignment ID: " + assignmentId);

        startBtn.setEnabled(false);

        map = findViewById(R.id.map);
        map.setMultiTouchControls(true);
        map.getController().setZoom(18.0);
        map.setMaxZoomLevel(21.0);
        map.setMinZoomLevel(3.0);   // optional safety
        liveMarker = new Marker(map);
        liveMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        map.getOverlays().add(liveMarker);
        connectGnssBtn.setOnClickListener(v -> showDevicePicker());
        breakBtn = findViewById(R.id.breakBtn);
        logoutBtn = findViewById(R.id.logoutBtn);
        breakBtn.setOnClickListener(view -> {

            isOnBreak = !isOnBreak;

            if (isOnBreak) {

                breakBtn.setText("End Break");

                breakBtn.setBackgroundTintList(
                        android.content.res.ColorStateList.valueOf(
                                android.graphics.Color.parseColor("#ef4444")
                        )
                );

                sendBreakStatus(true);

                Toast.makeText(this,
                        "Break started",
                        Toast.LENGTH_SHORT).show();

            } else {

                breakBtn.setText("Break");

                breakBtn.setBackgroundTintList(
                        android.content.res.ColorStateList.valueOf(
                                android.graphics.Color.parseColor("#F59E0B")
                        )
                );

                sendBreakStatus(false);

                Toast.makeText(this,
                        "Break ended",
                        Toast.LENGTH_SHORT).show();
            }

        });
        logoutBtn.setOnClickListener(v -> {

            new AlertDialog.Builder(this)
                    .setTitle("Logout")
                    .setMessage("Are you sure you want to logout?")
                    .setIcon(android.R.drawable.ic_dialog_alert)

                    .setPositiveButton("Logout", (dialog, which) -> {
                        performLogout();
                    })

                    .setNegativeButton("Cancel", null)

                    .show();
        });

        startBtn.setOnClickListener(v -> {

            if (!hasValidFix) {
                Toast.makeText(this,
                        "Waiting for GNSS fix",
                        Toast.LENGTH_SHORT).show();
                return;
            }

            if (!isRecording) {

                GeoPoint lastPoint = getLastRecordedPoint();
                GeoPoint currentPoint = liveMarker.getPosition();

                if (lastPoint != null && currentPoint != null) {

                    float distance = distanceMeters(lastPoint, currentPoint);

                    if (distance > 5) {

                        boolean isAhead =
                                isUserAheadOfLastPoint(lastPoint, currentPoint);

                        if (isAhead) {

                            new AlertDialog.Builder(this)
                                    .setTitle("Start Position Warning")
                                    .setMessage(
                                            "You are " + (int) distance +
                                                    " meters ahead of the last recorded point.\n\n" +
                                                    "Continuing may cause missed track coverage.\n\n" +
                                                    "Do you want to continue?"
                                    )
                                    .setPositiveButton("Continue Anyway",
                                            (d, w) -> startRecording())
                                    .setNegativeButton("Cancel", null)
                                    .show();

                            return;
                        }
                    }
                }

                startRecording();
            } else {
                // 🔥 STOP RECORDING
                isRecording = false;

                updateRecordingUI(false);
            }
        });


//        pauseBtn.setOnClickListener(v -> isRecording = false);

        focusBtn.setOnClickListener(v -> {

            autoFollowEnabled = true;

            if (liveMarker.getPosition() != null) {

                // Reset orientation smoothly
                map.setMapOrientation(-filteredBearing);

                updateNavigation(liveMarker.getPosition());

                map.getController().setZoom(19.5);

            }
        });

        completeBtn.setOnClickListener(v -> showCompleteConfirmation());
        /* MEDIA launchers */
        photoLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                r -> { if (r.getResultCode() == RESULT_OK) saveMeta(false); });

        videoLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                r -> { if (r.getResultCode() == RESULT_OK) saveMeta(true); });
        map.setOnTouchListener((v, event) -> {
            autoFollowEnabled = false;
            return false;
        });
        captureBtn = findViewById(R.id.btnCaptureMedia);
        captureBtn.setOnClickListener(v -> {
                    if (!hasCameraPermission()) {
                        cameraPermissionLauncher.launch(
                                android.Manifest.permission.CAMERA
                        );
                    } else {
                        showCaptureDialog();
                    }
                });


//        findViewById(R.id.btnExportKmz)
//                .setOnClickListener(v -> exportKmz());
        findViewById(R.id.btnGallery)
                .setOnClickListener(v -> {
                    Intent i = new Intent(this, GalleryActivity.class);
                    i.putExtra("assignmentId", assignmentId);
                    startActivity(i);
                });
        restoreSelectedDevice();
        gnssReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {

                double lat = intent.getDoubleExtra("lat", 0);
                double lon = intent.getDoubleExtra("lon", 0);
                long time = intent.getLongExtra("time", 0);
                currentSpeedKmh = intent.getDoubleExtra("speed", 0.0);
                if (lat == 0 || lon == 0) return;

                lastLat = lat;
                lastLon = lon;
                lastGnssTimeMillis = time;
                hasValidFix = true;
                GnssStateHolder.update(lat, lon);
                GeoPoint gp = new GeoPoint(lat, lon);

// ✅ Always update marker
                liveMarker.setPosition(gp);

// ✅ Only follow when enabled (ONLY ONCE)
                if (autoFollowEnabled) {
                    updateNavigation(gp);
                }

// ✅ Recording logic stays same
                if (isRecording && currentTrack != null) {
                    currentTrack.addPoint(gp);
                    appendTrackPoint(gp);
                }

                map.invalidate();
            }
        };
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.US);
                tts.setSpeechRate(1.0f);
                tts.setPitch(1.0f);
            }
        });
        connectionReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {


                String status = intent.getStringExtra("status");

                if ("CONNECTED".equals(status)) {
                    updateConnectionUI();
                    startBtn.setEnabled(true);
                    speak("Device connected"+selectedDeviceName);

                } else if ("FAILED".equals(status)) {

                    showConnectionFailedUI();
                    speak(selectedDeviceName+"Connection failed");

                } else if ("DISCONNECTED".equals(status)) {

                    showDisconnectedUI();
                    speak(selectedDeviceName+"Device disconnected");
                }
            }
        };
        loadAllMediaDots();
        loadSavedTracks();
        loadReferenceTrack();
    }
    private void speak(String message) {
        if (tts != null) {
            tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, null);
        }
    }
    private void startRecording() {

        isRecording = true;

        sessionStartTime = lastGnssTimeMillis;

        startNewTrackSegment();

        updateRecordingUI(true);
    }
    private void showCompleteConfirmation() {

        if (isRecording) {
            Toast.makeText(this,
                    "Stop recording before completing assignment",
                    Toast.LENGTH_LONG).show();
            return;
        }

        double referenceMeters = getTotalReferenceLength();
        double recordedMeters = getTotalRecordedLength();

        double coverage = 0;

        if (referenceMeters > 0) {
            coverage = (recordedMeters / referenceMeters) * 100.0;
        }

        String message =
                "Reference Length: " +
                        String.format(Locale.US, "%.2f km",
                                referenceMeters / 1000.0) + "\n\n" +

                        "Recorded Length: " +
                        String.format(Locale.US, "%.2f km",
                                recordedMeters / 1000.0) + "\n\n" +

                        "Coverage: " +
                        String.format(Locale.US, "%.1f%%",
                                coverage) + "\n\n" +

                        "Once marked completed, this assignment " +
                        "cannot be reopened.\n\n" +
                        "Are you sure you want to continue?";

        new AlertDialog.Builder(this)
                .setTitle("Complete Assignment?")
                .setMessage(message)
                .setIcon(android.R.drawable.ic_dialog_alert)
                .setCancelable(false)
                .setPositiveButton("Yes, Complete",
                        (dialog, which) -> completeAssignment())
                .setNegativeButton("Cancel", null)
                .show();
    }
    @Override
    protected void onResume() {
        super.onResume();

        IntentFilter gnssFilter = new IntentFilter("GNSS_UPDATE_UI");
        IntentFilter connectionFilter = new IntentFilter("GNSS_CONNECTION_STATUS");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

            registerReceiver(
                    gnssReceiver,
                    gnssFilter,
                    Context.RECEIVER_NOT_EXPORTED
            );

            registerReceiver(
                    connectionReceiver,
                    connectionFilter,
                    Context.RECEIVER_NOT_EXPORTED
            );

        } else {

            registerReceiver(gnssReceiver, gnssFilter);
            registerReceiver(connectionReceiver, connectionFilter);
        }
    }
    private void showDisconnectedUI() {

        connectGnssBtn.setText("Connect GNSS");

        connectGnssBtn.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(
                        android.graphics.Color.parseColor("#1976D2")
                )
        );

        startBtn.setEnabled(false);

        if (isRecording) {
            isRecording = false;
            updateRecordingUI(false);
        }

        Toast.makeText(this,
                "GNSS device disconnected",
                Toast.LENGTH_LONG).show();
    }
    private void showConnectionFailedUI() {

        connectGnssBtn.setText("Connect GNSS");

        connectGnssBtn.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(
                        android.graphics.Color.parseColor("#1976D2")
                )
        );

        startBtn.setEnabled(false);

        Toast.makeText(this,
                "Device not ready for connection",
                Toast.LENGTH_LONG).show();
    }
    @Override
    protected void onPause() {
        super.onPause();

        unregisterReceiver(gnssReceiver);
        unregisterReceiver(connectionReceiver);
    }
    private void updateRecordingUI(boolean recording) {

        if (recording) {

            startBtn.setText("Stop Survey");

            startBtn.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(
                            android.graphics.Color.parseColor("#D32F2F")
                    )
            );

        } else {

            startBtn.setText("Start Survey");

            startBtn.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(
                            android.graphics.Color.parseColor("#2E7D32")
                    )
            );
        }
    }
    private void startNewTrackSegment() {

        currentTrack = new Polyline();
        currentTrack.setColor(android.graphics.Color.RED);
        currentTrack.setWidth(5f);

        map.getOverlays().add(currentTrack);
        trackSegments.add(currentTrack);

        try {
            File tracksDir = new File(getAssignmentDir(), "tracks");
            if (!tracksDir.exists()) tracksDir.mkdirs();

            currentSegmentFile = new File(
                    tracksDir,
                    "segment_" + System.currentTimeMillis() + ".csv"
            );

            currentSegmentFile.createNewFile();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }


    private void showDevicePicker() {

        if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN)
                        != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{
                            android.Manifest.permission.BLUETOOTH_CONNECT,
                            android.Manifest.permission.BLUETOOTH_SCAN
                    },
                    101
            );
            return;
        }

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) return;

        Set<BluetoothDevice> devices = adapter.getBondedDevices();

        List<BluetoothDevice> technoDevices = new ArrayList<>();
        List<String> names = new ArrayList<>();

        int checkedIndex = -1;

        for (BluetoothDevice d : devices) {
            if (d.getName() != null && d.getName().startsWith("TECHNO")) {

                technoDevices.add(d);
                names.add(d.getName());

                if (selectedDeviceAddress != null &&
                        d.getAddress().equals(selectedDeviceAddress)) {

                    checkedIndex = technoDevices.size() - 1;
                }
            }
        }

        if (technoDevices.isEmpty()) {
            Toast.makeText(this,
                    "No TECHNO GNSS devices found",
                    Toast.LENGTH_LONG).show();
            return;
        }

        AlertDialog.Builder builder =
                new AlertDialog.Builder(this);

        builder.setTitle("Select GNSS Device");

        builder.setSingleChoiceItems(
                names.toArray(new String[0]),
                checkedIndex,
                (dialog, which) -> {

                    selectedDevice = technoDevices.get(which);
                    selectedDeviceName = selectedDevice.getName();
                    selectedDeviceAddress = selectedDevice.getAddress();
                }
        );

        builder.setPositiveButton("Connect", (dialog, which) -> {

            if (selectedDevice != null) {

                Intent i = new Intent(this, GnssMockService.class);
                i.putExtra("device", selectedDevice);
                startForegroundService(i);

//                startBtn.setEnabled(true);

//                updateConnectionUI();

                saveSelectedDevice();
            }
        });

        builder.setNegativeButton("Cancel", null);

        builder.show();
    }
    private void updateConnectionUI() {

        if (selectedDeviceName != null) {

            connectGnssBtn.setText(
                    "Connected: " + selectedDeviceName
            );

            connectGnssBtn.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(
                            android.graphics.Color.parseColor("#2E7D32")
                    )
            );
        }
    }
    private void saveSelectedDevice() {

        SharedPreferences prefs =
                getSharedPreferences("GNSS_PREFS", MODE_PRIVATE);

        prefs.edit()
                .putString("DEVICE_NAME", selectedDeviceName)
                .putString("DEVICE_ADDRESS", selectedDeviceAddress)
                .apply();
    }
    private void restoreSelectedDevice() {

        SharedPreferences prefs =
                getSharedPreferences("GNSS_PREFS", MODE_PRIVATE);

        selectedDeviceName = prefs.getString("DEVICE_NAME", null);
        selectedDeviceAddress = prefs.getString("DEVICE_ADDRESS", null);

        if (selectedDeviceName != null) {

            // Show remembered device but NOT connected
            connectGnssBtn.setText(
                    "Connect GNSS (" + selectedDeviceName + ")"
            );

            connectGnssBtn.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(
                            android.graphics.Color.parseColor("#1976D2") // Blue
                    )
            );

            startBtn.setEnabled(false);
        }
    }
    private void loadReferenceTrack() {

        AuthService service =
                ApiClient.getClient().create(AuthService.class);

        service.getAssignmentTrack(
                "Bearer " + LoginViewsActivity.SESSION_TOKEN,
                assignmentId
        ).enqueue(new Callback<AssignmentTrackResponse>() {

            @Override
            public void onResponse(Call<AssignmentTrackResponse> call,
                                   Response<AssignmentTrackResponse> response) {

                Log.d("REF_DEBUG", "Response success: " + response.isSuccessful());

                if (!response.isSuccessful()) {
                    Log.d("REF_DEBUG", "Response code: " + response.code());
                    return;
                }

                if (response.body() == null) {
                    Log.d("REF_DEBUG", "Body is null");
                    return;
                }

                AssignmentTrackResponse data = response.body();
                segmentIndex = data.getSegmentIndex();
                totalSegments = data.getTotalSegments();
                title.setText(
                        "Segment " + (segmentIndex + 1) +
                                " / " + totalSegments
                );
                List<List<TrackPoint>> tracksToDraw;

                if (data.getSegmentReferenceTracks() != null &&
                        !data.getSegmentReferenceTracks().isEmpty()) {

                    // 🔥 SEGMENTED ASSIGNMENT
                    tracksToDraw = data.getSegmentReferenceTracks();

                } else {

                    // 🔥 NORMAL ASSIGNMENT (BACKWARD COMPATIBLE)
                    tracksToDraw = data.getReferenceTrack();
                }
                if (data.getReferenceTrack() == null) {
                    Log.d("REF_DEBUG", "Reference track null");
                    return;
                }

                Log.d("REF_DEBUG", "Reference segments: " + data.getReferenceTrack().size());

// Remove old polylines
                for (Polyline p : referenceTracks)
                    map.getOverlays().remove(p);

                referenceTracks.clear();

// 🔵 DRAW REFERENCE TRACK
                for (List<TrackPoint> segment : tracksToDraw) {
                    if (segment == null || segment.size() < 2) continue;

                    Polyline polyline = new Polyline();
                    polyline.setColor(android.graphics.Color.BLUE);
                    polyline.setWidth(6f);

                    List<GeoPoint> pts = new ArrayList<>();

                    for (TrackPoint tp : segment) {
                        pts.add(new GeoPoint(tp.getLat(), tp.getLon()));
                    }

                    polyline.setPoints(pts);

                    map.getOverlays().add(polyline);
                    referenceTracks.add(polyline);
                }

                map.invalidate();
                map.invalidate();
            }

            @Override
            public void onFailure(Call<AssignmentTrackResponse> call, Throwable t) {}
        });
    }
    private void sendBreakStatus(boolean onBreak) {

        AuthService service =
                ApiClient.getClient().create(AuthService.class);

        Map<String, Boolean> body = new HashMap<>();
        body.put("onBreak", onBreak);

        service.updateBreak(
                "Bearer " + LoginViewsActivity.SESSION_TOKEN,
                body
        ).enqueue(new Callback<Void>() {

            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {

                if (response.isSuccessful()) {
                    Log.d("BREAK", "Break status updated");
                } else {
                    Log.e("BREAK", "Server rejected break");
                }

            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {

                Log.e("BREAK", "Break API failed: " + t.getMessage());

            }
        });
    }
    private void performLogout() {

        // 1️⃣ Stop GNSS service (this triggers /devices/disconnect)
        Intent stopIntent = new Intent(this, GnssMockService.class);
        stopIntent.setAction(GnssMockService.ACTION_STOP_GNSS);
        startService(stopIntent);

        AuthService service =
                ApiClient.getClient().create(AuthService.class);

        // 2️⃣ Delay logout slightly so disconnect finishes
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> {

                    service.logout("Bearer " + LoginViewsActivity.SESSION_TOKEN)
                            .enqueue(new Callback<Void>() {

                                @Override
                                public void onResponse(Call<Void> call, Response<Void> response) {

                                    // 3️⃣ Clear session
                                    LoginViewsActivity.SESSION_TOKEN = null;
                                    LoginViewsActivity.SESSION_USERNAME = null;
                                    LoginViewsActivity.SESSION_ROLE = null;

                                    SharedPreferences prefs =
                                            getSharedPreferences("auth", MODE_PRIVATE);
                                    prefs.edit().clear().apply();

                                    // 4️⃣ Navigate to login
                                    Intent i = new Intent(
                                            SurveyActivity.this,
                                            LoginViewsActivity.class
                                    );

                                    i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                    startActivity(i);
                                }

                                @Override
                                public void onFailure(Call<Void> call, Throwable t) {

                                    Toast.makeText(
                                            SurveyActivity.this,
                                            "Logout failed",
                                            Toast.LENGTH_SHORT
                                    ).show();
                                }
                            });

                }, 900); // enough time for disconnect request
    }
    private void showCaptureDialog() {

        if (!hasValidFix) {
            Toast.makeText(this,
                    "Recording will start when GNSS fix is available",
                    Toast.LENGTH_SHORT).show();
        }

        mediaId = System.currentTimeMillis();   // stable ID
        captureGnssTime = lastGnssTimeMillis;   // actual GNSS time

        new AlertDialog.Builder(this)
                .setItems(new String[]{"Photo", "Video"},
                        (d, i) -> openCamera(i == 1))
                .show();
    }

    private void openCamera(boolean video) {
        try {
            File baseDir = new File(
                    getExternalFilesDir(null),
                    "assignments/" + assignmentId
            );

            File dir = new File(
                    baseDir,
                    video ? "videos" : "images"
            );



            if (!dir.exists()) dir.mkdirs();


            currentMediaFile = new File(
                    dir,
                    (video ? "vid_" : "img_") +
                            mediaId +
                            (video ? ".mp4" : ".jpg")

            );
            Log.d("CAMERA_PATH", currentMediaFile.getAbsolutePath());
            Uri uri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".provider",
                    currentMediaFile
            );

            Intent intent = new Intent(video ?
                    android.provider.MediaStore.ACTION_VIDEO_CAPTURE :
                    android.provider.MediaStore.ACTION_IMAGE_CAPTURE);

            intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            if (video) videoLauncher.launch(intent);
            else photoLauncher.launch(intent);

        } catch (Exception e) { }
    }

    private void saveMeta(boolean video) {
        GeoPoint pos = liveMarker.getPosition();
        if (pos == null) return;

        MediaPoint p = new MediaPoint();
        p.lat = pos.getLatitude();
        p.lon = pos.getLongitude();
        p.mediaId = mediaId;
        p.gnssTime = captureGnssTime;
        p.isVideo = video;
        p.mediaPath = currentMediaFile.getAbsolutePath();

        showDescriptionDialog(p);

        /* ===== WRITE META FILE (THIS WAS MISSING) ===== */

        try {
            File dir = new File(
                    getExternalFilesDir(null),
                    "assignments/" + assignmentId + "/meta"
            );


            if (!dir.exists()) dir.mkdirs();

            File meta = new File(dir, mediaId + ".txt");

            FileWriter w = new FileWriter(meta);
            w.write(
                    "Latitude:" + p.lat + "\n" +
                            "Longitude:" + p.lon + "\n" +
                            "GnssTime:" + captureGnssTime
            );

            w.close();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }



    private void addMediaDot(MediaPoint p) {
        Marker m = new Marker(map);
        m.setPosition(new GeoPoint(p.lat, p.lon));

        m.setIcon(getDrawable(
                p.isVideo ? R.drawable.dot_video : R.drawable.dot_image
        ));

        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);

        m.setOnMarkerClickListener((marker, mapView) -> {
            openMedia(p);
            return true;
        });

        map.getOverlays().add(m);
    }

    private void openMedia(MediaPoint p) {
        Intent intent = new Intent(this, FullscreenMediaActivity.class);
        intent.putExtra("mediaPath", p.mediaPath);
        intent.putExtra("isVideo", p.isVideo);
        intent.putExtra("lat", p.lat);
        intent.putExtra("lon", p.lon);
        intent.putExtra("time", p.gnssTime);
        startActivity(intent);
    }


//    private void exportKmz() {
//        try {
//            File kmz = createKmzFile();
//
//            Uri uri = FileProvider.getUriForFile(
//                    this,
//                    getPackageName() + ".provider",
//                    kmz
//            );
//
//            Intent share = new Intent(Intent.ACTION_SEND);
//            share.setType("application/vnd.google-earth.kmz");
//            share.putExtra(Intent.EXTRA_STREAM, uri);
//            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
//
//            startActivity(Intent.createChooser(share, "Share KMZ"));
//
//        } catch (Exception ignored) {}
//    }
    private File createKmzFile() throws IOException {

        System.out.println("MEDIA COUNT = " + capturedMedia.size());

        File kmzDir = new File(getExternalFilesDir(null), "kmz_temp");

        if (kmzDir.exists()) deleteRecursive(kmzDir);
        kmzDir.mkdirs();

        /* 1. WRITE KML */
        File kmlFile = new File(kmzDir, "doc.kml");

        FileWriter writer = new FileWriter(kmlFile);
        writer.write(buildTracksKml());
        writer.close();

        /* 2. CREATE MEDIA FOLDERS */

        File imagesDir = new File(kmzDir, "images");
        imagesDir.mkdirs();

        File videosDir = new File(kmzDir, "videos");
        videosDir.mkdirs();


        /* 3. COPY MEDIA FILES */

        for (MediaPoint p : capturedMedia) {

            File src = new File(p.mediaPath);

            if (!src.exists()) {
                Log.e("KMZ", "Missing media file: " + p.mediaPath);
                continue;
            }

            File dst;

            if (p.isVideo) {
                dst = new File(videosDir, src.getName());
            } else {
                dst = new File(imagesDir, src.getName());
            }

            try (InputStream in = new FileInputStream(src);
                 OutputStream out = new FileOutputStream(dst)) {

                byte[] buf = new byte[1024];
                int len;

                while ((len = in.read(buf)) > 0) {
                    out.write(buf, 0, len);
                }
            }
        }


        /* 4. CREATE KMZ */

        File kmzFile = new File(
                getExternalFilesDir(null),
                "SURVEY_" + System.currentTimeMillis() + ".kmz"
        );

        ZipOutputStream zos =
                new ZipOutputStream(new FileOutputStream(kmzFile));


        /* ADD KML */

        zipRecursive(kmlFile, "", zos);


        /* ADD IMAGES */

        File imagesFolder = new File(kmzDir, "images");
        if (imagesFolder.exists()) {
            zipRecursive(imagesFolder, "", zos);
        }


        /* ADD VIDEOS */

        File videosFolder = new File(kmzDir, "videos");
        if (videosFolder.exists()) {
            zipRecursive(videosFolder, "", zos);
        }


        zos.close();

        return kmzFile;
    }

    private void deleteRecursive(File file) {
        if (file.isDirectory()) {
            for (File child : file.listFiles()) deleteRecursive(child);
        }
        file.delete();
    }

    private void zipRecursive(File file, String parent, ZipOutputStream zos)
            throws IOException {

        String entryName = parent + file.getName();

        if (file.isDirectory()) {
            for (File child : file.listFiles()) {
                zipRecursive(child, entryName + "/", zos);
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


    private void completeAssignment() {

        try {

            // Build KMZ exactly like Export KMZ
            File kmzFile = createKmzFile();

            if (kmzFile == null || !kmzFile.exists()) {
                Toast.makeText(this,
                        "KMZ build failed",
                        Toast.LENGTH_LONG).show();
                return;
            }

            uploadKmzToServer(kmzFile);

        } catch (Exception e) {
            e.printStackTrace();
            Toast.makeText(this,
                    "Error building KMZ",
                    Toast.LENGTH_LONG).show();
        }
    }
    private void uploadKmzToServer(File kmzFile) {

        RequestBody requestFile =
                RequestBody.create(
                        kmzFile,
                        MediaType.parse("application/vnd.google-earth.kmz")
                );

        MultipartBody.Part body =
                MultipartBody.Part.createFormData(
                        "kmz",
                        kmzFile.getName(),
                        requestFile
                );

        AuthService service =
                ApiClient.getClient().create(AuthService.class);

        service.submitKmz(
                "Bearer " + LoginViewsActivity.SESSION_TOKEN,
                assignmentId,
                body
        ).enqueue(new Callback<Void>() {

            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {

                Log.d("KMZ_UPLOAD", "Code: " + response.code());

                if (response.isSuccessful()) {
                    Toast.makeText(
                            SurveyActivity.this,
                            "Assignment Submitted",
                            Toast.LENGTH_SHORT
                    ).show();
                    finish();
                } else {
                    Toast.makeText(
                            SurveyActivity.this,
                            "Failed: " + response.code(),
                            Toast.LENGTH_LONG
                    ).show();
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                Toast.makeText(
                        SurveyActivity.this,
                        "Upload error",
                        Toast.LENGTH_LONG
                ).show();
            }
        });
    }
    private boolean hasCameraPermission() {
        return checkSelfPermission(android.Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }
    private ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted) {
                            showCaptureDialog();
                        } else {
                            Toast.makeText(this,
                                    "Camera permission required",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
    private String buildTracksKml() {

        StringBuilder kml = new StringBuilder();

        kml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        kml.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n");
        kml.append("<Document>\n");

        /* ===== REFERENCE TRACKS (BLUE) ===== */

        for (Polyline ref : referenceTracks) {

            if (ref == null) continue;
            if (ref.getActualPoints() == null) continue;

            List<GeoPoint> pts = ref.getActualPoints();
            if (pts == null || pts.size() < 2) continue;

            kml.append("<Placemark>\n");
            kml.append("<name>Reference Track</name>\n");

            kml.append("<Style><LineStyle>");
            kml.append("<color>ffff0000</color>");
            kml.append("<width>6</width>");
            kml.append("</LineStyle></Style>\n");

            kml.append("<LineString><tessellate>1</tessellate><coordinates>\n");

            for (GeoPoint p : pts) {
                kml.append(p.getLongitude())
                        .append(",")
                        .append(p.getLatitude())
                        .append(",0 ");
            }

            kml.append("</coordinates></LineString>\n");
            kml.append("</Placemark>\n");
        }


        /* ===== RECORDED TRACKS ===== */

        for (Polyline segment : trackSegments) {

            if (segment == null) continue;
            if (segment.getActualPoints() == null) continue;
            if (segment.getActualPoints().size() < 2) continue;

            kml.append("<Placemark>\n");
            kml.append("<name>Recorded Track</name>\n");

            kml.append("<Style><LineStyle>");
            kml.append("<color>ff0000ff</color>"); // RED
            kml.append("<width>6</width>");
            kml.append("</LineStyle></Style>\n");

            kml.append("<LineString><tessellate>1</tessellate><coordinates>\n");

            for (GeoPoint p : segment.getActualPoints()) {

                kml.append(p.getLongitude())
                        .append(",")
                        .append(p.getLatitude())
                        .append(",0 ");
            }

            kml.append("</coordinates></LineString>\n");
            kml.append("</Placemark>\n");
        }


        /* ===== MEDIA (PHOTOS + VIDEOS) ===== */

        for (MediaPoint p : capturedMedia) {

            String fileName = new File(p.mediaPath).getName();

            kml.append("<Placemark>\n");

            if (p.isVideo) {
                kml.append("<name>Video @ ").append(p.gnssTime).append("</name>\n");
            } else {
                kml.append("<name>Photo @ ").append(p.gnssTime).append("</name>\n");
            }

            kml.append("<description><![CDATA[");

            if (p.isVideo) {

                kml.append("<video width=\"400\" controls>");
                kml.append("<source src=\"videos/")
                        .append(fileName)
                        .append("\" type=\"video/mp4\">");
                kml.append("</video><br/>");

            } else {

                kml.append("<img src=\"images/")
                        .append(fileName)
                        .append("\" width=\"400\"/><br/>");
            }

            if (p.description != null && !p.description.isEmpty()) {

                kml.append("<b>Description:</b> ")
                        .append(p.description);
            }

            kml.append("]]></description>\n");

            kml.append("<Point><coordinates>")
                    .append(p.lon)
                    .append(",")
                    .append(p.lat)
                    .append(",0</coordinates></Point>\n");

            kml.append("</Placemark>\n");
        }


        kml.append("</Document></kml>");

        return kml.toString();
    }

    private void loadAllMediaDots() {

        File root = new File(
                getExternalFilesDir(null),
                "assignments/" + assignmentId + "/meta"
        );

        if (!root.exists()) return;

        File[] files = root.listFiles();
        if (files == null) return;

        for (File meta : files) {
            MediaPoint p = parseMetaFile(meta);
            if (p != null) {
                capturedMedia.add(p);
                addMediaDot(p);
            }
        }

        map.invalidate();
    }

    private MediaPoint parseMetaFile(File metaFile) {
        try {

            BufferedReader br = new BufferedReader(new FileReader(metaFile));

            double lat = 0, lon = 0;
            long gnssTime = 0;
            String description = "";   // 🔥 NEW

            String line;
            while ((line = br.readLine()) != null) {

                if (line.startsWith("Latitude:"))
                    lat = Double.parseDouble(line.split(":")[1]);

                else if (line.startsWith("Longitude:"))
                    lon = Double.parseDouble(line.split(":")[1]);

                else if (line.startsWith("GnssTime:"))
                    gnssTime = Long.parseLong(line.split(":")[1]);

                else if (line.startsWith("Description:"))
                    description = line.substring("Description:".length()).trim();
            }

            br.close();

            if (lat == 0 || lon == 0) return null;

            MediaPoint p = new MediaPoint();
            p.lat = lat;
            p.lon = lon;
            p.description = description;   // 🔥 SET DESCRIPTION

            // Extract mediaId from filename
            String mediaName = metaFile.getName().replace(".txt", "");
            p.mediaId = Long.parseLong(mediaName);
            p.gnssTime = gnssTime;

            File baseDir = new File(
                    getExternalFilesDir(null),
                    "assignments/" + assignmentId
            );

            File img = new File(baseDir, "images/img_" + mediaName + ".jpg");
            File vid = new File(baseDir, "videos/vid_" + mediaName + ".mp4");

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


    private File getAssignmentDir() {
        File root = new File(getExternalFilesDir(null), "assignments");
        if (!root.exists()) root.mkdirs();

        File dir = new File(root, assignmentId);
        if (!dir.exists()) dir.mkdirs();

        return dir;
    }
    private void appendTrackPoint(GeoPoint gp) {

        if (currentSegmentFile == null) return;

        try {
            FileWriter fw = new FileWriter(currentSegmentFile, true);

            fw.write(
                    gp.getLatitude() + "," +
                            gp.getLongitude() + "," +
                            lastGnssTimeMillis + "\n"
            );

            fw.close();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    private List<List<TrackPoint>> buildRecordedTrack() {

        List<List<TrackPoint>> segments = new ArrayList<>();

        for (Polyline segment : trackSegments) {

            if (segment == null) continue;
            if (segment.getActualPoints() == null) continue;
            if (segment.getActualPoints().size() < 2) continue;

            List<TrackPoint> segmentPoints = new ArrayList<>();

            for (GeoPoint gp : segment.getActualPoints()) {

                segmentPoints.add(
                        new TrackPoint(
                                gp.getLatitude(),
                                gp.getLongitude()
                        )
                );
            }

            segments.add(segmentPoints);
        }

        return segments;
    }
    private void loadSavedTracks() {

        try {
            File tracksDir = new File(getAssignmentDir(), "tracks");

            if (!tracksDir.exists()) return;

            File[] files = tracksDir.listFiles();
            if (files == null) return;

            for (File f : files) {

                Polyline polyline = new Polyline();
                polyline.setColor(android.graphics.Color.RED);
                polyline.setWidth(5f);

                BufferedReader br = new BufferedReader(new FileReader(f));
                String line;

                while ((line = br.readLine()) != null) {

                    String[] parts = line.split(",");
                    if (parts.length < 2) continue;

                    double lat = Double.parseDouble(parts[0]);
                    double lon = Double.parseDouble(parts[1]);

                    polyline.addPoint(new GeoPoint(lat, lon));
                }

                br.close();

                if (polyline.getActualPoints().size() > 1) {
                    map.getOverlays().add(polyline);
                    trackSegments.add(polyline);
                }
            }

            map.invalidate();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    private float calculateBearing(GeoPoint from, GeoPoint to) {

        double lat1 = Math.toRadians(from.getLatitude());
        double lon1 = Math.toRadians(from.getLongitude());
        double lat2 = Math.toRadians(to.getLatitude());
        double lon2 = Math.toRadians(to.getLongitude());

        double dLon = lon2 - lon1;

        double y = Math.sin(dLon) * Math.cos(lat2);
        double x = Math.cos(lat1) * Math.sin(lat2) -
                Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon);

        return (float) Math.toDegrees(Math.atan2(y, x));
    }
    private void showDescriptionDialog(MediaPoint p) {

        EditText input = new EditText(this);
        input.setHint("Enter description");

        new AlertDialog.Builder(this)
                .setTitle(p.isVideo ? "Video Description" : "Photo Description")
                .setView(input)
                .setCancelable(false)
                .setPositiveButton("Save", (dialog, which) -> {

                    String desc = input.getText().toString().trim();
                    p.description = desc;

                    capturedMedia.add(p);
                    addMediaDot(p);

                    saveMetaToFile(p);

                })
                .setNegativeButton("Skip", (dialog, which) -> {

                    p.description = "";
                    capturedMedia.add(p);
                    addMediaDot(p);

                    saveMetaToFile(p);
                })
                .show();
    }
    private void saveMetaToFile(MediaPoint p) {
        try {
            File dir = new File(
                    getExternalFilesDir(null),
                    "assignments/" + assignmentId + "/meta"
            );

            if (!dir.exists()) dir.mkdirs();

            File meta = new File(dir, p.mediaId + ".txt");

            FileWriter w = new FileWriter(meta);
            w.write(
                    "Latitude:" + p.lat + "\n" +
                            "Longitude:" + p.lon + "\n" +
                            "GnssTime:" + p.gnssTime + "\n" +
                            "Description:" + p.description
            );

            w.close();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    private GeoPoint getLastRecordedPoint() {

        if (trackSegments.isEmpty()) return null;

        Polyline lastSegment =
                trackSegments.get(trackSegments.size() - 1);

        if (lastSegment.getActualPoints() == null ||
                lastSegment.getActualPoints().size() < 2)
            return null;

        List<GeoPoint> pts = lastSegment.getActualPoints();
        return pts.get(pts.size() - 1);
    }
    private float distanceMeters(GeoPoint a, GeoPoint b) {

        float[] result = new float[1];

        android.location.Location.distanceBetween(
                a.getLatitude(), a.getLongitude(),
                b.getLatitude(), b.getLongitude(),
                result
        );

        return result[0];
    }
    private boolean isUserAheadOfLastPoint(
            GeoPoint lastPoint,
            GeoPoint currentPoint) {

        Polyline lastSegment =
                trackSegments.get(trackSegments.size() - 1);

        List<GeoPoint> pts = lastSegment.getActualPoints();

        if (pts.size() < 2) return false;

        GeoPoint secondLast = pts.get(pts.size() - 2);

        // Direction vector (secondLast → last)
        double dx1 = lastPoint.getLatitude() - secondLast.getLatitude();
        double dy1 = lastPoint.getLongitude() - secondLast.getLongitude();

        // Vector (last → current)
        double dx2 = currentPoint.getLatitude() - lastPoint.getLatitude();
        double dy2 = currentPoint.getLongitude() - lastPoint.getLongitude();

        double dot = dx1 * dx2 + dy1 * dy2;

        return dot > 0;  // Ahead if positive
    }
    private double calculatePolylineLength(Polyline polyline) {

        if (polyline == null ||
                polyline.getActualPoints() == null ||
                polyline.getActualPoints().size() < 2)
            return 0;

        double total = 0;

        List<GeoPoint> pts = polyline.getActualPoints();

        for (int i = 1; i < pts.size(); i++) {

            float[] result = new float[1];

            android.location.Location.distanceBetween(
                    pts.get(i - 1).getLatitude(),
                    pts.get(i - 1).getLongitude(),
                    pts.get(i).getLatitude(),
                    pts.get(i).getLongitude(),
                    result
            );

            total += result[0];
        }

        return total; // meters
    }
    private double getTotalReferenceLength() {

        double total = 0;

        for (Polyline ref : referenceTracks) {
            total += calculatePolylineLength(ref);
        }

        return total;
    }
    private double getTotalRecordedLength() {

        double total = 0;

        for (Polyline segment : trackSegments) {
            total += calculatePolylineLength(segment);
        }

        return total;
    }
    private GeoPoint getNavigationOffsetPoint(GeoPoint gp) {

        double distanceMeters = 60; // adjust if needed

        double bearingRad = Math.toRadians(filteredBearing);

        double dLat = -(distanceMeters / 111111.0) * Math.cos(bearingRad);
        double dLon = -(distanceMeters / (111111.0 * Math.cos(Math.toRadians(gp.getLatitude())))) * Math.sin(bearingRad);

        return new GeoPoint(
                gp.getLatitude() + dLat,
                gp.getLongitude() + dLon
        );
    }
    private float smoothBearing(float newBearing) {

        if (!hasBearing) {
            lastBearing = newBearing;
            hasBearing = true;
            return newBearing;
        }

        float diff = newBearing - lastBearing;

        if (diff > 180) diff -= 360;
        if (diff < -180) diff += 360;

        float alpha = 0.15f;

        lastBearing = lastBearing + alpha * diff;

        return lastBearing;
    }
    private void updateNavigation(GeoPoint gp) {

        if (previousPoint == null) {
            previousPoint = gp;
            return;
        }

        float rawBearing = calculateBearing(previousPoint, gp);

        // Ignore jitter when slow
        if (currentSpeedKmh < 1.5) {
            rawBearing = lastBearing;
        }

        float smooth = smoothBearing(rawBearing);

        filteredBearing = smooth;

        // ✅ Rotate map
        map.setMapOrientation(360 - smooth);

        // ✅ Keep marker upright (like Google Maps)
        liveMarker.setRotation(0);

        // ✅ Offset camera (YOU ALREADY HAVE THIS METHOD)
        GeoPoint target = getNavigationOffsetPoint(gp);

        // ✅ Smooth camera follow
        map.getController().animateTo(target);

        previousPoint = gp;
    }
}
