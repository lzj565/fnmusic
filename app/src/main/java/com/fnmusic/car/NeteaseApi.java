package com.fnmusic.car;

import java.io.IOException;
import okhttp3.HttpUrl;
import okhttp3.Call;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONObject;

final class NeteaseApi {
    static final String DEFAULT_GATEWAY = "https://fnmusic.lzja.cc/netease-api/";
    private static final RequestBody EMPTY = RequestBody.create(null, new byte[0]);
    private final HttpUrl base;

    NeteaseApi(String address) {
        String value = address.trim();
        HttpUrl parsed = HttpUrl.parse(value);
        base = parsed == null || parsed.encodedPath().endsWith("/")
                ? parsed : parsed.newBuilder().addPathSegment("").build();
        if (base == null || !base.isHttps() || !base.username().isEmpty()
                || !base.password().isEmpty() || base.query() != null || base.fragment() != null) {
            throw new IllegalArgumentException("请输入完整的网关 HTTPS 地址");
        }
    }

    JSONObject request(String method, String path, String token) throws Exception {
        return request(method, path, token, null);
    }

    JSONObject request(String method, String path, String token, Cancellation cancellation) throws Exception {
        HttpUrl url = base.resolve(path.substring(1));
        Request.Builder request = new Request.Builder().url(url).header("Accept", "application/json")
                .method(method, "POST".equals(method) ? EMPTY : null);
        if (!token.isEmpty()) request.header("Authorization", "Bearer " + token);
        Call call = HttpClients.get().apiClient().newCall(request.build());
        if (cancellation != null) cancellation.attach(call);
        try (Response response = call.execute()) {
            ResponseBody body = response.body();
            JSONObject data = body == null ? new JSONObject() : new JSONObject(body.string());
            if (!response.isSuccessful()) {
                throw new Failure(response.code(), data.optString("message", "网关请求失败"));
            }
            return data;
        }
    }

    static final class Cancellation {
        private boolean cancelled;
        private Call call;

        synchronized void attach(Call call) {
            this.call = call;
            if (cancelled) call.cancel();
        }

        synchronized void cancel() {
            cancelled = true;
            if (call != null) call.cancel();
        }
    }

    static final class Failure extends IOException {
        final int status;

        Failure(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
