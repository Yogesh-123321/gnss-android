package com.example.gnssbluetoothviewer;

import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class FullscreenMediaActivity extends AppCompatActivity {

    ImageView fullImageView;
    VideoView fullVideoView;
    TextView textLat, textLon, textTime;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fullscreen_media);

        fullImageView = findViewById(R.id.fullImageView);
        fullVideoView = findViewById(R.id.fullVideoView);
        textLat = findViewById(R.id.textLat);
        textLon = findViewById(R.id.textLon);
        textTime = findViewById(R.id.textTime);

        // ===== READ INTENT DATA =====
        String mediaPath = getIntent().getStringExtra("mediaPath");
        boolean isVideo = getIntent().getBooleanExtra("isVideo", false);
        double lat = getIntent().getDoubleExtra("lat", 0.0);
        double lon = getIntent().getDoubleExtra("lon", 0.0);
        long time = getIntent().getLongExtra("time", 0L);

        // ===== DISPLAY GNSS DATA =====
        textLat.setText("Latitude: " + lat);
        textLon.setText("Longitude: " + lon);

        if (time != 0) {
            String formatted =
                    new SimpleDateFormat("HH:mm:ss  dd-MM-yyyy",
                            Locale.getDefault())
                            .format(new Date(time));
            textTime.setText("Time: " + formatted);
        } else {
            textTime.setText("Time: N/A");
        }

        if (mediaPath == null) return;

        Uri uri = Uri.fromFile(new File(mediaPath));

        // ===== DISPLAY MEDIA =====
        if (isVideo) {
            fullImageView.setVisibility(View.GONE);
            fullVideoView.setVisibility(View.VISIBLE);

            fullVideoView.setVideoURI(uri);
            fullVideoView.start();
        } else {
            fullVideoView.setVisibility(View.GONE);
            fullImageView.setVisibility(View.VISIBLE);

            fullImageView.setImageURI(uri);
        }
    }
}
