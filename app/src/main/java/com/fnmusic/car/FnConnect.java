package com.fnmusic.car;

import java.io.IOException;
import java.security.SecureRandom;
import okhttp3.Cookie;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

final class FnConnect {
    private static final String CONNECT_API_KEY = "zIGtkc3dqZnJpd29qZXJqa2w7c";
    private static final SecureRandom NONCES = new SecureRandom();

    static String entry(String input) {
        String value = input.trim();
        if (value.matches("[A-Za-z0-9_-]{6,64}")) return "https://fnos.net/" + value;
        HttpUrl url = HttpUrl.parse(value.contains("://") ? value : "https://" + value);
        if (url == null || !entryHost(url.host()) || url.port() != 443
                || !url.encodedUsername().isEmpty() || !url.encodedPassword().isEmpty()) {
            throw new IllegalArgumentException("请输入 FN ID 或完整的 FN Connect 地址");
        }
        String id = url.pathSegments().get(0);
        if (!id.matches("[A-Za-z0-9_-]{6,64}") || !url.encodedPath().matches("/[A-Za-z0-9_-]+(?:/music)?/?")) {
            throw new IllegalArgumentException("FN Connect 地址缺少有效的 FN ID");
        }
        return "https://" + url.host() + "/" + id;
    }

    static boolean isEntry(String address) {
        HttpUrl url = HttpUrl.parse(address);
        return url != null && entryHost(url.host());
    }

    private static boolean entryHost(String host) {
        return "fnos.net".equals(host) || "www.fnos.net".equals(host)
                || "5ddd.com".equals(host) || "www.5ddd.com".equals(host);
    }

    static MusicApi resolve(String address, String token) throws Exception {
        if (!isEntry(address)) return new MusicApi(address, token);
        HttpUrl entry = HttpUrl.get(entry(address));
        HttpUrl locator = entry.newBuilder().encodedPath("/api/v1/fn/con").build();
        String id = entry.pathSegments().get(0);
        String json = new JSONObject().put("fnId", id).toString();
        long now = System.currentTimeMillis();
        int nonce = 100000 + NONCES.nextInt(900000);
        Request locate = new Request.Builder().url(locator)
                .header("authx", MusicApi.sign(locator.encodedPath(), json, nonce, now, CONNECT_API_KEY))
                .header("fn-sign", MusicApi.hash("SHA-256", "trim_connect`" + id + "`" + now + "`anna"))
                .post(RequestBody.create(MediaType.get("application/json; charset=utf-8"), json)).build();
        JSONObject data;
        try (Response response = HttpClients.get().apiClient().newCall(locate).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new ConnectError("FN Connect 定位失败（HTTP " + response.code() + "）");
            }
            JSONObject result = new JSONObject(response.peekBody(65536).string());
            data = result.optJSONObject("data");
            if (result.optInt("code", -1) != 0 || data == null) {
                throw new ConnectError("找不到此 FN ID，请检查 NAS 的 FN Connect 设置");
            }
        }
        JSONArray candidates = data.optJSONArray("fn");
        IOException failure = null;
        for (int i = 0; candidates != null && i < Math.min(candidates.length(), 4); i++) {
            HttpUrl relay = relayUrl(candidates.optString(i));
            if (relay == null) continue;
            try { return activate(entry, relay, token); }
            catch (IOException error) { failure = error; }
        }
        throw new ConnectError("FN Connect 中继不可用，请检查 NAS 是否在线及飞牛音乐是否启用", failure);
    }

    static HttpUrl relayUrl(String authority) {
        HttpUrl url = HttpUrl.parse("https://" + authority);
        if (url == null || !authority.matches("[A-Za-z0-9.-]+(?::443)?")
                || !(url.host().endsWith(".fnos.net") || url.host().endsWith(".5ddd.com"))) return null;
        return url;
    }

    static final class ConnectError extends IOException {
        ConnectError(String message) { super(message); }
        ConnectError(String message, Throwable cause) { super(message, cause); }
    }

    private static MusicApi activate(HttpUrl entry, HttpUrl relay, String token) throws IOException {
        HttpUrl music = relay.resolve("/music/");
        Request request = new Request.Builder().url(music)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Referer", entry + "/music/")
                .header("Origin", entry.newBuilder().encodedPath("/").build().toString().replaceFirst("/$", ""))
                .build();
        boolean relayCookie = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (relayCookie) request = request.newBuilder().header("Cookie", "mode=relay").build();
            try (Response response = HttpClients.get().apiClient().newCall(request).execute()) {
                for (Cookie cookie : Cookie.parseAll(music, response.headers())) {
                    if ("mode".equals(cookie.name()) && "relay".equals(cookie.value()) && cookie.matches(music)) {
                        relayCookie = true;
                    }
                }
                if (response.code() == 200 && response.body() != null
                        && response.peekBody(131072).string().contains("<title>飞牛音乐</title>")) {
                    return new MusicApi(relay.toString(), token, relayCookie);
                }
                String location = response.header("Location");
                if (!response.isRedirect() || !relayCookie || location == null
                        || !music.equals(music.resolve(location))) break;
            }
        }
        throw new IOException("中继未返回飞牛音乐页面");
    }
}
