package com.scanpro.smartyt.player;

import android.app.PictureInPictureParams;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Rational;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.ui.PlayerView;
import com.scanpro.smartyt.R;

public class PlayerActivity extends AppCompatActivity implements PlayerService.PlaybackListener {
    private PlayerView playerView;
    private ProgressBar progressLoading;
    private View topBar;
    private TextView tvTitle;
    private TextView tvLiveBadge;
    private TextView btnQuality;
    private TextView btnPip;

    private PlayerService playerService;
    private boolean isBound = false;
    private boolean isTvDevice = false;

    private String pendingVideoUrl;
    private String pendingAudioUrl;
    private String pendingTitle;
    private String pendingAuthor;
    private String pendingVideoId;
    private boolean pendingIsLive;
    private boolean pendingIsShort;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            PlayerService.LocalBinder binder = (PlayerService.LocalBinder) service;
            playerService = binder.getService();
            isBound = true;
            playerView.setPlayer(playerService.getPlayer());
            playerService.setPlaybackListener(PlayerActivity.this);
            playPendingIfAny();
            updateQualityButtonLabel(playerService.getCurrentMaxHeight());
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (playerService != null) {
                playerService.setPlaybackListener(null);
            }
            isBound = false;
            playerService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        isTvDevice = uiModeManager != null
                && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;

        setContentView(R.layout.activity_player);

        playerView = findViewById(R.id.player_view);
        progressLoading = findViewById(R.id.progress_loading);
        topBar = findViewById(R.id.top_bar);
        tvTitle = findViewById(R.id.tv_title);
        tvLiveBadge = findViewById(R.id.tv_live_badge);
        btnQuality = findViewById(R.id.btn_quality);
        btnPip = findViewById(R.id.btn_pip);

        if (!canUsePip()) {
            btnPip.setVisibility(View.GONE);
        }

        playerView.setControllerVisibilityListener(visibility -> topBar.setVisibility(visibility));

        findViewById(R.id.btn_back).setOnClickListener(v -> handleBackNavigation());
        btnQuality.setOnClickListener(v -> showQualityDialog());
        findViewById(R.id.btn_audio_only).setOnClickListener(v -> {
            if (isBound && playerService != null) {
                playerService.applyVideoQuality(-1);
                updateQualityButtonLabel(-1);
                Toast.makeText(this, "Mode Audio Saja (layar boleh dimatikan)", Toast.LENGTH_SHORT).show();
            }
        });
        btnPip.setOnClickListener(v -> enterPipIfSupported());
        findViewById(R.id.btn_stop).setOnClickListener(v -> {
            if (isBound && playerService != null) {
                playerService.stopPlayback();
            }
            finish();
        });

        readIntentExtras(getIntent());
        applyOrientationForItem(pendingIsShort);

        Intent serviceIntent = new Intent(this, PlayerService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readIntentExtras(intent);
        applyOrientationForItem(pendingIsShort);
        playPendingIfAny();
    }

    private void readIntentExtras(Intent intent) {
        if (intent == null) return;
        pendingVideoUrl = intent.getStringExtra("STREAM_URL");
        pendingAudioUrl = intent.getStringExtra("AUDIO_URL");
        pendingTitle = intent.getStringExtra("STREAM_TITLE");
        pendingAuthor = intent.getStringExtra("STREAM_AUTHOR");
        pendingVideoId = intent.getStringExtra("VIDEO_ID");
        pendingIsLive = intent.getBooleanExtra("IS_LIVE", false);
        pendingIsShort = intent.getBooleanExtra("IS_SHORT", false);

        if (pendingTitle != null && !pendingTitle.isEmpty()) {
            tvTitle.setText(pendingTitle);
        }
        tvLiveBadge.setVisibility(pendingIsLive ? View.VISIBLE : View.GONE);
    }

    private void playPendingIfAny() {
        if (!isBound || playerService == null) return;
        if (pendingVideoUrl != null && !pendingVideoUrl.isEmpty()) {
            playerService.playStream(
                    pendingVideoUrl,
                    pendingAudioUrl,
                    pendingTitle != null ? pendingTitle : "SmartYT Lite",
                    pendingAuthor != null ? pendingAuthor : "",
                    pendingVideoId != null ? pendingVideoId : "",
                    pendingIsLive,
                    pendingIsShort
            );
            pendingVideoUrl = null;
        }
    }

    private void applyOrientationForItem(boolean isShort) {
        if (isTvDevice) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        } else if (isShort) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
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
            try {
                boolean isShort = (isBound && playerService != null && playerService.getCurrentItem() != null)
                        ? playerService.getCurrentItem().isShort : pendingIsShort;
                Rational ratio = isShort ? new Rational(9, 16) : new Rational(16, 9);
                PictureInPictureParams params = new PictureInPictureParams.Builder()
                        .setAspectRatio(ratio)
                        .build();
                enterPictureInPictureMode(params);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (isBound && playerService != null && playerService.getPlayer() != null
                && playerService.getPlayer().getPlayWhenReady()) {
            enterPipIfSupported();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        playerView.setUseController(!isInPictureInPictureMode);
        topBar.setVisibility(isInPictureInPictureMode ? View.GONE : View.VISIBLE);
    }

    private void showQualityDialog() {
        if (!isBound || playerService == null) return;
        final String[] labels = {"Auto", "1080p", "720p", "480p", "360p", "144p (Hemat)", "Audio Saja"};
        final int[] heights = {0, 1080, 720, 480, 360, 144, -1};
        new AlertDialog.Builder(this)
                .setTitle("Pilih Kualitas")
                .setItems(labels, (dialog, which) -> {
                    playerService.applyVideoQuality(heights[which]);
                    updateQualityButtonLabel(heights[which]);
                })
                .show();
    }

    private void updateQualityButtonLabel(int maxHeight) {
        if (maxHeight == -1) {
            btnQuality.setText("Audio");
        } else if (maxHeight == 0) {
            btnQuality.setText("Auto");
        } else {
            btnQuality.setText(maxHeight + "p");
        }
    }

    private void handleBackNavigation() {
        if (isTvDevice && isBound && playerService != null) {
            playerService.stopPlayback();
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        handleBackNavigation();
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

    @Override
    public void onMetadataChanged(PlayerService.QueueItem item) {
        runOnUiThread(() -> {
            tvTitle.setText(item.title);
            tvLiveBadge.setVisibility(item.isLive ? View.VISIBLE : View.GONE);
            applyOrientationForItem(item.isShort);
        });
    }

    @Override
    public void onBufferingChanged(boolean isBuffering) {
        runOnUiThread(() -> progressLoading.setVisibility(isBuffering ? View.VISIBLE : View.GONE));
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        // State UI otomatis diurus PlayerView & notifikasi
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
        if (isBound && playerService != null) {
            playerService.setPlaybackListener(null);
            unbindService(connection);
            isBound = false;
        }
        super.onDestroy();
    }
}