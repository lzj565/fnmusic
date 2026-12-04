package com.fnmusic.car;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

public class CabinThemeTest {
    @Test
    public void darkAndLightThemesMatchSpecPalettes() {
        CabinTheme[] themes = CabinTheme.values();
        assertEquals(2, themes.length);
        assertEquals(CabinTheme.DARK, themes[0]);
        assertEquals(0xff101216, CabinTheme.DARK.background);
        assertEquals(0xff191d24, CabinTheme.DARK.playerBackground);
        assertEquals(0xff1d2128, CabinTheme.DARK.componentBackground);
        assertEquals(0xff242932, CabinTheme.DARK.controlBarBackground);
        assertEquals(0xff35d46f, CabinTheme.DARK.accent);
        assertEquals(0xff29b85c, CabinTheme.DARK.accentPressed);
        assertEquals(0xff1b3225, CabinTheme.DARK.selectedRowBackground);
        assertEquals(0xff929ba8, CabinTheme.DARK.textSecondary);
        assertEquals(0xff626b79, CabinTheme.DARK.textMuted);
        assertEquals(0xff242830, CabinTheme.DARK.divider);
        assertEquals(0xff393f49, CabinTheme.DARK.progressTrack);
        assertEquals(0xffb3bcc8, CabinTheme.DARK.controlBarIcon);

        assertEquals(0xfff1f2f4, CabinTheme.LIGHT.background);
        assertEquals(0xffffffff, CabinTheme.LIGHT.playerBackground);
        assertEquals(0xff191e25, CabinTheme.LIGHT.controlBarBackground);
        assertEquals(0xff16a34a, CabinTheme.LIGHT.accent);
        assertEquals(0xffdcefe2, CabinTheme.LIGHT.selectedRowBackground);
        assertNotEquals(CabinTheme.DARK.textPrimary, CabinTheme.LIGHT.textPrimary);
    }

    @Test
    public void followSystemAndManualModesResolveCorrectTheme() {
        assertEquals(CabinTheme.DARK, CabinTheme.resolve(CabinTheme.Mode.FOLLOW_SYSTEM, true));
        assertEquals(CabinTheme.LIGHT, CabinTheme.resolve(CabinTheme.Mode.FOLLOW_SYSTEM, false));
        assertEquals(CabinTheme.DARK, CabinTheme.resolve(CabinTheme.Mode.DARK, false));
        assertEquals(CabinTheme.LIGHT, CabinTheme.resolve(CabinTheme.Mode.LIGHT, true));
    }
}
