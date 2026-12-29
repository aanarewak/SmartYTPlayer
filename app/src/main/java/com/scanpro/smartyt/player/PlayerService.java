package com.scanpro.smartyt.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import androidx.core.app.NotificationCompat;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.ExoPlaybackException;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.dash.DashMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSourceFactory;
import com.google.android.exoplayer2.util.MimeTypes;
import java.util.ArrayList;
import java.util.List;

public class PlayerService extends Service {
    private static volatile PlayerService activeInstance;

    public static PlayerService getActiveInstance() {
        return activeInstance;
    }
    public static final String CHANNEL_ID = "smartyt_playback_channel";
    public static final int NOTIF_ID = 1001;

    public static final String ACTION_PLAY_PAUSE = "com.scanpro.smartyt.ACTION_PLAY_PAUSE";
    public static final String ACTION_NEXT = "com.scanpro.smartyt.ACTION_NEXT";
    public static final String ACTION_PREV = "com.scanpro.smartyt.ACTION_PREV";
    public static final String ACTION_STOP = "com.scanpro.smartyt.ACTION_STOP";

    private static final String DEFAULT_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15";

    public static class QueueItem {
        public final String videoId;
        public final String title;
        public final String author;
        public final String videoUrl;
        public final String audioUrl;
        public final boolean isLive;
        public final boolean isShort;

        public final String fallbackMuxedUrl;
        public final String channelAvatarUrl;

        public QueueItem(String videoId, String title, String author,
                         String videoUrl, String audioUrl, boolean isLive, boolean isShort) {
            this(videoId, title, author, videoUrl, audioUrl, "", "", isLive, isShort);
        }

        public QueueItem(String videoId, String title, String author,
                         String videoUrl, String audioUrl, String fallbackMuxedUrl,
                         String channelAvatarUrl, boolean isLive, boolean isShort) {
            this.videoId = videoId != null ? videoId : "";
            this.title = title != null ? title : "SmartYT Lite";
            this.author = author != null ? author : "";
            this.videoUrl = videoUrl != null ? videoUrl : "";
            this.audioUrl = audioUrl != null ? audioUrl : "";
            this.isLive = isLive;
            this.fallbackMuxedUrl = fallbackMuxedUrl != null ? fallbackMuxedUrl : "";
            this.channelAvatarUrl = channelAvatarUrl != null ? channelAvatarUrl : "";
            this.isShort = isShort;
        }
    }

    public interface PlaybackListener {
        void onMetadataChanged(QueueItem item);
        void onBufferingChanged(boolean isBuffering);
        void onIsPlayingChanged(boolean isPlaying);
        void onPlaybackError(String message);
        void onStopRequested();
    }

    private final IBinder binder = new LocalBinder();
    private SimpleExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private MediaSessionCompat mediaSession;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    private final List<QueueItem> queue = new ArrayList<>();
    private int currentIndex = -1;
    private QueueItem currentItem;
    private int currentMaxHeight = 0; // 0 = Auto, -1 = Audio Only
    private boolean triedFallbackForCurrent = false;
    private final java.util.Set<String> playedVideoIds = new java.util.HashSet<>();
    private volatile int playbackGeneration = 0;
    private volatile boolean isAutoResolvingNext = false;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean isForegroundStarted = false;
    private PlaybackListener listener;

    public class LocalBinder extends Binder {
        public PlayerService getService() {
            return PlayerService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        initPlayer();
        initMediaSession();
        acquireLocks();
        startOrUpdateForeground(buildNotification("SmartYT Lite", "Siap memutar...", false));
    }

    private void initPlayer() {
        currentMaxHeight = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(this);
        trackSelector = new DefaultTrackSelector(this);
        player = new SimpleExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .build();

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.CONTENT_TYPE_MOVIE)
                .build();
        player.setAudioAttributes(audioAttributes, true);
        player.setHandleAudioBecomingNoisy(true);

        player.addListener(new Player.EventListener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (listener != null) {
                    boolean buffering = state == Player.STATE_BUFFERING && (player == null || !player.isPlaying());
                    listener.onBufferingChanged(buffering);
                }
                if (state == Player.STATE_ENDED && !isCurrentLive()
                        && com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(PlayerService.this)) {
                    if (hasNext()) {
                        playNext();
                        return;
                    }
                    tryAutoplayNextRelated();
                    return;
                }
                updateMediaSessionState();
                updateNotification();
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (listener != null) {
                    if (isPlaying) {
                        listener.onBufferingChanged(false);
                    }
                    listener.onIsPlayingChanged(isPlaying);
                }
                updateMediaSessionState();
                updateNotification();
            }

