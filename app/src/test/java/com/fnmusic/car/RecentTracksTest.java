package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RecentTracksTest {
    @Test
    public void storageKeyHasNoXmlWhitespaceOrControlCharacters() {
        String key = RecentTracks.storageKey("https://nas.example.com:5667", "admin");
        assertTrue(key.startsWith("h_"));
        assertFalse(key.contains("\n"));
        assertFalse(key.contains("\r"));
        assertFalse(key.contains(" "));
        assertEquals(66, key.length());
    }

    @Test
    public void serializeAndParseRoundTripsTracks() throws Exception {
        List<Track> input = Arrays.asList(
                new Track("id1", "Song 1", "Artist 1", "cov1", 1024L, false, "Album", 156000),
                new Track("id2", "Song 2", "Artist 2", "", 0L));
        String json = RecentTracks.serializeTracks(input);
        List<Track> parsed = RecentTracks.parseTracks(json);
        assertEquals(2, parsed.size());
        assertEquals("id1", parsed.get(0).id);
        assertEquals("Song 1", parsed.get(0).title);
        assertEquals(1024L, parsed.get(0).bytes);
        assertEquals("Album", parsed.get(0).album);
        assertEquals(156000, parsed.get(0).durationMs);
        assertEquals("id2", parsed.get(1).id);
    }
}
