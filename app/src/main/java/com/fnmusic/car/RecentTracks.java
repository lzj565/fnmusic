package com.fnmusic.car;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class RecentTracks {
    private static final int LIMIT = 100;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();

    static synchronized List<Track> read(Context context, MusicApi source) {
        SharedPreferences history = context.getSharedPreferences("recent_tracks", Context.MODE_PRIVATE);
        String user = context.getSharedPreferences("session", Context.MODE_PRIVATE).getString("user", "");
        String safeKey = storageKey(source.base, user);
        String raw = history.getString(safeKey, null);
        if (raw == null) {
            raw = findLegacyAndMigrate(history, safeKey, source.base, user);
        }
        return parseTracks(raw == null ? "[]" : raw);
    }

    static void recordAsync(Context context, MusicApi source, Track track) {
        if (context == null || source == null || track == null) return;
        Context app = context.getApplicationContext();
        WRITER.execute(() -> record(app, source, track));
    }

    static synchronized void record(Context context, MusicApi source, Track track) {
        if (context == null || source == null || track == null) return;
        SharedPreferences history = context.getSharedPreferences("recent_tracks", Context.MODE_PRIVATE);
        String user = context.getSharedPreferences("session", Context.MODE_PRIVATE).getString("user", "");
        String safeKey = storageKey(source.base, user);
        JSONArray stored = new JSONArray();
        try {
            stored.put(entry(track));
            for (Track previous : read(context, source)) {
                if (stored.length() >= LIMIT) break;
                if (!previous.id.equals(track.id)) stored.put(entry(previous));
            }
        } catch (JSONException e) {
            return;
        }
        history.edit().putString(safeKey, stored.toString()).commit();
    }

    static List<Track> parseTracks(String json) {
        ArrayList<Track> tracks = new ArrayList<>();
        try {
            JSONArray stored = new JSONArray(json);
            for (int i = 0; i < stored.length(); i++) {
                JSONObject row = stored.optJSONObject(i);
                if (row != null && !row.optString("id").isEmpty()) {
                    tracks.add(new Track(row.optString("id"), row.optString("title"),
                            row.optString("artist"), row.optString("cover"), row.optLong("bytes", 0),
                            false, row.optString("album"), row.optInt("durationMs", 0)));
                }
            }
        } catch (JSONException ignored) {
            // A malformed local history can be replaced on the next playback.
        }
        return tracks;
    }

    static String serializeTracks(List<Track> tracks) throws JSONException {
        JSONArray stored = new JSONArray();
        for (Track track : tracks) {
            if (stored.length() >= LIMIT) break;
            stored.put(entry(track));
        }
        return stored.toString();
    }

    static String storageKey(String base, String user) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((base + "\n" + user).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2 + 2);
            hex.append("h_");
            for (byte b : digest) {
                hex.append(Character.forDigit((b & 255) >>> 4, 16))
                        .append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static String findLegacyAndMigrate(SharedPreferences history, String safeKey,
            String base, String user) {
        String newlineKey = base + "\n" + user;
        String spaceKey = base + " " + user;
        String raw = history.getString(newlineKey, null);
        String legacyUsed = newlineKey;
        if (raw == null) {
            raw = history.getString(spaceKey, null);
            legacyUsed = spaceKey;
        }
        if (raw != null) {
            history.edit().putString(safeKey, raw).remove(legacyUsed).commit();
        }
        return raw;
    }

    private static JSONObject entry(Track track) throws JSONException {
        return new JSONObject().put("id", track.id).put("title", track.title)
                .put("artist", track.artist).put("cover", track.cover).put("bytes", track.bytes)
                .put("album", track.album).put("durationMs", track.durationMs);
    }
}
