package com.fnmusic.car;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.TreeMap;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONArray;
import org.json.JSONObject;

class MusicApi {
    static final String ARTISTS = "@artists";
    static final String ALBUMS = "@albums";
    static final String FAVORITES = "@favorites";
    static final String ARTIST = "@artist:";
    static final String ALBUM = "@album:";
    static final String SEARCH_SOURCE = "@search:";
    private static final String AUTHX_PREFIX = "NDzZTVxnRKP8Z0jXg1VAMonaG8akvh";
    private static final String MUSIC_API_KEY = "6D5602D4-A342-4799-A0F0-BB795E7167D0";
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final SecureRandom NONCES = new SecureRandom();
    final String base;
    final String token;
    final boolean relay;

    MusicApi(String address, String token) {
        this(address, token, false);
    }

    MusicApi(String address, String token, boolean relay) {
        URI uri = URI.create(address.trim());
        String scheme = uri.getScheme();
        if ((!"http".equals(scheme) && !"https".equals(scheme)) ||
                uri.getHost() == null || uri.getUserInfo() != null ||
                uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("请输入完整的 NAS HTTP 或 HTTPS 地址");
        }
        String path = uri.getRawPath().replaceFirst("/+$", "")
                .replaceFirst("/music(?:/api/v1)?$", "");
        base = scheme + "://" + uri.getRawAuthority() + path;
        this.token = token;
        this.relay = relay;
    }

    boolean sameSession(MusicApi other) {
        return other != null && isNetease() == other.isNetease()
                && base.equals(other.base) && token.equals(other.token);
    }

    String url(String path) { return base + "/music/api/v1" + path; }
    String cookie() {
        String music = token.isEmpty() ? "" : "music-token=" + token;
        return relay ? (music.isEmpty() ? "mode=relay" : "mode=relay; " + music) : music;
    }

    String login(String user, String password, String deviceId) throws Exception {
        return loginWithDigest(user, passwordDigest(password), deviceId);
    }

    static String passwordDigest(String password) throws Exception {
        return hash("SHA-256", password);
    }

    String loginWithDigest(String user, String digest, String deviceId) throws Exception {
        JSONObject body = new JSONObject().put("username", user)
                .put("password", digest).put("deviceId", deviceId);
        String result = request("/user/password-login", body).optString("userToken");
        if (result.isEmpty()) throw new ApiError("登录响应缺少会话令牌", false);
        return result;
    }

    JSONObject get(String path) throws Exception {
        try {
            JSONObject response = request(path, null, true);
            if (response != null) return response;
        } catch (java.io.IOException error) {
            if (!NasNetwork.transientFailure(error)) throw error;
        }
        // Rebuild the signed GET with a fresh nonce. Never replay a mutation or login.
        return request(path, null);
    }

    private JSONObject request(String path, JSONObject body) throws Exception {
        return request(path, body, false);
    }

    private JSONObject request(String path, JSONObject body, boolean retryGateway) throws Exception {
        URL endpoint = new URL(url(path));
        String payload = body == null ? null : body.toString();
        Request.Builder builder = new Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .header("authx", authx(endpoint, payload,
                        100000 + NONCES.nextInt(900000), System.currentTimeMillis()));
        if (relay || !token.isEmpty()) builder.header("Cookie", cookie());
        if (payload != null) {
            builder.post(RequestBody.create(JSON_MEDIA, payload.getBytes(StandardCharsets.UTF_8)));
        }
        try (Response httpResponse = HttpClients.get().apiClient().newCall(builder.build()).execute()) {
            int status = httpResponse.code();
            if (retryGateway && NasNetwork.retryStatus(httpResponse)) return null;
            if (status == 401) {
                throw new ApiError("/user/password-login".equals(path) ? "登录验证失败" : "会话已失效",
                        !"/user/password-login".equals(path));
            }
            if (status >= 300 && status < 400) throw new ApiError("NAS 返回跳转，请检查协议和端口", false);
            if (status < 200 || status >= 300) throw new ApiError("NAS 返回 HTTP " + status, false);
            ResponseBody responseBody = httpResponse.body();
            if (responseBody == null) throw new ApiError("NAS 未返回音乐 API 数据，请检查地址", false);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (InputStream in = responseBody.byteStream()) {
                byte[] bytes = new byte[8192];
                int count;
                while ((count = in.read(bytes)) != -1) {
                    if (buffer.size() + count > 4 * 1024 * 1024) throw new ApiError("NAS 响应超出大小限制", false);
                    buffer.write(bytes, 0, count);
                }
            }
            JSONObject response;
            try { response = new JSONObject(buffer.toString("UTF-8")); }
            catch (org.json.JSONException e) { throw new ApiError("NAS 未返回音乐 API 数据，请检查地址", false); }
            int code = response.optInt("code", -1);
            if (code != 0) throw new ApiError(code == 120001 ? "用户名或密码错误" :
                    "音乐服务返回错误 " + code, !"/user/password-login".equals(path) &&
                    (code == 401 || "INVALID TOKEN".equalsIgnoreCase(response.optString("msg").trim())));
            JSONObject result = response.optJSONObject("data");
            return result == null ? new JSONObject() : result;
        }
    }