            @Override
            public void onPlayerError(ExoPlaybackException error) {
                Log.e("PlayerService", "Playback error (triedFallback=" + triedFallbackForCurrent + ")", error);
                if (!triedFallbackForCurrent && currentItem != null
                        && !currentItem.audioUrl.isEmpty()
                        && !currentItem.fallbackMuxedUrl.isEmpty()
                        && player != null) {
                    triedFallbackForCurrent = true;
                    Log.w("PlayerService", "Mencoba fallback muxed stream untuk " + currentItem.videoId);
                    MediaSource fbSource = buildMediaSource(createDataSourceFactory(), currentItem.fallbackMuxedUrl);
                    player.setMediaSource(fbSource);
                    player.prepare();
                    player.setPlayWhenReady(true);
                    return;
                }
                if (listener != null) {
                    Throwable cause = error.getCause();
                    String detail = (cause != null && cause.getMessage() != null && !cause.getMessage().isEmpty())
                            ? cause.getMessage()
                            : (error.getMessage() != null ? error.getMessage() : "Gagal memutar stream");
                    listener.onPlaybackError(detail);
                }
                updateMediaSessionState();
                updateNotification();
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void initMediaSession() {
        activeInstance = this;
        mediaSession = new MediaSessionCompat(this, "SmartYTMediaSession");
        mediaSession.setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                        | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override
            public void onPlay() {
                if (player != null) player.setPlayWhenReady(true);
            }

            @Override
            public void onPause() {
                if (player != null) player.setPlayWhenReady(false);
            }

            @Override
            public void onSkipToNext() {
                playNext();
            }

            @Override
            public void onSkipToPrevious() {
                playPrevious();
            }

            @Override
            public void onSeekTo(long pos) {
                if (player != null && !isCurrentLive()) {
                    player.seekTo(pos);
                }
            }

            @Override
            public void onStop() {
                stopPlayback();
            }
        });
        mediaSession.setActive(true);
    }

