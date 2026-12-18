package com.fnmusic.car;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.LayoutInflater;
import android.graphics.drawable.ColorDrawable;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.GridView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class NeteasePanel extends LinearLayout {
    private static final String ADDRESS = "neteaseGateway";
    static final String TOKEN = "neteaseToken";
    private final SharedPreferences prefs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView status;
    private final ImageView qr;
    private final LinearLayout tabs;
    private LinearLayout compactBar;
    private final LinearLayout choices;
    private final View divider;
    private final Covers covers;
    private final PlayListener play;
    private CabinTheme theme = CabinTheme.DARK;
    private final Button more;
    private final ListView list;
    private final GridView grid;
    private final ArrayAdapter<Track> rows;
    private NeteaseSource rowSource;
    private List<Track> parentRows;
    private int parentPosition;
    private int parentTop;
    private int parentNext;
    private String parentTitle;
    private String transaction = "";
    private String playlist = "";
    private String account = "";
    private Section section = Section.MINE;
    private String listTitle = "";
    private int next;
    private int generation;
    private NeteaseApi.Cancellation pageRequest;
    private boolean active;
    private boolean closed;
    private boolean browsing;

    NeteasePanel(Context context, SharedPreferences prefs, Covers covers, PlayListener play) {
        super(context);
        this.prefs = prefs;
        this.covers = covers;
        this.play = play;
        setOrientation(VERTICAL);
        tabs = new LinearLayout(context);
        addView(tabs);
        choices = new LinearLayout(context);
        addView(choices);
        divider = new View(context);
        addView(divider, new LayoutParams(-1, dp(1)));
        status = new TextView(context);
        status.setMaxLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setPadding(dp(6), dp(6), dp(6), dp(6));
        status.setOnClickListener(v -> up());
        addView(status);
        qr = new ImageView(context);
        qr.setContentDescription("网易云登录二维码");
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        addView(qr, new LayoutParams(-1, 0, 1));
        list = new ListView(context);
        grid = new CoverGrid(context, null);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        rows = new ArrayAdapter<Track>(context, R.layout.cabin_song_row) {
            @Override public View getView(int position, View row, ViewGroup parent) {
                if (parent == grid) {
                    if (row == null) row = LayoutInflater.from(context).inflate(R.layout.cabin_grid_item, parent, false);
                    Track item = getItem(position);
                    row.setBackground(theme.transparentTextButtonSelector(context));
                    TextView name = row.findViewById(R.id.grid_title);
                    TextView caption = row.findViewById(R.id.grid_subtitle);
                    name.setText(item.title);
                    name.setTextColor(theme.textPrimary);
                    caption.setText(item.artist);
                    caption.setTextColor(theme.textSecondary);
                    covers.bind(row.findViewById(R.id.cover_image), rowSource, item.cover);
                    return row;
                }
                if (row == null) {
                    row = LayoutInflater.from(context).inflate(R.layout.cabin_song_row, parent, false);
                    row.findViewById(R.id.song_more).setVisibility(GONE);
                }
                Track item = getItem(position);
                TextView title = row.findViewById(R.id.song_title);
                TextView secondary = row.findViewById(R.id.song_subtitle);
                title.setText(item.title);
                title.setTextColor(theme.textPrimary);
                secondary.setTextColor(theme.navUnselectedText);
                secondary.setText(subtitle(item));
                secondary.setVisibility(secondary.length() == 0 ? GONE : VISIBLE);
                MainActivity.bindSongColumns(row, item, theme.navUnselectedText,
                        !playlist.isEmpty() || !section.playlists,
                        Math.round(parent.getMeasuredWidth() / getResources().getDisplayMetrics().density), position);
                covers.bind(row.findViewById(R.id.cover_image), rowSource, item.cover);
                return row;
            }
        };
        list.setAdapter(rows);
        grid.setAdapter(rows);
        grid.setOnItemClickListener((parent, view, position, id) -> {
            Track item = rows.getItem(position);
            loadPlaylist(item.id, item.title);
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            Track item = rows.getItem(position);
            if (playlist.isEmpty() && section.playlists) loadPlaylist(item.id, item.title);
            else {
                List<Track> queue = new ArrayList<>(rows.getCount());
                for (int i = 0; i < rows.getCount(); i++) queue.add(rows.getItem(i));
                play.start(playbackSource(), path(), queue, position, next);
            }
        });
        AbsListView.OnScrollListener scroll = new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                covers.setScrollingFling(state == SCROLL_STATE_FLING);
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                covers.scheduleVisible();
            }
        };
        list.setOnScrollListener(scroll);
        grid.setOnScrollListener(scroll);
        addView(grid, new LayoutParams(-1, 0, 1));
        addView(list, new LayoutParams(-1, 0, 1));
        more = button("加载更多", this::loadPage);
        addView(more);
        reset();
        applyTheme(theme);
    }

    // On short displays the normal two rows of tabs can consume the entire list area.
    void installCompactBar(LinearLayout nav) {
        compactBar = new LinearLayout(getContext());
        compactBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        compactBar.setVisibility(GONE);
        nav.addView(compactBar, 0, new LayoutParams(0, dp(48), 1));
        tabs.setVisibility(GONE);
        choices.setVisibility(GONE);
        divider.setVisibility(GONE);
        removeView(status);
        removeView(more);
        status.setSingleLine(true);
        status.setGravity(android.view.Gravity.CENTER_VERTICAL);
        status.setOnClickListener(v -> {
            if (!up()) new AlertDialog.Builder(getContext()).setMessage(status.getText())
                    .setPositiveButton("确定", null).show();
        });
        status.setClickable(true);
        more.setText("更多");
        more.setPadding(0, 0, 0, 0);
        compactBar.addView(status, new LayoutParams(0, dp(48), 1));
        compactBar.addView(more, dp(48), dp(48));
    }

    boolean useCompactBar(boolean cloud) {
        if (compactBar == null) return false;
        compactBar.setVisibility(cloud ? VISIBLE : GONE);
        return true;
    }

    void showNavigation(Runnable returnToLogin) {
        if (compactBar == null) {
            showSettings(returnToLogin);
            return;
        }
        Section[] options = Section.values();
        String[] labels = new String[options.length + 1];
        for (int i = 0; i < options.length; i++) labels[i] = options[i].title;
        labels[options.length] = "网易云设置";
        new AlertDialog.Builder(getContext()).setItems(labels, (dialog, i) -> {
            if (i == options.length) showSettings(returnToLogin);
            else openSection(options[i]);
        }).show();
    }

    private Button button(String title, Runnable click) {
        Button button = new Button(getContext());
        button.setText(title);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private AbsListView browser() {
        return playlist.isEmpty() && section.playlists
                && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                ? grid : list;
    }

    private void attachBrowser() {
        covers.setRequestSize(browser() == grid ? 256 : 128);
        covers.setScrollingFling(false);
        covers.attach(browser());
    }

    private void showBrowser() {
        grid.setVisibility(browser() == grid ? VISIBLE : GONE);
        list.setVisibility(browser() == list ? VISIBLE : GONE);
        if (active) attachBrowser();
    }

    void setActive(boolean active) {
        if (closed || this.active == active) return;
        this.active = active;
        if (!active) {
            cancelLogin();
            return;
        }
        attachBrowser();
        if (!browsing) restore();
        else more.setEnabled(true);
    }

    void close() {
        setActive(false);
        closed = true;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }

    boolean up() {
        if (!active || playlist.isEmpty() || parentRows == null) return false;
        invalidatePage();
        reset();
        browsing = true;
        next = parentNext;
        listTitle = parentTitle;
        status.setText(listTitle);
        showBrowser();
        rows.addAll(parentRows);
        if (browser() == list) list.setSelectionFromTop(parentPosition, parentTop);
        else if (android.os.Build.VERSION.SDK_INT >= 21) grid.setSelectionFromTop(parentPosition, parentTop);
        else grid.setSelection(parentPosition);
        parentRows = null;
        more.setEnabled(true);
        more.setVisibility(next < 0 ? GONE : VISIBLE);
        covers.scheduleVisible();
        return true;
    }

    void showSettings(Runnable returnToLogin) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add("我的");
        actions.add(token().isEmpty() ? this::startLogin : this::showAccount);
        if (!playlist.isEmpty()) {
            labels.add("返回上一级");
            actions.add(this::up);
        }
        boolean signedIn = !token().isEmpty();
        labels.add(signedIn ? "退出网易云" : "扫码登录");
        actions.add(signedIn ? this::logout : this::startLogin);
        labels.add("网关地址");
        actions.add(this::configureGateway);
        if (returnToLogin != null) {
            labels.add("返回飞牛登录");
            actions.add(returnToLogin);
        }
        new AlertDialog.Builder(getContext()).setTitle(account.isEmpty() || !signedIn
                ? "网易云设置" : "网易云设置 · " + account)
                .setItems(labels.toArray(new String[0]), (dialog, item) -> actions.get(item).run())
                .setNegativeButton("取消", null).show();
    }

    private void showAccount() {
        String session = token();
        String gateway = address();
        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle("我的网易云")
                .setMessage("正在读取账号和会员信息…")
                .setPositiveButton("关闭", null)
                .show();
        worker.submit(() -> {
            String details;
            try {
                JSONObject profile = new NeteaseApi(gateway).request("GET", "/v1/me", session);
                details = accountDetails(profile);
            } catch (NeteaseApi.Failure error) {
                details = error.status == 401 ? "会话已失效，请重新扫码登录" : error.getMessage();
            } catch (Exception error) {
                details = "暂时无法读取账号信息，请稍后重试";
            }
            String message = details;
            main.post(() -> {
                if (active && dialog.isShowing() && session.equals(token()) && gateway.equals(address())) {
                    dialog.setMessage(message);
                }
            });
        });
    }

    private String accountDetails(JSONObject profile) {
        StringBuilder details = new StringBuilder(profile.optString("nickname", "网易云账号"))
                .append("\nUID ").append(profile.optString("uid"));
        JSONObject membership = profile.optJSONObject("membership");
        if (membership == null) return details.append("\n\n会员信息暂不可用").toString();
        org.json.JSONArray packages = membership.optJSONArray("packages");
        if (packages == null || packages.length() == 0) {
            return details.append("\n\n无有效会员").toString();
        }
        int level = membership.optInt("level");
        if (level > 0) details.append("\n\n会员等级 ").append(level);
        java.text.DateFormat date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM);
        for (int i = 0; i < packages.length(); i++) {
            JSONObject item = packages.optJSONObject(i);
            if (item == null) continue;
            details.append("\n\n").append(item.optString("name"));
            long expires = item.optLong("expires");
            if (expires > 0) details.append(" · 到期 ").append(date.format(new java.util.Date(expires)));
        }
        return details.toString();
    }

    void applyTheme(CabinTheme theme) {
        this.theme = theme;
        divider.setBackgroundColor(theme.divider);
        status.setTextColor(theme.navUnselectedText);
        list.setDivider(new ColorDrawable(theme.divider));
        list.setDividerHeight(Math.max(1, dp(1)));
        more.setBackground(theme.transparentTextButtonSelector(getContext()));
        more.setTextColor(theme.navUnselectedText);
        renderTabs();
        rows.notifyDataSetChanged();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private CharSequence subtitle(Track item) {
        String text = item.artist;
        if (item.bytes > 0) text += (text.isEmpty() ? "" : " · ")
                + String.format(java.util.Locale.ROOT, "%.1f MiB", item.bytes / 1048576.0);
        if (!item.vip) return text;
        android.text.SpannableStringBuilder label = new android.text.SpannableStringBuilder(text);
        if (label.length() > 0) label.append(" · ");
        int start = label.length();
        label.append("VIP");
        label.setSpan(new android.text.style.ForegroundColorSpan(tabAccent()), start,
                label.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }

    private int tabAccent() {
        return theme == CabinTheme.DARK ? 0xffff565d : 0xffbc2835;
    }

    private void renderTabs() {
        if (compactBar != null) return;
        tabs.removeAllViews();
        choices.removeAllViews();
        tab(tabs, "我的歌单", section == Section.MINE, Section.MINE, 56);
        boolean daily = section == Section.DAILY_TRACKS || section == Section.DAILY_PLAYLISTS;
        tab(tabs, "每日推荐", daily, Section.DAILY_TRACKS, 56);
        boolean discover = section == Section.PUBLIC_PLAYLISTS || section == Section.NEW_TRACKS;
        tab(tabs, "发现", discover, Section.PUBLIC_PLAYLISTS, 56);
        choices.setVisibility(section == Section.MINE ? GONE : VISIBLE);
        if (daily) {
            tab(choices, "歌曲", section == Section.DAILY_TRACKS, Section.DAILY_TRACKS, 48);
            tab(choices, "歌单", section == Section.DAILY_PLAYLISTS, Section.DAILY_PLAYLISTS, 48);
        } else if (discover) {
            tab(choices, "推荐歌单", section == Section.PUBLIC_PLAYLISTS, Section.PUBLIC_PLAYLISTS, 48);
            tab(choices, "推荐新音乐", section == Section.NEW_TRACKS, Section.NEW_TRACKS, 48);
        }
    }

    private void tab(LinearLayout row, String title, boolean selected, Section target, int height) {
        android.widget.FrameLayout cell = new android.widget.FrameLayout(getContext());
        row.addView(cell, new LayoutParams(0, dp(height), 1));
        cell.setBackground(theme.transparentTextButtonSelector(getContext()));
        cell.setContentDescription(title);
        cell.setFocusable(true);
        cell.setSelected(selected);
        cell.setOnClickListener(view -> openSection(target));
        int accent = tabAccent();
        TextView label = new TextView(getContext());
        label.setText(title);
        label.setTextSize(16);
        label.setTextColor(selected ? accent : theme.navUnselectedText);
        label.setGravity(android.view.Gravity.CENTER);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(label, new android.widget.FrameLayout.LayoutParams(-1, -1));
        if (selected) {
            View underline = new View(getContext());
            underline.setBackgroundColor(accent);
            android.widget.FrameLayout.LayoutParams line = new android.widget.FrameLayout.LayoutParams(
                    dp(32), dp(3), android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
            line.bottomMargin = dp(4);
            cell.addView(underline, line);
        }
    }

    private String token() { return prefs.getString(TOKEN, ""); }

    private NeteaseApi api() {
        return new NeteaseApi(prefs.getString(ADDRESS, NeteaseApi.DEFAULT_GATEWAY));
    }

    private void reset() {
        browsing = false;
        status.setMinHeight(0);
        status.setClickable(compactBar != null);
        rows.clear();
        next = 0;
        playlist = "";
        qr.setImageDrawable(null);
        qr.setVisibility(GONE);
        list.setVisibility(GONE);
        grid.setVisibility(GONE);
        more.setVisibility(GONE);
    }

    private void restore() {
        reset();
        if (token().isEmpty()) {
            status.setText(compactBar == null ? "在右侧「网易云设置」扫码登录，或浏览「发现」"
                    : "点「栏目」浏览推荐或登录");
            return;
        }
        String token = token();
        NeteaseApi api = api();
        status.setText("正在验证网易云会话…");
        submit(() -> api.request("GET", "/v1/account", token), result -> {
            account = result.optString("nickname", "网易云");
            openSection(Section.MINE);
        });
    }

    private void startLogin() {
        cancelLogin();
        reset();
        parentRows = null;
        status.setText("正在获取二维码…");
        NeteaseApi api = api();
        submit(() -> {
            JSONObject result = api.request("POST", "/v1/login", "");
            String id = result.getString("id");
            String image = result.getString("qr");
            String prefix = "data:image/png;base64,";
            if (!id.matches("[a-f0-9]{64}") || !image.startsWith(prefix) || image.length() > 200000) {
                throw new java.io.IOException("二维码响应无效");
            }
            byte[] data = Base64.decode(image.substring(prefix.length()), Base64.DEFAULT);
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bitmap == null) throw new java.io.IOException("二维码无法显示");
            return new Qr(id, bitmap);
        }, result -> {
            transaction = result.id;
            qr.setImageBitmap(result.bitmap);
            qr.setVisibility(VISIBLE);
            status.setText("请用手机网易云音乐扫码");
            poll(api);
        });
    }

    private void poll(NeteaseApi api) {
        String id = transaction;
        submit(() -> api.request("POST", "/v1/login/" + id, ""), result -> {
            switch (result.optString("state")) {
                case "authorized":
                    transaction = "";
                    prefs.edit().putString(TOKEN, result.optString("token")).apply();
                    restore();
                    break;
                case "expired":
                    transaction = "";
                    reset();
                    status.setText("二维码已过期，请重新扫码");
                    break;
                default:
                    status.setText("scanned".equals(result.optString("state"))
                            ? "请在手机上确认登录" : "请用手机网易云音乐扫码");
                    main.postDelayed(() -> poll(api), 2500);
                    break;
            }
        });
    }

    private void invalidatePage() {
        generation++;
        if (pageRequest != null) {
            pageRequest.cancel();
            pageRequest = null;
        }
    }

    private void cancelLogin() {
        invalidatePage();
        main.removeCallbacksAndMessages(null);
        if (transaction.isEmpty()) return;
        String id = transaction;
        transaction = "";
        NeteaseApi api = api();
        worker.submit(() -> {
            try { api.request("DELETE", "/v1/login/" + id, ""); }
            catch (Exception ignored) {}
        });
    }

    private void logout() {
        cancelLogin();
        NeteaseApi api = api();
        String token = token();
        submit(() -> api.request("DELETE", "/v1/session", token), result -> {
            prefs.edit().remove(TOKEN).apply();
            restore();
        });
    }

    private void configureGateway() {
        EditText field = new EditText(getContext());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setText(prefs.getString(ADDRESS, NeteaseApi.DEFAULT_GATEWAY));
        AlertDialog dialog = new AlertDialog.Builder(getContext()).setTitle("网易云网关 HTTPS 地址")
                .setView(field).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String address = field.getText().toString().trim();
            try { new NeteaseApi(address); }
            catch (IllegalArgumentException error) {
                field.setError(error.getMessage());
                return;
            }
            if (!address.equals(prefs.getString(ADDRESS, NeteaseApi.DEFAULT_GATEWAY))) {
                cancelLogin();
                prefs.edit().putString(ADDRESS, address).remove(TOKEN).apply();
                restore();
            }
            dialog.dismiss();
        });
    }

    private void openSection(Section selected) {
        cancelLogin();
        reset();
        section = selected;
        parentRows = null;
        renderTabs();
        if (selected.personal && token().isEmpty()) {
            status.setText("扫码登录后可查看" + selected.title);
            return;
        }
        listTitle = selected == Section.MINE ? account + " · " + selected.title : selected.title;
        browsing = true;
        loadPage();
    }

    private void loadPlaylist(String id, String title) {
        invalidatePage();
        parentRows = new ArrayList<>(rows.getCount());
        for (int i = 0; i < rows.getCount(); i++) parentRows.add(rows.getItem(i));
        parentPosition = browser().getFirstVisiblePosition();
        parentTop = browser().getChildCount() == 0 ? 0 : browser().getChildAt(0).getTop();
        parentNext = next;
        parentTitle = listTitle;
        reset();
        playlist = id;
        listTitle = title;
        browsing = true;
        loadPage();
    }

    private String address() {
        return prefs.getString(ADDRESS, NeteaseApi.DEFAULT_GATEWAY);
    }

    private String path() {
        return playlist.isEmpty() ? section.path : "/v1/playlists/" + playlist + "/tracks";
    }

    private NeteaseSource playbackSource() {
        String session = token();
        return session.isEmpty() ? rowSource : new NeteaseSource(address(), session);
    }

    private void loadPage() {
        if (next < 0) return;
        showBrowser();
        more.setVisibility(VISIBLE);
        more.setEnabled(false);
        String title = playlist.isEmpty() ? listTitle : "‹  " + listTitle;
        status.setMinHeight(playlist.isEmpty() ? 0 : dp(48));
        status.setClickable(compactBar != null || !playlist.isEmpty());
        status.setText(rows.isEmpty() ? title + " · 加载中…" : title);
        String path = path();
        int offset = next;
        if (offset == 0) rowSource = new NeteaseSource(address(), section.personal ? token() : "");
        NeteaseSource source = rowSource;
        NeteaseApi.Cancellation request = new NeteaseApi.Cancellation();
        pageRequest = request;
        submit(() -> {
            JSONObject response = source.list(path, offset, request);
            return new Page(NeteaseSource.parseItems(response), response.optInt("next", -1));
        }, page -> {
            pageRequest = null;
            rows.addAll(page.items);
            next = page.next;
            more.setEnabled(true);
            more.setVisibility(next < 0 ? GONE : VISIBLE);
            status.setText(rows.isEmpty() && next < 0 ? title + " · 暂无内容" : title);
        });
    }

    private <T> void submit(Callable<T> task, Callback<T> result) {
        int version = generation;
        worker.submit(() -> {
            try {
                T value = task.call();
                main.post(() -> {
                    if (active && version == generation) result.accept(value);
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (!active || version != generation) return;
                    if (error instanceof NeteaseApi.Failure && ((NeteaseApi.Failure) error).status == 401) {
                        prefs.edit().remove(TOKEN).apply();
                        reset();
                    }
                    status.setText(error instanceof NeteaseApi.Failure
                            ? error.getMessage() : "网易云网关连接或响应异常，可检查地址后重试");
                    more.setEnabled(true);
                });
            }
        });
    }

    private enum Section {
        MINE("我的歌单", "/v1/playlists", true, true),
        DAILY_PLAYLISTS("每日推荐歌单", "/v1/recommendations/daily-playlists", true, true),
        DAILY_TRACKS("每日推荐歌曲", "/v1/recommendations/daily-tracks", true, false),
        PUBLIC_PLAYLISTS("推荐歌单", "/v1/recommendations/playlists", false, true),
        NEW_TRACKS("推荐新音乐", "/v1/recommendations/new-tracks", false, false);

        final String title;
        final String path;
        final boolean personal;
        final boolean playlists;

        Section(String title, String path, boolean personal, boolean playlists) {
            this.title = title;
            this.path = path;
            this.personal = personal;
            this.playlists = playlists;
        }
    }

    interface PlayListener {
        void start(NeteaseSource source, String path, List<Track> queue, int selected, int next);
    }

    private interface Callback<T> { void accept(T value); }

    private static final class Qr {
        final String id;
        final Bitmap bitmap;

        Qr(String id, Bitmap bitmap) {
            this.id = id;
            this.bitmap = bitmap;
        }
    }

    private static final class Page {
        final List<Track> items;
        final int next;

        Page(List<Track> items, int next) { this.items = items; this.next = next; }
    }
}
