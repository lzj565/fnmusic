package com.fnmusic.car;

import static org.junit.Assert.assertEquals;

import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

public class TrackColumnsTest {
    @Test public void nasListReadsAlbumAndDuration() throws Exception {
        JSONObject page = new JSONObject("{list:[{guid:'a',album:{name:'A'},duration:182500},"
                + "{guid:'b',albumName:'B',durationMs:3021},{guid:'c',duration:180000}]}");
        MusicApi.TrackPage result = new MusicApi.TrackPage(page, 1, false);
        assertEquals("A", result.tracks.get(0).album);
        assertEquals(182500, result.tracks.get(0).durationMs);
        assertEquals("B", result.tracks.get(1).album);
        assertEquals(3021, result.tracks.get(1).durationMs);
        assertEquals(180000, result.tracks.get(2).durationMs);
    }

    @Test public void durationFieldsAreMillisecondsRegardlessOfLength() throws Exception {
        JSONObject page = new JSONObject("{list:[{guid:'1',duration:3200},{guid:'2',duration:9999},"
                + "{guid:'3',duration:10000},{guid:'4',duration:14400000},"
                + "{guid:'5',durationMs:1200,duration:4800},{guid:'6',duration:-1},"
                + "{guid:'7',duration:4294967297}]}");
        List<Track> tracks = new MusicApi.TrackPage(page, 1, false).tracks;
        int[] expected = {3200, 9999, 10000, 14400000, 1200, 0, 0};
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], tracks.get(i).durationMs);
    }

    @Test public void nasListReadsOptionalCardAndSongFields() throws Exception {
        JSONObject data = new JSONObject("{list:[{guid:'1',trackCount:14,isFavorite:true,"
                + "audioSpec:{format:'flac',size:2048}},{guid:'2'}]}");
        MusicApi.TrackPage page = new MusicApi.TrackPage(data, 1, false);
        Track first = page.tracks.get(0);
        assertEquals(14, first.trackCount);
        assertEquals("FLAC", first.format);
        assertEquals(2048, first.bytes);
        assertEquals(Boolean.TRUE, first.saved);
        assertEquals(-1, page.tracks.get(1).trackCount);
        assertEquals(null, page.tracks.get(1).saved);
    }

    @Test public void neteaseAndOlderRecordsAllowMissingColumns() throws Exception {
        JSONObject page = new JSONObject("{items:[{id:'1',title:'T',album:'A',durationMs:8000},"
                + "{id:'2',title:'U'}]}");
        java.util.List<Track> songs = NeteaseSource.parseItems(page);
        assertEquals("A", songs.get(0).album);
        assertEquals(8000, songs.get(0).durationMs);
        assertEquals("", songs.get(1).album);
        assertEquals(0, songs.get(1).durationMs);
        Track old = RecentTracks.parseTracks("[{id:'1',title:'T'}]").get(0);
        assertEquals("", old.album);
        assertEquals(0, old.durationMs);
    }
}
