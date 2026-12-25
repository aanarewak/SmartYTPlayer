package com.scanpro.smartyt;

import android.Manifest;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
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
import com.scanpro.smartyt.core.InnerTubeExtractor;
import com.scanpro.smartyt.core.ResolvedStream;
import com.scanpro.smartyt.core.VideoItem;
import com.scanpro.smartyt.player.PlayerActivity;
import com.scanpro.smartyt.ui.VideoAdapter;
import com.scanpro.smartyt.updater.ModuleUpdater;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "smartyt_prefs";
    private static final String KEY_UI_MODE = "ui_mode_override";
    private static final String KEY_UPDATE_URL = "update_manifest_url";
    private static final String DEFAULT_UPDATE_URL = "https://raw.githubusercontent.com/aanarewak/SmartYTPlayer/main/updates/module_version.json";
    private static final int REQ_NOTIF_PERMISSION = 201;

    private static final int TAB_HOME = 0;
    private static final int TAB_SHORTS = 1;
    private static final int TAB_LIVE = 2;
    private static final int TAB_SEARCH = 3;

    private boolean isTvDevice = false;
    private int currentTab = TAB_HOME;
    private String lastQuery = "";
    private volatile int requestToken = 0;
    private volatile boolean isResolving = false;

    private SharedPreferences prefs;
    private ModuleUpdater updater;
    private InnerTubeExtractor extractor;
    private ExecutorService executor;
    private VideoAdapter adapter;
    private PagerSnapHelper snapHelper;

    private EditText etSearch;
    private RecyclerView rvVideos;
    private ProgressBar progressFeed;
    private View emptyContainer;
    private TextView tvStatus;
    private TextView navHome;
    private TextView navShorts;
    private TextView navLive;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        isTvDevice = resolveIsTvMode();
        setContentView(isTvDevice ? R.layout.activity_main_tv : R.layout.activity_main_mobile);

        updater = new ModuleUpdater(this);
        extractor = new InnerTubeExtractor(this);
        executor = Executors.newFixedThreadPool(2);
        snapHelper = new PagerSnapHelper();

        bindViews();
        requestNotificationPermissionIfNeeded();
        loadTab(TAB_HOME);

        if (isTvDevice) {
            navHome.requestFocus();
        }

        // Cek update modul/config diam-diam di background saat aplikasi dibuka
        updater.checkAndUpdateAsync(getUpdateUrl(), (updated, version, message) -> {
            if (isAlive() && updated) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private boolean resolveIsTvMode() {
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
        etSearch = findViewById(R.id.et_search);
        rvVideos = findViewById(R.id.rv_videos);
        progressFeed = findViewById(R.id.progress_feed);
        emptyContainer = findViewById(R.id.empty_container);
        tvStatus = findViewById(R.id.tv_status);
        navHome = findViewById(R.id.nav_home);
        navShorts = findViewById(R.id.nav_shorts);
        navLive = findViewById(R.id.nav_live);

        adapter = new VideoAdapter(isTvDevice ? VideoAdapter.MODE_TV : VideoAdapter.MODE_MOBILE,
                (item, position) -> resolveAndPlay(item.videoId, item.isShort));
        rvVideos.setAdapter(adapter);
        rvVideos.setHasFixedSize(false);

        findViewById(R.id.btn_go).setOnClickListener(v -> handleSearchOrDirectPlay());
        findViewById(R.id.btn_retry).setOnClickListener(v -> loadTab(currentTab));
        navHome.setOnClickListener(v -> loadTab(TAB_HOME));
        navShorts.setOnClickListener(v -> loadTab(TAB_SHORTS));
        navLive.setOnClickListener(v -> loadTab(TAB_LIVE));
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
    }

    private void configureRecyclerForTab(int tab) {
        if (isTvDevice) {
            snapHelper.attachToRecyclerView(null);
            int widthDp = getResources().getConfiguration().screenWidthDp;
            int cols = widthDp >= 720 ? 3 : 2;
            rvVideos.setLayoutManager(new GridLayoutManager(this, cols));
            adapter.setMode(VideoAdapter.MODE_TV);
        } else if (tab == TAB_SHORTS) {
            rvVideos.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
            adapter.setMode(VideoAdapter.MODE_SHORT);
            snapHelper.attachToRecyclerView(rvVideos);
        } else {
            snapHelper.attachToRecyclerView(null);
            Configuration cfg = getResources().getConfiguration();
            boolean wideScreen = cfg.smallestScreenWidthDp >= 600
                    || cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
            if (wideScreen) {
                rvVideos.setLayoutManager(new GridLayoutManager(this, 2));
            } else {
                rvVideos.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
            }
            adapter.setMode(VideoAdapter.MODE_MOBILE);
        }
    }

    private void loadTab(final int tab) {
        currentTab = tab;
        navHome.setSelected(tab == TAB_HOME);
        navShorts.setSelected(tab == TAB_SHORTS);
        navLive.setSelected(tab == TAB_LIVE);

        configureRecyclerForTab(tab);
        progressFeed.setVisibility(View.VISIBLE);
        emptyContainer.setVisibility(View.GONE);
        adapter.setItems(null);

        final int token = ++requestToken;
        final String querySnapshot = lastQuery;

        executor.execute(() -> {
            try {
                final List<VideoItem> result;
                if (tab == TAB_SHORTS) {
                    result = extractor.fetchShortsFeed();
                } else if (tab == TAB_LIVE) {
                    result = extractor.fetchLiveFeed();
                } else if (tab == TAB_SEARCH) {
                    result = extractor.search(querySnapshot, false, false);
                } else {
                    result = extractor.fetchHomeFeed();
                }

                runOnUiThread(() -> {
                    if (!isAlive() || token != requestToken) return;
                    progressFeed.setVisibility(View.GONE);
                    if (result == null || result.isEmpty()) {
                        showEmpty("Tidak ada video ditemukan.");
                    } else {
                        emptyContainer.setVisibility(View.GONE);
                        adapter.setItems(result);
                        rvVideos.scrollToPosition(0);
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
        hideKeyboard();
        if (input.isEmpty()) {
            Toast.makeText(this, "Masukkan kata kunci atau link YouTube", Toast.LENGTH_SHORT).show();
            return;
        }
        String directId = InnerTubeExtractor.extractVideoId(input);
        if (!directId.isEmpty()) {
            resolveAndPlay(directId, input.contains("/shorts/"));
        } else {
            lastQuery = input;
            loadTab(TAB_SEARCH);
        }
    }

    private void resolveAndPlay(final String videoId, final boolean isShortHint) {
        if (isResolving) {
            Toast.makeText(this, "Sedang memuat video sebelumnya...", Toast.LENGTH_SHORT).show();
            return;
        }
        isResolving = true;
        progressFeed.setVisibility(View.VISIBLE);
        Toast.makeText(this, "Menyiapkan stream...", Toast.LENGTH_SHORT).show();

        executor.execute(() -> {
            try {
                final ResolvedStream stream = extractor.resolveStream(videoId, isShortHint);
                runOnUiThread(() -> {
                    isResolving = false;
                    if (!isAlive()) return;
                    progressFeed.setVisibility(View.GONE);

                    Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                    i.putExtra("STREAM_URL", stream.videoUrl);
                    i.putExtra("AUDIO_URL", stream.audioUrl);
                    i.putExtra("STREAM_TITLE", stream.title);
                    i.putExtra("STREAM_AUTHOR", stream.author);
                    i.putExtra("VIDEO_ID", stream.videoId);
                    i.putExtra("IS_LIVE", stream.isLive);
                    i.putExtra("IS_SHORT", stream.isShort);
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

    private void showSettingsDialog() {
        String title = "Setelan (DEX v" + updater.getInstalledModuleVersion()
                + " | Cfg v" + updater.getInstalledConfigVersion() + ")";
        String[] options = {
                "Cek Update Modul Sekarang",
                "Ubah URL Manifest Update",
                "Mode Tampilan: " + getModeOverrideLabel(),
                "Putar Link / ID YouTube"
        };
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        Toast.makeText(this, "Memeriksa update modul...", Toast.LENGTH_SHORT).show();
                        updater.checkAndUpdateAsync(getUpdateUrl(), (updated, version, message) -> {
                            if (isAlive()) {
                                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                            }
                        });
                    } else if (which == 1) {
                        showUpdateUrlDialog();
                    } else if (which == 2) {
                        showModeOverrideDialog();
                    } else if (which == 3) {
                        showDirectUrlDialog();
                    }
                })
                .show();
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
                        resolveAndPlay(vid, val.contains("/shorts/"));
                    } else {
                        Toast.makeText(this, "URL atau ID YouTube tidak valid", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Batal", null)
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

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view == null) view = etSearch;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && view != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private boolean isAlive() {
        if (isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            return !isDestroyed();
        }
        return true;
    }

    @Override
    protected void onDestroy() {
        if (executor != null) {
            executor.shutdownNow();
        }
        super.onDestroy();
    }
}