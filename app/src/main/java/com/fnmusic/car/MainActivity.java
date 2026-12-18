package com.fnmusic.car;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final CabinIcon.Kind[] LIBRARY_TAB_ICONS = {
            CabinIcon.Kind.LIBRARY, CabinIcon.Kind.ARTIST, CabinIcon.Kind.ALBUM,
            CabinIcon.Kind.PLAYLIST, CabinIcon.Kind.HEART, CabinIcon.Kind.RECENT, CabinIcon.Kind.WAVEFORM
    };

    private CabinTheme currentTheme = CabinTheme.DARK;
    private Runnable applyLoginTheme;
    private int BG, TEXT, MUTED, GREEN;
    private int selectedTab;
    private boolean visible;
    private boolean showLyricsEnabled = true;
    private String libraryTitle = "";
    private int libraryTotal = -1;
    private boolean highlightedPlaying;
    private Boolean displayedFavorite;
    private Boolean displayedPlaying;
    private final PlaybackService.StateListener playbackObserver = this::renderIfVisible;

    private final Covers covers = new Covers();
    private final Map<String, Boolean> changedFavorites = new HashMap<>();
    // A restored service can hold a different MusicApi instance for the same NAS login.
    private final Set<FavoriteWrite> favoriteWrites = new HashSet<>();

    private static final class FavoriteWrite {
        final MusicApi source;
        final String id;

        FavoriteWrite(MusicApi source, String id) {
            this.source = source;
            this.id = id;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof FavoriteWrite)) return false;
            FavoriteWrite write = (FavoriteWrite) other;
            return id.equals(write.id) && source.sameSession(write.source);
        }

        @Override public int hashCode() { return 31 * source.base.hashCode() + id.hashCode(); }
    }

    private Boolean currentFavorite;
    private int favoriteRevision;
    private org.json.JSONObject currentMetadata;
    private BrowseState parentList;
    private Button searchButton;
    private LinearLayout compactTitle;
    private ImageButton back, details, themeToggleButton, settingsButton;
    private ImageButton favorite, toggle, previous, next, queueButton;
    private CabinCoverView playerCover;
    private TextView playerFormat;
    private TransportBar controlBar;
    private View timeline;
    private View immersiveScreen;
    private View queuePanel, queueUnderlay;
    private int queueRequest;
    private long requestedQueueRevision;
    private final List<Button> libraryTabs = new ArrayList<>();
    private final Handler handler = new Handler();
    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final ArrayList<Track> tracks = new ArrayList<>();
    private SharedPreferences prefs;
    private MusicApi api;
    private NeteasePanel neteasePanel;
    private PlaybackService playback;
    private TextView heading, headingCount, status, now, artist, time;
    private TextView networkSpeed;
    private final ReceiveRate receiveRate = new ReceiveRate();
    private Track draggedTrack;
    private TextView durationText;
    private boolean requestedTrackInfo;
    private ListView lyricList;
    private LyricsAdapter lyricAdapter;
    private View lyricMeasureRow;
    private View lyricScrubGuide, lyricScrubLine;
    private TextView lyricScrubTime;
    private boolean lyricScrubbing;
    private Integer lyricScrubTimestamp;
    private Track lyricScrubTrack;
    private float lyricDownY, lyricLastStepY;
    private boolean lyricMoved;
    private final List<Integer> lyricStamps = new ArrayList<>();
    private final List<String> lyricTexts = new ArrayList<>();
    private Lyrics renderedLyrics;
    private Integer renderedLyricTime;
    private String renderedCoverKey;
    private int coverGeneration;
    private Button more;
    private ImageButton playbackModeButton;
    private PlaybackSeekBar seek;
    private ListView list;
    private GridView libraryGrid;
    private ListView artistIndex;
    private ArrayAdapter<Track> artistRows;
    private Button moreArtists;
    private RecordSleeve sleeve;
    private Track detailItem;
    private Button playAll;
    private ArrayAdapter<Track> adapter;
    private ArrayAdapter<Track> gridAdapter;
    private String playlistId = "";
    private boolean playlists;
    private boolean busy;
    private boolean haveMore;
    private boolean dragging;
    private int page;
    private int generation;
    private Track lastTrack;
    private Lyrics lyrics;
    private boolean destroyed;
    private KeyDiagnostics keyDiagnostics;
    private AlertDialog networkDiagnosticsDialog;
    private int renderedSecond = -1;
    private int renderedDuration = -1;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            playback = ((PlaybackService.Connection) service).service();
            if (visible) playback.setStateListener(playbackObserver);
            if (queuePanel != null && queuePanel.getVisibility() == View.VISIBLE) {
                openQueuePanel();
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) { playback = null; }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        HttpClients.prewarm(this);
        prefs = getSharedPreferences("session", MODE_PRIVATE);
        showLyricsEnabled = prefs.getBoolean("showLyrics", true);
        syncThemeColors(CabinTheme.resolve(prefs, getResources().getConfiguration()));
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        bindService(new Intent(this, PlaybackService.class), connection, BIND_AUTO_CREATE);
        String token = prefs.getString("token", "");
        if (token.isEmpty()) showLogin("");
        else restore(token);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        covers.setActive(true);
        if (neteasePanel != null) neteasePanel.setActive(browsingNetease());
        if (playback != null) playback.setStateListener(playbackObserver);
        evaluateAutoTheme();
        handler.post(refresh);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        evaluateAutoTheme(newConfig);
    }

    @Override protected void onStop() {
        visible = false;
        endSeekDrag();
        if (playback != null) playback.setStateListener(null);
        handler.removeCallbacks(refresh);
        receiveRate.reset();
        cancelLyricFade();
        covers.setActive(false);
        if (neteasePanel != null) neteasePanel.setActive(false);
        super.onStop();
    }

    @Override public void onLowMemory() {
        covers.trim();
        super.onLowMemory();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (playback != null) playback.setStateListener(null);
        cancelLyricFade();
        handler.removeCallbacksAndMessages(null);
        unbindService(connection);
        closeNeteasePanel();
        network.shutdownNow();
        covers.close();
        if (keyDiagnostics != null) keyDiagnostics.close();
        if (networkDiagnosticsDialog != null) networkDiagnosticsDialog.dismiss();
        super.onDestroy();
    }

    private void restore(String token) {
        showLogin("正在验证会话…");
        int request = ++generation;
        String address = prefs.getString("loginAddress", prefs.getString("address", ""));
        String previousBase = prefs.getString("address", "");
        boolean previousRelay = prefs.getBoolean("relay", false);
        run(() -> {
            MusicApi source = FnConnect.resolve(address, token);
            return android.util.Pair.create(source, source.tracks("", 1, false));
        }, restored -> {
            if (request == generation) {
                MusicApi source = restored.first;
                prefs.edit().putString("address", source.base).putBoolean("relay", source.relay).apply();
                openLibrary(source, restored.second, false);
            }
        }, error -> {
            if (request != generation) return;
            if (error instanceof java.io.IOException && !previousBase.isEmpty()) {
                MusicApi stored = new MusicApi(previousBase, token, previousRelay);
                if (!RecentTracks.read(this, stored).isEmpty()) {
                    openLibrary(stored, null, true);
                    setLibraryStatus(message(error) + "，可播放已缓存的歌曲");
                    if (TlsProblem.isTls(error)) showTlsReport(error, address, () -> restore(token));
                    return;
                }
            }
            if (isExpired(error)) prefs.edit().remove("token").apply();
            showLogin(message(error));
            if (TlsProblem.isTls(error)) showTlsReport(error, address, () -> restore(token));
        });
    }

    private void showLogin(String message) {
        endSeekDrag();
        closeNeteasePanel();
        closeImmersivePlayer();
        now = null;
        networkSpeed = null;
        receiveRate.reset();
        api = null;
        covers.attach(null);
        covers.attachDetails(null, null);
        covers.setPlaybackBusy(false);
        LinearLayout screen = newScreen();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, -1));

        FrameLayout content = new FrameLayout(this);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        LinearLayout form = column();
        int formPadding = dimension(R.dimen.space_xl);
        int gap = dimension(R.dimen.space_sm);
        int availableWidth = dp(getResources().getConfiguration().screenWidthDp)
                - screen.getPaddingLeft() - screen.getPaddingRight();
        int formWidth = availableWidth > 0 ? Math.min(dp(520), availableWidth) : -1;
        content.addView(form, new FrameLayout.LayoutParams(formWidth, -2, Gravity.CENTER));
        form.setPadding(formPadding, formPadding, formPadding, formPadding);
        form.setFocusableInTouchMode(true);

        TextView title = label("飞牛音乐", 22, TEXT);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        form.addView(title);
        String cloudEntry = prefs.getString(NeteasePanel.TOKEN, "").isEmpty()
                ? "网易云扫码登录" : "进入网易云音乐";
        Button cloudLogin = button(cloudEntry, false, this::openStandaloneNetease);
        addLoginRow(form, cloudLogin, gap);
        TextView addressLabel = label("NAS 地址", 15, MUTED);
        addLoginRow(form, addressLabel, gap);

        String savedAddress = prefs.getString("loginAddress", prefs.getString("address", ""));
        RadioGroup protocols = new RadioGroup(this);
        protocols.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton http = loginProtocol("HTTP");
        RadioButton https = loginProtocol("HTTPS");
        RadioButton connect = loginProtocol("FN Connect");
        EditText address = loginField("例如 192.168.1.10:5666", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        RadioGroup.LayoutParams httpParams = new RadioGroup.LayoutParams(0, -2, 1f);
        httpParams.rightMargin = gap;
        protocols.addView(http, httpParams);
        protocols.addView(https, new RadioGroup.LayoutParams(0, -2, 1f));
        protocols.addView(connect, new RadioGroup.LayoutParams(0, -2, 1.5f));
        protocols.setOnCheckedChangeListener((group, checkedId) -> {
            http.setSelected(checkedId == http.getId());
            https.setSelected(checkedId == https.getId());
            connect.setSelected(checkedId == connect.getId());
            addressLabel.setText(checkedId == connect.getId() ? "FN Connect" : "NAS 地址");
            address.setHint(checkedId == connect.getId() ? "FN ID 或 FN Connect 地址" : "例如 192.168.1.10:5666");
        });
        protocols.check(FnConnect.isEntry(savedAddress) ? connect.getId()
                : savedAddress.startsWith("https://") ? https.getId() : http.getId());
        form.addView(protocols);

        EditText user = loginField("账号", InputType.TYPE_CLASS_TEXT);
        EditText password = loginField("密码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        address.setId(View.generateViewId());
        addressLabel.setLabelFor(address.getId());
        address.setText(withoutLoginProtocol(savedAddress));
        address.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}

            @Override public void afterTextChanged(Editable text) {
                String value = text.toString().trim();
                String host = withoutLoginProtocol(value);
                int prefixLength = value.length() - host.length();
                if (prefixLength == 0) return;
                protocols.check(FnConnect.isEntry(value) ? connect.getId()
                        : value.regionMatches(true, 0, "https://", 0, 8) ? https.getId() : http.getId());
                text.delete(0, text.toString().indexOf(value) + prefixLength);
            }
        });
        String savedUser = prefs.getString("user", "");
        String savedLogin = prefs.getString(RememberedFnLogin.PREFERENCE, "");
        user.setText(savedUser);
        if (!savedLogin.isEmpty()) password.setHint("已保存密码，可直接登录");
        addLoginRow(form, address, gap);
        addLoginRow(form, user, gap);
        addLoginRow(form, password, gap);

        TextView feedback = label(message, 15, MUTED);
        feedback.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        Button submit = button("登录", true, null);
        addLoginRow(form, submit, gap);
        addLoginRow(form, feedback, gap);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        List<Button> actionButtons = new ArrayList<>();
        actionButtons.add(button("设备信息", false, this::showDevice));
        actionButtons.add(button("检查更新", false, this::checkUpdate));
        if (HttpClients.getTrustedCerts(this).count() > 0) {
            actionButtons.add(button("HTTPS 证书", false, this::showTrustedCerts));
        }
        for (Button action : actionButtons) {
            action.setPadding(0, 0, 0, 0);
            actions.addView(action, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        form.addView(actions, new LinearLayout.LayoutParams(-1, dimension(R.dimen.touch)));

        applyLoginTheme = () -> {
            screen.setBackgroundColor(BG);
            form.setBackground(currentTheme.playerPanelBackground(this));
            title.setTextColor(TEXT);
            addressLabel.setTextColor(MUTED);
            feedback.setTextColor(MUTED);
            android.content.res.ColorStateList protocolColors = new android.content.res.ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
                    new int[]{currentTheme.controlAccentText(), TEXT});
            for (RadioButton protocol : new RadioButton[]{http, https, connect}) {
                protocol.setBackground(currentTheme.navCapsuleSelector(this));
                protocol.setTextColor(protocolColors);
            }
            for (EditText input : new EditText[]{address, user, password}) {
                input.setBackground(currentTheme.gridCardSelector(this));
                input.setPadding(formPadding, 0, formPadding, 0);
                input.setTextColor(TEXT);
                input.setHintTextColor(MUTED);
            }
            cloudLogin.setBackground(currentTheme.buttonSelector(this));
            cloudLogin.setTextColor(TEXT);
            submit.setBackground(currentTheme.primaryButtonSelector(this));
            submit.setTextColor(currentTheme.accentText);
            for (Button action : actionButtons) {
                action.setBackground(currentTheme.transparentTextButtonSelector(this));
                action.setTextColor(MUTED);
            }
        };
        applyLoginTheme.run();
        form.requestFocus();
        submit.setOnClickListener(view -> {
            hideKeyboard(form.findFocus());
            form.requestFocus();
            feedback.setOnClickListener(null);
            feedback.setVisibility(View.VISIBLE);
            String host = address.getText().toString().trim();
            if (host.isEmpty()) {
                feedback.setText("请输入 NAS 地址");
                return;
            }
            String protocol = https.isChecked() ? "https://" : "http://";
            String server;
            try {
                server = connect.isChecked() || FnConnect.isEntry(protocol + host)
                        ? FnConnect.entry(host) : new MusicApi(protocol + host, "").base;
            } catch (IllegalArgumentException error) {
                feedback.setText(error.getMessage());
                return;
            }
            String name = user.getText().toString().trim();
            String secret = password.getText().toString();
            if (name.isEmpty() || (secret.isEmpty() && savedLogin.isEmpty())) {
                feedback.setText("请输入账号和密码");
                return;
            }
            int request = ++generation;
            String deviceId = deviceId();
            submit.setEnabled(false);
            feedback.setText("正在登录…");
            run(() -> {
                boolean reusePassword = secret.isEmpty();
                if (reusePassword && (!server.equals(savedAddress) || !name.equals(savedUser))) {
                    throw new MusicApi.ApiError("地址或账号已更改，请输入密码", false);
                }
                String digest;
                try {
                    digest = reusePassword ? RememberedFnLogin.load(savedLogin) : MusicApi.passwordDigest(secret);
                } catch (Exception error) {
                    throw new MusicApi.ApiError("无法读取已保存的登录信息，请重新输入密码", false);
                }
                MusicApi source = FnConnect.resolve(server, "");
                MusicApi loggedIn = new MusicApi(source.base, source.loginWithDigest(name, digest, deviceId), source.relay);
                String encrypted = savedLogin;
                if (!reusePassword) {
                    try {
                        encrypted = RememberedFnLogin.save(getApplicationContext(), digest);
                    } catch (Exception unavailable) {
                        encrypted = "";
                    }
                }
                return new FnLoginResult(loggedIn, encrypted);
            }, result -> {
                if (request != generation) return;
                MusicApi source = result.source;
                if (playback != null && playback.source() != null &&
                        (!source.base.equals(playback.source().base) || !source.token.equals(playback.source().token))) {
                    playback.stopPlayback();
                }
                if (!source.base.equals(prefs.getString("address", ""))
                        || !name.equals(prefs.getString("user", ""))) FilesActivity.clearSession();
                prefs.edit().putString("address", source.base).putString("loginAddress", server)
                        .putBoolean("relay", source.relay).putString("user", name)
                        .putString("token", source.token)
                        .putString(RememberedFnLogin.PREFERENCE, result.encrypted).apply();
                if (result.encrypted.isEmpty()) {
                    Toast.makeText(this, "登录成功，设备未能保存密码", Toast.LENGTH_LONG).show();
                }
                FilesActivity.rememberSession(source.token, secret);
                openLibrary(source);
            }, error -> {
                if (request != generation) return;
                submit.setEnabled(true);
                if (TlsProblem.isTls(error)) {
                    feedback.setText(getString(R.string.tls_error_hint, TlsProblem.reason(error)));
                    feedback.setOnClickListener(feedbackView ->
                            showTlsReport(error, server, submit::performClick));
                    if (TlsProblem.canOfferTrust(error)) {
                        showTlsReport(error, server, submit::performClick);
                    }
                } else feedback.setText(message(error));
            });
        });
    }

    private static final class FnLoginResult {
        final MusicApi source;
        final String encrypted;

        FnLoginResult(MusicApi source, String encrypted) {
            this.source = source;
            this.encrypted = encrypted;
        }
    }

    private String deviceId() {
        String id = prefs.getString("device", "");
        if (!id.isEmpty()) return id;
        id = UUID.randomUUID().toString().replace("-", "");
        prefs.edit().putString("device", id).apply();
        return id;
    }

    private void openLibrary(MusicApi source) {
        openLibrary(source, null, false);
    }

    private void openLibrary(MusicApi source, MusicApi.TrackPage firstPage, boolean offline) {
        endSeekDrag();
        closeNeteasePanel();
        applyLoginTheme = null;
        api = source;
        changedFavorites.clear();
        closeImmersivePlayer();
        closeQueuePanel();
        parentList = null;
        detailItem = null;
        compactTitle = null;
        setContentView(R.layout.player_screen);
        networkSpeed = findViewById(R.id.network_speed);
        receiveRate.reset();
        heading = findViewById(R.id.heading);
        headingCount = findViewById(R.id.heading_count);
        status = findViewById(R.id.library_status);
        back = findViewById(R.id.back);
        back.setOnClickListener(view -> restoreLibrary());
        list = findViewById(R.id.songs);
        libraryGrid = findViewById(R.id.library_grid);
        adapter = new ArrayAdapter<Track>(this, R.layout.cabin_song_row, tracks) {
            @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                View row = recycled;
                if (row == null) {
                    row = getLayoutInflater().inflate(R.layout.cabin_song_row, parent, false);
                    row.setTag(new SongRow(row));
                }
                SongRow holder = (SongRow) row.getTag();
                Track track = getItem(position);
                holder.track = track;
                covers.bind(holder.cover, api, track.cover);
                int width = Math.round(parent.getMeasuredWidth() / getResources().getDisplayMetrics().density);
                boolean sizeColumn = artistIndex != null && width >= 760;
                holder.subtitle.setText(track.bytes > 0 && !sizeColumn
                        ? getString(R.string.artist_size, track.artist.isEmpty() ? "—" : track.artist, formatBytes(track.bytes))
                        : track.artist);
                holder.subtitle.setVisibility((track.artist.isEmpty() && track.bytes == 0) || playlists ? View.GONE : View.VISIBLE);
                bindSongColumns(row, track, MUTED, !playlists, width, position);
                TextView size = row.findViewById(R.id.song_size);
                size.setVisibility(sizeColumn ? View.VISIBLE : View.GONE);
                size.setTextColor(MUTED);
                if (sizeColumn) size.setText(track.bytes > 0 ? formatBytes(track.bytes) : "—");
                ImageButton heart = row.findViewById(R.id.song_favorite);
                heart.setVisibility(artistIndex != null && width >= 620 ? View.VISIBLE : View.GONE);
                heart.setOnClickListener(v -> toggleFavorite(api, track, savedState(track)));
                applySongRowTheme(row, holder);
                updateSongRow(row, holder);
                return row;
            }
        };
        gridAdapter = new ArrayAdapter<Track>(this, R.layout.cabin_grid_item, tracks) {
            @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                View card = recycled;
                if (card == null) {
                    card = getLayoutInflater().inflate(R.layout.cabin_grid_item, parent, false);
                    card.setTag(new GridCard(card));
                }
                GridCard holder = (GridCard) card.getTag();
                Track item = getItem(position);
                holder.track = item;
                TextView count = card.findViewById(R.id.grid_count);
                if (count != null) {
                    count.setVisibility(item.trackCount >= 0 ? View.VISIBLE : View.GONE);
                    count.setBackground(surface(0xb0101015, 18, 0));
                    count.setText(String.valueOf(item.trackCount));
                }
                applyGridCardTheme(card, holder);
                covers.bind(holder.cover, api, item.cover);
                setTextIfChanged(holder.title, item.title);
                if (item.artist != null && !item.artist.isEmpty()) {
                    setTextIfChanged(holder.subtitle, item.artist);
                    holder.subtitle.setVisibility(View.VISIBLE);
                } else {
                    holder.subtitle.setVisibility(View.GONE);
                }
                return card;
            }
        };
        bindDetailHeader();
        list.setAdapter(adapter);
        libraryGrid.setAdapter(gridAdapter);
        AbsListView.OnScrollListener scrollListener = new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                covers.setScrollingFling(state == AbsListView.OnScrollListener.SCROLL_STATE_FLING);
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) { covers.scheduleVisible(); }
        };
        list.setOnScrollListener(scrollListener);
        libraryGrid.setOnScrollListener(scrollListener);
        list.setOnItemClickListener((parent, view, position, id) -> select(position));
        libraryGrid.setOnItemClickListener((parent, view, position, id) -> select(position));
        more = findViewById(R.id.load_more);
        more.setOnClickListener(view -> load());
        bindLibraryTabs();
        bindMusicSources();
        lastTrack = null;
        bindPlayer();
        if (findViewById(R.id.mini_player) != null) {
            bindLandscape();
        }
        highlightedPlaying = false;
        renderedSecond = -1;
        renderedDuration = -1;
        renderedLyrics = null;
        renderedLyricTime = null;
        renderedCoverKey = null;
        if (source == null) showMusicSource(true);
        else if (offline) selectLibraryTab(5);
        else if (firstPage != null) {
            parentList = null;
            highlightLibraryTab(0);
            browse("", false, "全部歌曲", firstPage);
        } else selectLibraryTab(0);
        applyThemeToLibrary();
        renderIfVisible();
    }

    private AbsListView activeBrowserView() {
        return playlists && libraryGrid != null ? libraryGrid : list;
    }

    private void updateBrowserMode(boolean gridMode) {
        if (list == null || libraryGrid == null) return;
        list.setVisibility(gridMode ? View.GONE : View.VISIBLE);
        libraryGrid.setVisibility(gridMode ? View.VISIBLE : View.GONE);
        if (!browsingNetease()) {
            covers.setRequestSize(gridMode ? 256 : 96);
            covers.attach(gridMode ? libraryGrid : list);
        }
    }

    private static final class SongRow {
        final CabinCoverView cover;
        final TextView title;
        final TextView subtitle;
        final ImageView playingIcon;
        final ImageButton moreButton;
        Track track;
        CabinTheme appliedTheme;

        SongRow(View row) {
            cover = row.findViewById(R.id.cover_image);
            title = row.findViewById(R.id.song_title);
            subtitle = row.findViewById(R.id.song_subtitle);
            playingIcon = row.findViewById(R.id.song_playing_icon);
            moreButton = row.findViewById(R.id.song_more);
        }
    }

    private static final class GridCard {
        final CabinCoverView cover;
        final TextView title;
        final TextView subtitle;
        Track track;
        CabinTheme appliedTheme;
        boolean appliedCircle;

        GridCard(View card) {
            cover = card.findViewById(R.id.cover_image);
            title = card.findViewById(R.id.grid_title);
            subtitle = card.findViewById(R.id.grid_subtitle);
        }
    }

    private void applySongRowTheme(View row, SongRow holder) {
        if (holder.appliedTheme != currentTheme) {
            holder.appliedTheme = currentTheme;
            row.setBackground(currentTheme.songRowSelector(this));
            holder.cover.setShape(false, dimension(R.dimen.cover_radius));
            holder.cover.setPlaceholderColors(currentTheme.placeholderSurface, currentTheme.placeholderNote);
            covers.rethemeCover(holder.cover);
            holder.subtitle.setTextColor(MUTED);
        }
        holder.moreButton.setOnClickListener(view -> {
            if (holder.track != null) showSongMenu(holder.track);
        });
    }

    private void applyGridCardTheme(View card, GridCard holder) {
        boolean circular = MusicApi.ARTISTS.equals(playlistId);
        if (holder.appliedTheme != currentTheme || holder.appliedCircle != circular) {
            holder.appliedTheme = currentTheme;
            holder.appliedCircle = circular;
            card.setBackground(currentTheme.transparentTextButtonSelector(this));
            holder.cover.setShape(circular, dimension(R.dimen.card_radius));
            holder.cover.setPlaceholderColors(currentTheme.placeholderSurface, currentTheme.placeholderNote);
            covers.rethemeCover(holder.cover);
            holder.title.setTextColor(TEXT);
            holder.subtitle.setTextColor(MUTED);
        }
    }

    private boolean isPlayingTrack(MusicApi source, Track track) {
        if (source == null || playback == null || track == null) return false;
        PlaybackService.State state = playback.state();
        return state.track != null && source.sameSession(state.source) && track.id.equals(state.track.id);
    }

    private Boolean savedState(Track track) {
        if (changedFavorites.containsKey(track.id)) return changedFavorites.get(track.id);
        if (MusicApi.FAVORITES.equals(playlistId)) return true;
        if (isPlayingTrack(api, track) && currentFavorite != null) return currentFavorite;
        return track.saved;
    }

    private void updateSongRow(View row, SongRow holder) {
        if (holder.track == null) return;
        ImageButton heart = row.findViewById(R.id.song_favorite);
        boolean saved = Boolean.TRUE.equals(savedState(holder.track));
        setIcon(heart, saved ? CabinIcon.Kind.HEART_FILLED : CabinIcon.Kind.HEART, saved ? 0xffed4264 : MUTED);
        heart.setContentDescription(saved ? "取消收藏" : "收藏");
        boolean selected = !playlists && isPlayingTrack(api, holder.track);
        row.setActivated(selected);
        setTextIfChanged(holder.title, holder.track.title);
        holder.title.setTextColor(selected && artistIndex == null ? GREEN : TEXT);
        holder.title.setTypeface(selected ? mediumTypeface() : android.graphics.Typeface.SANS_SERIF);
        holder.playingIcon.setVisibility(selected ? View.VISIBLE : View.GONE);
        if (selected) {
            holder.playingIcon.setImageDrawable(new CabinIcon(CabinIcon.Kind.WAVEFORM, dp(22), artistIndex == null ? GREEN : 0xffef5677));
        }
        holder.moreButton.setImageDrawable(new CabinIcon(CabinIcon.Kind.MORE_VERT, dp(22), currentTheme.moreIconColor));
        row.setContentDescription(selected ? getString(R.string.song_row_state, holder.track.title,
                getString(highlightedPlaying ? R.string.song_playing : R.string.song_paused)) : null);
    }

    private void showSongMenu(Track track) {
        Boolean saved = savedState(track);
        String favLabel = saved != null
                ? (Boolean.TRUE.equals(saved) ? "取消收藏" : "收藏")
                : "收藏 / 取消收藏";
        new AlertDialog.Builder(this)
                .setTitle(track.title)
                .setItems(new String[]{"播放", "查看详情", favLabel}, (dialog, which) -> {
                    if (which == 0) {
                        int index = tracks.indexOf(track);
                        if (index >= 0) select(index);
                    } else if (which == 1) {
                        showTrackDetails(api, track);
                    } else {
                        toggleFavorite(api, track, savedState(track));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshVisibleSongRows(Track old, Track current) {
        if (list == null) return;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (!(row.getTag() instanceof SongRow)) continue;
            SongRow holder = (SongRow) row.getTag();
            if (holder.track != null && (old != null && old.id.equals(holder.track.id)
                    || current != null && current.id.equals(holder.track.id))) {
                updateSongRow(row, holder);
            }
        }
    }

    private View librarySurface() {
        View panes = findViewById(R.id.library_panes);
        return panes == null ? findViewById(R.id.library_root) : panes;
    }

    private boolean linkedArtists() {
        return artistIndex != null && screenDp() >= 960;
    }

    private void bindDetailHeader() {
        artistRows = null;
        artistIndex = findViewById(R.id.artist_index);
        if (artistIndex == null) return;
        LinearLayout titleBar = (LinearLayout) heading.getParent();
        sleeve = new RecordSleeve(this);
        LinearLayout.LayoutParams image = new LinearLayout.LayoutParams(dp(96), dp(96));
        image.rightMargin = dp(14);
        titleBar.addView(sleeve, 1, image);
        playAll = new Button(this);
        playAll.setText("播放全部");
        playAll.setTextSize(15);
        playAll.setOnClickListener(v -> {
            if (!playlists && !tracks.isEmpty()) select(0);
        });
        titleBar.addView(playAll, dp(124), dp(48));
        artistIndex.getLayoutParams().width = dp(Math.min(270, screenDp() / 5));
        moreArtists = new Button(this);
        moreArtists.setText("更多歌手");
        moreArtists.setOnClickListener(v -> loadArtists());
        artistIndex.addFooterView(moreArtists, null, false);
        artistIndex.setOnItemClickListener((parent, view, index, id) -> {
            Track item = (Track) parent.getItemAtPosition(index);
            if (item != null) openFolder(item);
        });
        artistIndex.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int state) {}
            public void onScroll(AbsListView view, int first, int shown, int total) {
                covers.scheduleVisible();
            }
        });
        covers.attachDetails(artistIndex, sleeve.cover);
    }

    private void showArtistIndex() {
        moreArtists.setVisibility(parentList.morePages ? View.VISIBLE : View.GONE);
        moreArtists.setEnabled(true);
        artistRows = new ArrayAdapter<Track>(this, R.layout.cabin_song_row, parentList.items) {
            @Override public View getView(int position, View row, ViewGroup parent) {
                if (row == null) {
                    row = getLayoutInflater().inflate(R.layout.cabin_song_row, parent, false);
                    row.findViewById(R.id.song_more).setVisibility(View.GONE);
                    row.findViewById(R.id.song_subtitle).setVisibility(View.GONE);
                }
                Track item = getItem(position);
                CabinCoverView avatar = row.findViewById(R.id.cover_image);
                avatar.setShape(true, 0);
                covers.bind(avatar, api, item.cover);
                TextView name = row.findViewById(R.id.song_title);
                name.setText(item.title);
                name.setTextSize(15);
                name.setTextColor(TEXT);
                row.setBackground(currentTheme.songRowSelector(MainActivity.this));
                row.setActivated(item == detailItem);
                return row;
            }
        };
        artistIndex.setAdapter(artistRows);
    }

    private void loadArtists() {
        BrowseState state = parentList;
        if (state == null || !state.morePages || !MusicApi.ARTISTS.equals(state.source)) return;
        MusicApi source = api;
        moreArtists.setEnabled(false);
        run(() -> source.tracks(state.source, state.nextPage, true), result -> {
            if (state != parentList) return;
            state.items.addAll(result.tracks);
            state.nextPage++;
            state.morePages = result.more;
            moreArtists.setEnabled(true);
            moreArtists.setVisibility(result.more ? View.VISIBLE : View.GONE);
            artistRows.notifyDataSetChanged();
        }, error -> {
            if (state != parentList) return;
            moreArtists.setEnabled(true);
            if (isExpired(error)) logout("会话已失效，请重新登录");
            else Toast.makeText(this, message(error), Toast.LENGTH_SHORT).show();
        });
    }

    private void openFolder(Track track) {
        if (parentList == null) return;
        detailItem = track;
        String source = parentList.source;
        String prefix = MusicApi.ARTISTS.equals(source) ? MusicApi.ARTIST
                : MusicApi.ALBUMS.equals(source) ? MusicApi.ALBUM : "";
        browse(prefix + track.id, false, track.title);
        list.setSelection(0);
    }

    private void refreshDetailHeader() {
        if (artistIndex == null) return;
        boolean detail = parentList != null && detailItem != null && !playlists;
        boolean artistPage = detail && MusicApi.ARTISTS.equals(parentList.source);
        boolean linked = artistPage && linkedArtists();
        artistIndex.setVisibility(linked ? View.VISIBLE : View.GONE);
        moreArtists.setTextColor(MUTED);
        moreArtists.setBackground(currentTheme.transparentTextButtonSelector(this));
        if (linked && artistRows != null) artistRows.notifyDataSetChanged();
        if (!linked && artistRows != null) {
            artistIndex.setAdapter(null);
            artistRows = null;
        }
        boolean showArt = detail && screenDp() >= 700 && getResources().getConfiguration().screenHeightDp >= 420;
        sleeve.setVisibility(showArt ? View.VISIBLE : View.GONE);
        if (showArt) {
            int size = Math.min(160, getResources().getConfiguration().screenHeightDp / 6);
            sleeve.configure(dp(size), artistPage, dp(10));
            covers.bind(sleeve.cover, api, detailItem.cover);
        }
        heading.setMaxWidth(dp(Math.max(100, (screenDp() - geometry().sideWidth -
                (linked ? screenDp() / 5 : 0) - (showArt ? 200 : 0)) / 2)));
        heading.setTextSize(compactTitle != null ? 16 : screenDp() >= 960 ? 30 : 22);
        playAll.setVisibility(detail && screenDp() >= 640 && compactTitle == null ? View.VISIBLE : View.GONE);
        playAll.setEnabled(!tracks.isEmpty());
        playAll.setTextColor(TEXT);
        playAll.setCompoundDrawablesWithIntrinsicBounds(new CabinIcon(CabinIcon.Kind.PLAY, dp(16), TEXT), null, null, null);
        playAll.setBackground(currentTheme.searchPillBackground(this));
        playAll.setPadding(dp(12), 0, dp(12), 0);
    }

    private void bindMusicSources() {
        FrameLayout slot = findViewById(R.id.library_slot);
        neteasePanel = new NeteasePanel(this, prefs, covers, (source, path, queue, selected, next) -> {
            if (playback == null) {
                Toast.makeText(this, "播放器正在启动，请稍后再试", Toast.LENGTH_SHORT).show();
                return;
            }
            startService(new Intent(this, PlaybackService.class));
            playback.play(source, path, queue, selected,
                    next < 0 ? 1 : next / NeteaseSource.PAGE_SIZE + 1, next >= 0);
        });
        View files = findViewById(R.id.files);
        files.setVisibility(api == null ? View.GONE : View.VISIBLE);
        files.setOnClickListener(view -> openFiles());
        Button navigation = findViewById(R.id.netease_settings);
        if (findViewById(R.id.mini_player) != null && getResources().getConfiguration().screenHeightDp < 420) {
            neteasePanel.installCompactBar(findViewById(R.id.nav_bar));
            navigation.setText("栏目 ▾");
        }
        navigation.setOnClickListener(view ->
                neteasePanel.showNavigation(api == null ? () -> showLogin("") : null));
        neteasePanel.setVisibility(View.GONE);
        slot.addView(neteasePanel, new FrameLayout.LayoutParams(-1, -1));
    }

    private void openFiles() {
        if (api != null) FilesActivity.open(this, api, prefs.getString("user", ""));
    }

    private boolean browsingNetease() {
        return neteasePanel != null && (neteasePanel == queueUnderlay || neteasePanel.getVisibility() == View.VISIBLE);
    }

    private void showMusicSourcePicker() {
        new AlertDialog.Builder(this).setTitle("浏览音源")
                .setSingleChoiceItems(new String[]{"飞牛", "网易云"}, browsingNetease() ? 1 : 0,
                        (dialog, choice) -> {
                            dialog.dismiss();
                            showMusicSource(choice == 1);
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showMusicSource(boolean cloud) {
        if (immersiveScreen == null) closeQueuePanel();
        librarySurface().setVisibility(cloud ? View.GONE : View.VISIBLE);
        findViewById(R.id.library_nav_tabs).setVisibility(cloud ? View.INVISIBLE : View.VISIBLE);
        searchButton.setVisibility(cloud ? View.GONE : View.VISIBLE);
        neteasePanel.setVisibility(cloud ? View.VISIBLE : View.GONE);
        if (neteasePanel.useCompactBar(cloud)) {
            View spacer = (View) findViewById(R.id.library_nav_tabs).getParent();
            spacer.setVisibility(cloud || compactTitle != null ? View.GONE : View.INVISIBLE);
            if (compactTitle != null) compactTitle.setVisibility(cloud ? View.GONE : View.VISIBLE);
        }
        refreshSide();
        neteasePanel.setActive(cloud && visible);
        findViewById(R.id.netease_settings).setVisibility(cloud ? View.VISIBLE : View.GONE);
        if (!cloud) {
            covers.setScrollingFling(false);
            updateBrowserMode(playlists);
        }
    }

    private void openStandaloneNetease() {
        generation++;
        openLibrary(null);
    }

    private void closeNeteasePanel() {
        if (neteasePanel != null) neteasePanel.close();
        neteasePanel = null;
    }

    private void bindLibraryTabs() {
        searchButton = findViewById(R.id.search);
        themeToggleButton = findViewById(R.id.theme_toggle);
        settingsButton = findViewById(R.id.settings);
        searchButton.setOnClickListener(view -> showSearch());
        themeToggleButton.setOnClickListener(view -> toggleThemeQuick());
        themeToggleButton.setOnLongClickListener(view -> {
            showThemePicker();
            return true;
        });
        settingsButton.setOnClickListener(view -> showSettings());
        int[] ids = {R.id.tab_all, R.id.tab_artist, R.id.tab_album, R.id.tab_playlist, R.id.tab_favorites, R.id.tab_recent, R.id.tab_roam};
        libraryTabs.clear();
        for (int i = 0; i < ids.length; i++) {
            Button tab = findViewById(ids[i]);
            final int option = i;
            View target = i < 3 ? tab : (View) tab.getParent();
            target.setOnClickListener(view -> selectLibraryTab(option));
            libraryTabs.add(tab);
        }
    }

    private void setIcon(ImageButton button, CabinIcon.Kind icon, int tint) {
        if (button == null) return;
        int size = dimension(R.dimen.icon);
        if (controlBar != null && controlBar.mini && button == toggle) size = dp(32);
        if (controlBar != null && controlBar.immersive) {
            if (button == toggle) size = dp(36);
            else if (button == previous || button == next) size = dp(30);
        }
        button.setImageDrawable(new CabinIcon(icon, size, tint));
    }

    private void endSeekDrag() {
        if (!dragging) return;
        dragging = false;
        draggedTrack = null;
        renderedSecond = -1;
        styleSeek();
    }

    private SeekBar.OnSeekBarChangeListener createSeekListener() {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar widget) {
                dragging = true;
                styleSeek();
                draggedTrack = playback == null ? null : playback.current();
                cancelLyricFade();
            }
            @Override public void onStopTrackingTouch(SeekBar widget) {
                if (!dragging || widget != seek) return;
                if (!seek.canceled() && playback != null && draggedTrack != null) {
                    playback.seek(draggedTrack, widget.getProgress());
                }
                endSeekDrag();
                renderIfVisible();
            }
            @Override public void onProgressChanged(SeekBar widget, int value, boolean fromUser) {
                if (!fromUser || widget != seek) return;
                // Keyboard and accessibility changes have no start/stop touch callbacks.
                if (!dragging) {
                    if (seek.handlingTouch() || playback == null || lastTrack == null) return;
                    playback.seek(lastTrack, value);
                    renderedSecond = -1;
                }
                setTextIfChanged(time, formatTime(value, widget.getMax()));
            }
        };
    }

    private void configureLyricsList(ListView view, LyricsAdapter listAdapter) {
        view.setAdapter(listAdapter);
        view.setClipToPadding(false);
        lyricMeasureRow = null;
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || r - l != or - ol) {
                v.post(() -> {
                    if (lyricList == view) scrollLyricsListToActive(view, false);
                });
            }
        });
        view.setOnTouchListener((v, event) -> handleLyricTouch((ListView) v, event));
    }

    private int screenDp() {
        return getResources().getConfiguration().screenWidthDp;
    }

    private CabinLayout geometry() {
        return new CabinLayout(screenDp(), prefs.getBoolean("sideCollapsed", screenDp() < 960));
    }

    private void compactLibraryHeader(View spacer) {
        // At 240dp high separate title and pagination rows leave no space for songs.
        LinearLayout nav = findViewById(R.id.nav_bar);
        compactTitle = (LinearLayout) heading.getParent();
        ((ViewGroup) compactTitle.getParent()).removeView(compactTitle);
        ((ViewGroup) more.getParent()).removeView(more);
        spacer.setVisibility(View.GONE);
        compactTitle.setPadding(0, 0, 0, 0);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        headingCount.setVisibility(View.GONE);
        more.setSingleLine(true);
        more.setPadding(0, 0, 0, 0);
        more.setTextSize(14);
        compactTitle.addView(more, dp(64), dp(48));
        nav.addView(compactTitle, nav.indexOfChild(spacer), new LinearLayout.LayoutParams(0, dp(48), 1));
        searchButton.getLayoutParams().width = dp(48);
        searchButton.setContentDescription("搜索歌曲");
        searchButton.setText("");
        searchButton.setCompoundDrawablePadding(0);
        searchButton.setPadding(dp(14), 0, 0, 0);
    }

    private void bindLandscape() {
        findViewById(R.id.library_quick_tabs).setVisibility(View.GONE);
        findViewById(R.id.library_quick_divider).setVisibility(View.GONE);
        findViewById(R.id.files).setVisibility(View.GONE);
        View spacer = (View) findViewById(R.id.library_nav_tabs).getParent();
        spacer.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams search = new LinearLayout.LayoutParams(dp(Math.min(360, screenDp() / 3)), dp(48));
        searchButton.setLayoutParams(search);
        searchButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        searchButton.setText(screenDp() >= 720 ? "搜索歌曲" : "搜索");
        searchButton.setCompoundDrawablePadding(dp(10));
        searchButton.setPadding(dp(16), 0, dp(12), 0);
        if (getResources().getConfiguration().screenHeightDp < 320) compactLibraryHeader(spacer);
        if (screenDp() < 760) networkSpeed.setVisibility(View.GONE);
        if (screenDp() < 540) themeToggleButton.setVisibility(View.GONE);
        findViewById(R.id.side_toggle).setOnClickListener(v -> {
            prefs.edit().putBoolean("sideCollapsed", !prefs.getBoolean("sideCollapsed", screenDp() < 960)).apply();
            refreshSide();
        });
        LinearLayout links = findViewById(R.id.side_links);
        for (int option : new int[]{0, 4, 5, 2, 1, 3, 6, 7, 8}) {
            if (api == null && option != 0 && option != 7) continue;
            Button link = new Button(this);
            link.setTag(option);
            link.setOnClickListener(v -> {
                if (option == 7) showMusicSource(true);
                else if (option == 8) openFiles();
                else if (api == null) showLogin("");
                else {
                    if (browsingNetease()) showMusicSource(false);
                    selectLibraryTab(option);
                }
            });
            links.addView(link, -1, dp(48));
        }
        View mini = findViewById(R.id.mini_player);
        mini.getLayoutParams().width = dp(geometry().playerWidth);
        findViewById(R.id.mini_more).setOnClickListener(v -> showMiniMenu());
        findViewById(R.id.mini_volume).setOnClickListener(v -> showVolume());
        findViewById(R.id.mini_volume).setVisibility(geometry().volume ? View.VISIBLE : View.GONE);
        moveControls(false);
    }

    private android.graphics.drawable.GradientDrawable surface(int fill, int radius, int border) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(1, border);
        return shape;
    }

    private void refreshSide() {
        LinearLayout links = findViewById(R.id.side_links);
        if (links == null) return;
        int width = geometry().sideWidth;
        boolean small = width == 56;
        View side = findViewById(R.id.side_panel);
        side.getLayoutParams().width = dp(width);
        side.requestLayout();
        boolean dark = currentTheme == CabinTheme.DARK;
        side.setBackground(surface(dark ? 0x70201e28 : 0xaaffffff, 20, dark ? 0x22ffffff : 0x14000000));
        TextView brand = findViewById(R.id.side_brand);
        brand.setVisibility(getResources().getConfiguration().screenHeightDp >= 580 ? View.VISIBLE : View.GONE);
        brand.setText(small ? "" : "飞牛音乐");
        brand.setTextColor(TEXT);
        android.graphics.drawable.Drawable logo = getResources().getDrawable(R.mipmap.ic_launcher);
        logo.setBounds(0, 0, dp(28), dp(28));
        brand.setCompoundDrawables(logo, null, null, null);
        String[] names = {api == null ? "登录飞牛" : "首页", "歌手", "专辑", "歌单", "收藏", "最近", "漫游", "网易云", "文件夹"};
        for (int i = 0; i < links.getChildCount(); i++) {
            Button link = (Button) links.getChildAt(i);
            int option = (Integer) link.getTag();
            boolean active = browsingNetease() ? option == 7 : selectedTab == option;
            CabinIcon.Kind icon = option == 0 ? CabinIcon.Kind.HOME : option == 7 ? CabinIcon.Kind.CLOUD :
                    option == 8 ? CabinIcon.Kind.FOLDER : LIBRARY_TAB_ICONS[option];
            styleSideLink(link, names[option], icon, active, small);
        }
        styleSideLink(findViewById(R.id.side_toggle), small ? "展开" : "收起",
                small ? CabinIcon.Kind.MENU : CabinIcon.Kind.BACK, false, small);
    }

    private void styleSideLink(Button button, String name, CabinIcon.Kind icon, boolean active, boolean small) {
        int color = active ? TEXT : currentTheme.navUnselectedText;
        button.setText(small ? "" : name);
        button.setTextSize(16);
        button.setContentDescription(name);
        button.setSelected(active);
        button.setTextColor(color);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setCompoundDrawablePadding(small ? 0 : dp(12));
        button.setCompoundDrawablesWithIntrinsicBounds(new CabinIcon(icon, dp(22), color), null, null, null);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        int tint = currentTheme == CabinTheme.DARK ? 0x22ffffff : 0x16000000;
        states.addState(new int[]{android.R.attr.state_pressed}, surface(tint, 12, GREEN));
        states.addState(new int[]{android.R.attr.state_focused}, surface(tint, 12, GREEN));
        states.addState(new int[0], surface(active ? tint : 0, 12, 0));
        button.setBackground(states);
        button.setPadding(dp(13), 0, 0, 0);
    }

    private void showVolume() {
        android.media.AudioManager audio = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        int stream = android.media.AudioManager.STREAM_MUSIC;
        SeekBar slider = new SeekBar(this);
        slider.setPadding(dp(28), dp(24), dp(28), dp(24));
        slider.setMax(audio.getStreamMaxVolume(stream));
        slider.setProgress(audio.getStreamVolume(stream));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (user) audio.setStreamVolume(stream, value, 0);
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        new AlertDialog.Builder(this).setTitle(R.string.volume).setView(slider)
                .setPositiveButton("完成", null).show();
    }

    private void showMiniMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (details.isEnabled()) {
            labels.add("歌曲详情");
            actions.add(this::showTrackDetails);
        }
        if (geometry().compact) {
            labels.add("切换播放模式");
            actions.add(() -> playbackModeButton.performClick());
            if (favorite.isEnabled()) {
                labels.add(Boolean.TRUE.equals(currentFavorite) ? "取消收藏" : "收藏");
                actions.add(this::toggleFavorite);
            }
        }
        labels.add("媒体音量");
        actions.add(this::showVolume);
        new AlertDialog.Builder(this).setItems(labels.toArray(new String[0]),
                (dialog, which) -> actions.get(which).run()).show();
    }

    private void bindPlayer() {
        playerCover = findViewById(R.id.player_cover);
        playerFormat = findViewById(R.id.player_format);
        now = findViewById(R.id.now_title);
        artist = findViewById(R.id.now_artist);
        favorite = findViewById(R.id.favorite);
        details = findViewById(R.id.details);
        lyricList = findViewById(R.id.lyrics);
        lyricScrubGuide = findViewById(R.id.lyric_scrub_guide);
        lyricScrubLine = findViewById(R.id.lyric_scrub_line);
        lyricScrubTime = findViewById(R.id.lyric_scrub_time);
        seek = findViewById(R.id.seek);
        time = findViewById(R.id.elapsed);
        durationText = findViewById(R.id.duration);
        controlBar = findViewById(R.id.control_bar);
        timeline = findViewById(R.id.timeline);
        previous = findViewById(R.id.previous);
        next = findViewById(R.id.next);
        toggle = findViewById(R.id.play_pause);
        queueButton = findViewById(R.id.queue);
        playbackModeButton = findViewById(R.id.mode);

        playerCover.setShape(false, dimension(R.dimen.player_cover_radius));
        displayedPlaying = null;
        displayedFavorite = null;
        renderTransportIcons(false, false);

        favorite.setOnClickListener(view -> toggleFavorite());
        details.setOnClickListener(view -> showTrackDetails());
        previous.setOnClickListener(view -> { if (playback != null) playback.skip(-1); });
        next.setOnClickListener(view -> { if (playback != null) playback.skip(1); });
        toggle.setOnClickListener(view -> {
            if (playback == null) return;
            if (!playback.state().error.isEmpty()) startService(new Intent(this, PlaybackService.class));
            playback.toggle();
        });
        queueButton.setOnClickListener(view -> {
            if (immersiveScreen == null && getResources().getConfiguration().orientation
                    != android.content.res.Configuration.ORIENTATION_LANDSCAPE) showPlaybackQueue();
            else if (queuePanel != null) closeQueuePanel();
            else openQueuePanel();
        });
        playbackModeButton.setOnClickListener(view -> setPlaybackMode(PlaybackMode.read(prefs).next()));

        lyricAdapter = new LyricsAdapter();
        configureLyricsList(lyricList, lyricAdapter);
        seek.setOnSeekBarChangeListener(createSeekListener());
        updateTransportEnabledState(false, false, 0);
    }

    private void renderTransportIcons(boolean playing, boolean saved) {
        if (!Objects.equals(displayedPlaying, playing)) {
            displayedPlaying = playing;
            CabinIcon.Kind playKind = playing ? CabinIcon.Kind.PAUSE : CabinIcon.Kind.PLAY;
            String playDesc = getString(playing ? R.string.action_pause : R.string.action_play);
            setIcon(toggle, playKind, controlBar.mini ? TEXT : currentTheme.controlAccentText());
            if (toggle != null) toggle.setContentDescription(playDesc);
        }
        if (!Objects.equals(displayedFavorite, saved)) {
            displayedFavorite = saved;
            CabinIcon.Kind heartKind = saved ? CabinIcon.Kind.HEART_FILLED : CabinIcon.Kind.HEART;
            String heartDesc = getString(saved ? R.string.action_unfavorite : R.string.action_favorite);
            if (favorite != null) {
                setIcon(favorite, heartKind, saved ? 0xffed4264 : currentTheme.controlBarIcon);
                favorite.setContentDescription(heartDesc);
            }
        }
    }

    private void updateTransportEnabledState(boolean hasTrack, boolean canSeek, int maxProgress) {
        setEnabledIfChanged(seek, canSeek);
        setEnabledIfChanged(toggle, hasTrack);
        setEnabledIfChanged(previous, hasTrack);
        setEnabledIfChanged(next, hasTrack);
        setEnabledIfChanged(favorite, hasTrack && playback != null && playback.source() != null
                && !playback.source().isNetease());
        setEnabledIfChanged(details, hasTrack);
        setEnabledIfChanged(queueButton, hasTrack || queuePanel != null);
        setEnabledIfChanged(playbackModeButton, true);
        if (!hasTrack && !dragging && !lyricScrubbing && seek != null) {
            seek.setMax(Math.max(1, maxProgress));
            seek.setProgress(0);
        }
    }

    private void openImmersivePlayer() {
        if (immersiveScreen != null || !controlBar.mini) return;
        LinearLayout root = findViewById(R.id.cabin_root);
        View panel = findViewById(R.id.player_panel);
        LinearLayout header = findViewById(R.id.player_header);
        FrameLayout playerSlot = findViewById(R.id.player_slot);
        immersiveScreen = getLayoutInflater().inflate(R.layout.cabin_immersive, root, false);
        FrameLayout player = immersiveScreen.findViewById(R.id.immersive_player);
        FrameLayout art = immersiveScreen.findViewById(R.id.immersive_art);
        closeQueuePanel();
        moveControls(true);
        playerSlot.removeView(panel);
        player.addView(panel);
        header.removeView(playerCover);
        art.addView(playerCover, 0, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));
        art.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int side = Math.round(Math.min(r - l, b - t) * 0.75f);
            if (playerCover.getParent() != art || playerCover.getLayoutParams().width == side) return;
            playerCover.setLayoutParams(new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
        });
        root.findViewById(R.id.nav_bar).setVisibility(View.GONE);
        root.findViewById(R.id.workspace_split).setVisibility(View.GONE);
        root.addView(immersiveScreen);
        immersiveScreen.findViewById(R.id.immersive_back).setOnClickListener(v -> closeImmersivePlayer());

        applyImmersiveTheme();
    }

    private void closeImmersivePlayer() {
        if (immersiveScreen == null) return;
        closeQueuePanel();
        LinearLayout panel = findViewById(R.id.player_panel);
        LinearLayout header = findViewById(R.id.player_header);
        FrameLayout playerSlot = findViewById(R.id.player_slot);
        ((ViewGroup) playerCover.getParent()).removeView(playerCover);
        header.addView(playerCover, 0);
        ((ViewGroup) panel.getParent()).removeView(panel);
        playerSlot.addView(panel);
        moveControls(false);
        ((ViewGroup) immersiveScreen.getParent()).removeView(immersiveScreen);
        immersiveScreen = null;
        findViewById(R.id.nav_bar).setVisibility(View.VISIBLE);
        findViewById(R.id.workspace_split).setVisibility(View.VISIBLE);
        covers.scheduleVisible();
        panel.setBackground(currentTheme.playerPanelBackground(this));
        int vertical = dimension(R.dimen.player_vertical_padding);
        panel.setPadding(dp(18), vertical, dp(18), vertical);
    }

    // Keep the same views, listeners and playback state across both landscape layouts.
    private void moveControls(boolean expanded) {
        endSeekDrag();
        LinearLayout panel = findViewById(R.id.player_panel);
        LinearLayout header = findViewById(R.id.player_header);
        LinearLayout mini = findViewById(R.id.mini_player);
        LinearLayout center = findViewById(R.id.mini_center);
        ((ViewGroup) header.getParent()).removeView(header);
        ((ViewGroup) timeline.getParent()).removeView(timeline);
        if (controlBar.getParent() != null) ((ViewGroup) controlBar.getParent()).removeView(controlBar);
        ImageButton[] buttons = {previous, toggle, next, playbackModeButton, favorite, queueButton};
        for (ImageButton button : buttons) ((ViewGroup) button.getParent()).removeView(button);
        controlBar.immersive = expanded;
        controlBar.mini = !expanded;
        header.setGravity(expanded ? Gravity.TOP : Gravity.CENTER_VERTICAL);
        View.OnClickListener open = expanded ? null : v -> openImmersivePlayer();
        for (View target : new View[]{header, playerCover, now, artist}) {
            target.setOnClickListener(open);
            target.setClickable(!expanded);
        }
        header.setFocusable(!expanded);
        header.setContentDescription(expanded ? null : getString(R.string.immersive_open));
        if (lastTrack == null) now.setText(expanded ? R.string.select_song : R.string.mini_idle);
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        ((View) playerFormat.getParent()).setVisibility(expanded ? View.VISIBLE : View.GONE);
        now.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                dimension(expanded ? R.dimen.size_player : R.dimen.size_song));
        if (expanded) {
            panel.addView(header, 0, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout host = (LinearLayout) immersiveScreen;
            host.addView(timeline, -1, dp(56));
            for (ImageButton button : buttons) {
                button.setVisibility(View.VISIBLE);
                controlBar.addView(button, dp(48), dp(48));
            }
            host.addView(controlBar, -1, dp(84));
        } else {
            playerCover.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
            center.addView(header, -1, dimension(R.dimen.mini_row_height));
            center.addView(timeline, -1, dp(26));
            boolean compact = geometry().compact;
            for (int i = 0; i < buttons.length; i++) {
                int size = i == 1 && !compact ? dp(56) : dp(48);
                buttons[i].setVisibility(compact && (i == 3 || i == 4) ? View.GONE : View.VISIBLE);
                mini.addView(buttons[i], i < 3 ? i : mini.getChildCount() - 1,
                        new LinearLayout.LayoutParams(size, size));
            }
        }
        time.setVisibility(expanded || geometry().playerWidth >= 660 ? View.VISIBLE : View.GONE);
        durationText.setVisibility(time.getVisibility());
        toggle.setBackground(expanded ? currentTheme.circularPlaySelector() : currentTheme.flatCircleButtonSelector());
        controlBar.setBackground(expanded ? currentTheme.controlBarBackground(this) : null);
        time.setTextSize(expanded ? 16 : 13);
        durationText.setTextSize(expanded ? 16 : 13);
        styleSeek();
        setIcon(previous, CabinIcon.Kind.PREVIOUS, currentTheme.controlBarIcon);
        setIcon(next, CabinIcon.Kind.NEXT, currentTheme.controlBarIcon);
        if (displayedPlaying != null) {
            setIcon(toggle, displayedPlaying ? CabinIcon.Kind.PAUSE : CabinIcon.Kind.PLAY,
                    expanded ? currentTheme.controlAccentText() : TEXT);
        }
    }

    private void openQueuePanel() {
        PlaybackService service = playback;
        if (service == null) return;
        if (queuePanel == null) {
            FrameLayout host = findViewById(immersiveScreen == null ? R.id.library_slot : R.id.immersive_art);
            queuePanel = getLayoutInflater().inflate(R.layout.cabin_queue, host, false);
            host.addView(queuePanel);
            queueUnderlay = immersiveScreen != null ? playerCover
                    : browsingNetease() ? neteasePanel : librarySurface();
            queueUnderlay.setVisibility(View.INVISIBLE);
            queuePanel.findViewById(R.id.immersive_queue_close)
                    .setOnClickListener(v -> closeQueuePanel());
            applyQueueTheme();
        }
        ListView queue = queuePanel.findViewById(R.id.immersive_queue);
        View empty = queuePanel.findViewById(R.id.immersive_queue_empty);
        setIcon(queueButton, CabinIcon.Kind.QUEUE, currentTheme.controlAccent());
        queueButton.setContentDescription(getString(R.string.immersive_close_queue));

        requestedQueueRevision = service.queueRevision();
        int request = ++queueRequest;
        service.readQueue((loaded, selected) -> {
            if (destroyed || service != playback || request != queueRequest) return;
            if (requestedQueueRevision != service.queueRevision()) {
                openQueuePanel();
                return;
            }
            boolean first = queue.getAdapter() == null || queue.getCount() == 0;
            int top = queue.getFirstVisiblePosition();
            int offset = queue.getChildCount() == 0 ? 0 : queue.getChildAt(0).getTop();
            TextView heading = queuePanel.findViewById(R.id.immersive_queue_title);
            heading.setText(getString(R.string.queue_count, loaded.size()));
            ArrayAdapter<Track> rows = new ArrayAdapter<Track>(this, R.layout.cabin_queue_row, loaded) {
                @Override public View getView(int position, View row, ViewGroup parent) {
                    if (row == null) {
                        row = getLayoutInflater().inflate(R.layout.cabin_queue_row, parent, false);
                        if (immersiveScreen != null) row.getLayoutParams().height = dp(64);
                    }
                    if (row.getTag() != currentTheme) {
                        row.setTag(currentTheme);
                        row.setBackground(currentTheme.songRowSelector(MainActivity.this));
                    }
                    boolean current = position == selected;
                    row.setActivated(current);
                    TextView number = row.findViewById(R.id.queue_number);
                    TextView song = row.findViewById(R.id.queue_song);
                    TextView artist = row.findViewById(R.id.queue_artist);
                    TextView state = row.findViewById(R.id.queue_state);
                    number.setText(current ? "♫" : Integer.toString(position + 1));
                    number.setTextColor(current ? GREEN : MUTED);
                    song.setText(getItem(position).title);
                    song.setTextColor(current ? GREEN : TEXT);
                    artist.setText(getItem(position).artist);
                    artist.setTextColor(MUTED);
                    state.setVisibility(current ? View.VISIBLE : View.GONE);
                    state.setText(highlightedPlaying ? R.string.song_playing : R.string.queue_paused);
                    state.setTextColor(GREEN);
                    return row;
                }
            };
            queue.setAdapter(rows);
            queue.setEmptyView(empty);
            if (!first) queue.setSelectionFromTop(top, offset);
            else if (selected >= 0 && selected < loaded.size()) queue.setSelection(selected);
            queue.setOnItemClickListener((parent, row, position, id) -> {
                if (service != playback) return;
                startService(new Intent(this, PlaybackService.class));
                service.selectQueued(position, loaded.get(position));
            });
        });
    }

    private void closeQueuePanel() {
        if (queuePanel == null) return;
        queueRequest++;
        ((ViewGroup) queuePanel.getParent()).removeView(queuePanel);
        queuePanel = null;
        setEnabledIfChanged(queueButton, playback != null && playback.current() != null);
        queueUnderlay.setVisibility(View.VISIBLE);
        queueUnderlay = null;
        covers.scheduleVisible();
        setIcon(queueButton, CabinIcon.Kind.QUEUE, currentTheme.controlBarIcon);
        queueButton.setContentDescription(getString(R.string.action_queue));
    }

    private void applyImmersiveTheme() {
        applyQueueTheme();
        if (immersiveScreen == null) return;
        View panel = findViewById(R.id.player_panel);
        panel.setBackground(null);
        panel.setPadding(dimension(R.dimen.space_md), dimension(R.dimen.space_xs),
                dimension(R.dimen.space_md), dimension(R.dimen.space_xs));
        TextView title = immersiveScreen.findViewById(R.id.immersive_title);
        title.setTextColor(MUTED);
        immersiveScreen.setBackground(currentTheme.immersiveBackground(this));
        ImageButton back = immersiveScreen.findViewById(R.id.immersive_back);
        back.setBackground(currentTheme.flatCircleButtonSelector());
        setIcon(back, CabinIcon.Kind.BACK, currentTheme.moreIconColor);
    }

    private void applyQueueTheme() {
        if (queuePanel == null) return;
        TextView title = queuePanel.findViewById(R.id.immersive_queue_title);
        title.setTextColor(TEXT);
        TextView empty = queuePanel.findViewById(R.id.immersive_queue_empty);
        empty.setTextColor(MUTED);
        queuePanel.setBackground(currentTheme.playerPanelBackground(this));
        ImageButton close = queuePanel.findViewById(R.id.immersive_queue_close);
        close.setBackground(currentTheme.flatCircleButtonSelector());
        setIcon(close, CabinIcon.Kind.BACK, currentTheme.moreIconColor);
        if (queuePanel.getVisibility() == View.VISIBLE) {
            setIcon(queueButton, CabinIcon.Kind.QUEUE, currentTheme.controlAccent());
            ListView queue = queuePanel.findViewById(R.id.immersive_queue);
            if (queue.getAdapter() instanceof BaseAdapter) {
                ((BaseAdapter) queue.getAdapter()).notifyDataSetChanged();
            }
        }
    }

    private void showPlaybackQueue() {
        PlaybackService service = playback;
        if (service == null) return;
        service.readQueue((loaded, selected) -> {
            if (!visible || destroyed || service != playback) return;
            AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.action_queue)
                    .setNegativeButton("关闭", null);
            if (loaded.isEmpty()) dialog.setMessage(R.string.queue_empty);
            else {
                String[] titles = new String[loaded.size()];
                for (int i = 0; i < titles.length; i++) titles[i] = loaded.get(i).title;
                dialog.setSingleChoiceItems(titles, selected, (window, choice) -> {
                    startService(new Intent(this, PlaybackService.class));
                    service.selectQueued(choice, loaded.get(choice));
                    window.dismiss();
                });
            }
            dialog.show();
        });
    }

    private void highlightLibraryTab(int option) {
        selectedTab = option;
        refreshLibraryTabAppearance();
    }

    private void refreshLibraryTabAppearance() {
        refreshSide();
        for (int i = 0; i < libraryTabs.size(); i++) {
            Button tab = libraryTabs.get(i);
            boolean selected = i == selectedTab;
            boolean quickTab = i >= 3;
            int accent = currentTheme == CabinTheme.DARK ? 0xffff565d : 0xffbc2835;
            int color = selected ? (quickTab ? accent : currentTheme.controlAccentText())
                    : currentTheme.navUnselectedText;
            tab.setSelected(selected);
            if (quickTab) {
                FrameLayout target = (FrameLayout) tab.getParent();
                target.setSelected(selected);
                target.getChildAt(1).setBackgroundColor(selected ? accent : android.graphics.Color.TRANSPARENT);
                tab.setTextColor(color);
                tab.setCompoundDrawablesRelativeWithIntrinsicBounds(
                        new CabinIcon(LIBRARY_TAB_ICONS[i], dp(20), color), null, null, null);
            } else {
                setLibraryNavAppearance(tab, LIBRARY_TAB_ICONS[i], color);
            }
            tab.setTypeface(selected ? mediumTypeface() : android.graphics.Typeface.SANS_SERIF);
        }
    }

    private void setLibraryNavAppearance(Button button, CabinIcon.Kind icon, int color) {
        button.setTextColor(color);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(
                new CabinIcon(icon, dimension(R.dimen.nav_icon), color), null, null, null);
    }

    private static android.graphics.Typeface mediumTypeface() {
        return android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL);
    }

    private void selectLibraryTab(int option) {
        if (immersiveScreen == null) closeQueuePanel();
        // Keep the current page usable until roaming has a playable queue.
        if (option == 6) {
            startRoaming();
            return;
        }
        parentList = null;
        highlightLibraryTab(option);
        switch (option) {
            case 0: browse("", false, "全部歌曲"); break;
            case 1: browse(MusicApi.ARTISTS, true, "歌手"); break;
            case 2: browse(MusicApi.ALBUMS, true, "专辑"); break;
            case 3: browse("", true, "歌单"); break;
            case 4: browse(MusicApi.FAVORITES, false, "收藏"); break;
            case 5: showRecent(); break;
            default: break;
        }
    }

    private void startRoaming() {
        if (api == null || playback == null) return;
        int request = ++generation;
        busy = true;
        more.setEnabled(false);
        setLibraryStatus("正在随机挑选曲目…");
        MusicApi source = api;
        run(() -> {
            MusicApi.TrackPage first = source.tracks("", 1, false);
            if (first.tracks.isEmpty()) throw new IllegalStateException("曲库中没有可播放的歌曲");
            return new RoamingStart(first);
        }, start -> {
            if (request != generation || destroyed) return;
            busy = false;
            if (playback == null) {
                more.setEnabled(haveMore);
                setLibraryStatus("播放器尚未连接，请重试");
                return;
            }
            parentList = null;
            detailItem = null;
            highlightLibraryTab(6);
            playlistId = "";
            playlists = false;
            tracks.clear();
            tracks.addAll(start.page.tracks);
            page = 2;
            haveMore = start.page.more;
            libraryTitle = "漫游";
            libraryTotal = start.page.total;
            updateBrowserMode(false);
            adapter.notifyDataSetChanged();
            renderLibraryTitle();
            heading.setVisibility(View.VISIBLE);
            back.setVisibility(View.GONE);
            setLibraryStatus("");
            updateLoadMore();
            startService(new Intent(this, PlaybackService.class));
            playback.setPlaybackMode(PlaybackMode.SHUFFLE);
            playback.play(source, "", tracks, new Random().nextInt(tracks.size()), page, haveMore);
        }, error -> {
            if (request != generation || destroyed) return;
            busy = false;
            more.setEnabled(haveMore);
            setLibraryStatus(message(error));
        });
    }

    private static final class RoamingStart {
        final MusicApi.TrackPage page;
        RoamingStart(MusicApi.TrackPage page) { this.page = page; }
    }

    private final class BrowseState {
        final String source = playlistId;
        final String title = libraryTitle;
        final int total = libraryTotal;
        final List<Track> items = new ArrayList<>(tracks);
        int nextPage = page;
        boolean morePages = haveMore;
        final int first = activeBrowserView().getFirstVisiblePosition();
        final int top = activeBrowserView().getChildCount() == 0 ? 0 : activeBrowserView().getChildAt(0).getTop();
    }

    private void restoreLibrary() {
        if (parentList == null) return;
        BrowseState state = parentList;
        parentList = null;
        detailItem = null;
        generation++;
        playlistId = state.source;
        playlists = true;
        busy = false;
        haveMore = state.morePages;
        page = state.nextPage;
        tracks.clear();
        tracks.addAll(state.items);
        updateBrowserMode(true);
        gridAdapter.notifyDataSetChanged();
        libraryTitle = state.title;
        libraryTotal = state.total;
        renderLibraryTitle();
        heading.setVisibility(View.VISIBLE);
        back.setVisibility(View.GONE);
        setLibraryStatus("");
        updateLoadMore();
        libraryGrid.post(() -> {
            if (Build.VERSION.SDK_INT >= 21) libraryGrid.setSelectionFromTop(state.first, state.top);
            else libraryGrid.setSelection(state.first);
        });
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyDiagnostics.record("应用窗口", event)) return true;
        if (playback != null && playback.handleMediaKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        View focused = getCurrentFocus();
        if (focused instanceof EditText && focused.isFocused()) {
            hideKeyboard(focused);
            focused.clearFocus();
            return;
        }
        if (queuePanel != null) {
            closeQueuePanel();
        } else if (immersiveScreen != null) {
            closeImmersivePlayer();
        } else if (browsingNetease()) {
            if (neteasePanel.up()) return;
            if (api != null) showMusicSource(false);
            else showLogin("");
        } else if (now != null && parentList != null) restoreLibrary();
        else if (now == null) super.onBackPressed();
    }

    private void hideKeyboard(View field) {
        if (field == null) return;
        android.view.inputmethod.InputMethodManager input =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (input != null && field.getWindowToken() != null)
            input.hideSoftInputFromWindow(field.getWindowToken(), 0);
    }

    private void dismissInput(EditText field) {
        hideKeyboard(field);
        field.clearFocus();
    }

    private void showTlsReport(Throwable error, String address, Runnable retry) {
        String text = TlsProblem.describe(error, address);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("HTTPS 连接诊断")
                .setMessage(text)
                .setPositiveButton("复制诊断", (dialog, option) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("HTTPS 连接诊断", text));
                })
                .setNegativeButton("关闭", null);
        if (TlsProblem.canOfferTrust(error)) {
            HttpClients.UntrustedTlsException untrusted = TlsProblem.findUntrusted(error);
            builder.setNeutralButton("信任此证书并重试", (dialog, option) -> {
                HttpClients.getTrustedCerts(this).trust(untrusted.host, untrusted.certificate);
                Toast.makeText(this, "已信任服务器证书，正在重试…", Toast.LENGTH_SHORT).show();
                if (retry != null) retry.run();
            });
        }
        builder.show();
    }

    private void showSearch() {
        Dialog dialog = new Dialog(this, currentTheme == CabinTheme.LIGHT
                ? android.R.style.Theme_Holo_Light_Dialog : android.R.style.Theme_Holo_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.cabin_search_dialog);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(currentTheme.playerPanelBackground(this));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);

        TextView title = dialog.findViewById(R.id.search_dialog_title);
        title.setTextColor(TEXT);
        EditText query = dialog.findViewById(R.id.search_query);
        query.setBackground(currentTheme.gridCardSelector(this));
        int padding = dimension(R.dimen.space_md);
        query.setPadding(padding, 0, padding, 0);
        query.setTextColor(TEXT);
        query.setHintTextColor(MUTED);
        query.setCompoundDrawablesWithIntrinsicBounds(
                new CabinIcon(CabinIcon.Kind.SEARCH, dimension(R.dimen.nav_icon), MUTED),
                null, null, null);

        Button cancel = dialog.findViewById(R.id.search_cancel);
        cancel.setBackground(currentTheme.transparentTextButtonSelector(this));
        cancel.setTextColor(MUTED);
        cancel.setOnClickListener(view -> dialog.cancel());

        Button submit = dialog.findViewById(R.id.search_submit);
        submit.setBackground(currentTheme.primaryButtonSelector(this));
        submit.setTextColor(currentTheme.accentText);
        Runnable search = () -> {
            String keyword = query.getText().toString().trim();
            if (keyword.isEmpty()) return;
            dismissInput(query);
            dialog.dismiss();
            parentList = null;
            highlightLibraryTab(-1);
            browse(MusicApi.SEARCH_SOURCE + keyword, false, "搜索 · " + keyword);
        };
        submit.setOnClickListener(view -> search.run());
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            search.run();
            return true;
        });
        dialog.setOnCancelListener(windowDialog -> dismissInput(query));
        query.requestFocus();
        dialog.show();
        int availableWidth = getWindow().getDecorView().getWidth() - 2 * dimension(R.dimen.space_xl);
        if (availableWidth > 0) {
            window.setLayout(Math.min(dp(440), availableWidth), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showRecent() {
        generation++;
        playlistId = "@recent";
        playlists = false;
        busy = false;
        haveMore = false;
        page = 1;
        tracks.clear();
        tracks.addAll(RecentTracks.read(this, api));
        updateBrowserMode(false);
        back.setVisibility(View.GONE);
        libraryTitle = "最近播放";
        libraryTotal = tracks.size();
        renderLibraryTitle();
        heading.setVisibility(View.VISIBLE);
        setLibraryStatus(tracks.isEmpty() ? "暂无最近播放的歌曲" : "");
        more.setVisibility(View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void browse(String id, boolean folders, String title) {
        browse(id, folders, title, null);
    }

    private void browse(String id, boolean folders, String title, MusicApi.TrackPage firstPage) {
        generation++;
        playlistId = id;
        playlists = folders;
        busy = false;
        haveMore = true;
        page = 1;
        tracks.clear();
        updateBrowserMode(folders);
        (folders ? gridAdapter : adapter).notifyDataSetChanged();
        libraryTitle = title;
        libraryTotal = -1;
        renderLibraryTitle();
        heading.setVisibility(View.VISIBLE);
        back.setVisibility(parentList == null ? View.GONE : View.VISIBLE);
        more.setText(R.string.action_more);
        if (firstPage == null) load();
        else displayPage(firstPage);
    }

    private void load() {
        if (busy || !haveMore || api == null) return;
        int request = generation;
        int requestedPage = page;
        String selected = playlistId;
        boolean folders = playlists;
        MusicApi source = api;
        busy = true;
        more.setEnabled(false);
        more.setVisibility(View.VISIBLE);
        more.setText(R.string.action_loading);
        setLibraryStatus("正在加载…");
        run(() -> source.tracks(selected, requestedPage, folders), result -> {
            if (request != generation) return;
            if (!folders && playback != null) playback.append(source, selected, requestedPage, result);
            displayPage(result);
        }, error -> {
            if (request != generation) return;
            busy = false;
            if (isExpired(error)) { logout("会话已失效，请重新登录"); return; }
            setLibraryStatus(message(error));
            more.setVisibility(View.VISIBLE);
            more.setText(R.string.action_retry);
            more.setEnabled(true);
        });
    }

    private void displayPage(MusicApi.TrackPage result) {
        tracks.addAll(result.tracks);
        (playlists ? gridAdapter : adapter).notifyDataSetChanged();
        page++;
        haveMore = result.more && (!playlists || !playlistId.isEmpty());
        libraryTotal = result.total >= 0 ? result.total : haveMore ? -1 : tracks.size();
        renderLibraryTitle();
        busy = false;
        updateLoadMore();
        setLibraryStatus(tracks.isEmpty() ? "暂无内容" : "");
        if (page == 2 && linkedArtists() && MusicApi.ARTISTS.equals(playlistId) && !tracks.isEmpty())
            select(0);
    }

    private void updateLoadMore() {
        more.setVisibility(haveMore || (!tracks.isEmpty() && artistIndex == null) ? View.VISIBLE : View.GONE);
        more.setEnabled(haveMore && !busy);
        if (busy) {
            more.setText(R.string.action_loading);
            return;
        }
        if (!haveMore) {
            more.setText(R.string.action_no_more);
            return;
        }
        if (compactTitle != null) {
            more.setText(R.string.action_more);
            return;
        }
        String label = getString(R.string.action_more);
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder(label).append("  ");
        CabinIcon chevron = new CabinIcon(CabinIcon.Kind.DOWN, dimension(R.dimen.nav_icon), MUTED);
        chevron.setBounds(0, 0, chevron.getIntrinsicWidth(), chevron.getIntrinsicHeight());
        text.setSpan(new CenteredImageSpan(chevron), text.length() - 1, text.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        more.setText(text);
    }

    private void renderLibraryTitle() {
        if (heading == null) return;
        refreshDetailHeader();
        heading.setTextColor(TEXT);
        setTextIfChanged(heading, libraryTitle);
        if (headingCount != null) {
            headingCount.setTextColor(MUTED);
            String unit = MusicApi.ARTISTS.equals(playlistId) ? "位歌手"
                    : MusicApi.ALBUMS.equals(playlistId) ? "张专辑" : playlists ? "个歌单" : "首";
            String countText = libraryTotal < 0 ? "" : String.format(Locale.US, "%,d %s", libraryTotal, unit);
            setTextIfChanged(headingCount, countText);
        }
    }

    private static final class CenteredImageSpan extends android.text.style.ImageSpan {
        CenteredImageSpan(android.graphics.drawable.Drawable drawable) {
            super(drawable);
        }

        @Override public void draw(android.graphics.Canvas canvas, CharSequence text, int start, int end,
                float x, int top, int y, int bottom, android.graphics.Paint paint) {
            android.graphics.drawable.Drawable d = getDrawable();
            android.graphics.Paint.FontMetricsInt fm = paint.getFontMetricsInt();
            int centerY = y + (fm.descent + fm.ascent) / 2;
            int transY = centerY - d.getBounds().height() / 2;
            canvas.save();
            canvas.translate(x, transY);
            d.draw(canvas);
            canvas.restore();
        }
    }

    private void setLibraryStatus(String text) {
        status.setText(text);
        int visibility = text.isEmpty() ? View.GONE : View.VISIBLE;
        if (status.getVisibility() != visibility) status.setVisibility(visibility);
    }

    private void select(int position) {
        Track track = tracks.get(position);
        if (playlists) {
            parentList = new BrowseState();
            boolean linked = linkedArtists() && MusicApi.ARTISTS.equals(playlistId);
            if (linked) showArtistIndex();
            openFolder(track);
            if (linked) artistIndex.setSelection(position);
        }
        else if (playback != null) {
            covers.setPlaybackBusy(true);
            startService(new Intent(this, PlaybackService.class));
            playback.play(api, playlistId, tracks, position, page, haveMore);
        }
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            updateNetworkSpeed();
            if (visible && !destroyed) handler.postDelayed(this, 1000);
        }
    };

    private void renderIfVisible() {
        if (visible && !destroyed && now != null && playback != null) render();
    }

    private void updateNetworkSpeed() {
        if (networkSpeed == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (!receiveRate.shouldSample(now)) return;
        double speed = receiveRate.sample(now, android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid()));
        String value;
        if (speed < 0) value = getString(R.string.network_speed_pending);
        else if (speed >= 1048576) value = getString(R.string.network_speed_mib, speed / 1048576);
        else value = getString(R.string.network_speed_kib, speed / 1024);
        setTextIfChanged(networkSpeed, value);
        networkSpeed.setContentDescription(value);
    }

    private String extractFormatBadge(org.json.JSONObject response) {
        if (response == null) return "";
        org.json.JSONObject entry = response.optJSONObject("track");
        if (entry == null) entry = response;
        org.json.JSONObject audio = response.optJSONObject("audioSpec");
        if (audio == null) audio = entry.optJSONObject("audioSpec");
        if (audio == null) return "";
        String format = audio.optString("format", "").trim();
        if (format.isEmpty()) format = audio.optString("codec", "").trim();
        return format.toUpperCase(Locale.ROOT);
    }

    private void updateFeatureCover(MusicApi source, Track track) {
        String coverId = track == null || track.cover == null ? "" : track.cover;
        String key = (source == null ? "" : source.base) + "|" + coverId;
        if (Objects.equals(renderedCoverKey, key)) return;
        renderedCoverKey = key;
        int req = ++coverGeneration;
        if (playerCover != null) playerCover.setImageDrawable(null);
        if (source == null || coverId.isEmpty()) return;
        covers.loadFeatureCover(source, coverId, bitmap -> {
            if (destroyed || req != coverGeneration) return;
            if (playerCover != null) playerCover.setImageBitmap(bitmap);
        });
    }

    private void render() {
        PlaybackService.State state = playback.state();
        if (dragging && (state.track != draggedTrack || state.duration <= 0)) endSeekDrag();
        covers.setPlaybackBusy(!state.status.isEmpty() || dragging);
        Track track = state.track;
        Track old = lastTrack;
        if (track != lastTrack) {
            clearLyricScrub();
            lastTrack = track;
            lyrics = null;
            lyricStamps.clear();
            lyricTexts.clear();
            renderedLyrics = null;
            renderedLyricTime = null;
            if (lyricAdapter != null) lyricAdapter.notifyDataSetChanged();
            currentMetadata = null;
            currentFavorite = null;
            if (track != null && state.source != null && !state.source.isNetease()) {
                currentFavorite = state.source.sameSession(api) ? changedFavorites.get(track.id) : null;
                if (currentFavorite == null) currentFavorite = track.saved;
            }
            requestedTrackInfo = false;
        }
        updateFeatureCover(state.source, track);
        if (queuePanel != null && requestedQueueRevision != playback.queueRevision()) {
            openQueuePanel();
        }
        if (old != track || highlightedPlaying != state.playing) {
            highlightedPlaying = state.playing;
            applyQueueTheme();
            refreshVisibleSongRows(old, track);
        }
        if (track != null && !requestedTrackInfo && state.playing
                && state.status.isEmpty() && state.position > 0) {
            requestedTrackInfo = true;
            MusicApi source = state.source;
            if (currentMetadata == null) loadMetadata(source, track, false);
            run(() -> new Lyrics(source.lyrics(track.id)), result -> {
                if (playback != null && playback.current() == track) {
                    lyrics = result;
                    rebuildLyricEntries();
                    renderIfVisible();
                }
            }, error -> {
                if (isExpired(error) && playback != null && playback.current() == track &&
                        api != null && source.base.equals(api.base) && source.token.equals(api.token)) {
                    logout("会话已失效，请重新登录");
                }
            });
        }
        boolean hasTrack = track != null;
        boolean saved = Boolean.TRUE.equals(currentFavorite);
        renderTransportIcons(state.playing, saved);
        int position = state.position;
        int duration = state.duration;
        String titleValue = hasTrack ? track.title : getString(controlBar.mini ? R.string.mini_idle : R.string.select_song);
        String artistLine = !state.error.isEmpty() ? state.error
                : !state.status.isEmpty() ? state.status : hasTrack ? track.artist : "";
        String formatBadge = hasTrack ? extractFormatBadge(currentMetadata) : "";
        setTextIfChanged(now, titleValue);
        setTextIfChanged(artist, artistLine);
        if (playerFormat != null) {
            setTextIfChanged(playerFormat, formatBadge);
            playerFormat.setVisibility(formatBadge.isEmpty() ? View.GONE : View.VISIBLE);
        }

        int lyricVis = showLyricsEnabled ? View.VISIBLE : View.INVISIBLE;
        if (lyricList != null && lyricList.getVisibility() != lyricVis) lyricList.setVisibility(lyricVis);
        if (showLyricsEnabled && !lyricScrubbing) {
            renderLyrics(position, state.playing && state.status.isEmpty() && !dragging);
        }
        if (!dragging && !lyricScrubbing) {
            int maximum = Math.max(1, duration);
            if (seek != null) {
                if (seek.getMax() != maximum) seek.setMax(maximum);
                if (seek.getProgress() != position) seek.setProgress(position);
            }
            int second = position / 1000;
            if (renderedSecond != second || renderedDuration != duration) {
                renderedSecond = second;
                if (time != null) time.setText(formatTime(position, duration));
            }
        }
        if (renderedDuration != duration) {
            renderedDuration = duration;
            if (durationText != null) durationText.setText(formatTime(duration));
        }
        updateTransportEnabledState(hasTrack, duration > 0, duration);
        if (hasTrack && state.source != null && !favoriteWrites.isEmpty()
                && favoriteWrites.contains(new FavoriteWrite(state.source, track.id))) {
            setEnabledIfChanged(favorite, false);
        }
    }

    private void rebuildLyricEntries() {
        lyricStamps.clear();
        lyricTexts.clear();
        if (lyrics != null && !lyrics.isEmpty()) {
            for (Integer t = lyrics.adjacentTimestamp(null, 1); t != null; t = lyrics.adjacentTimestamp(t, 1)) {
                lyricStamps.add(t);
                lyricTexts.add(lyrics.lineAtTimestamp(t));
            }
        }
        renderedLyrics = null;
        renderedLyricTime = null;
        if (lyricAdapter != null) lyricAdapter.notifyDataSetChanged();
    }

    private void renderLyrics(int position, boolean animate) {
        Integer active = lyrics == null ? null : lyrics.activeTimestamp(position);
        renderLyricsAtTimestamp(position, active, animate);
    }

    private void renderLyricsAtTimestamp(int position, Integer active, boolean animate) {
        if (renderedLyrics == lyrics && Objects.equals(renderedLyricTime, active)) return;
        renderedLyrics = lyrics;
        renderedLyricTime = active;
        if (lyricAdapter != null) lyricAdapter.notifyDataSetChanged();
        scrollLyricsListToActive(lyricList, animate);
    }

    private void scrollLyricsListToActive(ListView listView, boolean smooth) {
        if (listView == null || listView.getWidth() == 0 || listView.getHeight() == 0) return;
        int index = renderedLyricTime == null ? 0 : lyricStamps.indexOf(renderedLyricTime);
        if (index < 0) return;
        lyricMeasureRow = lyricAdapter.getView(index, lyricMeasureRow, listView);
        lyricMeasureRow.measure(View.MeasureSpec.makeMeasureSpec(listView.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int pad = Math.max(0, (listView.getHeight() - lyricMeasureRow.getMeasuredHeight()) / 2);
        if (listView.getPaddingTop() != pad) {
            listView.setPadding(0, pad, 0, pad);
            smooth = false;
        }
        if (smooth) listView.smoothScrollToPositionFromTop(index, 0, 220);
        else listView.setSelectionFromTop(index, 0);
    }

    private boolean handleLyricTouch(ListView view, MotionEvent event) {
        boolean ready = playback != null && lyrics != null && !lyrics.isEmpty()
                && showLyricsEnabled
                && playback.current() != null && playback.state().duration > 0;
        int action = event.getActionMasked();
        if (!ready) {
            clearLyricScrub();
            return false;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            lyricDownY = event.getY();
            lyricLastStepY = event.getY();
            lyricMoved = false;
            lyricScrubTrack = playback.current();
            lyricScrubTimestamp = lyrics.activeTimestamp(playback.state().position);
            return true;
        }
        if (playback.current() != lyricScrubTrack) {
            clearLyricScrub();
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float slop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (!lyricMoved && Math.abs(event.getY() - lyricDownY) > slop) {
                lyricMoved = true;
                lyricScrubbing = true;
                lyricLastStepY = event.getY();
                showLyricScrubPreview(lyricScrubTimestamp);
            }
            if (lyricMoved) {
                int stepPx = dp(32);
                float delta = event.getY() - lyricLastStepY;
                while (Math.abs(delta) >= stepPx) {
                    int step = delta < 0 ? 1 : -1;
                    Integer next = lyrics.adjacentTimestamp(lyricScrubTimestamp, step);
                    if (next != null) lyricScrubTimestamp = next;
                    lyricLastStepY += delta < 0 ? -stepPx : stepPx;
                    delta = event.getY() - lyricLastStepY;
                }
                showLyricScrubPreview(lyricScrubTimestamp);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (lyricMoved) {
                Integer target = lyricScrubTimestamp;
                Track targetTrack = lyricScrubTrack;
                clearLyricScrub();
                if (target != null) seekToLyricTimestamp(targetTrack, target);
                else renderIfVisible();
            } else {
                int pos = view.pointToPosition((int) event.getX(), (int) event.getY());
                if (pos >= 0 && pos < lyricStamps.size()) {
                    Integer target = lyricStamps.get(pos);
                    if (target != null) seekToLyricTimestamp(lyricScrubTrack, target);
                }
                clearLyricScrub();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            clearLyricScrub();
            renderIfVisible();
            return true;
        }
        return false;
    }

    private void showLyricScrubPreview(Integer stamp) {
        int duration = playback == null ? 0 : playback.state().duration;
        int clamped = stamp == null ? 0 : Math.max(0, Math.min(stamp, Math.max(0, duration)));
        renderLyricsAtTimestamp(clamped, stamp, false);
        if (lyricScrubGuide != null && lyricScrubTime != null) {
            lyricScrubTime.setText(formatTime(clamped));
            if (lyricScrubGuide.getVisibility() != View.VISIBLE) lyricScrubGuide.setVisibility(View.VISIBLE);
        }
        if (!dragging) syncSeekDisplay(clamped, duration);
    }

    private void clearLyricScrub() {
        lyricScrubbing = false;
        lyricMoved = false;
        lyricScrubTimestamp = null;
        lyricScrubTrack = null;
        if (lyricScrubGuide != null && lyricScrubGuide.getVisibility() != View.GONE) {
            lyricScrubGuide.setVisibility(View.GONE);
        }
    }

    private void seekToLyricTimestamp(Track track, int rawTimestamp) {
        if (playback == null || track == null) return;
        int duration = playback.state().duration;
        if (duration <= 0) return;
        int target = Math.max(0, Math.min(rawTimestamp, duration));
        Integer stamp = lyrics == null ? null : lyrics.activeTimestamp(target);
        renderLyricsAtTimestamp(target, stamp, false);
        syncSeekDisplay(target, duration);
        playback.seek(track, target);
    }

    private void syncSeekDisplay(int position, int duration) {
        int maximum = Math.max(1, duration);
        if (seek != null) {
            if (seek.getMax() != maximum) seek.setMax(maximum);
            seek.setProgress(position);
        }
        renderedSecond = position / 1000;
        if (time != null) time.setText(formatTime(position, duration));
    }

    private void cancelLyricFade() {
        // Legacy animation helper retained as no-op for SeekBar touch listener cleanliness.
    }

    private final class LyricsAdapter extends BaseAdapter {
        @Override public int getCount() {
            return lyricStamps.isEmpty() ? 1 : lyricStamps.size();
        }

        @Override public Object getItem(int position) {
            return lyricStamps.isEmpty() ? "" : lyricTexts.get(position);
        }

        @Override public long getItemId(int position) {
            return position;
        }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            TextView row = (TextView) convertView;
            if (row == null) {
                row = (TextView) getLayoutInflater().inflate(R.layout.cabin_lyric_line, parent, false);
            }
            if (lyricStamps.isEmpty()) {
                Track track = playback == null ? null : playback.current();
                row.setText(track == null ? "" : getString(R.string.lyrics_empty));
                row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
                row.setTextColor(currentTheme.textMuted);
                row.setTypeface(null, android.graphics.Typeface.NORMAL);
                return row;
            }
            Integer stamp = lyricStamps.get(position);
            boolean active = Objects.equals(stamp, renderedLyricTime);
            int activeIdx = renderedLyricTime == null ? -1 : lyricStamps.indexOf(renderedLyricTime);
            int distance = activeIdx < 0 ? 1 : Math.abs(position - activeIdx);
            String lineText = lyricTexts.get(position);
            boolean credit = !active && isLyricCredit(lineText);
            row.setText(lineText);
            int textSize = active ? R.dimen.size_lyric : credit ? R.dimen.size_secondary
                    : distance <= 1 ? R.dimen.size_neighbor : R.dimen.size_lyric_distant;
            row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(textSize));
            row.setTextColor(active ? TEXT
                    : credit ? currentTheme.lyricCreditColor
                    : distance <= 1 ? MUTED : currentTheme.textMuted);
            row.setTypeface(active ? mediumTypeface() : android.graphics.Typeface.SANS_SERIF);
            return row;
        }
    }

    static boolean isLyricCredit(String line) {
        if (line == null) return false;
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.length() > 48) return false;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        String[] prefixes = {
                "词：", "词:", "词 ", "作词", "曲：", "曲:", "曲 ", "作曲",
                "编曲", "制作人", "混音", "母带", "录音", "吉他", "贝斯", "鼓：", "鼓:", "和声",
                "lyrics", "lyricist", "composed", "composer", "arranged", "arrangement",
                "written by", "music by", "produced by", "producer"
        };
        for (String prefix : prefixes) {
            if (lower.startsWith(prefix)) return true;
        }
        return false;
    }

    private boolean setTextIfChanged(TextView view, String text) {
        if (android.text.TextUtils.equals(view.getText(), text)) return false;
        view.setText(text);
        return true;
    }

    private void setEnabledIfChanged(View view, boolean enabled) {
        if (view.isEnabled() != enabled) view.setEnabled(enabled);
    }

    private void applyFavoriteMetadata(MusicApi source, Track track, org.json.JSONObject entry, int revision) {
        if (source.isNetease() || revision != favoriteRevision || entry.isNull("isFavorite")
                || favoriteWrites.contains(new FavoriteWrite(source, track.id))) return;
        currentFavorite = entry.optBoolean("isFavorite");
        if (source.sameSession(api)) {
            changedFavorites.put(track.id, currentFavorite);
            refreshVisibleSongRows(track, track);
        }
    }

    private void loadMetadata(MusicApi source, Track track, boolean show) {
        int revision = favoriteRevision;
        run(() -> source.metadata(track.id), response -> {
            if (!isPlayingTrack(source, track)) return;
            currentMetadata = response;
            org.json.JSONObject entry = response.optJSONObject("track");
            if (entry == null) entry = response;
            applyFavoriteMetadata(source, track, entry, revision);
            renderIfVisible();
            if (show) presentTrackDetails(track, response);
        }, error -> {
            if (show && isPlayingTrack(source, track)) {
                presentTrackDetails(track, new org.json.JSONObject());
                Toast.makeText(this, message(error), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showTrackDetails() {
        Track track = playback == null ? null : playback.current();
        if (track == null) return;
        showTrackDetails(playback.source(), track);
    }

    private void showTrackDetails(MusicApi source, Track track) {
        if (source == null || track == null) return;
        if (isPlayingTrack(source, track) && currentMetadata != null) {
            presentTrackDetails(track, currentMetadata);
            return;
        }
        int revision = favoriteRevision;
        run(() -> source.metadata(track.id), response -> {
            if (isPlayingTrack(source, track)) {
                currentMetadata = response;
                org.json.JSONObject entry = response.optJSONObject("track");
                if (entry == null) entry = response;
                applyFavoriteMetadata(source, track, entry, revision);
                renderIfVisible();
            }
            presentTrackDetails(track, response);
        }, error -> {
            presentTrackDetails(track, new org.json.JSONObject());
            Toast.makeText(this, message(error), Toast.LENGTH_SHORT).show();
        });
    }

    private void presentTrackDetails(Track track, org.json.JSONObject response) {
        org.json.JSONObject entry = response.optJSONObject("track");
        if (entry == null) entry = response;
        org.json.JSONObject album = entry.optJSONObject("album");
        org.json.JSONObject audio = response.optJSONObject("audioSpec");
        if (audio == null) audio = entry.optJSONObject("audioSpec");
        long bytes = MusicApi.audioSize(response);
        if (bytes == 0) bytes = MusicApi.audioSize(entry);
        if (bytes == 0) bytes = track.bytes;
        if (bytes == 0 && playback != null && playback.source() != null && !playback.source().isNetease()) {
            bytes = AudioCache.get(this).sizeOf(playback.source(), prefs.getString("user", ""), track);
        }
        ScrollView scroller = new ScrollView(this);
        LinearLayout fields = column();
        fields.setPadding(dp(18), dp(8), dp(18), dp(12));
        scroller.addView(fields);
        addDetail(fields, "歌手", track.artist);
        addDetail(fields, "专辑", album == null ? "" : album.optString("name"));
        addDetail(fields, "文件大小", bytes == 0 ? "" : formatBytes(bytes));
        if (audio != null) {
            addDetail(fields, "格式", audio.optString("format"));
            addDetail(fields, "编码", audio.optString("codec"));
            addDetail(fields, "采样率", audio.optString("sampleRate"));
            addDetail(fields, "码率", audio.optString("bitrate"));
        }
        new AlertDialog.Builder(this).setTitle(track.title).setView(scroller)
                .setPositiveButton("关闭", null).show();
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return getString(R.string.size_bytes, bytes);
        if (bytes < 1024 * 1024) return getString(R.string.size_kib, bytes / 1024.0);
        if (bytes >= 1024L * 1024 * 1024) return getString(R.string.size_gib, bytes / 1073741824.0);
        return getString(R.string.size_mib, bytes / 1048576.0);
    }

    private void addDetail(LinearLayout fields, String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(40));
        row.addView(label(name, 16, MUTED), new LinearLayout.LayoutParams(dp(88), -2));
        row.addView(label(value.isEmpty() ? "未知" : value, 18, TEXT),
                new LinearLayout.LayoutParams(0, -2, 1));
        fields.addView(row);
    }

    private void toggleFavorite() {
        Track track = playback == null ? null : playback.current();
        if (track == null) return;
        toggleFavorite(playback.source(), track, currentFavorite);
    }

    private void toggleFavorite(MusicApi source, Track track, Boolean known) {
        if (source == null || track == null || source.isNetease()) return;
        FavoriteWrite write = new FavoriteWrite(source, track.id);
        if (!favoriteWrites.add(write)) return;
        if (isPlayingTrack(source, track)) {
            setEnabledIfChanged(favorite, false);
        }
        run(() -> {
            boolean old;
            if (known == null) {
                org.json.JSONObject data = source.metadata(track.id);
                org.json.JSONObject entry = data.optJSONObject("track");
                old = (entry == null ? data : entry).optBoolean("isFavorite");
            } else old = known;
            source.favorite(track.id, !old);
            return !old;
        }, saved -> {
            if (isPlayingTrack(source, track)) favoriteRevision++;
            favoriteWrites.remove(write);
            if (source.sameSession(api)) {
                changedFavorites.put(track.id, saved);
                refreshVisibleSongRows(track, track);
            }
            if (isPlayingTrack(source, track)) {
                currentFavorite = saved;
                renderIfVisible();
            } else {
                Toast.makeText(this, saved ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
            }
            if (source.sameSession(api) && MusicApi.FAVORITES.equals(playlistId))
                browse(MusicApi.FAVORITES, false, "收藏");
        }, error -> {
            favoriteWrites.remove(write);
            if (isPlayingTrack(source, track)) renderIfVisible();
            if (source.sameSession(api) && isExpired(error)) logout("会话已失效，请重新登录");
            else Toast.makeText(this, message(error), Toast.LENGTH_SHORT).show();
        });
    }

    static void bindSongColumns(View row, Track track, int color, boolean song, int width, int position) {
        android.content.res.Configuration config = row.getResources().getConfiguration();
        boolean wide = song && config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        TextView album = row.findViewById(R.id.song_album);
        TextView duration = row.findViewById(R.id.song_duration);
        TextView number = row.findViewById(R.id.song_number);
        number.setVisibility(wide && width >= 540 ? View.VISIBLE : View.GONE);
        number.setTextColor(color);
        number.setText(String.valueOf(position + 1));
        TextView format = row.findViewById(R.id.song_format);
        format.setVisibility(wide && width >= 860 ? View.VISIBLE : View.GONE);
        format.setTextColor(color);
        format.setText(track.format.isEmpty() ? "—" : track.format);
        album.setVisibility(wide && width >= 500 ? View.VISIBLE : View.GONE);
        duration.setVisibility(wide && width >= 340 ? View.VISIBLE : View.GONE);
        if (!wide) return;
        album.setTextColor(color);
        album.setText(track.album.isEmpty() ? "—" : track.album);
        duration.setTextColor(color);
        duration.setText(track.durationMs > 0 ? formatTime(track.durationMs) : "—");
    }

    private static String formatTime(int millis) {
        return formatTime(millis, millis);
    }

    private static String formatTime(int millis, int duration) {
        int seconds = Math.max(0, millis / 1000);
        if (seconds >= 3600 || duration >= 3_600_000) {
            return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        }
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private void showSettings() {
        Dialog dialog = new Dialog(this);
        LinearLayout content = settingsPanel(dialog, "设置");
        int trusted = HttpClients.getTrustedCerts(this).count();
        String icon = getString(usesOutlineLauncher()
                ? R.string.launcher_icon_outline : R.string.launcher_icon_green);

        LinearLayout appearance = settingsGroup(content, "界面与音源");
        settingsRow(dialog, appearance, "界面主题", CabinTheme.readMode(prefs).title,
                this::showThemePicker);
        settingsRow(dialog, appearance, "浏览音源", browsingNetease() ? "网易云" : "飞牛", () -> {
            if (api == null) showLogin("");
            else showMusicSourcePicker();
        });
        settingsRow(dialog, appearance, "桌面图标", icon, this::showLauncherIconPicker);

        LinearLayout playbackSettings = settingsGroup(content, "播放");
        settingsRow(dialog, playbackSettings, "播放设置", "", this::showPlaybackSettings);
        settingsRow(dialog, playbackSettings, "播放缓存", "", this::showCacheSettings);

        LinearLayout device = settingsGroup(content, "设备与维护");
        settingsRow(dialog, device, "检查更新", "", this::checkUpdate);
        settingsRow(dialog, device, "设备信息", "", this::showDevice);
        settingsRow(dialog, device, "网络信息", "", this::showNetworkDiagnostics);
        settingsRow(dialog, device, "实体按键测试", "", this::showKeyDiagnostics);
        settingsRow(dialog, device, "HTTPS 证书", trusted == 0 ? "" : "已信任 " + trusted + " 个",
                this::showTrustedCerts);

        if (api != null) {
            LinearLayout account = settingsGroup(content, "账号");
            settingsRow(dialog, account, "退出飞牛", "", () -> logout(""));
        }
        showSettingsDialog(dialog);
    }

    private LinearLayout settingsPanel(Dialog dialog, String title) {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(8), dp(16), dp(12));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label(title, 22, TEXT);
        heading.setTypeface(mediumTypeface());
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = button("关闭", false, dialog::dismiss);
        close.setBackground(currentTheme.transparentTextButtonSelector(this));
        header.addView(close);
        panel.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        LinearLayout content = column();
        scroll.addView(content);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        return content;
    }

    private void showSettingsDialog(Dialog dialog) {
        dialog.show();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(currentTheme.playerPanelBackground(this));
        View screen = getWindow().getDecorView();
        window.setLayout(Math.min(dp(540), screen.getWidth() - dp(24)),
                Math.min(dp(650), screen.getHeight() - dp(24)));
    }

    private LinearLayout settingsGroup(LinearLayout content, String title) {
        TextView heading = label(title, 14, MUTED);
        heading.setPadding(dp(10), dp(10), 0, dp(4));
        content.addView(heading);
        LinearLayout group = column();
        group.setBackground(currentTheme.controlBarBackground(this));
        content.addView(group);
        return group;
    }

    private void settingsRow(Dialog dialog, LinearLayout group, String title, String value, Runnable action) {
        LinearLayout row = settingsAction(dialog, action);
        TextView name = label(title, 16, TEXT);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        if (!value.isEmpty()) {
            TextView current = label(value, 14, MUTED);
            current.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            row.addView(current, new LinearLayout.LayoutParams(0, -2, 1));
        }
        TextView arrow = label("›", 22, MUTED);
        arrow.setPadding(dp(10), 0, 0, 0);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow);
        group.addView(row);
    }

    private LinearLayout settingsAction(Dialog dialog, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(6), dp(14), dp(6));
        row.setMinimumHeight(dp(56));
        row.setFocusable(true);
        row.setBackground(currentTheme.transparentTextButtonSelector(this));
        row.setOnClickListener(view -> {
            dialog.dismiss();
            action.run();
        });
        return row;
    }

    private ComponentName launcherComponent(boolean outline) {
        return new ComponentName(this, MainActivity.class.getPackage().getName()
                + (outline ? ".OutlineLauncher" : ".GreenLauncher"));
    }

    private boolean usesOutlineLauncher() {
        int state = getPackageManager().getComponentEnabledSetting(launcherComponent(true));
        return state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                || state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    private void showLauncherIconPicker() {
        String[] labels = {getString(R.string.launcher_icon_green), getString(R.string.launcher_icon_outline)};
        new AlertDialog.Builder(this).setTitle(R.string.launcher_icon_title)
                .setSingleChoiceItems(labels, usesOutlineLauncher() ? 1 : 0, (dialog, choice) -> {
                    boolean outline = choice == 1;
                    PackageManager manager = getPackageManager();
                    manager.setComponentEnabledSetting(launcherComponent(outline),
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
                    manager.setComponentEnabledSetting(launcherComponent(!outline),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
                    dialog.dismiss();
                    Toast.makeText(this, R.string.launcher_icon_changed, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.search_dialog_cancel, null)
                .show();
    }

    private void evaluateAutoTheme() {
        evaluateAutoTheme(getResources().getConfiguration());
    }

    private void evaluateAutoTheme(android.content.res.Configuration config) {
        if (prefs == null || destroyed) return;
        CabinTheme resolved = CabinTheme.resolve(prefs, config);
        if (resolved != currentTheme) {
            syncThemeColors(resolved);
            if (applyLoginTheme != null) applyLoginTheme.run();
            else applyThemeToLibrary();
        }
    }

    private void toggleThemeQuick() {
        CabinTheme.Mode previousMode = CabinTheme.readMode(prefs);
        CabinTheme.Mode nextMode = currentTheme == CabinTheme.DARK
                ? CabinTheme.Mode.LIGHT : CabinTheme.Mode.DARK;
        CabinTheme.saveMode(prefs, nextMode);
        CabinTheme resolved = CabinTheme.resolve(prefs, getResources().getConfiguration());
        syncThemeColors(resolved);
        applyThemeToLibrary();
        String suffix = previousMode == CabinTheme.Mode.FOLLOW_SYSTEM ? "（长按图标可设跟随系统）" : "";
        Toast.makeText(this, "已切换为" + resolved.title + suffix, Toast.LENGTH_SHORT).show();
    }

    private void applyThemeMode(CabinTheme.Mode mode) {
        CabinTheme.saveMode(prefs, mode);
        CabinTheme resolved = CabinTheme.resolve(prefs, getResources().getConfiguration());
        syncThemeColors(resolved);
        applyThemeToLibrary();
        String message = mode == CabinTheme.Mode.FOLLOW_SYSTEM
                ? "已切换为跟随系统（当前" + resolved.title + "）"
                : "已切换为" + resolved.title;
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void showThemePicker() {
        CabinTheme.Mode[] modes = CabinTheme.Mode.values();
        CabinTheme.Mode currentMode = CabinTheme.readMode(prefs);
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) {
            labels[i] = modes[i].title + " · " + modes[i].subtitle;
        }
        new AlertDialog.Builder(this).setTitle("界面主题")
                .setSingleChoiceItems(labels, currentMode.ordinal(), (dialog, which) -> {
                    applyThemeMode(modes[which]);
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void syncThemeColors(CabinTheme theme) {
        currentTheme = theme;
        BG = theme.background;
        TEXT = theme.textPrimary;
        MUTED = theme.textSecondary;
        GREEN = theme.accent;
        covers.setPlaceholderColors(theme.placeholderSurface, theme.placeholderNote);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
    }

    private void applyThemeToLibrary() {
        View root = findViewById(R.id.cabin_root);
        if (root == null) return;
        root.setBackgroundColor(BG);
        View playerPanel = findViewById(R.id.player_panel);
        if (playerPanel != null) playerPanel.setBackground(currentTheme.playerPanelBackground(this));
        View mini = findViewById(R.id.mini_player);
        if (mini != null) {
            boolean dark = currentTheme == CabinTheme.DARK;
            root.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    dark ? new int[]{0xff302b3c, 0xff201e2a, 0xff121118}
                         : new int[]{0xffeeecf6, 0xfff8f8fc, 0xffe5e6ef}));
            mini.setBackground(surface(dark ? 0xf024232d : 0xfaffffff, 52, dark ? 0x38ffffff : 0x24000000));
            for (int id : new int[]{R.id.mini_more, R.id.mini_volume}) {
                ImageButton action = findViewById(id);
                action.setBackground(currentTheme.flatCircleButtonSelector());
                setIcon(action, id == R.id.mini_more ? CabinIcon.Kind.MORE_VERT : CabinIcon.Kind.VOLUME, TEXT);
            }
        }
        if (controlBar != null && !controlBar.mini) controlBar.setBackground(currentTheme.controlBarBackground(this));

        if (searchButton != null) {
            searchButton.setBackground(currentTheme.searchPillBackground(this));
            if (compactTitle != null) searchButton.setPadding(dp(14), 0, 0, 0);
            else if (mini != null) searchButton.setPadding(dp(16), 0, dp(12), 0);
            searchButton.setTypeface(android.graphics.Typeface.SANS_SERIF);
            setLibraryNavAppearance(searchButton, CabinIcon.Kind.SEARCH, currentTheme.navUnselectedText);
        }
        if (themeToggleButton != null) {
            CabinTheme.Mode activeMode = CabinTheme.readMode(prefs);
            boolean followSystem = activeMode == CabinTheme.Mode.FOLLOW_SYSTEM;
            themeToggleButton.setBackground(currentTheme.flatCircleButtonSelector());
            themeToggleButton.setImageDrawable(new CabinIcon(
                    currentTheme == CabinTheme.DARK ? CabinIcon.Kind.SUN : CabinIcon.Kind.MOON,
                    dimension(R.dimen.icon), currentTheme.navUnselectedText, followSystem ? GREEN : 0));
        }
        if (settingsButton != null) {
            settingsButton.setBackground(currentTheme.flatCircleButtonSelector());
            setIcon(settingsButton, CabinIcon.Kind.SETTINGS, currentTheme.navUnselectedText);
        }
        findViewById(R.id.library_quick_divider).setBackgroundColor(currentTheme.divider);
        for (int i = 0; i < libraryTabs.size(); i++) {
            Button tab = libraryTabs.get(i);
            if (i < 3) {
                tab.setBackground(currentTheme.libraryTabSelector(this));
            } else {
                ((View) tab.getParent()).setBackground(currentTheme.transparentTextButtonSelector(this));
            }
        }
        refreshLibraryTabAppearance();

        if (back != null) {
            back.setBackground(currentTheme.flatCircleButtonSelector());
            setIcon(back, CabinIcon.Kind.BACK, TEXT);
        }
        if (more != null) {
            more.setBackground(currentTheme.transparentTextButtonSelector(this));
            more.setTextColor(MUTED);
            more.setTypeface(android.graphics.Typeface.SANS_SERIF);
            updateLoadMore();
        }
        renderLibraryTitle();
        if (status != null) status.setTextColor(MUTED);
        if (networkSpeed != null) networkSpeed.setTextColor(MUTED);
        Button files = findViewById(R.id.files);
        files.setBackground(currentTheme.transparentTextButtonSelector(this));
        files.setTextColor(TEXT);
        Button cloudSettings = findViewById(R.id.netease_settings);
        cloudSettings.setBackground(currentTheme.transparentTextButtonSelector(this));
        cloudSettings.setTextColor(TEXT);
        if (neteasePanel != null) neteasePanel.applyTheme(currentTheme);

        if (list != null) {
            int pos = list.getFirstVisiblePosition();
            View topChild = list.getChildCount() > 0 ? list.getChildAt(0) : null;
            int topOffset = topChild == null ? 0 : topChild.getTop();
            int dividerInsetLeft = dp(12) + dimension(R.dimen.cover_size) + dp(12);
            list.setDivider(new android.graphics.drawable.InsetDrawable(
                    new android.graphics.drawable.ColorDrawable(currentTheme.divider),
                    dividerInsetLeft, 0, dp(8), 0));
            list.setDividerHeight(dimension(R.dimen.stroke));
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (row.getTag() instanceof SongRow) {
                    SongRow holder = (SongRow) row.getTag();
                    bindSongColumns(row, holder.track, MUTED, !playlists,
                            Math.round(list.getWidth() / getResources().getDisplayMetrics().density), list.getFirstVisiblePosition() + i);
                    ((TextView) row.findViewById(R.id.song_size)).setTextColor(MUTED);
                    applySongRowTheme(row, holder);
                    updateSongRow(row, holder);
                }
            }
            list.setSelectionFromTop(pos, topOffset);
        }
        if (libraryGrid != null) {
            for (int i = 0; i < libraryGrid.getChildCount(); i++) {
                View card = libraryGrid.getChildAt(i);
                if (card.getTag() instanceof GridCard) {
                    applyGridCardTheme(card, (GridCard) card.getTag());
                }
            }
        }

        if (playerCover != null) {
            playerCover.setPlaceholderColors(currentTheme.placeholderSurface, currentTheme.placeholderNote);
            covers.rethemeCover(playerCover);
        }
        if (now != null) now.setTextColor(TEXT);
        if (artist != null) artist.setTextColor(MUTED);
        if (playerFormat != null) {
            playerFormat.setBackground(currentTheme.badgeBackground(this));
            playerFormat.setTextColor(MUTED);
        }
        if (lyricScrubLine != null) lyricScrubLine.setBackgroundColor(GREEN);
        if (lyricScrubTime != null) {
            android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
            pill.setColor(GREEN);
            pill.setCornerRadius(dp(10));
            lyricScrubTime.setBackground(pill);
            lyricScrubTime.setTextColor(currentTheme.accentText);
        }
        if (time != null) time.setTextColor(MUTED);
        if (durationText != null) durationText.setTextColor(MUTED);
        if (lyricAdapter != null) lyricAdapter.notifyDataSetChanged();

        if (favorite != null) favorite.setBackground(currentTheme.controlBarCircleSelector());
        if (details != null) {
            details.setBackground(currentTheme.flatCircleButtonSelector());
            details.setImageDrawable(new CabinIcon(CabinIcon.Kind.MORE_VERT, dimension(R.dimen.icon),
                    currentTheme.moreIconColor));
        }
        if (queueButton != null) {
            queueButton.setBackground(currentTheme.controlBarCircleSelector());
            setIcon(queueButton, CabinIcon.Kind.QUEUE, currentTheme.controlBarIcon);
        }
        if (previous != null) {
            previous.setBackground(currentTheme.controlBarCircleSelector());
            setIcon(previous, CabinIcon.Kind.PREVIOUS, currentTheme.controlBarIcon);
        }
        if (next != null) {
            next.setBackground(currentTheme.controlBarCircleSelector());
            setIcon(next, CabinIcon.Kind.NEXT, currentTheme.controlBarIcon);
        }
        if (toggle != null) toggle.setBackground(controlBar.mini ? currentTheme.flatCircleButtonSelector() : currentTheme.circularPlaySelector());
        if (playbackModeButton != null) {
            playbackModeButton.setBackground(currentTheme.controlBarCircleSelector());
        }

        refreshPlaybackMode();

        boolean wasPlaying = Boolean.TRUE.equals(displayedPlaying);
        boolean wasFavorite = Boolean.TRUE.equals(displayedFavorite);
        displayedPlaying = null;
        displayedFavorite = null;
        if (toggle != null && favorite != null) renderTransportIcons(wasPlaying, wasFavorite);

        styleSeek();
        applyImmersiveTheme();
    }

    private void styleSeek() {
        if (seek != null) {
            int inset = dp(controlBar.immersive ? 13 : 11);
            int radius = inset - (dragging ? 0 : dp(controlBar.mini ? 6 : 3));
            int vertical = dp(controlBar.immersive ? 14 : controlBar.mini ? 2 : 10);
            seek.setPadding(inset, vertical, inset, vertical);
            android.graphics.Rect bounds = seek.getProgressDrawable() != null
                    ? seek.getProgressDrawable().copyBounds() : null;
            int tint = controlBar.mini ? TEXT : currentTheme.accent;
            android.graphics.drawable.Drawable progress = currentTheme.progressDrawable(
                    dp(controlBar.immersive ? 5 : controlBar.mini ? 3 : 4), tint);
            if (bounds != null && !bounds.isEmpty()) progress.setBounds(bounds);
            seek.setProgressDrawable(progress);
            android.graphics.drawable.Drawable fill =
                    ((android.graphics.drawable.LayerDrawable) progress).findDrawableByLayerId(android.R.id.progress);
            fill.setLevel((int) (10000L * seek.getProgress() / Math.max(1, seek.getMax())));
            seek.setThumb(currentTheme.thumbDrawable(radius * 2, tint));
            seek.setThumbOffset(radius);
        }
    }

    private void showTrustedCerts() {
        TrustedCerts certs = HttpClients.getTrustedCerts(this);
        List<String> items = certs.summaries();
        StringBuilder message = new StringBuilder("TLS 引擎: ")
                .append(HttpClients.get().tlsProvider())
                .append("\n内置根证书: 系统 CA + ISRG Root X1 / X2\n");
        if (items.isEmpty()) {
            message.append("\n尚未手动信任自签名服务器证书。");
        } else {
            message.append("\n已信任服务器证书:\n");
            for (String item : items) message.append("\n").append(item).append("\n");
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("HTTPS 证书")
                .setMessage(message.toString().trim())
                .setNegativeButton("关闭", null);
        if (!items.isEmpty()) {
            builder.setPositiveButton("清除已信任证书", (dialog, which) -> {
                certs.clearAll();
                Toast.makeText(this, "已清除手动信任的证书", Toast.LENGTH_SHORT).show();
            });
        }
        builder.show();
    }

    private void showNetworkDiagnostics() {
        LinearLayout content = column();
        content.setPadding(dp(24), dp(8), dp(24), dp(12));
        TextView ipv4 = networkDiagnosticValue(content, "公网 IPv4");
        TextView ipv6 = networkDiagnosticValue(content, "公网 IPv6");
        TextView mobile = networkDiagnosticValue(content, "移动信号");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("网络信息").setView(content)
                .setNegativeButton("关闭", null).setPositiveButton("刷新", null).create();

        Runnable refresh = new Runnable() {
            private Runnable stopSignal = () -> {};

            @Override public void run() {
                ipv4.setText("查询中…");
                ipv6.setText("查询中…");
                mobile.setText("暂无信号数据");
                stopSignal.run();
                stopSignal = NetworkDiagnostics.readMobileSignal(MainActivity.this, mobile::setText);

                Button button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                button.setEnabled(false);
                int[] pending = {2};
                Runnable finished = () -> {
                    if (--pending[0] == 0) button.setEnabled(true);
                };
                queryPublicIp(dialog, ipv4, false, finished);
                queryPublicIp(dialog, ipv6, true, finished);
                dialog.setOnDismissListener(ignored -> {
                    stopSignal.run();
                    networkDiagnosticsDialog = null;
                });
            }
        };

        networkDiagnosticsDialog = dialog;
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> refresh.run());
        refresh.run();
    }

    private TextView networkDiagnosticValue(LinearLayout content, String title) {
        TextView heading = label(title, 14, MUTED);
        heading.setPadding(0, dp(8), 0, dp(2));
        content.addView(heading);
        TextView value = label("", 16, TEXT);
        value.setTextIsSelectable(true);
        content.addView(value);
        return value;
    }

    private void queryPublicIp(AlertDialog dialog, TextView value, boolean ipv6, Runnable finished) {
        Result<String> update = address -> {
            if (!dialog.isShowing()) return;
            value.setText(address);
            finished.run();
        };
        run(() -> NetworkDiagnostics.publicIp(ipv6), update,
                error -> update.accept("查询失败或当前网络不可用"));
    }

    private void showKeyDiagnostics() {
        LinearLayout content = column();
        content.setPadding(dp(16), dp(10), dp(16), dp(8));
        content.addView(label("播放一首歌后，按车机的播放／暂停、上一首、下一首和返回键。测试期间，记录到的按键不会控制播放。请点屏幕上的「结束」退出。", 16, TEXT));
        ScrollView scroll = new ScrollView(this);
        TextView report = label("", 15, MUTED);
        report.setTextIsSelectable(true);
        scroll.addView(report);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, dp(180)));
        keyDiagnostics = new KeyDiagnostics(() -> updateKeyDiagnostics(report));
        KeyDiagnostics session = keyDiagnostics;
        updateKeyDiagnostics(report);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("实体按键测试").setView(content)
                .setNegativeButton("结束", null)
                .setNeutralButton("清空", null)
                .setPositiveButton("复制结果", null).create();
        dialog.setOnKeyListener((ignored, keyCode, event) -> KeyDiagnostics.record("测试窗口", event));
        dialog.setOnDismissListener(ignored -> {
            session.close();
            if (keyDiagnostics == session) keyDiagnostics = null;
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> session.clear());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("实体按键测试", report.getText()));
            Toast.makeText(this, "已复制测试结果", Toast.LENGTH_SHORT).show();
        });
    }

    private void updateKeyDiagnostics(TextView report) {
        if (keyDiagnostics == null) return;
        String route = playback == null ? "播放服务尚未连接" : playback.mediaKeyRoute();
        report.setText(getString(R.string.key_diagnostics_report, Build.MODEL, Build.VERSION.RELEASE,
                route, keyDiagnostics.report()));
    }

    private void showCacheSettings() {
        AudioCache cache = AudioCache.get(this);
        boolean enabled = cache.settings.getBoolean("enabled", false);
        int limit = cache.limitMegabytes();
        String used = String.format(Locale.ROOT, "%.1f MB", cache.bytes() / 1048576.0);
        String space = formatBytes(cache.usableBytes());
        String[] entries = {"自动缓存  " + (enabled ? "开启" : "关闭"),
                "容量上限  " + (limit == 1024 ? "1 GB" : limit + " MB"), "清除缓存  " + used,
                getString(R.string.cache_space_remaining, space)};
        ArrayAdapter<String> menu = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, entries) {
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) { return position < 3; }

            @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                TextView row = (TextView) super.getView(position, recycled, parent);
                row.setTextColor(isEnabled(position) ? TEXT : MUTED);
                row.setEnabled(isEnabled(position));
                return row;
            }
        };
        new AlertDialog.Builder(this).setTitle("播放缓存")
                .setAdapter(menu, (dialog, option) -> {
                    if (option == 0) {
                        cache.settings.edit().putBoolean("enabled", !enabled).apply();
                        if (enabled) cache.cancel();
                        if (playback != null) playback.preloadSettingsChanged();
                        showCacheSettings();
                    } else if (option == 1) {
                        int[] values = {128, 256, 512, 1024};
                        new AlertDialog.Builder(this).setTitle("容量上限")
                                .setItems(new String[]{"128 MB", "256 MB", "512 MB", "1 GB", "自定义"}, (sizes, selected) -> {
                                    if (selected == values.length) showCustomCacheLimit(cache);
                                    else applyCacheLimit(cache, values[selected]);
                                }).setNegativeButton("取消", null).show();
                    } else {
                        new AlertDialog.Builder(this).setTitle("清除缓存")
                                .setMessage("当前占用 " + used + "。正在使用的文件将在播放结束或切歌后清除。")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("清除", (confirm, ignored) -> {
                                    cache.clear();
                                    if (playback != null) playback.preloadSettingsChanged();
                                    showCacheSettings();
                                }).show();
                    }
                }).setNegativeButton("关闭", null).show();
    }

    private void showCustomCacheLimit(AudioCache cache) {
        EditText input = field("输入容量（MB）", InputType.TYPE_CLASS_NUMBER);
        input.setText(Integer.toString(cache.limitMegabytes()));
        input.selectAll();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("自定义缓存容量")
                .setView(input).setNegativeButton("取消", (ignored, which) -> dismissInput(input))
                .setPositiveButton("保存", null).create();
        dialog.setOnDismissListener(ignored -> dismissInput(input));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int limit;
            try {
                limit = Integer.parseInt(input.getText().toString().trim());
                if (limit <= 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                input.setError("请输入大于 0 的整数 MB");
                return;
            }
            dismissInput(input);
            dialog.dismiss();
            applyCacheLimit(cache, limit);
        });
    }

    private void applyCacheLimit(AudioCache cache, int megabytes) {
        run(() -> {
            cache.updateLimit(megabytes);
            return megabytes;
        }, saved -> showCacheSettings(), error ->
                Toast.makeText(this, "无法保存缓存容量", Toast.LENGTH_SHORT).show());
    }

    private void setPlaybackMode(PlaybackMode mode) {
        if (playback != null) playback.setPlaybackMode(mode);
        else mode.save(prefs);
        refreshPlaybackMode();
        Toast.makeText(this, mode.label, Toast.LENGTH_SHORT).show();
    }

    private void refreshPlaybackMode() {
        PlaybackMode mode = PlaybackMode.read(prefs);
        String desc = getString(R.string.playback_mode_current, mode.label);
        if (playbackModeButton != null) {
            playbackModeButton.setImageDrawable(new PlaybackModeIcon(mode, dimension(R.dimen.icon),
                    mode == PlaybackMode.SEQUENTIAL ? currentTheme.controlBarIcon : currentTheme.controlAccent()));
            playbackModeButton.setContentDescription(desc);
        }
    }

    private void showModeSettings() {
        PlaybackMode[] modes = PlaybackMode.values();
        new AlertDialog.Builder(this).setTitle("播放模式")
                .setSingleChoiceItems(new String[]{modes[0].label, modes[1].label, modes[2].label},
                        PlaybackMode.read(prefs).ordinal(), (dialog, option) -> {
                            setPlaybackMode(modes[option]);
                            dialog.dismiss();
                        }).setNegativeButton("取消", null).show();
    }

    private void showPlaybackSettings() {
        new AlertDialog.Builder(this).setTitle("播放设置")
                .setMultiChoiceItems(new String[]{"自动下一首", "显示歌词"},
                        new boolean[]{prefs.getBoolean("autoNext", true), showLyricsEnabled},
                        (dialog, option, value) -> {
                            prefs.edit().putBoolean(option == 0 ? "autoNext" : "showLyrics", value).apply();
                            if (option == 0 && playback != null) playback.preloadSettingsChanged();
                            if (option == 1) {
                                showLyricsEnabled = value;
                                renderIfVisible();
                            }
                        })
                .setNeutralButton("播放模式", (dialog, which) -> showModeSettings())
                .setPositiveButton("完成", null).show();
    }

    private void checkUpdate() {
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("检查更新")
                .setMessage("正在查询最新版本…")
                .setNegativeButton("关闭", null).show();
        run(() -> {
            String installed = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            AppUpdate.Release latest = AppUpdate.latest();
            return new AppUpdate.Versions(installed, latest);
        }, versions -> {
            if (!dialog.isShowing()) return;
            dialog.dismiss();
            AlertDialog.Builder result = new AlertDialog.Builder(this).setTitle("检查更新")
                    .setNegativeButton("关闭", null);
            String summary = getString(R.string.update_versions, versions.installed, versions.latest.version);
            if (!versions.newer) {
                result.setMessage(getString(R.string.update_current, summary));
            } else {
                result.setMessage(getString(R.string.update_available, summary))
                        .setPositiveButton("下载并安装", (prompt, which) -> downloadUpdate(versions.latest))
                        .setNeutralButton("浏览器下载", (prompt, which) -> openUpdate(versions.latest));
            }
            result.show();
        }, error -> {
            if (!dialog.isShowing()) return;
            String detail = error instanceof AppUpdate.UpdateError ? error.getMessage()
                    : error instanceof javax.net.ssl.SSLException
                    ? "请检查车机时间和更新服务器证书。"
                    : error instanceof java.net.SocketTimeoutException ? "连接更新服务器超时。"
                    : "无法连接更新服务器，请检查网络。";
            dialog.setMessage(detail);
        });
    }

    private void downloadUpdate(AppUpdate.Release release) {
        LinearLayout content = column();
        content.setPadding(dp(20), dp(14), dp(20), dp(10));
        TextView progressText = label("正在连接更新服务器…", 16, TEXT);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setMax(100);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, -2);
        barParams.topMargin = dp(12);
        content.addView(progressText);
        content.addView(bar, barParams);

        AppUpdate.CancelHandle cancelHandle = new AppUpdate.CancelHandle();
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("正在下载 " + release.version)
                .setView(content)
                .setCancelable(false)
                .setNegativeButton("取消", (ignored, which) -> cancelHandle.cancel())
                .show();

        run(() -> AppUpdate.download(this, release, (downloaded, total) -> handler.post(() -> {
            if (destroyed || !dialog.isShowing()) return;
            if (total > 0) {
                if (bar.isIndeterminate()) bar.setIndeterminate(false);
                int percent = (int) Math.min(100, downloaded * 100L / total);
                bar.setProgress(percent);
                progressText.setText(String.format(Locale.ROOT, "已下载 %s / %s（%d%%）",
                        formatBytes(downloaded), formatBytes(total), percent));
            } else {
                progressText.setText("已下载 " + formatBytes(downloaded));
            }
        }), cancelHandle), apk -> {
            if (dialog.isShowing()) dialog.dismiss();
            try {
                startActivity(AppUpdate.installIntent(this, apk));
            } catch (Exception e) {
                Toast.makeText(this, "无法调起系统安装器，请尝试复制或浏览器下载", Toast.LENGTH_SHORT).show();
                openUpdate(release);
            }
        }, error -> {
            if (dialog.isShowing()) dialog.dismiss();
            if (cancelHandle.isCancelled()) {
                Toast.makeText(this, "已取消下载", Toast.LENGTH_SHORT).show();
                return;
            }
            String reason = error instanceof AppUpdate.UpdateError ? error.getMessage()
                    : TlsProblem.isTls(error) ? TlsProblem.reason(error)
                    : "下载更新失败，请检查网络连接。";
            new AlertDialog.Builder(this).setTitle("下载失败").setMessage(reason)
                    .setPositiveButton("重试", (d, w) -> downloadUpdate(release))
                    .setNeutralButton("浏览器下载", (d, w) -> openUpdate(release))
                    .setNegativeButton("关闭", null).show();
        });
    }

    private void openUpdate(AppUpdate.Release release) {
        String url = release.downloadUrl();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            new AlertDialog.Builder(this).setTitle("下载地址").setMessage(url)
                    .setPositiveButton("复制地址", (dialog, which) -> {
                        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(ClipData.newPlainText("APK 下载地址", url));
                    }).setNegativeButton("关闭", null).show();
        }
    }

    private void logout(String text) {
        FilesActivity.clearSession();
        generation++;
        if (playback != null) playback.stopPlayback();
        prefs.edit().remove("token").apply();
        showLogin(text);
    }

    private void showDevice() {
        String info = DeviceInfo.describe(this);
        new AlertDialog.Builder(this).setTitle("设备信息").setMessage(info)
                .setNegativeButton("关闭", null)
                .setPositiveButton("复制设备信息", (dialog, which) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("设备信息", info));
                    Toast.makeText(this, "设备信息已复制", Toast.LENGTH_SHORT).show();
                }).show();
    }

    private LinearLayout newScreen() {
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dimension(R.dimen.space_xl), dimension(R.dimen.space_md),
                dimension(R.dimen.space_xl), dimension(R.dimen.space_md));
        closeImmersivePlayer();
        closeQueuePanel();
        setContentView(root);
        return root;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView label(String text, int size, int color) {
        TextView result = new TextView(this);
        result.setText(text);
        result.setTextSize(size);
        result.setTextColor(color);
        return result;
    }

    private void addLoginRow(LinearLayout form, View view, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = topMargin;
        form.addView(view, params);
    }

    private RadioButton loginProtocol(String title) {
        RadioButton protocol = new RadioButton(this);
        protocol.setId(View.generateViewId());
        protocol.setText(title);
        protocol.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dimension(R.dimen.size_nav));
        protocol.setButtonDrawable((android.graphics.drawable.Drawable) null);
        protocol.setGravity(Gravity.CENTER);
        protocol.setMinHeight(dimension(R.dimen.touch));
        protocol.setMinimumHeight(dimension(R.dimen.touch));
        protocol.setPadding(0, 0, 0, 0);
        return protocol;
    }

    private static String withoutLoginProtocol(String address) {
        return address.replaceFirst("(?i)^https?://", "");
    }

    private EditText loginField(String hint, int inputType) {
        EditText result = field(hint, inputType);
        result.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dimension(R.dimen.size_song));
        result.setMinHeight(dimension(R.dimen.touch));
        return result;
    }

    private EditText field(String hint, int inputType) {
        return field(this, hint, inputType);
    }

    private EditText field(Context context, String hint, int inputType) {
        EditText result = new EditText(context);
        result.setHint(hint);
        result.setTextSize(20);
        result.setInputType(inputType);
        result.setSingleLine(true);
        return result;
    }

    private Button button(String title, boolean accent, Runnable action) {
        Button result = new Button(this, null, android.R.attr.buttonStyle);
        result.setText(title);
        result.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dimension(R.dimen.size_button));
        result.setMinHeight(dimension(R.dimen.touch));
        result.setMinimumHeight(dimension(R.dimen.touch));
        result.setMinWidth(dimension(R.dimen.touch));
        result.setMinimumWidth(dimension(R.dimen.touch));
        result.setPadding(dimension(R.dimen.space_lg), 0, dimension(R.dimen.space_lg), 0);
        result.setBackground(accent ? currentTheme.primaryButtonSelector(this) : currentTheme.buttonSelector(this));
        result.setTextColor(accent ? BG : TEXT);
        if (action != null) result.setOnClickListener(view -> action.run());
        return result;
    }

    private int dimension(int id) { return getResources().getDimensionPixelSize(id); }
    private int color(int id) { return getResources().getColor(id); }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private boolean isExpired(Exception error) {
        return error instanceof MusicApi.ApiError && ((MusicApi.ApiError) error).expired;
    }

    private String message(Exception error) {
        if (error instanceof MusicApi.ApiError || error instanceof FnConnect.ConnectError) return error.getMessage();
        if (error instanceof IllegalArgumentException) return "请检查 NAS 地址";
        if (TlsProblem.isTls(error)) return TlsProblem.reason(error);
        if (error instanceof java.io.IOException) return NasNetwork.reason(error);
        return "无法解析 NAS 响应";
    }

    private interface Result<T> { void accept(T value); }

    private <T> void run(Callable<T> call, Result<T> success, Result<Exception> failure) {
        network.submit(() -> {
            try {
                T value = call.call();
                handler.post(() -> { if (!destroyed) success.accept(value); });
            } catch (Exception error) {
                handler.post(() -> { if (!destroyed) failure.accept(error); });
            }
        });
    }
}
