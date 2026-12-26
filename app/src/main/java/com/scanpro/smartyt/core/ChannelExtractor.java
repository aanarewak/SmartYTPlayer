package com.scanpro.smartyt.core;

import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public class ChannelExtractor {
    private static final String TAG = "ChannelExt";
    private static final String WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VER = "2.20250115.00.00";

    public static final String PARAMS_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA";
    public static final String PARAMS_SHORTS = "EgZzaG9ydHPyBgUKA5oBAA==";
    public static final String PARAMS_LIVE = "EgdzdHJlYW1z8gYECgJ6AA==";

    public static class ChannelPage {
        public String channelId = "";
        public String title = "";
        public String handle = "";
        public String stats = "";
        public String description = "";
        public String avatarUrl = "";
        public String bannerUrl = "";
        public String videosParams = PARAMS_VIDEOS;
        public String shortsParams = PARAMS_SHORTS;
        public String liveParams = PARAMS_LIVE;
        public List<VideoItem> videos = new ArrayList<>();
    }

    public static String resolveChannelId(String channelIdHint, String videoId, String channelName) {
        if (channelIdHint != null && channelIdHint.startsWith("UC")) {
            return channelIdHint;
        }
        if (videoId != null && !videoId.trim().isEmpty()) {
            try {
                JSONObject body = new JSONObject();
                body.put("context", buildWebContext());
                body.put("videoId", videoId.trim());
                JSONObject res = postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", body, "");
                JSONObject vd = res.optJSONObject("videoDetails");
                if (vd != null) {
                    String cid = vd.optString("channelId", "");
                    if (cid.startsWith("UC")) return cid;
                }
            } catch (Exception ignored) {
            }
        }
        if (channelName != null && !channelName.trim().isEmpty()) {
            try {
                JSONObject body = new JSONObject();
                body.put("context", buildWebContext());
                body.put("query", channelName.trim());
                body.put("params", "EgIQAg==");
                JSONObject res = postJson("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", body, "");
                String found = findFirstChannelId(res, 0);
                if (found.startsWith("UC")) return found;
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    public static ChannelPage fetchChannelPage(String channelId, String tabParams, boolean isShortsTab) throws Exception {
        ChannelPage page = new ChannelPage();
        page.channelId = channelId != null ? channelId : "";

        String cleanParams = safeDecode(tabParams);
        JSONObject body = new JSONObject();
        body.put("context", buildWebContext());
        body.put("browseId", page.channelId);
        if (!cleanParams.isEmpty()) {
            body.put("params", cleanParams);
        }

        JSONObject res = postJson("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false", body,
                "https://www.youtube.com/channel/" + page.channelId);

        JSONObject meta = res.optJSONObject("metadata");
        JSONObject cmr = meta != null ? meta.optJSONObject("channelMetadataRenderer") : null;
        if (cmr != null) {
            page.title = cmr.optString("title", "");
            page.description = cmr.optString("description", "");
            String vanity = cmr.optString("vanityChannelUrl", "");
            int atIdx = vanity.indexOf('@');
            if (atIdx >= 0) page.handle = vanity.substring(atIdx);
            page.avatarUrl = pickLastThumb(cmr.optJSONObject("avatar"), "thumbnails");
        }

        JSONObject header = res.optJSONObject("header");
        if (header != null) {
            JSONObject phr = header.optJSONObject("pageHeaderRenderer");
            if (phr != null) {
                if (page.title.isEmpty()) page.title = phr.optString("pageTitle", "");
                JSONObject content = phr.optJSONObject("content");
                JSONObject phvm = content != null ? content.optJSONObject("pageHeaderViewModel") : null;
                if (phvm != null) {
                    JSONObject banner = phvm.optJSONObject("banner");
                    if (banner != null) {
                        JSONObject ibvm = banner.optJSONObject("imageBannerViewModel");
                        if (ibvm != null) {
                            page.bannerUrl = pickLastThumb(ibvm.optJSONObject("image"), "sources");
                        }
                    }
                    if (page.avatarUrl.isEmpty()) {
                        JSONObject img = phvm.optJSONObject("image");
                        JSONObject dec = img != null ? img.optJSONObject("decoratedAvatarViewModel") : null;
                        JSONObject av = dec != null ? dec.optJSONObject("avatar") : null;
                        JSONObject avm = av != null ? av.optJSONObject("avatarViewModel") : null;
                        if (avm != null) {
                            page.avatarUrl = pickLastThumb(avm.optJSONObject("image"), "sources");
                        }
                    }
                    JSONObject md = phvm.optJSONObject("metadata");
                    JSONObject cmdvm = md != null ? md.optJSONObject("contentMetadataViewModel") : null;
                    if (cmdvm != null) {
                        JSONArray rows = cmdvm.optJSONArray("metadataRows");
                        List<String> statsParts = new ArrayList<>();
                        if (rows != null) {
                            for (int i = 0; i < rows.length(); i++) {
                                JSONObject row = rows.optJSONObject(i);
                                JSONArray parts = row != null ? row.optJSONArray("metadataParts") : null;
                                if (parts == null) continue;
                                for (int j = 0; j < parts.length(); j++) {
                                    JSONObject p = parts.optJSONObject(j);
                                    JSONObject t = p != null ? p.optJSONObject("text") : null;
                                    String s = t != null ? t.optString("content", "").trim() : "";
                                    if (!s.isEmpty()) {
                                        if (s.startsWith("@") && page.handle.isEmpty()) {
                                            page.handle = s;
                                        } else if (!s.startsWith("@")) {
                                            statsParts.add(s);
                                        }
                                    }
                                }
                            }
                        }
                        page.stats = joinStrings(statsParts, " • ");
                    }
                }
            }
            JSONObject c4 = header.optJSONObject("c4TabbedHeaderRenderer");
            if (c4 != null) {
                if (page.title.isEmpty()) page.title = c4.optString("title", "");
                if (page.avatarUrl.isEmpty()) page.avatarUrl = pickLastThumb(c4.optJSONObject("avatar"), "thumbnails");
                if (page.bannerUrl.isEmpty()) page.bannerUrl = pickLastThumb(c4.optJSONObject("banner"), "thumbnails");
                if (page.handle.isEmpty()) page.handle = readText(c4.optJSONObject("channelHandleText"));
                List<String> sp = new ArrayList<>();
                String sub = readText(c4.optJSONObject("subscriberCountText"));
                String vc = readText(c4.optJSONObject("videosCountText"));
                if (!sub.isEmpty()) sp.add(sub);
                if (!vc.isEmpty()) sp.add(vc);
                if (page.stats.isEmpty()) page.stats = joinStrings(sp, " • ");
            }
        }

        JSONObject contents = res.optJSONObject("contents");
        JSONObject twoCol = contents != null ? contents.optJSONObject("twoColumnBrowseResultsRenderer") : null;
        JSONArray tabs = twoCol != null ? twoCol.optJSONArray("tabs") : null;
        if (tabs != null) {
            for (int i = 0; i < tabs.length(); i++) {
                JSONObject tb = tabs.optJSONObject(i);
                JSONObject tr = tb != null ? tb.optJSONObject("tabRenderer") : null;
                if (tr == null) continue;
                String tTitle = tr.optString("title", "").toLowerCase(Locale.US);
                JSONObject ep = tr.optJSONObject("endpoint");
                JSONObject be = ep != null ? ep.optJSONObject("browseEndpoint") : null;
                String pr = be != null ? safeDecode(be.optString("params", "")) : "";
                if (pr.isEmpty()) continue;
                if (tTitle.contains("video")) page.videosParams = pr;
                else if (tTitle.contains("short")) page.shortsParams = pr;
                else if (tTitle.contains("live") || tTitle.contains("stream")) page.liveParams = pr;
            }
        }

        Set<String> seen = new HashSet<>();
        collectVideos(res, page, isShortsTab, seen, 0);
        Log.i(TAG, "fetch ch=" + page.channelId + " params=" + cleanParams + " shorts=" + isShortsTab + " count=" + page.videos.size());
        return page;
    }

    private static void collectVideos(Object node, ChannelPage page, boolean isShortsTab, Set<String> seen, int depth) {
        if (node == null || depth > 28 || page.videos.size() >= 60) return;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("videoRenderer")) {
                VideoItem vi = parseVideo(obj.optJSONObject("videoRenderer"), page, isShortsTab);
                if (vi != null && seen.add(vi.videoId)) page.videos.add(vi);
                return;
            }
            if (obj.has("gridVideoRenderer")) {
                VideoItem vi = parseVideo(obj.optJSONObject("gridVideoRenderer"), page, isShortsTab);
                if (vi != null && seen.add(vi.videoId)) page.videos.add(vi);
                return;
            }
            if (obj.has("lockupViewModel")) {
                VideoItem vi = parseLockupViewModel(obj.optJSONObject("lockupViewModel"), page, isShortsTab);
                if (vi != null && seen.add(vi.videoId)) page.videos.add(vi);
                return;
            }
            if (obj.has("shortsLockupViewModel")) {
                VideoItem vi = parseShortsLockup(obj.optJSONObject("shortsLockupViewModel"), page);
                if (vi != null && seen.add(vi.videoId)) page.videos.add(vi);
                return;
            }
            if (obj.has("reelItemRenderer")) {
                VideoItem vi = parseReel(obj.optJSONObject("reelItemRenderer"), page);
                if (vi != null && seen.add(vi.videoId)) page.videos.add(vi);
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String k = names.optString(i);
                    if ("header".equals(k) || "metadata".equals(k) || "responseContext".equals(k) || "topbar".equals(k)) continue;
                    collectVideos(obj.opt(k), page, isShortsTab, seen, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectVideos(arr.opt(i), page, isShortsTab, seen, depth + 1);
            }
        }
    }

    private static VideoItem parseLockupViewModel(JSONObject lvm, ChannelPage page, boolean isShortsTab) {
        if (lvm == null) return null;
        String cType = lvm.optString("contentType", "").toUpperCase(Locale.US);
        if (cType.contains("PLAYLIST") || cType.contains("PODCAST") || cType.contains("CHANNEL")) {
            return null;
        }

        String vid = "";
        boolean isShort = isShortsTab;
        JSONObject rc = lvm.optJSONObject("rendererContext");
        JSONObject cc = rc != null ? rc.optJSONObject("commandContext") : null;
        JSONObject onTap = cc != null ? cc.optJSONObject("onTap") : null;
        JSONObject ic = onTap != null ? onTap.optJSONObject("innertubeCommand") : null;
        if (ic != null) {
            JSONObject we = ic.optJSONObject("watchEndpoint");
            if (we != null) vid = we.optString("videoId", "");
            if (vid.isEmpty()) {
                JSONObject rwe = ic.optJSONObject("reelWatchEndpoint");
                if (rwe != null) {
                    vid = rwe.optString("videoId", "");
                    isShort = true;
                }
            }
        }
        if (vid.isEmpty()) {
            String cid = lvm.optString("contentId", "").trim();
            if (cid.matches("^[A-Za-z0-9_-]{11}$")) vid = cid;
        }
        if (vid.isEmpty()) return null;

        String title = "";
        String views = "";
        JSONObject md = lvm.optJSONObject("metadata");
        JSONObject lmvm = md != null ? md.optJSONObject("lockupMetadataViewModel") : null;
        if (lmvm != null) {
            JSONObject tObj = lmvm.optJSONObject("title");
            if (tObj != null) title = tObj.optString("content", "");
            JSONObject innerMd = lmvm.optJSONObject("metadata");
            JSONObject cmdvm = innerMd != null ? innerMd.optJSONObject("contentMetadataViewModel") : null;
            if (cmdvm != null) {
                JSONArray rows = cmdvm.optJSONArray("metadataRows");
                List<String> partsList = new ArrayList<>();
                if (rows != null) {
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.optJSONObject(i);
                        JSONArray mps = row != null ? row.optJSONArray("metadataParts") : null;
                        if (mps == null) continue;
                        for (int j = 0; j < mps.length(); j++) {
                            JSONObject mp = mps.optJSONObject(j);
                            JSONObject t = mp != null ? mp.optJSONObject("text") : null;
                            String txt = t != null ? t.optString("content", "").trim() : "";
                            if (!txt.isEmpty()) partsList.add(txt);
                        }
                    }
                }
                views = joinStrings(partsList, " • ");
            }
        }
        if (title.isEmpty() && rc != null) {
            JSONObject ac = rc.optJSONObject("accessibilityContext");
            if (ac != null) title = ac.optString("label", "");
        }

        String thumb = "";
        String badgeText = "";
        boolean isLive = false;
        JSONObject ci = lvm.optJSONObject("contentImage");
        JSONObject tvm = ci != null ? ci.optJSONObject("thumbnailViewModel") : null;
        if (tvm != null) {
            thumb = pickLastThumb(tvm.optJSONObject("image"), "sources");
            String[] badgeInfo = new String[]{"", ""};
            findThumbnailBadge(tvm.optJSONArray("overlays"), badgeInfo, 0);
            badgeText = badgeInfo[0];
            String badgeStyle = badgeInfo[1].toUpperCase(Locale.US);
            if (badgeStyle.contains("LIVE") || badgeText.toUpperCase(Locale.US).contains("LIVE")) {
                isLive = true;
            }
        }
        if (thumb.isEmpty()) thumb = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";

        if (!isLive) {
            String lv = views.toLowerCase(Locale.US);
            if (lv.contains("menonton") || lv.contains("watching")) isLive = true;
        }
        String dur = isLive ? "LIVE" : (isShort && badgeText.isEmpty() ? "SHORT" : badgeText);
        return new VideoItem(vid, title, page.title, thumb, dur, views, isLive, isShort, page.avatarUrl, page.channelId);
    }

    private static void findThumbnailBadge(Object node, String[] out, int depth) {
        if (node == null || depth > 10 || !out[0].isEmpty()) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has("thumbnailBadgeViewModel")) {
                JSONObject b = o.optJSONObject("thumbnailBadgeViewModel");
                if (b != null) {
                    String txt = b.optString("text", "").trim();
                    String st = b.optString("badgeStyle", "");
                    if (!txt.isEmpty()) {
                        out[0] = txt;
                        out[1] = st;
                        return;
                    }
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    findThumbnailBadge(o.opt(names.optString(i)), out, depth + 1);
                    if (!out[0].isEmpty()) return;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                findThumbnailBadge(arr.opt(i), out, depth + 1);
                if (!out[0].isEmpty()) return;
            }
        }
    }

    private static VideoItem parseVideo(JSONObject vr, ChannelPage page, boolean isShortsTab) {
        if (vr == null) return null;
        String vid = vr.optString("videoId", "");
        if (vid.isEmpty()) return null;
        String title = readText(vr.optJSONObject("title"));
        String dur = readText(vr.optJSONObject("lengthText"));
        String views = readText(vr.optJSONObject("viewCountText"));
        if (views.isEmpty()) views = readText(vr.optJSONObject("shortViewCountText"));
        String thumb = pickLastThumb(vr.optJSONObject("thumbnail"), "thumbnails");
        if (thumb.isEmpty()) thumb = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";

        boolean isLive = false;
        JSONArray badges = vr.optJSONArray("badges");
        if (badges != null) {
            for (int i = 0; i < badges.length(); i++) {
                JSONObject b = badges.optJSONObject(i);
                JSONObject mbr = b != null ? b.optJSONObject("metadataBadgeRenderer") : null;
                if (mbr != null) {
                    String lbl = mbr.optString("label", "").toUpperCase(Locale.US);
                    String style = mbr.optString("style", "").toUpperCase(Locale.US);
                    if (lbl.contains("LIVE") || style.contains("LIVE")) isLive = true;
                }
            }
        }
        if (!isLive && dur.isEmpty()) {
            String lv = views.toLowerCase(Locale.US);
            if (lv.contains("menonton") || lv.contains("watching")) isLive = true;
        }
        return new VideoItem(vid, title, page.title, thumb, isLive ? "LIVE" : dur, views, isLive, isShortsTab, page.avatarUrl, page.channelId);
    }

    private static VideoItem parseShortsLockup(JSONObject sl, ChannelPage page) {
        if (sl == null) return null;
        String vid = "";
        JSONObject onTap = sl.optJSONObject("onTap");
        if (onTap != null) {
            JSONObject ic = onTap.optJSONObject("innertubeCommand");
            JSONObject rwe = ic != null ? ic.optJSONObject("reelWatchEndpoint") : null;
            if (rwe != null) vid = rwe.optString("videoId", "");
        }
        if (vid.isEmpty()) {
            String eid = sl.optString("entityId", "");
            if (eid.startsWith("shorts-shelf-item-")) vid = eid.substring("shorts-shelf-item-".length());
        }
        if (vid.isEmpty()) return null;

        String title = "";
        String views = "";
        JSONObject om = sl.optJSONObject("overlayMetadata");
        if (om != null) {
            JSONObject pt = om.optJSONObject("primaryText");
            JSONObject st = om.optJSONObject("secondaryText");
            if (pt != null) title = pt.optString("content", "");
            if (st != null) views = st.optString("content", "");
        }
        String thumb = pickLastThumb(sl.optJSONObject("thumbnail"), "sources");
        if (thumb.isEmpty()) thumb = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
        return new VideoItem(vid, title, page.title, thumb, "SHORT", views, false, true, page.avatarUrl, page.channelId);
    }

    private static VideoItem parseReel(JSONObject rr, ChannelPage page) {
        if (rr == null) return null;
        String vid = rr.optString("videoId", "");
        if (vid.isEmpty()) return null;
        String title = readText(rr.optJSONObject("headline"));
        String views = readText(rr.optJSONObject("viewCountText"));
        String thumb = pickLastThumb(rr.optJSONObject("thumbnail"), "thumbnails");
        if (thumb.isEmpty()) thumb = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
        return new VideoItem(vid, title, page.title, thumb, "SHORT", views, false, true, page.avatarUrl, page.channelId);
    }

    private static String findFirstChannelId(Object node, int depth) {
        if (node == null || depth > 14) return "";
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("channelRenderer")) {
                JSONObject cr = obj.optJSONObject("channelRenderer");
                if (cr != null) {
                    String cid = cr.optString("channelId", "");
                    if (cid.startsWith("UC")) return cid;
                }
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findFirstChannelId(obj.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                String found = findFirstChannelId(arr.opt(i), depth + 1);
                if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    private static String safeDecode(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.isEmpty()) return "";
        try {
            return URLDecoder.decode(t, "UTF-8");
        } catch (Exception ignored) {
            return t;
        }
    }

    private static String pickLastThumb(JSONObject container, String arrKey) {
        if (container == null) return "";
        JSONArray arr = container.optJSONArray(arrKey);
        if (arr == null || arr.length() == 0) return "";
        for (int i = arr.length() - 1; i >= 0; i--) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) {
                String u = o.optString("url", "").trim();
                if (!u.isEmpty()) {
                    return u.startsWith("//") ? ("https:" + u) : u;
                }
            }
        }
        return "";
    }

    private static String readText(JSONObject obj) {
        if (obj == null) return "";
        String simple = obj.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = obj.optJSONArray("runs");
        if (runs != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                JSONObject r = runs.optJSONObject(i);
                if (r != null) sb.append(r.optString("text", ""));
            }
            return sb.toString();
        }
        return "";
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (s == null || s.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(s.trim());
        }
        return sb.toString();
    }

    private static JSONObject buildWebContext() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_VER);
        client.put("hl", "id");
        client.put("gl", "ID");
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        return ctx;
    }

    private static JSONObject postJson(String urlStr, JSONObject payload, String referer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", WEB_UA);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Origin", "https://www.youtube.com");
        conn.setRequestProperty("X-YouTube-Client-Name", "1");
        conn.setRequestProperty("X-YouTube-Client-Version", WEB_VER);
        if (referer != null && !referer.isEmpty()) {
            conn.setRequestProperty("Referer", referer);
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