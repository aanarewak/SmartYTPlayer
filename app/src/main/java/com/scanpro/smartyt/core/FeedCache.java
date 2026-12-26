package com.scanpro.smartyt.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class FeedCache {
    private static volatile List<VideoItem> currentItems = Collections.emptyList();

    private FeedCache() {}

    public static void setItems(List<VideoItem> items) {
        if (items == null || items.isEmpty()) {
            currentItems = Collections.emptyList();
            return;
        }
        currentItems = Collections.unmodifiableList(new ArrayList<>(items));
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
}