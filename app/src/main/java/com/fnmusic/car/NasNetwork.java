package com.fnmusic.car;

import java.io.EOFException;
import java.io.IOException;
import java.net.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.Response;

/** Request diagnostics intentionally omit URLs, headers, exception text and account data. */
final class NasNetwork extends EventListener {
    private static final Logger LOG = Logger.getLogger("FnMusicNetwork");
    private final long start = System.nanoTime();
    private long dns, connect, tls;
    private final String kind;

    NasNetwork(String kind) { this.kind = kind; }

    static boolean retryStatus(Response response) {
        int status = response.code();
        return (status == 502 || status == 503 || status == 504) && response.header("Retry-After") == null;
    }

    static boolean transientFailure(IOException e) {
        return !Thread.currentThread().isInterrupted() && !TlsProblem.isTls(e)
                && (e instanceof SocketException || e instanceof SocketTimeoutException
                || e instanceof EOFException || e instanceof UnknownHostException);
    }

    static String reason(Throwable e) {
        if (TlsProblem.isTls(e)) return TlsProblem.reason(e);
        if (e instanceof UnknownHostException) return "无法解析 NAS 域名，请检查 DNS 和网络";
        if (e instanceof SocketTimeoutException) return "NAS 连接或读取超时";
        if (e instanceof ConnectException) return "无法连接 NAS，请检查地址和端口";
        if (e instanceof SocketException || e instanceof EOFException) return "NAS 连接中断";
        return "无法读取 NAS 响应，请检查网络和地址";
    }

    static void failure(String phase, Throwable e) {
        LOG.warning(phase + " failure=" + e.getClass().getSimpleName());
    }

    static void timing(String phase, long since) {
        LOG.info(phase + " " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since) + " ms");
    }

    @Override public void dnsStart(Call call, String host) { dns = System.nanoTime(); }
    @Override public void dnsEnd(Call call, String host, java.util.List<InetAddress> addresses) {
        timing(kind + " dns", dns);
    }
    @Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
        connect = System.nanoTime();
    }
    @Override public void secureConnectStart(Call call) { tls = System.nanoTime(); }
    @Override public void secureConnectEnd(Call call, Handshake handshake) { timing(kind + " tls", tls); }
    @Override public void connectionAcquired(Call call, Connection connection) {
        timing(kind + (connect == 0 ? " pooled" : " connected"), start);
    }
    @Override public void responseHeadersEnd(Call call, Response response) {
        timing(kind + " headers HTTP " + response.code(), start);
    }
    @Override public void callFailed(Call call, IOException e) {
        if (!call.isCanceled()) failure(kind, e);
    }
}
