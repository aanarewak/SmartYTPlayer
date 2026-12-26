package com.scanpro.smartyt.core;

import java.util.HashMap;
import java.util.Map;

public class PlayHandoff {
    public static class Request {
        public final long seq;
        public final String videoId;
        public final String videoUrl;
        public final String audioUrl;
        public final String fallbackMuxedUrl;
        public final String title;
        public final String author;
        public final String avatarUrl;
        public final String channelId;
        public final boolean isLive;
        public final boolean isShort;

        Request(long seq, String videoId, String videoUrl, String audioUrl, String fallbackMuxedUrl,
                String title, String author, String avatarUrl, String channelId,
                boolean isLive, boolean isShort) {
            this.seq = seq;
            this.videoId = videoId != null ? videoId : "";
            this.videoUrl = videoUrl != null ? videoUrl : "";
            this.audioUrl = audioUrl != null ? audioUrl : "";
            this.fallbackMuxedUrl = fallbackMuxedUrl != null ? fallbackMuxedUrl : "";
            this.title = title != null ? title : "SmartYT Lite";
            this.author = author != null ? author : "";
            this.avatarUrl = avatarUrl != null ? avatarUrl : "";
            this.channelId = channelId != null ? channelId : "";
            this.isLive = isLive;
            this.isShort = isShort;
        }
    }

    private static long currentSeq = 0L;
    private static Request pending = null;
    private static final Map<String, String> channelIdMap = new HashMap<>();

    public static synchronized long put(String videoId, String videoUrl, String audioUrl,
                                        String fallbackMuxedUrl, String title, String author,
                                        String avatarUrl, String channelId,
                                        boolean isLive, boolean isShort) {
        currentSeq++;
        String vid = videoId != null ? videoId.trim() : "";
        String cid = channelId != null ? channelId.trim() : "";
        if (!vid.isEmpty() && !cid.isEmpty()) {
            channelIdMap.put(vid, cid);
        }
        pending = new Request(currentSeq, vid, videoUrl, audioUrl, fallbackMuxedUrl,
                title, author, avatarUrl, cid, isLive, isShort);
        return currentSeq;
    }

    public static synchronized Request consume(long lastAppliedSeq) {
        if (pending != null && pending.seq > lastAppliedSeq) {
            Request req = pending;
            pending = null;
            return req;
        }
        return null;
    }

    public static synchronized void rememberChannel(String videoId, String channelId) {
        if (videoId == null || channelId == null) return;
        String vid = videoId.trim();
        String cid = channelId.trim();
        if (!vid.isEmpty() && !cid.isEmpty()) {
            channelIdMap.put(vid, cid);
        }
    }

    public static synchronized String getChannelId(String videoId) {
        if (videoId == null) return "";
        String cid = channelIdMap.get(videoId.trim());
        return cid != null ? cid : "";
    }
}