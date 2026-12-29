package com.scanpro.smartyt.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class FeedCache {
    private static volatile List<VideoItem> currentItems = Collections.emptyList();
    private static final int MAX_RELATED_CACHE = 25;
    private static final Map<String, List<VideoItem>> relatedCache =
            new LinkedHashMap<String, List<VideoItem>>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<VideoItem>> eldest) {
                    return size() > MAX_RELATED_CACHE;
                }
            };

    private FeedCache() {}

    public static void setItems(List<VideoItem> items) {
        if (items == null || items.isEmpty()) {
            currentItems = Collections.emptyList();
            return;
        }
        currentItems = Collections.unmodifiableList(new ArrayList<>(items));
    }

    public static synchronized void setRelatedFor(String videoId, List<VideoItem> items) {
        if (videoId == null || videoId.trim().isEmpty()) return;
        String key = videoId.trim();
        if (items == null || items.isEmpty()) {
            relatedCache.remove(key);
            return;
        }
        relatedCache.put(key, Collections.unmodifiableList(new ArrayList<>(items)));
    }

    public static synchronized List<VideoItem> getRelatedFor(String videoId, int maxCount) {
        List<VideoItem> out = new ArrayList<>();
        if (videoId == null || videoId.trim().isEmpty() || maxCount <= 0) return out;
        String key = videoId.trim();
        List<VideoItem> src = relatedCache.get(key);
        if (src == null || src.isEmpty()) return out;
        for (VideoItem item : src) {
            if (item == null || item.videoId.equals(key)) continue;
            out.add(item);
            if (out.size() >= maxCount) break;
        }
        return out;
    }

    public static List<VideoItem> getRelated(String excludeVideoId, int maxCount) {
        List<VideoItem> src = currentItems;
        List<VideoItem> out = new ArrayList<>();
        for (VideoItem item : src) {
            if (item == null || item.videoId.equals(excludeVideoId)) continue;
            out.add(item);
            if (out.size() >= maxCount) break;
        }
        return out;
    }

    public static VideoItem getNext(String currentVideoId) {
        List<VideoItem> src = currentItems;
        if (src.isEmpty()) return null;
        for (int i = 0; i < src.size(); i++) {
            VideoItem it = src.get(i);
            if (it != null && it.videoId.equals(currentVideoId)) {
                if (i + 1 < src.size()) return src.get(i + 1);
                return null;
            }
        }
        return src.get(0);
    }

    public static List<VideoItem> filterVideosOnly(List<VideoItem> src) {
        List<VideoItem> out = new ArrayList<>();
        if (src == null) return out;
        for (VideoItem it : src) {
            if (it == null || it.videoId == null || it.videoId.isEmpty()) continue;
            if (isLikelyShort(it)) continue;
            out.add(it);
        }
        return out;
    }

    public static List<VideoItem> filterShortsOnly(List<VideoItem> src) {
        List<VideoItem> out = new ArrayList<>();
        if (src == null || src.isEmpty()) return out;
        for (VideoItem it : src) {
            if (it == null || it.videoId == null || it.videoId.isEmpty()) continue;
            if (it.isLive) continue;
            int sec = parseDurationSeconds(it.durationText);
            if (sec > 65) continue;
            out.add(it);
        }
        return out.isEmpty() ? new ArrayList<>(src) : out;
    }

    public static boolean isLikelyShort(VideoItem item) {
        if (item == null) return true;
        if (item.isShort) return true;
        if (item.thumbnailUrl != null && item.thumbnailUrl.contains("/shorts/")) return true;
        String title = item.title != null ? item.title.toLowerCase(Locale.US) : "";
        if (title.matches(".*(^|\\s)#shorts?(\\b|$).*")) return true;
        if (!item.isLive) {
            int sec = parseDurationSeconds(item.durationText);
            if (sec > 0 && sec <= 62) return true;
        }
        return false;
    }

    public static int parseDurationSeconds(String dur) {
        if (dur == null) return -1;
        String s = dur.trim();
        if (s.isEmpty()) return -1;
        String[] parts = s.split(":");
        if (parts.length < 1 || parts.length > 3) return -1;
        int total = 0;
        for (String p : parts) {
            if (p.isEmpty() || !p.matches("^\\d+$")) return -1;
            total = total * 60 + Integer.parseInt(p);
        }
        return total;
    }
}