package com.fnmusic.car;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;
import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class AppUpdate {
    private static final String BASE = "https://fnmusic.lzja.cc/downloads/";
    private static final long MAX_APK_BYTES = 128L * 1024 * 1024;

    interface ProgressListener {
        void onProgress(long downloaded, long total);
    }

    static final class CancelHandle {
        private Call activeCall;
        private volatile boolean cancelled;

        synchronized void bind(Call call) {
            if (cancelled) call.cancel();
            else activeCall = call;
        }

        synchronized void cancel() {
            cancelled = true;
            if (activeCall != null) activeCall.cancel();
        }

        boolean isCancelled() { return cancelled; }
    }

    static Release latest() throws Exception {
        Request request = new Request.Builder()
                .url(BASE + "latest.json")
                .header("Cache-Control", "no-cache")
                .build();
        try (Response response = HttpClients.get().apiClient().newCall(request).execute()) {
            int status = response.code();
            if (status == 401 || status == 403)
                throw new UpdateError("更新文件需要授权（HTTP " + status + "）。");
            if (status >= 300 && status < 400)
                throw new UpdateError("更新地址返回跳转，请检查该地址是否直接提供更新清单。");
            if (status != 200) throw new UpdateError("更新服务器返回 HTTP " + status + "。");
            String contentType = response.header("Content-Type");
            if (contentType != null && contentType.startsWith("text/html"))
                throw new UpdateError("更新地址返回网页，请检查文件直链。");
            ResponseBody body = response.body();
            if (body == null) throw new UpdateError("更新清单为空。");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = body.byteStream()) {
                byte[] buffer = new byte[64];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > 4096) throw new UpdateError("更新清单体积异常。");
                    bytes.write(buffer, 0, count);
                }
            }
            return parseRelease(bytes.toByteArray());
        }
    }

    static File download(Context context, Release release, ProgressListener progress, CancelHandle cancel)
            throws Exception {
        String url = release.downloadUrl();
        File dir = updateDirectory(context);
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            throw new UpdateError("无法创建更新下载目录。");
        }
        cleanupOldUpdates(dir);
        File target = new File(dir, release.apk);
        File temp = new File(dir, target.getName() + ".part");
        Request request = new Request.Builder()
                .url(url)
                .header("Accept-Encoding", "identity")
                .build();
        Call call = HttpClients.get().updateClient().newCall(request);
        if (cancel != null) cancel.bind(call);
        try (Response response = call.execute()) {
            int status = response.code();
            if (status == 401 || status == 403)
                throw new UpdateError("安装包下载需要授权（HTTP " + status + "）。");
            if (status != 200) throw new UpdateError("安装包下载失败（HTTP " + status + "）。");
            String contentType = response.header("Content-Type");
            if (contentType != null && contentType.startsWith("text/html"))
                throw new UpdateError("安装包地址返回网页，请检查直链。");
            ResponseBody body = response.body();
            if (body == null) throw new UpdateError("安装包响应为空。");
            long total = body.contentLength();
            if (total > MAX_APK_BYTES) throw new UpdateError("安装包体积异常，已中止下载。");
            long downloaded = 0;
            try (InputStream input = body.byteStream(); FileOutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[16384];
                int count;
                long lastReport = 0;
                while ((count = input.read(buffer)) != -1) {
                    if (cancel != null && cancel.isCancelled()) throw new UpdateError("已取消下载。");
                    downloaded += count;
                    if (downloaded > MAX_APK_BYTES) throw new UpdateError("安装包体积超出限制。");
                    output.write(buffer, 0, count);
                    long now = System.currentTimeMillis();
                    if (progress != null && (now - lastReport >= 120 || downloaded == total)) {
                        lastReport = now;
                        progress.onProgress(downloaded, total);
                    }
                }
            }
            if (total > 0 && downloaded != total) {
                throw new UpdateError("安装包下载不完整，请重试。");
            }
            verifyApk(context, temp, release);
            if (target.exists()) target.delete();
            if (!temp.renameTo(target)) throw new UpdateError("无法保存校验后的安装包。");
            if (Build.VERSION.SDK_INT < 24) {
                dir.setExecutable(true, false);
                target.setReadable(true, false);
            }
            return target;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    static Intent installIntent(Context context, File apk) {
        Uri uri = Build.VERSION.SDK_INT >= 24
                ? UpdateFileProvider.uriFor(context, apk)
                : Uri.fromFile(apk);
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 24) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        return intent;
    }

    static File updateDirectory(Context context) {
        File external = context.getExternalCacheDir();
        File root = external != null ? external : context.getCacheDir();
        return root == null ? null : new File(root, "updates");
    }

    static void cleanup(Context context) {
        cleanupOldUpdates(updateDirectory(context));
    }

    private static void cleanupOldUpdates(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile() && (file.getName().endsWith(".apk") || file.getName().endsWith(".part"))) {
                file.delete();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void verifyApk(Context context, File apk, Release release) throws UpdateError {
        PackageManager pm = context.getPackageManager();
        PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        if (archive == null || archive.packageName == null) {
            throw new UpdateError("下载的文件不是有效的 Android 安装包。");
        }
        String expected = context.getPackageName();
        if (!expected.equals(archive.packageName)) {
            throw new UpdateError("安装包包名不匹配（" + archive.packageName + "）。");
        }
        if (!release.version.equals(archive.versionName)) {
            throw new UpdateError("安装包版本与预期不一致（" + archive.versionName + "）。");
        }
        try {
            PackageInfo host = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            if (!sameSignatures(host.signatures, archive.signatures)) {
                throw new UpdateError("安装包签名与当前应用不一致，已拒绝安装。");
            }
        } catch (PackageManager.NameNotFoundException error) {
            throw new UpdateError("无法校验应用签名。");
        }
        try {
            PackageInfo installed = pm.getPackageInfo(expected, 0);
            if (archive.versionCode <= installed.versionCode) {
                throw new UpdateError("安装包内部版本号未高于当前版本。");
            }
        } catch (PackageManager.NameNotFoundException notInstalled) {
            throw new UpdateError("无法读取当前应用版本。");
        }
    }

    private static boolean sameSignatures(Signature[] left, Signature[] right) {
        if (left == null || right == null || left.length == 0 || left.length != right.length) return false;
        Set<String> expected = new HashSet<>();
        for (Signature s : left) expected.add(Arrays.toString(s.toByteArray()));
        for (Signature s : right) {
            if (!expected.contains(Arrays.toString(s.toByteArray()))) return false;
        }
        return true;
    }

    static Release parseRelease(byte[] bytes) throws UpdateError {
        String json = new String(bytes, StandardCharsets.UTF_8).trim();
        if (json.startsWith("\uFEFF")) json = json.substring(1).trim();
        try {
            JSONObject manifest = new JSONObject(json);
            Object version = manifest.opt("version");
            Object apk = manifest.opt("apk");
            if (version instanceof String && valid((String) version)
                    && apk instanceof String && ((String) apk).matches("[A-Za-z0-9_-][A-Za-z0-9._-]*\\.apk")) {
                return new Release((String) version, (String) apk);
            }
        } catch (JSONException ignored) {
            // Invalid manifests use the same error as invalid fields.
        }
        throw new UpdateError("更新清单格式不正确。");
    }

    static final class Release {
        final String version;
        final String apk;
        private Release(String version, String apk) {
            this.version = version;
            this.apk = apk;
        }

        String downloadUrl() {
            return BASE + apk;
        }
    }

    static final class UpdateError extends IOException {
        UpdateError(String message) { super(message); }
    }

    static final class Versions {
        final String installed;
        final Release latest;
        final boolean newer;

        Versions(String installed, Release latest) {
            this.installed = installed;
            this.latest = latest;
            newer = compare(latest.version, installed) > 0;
        }
    }

    static int compare(String left, String right) {
        if (!valid(left) || !valid(right)) throw new IllegalArgumentException("版本号格式不正确");
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        for (int i = 0; i < a.length; i++) {
            int comparison = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
            if (comparison != 0) return comparison;
        }
        return 0;
    }

    private static boolean valid(String version) {
        return version != null && version.matches("[0-9]{1,9}(\\.[0-9]{1,9}){2}");
    }
}
