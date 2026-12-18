package com.fnmusic.car;

import java.util.ArrayList;
import java.util.List;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Request;
import org.json.JSONArray;
import org.json.JSONObject;

final class NeteaseSource extends MusicApi {
    static final int PAGE_SIZE = 30;
    private final NeteaseApi gateway;
    private final String session;
    private String metadataId = "";
    private JSONObject streamMetadata = new JSONObject();

    NeteaseSource(String address, String session) {
        super(address, session);
        this.gateway = new NeteaseApi(address);
        this.session = session;
    }

    @Override boolean isNetease() { return true; }

    JSONObject list(String path, int offset) throws Exception {
        return list(path, offset, null);
    }

    JSONObject list(String path, int offset, NeteaseApi.Cancellation cancellation) throws Exception {
        return gateway.request("GET", path + "?offset=" + offset, session, cancellation);
    }

    static List<Track> parseItems(JSONObject data) throws Exception {
        JSONArray items = data.getJSONArray("items");
        List<Track> tracks = new ArrayList<>(items.length());
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            tracks.add(new Track(item.getString("id"), item.getString("title"),
                    item.optString("subtitle"), item.optString("cover"), item.optLong("bytes"),
                    item.optBoolean("vip"), item.optString("album"), item.optInt("durationMs", 0)));
        }
        return tracks;
    }

    @Override TrackPage tracks(String path, int page, boolean folders) throws Exception {
        JSONObject data = list(path, (page - 1) * PAGE_SIZE);
        return new TrackPage(parseItems(data), !data.isNull("next"));
    }

    @Override String streamPath(String id) throws Exception {
        return resolveStream(id, false, null);
    }

    String resolveStream(String id, boolean vip, NeteaseApi.Cancellation cancellation) throws Exception {
        String path = "/v1/tracks/" + encode(id) + "/audio" + (vip ? "?vip=1" : "");
        JSONObject stream = gateway.request("GET", path, session, cancellation);
        JSONObject spec = new JSONObject().put("format", stream.optString("format"))
                .put("size", stream.optLong("bytes"));
        synchronized (this) {
            streamMetadata = new JSONObject().put("audioSpec", spec);
            metadataId = id;
        }
        return stream.getString("url");
    }

    @Override synchronized JSONObject metadata(String id) {
        return metadataId.equals(id) ? streamMetadata : new JSONObject();
    }

    @Override String lyrics(String id) throws Exception {
        return gateway.request("GET", "/v1/tracks/" + encode(id) + "/lyrics", "")
                .optString("lyrics");
    }

    @Override Call coverCall(String cover, int size) {
        HttpUrl url = https(cover).newBuilder()
                .setQueryParameter("param", size + "y" + size).build();
        return HttpClients.get().mediaClient(4000).newCall(new Request.Builder().url(url).build());
    }

    @Override Call newMediaCall(String path, String method, String range, int timeout) {
        Request.Builder request = new Request.Builder().url(https(path)).method(method, null)
                .header("Accept-Encoding", "identity");
        if (range != null) request.header("Range", range);
        return HttpClients.get().mediaClient(timeout).newCall(request.build());
    }

    private static HttpUrl https(String address) {
        HttpUrl url = HttpUrl.parse(address);
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()) {
            throw new IllegalArgumentException("网易云资源地址无效");
        }
        return url.newBuilder().scheme("https").build();
    }
}
