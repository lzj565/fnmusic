package com.fnmusic.car;

import android.content.SharedPreferences;

enum PlaybackMode {
    SEQUENTIAL("顺序播放"), SHUFFLE("随机播放"), REPEAT_ONE("单曲循环");

    final String label;

    PlaybackMode(String label) { this.label = label; }

    PlaybackMode next() {
        switch (this) {
            case SEQUENTIAL: return SHUFFLE;
            case SHUFFLE: return REPEAT_ONE;
            default: return SEQUENTIAL;
        }
    }

    static PlaybackMode read(SharedPreferences prefs) {
        String saved = prefs.getString("playback_mode", "");
        if (SHUFFLE.name().equals(saved)) return SHUFFLE;
        if (REPEAT_ONE.name().equals(saved)) return REPEAT_ONE;
        if (SEQUENTIAL.name().equals(saved)) return SEQUENTIAL;
        return prefs.getBoolean("shuffle", false) ? SHUFFLE : SEQUENTIAL;
    }

    void save(SharedPreferences prefs) {
        prefs.edit().putString("playback_mode", name()).apply();
    }
}
