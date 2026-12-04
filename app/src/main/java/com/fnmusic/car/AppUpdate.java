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
import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class AppUpdate {
    private static final String BASE = "https://alist.lzja.cc:3000/d/apk/cjmusic/";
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

    static String latest() throws Exception {
        Request request = new Request.Builder()
                .url(BASE + "version.txt")
                .header("Cache-Control", "no-cache")
                .build();
        try (Response response = HttpClients.get().apiClient().newCall(request).execute()) {
            int status = response.code();
            if (status == 401 || status == 403)
                throw new UpdateError("更新文件需要授权（HTTP " + status + "）。");
            if (status >= 300 && status < 400)
                throw new UpdateError("更新地址返回跳转，请检查该地址是否直接提供版本文件。");
            if (status != 200) throw new UpdateError("更新服务器返回 HTTP " + status + "。");
            String contentType = response.header("Content-Type");
            if (contentType != null && contentType.startsWith("text/html"))
                throw new UpdateError("更新地址返回网页，请检查文件直链。");
            ResponseBody body = response.body();
            if (body == null) throw new UpdateError("版本文件为空。");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = body.byteStream()) {
                byte[] buffer = new byte[64];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > 128) throw new UpdateError("版本文件应只包含一行版本号。");
                    bytes.write(buffer, 0, count);
                }
            }
            return parseVersion(bytes.toByteArray());
        }
    }

    static File download(Context context, String version, ProgressListener progress, CancelHandle cancel)
            throws Exception {
        String url = downloadUrl(version);
        File dir = updateDirectory(context);
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            throw new UpdateError("无法创建更新下载目录。");
        }
        cleanupOldUpdates(dir);
        File target = new File(dir, "cjmusic_" + version + ".apk");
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
            verifyApk(context, temp, version);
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
    private static void verifyApk(Context context, File apk, String expectedVersion) throws UpdateError {
        PackageManager pm = context.getPackageManager();
        PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        if (archive == null || archive.packageName == null) {
            throw new UpdateError("下载的文件不是有效的 Android 安装包。");
        }
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new UpdateError("安装包包名不匹配（" + archive.packageName + "）。");
        }
        if (expectedVersion != null && archive.versionName != null
                && valid(archive.versionName) && compare(archive.versionName, expectedVersion) != 0) {
            throw new UpdateError("安装包版本与预期不一致（" + archive.versionName + "）。");
        }
        try {
            PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            if (archive.versionCode < installed.versionCode) {
                throw new UpdateError("安装包内部版本号低于当前版本。");
            }
            if (!sameSignatures(installed.signatures, archive.signatures)) {
                throw new UpdateError("安装包签名与当前应用不一致，已拒绝安装。");
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // Current package always exists on device.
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

    static String parseVersion(byte[] bytes) throws UpdateError {
        String version = new String(bytes, StandardCharsets.UTF_8).trim();
        if (version.startsWith("\uFEFF")) version = version.substring(1).trim();
        if (version.startsWith("<")) throw new UpdateError("更新地址返回网页，请检查文件直链。");
        if (!valid(version)) throw new UpdateError("版本文件应只包含一行版本号，例如 0.2.0。");
        return version;
    }

    static final class UpdateError extends IOException {
        UpdateError(String message) { super(message); }
    }

    static final class Versions {
        final String installed;
        final String latest;
        final boolean newer;

        Versions(String installed, String latest) {
            this.installed = installed;
            this.latest = latest;
            newer = compare(latest, installed) > 0;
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

    static String downloadUrl(String version) {
        if (!valid(version)) throw new IllegalArgumentException("版本号格式不正确");
        return BASE + "cjmusic_" + version + ".apk";
    }

    private static boolean valid(String version) {
        return version != null && version.matches("[0-9]{1,9}(\\.[0-9]{1,9}){2}");
    }
}
