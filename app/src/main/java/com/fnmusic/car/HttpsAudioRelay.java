package com.fnmusic.car;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.Call;
import okhttp3.Response;

final class HttpsAudioRelay {
    private static final int MAX_HEADER = 8192;
    private static final int MAX_CLIENTS = 4;
    private final ServerSocket server;
    private final Set<Socket> clients = new HashSet<>();
    private final Set<Call> activeCalls = new HashSet<>();
    private final ExecutorService requests = Executors.newFixedThreadPool(MAX_CLIENTS);
    private volatile String currentRoute = "";
    private StreamCache.Factory currentCache;
    private volatile String lastError = "";

    String error() { return lastError; }
    private MusicApi currentSource;
    private String currentPath = "";
    private volatile boolean closed;

    HttpsAudioRelay() throws IOException {
        server = new ServerSocket(0, MAX_CLIENTS, InetAddress.getByName("127.0.0.1"));
        Thread acceptThread = new Thread(this::accept, "FnMusic audio relay");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    HttpsAudioRelay(MusicApi source, String streamPath) throws IOException {
        this();
        mount(source, streamPath);
    }

    String mount(MusicApi source, String streamPath) throws IOException {
        return mount(source, streamPath, null);
    }

    synchronized String mount(MusicApi source, String streamPath, StreamCache.Factory cache) throws IOException {
        if (closed) throw new IOException("Relay closed");
        if (source == null || !source.base.startsWith("https://")) throw new IOException("HTTPS required");
        resetStreams();
        currentSource = source;
        currentCache = cache;
        lastError = "";
        currentPath = streamPath;
        currentRoute = "/" + UUID.randomUUID();
        return url();
    }

    synchronized void resetStreams() {
        currentRoute = "";
        currentSource = null;
        currentCache = null;
        currentPath = "";
        synchronized (clients) {
            for (Call call : activeCalls) call.cancel();
            activeCalls.clear();
            for (Socket client : clients) {
                try { client.close(); } catch (IOException ignored) {}
            }
            clients.clear();
        }
    }

    synchronized String url() {
        return "http://127.0.0.1:" + server.getLocalPort() + currentRoute;
    }

    private void accept() {
        while (!closed) {
            try {
                Socket socket = server.accept();
                synchronized (clients) {
                    if (closed || clients.size() >= MAX_CLIENTS) {
                        socket.close();
                        continue;
                    }
                    clients.add(socket);
                    requests.execute(() -> serve(socket));
                }
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(4000);
            socket.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream rawOut = socket.getOutputStream();
            OutputStream out = new BufferedOutputStream(rawOut);
            String[] request = readLine(in).split(" ", 3);

            final String expectedRoute;
            final MusicApi source;
            final String streamPath;
            final StreamCache.Factory cache;
            synchronized (this) {
                expectedRoute = currentRoute;
                source = currentSource;
                streamPath = currentPath;
                cache = currentCache;
            }

            if (request.length != 3 || expectedRoute.isEmpty() || source == null
                    || !expectedRoute.equals(request[1])
                    || !("GET".equals(request[0]) || "HEAD".equals(request[0]))) {
                reply(out, "404 Not Found", new String[]{"Content-Length: 0"});
                return;
            }
            String range = null;
            int bytes = 0;
            String line;
            while (!(line = readLine(in)).isEmpty()) {
                bytes += line.length();
                if (bytes > MAX_HEADER) throw new IOException("Header too large");
                if (line.regionMatches(true, 0, "Range:", 0, 6)) range = line.substring(6).trim();
            }
            if (range != null && !range.matches("bytes=(?:[0-9]+-[0-9]*|-[0-9]+)")) {
                reply(out, "416 Range Not Satisfiable", new String[]{"Content-Length: 0"});
                return;
            }
            new Transfer(expectedRoute, source, streamPath, cache).send(request[0], range, out, rawOut);
        } catch (IOException ignored) {
            // The local player can close the socket at any point, especially when seeking.
        } finally {
            synchronized (clients) { clients.remove(client); }
        }
    }

    private final class Transfer {
        final String route, path;
        final MusicApi source;
        final StreamCache.Factory cache;
        final long started = System.nanoTime();
        StreamCache copy;
        long offset, end, total, sent;
        String validator;
        boolean headersSent;

        Transfer(String route, MusicApi source, String path, StreamCache.Factory cache) {
            this.route = route;
            this.source = source;
            this.path = path;
            this.cache = cache;
        }

        boolean active() { return !closed && route.equals(currentRoute); }

        void fail(String reason) {
            synchronized (HttpsAudioRelay.this) {
                if (active()) lastError = reason;
            }
        }

        void send(String method, String range, OutputStream out, OutputStream audioOut) throws IOException {
            try {
                for (int attempt = 0; attempt < 2 && active(); attempt++) {
                    Call call;
                    try {
                        call = headersSent
                                ? source.newMediaCall(path, method, "bytes=" + (offset + sent) + "-" + end,
                                        12000, validator)
                                : source.newMediaCall(path, method, range, 12000);
                    } catch (Exception e) {
                        fail(NasNetwork.reason(e));
                        break;
                    }
                    synchronized (clients) {
                        if (!active()) return;
                        activeCalls.add(call);
                    }
                    boolean localWrite = false;
                    try (Response remote = call.execute()) {
                        if (!active()) return;
                        int status = remote.code();
                        if (!source.isNetease() && attempt == 0 && NasNetwork.retryStatus(remote)) continue;
                        if (status != 200 && status != 206 && status != 416) {
                            fail(status == 401 ? "音乐会话已失效，请重新登录" : "音频请求失败（HTTP " + status + "）");
                            break;
                        }
                        if (headersSent) {
                            // Never splice a replacement file or a server's full 200 into a partial stream.
                            if (status != 206 || !validator.equals(remote.header("ETag"))
                                    || !("bytes " + (offset + sent) + "-" + end + "/" + total)
                                            .equals(remote.header("Content-Range"))
                                    || remote.body().contentLength() != end - offset + 1 - sent) {
                                fail("音频续传响应不匹配，请重新播放");
                                return;
                            }
                        } else {
                            if (status != 416 && method.equals("GET") && !source.isNetease()) {
                                inspect(remote, range);
                            }
                            localWrite = true;
                            forwardHeaders(out, remote);
                            headersSent = true;
                            localWrite = false;
                            if ("HEAD".equals(method) || status == 416) return;
                        }
                        InputStream audio = remote.body().byteStream();
                        byte[] buffer = new byte[16384];
                        int count;
                        while (active() && (count = audio.read(buffer)) != -1) {
                            if (sent == 0 && !source.isNetease()) NasNetwork.timing("audio first-byte", started);
                            localWrite = true;
                            audioOut.write(buffer, 0, count);
                            localWrite = false;
                            sent += count;
                            if (copy != null) copy.offer(buffer, count);
                        }
                        if (!active()) return;
                        if (total > 0 && sent != end - offset + 1) throw new EOFException();
                        if (copy != null) {
                            copy.finish();
                            copy = null;
                        }
                        return;
                    } catch (IOException e) {
                        if (!active() || call.isCanceled() || localWrite) return;
                        // HTTP/2 stream resets can surface as plain IOException. Once the
                        // response started, only a validated If-Range continuation is safe.
                        boolean transientError = headersSent ? !TlsProblem.isTls(e)
                                && !Thread.currentThread().isInterrupted() : NasNetwork.transientFailure(e);
                        if (attempt == 0 && !source.isNetease() && transientError
                                && (!headersSent || validator != null && offset + sent <= end)) continue;
                        fail(e instanceof ProtocolException ? "音频响应不完整或格式异常" : NasNetwork.reason(e));
                        NasNetwork.failure("audio-stream", e);
                        break;
                    } finally {
                        synchronized (clients) { activeCalls.remove(call); }
                    }
                }
                if (!headersSent && active()) reply(out, "502 Bad Gateway", new String[]{"Content-Length: 0"});
            } finally {
                if (copy != null) copy.abort();
            }
        }

        void inspect(Response response, String range) throws ProtocolException {
            String mime = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
            if (mime.startsWith("text/") || mime.startsWith("application/json")) {
                throw new ProtocolException("Not audio");
            }
            long length = response.body().contentLength();
            if (response.code() == 206) {
                String value = response.header("Content-Range", "");
                if (value.matches("bytes [0-9]+-[0-9]+/[*]")) return;
                if (!value.matches("bytes [0-9]+-[0-9]+/[0-9]+")) throw new ProtocolException("Missing range");
                String[] parts = value.substring(6).split("[-/]");
                try {
                    offset = Long.parseLong(parts[0]);
                    end = Long.parseLong(parts[1]);
                    total = Long.parseLong(parts[2]);
                    if (range != null) {
                        String[] bounds = range.substring(6).split("-", -1);
                        long requested = bounds[0].isEmpty()
                                ? Math.max(0, total - Long.parseLong(bounds[1])) : Long.parseLong(bounds[0]);
                        if (requested != offset || !bounds[0].isEmpty() && !bounds[1].isEmpty()
                                && end > Long.parseLong(bounds[1])) throw new ProtocolException("Wrong range");
                    }
                } catch (NumberFormatException e) {
                    throw new ProtocolException("Range overflow");
                }
                if (end < offset || end >= total || length >= 0 && length != end - offset + 1) {
                    throw new ProtocolException("Invalid range");
                }
            } else if (length > 0 && response.header("Content-Range") == null) {
                total = length;
                end = length - 1;
            } else return;
            String tag = response.header("ETag");
            if (tag != null && tag.matches("\"[^\"]*\"")) validator = tag;
            if (cache != null && offset == 0 && end == total - 1 && length == total
                    && (range == null || range.equals("bytes=0-")) && AudioCache.audioType(mime)) {
                try {
                    copy = cache.begin(total);
                } catch (RuntimeException error) {
                    NasNetwork.failure("audio-cache-start", error);
                }
            }
        }
    }

    private static void forwardHeaders(OutputStream out, Response remote) throws IOException {
        int status = remote.code();
        String[] names = status == 416 ? new String[]{"Content-Range"} :
                new String[]{"Content-Length", "Content-Type", "Content-Range", "Accept-Ranges"};
        ArrayList<String> headers = new ArrayList<>();
        for (String name : names) {
            String value = remote.header(name);
            if (value != null && value.indexOf('\r') < 0 && value.indexOf('\n') < 0)
                headers.add(name + ": " + value);
        }
        if (status == 416) headers.add("Content-Length: 0");
        reply(out, status == 206 ? "206 Partial Content" : status == 416 ? "416 Range Not Satisfiable" : "200 OK",
                headers.toArray(new String[0]));
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int c = in.read(); c != -1 && line.size() < MAX_HEADER; c = in.read()) {
            if (c == '\n') return line.toString("US-ASCII");
            if (c != '\r') line.write(c);
        }
        throw new IOException("Invalid request header");
    }

    private static void reply(OutputStream out, String status, String[] headers) throws IOException {
        StringBuilder response = new StringBuilder("HTTP/1.1 ").append(status).append("\r\nConnection: close\r\n");
        for (String header : headers) response.append(header).append("\r\n");
        response.append("\r\n");
        out.write(response.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    void close() {
        closed = true;
        resetStreams();
        try { server.close(); } catch (IOException ignored) {}
        requests.shutdownNow();
    }
}
