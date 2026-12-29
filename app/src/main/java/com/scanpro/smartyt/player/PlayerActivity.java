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
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Player;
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
    private final android.os.Handler bufferingGuardHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private long lastGuardPos = -1L;
    private final Runnable bufferingGuardRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isAlive() || progressLoading == null) return;
            if (isResolvingRelated || isSwitchingQuality) {
                lastGuardPos = -1L;
                bufferingGuardHandler.postDelayed(this, 400L);
                return;
            }
            if (isBound && playerService != null && playerService.getPlayer() != null) {
                Player p = playerService.getPlayer();
                int st = p.getPlaybackState();
                long curPos = p.getCurrentPosition();
                boolean advancing = p.getPlayWhenReady() && lastGuardPos >= 0L && (curPos - lastGuardPos) >= 150L;
                if (p.isPlaying() || st != Player.STATE_BUFFERING || advancing) {
                    lastGuardPos = -1L;
                    progressLoading.setVisibility(View.GONE);
                    if (!isTvDevice) updateMobilePlayPauseIcon();
                    return;
                }
                lastGuardPos = curPos;
            } else {
                lastGuardPos = -1L;
                progressLoading.setVisibility(View.GONE);
                return;
            }
            if (progressLoading.getVisibility() == View.VISIBLE) {
                bufferingGuardHandler.postDelayed(this, 400L);
            }
        }
    };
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
    private View btnMobileAutoplay;
    private View mobileAutoplayTrack;
    private ImageView mobileAutoplayThumb;
    private ImageView btnMobileSettings;
    private View watchPillBar;
    private android.app.Dialog activeSheetDialog;
    private View mobileCtrlOverlay;
    private View mobileBottomBar;
    private ImageView btnMobPrev;
    private ImageView btnMobRew;
    private ImageView btnMobPlayPause;
    private ImageView btnMobFwd;
    private ImageView btnMobNext;
    private TextView tvMobPos;
    private TextView tvMobDur;
    private android.widget.SeekBar sbMobProgress;
    private TextView tvSeekBadge;
    private boolean mobileCtrlVisible = false;
    private boolean isSeekingBar = false;
    private long lastSeekTargetMs = -1L;
    private long lastSeekTimeMs = 0L;
    private long accumSeekDeltaMs = 0L;
    private final android.os.Handler mobileHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mobileHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (isTvDevice || !isAlive()) return;
            if (activeSheetDialog != null && activeSheetDialog.isShowing()) return;
            if (isSeekingBar) return;
            SimpleExoPlayer p = (isBound && playerService != null) ? playerService.getPlayer() : null;
            if (p != null && p.getPlayWhenReady() && p.getPlaybackState() != Player.STATE_ENDED) {
                setMobileControlsVisible(false);
            }
        }
    };
    private final Runnable seekBadgeHideRunnable = () -> {
        if (tvSeekBadge != null) tvSeekBadge.setVisibility(View.GONE);
    };
    private final Runnable mobileProgressRunnable = new Runnable() {
        @Override
        public void run() {
            if (isTvDevice || !isAlive() || !mobileCtrlVisible) return;
            updateMobileProgressUi();
            mobileHandler.postDelayed(this, 500L);
        }
    };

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
    private volatile int relatedRequestToken = 0;
    private String lastFetchedRelatedVideoId = "";
    private ExecutorService relatedExecutor;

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
            if (!isTvDevice) {
                syncMobileControlsState();
                setMobileControlsVisible(true);
            }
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
        relatedExecutor = Executors.newSingleThreadExecutor();

        bindViews();
        if (!consumeHandoffIfAny()) {
            readIntentExtras(getIntent());
        }
        if (isTvDevice || pendingIsShort || isLandscapeNow()) {
            isFullscreen = true;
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
        if (isTvDevice || isFullscreen || pendingIsShort) {
            hideSystemBars();
        }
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
            if (!isTvDevice) {
                syncMobileControlsState();
                if (mobileCtrlVisible) {
                    mobileHandler.removeCallbacks(mobileProgressRunnable);
                    mobileHandler.post(mobileProgressRunnable);
                    scheduleMobileAutoHide();
                }
            }
        }
    }

    private boolean resolveIsTvMode() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String override = prefs.getString(KEY_UI_MODE, "auto");
        if ("tv".equals(override)) return true;
        if ("mobile".equals(override)) return false;

        Intent launchIntent = getIntent();
        if (launchIntent != null && launchIntent.getBooleanExtra("IS_TV_MODE", false)) {
            return true;
        }

        UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        if (uiModeManager != null && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        if ((getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        PackageManager pm = getPackageManager();
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            return true;
        }
        if (pm.hasSystemFeature("android.hardware.type.television")) {
            return true;
        }
        return !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
    }

    private boolean isLandscapeNow() {
        Configuration cfg = getResources().getConfiguration();
        if (cfg != null && cfg.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            return true;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm != null && dm.widthPixels > dm.heightPixels;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && (isTvDevice || isFullscreen || pendingIsShort)) {
            hideSystemBars();
        }
    }

    private void bindViews() {
        playerContainer = findViewById(R.id.player_container);
        playerView = findViewById(R.id.player_view);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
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
        btnMobileAutoplay = findViewById(R.id.btn_mobile_autoplay);
        mobileAutoplayTrack = findViewById(R.id.mobile_autoplay_track);
        mobileAutoplayThumb = findViewById(R.id.mobile_autoplay_thumb);
        btnMobileSettings = findViewById(R.id.btn_mobile_settings);
        watchPillBar = findViewById(R.id.watch_pill_bar);
        mobileCtrlOverlay = findViewById(R.id.mobile_ctrl_overlay);
        mobileBottomBar = findViewById(R.id.mobile_bottom_bar);
        btnMobPrev = findViewById(R.id.btn_mob_prev);
        btnMobRew = findViewById(R.id.btn_mob_rew);
        btnMobPlayPause = findViewById(R.id.btn_mob_play_pause);
        btnMobFwd = findViewById(R.id.btn_mob_fwd);
        btnMobNext = findViewById(R.id.btn_mob_next);
        tvMobPos = findViewById(R.id.tv_mob_pos);
        tvMobDur = findViewById(R.id.tv_mob_dur);
        sbMobProgress = findViewById(R.id.sb_mob_progress);
        tvSeekBadge = findViewById(R.id.tv_seek_badge);
        if (tvSeekBadge != null) {
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(0xCC000000);
            badgeBg.setCornerRadius(dp(18));
            tvSeekBadge.setBackground(badgeBg);
        }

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
        if (!isTvDevice) {
            GradientDrawable topGrad = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xC8000000, 0x00000000});
            topBar.setBackground(topGrad);
            if (btnMobileSettings != null) {
                btnMobileSettings.setImageDrawable(new UiIconDrawable(UiIconDrawable.GEAR, 0xFFFFFFFF));
                btnMobileSettings.setOnClickListener(v -> showMobileSettingsSheet());
            }
            if (btnMobileAutoplay != null) {
                btnMobileAutoplay.setOnClickListener(v -> {
                    toggleAutoplay();
                    if (playerView != null) playerView.showController();
                });
            }
            if (watchPillBar != null) {
                watchPillBar.setVisibility(View.GONE);
            }
        }
        btnFullscreen.setImageDrawable(new UiIconDrawable(UiIconDrawable.FULLSCREEN, 0xFFFFFFFF));

        boolean pipSupported = canUsePip();
        if (!pipSupported) {
            btnPip.setVisibility(View.GONE);
            pillPip.setVisibility(View.GONE);
        }

        if (isTvDevice) {
            playerView.setUseController(true);
            playerView.setControllerShowTimeoutMs(5500);
            playerView.setControllerVisibilityListener(visibility -> {
                topBar.setVisibility(visibility);
                if (visibility != View.VISIBLE && topBar.hasFocus()) {
                    playerView.requestFocus();
                }
            });
        } else {
            playerView.setUseController(false);
            setupMobileOverlayControls();
        }

        btnBack.setOnClickListener(v -> handleBackNavigation());
        View.OnClickListener openChannelClick = v -> openChannelSearch(pendingAuthor);
        tvWatchAuthor.setOnClickListener(openChannelClick);
        tvWatchAvatar.setOnClickListener(openChannelClick);
        if (ivWatchAvatar != null) ivWatchAvatar.setOnClickListener(openChannelClick);
        if (btnChannel != null) btnChannel.setOnClickListener(openChannelClick);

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
            final android.view.GestureDetector gestureDetector = new android.view.GestureDetector(
                    this, new android.view.GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(android.view.MotionEvent e) {
                    return true;
                }

                @Override
                public boolean onSingleTapConfirmed(android.view.MotionEvent e) {
                    setMobileControlsVisible(!mobileCtrlVisible);
                    return true;
                }

                @Override
                public boolean onDoubleTap(android.view.MotionEvent e) {
                    if (!isBound || playerService == null || playerService.getPlayer() == null) return false;
                    int w = playerView.getWidth();
                    if (w <= 0) return false;
                    float x = e.getX();
                    if (x < w * 0.4f) {
                        performSeekRelative(-10000L, false);
                    } else if (x > w * 0.6f) {
                        performSeekRelative(10000L, false);
                    } else {
                        playerService.togglePlayPause();
                        updateMobilePlayPauseIcon();
                        setMobileControlsVisible(true);
                    }
                    return true;
                }
            });

            playerView.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downX[0] = ev.getRawX();
                        downY[0] = ev.getRawY();
                        dragging[0] = false;
                        gestureDetector.onTouchEvent(ev);
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        if (!isFullscreen) {
                            float dx = Math.abs(ev.getRawX() - downX[0]);
                            float dy = ev.getRawY() - downY[0];
                            if (!dragging[0] && dy > touchSlop * 2 && dy > dx * 1.4f) {
                                dragging[0] = true;
                                android.view.MotionEvent cancelEv = android.view.MotionEvent.obtain(ev);
                                cancelEv.setAction(android.view.MotionEvent.ACTION_CANCEL);
                                gestureDetector.onTouchEvent(cancelEv);
                                cancelEv.recycle();
                            }
                            if (dragging[0] && rootView != null) {
                                float clamped = Math.max(0f, dy);
                                rootView.setTranslationY(clamped);
                                float alpha = Math.max(0.35f, 1f - (clamped / 900f));
                                rootView.setAlpha(alpha);
                                return true;
                            }
                        }
                        return gestureDetector.onTouchEvent(ev);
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
                        return gestureDetector.onTouchEvent(ev);
                }
                return gestureDetector.onTouchEvent(ev);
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
        isFullscreen = isTvDevice || pendingIsShort || isLandscapeNow();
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

        isFullscreen = isTvDevice || pendingIsShort || isLandscapeNow();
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
            String safeVid = videoId != null ? videoId.trim() : "";
            List<VideoItem> cached = FeedCache.getRelatedFor(safeVid, 40);
            List<VideoItem> source = !cached.isEmpty() ? cached : FeedCache.getRelated(safeVid, 40);
            List<VideoItem> clean = HistoryHelper.dedupeExcluding(FeedCache.filterVideosOnly(source), safeVid);
            relatedAdapter.setItems(clean);
            tvRelatedHeader.setVisibility(clean.isEmpty() ? View.GONE : View.VISIBLE);
            watchMetaContainer.scrollTo(0, 0);
            if (!safeVid.isEmpty() && !safeVid.equals(lastFetchedRelatedVideoId)) {
                fetchRelatedVideosAsync(safeVid);
            }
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
            resetSeekAccumulator();
            pendingVideoUrl = null;
        }
    }

    private void fetchRelatedVideosAsync(final String videoId) {
        if (isTvDevice || videoId == null || videoId.isEmpty() || relatedExecutor == null) return;
        final int token = ++relatedRequestToken;
        lastFetchedRelatedVideoId = videoId;
        relatedExecutor.execute(() -> {
            try {
                List<VideoItem> fetched = extractor.fetchRelatedVideos(videoId);
                final List<VideoItem> clean = HistoryHelper.dedupeExcluding(FeedCache.filterVideosOnly(fetched), videoId);
                if (!clean.isEmpty()) {
                    FeedCache.setRelatedFor(videoId, clean);
                }
                runOnUiThread(() -> {
                    if (!isAlive() || isTvDevice || pendingIsShort || token != relatedRequestToken) return;
                    if (!clean.isEmpty()) {
                        relatedAdapter.setItems(clean);
                        tvRelatedHeader.setVisibility(View.VISIBLE);
                        watchMetaContainer.scrollTo(0, 0);
                    }
                });
            } catch (Exception e) {
                if (videoId.equals(lastFetchedRelatedVideoId)) {
                    lastFetchedRelatedVideoId = "";
                }
            }
        });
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
        dismissActiveSheet();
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
        if (isTvDevice) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            if (lp instanceof android.widget.LinearLayout.LayoutParams) {
                ((android.widget.LinearLayout.LayoutParams) lp).weight = 0f;
            }
            watchMetaContainer.setVisibility(View.GONE);
            tvTitle.setVisibility(View.VISIBLE);
            if (btnChannel != null) btnChannel.setVisibility(View.VISIBLE);
            btnQuality.setVisibility(View.VISIBLE);
            if (btnAutoplay != null) btnAutoplay.setVisibility(View.VISIBLE);
            btnAudioOnly.setVisibility(View.VISIBLE);
            btnPip.setVisibility(canUsePip() ? View.VISIBLE : View.GONE);
            btnStop.setVisibility(View.VISIBLE);
            if (btnMobileAutoplay != null) btnMobileAutoplay.setVisibility(View.GONE);
            if (btnMobileSettings != null) btnMobileSettings.setVisibility(View.GONE);
            btnFullscreen.setVisibility(View.GONE);
            btnBack.setImageDrawable(new UiIconDrawable(UiIconDrawable.BACK, 0xFFFFFFFF));
        } else if (fullscreenMode) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            if (lp instanceof android.widget.LinearLayout.LayoutParams) {
                ((android.widget.LinearLayout.LayoutParams) lp).weight = 0f;
            }
            watchMetaContainer.setVisibility(View.GONE);
            tvTitle.setVisibility(View.VISIBLE);
            if (btnChannel != null) btnChannel.setVisibility(View.GONE);
            btnQuality.setVisibility(View.GONE);
            if (btnAutoplay != null) btnAutoplay.setVisibility(View.GONE);
            btnAudioOnly.setVisibility(View.GONE);
            btnPip.setVisibility(View.GONE);
            btnStop.setVisibility(View.GONE);
            if (btnMobileAutoplay != null) btnMobileAutoplay.setVisibility(View.VISIBLE);
            if (btnMobileSettings != null) btnMobileSettings.setVisibility(View.VISIBLE);
            btnFullscreen.setVisibility(pendingIsShort ? View.GONE : View.VISIBLE);
            btnFullscreen.setImageDrawable(new UiIconDrawable(UiIconDrawable.FULLSCREEN_EXIT, 0xFFFFFFFF));
            btnBack.setImageDrawable(new UiIconDrawable(
                    pendingIsShort ? UiIconDrawable.CHEVRON_DOWN : UiIconDrawable.BACK, 0xFFFFFFFF));
        } else {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int h16x9 = Math.round(dm.widthPixels * 9f / 16f);
            int maxH = Math.round(dm.heightPixels * 0.44f);
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = Math.min(h16x9, maxH);
            if (lp instanceof android.widget.LinearLayout.LayoutParams) {
                ((android.widget.LinearLayout.LayoutParams) lp).weight = 0f;
            }
            watchMetaContainer.setVisibility(View.VISIBLE);
            if (watchPillBar != null) watchPillBar.setVisibility(View.GONE);
            tvTitle.setVisibility(View.INVISIBLE);
            if (btnChannel != null) btnChannel.setVisibility(View.GONE);
            btnQuality.setVisibility(View.GONE);
            if (btnAutoplay != null) btnAutoplay.setVisibility(View.GONE);
            btnAudioOnly.setVisibility(View.GONE);
            btnPip.setVisibility(View.GONE);
            btnStop.setVisibility(View.GONE);
            if (btnMobileAutoplay != null) btnMobileAutoplay.setVisibility(View.VISIBLE);
            if (btnMobileSettings != null) btnMobileSettings.setVisibility(View.VISIBLE);
            btnFullscreen.setVisibility(View.VISIBLE);
            btnFullscreen.setImageDrawable(new UiIconDrawable(UiIconDrawable.FULLSCREEN, 0xFFFFFFFF));
            btnBack.setImageDrawable(new UiIconDrawable(UiIconDrawable.CHEVRON_DOWN, 0xFFFFFFFF));
        }
        playerContainer.setLayoutParams(lp);
        if (playerView != null) playerView.requestLayout();
        updateAutoplayUi();
        if (isTvDevice) {
            if (mobileCtrlOverlay != null) mobileCtrlOverlay.setVisibility(View.GONE);
        } else {
            syncMobileControlsState();
            updateMobileCenterSpacing(fullscreenMode);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        dismissActiveSheet();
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
        if (mobileAutoplayTrack != null && mobileAutoplayThumb != null) {
            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setCornerRadius(dp(8));
            trackBg.setColor(on ? 0xCCFFFFFF : 0x55FFFFFF);
            mobileAutoplayTrack.setBackground(trackBg);

            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setShape(GradientDrawable.OVAL);
            thumbBg.setColor(on ? 0xFFFFFFFF : 0xFFCCCCCC);
            mobileAutoplayThumb.setBackground(thumbBg);
            mobileAutoplayThumb.setImageDrawable(new UiIconDrawable(
                    on ? UiIconDrawable.PLAY : UiIconDrawable.PAUSE, 0xFF0F0F0F));

            android.widget.FrameLayout.LayoutParams tlp =
                    (android.widget.FrameLayout.LayoutParams) mobileAutoplayThumb.getLayoutParams();
            if (tlp != null) {
                tlp.gravity = android.view.Gravity.CENTER_VERTICAL
                        | (on ? android.view.Gravity.RIGHT : android.view.Gravity.LEFT);
                mobileAutoplayThumb.setLayoutParams(tlp);
            }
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
        if (isInPictureInPictureMode) dismissActiveSheet();
        if (isTvDevice) {
            playerView.setUseController(!isInPictureInPictureMode);
            topBar.setVisibility(isInPictureInPictureMode ? View.GONE : View.VISIBLE);
        } else {
            playerView.setUseController(false);
            if (isInPictureInPictureMode) {
                setMobileControlsVisible(false);
                if (tvSeekBadge != null) tvSeekBadge.setVisibility(View.GONE);
            } else {
                setMobileControlsVisible(true);
            }
        }
        if (isInPictureInPictureMode) {
            watchMetaContainer.setVisibility(View.GONE);
            ViewGroup.LayoutParams lp = playerContainer.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            playerContainer.setLayoutParams(lp);
        } else {
            applyWatchLayout(isFullscreen);
        }
    }

    private android.graphics.drawable.StateListDrawable makeCircleBtnBg(int normalColor, int pressedColor) {
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.OVAL);
        normal.setColor(normalColor);
        GradientDrawable pressed = new GradientDrawable();
        pressed.setShape(GradientDrawable.OVAL);
        pressed.setColor(pressedColor);
        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sld.addState(new int[]{android.R.attr.state_focused}, pressed);
        sld.addState(new int[]{}, normal);
        return sld;
    }

    private void setupMobileOverlayControls() {
        if (mobileCtrlOverlay == null) return;
        if (mobileBottomBar != null) {
            GradientDrawable bGrad = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0xCC000000});
            mobileBottomBar.setBackground(bGrad);
        }
        if (btnMobPrev != null) {
            btnMobPrev.setBackground(makeCircleBtnBg(0x66000000, 0xAA000000));
            btnMobPrev.setImageDrawable(new UiIconDrawable(UiIconDrawable.PREV, 0xFFFFFFFF));
            btnMobPrev.setOnClickListener(v -> {
                if (isBound && playerService != null) {
                    resetSeekAccumulator();
                    playerService.playPrevious();
                    scheduleMobileAutoHide();
                }
            });
        }
        if (btnMobNext != null) {
            btnMobNext.setBackground(makeCircleBtnBg(0x66000000, 0xAA000000));
            btnMobNext.setImageDrawable(new UiIconDrawable(UiIconDrawable.NEXT, 0xFFFFFFFF));
            btnMobNext.setOnClickListener(v -> {
                if (isBound && playerService != null) {
                    resetSeekAccumulator();
                    if (!playerService.hasNext()) {
                        Toast.makeText(PlayerActivity.this, "Memuat video berikutnya...", Toast.LENGTH_SHORT).show();
                    }
                    playerService.playNext();
                    scheduleMobileAutoHide();
                }
            });
        }
        if (btnMobRew != null) {
            btnMobRew.setBackground(makeCircleBtnBg(0x66000000, 0xAA000000));
            btnMobRew.setImageDrawable(new UiIconDrawable(UiIconDrawable.REWIND_10, 0xFFFFFFFF));
            btnMobRew.setOnClickListener(v -> {
                performSeekRelative(-10000L, true);
                scheduleMobileAutoHide();
            });
        }
        if (btnMobFwd != null) {
            btnMobFwd.setBackground(makeCircleBtnBg(0x66000000, 0xAA000000));
            btnMobFwd.setImageDrawable(new UiIconDrawable(UiIconDrawable.FORWARD_10, 0xFFFFFFFF));
            btnMobFwd.setOnClickListener(v -> {
                performSeekRelative(10000L, true);
                scheduleMobileAutoHide();
            });
        }
        if (btnMobPlayPause != null) {
            btnMobPlayPause.setBackground(makeCircleBtnBg(0x88000000, 0xCC000000));
            btnMobPlayPause.setImageDrawable(new UiIconDrawable(UiIconDrawable.PAUSE, 0xFFFFFFFF));
            btnMobPlayPause.setOnClickListener(v -> {
                if (isBound && playerService != null) {
                    playerService.togglePlayPause();
                    updateMobilePlayPauseIcon();
                    SimpleExoPlayer p = playerService.getPlayer();
                    if (p != null && p.getPlayWhenReady()) {
                        scheduleMobileAutoHide();
                    } else {
                        mobileHandler.removeCallbacks(mobileHideRunnable);
                    }
                }
            });
        }
        if (sbMobProgress != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                sbMobProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFF0033));
                sbMobProgress.setSecondaryProgressTintList(android.content.res.ColorStateList.valueOf(0x88FFFFFF));
                sbMobProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x55FFFFFF));
                sbMobProgress.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFF0033));
            } else {
                if (sbMobProgress.getProgressDrawable() != null) {
                    sbMobProgress.getProgressDrawable().setColorFilter(0xFFFF0033, android.graphics.PorterDuff.Mode.SRC_IN);
                }
                if (sbMobProgress.getThumb() != null) {
                    sbMobProgress.getThumb().setColorFilter(0xFFFF0033, android.graphics.PorterDuff.Mode.SRC_IN);
                }
            }
            sbMobProgress.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(android.widget.SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    SimpleExoPlayer p = (isBound && playerService != null) ? playerService.getPlayer() : null;
                    long dur = p != null ? p.getDuration() : 0L;
                    if (dur > 0 && tvMobPos != null) {
                        tvMobPos.setText(formatTimeMs((dur * progress) / 1000L));
                    }
                }

                @Override
                public void onStartTrackingTouch(android.widget.SeekBar seekBar) {
                    isSeekingBar = true;
                    mobileHandler.removeCallbacks(mobileHideRunnable);
                }

                @Override
                public void onStopTrackingTouch(android.widget.SeekBar seekBar) {
                    isSeekingBar = false;
                    SimpleExoPlayer p = (isBound && playerService != null) ? playerService.getPlayer() : null;
                    if (p != null && !playerService.isCurrentLive()) {
                        long dur = p.getDuration();
                        if (dur > 0) {
                            long target = (dur * seekBar.getProgress()) / 1000L;
                            p.seekTo(target);
                            lastSeekTargetMs = target;
                            lastSeekTimeMs = android.os.SystemClock.elapsedRealtime();
                        }
                    }
                    updateMobileProgressUi();
                    scheduleMobileAutoHide();
                }
            });
        }
        setMobileControlsVisible(true);
    }

    private void updateMobileCenterSpacing(boolean fullscreenMode) {
        if (btnMobRew != null) {
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams) btnMobRew.getLayoutParams();
            if (lp != null) {
                lp.leftMargin = dp(fullscreenMode ? 18 : 10);
                btnMobRew.setLayoutParams(lp);
            }
        }
        if (btnMobFwd != null) {
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams) btnMobFwd.getLayoutParams();
            if (lp != null) {
                lp.rightMargin = dp(fullscreenMode ? 18 : 10);
                btnMobFwd.setLayoutParams(lp);
            }
        }
        if (btnMobPlayPause != null) {
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams) btnMobPlayPause.getLayoutParams();
            if (lp != null) {
                int m = dp(fullscreenMode ? 22 : 12);
                lp.leftMargin = m;
                lp.rightMargin = m;
                btnMobPlayPause.setLayoutParams(lp);
            }
        }
    }

    private void setMobileControlsVisible(boolean show) {
        if (isTvDevice) return;
        mobileCtrlVisible = show;
        if (mobileCtrlOverlay != null) mobileCtrlOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
        if (topBar != null) topBar.setVisibility(show ? View.VISIBLE : View.GONE);
        mobileHandler.removeCallbacks(mobileProgressRunnable);
        mobileHandler.removeCallbacks(mobileHideRunnable);
        if (show) {
            syncMobileControlsState();
            mobileHandler.post(mobileProgressRunnable);
            scheduleMobileAutoHide();
        }
    }

    private void scheduleMobileAutoHide() {
        if (isTvDevice) return;
        mobileHandler.removeCallbacks(mobileHideRunnable);
        if (mobileCtrlVisible) {
            mobileHandler.postDelayed(mobileHideRunnable, 3500L);
        }
    }

    private void syncMobileControlsState() {
        if (isTvDevice) return;
        boolean live = (isBound && playerService != null) ? playerService.isCurrentLive() : pendingIsLive;
        if (btnMobRew != null) btnMobRew.setVisibility(live ? View.INVISIBLE : View.VISIBLE);
        if (btnMobFwd != null) btnMobFwd.setVisibility(live ? View.INVISIBLE : View.VISIBLE);
        if (sbMobProgress != null) sbMobProgress.setVisibility(live ? View.INVISIBLE : View.VISIBLE);
        if (tvMobDur != null) tvMobDur.setVisibility(live ? View.GONE : View.VISIBLE);
        if (live && tvMobPos != null) {
            tvMobPos.setText("\u25CF LIVE");
            tvMobPos.setTextColor(0xFFFF3B30);
        } else if (tvMobPos != null) {
            tvMobPos.setTextColor(0xFFFFFFFF);
        }
        updateMobilePlayPauseIcon();
        updateMobileProgressUi();
    }

    private void updateMobilePlayPauseIcon() {
        if (isTvDevice || btnMobPlayPause == null) return;
        SimpleExoPlayer p = (isBound && playerService != null) ? playerService.getPlayer() : null;
        boolean playing = p != null && p.getPlayWhenReady() && p.getPlaybackState() != Player.STATE_ENDED;
        btnMobPlayPause.setImageDrawable(new UiIconDrawable(
                playing ? UiIconDrawable.PAUSE : UiIconDrawable.PLAY, 0xFFFFFFFF));
        boolean buffering = progressLoading != null && progressLoading.getVisibility() == View.VISIBLE;
        btnMobPlayPause.setVisibility(buffering ? View.INVISIBLE : View.VISIBLE);
    }

    private void updateMobileProgressUi() {
        if (isTvDevice || isSeekingBar) return;
        if (!isBound || playerService == null || playerService.getPlayer() == null) return;
        if (playerService.isCurrentLive()) return;
        SimpleExoPlayer p = playerService.getPlayer();
        long pos = Math.max(0L, p.getCurrentPosition());
        long dur = p.getDuration();
        long buf = Math.max(0L, p.getBufferedPosition());
        if (tvMobPos != null) tvMobPos.setText(formatTimeMs(pos));
        if (dur > 0) {
            if (tvMobDur != null) tvMobDur.setText(formatTimeMs(dur));
            if (sbMobProgress != null) {
                sbMobProgress.setProgress((int) Math.min(1000L, (pos * 1000L) / dur));
                sbMobProgress.setSecondaryProgress((int) Math.min(1000L, (buf * 1000L) / dur));
            }
        } else if (tvMobDur != null) {
            tvMobDur.setText("0:00");
        }
    }

    private void resetSeekAccumulator() {
        lastSeekTargetMs = -1L;
        lastSeekTimeMs = 0L;
        accumSeekDeltaMs = 0L;
    }

    private void performSeekRelative(long deltaMs, boolean centeredBadge) {
        if (!isBound || playerService == null || playerService.getPlayer() == null) return;
        if (playerService.isCurrentLive()) {
            if (isTvDevice && playerView != null) playerView.showController();
            return;
        }
        SimpleExoPlayer p = playerService.getPlayer();
        long now = android.os.SystemClock.elapsedRealtime();
        boolean chain = (now - lastSeekTimeMs < 1300L && lastSeekTargetMs >= 0L);
        long basePos = chain ? lastSeekTargetMs : Math.max(0L, p.getCurrentPosition());
        long target = Math.max(0L, basePos + deltaMs);
        long dur = p.getDuration();
        if (dur > 0 && target > dur) target = dur;

        if (chain && ((accumSeekDeltaMs > 0 && deltaMs > 0) || (accumSeekDeltaMs < 0 && deltaMs < 0))) {
            accumSeekDeltaMs += deltaMs;
        } else {
            accumSeekDeltaMs = deltaMs;
        }
        lastSeekTargetMs = target;
        lastSeekTimeMs = now;
        p.seekTo(target);

        if (!isTvDevice) updateMobileProgressUi();
        long sec = Math.abs(accumSeekDeltaMs) / 1000L;
        String label = accumSeekDeltaMs >= 0
                ? ("+" + sec + " dtk \u00BB  \u2022  " + formatTimeMs(target))
                : ("\u00AB -" + sec + " dtk  \u2022  " + formatTimeMs(target));
        showSeekBadge(label, centeredBadge ? 0 : (deltaMs < 0 ? -1 : 1));
    }

    private void showSeekBadge(String text, int side) {
        if (tvSeekBadge == null) return;
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) tvSeekBadge.getLayoutParams();
        if (lp != null) {
            if (side < 0) {
                lp.gravity = android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.LEFT;
                lp.leftMargin = dp(24);
                lp.rightMargin = 0;
            } else if (side > 0) {
                lp.gravity = android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.RIGHT;
                lp.rightMargin = dp(24);
                lp.leftMargin = 0;
            } else {
                lp.gravity = android.view.Gravity.CENTER;
                lp.leftMargin = 0;
                lp.rightMargin = 0;
            }
            tvSeekBadge.setLayoutParams(lp);
        }
        tvSeekBadge.setText(text);
        tvSeekBadge.setVisibility(View.VISIBLE);
        mobileHandler.removeCallbacks(seekBadgeHideRunnable);
        mobileHandler.postDelayed(seekBadgeHideRunnable, 1100L);
    }

    private String formatTimeMs(long ms) {
        long safe = Math.max(0L, ms);
        long totalSec = safe / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void dismissActiveSheet() {
        try {
            if (activeSheetDialog != null && activeSheetDialog.isShowing()) {
                activeSheetDialog.dismiss();
            }
        } catch (Exception ignored) {
        }
        activeSheetDialog = null;
    }

    private String formatSpeedLabel(float speed) {
        if (Math.abs(speed - 1.0f) < 0.01f) return "Normal";
        if (Math.abs(speed - Math.round(speed)) < 0.01f) return Math.round(speed) + "x";
        return speed + "x";
    }

    private String getCurrentQualityLabel(String vid, int curQ) {
        if (curQ == -1) return "Audio Saja";
        if (curQ == 0) {
            int autoH = (vid != null && !vid.isEmpty())
                    ? com.scanpro.smartyt.core.VisionOsResolver.pickHeight(vid, 0) : 0;
            return autoH > 0 ? ("Auto (" + autoH + "p)") : "Auto";
        }
        return curQ + "p";
    }

    private android.app.Dialog createBottomSheetDialog() {
        dismissActiveSheet();
        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);
        dlg.setOnDismissListener(d -> {
            if (activeSheetDialog == dlg) activeSheetDialog = null;
            if (!isTvDevice && mobileCtrlVisible) scheduleMobileAutoHide();
        });
        activeSheetDialog = dlg;
        return dlg;
    }

    private android.widget.LinearLayout setupBottomSheetContent(final android.app.Dialog dlg, String titleText) {
        android.widget.FrameLayout outer = new android.widget.FrameLayout(this);
        outer.setPadding(dp(10), 0, dp(10), dp(10));
        outer.setOnClickListener(v -> dlg.dismiss());

        android.widget.LinearLayout card = new android.widget.LinearLayout(this);
        card.setOrientation(android.widget.LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setPadding(0, dp(8), 0, dp(8));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF212121);
        cardBg.setCornerRadius(dp(14));
        card.setBackground(cardBg);

        View handle = new View(this);
        GradientDrawable hBg = new GradientDrawable();
        hBg.setColor(0x55FFFFFF);
        hBg.setCornerRadius(dp(2));
        handle.setBackground(hBg);
        android.widget.LinearLayout.LayoutParams hlp =
                new android.widget.LinearLayout.LayoutParams(dp(38), dp(4));
        hlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(8);
        card.addView(handle, hlp);

        if (titleText != null && !titleText.isEmpty()) {
            TextView tvH = new TextView(this);
            tvH.setText(titleText);
            tvH.setTextColor(0xFFF1F1F1);
            tvH.setTextSize(15f);
            tvH.setTypeface(tvH.getTypeface(), android.graphics.Typeface.BOLD);
            tvH.setPadding(dp(16), dp(2), dp(16), dp(8));
            card.addView(tvH);
        }

        ScrollView scroll = new ScrollView(this);
        android.widget.LinearLayout list = new android.widget.LinearLayout(this);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        scroll.addView(list);
        card.addView(scroll, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        outer.addView(card, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dlg.setContentView(outer);

        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            w.setGravity(android.view.Gravity.BOTTOM);
            int width = isFullscreen
                    ? Math.min(getResources().getDisplayMetrics().widthPixels - dp(24), dp(420))
                    : ViewGroup.LayoutParams.MATCH_PARENT;
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.45f);
        }
        return list;
    }

    private TextView addSheetRow(android.widget.LinearLayout parent, int iconType, int iconColor,
                                 String title, String value, int valueColor,
                                 boolean showArrow, final Runnable onClick) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        row.setClickable(true);
        row.setFocusable(true);

        android.graphics.drawable.StateListDrawable sel = new android.graphics.drawable.StateListDrawable();
        sel.addState(new int[]{android.R.attr.state_pressed}, new android.graphics.drawable.ColorDrawable(0x28FFFFFF));
        sel.addState(new int[]{android.R.attr.state_focused}, new android.graphics.drawable.ColorDrawable(0x22FFFFFF));
        sel.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        row.setBackground(sel);

        if (iconType >= 0) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(new UiIconDrawable(iconType, iconColor));
            android.widget.LinearLayout.LayoutParams ilp =
                    new android.widget.LinearLayout.LayoutParams(dp(22), dp(22));
            ilp.rightMargin = dp(16);
            row.addView(iv, ilp);
        }

        TextView tvLabel = new TextView(this);
        tvLabel.setText(title);
        tvLabel.setTextColor(iconColor == 0xFFFF8A80 ? 0xFFFF8A80 : 0xFFF1F1F1);
        tvLabel.setTextSize(14f);
        tvLabel.setSingleLine(true);
        tvLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(tvLabel, new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvVal = new TextView(this);
        tvVal.setText(value != null ? value : "");
        tvVal.setTextColor(valueColor);
        tvVal.setTextSize(13f);
        tvVal.setSingleLine(true);
        tvVal.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvVal.setMaxWidth(dp(140));
        row.addView(tvVal);

        if (showArrow) {
            TextView tvArr = new TextView(this);
            tvArr.setText("  \u203A");
            tvArr.setTextColor(0xFF999999);
            tvArr.setTextSize(18f);
            row.addView(tvArr);
        }

        row.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });
        parent.addView(row, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return tvVal;
    }

    private void showMobileSettingsSheet() {
        if (!isBound || playerService == null) return;
        final PlayerService.QueueItem cur = playerService.getCurrentItem();
        final String vid = (cur != null && cur.videoId != null && !cur.videoId.isEmpty()) ? cur.videoId : pendingVideoId;
        final boolean isLive = playerService.isCurrentLive();
        final int curQ = playerService.getCurrentMaxHeight();
        final boolean isAudio = (curQ == -1);
        final SimpleExoPlayer exo = playerService.getPlayer();
        final float curSpeed = (exo != null && exo.getPlaybackParameters() != null)
                ? exo.getPlaybackParameters().speed : 1.0f;

        final android.app.Dialog dlg = createBottomSheetDialog();
        android.widget.LinearLayout list = setupBottomSheetContent(dlg, "Setelan Pemutar");

        addSheetRow(list, UiIconDrawable.SETTINGS, 0xFFF1F1F1,
                "Kualitas Video", getCurrentQualityLabel(vid, curQ), 0xFFAAAAAA, true, () -> {
                    dlg.dismiss();
                    showQualitySheet();
                });

        if (!isLive && exo != null) {
            addSheetRow(list, UiIconDrawable.SPEED, 0xFFF1F1F1,
                    "Kecepatan Putar", formatSpeedLabel(curSpeed), 0xFFAAAAAA, true, () -> {
                        dlg.dismiss();
                        showSpeedSheet();
                    });
        }

        boolean apOn = com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(this);
        final TextView[] apValHolder = new TextView[1];
        apValHolder[0] = addSheetRow(list, UiIconDrawable.PLAY, 0xFFF1F1F1,
                "Autoplay Berikutnya", apOn ? "ON" : "OFF", apOn ? 0xFF64B5F6 : 0xFFAAAAAA, false, () -> {
                    toggleAutoplay();
                    boolean nowOn = com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(this);
                    apValHolder[0].setText(nowOn ? "ON" : "OFF");
                    apValHolder[0].setTextColor(nowOn ? 0xFF64B5F6 : 0xFFAAAAAA);
                });

        if (!isLive && exo != null) {
            boolean loopOn = exo.getRepeatMode() == Player.REPEAT_MODE_ONE;
            final TextView[] loopValHolder = new TextView[1];
            loopValHolder[0] = addSheetRow(list, UiIconDrawable.REPEAT, 0xFFF1F1F1,
                    "Ulangi Video (Loop)", loopOn ? "ON" : "OFF", loopOn ? 0xFF64B5F6 : 0xFFAAAAAA, false, () -> {
                        boolean next = exo.getRepeatMode() != Player.REPEAT_MODE_ONE;
                        exo.setRepeatMode(next ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
                        loopValHolder[0].setText(next ? "ON" : "OFF");
                        loopValHolder[0].setTextColor(next ? 0xFF64B5F6 : 0xFFAAAAAA);
                        Toast.makeText(this, "Ulangi video: " + (next ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    });
        }

        addSheetRow(list, UiIconDrawable.AUDIO, isAudio ? 0xFF64B5F6 : 0xFFF1F1F1,
                "Mode Audio Saja", isAudio ? "Aktif" : "OFF", isAudio ? 0xFF64B5F6 : 0xFFAAAAAA, false, () -> {
                    dlg.dismiss();
                    toggleAudioOnly();
                });

        if (canUsePip()) {
            addSheetRow(list, UiIconDrawable.PIP, 0xFFF1F1F1,
                    "Minimize (PiP)", "", 0xFFAAAAAA, false, () -> {
                        dlg.dismiss();
                        enterPipIfSupported();
                    });
        }

        if (!pendingIsShort) {
            addSheetRow(list, isFullscreen ? UiIconDrawable.FULLSCREEN_EXIT : UiIconDrawable.FULLSCREEN, 0xFFF1F1F1,
                    isFullscreen ? "Keluar Layar Penuh" : "Layar Penuh", "", 0xFFAAAAAA, false, () -> {
                        dlg.dismiss();
                        toggleFullscreen();
                    });
        }

        String safeAuthor = pendingAuthor != null ? pendingAuthor.trim() : "";
        if (!safeAuthor.isEmpty() || (pendingChannelId != null && !pendingChannelId.isEmpty())) {
            addSheetRow(list, UiIconDrawable.CHANNEL, 0xFFF1F1F1,
                    "Buka Channel", safeAuthor.isEmpty() ? "" : safeAuthor, 0xFFAAAAAA, true, () -> {
                        dlg.dismiss();
                        openChannelSearch(pendingAuthor);
                    });
        }

        addSheetRow(list, UiIconDrawable.CLOSE, 0xFFFF8A80,
                "Hentikan Pemutaran", "", 0xFFFF8A80, false, () -> {
                    dlg.dismiss();
                    if (isBound && playerService != null) {
                        playerService.stopPlayback();
                    }
                    finish();
                });

        dlg.show();
    }

    private void showQualitySheet() {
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
        labelList.add(autoPicked > 0 ? ("Auto (" + autoPicked + "p)") : "Auto");
        heightList.add(0);

        if (!avail.isEmpty()) {
            for (Integer h : avail) {
                labelList.add(h + "p");
                heightList.add(h);
            }
        } else {
            int[] std = {1080, 720, 480, 360, 240, 144};
            for (int h : std) {
                labelList.add(h + "p");
                heightList.add(h);
            }
        }
        labelList.add("Audio Saja");
        heightList.add(-1);

        final android.app.Dialog dlg = createBottomSheetDialog();
        android.widget.LinearLayout list = setupBottomSheetContent(dlg, "Kualitas Video");
        for (int i = 0; i < heightList.size(); i++) {
            final int chosen = heightList.get(i);
            boolean active = (curQ == chosen);
            addSheetRow(list, -1, 0xFFF1F1F1,
                    labelList.get(i), active ? "\u2713" : "", active ? 0xFF64B5F6 : 0xFFAAAAAA, false, () -> {
                        dlg.dismiss();
                        applyChosenQuality(vid, isShort, isLive, chosen);
                    });
        }
        dlg.show();
    }

    private void showSpeedSheet() {
        if (!isBound || playerService == null || playerService.getPlayer() == null) return;
        final SimpleExoPlayer exo = playerService.getPlayer();
        final float curSpeed = exo.getPlaybackParameters() != null ? exo.getPlaybackParameters().speed : 1.0f;
        final float[] speeds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};

        final android.app.Dialog dlg = createBottomSheetDialog();
        android.widget.LinearLayout list = setupBottomSheetContent(dlg, "Kecepatan Putar");
        for (final float spd : speeds) {
            boolean active = Math.abs(curSpeed - spd) < 0.01f;
            addSheetRow(list, -1, 0xFFF1F1F1,
                    formatSpeedLabel(spd), active ? "\u2713" : "", active ? 0xFF64B5F6 : 0xFFAAAAAA, false, () -> {
                        dlg.dismiss();
                        exo.setPlaybackParameters(new PlaybackParameters(spd, 1.0f));
                        Toast.makeText(this, "Kecepatan: " + formatSpeedLabel(spd), Toast.LENGTH_SHORT).show();
                    });
        }
        dlg.show();
    }

    private void applyChosenQuality(String vid, boolean isShort, boolean isLive, int chosen) {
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
    }

    private void showQualityDialog() {
        if (!isTvDevice) {
            showQualitySheet();
            return;
        }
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
                .setItems(labels, (dialog, which) -> applyChosenQuality(vid, isShort, isLive, heights[which]))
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
                performSeekRelative(10000L, true);
                playerView.showController();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                performSeekRelative(-10000L, true);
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
            View curFocus = getCurrentFocus();
            boolean exoCtrlFocused = !topFocused && curFocus != null
                    && curFocus != playerView && playerView.hasFocus();
            if (!ctrlVisible) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    playerService.togglePlayPause();
                    playerView.showController();
                    focusExoPlayPause();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    performSeekRelative(10000L, true);
                    playerView.showController();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    performSeekRelative(-10000L, true);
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
                } else if (!topFocused && !exoCtrlFocused && code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    performSeekRelative(10000L, true);
                    playerView.showController();
                    return true;
                } else if (!topFocused && !exoCtrlFocused && code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    performSeekRelative(-10000L, true);
                    playerView.showController();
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
            resetSeekAccumulator();
            updateMetadataUi(item.title, item.author, item.channelAvatarUrl, item.videoId, item.isLive);
            if (!isTvDevice) syncMobileControlsState();
            applyOrientationAndChrome();
        });
    }

    private void updateBufferingSpinner(boolean requested) {
        if (progressLoading == null) return;
        boolean show = requested;
        if (isResolvingRelated || isSwitchingQuality) {
            show = true;
        } else if (isBound && playerService != null && playerService.getPlayer() != null) {
            Player p = playerService.getPlayer();
            if (p.isPlaying() || p.getPlaybackState() != Player.STATE_BUFFERING) {
                show = false;
            }
        }
        progressLoading.setVisibility(show ? View.VISIBLE : View.GONE);
        bufferingGuardHandler.removeCallbacks(bufferingGuardRunnable);
        if (show) {
            lastGuardPos = (isBound && playerService != null && playerService.getPlayer() != null)
                    ? playerService.getPlayer().getCurrentPosition() : -1L;
            bufferingGuardHandler.postDelayed(bufferingGuardRunnable, 400L);
        } else {
            lastGuardPos = -1L;
        }
        if (!isTvDevice) updateMobilePlayPauseIcon();
    }

    @Override
    public void onBufferingChanged(boolean isBuffering) {
        runOnUiThread(() -> updateBufferingSpinner(isBuffering));
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        runOnUiThread(() -> {
            if (isPlaying) {
                updateBufferingSpinner(false);
            }
            if (!isTvDevice) {
                updateMobilePlayPauseIcon();
                if (isPlaying && mobileCtrlVisible) {
                    scheduleMobileAutoHide();
                } else if (!isPlaying) {
                    mobileHandler.removeCallbacks(mobileHideRunnable);
                }
            }
        });
    }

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
        mobileHandler.removeCallbacksAndMessages(null);
        dismissActiveSheet();
        if (relatedExecutor != null) {
            relatedExecutor.shutdownNow();
            relatedExecutor = null;
        }
        if (executor != null) {
            executor.shutdownNow();
        }
        if (isBound && playerService != null) {
            playerService.removePlaybackListener(PlayerActivity.this);
            unbindService(connection);
            isBound = false;
        }
        bufferingGuardHandler.removeCallbacksAndMessages(null);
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