package com.fnmusic.car;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.Call;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class HttpsAudioRelay {
    private static final int MAX_HEADER = 8192;
    private static final int MAX_CLIENTS = 4;
    private final ServerSocket server;
    private final Set<Socket> clients = new HashSet<>();
    private final Set<Call> activeCalls = new HashSet<>();
    private final ExecutorService requests = Executors.newFixedThreadPool(MAX_CLIENTS);
    private String currentRoute = "";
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

    synchronized String mount(MusicApi source, String streamPath) throws IOException {
        if (closed) throw new IOException("Relay closed");
        if (source == null || !source.base.startsWith("https://")) throw new IOException("HTTPS required");
        resetStreams();
        currentSource = source;
        currentPath = streamPath;
        currentRoute = "/" + UUID.randomUUID();
        return url();
    }

    synchronized void resetStreams() {
        currentRoute = "";
        currentSource = null;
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
        Call call = null;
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
            synchronized (this) {
                expectedRoute = currentRoute;
                source = currentSource;
                streamPath = currentPath;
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
            call = source.newMediaCall(streamPath, request[0], range, 12000);
            synchronized (clients) {
                if (closed || !expectedRoute.equals(currentRoute)) {
                    call.cancel();
                    return;
                }
                activeCalls.add(call);
            }
            try (Response remote = call.execute()) {
                int status = remote.code();
                if (status != 200 && status != 206 && status != 416) {
                    reply(out, "502 Bad Gateway", new String[]{"Content-Length: 0"});
                    return;
                }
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
                if ("HEAD".equals(request[0]) || status == 416) return;
                ResponseBody body = remote.body();
                if (body == null) return;
                try (InputStream audio = body.byteStream()) {
                    byte[] buffer = new byte[16384];
                    int count;
                    while (!closed && expectedRoute.equals(currentRoute)
                            && (count = audio.read(buffer)) != -1) {
                        rawOut.write(buffer, 0, count);
                    }
                    rawOut.flush();
                }
            }
        } catch (Exception ignored) {
            // Socket closure signals playback failure or cancellation to MediaPlayer.
        } finally {
            synchronized (clients) {
                if (call != null) activeCalls.remove(call);
                clients.remove(client);
            }
        }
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
