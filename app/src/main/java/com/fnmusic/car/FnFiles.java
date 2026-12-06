package com.fnmusic.car;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import okhttp3.Call;
import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

final class FnFiles {
    private static final String DAV = "DAV:";
    private static final long MAX_DIRECTORY_BYTES = 8L * 1024 * 1024;
    private static final RequestBody DIRECTORY_QUERY = RequestBody.create(
            MediaType.get("application/xml; charset=utf-8"),
            "<propfind xmlns=\"DAV:\"><prop><resourcetype/><getcontentlength/>"
                    + "</prop></propfind>");

    final HttpUrl root;
    private final String authorization;
    private final OkHttpClient client;

    FnFiles(HttpUrl root, String user, String password) {
        this.root = root;
        authorization = Credentials.basic(user, password, java.nio.charset.StandardCharsets.UTF_8);
        client = HttpClients.get().mediaClient(30000);
    }

    static HttpUrl endpoint(String address) {
        HttpUrl url = HttpUrl.parse(address.trim());
        if (url == null || !url.encodedUsername().isEmpty() || !url.encodedPassword().isEmpty()
                || url.query() != null || url.fragment() != null) {
            throw new IllegalArgumentException("请输入完整的 WebDAV HTTP 或 HTTPS 地址");
        }
        return url.encodedPath().endsWith("/") ? url : url.newBuilder().addPathSegment("").build();
    }

    private Request.Builder request(HttpUrl url) {
        return new Request.Builder().url(url).header("Authorization", authorization)
                .header("Accept-Encoding", "identity");
    }

    Call listing(HttpUrl folder) {
        return client.newCall(request(folder).header("Depth", "1")
                .method("PROPFIND", DIRECTORY_QUERY).build());
    }

    Call download(HttpUrl file) {
        return client.newCall(request(file).build());
    }

    static ResponseBody body(Response response, int expected) throws IOException {
        int status = response.code();
        if (status == 401) throw new IOException("WebDAV 验证失败，请检查密码和认证方式");
        if (status == 403) throw new IOException("当前账号没有此文件的访问权限");
        if (status != expected || response.body() == null) {
            throw new IOException("WebDAV 返回 HTTP " + status + "，请检查服务地址和权限");
        }
        return response.body();
    }

    static List<Item> readDirectory(Response response, HttpUrl folder) throws Exception {
        ResponseBody body = body(response, 207);
        okio.BufferedSource source = body.source();
        if (source.request(MAX_DIRECTORY_BYTES + 1)) throw new IOException("目录列表过大");
        try (InputStream input = source.inputStream()) {
            return parseDirectory(folder, input);
        }
    }

    static List<Item> parseDirectory(HttpUrl folder, InputStream input) throws Exception {
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(true);
        XmlPullParser xml = factory.newPullParser();
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        xml.setInput(input, null);
        xml.nextTag();
        xml.require(XmlPullParser.START_TAG, DAV, "multistatus");
        Map<HttpUrl, Item> children = new LinkedHashMap<>();
        while (xml.nextTag() == XmlPullParser.START_TAG) {
            if (!tag(xml, "response")) {
                skip(xml);
                continue;
            }
            Item item = readItem(xml, folder);
            if (item != null) children.put(item.url, item);
        }
        return new ArrayList<>(children.values());
    }

    private static Item readItem(XmlPullParser xml, HttpUrl folder) throws Exception {
        String href = null;
        Properties properties = null;
        while (xml.nextTag() == XmlPullParser.START_TAG) {
            if (tag(xml, "href")) href = xml.nextText().trim();
            else if (tag(xml, "propstat")) {
                Properties group = readProperties(xml);
                if (group.success) {
                    if (properties == null) properties = group;
                    else {
                        properties.directory |= group.directory;
                        if (group.size >= 0) properties.size = group.size;
                    }
                }
            } else skip(xml);
        }
        if (href == null || properties == null) return null;
        HttpUrl url = folder.resolve(href);
        if (url == null || !url.scheme().equals(folder.scheme()) || !url.host().equals(folder.host())
                || url.port() != folder.port() || url.query() != null || url.fragment() != null
                || !url.encodedUsername().isEmpty() || !url.encodedPassword().isEmpty()) return null;
        List<String> parent = folder.pathSegments();
        List<String> path = url.pathSegments();
        int depth = parent.size() - 1;
        int length = path.size() - (path.get(path.size() - 1).isEmpty() ? 1 : 0);
        if (length != depth + 1 || !parent.subList(0, depth).equals(path.subList(0, depth))) return null;
        String name = path.get(depth);
        if (name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(0) >= 0) {
            return null;
        }
        if (properties.directory && !url.encodedPath().endsWith("/")) {
            url = url.newBuilder().addPathSegment("").build();
        }
        return new Item(url, name, properties.directory, properties.size);
    }

    private static Properties readProperties(XmlPullParser xml) throws Exception {
        Properties result = new Properties();
        while (xml.nextTag() == XmlPullParser.START_TAG) {
            if (tag(xml, "status")) {
                result.success = xml.nextText().trim().matches("HTTP/\\S+ 200(?:\\s.*)?");
            } else if (tag(xml, "prop")) {
                while (xml.nextTag() == XmlPullParser.START_TAG) {
                    if (tag(xml, "resourcetype")) {
                        while (xml.nextTag() == XmlPullParser.START_TAG) {
                            if (tag(xml, "collection")) result.directory = true;
                            skip(xml);
                        }
                    } else if (tag(xml, "getcontentlength")) {
                        try { result.size = Long.parseLong(xml.nextText().trim()); }
                        catch (NumberFormatException ignored) {}
                    } else skip(xml);
                }
            } else skip(xml);
        }
        return result;
    }

    private static boolean tag(XmlPullParser xml, String name) {
        return DAV.equals(xml.getNamespace()) && name.equals(xml.getName());
    }

    private static void skip(XmlPullParser xml) throws Exception {
        int depth = xml.getDepth();
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.getEventType() == XmlPullParser.END_TAG && xml.getDepth() == depth) return;
        }
        throw new IOException("WebDAV 目录响应不完整");
    }

    private static final class Properties {
        boolean success;
        boolean directory;
        long size = -1;
    }

    static final class Item {
        final HttpUrl url;
        final String name;
        final boolean directory;
        final long size;

        Item(HttpUrl url, String name, boolean directory, long size) {
            this.url = url;
            this.name = name;
            this.directory = directory;
            this.size = size;
        }
    }
}
