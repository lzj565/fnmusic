package com.fnmusic.car;

/** Landscape geometry in density-independent pixels. */
final class CabinLayout {
    final int playerWidth, sideWidth;
    final boolean compact, volume;

    CabinLayout(int width, boolean collapsed) {
        int available = width - 16;
        playerWidth = Math.min(available, Math.max(660, Math.round(width * .72f)));
        compact = playerWidth < 540;
        volume = playerWidth >= 620;
        sideWidth = collapsed ? 56 : Math.max(124, Math.min(220, width / 6));
    }

    static int columns(int available) {
        return Math.min(7, Math.max(2, (available + 12) / 180));
    }
}
