package com.fnmusic.car;

final class Track {
    final String id;
    final String title;
    final String artist;

    final String cover;
    final long bytes;
    final boolean vip;
    final String album;
    final int durationMs;
    final String format;
    final int trackCount;
    final Boolean saved;

    Track(String id, String title, String artist) {
        this(id, title, artist, "");
    }

    Track(String id, String title, String artist, String cover) {
        this(id, title, artist, cover, 0);
    }

    Track(String id, String title, String artist, String cover, long bytes) {
        this(id, title, artist, cover, bytes, false);
    }

    Track(String id, String title, String artist, String cover, long bytes, boolean vip) {
        this(id, title, artist, cover, bytes, vip, "", 0);
    }

    Track(String id, String title, String artist, String cover, long bytes, boolean vip,
          String album, int durationMs) {
        this(id, title, artist, cover, bytes, vip, album, durationMs, "", -1, null);
    }

    Track(String id, String title, String artist, String cover, long bytes, boolean vip,
          String album, int durationMs, String format, int trackCount, Boolean saved) {
        this.format = format;
        this.trackCount = trackCount;
        this.saved = saved;
        this.album = album;
        this.durationMs = durationMs;
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.cover = cover;
        this.bytes = bytes;
        this.vip = vip;
    }
}