    // Mirrors the music Web client's wire signature for the supported JSON endpoints.
    static String authx(URL endpoint, String payload, int nonce, long timestamp) throws Exception {
        String data = payload == null ? canonicalQuery(endpoint.getQuery()) : payload;
        return sign(endpoint.getPath(), data, nonce, timestamp, MUSIC_API_KEY);
    }

    static String sign(String path, String data, int nonce, long timestamp, String key) throws Exception {
        String input = AUTHX_PREFIX + "_" + path + "_" + nonce + "_" +
                timestamp + "_" + hash("MD5", data) + "_" + key;
        return "nonce=" + nonce + "&timestamp=" + timestamp + "&sign=" + hash("MD5", input);
    }

    private static String canonicalQuery(String query) throws Exception {
        if (query == null || query.isEmpty()) return "";
        Map<String, String> fields = new TreeMap<>();
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            String value = parts.length == 2 ? URLDecoder.decode(parts[1], "UTF-8") : "";
            if ("undefined".equals(value) || "null".equals(value)) continue;
            fields.put(URLDecoder.decode(parts[0], "UTF-8"), value);
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            if (result.length() > 0) result.append('&');
            result.append(field.getKey()).append('=').append(field.getValue());
        }
        return result.toString();
    }

    static String hash(String algorithm, String value) throws Exception {
        byte[] digest = MessageDigest.getInstance(algorithm)
                .digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) hex.append(Character.forDigit((b & 255) >>> 4, 16))
                .append(Character.forDigit(b & 15, 16));
        return hex.toString();
    }

    static final class TrackPage {
        final java.util.List<Track> tracks = new java.util.ArrayList<>();
        final int total;
        final boolean more;

        TrackPage(java.util.List<Track> items, boolean more) {
            tracks.addAll(items);
            total = -1;
            this.more = more;
        }

        TrackPage(JSONObject data, int page, boolean folders) {
            JSONArray items = data.optJSONArray("list");
            int count = items == null ? 0 : items.length();
            for (int i = 0; i < count; i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null || item.optString("guid").isEmpty()) continue;
                String title = item.optString(folders ? "name" : "title",
                        item.optString("name", "未知曲目"));
                JSONArray artists = item.optJSONArray("artists");
                JSONObject artist = artists == null ? null : artists.optJSONObject(0);
                String performer = artist == null ? item.optString("artistName") : artist.optString("name");
                JSONObject album = item.optJSONObject("album");
                String cover = item.optString("coverId");
                if (cover.isEmpty() && album != null) cover = album.optString("coverId");
                String albumName = item.optString("albumName");
                if (album != null) albumName = album.optString("name", albumName);
                // The NAS exposes both duration fields in milliseconds, including short clips.
                long millis = item.optLong("durationMs", 0);
                if (millis <= 0) millis = item.optLong("duration", 0);
                int durationMs = millis > 0 && millis <= Integer.MAX_VALUE ? (int) millis : 0;
                JSONObject spec = item.optJSONObject("audioSpec");
                String format = spec == null ? "" : spec.optString("format", spec.optString("codec"));
                tracks.add(new Track(item.optString("guid"), title, performer, cover, audioSize(item),
                        false, albumName, durationMs, format.toUpperCase(java.util.Locale.ROOT),
                        item.optInt("trackCount", -1), item.isNull("isFavorite") ? null : item.optBoolean("isFavorite")));
            }
            total = data.has("total") ? data.optInt("total", -1) : -1;
            more = count > 0 && (total >= 0
                    ? (page - 1L) * 50 + count < total : count >= 50);
        }
    }

    static long audioSize(JSONObject item) {
        JSONObject spec = item.optJSONObject("audioSpec");
        long bytes = spec == null ? 0 : spec.optLong("size", 0);
        if (bytes <= 0) bytes = item.optLong("size", 0);
        return Math.max(0, bytes);
    }

    TrackPage tracks(String playlist, int page, boolean folders) throws Exception {
        String query = "page=" + page + "&size=50";
        String path;
        if (playlist.startsWith(SEARCH_SOURCE)) {
            path = "/search/track?q=" + encode(playlist.substring(SEARCH_SOURCE.length())) + "&" + query;
        } else if (FAVORITES.equals(playlist)) {
            path = "/favorite-track/list?" + query;
        } else if (ARTISTS.equals(playlist) || ALBUMS.equals(playlist)) {
            path = (ARTISTS.equals(playlist) ? "/artist/list?" : "/album/list?") + query;
        } else if (playlist.startsWith(ARTIST)) {
            path = "/track/artist-detail/list?artistGUID=" + encode(playlist.substring(ARTIST.length())) + "&" + query;
        } else if (playlist.startsWith(ALBUM)) {
            path = "/track/album-detail/list?albumGUID=" + encode(playlist.substring(ALBUM.length())) + "&" + query;
        } else {
            path = folders ? "/playlist/list" : playlist.isEmpty() ? "/track/list?" + query
                    : "/track/playlist-detail/list?playlistGUID=" + encode(playlist) + "&" + query;
        }
        return new TrackPage(get(path), page, folders);
    }

    JSONObject metadata(String track) throws Exception {
        return get("/track/metadata?guid=" + encode(track));
    }

    void favorite(String track, boolean add) throws Exception {
        request(add ? "/favorite-track/create" : "/favorite-track/delete",
                new JSONObject().put("trackGUID", track));
    }

    boolean isNetease() { return false; }

    String streamPath(String id) throws Exception {
        return "/track/stream?guid=" + encode(id);
    }

    Call coverCall(String cover, int size) throws Exception {
        return newMediaCall("/static/cover?coverId=" + encode(cover) + "&size=" + size,
                "GET", null, 8000);
    }

    Call newMediaCall(String path, String method, String range, int readTimeoutMs) throws Exception {
        return newMediaCall(path, method, range, readTimeoutMs, null);
    }

    Call newMediaCall(String path, String method, String range, int readTimeoutMs, String ifRange) throws Exception {
        Request.Builder builder = new Request.Builder()
                .url(new URL(url(path)))
                .method(method, null)
                .header("Cookie", cookie())
                .header("Accept-Encoding", "identity");
        if (range != null) builder.header("Range", range);
        if (ifRange != null) builder.header("If-Range", ifRange);
        return HttpClients.get().mediaClient(readTimeoutMs).newCall(builder.build());
    }

    String lyrics(String id) throws Exception {
        JSONObject data = get("/lyric/list?trackGUID=" + encode(id));
        JSONArray list = data.optJSONArray("list");
        if (list == null || list.length() == 0) return "";
        String preferred = data.optString("preferred");
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && preferred.equals(item.optString("guid"))) return item.optString("content");
        }
        JSONObject first = list.optJSONObject(0);
        return first == null ? "" : first.optString("content");
    }

    static String encode(String value) throws Exception { return URLEncoder.encode(value, "UTF-8"); }

    static final class ApiError extends Exception {
        final boolean expired;
        ApiError(String message, boolean expired) { super(message); this.expired = expired; }
    }
}
