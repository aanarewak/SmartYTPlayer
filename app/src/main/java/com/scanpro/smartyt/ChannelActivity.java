package com.scanpro.smartyt;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.scanpro.smartyt.core.ChannelExtractor;
import com.scanpro.smartyt.core.HistoryHelper;
import com.scanpro.smartyt.core.VideoItem;
import com.scanpro.smartyt.player.PlayerActivity;
import com.scanpro.smartyt.player.PlayerService;
import com.scanpro.smartyt.ui.UiIconDrawable;
import com.scanpro.smartyt.ui.VideoAdapter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChannelActivity extends AppCompatActivity {
    private static final int TAB_VIDEOS = 0;
    private static final int TAB_SHORTS = 1;
    private static final int TAB_LIVE = 2;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler miniHandler = new Handler(Looper.getMainLooper());

    private TextView tvTopTitle, tvName, tvHandle, tvStats, tvDesc, tvEmpty;
    private TextView tabVideos, tabShorts, tabLive;
    private ImageView ivBanner, ivAvatar;
    private ProgressBar pbLoading;
    private RecyclerView rvVideos;
    private VideoAdapter adapter;

    private View miniPlayer;
    private ImageView miniThumb, miniBtnPlay, miniBtnClose;
    private TextView miniTitle, miniAuthor;
    private ProgressBar miniProgress;
    private UiIconDrawable miniPlayIcon, miniPauseIcon;
    private String lastMiniVideoId = "";

    private final Runnable miniPollRunnable = new Runnable() {
        @Override
        public void run() {
            syncMiniPlayer();
            miniHandler.postDelayed(this, 500);
        }
    };

    private String channelId = "";
    private String sourceVideoId = "";
    private String channelNameHint = "";
    private String avatarHint = "";
    private String videosParams = ChannelExtractor.PARAMS_VIDEOS;
    private String shortsParams = ChannelExtractor.PARAMS_SHORTS;
    private String liveParams = ChannelExtractor.PARAMS_LIVE;
    private int currentTab = TAB_VIDEOS;
    private boolean descExpanded = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_channel);

        ImageButton btnBack = findViewById(R.id.btn_ch_back);
        tvTopTitle = findViewById(R.id.tv_ch_topbar_title);
        ivBanner = findViewById(R.id.iv_ch_banner);
        ivAvatar = findViewById(R.id.iv_ch_avatar);
        tvName = findViewById(R.id.tv_ch_name);
        tvHandle = findViewById(R.id.tv_ch_handle);
        tvStats = findViewById(R.id.tv_ch_stats);
        tvDesc = findViewById(R.id.tv_ch_desc);
        tvEmpty = findViewById(R.id.tv_ch_empty);
        pbLoading = findViewById(R.id.pb_ch_loading);
        rvVideos = findViewById(R.id.rv_ch_videos);
        tabVideos = findViewById(R.id.tab_ch_videos);
        tabShorts = findViewById(R.id.tab_ch_shorts);
        tabLive = findViewById(R.id.tab_ch_live);

        bindMiniPlayer();

        Intent i = getIntent();
        if (i != null) {
            channelId = safe(i.getStringExtra("CHANNEL_ID"));
            sourceVideoId = safe(i.getStringExtra("VIDEO_ID"));
            channelNameHint = safe(i.getStringExtra("CHANNEL_NAME"));
            avatarHint = safe(i.getStringExtra("CHANNEL_AVATAR"));
        }

        tvTopTitle.setText(channelNameHint.isEmpty() ? "Channel" : channelNameHint);
        tvName.setText(channelNameHint);
        if (!avatarHint.isEmpty()) {
            Glide.with(this).load(avatarHint).circleCrop().into(ivAvatar);
        }

        btnBack.setOnClickListener(v -> finish());
        tvDesc.setOnClickListener(v -> {
            descExpanded = !descExpanded;
            tvDesc.setMaxLines(descExpanded ? 20 : 2);
        });

        adapter = new VideoAdapter(VideoAdapter.MODE_MOBILE, (item, position) -> {
            if (item == null || item.videoId.isEmpty()) return;
            Intent playIntent = new Intent(this, MainActivity.class);
            playIntent.setAction("com.scanpro.smartyt.CH_PLAY_" + item.videoId + "_" + System.nanoTime());
            playIntent.putExtra("PLAY_VIDEO_ID", item.videoId);
            playIntent.putExtra("PLAY_TITLE", item.title);
            playIntent.putExtra("PLAY_AUTHOR", item.author);
            playIntent.putExtra("PLAY_AVATAR", item.channelAvatarUrl);
            playIntent.putExtra("PLAY_CHANNEL_ID", item.channelId);
            playIntent.putExtra("PLAY_IS_SHORT", item.isShort);
            playIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(playIntent);
        });
        rvVideos.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
        ViewCompat.setNestedScrollingEnabled(rvVideos, false);
        rvVideos.setAdapter(adapter);

        tabVideos.setOnClickListener(v -> loadTab(TAB_VIDEOS));
        tabShorts.setOnClickListener(v -> loadTab(TAB_SHORTS));
        tabLive.setOnClickListener(v -> loadTab(TAB_LIVE));

        updateTabStyles();
        loadTab(TAB_VIDEOS);
    }

    private void bindMiniPlayer() {
        miniPlayer = findViewById(R.id.ch_mini_player);
        miniThumb = findViewById(R.id.ch_mini_thumb);
        miniTitle = findViewById(R.id.ch_mini_title);
        miniAuthor = findViewById(R.id.ch_mini_author);
        miniBtnPlay = findViewById(R.id.ch_mini_btn_play);
        miniBtnClose = findViewById(R.id.ch_mini_btn_close);
        miniProgress = findViewById(R.id.ch_mini_progress);

        miniPlayIcon = new UiIconDrawable(UiIconDrawable.PLAY, 0xFFFFFFFF);
        miniPauseIcon = new UiIconDrawable(UiIconDrawable.PAUSE, 0xFFFFFFFF);
        miniBtnPlay.setImageDrawable(miniPauseIcon);
        miniBtnClose.setImageDrawable(new UiIconDrawable(UiIconDrawable.CLOSE, 0xFFCCCCCC));

        miniPlayer.setOnClickListener(v -> {
            Intent pi = new Intent(ChannelActivity.this, PlayerActivity.class);
            pi.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(pi);
        });
        miniBtnPlay.setOnClickListener(v -> {
            PlayerService svc = PlayerService.getActiveInstance();
            if (svc != null) {
                svc.smartTogglePlayPause();
                syncMiniPlayer();
            }
        });
        miniBtnClose.setOnClickListener(v -> {
            PlayerService svc = PlayerService.getActiveInstance();
            if (svc != null) {
                svc.stopPlayback();
            }
            miniPlayer.setVisibility(View.GONE);
            lastMiniVideoId = "";
        });
    }

    private void syncMiniPlayer() {
        if (!isAlive() || miniPlayer == null) return;
        PlayerService svc = PlayerService.getActiveInstance();
        if (svc == null || !svc.hasActivePlayback()) {
            if (miniPlayer.getVisibility() != View.GONE) {
                miniPlayer.setVisibility(View.GONE);
            }
            lastMiniVideoId = "";
            return;
        }
        PlayerService.QueueItem cur = svc.getCurrentItem();
        if (cur == null) return;
        if (miniPlayer.getVisibility() != View.VISIBLE) {
            miniPlayer.setVisibility(View.VISIBLE);
        }
        miniTitle.setText(cur.title != null ? cur.title : "");
        miniAuthor.setText(cur.author != null ? cur.author : "");

        String vid = cur.videoId != null ? cur.videoId : "";
        if (!vid.isEmpty() && !vid.equals(lastMiniVideoId)) {
            lastMiniVideoId = vid;
            Glide.with(this)
                    .load("https://i.ytimg.com/vi/" + vid + "/mqdefault.jpg")
                    .centerCrop()
                    .into(miniThumb);
        }

        SimpleExoPlayer p = svc.getPlayer();
        boolean playing = p != null && p.getPlayWhenReady();
        miniBtnPlay.setImageDrawable(playing ? miniPauseIcon : miniPlayIcon);
        if (cur.isLive) {
            miniProgress.setProgress(1000);
        } else if (p != null && p.getDuration() > 0) {
            long pos = Math.max(0L, p.getCurrentPosition());
            int pct = (int) Math.min(1000L, (pos * 1000L) / p.getDuration());
            miniProgress.setProgress(pct);
        } else {
            miniProgress.setProgress(0);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        miniHandler.removeCallbacks(miniPollRunnable);
        syncMiniPlayer();
        miniHandler.postDelayed(miniPollRunnable, 500);
    }

    @Override
    protected void onPause() {
        miniHandler.removeCallbacks(miniPollRunnable);
        super.onPause();
    }

    private boolean isAlive() {
        if (isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            return !isDestroyed();
        }
        return true;
    }

    private void updateTabStyles() {
        styleTab(tabVideos, currentTab == TAB_VIDEOS);
        styleTab(tabShorts, currentTab == TAB_SHORTS);
        styleTab(tabLive, currentTab == TAB_LIVE);
    }

    private void styleTab(TextView tv, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(40f);
        bg.setColor(active ? Color.WHITE : Color.parseColor("#272727"));
        tv.setBackground(bg);
        tv.setTextColor(active ? Color.parseColor("#0F0F0F") : Color.WHITE);
    }

    private void loadTab(final int tab) {
        currentTab = tab;
        updateTabStyles();
        pbLoading.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);
        adapter.setItems(null);

        final String reqParams = (tab == TAB_SHORTS) ? shortsParams : (tab == TAB_LIVE ? liveParams : videosParams);
        final boolean isShorts = (tab == TAB_SHORTS);

        executor.execute(() -> {
            try {
                if (!channelId.startsWith("UC")) {
                    channelId = ChannelExtractor.resolveChannelId(channelId, sourceVideoId, channelNameHint);
                }
                if (!channelId.startsWith("UC")) {
                    runOnUiThread(() -> {
                        if (!isAlive()) return;
                        pbLoading.setVisibility(View.GONE);
                        tvEmpty.setText("Channel tidak ditemukan.");
                        tvEmpty.setVisibility(View.VISIBLE);
                    });
                    return;
                }
                final ChannelExtractor.ChannelPage page = ChannelExtractor.fetchChannelPage(channelId, reqParams, isShorts);
                final List<VideoItem> clean = HistoryHelper.dedupeExcluding(page.videos, "");
                videosParams = page.videosParams;
                shortsParams = page.shortsParams;
                liveParams = page.liveParams;

                runOnUiThread(() -> {
                    if (!isAlive()) return;
                    pbLoading.setVisibility(View.GONE);
                    if (!page.title.isEmpty()) {
                        tvTopTitle.setText(page.title);
                        tvName.setText(page.title);
                    }
                    tvHandle.setText(page.handle);
                    tvHandle.setVisibility(page.handle.isEmpty() ? View.GONE : View.VISIBLE);
                    tvStats.setText(page.stats);
                    tvStats.setVisibility(page.stats.isEmpty() ? View.GONE : View.VISIBLE);
                    if (!page.description.isEmpty()) {
                        tvDesc.setText(page.description.trim());
                        tvDesc.setVisibility(View.VISIBLE);
                    }
                    if (!page.avatarUrl.isEmpty()) {
                        Glide.with(this).load(page.avatarUrl).circleCrop().into(ivAvatar);
                    }
                    if (!page.bannerUrl.isEmpty()) {
                        ivBanner.setVisibility(View.VISIBLE);
                        Glide.with(this).load(page.bannerUrl).centerCrop().into(ivBanner);
                    }
                    adapter.setMode(isShorts ? VideoAdapter.MODE_SHORT : VideoAdapter.MODE_MOBILE);
                    adapter.setItems(clean);
                    tvEmpty.setText("Belum ada konten di tab ini.");
                    tvEmpty.setVisibility(clean.isEmpty() ? View.VISIBLE : View.GONE);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isAlive()) return;
                    pbLoading.setVisibility(View.GONE);
                    tvEmpty.setText("Gagal memuat channel: " + e.getMessage());
                    tvEmpty.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private static String safe(String s) {
        return s != null ? s.trim() : "";
    }

    @Override
    protected void onDestroy() {
        miniHandler.removeCallbacks(miniPollRunnable);
        super.onDestroy();
        executor.shutdownNow();
    }
}