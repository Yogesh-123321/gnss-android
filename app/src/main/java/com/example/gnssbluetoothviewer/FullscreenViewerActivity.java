package com.example.gnssbluetoothviewer;

import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class FullscreenViewerActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fullscreen_viewer);

        ImageView imageView = findViewById(R.id.fullscreenImage);
        VideoView videoView = findViewById(R.id.fullVideo);
        TextView infoText = findViewById(R.id.infoText);

        // Intent data
        String path = getIntent().getStringExtra("path");
        boolean isVideo = getIntent().getBooleanExtra("isVideo", false);
        double lat = getIntent().getDoubleExtra("lat", 0.0);
        double lon = getIntent().getDoubleExtra("lon", 0.0);
        long time = getIntent().getLongExtra("time", 0L);

        if (path == null) {
            finish();
            return;
        }

        Uri uri = Uri.fromFile(new File(path));

        if (isVideo) {
            // 🎥 VIDEO MODE
            imageView.setVisibility(View.GONE);
            videoView.setVisibility(View.VISIBLE);

            videoView.setVideoURI(uri);

            MediaController controller = new MediaController(this);
            controller.setAnchorView(videoView);
            videoView.setMediaController(controller);

            videoView.setOnPreparedListener(mp -> videoView.start());

        } else {
            // 🖼 IMAGE MODE
            videoView.setVisibility(View.GONE);
            imageView.setVisibility(View.VISIBLE);
            imageView.setImageURI(uri);
        }

        infoText.setText(
                "Lat: " + lat + "\n" +
                        "Lon: " + lon + "\n" +
                        "Time: " + formatTime(time)
        );
    }

    private String formatTime(long millis) {
        return new SimpleDateFormat(
                "dd MMM yyyy, HH:mm:ss",
                Locale.getDefault()
        ).format(new Date(millis));
    }
}
