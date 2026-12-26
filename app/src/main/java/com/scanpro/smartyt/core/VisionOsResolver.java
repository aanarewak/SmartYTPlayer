package com.scanpro.smartyt.core;

import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public class VisionOsResolver {
    private static final String TAG = "VisionOsResolver";
    public static final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15";
    private static final String CLIENT_VER = "0.1";
    private static final String WEB_VER = "2.20250115.00.00";
    private static final long VD_TTL_MS = 30L * 60L * 1000L;
    private static final long FORMAT_CACHE_TTL_MS = 25L * 60L * 1000L;
    private static final int MAX_CACHE_ENTRIES = 16;

    private static volatile String cachedVisitorData = "";
    private static volatile long cachedVisitorDataTs = 0L;
    private static volatile JSONObject runtimeConfig = new JSONObject();

    public static void applyConfig(JSONObject cfg) {
        String oldWeb = getWebVersion();
        runtimeConfig = cfg != null ? cfg : new JSONObject();
        if (!oldWeb.equals(getWebVersion())) {
            cachedVisitorData = "";
            cachedVisitorDataTs = 0L;
        }
    }

    public static boolean isEnabled() {
        return runtimeConfig.optBoolean("visionos_enabled", true);
    }

    private static String cfgStr(String key, String fallback) {
        String v = runtimeConfig.optString(key, fallback);
        return (v == null || v.trim().isEmpty()) ? fallback : v.trim();
    }

    private static String getClientVer() { return cfgStr("visionos_client_ver", CLIENT_VER); }
    private static String getClientId() { return cfgStr("visionos_client_id", "101"); }
    private static String getOsName() { return cfgStr("visionos_os_name", "visionOS"); }
    private static String getOsVer() { return cfgStr("visionos_os_ver", "2.0"); }
    private static String getDeviceMake() { return cfgStr("visionos_device_make", "Apple"); }
    private static String getDeviceModel() { return cfgStr("visionos_device_model", "RealityDevice14,1"); }
    private static String getEffectiveUserAgent() { return cfgStr("visionos_user_agent", USER_AGENT); }
    private static String getWebVersion() { return cfgStr("web_version", WEB_VER); }
    private static String getLang() { return cfgStr("innertube_lang", "id"); }
    private static String getRegion() { return cfgStr("innertube_region", "ID"); }

    private static class CachedFormats {
        final TreeMap<Integer, String> videoUrlsByHeight;
        final String audioUrl;
        final String hlsManifestUrl;
        final long ts;

        CachedFormats(TreeMap<Integer, String> videoUrlsByHeight, String audioUrl, String hlsManifestUrl, long ts) {
            this.videoUrlsByHeight = videoUrlsByHeight;
            this.audioUrl = audioUrl != null ? audioUrl : "";
            this.hlsManifestUrl = hlsManifestUrl != null ? hlsManifestUrl : "";
            this.ts = ts;
        }
    }

    private static final LinkedHashMap<String, CachedFormats> FORMAT_CACHE =
            new LinkedHashMap<String, CachedFormats>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedFormats> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

    public static class VisionOsStream {
        public final String videoId;
        public final String title;
        public final String author;
        public final String videoUrl;
        public final String audioUrl;
        public final String hlsManifestUrl;
        public final boolean isLive;

        public VisionOsStream(String videoId, String title, String author,
                              String videoUrl, String audioUrl, String hlsManifestUrl,
                              boolean isLive) {
            this.videoId = videoId != null ? videoId : "";
            this.title = title != null ? title : "";
            this.author = author != null ? author : "";
            this.videoUrl = videoUrl != null ? videoUrl : "";
            this.audioUrl = audioUrl != null ? audioUrl : "";
            this.hlsManifestUrl = hlsManifestUrl != null ? hlsManifestUrl : "";
            this.isLive = isLive;
        }
    }

    private static CachedFormats getFreshCache(String videoId) {
        if (videoId == null || videoId.isEmpty()) return null;
        synchronized (FORMAT_CACHE) {
            CachedFormats cf = FORMAT_CACHE.get(videoId);
            if (cf == null) return null;
            if ((System.currentTimeMillis() - cf.ts) > FORMAT_CACHE_TTL_MS) {
                FORMAT_CACHE.remove(videoId);
                return null;
            }
            return cf;
        }
    }

    private static int pickKey(TreeMap<Integer, String> byHeight, int maxShortSide) {
        if (byHeight == null || byHeight.isEmpty()) return 0;
        if (maxShortSide == -1) {
            return byHeight.lastKey();
        }
        int cap = (maxShortSide <= 0 || maxShortSide > 1080) ? 1080 : maxShortSide;
        for (Integer k : byHeight.keySet()) {
            if (k <= cap) return k;
        }
        return byHeight.lastKey();
    }

    public static List<Integer> getAvailableHeights(String videoId) {
        CachedFormats cf = getFreshCache(videoId);
        if (cf == null || cf.videoUrlsByHeight.isEmpty()) return Collections.emptyList();
        return new ArrayList<>(cf.videoUrlsByHeight.keySet());
    }

    public static int pickHeight(String videoId, int maxShortSide) {
        CachedFormats cf = getFreshCache(videoId);
        if (cf == null || cf.videoUrlsByHeight.isEmpty()) return 0;
        return pickKey(cf.videoUrlsByHeight, maxShortSide);
    }

    public static String getUrlForHeight(String videoId, int maxShortSide) {
        CachedFormats cf = getFreshCache(videoId);
        if (cf == null || cf.videoUrlsByHeight.isEmpty()) return "";
        int k = pickKey(cf.videoUrlsByHeight, maxShortSide);
        String u = cf.videoUrlsByHeight.get(k);
        return u != null ? u : "";
    }

    public static String getCachedAudioUrl(String videoId) {
        CachedFormats cf = getFreshCache(videoId);
        return cf != null ? cf.audioUrl : "";
    }

    public static String extractVideoId(String input) {
        if (input == null) return "";
        String s = input.trim();
        if (s.matches("^[A-Za-z0-9_-]{11}$")) return s;
        Pattern[] patterns = new Pattern[]{
                Pattern.compile("[?&]v=([A-Za-z0-9_-]{11})"),
                Pattern.compile("youtu\\.be/([A-Za-z0-9_-]{11})"),
                Pattern.compile("/shorts/([A-Za-z0-9_-]{11})"),
                Pattern.compile("/live/([A-Za-z0-9_-]{11})"),
                Pattern.compile("/embed/([A-Za-z0-9_-]{11})")
        };
        for (Pattern p : patterns) {
            Matcher m = p.matcher(s);
            if (m.find()) return m.group(1);
        }
        return "";
    }

    private static synchronized String getVisitorData(boolean forceRefresh) {
        long now = System.currentTimeMillis();
        if (!forceRefresh && !cachedVisitorData.isEmpty() && (now - cachedVisitorDataTs) < VD_TTL_MS) {
            return cachedVisitorData;
        }
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "WEB");
            client.put("clientVersion", getWebVersion());
            client.put("hl", getLang());
            client.put("gl", getRegion());
            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", ctx);
            body.put("browseId", "FEwhat_to_watch");

            JSONObject res = postJson("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false", body, null, null);
            JSONObject rc = res.optJSONObject("responseContext");
            String vd = rc != null ? rc.optString("visitorData", "") : "";
            if (!vd.isEmpty()) {
                cachedVisitorData = vd;
                cachedVisitorDataTs = now;
                Log.i(TAG, "visitorData baru len=" + vd.length());
            }
        } catch (Exception e) {
            Log.w(TAG, "Gagal ambil visitorData: " + e.getMessage());
        }
        return cachedVisitorData;
    }

    public static VisionOsStream resolve(String videoIdOrUrl) {
        return resolve(videoIdOrUrl, 1080);
    }

    public static VisionOsStream resolve(String videoIdOrUrl, int maxShortSide) {
        String vid = extractVideoId(videoIdOrUrl);
        if (vid.isEmpty() || !isEnabled()) return null;

        for (int attempt = 0; attempt < 2; attempt++) {
            String vd = getVisitorData(attempt > 0);
            try {
                JSONObject client = new JSONObject();
                client.put("clientName", "VISIONOS");
                client.put("clientVersion", getClientVer());
                client.put("hl", getLang());
                client.put("gl", getRegion());
                client.put("deviceMake", getDeviceMake());
                client.put("deviceModel", getDeviceModel());
                client.put("osName", getOsName());
                client.put("osVersion", getOsVer());
                if (!vd.isEmpty()) client.put("visitorData", vd);

                JSONObject ctx = new JSONObject();
                ctx.put("client", client);

                JSONObject payload = new JSONObject();
                payload.put("context", ctx);
                payload.put("videoId", vid);
                payload.put("contentCheckOk", true);
                payload.put("racyCheckOk", true);

                JSONObject res = postJson(
                        "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                        payload, vd, vid);

                JSONObject ps = res.optJSONObject("playabilityStatus");
                String status = ps != null ? ps.optString("status", "") : "";
                if (!"OK".equalsIgnoreCase(status)) {
                    Log.w(TAG, "VISIONOS status=" + status + " vid=" + vid + " attempt=" + attempt);
                    continue;
                }

                JSONObject sd = res.optJSONObject("streamingData");
                if (sd == null) continue;

                JSONObject vdObj = res.optJSONObject("videoDetails");
                String title = vdObj != null ? vdObj.optString("title", "") : "";
                String author = vdObj != null ? vdObj.optString("author", "") : "";
                boolean isLive = vdObj != null && vdObj.optBoolean("isLive", false);

                if (!isLive) {
                    JSONObject mf = res.optJSONObject("microformat");
                    JSONObject pmr = mf != null ? mf.optJSONObject("playerMicroformatRenderer") : null;
                    JSONObject lbd = pmr != null ? pmr.optJSONObject("liveBroadcastDetails") : null;
                    if (lbd != null && lbd.optBoolean("isLiveNow", false)) {
                        isLive = true;
                    }
                }

                String hlsUrl = sd.optString("hlsManifestUrl", "");
                if (isLive && !hlsUrl.isEmpty()) {
                    synchronized (FORMAT_CACHE) {
                        FORMAT_CACHE.remove(vid);
                    }
                    Log.i(TAG, "Stream OK via VISIONOS_HLS_LIVE -> " + vid);
                    return new VisionOsStream(vid, title, author, hlsUrl, "", "", true);
                }

                TreeMap<Integer, String> byHeight = new TreeMap<>(Collections.reverseOrder());
                Map<Integer, Integer> bitrateByHeight = new HashMap<>();
                String bestAudio = "";
                int bestAudioBitrate = -1;

                JSONArray adaptive = sd.optJSONArray("adaptiveFormats");
                if (adaptive != null) {
                    for (int i = 0; i < adaptive.length(); i++) {
                        JSONObject f = adaptive.optJSONObject(i);
                        if (f == null) continue;
                        String url = f.optString("url", "");
                        if (url.isEmpty()) continue;
                        String mime = f.optString("mimeType", "").toLowerCase(Locale.US);
                        int bitrate = f.optInt("bitrate", 0);

                        if (mime.contains("video/mp4") && mime.contains("avc1")) {
                            int w = f.optInt("width", 0);
                            int h = f.optInt("height", 0);
                            int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
                            if (shortSide > 0 && shortSide <= 1080) {
                                Integer prevBitrate = bitrateByHeight.get(shortSide);
                                if (prevBitrate == null || bitrate > prevBitrate) {
                                    bitrateByHeight.put(shortSide, bitrate);
                                    byHeight.put(shortSide, url);
                                }
                            }
                        } else if (mime.contains("audio/mp4") && mime.contains("mp4a")) {
                            if (bitrate > bestAudioBitrate) {
                                bestAudioBitrate = bitrate;
                                bestAudio = url;
                            }
                        }
                    }
                }

                if (!byHeight.isEmpty() && !bestAudio.isEmpty()) {
                    synchronized (FORMAT_CACHE) {
                        FORMAT_CACHE.put(vid, new CachedFormats(byHeight, bestAudio, hlsUrl, System.currentTimeMillis()));
                    }
                    int picked = pickKey(byHeight, maxShortSide);
                    String bestVideo = byHeight.get(picked);
                    Log.i(TAG, "Stream OK via VISIONOS_ADAPTIVE (" + picked + "p, avail=" + byHeight.keySet() + ") -> " + vid);
                    return new VisionOsStream(vid, title, author, bestVideo, bestAudio, hlsUrl, isLive);
                }
                if (!hlsUrl.isEmpty()) {
                    Log.i(TAG, "Stream OK via VISIONOS_HLS -> " + vid);
                    return new VisionOsStream(vid, title, author, hlsUrl, "", "", isLive);
                }
            } catch (Exception e) {
                Log.w(TAG, "VISIONOS err vid=" + vid + ": " + e.getMessage());
            }
        }
        return null;
    }

    private static JSONObject postJson(String urlStr, JSONObject payload, String visitorData, String videoId) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", getEffectiveUserAgent());
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        if (videoId != null && !videoId.isEmpty()) {
            conn.setRequestProperty("X-YouTube-Client-Name", getClientId());
            conn.setRequestProperty("X-YouTube-Client-Version", getClientVer());
            conn.setRequestProperty("Origin", "https://www.youtube.com");
            conn.setRequestProperty("Referer", "https://www.youtube.com/watch?v=" + videoId);
        }
        if (visitorData != null && !visitorData.isEmpty()) {
            conn.setRequestProperty("X-Goog-Visitor-Id", visitorData);
        }
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        InputStream is = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
        }
        return new JSONObject(sb.toString());
    }
}