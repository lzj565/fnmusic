package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class FnConnectTest {
    @Test public void fnIdAndShareLinkResolveToTheSameEntry() {
        assertEquals("https://fnos.net/mynas01", FnConnect.entry("mynas01"));
        assertEquals("https://fnos.net/mynas01", FnConnect.entry("fnos.net/mynas01/music/"));
        assertEquals("https://5ddd.com/mynas01", FnConnect.entry("https://5ddd.com/mynas01"));
    }

    @Test public void resolverAcceptsOnlyOfficialHttpsRelayAuthorities() {
        assertEquals("https://mynas01.fnos.net/", FnConnect.relayUrl("mynas01.fnos.net:443").toString());
        assertNull(FnConnect.relayUrl("mynas01.fnos.net.evil.example"));
        assertNull(FnConnect.relayUrl("mynas01.fnos.net@evil.example"));
        assertNull(FnConnect.relayUrl("mynas01.fnos.net:5667"));
        assertNull(FnConnect.relayUrl("mynas01.fnos.net/"));
    }

    @Test public void relayCookieIsAvailableBeforeAndAfterMusicLogin() {
        assertEquals("mode=relay", new MusicApi("https://mynas01.fnos.net", "", true).cookie());
        assertEquals("mode=relay; music-token=session",
                new MusicApi("https://mynas01.fnos.net", "session", true).cookie());
        assertEquals("music-token=session", new MusicApi("http://nas.example", "session").cookie());
    }
}
