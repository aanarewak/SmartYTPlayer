package com.scanpro.smartyt.core;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

public class PlaylistHelper {
    private static final String PREF = "smartyt_playlists";
    private static final String KEY_DATA = "playlists_json";

    public static class PlaylistInfo {
        public final String id;
        public final String name;
        public final int count;
        public final String coverUrl;

        public PlaylistInfo(String id, String name, int count, String coverUrl) {
            this.id = id != null ? id : "";
            this.name = name != null ? name : "";
            this.count = count;
            this.coverUrl = coverUrl != null ? coverUrl : "";
        }
    }

    private static JSONArray loadRaw(Context ctx) {
        try {
            String raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_DATA, "[]");
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void saveRaw(Context ctx, JSONArray arr) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DATA, arr.toString())
                .apply();
    }

    public static List<PlaylistInfo> getPlaylists(Context ctx) {
        List<PlaylistInfo> out = new ArrayList<>();
        JSONArray arr = loadRaw(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            JSONArray items = o.optJSONArray("items");
            int cnt = items != null ? items.length() : 0;
            String cover = "";
            if (cnt > 0 && items.optJSONObject(0) != null) {
                cover = items.optJSONObject(0).optString("thumb", "");
            }
            out.add(new PlaylistInfo(
                    o.optString("id", ""),
                    o.optString("name", "Playlist"),
                    cnt,
                    cover
            ));
        }
        return out;
    }

    public static String createPlaylist(Context ctx, String name) {
        String safeName = name != null ? name.trim() : "";
        if (safeName.isEmpty()) safeName = "Playlist Baru";
        JSONArray arr = loadRaw(ctx);
        String id = UUID.randomUUID().toString();
        try {
            JSONObject obj = new JSONObject();
            obj.put("id", id);
            obj.put("name", safeName);
            obj.put("items", new JSONArray());
            arr.put(obj);
            saveRaw(ctx, arr);
        } catch (Exception ignored) {
        }
        return id;
    }

    public static void deletePlaylist(Context ctx, String playlistId) {
        JSONArray oldArr = loadRaw(ctx);
        JSONArray newArr = new JSONArray();
        for (int i = 0; i < oldArr.length(); i++) {
            JSONObject o = oldArr.optJSONObject(i);
            if (o != null && !playlistId.equals(o.optString("id", ""))) {
                newArr.put(o);
            }
        }
        saveRaw(ctx, newArr);
    }

    public static boolean addVideo(Context ctx, String playlistId, VideoItem item) {
        if (item == null || item.videoId.isEmpty()) return false;
        JSONArray arr = loadRaw(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !playlistId.equals(o.optString("id", ""))) continue;
            JSONArray items = o.optJSONArray("items");
            if (items == null) items = new JSONArray();
            for (int j = 0; j < items.length(); j++) {
                JSONObject ex = items.optJSONObject(j);
                if (ex != null && item.videoId.equals(ex.optString("id", ""))) {
                    return false;
                }
            }
            try {
                JSONObject v = new JSONObject();
                v.put("id", item.videoId);
                v.put("title", item.title);
                v.put("author", item.author);
                v.put("thumb", item.thumbnailUrl.isEmpty()
                        ? ("https://i.ytimg.com/vi/" + item.videoId + "/hqdefault.jpg")
                        : item.thumbnailUrl);
                v.put("duration", item.durationText);
                v.put("views", item.viewCountText);
                v.put("live", item.isLive);
                v.put("short", item.isShort);
                v.put("avatar", item.channelAvatarUrl);
                v.put("chId", item.channelId);
                items.put(v);
                o.put("items", items);
                saveRaw(ctx, arr);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
        return false;
    }

    public static List<VideoItem> getPlaylistItems(Context ctx, String playlistId) {
        List<VideoItem> out = new ArrayList<>();
        JSONArray arr = loadRaw(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !playlistId.equals(o.optString("id", ""))) continue;
            JSONArray items = o.optJSONArray("items");
            if (items == null) break;
            for (int j = 0; j < items.length(); j++) {
                JSONObject v = items.optJSONObject(j);
                if (v == null) continue;
                String id = v.optString("id", "");
                if (id.isEmpty()) continue;
                out.add(new VideoItem(
                        id,
                        v.optString("title", ""),
                        v.optString("author", ""),
                        v.optString("thumb", "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg"),
                        v.optString("duration", ""),
                        v.optString("views", ""),
                        v.optBoolean("live", false),
                        v.optBoolean("short", false),
                        v.optString("avatar", ""),
                        v.optString("chId", "")
                ));
            }
            break;
        }
        return out;
    }
}