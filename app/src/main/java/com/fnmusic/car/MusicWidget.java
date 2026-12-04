package com.fnmusic.car;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.RemoteViews;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MusicWidget extends AppWidgetProvider {
    private static final String PREVIOUS = "com.fnmusic.car.widget.PREVIOUS";
    private static final String TOGGLE = "com.fnmusic.car.widget.TOGGLE";
    private static final String NEXT = "com.fnmusic.car.widget.NEXT";
    private static Session live;

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (PREVIOUS.equals(action) || TOGGLE.equals(action) || NEXT.equals(action)) {
            Session session = live;
            if (session == null) {
                AppWidgetManager.getInstance(context).updateAppWidget(
                        new ComponentName(context, MusicWidget.class), views(context, null, null, false));
                return;
            }
            if (session.service.current() == null) return;
            if (TOGGLE.equals(action)) session.service.toggle();
            else session.service.skip(PREVIOUS.equals(action) ? -1 : 1);
            return;
        }
        super.onReceive(context, intent);
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        if (live != null) live.refreshWidgets();
        else manager.updateAppWidget(ids, views(context, null, null, false));
    }

    @Override public void onDeleted(Context context, int[] ids) {
        if (live != null) live.refreshWidgets();
    }

    @Override public void onDisabled(Context context) {
        if (live != null) live.setWidgets(new int[0]);
    }

    private static PendingIntent control(Context context, String action, int requestCode) {
        Intent intent = new Intent(context, MusicWidget.class).setAction(action);
        return PendingIntent.getBroadcast(context, requestCode, intent, pendingFlags());
    }

    private static int pendingFlags() {
        return Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
    }

    private static RemoteViews views(Context context, Track track, String line, boolean playing) {
        RemoteViews result = new RemoteViews(context.getPackageName(), R.layout.music_widget);
        Intent main = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 31, main, pendingFlags());
        result.setOnClickPendingIntent(R.id.widget_song, open);
        result.setOnClickPendingIntent(R.id.widget_play, track == null ? open : control(context, TOGGLE, 32));
        result.setOnClickPendingIntent(R.id.widget_previous, track == null ? null : control(context, PREVIOUS, 33));
        result.setOnClickPendingIntent(R.id.widget_next, track == null ? null : control(context, NEXT, 34));
        result.setTextViewText(R.id.widget_title, track == null
                ? context.getString(R.string.music_widget_name) : track.title);
        result.setTextViewText(R.id.widget_lyric, track == null
                ? context.getString(R.string.music_widget_idle) : line);
        result.setImageViewResource(R.id.widget_play,
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        result.setContentDescription(R.id.widget_play, context.getString(track == null
                ? R.string.music_widget_idle : playing ? R.string.action_pause : R.string.action_play));
        return result;
    }

    // The service owns the widget session. Network work never runs on its playback thread.
    static final class Session {
        private final PlaybackService service;
        private final AppWidgetManager manager;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ExecutorService network = Executors.newSingleThreadExecutor();
        private volatile int[] widgetIds = new int[0];
        private Future<?> request;
        private Track track;
        private MusicApi source;
        private Lyrics lyrics;
        private PlaybackService.State displayed;
        private String displayedLine;

        Session(PlaybackService service) {
            this.service = service;
            manager = AppWidgetManager.getInstance(service);
            live = this;
            refreshWidgets();
        }

        boolean hasWidgets() {
            return widgetIds.length > 0;
        }

        void refreshWidgets() {
            setWidgets(manager.getAppWidgetIds(new ComponentName(service, MusicWidget.class)));
        }

        void setWidgets(int[] ids) {
            widgetIds = ids;
            displayed = null;
            if (hasWidgets()) render();
            else changeTrack(null, null);
        }

        void render() {
            if (live != this || !hasWidgets()) return;
            PlaybackService.State state = service.state();
            if (state.track != track || state.source != source) {
                changeTrack(state.track, state.source);
            }
            String line = lyrics == null ? "" : lyrics.at(state.position);
            if (line.isEmpty() && state.track != null) {
                line = !state.error.isEmpty() ? state.error
                        : !state.status.isEmpty() ? state.status : state.track.artist;
            }
            if (displayed != null && displayed.track == state.track && displayed.playing == state.playing
                    && Objects.equals(displayedLine, line)) return;
            displayed = state;
            displayedLine = line;
            manager.updateAppWidget(widgetIds, views(service, state.track, line, state.playing));
        }

        private void changeTrack(Track next, MusicApi api) {
            if (request != null) request.cancel(true);
            track = next;
            source = api;
            lyrics = null;
            if (next == null || api == null) return;
            request = network.submit(() -> {
                try {
                    Lyrics result = new Lyrics(api.lyrics(next.id));
                    if (Thread.currentThread().isInterrupted()) return;
                    main.post(() -> {
                        if (live != this || track != next || source != api) return;
                        lyrics = result;
                        render();
                    });
                } catch (Exception ignored) {
                    // Keep the artist or playback status when lyrics are unavailable.
                }
            });
        }

        void close() {
            if (live == this) live = null;
            network.shutdownNow();
            main.removeCallbacksAndMessages(null);
            if (hasWidgets()) manager.updateAppWidget(widgetIds, views(service, null, null, false));
        }
    }
}
