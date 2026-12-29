package com.scanpro.smartyt;

import android.Manifest;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.scanpro.smartyt.core.FeedCache;
import com.scanpro.smartyt.core.HistoryHelper;
import com.scanpro.smartyt.core.PlayHandoff;
import com.scanpro.smartyt.core.InnerTubeExtractor;
import com.scanpro.smartyt.core.ResolvedStream;
import com.scanpro.smartyt.core.VideoItem;
import com.scanpro.smartyt.player.PlayerActivity;
import com.scanpro.smartyt.player.PlayerService;
import com.scanpro.smartyt.ui.UiIconDrawable;
import com.scanpro.smartyt.ui.VideoAdapter;
import com.scanpro.smartyt.updater.ModuleUpdater;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements PlayerService.PlaybackListener {
    private static final String PREFS_NAME = "smartyt_prefs";
    private static final String KEY_UI_MODE = "ui_mode_override";
    private static final String KEY_UPDATE_URL = "update_manifest_url";
    private static final String DEFAULT_UPDATE_URL = "https://raw.githubusercontent.com/aanarewak/SmartYTPlayer/main/updates/module_version.json";
    private static final int REQ_NOTIF_PERMISSION = 201;

    private static final int TAB_HOME = 0;
    private static final int TAB_SHORTS = 1;
    private static final int TAB_LIVE = 2;
    private static final int TAB_SEARCH = 3;
    private static final int TAB_HISTORY = 4;

    private static final String[] CHIP_LABELS = {
            "Semua", "Musik", "Berita", "Gaming", "Teknologi", "Live", "Podcast", "Olahraga"
    };
    private static final String[] CHIP_QUERIES = {
            "", "musik indonesia terbaru", "berita indonesia hari ini",
            "gaming indonesia", "review teknologi indonesia", "__LIVE__",
            "podcast indonesia", "olahraga indonesia terbaru"
    };

    private boolean isTvDevice = false;
    private int currentTab = TAB_HOME;
    private String lastClickedChannelId = "";
    private int selectedChip = 0;
    private String lastQuery = "";
    private volatile int requestToken = 0;
    private volatile boolean isResolving = false;

    private SharedPreferences prefs;
    private ModuleUpdater updater;
    private com.scanpro.smartyt.updater.AppUpdater appUpdater;
    private InnerTubeExtractor extractor;
    private ExecutorService executor;
    private VideoAdapter adapter;
    private PagerSnapHelper snapHelper;

    private EditText etSearch;
    private android.widget.ScrollView suggestScroll;
    private LinearLayout suggestList;
    private ExecutorService suggestExecutor;
    private final android.os.Handler suggestHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicInteger suggestToken = new java.util.concurrent.atomic.AtomicInteger(0);
    private Runnable pendingSuggestRunnable;
    private boolean suppressSuggestOnce = false;
    private String lastSuggestedQuery = "";
    private RecyclerView rvVideos;
    private View tvSearchSections;
    private View tvSearchChipsBar;
    private TextView tvSearchChipVideos;
    private TextView tvSearchChipShorts;
    private TextView tvSearchChipLive;
    private TextView tvSearchHdrVideos;
    private TextView tvSearchHdrShorts;
    private TextView tvSearchHdrLive;
    private RecyclerView rvSearchVideos;
    private RecyclerView rvSearchShorts;
    private RecyclerView rvSearchLive;
    private VideoAdapter tvSearchVideosAdapter;
    private VideoAdapter tvSearchShortsAdapter;
    private VideoAdapter tvSearchLiveAdapter;
    private ProgressBar progressFeed;
    private View emptyContainer;
    private TextView tvStatus;
    private View navHome;
    private View navShorts;
    private View navLive;
    private View navHistory;
    private final android.os.Handler miniWatchHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private String miniWatchLastVideoId = "";
    private final Runnable miniWatchRunnable = new Runnable() {
        @Override
        public void run() {
            syncMiniPlayerFromService();
            miniWatchHandler.postDelayed(this, 500);
        }
    };
    private View historyHeader;
    private View btnClearHistory;
    private ImageView navHistoryIcon;
    private TextView navHistoryText;

    // Mobile-only views
    private View headerDefault;
    private View searchBarContainer;
    private View chipScroll;
    private LinearLayout chipContainer;
    private ImageView navHomeIcon, navShortsIcon, navLiveIcon, navSettingsIcon;
    private TextView navHomeText, navShortsText, navLiveText, navSettingsText;
    private View miniPlayer;
    private ProgressBar miniProgress;
    private ImageView miniThumb, miniBtnPlay, miniBtnClose;
    private TextView miniTitle, miniAuthor;
    private UiIconDrawable miniPlayIcon, miniPauseIcon;
    private UiIconDrawable homeIcon, homeFilledIcon, shortsIcon, liveIcon, settingsIcon;
    private String lastMiniVideoId = "";

    // Mobile-only inline Shorts player
    private static final class CachedShortStream {
        final ResolvedStream stream;
        final long cachedAtMs;
        CachedShortStream(ResolvedStream stream, long cachedAtMs) {
            this.stream = stream;
            this.cachedAtMs = cachedAtMs;
        }
    }
    private static final long SHORT_CACHE_TTL_MS = 20L * 60L * 1000L;
    private SimpleExoPlayer shortsPlayer;
    private com.google.android.exoplayer2.ui.PlayerView shortsPlayerView;
    private ExecutorService shortsResolveExecutor;
    private final java.util.LinkedHashMap<String, CachedShortStream> shortStreamCache =
            new java.util.LinkedHashMap<String, CachedShortStream>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, CachedShortStream> eldest) {
                    return size() > 20;
                }
            };
    private final java.util.Set<String> shortPrefetchingIds = new java.util.HashSet<>();
    private int currentShortPos = -1;
    private int activeShortPlayingPos = -1;
    private String lastRecordedShortId = "";
    private String currentShortFallbackMuxed = "";
    private boolean currentShortTriedFallback = false;
    private volatile int shortPlayToken = 0;
    private final Handler shortsHandler = new Handler(Looper.getMainLooper());
    private final Runnable shortsProgressRunnable = new Runnable() {
        @Override
        public void run() {
            if (isTvDevice || !isAlive() || currentTab != TAB_SHORTS || shortsPlayer == null) return;
            View card = findShortViewAt(currentShortPos);
            if (card != null) {
                ProgressBar pb = card.findViewById(R.id.short_seek_progress);
                if (pb != null) {
                    long dur = shortsPlayer.getDuration();
                    if (dur > 0 && dur != C.TIME_UNSET) {
                        pb.setVisibility(View.VISIBLE);
                        pb.setProgress((int) Math.min(1000L, (Math.max(0L, shortsPlayer.getCurrentPosition()) * 1000L) / dur));
                    } else {
                        pb.setVisibility(View.GONE);
                    }
                }
            }
            shortsHandler.postDelayed(this, 250L);
        }
    };
    private final Runnable shortsPauseFadeRunnable = new Runnable() {
        @Override
        public void run() {
            if (isTvDevice || currentTab != TAB_SHORTS || shortsPlayer == null) return;
            if (shortsPlayer.getPlayWhenReady()) {
                View card = findShortViewAt(currentShortPos);
                if (card != null) {
                    ImageView icon = card.findViewById(R.id.short_pause_icon);
                    if (icon != null) icon.setVisibility(View.GONE);
                }
            }
        }
    };
    private final RecyclerView.OnScrollListener shortsScrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrollStateChanged(RecyclerView recyclerView, int newState) {
            if (isTvDevice || currentTab != TAB_SHORTS) return;
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                checkAndPlaySnappedShort();
            }
        }
    };

    private PlayerService playerService;
    private boolean isServiceBound = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            updateMiniPlayerProgress();
            if (isServiceBound && playerService != null && miniPlayer != null
                    && miniPlayer.getVisibility() == View.VISIBLE) {
                uiHandler.postDelayed(this, 1000);
            }
        }
    };

    private final ServiceConnection miniConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            PlayerService.LocalBinder binder = (PlayerService.LocalBinder) service;
            playerService = binder.getService();
            isServiceBound = true;
            playerService.setPlaybackListener(MainActivity.this);
            refreshMiniPlayer();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            isServiceBound = false;
            playerService = null;
            hideMiniPlayer();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.scanpro.smartyt.core.TrustedSsl.init(getApplicationContext());
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        isTvDevice = resolveIsTvMode();
        setContentView(isTvDevice ? R.layout.activity_main_tv : R.layout.activity_main_mobile);

        updater = new ModuleUpdater(this);
        appUpdater = new com.scanpro.smartyt.updater.AppUpdater(this);
        if (updater.getInstalledConfigVersion() >= InnerTubeExtractor.BUILTIN_CONFIG_VERSION) {
            com.scanpro.smartyt.core.VisionOsResolver.applyConfig(updater.getModuleConfig());
        }
        extractor = new InnerTubeExtractor(this);
        executor = Executors.newFixedThreadPool(2);
        suggestExecutor = Executors.newSingleThreadExecutor();
        if (!isTvDevice) {
            shortsResolveExecutor = Executors.newFixedThreadPool(2);
        }
        snapHelper = new PagerSnapHelper();

        bindViews();
        requestNotificationPermissionIfNeeded();
        Intent initIntent = getIntent();
        if (initIntent != null && initIntent.hasExtra("PLAY_VIDEO_ID")) {
            loadTab(TAB_HOME);
            handleIncomingChannelQuery(initIntent);
        } else if (initIntent != null && initIntent.hasExtra("OPEN_SEARCH_QUERY")) {
            handleIncomingChannelQuery(initIntent);
        } else {
            loadTab(TAB_HOME);
        }
        if (!isTvDevice) {
            applyYoutubeMobileIcons();
        }

        if (isTvDevice) {
            navHome.requestFocus();
        }

        updater.checkAndUpdateAsync(getUpdateUrl(), (updated, version, message) -> {
            if (isAlive()) {
                if (updater.getInstalledConfigVersion() >= InnerTubeExtractor.BUILTIN_CONFIG_VERSION) {
                    com.scanpro.smartyt.core.VisionOsResolver.applyConfig(updater.getModuleConfig());
                }
                if (updated) {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                }
                appUpdater.checkForUpdateAsync(MainActivity.this, getUpdateUrl(), true);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        startMiniWatch();
        if (currentTab == TAB_HISTORY) { loadTab(TAB_HISTORY); }
        if (!isTvDevice) {
            try {
                Intent svc = new Intent(this, PlayerService.class);
                bindService(svc, miniConnection, 0);
            } catch (Exception ignored) {
            }
            if (currentTab == TAB_SHORTS && adapter != null && adapter.getItemCount() > 0 && currentShortPos >= 0) {
                PlayerService activeSvc = PlayerService.getActiveInstance();
                boolean svcPlaying = activeSvc != null && activeSvc.getPlayer() != null && activeSvc.getPlayer().getPlayWhenReady();
                if (!svcPlaying) {
                    rvVideos.post(() -> {
                        if (isAlive() && currentTab == TAB_SHORTS) {
                            resumeOrPlayShortAt(currentShortPos);
                        }
                    });
                }
            }
        }
    }

    @Override
    protected void onPause() {
        if (!isTvDevice) {
            pauseInlineShorts();
        }
        uiHandler.removeCallbacks(progressTicker);
        if (isServiceBound) {
            if (playerService != null) {
                playerService.removePlaybackListener(this);
            }
            try {
                unbindService(miniConnection);
            } catch (Exception ignored) {
            }
            isServiceBound = false;
            playerService = null;
        }
        stopMiniWatch();
        super.onPause();
    }

    private boolean resolveIsTvMode() {
        String override = prefs.getString(KEY_UI_MODE, "auto");
        if ("tv".equals(override)) return true;
        if ("mobile".equals(override)) return false;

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

    private void bindViews() {
        etSearch = findViewById(R.id.et_search);
        rvVideos = findViewById(R.id.rv_videos);
        progressFeed = findViewById(R.id.progress_feed);
        emptyContainer = findViewById(R.id.empty_container);
        tvStatus = findViewById(R.id.tv_status);
        navHome = findViewById(R.id.nav_home);
        navShorts = findViewById(R.id.nav_shorts);
        navLive = findViewById(R.id.nav_live);

        adapter = new VideoAdapter(isTvDevice ? VideoAdapter.MODE_TV : VideoAdapter.MODE_MOBILE,
                (item, position) -> {
                    if (!isTvDevice && currentTab == TAB_SHORTS) {
                        handleShortCardTap(position);
                        return;
                    }
                    lastClickedChannelId = item.channelId;
                    resolveAndPlay(item.videoId, item.isShort, item.title, item.author, item.channelAvatarUrl, item.channelId);
                });
        if (!isTvDevice) {
            adapter.setOnShortActionListener((item, position) -> {
                pauseInlineShorts();
                lastClickedChannelId = item.channelId;
                resolveAndPlay(item.videoId, true, item.title, item.author, item.channelAvatarUrl, item.channelId);
            });
            rvVideos.addOnScrollListener(shortsScrollListener);
            rvVideos.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
                @Override
                public void onChildViewAttachedToWindow(View view) {}

                @Override
                public void onChildViewDetachedFromWindow(View view) {
                    detachShortsPlayerFromIfParent(view);
                }
            });
        }
        rvVideos.setAdapter(adapter);
        rvVideos.setHasFixedSize(false);
        if (isTvDevice) {
            bindTvSearchSections();
        }

        findViewById(R.id.btn_go).setOnClickListener(v -> handleSearchOrDirectPlay());
        findViewById(R.id.btn_retry).setOnClickListener(v -> loadTab(currentTab));
        navHome.setOnClickListener(v -> {
            selectedChip = 0;
            updateChipSelection();
            loadTab(TAB_HOME);
        });
        navShorts.setOnClickListener(v -> loadTab(TAB_SHORTS));
        navLive.setOnClickListener(v -> loadTab(TAB_LIVE));
        navHistory = findViewById(R.id.nav_history);
        navHistoryIcon = findViewById(R.id.nav_history_icon);
        navHistoryText = findViewById(R.id.nav_history_text);
        historyHeader = findViewById(R.id.history_header);
        btnClearHistory = findViewById(R.id.btn_clear_history);
        if (navHistory != null) navHistory.setOnClickListener(v -> loadTab(TAB_HISTORY));
        if (btnClearHistory != null) btnClearHistory.setOnClickListener(v -> confirmClearHistory());
        View tabSubHistory = findViewById(R.id.tab_sub_history);
        View tabSubPlaylist = findViewById(R.id.tab_sub_playlist);
        if (tabSubHistory != null) {
            tabSubHistory.setOnClickListener(v -> {
                if (tabSubHistory instanceof TextView) ((TextView) tabSubHistory).setTextColor(0xFFFFFFFF);
                if (tabSubPlaylist instanceof TextView) ((TextView) tabSubPlaylist).setTextColor(0xFFB0B0B0);
                loadTab(TAB_HISTORY);
            });
        }
        if (tabSubPlaylist != null) {
            tabSubPlaylist.setOnClickListener(v -> {
                if (tabSubHistory instanceof TextView) ((TextView) tabSubHistory).setTextColor(0xFFB0B0B0);
                if (tabSubPlaylist instanceof TextView) ((TextView) tabSubPlaylist).setTextColor(0xFFFFFFFF);
                showPlaylistBrowserDialog();
            });
        }
        findViewById(R.id.nav_settings).setOnClickListener(v -> showSettingsDialog());

        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            boolean isEnter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || isEnter) {
                handleSearchOrDirectPlay();
                return true;
            }
            return false;
        });

        if (!isTvDevice) {
            bindMobileChrome();
        }
        setupSearchSuggestions();
    }

    private void bindMobileChrome() {
        headerDefault = findViewById(R.id.header_default);
        searchBarContainer = findViewById(R.id.search_bar_container);
        chipScroll = findViewById(R.id.chip_scroll);
        chipContainer = findViewById(R.id.chip_container);

        ImageView brandIcon = findViewById(R.id.iv_brand_icon);
        brandIcon.setImageDrawable(new UiIconDrawable(UiIconDrawable.BRAND_PLAY, 0xFFFFFFFF));

        ImageView btnSearchOpen = findViewById(R.id.btn_search_open);
        btnSearchOpen.setImageDrawable(new UiIconDrawable(UiIconDrawable.SEARCH, 0xFFF1F1F1));
        btnSearchOpen.setOnClickListener(v -> openSearchBar());

        ImageView btnTopSettings = findViewById(R.id.btn_top_settings);
        btnTopSettings.setImageDrawable(new UiIconDrawable(UiIconDrawable.SETTINGS, 0xFFF1F1F1));
        btnTopSettings.setOnClickListener(v -> showSettingsDialog());

        ImageView btnSearchClose = findViewById(R.id.btn_search_close);
        btnSearchClose.setImageDrawable(new UiIconDrawable(UiIconDrawable.BACK, 0xFFF1F1F1));
        btnSearchClose.setOnClickListener(v -> closeSearchBar());

        ImageView btnGo = findViewById(R.id.btn_go);
        btnGo.setImageDrawable(new UiIconDrawable(UiIconDrawable.SEARCH, 0xFFF1F1F1));

        navHomeIcon = findViewById(R.id.nav_home_icon);
        navShortsIcon = findViewById(R.id.nav_shorts_icon);
        navLiveIcon = findViewById(R.id.nav_live_icon);
        navSettingsIcon = findViewById(R.id.nav_settings_icon);
        navHomeText = findViewById(R.id.nav_home_text);
        navShortsText = findViewById(R.id.nav_shorts_text);
        navLiveText = findViewById(R.id.nav_live_text);
        navSettingsText = findViewById(R.id.nav_settings_text);

        homeIcon = new UiIconDrawable(UiIconDrawable.HOME, 0xFF9E9E9E);
        homeFilledIcon = new UiIconDrawable(UiIconDrawable.HOME_FILLED, 0xFFFFFFFF);
        shortsIcon = new UiIconDrawable(UiIconDrawable.SHORTS, 0xFF9E9E9E);
        liveIcon = new UiIconDrawable(UiIconDrawable.LIVE, 0xFF9E9E9E);
        settingsIcon = new UiIconDrawable(UiIconDrawable.SETTINGS, 0xFF9E9E9E);
        navSettingsIcon.setImageDrawable(settingsIcon);

        miniPlayer = findViewById(R.id.mini_player);
        miniProgress = findViewById(R.id.mini_progress);
        miniThumb = findViewById(R.id.mini_thumb);
        miniTitle = findViewById(R.id.mini_title);
        miniAuthor = findViewById(R.id.mini_author);
        miniBtnPlay = findViewById(R.id.mini_btn_play);
        miniBtnClose = findViewById(R.id.mini_btn_close);

        miniPlayIcon = new UiIconDrawable(UiIconDrawable.PLAY, 0xFFFFFFFF);
        miniPauseIcon = new UiIconDrawable(UiIconDrawable.PAUSE, 0xFFFFFFFF);
        miniBtnPlay.setImageDrawable(miniPauseIcon);
        miniBtnClose.setImageDrawable(new UiIconDrawable(UiIconDrawable.CLOSE, 0xFFCCCCCC));

        miniPlayer.setOnClickListener(v -> {
            Intent i = new Intent(MainActivity.this, PlayerActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
        });
        // Listener miniBtnPlay & miniBtnClose dipasang di applyYoutubeMobileIcons()

        buildCategoryChips();
    }

    private void buildCategoryChips() {
        if (chipContainer == null) return;
        chipContainer.removeAllViews();
        int padH = dp(13);
        int padV = dp(7);
        int gap = dp(8);
        for (int i = 0; i < CHIP_LABELS.length; i++) {
            final int index = i;
            TextView chip = new TextView(this);
            chip.setText(CHIP_LABELS[i]);
            chip.setTextSize(13f);
            chip.setBackgroundResource(isTvDevice ? R.drawable.bg_chip : R.drawable.bg_chip_yt);
            chip.setPadding(padH, padV, padH, padV);
            chip.setClickable(true);
            chip.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            if (i < CHIP_LABELS.length - 1) lp.rightMargin = gap;
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                selectedChip = index;
                updateChipSelection();
                String q = CHIP_QUERIES[index];
                if ("__LIVE__".equals(q)) {
                    loadTab(TAB_LIVE);
                } else if (q.isEmpty()) {
                    loadTab(TAB_HOME);
                } else {
                    hideSuggestions();
                    lastQuery = q;
                    loadTab(TAB_SEARCH);
                }
            });
            chipContainer.addView(chip);
        }
        updateChipSelection();
    }

    private void updateChipSelection() {
        if (chipContainer == null) return;
        for (int i = 0; i < chipContainer.getChildCount(); i++) {
            TextView chip = (TextView) chipContainer.getChildAt(i);
            boolean active = (i == selectedChip);
            chip.setSelected(active);
            chip.setTextColor(active ? 0xFF0F0F0F : 0xFFF1F1F1);
        }
    }

    private void openSearchBar() {
        if (headerDefault == null || searchBarContainer == null) return;
        headerDefault.setVisibility(View.GONE);
        searchBarContainer.setVisibility(View.VISIBLE);
        etSearch.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT);
        }
        String cur = etSearch.getText() != null ? etSearch.getText().toString() : "";
        if (!cur.trim().isEmpty()) {
            scheduleSuggestions(cur);
        }
    }

    private void closeSearchBar() {
        if (headerDefault == null || searchBarContainer == null) return;
        hideSuggestions();
        hideKeyboard();
        searchBarContainer.setVisibility(View.GONE);
        headerDefault.setVisibility(View.VISIBLE);
    }

    private void applyYoutubeMobileIcons() {
        ImageView ivLogo = findViewById(R.id.iv_brand_icon);
        if (ivLogo != null) {
            ivLogo.setBackground(null);
            ivLogo.setPadding(0, 0, 0, 0);
            ivLogo.setImageResource(R.drawable.ic_yt_logo_mark);
        }
        ImageView bSearch = findViewById(R.id.btn_search_open);
        if (bSearch != null) bSearch.setImageResource(R.drawable.ic_yt_search);
        ImageView bSet = findViewById(R.id.btn_top_settings);
        if (bSet != null) bSet.setImageResource(R.drawable.ic_yt_settings);
        ImageView bClose = findViewById(R.id.btn_search_close);
        if (bClose != null) bClose.setImageResource(R.drawable.ic_yt_back);
        ImageView bGo = findViewById(R.id.btn_go);
        if (bGo != null) bGo.setImageResource(R.drawable.ic_yt_search);
        if (miniBtnPlay != null) {
            miniBtnPlay.setOnClickListener(v -> {
                com.scanpro.smartyt.player.PlayerService svc =
                        com.scanpro.smartyt.player.PlayerService.getActiveInstance();
                if (svc != null) {
                    svc.smartTogglePlayPause();
                    syncMiniPlayerFromService();
                }
            });
        }
        if (miniBtnClose != null) {
            miniBtnClose.setOnClickListener(v -> {
                com.scanpro.smartyt.player.PlayerService svc =
                        com.scanpro.smartyt.player.PlayerService.getActiveInstance();
                if (svc != null) {
                    svc.stopPlayback();
                }
                if (miniPlayer != null) miniPlayer.setVisibility(View.GONE);
                miniWatchLastVideoId = "";
            });
        }
    }

    private void startMiniWatch() {
        if (isTvDevice || miniPlayer == null) return;
        miniWatchHandler.removeCallbacks(miniWatchRunnable);
        syncMiniPlayerFromService();
        miniWatchHandler.postDelayed(miniWatchRunnable, 500);
    }

    private void stopMiniWatch() {
        miniWatchHandler.removeCallbacks(miniWatchRunnable);
    }

    private void syncMiniPlayerFromService() {
        if (isTvDevice || miniPlayer == null || !isAlive()) return;
        if (currentTab == TAB_SHORTS) {
            if (miniPlayer.getVisibility() != View.GONE) miniPlayer.setVisibility(View.GONE);
            return;
        }
        com.scanpro.smartyt.player.PlayerService svc =
                com.scanpro.smartyt.player.PlayerService.getActiveInstance();
        if (svc == null || !svc.hasActivePlayback()) {
            if (miniPlayer.getVisibility() != View.GONE) {
                miniPlayer.setVisibility(View.GONE);
            }
            miniWatchLastVideoId = "";
            return;
        }
        com.scanpro.smartyt.player.PlayerService.QueueItem cur = svc.getCurrentItem();
        if (cur == null) return;
        if (miniPlayer.getVisibility() != View.VISIBLE) {
            miniPlayer.setVisibility(View.VISIBLE);
        }
        if (miniTitle != null) miniTitle.setText(cur.title != null ? cur.title : "");
        if (miniAuthor != null) miniAuthor.setText(cur.author != null ? cur.author : "");

        String vid = cur.videoId != null ? cur.videoId : "";
        if (miniThumb != null && !vid.isEmpty() && !vid.equals(miniWatchLastVideoId)) {
            miniWatchLastVideoId = vid;
            com.bumptech.glide.Glide.with(this)
                    .load("https://i.ytimg.com/vi/" + vid + "/mqdefault.jpg")
                    .centerCrop()
                    .into(miniThumb);
        }

        com.google.android.exoplayer2.SimpleExoPlayer p = svc.getPlayer();
        boolean playing = p != null && p.getPlayWhenReady();
        if (miniBtnPlay != null && miniPlayIcon != null && miniPauseIcon != null) {
            miniBtnPlay.setImageDrawable(playing ? miniPauseIcon : miniPlayIcon);
        }
        if (miniProgress != null) {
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
    }

    private void confirmClearHistory() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Hapus riwayat tontonan?")
                .setMessage("Semua daftar video yang baru diputar dan preferensi algoritma lokal akan dibersihkan.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus", (d, w) -> {
                    HistoryHelper.clearHistory(MainActivity.this);
                    Toast.makeText(MainActivity.this, "Riwayat dibersihkan", Toast.LENGTH_SHORT).show();
                    if (currentTab == TAB_HISTORY) {
                        loadTab(TAB_HISTORY);
                    }
                })
                .show();
    }

    private void updateNavVisuals(int tab) {
        if (tab != TAB_SEARCH) {
            hideSuggestions();
        }
        if (!isTvDevice) {
            if (headerDefault != null) {
                boolean showSearch = searchBarContainer != null && searchBarContainer.getVisibility() == View.VISIBLE;
                if (tab == TAB_SHORTS) {
                    if (showSearch) closeSearchBar();
                    headerDefault.setVisibility(View.GONE);
                } else if (!showSearch) {
                    headerDefault.setVisibility(View.VISIBLE);
                }
            }
            if (tab == TAB_SHORTS) {
                hideMiniPlayer();
            } else {
                syncMiniPlayerFromService();
            }
        }
        navHome.setSelected(tab == TAB_HOME);
        navShorts.setSelected(tab == TAB_SHORTS);
        navLive.setSelected(tab == TAB_LIVE);
        if (navHistory != null) navHistory.setSelected(tab == TAB_HISTORY);
        if (isTvDevice) return;

        boolean h = tab == TAB_HOME;
        boolean s = tab == TAB_SHORTS;
        boolean l = tab == TAB_LIVE;
        boolean r = tab == TAB_HISTORY;

        navHomeIcon.setImageResource(h ? R.drawable.ic_yt_home_filled : R.drawable.ic_yt_home_outline);
        navHomeText.setTextColor(h ? 0xFFFFFFFF : 0xFFB0B0B0);

        navShortsIcon.setImageResource(s ? R.drawable.ic_yt_shorts_filled : R.drawable.ic_yt_shorts_outline);
        navShortsText.setTextColor(s ? 0xFFFFFFFF : 0xFFB0B0B0);

        navLiveIcon.setImageResource(l ? R.drawable.ic_yt_live_filled : R.drawable.ic_yt_live_outline);
        navLiveText.setTextColor(l ? 0xFFFFFFFF : 0xFFB0B0B0);

        if (navHistoryIcon != null) {
            navHistoryIcon.setImageResource(r ? R.drawable.ic_yt_history_filled : R.drawable.ic_yt_history_outline);
        }
        if (navHistoryText != null) {
            navHistoryText.setTextColor(r ? 0xFFFFFFFF : 0xFFB0B0B0);
        }
        if (navSettingsText != null) {
            navSettingsText.setTextColor(0xFFB0B0B0);
        }
        if (chipScroll != null) {
            chipScroll.setVisibility((tab == TAB_SHORTS || tab == TAB_HISTORY) ? View.GONE : View.VISIBLE);
        }
        if (historyHeader != null) {
            historyHeader.setVisibility(tab == TAB_HISTORY ? View.VISIBLE : View.GONE);
        }
    }

    private void configureRecyclerForTab(int tab) {
        if (isTvDevice) {
            snapHelper.attachToRecyclerView(null);
            int widthDp = getResources().getConfiguration().screenWidthDp;
            int cols = widthDp >= 720 ? 3 : 2;
            rvVideos.setLayoutManager(new GridLayoutManager(this, cols));
            adapter.setMode(VideoAdapter.MODE_TV);
        } else if (tab == TAB_SHORTS) {
            rvVideos.setPadding(0, 0, 0, 0);
            rvVideos.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
            adapter.setMode(VideoAdapter.MODE_SHORT);
            snapHelper.attachToRecyclerView(rvVideos);
        } else {
            rvVideos.setPadding(0, 0, 0, dp(10));
            stopAndReleaseInlineShorts();
            snapHelper.attachToRecyclerView(null);
            Configuration cfg = getResources().getConfiguration();
            boolean wideTablet = cfg.screenWidthDp >= 900;
            boolean mediumWide = cfg.smallestScreenWidthDp >= 600
                    || cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
            if (wideTablet) {
                rvVideos.setLayoutManager(new GridLayoutManager(this, 3));
            } else if (mediumWide) {
                rvVideos.setLayoutManager(new GridLayoutManager(this, 2));
            } else {
                rvVideos.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
            }
            adapter.setMode(VideoAdapter.MODE_MOBILE);
        }
    }

    private void loadTab(final int tab) {
        currentTab = tab;
        updateNavVisuals(tab);
        configureRecyclerForTab(tab);

        if (!isTvDevice && tab == TAB_SHORTS) {
            resetInlineShortsState();
            pauseActiveServiceAudio();
        }

        progressFeed.setVisibility(View.VISIBLE);
        emptyContainer.setVisibility(View.GONE);
        adapter.setItems(null);
        if (isTvDevice && tvSearchSections != null) {
            tvSearchSections.setVisibility(View.GONE);
            rvVideos.setVisibility(tab == TAB_SEARCH ? View.GONE : View.VISIBLE);
        }

        final int token = ++requestToken;
        final String querySnapshot = lastQuery;
        final int chipSnapshot = selectedChip;

        if (tab == TAB_HISTORY) {
            progressFeed.setVisibility(View.GONE);
            List<VideoItem> recent = HistoryHelper.getRecentVideos(MainActivity.this, 40);
            if (recent.isEmpty()) {
                showEmpty("Belum ada riwayat tontonan.");
            } else {
                emptyContainer.setVisibility(View.GONE);
                adapter.setItems(recent);
                rvVideos.scrollToPosition(0);
            }
            return;
        }

        executor.execute(() -> {
            try {
                final List<VideoItem> result;
                if (tab == TAB_SHORTS) {
                    List<VideoItem> rawShorts = extractor.fetchShortsFeed();
                    result = isTvDevice ? rawShorts : FeedCache.filterShortsOnly(rawShorts);
                } else if (tab == TAB_LIVE) {
                    result = extractor.fetchLiveFeed();
                } else if (tab == TAB_SEARCH) {
                    result = extractor.search(querySnapshot, false, false);
                } else {
                    List<VideoItem> baseHome = isTvDevice
                            ? extractor.fetchHomeFeed()
                            : extractor.fetchHomeFeedVideosOnly();
                    if (chipSnapshot == 0 && HistoryHelper.hasHistory(MainActivity.this)) {
                        List<VideoItem> combined = new java.util.ArrayList<>();
                        List<String> seeds = isTvDevice
                                ? HistoryHelper.getRecommendationSeedQueries(MainActivity.this, 2)
                                : HistoryHelper.getRecommendationSeedQueries(MainActivity.this, 2, true);
                        for (String sq : seeds) {
                            try {
                                List<VideoItem> seedItems = isTvDevice
                                        ? extractor.search(sq, false, false)
                                        : extractor.search(sq, false, false, true);
                                if (seedItems != null) combined.addAll(seedItems);
                            } catch (Exception ignored) {
                            }
                        }
                        if (baseHome != null) combined.addAll(baseHome);
                        result = isTvDevice ? combined : FeedCache.filterVideosOnly(combined);
                    } else {
                        result = isTvDevice ? baseHome : FeedCache.filterVideosOnly(baseHome);
                    }
                }

                runOnUiThread(() -> {
                    if (!isAlive() || token != requestToken) return;
                    progressFeed.setVisibility(View.GONE);
                    if (result == null || result.isEmpty()) {
                        showEmpty("Tidak ada video ditemukan.");
                    } else {
                        emptyContainer.setVisibility(View.GONE);
                        List<VideoItem> rankedResult = (tab == TAB_HOME && chipSnapshot == 0)
                                ? HistoryHelper.rankHomeRecommendations(MainActivity.this, result)
                                : HistoryHelper.dedupeAndRank(MainActivity.this, result, false);
                        if (isTvDevice) {
                            FeedCache.setItems(rankedResult);
                        } else if (tab == TAB_HOME) {
                            rankedResult = FeedCache.filterVideosOnly(rankedResult);
                            FeedCache.setItems(rankedResult);
                        } else if (tab != TAB_SHORTS) {
                            FeedCache.setItems(FeedCache.filterVideosOnly(rankedResult));
                        }
                        if (isTvDevice && tab == TAB_SEARCH && tvSearchSections != null) {
                            renderTvSearchSections(rankedResult);
                        } else {
                            if (tvSearchSections != null) tvSearchSections.setVisibility(View.GONE);
                            rvVideos.setVisibility(View.VISIBLE);
                            adapter.setItems(rankedResult);
                            rvVideos.scrollToPosition(0);
                            if (!isTvDevice && tab == TAB_SHORTS && !rankedResult.isEmpty()) {
                                rvVideos.post(() -> {
                                    if (isAlive() && currentTab == TAB_SHORTS) {
                                        playShortAtPosition(0);
                                    }
                                });
                            }
                        }
                    }
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    if (!isAlive() || token != requestToken) return;
                    progressFeed.setVisibility(View.GONE);
                    String msg = e.getMessage() != null ? e.getMessage() : "Koneksi bermasalah";
                    showEmpty("Gagal memuat daftar:\n" + msg);
                });
            }
        });
    }
    private void showEmpty(String message) {
        tvStatus.setText(message);
        emptyContainer.setVisibility(View.VISIBLE);
    }

    private void handleSearchOrDirectPlay() {
        String input = etSearch.getText() != null ? etSearch.getText().toString().trim() : "";
        hideSuggestions();
        hideKeyboard();
        if (input.isEmpty()) {
            Toast.makeText(this, "Masukkan kata kunci atau link YouTube", Toast.LENGTH_SHORT).show();
            return;
        }
        String directId = InnerTubeExtractor.extractVideoId(input);
        if (!directId.isEmpty()) {
            resolveAndPlay(directId, input.contains("/shorts/"), "", "", "");
        } else {
            lastQuery = input;
            selectedChip = -1;
            updateChipSelection();
            loadTab(TAB_SEARCH);
        }
    }

    private void resolveAndPlay(final String videoId, final boolean isShortHint, final String fallbackTitle, final String fallbackAuthor, final String fallbackAvatar) {
        resolveAndPlay(videoId, isShortHint, fallbackTitle, fallbackAuthor, fallbackAvatar, lastClickedChannelId);
    }

    private void resolveAndPlay(final String videoId, final boolean isShortHint, final String fallbackTitle, final String fallbackAuthor, final String fallbackAvatar, final String channelIdHint) {
        if (isResolving) {
            Toast.makeText(this, "Sedang memuat video sebelumnya...", Toast.LENGTH_SHORT).show();
            return;
        }
        isResolving = true;
        progressFeed.setVisibility(View.VISIBLE);
        Toast.makeText(this, "Menyiapkan stream...", Toast.LENGTH_SHORT).show();

        executor.execute(() -> {
            try {
                int prefQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(this);
                int maxH = prefQ == -1 ? 360 : (prefQ <= 0 ? 1080 : prefQ);
                final ResolvedStream stream = extractor.resolveStream(videoId, isShortHint, maxH);
                runOnUiThread(() -> {
                    isResolving = false;
                    if (!isAlive()) return;
                    progressFeed.setVisibility(View.GONE);

                    String title = (stream.title != null && !stream.title.isEmpty()) ? stream.title : fallbackTitle;
                    String author = (stream.author != null && !stream.author.isEmpty()) ? stream.author : fallbackAuthor;
                    String avatar = fallbackAvatar != null ? fallbackAvatar : "";
                    String chId = (channelIdHint != null && !channelIdHint.isEmpty()) ? channelIdHint : "";

                    long seq = PlayHandoff.put(
                            stream.videoId, stream.videoUrl, stream.audioUrl, stream.fallbackMuxedUrl,
                            title, author, avatar, chId, stream.isLive, stream.isShort
                    );

                    Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                    i.setAction("com.scanpro.smartyt.PLAY_" + seq);
                    i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    i.putExtra("HANDOFF_SEQ", seq);
                    i.putExtra("STREAM_URL", stream.videoUrl);
                    i.putExtra("AUDIO_URL", stream.audioUrl);
                    i.putExtra("FALLBACK_MUXED_URL", stream.fallbackMuxedUrl);
                    i.putExtra("STREAM_AVATAR", avatar);
                    i.putExtra("STREAM_CHANNEL_ID", chId);
                    i.putExtra("STREAM_TITLE", title);
                    i.putExtra("STREAM_AUTHOR", author);
                    i.putExtra("VIDEO_ID", stream.videoId);
                    i.putExtra("IS_LIVE", stream.isLive);
                    i.putExtra("IS_SHORT", stream.isShort);
                    i.putExtra("IS_TV_MODE", isTvDevice);
                    android.util.Log.i("SmartYTFlow", "MA.launch seq=" + seq + " id=" + stream.videoId + " title=" + title + " src=" + stream.source);
                    startActivity(i);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    isResolving = false;
                    if (!isAlive()) return;
                    progressFeed.setVisibility(View.GONE);
                    String err = e.getMessage() != null ? e.getMessage() : "Error tidak diketahui";
                    Toast.makeText(MainActivity.this, "Gagal memutar: " + err, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void refreshMiniPlayer() {
        if (isTvDevice || miniPlayer == null) return;
        if (currentTab == TAB_SHORTS) {
            hideMiniPlayer();
            return;
        }
        if (!isServiceBound || playerService == null) {
            hideMiniPlayer();
            return;
        }
        PlayerService.QueueItem item = playerService.getCurrentItem();
        if (item == null || item.videoUrl == null || item.videoUrl.isEmpty()) {
            hideMiniPlayer();
            return;
        }
        miniPlayer.setVisibility(View.VISIBLE);
        miniTitle.setText(item.title != null && !item.title.isEmpty() ? item.title : "SmartYT Lite");
        miniAuthor.setText(item.isLive ? "LIVE" : (item.author != null ? item.author : "YouTube"));

        if (item.videoId != null && !item.videoId.isEmpty() && !item.videoId.equals(lastMiniVideoId)) {
            lastMiniVideoId = item.videoId;
            Glide.with(this)
                    .load("https://i.ytimg.com/vi/" + item.videoId + "/mqdefault.jpg")
                    .placeholder(new ColorDrawable(0xFF181818))
                    .error(new ColorDrawable(0xFF181818))
                    .centerCrop()
                    .into(miniThumb);
        }
        updateMiniPlayButton();
        updateMiniPlayerProgress();
        uiHandler.removeCallbacks(progressTicker);
        // Progress mini-player disinkronkan oleh miniWatchRunnable (500 ms)
    }

    private void updateMiniPlayButton() {
        if (miniBtnPlay == null || playerService == null || playerService.getPlayer() == null) return;
        boolean playing = playerService.getPlayer().getPlayWhenReady();
        miniBtnPlay.setImageDrawable(playing ? miniPauseIcon : miniPlayIcon);
    }

    private void updateMiniPlayerProgress() {
        if (miniProgress == null || !isServiceBound || playerService == null) return;
        SimpleExoPlayer p = playerService.getPlayer();
        PlayerService.QueueItem item = playerService.getCurrentItem();
        if (p == null || item == null) return;
        if (item.isLive) {
            miniProgress.setProgress(1000);
            return;
        }
        long dur = p.getDuration();
        long pos = p.getCurrentPosition();
        if (dur > 0 && dur != C.TIME_UNSET) {
            int val = (int) Math.min(1000, Math.max(0, (pos * 1000L) / dur));
            miniProgress.setProgress(val);
        } else {
            miniProgress.setProgress(0);
        }
    }

    private void hideMiniPlayer() {
        uiHandler.removeCallbacks(progressTicker);
        if (miniPlayer != null) {
            miniPlayer.setVisibility(View.GONE);
        }
        lastMiniVideoId = "";
    }

    private void showSettingsDialog() {
        String title = "Setelan (v" + appUpdater.getCurrentVersionName()
                + " | DEX v" + updater.getInstalledModuleVersion()
                + " | Cfg v" + Math.max(updater.getInstalledConfigVersion(), InnerTubeExtractor.BUILTIN_CONFIG_VERSION) + ")";
        boolean autoplayOn = com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(this);
        int defQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(this);
        String[] options = {
                "Cek Update Aplikasi (APK)",
                "Cek Update Engine YT (Tanpa Install)",
                "Ubah URL Manifest Update",
                "Mode Tampilan: " + getModeOverrideLabel(),
                "Putar Link / ID YouTube",
                "Autoplay Berikutnya: " + (autoplayOn ? "ON" : "OFF"),
                "Kualitas Default: " + com.scanpro.smartyt.core.AppPrefs.qualityLabel(defQ)
        };
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        appUpdater.checkForUpdateAsync(this, getUpdateUrl(), false);
                    } else if (which == 1) {
                        Toast.makeText(this, "Memeriksa update engine YT...", Toast.LENGTH_SHORT).show();
                        updater.checkAndUpdateAsync(getUpdateUrl(), (updated, version, message) -> {
                            if (isAlive()) {
                                if (updater.getInstalledConfigVersion() >= InnerTubeExtractor.BUILTIN_CONFIG_VERSION) {
                                    com.scanpro.smartyt.core.VisionOsResolver.applyConfig(updater.getModuleConfig());
                                }
                                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                            }
                        });
                    } else if (which == 2) {
                        showUpdateUrlDialog();
                    } else if (which == 3) {
                        showModeOverrideDialog();
                    } else if (which == 4) {
                        showDirectUrlDialog();
                    } else if (which == 5) {
                        boolean nextVal = !com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(this);
                        com.scanpro.smartyt.core.AppPrefs.setAutoplayEnabled(this, nextVal);
                        Toast.makeText(this, "Autoplay: " + (nextVal ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    } else if (which == 6) {
                        final String[] qLabels = {"Auto (Terbaik <=1080p)", "1080p", "720p", "480p", "360p", "Audio saja"};
                        final int[] qValues = {0, 1080, 720, 480, 360, -1};
                        new AlertDialog.Builder(this)
                                .setTitle("Pilih Kualitas Default")
                                .setItems(qLabels, (d2, w2) -> {
                                    com.scanpro.smartyt.core.AppPrefs.setDefaultQuality(this, qValues[w2]);
                                    Toast.makeText(this, "Default: " + qLabels[w2], Toast.LENGTH_SHORT).show();
                                })
                                .show();
                    }
                })
                .show();
    }

    private void showPlaylistBrowserDialog() {
        java.util.List<com.scanpro.smartyt.core.PlaylistHelper.PlaylistInfo> pls =
                com.scanpro.smartyt.core.PlaylistHelper.getPlaylists(this);
        String[] labels = new String[pls.size() + 1];
        labels[0] = "+ Buat Playlist Baru";
        for (int i = 0; i < pls.size(); i++) {
            labels[i + 1] = pls.get(i).name + " (" + pls.get(i).count + " video)";
        }
        new AlertDialog.Builder(this)
                .setTitle("Playlist Lokal")
                .setItems(labels, (d, which) -> {
                    if (which == 0) {
                        final EditText input = new EditText(this);
                        input.setSingleLine(true);
                        input.setHint("Nama playlist");
                        new AlertDialog.Builder(this)
                                .setTitle("Buat Playlist Baru")
                                .setView(input)
                                .setPositiveButton("Buat", (d2, w2) -> {
                                    com.scanpro.smartyt.core.PlaylistHelper.createPlaylist(this, input.getText().toString());
                                    Toast.makeText(this, "Playlist dibuat", Toast.LENGTH_SHORT).show();
                                    showPlaylistBrowserDialog();
                                })
                                .setNegativeButton("Batal", null)
                                .show();
                    } else {
                        com.scanpro.smartyt.core.PlaylistHelper.PlaylistInfo picked = pls.get(which - 1);
                        java.util.List<VideoItem> pItems = com.scanpro.smartyt.core.PlaylistHelper.getPlaylistItems(this, picked.id);
                        if (pItems.isEmpty()) {
                            new AlertDialog.Builder(this)
                                    .setTitle(picked.name)
                                    .setMessage("Playlist ini masih kosong. Tambahkan video lewat tombol titik tiga (⋮) di kartu video.")
                                    .setPositiveButton("Tutup", null)
                                    .setNegativeButton("Hapus Playlist", (d3, w3) -> {
                                        com.scanpro.smartyt.core.PlaylistHelper.deletePlaylist(this, picked.id);
                                        Toast.makeText(this, "Playlist dihapus", Toast.LENGTH_SHORT).show();
                                    })
                                    .show();
                        } else {
                            emptyContainer.setVisibility(View.GONE);
                            if (tvSearchSections != null) tvSearchSections.setVisibility(View.GONE);
                            rvVideos.setVisibility(View.VISIBLE);
                            adapter.setItems(pItems);
                            rvVideos.scrollToPosition(0);
                            Toast.makeText(this, "Menampilkan: " + picked.name, Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .show();
    }

    private void bindTvSearchSections() {
        tvSearchSections = findViewById(R.id.tv_search_sections);
        if (tvSearchSections == null) return;
        tvSearchChipsBar = findViewById(R.id.tv_search_chips_bar);
        tvSearchChipVideos = findViewById(R.id.tv_search_chip_videos);
        tvSearchChipShorts = findViewById(R.id.tv_search_chip_shorts);
        tvSearchChipLive = findViewById(R.id.tv_search_chip_live);
        tvSearchHdrVideos = findViewById(R.id.tv_search_hdr_videos);
        tvSearchHdrShorts = findViewById(R.id.tv_search_hdr_shorts);
        tvSearchHdrLive = findViewById(R.id.tv_search_hdr_live);
        rvSearchVideos = findViewById(R.id.rv_search_videos);
        rvSearchShorts = findViewById(R.id.rv_search_shorts);
        rvSearchLive = findViewById(R.id.rv_search_live);

        VideoAdapter.OnItemClickListener playClick = (item, position) -> {
            lastClickedChannelId = item.channelId;
            resolveAndPlay(item.videoId, item.isShort, item.title, item.author, item.channelAvatarUrl, item.channelId);
        };

        tvSearchVideosAdapter = new VideoAdapter(VideoAdapter.MODE_TV_CARD, playClick);
        rvSearchVideos.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(
                this, 2, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false));
        androidx.core.view.ViewCompat.setNestedScrollingEnabled(rvSearchVideos, false);
        rvSearchVideos.setAdapter(tvSearchVideosAdapter);

        tvSearchShortsAdapter = new VideoAdapter(VideoAdapter.MODE_TV_SHORT_CARD, playClick);
        rvSearchShorts.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(
                this, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false));
        androidx.core.view.ViewCompat.setNestedScrollingEnabled(rvSearchShorts, false);
        rvSearchShorts.setAdapter(tvSearchShortsAdapter);

        tvSearchLiveAdapter = new VideoAdapter(VideoAdapter.MODE_TV_CARD, playClick);
        rvSearchLive.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(
                this, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false));
        androidx.core.view.ViewCompat.setNestedScrollingEnabled(rvSearchLive, false);
        rvSearchLive.setAdapter(tvSearchLiveAdapter);

        if (tvSearchChipVideos != null) tvSearchChipVideos.setOnClickListener(v -> jumpToTvSection(tvSearchHdrVideos, rvSearchVideos));
        if (tvSearchChipShorts != null) tvSearchChipShorts.setOnClickListener(v -> jumpToTvSection(tvSearchHdrShorts, rvSearchShorts));
        if (tvSearchChipLive != null) tvSearchChipLive.setOnClickListener(v -> jumpToTvSection(tvSearchHdrLive, rvSearchLive));
    }

    private void renderTvSearchSections(java.util.List<VideoItem> allItems) {
        java.util.ArrayList<VideoItem> longList = new java.util.ArrayList<>();
        java.util.ArrayList<VideoItem> shortList = new java.util.ArrayList<>();
        java.util.ArrayList<VideoItem> liveList = new java.util.ArrayList<>();
        if (allItems != null) {
            for (VideoItem item : allItems) {
                if (item == null) continue;
                if (item.isLive) {
                    liveList.add(item);
                } else if (item.isShort) {
                    shortList.add(item);
                } else {
                    longList.add(item);
                }
            }
        }

        boolean hasLong = !longList.isEmpty();
        boolean hasShort = !shortList.isEmpty();
        boolean hasLive = !liveList.isEmpty();

        if (tvSearchChipsBar != null) {
            tvSearchChipsBar.setVisibility((hasLong || hasShort || hasLive) ? View.VISIBLE : View.GONE);
        }

        if (tvSearchChipVideos != null) {
            tvSearchChipVideos.setVisibility(hasLong ? View.VISIBLE : View.GONE);
            tvSearchChipVideos.setText("Video (" + longList.size() + ")");
        }
        if (tvSearchHdrVideos != null) {
            tvSearchHdrVideos.setVisibility(hasLong ? View.VISIBLE : View.GONE);
            tvSearchHdrVideos.setText("Video (" + longList.size() + ")");
        }
        if (rvSearchVideos != null) {
            rvSearchVideos.setVisibility(hasLong ? View.VISIBLE : View.GONE);
            if (hasLong) {
                int span = longList.size() >= 4 ? 2 : 1;
                androidx.recyclerview.widget.RecyclerView.LayoutManager lm = rvSearchVideos.getLayoutManager();
                if (lm instanceof androidx.recyclerview.widget.GridLayoutManager) {
                    ((androidx.recyclerview.widget.GridLayoutManager) lm).setSpanCount(span);
                }
                android.view.ViewGroup.LayoutParams lp = rvSearchVideos.getLayoutParams();
                if (lp != null) {
                    float d = getResources().getDisplayMetrics().density;
                    lp.height = Math.round((span == 2 ? 412f : 208f) * d);
                    rvSearchVideos.setLayoutParams(lp);
                }
                tvSearchVideosAdapter.setItems(longList);
                rvSearchVideos.scrollToPosition(0);
            } else {
                tvSearchVideosAdapter.setItems(null);
            }
        }

        if (tvSearchChipShorts != null) {
            tvSearchChipShorts.setVisibility(hasShort ? View.VISIBLE : View.GONE);
            tvSearchChipShorts.setText("Shorts (" + shortList.size() + ")");
        }
        if (tvSearchHdrShorts != null) {
            tvSearchHdrShorts.setVisibility(hasShort ? View.VISIBLE : View.GONE);
            tvSearchHdrShorts.setText("Shorts (" + shortList.size() + ")");
        }
        if (rvSearchShorts != null) {
            rvSearchShorts.setVisibility(hasShort ? View.VISIBLE : View.GONE);
            tvSearchShortsAdapter.setItems(hasShort ? shortList : null);
            if (hasShort) rvSearchShorts.scrollToPosition(0);
        }

        if (tvSearchChipLive != null) {
            tvSearchChipLive.setVisibility(hasLive ? View.VISIBLE : View.GONE);
            tvSearchChipLive.setText("Live (" + liveList.size() + ")");
        }
        if (tvSearchHdrLive != null) {
            tvSearchHdrLive.setVisibility(hasLive ? View.VISIBLE : View.GONE);
            tvSearchHdrLive.setText("Live (" + liveList.size() + ")");
        }
        if (rvSearchLive != null) {
            rvSearchLive.setVisibility(hasLive ? View.VISIBLE : View.GONE);
            tvSearchLiveAdapter.setItems(hasLive ? liveList : null);
            if (hasLive) rvSearchLive.scrollToPosition(0);
        }

        rvVideos.setVisibility(View.GONE);
        tvSearchSections.setVisibility(View.VISIBLE);
        hideSuggestions();
        if (tvSearchSections instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) tvSearchSections).scrollTo(0, 0);
        }

        if (etSearch != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
            etSearch.clearFocus();
        }
        if (hasLong) {
            focusFirstChild(rvSearchVideos);
        } else if (hasShort) {
            focusFirstChild(rvSearchShorts);
        } else if (hasLive) {
            focusFirstChild(rvSearchLive);
        }
    }

    private void jumpToTvSection(final View header, final RecyclerView rv) {
        if (tvSearchSections instanceof android.widget.ScrollView && header != null && rv != null) {
            final android.widget.ScrollView sv = (android.widget.ScrollView) tvSearchSections;
            sv.post(() -> {
                sv.smoothScrollTo(0, Math.max(0, header.getTop() - 8));
                focusFirstChild(rv);
            });
        }
    }

    private void focusFirstChild(final RecyclerView rv) {
        if (rv == null || rv.getVisibility() != View.VISIBLE) return;
        rv.scrollToPosition(0);
        rv.post(() -> {
            RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(0);
            if (vh != null && vh.itemView != null) {
                vh.itemView.requestFocus();
            } else if (rv.getChildCount() > 0) {
                rv.getChildAt(0).requestFocus();
            }
        });
    }

    private String getModeOverrideLabel() {
        String v = prefs.getString(KEY_UI_MODE, "auto");
        if ("tv".equals(v)) return "TV / STB";
        if ("mobile".equals(v)) return "Mobile / Tab";
        return "Auto (" + (isTvDevice ? "TV" : "Mobile") + ")";
    }

    private void showModeOverrideDialog() {
        final String[] labels = {"Auto (Deteksi Otomatis)", "Paksa Mode TV / STB", "Paksa Mode Mobile / Tab"};
        final String[] values = {"auto", "tv", "mobile"};
        new AlertDialog.Builder(this)
                .setTitle("Pilih Mode Tampilan")
                .setItems(labels, (dialog, which) -> {
                    prefs.edit().putString(KEY_UI_MODE, values[which]).apply();
                    recreate();
                })
                .show();
    }

    private void showUpdateUrlDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(getUpdateUrl());
        new AlertDialog.Builder(this)
                .setTitle("URL module_version.json")
                .setView(input)
                .setPositiveButton("Simpan", (d, w) -> {
                    String val = input.getText().toString().trim();
                    if (!val.isEmpty()) {
                        prefs.edit().putString(KEY_UPDATE_URL, val).apply();
                        Toast.makeText(this, "URL update disimpan", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showDirectUrlDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("https://youtu.be/... atau ID 11 karakter");
        new AlertDialog.Builder(this)
                .setTitle("Putar Video Langsung")
                .setView(input)
                .setPositiveButton("Putar", (d, w) -> {
                    String val = input.getText().toString().trim();
                    String vid = InnerTubeExtractor.extractVideoId(val);
                    if (!vid.isEmpty()) {
                        resolveAndPlay(vid, val.contains("/shorts/"), "", "", "");
                    }
                })
                .show();
    }

    private String getUpdateUrl() {
        String saved = prefs.getString(KEY_UPDATE_URL, "");
        return (saved != null && !saved.isEmpty()) ? saved : DEFAULT_UPDATE_URL;
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_NOTIF_PERMISSION);
            }
        }
    }

    private static final class MaxHeightScrollView extends android.widget.ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int hSpec = View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, hSpec);
        }
    }

    private void setupSearchSuggestions() {
        if (etSearch == null) return;
        View anchor = !isTvDevice && searchBarContainer != null
                ? searchBarContainer
                : (etSearch.getParent() instanceof View ? (View) etSearch.getParent() : null);
        if (anchor == null || !(anchor.getParent() instanceof LinearLayout)) return;
        LinearLayout parent = (LinearLayout) anchor.getParent();
        if (parent.getOrientation() != LinearLayout.VERTICAL) return;

        int maxH = isTvDevice
                ? Math.min(dp(300), Math.round(getResources().getDisplayMetrics().heightPixels * 0.46f))
                : Math.min(dp(280), Math.round(getResources().getDisplayMetrics().heightPixels * 0.36f));

        suggestScroll = new MaxHeightScrollView(this, maxH);
        suggestScroll.setVisibility(View.GONE);
        suggestScroll.setFillViewport(false);
        suggestScroll.setVerticalScrollBarEnabled(true);
        suggestScroll.setFocusable(false);

        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFF181818);
        if (isTvDevice) {
            bg.setCornerRadius(dp(8));
            bg.setStroke(dp(1), 0xFF333333);
        }
        suggestScroll.setBackground(bg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            suggestScroll.setElevation(dp(8));
        }

        suggestList = new LinearLayout(this);
        suggestList.setOrientation(LinearLayout.VERTICAL);
        suggestList.setFocusable(false);
        suggestScroll.addView(suggestList, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        int idx = parent.indexOfChild(anchor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (isTvDevice) {
            lp.leftMargin = dp(10);
            lp.rightMargin = dp(10);
            lp.bottomMargin = dp(6);
        }
        parent.addView(suggestScroll, idx + 1, lp);

        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(android.text.Editable s) {
                if (suppressSuggestOnce) return;
                scheduleSuggestions(s != null ? s.toString() : "");
            }
        });

        if (isTvDevice) {
            etSearch.setOnKeyListener((v, keyCode, event) -> {
                if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                        && keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                        && suggestScroll != null
                        && suggestScroll.getVisibility() == View.VISIBLE
                        && suggestList != null) {
                    for (int i = 0; i < suggestList.getChildCount(); i++) {
                        View child = suggestList.getChildAt(i);
                        if (child != null && child.isFocusable()) {
                            child.requestFocus();
                            return true;
                        }
                    }
                }
                return false;
            });

            etSearch.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus && suggestScroll != null && suggestScroll.getVisibility() == View.VISIBLE) {
                    suggestHandler.post(() -> {
                        View f = getCurrentFocus();
                        boolean insideSuggest = false;
                        if (f != null && suggestScroll != null) {
                            android.view.ViewParent p = f.getParent();
                            while (p != null) {
                                if (p == suggestScroll) {
                                    insideSuggest = true;
                                    break;
                                }
                                p = p.getParent();
                            }
                        }
                        if (!insideSuggest && f != etSearch) {
                            hideSuggestions();
                        }
                    });
                }
            });
        }
    }

    private void setSearchTextQuietly(String text) {
        if (etSearch == null) return;
        suppressSuggestOnce = true;
        try {
            String safe = text != null ? text : "";
            etSearch.setText(safe);
            etSearch.setSelection(safe.length());
        } finally {
            suppressSuggestOnce = false;
        }
    }

    private void scheduleSuggestions(final String rawQuery) {
        if (suggestScroll == null || suggestList == null || suggestExecutor == null || suggestExecutor.isShutdown()) {
            return;
        }
        if (pendingSuggestRunnable != null) {
            suggestHandler.removeCallbacks(pendingSuggestRunnable);
            pendingSuggestRunnable = null;
        }
        final String trimmed = rawQuery != null ? rawQuery.trim() : "";
        if (trimmed.isEmpty() || !InnerTubeExtractor.extractVideoId(trimmed).isEmpty()) {
            hideSuggestions();
            return;
        }
        String lower = trimmed.toLowerCase(java.util.Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.contains("youtube.com/") || lower.contains("youtu.be/")) {
            hideSuggestions();
            return;
        }
        if (!isTvDevice && (searchBarContainer == null || searchBarContainer.getVisibility() != View.VISIBLE)) {
            hideSuggestions();
            return;
        }
        if (trimmed.equalsIgnoreCase(lastSuggestedQuery) && suggestList.getChildCount() > 0) {
            suggestScroll.setVisibility(View.VISIBLE);
            return;
        }

        final int token = suggestToken.incrementAndGet();
        pendingSuggestRunnable = () -> suggestExecutor.execute(() -> {
            try {
                final java.util.List<String> items = extractor.fetchSearchSuggestions(trimmed);
                runOnUiThread(() -> {
                    if (!isAlive() || token != suggestToken.get()) return;
                    if (!isTvDevice && (searchBarContainer == null || searchBarContainer.getVisibility() != View.VISIBLE)) {
                        hideSuggestions();
                        return;
                    }
                    String now = (etSearch != null && etSearch.getText() != null)
                            ? etSearch.getText().toString().trim() : "";
                    if (!now.equalsIgnoreCase(trimmed)) return;
                    if (items == null || items.isEmpty()) {
                        hideSuggestions();
                    } else {
                        lastSuggestedQuery = trimmed;
                        renderSuggestions(trimmed, items);
                    }
                });
            } catch (Exception e) {
                android.util.Log.w("SmartYTSuggest", "Suggest error: " + e.getMessage());
                runOnUiThread(() -> {
                    if (isAlive() && token == suggestToken.get()) {
                        hideSuggestions();
                    }
                });
            }
        });
        suggestHandler.postDelayed(pendingSuggestRunnable, 260L);
    }

    private android.graphics.drawable.StateListDrawable makeSuggestRowBg() {
        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, new android.graphics.drawable.ColorDrawable(0x28FFFFFF));
        sld.addState(new int[]{android.R.attr.state_focused}, new android.graphics.drawable.ColorDrawable(0x26FFFFFF));
        sld.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        return sld;
    }

    private void renderSuggestions(String query, java.util.List<String> items) {
        if (suggestScroll == null || suggestList == null) return;
        suggestList.removeAllViews();
        int maxCount = Math.min(items.size(), isTvDevice ? 8 : 10);
        String lowerQ = query != null ? query.trim().toLowerCase(java.util.Locale.US) : "";

        View firstRow = null;
        View lastRow = null;
        for (int i = 0; i < maxCount; i++) {
            final String suggestion = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(isTvDevice ? 42 : 46));
            row.setPadding(dp(12), dp(2), dp(isTvDevice ? 12 : 4), dp(2));
            row.setClickable(true);
            row.setFocusable(true);
            if (isTvDevice) {
                row.setBackgroundResource(R.drawable.bg_btn_focus);
            } else {
                row.setBackground(makeSuggestRowBg());
            }

            ImageView icon = new ImageView(this);
            icon.setImageDrawable(new UiIconDrawable(UiIconDrawable.SEARCH, 0xFFB0B0B0));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
            iconLp.rightMargin = dp(12);
            row.addView(icon, iconLp);

            TextView tv = new TextView(this);
            tv.setTextSize(isTvDevice ? 14f : 14.5f);
            tv.setSingleLine(true);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            android.text.SpannableStringBuilder ssb = new android.text.SpannableStringBuilder(suggestion);
            String lowerText = suggestion.toLowerCase(java.util.Locale.US);
            if (!lowerQ.isEmpty() && lowerText.startsWith(lowerQ)) {
                int split = Math.min(lowerQ.length(), suggestion.length());
                ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFFCFCFCF),
                        0, split, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (split < suggestion.length()) {
                    ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFFFFFFFF),
                            split, suggestion.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                            split, suggestion.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else {
                ssb.setSpan(new android.text.style.ForegroundColorSpan(0xFFF1F1F1),
                        0, suggestion.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            tv.setText(ssb);
            row.addView(tv, new LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(v -> {
                hideSuggestions();
                setSearchTextQuietly(suggestion);
                handleSearchOrDirectPlay();
            });

            if (!isTvDevice) {
                TextView btnFill = new TextView(this);
                btnFill.setText("\u2196");
                btnFill.setTextColor(0xFFB0B0B0);
                btnFill.setTextSize(17f);
                btnFill.setGravity(android.view.Gravity.CENTER);
                btnFill.setClickable(true);
                btnFill.setFocusable(true);
                btnFill.setBackground(makeSuggestRowBg());
                btnFill.setContentDescription("Masukkan ke kolom cari");
                btnFill.setOnClickListener(v -> {
                    String nextText = suggestion + " ";
                    setSearchTextQuietly(nextText);
                    etSearch.requestFocus();
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT);
                    scheduleSuggestions(nextText);
                });
                row.addView(btnFill, new LinearLayout.LayoutParams(dp(42), dp(42)));
            }

            if (firstRow == null) firstRow = row;
            lastRow = row;
            suggestList.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            if (i < maxCount - 1) {
                View div = new View(this);
                div.setBackgroundColor(0xFF282828);
                div.setFocusable(false);
                suggestList.addView(div, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
        }

        if (isTvDevice) {
            final View firstRef = firstRow;
            final View lastRef = lastRow;
            if (firstRef != null) {
                firstRef.setOnKeyListener((v, keyCode, event) -> {
                    if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && etSearch != null) {
                            etSearch.requestFocus();
                            return true;
                        } else if (keyCode == KeyEvent.KEYCODE_BACK) {
                            hideSuggestions();
                            if (etSearch != null) etSearch.requestFocus();
                            return true;
                        }
                    }
                    return false;
                });
            }
            if (lastRef != null && lastRef != firstRef) {
                lastRef.setOnKeyListener((v, keyCode, event) -> {
                    if (event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                            return true;
                        } else if (keyCode == KeyEvent.KEYCODE_BACK) {
                            hideSuggestions();
                            if (etSearch != null) etSearch.requestFocus();
                            return true;
                        }
                    }
                    return false;
                });
            }
        }

        suggestScroll.scrollTo(0, 0);
        suggestScroll.setVisibility(View.VISIBLE);
    }

    private void hideSuggestions() {
        suggestToken.incrementAndGet();
        lastSuggestedQuery = "";
        if (pendingSuggestRunnable != null) {
            suggestHandler.removeCallbacks(pendingSuggestRunnable);
            pendingSuggestRunnable = null;
        }
        if (suggestScroll != null) {
            suggestScroll.setVisibility(View.GONE);
        }
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view == null) view = etSearch;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && view != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean isAlive() {
        if (isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            return !isDestroyed();
        }
        return true;
    }

    @Override
    public void onBackPressed() {
        if (suggestScroll != null && suggestScroll.getVisibility() == View.VISIBLE) {
            hideSuggestions();
            return;
        }
        if (!isTvDevice && searchBarContainer != null && searchBarContainer.getVisibility() == View.VISIBLE) {
            closeSearchBar();
            return;
        }
        if (currentTab != TAB_HOME) {
            selectedChip = 0;
            updateChipSelection();
            loadTab(TAB_HOME);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onMetadataChanged(PlayerService.QueueItem item) {
        runOnUiThread(this::refreshMiniPlayer);
    }

    @Override
    public void onBufferingChanged(boolean isBuffering) {}

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        runOnUiThread(this::updateMiniPlayButton);
    }

    @Override
    public void onPlaybackError(String message) {}

    @Override
    public void onStopRequested() {
        runOnUiThread(this::hideMiniPlayer);
    }

    private void pauseActiveServiceAudio() {
        PlayerService svc = PlayerService.getActiveInstance();
        if (svc != null && svc.getPlayer() != null && svc.getPlayer().getPlayWhenReady()) {
            svc.getPlayer().setPlayWhenReady(false);
        }
        hideMiniPlayer();
    }

    private View findShortViewAt(int pos) {
        if (rvVideos == null || pos < 0) return null;
        RecyclerView.ViewHolder vh = rvVideos.findViewHolderForAdapterPosition(pos);
        return vh != null ? vh.itemView : null;
    }

    private void detachShortsPlayerFromIfParent(View card) {
        if (card == null) return;
        ImageView thumb = card.findViewById(R.id.iv_thumb);
        if (thumb != null) thumb.setVisibility(View.VISIBLE);
        ProgressBar pb = card.findViewById(R.id.short_progress);
        if (pb != null) pb.setVisibility(View.GONE);
        ProgressBar seek = card.findViewById(R.id.short_seek_progress);
        if (seek != null) seek.setVisibility(View.GONE);
        ImageView icon = card.findViewById(R.id.short_pause_icon);
        if (icon != null) icon.setVisibility(View.GONE);
        if (shortsPlayerView != null) {
            View slot = card.findViewById(R.id.short_player_slot);
            if (slot != null && shortsPlayerView.getParent() == slot) {
                ((android.view.ViewGroup) slot).removeView(shortsPlayerView);
            }
        }
    }

    private void ensureShortsPlayer() {
        if (shortsPlayer == null) {
            shortsPlayer = new SimpleExoPlayer.Builder(this).build();
            shortsPlayer.setRepeatMode(com.google.android.exoplayer2.Player.REPEAT_MODE_ONE);
            com.google.android.exoplayer2.audio.AudioAttributes attrs =
                    new com.google.android.exoplayer2.audio.AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.CONTENT_TYPE_MOVIE)
                            .build();
            shortsPlayer.setAudioAttributes(attrs, true);
            shortsPlayer.addListener(new com.google.android.exoplayer2.Player.EventListener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (isTvDevice || currentTab != TAB_SHORTS) return;
                    View card = findShortViewAt(currentShortPos);
                    if (card != null) {
                        ProgressBar pb = card.findViewById(R.id.short_progress);
                        if (pb != null) {
                            pb.setVisibility(state == com.google.android.exoplayer2.Player.STATE_BUFFERING
                                    ? View.VISIBLE : View.GONE);
                        }
                    }
                }

                @Override
                public void onPlayerError(com.google.android.exoplayer2.ExoPlaybackException error) {
                    if (isTvDevice || currentTab != TAB_SHORTS) return;
                    if (!currentShortTriedFallback && !currentShortFallbackMuxed.isEmpty() && shortsPlayer != null) {
                        currentShortTriedFallback = true;
                        com.google.android.exoplayer2.source.MediaSource fb =
                                buildShortMediaSource(createShortDataSourceFactory(), currentShortFallbackMuxed);
                        shortsPlayer.setMediaSource(fb);
                        shortsPlayer.prepare();
                        shortsPlayer.setPlayWhenReady(true);
                        return;
                    }
                    View card = findShortViewAt(currentShortPos);
                    if (card != null) {
                        ProgressBar pb = card.findViewById(R.id.short_progress);
                        if (pb != null) pb.setVisibility(View.GONE);
                        ImageView thumb = card.findViewById(R.id.iv_thumb);
                        if (thumb != null) thumb.setVisibility(View.VISIBLE);
                    }
                    Toast.makeText(MainActivity.this, "Short gagal diputar, geser ke video lain", Toast.LENGTH_SHORT).show();
                }
            });
            shortsPlayer.addVideoListener(new com.google.android.exoplayer2.video.VideoListener() {
                @Override
                public void onVideoSizeChanged(int width, int height, int unappliedRotationDegrees, float pixelWidthHeightRatio) {
                    if (shortsPlayerView != null && width > 0 && height > 0) {
                        shortsPlayerView.setResizeMode(height >= width
                                ? com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                : com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
                    }
                }

                @Override
                public void onRenderedFirstFrame() {
                    if (isTvDevice || currentTab != TAB_SHORTS) return;
                    View card = findShortViewAt(currentShortPos);
                    if (card != null) {
                        ImageView thumb = card.findViewById(R.id.iv_thumb);
                        if (thumb != null) thumb.setVisibility(View.GONE);
                        ProgressBar pb = card.findViewById(R.id.short_progress);
                        if (pb != null) pb.setVisibility(View.GONE);
                    }
                    VideoItem it = adapter != null ? adapter.getItem(currentShortPos) : null;
                    if (it != null && !it.videoId.isEmpty() && !it.videoId.equals(lastRecordedShortId)) {
                        lastRecordedShortId = it.videoId;
                        HistoryHelper.recordPlay(MainActivity.this, it.videoId, it.title, it.author,
                                it.channelAvatarUrl, it.channelId, it.thumbnailUrl, false, true);
                    }
                }
            });
        }
        if (shortsPlayerView == null) {
            shortsPlayerView = (com.google.android.exoplayer2.ui.PlayerView)
                    getLayoutInflater().inflate(R.layout.view_short_player, null);
            shortsPlayerView.setPlayer(shortsPlayer);
        }
    }

    private void attachShortsViewToCard(View card) {
        if (card == null || shortsPlayerView == null) return;
        android.widget.FrameLayout slot = card.findViewById(R.id.short_player_slot);
        if (slot == null) return;
        android.view.ViewParent parent = shortsPlayerView.getParent();
        if (parent instanceof android.view.ViewGroup && parent != slot) {
            ((android.view.ViewGroup) parent).removeView(shortsPlayerView);
        }
        if (shortsPlayerView.getParent() != slot) {
            slot.removeAllViews();
            slot.addView(shortsPlayerView, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void checkAndPlaySnappedShort() {
        if (isTvDevice || currentTab != TAB_SHORTS || rvVideos == null || snapHelper == null) return;
        RecyclerView.LayoutManager lm = rvVideos.getLayoutManager();
        if (lm == null) return;
        View snapView = snapHelper.findSnapView(lm);
        if (snapView == null) return;
        int pos = rvVideos.getChildAdapterPosition(snapView);
        if (pos != RecyclerView.NO_POSITION && pos != currentShortPos) {
            playShortAtPosition(pos);
        }
    }

    private void resumeOrPlayShortAt(int pos) {
        if (isTvDevice || currentTab != TAB_SHORTS) return;
        if (shortsPlayer != null && activeShortPlayingPos == pos) {
            View card = findShortViewAt(pos);
            if (card != null) {
                attachShortsViewToCard(card);
                ImageView icon = card.findViewById(R.id.short_pause_icon);
                if (icon != null) icon.setVisibility(View.GONE);
            }
            shortsPlayer.setPlayWhenReady(true);
            shortsHandler.removeCallbacks(shortsProgressRunnable);
            shortsHandler.post(shortsProgressRunnable);
        } else {
            playShortAtPosition(pos);
        }
    }

    private void handleShortCardTap(int position) {
        if (position != currentShortPos || shortsPlayer == null || activeShortPlayingPos != position) {
            playShortAtPosition(position);
            return;
        }
        boolean nextPlay = !shortsPlayer.getPlayWhenReady();
        shortsPlayer.setPlayWhenReady(nextPlay);
        View card = findShortViewAt(position);
        if (card != null) {
            ImageView icon = card.findViewById(R.id.short_pause_icon);
            if (icon != null) {
                icon.setImageDrawable(new UiIconDrawable(
                        nextPlay ? UiIconDrawable.PAUSE : UiIconDrawable.PLAY, 0xFFFFFFFF));
                icon.setVisibility(View.VISIBLE);
                shortsHandler.removeCallbacks(shortsPauseFadeRunnable);
                if (nextPlay) {
                    shortsHandler.postDelayed(shortsPauseFadeRunnable, 450L);
                }
            }
        }
    }

    private void playShortAtPosition(final int pos) {
        if (isTvDevice || currentTab != TAB_SHORTS || adapter == null) return;
        final VideoItem item = adapter.getItem(pos);
        if (item == null || item.videoId.isEmpty()) return;

        final int token = ++shortPlayToken;
        currentShortPos = pos;
        activeShortPlayingPos = -1;
        currentShortTriedFallback = false;
        currentShortFallbackMuxed = "";
        shortsHandler.removeCallbacks(shortsProgressRunnable);
        shortsHandler.removeCallbacks(shortsPauseFadeRunnable);

        pauseActiveServiceAudio();
        ensureShortsPlayer();
        if (shortsPlayer != null) {
            shortsPlayer.stop(false);
        }

        for (int i = 0; i < rvVideos.getChildCount(); i++) {
            View child = rvVideos.getChildAt(i);
            int cPos = rvVideos.getChildAdapterPosition(child);
            if (cPos != pos) {
                detachShortsPlayerFromIfParent(child);
            }
        }
        View card = findShortViewAt(pos);
        if (card != null) {
            attachShortsViewToCard(card);
            ImageView thumb = card.findViewById(R.id.iv_thumb);
            if (thumb != null) thumb.setVisibility(View.VISIBLE);
            ProgressBar pb = card.findViewById(R.id.short_progress);
            if (pb != null) pb.setVisibility(View.VISIBLE);
            ImageView icon = card.findViewById(R.id.short_pause_icon);
            if (icon != null) icon.setVisibility(View.GONE);
            ProgressBar seek = card.findViewById(R.id.short_seek_progress);
            if (seek != null) {
                seek.setProgress(0);
                seek.setVisibility(View.GONE);
            }
        } else {
            rvVideos.postDelayed(() -> {
                if (isAlive() && currentTab == TAB_SHORTS && token == shortPlayToken) {
                    View delayedCard = findShortViewAt(pos);
                    if (delayedCard != null) attachShortsViewToCard(delayedCard);
                }
            }, 80L);
        }

        ResolvedStream cached = getCachedShortStream(item.videoId);
        if (cached != null && !cached.videoUrl.isEmpty()) {
            startShortStream(pos, item, cached, token);
            prefetchShortAt(pos + 1);
            return;
        }

        if (shortsResolveExecutor == null) return;
        shortsResolveExecutor.execute(() -> {
            try {
                int prefQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(MainActivity.this);
                int maxH = prefQ == -1 ? 360 : (prefQ <= 0 ? 720 : Math.min(prefQ, 1080));
                final ResolvedStream stream = extractor.resolveStream(item.videoId, true, maxH);
                if (stream != null && !stream.videoUrl.isEmpty()) {
                    putCachedShortStream(item.videoId, stream);
                }
                runOnUiThread(() -> {
                    if (!isAlive() || isTvDevice || currentTab != TAB_SHORTS || token != shortPlayToken) return;
                    if (stream == null || stream.videoUrl.isEmpty()) {
                        View c = findShortViewAt(pos);
                        if (c != null) {
                            ProgressBar pb = c.findViewById(R.id.short_progress);
                            if (pb != null) pb.setVisibility(View.GONE);
                        }
                        Toast.makeText(MainActivity.this, "Short tidak tersedia", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    startShortStream(pos, item, stream, token);
                    prefetchShortAt(pos + 1);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isAlive() || isTvDevice || currentTab != TAB_SHORTS || token != shortPlayToken) return;
                    View c = findShortViewAt(pos);
                    if (c != null) {
                        ProgressBar pb = c.findViewById(R.id.short_progress);
                        if (pb != null) pb.setVisibility(View.GONE);
                    }
                    Toast.makeText(MainActivity.this, "Gagal memuat Short", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void startShortStream(int pos, VideoItem item, ResolvedStream stream, int token) {
        if (shortsPlayer == null || token != shortPlayToken || currentTab != TAB_SHORTS) return;
        View card = findShortViewAt(pos);
        if (card != null) {
            attachShortsViewToCard(card);
            TextView tvT = card.findViewById(R.id.tv_title);
            if (tvT != null && stream.title != null && !stream.title.isEmpty()) {
                tvT.setText(stream.title);
            }
            TextView tvM = card.findViewById(R.id.tv_meta);
            if (tvM != null && stream.author != null && !stream.author.isEmpty()) {
                String views = item.viewCountText != null ? item.viewCountText.trim() : "";
                tvM.setText(views.isEmpty() ? stream.author : (stream.author + " \u2022 " + views));
            }
            TextView tvAv = card.findViewById(R.id.tv_avatar);
            if (tvAv != null && stream.author != null && !stream.author.isEmpty()) {
                tvAv.setText(stream.author.substring(0, 1).toUpperCase(java.util.Locale.US));
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                bg.setColor(VideoAdapter.pickAvatarColor(stream.author));
                tvAv.setBackground(bg);
            }
        }
        if (adapter != null) {
            adapter.updateItemMetaSilent(pos, stream.title, stream.author);
        }

        currentShortFallbackMuxed = stream.fallbackMuxedUrl != null ? stream.fallbackMuxedUrl : "";
        currentShortTriedFallback = false;
        activeShortPlayingPos = pos;

        com.google.android.exoplayer2.upstream.DataSource.Factory dsf = createShortDataSourceFactory();
        com.google.android.exoplayer2.source.MediaSource vSrc = buildShortMediaSource(dsf, stream.videoUrl);
        if (stream.audioUrl != null && !stream.audioUrl.isEmpty()) {
            com.google.android.exoplayer2.source.MediaSource aSrc = buildShortMediaSource(dsf, stream.audioUrl);
            shortsPlayer.setMediaSource(new com.google.android.exoplayer2.source.MergingMediaSource(vSrc, aSrc));
        } else {
            shortsPlayer.setMediaSource(vSrc);
        }
        shortsPlayer.setRepeatMode(com.google.android.exoplayer2.Player.REPEAT_MODE_ONE);
        shortsPlayer.prepare();
        shortsPlayer.setPlayWhenReady(true);
        shortsHandler.removeCallbacks(shortsProgressRunnable);
        shortsHandler.post(shortsProgressRunnable);
    }

    private void prefetchShortAt(final int nextPos) {
        if (isTvDevice || adapter == null || shortsResolveExecutor == null) return;
        final VideoItem next = adapter.getItem(nextPos);
        if (next == null || next.videoId.isEmpty()) return;
        if (getCachedShortStream(next.videoId) != null) return;
        synchronized (shortStreamCache) {
            if (!shortPrefetchingIds.add(next.videoId)) return;
        }
        shortsResolveExecutor.execute(() -> {
            try {
                int prefQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(MainActivity.this);
                int maxH = prefQ == -1 ? 360 : (prefQ <= 0 ? 720 : Math.min(prefQ, 1080));
                ResolvedStream st = extractor.resolveStream(next.videoId, true, maxH);
                if (st != null && !st.videoUrl.isEmpty()) {
                    putCachedShortStream(next.videoId, st);
                }
            } catch (Exception ignored) {
            } finally {
                synchronized (shortStreamCache) {
                    shortPrefetchingIds.remove(next.videoId);
                }
            }
        });
    }

    private ResolvedStream getCachedShortStream(String videoId) {
        synchronized (shortStreamCache) {
            CachedShortStream c = shortStreamCache.get(videoId);
            if (c == null) return null;
            if (System.currentTimeMillis() - c.cachedAtMs > SHORT_CACHE_TTL_MS) {
                shortStreamCache.remove(videoId);
                return null;
            }
            return c.stream;
        }
    }

    private void putCachedShortStream(String videoId, ResolvedStream stream) {
        synchronized (shortStreamCache) {
            shortStreamCache.put(videoId, new CachedShortStream(stream, System.currentTimeMillis()));
        }
    }

    private com.google.android.exoplayer2.upstream.DataSource.Factory createShortDataSourceFactory() {
        com.google.android.exoplayer2.upstream.DefaultHttpDataSourceFactory httpFactory =
                new com.google.android.exoplayer2.upstream.DefaultHttpDataSourceFactory(
                        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
                        15000, 15000, true);
        return new com.scanpro.smartyt.player.ChunkedYoutubeDataSource.Factory(httpFactory);
    }

    private com.google.android.exoplayer2.source.MediaSource buildShortMediaSource(
            com.google.android.exoplayer2.upstream.DataSource.Factory factory, String url) {
        android.net.Uri uri = android.net.Uri.parse(url);
        String lower = url.toLowerCase(java.util.Locale.US);
        if (lower.contains(".m3u8") || lower.contains("hls_variant") || lower.contains("hls_playlist") || lower.contains("/manifest/hls")) {
            com.google.android.exoplayer2.MediaItem item = new com.google.android.exoplayer2.MediaItem.Builder()
                    .setUri(uri)
                    .setMimeType(com.google.android.exoplayer2.util.MimeTypes.APPLICATION_M3U8)
                    .build();
            return new com.google.android.exoplayer2.source.hls.HlsMediaSource.Factory(factory).createMediaSource(item);
        } else if (lower.contains(".mpd") || lower.contains("/manifest/dash")) {
            com.google.android.exoplayer2.MediaItem item = new com.google.android.exoplayer2.MediaItem.Builder()
                    .setUri(uri)
                    .setMimeType(com.google.android.exoplayer2.util.MimeTypes.APPLICATION_MPD)
                    .build();
            return new com.google.android.exoplayer2.source.dash.DashMediaSource.Factory(factory).createMediaSource(item);
        }
        return new com.google.android.exoplayer2.source.ProgressiveMediaSource.Factory(factory)
                .createMediaSource(com.google.android.exoplayer2.MediaItem.fromUri(uri));
    }

    private void pauseInlineShorts() {
        shortPlayToken++;
        shortsHandler.removeCallbacks(shortsProgressRunnable);
        shortsHandler.removeCallbacks(shortsPauseFadeRunnable);
        if (shortsPlayer != null) {
            shortsPlayer.setPlayWhenReady(false);
        }
    }

    private void resetInlineShortsState() {
        shortPlayToken++;
        currentShortPos = -1;
        activeShortPlayingPos = -1;
        lastRecordedShortId = "";
        currentShortFallbackMuxed = "";
        currentShortTriedFallback = false;
        shortsHandler.removeCallbacks(shortsProgressRunnable);
        shortsHandler.removeCallbacks(shortsPauseFadeRunnable);
        if (shortsPlayer != null) {
            shortsPlayer.stop(true);
        }
        if (shortsPlayerView != null) {
            android.view.ViewParent p = shortsPlayerView.getParent();
            if (p instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) p).removeView(shortsPlayerView);
            }
        }
    }

    private void stopAndReleaseInlineShorts() {
        shortPlayToken++;
        currentShortPos = -1;
        activeShortPlayingPos = -1;
        lastRecordedShortId = "";
        currentShortFallbackMuxed = "";
        currentShortTriedFallback = false;
        shortsHandler.removeCallbacks(shortsProgressRunnable);
        shortsHandler.removeCallbacks(shortsPauseFadeRunnable);
        if (shortsPlayerView != null) {
            android.view.ViewParent p = shortsPlayerView.getParent();
            if (p instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) p).removeView(shortsPlayerView);
            }
            shortsPlayerView.setPlayer(null);
            shortsPlayerView = null;
        }
        if (shortsPlayer != null) {
            shortsPlayer.release();
            shortsPlayer = null;
        }
    }

    @Override
    protected void onDestroy() {
        shortsHandler.removeCallbacksAndMessages(null);
        stopAndReleaseInlineShorts();
        if (shortsResolveExecutor != null) {
            shortsResolveExecutor.shutdownNow();
            shortsResolveExecutor = null;
        }
        uiHandler.removeCallbacks(progressTicker);
        if (executor != null) {
            executor.shutdownNow();
        }
        suggestHandler.removeCallbacksAndMessages(null);
        if (suggestExecutor != null) { suggestExecutor.shutdownNow(); suggestExecutor = null; }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingChannelQuery(intent);
    }

    private void handleIncomingChannelQuery(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra("PLAY_VIDEO_ID")) {
            String vid = intent.getStringExtra("PLAY_VIDEO_ID");
            boolean isSh = intent.getBooleanExtra("PLAY_IS_SHORT", false);
            String ttl = intent.getStringExtra("PLAY_TITLE");
            String auth = intent.getStringExtra("PLAY_AUTHOR");
            String av = intent.getStringExtra("PLAY_AVATAR");
            String ch = intent.getStringExtra("PLAY_CHANNEL_ID");
            intent.removeExtra("PLAY_VIDEO_ID");
            if (vid != null && !vid.isEmpty()) {
                lastClickedChannelId = ch != null ? ch : "";
                resolveAndPlay(vid, isSh, ttl, auth, av, lastClickedChannelId);
            }
            return;
        }
        if (!intent.hasExtra("OPEN_SEARCH_QUERY")) return;
        String q = intent.getStringExtra("OPEN_SEARCH_QUERY");
        if (q != null && !q.trim().isEmpty()) {
            lastQuery = q.trim();
            setSearchTextQuietly(lastQuery);
            hideSuggestions();
            selectedChip = -1;
            updateChipSelection();
            loadTab(TAB_SEARCH);
        }
    }
}