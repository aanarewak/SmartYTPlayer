package com.scanpro.smartyt.player;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.util.Rational;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.ui.PlayerView;
import com.scanpro.smartyt.R;
import com.scanpro.smartyt.core.FeedCache;
import com.scanpro.smartyt.core.HistoryHelper;
import com.scanpro.smartyt.core.InnerTubeExtractor;
import com.scanpro.smartyt.core.ResolvedStream;
import com.scanpro.smartyt.core.VideoItem;
import com.scanpro.smartyt.ui.UiIconDrawable;
import com.scanpro.smartyt.ui.VideoAdapter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlayerActivity extends AppCompatActivity implements PlayerService.PlaybackListener {
    private static final String PREFS_NAME = "smartyt_prefs";
    private static final String KEY_UI_MODE = "ui_mode_override";

    private View playerContainer;
    private PlayerView playerView;
    private ProgressBar progressLoading;
    private View topBar;
    private ImageView btnBack;
    private ImageView btnFullscreen;
    private TextView tvTitle;
    private TextView tvLiveBadge;
    private TextView btnChannel;
    private TextView btnQuality;
    private TextView btnAutoplay;
    private TextView btnAudioOnly;
    private TextView btnPip;
    private TextView btnStop;

    private ScrollView watchMetaContainer;
    private TextView tvWatchTitle;
    private TextView tvWatchAvatar;
    private ImageView ivWatchAvatar;
    private TextView tvWatchAuthor;
    private TextView tvWatchLive;
    private TextView pillAudio;
    private TextView pillQuality;
    private TextView pillAutoplay;
    private TextView pillPip;
    private TextView pillFullscreen;
    private View audioOnlyBanner;
    private TextView tvRelatedHeader;
    private RecyclerView rvRelated;
    private VideoAdapter relatedAdapter;

    private InnerTubeExtractor extractor;
    private ExecutorService executor;
    private PlayerService playerService;
    private boolean isBound = false;
    private boolean isTvDevice = false;
    private boolean isFullscreen = false;
    private boolean isResolvingRelated = false;
    private boolean isSwitchingQuality = false;
    private boolean wasPlayingBeforePause = false;
    private String pendingVideoUrl;
    private String pendingAudioUrl;
    private String pendingFallbackUrl;
    private String pendingAvatarUrl;
    private String pendingChannelId;
    private String lastRecordedVideoId = "";
    private String pendingTitle;
    private String pendingAuthor;
    private String pendingVideoId;
    private long lastAppliedHandoffSeq = 0L;
    private boolean pendingIsLive;
    private boolean pendingIsShort;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            PlayerService.LocalBinder binder = (PlayerService.LocalBinder) service;
            playerService = binder.getService();
            isBound = true;
            playerView.setPlayer(playerService.getPlayer());
            boolean hasNew = consumeHandoffIfAny() || (pendingVideoUrl != null && !pendingVideoUrl.isEmpty());
            playerService.setPlaybackListener(PlayerActivity.this, !hasNew);
            if (hasNew) {
                applyOrientationAndChrome();
                playPendingIfAny();
            } else {
                syncFromActiveServiceItem();
            }
            updateQualityUi(playerService.getCurrentMaxHeight());
            if (wasPlayingBeforePause && playerService.getPlayer() != null && !playerService.getPlayer().getPlayWhenReady()) { playerService.getPlayer().setPlayWhenReady(true); }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (playerService != null) {
                playerService.removePlaybackListener(PlayerActivity.this);
            }
            isBound = false;
            playerService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        isTvDevice = resolveIsTvMode();
        setContentView(R.layout.activity_player);

        extractor = new InnerTubeExtractor(this);
        executor = Executors.newSingleThreadExecutor();

        bindViews();
        if (!consumeHandoffIfAny()) {
            readIntentExtras(getIntent());
        }
        applyOrientationAndChrome();

        Intent serviceIntent = new Intent(this, PlayerService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isBound && playerService != null) {
            boolean hasNew = consumeHandoffIfAny() || (pendingVideoUrl != null && !pendingVideoUrl.isEmpty());
            playerService.setPlaybackListener(this, !hasNew);
            if (hasNew) {
                applyOrientationAndChrome();
                playPendingIfAny();
            } else {
                PlayerService.QueueItem cur = playerService.getCurrentItem();
                if (cur != null && (pendingVideoId == null || !pendingVideoId.equals(cur.videoId))) {
                    syncFromActiveServiceItem();
                }
            }
            updateQualityUi(playerService.getCurrentMaxHeight());
            if (wasPlayingBeforePause && playerService.getPlayer() != null && !playerService.getPlayer().getPlayWhenReady()) { playerService.getPlayer().setPlayWhenReady(true); }
        }
    }

    private boolean resolveIsTvMode() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String override = prefs.getString(KEY_UI_MODE, "auto");
        if ("tv".equals(override)) return true;
        if ("mobile".equals(override)) return false;

        UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        if (uiModeManager != null && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }

    private void bindViews() {
        playerContainer = findViewById(R.id.player_container);
        playerView = findViewById(R.id.player_view);
        progressLoading = findViewById(R.id.progress_loading);
        topBar = findViewById(R.id.top_bar);
        btnBack = findViewById(R.id.btn_back);
        btnFullscreen = findViewById(R.id.btn_fullscreen);
        tvTitle = findViewById(R.id.tv_title);
        tvLiveBadge = findViewById(R.id.tv_live_badge);
        btnChannel = findViewById(R.id.btn_channel);
        btnQuality = findViewById(R.id.btn_quality);
        btnAutoplay = findViewById(R.id.btn_autoplay);
        btnAudioOnly = findViewById(R.id.btn_audio_only);
        btnPip = findViewById(R.id.btn_pip);
        btnStop = findViewById(R.id.btn_stop);

        watchMetaContainer = findViewById(R.id.watch_meta_container);
        tvWatchTitle = findViewById(R.id.tv_watch_title);
        tvWatchAvatar = findViewById(R.id.tv_watch_avatar);
        ivWatchAvatar = findViewById(R.id.iv_watch_avatar);
        tvWatchAuthor = findViewById(R.id.tv_watch_author);
        tvWatchLive = findViewById(R.id.tv_watch_live);
        pillAudio = findViewById(R.id.pill_audio);
        pillQuality = findViewById(R.id.pill_quality);
        pillAutoplay = findViewById(R.id.pill_autoplay);
        pillPip = findViewById(R.id.pill_pip);
        pillFullscreen = findViewById(R.id.pill_fullscreen);
        audioOnlyBanner = findViewById(R.id.audio_only_banner);
        tvRelatedHeader = findViewById(R.id.tv_related_header);
        rvRelated = findViewById(R.id.rv_related);

        btnBack.setImageDrawable(new UiIconDrawable(UiIconDrawable.BACK, 0xFFFFFFFF));
        btnFullscreen.setImageDrawable(new UiIconDrawable(UiIconDrawable.FULLSCREEN, 0xFFFFFFFF));

        boolean pipSupported = canUsePip();
        if (!pipSupported) {
            btnPip.setVisibility(View.GONE);
            pillPip.setVisibility(View.GONE);
        }

        playerView.setControllerVisibilityListener(visibility -> {
            topBar.setVisibility(visibility);
            if (isTvDevice && visibility != View.VISIBLE && topBar.hasFocus()) {
                playerView.requestFocus();
            }
        });

        btnBack.setOnClickListener(v -> handleBackNavigation());
        View.OnClickListener openChannelClick = v -> openChannelSearch(pendingAuthor);
        tvWatchAuthor.setOnClickListener(openChannelClick);
        tvWatchAvatar.setOnClickListener(openChannelClick);
        if (ivWatchAvatar != null) ivWatchAvatar.setOnClickListener(openChannelClick);
        if (btnChannel != null) btnChannel.setOnClickListener(openChannelClick);
        if (isTvDevice) {
            playerView.setControllerShowTimeoutMs(5500);
        }
        btnQuality.setOnClickListener(v -> showQualityDialog());
        pillQuality.setOnClickListener(v -> showQualityDialog());
        if (btnAutoplay != null) btnAutoplay.setOnClickListener(v -> toggleAutoplay());
        if (pillAutoplay != null) pillAutoplay.setOnClickListener(v -> toggleAutoplay());
        updateAutoplayUi();
        btnAudioOnly.setOnClickListener(v -> toggleAudioOnly());
        pillAudio.setOnClickListener(v -> toggleAudioOnly());
        findViewById(R.id.btn_resume_video).setOnClickListener(v -> setAudioOnly(false));
        btnPip.setOnClickListener(v -> enterPipIfSupported());
        pillPip.setOnClickListener(v -> enterPipIfSupported());
        btnFullscreen.setOnClickListener(v -> toggleFullscreen());
        pillFullscreen.setOnClickListener(v -> toggleFullscreen());

        View.OnClickListener stopClick = v -> {
            if (isBound && playerService != null) {
                playerService.stopPlayback();
            }
            finish();
        };
        btnStop.setOnClickListener(stopClick);
        findViewById(R.id.pill_stop).setOnClickListener(stopClick);

        if (!isTvDevice && playerView != null) {
            final float[] downX = {0f};
            final float[] downY = {0f};
            final boolean[] dragging = {false};
            final int touchSlop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
            final View rootView = findViewById(android.R.id.content);
            playerView.setOnTouchListener((v, ev) -> {
                if (isFullscreen) return false;
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downX[0] = ev.getRawX();
                        downY[0] = ev.getRawY();
                        dragging[0] = false;
                        return false;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dx = Math.abs(ev.getRawX() - downX[0]);
                        float dy = ev.getRawY() - downY[0];
                        if (!dragging[0] && dy > touchSlop * 2 && dy > dx * 1.4f) {
                            dragging[0] = true;
                        }
                        if (dragging[0] && rootView != null) {
                            float clamped = Math.max(0f, dy);
                            rootView.setTranslationY(clamped);
                            float alpha = Math.max(0.35f, 1f - (clamped / 900f));
                            rootView.setAlpha(alpha);
                            return true;
                        }
                        return false;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        if (dragging[0] && rootView != null) {
                            float dy = ev.getRawY() - downY[0];
                            dragging[0] = false;
                            if (dy > 180f) {
                                rootView.animate()
                                        .translationY(rootView.getHeight())
                                        .alpha(0f)
                                        .setDuration(180)
                                        .withEndAction(() -> {
                                            handleBackNavigation();
                                            overridePendingTransition(0, 0);
                                        })
                                        .start();
                            } else {
                                rootView.animate()
                                        .translationY(0f)
                                        .alpha(1f)
                                        .setDuration(150)
                                        .start();
                            }
                            return true;
                        }
                        return false;
                }
                return false;
            });
        }

        relatedAdapter = new VideoAdapter(VideoAdapter.MODE_RELATED,
                (item, position) -> resolveRelatedAndPlay(item));
        rvRelated.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
        ViewCompat.setNestedScrollingEnabled(rvRelated, false);
        rvRelated.setAdapter(relatedAdapter);
    }

                @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (consumeHandoffIfAny()) {
            applyOrientationAndChrome();
            playPendingIfAny();
        } else if (intent != null && intent.hasExtra("STREAM_URL")) {
            clearPendingFields();
            readIntentExtras(intent);
            applyOrientationAndChrome();
            playPendingIfAny();
        } else {
            syncFromActiveServiceItem();
        }
    }

    private void clearPendingFields() {
        pendingVideoUrl = null;
        pendingAudioUrl = null;
        pendingFallbackUrl = null;
        pendingTitle = null;
        pendingAuthor = null;
        pendingAvatarUrl = null;
        pendingChannelId = null;
        pendingVideoId = null;
        pendingIsLive = false;
        pendingIsShort = false;
    }

    private boolean consumeHandoffIfAny() {
        com.scanpro.smartyt.core.PlayHandoff.Request req =
                com.scanpro.smartyt.core.PlayHandoff.consume(lastAppliedHandoffSeq);
        if (req == null || req.videoUrl.isEmpty()) return false;
        lastAppliedHandoffSeq = req.seq;
        pendingVideoUrl = req.videoUrl;
        pendingAudioUrl = req.audioUrl;
        pendingFallbackUrl = req.fallbackMuxedUrl;
        pendingTitle = req.title;
        pendingAuthor = req.author;
        pendingAvatarUrl = req.avatarUrl;
        pendingChannelId = req.channelId;
        pendingVideoId = req.videoId;
        pendingIsLive = req.isLive;
        pendingIsShort = req.isShort;
        isFullscreen = isTvDevice || pendingIsShort;
        android.util.Log.i("SmartYTFlow", "PA.handoff seq=" + req.seq + " id=" + req.videoId + " title=" + req.title);
        updateMetadataUi(pendingTitle, pendingAuthor, pendingAvatarUrl, pendingVideoId, pendingIsLive);
        return true;
    }

    private void readIntentExtras(Intent intent) {
        if (intent == null || !intent.hasExtra("STREAM_URL")) return;
        pendingVideoUrl = intent.getStringExtra("STREAM_URL");
        pendingAudioUrl = intent.getStringExtra("AUDIO_URL");
        pendingFallbackUrl = intent.getStringExtra("FALLBACK_MUXED_URL");
        pendingAvatarUrl = intent.getStringExtra("STREAM_AVATAR");
        pendingChannelId = intent.getStringExtra("STREAM_CHANNEL_ID");
        pendingTitle = intent.getStringExtra("STREAM_TITLE");
        pendingAuthor = intent.getStringExtra("STREAM_AUTHOR");
        pendingVideoId = intent.getStringExtra("VIDEO_ID");
        pendingIsLive = intent.getBooleanExtra("IS_LIVE", false);
        pendingIsShort = intent.getBooleanExtra("IS_SHORT", false);

        isFullscreen = isTvDevice || pendingIsShort;
        updateMetadataUi(pendingTitle, pendingAuthor, pendingAvatarUrl, pendingVideoId, pendingIsLive);
    }

    private void syncFromActiveServiceItem() {
        if (!isBound || playerService == null) return;
        PlayerService.QueueItem item = playerService.getCurrentItem();
        if (item == null) return;
        pendingTitle = item.title;
        pendingAuthor = item.author;
        pendingAvatarUrl = item.channelAvatarUrl;
        pendingChannelId = com.scanpro.smartyt.core.PlayHandoff.getChannelId(item.videoId);
        pendingVideoId = item.videoId;
        pendingIsLive = item.isLive;
        pendingIsShort = item.isShort;
        updateMetadataUi(item.title, item.author, item.channelAvatarUrl, item.videoId, item.isLive);
        applyOrientationAndChrome();
    }

    private void updateMetadataUi(String title, String author, String avatarUrl, String videoId, boolean isLive) {
        String safeTitle = (title != null && !title.isEmpty()) ? title : "SmartYT Lite";
        String safeAuthor = (author != null && !author.isEmpty()) ? author : "YouTube";

        tvTitle.setText(safeTitle);
        tvWatchTitle.setText(safeTitle);
        tvWatchAuthor.setText(safeAuthor);
        tvLiveBadge.setVisibility(isLive ? View.VISIBLE : View.GONE);
        tvWatchLive.setVisibility(isLive ? View.VISIBLE : View.GONE);
        if (btnChannel != null) {
            boolean hasCh = !safeAuthor.isEmpty() && !"YouTube".equalsIgnoreCase(safeAuthor);
            btnChannel.setText(hasCh ? ("Ch: " + safeAuthor) : "Channel");
        }

        String initial = safeAuthor.substring(0, 1).toUpperCase(Locale.US);
        tvWatchAvatar.setText(initial);
        GradientDrawable avatarBg = new GradientDrawable();
        avatarBg.setShape(GradientDrawable.OVAL);
        avatarBg.setColor(VideoAdapter.pickAvatarColor(safeAuthor));
                tvWatchAvatar.setBackground(avatarBg);
        if (videoId != null && !videoId.isEmpty() && !videoId.equals(lastRecordedVideoId)) {
            lastRecordedVideoId = videoId;
            HistoryHelper.recordPlay(this, videoId, title, author, avatarUrl, pendingChannelId,
                    "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg", isLive, pendingIsShort);
        }
        if (ivWatchAvatar != null) {
            if (avatarUrl != null && !avatarUrl.isEmpty()) {
                ivWatchAvatar.setVisibility(View.VISIBLE);
                Glide.with(this).load(avatarUrl).circleCrop().into(ivWatchAvatar);
            } else {
                Glide.with(this).clear(ivWatchAvatar);
                ivWatchAvatar.setImageDrawable(null);
                ivWatchAvatar.setVisibility(View.GONE);
            }
        }

        if (!isTvDevice && !pendingIsShort) {
            List<VideoItem> related = HistoryHelper.dedupeExcluding(FeedCache.getRelated(videoId != null ? videoId : "", 40), videoId);
            relatedAdapter.setItems(related);
            tvRelatedHeader.setVisibility(related.isEmpty() ? View.GONE : View.VISIBLE);
            watchMetaContainer.scrollTo(0, 0);
        }
    }

    private void playPendingIfAny() {
        if (!isBound || playerService == null) return;
        if (pendingVideoUrl != null && !pendingVideoUrl.isEmpty()) {
                        playerService.playStream(
                    pendingVideoUrl,
                    pendingAudioUrl,
                    pendingFallbackUrl != null ? pendingFallbackUrl : "",
                    pendingTitle != null ? pendingTitle : "SmartYT Lite",
                    pendingAuthor != null ? pendingAuthor : "",
                    pendingAvatarUrl != null ? pendingAvatarUrl : "",
                    pendingVideoId != null ? pendingVideoId : "",
                    pendingIsLive,
                    pendingIsShort
            );
            android.util.Log.i("SmartYTFlow", "PA.playPendingSent id=" + pendingVideoId + " title=" + pendingTitle);
            pendingVideoUrl = null;
        }
    }

    private void resolveRelatedAndPlay(final VideoItem item) {
        if (isResolvingRelated || item == null) return;
        isResolvingRelated = true;
        progressLoading.setVisibility(View.VISIBLE);
        Toast.makeText(this, "Memuat video berikutnya...", Toast.LENGTH_SHORT).show();

        executor.execute(() -> {
            try {
                int prefQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(this);
                int maxH = prefQ == -1 ? 360 : (prefQ <= 0 ? 1080 : prefQ);
                final ResolvedStream stream = extractor.resolveStream(item.videoId, item.isShort, maxH);
                runOnUiThread(() -> {
                    isResolvingRelated = false;
                    if (!isAlive()) return;
                    progressLoading.setVisibility(View.GONE);
                    String t = (stream.title != null && !stream.title.isEmpty()) ? stream.title : item.title;
                    String a = (stream.author != null && !stream.author.isEmpty()) ? stream.author : item.author;
                    pendingTitle = t;
                    pendingAuthor = a;
                    pendingAvatarUrl = item.channelAvatarUrl;
        pendingChannelId = item.channelId;
                    com.scanpro.smartyt.core.PlayHandoff.rememberChannel(stream.videoId, item.channelId);
                    pendingVideoId = stream.videoId;
                    pendingIsLive = stream.isLive;
                    pendingIsShort = stream.isShort;
                    updateMetadataUi(t, a, item.channelAvatarUrl, stream.videoId, stream.isLive);
                    if (isBound && playerService != null) {
                                                playerService.playStream(
                                stream.videoUrl, stream.audioUrl,
                                stream.fallbackMuxedUrl != null ? stream.fallbackMuxedUrl : "",
                                t, a, item.channelAvatarUrl != null ? item.channelAvatarUrl : "",
                                stream.videoId, stream.isLive, stream.isShort
                        );
                    }
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    isResolvingRelated = false;
                    if (!isAlive()) return;
                    progressLoading.setVisibility(View.GONE);
                    Toast.makeText(this, "Gagal memutar: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void toggleFullscreen() {
        if (isTvDevice || pendingIsShort) return;
        isFullscreen = !isFullscreen;
        applyOrientationAndChrome();
    }

    private void applyOrientationAndChrome() {
        if (isTvDevice) {
            isFullscreen = true;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            applyWatchLayout(true);
            hideSystemBars();
        } else if (pendingIsShort) {
            isFullscreen = true;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            applyWatchLayout(true);
            hideSystemBars();
        } else if (isFullscreen) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            applyWatchLayout(true);
            hideSystemBars();
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            applyWatchLayout(false);
            showSystemBars();
        }
    }

    private void applyWatchLayout(boolean fullscreenMode) {
        ViewGroup.LayoutParams lp = playerContainer.getLayoutParams();
        if (fullscreenMode) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            watchMetaContainer.setVisibility(View.GONE);
            tvTitle.setVisibility(View.VISIBLE);
            if (btnChannel != null) btnChannel.setVisibility(isTvDevice ? View.VISIBLE : View.GONE);
            btnQuality.setVisibility(View.VISIBLE);
            if (btnAutoplay != null) btnAutoplay.setVisibility(View.VISIBLE);
            btnAudioOnly.setVisibility(View.VISIBLE);
            btnPip.setVisibility(canUsePip() ? View.VISIBLE : View.GONE);
            btnStop.setVisibility(View.VISIBLE);
            btnFullscreen.setVisibility((isTvDevice || pendingIsShort) ? View.GONE : View.VISIBLE);
            btnFullscreen.setImageDrawable(new UiIconDrawable(UiIconDrawable.FULLSCREEN_EXIT, 0xFFFFFFFF));
        } else {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int h16x9 = Math.round(dm.widthPixels * 9f / 16f);
            int maxH = Math.round(dm.heightPixels * 0.44f);
            lp.height = Math.min(h16x9, maxH);
            watchMetaContainer.setVisibility(View.VISIBLE);
            tvTitle.setVisibility(View.INVISIBLE);
            if (btnChannel != null) btnChannel.setVisibility(View.GONE);
            btnQuality.setVisibility(View.GONE);
            if (btnAutoplay != null) btnAutoplay.setVisibility(View.GONE);
            btnAudioOnly.setVisibility(View.GONE);
            btnPip.setVisibility(View.GONE);
            btnStop.setVisibility(View.GONE);
            btnFullscreen.setVisibility(View.VISIBLE);
            btnFullscreen.setImageDrawable(new UiIconDrawable(UiIconDrawable.FULLSCREEN, 0xFFFFFFFF));
        }
        playerContainer.setLayoutParams(lp);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!isTvDevice && !pendingIsShort) {
            if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE && !isFullscreen) {
                isFullscreen = true;
                applyWatchLayout(true);
                hideSystemBars();
            } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT && isFullscreen) {
                isFullscreen = false;
                applyWatchLayout(false);
                showSystemBars();
            } else {
                applyWatchLayout(isFullscreen);
            }
        }
    }

    private void hideSystemBars() {
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LOW_PROFILE);
        }
    }

    private void showSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void toggleAudioOnly() {
        if (!isBound || playerService == null) return;
        boolean currentlyAudio = playerService.getCurrentMaxHeight() == -1;
        setAudioOnly(!currentlyAudio);
    }

    private void setAudioOnly(boolean enable) {
        if (!isBound || playerService == null) return;
        int defQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(this);
        int target = enable ? -1 : (defQ == -1 ? 0 : defQ);
        String vid = (playerService.getCurrentItem() != null) ? playerService.getCurrentItem().videoId : pendingVideoId;
        if (!enable && vid != null && !vid.isEmpty() && !playerService.isCurrentLive()) {
            String url = com.scanpro.smartyt.core.VisionOsResolver.getUrlForHeight(vid, target);
            if (!url.isEmpty()) {
                playerService.switchStreamQuality(target, url,
                        com.scanpro.smartyt.core.VisionOsResolver.getCachedAudioUrl(vid));
            } else {
                playerService.applyVideoQuality(target);
            }
        } else {
            playerService.applyVideoQuality(target);
        }
        updateQualityUi(target);
        Toast.makeText(
                this,
                enable ? "Mode Audio Saja (layar boleh dimatikan)" : "Mode Video aktif",
                Toast.LENGTH_SHORT
        ).show();
    }

    private void toggleAutoplay() {
        boolean nextVal = !com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(this);
        com.scanpro.smartyt.core.AppPrefs.setAutoplayEnabled(this, nextVal);
        updateAutoplayUi();
        Toast.makeText(this, "Autoplay: " + (nextVal ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
    }

    private void updateAutoplayUi() {
        boolean on = com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(this);
        if (btnAutoplay != null) {
            btnAutoplay.setText(on ? "AP ON" : "AP OFF");
            btnAutoplay.setTextColor(on ? 0xFFFFFFFF : 0xFF9E9E9E);
        }
        if (pillAutoplay != null) {
            pillAutoplay.setText(on ? "Autoplay: ON" : "Autoplay: OFF");
            pillAutoplay.setSelected(on);
            pillAutoplay.setTextColor(on ? 0xFF0F0F0F : 0xFFF1F1F1);
        }
    }

    private boolean canUsePip() {
        return !isTvDevice
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void enterPipIfSupported() {
        if (!canUsePip()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            boolean isShort = (isBound && playerService != null && playerService.getCurrentItem() != null)
                    ? playerService.getCurrentItem().isShort : pendingIsShort;
            Api26PipHelper.enterPip(this, isShort);
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private static final class Api26PipHelper {
        static void enterPip(Activity activity, boolean isShort) {
            try {
                Rational ratio = isShort ? new Rational(9, 16) : new Rational(16, 9);
                PictureInPictureParams params = new PictureInPictureParams.Builder()
                        .setAspectRatio(ratio)
                        .build();
                activity.enterPictureInPictureMode(params);
            } catch (Exception e) {
                android.util.Log.w("SmartYTFlow", "PiP failed: " + e.getMessage());
            }
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (isBound && playerService != null && playerService.getPlayer() != null
                && playerService.getPlayer().getPlayWhenReady()
                && playerService.getCurrentMaxHeight() != -1) {
            enterPipIfSupported();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        playerView.setUseController(!isInPictureInPictureMode);
        topBar.setVisibility(isInPictureInPictureMode ? View.GONE : View.VISIBLE);
        if (isInPictureInPictureMode) {
            watchMetaContainer.setVisibility(View.GONE);
            ViewGroup.LayoutParams lp = playerContainer.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            playerContainer.setLayoutParams(lp);
        } else {
            applyWatchLayout(isFullscreen);
        }
    }

    private void showQualityDialog() {
        if (!isBound || playerService == null) return;
        final PlayerService.QueueItem cur = playerService.getCurrentItem();
        final String vid = (cur != null && cur.videoId != null && !cur.videoId.isEmpty()) ? cur.videoId : pendingVideoId;
        final boolean isShort = (cur != null) ? cur.isShort : pendingIsShort;
        final boolean isLive = playerService.isCurrentLive();
        final int curQ = playerService.getCurrentMaxHeight();

        java.util.List<Integer> avail = (vid != null && !vid.isEmpty())
                ? com.scanpro.smartyt.core.VisionOsResolver.getAvailableHeights(vid)
                : java.util.Collections.emptyList();

        java.util.ArrayList<String> labelList = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> heightList = new java.util.ArrayList<>();

        int autoPicked = (!avail.isEmpty()) ? com.scanpro.smartyt.core.VisionOsResolver.pickHeight(vid, 0) : 0;
        String autoLabel = autoPicked > 0 ? ("Auto (" + autoPicked + "p)") : "Auto";
        labelList.add(autoLabel + (curQ == 0 ? "  \u2713" : ""));
        heightList.add(0);

        if (!avail.isEmpty()) {
            for (Integer h : avail) {
                labelList.add(h + "p" + (curQ == h ? "  \u2713" : ""));
                heightList.add(h);
            }
        } else {
            int[] std = {1080, 720, 480, 360, 240, 144};
            for (int h : std) {
                labelList.add(h + "p" + (curQ == h ? "  \u2713" : ""));
                heightList.add(h);
            }
        }

        labelList.add("Audio Saja" + (curQ == -1 ? "  \u2713" : ""));
        heightList.add(-1);

        final String[] labels = labelList.toArray(new String[0]);
        final int[] heights = new int[heightList.size()];
        for (int i = 0; i < heightList.size(); i++) heights[i] = heightList.get(i);

        new AlertDialog.Builder(this)
                .setTitle("Pilih Kualitas")
                .setItems(labels, (dialog, which) -> {
                    int chosen = heights[which];
                    if (chosen == -1) {
                        setAudioOnly(true);
                        return;
                    }
                    if (isLive || vid == null || vid.isEmpty()) {
                        playerService.applyVideoQuality(chosen);
                        updateQualityUi(chosen);
                        Toast.makeText(this, "Kualitas: " + (chosen == 0 ? "Auto" : (chosen + "p")), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String cachedUrl = com.scanpro.smartyt.core.VisionOsResolver.getUrlForHeight(vid, chosen);
                    if (!cachedUrl.isEmpty()) {
                        String cachedAud = com.scanpro.smartyt.core.VisionOsResolver.getCachedAudioUrl(vid);
                        playerService.switchStreamQuality(chosen, cachedUrl, cachedAud);
                        updateQualityUi(chosen);
                        int actual = com.scanpro.smartyt.core.VisionOsResolver.pickHeight(vid, chosen);
                        String qMsg = chosen == 0
                                ? ("Auto" + (actual > 0 ? " (" + actual + "p)" : ""))
                                : ((actual > 0 ? actual : chosen) + "p");
                        Toast.makeText(this, "Kualitas: " + qMsg, Toast.LENGTH_SHORT).show();
                    } else {
                        resolveAndSwitchQuality(vid, isShort, chosen);
                    }
                })
                .show();
    }

    private void resolveAndSwitchQuality(final String vid, final boolean isShort, final int chosen) {
        if (isSwitchingQuality) return;
        isSwitchingQuality = true;
        progressLoading.setVisibility(View.VISIBLE);
        Toast.makeText(this, "Mengganti kualitas...", Toast.LENGTH_SHORT).show();
        final int reqH = chosen <= 0 ? 1080 : chosen;
        executor.execute(() -> {
            try {
                final ResolvedStream stream = extractor.resolveStream(vid, isShort, reqH);
                runOnUiThread(() -> {
                    isSwitchingQuality = false;
                    if (isFinishing()) return;
                    progressLoading.setVisibility(View.GONE);
                    if (isBound && playerService != null && stream != null && stream.isValid()) {
                        playerService.switchStreamQuality(chosen, stream.videoUrl, stream.audioUrl);
                        updateQualityUi(chosen);
                        int actual = com.scanpro.smartyt.core.VisionOsResolver.pickHeight(vid, chosen);
                        String qMsg = chosen == 0
                                ? ("Auto" + (actual > 0 ? " (" + actual + "p)" : ""))
                                : ((actual > 0 ? actual : chosen) + "p");
                        Toast.makeText(this, "Kualitas: " + qMsg, Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    isSwitchingQuality = false;
                    if (isFinishing()) return;
                    progressLoading.setVisibility(View.GONE);
                    if (isBound && playerService != null) {
                        playerService.applyVideoQuality(chosen);
                        updateQualityUi(chosen);
                    }
                    Toast.makeText(this, "Gagal ganti kualitas: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void updateQualityUi(int maxHeight) {
        boolean isAudio = (maxHeight == -1);
        String vid = (isBound && playerService != null && playerService.getCurrentItem() != null)
                ? playerService.getCurrentItem().videoId : pendingVideoId;
        int actualH = (!isAudio && vid != null && !vid.isEmpty())
                ? com.scanpro.smartyt.core.VisionOsResolver.pickHeight(vid, maxHeight) : 0;
        String shortLabel = isAudio ? "Audio" : (maxHeight == 0 ? "Auto" : (maxHeight + "p"));
        String label = isAudio ? "Audio"
                : (maxHeight == 0 ? (actualH > 0 ? "Auto (" + actualH + "p)" : "Auto") : (maxHeight + "p"));
        btnQuality.setText(shortLabel);
        pillQuality.setText("Kualitas: " + label);
        pillAudio.setSelected(isAudio);
        pillAudio.setTextColor(isAudio ? 0xFF0F0F0F : 0xFFF1F1F1);
        audioOnlyBanner.setVisibility(isAudio ? View.VISIBLE : View.GONE);
        updateAutoplayUi();
    }

    private void handleBackNavigation() {
        if (!isTvDevice && !pendingIsShort && isFullscreen) {
            isFullscreen = false;
            applyOrientationAndChrome();
            return;
        }
        if (isTvDevice && isBound && playerService != null) {
            playerService.stopPlayback();
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        handleBackNavigation();
    }

    private void focusTopBarTv() {
        if (topBar == null) return;
        topBar.post(() -> {
            if (btnChannel != null && btnChannel.getVisibility() == View.VISIBLE) {
                btnChannel.requestFocus();
            } else if (btnQuality != null && btnQuality.getVisibility() == View.VISIBLE) {
                btnQuality.requestFocus();
            } else if (btnBack != null) {
                btnBack.requestFocus();
            }
        });
    }

    private void focusExoPlayPause() {
        if (playerView == null) return;
        playerView.post(() -> {
            int pauseId = getResources().getIdentifier("exo_pause", "id", getPackageName());
            int playId = getResources().getIdentifier("exo_play", "id", getPackageName());
            View pauseBtn = pauseId != 0 ? playerView.findViewById(pauseId) : null;
            View playBtn = playId != 0 ? playerView.findViewById(playId) : null;
            if (pauseBtn != null && pauseBtn.getVisibility() == View.VISIBLE && pauseBtn.isFocusable()) {
                pauseBtn.requestFocus();
            } else if (playBtn != null && playBtn.getVisibility() == View.VISIBLE && playBtn.isFocusable()) {
                playBtn.requestFocus();
            }
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (isTvDevice && event != null && event.getAction() == KeyEvent.ACTION_DOWN
                && isBound && playerService != null && playerService.getPlayer() != null) {
            int code = event.getKeyCode();
            SimpleExoPlayer p = playerService.getPlayer();
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                playerService.togglePlayPause();
                playerView.showController();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
                p.setPlayWhenReady(true);
                playerView.showController();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                p.setPlayWhenReady(false);
                playerView.showController();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                if (!playerService.isCurrentLive()) {
                    p.seekTo(p.getCurrentPosition() + 10000);
                }
                playerView.showController();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                if (!playerService.isCurrentLive()) {
                    p.seekTo(Math.max(0, p.getCurrentPosition() - 10000));
                }
                playerView.showController();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_CHANNEL_UP) {
                playerService.playNext();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                playerService.playPrevious();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
                playerService.stopPlayback();
                finish();
                return true;
            } else if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO) {
                playerView.showController();
                focusTopBarTv();
                return true;
            }

            boolean ctrlVisible = playerView.isControllerVisible();
            boolean topFocused = (topBar != null && topBar.hasFocus());
            if (!ctrlVisible) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    playerService.togglePlayPause();
                    playerView.showController();
                    focusExoPlayPause();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (!playerService.isCurrentLive()) p.seekTo(p.getCurrentPosition() + 10000);
                    playerView.showController();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (!playerService.isCurrentLive()) p.seekTo(Math.max(0, p.getCurrentPosition() - 10000));
                    playerView.showController();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    playerView.showController();
                    focusTopBarTv();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    playerView.showController();
                    focusExoPlayPause();
                    return true;
                }
            } else {
                if (code == KeyEvent.KEYCODE_DPAD_UP && !topFocused) {
                    playerView.showController();
                    focusTopBarTv();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_DOWN && topFocused) {
                    playerView.showController();
                    focusExoPlayPause();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    playerView.showController();
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isBound && playerService != null && playerService.getPlayer() != null) {
            SimpleExoPlayer p = playerService.getPlayer();
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                playerService.togglePlayPause();
                playerView.showController();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                playerService.playNext();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                playerService.playPrevious();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
                playerService.stopPlayback();
                finish();
                return true;
            } else if (isTvDevice && getCurrentFocus() == null) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    playerService.togglePlayPause();
                    playerView.showController();
                    return true;
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && !playerService.isCurrentLive()) {
                    p.seekTo(p.getCurrentPosition() + 10000);
                    playerView.showController();
                    return true;
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && !playerService.isCurrentLive()) {
                    p.seekTo(Math.max(0, p.getCurrentPosition() - 10000));
                    playerView.showController();
                    return true;
                }
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                playerView.showController();
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean isAlive() {
        if (isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            return !isDestroyed();
        }
        return true;
    }

    @Override
    public void onMetadataChanged(PlayerService.QueueItem item) {
        if (item == null) return;
        runOnUiThread(() -> {
            if (pendingVideoUrl != null && !pendingVideoUrl.isEmpty()
                    && (pendingVideoId == null || !pendingVideoId.equals(item.videoId))) {
                android.util.Log.w("SmartYTFlow", "PA.ignoreStaleMeta cur=" + item.videoId + " pending=" + pendingVideoId);
                return;
            }
            pendingTitle = item.title;
            pendingAuthor = item.author;
        pendingAvatarUrl = item.channelAvatarUrl;
        pendingChannelId = com.scanpro.smartyt.core.PlayHandoff.getChannelId(item.videoId);
            pendingVideoId = item.videoId;
            pendingIsLive = item.isLive;
            pendingIsShort = item.isShort;
            updateMetadataUi(item.title, item.author, item.channelAvatarUrl, item.videoId, item.isLive);
            applyOrientationAndChrome();
        });
    }

    @Override
    public void onBufferingChanged(boolean isBuffering) {
        runOnUiThread(() -> progressLoading.setVisibility(isBuffering ? View.VISIBLE : View.GONE));
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {}

    @Override
    public void onPlaybackError(String message) {
        runOnUiThread(() -> Toast.makeText(this, "Error stream: " + message, Toast.LENGTH_LONG).show());
    }

    @Override
    public void onStopRequested() {
        runOnUiThread(() -> {
            if (!isFinishing()) finish();
        });
    }

    @Override
    protected void onDestroy() {
        if (executor != null) {
            executor.shutdownNow();
        }
        if (isBound && playerService != null) {
            playerService.removePlaybackListener(PlayerActivity.this);
            unbindService(connection);
            isBound = false;
        }
        super.onDestroy();
    }

        private void openChannelSearch(String channelName) {
        String safeName = (channelName != null && !channelName.trim().isEmpty())
                ? channelName.trim()
                : (pendingAuthor != null ? pendingAuthor.trim() : "");
        if (safeName.isEmpty() && (pendingChannelId == null || pendingChannelId.isEmpty())) {
            Toast.makeText(this, "Info channel belum tersedia", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, com.scanpro.smartyt.ChannelActivity.class);
        i.putExtra("CHANNEL_ID", pendingChannelId != null ? pendingChannelId : "");
        i.putExtra("VIDEO_ID", pendingVideoId != null ? pendingVideoId : "");
        i.putExtra("CHANNEL_NAME", safeName);
        i.putExtra("CHANNEL_AVATAR", pendingAvatarUrl != null ? pendingAvatarUrl : "");
        startActivity(i);
    }
}