    @SuppressWarnings("deprecation")
    private void acquireLocks() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SmartYT::AudioLock");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(mode, "SmartYT::WifiLock");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if (ACTION_PLAY_PAUSE.equals(action)) {
                togglePlayPause();
            } else if (ACTION_NEXT.equals(action)) {
                playNext();
            } else if (ACTION_PREV.equals(action)) {
                playPrevious();
            } else if (ACTION_STOP.equals(action)) {
                stopPlayback();
            }
        }
        return START_NOT_STICKY;
    }

    public void setPlaybackListener(PlaybackListener listener) {
        setPlaybackListener(listener, true);
    }

    public void setPlaybackListener(PlaybackListener listener, boolean emitCurrent) {
        activeInstance = this;
        this.listener = listener;
        if (emitCurrent && listener != null && currentItem != null) {
            listener.onMetadataChanged(currentItem);
            if (player != null) {
                boolean isPlaying = player.isPlaying();
                listener.onBufferingChanged(player.getPlaybackState() == Player.STATE_BUFFERING && !isPlaying);
                listener.onIsPlayingChanged(isPlaying);
            }
        }
    }

    public void removePlaybackListener(PlaybackListener target) {
        if (this.listener == target) {
            this.listener = null;
        }
    }

    public boolean hasActivePlayback() {
        return currentItem != null && player != null
                && (isForegroundStarted || player.getPlayWhenReady());
    }

    public void smartTogglePlayPause() {
        if (player == null) return;
        player.setPlayWhenReady(!player.getPlayWhenReady());
        updateMediaSessionState();
        updateNotification();
    }

    public void playStream(String url, String title) {
        playQueue(singletonList(new QueueItem("", title, "", url, "", false, false)), 0);
    }

    public void playStream(String videoUrl, String audioUrl, String title,
                           String author, String videoId, boolean isLive, boolean isShort) {
        android.util.Log.i("SmartYTFlow", "PS.playStream id=" + videoId + " title=" + title + " hasAudio=" + (audioUrl != null && !audioUrl.isEmpty())); QueueItem item = new QueueItem(videoId, title, author, videoUrl, audioUrl, isLive, isShort);
        playQueue(singletonList(item), 0);
    }

    public void playStream(String videoUrl, String audioUrl, String fallbackMuxedUrl,
                           String title, String author, String channelAvatarUrl,
                           String videoId, boolean isLive, boolean isShort) {
        android.util.Log.i("SmartYTFlow", "PS.playStream id=" + videoId + " title=" + title + " hasAudio=" + (audioUrl != null && !audioUrl.isEmpty())); QueueItem item = new QueueItem(videoId, title, author, videoUrl, audioUrl,
                fallbackMuxedUrl, channelAvatarUrl, isLive, isShort);
        playQueue(singletonList(item), 0);
    }

    private List<QueueItem> singletonList(QueueItem item) {
        List<QueueItem> list = new ArrayList<>(1);
        list.add(item);
        return list;
    }

    public void playQueue(List<QueueItem> items, int startIndex) {
        if (items == null || items.isEmpty() || player == null) return;
        queue.clear();
        queue.addAll(items);
        currentIndex = Math.max(0, Math.min(startIndex, queue.size() - 1));
        loadCurrentItem();
    }

    private void loadCurrentItem() {
        if (player == null || currentIndex < 0 || currentIndex >= queue.size()) return;
        currentItem = queue.get(currentIndex);
        if (currentItem.videoUrl.isEmpty()) return;

        if (!wakeLock.isHeld()) wakeLock.acquire();
        if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();

        playbackGeneration++;
        isAutoResolvingNext = false;
        if (currentItem.videoId != null && !currentItem.videoId.isEmpty()) {
            if (playedVideoIds.size() > 60) playedVideoIds.clear();
            playedVideoIds.add(currentItem.videoId);
        }
        triedFallbackForCurrent = false;
        Log.i("PlayerService", "Load stream id=" + currentItem.videoId
                + " adaptive=" + (!currentItem.audioUrl.isEmpty())
                + " hasFallback=" + (!currentItem.fallbackMuxedUrl.isEmpty()));
        DataSource.Factory dataSourceFactory = createDataSourceFactory();
        MediaSource videoSource = buildMediaSource(dataSourceFactory, currentItem.videoUrl);

        if (currentItem.audioUrl != null && !currentItem.audioUrl.isEmpty()) {
            MediaSource audioSource = buildMediaSource(dataSourceFactory, currentItem.audioUrl);
            player.setMediaSource(new MergingMediaSource(videoSource, audioSource));
        } else {
            player.setMediaSource(videoSource);
        }

        player.prepare();
        player.setPlayWhenReady(true);
        applyVideoQuality(currentMaxHeight);

        updateMediaMetadata();
        updateMediaSessionState();
        updateNotification();

        if (listener != null) {
            listener.onMetadataChanged(currentItem);
        }
    }

        private DataSource.Factory createDataSourceFactory() {
        DefaultHttpDataSourceFactory httpFactory =
                new DefaultHttpDataSourceFactory(DEFAULT_USER_AGENT, 15000, 15000, true);
        return new ChunkedYoutubeDataSource.Factory(httpFactory);
    }

    private MediaSource buildMediaSource(DataSource.Factory factory, String url) {
        Uri uri = Uri.parse(url);
        String lower = url.toLowerCase();
        if (lower.contains(".m3u8") || url.contains("hls_variant") || url.contains("hls_playlist") || lower.contains("hls_playlist") || lower.contains("/manifest/hls")) {
            MediaItem item = new MediaItem.Builder()
                    .setUri(uri)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build();
            return new HlsMediaSource.Factory(factory).createMediaSource(item);
        } else if (lower.contains(".mpd") || lower.contains("/manifest/dash")) {
            MediaItem item = new MediaItem.Builder()
                    .setUri(uri)
                    .setMimeType(MimeTypes.APPLICATION_MPD)
                    .build();
            return new DashMediaSource.Factory(factory).createMediaSource(item);
        } else {
            return new ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(uri));
        }
    }

    public void togglePlayPause() {
        if (player == null) return;
        player.setPlayWhenReady(!player.getPlayWhenReady());
    }

    public boolean hasNext() {
        return currentIndex + 1 < queue.size();
    }

    public void playNext() {
        if (hasNext()) {
            currentIndex++;
            loadCurrentItem();
        } else {
            tryAutoplayNextRelated(true);
        }
    }

    public void playPrevious() {
        if (player != null && !isCurrentLive() && player.getCurrentPosition() > 5000) {
            player.seekTo(0);
            return;
        }
        if (currentIndex > 0) {
            currentIndex--;
            loadCurrentItem();
        }
    }

    public void stopPlayback() {
        playbackGeneration++;
        isAutoResolvingNext = false;
        if (player != null) {
            player.stop();
        }
        if (listener != null) {
            listener.onStopRequested();
        }
        releaseLocks();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        currentItem = null;
        isForegroundStarted = false;
        stopSelf();
    }

    public void applyVideoQuality(int maxHeight) {
        this.currentMaxHeight = maxHeight;
        if (trackSelector == null || player == null) return;
        DefaultTrackSelector.ParametersBuilder builder = trackSelector.buildUponParameters();
        boolean disableVideo = (maxHeight == -1);
        for (int i = 0; i < player.getRendererCount(); i++) {
            if (player.getRendererType(i) == C.TRACK_TYPE_VIDEO) {
                builder.setRendererDisabled(i, disableVideo);
            }
        }
        if (!disableVideo) {
            if (maxHeight == 0) {
                builder.setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE);
            } else {
                builder.setMaxVideoSize(Integer.MAX_VALUE, maxHeight);
            }
        }
        trackSelector.setParameters(builder);
    }

    public void switchStreamQuality(int maxHeight, String newVideoUrl, String newAudioUrl) {
        this.currentMaxHeight = maxHeight;
        if (player == null || currentItem == null) return;
        if (maxHeight == -1 || isCurrentLive()
                || newVideoUrl == null || newVideoUrl.isEmpty()
                || newVideoUrl.equals(currentItem.videoUrl)) {
            applyVideoQuality(maxHeight);
            return;
        }
        long pos = Math.max(0L, player.getCurrentPosition());
        boolean wasPlaying = player.getPlayWhenReady();
        String audioToUse = (newAudioUrl != null && !newAudioUrl.isEmpty()) ? newAudioUrl : currentItem.audioUrl;
        QueueItem updated = new QueueItem(
                currentItem.videoId, currentItem.title, currentItem.author,
                newVideoUrl, audioToUse, currentItem.fallbackMuxedUrl,
                currentItem.channelAvatarUrl, currentItem.isLive, currentItem.isShort
        );
        currentItem = updated;
        if (currentIndex >= 0 && currentIndex < queue.size()) {
            queue.set(currentIndex, updated);
        }
        triedFallbackForCurrent = false;
        DataSource.Factory dsf = createDataSourceFactory();
        MediaSource vSrc = buildMediaSource(dsf, updated.videoUrl);
        if (updated.audioUrl != null && !updated.audioUrl.isEmpty()) {
            MediaSource aSrc = buildMediaSource(dsf, updated.audioUrl);
            player.setMediaSource(new MergingMediaSource(vSrc, aSrc));
        } else {
            player.setMediaSource(vSrc);
        }
        player.seekTo(pos);
        player.prepare();
        player.setPlayWhenReady(wasPlaying);
        applyVideoQuality(maxHeight);
    }

    private void tryAutoplayNextRelated() {
        tryAutoplayNextRelated(false);
    }

    private void tryAutoplayNextRelated(final boolean manual) {
        if (isAutoResolvingNext || currentItem == null) return;
        final String curId = currentItem.videoId != null ? currentItem.videoId : "";
        final boolean curShort = currentItem.isShort;
        final int gen = playbackGeneration;
        isAutoResolvingNext = true;

        java.util.List<com.scanpro.smartyt.core.VideoItem> candidates =
                !curId.isEmpty()
                        ? com.scanpro.smartyt.core.HistoryHelper.dedupeExcluding(
                                com.scanpro.smartyt.core.FeedCache.getRelatedFor(curId, 40), curId)
                        : new java.util.ArrayList<>();
        if (candidates.isEmpty()) {
            candidates = com.scanpro.smartyt.core.HistoryHelper.dedupeExcluding(
                    com.scanpro.smartyt.core.FeedCache.getRelated(curId, 40), curId);
        }
        if (candidates.isEmpty() && !curId.isEmpty()) {
            candidates = com.scanpro.smartyt.core.HistoryHelper.dedupeExcluding(
                    com.scanpro.smartyt.core.FeedCache.getRelated("", 40), curId);
        }
        final java.util.List<com.scanpro.smartyt.core.VideoItem> ordered = new java.util.ArrayList<>();
        for (com.scanpro.smartyt.core.VideoItem v : candidates) {
            if (v == null || v.videoId == null || v.videoId.isEmpty()) continue;
            if (v.isLive) continue;
            if (playedVideoIds.contains(v.videoId)) continue;
            if (!curShort && com.scanpro.smartyt.core.FeedCache.isLikelyShort(v)) continue;
            ordered.add(v);
        }
        if (ordered.isEmpty()) {
            for (com.scanpro.smartyt.core.VideoItem v : candidates) {
                if (v == null || v.videoId == null || v.videoId.isEmpty() || v.isLive) continue;
                if (!curShort && com.scanpro.smartyt.core.FeedCache.isLikelyShort(v)) continue;
                if (!v.videoId.equals(curId)) ordered.add(v);
            }
        }
        if (ordered.isEmpty()) {
            isAutoResolvingNext = false;
            Log.w("PlayerService", "Autoplay: tidak ada kandidat related untuk " + curId);
            if (manual) {
                mainHandler.post(() -> android.widget.Toast.makeText(
                        getApplicationContext(), "Video berikutnya belum tersedia", android.widget.Toast.LENGTH_SHORT).show());
            }
            return;
        }

        final int prefQ = com.scanpro.smartyt.core.AppPrefs.getDefaultQuality(this);
        final int targetMaxH = (currentMaxHeight == -1 || prefQ == -1) ? 360
                : (currentMaxHeight > 0 ? currentMaxHeight : (prefQ > 0 ? prefQ : 1080));

        new Thread(() -> {
            int tries = Math.min(4, ordered.size());
            for (int i = 0; i < tries; i++) {
                if (playbackGeneration != gen) return;
                final com.scanpro.smartyt.core.VideoItem cand = ordered.get(i);
                try {
                    final com.scanpro.smartyt.core.VisionOsResolver.VisionOsStream vos =
                            com.scanpro.smartyt.core.VisionOsResolver.resolve(cand.videoId, targetMaxH);
                    if (vos != null && !vos.videoUrl.isEmpty()) {
                        final String title = (vos.title != null && !vos.title.isEmpty()) ? vos.title : cand.title;
                        final String author = (vos.author != null && !vos.author.isEmpty()) ? vos.author : cand.author;
                        final String avatar = cand.channelAvatarUrl != null ? cand.channelAvatarUrl : "";
                        mainHandler.post(() -> {
                            if (playbackGeneration != gen || player == null
                                    || (!manual && !com.scanpro.smartyt.core.AppPrefs.isAutoplayEnabled(PlayerService.this))) {
                                isAutoResolvingNext = false;
                                return;
                            }
                            isAutoResolvingNext = false;
                            Log.i("PlayerService", (manual ? "Next" : "Autoplay") + " -> " + vos.videoId + " (" + title + ")");
                            android.widget.Toast.makeText(getApplicationContext(),
                                    (manual ? "Berikutnya: " : "Autoplay: ") + title, android.widget.Toast.LENGTH_SHORT).show();
                            playStream(vos.videoUrl, vos.audioUrl, vos.hlsManifestUrl,
                                    title, author, avatar, vos.videoId, vos.isLive, cand.isShort);
                        });
                        return;
                    }
                } catch (Exception e) {
                    Log.w("PlayerService", "Autoplay gagal resolve " + cand.videoId + ": " + e.getMessage());
                }
            }
            mainHandler.post(() -> isAutoResolvingNext = false);
        }, "smartyt-autoplay").start();
    }
    public int getCurrentMaxHeight() {
        return currentMaxHeight;
    }

    public boolean isCurrentLive() {
        return currentItem != null && currentItem.isLive;
    }

    public QueueItem getCurrentItem() {
        return currentItem;
    }

    public SimpleExoPlayer getPlayer() {
        return player;
    }

    private void updateMediaMetadata() {
        if (mediaSession == null || currentItem == null) return;
        MediaMetadataCompat.Builder mb = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentItem.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST,
                        !currentItem.author.isEmpty() ? currentItem.author : "SmartYT Lite");
        if (player != null && !currentItem.isLive && player.getDuration() > 0) {
            mb.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, player.getDuration());
        }
        mediaSession.setMetadata(mb.build());
    }

    private void updateMediaSessionState() {
        if (mediaSession == null || player == null) return;
        int state = PlaybackStateCompat.STATE_NONE;
        int exoState = player.getPlaybackState();
        if (exoState == Player.STATE_BUFFERING) {
            state = PlaybackStateCompat.STATE_BUFFERING;
        } else if (exoState == Player.STATE_READY) {
            state = player.getPlayWhenReady()
                    ? PlaybackStateCompat.STATE_PLAYING
                    : PlaybackStateCompat.STATE_PAUSED;
        } else if (exoState == Player.STATE_ENDED) {
            state = PlaybackStateCompat.STATE_STOPPED;
        }
        long actions = PlaybackStateCompat.ACTION_PLAY
                | PlaybackStateCompat.ACTION_PAUSE
                | PlaybackStateCompat.ACTION_PLAY_PAUSE
                | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                | PlaybackStateCompat.ACTION_STOP;
        if (!isCurrentLive()) {
            actions |= PlaybackStateCompat.ACTION_SEEK_TO;
        }
        PlaybackStateCompat playbackState = new PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, player.getCurrentPosition(), player.isPlaying() ? 1.0f : 0.0f)
                .build();
        mediaSession.setPlaybackState(playbackState);
    }

    private void updateNotification() {
        String title = currentItem != null ? currentItem.title : "SmartYT Lite";
        String subtitle;
        if (currentItem != null && currentItem.isLive) {
            subtitle = "LIVE";
        } else if (currentMaxHeight == -1) {
            subtitle = "Mode Audio Latar Belakang";
        } else if (currentItem != null && !currentItem.author.isEmpty()) {
            subtitle = currentItem.author;
        } else {
            subtitle = "SmartYT Lite";
        }
        boolean isPlaying = player != null && player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED;
        startOrUpdateForeground(buildNotification(title, subtitle, isPlaying));
    }

    private Notification buildNotification(String title, String content, boolean isPlaying) {
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent openIntent = new Intent(this, PlayerActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        PendingIntent prevPi = serviceActionPi(ACTION_PREV, 1, piFlags);
        PendingIntent playPausePi = serviceActionPi(ACTION_PLAY_PAUSE, 2, piFlags);
        PendingIntent nextPi = serviceActionPi(ACTION_NEXT, 3, piFlags);
        PendingIntent stopPi = serviceActionPi(ACTION_STOP, 4, piFlags);

        int toggleIcon = isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
        String toggleLabel = isPlaying ? "Pause" : "Play";

        androidx.media.app.NotificationCompat.MediaStyle style =
                new androidx.media.app.NotificationCompat.MediaStyle()
                        .setMediaSession(mediaSession != null ? mediaSession.getSessionToken() : null)
                        .setShowActionsInCompactView(0, 1, 2);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(content)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(contentPi)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(isPlaying)
                .addAction(android.R.drawable.ic_media_previous, "Prev", prevPi)
                .addAction(toggleIcon, toggleLabel, playPausePi)
                .addAction(android.R.drawable.ic_media_next, "Next", nextPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
                .setStyle(style)
                .build();
    }

    private PendingIntent serviceActionPi(String action, int requestCode, int flags) {
        Intent i = new Intent(this, PlayerService.class);
        i.setAction(action);
        return PendingIntent.getService(this, requestCode, i, flags);
    }

    private void startOrUpdateForeground(Notification notif) {
        if (!isForegroundStarted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notif);
            }
            isForegroundStarted = true;
        } else {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, notif);
            }
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Pemutaran SmartYT", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private void releaseLocks() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    @Override
    public IBinder onBind(Intent intent) {
        activeInstance = this;
        return binder;
    }

    @Override
    public void onDestroy() {
        listener = null;
        if (activeInstance == this) {
            activeInstance = null;
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        releaseLocks();
        super.onDestroy();
    }
}