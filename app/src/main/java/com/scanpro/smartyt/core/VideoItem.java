package com.scanpro.smartyt.core;

public class VideoItem {
    public final String videoId;
    public final String title;
    public final String author;
    public final String thumbnailUrl;
    public final String durationText;
    public final String viewCountText;
    public final boolean isLive;
    public final boolean isShort;
    public final String channelAvatarUrl;
    public final String channelId;

    public VideoItem(String videoId, String title, String author, String thumbnailUrl,
                     String durationText, String viewCountText, boolean isLive, boolean isShort) {
        this(videoId, title, author, thumbnailUrl, durationText, viewCountText, isLive, isShort, "", "");
    }

    public VideoItem(String videoId, String title, String author, String thumbnailUrl,
                     String durationText, String viewCountText, boolean isLive, boolean isShort,
                     String channelAvatarUrl) {
        this.videoId = videoId != null ? videoId : "";
        this.title = title != null ? title : "";
        this.author = author != null ? author : "";
        this.thumbnailUrl = thumbnailUrl != null ? thumbnailUrl : "";
        this.durationText = durationText != null ? durationText : "";
        this.viewCountText = viewCountText != null ? viewCountText : "";
        this.isLive = isLive;
        this.isShort = isShort;
        this.channelAvatarUrl = channelAvatarUrl != null ? channelAvatarUrl : "";
        this.channelId = "";
    }
    public VideoItem(String videoId, String title, String author, String thumbnailUrl,
                     String durationText, String viewCountText, boolean isLive, boolean isShort,
                     String channelAvatarUrl, String channelId) {
        this.videoId = videoId != null ? videoId : "";
        this.title = title != null ? title : "";
        this.author = author != null ? author : "";
        this.thumbnailUrl = thumbnailUrl != null ? thumbnailUrl : "";
        this.durationText = durationText != null ? durationText : "";
        this.viewCountText = viewCountText != null ? viewCountText : "";
        this.isLive = isLive;
        this.isShort = isShort;
        this.channelAvatarUrl = channelAvatarUrl != null ? channelAvatarUrl : "";
        this.channelId = channelId != null ? channelId : "";
    }
}