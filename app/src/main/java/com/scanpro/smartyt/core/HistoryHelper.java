package com.scanpro.smartyt.core;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public class HistoryHelper {
    private static final String PREF = "smartyt_history";
    private static final String KEY_LAST_AUTHOR = "last_author";
    private static final String KEY_RECENT_VIDEOS = "recent_videos_json";
    private static final int MAX_RECENT = 40;

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "official", "video", "music", "audio", "lyric", "lyrics", "lirik", "full",
            "album", "cover", "live", "clip", "shorts", "short", "terbaru", "viral",
            "remix", "version", "feat", "featuring", "with", "from", "that", "this",
            "your", "have", "will", "what", "when", "into", "over", "after", "only",
            "yang", "dan", "untuk", "dari", "pada", "dengan", "atau", "juga", "akan",
            "bisa", "jadi", "bukan", "tidak", "lagi", "buat", "bareng", "paling", "bikin",
            "lagu", "playlist", "channel", "studio", "eps", "episode", "part", "ft",
            "2023", "2024", "2025", "2026", "2027", "1080p", "720p", "4k", "hd"
    ));

    public static void recordPlay(Context ctx, String videoId, String title, String author,
                                  String avatarUrl, String channelId, String thumbUrl,
                                  boolean isLive, boolean isShort) {
        if (ctx == null || videoId == null || videoId.trim().isEmpty()) return;
        String vid = videoId.trim();
        String safeAuthor = author != null ? author.trim() : "";
        String safeTitle = title != null ? title.trim() : "";
        String safeAvatar = avatarUrl != null ? avatarUrl.trim() : "";
        String safeChId = channelId != null ? channelId.trim() : "";
        String safeThumb = (thumbUrl != null && !thumbUrl.trim().isEmpty())
                ? thumbUrl.trim()
                : ("https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg");

        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();

        if (!safeAuthor.isEmpty()) {
            String ak = normKey(safeAuthor);
            ed.putString(KEY_LAST_AUTHOR, safeAuthor);
            ed.putInt("acnt_" + ak, sp.getInt("acnt_" + ak, 0) + 1);
            ed.putLong("atime_" + ak, System.currentTimeMillis());
        }
        ed.putInt("vcnt_" + vid, sp.getInt("vcnt_" + vid, 0) + 1);

        try {
            JSONArray oldArr = new JSONArray(sp.getString(KEY_RECENT_VIDEOS, "[]"));
            JSONArray newArr = new JSONArray();
            JSONObject obj = new JSONObject();
            obj.put("id", vid);
            obj.put("title", safeTitle);
            obj.put("author", safeAuthor);
            obj.put("avatar", safeAvatar);
            obj.put("chId", safeChId);
            obj.put("thumb", safeThumb);
            obj.put("live", isLive);
            obj.put("short", isShort);
            obj.put("ts", System.currentTimeMillis());
            newArr.put(obj);

            for (int i = 0; i < oldArr.length() && newArr.length() < MAX_RECENT; i++) {
                JSONObject prev = oldArr.optJSONObject(i);
                if (prev != null && !vid.equals(prev.optString("id", ""))) {
                    newArr.put(prev);
                }
            }
            ed.putString(KEY_RECENT_VIDEOS, newArr.toString());
        } catch (Exception ignored) {
        }
        ed.apply();
    }

    public static boolean hasHistory(Context ctx) {
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_RECENT_VIDEOS, "[]"));
            return arr.length() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static void clearHistory(Context ctx) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply();
    }

    public static List<VideoItem> getRecentVideos(Context ctx, int limit) {
        List<VideoItem> list = new ArrayList<>();
        if (ctx == null || limit <= 0) return list;
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_RECENT_VIDEOS, "[]"));
            for (int i = 0; i < arr.length() && list.size() < limit; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                int plays = sp.getInt("vcnt_" + id, 1);
                long ts = o.optLong("ts", 0L);
                String timeLabel = formatRelativeTime(now, ts);
                String meta = plays > 1 ? (timeLabel + " • " + plays + "x") : timeLabel;
                boolean isLive = o.optBoolean("live", false);
                boolean isShort = o.optBoolean("short", false);
                String badge = isLive ? "LIVE" : (isShort ? "SHORT" : "RIWAYAT");
                list.add(new VideoItem(
                        id,
                        o.optString("title", ""),
                        o.optString("author", ""),
                        o.optString("thumb", "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg"),
                        badge,
                        meta,
                        isLive,
                        isShort,
                        o.optString("avatar", ""),
                        o.optString("chId", "")
                ));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static List<String> getRecommendationSeedQueries(Context ctx, int maxSeeds) {
        return getRecommendationSeedQueries(ctx, maxSeeds, false);
    }

    public static List<String> getRecommendationSeedQueries(Context ctx, int maxSeeds, boolean skipShorts) {
        List<String> seeds = new ArrayList<>();
        if (ctx == null || maxSeeds <= 0) return seeds;
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_RECENT_VIDEOS, "[]"));
            LinkedHashSet<String> unique = new LinkedHashSet<>();

            for (int i = 0; i < arr.length() && unique.size() < maxSeeds; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (skipShorts && o.optBoolean("short", false)) continue;
                String title = o.optString("title", "");
                String author = o.optString("author", "").trim();

                if (unique.isEmpty() && !author.isEmpty() && !author.equalsIgnoreCase("YouTube")
                        && !author.equalsIgnoreCase("Shorts")) {
                    unique.add(author);
                    continue;
                }
                List<String> kws = extractKeywords(title, 3);
                if (!kws.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (String k : kws) {
                        if (sb.length() > 0) sb.append(' ');
                        sb.append(k);
                    }
                    unique.add(sb.toString());
                } else if (!author.isEmpty() && !author.equalsIgnoreCase("YouTube")
                        && !author.equalsIgnoreCase("Shorts")) {
                    unique.add(author);
                }
            }
            if (unique.size() < maxSeeds && arr.length() > 0) {
                for (int i = 0; i < arr.length() && unique.size() < maxSeeds; i++) {
                    JSONObject first = arr.optJSONObject(i);
                    if (first == null) continue;
                    if (skipShorts && first.optBoolean("short", false)) continue;
                    List<String> kws = extractKeywords(first.optString("title", ""), 3);
                    if (!kws.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (String k : kws) {
                            if (sb.length() > 0) sb.append(' ');
                            sb.append(k);
                        }
                        unique.add(sb.toString());
                        break;
                    }
                }
            }
            seeds.addAll(unique);
        } catch (Exception ignored) {
        }
        return seeds.size() > maxSeeds ? seeds.subList(0, maxSeeds) : seeds;
    }
    public static List<VideoItem> rankHomeRecommendations(Context ctx, List<VideoItem> items) {
        if (items == null || items.isEmpty()) return new ArrayList<>();

        Set<String> recentIds = new HashSet<>();
        Map<String, Integer> keywordWeights = new HashMap<>();
        SharedPreferences sp = ctx != null ? ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE) : null;
        String lastAuthorKey = sp != null ? normKey(sp.getString(KEY_LAST_AUTHOR, "")) : "";
        long now = System.currentTimeMillis();

        if (sp != null) {
            try {
                JSONArray arr = new JSONArray(sp.getString(KEY_RECENT_VIDEOS, "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "").trim();
                    if (!id.isEmpty()) recentIds.add(id);
                    if (i < 10) {
                        int weight = Math.max(4, 16 - i);
                        for (String kw : extractKeywords(o.optString("title", ""), 6)) {
                            Integer prev = keywordWeights.get(kw);
                            keywordWeights.put(kw, (prev != null ? prev : 0) + weight);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        List<ScoredItem> scored = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        Set<String> seenTitleAuthor = new HashSet<>();

        for (int i = 0; i < items.size(); i++) {
            VideoItem it = items.get(i);
            if (it == null || it.videoId == null || it.videoId.isEmpty()) continue;
            if (recentIds.contains(it.videoId)) continue;
            if (!seenIds.add(it.videoId)) continue;
            String taKey = titleAuthorKey(it);
            if (!taKey.isEmpty() && !seenTitleAuthor.add(taKey)) continue;

            int score = 0;
            if (sp != null) {
                String ak = normKey(it.author);
                if (!ak.isEmpty()) {
                    if (ak.equals(lastAuthorKey)) score += 38;
                    int acnt = sp.getInt("acnt_" + ak, 0);
                    score += Math.min(acnt * 10, 40);
                    long atime = sp.getLong("atime_" + ak, 0L);
                    if (atime > 0L && (now - atime) < 86400000L * 3L) score += 16;
                }
                int kwScore = 0;
                for (String kw : extractKeywords(it.title, 8)) {
                    Integer w = keywordWeights.get(kw);
                    if (w != null) kwScore += Math.min(w, 20);
                }
                score += Math.min(kwScore, 64);
            }
            scored.add(new ScoredItem(it, score, i));
        }

        Collections.sort(scored, (a, b) -> {
            if (b.score != a.score) return Integer.compare(b.score, a.score);
            return Integer.compare(a.index, b.index);
        });

        List<VideoItem> out = new ArrayList<>();
        for (ScoredItem s : scored) {
            out.add(s.item);
        }
        return out.isEmpty() ? dedupeAndRank(ctx, items, false) : out;
    }

    public static List<VideoItem> dedupeAndRank(Context ctx, List<VideoItem> items) {
        return dedupeAndRank(ctx, items, false);
    }

    public static List<VideoItem> dedupeAndRank(Context ctx, List<VideoItem> items, boolean includeRecentPinned) {
        if (includeRecentPinned) {
            return rankHomeRecommendations(ctx, items);
        }
        List<VideoItem> out = new ArrayList<>();
        if (items == null || items.isEmpty()) return out;

        Set<String> seenIds = new HashSet<>();
        Set<String> seenTitleAuthor = new HashSet<>();
        for (VideoItem it : items) {
            if (it == null || it.videoId == null || it.videoId.isEmpty()) continue;
            if (!seenIds.add(it.videoId)) continue;
            String taKey = titleAuthorKey(it);
            if (!taKey.isEmpty() && !seenTitleAuthor.add(taKey)) continue;
            out.add(it);
        }
        return out;
    }

    public static List<VideoItem> dedupeExcluding(List<VideoItem> items, String excludeVideoId) {
        List<VideoItem> out = new ArrayList<>();
        if (items == null) return out;
        Set<String> seenIds = new HashSet<>();
        Set<String> seenTitleAuthor = new HashSet<>();
        String ex = excludeVideoId != null ? excludeVideoId.trim() : "";
        for (VideoItem it : items) {
            if (it == null || it.videoId == null || it.videoId.isEmpty()) continue;
            if (!ex.isEmpty() && ex.equals(it.videoId)) continue;
            if (!seenIds.add(it.videoId)) continue;
            String ta = titleAuthorKey(it);
            if (!ta.isEmpty() && !seenTitleAuthor.add(ta)) continue;
            out.add(it);
        }
        return out;
    }

    private static List<String> extractKeywords(String text, int maxCount) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty() || maxCount <= 0) return out;
        String cleaned = text.toLowerCase(Locale.US).replaceAll("[^a-z0-9\\s]", " ");
        String[] tokens = cleaned.split("\\s+");
        Set<String> seen = new HashSet<>();
        for (String tok : tokens) {
            if (tok.length() < 3) continue;
            if (tok.matches("^\\d+$")) continue;
            if (STOP_WORDS.contains(tok)) continue;
            if (seen.add(tok)) {
                out.add(tok);
                if (out.size() >= maxCount) break;
            }
        }
        return out;
    }

    private static String formatRelativeTime(long now, long ts) {
        if (ts <= 0L || now < ts) return "Baru saja";
        long diffMin = (now - ts) / 60000L;
        if (diffMin < 1) return "Baru saja";
        if (diffMin < 60) return diffMin + " menit lalu";
        long diffHr = diffMin / 60L;
        if (diffHr < 24) return diffHr + " jam lalu";
        long diffDay = diffHr / 24L;
        return diffDay + " hari lalu";
    }

    private static String normKey(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US);
    }

    private static String titleAuthorKey(VideoItem it) {
        String t = normKey(it.title).replaceAll("\\s+", " ");
        String a = normKey(it.author);
        if (t.isEmpty()) return "";
        return t + "|" + a;
    }

    private static class ScoredItem {
        final VideoItem item;
        final int score;
        final int index;

        ScoredItem(VideoItem item, int score, int index) {
            this.item = item;
            this.score = score;
            this.index = index;
        }
    }
}