package com.fnmusic.car;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.text.format.Formatter;
import android.widget.*;
import android.text.InputType;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebStorage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class FilesActivity extends Activity {
    private static final int PICK_FOLDER = 12;
    private static String sessionToken = "";
    private static String sessionPassword = "";

    static void rememberSession(String token, String password) {
        sessionToken = token;
        sessionPassword = password;
    }

    static void clearSession() {
        rememberSession("", "");
        try {
            CookieManager cookies = CookieManager.getInstance();
            if (Build.VERSION.SDK_INT >= 21) cookies.removeAllCookies(null);
            else cookies.removeAllCookie();
            WebStorage.getInstance().deleteAllData();
        } catch (RuntimeException ignored) {
            // Some car units do not have a WebView provider installed.
        }
    }

    static void open(Activity host, MusicApi source, String user) {
        host.startActivity(new Intent(host, FilesActivity.class)
                .putExtra("address", source.base).putExtra("user", user));
    }

    static File downloads(android.content.Context activity) {
        File external = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        return external != null ? external : new File(activity.getFilesDir(), "downloads");
    }
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Entry> parents = new ArrayList<>();
    private final List<Entry> entries = new ArrayList<>();
    private ArrayAdapter<String> rows;
    private TextView location;
    private ListView list;
    private Entry folder;
    private File root;
    private Uri tree;
    private int revision;
    private Button storageAction;
    private Button newFolder;
    private FrameLayout fileContent;
    private WebView desktop;
    private HttpUrl nas;
    private boolean relay;
    private boolean showingDesktop;
    private String user;
    private String password;
    private String endpointKey;
    private HttpUrl endpoint;
    private FnFiles remote;
    private boolean showingRemote;
    private boolean destroyed;
    private Call activeListing;
    private Call activeDownload;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        int inset = (int) (12 * getResources().getDisplayMetrics().density);
        screen.setPadding(inset, inset, inset, inset);
        LinearLayout actions = new LinearLayout(this);
        HorizontalScrollView actionBar = new HorizontalScrollView(this);
        actionBar.setHorizontalScrollBarEnabled(false);
        actionBar.addView(actions);
        screen.addView(actionBar);
        addButton(actions, "返回", this::onBackPressed);
        addButton(actions, "本地", this::showDownloads);
        addButton(actions, "飞牛", this::showDesktop);
        storageAction = addButton(actions, "选择文件夹", this::storageAction);
        newFolder = addButton(actions, "新建文件夹", () -> editName(null));
        location = new TextView(this);
        location.setTextSize(17);
        screen.addView(location);
        fileContent = new FrameLayout(this);
        screen.addView(fileContent, new LinearLayout.LayoutParams(-1, 0, 1));
        list = new ListView(this);
        fileContent.addView(list, new FrameLayout.LayoutParams(-1, -1));
        rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, row, position, id) -> {
            Entry selected = entries.get(position);
            if (selected.directory) {
                parents.add(folder);
                open(selected);
            } else {
                showActions(selected);
            }
        });
        list.setOnItemLongClickListener((parent, row, position, id) -> {
            showActions(entries.get(position));
            return true;
        });
        setContentView(screen);

        String address = getIntent().getStringExtra("address");
        user = getIntent().getStringExtra("user");
        android.content.SharedPreferences session = getSharedPreferences("session", MODE_PRIVATE);
        if (address == null || user == null || !address.equals(session.getString("address", ""))
                || !user.equals(session.getString("user", "")) || session.getString("token", "").isEmpty()) {
            finish();
            return;
        }
        password = sessionToken.equals(session.getString("token", "")) ? sessionPassword : "";
        nas = HttpUrl.get(address);
        relay = session.getBoolean("relay", false);
        HttpUrl defaultEndpoint = nas.newBuilder().encodedPath("/")
                .port(nas.isHttps() ? 5006 : 5005).build();
        endpointKey = "webdav:" + address + ":" + user;
        endpoint = FnFiles.endpoint(getPreferences(MODE_PRIVATE)
                .getString(endpointKey, defaultEndpoint.toString()));
        // Credentials entered at music login can only be reused with the default NAS endpoint.
        if (!endpoint.equals(defaultEndpoint)) password = "";
        showDownloads();
    }

    private Button addButton(LinearLayout bar, String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(view -> action.run());
        bar.addView(button);
        return button;
    }

    private void resetBrowser(boolean remoteTab) {
        showingRemote = remoteTab;
        showingDesktop = false;
        if (desktop != null) desktop.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
        storageAction.setText(remoteTab ? "连接设置" : "选择文件夹");
        newFolder.setVisibility(remoteTab ? View.GONE : View.VISIBLE);
        parents.clear();
        tree = null;
        folder = null;
        revision++;
        if (activeListing != null) activeListing.cancel();
        entries.clear();
        rows.clear();
    }

    private void showDownloads() {
        resetBrowser(false);
        try {
            root = downloads(this).getCanonicalFile();
            if (!root.isDirectory() && !root.mkdirs()) throw new IOException();
            open(new Entry("本地下载", true, 0, 0, root, null));
        } catch (IOException error) {
            location.setText("本地下载目录不可用");
        }
    }

    @SuppressWarnings("SetJavaScriptEnabled")
    private void showDesktop() {
        if (showingDesktop) return;
        resetBrowser(true);
        showingDesktop = true;
        storageAction.setText("WebDAV");
        location.setText("飞牛文件管理 · 登录后打开「文件管理」");
        list.setVisibility(View.GONE);
        if (desktop == null) {
            try { desktop = new WebView(this); }
            catch (RuntimeException error) {
                location.setText("系统网页组件不可用，可以尝试 WebDAV");
                return;
            }
            WebSettings settings = desktop.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setSupportMultipleWindows(false);
            settings.setSavePassword(false);
            if (Build.VERSION.SDK_INT >= 21) {
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
                CookieManager.getInstance().setAcceptThirdPartyCookies(desktop, false);
            }
            desktop.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    return !sameNas(HttpUrl.parse(url));
                }

                @android.annotation.TargetApi(24)
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return request.isForMainFrame() && !sameNas(HttpUrl.parse(request.getUrl().toString()));
                }

                @Override public void onReceivedError(WebView view, int code, String description, String url) {
                    if (showingDesktop) location.setText("无法打开飞牛页面 · " + description);
                }
            });
            desktop.setDownloadListener(this::downloadFromDesktop);
            fileContent.addView(desktop, new FrameLayout.LayoutParams(-1, -1));
            String url = nas.toString();
            if (relay) {
                String cookie = "mode=relay; Path=/; Secure; HttpOnly";
                if (Build.VERSION.SDK_INT >= 21) {
                    CookieManager.getInstance().setCookie(url, cookie, success -> {
                        if (!destroyed && desktop != null) desktop.loadUrl(url);
                    });
                    return;
                }
                CookieManager.getInstance().setCookie(url, cookie);
            }
            desktop.loadUrl(url);
        } else desktop.setVisibility(View.VISIBLE);
    }

    private boolean sameNas(HttpUrl url) {
        return url != null && url.scheme().equals(nas.scheme()) && url.host().equals(nas.host())
                && url.port() == nas.port() && url.encodedUsername().isEmpty() && url.encodedPassword().isEmpty();
    }

    private void downloadFromDesktop(String address, String userAgent, String disposition,
            String mime, long contentLength) {
        HttpUrl url = HttpUrl.parse(address);
        if (!sameNas(url)) {
            toast("当前下载链接无法保存，请在飞牛文件管理中选择单个文件下载");
            return;
        }
        String name = URLUtil.guessFileName(address, disposition, mime);
        if (!validName(name)) {
            toast("文件名无效");
            return;
        }
        Request.Builder request = new Request.Builder().url(url)
                .header("User-Agent", userAgent)
                .header("Accept-Encoding", "identity");
        String cookies = CookieManager.getInstance().getCookie(address);
        if (cookies != null && !cookies.isEmpty()) request.header("Cookie", cookies);
        String referrer = desktop.getUrl();
        if (referrer != null && sameNas(HttpUrl.parse(referrer))) request.header("Referer", referrer);
        Call call = HttpClients.get().mediaClient(30000).newCall(request.build());
        new AlertDialog.Builder(this).setTitle(name).setMessage("保存到「本地下载」")
                .setNegativeButton("取消", null)
                .setPositiveButton("下载", (dialog, which) -> download(call, name)).show();
    }

    private void showRemote() {
        resetBrowser(true);
        if (password.isEmpty() || user.isEmpty()) {
            location.setText("请连接飞牛 WebDAV");
            connect();
        } else {
            remote = new FnFiles(endpoint, user, password);
            open(new Entry(new FnFiles.Item(endpoint, "飞牛文件", true, -1)));
        }
    }

    private void storageAction() {
        if (showingDesktop) {
            showRemote();
        } else if (showingRemote) {
            connect();
        } else if (Build.VERSION.SDK_INT >= 21) {
            String saved = getPreferences(MODE_PRIVATE).getString("tree", "");
            if (saved.isEmpty()) chooseFolder();
            else new AlertDialog.Builder(this).setTitle("本地文件夹")
                    .setItems(new String[]{"打开已授权文件夹", "选择其他文件夹"},
                            (dialog, which) -> {
                                if (which == 0) openTree(Uri.parse(saved), 0);
                                else chooseFolder();
                            }).show();
        } else {
            try {
                resetBrowser(false);
                root = Environment.getExternalStorageDirectory().getCanonicalFile();
                open(new Entry("共享存储", true, 0, 0, root, null));
            } catch (IOException error) {
                location.setText("共享存储不可用");
            }
        }
    }

    private void connect() {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        EditText address = new EditText(this);
        address.setSingleLine(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(endpoint.toString());
        fields.addView(address);
        EditText secret = new EditText(this);
        secret.setSingleLine(true);
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setHint("飞牛密码");
        fields.addView(secret);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("飞牛 WebDAV")
                .setMessage("请在飞牛的「设置 → 文件共享协议」中启用 WebDAV，并允许当前账号访问文件。")
                .setView(fields).setNegativeButton("取消", null)
                .setPositiveButton("连接", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            HttpUrl url;
            try { url = FnFiles.endpoint(address.getText().toString()); }
            catch (IllegalArgumentException error) {
                address.setError(error.getMessage());
                return;
            }
            String entered = secret.getText().toString();
            if (entered.isEmpty() && (!url.equals(endpoint) || password.isEmpty())) {
                secret.setError("请输入飞牛密码");
                return;
            }
            if (user.isEmpty()) {
                toast("请先重新登录飞牛");
                return;
            }
            if (!entered.isEmpty()) password = entered;
            endpoint = url;
            getPreferences(MODE_PRIVATE).edit().putString(endpointKey, endpoint.toString()).apply();
            dialog.dismiss();
            showRemote();
        });
    }

    private void chooseFolder() {
        if (Build.VERSION.SDK_INT < 21) return;
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER); }
        catch (android.content.ActivityNotFoundException error) {
            location.setText("此系统没有可用的文件夹选择器");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (Build.VERSION.SDK_INT < 21 || request != PICK_FOLDER || result != RESULT_OK
                || data == null || data.getData() == null) return;
        Uri chosen = data.getData();
        if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
            location.setText("无法获得此文件夹的读取权限");
            return;
        }
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if ((data.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
            flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        }
        openTree(chosen, flags);
    }

    private void openTree(Uri chosen, int grantFlags) {
        if (Build.VERSION.SDK_INT < 21) return;
        String id;
        Uri document;
        try {
            id = DocumentsContract.getTreeDocumentId(chosen);
            document = DocumentsContract.buildDocumentUriUsingTree(chosen, id);
        } catch (IllegalArgumentException invalid) {
            location.setText("文件夹地址无效，请重新选择");
            return;
        }
        if (grantFlags != 0) {
            try {
                getContentResolver().takePersistableUriPermission(chosen, grantFlags);
                getPreferences(MODE_PRIVATE).edit().putString("tree", chosen.toString()).apply();
            } catch (SecurityException denied) {
                location.setText("无法获得此文件夹的访问权限");
                return;
            }
        }
        resetBrowser(false);
        tree = chosen;
        open(new Entry(id, true, 0, 0, null, document));
    }

    private boolean up() {
        if (parents.isEmpty()) return false;
        open(parents.remove(parents.size() - 1));
        return true;
    }

    @Override public void onBackPressed() {
        if (showingDesktop && desktop != null && desktop.canGoBack()) {
            desktop.goBack();
            return;
        }
        if (showingRemote && parents.isEmpty()) {
            showDownloads();
            return;
        }
        if (!up()) super.onBackPressed();
    }

    private void open(Entry target) {
        folder = target;
        int version = ++revision;
        Uri grant = tree;
        File localRoot = root;
        if (activeListing != null) activeListing.cancel();
        Call listing = target.remote == null ? null : remote.listing(target.remote.url);
        activeListing = listing;
        location.setText(target.name + " · 正在读取…");
        entries.clear();
        rows.clear();
        worker.execute(() -> {
            List<Entry> files;
            try {
                if (listing == null) files = children(target, grant, localRoot);
                else try (Response response = listing.execute()) {
                    files = new ArrayList<>();
                    for (FnFiles.Item item : FnFiles.readDirectory(response, target.remote.url)) {
                        files.add(new Entry(item));
                    }
                }
            }
            catch (Exception error) {
                runOnUiThread(() -> {
                    if (revision != version || isFinishing()) return;
                    location.setText(listing == null ? "无法读取文件夹，请检查存储或重新授权"
                            : "无法读取飞牛文件 · " + errorMessage(error));
                });
                return;
            }
            Collections.sort(files, (a, b) -> a.directory == b.directory
                    ? a.name.compareToIgnoreCase(b.name) : a.directory ? -1 : 1);
            List<String> labels = new ArrayList<>();
            for (Entry entry : files) {
                String size = entry.directory ? "文件夹"
                        : entry.size < 0 ? "文件" : Formatter.formatFileSize(this, entry.size);
                String date = entry.modified > 0
                        ? " · " + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(entry.modified)) : "";
                labels.add(entry.name + "\n" + size + date);
            }
            runOnUiThread(() -> {
                if (revision != version || isFinishing()) return;
                entries.addAll(files);
                rows.addAll(labels);
                StringBuilder path = new StringBuilder();
                for (Entry parent : parents) path.append(parent.name).append(" / ");
                location.setText(path.toString() + target.name
                        + (files.isEmpty() ? " · 空文件夹" : ""));
            });
        });
    }

    private List<Entry> children(Entry target, Uri grant, File localRoot) throws IOException {
        List<Entry> result = new ArrayList<>();
        if (target.file != null) {
            checkPath(localRoot, target.file);
            File[] files = target.file.listFiles();
            if (files == null) throw new IOException("无法读取文件夹");
            for (File file : files) {
                if (file.getName().startsWith(".fn-download-") && file.getName().endsWith(".part")) continue;
                try { checkPath(localRoot, file); }
                catch (IOException outsideRoot) { continue; }
                result.add(new Entry(file.getName(), file.isDirectory(), file.length(), file.lastModified(), file, null));
            }
            return result;
        }
        if (Build.VERSION.SDK_INT < 21) throw new IOException("当前系统不支持访问授权文件夹");
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(grant, DocumentsContract.getDocumentId(target.uri));
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
        try (Cursor cursor = getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) throw new IOException("无法读取文件夹");
            while (cursor.moveToNext()) {
                Uri entry = DocumentsContract.buildDocumentUriUsingTree(grant, cursor.getString(0));
                result.add(new Entry(cursor.getString(1), Document.MIME_TYPE_DIR.equals(cursor.getString(2)),
                        cursor.getLong(3), cursor.getLong(4), null, entry));
            }
        }
        return result;
    }

    static void checkPath(File root, File file) throws IOException {
        String path = file.getCanonicalPath();
        if (!path.equals(file.getAbsolutePath())
                || !(file.equals(root) || path.startsWith(root.getPath() + File.separator))) {
            throw new IOException("无法访问此路径");
        }
    }

    private void showActions(Entry entry) {
        if (entry.remote != null) {
            if (entry.directory) return;
            new AlertDialog.Builder(this).setTitle(entry.name)
                    .setMessage("保存到「本地下载」")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("下载", (dialog, which) -> download(entry)).show();
            return;
        }
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!entry.directory) {
            labels.add("打开");
            actions.add(() -> openFile(entry));
        }
        labels.add("重命名");
        actions.add(() -> editName(entry));
        labels.add(entry.directory ? "删除空文件夹" : "删除");
        actions.add(() -> confirmDelete(entry));
        new AlertDialog.Builder(this).setTitle(entry.name)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton("取消", null).show();
    }

    private void openFile(Entry entry) {
        try {
            Uri uri = entry.uri;
            if (uri == null) {
                checkPath(root, entry.file);
                uri = root.equals(downloads(this).getCanonicalFile())
                        ? UpdateFileProvider.downloadUri(this, root, entry.file)
                        : Uri.fromFile(entry.file);
            }
            String type = entry.uri == null ? mimeType(entry.name) : getContentResolver().getType(uri);
            Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(uri,
                    type == null ? "application/octet-stream" : type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(open);
        } catch (IOException | RuntimeException error) {
            toast("无法打开文件，请检查文件权限或安装支持此格式的应用");
        }
    }

    static String mimeType(String name) {
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
        return type == null ? "application/octet-stream" : type;
    }

    private void editName(Entry entry) {
        Entry current = folder;
        if (current == null || current.remote != null) return;
        File localRoot = root;
        EditText name = new EditText(this);
        name.setSingleLine(true);
        if (entry != null) {
            name.setText(entry.name);
            name.selectAll();
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(entry == null ? "新建文件夹" : "重命名")
                .setView(name).setNegativeButton("取消", null).setPositiveButton("确定", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = name.getText().toString().trim();
            if (!validName(value)) {
                name.setError("请输入有效的文件名");
                return;
            }
            dialog.dismiss();
            if (entry != null && value.equals(entry.name)) return;
            mutate(current, () -> {
                if (current.file == null) {
                    if (Build.VERSION.SDK_INT < 21) throw new IOException("当前系统不支持修改授权文件夹");
                    Uri changed = entry == null ? DocumentsContract.createDocument(getContentResolver(),
                            current.uri, Document.MIME_TYPE_DIR, value)
                            : DocumentsContract.renameDocument(getContentResolver(), entry.uri, value);
                    if (changed == null) throw new IOException("操作失败，请检查文件权限");
                } else {
                    File target = new File(current.file, value);
                    checkPath(localRoot, target);
                    if (target.exists()) throw new IOException("已有同名文件或文件夹");
                    if (entry != null) checkPath(localRoot, entry.file);
                    if (!(entry == null ? target.mkdir() : entry.file.renameTo(target))) {
                        throw new IOException("操作失败，请检查文件权限");
                    }
                }
                return entry == null ? "已新建文件夹" : "已重命名";
            });
        });
    }

    private static boolean validName(String value) {
        return !value.isEmpty() && !".".equals(value) && !"..".equals(value)
                && value.indexOf('/') < 0 && value.indexOf('\\') < 0 && value.indexOf(0) < 0;
    }

    private void confirmDelete(Entry entry) {
        Entry current = folder;
        Uri grant = tree;
        File localRoot = root;
        new AlertDialog.Builder(this).setTitle("删除" + (entry.directory ? "空文件夹" : "文件"))
                .setMessage(entry.name + "\n\n删除后无法撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> mutate(current, () -> {
                    if (entry.file != null) checkPath(localRoot, entry.file);
                    if (entry.directory && !children(entry, grant, localRoot).isEmpty()) {
                        throw new IOException("文件夹非空，请先清理里面的文件");
                    }
                    boolean removed = entry.file != null ? entry.file.delete()
                            : DocumentsContract.deleteDocument(getContentResolver(), entry.uri);
                    if (!removed) throw new IOException("删除失败，请检查文件权限");
                    return "已删除";
                })).show();
    }

    private interface FileOperation {
        String run() throws Exception;
    }

    private void mutate(Entry current, FileOperation operation) {
        worker.execute(() -> {
            String feedback;
            try { feedback = operation.run(); }
            catch (Exception error) { feedback = errorMessage(error); }
            String result = feedback;
            runOnUiThread(() -> {
                if (destroyed || isFinishing()) return;
                toast(result);
                if (folder == current) open(current);
            });
        });
    }

    private void download(Entry entry) {
        download(remote.download(entry.remote.url), entry.name);
    }

    private void download(Call call, String name) {
        if (activeDownload != null || !validName(name)) return;
        activeDownload = call;
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle(name);
        progress.setMessage("正在下载到本地…");
        progress.setCancelable(false);
        progress.setButton(ProgressDialog.BUTTON_NEGATIVE, "取消", (dialog, which) -> call.cancel());
        progress.show();
        worker.execute(() -> {
            String message;
            try {
                File saved = saveDownload(call, name);
                message = "已保存到本地下载 / " + saved.getName();
            } catch (Exception error) {
                message = call.isCanceled() ? "下载已取消" : "下载失败 · " + errorMessage(error);
            }
            String result = message;
            runOnUiThread(() -> {
                activeDownload = null;
                if (destroyed || isFinishing()) return;
                progress.dismiss();
                toast(result);
            });
        });
    }

    private File saveDownload(Call call, String name) throws IOException {
        File dir = downloads(this).getCanonicalFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建本地下载目录");
        File temp = File.createTempFile(".fn-download-", ".part", dir);
        try {
            try (Response response = call.execute()) {
                ResponseBody body = FnFiles.body(response, 200);
                try (InputStream input = body.byteStream(); FileOutputStream output = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[65536];
                    int count;
                    long written = 0;
                    while ((count = input.read(buffer)) != -1) {
                        if (call.isCanceled()) throw new IOException("下载已取消");
                        output.write(buffer, 0, count);
                        written += count;
                    }
                    if (body.contentLength() >= 0 && written != body.contentLength()) {
                        throw new IOException("下载内容不完整");
                    }
                }
            }
            if (call.isCanceled()) throw new IOException("下载已取消");
            File target = reserveDownload(dir, name);
            if (!temp.renameTo(target)) {
                target.delete();
                throw new IOException("无法保存文件");
            }
            return target;
        } finally {
            temp.delete();
        }
    }

    private static File reserveDownload(File dir, String name) throws IOException {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int copy = 0; copy < 10000; copy++) {
            File target = new File(dir, copy == 0 ? name : stem + " (" + copy + ")" + extension);
            if (target.createNewFile()) return target;
        }
        throw new IOException("同名文件过多");
    }

    private static String errorMessage(Exception error) {
        if (TlsProblem.isTls(error)) return TlsProblem.reason(error);
        if (error instanceof java.net.ConnectException || error instanceof java.net.SocketTimeoutException
                || error instanceof java.net.UnknownHostException) {
            return "无法连接，请检查 WebDAV 地址和 NAS 网络";
        }
        if (error instanceof IOException && error.getMessage() != null) return error.getMessage();
        return "请检查连接和文件权限";
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        revision++;
        if (activeListing != null) activeListing.cancel();
        if (activeDownload != null) activeDownload.cancel();
        worker.shutdownNow();
        if (desktop != null) {
            fileContent.removeView(desktop);
            desktop.destroy();
            desktop = null;
        }
        super.onDestroy();
    }

    private static final class Entry {
        final String name;
        final boolean directory;
        final long size;
        final long modified;
        final File file;
        final Uri uri;
        final FnFiles.Item remote;

        Entry(FnFiles.Item item) {
            this(item.name, item.directory, item.size, 0, null, null, item);
        }

        Entry(String name, boolean directory, long size, long modified, File file, Uri uri) {
            this(name, directory, size, modified, file, uri, null);
        }

        private Entry(String name, boolean directory, long size, long modified, File file, Uri uri,
                FnFiles.Item remote) {
            this.remote = remote;
            this.name = name;
            this.directory = directory;
            this.size = size;
            this.modified = modified;
            this.file = file;
            this.uri = uri;
        }
    }
}
