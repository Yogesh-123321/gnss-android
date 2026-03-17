package com.example.gnssbluetoothviewer;

import android.os.Bundle;
import android.util.Log;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import androidx.recyclerview.widget.GridLayoutManager;

public class GalleryActivity extends AppCompatActivity {

    private final List<GalleryItem> galleryItems = new ArrayList<>();
    private String assignmentId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery);

        assignmentId = getIntent().getStringExtra("assignmentId");

        RecyclerView recyclerView = findViewById(R.id.galleryRecycler);

        // 2-column grid
        recyclerView.setLayoutManager(new GridLayoutManager(this, 2));

        loadGalleryItems();

        // Sort newest first (by GNSS time)
        Collections.sort(
                galleryItems,
                (a, b) -> Long.compare(b.timestamp, a.timestamp)
        );

        Log.d("Gallery", "TOTAL ITEMS SHOWN = " + galleryItems.size());

        GalleryAdapter adapter = new GalleryAdapter(galleryItems);
        recyclerView.setAdapter(adapter);
    }

    /* ================= LOAD MEDIA ================= */

    private void loadGalleryItems() {

        galleryItems.clear();

        if (assignmentId == null) return;

        File baseDir = new File(
                getExternalFilesDir(null),
                "assignments/" + assignmentId
        );

        File imagesDir = new File(baseDir, "images");
        File videosDir = new File(baseDir, "videos");
        File metaDir = new File(baseDir, "meta");

        if (!metaDir.exists()) return;

        File[] metaFiles = metaDir.listFiles();
        if (metaFiles == null) return;

        for (File meta : metaFiles) {

            try {
                String mediaId = meta.getName().replace(".txt", "");

                MetaData m = readMeta(meta);

                File img = new File(imagesDir, "img_" + mediaId + ".jpg");
                File vid = new File(videosDir, "vid_" + mediaId + ".mp4");

                if (img.exists()) {

                    galleryItems.add(
                            new GalleryItem(
                                    img,
                                    false,
                                    m.lat,
                                    m.lon,
                                    m.gnssTime
                            )
                    );

                } else if (vid.exists()) {

                    galleryItems.add(
                            new GalleryItem(
                                    vid,
                                    true,
                                    m.lat,
                                    m.lon,
                                    m.gnssTime
                            )
                    );
                }

            } catch (Exception e) {
                Log.e("Gallery", "Meta parsing failed: " + meta.getName(), e);
            }
        }
    }

    /* ================= META PARSER ================= */

    private MetaData readMeta(File metaFile) {

        double lat = 0;
        double lon = 0;
        long gnssTime = 0;

        try (BufferedReader br = new BufferedReader(new FileReader(metaFile))) {

            String line;

            while ((line = br.readLine()) != null) {

                if (line.startsWith("Latitude:")) {
                    lat = Double.parseDouble(line.split(":")[1].trim());

                } else if (line.startsWith("Longitude:")) {
                    lon = Double.parseDouble(line.split(":")[1].trim());

                } else if (line.startsWith("GnssTime:")) {
                    gnssTime = Long.parseLong(line.split(":")[1].trim());
                }
            }

        } catch (Exception e) {
            Log.e("GalleryMeta", "Meta read failed: " + metaFile.getName(), e);
        }

        return new MetaData(lat, lon, gnssTime);
    }

    /* ================= HOLDER ================= */

    private static class MetaData {
        double lat, lon;
        long gnssTime;

        MetaData(double lat, double lon, long gnssTime) {
            this.lat = lat;
            this.lon = lon;
            this.gnssTime = gnssTime;
        }
    }
}
