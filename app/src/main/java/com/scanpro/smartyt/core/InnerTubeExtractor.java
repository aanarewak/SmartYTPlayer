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

    private static final String DEFAULT_WEB_VER = "2.20250115.00.00";
    private static final String DEFAULT_ANDROID_VR_VER = "1.61.48";
    private static final String DEFAULT_IOS_VER = "19.45.4";
    private static final String DEFAULT_ANDROID_VER = "19.44.38";

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern URL_ID_PATTERN = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?.*v=|shorts/|live/|embed/)|youtu\\.be/)([A-Za-z0-9_-]{11})");

    private final OkHttpClient client;
    private final ModuleUpdater updater;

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
        JSONObject cfg = updater.getModuleConfig();
        return cfg != null ? cfg : new JSONObject();
    }

    private String getLang() {
        return getConfig().optString("innertube_lang", "id");
    }

    private String getRegion() {
        return getConfig().optString("innertube_region", "ID");
    }

    public List<VideoItem> fetchHomeFeed() throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext());
        body.put("browseId", "FEwhat_to_watch");
        JSONObject res = postJson(BASE_URL + "/browse?prettyPrint=false", body, WEB_UA, null);
        List<VideoItem> items = parseVideoList(res, false);
        if (items.isEmpty()) {
            return search("musik indonesia terbaru", false, false);
        }
        return items;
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
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext());
        String finalQuery = query != null ? query.trim() : "";
        body.put("query", finalQuery);
        if (liveOnly) {
            // Filter pencarian YouTube: Live
            body.put("params", "EgJAAQ%3D%3D");
        }
        JSONObject res = postJson(BASE_URL + "/search?prettyPrint=false", body, WEB_UA, null);
        List<VideoItem> parsed = parseVideoList(res, shortsOnly);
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

    public ResolvedStream resolveStream(String videoIdOrUrl, boolean isShortHint) throws Exception {
        String videoId = extractVideoId(videoIdOrUrl);
        if (videoId.isEmpty()) {
            throw new IllegalArgumentException("ID atau URL YouTube tidak valid");
        }

        // 1. Coba modul dinamis .dex jika sudah diunduh ModuleUpdater
        ResolvedStream dynamicResult = tryDynamicDexModule(videoId, isShortHint);
        if (dynamicResult != null && dynamicResult.isValid()) {
            return dynamicResult;
        }

        JSONObject cfg = getConfig();
        String lastError = "Stream tidak ditemukan";

        // 2. Coba beberapa klien InnerTube (urutan bisa diubah lewat config_json)
        String[] clients = {"ANDROID_VR", "IOS", "ANDROID"};
        JSONArray cfgClients = cfg.optJSONArray("client_order");
        if (cfgClients != null && cfgClients.length() > 0) {
            clients = new String[cfgClients.length()];
            for (int i = 0; i < cfgClients.length(); i++) {
                clients[i] = cfgClients.optString(i, "ANDROID_VR");
            }
        }

        for (String clientName : clients) {
            try {
                ResolvedStream stream = resolveWithInnerTubeClient(clientName, videoId, isShortHint, cfg);
                if (stream != null && stream.isValid()) {
                    return stream;
                }
            } catch (Exception e) {
                lastError = clientName + ": " + e.getMessage();
                Log.w(TAG, "Client gagal -> " + lastError);
            }
        }

        // 3. Fallback API eksternal jika dikonfigurasi di config_json (mis. yt-dlp wrapper pribadi)
        String fallbackApi = cfg.optString("fallback_api_url", "");
        if (!fallbackApi.isEmpty()) {
            ResolvedStream fb = resolveWithFallbackApi(fallbackApi, videoId, isShortHint);
            if (fb != null && fb.isValid()) {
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
                                                      boolean isShortHint, JSONObject cfg) throws Exception {
        JSONObject clientObj = new JSONObject();
        String userAgent;
        String clientIdHeader;

        if ("IOS".equalsIgnoreCase(clientName)) {
            String ver = cfg.optString("ios_version", DEFAULT_IOS_VER);
            clientObj.put("clientName", "IOS");
            clientObj.put("clientVersion", ver);
            clientObj.put("deviceMake", "Apple");
            clientObj.put("deviceModel", "iPhone16,2");
            clientObj.put("osName", "iPhone");
            clientObj.put("osVersion", "18.1.0.22B83");
            userAgent = "com.google.ios.youtube/" + ver + " (iPhone16,2; U; CPU iOS 18_1 like Mac OS X;)";
            clientIdHeader = "5";
        } else if ("ANDROID".equalsIgnoreCase(clientName)) {
            String ver = cfg.optString("android_version", DEFAULT_ANDROID_VER);
            clientObj.put("clientName", "ANDROID");
            clientObj.put("clientVersion", ver);
            clientObj.put("androidSdkVersion", 34);
            clientObj.put("osName", "Android");
            clientObj.put("osVersion", "14");
            userAgent = "com.google.android.youtube/" + ver + " (Linux; U; Android 14) gzip";
            clientIdHeader = "3";
        } else {
            String ver = cfg.optString("android_vr_version", DEFAULT_ANDROID_VR_VER);
            clientObj.put("clientName", "ANDROID_VR");
            clientObj.put("clientVersion", ver);
            clientObj.put("androidSdkVersion", 32);
            clientObj.put("deviceMake", "Oculus");
            clientObj.put("deviceModel", "Quest 3");
            clientObj.put("osName", "Android");
            clientObj.put("osVersion", "12L");
            userAgent = "com.google.android.apps.youtube.vr.oculus/" + ver + " (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
            clientIdHeader = "28";
        }

        clientObj.put("hl", getLang());
        clientObj.put("gl", getRegion());

        JSONObject contextObj = new JSONObject();
        contextObj.put("client", clientObj);

        JSONObject body = new JSONObject();
        body.put("context", contextObj);
        body.put("videoId", videoId);
        body.put("contentCheckOk", true);
        body.put("racyCheckOk", true);

        JSONObject json = postJson(BASE_URL + "/player?prettyPrint=false", body, userAgent, clientIdHeader);
        return parsePlayerResponse(json, videoId, isShortHint, clientName);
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

        // 1. Muxed format (video + audio jadi satu file, sangat aman untuk fallback STB/Android 4.x)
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
                    if (h > 1080) continue; // Jaga tetap ringan di HP/STB lama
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

        // Pemilihan stream terbaik
        if (isLive && !hlsUrl.isEmpty()) {
            return new ResolvedStream(videoId, title, author, hlsUrl, "", bestMuxedUrl, true, false, source + "_HLS");
        }
        if (!hlsUrl.isEmpty()) {
            // HLS adaptif memungkinkan pemilihan kualitas otomatis/manual mulus di ExoPlayer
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

    private JSONObject buildWebContext() throws Exception {
        JSONObject clientObj = new JSONObject();
        clientObj.put("clientName", "WEB");
        clientObj.put("clientVersion", getConfig().optString("web_version", DEFAULT_WEB_VER));
        clientObj.put("hl", getLang());
        clientObj.put("gl", getRegion());

        JSONObject contextObj = new JSONObject();
        contextObj.put("client", clientObj);
        return contextObj;
    }

    private JSONObject postJson(String url, JSONObject body, String userAgent, String clientIdHeader) throws Exception {
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .header("Accept-Language", getLang() + "-" + getRegion() + "," + getLang() + ";q=0.9");
        if (clientIdHeader != null && !clientIdHeader.isEmpty()) {
            rb.header("X-YouTube-Client-Name", clientIdHeader);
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
        List<VideoItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        collectVideos(root, out, seen, forceShort, 0);
        return out;
    }

    private void collectVideos(Object node, List<VideoItem> out, Set<String> seen, boolean forceShort, int depth) {
        if (node == null || depth > 18 || out.size() >= 40) return;

        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectVideos(arr.opt(i), out, seen, forceShort, depth + 1);
            }
            return;
        }

        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;

        if (obj.has("videoRenderer")) {
            JSONObject vr = obj.optJSONObject("videoRenderer");
            VideoItem item = parseVideoRenderer(vr, forceShort);
            if (item != null && seen.add(item.videoId)) {
                out.add(item);
            }
        }
        if (obj.has("reelItemRenderer")) {
            JSONObject rr = obj.optJSONObject("reelItemRenderer");
            VideoItem item = parseReelItemRenderer(rr);
            if (item != null && seen.add(item.videoId)) {
                out.add(item);
            }
        }
        if (obj.has("shortsLockupViewModel")) {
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
            collectVideos(obj.opt(key), out, seen, forceShort, depth + 1);
        }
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

        return new VideoItem(videoId, title, author, thumb, isLive ? "LIVE" : duration, views, isLive, isShort);
    }

    private VideoItem parseReelItemRenderer(JSONObject rr) {
        if (rr == null) return null;
        String videoId = rr.optString("videoId", "");
        if (videoId.isEmpty()) return null;
        String title = readText(rr.optJSONObject("headline"));
        String views = readText(rr.optJSONObject("viewCountText"));
        String thumb = readThumbnail(rr.optJSONObject("thumbnail"), videoId);
        return new VideoItem(videoId, title, "Shorts", thumb, "SHORT", views, false, true);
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
        return new VideoItem(videoId, title, "Shorts", thumb, "SHORT", views, false, true);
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
                // Ambil resolusi menengah agar hemat RAM di STB/HP lawas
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
}