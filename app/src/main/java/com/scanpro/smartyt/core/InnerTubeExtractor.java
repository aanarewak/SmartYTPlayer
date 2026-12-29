package com.scanpro.smartyt.core;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import com.scanpro.smartyt.updater.ModuleUpdater;
import dalvik.system.DexClassLoader;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

public class InnerTubeExtractor {
    private static final String TAG = "InnerTubeExtractor";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private static final String BASE_URL = "https://www.youtube.com/youtubei/v1";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final String DEFAULT_WEB_VER = "2.20261222.00.00";
    private static final String DEFAULT_ANDROID_VR_VER = "1.65.10";
    private static final String DEFAULT_IOS_VER = "21.26.4";
    private static final String DEFAULT_IOS_OS_VER = "18.3.2.22D82";
    private static final String DEFAULT_ANDROID_VER = "21.26.364";
    public static final int BUILTIN_CONFIG_VERSION = 4;
    private static final long VISITOR_TTL_MS = 30L * 60L * 1000L;

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern URL_ID_PATTERN = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?.*v=|shorts/|live/|embed/)|youtu\\.be/)([A-Za-z0-9_-]{11})");

    private final OkHttpClient client;
    private final ModuleUpdater updater;
    private final Object visitorLock = new Object();
    private volatile String visitorData = "";
    private volatile long visitorDataFetchedAt = 0L;

    public InnerTubeExtractor(Context context) {
        this.client = HttpClientProvider.getClient();
        this.updater = new ModuleUpdater(context);
    }

    public static String extractVideoId(String input) {
        if (input == null) return "";
        String trimmed = input.trim();
        if (VIDEO_ID_PATTERN.matcher(trimmed).matches()) {
            return trimmed;
        }
        Matcher m = URL_ID_PATTERN.matcher(trimmed);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    private JSONObject getConfig() {
        if (updater.getInstalledConfigVersion() < BUILTIN_CONFIG_VERSION) {
            return new JSONObject();
        }
        JSONObject cfg = updater.getModuleConfig();
        return cfg != null ? cfg : new JSONObject();
    }

    private String getLang() {
        return getConfig().optString("innertube_lang", "id");
    }

    private String getRegion() {
        return getConfig().optString("innertube_region", "ID");
    }

    private String getWebVersion() {
        return getConfig().optString("web_version", DEFAULT_WEB_VER);
    }

    private void captureVisitorData(JSONObject res) {
        if (res == null) return;
        JSONObject rc = res.optJSONObject("responseContext");
        if (rc == null) return;
        String vd = rc.optString("visitorData", "");
        if (vd != null && !vd.isEmpty()) {
            visitorData = vd;
            visitorDataFetchedAt = System.currentTimeMillis();
        }
    }

    private String ensureVisitorData(boolean forceRefresh) {
        long now = System.currentTimeMillis();
        if (!forceRefresh && !visitorData.isEmpty() && (now - visitorDataFetchedAt) < VISITOR_TTL_MS) {
            return visitorData;
        }
        synchronized (visitorLock) {
            now = System.currentTimeMillis();
            if (!forceRefresh && !visitorData.isEmpty() && (now - visitorDataFetchedAt) < VISITOR_TTL_MS) {
                return visitorData;
            }
            try {
                JSONObject body = new JSONObject();
                body.put("context", buildWebContext(false));
                body.put("browseId", "FEwhat_to_watch");
                JSONObject res = postJson(
                        BASE_URL + "/browse?prettyPrint=false",
                        body,
                        WEB_UA,
                        "1",
                        getWebVersion(),
                        null
                );
                captureVisitorData(res);
                Log.i(TAG, "visitorData diperbarui (len=" + visitorData.length() + ")");
            } catch (Exception e) {
                Log.w(TAG, "Gagal mengambil visitorData: " + e.getMessage());
            }
            return visitorData;
        }
    }

    public List<VideoItem> fetchHomeFeed() throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext(true));
        body.put("browseId", "FEwhat_to_watch");
        JSONObject res = postJson(
                BASE_URL + "/browse?prettyPrint=false",
                body,
                WEB_UA,
                "1",
                getWebVersion(),
                visitorData
        );
        captureVisitorData(res);
        List<VideoItem> items = parseVideoList(res, false);
        if (items.isEmpty()) {
            return search("musik indonesia terbaru", false, false);
        }
        return items;
    }

    public List<VideoItem> fetchHomeFeedVideosOnly() throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext(true));
        body.put("browseId", "FEwhat_to_watch");
        JSONObject res = postJson(
                BASE_URL + "/browse?prettyPrint=false",
                body,
                WEB_UA,
                "1",
                getWebVersion(),
                visitorData
        );
        captureVisitorData(res);
        List<VideoItem> items = FeedCache.filterVideosOnly(parseVideoList(res, false, true));
        if (items.size() < 8) {
            List<VideoItem> extra = FeedCache.filterVideosOnly(search("video indonesia terbaru", false, false, true));
            Set<String> seen = new HashSet<>();
            for (VideoItem it : items) seen.add(it.videoId);
            for (VideoItem it : extra) {
                if (it != null && seen.add(it.videoId)) items.add(it);
            }
        }
        return items;
    }

    public List<VideoItem> fetchRelatedVideos(String videoId) throws Exception {
        String vid = extractVideoId(videoId);
        if (vid.isEmpty()) return new ArrayList<>();
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext(true));
        body.put("videoId", vid);
        JSONObject res = postJson(
                BASE_URL + "/next?prettyPrint=false",
                body,
                WEB_UA,
                "1",
                getWebVersion(),
                visitorData
        );
        captureVisitorData(res);
        Object target = res;
        JSONObject contents = res.optJSONObject("contents");
        if (contents != null) {
            JSONObject twoCol = contents.optJSONObject("twoColumnWatchNextResults");
            if (twoCol != null) {
                JSONObject sec = twoCol.optJSONObject("secondaryResults");
                if (sec != null) target = sec;
            }
        }
        List<VideoItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        seen.add(vid);
        collectRelatedVideos(target, out, seen, 0);
        return FeedCache.filterVideosOnly(out);
    }

    public List<VideoItem> fetchShortsFeed() throws Exception {
        List<VideoItem> items = search("#shorts indonesia", false, true);
        if (items.isEmpty()) {
            items = search("shorts viral indonesia", false, true);
        }
        return items;
    }

    public List<VideoItem> fetchLiveFeed() throws Exception {
        return search("live streaming indonesia", true, false);
    }

    public List<VideoItem> search(String query, boolean liveOnly, boolean shortsOnly) throws Exception {
        return search(query, liveOnly, shortsOnly, false);
    }

    public List<VideoItem> search(String query, boolean liveOnly, boolean shortsOnly, boolean skipShorts) throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext(true));
        String finalQuery = query != null ? query.trim() : "";
        body.put("query", finalQuery);
        if (liveOnly) {
            body.put("params", "EgJAAQ==");
        }
        JSONObject res = postJson(
                BASE_URL + "/search?prettyPrint=false",
                body,
                WEB_UA,
                "1",
                getWebVersion(),
                visitorData
        );
        captureVisitorData(res);
        List<VideoItem> parsed = parseVideoList(res, shortsOnly, skipShorts);
        if (!liveOnly) {
            return parsed;
        }
        List<VideoItem> liveItems = new ArrayList<>();
        for (VideoItem item : parsed) {
            if (item.isLive) {
                liveItems.add(item);
            }
        }
        return liveItems.isEmpty() ? parsed : liveItems;
    }

    public List<String> fetchSearchSuggestions(String query) throws Exception {
        List<String> out = new ArrayList<>();
        if (query == null) return out;
        String trimmed = query.trim();
        if (trimmed.isEmpty()) return out;
        if (!extractVideoId(trimmed).isEmpty()) return out;
        String lower = trimmed.toLowerCase(java.util.Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.contains("youtube.com/") || lower.contains("youtu.be/")) {
            return out;
        }

        String encoded = Uri.encode(trimmed);
        String[] endpoints = new String[] {
                "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=id&gl=ID&q=" + encoded,
                "https://clients1.google.com/complete/search?client=firefox&ds=yt&hl=id&gl=ID&q=" + encoded
        };

        Exception lastErr = null;
        for (String url : endpoints) {
            Response resp = null;
            try {
                Request req = new Request.Builder()
                        .url(url)
                        .header("User-Agent", WEB_UA)
                        .header("Accept", "application/json, text/plain, */*")
                        .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
                        .get()
                        .build();
                resp = client.newCall(req).execute();
                if (!resp.isSuccessful() || resp.body() == null) {
                    throw new IOException("HTTP " + resp.code());
                }
                String raw = resp.body().string().trim();
                int start = raw.indexOf('[');
                int end = raw.lastIndexOf(']');
                if (start >= 0 && end > start) {
                    raw = raw.substring(start, end + 1);
                }
                JSONArray root = new JSONArray(raw);
                JSONArray arr = root.optJSONArray(1);
                if (arr != null) {
                    Set<String> seen = new HashSet<>();
                    for (int i = 0; i < arr.length(); i++) {
                        String s = arr.optString(i, "").trim();
                        if (!s.isEmpty() && seen.add(s.toLowerCase(java.util.Locale.US))) {
                            out.add(s);
                            if (out.size() >= 10) break;
                        }
                    }
                }
                if (!out.isEmpty()) return out;
            } catch (Exception e) {
                lastErr = e;
                Log.w(TAG, "Suggest gagal (" + url + "): " + e.getMessage());
            } finally {
                if (resp != null) resp.close();
            }
        }
        if (out.isEmpty() && lastErr != null) {
            throw lastErr;
        }
        return out;
    }

    public ResolvedStream resolveStream(String videoIdOrUrl, boolean isShortHint) throws Exception {
        return resolveStream(videoIdOrUrl, isShortHint, 1080);
    }

    public ResolvedStream resolveStream(String videoIdOrUrl, boolean isShortHint, int maxHeight) throws Exception {
        String videoId = extractVideoId(videoIdOrUrl);
        if (videoId.isEmpty()) {
            throw new IllegalArgumentException("ID atau URL YouTube tidak valid");
        }

        // 1. Coba modul dinamis .dex jika sudah diunduh ModuleUpdater
        ResolvedStream dynamicResult = tryDynamicDexModule(videoId, isShortHint);
        if (dynamicResult != null && dynamicResult.isValid()) {
            Log.i(TAG, "Stream OK via " + dynamicResult.source + " -> " + videoId);
            return dynamicResult;
        }

        JSONObject cfg = getConfig();
        VisionOsResolver.applyConfig(cfg);

        /* 1b. Prioritas VISIONOS (bisa diubah/dimatikan lewat module_version.json) */
        if (VisionOsResolver.isEnabled()) {
            VisionOsResolver.VisionOsStream vos = VisionOsResolver.resolve(videoId, maxHeight);
            if (vos != null && !vos.videoUrl.isEmpty()) {
                Log.i(TAG, "Stream OK via VISIONOS -> " + videoId + " live=" + vos.isLive);
                return new ResolvedStream(
                        vos.videoId, vos.title, vos.author,
                        vos.videoUrl, vos.audioUrl, vos.hlsManifestUrl,
                        vos.isLive, isShortHint, "VISIONOS");
            }
        }
        String lastError = "Stream tidak ditemukan";

        // 2. Pastikan visitorData tersedia sebelum memanggil /player
        String vd = ensureVisitorData(false);
        boolean refreshedVisitor = false;

        // 3. Coba beberapa klien InnerTube (urutan bisa diubah lewat config_json)
        String[] clients = {"ANDROID_VR", "IOS", "ANDROID"};
        JSONArray cfgClients = cfg.optJSONArray("client_order");
        if (cfgClients != null && cfgClients.length() > 0) {
            clients = new String[cfgClients.length()];
            for (int i = 0; i < cfgClients.length(); i++) {
                clients[i] = cfgClients.optString(i, "ANDROID_VR");
            }
        }

        for (String clientName : clients) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    ResolvedStream stream = resolveWithInnerTubeClient(clientName, videoId, isShortHint, cfg, vd);
                    if (stream != null && stream.isValid()) {
                        Log.i(TAG, "Stream OK via " + stream.source + " -> " + videoId);
                        return stream;
                    }
                    break;
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "Error";
                    lastError = clientName + ": " + msg;
                    Log.w(TAG, "Client gagal -> " + lastError);

                    String lower = msg.toLowerCase();
                    boolean looksLikeBotGate = lower.contains("login") || lower.contains("bot") || lower.contains("sign in");
                    if (attempt == 0 && !refreshedVisitor && looksLikeBotGate) {
                        refreshedVisitor = true;
                        String freshVd = ensureVisitorData(true);
                        if (!freshVd.isEmpty() && !freshVd.equals(vd)) {
                            vd = freshVd;
                            continue;
                        }
                    }
                    break;
                }
            }
        }

        // 4. Fallback API eksternal jika dikonfigurasi di config_json
        String fallbackApi = cfg.optString("fallback_api_url", "");
        if (!fallbackApi.isEmpty()) {
            ResolvedStream fb = resolveWithFallbackApi(fallbackApi, videoId, isShortHint);
            if (fb != null && fb.isValid()) {
                Log.i(TAG, "Stream OK via " + fb.source + " -> " + videoId);
                return fb;
            }
        }

        throw new IOException("Gagal memuat stream (" + lastError + ")");
    }

    private ResolvedStream tryDynamicDexModule(String videoId, boolean isShortHint) {
        try {
            DexClassLoader loader = updater.loadModule();
            if (loader == null) return null;
            Class<?> cls = loader.loadClass("com.scanpro.smartyt.module.DynamicExtractor");
            Object instance = cls.getDeclaredConstructor().newInstance();
            Method method = cls.getMethod("resolve", String.class);
            Object raw = method.invoke(instance, videoId);
            if (!(raw instanceof String) || ((String) raw).isEmpty()) return null;
            return parseExternalJson(new JSONObject((String) raw), videoId, isShortHint, "DEX_MODULE");
        } catch (Exception e) {
            Log.w(TAG, "Dynamic module tidak aktif: " + e.getMessage());
            return null;
        }
    }

    private ResolvedStream resolveWithInnerTubeClient(String clientName, String videoId,
                                                      boolean isShortHint, JSONObject cfg,
                                                      String vd) throws Exception {
        JSONObject clientObj = new JSONObject();
        String userAgent;
        String clientIdHeader;
        String clientVerHeader;

        if ("IOS".equalsIgnoreCase(clientName)) {
            String ver = cfg.optString("ios_version", DEFAULT_IOS_VER);
            String osVer = cfg.optString("ios_os_version", DEFAULT_IOS_OS_VER);
            clientObj.put("clientName", "IOS");
            clientObj.put("clientVersion", ver);
            clientObj.put("deviceMake", "Apple");
            clientObj.put("deviceModel", "iPhone16,2");
            clientObj.put("osName", "iPhone");
            clientObj.put("osVersion", osVer);
            userAgent = "com.google.ios.youtube/" + ver + " (iPhone16,2; U; CPU iOS "
                    + iosUaVersion(osVer) + " like Mac OS X;)";
            clientIdHeader = "5";
            clientVerHeader = ver;
        } else if ("ANDROID".equalsIgnoreCase(clientName)) {
            String ver = cfg.optString("android_version", DEFAULT_ANDROID_VER);
            clientObj.put("clientName", "ANDROID");
            clientObj.put("clientVersion", ver);
            clientObj.put("androidSdkVersion", 34);
            clientObj.put("osName", "Android");
            clientObj.put("osVersion", "14");
            userAgent = "com.google.android.youtube/" + ver + " (Linux; U; Android 14) gzip";
            clientIdHeader = "3";
            clientVerHeader = ver;
        } else {
            String ver = cfg.optString("android_vr_version", DEFAULT_ANDROID_VR_VER);
            clientObj.put("clientName", "ANDROID_VR");
            clientObj.put("clientVersion", ver);
            clientObj.put("androidSdkVersion", 32);
            clientObj.put("deviceMake", "Oculus");
            clientObj.put("deviceModel", "Quest 3");
            clientObj.put("osName", "Android");
            clientObj.put("osVersion", "12L");
            userAgent = "com.google.android.apps.youtube.vr.oculus/" + ver
                    + " (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
            clientIdHeader = "28";
            clientVerHeader = ver;
        }

        clientObj.put("hl", getLang());
        clientObj.put("gl", getRegion());
        if (vd != null && !vd.isEmpty()) {
            clientObj.put("visitorData", vd);
        }

        JSONObject contextObj = new JSONObject();
        contextObj.put("client", clientObj);

        JSONObject body = new JSONObject();
        body.put("context", contextObj);
        body.put("videoId", videoId);
        body.put("contentCheckOk", true);
        body.put("racyCheckOk", true);

        Log.i(TAG, "Player req -> client=" + clientName + " ver=" + clientVerHeader + " vdLen=" + (vd != null ? vd.length() : 0));
        JSONObject json = postJson(
                BASE_URL + "/player?prettyPrint=false",
                body,
                userAgent,
                clientIdHeader,
                clientVerHeader,
                vd
        );
        return parsePlayerResponse(json, videoId, isShortHint, clientName);
    }

    private String iosUaVersion(String osVer) {
        if (osVer == null || osVer.isEmpty()) return "18_3_2";
        String[] parts = osVer.split("\\.");
        if (parts.length >= 3) {
            return parts[0] + "_" + parts[1] + "_" + parts[2];
        }
        if (parts.length == 2) {
            return parts[0] + "_" + parts[1];
        }
        return parts[0];
    }

    private ResolvedStream parsePlayerResponse(JSONObject json, String videoId,
                                               boolean isShortHint, String source) throws Exception {
        JSONObject playability = json.optJSONObject("playabilityStatus");
        String status = playability != null ? playability.optString("status", "") : "";
        if (!"OK".equalsIgnoreCase(status)) {
            String reason = playability != null ? playability.optString("reason", status) : "UNPLAYABLE";
            throw new IOException(reason);
        }

        JSONObject details = json.optJSONObject("videoDetails");
        String title = details != null ? details.optString("title", "SmartYT Lite") : "SmartYT Lite";
        String author = details != null ? details.optString("author", "") : "";
        boolean isLive = details != null && details.optBoolean("isLive", false);
        if (!isLive && playability != null && playability.optJSONObject("liveStreamability") != null) {
            isLive = true;
        }
        int lengthSeconds = details != null ? details.optInt("lengthSeconds", 0) : 0;
        boolean isShort = isShortHint || (!isLive && lengthSeconds > 0 && lengthSeconds <= 62);

        JSONObject sd = json.optJSONObject("streamingData");
        if (sd == null) {
            throw new IOException("streamingData kosong");
        }

        String hlsUrl = sd.optString("hlsManifestUrl", "");

        // 1. Muxed format (video + audio satu file, sangat aman untuk fallback STB/Android 4.x)
        String bestMuxedUrl = "";
        int bestMuxedScore = -1;
        JSONArray formats = sd.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                if (url.isEmpty()) continue;
                int h = f.optInt("height", 0);
                String mime = f.optString("mimeType", "").toLowerCase();
                int score = h * 10 + (mime.contains("video/mp4") ? 5 : 0);
                if (score > bestMuxedScore) {
                    bestMuxedScore = score;
                    bestMuxedUrl = url;
                }
            }
        }

        // 2. Adaptive format (prioritas H.264 + AAC untuk hardware decode lancar)
        String bestVideoUrl = "";
        int bestVideoScore = -1;
        String bestAudioUrl = "";
        int bestAudioScore = -1;

        JSONArray adaptive = sd.optJSONArray("adaptiveFormats");
        if (adaptive != null) {
            for (int i = 0; i < adaptive.length(); i++) {
                JSONObject f = adaptive.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                if (url.isEmpty()) continue;
                String mime = f.optString("mimeType", "").toLowerCase();
                int bitrate = f.optInt("averageBitrate", f.optInt("bitrate", 0));

                if (mime.startsWith("video/")) {
                    int h = f.optInt("height", 0);
                    if (h > 1080) continue;
                    int codecBonus = (mime.contains("video/mp4") && mime.contains("avc1")) ? 5000 :
                            (mime.contains("video/mp4") ? 2000 : 0);
                    int score = codecBonus + h * 10 + (bitrate / 100000);
                    if (score > bestVideoScore) {
                        bestVideoScore = score;
                        bestVideoUrl = url;
                    }
                } else if (mime.startsWith("audio/")) {
                    int codecBonus = (mime.contains("audio/mp4") && mime.contains("mp4a")) ? 500000 : 0;
                    int score = codecBonus + (bitrate / 1000);
                    if (score > bestAudioScore) {
                        bestAudioScore = score;
                        bestAudioUrl = url;
                    }
                }
            }
        }

        if (isLive && !hlsUrl.isEmpty()) {
            return new ResolvedStream(videoId, title, author, hlsUrl, "", bestMuxedUrl, true, false, source + "_HLS");
        }
        if (!hlsUrl.isEmpty()) {
            return new ResolvedStream(videoId, title, author, hlsUrl, "", bestMuxedUrl, isLive, isShort, source + "_HLS");
        }
        if (!bestVideoUrl.isEmpty() && !bestAudioUrl.isEmpty()) {
            return new ResolvedStream(videoId, title, author, bestVideoUrl, bestAudioUrl, bestMuxedUrl, isLive, isShort, source + "_ADAPTIVE");
        }
        if (!bestMuxedUrl.isEmpty()) {
            return new ResolvedStream(videoId, title, author, bestMuxedUrl, "", "", isLive, isShort, source + "_MUXED");
        }

        throw new IOException("Tidak ada URL langsung tanpa cipher");
    }

    private ResolvedStream resolveWithFallbackApi(String templateUrl, String videoId, boolean isShortHint) {
        try {
            String watchUrl = "https://www.youtube.com/watch?v=" + videoId;
            String reqUrl;
            if (templateUrl.contains("{videoId}") || templateUrl.contains("{url}")) {
                reqUrl = templateUrl
                        .replace("{videoId}", Uri.encode(videoId))
                        .replace("{url}", Uri.encode(watchUrl));
            } else {
                String sep = templateUrl.contains("?") ? "&" : "?";
                reqUrl = templateUrl + sep + "id=" + Uri.encode(videoId) + "&url=" + Uri.encode(watchUrl);
            }

            Request req = new Request.Builder()
                    .url(reqUrl)
                    .header("User-Agent", "SmartYT-Lite/1.0")
                    .build();
            try (Response res = client.newCall(req).execute()) {
                if (!res.isSuccessful() || res.body() == null) return null;
                JSONObject json = new JSONObject(res.body().string());
                return parseExternalJson(json, videoId, isShortHint, "FALLBACK_API");
            }
        } catch (Exception e) {
            Log.w(TAG, "Fallback API gagal: " + e.getMessage());
            return null;
        }
    }

    private ResolvedStream parseExternalJson(JSONObject json, String videoId,
                                             boolean isShortHint, String source) {
        String hls = json.optString("hls_url", "");
        String vUrl = !hls.isEmpty() ? hls : json.optString("video_url", json.optString("url", ""));
        String aUrl = !hls.isEmpty() ? "" : json.optString("audio_url", "");
        String fb = json.optString("muxed_url", "");
        String title = json.optString("title", "SmartYT Lite");
        String author = json.optString("author", "");
        boolean isLive = json.optBoolean("is_live", false);
        boolean isShort = json.optBoolean("is_short", isShortHint);
        return new ResolvedStream(videoId, title, author, vUrl, aUrl, fb, isLive, isShort, source);
    }

    private JSONObject buildWebContext(boolean includeVisitor) throws Exception {
        JSONObject clientObj = new JSONObject();
        clientObj.put("clientName", "WEB");
        clientObj.put("clientVersion", getWebVersion());
        clientObj.put("hl", getLang());
        clientObj.put("gl", getRegion());
        if (includeVisitor && !visitorData.isEmpty()) {
            clientObj.put("visitorData", visitorData);
        }

        JSONObject contextObj = new JSONObject();
        contextObj.put("client", clientObj);
        return contextObj;
    }

    private JSONObject postJson(String url, JSONObject body, String userAgent,
                                String clientIdHeader, String clientVerHeader,
                                String visitorId) throws Exception {
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .header("Accept-Language", getLang() + "-" + getRegion() + "," + getLang() + ";q=0.9");
        if (clientIdHeader != null && !clientIdHeader.isEmpty()) {
            rb.header("X-YouTube-Client-Name", clientIdHeader);
        }
        if (clientVerHeader != null && !clientVerHeader.isEmpty()) {
            rb.header("X-YouTube-Client-Version", clientVerHeader);
        }
        if (visitorId != null && !visitorId.isEmpty()) {
            rb.header("X-Goog-Visitor-Id", visitorId);
        }
        Request req = rb.post(RequestBody.create(JSON_MEDIA_TYPE, body.toString())).build();
        try (Response res = client.newCall(req).execute()) {
            if (!res.isSuccessful() || res.body() == null) {
                throw new IOException("HTTP " + res.code());
            }
            return new JSONObject(res.body().string());
        }
    }

    private List<VideoItem> parseVideoList(JSONObject root, boolean forceShort) {
        return parseVideoList(root, forceShort, false);
    }

    private List<VideoItem> parseVideoList(JSONObject root, boolean forceShort, boolean skipShorts) {
        List<VideoItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        collectVideos(root, out, seen, forceShort, skipShorts, 0);
        return out;
    }

    private void collectVideos(Object node, List<VideoItem> out, Set<String> seen, boolean forceShort, boolean skipShorts, int depth) {
        if (node == null || depth > 18 || out.size() >= 40) return;

        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectVideos(arr.opt(i), out, seen, forceShort, skipShorts, depth + 1);
            }
            return;
        }

        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;

        if (obj.has("videoRenderer")) {
            JSONObject vr = obj.optJSONObject("videoRenderer");
            VideoItem item = parseVideoRenderer(vr, forceShort);
            if (item != null && (!skipShorts || !FeedCache.isLikelyShort(item)) && seen.add(item.videoId)) {
                out.add(item);
            }
        }
        if (!skipShorts && obj.has("reelItemRenderer")) {
            JSONObject rr = obj.optJSONObject("reelItemRenderer");
            VideoItem item = parseReelItemRenderer(rr);
            if (item != null && seen.add(item.videoId)) {
                out.add(item);
            }
        }
        if (!skipShorts && obj.has("shortsLockupViewModel")) {
            JSONObject sl = obj.optJSONObject("shortsLockupViewModel");
            VideoItem item = parseShortsLockup(sl);
            if (item != null && seen.add(item.videoId)) {
                out.add(item);
            }
        }

        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if ("videoRenderer".equals(key) || "reelItemRenderer".equals(key)
                    || "shortsLockupViewModel".equals(key)) {
                continue;
            }
            if (skipShorts && ("reelShelfRenderer".equals(key) || "shortsShelfViewModel".equals(key))) {
                continue;
            }
            collectVideos(obj.opt(key), out, seen, forceShort, skipShorts, depth + 1);
        }
    }

    private void collectRelatedVideos(Object node, List<VideoItem> out, Set<String> seen, int depth) {
        if (node == null || depth > 20 || out.size() >= 30) return;

        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectRelatedVideos(arr.opt(i), out, seen, depth + 1);
            }
            return;
        }

        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;

        if (obj.has("compactVideoRenderer")) {
            VideoItem item = parseCompactVideoRenderer(obj.optJSONObject("compactVideoRenderer"));
            if (item != null && !FeedCache.isLikelyShort(item) && seen.add(item.videoId)) {
                out.add(item);
            }
        }
        if (obj.has("videoRenderer")) {
            VideoItem item = parseVideoRenderer(obj.optJSONObject("videoRenderer"), false);
            if (item != null && !FeedCache.isLikelyShort(item) && seen.add(item.videoId)) {
                out.add(item);
            }
        }
        if (obj.has("lockupViewModel")) {
            VideoItem item = parseLockupViewModel(obj.optJSONObject("lockupViewModel"));
            if (item != null && !FeedCache.isLikelyShort(item) && seen.add(item.videoId)) {
                out.add(item);
            }
        }

        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if ("compactVideoRenderer".equals(key) || "videoRenderer".equals(key)
                    || "lockupViewModel".equals(key) || "reelItemRenderer".equals(key)
                    || "shortsLockupViewModel".equals(key) || "reelShelfRenderer".equals(key)
                    || "shortsShelfViewModel".equals(key)) {
                continue;
            }
            collectRelatedVideos(obj.opt(key), out, seen, depth + 1);
        }
    }

    private VideoItem parseCompactVideoRenderer(JSONObject cvr) {
        if (cvr == null) return null;
        String videoId = cvr.optString("videoId", "");
        if (!VIDEO_ID_PATTERN.matcher(videoId).matches()) return null;

        String title = readText(cvr.optJSONObject("title"));
        if (title.isEmpty()) return null;
        String author = readText(cvr.optJSONObject("shortBylineText"));
        if (author.isEmpty()) author = readText(cvr.optJSONObject("longBylineText"));
        String duration = readText(cvr.optJSONObject("lengthText"));
        String views = readText(cvr.optJSONObject("shortViewCountText"));
        if (views.isEmpty()) views = readText(cvr.optJSONObject("viewCountText"));
        String thumb = readThumbnail(cvr.optJSONObject("thumbnail"), videoId);

        boolean isLive = hasLiveBadge(cvr)
                || (duration.isEmpty() && (views.toLowerCase().contains("watching")
                || views.toLowerCase().contains("menonton")));
        boolean isShort = isShortEndpoint(cvr.optJSONObject("navigationEndpoint"));

        String avatar = extractChannelAvatar(cvr);
        if (avatar.isEmpty()) {
            JSONObject chThumb = cvr.optJSONObject("channelThumbnail");
            if (chThumb != null) {
                avatar = pickFirstThumbUrl(chThumb.optJSONArray("thumbnails"));
            }
        }
        return new VideoItem(videoId, title, author, thumb, isLive ? "LIVE" : duration, views, isLive, isShort, avatar, extractChannelId(cvr));
    }

    private VideoItem parseLockupViewModel(JSONObject lm) {
        if (lm == null) return null;
        String contentType = lm.optString("contentType", "");
        if (contentType.contains("PLAYLIST") || contentType.contains("SHORT") || contentType.contains("CHANNEL")) {
            return null;
        }
        String videoId = lm.optString("contentId", "");
        if (!VIDEO_ID_PATTERN.matcher(videoId).matches()) return null;

        JSONObject rCtx = lm.optJSONObject("rendererContext");
        if (rCtx != null) {
            JSONObject cmdCtx = rCtx.optJSONObject("commandContext");
            if (cmdCtx != null) {
                JSONObject onTap = cmdCtx.optJSONObject("onTap");
                if (onTap != null) {
                    JSONObject ic = onTap.optJSONObject("innertubeCommand");
                    if (ic != null && isShortEndpoint(ic)) return null;
                }
            }
        }

        String title = "";
        String author = "";
        String views = "";
        String avatar = "";
        JSONObject metaWrap = lm.optJSONObject("metadata");
        if (metaWrap != null) {
            JSONObject lmv = metaWrap.optJSONObject("lockupMetadataViewModel");
            if (lmv != null) {
                JSONObject tObj = lmv.optJSONObject("title");
                if (tObj != null) title = tObj.optString("content", "");
                JSONObject cmWrap = lmv.optJSONObject("metadata");
                if (cmWrap != null) {
                    JSONObject cmv = cmWrap.optJSONObject("contentMetadataViewModel");
                    if (cmv != null) {
                        JSONArray rows = cmv.optJSONArray("metadataRows");
                        if (rows != null) {
                            if (rows.length() > 0) {
                                JSONObject r0 = rows.optJSONObject(0);
                                JSONArray p0 = r0 != null ? r0.optJSONArray("metadataParts") : null;
                                if (p0 != null && p0.length() > 0) {
                                    JSONObject pt = p0.optJSONObject(0);
                                    JSONObject tx = pt != null ? pt.optJSONObject("text") : null;
                                    if (tx != null) author = tx.optString("content", "");
                                }
                            }
                            if (rows.length() > 1) {
                                JSONObject r1 = rows.optJSONObject(1);
                                JSONArray p1 = r1 != null ? r1.optJSONArray("metadataParts") : null;
                                if (p1 != null) {
                                    StringBuilder vsb = new StringBuilder();
                                    for (int i = 0; i < p1.length(); i++) {
                                        JSONObject pt = p1.optJSONObject(i);
                                        JSONObject tx = pt != null ? pt.optJSONObject("text") : null;
                                        String vPart = tx != null ? tx.optString("content", "").trim() : "";
                                        if (!vPart.isEmpty()) {
                                            if (vsb.length() > 0) vsb.append(" \u2022 ");
                                            vsb.append(vPart);
                                        }
                                    }
                                    views = vsb.toString();
                                }
                            }
                        }
                    }
                }
                JSONObject imgWrap = lmv.optJSONObject("image");
                if (imgWrap != null) {
                    JSONObject dav = imgWrap.optJSONObject("decoratedAvatarViewModel");
                    JSONObject av1 = dav != null ? dav.optJSONObject("avatar") : null;
                    JSONObject avm = av1 != null ? av1.optJSONObject("avatarViewModel") : null;
                    JSONObject avImg = avm != null ? avm.optJSONObject("image") : null;
                    if (avImg != null) {
                        avatar = pickFirstThumbUrl(avImg.optJSONArray("sources"));
                    }
                }
            }
        }
        if (title.isEmpty()) return null;

        String thumb = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
        String duration = "";
        boolean isLive = false;
        JSONObject ci = lm.optJSONObject("contentImage");
        if (ci != null) {
            JSONObject tvm = ci.optJSONObject("thumbnailViewModel");
            if (tvm != null) {
                JSONObject img = tvm.optJSONObject("image");
                if (img != null) {
                    String foundThumb = pickFirstThumbUrl(img.optJSONArray("sources"));
                    if (!foundThumb.isEmpty()) thumb = foundThumb;
                }
                JSONArray overlays = tvm.optJSONArray("overlays");
                if (overlays != null) {
                    for (int i = 0; i < overlays.length(); i++) {
                        JSONObject ov = overlays.optJSONObject(i);
                        JSONObject bot = ov != null ? ov.optJSONObject("thumbnailBottomOverlayViewModel") : null;
                        JSONArray badges = bot != null ? bot.optJSONArray("badges") : null;
                        if (badges != null) {
                            for (int j = 0; j < badges.length(); j++) {
                                JSONObject b = badges.optJSONObject(j);
                                JSONObject tb = b != null ? b.optJSONObject("thumbnailBadgeViewModel") : null;
                                if (tb != null) {
                                    String bt = tb.optString("text", "").trim();
                                    String bs = tb.optString("badgeStyle", "");
                                    if (bs.contains("LIVE") || "LIVE".equalsIgnoreCase(bt)) {
                                        isLive = true;
                                    } else if (duration.isEmpty() && !bt.isEmpty()) {
                                        duration = bt;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return new VideoItem(videoId, title, author, thumb, isLive ? "LIVE" : duration, views, isLive, false, avatar, "");
    }
    private VideoItem parseVideoRenderer(JSONObject vr, boolean forceShort) {
        if (vr == null) return null;
        String videoId = vr.optString("videoId", "");
        if (videoId.isEmpty()) return null;

        String title = readText(vr.optJSONObject("title"));
        String author = readText(vr.optJSONObject("ownerText"));
        if (author.isEmpty()) author = readText(vr.optJSONObject("shortBylineText"));
        String duration = readText(vr.optJSONObject("lengthText"));
        String views = readText(vr.optJSONObject("shortViewCountText"));
        if (views.isEmpty()) views = readText(vr.optJSONObject("viewCountText"));
        String thumb = readThumbnail(vr.optJSONObject("thumbnail"), videoId);

        boolean isLive = hasLiveBadge(vr)
                || (duration.isEmpty() && (views.toLowerCase().contains("watching")
                || views.toLowerCase().contains("menonton")));
        boolean isShort = forceShort || isShortEndpoint(vr.optJSONObject("navigationEndpoint"));

        return new VideoItem(videoId, title, author, thumb, isLive ? "LIVE" : duration, views, isLive, isShort, extractChannelAvatar(vr), extractChannelId(vr));
    }

    private VideoItem parseReelItemRenderer(JSONObject rr) {
        if (rr == null) return null;
        String videoId = rr.optString("videoId", "");
        if (videoId.isEmpty()) return null;
        String title = readText(rr.optJSONObject("headline"));
        String views = readText(rr.optJSONObject("viewCountText"));
        String thumb = readThumbnail(rr.optJSONObject("thumbnail"), videoId);
        return new VideoItem(videoId, title, "Shorts", thumb, "SHORT", views, false, true, extractChannelAvatar(rr), extractChannelId(rr));
    }

    private VideoItem parseShortsLockup(JSONObject sl) {
        if (sl == null) return null;
        String videoId = "";
        JSONObject onTap = sl.optJSONObject("onTap");
        if (onTap != null) {
            JSONObject cmd = onTap.optJSONObject("innertubeCommand");
            if (cmd != null) {
                JSONObject rwe = cmd.optJSONObject("reelWatchEndpoint");
                if (rwe != null) {
                    videoId = rwe.optString("videoId", "");
                }
            }
        }
        if (videoId.isEmpty()) return null;

        String title = "";
        String views = "";
        JSONObject meta = sl.optJSONObject("overlayMetadata");
        if (meta != null) {
            JSONObject primary = meta.optJSONObject("primaryText");
            if (primary != null) title = primary.optString("content", "");
            JSONObject secondary = meta.optJSONObject("secondaryText");
            if (secondary != null) views = secondary.optString("content", "");
        }

        String thumb = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
        return new VideoItem(videoId, title, "Shorts", thumb, "SHORT", views, false, true, extractChannelAvatar(sl), extractChannelId(sl));
    }

    private boolean isShortEndpoint(JSONObject nav) {
        if (nav == null) return false;
        if (nav.optJSONObject("reelWatchEndpoint") != null) return true;
        JSONObject meta = nav.optJSONObject("commandMetadata");
        if (meta != null) {
            JSONObject web = meta.optJSONObject("webCommandMetadata");
            if (web != null && web.optString("url", "").contains("/shorts/")) {
                return true;
            }
        }
        return false;
    }

    private boolean hasLiveBadge(JSONObject vr) {
        JSONArray overlays = vr.optJSONArray("thumbnailOverlays");
        if (overlays != null) {
            for (int i = 0; i < overlays.length(); i++) {
                JSONObject o = overlays.optJSONObject(i);
                if (o == null) continue;
                JSONObject ts = o.optJSONObject("thumbnailOverlayTimeStatusRenderer");
                if (ts != null && "LIVE".equalsIgnoreCase(ts.optString("style", ""))) {
                    return true;
                }
            }
        }
        JSONArray badges = vr.optJSONArray("badges");
        if (badges != null) {
            for (int i = 0; i < badges.length(); i++) {
                JSONObject b = badges.optJSONObject(i);
                if (b == null) continue;
                JSONObject mr = b.optJSONObject("metadataBadgeRenderer");
                if (mr != null && "BADGE_STYLE_TYPE_LIVE_NOW".equalsIgnoreCase(mr.optString("style", ""))) {
                    return true;
                }
            }
        }
        return false;
    }

    private String readText(JSONObject textObj) {
        if (textObj == null) return "";
        String simple = textObj.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        return sb.toString();
    }

    private String readThumbnail(JSONObject thumbObj, String videoId) {
        if (thumbObj != null) {
            JSONArray arr = thumbObj.optJSONArray("thumbnails");
            if (arr != null && arr.length() > 0) {
                int pick = Math.min(arr.length() - 1, 1);
                JSONObject t = arr.optJSONObject(pick);
                if (t != null) {
                    String url = t.optString("url", "");
                    if (!url.isEmpty()) {
                        return url.startsWith("//") ? "https:" + url : url;
                    }
                }
            }
        }
        return "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }

    private static String normalizeThumbUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.startsWith("//")) return "https:" + u;
        return u;
    }

    private static String pickFirstThumbUrl(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null) {
                String u = normalizeThumbUrl(obj.optString("url", ""));
                if (!u.isEmpty()) return u;
            }
        }
        return "";
    }

    private static String extractChannelAvatar(JSONObject renderer) {
        if (renderer == null) return "";
        JSONObject supported = renderer.optJSONObject("channelThumbnailSupportedRenderers");
        if (supported != null) {
            JSONObject withLink = supported.optJSONObject("channelThumbnailWithLinkRenderer");
            if (withLink != null) {
                JSONObject th = withLink.optJSONObject("thumbnail");
                if (th != null) {
                    String u = pickFirstThumbUrl(th.optJSONArray("thumbnails"));
                    if (!u.isEmpty()) return u;
                }
            }
        }
        JSONObject chThumb = renderer.optJSONObject("channelThumbnail");
        if (chThumb != null) {
            String u = pickFirstThumbUrl(chThumb.optJSONArray("thumbnails"));
            if (!u.isEmpty()) return u;
        }
        JSONObject avatar = renderer.optJSONObject("avatar");
        JSONObject dec = avatar != null
                ? avatar.optJSONObject("decoratedAvatarViewModel")
                : renderer.optJSONObject("decoratedAvatarViewModel");
        if (dec != null) {
            JSONObject av = dec.optJSONObject("avatar");
            if (av != null) {
                JSONObject avm = av.optJSONObject("avatarViewModel");
                if (avm != null) {
                    JSONObject img = avm.optJSONObject("image");
                    if (img != null) {
                        String u = pickFirstThumbUrl(img.optJSONArray("sources"));
                        if (!u.isEmpty()) return u;
                    }
                }
            }
        }
        return "";
    }

    private static String extractBrowseIdFromRuns(JSONObject obj) {
        if (obj == null) return "";
        JSONArray runs = obj.optJSONArray("runs");
        if (runs != null) {
            for (int i = 0; i < runs.length(); i++) {
                JSONObject r = runs.optJSONObject(i);
                if (r == null) continue;
                JSONObject nav = r.optJSONObject("navigationEndpoint");
                if (nav != null) {
                    JSONObject be = nav.optJSONObject("browseEndpoint");
                    if (be != null) {
                        String bid = be.optString("browseId", "");
                        if (bid.startsWith("UC")) return bid;
                    }
                }
            }
        }
        return "";
    }

    private static String extractChannelId(JSONObject renderer) {
        if (renderer == null) return "";
        JSONObject supported = renderer.optJSONObject("channelThumbnailSupportedRenderers");
        if (supported != null) {
            JSONObject withLink = supported.optJSONObject("channelThumbnailWithLinkRenderer");
            if (withLink != null) {
                JSONObject nav = withLink.optJSONObject("navigationEndpoint");
                if (nav != null) {
                    JSONObject be = nav.optJSONObject("browseEndpoint");
                    if (be != null) {
                        String bid = be.optString("browseId", "");
                        if (bid.startsWith("UC")) return bid;
                    }
                }
            }
        }
        String bid = extractBrowseIdFromRuns(renderer.optJSONObject("ownerText"));
        if (!bid.isEmpty()) return bid;
        bid = extractBrowseIdFromRuns(renderer.optJSONObject("longBylineText"));
        if (!bid.isEmpty()) return bid;
        bid = extractBrowseIdFromRuns(renderer.optJSONObject("shortBylineText"));
        if (!bid.isEmpty()) return bid;
        JSONObject nav = renderer.optJSONObject("navigationEndpoint");
        if (nav != null) {
            JSONObject rwe = nav.optJSONObject("reelWatchEndpoint");
            if (rwe != null) {
                String ch = rwe.optString("channelId", "");
                if (ch.startsWith("UC")) return ch;
            }
        }
        return "";
    }
}