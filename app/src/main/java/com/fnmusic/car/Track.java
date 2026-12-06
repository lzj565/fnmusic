package com.fnmusic.car;

final class Track {
    final String id;
    final String title;
    final String artist;

    final String cover;
    final long bytes;
    final boolean vip;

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
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.cover = cover;
        this.bytes = bytes;
        this.vip = vip;
    }
}
