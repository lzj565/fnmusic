package com.fnmusic.car;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w800dp-h480dp-land-mdpi")
public class LibraryUiTest {
    private ActivityController<MainActivity> activity;
    private ServiceController<PlaybackService> service;
    private MainActivity main;
    private LinearLayout links;
    private final CountDownLatch releaseRoam = new CountDownLatch(1);
    private final MusicApi api = new MusicApi("https://nas.example", "session") {
        @Override TrackPage tracks(String path, int page, boolean folders) throws Exception {
            if (path.isEmpty()) {
                releaseRoam.await(5, TimeUnit.SECONDS);
                throw new java.io.IOException("offline");
            }
            if (path.equals(ARTISTS)) return new TrackPage(Arrays.asList(
                    new Track("a", "Artist A", ""), new Track("b", "Artist B", "")), false);
            return new TrackPage(Collections.singletonList(new Track("1", "Song", "Artist")), false);
        }

        @Override void favorite(String id, boolean add) { }
    };

    @Before public void openLibrary() {
        service = Robolectric.buildService(PlaybackService.class).create();
        PlaybackService player = service.get();
        shadowOf(RuntimeEnvironment.getApplication()).setComponentNameAndServiceForBindService(
                new ComponentName(player, PlaybackService.class), player.onBind(new Intent()));
        activity = Robolectric.buildActivity(MainActivity.class).setup();
        main = activity.get();
        Track song = new Track("1", "Song", "Artist", "", 0, false, "", 5000, "", -1, false);
        callInstanceMethod(main, "openLibrary", ClassParameter.from(MusicApi.class, api),
                ClassParameter.from(MusicApi.TrackPage.class,
                        new MusicApi.TrackPage(Collections.singletonList(song), true)),
                ClassParameter.from(boolean.class, false));
        links = main.findViewById(R.id.side_links);
        layout();
    }

    @After public void close() {
        releaseRoam.countDown();
        activity.pause().stop().destroy();
        service.destroy();
    }

    private void layout() {
        shadowOf(Looper.getMainLooper()).idle();
        View root = main.findViewById(R.id.cabin_root);
        android.util.DisplayMetrics metrics = main.getResources().getDisplayMetrics();
        root.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, metrics.widthPixels, metrics.heightPixels);
    }

    private interface Condition { boolean ready(); }

    private void await(Condition condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        do {
            layout();
            if (condition.ready()) return;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        fail("Timed out waiting for the UI");
    }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    public void selectingAnotherArtistWhileRoamingIsPendingKeepsTheIndex() throws Exception {
        links.findViewWithTag(1).performClick();
        ListView index = main.findViewById(R.id.artist_index);
        await(() -> index.isShown() && index.getChildCount() >= 2);
        links.findViewWithTag(6).performClick();
        assertTrue(index.performItemClick(index.getChildAt(1), 1, 1));
        releaseRoam.countDown();
        TextView title = main.findViewById(R.id.heading);
        assertEquals("Artist B", title.getText().toString());
        assertTrue(links.findViewWithTag(1).isSelected());
    }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    public void failedRoamingKeepsArtistNavigation() throws Exception {
        links.findViewWithTag(1).performClick();
        ListView index = main.findViewById(R.id.artist_index);
        await(() -> index.isShown() && index.getChildCount() >= 2 && !((boolean) getField(main, "busy")));
        links.findViewWithTag(6).performClick();
        releaseRoam.countDown();
        await(() -> !((boolean) getField(main, "busy")));
        assertTrue(links.findViewWithTag(1).isSelected());
        assertTrue(index.performItemClick(index.getChildAt(1), 1, 1));
        TextView title = main.findViewById(R.id.heading);
        assertEquals("Artist B", title.getText().toString());
    }

    @Test public void switchingSourceImmediatelyUpdatesSelectionInBothDirections() {
        View cloud = links.findViewWithTag(7);
        View home = links.findViewWithTag(0);
        cloud.performClick();
        assertTrue(cloud.isSelected());
        assertFalse(home.isSelected());
        main.onBackPressed();
        assertFalse(cloud.isSelected());
        assertTrue(home.isSelected());
    }

    @Test @Config(qualifiers = "w400dp-h240dp-land-xhdpi")
    public void pagedMusicAndCloudListsHaveSpaceOn800By480AtDoubleDensity() {
        int minHeight = Math.round(48 * main.getResources().getDisplayMetrics().density);
        assertTrue(main.findViewById(R.id.songs).getHeight() >= minHeight);
        assertTrue(main.findViewById(R.id.load_more).isShown());
        links.findViewWithTag(7).performClick();
        NeteasePanel panel = getField(main, "neteasePanel");
        setField(panel, "rowSource", new NeteaseSource("https://localhost", ""));
        callInstanceMethod(panel, "showBrowser");
        TextView status = getField(panel, "status");
        status.setText("我的歌单");
        ArrayAdapter<Track> rows = getField(panel, "rows");
        rows.add(new Track("1", "Playlist", "Artist"));
        Button more = getField(panel, "more");
        more.setVisibility(View.VISIBLE);
        layout();
        GridView grid = getField(panel, "grid");
        assertTrue(grid.getHeight() >= minHeight);
        assertTrue(grid.getChildCount() > 0);
        assertTrue(more.isShown());
        assertTrue(status.getWidth() > 0);
        main.findViewById(R.id.theme_toggle).performClick();
        layout();
        assertTrue(grid.getHeight() >= minHeight);
        main.onBackPressed();
        layout();
        assertTrue(main.findViewById(R.id.songs).getHeight() >= minHeight);
    }

    @Test public void favoriteFollowsReloadedSongIntoImmersivePlayer() throws Exception {
        MusicApi restored = new MusicApi(api.base, api.token);
        Track playing = new Track("1", "Song", "Artist", "", 0, false, "", 5000, "", -1, false);
        PlaybackService.State state = new PlaybackService.State(playing, restored, false, 0, 5000, "", "", "");
        callInstanceMethod(service.get(), "updateSnapshot", ClassParameter.from(PlaybackService.State.class, state));
        layout();
        View heart = main.findViewById(R.id.song_favorite);
        assertTrue(heart.isShown());
        heart.performClick();
        String saved = main.getString(R.string.action_unfavorite);
        await(() -> saved.contentEquals(main.findViewById(R.id.favorite).getContentDescription()));
        assertEquals(saved, heart.getContentDescription());
        main.findViewById(R.id.now_title).performClick();
        layout();
        assertTrue(main.findViewById(R.id.immersive_back).isShown());
        assertEquals(saved, main.findViewById(R.id.favorite).getContentDescription());
    }

    @Test public void serverAndAccountMustMatchForSharedFavoriteState() {
        assertTrue(api.sameSession(new MusicApi(api.base, api.token)));
        assertFalse(api.sameSession(new MusicApi(api.base, "other")));
        assertFalse(api.sameSession(new MusicApi("https://other.example", api.token)));
        assertFalse(api.sameSession(new NeteaseSource(api.base, api.token)));
    }
}
