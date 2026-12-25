package com.scanpro.smartyt.core;

public class ResolvedStream {
    public final String videoId;
    public final String title;
    public final String author;
    public final String videoUrl;
    public final String audioUrl;
    public final String fallbackMuxedUrl;
    public final boolean isLive;
    public final boolean isShort;
    public final String source;

    public ResolvedStream(String videoId, String title, String author,
                          String videoUrl, String audioUrl, String fallbackMuxedUrl,
                          boolean isLive, boolean isShort, String source) {
        this.videoId = videoId != null ? videoId : "";
        this.title = title != null ? title : "SmartYT Lite";
        this.author = author != null ? author : "";
        this.videoUrl = videoUrl != null ? videoUrl : "";
        this.audioUrl = audioUrl != null ? audioUrl : "";
        this.fallbackMuxedUrl = fallbackMuxedUrl != null ? fallbackMuxedUrl : "";
        this.isLive = isLive;
        this.isShort = isShort;
        this.source = source != null ? source : "";
    }

    public boolean isValid() {
        return !videoUrl.isEmpty();
    }
}