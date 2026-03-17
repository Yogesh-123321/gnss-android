package com.example.gnssbluetoothviewer;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ThumbnailUtils;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.List;

public class GalleryAdapter extends RecyclerView.Adapter<GalleryAdapter.ViewHolder> {

    private final List<GalleryItem> items;

    public GalleryAdapter(List<GalleryItem> items) {
        this.items = items;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_gallery, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {

        GalleryItem item = items.get(position);
        File file = item.mediaFile;

        /* ================= IMAGE ================= */
        if (!item.isVideo) {

            holder.playIcon.setVisibility(View.GONE);

            // FIX: decode bitmap directly (works even without file extension)
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            holder.thumbnail.setImageBitmap(bitmap);
        }

        /* ================= VIDEO ================= */
        else {

            holder.playIcon.setVisibility(View.VISIBLE);

            Bitmap thumb = ThumbnailUtils.createVideoThumbnail(
                    file.getAbsolutePath(),
                    MediaStore.Video.Thumbnails.MINI_KIND
            );

            if (thumb != null) {
                holder.thumbnail.setImageBitmap(thumb);
            }
        }

        /* ================= GNSS INFO ================= */
        holder.info.setText(
                "Lat: " + item.latitude +
                        "\nLon: " + item.longitude +
                        "\nTime: " + formatTime(item.timestamp)

        );

        /* ================= CLICK → FULLSCREEN ================= */
        holder.itemView.setOnClickListener(v -> {

            Context context = v.getContext();
            Intent intent = new Intent(context, FullscreenViewerActivity.class);

            intent.putExtra("path", file.getAbsolutePath());
            intent.putExtra("isVideo", item.isVideo);
            intent.putExtra("lat", item.latitude);
            intent.putExtra("lon", item.longitude);
            intent.putExtra("time", item.timestamp);

            context.startActivity(intent);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    /* ================= VIEW HOLDER ================= */
    static class ViewHolder extends RecyclerView.ViewHolder {

        ImageView thumbnail;
        ImageView playIcon;
        TextView info;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            thumbnail = itemView.findViewById(R.id.imageThumb);
            playIcon = itemView.findViewById(R.id.playIcon);
            info = itemView.findViewById(R.id.gnssInfo);
        }
    }
    private String formatTime(long millis) {
        return new java.text.SimpleDateFormat(
                "dd-MM-yyyy HH:mm:ss",
                java.util.Locale.getDefault()
        ).format(new java.util.Date(millis));
    }

}
