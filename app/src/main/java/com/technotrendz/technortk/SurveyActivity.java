package com.technotrendz.technortk;
import android.view.WindowManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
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

import com.technotrendz.technortk.models.AssignmentTrackResponse;
import com.technotrendz.technortk.models.TrackPoint;
import com.technotrendz.technortk.network.ApiClient;
import com.technotrendz.technortk.network.AuthService;
import android.util.Log;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbDevice;
import java.io.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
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
import android.speech.tts.TextToSpeech;
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay;
import java.util.Locale;
import android.os.Build;
import android.app.PendingIntent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.FileOutputStream;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import android.view.View;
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
    private android.os.Handler followHandler = new android.os.Handler();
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
    TextView txtFixStatus;
    private static final int MODE_USB = 1;
    private static final int MODE_BLUETOOTH = 2;

    private int currentMode = -1;
    private boolean isGnssConnected = false;
    FloatingActionButton fabMain, fabStart, fabComplete, fabBreak, fabLogout, fabGallery;
    boolean isFabOpen = false;
    View layoutFabStart, layoutFabComplete, layoutFabBreak, layoutFabLogout, layoutFabGallery;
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
        // 🔥 LOGIN GUARD (ADD THIS)
        if (LoginViewsActivity.SESSION_TOKEN == null) {

            Intent i = new Intent(this, LoginViewsActivity.class);
            i.putExtra("from_usb", true);

            startActivity(i);
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Configuration.getInstance().load(
                getApplicationContext(),
                getSharedPreferences("osmdroid", MODE_PRIVATE)
        );

        String surveyName = getIntent().getStringExtra("surveyName");
        assignmentId = getIntent().getStringExtra("assignmentId");
        restoreConnectionMode();
        txtFixStatus = findViewById(R.id.txtFixStatus);
        title = findViewById(R.id.surveyTitle);
        TextView id = findViewById(R.id.assignmentId);

        connectGnssBtn = findViewById(R.id.connectGnssBtn);
        startBtn = findViewById(R.id.startRecordingBtn);
        completeBtn = findViewById(R.id.completeBtn);
        focusBtn = findViewById(R.id.btnFocusMap);
        breakBtn = findViewById(R.id.breakBtn);
        logoutBtn = findViewById(R.id.logoutBtn);
        captureBtn = findViewById(R.id.btnCaptureMedia);

        title.setText("Survey: " + surveyName);
        id.setText("Assignment ID: " + assignmentId);

        startBtn.setEnabled(false);
        startBtn.setOnClickListener(v -> {

            if (!hasValidFix) {
                Toast.makeText(this,
                        "Waiting for GNSS fix",
                        Toast.LENGTH_SHORT).show();
                return;
            }

            if (!isRecording) {
                startRecording();
                speak("रिकॉर्डिंग शुरू हो गई है");
            } else {
                isRecording = false;
                updateRecordingUI(false);
                speak("रिकॉर्डिंग बंद हो गई है");
            }
        });
        // 🔥 USB permission receiver
        IntentFilter filter = new IntentFilter("USB_PERMISSION");
        registerReceiver(usbPermissionReceiver, filter);
// 🔥 HANDLE USB AUTO-LAUNCH (ADD HERE)
        UsbDevice usbDevice = getIntent().getParcelableExtra(UsbManager.EXTRA_DEVICE);

        if (usbDevice != null) {
            Log.d("USB", "Launched via USB attach");

            currentMode = MODE_USB;
            selectedDeviceName = "USB GNSS";

            connectUsbDevice(usbDevice);
        }
        // 🔥 MAP SETUP
        map = findViewById(R.id.map);
        map.setMultiTouchControls(true);
        map.getController().setZoom(18.0);
// 🔥 ENABLE ROTATION GESTURE
        RotationGestureOverlay rotationGestureOverlay =
                new RotationGestureOverlay(map);

        rotationGestureOverlay.setEnabled(true);

        map.getOverlays().add(rotationGestureOverlay);
        // 🔥 DISABLE AUTO-FOLLOW WHEN USER TOUCHES MAP
        map.setOnTouchListener((v, event) -> {
            autoFollowEnabled = false;

            // 🔥 Re-enable auto-follow after 5 seconds
            followHandler.removeCallbacksAndMessages(null);
            followHandler.postDelayed(() -> autoFollowEnabled = true, 5000);

            return false;
        });
        liveMarker = new Marker(map);
        liveMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        map.getOverlays().add(liveMarker);

        // 🔥 BUTTONS
        connectGnssBtn.setOnClickListener(v -> showConnectionOptions());

        breakBtn.setOnClickListener(view -> {
            isOnBreak = !isOnBreak;

            if (isOnBreak) {
                breakBtn.setText("End Break");
                sendBreakStatus(true);
                speak("ब्रेक मोड चालू है");
            } else {
                breakBtn.setText("Break");
                sendBreakStatus(false);
                speak("ब्रेक मोड बंद है");
            }
        });

        logoutBtn.setOnClickListener(v -> performLogout());

        focusBtn.setOnClickListener(v -> {
            autoFollowEnabled = true;
            if (liveMarker.getPosition() != null) {
                map.getController().setZoom(19.5);
                updateNavigation(liveMarker.getPosition());
            }
        });

        completeBtn.setOnClickListener(v -> showCompleteConfirmation());
        fabMain = findViewById(R.id.fabMain);
        fabBreak = findViewById(R.id.fabBreak);
        fabLogout = findViewById(R.id.fabLogout);
        fabStart = findViewById(R.id.fabStart);
        fabComplete = findViewById(R.id.fabComplete);
        fabGallery = findViewById(R.id.fabGallery);
        layoutFabStart = findViewById(R.id.layoutFabStart);
        layoutFabComplete = findViewById(R.id.layoutFabComplete);
        layoutFabBreak = findViewById(R.id.layoutFabBreak);
        layoutFabLogout = findViewById(R.id.layoutFabLogout);
        layoutFabGallery = findViewById(R.id.layoutFabGallery);

        fabMain.setOnClickListener(v -> toggleFab());
        layoutFabStart.setOnClickListener(v -> startBtn.performClick());

        layoutFabComplete.setOnClickListener(v -> showCompleteConfirmation());

        layoutFabBreak.setOnClickListener(v -> breakBtn.performClick());

        layoutFabLogout.setOnClickListener(v -> performLogout());

        layoutFabGallery.setOnClickListener(v -> {
            Intent i = new Intent(SurveyActivity.this, GalleryActivity.class);
            i.putExtra("assignmentId", assignmentId);
            startActivity(i);
        });
        // 🔥 MEDIA
        photoLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                r -> { if (r.getResultCode() == RESULT_OK) saveMeta(false); });

        videoLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                r -> { if (r.getResultCode() == RESULT_OK) saveMeta(true); });

        captureBtn.setOnClickListener(v -> showCaptureDialog());

        findViewById(R.id.btnGallery).setOnClickListener(v -> {
            Intent i = new Intent(this, GalleryActivity.class);
            i.putExtra("assignmentId", assignmentId);
            startActivity(i);
        });

        // 🔥 LOAD EXISTING DATA (CORRECT PLACE)
        restoreSelectedDevice();
        loadAllMediaDots();
        loadSavedTracks();
        loadReferenceTrack();

        // 🔥 GNSS RECEIVER
        gnssReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {

                double lat = intent.getDoubleExtra("lat", 0);
                double lon = intent.getDoubleExtra("lon", 0);

// 🔥 Single source of truth
                final int fix = (lat == 0 || lon == 0)
                        ? 0
                        : intent.getIntExtra("fix", 0);


                int finalFix = fix;

                runOnUiThread(() -> {
                    if (currentMode == MODE_USB || currentMode == MODE_BLUETOOTH) {

                        if (finalFix == 4) {
                            txtFixStatus.setText("RTK FIX");
                            txtFixStatus.setTextColor(android.graphics.Color.parseColor("#2E7D32"));
                            hasValidFix = true;

                        } else if (finalFix == 5) {
                            txtFixStatus.setText("FLOAT");
                            txtFixStatus.setTextColor(android.graphics.Color.parseColor("#F9A825"));
                            hasValidFix = true;

                        } else if (finalFix > 0) {
                            txtFixStatus.setText("GPS");
                            txtFixStatus.setTextColor(android.graphics.Color.parseColor("#1565C0"));
                            hasValidFix = true;

                        } else {
                            txtFixStatus.setText("NO FIX");
                            txtFixStatus.setTextColor(android.graphics.Color.parseColor("#C62828"));
                            hasValidFix = false;
                        }
                    }
                });

                GeoPoint gp = new GeoPoint(lat, lon);
                liveMarker.setPosition(gp);

                if (autoFollowEnabled) updateNavigation(gp);

                if (isRecording && currentTrack != null) {
                    currentTrack.addPoint(gp);
                }

                map.invalidate();
            }
        };

        // 🔥 CONNECTION RECEIVER (FIXED BRACES)
        connectionReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {

                String status = intent.getStringExtra("status");

                if ("CONNECTED".equals(status)) {

                    updateConnectionUI();
                    startBtn.setEnabled(true);
                    playBeep(true);

                    if (currentMode == MODE_BLUETOOTH) {
                        String name = (selectedDeviceName != null) ? selectedDeviceName : "device";
                        speak("डिवाइस कनेक्ट हो गया " + name);
                    } else {
                        speak("यूएसबी जीएनएसएस कनेक्ट हो गया");
                    }

                } else if ("FAILED".equals(status)) {

                    showConnectionFailedUI();
                    playBeep(false);

                    if (currentMode == MODE_BLUETOOTH) {
                        String name = (selectedDeviceName != null) ? selectedDeviceName : "device";
                        speak(name + " कनेक्शन फेल हो गया");
                    } else {
                        speak("यूएसबी कनेक्शन फेल हो गया");
                    }

                } else if ("DISCONNECTED".equals(status)) {

                    showDisconnectedUI();
                    playBeep(false);

                    if (currentMode == MODE_BLUETOOTH) {
                        String name = (selectedDeviceName != null) ? selectedDeviceName : "device";
                        speak(name + " डिवाइस डिस्कनेक्ट हो गया");
                    } else {
                        speak("यूएसबी डिस्कनेक्ट हो गया");
                    }
                }
            }
        };

        // 🔥 TTS
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                Locale hindi = new Locale("hi", "IN");

                int result = tts.setLanguage(hindi);

                if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED) {

                    Log.e("TTS", "Hindi not supported, falling back to English");
                    tts.setLanguage(Locale.US);
                }
            }
        });
    }
    private void speak(String message) {
        if (tts != null) {
            tts.setSpeechRate(0.9f);   // slower = better clarity
            tts.setPitch(1.0f);        // natural voice
            tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "GNSS_TTS");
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
    private final BroadcastReceiver usbPermissionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if ("USB_PERMISSION".equals(intent.getAction())) {

                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);

                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {

                    if (device != null) {
                        connectUsbDevice(device); // retry connect
                    }

                } else {
                    Toast.makeText(context,
                            "USB permission denied",
                            Toast.LENGTH_SHORT).show();
                }
            }
        }
    };
    @Override
    protected void onDestroy() {
        super.onDestroy();
        unregisterReceiver(usbPermissionReceiver);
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
        restoreGnssUIState();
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
                -1,
                (dialog, which) -> {

                    selectedDevice = technoDevices.get(which);
                    selectedDeviceName = selectedDevice.getName();
                    selectedDeviceAddress = selectedDevice.getAddress();
                }
        );

        builder.setPositiveButton("Connect", (dialog, which) -> {

            if (selectedDevice != null) {

                Intent i = new Intent(this, GnssMockService.class);
                i.putExtra("mode", GnssMockService.MODE_BLUETOOTH); // 🔥 REQUIRED
                saveConnectionMode(MODE_BLUETOOTH);
                currentMode = MODE_BLUETOOTH;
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
                .setItems(new String[]{"Photo", "Video"}, (d, i) -> {

                    if (!hasCameraPermission()) {
                        cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA);
                        return;
                    }

                    openCamera(i == 1);
                })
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
        // 🔥 COMPRESS IMAGE
        if (!video && currentMediaFile != null && currentMediaFile.exists()) {
            // 🔥 SAFE IMAGE COMPRESSION
            if (!video && currentMediaFile != null && currentMediaFile.exists()) {
                try {

                    // Step 1: read dimensions only
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;

                    BitmapFactory.decodeFile(currentMediaFile.getAbsolutePath(), options);

                    // Step 2: calculate scale
                    int scale = 1;
                    int REQUIRED_SIZE = 1280;

                    while (options.outWidth / scale > REQUIRED_SIZE ||
                            options.outHeight / scale > REQUIRED_SIZE) {
                        scale *= 2;
                    }

                    // Step 3: decode scaled bitmap
                    BitmapFactory.Options options2 = new BitmapFactory.Options();
                    options2.inSampleSize = scale;

                    Bitmap bitmap = BitmapFactory.decodeFile(
                            currentMediaFile.getAbsolutePath(),
                            options2
                    );

                    // Step 4: compress
                    FileOutputStream out = new FileOutputStream(currentMediaFile);
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 40, out);
                    out.flush();
                    out.close();

                    Log.d("COMPRESS", "Compressed size: " +
                            (currentMediaFile.length() / 1024) + " KB");

                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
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

// 🔥 ADD THIS LOG HERE
            Log.d("KMZ_SIZE", "Final KMZ size MB: " +
                    (kmzFile.length() / (1024.0 * 1024.0)));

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
                            Toast.makeText(this,
                                    "Permission granted. Please select again.",
                                    Toast.LENGTH_SHORT).show();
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
        map.setMapOrientation(smooth);

        // ✅ Keep marker upright (like Google Maps)
        liveMarker.setRotation(0);

        // ✅ Offset camera (YOU ALREADY HAVE THIS METHOD)
        GeoPoint target = getNavigationOffsetPoint(gp);

        // ✅ Smooth camera follow
        map.getController().animateTo(target);

        previousPoint = gp;
    }
    private void showConnectionOptions() {

        new AlertDialog.Builder(this)
                .setTitle("Select Connection Type")
                .setItems(new String[]{"USB Device", "Bluetooth Device"}, (d, which) -> {

                    if (which == 0) {
                        showUsbDevicePicker();   // 🔥 NEW
                    } else {
                        showDevicePicker();      // existing Bluetooth
                    }
                })
                .show();
    }
    private void showUsbDevicePicker() {

        UsbManager usbManager = (UsbManager) getSystemService(USB_SERVICE);

        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();

        if (deviceList.isEmpty()) {
            Toast.makeText(this, "No USB devices found", Toast.LENGTH_LONG).show();
            return;
        }

        List<UsbDevice> devices = new ArrayList<>(deviceList.values());
        List<String> names = new ArrayList<>();

        for (UsbDevice d : devices) {
            names.add(
                    "VID:" + d.getVendorId() +
                            " PID:" + d.getProductId()
            );
        }

        new AlertDialog.Builder(this)
                .setTitle("Select USB Device")
                .setItems(names.toArray(new String[0]), (dialog, which) -> {

                    UsbDevice selectedDevice = devices.get(which);

                    connectUsbDevice(selectedDevice);   // 🔥 CONNECT
                })
                .show();
    }
    private void connectUsbDevice(UsbDevice device) {

        if (device == null) return;

        Log.d("USB", "Selected USB device: " + device);

        UsbManager usbManager = (UsbManager) getSystemService(USB_SERVICE);

        if (!usbManager.hasPermission(device)) {

            PendingIntent permissionIntent = PendingIntent.getBroadcast(
                    this,
                    0,
                    new Intent("USB_PERMISSION"),
                    PendingIntent.FLAG_IMMUTABLE
            );

            usbManager.requestPermission(device, permissionIntent);

            Toast.makeText(this,
                    "Grant USB permission and try again",
                    Toast.LENGTH_SHORT).show();

            return;
        }

        // 🔥 START SERVICE WITH USB DEVICE
        Intent i = new Intent(this, GnssMockService.class);
        i.putExtra("mode", GnssMockService.MODE_USB); // 🔥 REQUIRED
        saveConnectionMode(MODE_USB);
        currentMode = MODE_USB;
        selectedDeviceName = "USB GNSS";
        i.putExtra("usbDevice", device);
        startForegroundService(i);

    }
    private void toggleFab() {
        if (isFabOpen) {
            findViewById(R.id.layoutFabStart).setVisibility(View.GONE);
            findViewById(R.id.layoutFabComplete).setVisibility(View.GONE);
            findViewById(R.id.layoutFabBreak).setVisibility(View.GONE);
            findViewById(R.id.layoutFabLogout).setVisibility(View.GONE);
            findViewById(R.id.layoutFabGallery).setVisibility(View.GONE);
        } else {
            findViewById(R.id.layoutFabStart).setVisibility(View.VISIBLE);
            findViewById(R.id.layoutFabComplete).setVisibility(View.VISIBLE);
            findViewById(R.id.layoutFabBreak).setVisibility(View.VISIBLE);
            findViewById(R.id.layoutFabLogout).setVisibility(View.VISIBLE);
            findViewById(R.id.layoutFabGallery).setVisibility(View.VISIBLE);
        }
        isFabOpen = !isFabOpen;
    }
    private void restoreGnssUIState() {

        if (GnssStateHolder.isRunning) {

            updateConnectionUI();
            startBtn.setEnabled(true);

            txtFixStatus.setText("CONNECTED");
            txtFixStatus.setTextColor(
                    android.graphics.Color.parseColor("#2E7D32")
            );

        } else {

            showDisconnectedUI();
        }
    }
    private void saveConnectionMode(int mode) {
        getSharedPreferences("GNSS_PREFS", MODE_PRIVATE)
                .edit()
                .putInt("CONNECTION_MODE", mode)
                .apply();
    }

    private void restoreConnectionMode() {
        currentMode = getSharedPreferences("GNSS_PREFS", MODE_PRIVATE)
                .getInt("CONNECTION_MODE", -1);
    }
}
