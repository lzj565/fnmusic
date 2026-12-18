package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TransportBarTest {
    @Test public void miniControlsFitLandscapeRows() {
        for (int[] screen : new int[][]{{800, 480}, {1024, 600}, {1280, 720}, {1920, 720}, {1920, 1080}}) {
            for (float density : new float[]{1f, 1.125f, 1.5f, 2f}) {
                int width = Math.round(screen[0] / density);
                CabinLayout layout = new CabinLayout(width, width < 960);
                int controls = layout.compact ? 5 * 48 : 7 * 48 + 8;
                if (layout.volume) controls += 48;
                assertTrue(layout.playerWidth + 16 <= width);
                assertTrue(layout.playerWidth - controls - 24 >= 120);
                int content = width - layout.sideWidth - 32;
                assertTrue(CabinLayout.columns(content) >= 2);
                assertTrue(content / CabinLayout.columns(content) >= 120);
            }
        }
    }

    @Test public void oddWidthDoesNotOverlapQueueAndNext() {
        // 301px = five 48px buttons and one 61px primary button.
        int[] x = TransportBar.positions(301, 380, 48, 48, 61);
        assertEquals(x[4] + 48, x[5]);
        assertEquals(301, x[5] + 48);
    }

    @Test public void controlsFitAtFractionalDensitiesAndCenterWhenPossible() {
        for (float scale : new float[]{0.75f, 1f, 1.125f, 1.5f, 2f, 2.625f, 3f}) {
            for (int width = Math.round(220 * scale); width <= Math.round(1920 * scale); width++) {
                for (boolean immersive : new boolean[]{false, true}) {
                    boolean large = immersive && width >= Math.round(420 * scale);
                    int play = Math.round((large ? 76 : 60) * scale);
                    int aux = Math.min(Math.round((large ? 52 : 48) * scale), (width - play) / 5);
                    int skip = large ? Math.round(60 * scale) : aux;
                    int[] x = TransportBar.positions(width, Math.round(380 * scale), aux, skip, play);
                    int[] sizes = {aux, aux, skip, play, skip, aux};
                    int edge = 0;
                    for (int i = 0; i < x.length; i++) {
                        assertTrue(x[i] >= edge);
                        edge = x[i] + sizes[i];
                    }
                    assertTrue(edge <= width);
                    if (width >= play + 2 * skip + 4 * aux) {
                        assertTrue(Math.abs(2 * x[3] + play - width) <= 1);
                    }
                }
            }
        }
    }
}
