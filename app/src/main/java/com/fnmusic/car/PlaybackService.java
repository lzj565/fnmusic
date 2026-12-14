package com.fnmusic.car;

import android.app.*;
import android.content.*;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.view.KeyEvent;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PlaybackService extends Service implements AudioManager.OnAudioFocusChangeListener {
    private static final int AUDIO_PRELOAD_WINDOW_MS = 12000;
    private static volatile PlaybackService mediaKeyOwner;
    private PendingIntent legacyButtons;
    @SuppressWarnings("deprecation")
    private android.media.RemoteControlClient legacyRemoteControl;
    private Track remoteMetadataTrack;
    private long remoteMetadataDuration = -1;
    private android.media.session.MediaSession mediaSession;
    private static final String CHANNEL = "playback";
    static final String STOP = "com.fnmusic.car.STOP";
    final class Connection extends Binder {
        PlaybackService service() { return PlaybackService.this; }
    }
    private final IBinder binder = new Connection();
    private final ShuffleQueue shuffle = new ShuffleQueue();
    private final List<Track> queue = new ArrayList<>();
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread playbackThread;
    private Handler worker;
    private Runnable selection;
    private Runnable skipRequest;
    private volatile boolean destroyed;
    private volatile State snapshot = new State(null, null, false, 0, 0, "", "", "媒体通道未注册，请先播放一首歌");
    private volatile StateListener stateListener;
    private MusicWidget.Session widget;
    private final Runnable deliverState = () -> {
        StateListener listener = stateListener;
        if (listener != null) listener.changed();
        if (widget != null) widget.render();
    };
    private volatile int timedOutOpen = -1;
    private volatile int openId;
    private Runnable openTimeout;
    private Runnable seekTimeout;
    private Runnable seekResume;
    private Runnable deferredCache;
    private int pendingSeek = -1;
    private HttpsAudioRelay relay;
    private boolean usingRelay;
    private boolean pausedForSeek;

    static final class State {
        final Track track;
        final MusicApi source;
        final boolean playing;
        final int position, duration;
        final String status, error, mediaRoute;

        State(Track track, MusicApi source, boolean playing, int position, int duration,
                String status, String error, String mediaRoute) {
            this.track = track;
            this.source = source;
            this.playing = playing;
            this.position = position;
            this.duration = duration;
            this.status = status;
            this.error = error;
            this.mediaRoute = mediaRoute;
        }
    }

    interface StateListener { void changed(); }

    void setStateListener(StateListener listener) {
        stateListener = listener;
        ui.removeCallbacks(deliverState);
        if (listener != null || widget.hasWidgets()) ui.post(deliverState);
    }

    interface QueueListener { void show(List<Track> tracks, int currentIndex); }

    void readQueue(QueueListener listener) {
        worker.post(() -> {
            List<Track> displayed = new ArrayList<>(queue);
            int selected = index;
            ui.post(() -> { if (!destroyed) listener.show(displayed, selected); });
        });
    }

    void selectQueued(int selected, Track expected) {
        worker.post(() -> {
            if (selected >= 0 && selected < queue.size() && queue.get(selected) == expected) {
                shuffle.reset(selected, expected);
                open(selected);
            }
        });
    }
    private String playlist;
    private int page;
    private boolean more;
    private boolean fetchingPage;
    private int lastPrefetchPage = -1;
    private int reservedNext = -1;
    private long preloadTicket = -1;
    private boolean preloadAttempted;
    private boolean rebuffering;
    private long openedAt, readyAt, bufferingAt;
    private boolean firstProgress;
    private boolean awaitingNext;
    private boolean retryNextPage;
    private int pendingDirection;
    private Runnable pageTimeout;
    private int queueVersion;
    // Unlike queueVersion (pending page requests), this also tracks additions and selection.
    private volatile long queueRevision;

    long queueRevision() { return queueRevision; }

    private int checkpoint;
    private int resumePosition;
    private int resumeSample;
    private boolean restoringPosition;
    private AudioCache cache;
    private boolean localSource;
    private AudioManager audio;
    private MediaPlayer player;
    private MusicApi api;
    private final ExecutorService streamNetwork = Executors.newSingleThreadExecutor();
    private volatile NeteaseApi.Cancellation streamRequest;
    private boolean automaticTrack;
    private boolean retriedCloudStream;
    private int unavailableTracks;
    private int index = -1;
    private int cachedDuration;
    private volatile PlaybackMode cachedMode = PlaybackMode.SEQUENTIAL;
    private volatile boolean cachedAutoNext = true;
    private Track lastRecordedTrack;
    private boolean prepared;
    private boolean wanted;
    private boolean resumeOnGain;
    private boolean hasFocus;
    private boolean focusSuspended;
    private boolean ducked;
    private boolean foreground;
    private String error = "";

    private final Runnable savePosition = new Runnable() {
        @Override public void run() {
            if (!prepared || player == null) return;
            if (!restoringPosition && player.isPlaying()) {
                checkpoint = player.getCurrentPosition();
                if (!firstProgress && checkpoint > resumeSample) {
                    firstProgress = true;
                    logDelay("ready-to-progress", readyAt);
                }
                int duration = cachedDuration;
                maybePreloadAudio(duration - checkpoint, duration);
                if (cachedMode != PlaybackMode.REPEAT_ONE && more && !fetchingPage && !awaitingNext && lastPrefetchPage != page && !rebuffering
                        && duration > 0 && (index + 1 >= queue.size() && duration - checkpoint <= 12000
                        || shuffled() && checkpoint >= 3000)) {
                    lastPrefetchPage = page;
                    fetchPage();
                }
            }
            publish();
            worker.postDelayed(this, stateListener != null ? 500 : 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        HttpClients.prewarm(this);
        SharedPreferences session = getSharedPreferences("session", MODE_PRIVATE);
        cachedMode = PlaybackMode.read(session);
        cachedAutoNext = session.getBoolean("autoNext", true);
        playbackThread = new HandlerThread("FnMusic audio", android.os.Process.THREAD_PRIORITY_DEFAULT);
        playbackThread.start();
        worker = new Handler(playbackThread.getLooper());
        cache = AudioCache.get(this);
        widget = new MusicWidget.Session(this);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "音乐播放", NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) stopPlayback();
        return START_NOT_STICKY;
    }

    void play(MusicApi source, String playlistId, List<Track> tracks, int selected,
            int nextPage, boolean hasMore) {
        List<Track> copy = new ArrayList<>(tracks);
        if (selection != null) worker.removeCallbacks(selection);
        if (skipRequest != null) worker.removeCallbacks(skipRequest);
        selection = () -> playNow(source, playlistId, copy, selected, nextPage, hasMore);
        worker.post(selection);
    }

    private void playNow(MusicApi source, String playlistId, List<Track> tracks, int selected,
            int nextPage, boolean hasMore) {
        automaticTrack = false;
        unavailableTracks = 0;
        api = source;
        playlist = playlistId;
        page = nextPage;
        lastPrefetchPage = -1;
        more = hasMore;
        queueVersion++;
        fetchingPage = false;
        clearPageWait();
        queue.clear();
        queue.addAll(tracks);
        shuffle.reset(selected, queue.get(selected));
        open(selected);
    }

    void append(MusicApi source, String playlistId, int loadedPage, MusicApi.TrackPage result) {
        worker.post(() -> appendNow(source, playlistId, loadedPage, result));
    }

    private void appendNow(MusicApi source, String playlistId, int loadedPage, MusicApi.TrackPage result) {
        if (api == source && playlistId.equals(playlist) && page == loadedPage) {
            addPage(result);
        }
    }

    private void addPage(MusicApi.TrackPage result) {
        queue.addAll(result.tracks);
        if (!result.tracks.isEmpty()) {
            queueRevision++;
            if (stateListener != null) ui.post(deliverState);
        }
        page++;
        more = result.more;
        if (awaitingNext) navigate(pendingDirection);
    }

    private PlaybackMode mode() { return cachedMode; }

    private boolean shuffled() { return cachedMode == PlaybackMode.SHUFFLE; }

    void setPlaybackMode(PlaybackMode selected) {
        if (selected == cachedMode) return;
        selected.save(getSharedPreferences("session", MODE_PRIVATE));
        cachedMode = selected;
        worker.post(() -> setModeNow(selected));
    }

    private void setModeNow(PlaybackMode selected) {
        if (selected != cachedMode) return;
        cancelAudioPreload();
        preloadAttempted = false;
        shuffle.reset(index, currentNow());
        if (player != null && prepared) player.setLooping(selected == PlaybackMode.REPEAT_ONE);
        if (awaitingNext || retryNextPage) {
            clearPageWait();
            error = "";
            notificationChanged();
        }
    }

    private void advance() { navigate(0); }

    private boolean autoNextEnabled() { return cachedAutoNext; }

    private void maybePreloadAudio(int remaining, int duration) {
        if (api == null || api.isNetease() || preloadAttempted || duration <= 0 || remaining <= 0 || remaining > AUDIO_PRELOAD_WINDOW_MS
                || rebuffering || awaitingNext || focusSuspended || ducked
                || mode() == PlaybackMode.REPEAT_ONE || !autoNextEnabled() || !cache.enabled()) return;
        int target = shuffled() ? shuffle.previewNext(queue) : index + 1;
        if (target < 0 || target >= queue.size() || target == index) return;
        preloadAttempted = true;
        reservedNext = target;
        preloadTicket = cache.schedule(api, account(), queue.get(target));
    }

    private void cancelAudioPreload() {
        cache.cancel(preloadTicket);
        preloadTicket = -1;
        reservedNext = -1;
    }

    void preloadSettingsChanged() {
        cachedAutoNext = getSharedPreferences("session", MODE_PRIVATE).getBoolean("autoNext", true);
        worker.post(this::cancelAudioPreload);
    }

    // direction 0 is natural completion; +/-1 are explicit previous/next commands.
    private void navigate(int direction) {
        if (currentNow() == null) return;
        automaticTrack = direction == 0;
        if (!automaticTrack) unavailableTracks = 0;
        if (shuffled()) {
            if (direction < 0) {
                cancelAudioPreload();
                int previous = shuffle.previous();
                if (previous >= 0) open(previous);
                else noManualTarget("暂无上一首随机播放记录");
                return;
            }
            int chosen = reservedNext >= 0 && shuffle.commitNext(queue, reservedNext)
                    ? reservedNext : shuffle.next(queue);
            if (chosen < 0 && more) {
                waitForPage(direction);
                return;
            }
            if (chosen < 0) {
                shuffle.beginRound(currentNow());
                chosen = shuffle.next(queue);
            }
            if (chosen >= 0) open(chosen);
            else if (direction == 0) stopNow();
            else noManualTarget("随机队列中只有当前曲目");
            return;
        }
        if (direction < 0 && index == 0) {
            cancelAudioPreload();
            if (more) waitForPage(direction);
            else if (queue.size() > 1) open(queue.size() - 1);
            else noManualTarget("队列中只有当前曲目");
            return;
        }
        int target = index + (direction < 0 ? -1 : 1);
        if (direction < 0) cancelAudioPreload();
        if (target < queue.size()) open(target);
        else if (more) waitForPage(direction);
        else if (direction == 0) stopNow();
        else if (queue.size() > 1) open(0);
        else noManualTarget("队列中只有当前曲目");
    }

    private void noManualTarget(String message) {
        clearPageWait();
        error = message;
        notificationChanged();
    }

    private void clearPageWait() {
        awaitingNext = false;
        retryNextPage = false;
        if (pageTimeout != null) worker.removeCallbacks(pageTimeout);
        pageTimeout = null;
    }

    private void waitForPage(int direction) {
        pendingDirection = direction;
        if (pageTimeout == null) {
            pageTimeout = () -> pageFailed("加载曲目超时，请重试");
            worker.postDelayed(pageTimeout, 15000);
        }
        awaitingNext = true;
        retryNextPage = false;
        error = "";
        notificationChanged();
        if (!fetchingPage) fetchPage();
    }

    private void pageFailed(String message) {
        clearPageWait();
        retryNextPage = true;
        error = message;
        notificationChanged();
    }

    private void fetchPage() {
        fetchingPage = true;
        MusicApi source = api;
        int version = queueVersion;
        int requested = page;
        String selected = playlist;
        network.execute(() -> {
            try {
                MusicApi.TrackPage result = source.tracks(selected, requested, false);
                worker.post(() -> {
                    if (queueVersion != version) return;
                    fetchingPage = false;
                    if (page == requested) addPage(result);
                    else if (awaitingNext) navigate(pendingDirection);
                });
            } catch (Exception e) {
                worker.post(() -> {
                    if (queueVersion != version) return;
                    fetchingPage = false;
                    if (awaitingNext && page == requested) {
                        pageFailed("无法加载下一页，请重试");
                    } else if (awaitingNext) navigate(pendingDirection);
                });
            }
        });
    }

    State state() { return snapshot; }
    Track current() { return snapshot.track; }
    MusicApi source() { return snapshot.source; }
    String mediaKeyRoute() { return snapshot.mediaRoute; }

    private void publish() {
        Track track = currentNow();
        boolean playing = playingNow();
        int position = positionNow();
        int duration = durationNow();
        String status = playbackStatusNow();
        String route = mediaKeyRouteNow();
        State previous = snapshot;
        if (previous.track != track || previous.source != api || previous.playing != playing
                || previous.position != position || previous.duration != duration
                || !previous.status.equals(status) || !previous.error.equals(error)
                || !previous.mediaRoute.equals(route)) {
            updateSnapshot(new State(track, api, playing, position, duration, status, error, route));
        }
    }

    private void updateSnapshot(State state) {
        snapshot = state;
        if (stateListener != null || widget.hasWidgets()) {
            ui.removeCallbacks(deliverState);
            ui.post(deliverState);
        }
    }

    private Track currentNow() { return index >= 0 && index < queue.size() ? queue.get(index) : null; }
    private boolean playingNow() { return prepared && player != null && player.isPlaying(); }
    boolean loading() { return streamRequest != null || awaitingNext || restoringPosition || seekResume != null || player != null && !prepared; }
    private String playbackStatusNow() {
        if (awaitingNext) return "正在加载曲目…";
        if (streamRequest != null) return "正在连接音频…";
        if (rebuffering || restoringPosition || seekResume != null) return "正在缓冲…";
        if (player != null && !prepared) return localSource ? "正在准备播放…" : "正在连接音频…";
        return "";
    }

    private void logDelay(String phase, long start) {
        android.util.Log.i("FnMusicPlayback", phase + " " + (SystemClock.elapsedRealtime() - start)
                + " ms, " + (localSource ? "cache" : "stream"));
    }

    private int positionNow() {
        return prepared && !restoringPosition && seekResume == null ? player.getCurrentPosition() : checkpoint;
    }
    private int durationNow() { return prepared ? cachedDuration : 0; }
    void seek(Track expected, int ms) {
        worker.post(() -> {
            if (currentNow() != expected || !prepared || player == null) return;
            int target = Math.max(0, Math.min(ms, durationNow()));
            if (restoringPosition) pendingSeek = target;
            else beginSeek(target);
        });
    }

    private void beginSeek(int target) {
        cancelAudioPreload();
        cancelSeekResume();
        if (!restoringPosition) {
            pausedForSeek = wanted;
            if (playingNow()) player.pause();
        }
        restoringPosition = true;
        checkpoint = target;
        MediaPlayer active = player;
        seekTimeout = () -> {
            if (player == active && restoringPosition) fail("跳转超时，请重试");
        };
        worker.postDelayed(seekTimeout, 10000);
        player.seekTo(target);
        publish();
    }

    private void finishSeek() {
        worker.removeCallbacks(seekTimeout);
        seekTimeout = null;
        if (pendingSeek >= 0) {
            int target = pendingSeek;
            pendingSeek = -1;
            beginSeek(target);
            return;
        }
        restoringPosition = false;
        if (resumePosition > 0) {
            finishPreparing();
            pausedForSeek = false;
            return;
        }
        if (pausedForSeek && wanted) {
            pausedForSeek = false;
            if (localSource) {
                startAudio();
            } else {
                // Allow Stagefright's network source to prefill a brief buffer before resuming AudioTrack.
                MediaPlayer active = player;
                seekResume = () -> {
                    seekResume = null;
                    if (player != active || !prepared || destroyed) return;
                    if (wanted) startAudio();
                    else notificationChanged();
                };
                worker.postDelayed(seekResume, 350);
                publish();
            }
            return;
        }
        pausedForSeek = false;
        notificationChanged();
    }

    private void cancelSeekResume() {
        if (seekResume != null) {
            worker.removeCallbacks(seekResume);
            seekResume = null;
        }
    }

    void skip(int step) {
        if (skipRequest != null) worker.removeCallbacks(skipRequest);
        skipRequest = () -> skipNow(step);
        worker.post(skipRequest);
    }

    private void skipNow(int step) {
        clearPageWait();
        navigate(step);
    }

    private void open(int target) {
        retriedCloudStream = false;
        open(target, 0, true);
    }

    private void open(int target, int startPosition, boolean allowCache) {
        clearPageWait();
        checkpoint = startPosition;
        resumePosition = startPosition;
        resumeSample = startPosition;
        openedAt = SystemClock.elapsedRealtime();
        firstProgress = false;
        preloadAttempted = false;
        error = "";
        index = target;
        queueRevision++;
        wanted = true;
        resumeOnGain = false;
        Track track = currentNow();
        if (track == null || destroyed) return;
        int attempt = ++openId;
        MusicApi source = api;
        cancelOpenTimeout();
        State opening = new State(track, source, false, startPosition, 0,
                "正在连接音频…", "", mediaKeyRouteNow());
        updateSnapshot(opening);
        openTimeout = () -> {
            if (destroyed || openId != attempt) return;
            timedOutOpen = attempt;
            updateSnapshot(new State(opening.track, opening.source, false, opening.position, 0, "",
                    "打开音频超时，请重试", opening.mediaRoute));
            worker.post(() -> {
                if (openId == attempt && !prepared) fail("打开音频超时，请重试");
            });
        };
        ui.postDelayed(openTimeout, 15000);
        releasePlayer(false);
        if (source instanceof NeteaseSource) {
            resolveCloudStream((NeteaseSource) source, track, attempt);
        } else {
            prepareStream(source, track, attempt, allowCache, null);
        }
    }

    private void resolveCloudStream(NeteaseSource source, Track track, int attempt) {
        NeteaseApi.Cancellation request = new NeteaseApi.Cancellation();
        streamRequest = request;
        notificationChanged();
        streamNetwork.execute(() -> {
            try {
                String path = source.resolveStream(track.id, track.vip, request);
                worker.post(() -> {
                    if (destroyed || openId != attempt || timedOutOpen == attempt) return;
                    streamRequest = null;
                    prepareStream(source, track, attempt, false, path);
                });
            } catch (Exception e) {
                worker.post(() -> {
                    if (destroyed || openId != attempt || timedOutOpen == attempt) return;
                    streamRequest = null;
                    boolean blockedVip = track.vip && e instanceof NeteaseApi.Failure
                            && ((NeteaseApi.Failure) e).status == 422;
                    cloudFailure(e instanceof NeteaseApi.Failure ? e.getMessage() : "无法连接网易云音频",
                            blockedVip);
                });
            }
        });
    }

    private void prepareStream(MusicApi source, Track track, int attempt, boolean allowCache,
                               String resolvedPath) {
        try {
            if (timedOutOpen == attempt || destroyed) {
                fail("打开音频超时，请重试");
                return;
            }
            MediaPlayer next = new MediaPlayer();
            player = next;
            next.setAudioStreamType(AudioManager.STREAM_MUSIC);
            next.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cookie", api.cookie());
            headers.put("android-allow-cross-domain-redirect", "0");
            java.io.File file = allowCache && !source.isNetease() ? cache.acquire(api, account(), track) : null;
            localSource = file != null;
            if (localSource) {
                try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
                    next.setDataSource(input.getFD());
                }
            } else {
                String path = resolvedPath == null ? source.streamPath(track.id) : resolvedPath;
                if (source.base.startsWith("https://")) {
                    if (relay == null) relay = new HttpsAudioRelay();
                    StreamCache.Factory writer = source.isNetease() ? null : cache.streamFactory(source, account(), track);
                    String relayUrl = relay.mount(source, path, writer);
                    usingRelay = true;
                    next.setDataSource(this, Uri.parse(relayUrl));
                } else next.setDataSource(this, Uri.parse(source.url(path)), headers);
            }
            logDelay("set-data-source", openedAt);
            if (timedOutOpen == attempt || destroyed) {
                fail("打开音频超时，请重试");
                return;
            }
            next.setOnPreparedListener(mp -> {
                if (mp != player || timedOutOpen == attempt) return;
                cancelOpenTimeout();
                prepared = true;
                unavailableTracks = 0;
                cachedDuration = Math.max(0, mp.getDuration());
                mp.setLooping(mode() == PlaybackMode.REPEAT_ONE);
                readyAt = SystemClock.elapsedRealtime();
                logDelay("open-to-prepared", openedAt);
                int restore = Math.min(resumePosition, Math.max(0, cachedDuration - 1));
                if (restore > 0) {
                    beginSeek(restore);
                } else {
                    finishPreparing();
                }
            });
            next.setOnInfoListener((mp, what, extra) -> {
                if (mp != player) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    cancelAudioPreload();
                    if (!rebuffering) bufferingAt = SystemClock.elapsedRealtime();
                    rebuffering = true;
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    if (rebuffering) logDelay("buffering", bufferingAt);
                    rebuffering = false;
                } else return false;
                publish();
                return true;
            });
            next.setOnSeekCompleteListener(mp -> {
                if (mp == player && restoringPosition) finishSeek();
            });
            next.setOnCompletionListener(mp -> {
                if (mp != player) return;
                if (awaitingNext) {
                    notificationChanged();
                    return;
                }
                if (mode() == PlaybackMode.REPEAT_ONE) {
                    open(index);
                } else if (autoNextEnabled()) {
                    advance();
                } else {
                    wanted = false;
                    resumeOnGain = false;
                    abandonFocus();
                    releasePlayer();
                    checkpoint = 0;
                    notificationChanged();
                }
            });
            next.setOnErrorListener((mp, what, extra) -> {
                if (mp == player) {
                    if (source.isNetease()) {
                        if (!retriedCloudStream) {
                            retriedCloudStream = true;
                            open(index, checkpoint, false);
                        } else cloudFailure("网易云音频连接失败，请重试");
                    } else if (localSource) {
                        cache.discardPlayingFile();
                        open(index, checkpoint, false);
                    }
                    else if (usingRelay) fail(audioFailure("音频解码或播放失败（" + what + "/" + extra + "）"));
                    else fail("播放失败（" + what + "/" + extra + "）");
                }
                return true;
            });
            next.prepareAsync();
            notificationChanged();
        } catch (Exception e) {
            if (source.isNetease()) {
                String reason = e instanceof NeteaseApi.Failure ? e.getMessage() : "无法连接网易云音频";
                cloudFailure(reason);
            } else if (localSource) {
                cache.discardPlayingFile();
                open(index, checkpoint, false);
            }
            else fail(usingRelay ? audioFailure("无法打开 HTTPS 音频流") : "无法打开音频流");
        }
    }

    private String audioFailure(String fallback) {
        String reason = relay == null ? "" : relay.error();
        return reason.isEmpty() ? fallback : reason;
    }

    private void cloudFailure(String reason) {
        cloudFailure(reason, false);
    }

    private void cloudFailure(String reason, boolean blockedVip) {
        if (wanted && (automaticTrack || blockedVip) && (blockedVip || mode() != PlaybackMode.REPEAT_ONE) && ++unavailableTracks < 4
                && (index + 1 < queue.size() || more || shuffled() && queue.size() > 1)) {
            int attempt = openId;
            worker.post(() -> { if (openId == attempt && wanted) advance(); });
        } else {
            fail(reason);
        }
    }

    private void finishPreparing() {
        restoringPosition = false;
        resumePosition = 0;
        worker.removeCallbacks(savePosition);
        worker.post(savePosition);
        if (wanted) startAudio();
        else notificationChanged();
    }

    void toggle() { worker.post(this::toggleNow); }

    private void toggleNow() {
        if (retryNextPage) { navigate(pendingDirection); return; }
        if (awaitingNext) return;
        if (playingNow() || resumeOnGain || (seekResume != null && wanted)) {
            cancelSeekResume();
            if (playingNow()) player.pause();
            cancelAudioPreload();
            wanted = false;
            resumeOnGain = false;
            abandonFocus();
            notificationChanged();
        } else if (streamRequest != null) {
            wanted = !wanted;
            notificationChanged();
        } else if (loading()) { wanted = true; if (restoringPosition) pausedForSeek = true; return; } else if (prepared) {
            wanted = true;
            startAudio();
        } else if (currentNow() != null) open(index, checkpoint, true);
    }

    private void startAudio() {
        if (!hasFocus) {
            hasFocus = audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }
        if (!hasFocus) {
            wanted = false;
            error = "暂时无法取得音频焦点";
        } else if (focusSuspended) {
            resumeOnGain = true;
        } else {
            error = "";
            float volume = ducked ? 0.25f : 1f;
            player.setVolume(volume, volume);
            startPlayer();
        }
        notificationChanged();
    }

    @Override public void onAudioFocusChange(int change) {
        worker.post(() -> audioFocusNow(change));
    }

    private void audioFocusNow(int change) {
        if (!hasFocus) return;
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            stopNow();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            cancelAudioPreload();
            boolean settling = seekResume != null && wanted;
            cancelSeekResume();
            focusSuspended = true;
            ducked = false;
            resumeOnGain = playingNow() || resumeOnGain || settling;
            if (playingNow()) player.pause();
            notificationChanged();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            cancelAudioPreload();
            ducked = true;
            if (playingNow()) player.setVolume(0.25f, 0.25f);
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            focusSuspended = false;
            ducked = false;
            if (prepared) {
                player.setVolume(1f, 1f);
                if (resumeOnGain && wanted && !restoringPosition && seekResume == null) startPlayer();
            }
            resumeOnGain = false;
            notificationChanged();
        }
    }

    private void startPlayer() {
        player.start();
        MusicApi sourceSnapshot = api;
        Track trackSnapshot = currentNow();
        if (!destroyed && sourceSnapshot != null && trackSnapshot != null && !sourceSnapshot.isNetease() && trackSnapshot != lastRecordedTrack) {
            lastRecordedTrack = trackSnapshot;
            RecentTracks.recordAsync(this, sourceSnapshot, trackSnapshot);
        }
        // HTTPS audio is cached from the relay. Only legacy HTTP needs a separate download.
        if (usingRelay || localSource || sourceSnapshot == null || sourceSnapshot.isNetease()) return;
        MediaPlayer started = player;
        long revision = cache.revision();
        if (deferredCache != null) worker.removeCallbacks(deferredCache);
        deferredCache = () -> {
            deferredCache = null;
            if (player == started && playingNow() && !rebuffering && !awaitingNext
                    && reservedNext < 0 && revision == cache.revision()) {
                cache.schedule(api, account(), currentNow());
            }
        };
        worker.postDelayed(deferredCache, 4000);
    }

    static PlaybackService activeForMediaKeys() { return mediaKeyOwner; }

    private String mediaKeyRouteNow() {
        if (legacyButtons != null) return "系统媒体广播已注册";
        if (Build.VERSION.SDK_INT >= 21 && mediaSession != null) return "媒体会话已注册";
        return "媒体通道未注册，请先播放一首歌";
    }

    boolean handleMediaKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (snapshot.track == null || !MediaKeys.supported(code)) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0) return true;
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY: worker.post(this::mediaPlay); break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: worker.post(this::mediaPause); break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: skip(-1); break;
            case KeyEvent.KEYCODE_MEDIA_NEXT: skip(1); break;
            default: toggle(); break;
        }
        return true;
    }

    private void mediaPlay() {
        if (currentNow() == null || playingNow() || resumeOnGain) return;
        if (loading() && !retryNextPage) {
            wanted = true;
            if (restoringPosition) pausedForSeek = true;
        } else toggleNow();
    }

    private void mediaPause() {
        if (currentNow() == null) return;
        cancelSeekResume();
        cancelAudioPreload();
        wanted = false;
        resumeOnGain = false;
        clearPageWait();
        if (playingNow()) player.pause();
        abandonFocus();
        notificationChanged();
    }

    private void updateMediaControls() {
        if (Build.VERSION.SDK_INT >= 21) {
            if (mediaSession == null) {
                mediaSession = new android.media.session.MediaSession(this, "FnMusic");
                mediaSession.setFlags(android.media.session.MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                        | android.media.session.MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
                mediaSession.setCallback(new android.media.session.MediaSession.Callback() {
                    @Override public void onPlay() { if (!KeyDiagnostics.recordCommand("媒体会话", "播放")) worker.post(PlaybackService.this::mediaPlay); }
                    @Override public void onPause() { if (!KeyDiagnostics.recordCommand("媒体会话", "暂停")) worker.post(PlaybackService.this::mediaPause); }
                    @Override public void onSkipToPrevious() { if (!KeyDiagnostics.recordCommand("媒体会话", "上一首")) skip(-1); }
                    @Override public void onSkipToNext() { if (!KeyDiagnostics.recordCommand("媒体会话", "下一首")) skip(1); }

                    @Override public boolean onMediaButtonEvent(Intent intent) {
                        KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                        if (KeyDiagnostics.record("媒体会话按键", event)) return true;
                        return event != null && handleMediaKey(event) || super.onMediaButtonEvent(intent);
                    }
                }, ui);
                mediaSession.setActive(true);
            }
            long actions = android.media.session.PlaybackState.ACTION_PLAY
                    | android.media.session.PlaybackState.ACTION_PAUSE
                    | android.media.session.PlaybackState.ACTION_PLAY_PAUSE
                    | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
                    | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS;
            int state = loading() ? android.media.session.PlaybackState.STATE_BUFFERING
                    : playingNow() ? android.media.session.PlaybackState.STATE_PLAYING
                    : android.media.session.PlaybackState.STATE_PAUSED;
            mediaSession.setPlaybackState(new android.media.session.PlaybackState.Builder()
                    .setActions(actions).setState(state, positionNow(), playingNow() ? 1f : 0f).build());
        } else {
            updateLegacyRemoteControl();
        }
    }

    @SuppressWarnings("deprecation")
    private void updateLegacyRemoteControl() {
        if (legacyButtons == null) {
            Intent intent = new Intent(Intent.ACTION_MEDIA_BUTTON).setClass(this, MediaKeys.class);
            legacyButtons = PendingIntent.getBroadcast(this, 2, intent, PendingIntent.FLAG_UPDATE_CURRENT);
            mediaKeyOwner = this;
            audio.registerMediaButtonEventReceiver(legacyButtons);
        }
        if (legacyRemoteControl == null) {
            legacyRemoteControl = new android.media.RemoteControlClient(legacyButtons);
            legacyRemoteControl.setTransportControlFlags(
                    android.media.RemoteControlClient.FLAG_KEY_MEDIA_PLAY
                            | android.media.RemoteControlClient.FLAG_KEY_MEDIA_PAUSE
                            | android.media.RemoteControlClient.FLAG_KEY_MEDIA_PLAY_PAUSE
                            | android.media.RemoteControlClient.FLAG_KEY_MEDIA_PREVIOUS
                            | android.media.RemoteControlClient.FLAG_KEY_MEDIA_NEXT);
            audio.registerRemoteControlClient(legacyRemoteControl);
        }
        int state = loading() ? android.media.RemoteControlClient.PLAYSTATE_BUFFERING
                : playingNow() ? android.media.RemoteControlClient.PLAYSTATE_PLAYING
                : android.media.RemoteControlClient.PLAYSTATE_PAUSED;
        if (Build.VERSION.SDK_INT >= 18) {
            legacyRemoteControl.setPlaybackState(state, positionNow(), playingNow() ? 1f : 0f);
        } else {
            legacyRemoteControl.setPlaybackState(state);
        }
        Track track = currentNow();
        long duration = Math.max(0L, cachedDuration);
        if (track != null && (track != remoteMetadataTrack || duration != remoteMetadataDuration)) {
            remoteMetadataTrack = track;
            remoteMetadataDuration = duration;
            android.media.RemoteControlClient.MetadataEditor editor = legacyRemoteControl.editMetadata(true);
            editor.putString(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE, track.title);
            if (!track.artist.isEmpty()) {
                editor.putString(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST, track.artist);
            }
            if (duration > 0) {
                editor.putLong(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION, duration);
            }
            editor.apply();
        }
    }

    @SuppressWarnings("deprecation")
    private void releaseLegacyRemoteControl() {
        if (legacyRemoteControl != null) {
            audio.unregisterRemoteControlClient(legacyRemoteControl);
            legacyRemoteControl = null;
        }
        remoteMetadataTrack = null;
        remoteMetadataDuration = -1;
    }

    private void releaseMediaControls() {
        releaseLegacyRemoteControl();
        if (legacyButtons != null) {
            audio.unregisterMediaButtonEventReceiver(legacyButtons);
            legacyButtons.cancel();
            legacyButtons = null;
        }
        if (mediaKeyOwner == this) mediaKeyOwner = null;
        if (Build.VERSION.SDK_INT >= 21 && mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
    }

    private void notificationChanged() {
        Track track = currentNow();
        if (track == null || destroyed) return;
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PlaybackService.class).setAction(STOP), flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        Notification notification = builder.setContentTitle(track.title)
                .setContentText(!playbackStatusNow().isEmpty() ? playbackStatusNow() : playingNow() ? track.artist : "已暂停")
                .setSmallIcon(android.R.drawable.ic_media_play).setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stop)
                .setOngoing(true).build();
        startForeground(1, notification);
        foreground = true;
        updateMediaControls();
        publish();
    }

    private void fail(String message) {
        clearPageWait();
        error = message;
        releasePlayer();
        abandonFocus();
        leaveForeground();
        publish();
        stopSelf();
    }

    void stopPlayback() { worker.post(this::stopNow); }

    private void stopNow() {
        queueVersion++;
        clearPageWait();
        fetchingPage = false;
        checkpoint = 0;
        index = -1;
        queue.clear();
        queueRevision++;
        api = null;
        error = "";
        releasePlayer();
        if (relay != null) {
            relay.close();
            relay = null;
        }
        abandonFocus();
        leaveForeground();
        publish();
        stopSelf();
    }

    private void leaveForeground() {
        releaseMediaControls();
        if (foreground) stopForeground(true);
        foreground = false;
    }

    private void abandonFocus() {
        if (hasFocus) audio.abandonAudioFocus(this);
        hasFocus = false;
        focusSuspended = false;
        ducked = false;
    }

    private String account() {
        return getSharedPreferences("session", MODE_PRIVATE).getString("user", "");
    }

    private void cancelOpenTimeout() {
        if (openTimeout != null) ui.removeCallbacks(openTimeout);
        openTimeout = null;
    }

    private void releasePlayer() {
        releasePlayer(true);
    }

    private void releasePlayer(boolean cancelTimeout) {
        if (streamRequest != null) {
            streamRequest.cancel();
            streamRequest = null;
        }
        if (cancelTimeout) {
            openId++;
            cancelOpenTimeout();
        }
        if (seekTimeout != null) worker.removeCallbacks(seekTimeout);
        seekTimeout = null;
        cancelSeekResume();
        if (deferredCache != null) worker.removeCallbacks(deferredCache);
        deferredCache = null;
        lastRecordedTrack = null;
        pendingSeek = -1;
        pausedForSeek = false;
        cancelAudioPreload();
        cache.cancel();
        worker.removeCallbacks(savePosition);
        if (relay != null) relay.resetStreams();
        usingRelay = false;
        prepared = false;
        cachedDuration = 0;
        rebuffering = false;
        restoringPosition = false;
        if (player != null) player.release();
        player = null;
        localSource = false;
        cache.release();
    }

    @Override public void onDestroy() {
        destroyed = true;
        stateListener = null;
        widget.close();
        network.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> {
            queueVersion++;
            releasePlayer();
            streamNetwork.shutdownNow();
            if (relay != null) {
                relay.close();
                relay = null;
            }
            abandonFocus();
            leaveForeground();
        });
        playbackThread.quitSafely();
        super.onDestroy();
    }
}
