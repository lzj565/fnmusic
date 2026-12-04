package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LyricsTest {
    @Test
    public void adjacentTimestampNavigatesForwardAndBackwardCleanly() {
        Lyrics lyrics = new Lyrics(
                "[00:10.00]First line\n" +
                "[00:20.50]Second line\n" +
                "[00:35.00]Third line\n");

        assertNull(lyrics.activeTimestamp(5000));
        assertEquals(Integer.valueOf(10000), lyrics.adjacentTimestamp(null, 1));
        assertNull(lyrics.adjacentTimestamp(null, -1));

        Integer second = lyrics.activeTimestamp(22000);
        assertEquals(Integer.valueOf(20500), second);
        assertEquals("Second line", lyrics.lineAtTimestamp(second));
        assertEquals(Integer.valueOf(10000), lyrics.adjacentTimestamp(second, -1));
        assertEquals(Integer.valueOf(35000), lyrics.adjacentTimestamp(second, 1));
        assertNull(lyrics.adjacentTimestamp(second, 2));
        assertNull(lyrics.adjacentTimestamp(second, -2));
    }

    @Test
    public void detectsLyricCreditMetadataLinesWithoutFalsePositives() {
        assertTrue(MainActivity.isLyricCredit("词：刘德华"));
        assertTrue(MainActivity.isLyricCredit("曲：江港生"));
        assertTrue(MainActivity.isLyricCredit("编曲: 梁翘柏"));
        assertTrue(MainActivity.isLyricCredit("Composed by Hans Zimmer"));
        assertFalse(MainActivity.isLyricCredit("人是有痛有对错也有不懂"));
        assertFalse(MainActivity.isLyricCredit(""));
    }
}
