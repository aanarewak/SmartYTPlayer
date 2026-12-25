package com.scanpro.smartyt.ui;

import android.graphics.drawable.ColorDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.scanpro.smartyt.R;
import com.scanpro.smartyt.core.VideoItem;
import java.util.ArrayList;
import java.util.List;

public class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VideoViewHolder> {
    public static final int MODE_MOBILE = 0;
    public static final int MODE_TV = 1;
    public static final int MODE_SHORT = 2;

    public interface OnItemClickListener {
        void onItemClick(VideoItem item, int position);
    }

    private final List<VideoItem> items = new ArrayList<>();
    private final OnItemClickListener listener;
    private final ColorDrawable placeholder = new ColorDrawable(0xFF222222);
    private int mode;

    public VideoAdapter(int initialMode, OnItemClickListener listener) {
        this.mode = initialMode;
        this.listener = listener;
    }

    public void setMode(int newMode) {
        if (this.mode != newMode) {
            this.mode = newMode;
            notifyDataSetChanged();
        }
    }

    public void setItems(List<VideoItem> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        return mode;
    }

    @NonNull
    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layoutRes;
        if (viewType == MODE_TV) {
            layoutRes = R.layout.item_video_tv;
        } else if (viewType == MODE_SHORT) {
            layoutRes = R.layout.item_video_short;
        } else {
            layoutRes = R.layout.item_video_mobile;
        }
        View v = LayoutInflater.from(parent.getContext()).inflate(layoutRes, parent, false);
        return new VideoViewHolder(v, viewType);
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        VideoItem item = items.get(position);
        holder.title.setText(item.title);

        StringBuilder meta = new StringBuilder();
        if (!item.author.isEmpty()) {
            meta.append(item.author);
        }
        if (!item.viewCountText.isEmpty()) {
            if (meta.length() > 0) meta.append("  |  ");
            meta.append(item.viewCountText);
        }
        holder.meta.setText(meta.length() > 0 ? meta.toString() : "YouTube");

        if (item.isLive) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText("LIVE");
            holder.badge.setBackgroundResource(R.drawable.bg_badge_live);
        } else if (item.isShort) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText("SHORT");
            holder.badge.setBackgroundResource(R.drawable.bg_badge_live);
        } else if (!item.durationText.isEmpty()) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(item.durationText);
            holder.badge.setBackgroundResource(R.drawable.bg_badge_dark);
        } else {
            holder.badge.setVisibility(View.GONE);
        }

        if (!item.thumbnailUrl.isEmpty()) {
            int w = (mode == MODE_SHORT) ? 360 : 480;
            int h = (mode == MODE_SHORT) ? 640 : 270;
            Glide.with(holder.thumb.getContext())
                    .load(item.thumbnailUrl)
                    .placeholder(placeholder)
                    .error(placeholder)
                    .centerCrop()
                    .override(w, h)
                    .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                    .into(holder.thumb);
        } else {
            Glide.with(holder.thumb.getContext()).clear(holder.thumb);
            holder.thumb.setImageDrawable(placeholder);
        }

        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && listener != null) {
                listener.onItemClick(items.get(pos), pos);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VideoViewHolder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView meta;
        final TextView badge;

        VideoViewHolder(@NonNull View itemView, int viewType) {
            super(itemView);
            thumb = itemView.findViewById(R.id.iv_thumb);
            title = itemView.findViewById(R.id.tv_title);
            meta = itemView.findViewById(R.id.tv_meta);
            badge = itemView.findViewById(R.id.tv_badge);

            if (viewType == MODE_TV) {
                itemView.setOnFocusChangeListener((v, hasFocus) -> {
                    float scale = hasFocus ? 1.04f : 1.0f;
                    v.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
                    if (hasFocus) {
                        v.bringToFront();
                    }
                });
            }
        }
    }
}