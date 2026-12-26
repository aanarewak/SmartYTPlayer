package com.scanpro.smartyt.ui;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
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
import java.util.Locale;

public class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VideoViewHolder> {
    public static final int MODE_MOBILE = 0;
    public static final int MODE_TV = 1;
    public static final int MODE_SHORT = 2;
    public static final int MODE_RELATED = 3;
    public static final int MODE_TV_CARD = 4;
    public static final int MODE_TV_SHORT_CARD = 5;

    private static final int[] AVATAR_COLORS = {
            0xFFD32F2F, 0xFF1976D2, 0xFF388E3C, 0xFF7B1FA2,
            0xFF00796B, 0xFFF57C00, 0xFF455A64, 0xFFC2185B
    };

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
        } else if (viewType == MODE_RELATED) {
            layoutRes = R.layout.item_video_related;
        } else if (viewType == MODE_TV_CARD) {
            layoutRes = R.layout.item_video_tv_card;
        } else if (viewType == MODE_TV_SHORT_CARD) {
            layoutRes = R.layout.item_video_tv_short_card;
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
        String author = item.author != null ? item.author.trim() : "";
        String views = item.viewCountText != null ? item.viewCountText.trim() : "";
        if (!author.isEmpty()) {
            meta.append(author);
        }
        if (!views.isEmpty()) {
            if (meta.length() > 0) meta.append(" \u2022 ");
            meta.append(views);
        }
        holder.meta.setText(meta.length() > 0 ? meta.toString() : "YouTube");

        if (holder.avatar != null) {
            String src = !author.isEmpty() ? author : item.title;
            String initial = (src != null && !src.isEmpty())
                    ? src.substring(0, 1).toUpperCase(Locale.US) : "Y";
            holder.avatar.setText(initial);
            int color = pickAvatarColor(src != null ? src : "Y");
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(color);
            holder.avatar.setBackground(bg);
        }

        if (holder.avatarImg != null) {
            if (item.channelAvatarUrl != null && !item.channelAvatarUrl.isEmpty()) {
                holder.avatarImg.setVisibility(View.VISIBLE);
                Glide.with(holder.avatarImg.getContext())
                        .load(item.channelAvatarUrl)
                        .circleCrop()
                        .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                        .into(holder.avatarImg);
            } else {
                Glide.with(holder.avatarImg.getContext()).clear(holder.avatarImg);
                holder.avatarImg.setImageDrawable(null);
                holder.avatarImg.setVisibility(View.GONE);
            }
        }
        if (false) {
        }

        if (item.isLive) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText("LIVE");
            holder.badge.setBackgroundResource(R.drawable.bg_badge_live);
        } else if (item.isShort) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText("SHORT");
            holder.badge.setBackgroundResource(R.drawable.bg_badge_live);
        } else if (item.durationText != null && !item.durationText.isEmpty()) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(item.durationText);
            holder.badge.setBackgroundResource(R.drawable.bg_badge_dark);
        } else {
            holder.badge.setVisibility(View.GONE);
        }

        if (item.thumbnailUrl != null && !item.thumbnailUrl.isEmpty()) {
            int w = (mode == MODE_SHORT) ? 360 : (mode == MODE_TV_SHORT_CARD ? 270 : (mode == MODE_TV_CARD ? 400 : (mode == MODE_RELATED ? 320 : 480)));
            int h = (mode == MODE_SHORT) ? 640 : (mode == MODE_TV_SHORT_CARD ? 480 : (mode == MODE_TV_CARD ? 225 : (mode == MODE_RELATED ? 180 : 270)));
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

                View.OnClickListener openCh = v -> {
            if (item.author == null || item.author.trim().isEmpty() || "Shorts".equalsIgnoreCase(item.author)) return;
            android.content.Intent ci = new android.content.Intent(v.getContext(), com.scanpro.smartyt.ChannelActivity.class);
            ci.putExtra("CHANNEL_ID", item.channelId != null ? item.channelId : "");
            ci.putExtra("VIDEO_ID", item.videoId != null ? item.videoId : "");
            ci.putExtra("CHANNEL_NAME", item.author);
            ci.putExtra("CHANNEL_AVATAR", item.channelAvatarUrl != null ? item.channelAvatarUrl : "");
            v.getContext().startActivity(ci);
        };
        if (holder.avatar != null) holder.avatar.setOnClickListener(openCh);
        if (holder.avatarImg != null) holder.avatarImg.setOnClickListener(openCh);
        View btnMore = holder.itemView.findViewById(R.id.btn_more);
        if (btnMore != null) {
            btnMore.setOnClickListener(v -> {
                android.content.Context ctx = v.getContext();
                java.util.List<com.scanpro.smartyt.core.PlaylistHelper.PlaylistInfo> pls =
                        com.scanpro.smartyt.core.PlaylistHelper.getPlaylists(ctx);
                String[] choices = new String[pls.size() + 1];
                choices[0] = "+ Buat Playlist Baru";
                for (int i = 0; i < pls.size(); i++) {
                    choices[i + 1] = pls.get(i).name + " (" + pls.get(i).count + ")";
                }
                new android.app.AlertDialog.Builder(ctx)
                        .setTitle("Simpan ke Playlist")
                        .setItems(choices, (d, which) -> {
                            if (which == 0) {
                                final android.widget.EditText input = new android.widget.EditText(ctx);
                                input.setSingleLine(true);
                                input.setHint("Nama playlist");
                                new android.app.AlertDialog.Builder(ctx)
                                        .setTitle("Playlist Baru")
                                        .setView(input)
                                        .setPositiveButton("Simpan", (d2, w2) -> {
                                            String pid = com.scanpro.smartyt.core.PlaylistHelper.createPlaylist(
                                                    ctx, input.getText().toString());
                                            com.scanpro.smartyt.core.PlaylistHelper.addVideo(ctx, pid, item);
                                            android.widget.Toast.makeText(ctx, "Disimpan ke playlist baru", android.widget.Toast.LENGTH_SHORT).show();
                                        })
                                        .setNegativeButton("Batal", null)
                                        .show();
                            } else {
                                com.scanpro.smartyt.core.PlaylistHelper.PlaylistInfo picked = pls.get(which - 1);
                                boolean added = com.scanpro.smartyt.core.PlaylistHelper.addVideo(ctx, picked.id, item);
                                android.widget.Toast.makeText(ctx,
                                        added ? ("Ditambahkan ke " + picked.name) : "Sudah ada di playlist",
                                        android.widget.Toast.LENGTH_SHORT).show();
                            }
                        })
                        .show();
            });
        }
        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && listener != null) {
                listener.onItemClick(items.get(pos), pos);
            }
        });
    }

    public static int pickAvatarColor(String key) {
        int h = key != null ? key.hashCode() : 0;
        if (h == Integer.MIN_VALUE) h = 0;
        return AVATAR_COLORS[Math.abs(h) % AVATAR_COLORS.length];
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
        final TextView avatar;
        final ImageView avatarImg;

        VideoViewHolder(@NonNull View itemView, int viewType) {
            super(itemView);
            thumb = itemView.findViewById(R.id.iv_thumb);
            title = itemView.findViewById(R.id.tv_title);
            meta = itemView.findViewById(R.id.tv_meta);
            badge = itemView.findViewById(R.id.tv_badge);
            avatar = itemView.findViewById(R.id.tv_avatar);
            avatarImg = itemView.findViewById(R.id.iv_avatar);

            if (viewType == MODE_TV || viewType == MODE_TV_CARD || viewType == MODE_TV_SHORT_CARD) {
                final boolean bringFront = (viewType == MODE_TV);
                itemView.setOnFocusChangeListener((v, hasFocus) -> {
                    float scale = hasFocus ? (bringFront ? 1.04f : 1.05f) : 1.0f;
                    v.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                        v.setElevation(hasFocus ? 8f : 0f);
                    }
                    if (hasFocus && bringFront) {
                        v.bringToFront();
                    }
                });
            }
        }
    }
}