package org.telegram.ui.Music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WaveColorsTest {

    private static final int CORAL = 0xFFFF4A33;
    private static final int[] WAVE = {0xFFE04A2E, 0xFFA82440, 0x475A0A23, 0x4D320218, 0xD18A2038, 0xD1BA1E34, 0xDB581434, 0xD64A0A3A, 0xFF5E1226, 0xFFDB3520, 0xFFA3202F, 0xFFFFE3DE, 0xFFF3C9CF, 0xFFFF9E8A};
    private static final int[] ACCENTS = {0xFF3390EC, 0xFF2BA84A, 0xFFF5C400, 0xFF8E5BE8, 0xFFE0559B, 0xFF1FB5C0, 0xFF101840, 0xFFFFD0D8, 0xFF808080, 0xFF000000, 0xFFFFFFFF};

    @Test
    public void coralStaysAsItWasDrawn() {
        for (int color : WAVE) {
            assertEquals(color, WaveColors.turn(color, CORAL));
        }
    }

    @Test
    public void whiteIsAsReadableWithAnyAccent() {
        for (int accent : ACCENTS) {
            for (int color : WAVE) {
                final int turned = WaveColors.turn(color, accent);
                assertEquals(color >>> 24, turned >>> 24);
                final double before = 1.05 / (WaveColors.luminance(color) + 0.05), after = 1.05 / (WaveColors.luminance(turned) + 0.05);
                assertEquals(Integer.toHexString(accent) + " " + Integer.toHexString(color), before, after, before * 0.03);
            }
        }
    }

    @Test
    public void theSeaHasTheHueOfTheAccent() {
        for (int accent : new int[]{0xFF3390EC, 0xFF2BA84A, 0xFFF5C400, 0xFF8E5BE8, 0xFFE0559B, 0xFF1FB5C0}) {
            final float away = Math.abs(WaveColors.hue(WaveColors.turn(0xFFE04A2E, accent)) - WaveColors.hue(accent));
            assertTrue(Integer.toHexString(accent) + " is " + away + " away", Math.min(away, 360 - away) < 6);
        }
    }

    @Test
    public void grayAccentMakesAGraySea() {
        final int color = WaveColors.turn(0xFFE04A2E, 0xFF808080);
        assertEquals(color >> 16 & 0xFF, color >> 8 & 0xFF);
        assertEquals(color >> 8 & 0xFF, color & 0xFF);
    }

    /** Background, glass and text of a theme. */
    private static final int[][] THEMES = {{0xFF000000, 0xFF262629, 0xFFFFFFFF}, {0xFF17212B, 0xFF232E3A, 0xFFF5F5F5}, {0xFFF1F1F3, 0xFFFFFFFF, 0xFF1A1D21}, {0xFFD8E4F0, 0xFFFFFFFF, 0xFF222222}};

    private static WaveColors colors(int look, int accent, int[] theme) {
        return new WaveColors(look, WaveColors.luminance(theme[0]) < 0.35 ? 1 : 0, accent, 0xFFFFFFFF, accent, theme[0], theme[1], theme[2], 0xFF808080, 0x1F000000);
    }

    @Test
    public void textIsReadableOnThePaleWave() {
        for (int accent : ACCENTS) {
            for (int[] theme : THEMES) {
                final WaveColors colors = colors(1, accent, theme);
                for (int color : new int[]{colors.top, colors.bottom, colors.glass, colors.water[0], colors.water[1], colors.water[2], colors.water[3]}) {
                    final double contrast = WaveColors.contrast(color, theme[2]);
                    assertTrue(Integer.toHexString(accent) + " on " + Integer.toHexString(theme[0]) + ": " + contrast, contrast >= 6);
                }
            }
        }
    }

    @Test
    public void paleWaveIsAsLightAsTheTheme() {
        for (int accent : ACCENTS) {
            for (int[] theme : THEMES) {
                final WaveColors colors = colors(1, accent, theme);
                assertEquals(theme[0], colors.bottom);
                final boolean light = WaveColors.luminance(theme[0]) > 0.35;
                assertEquals(light, !colors.dark);
                for (int water : colors.water) {
                    assertEquals(Integer.toHexString(water), light, WaveColors.luminance(water) > 0.3);
                }
            }
        }
    }

    @Test
    public void withoutTheWaveThereIsNoWater() {
        final WaveColors colors = colors(2, 0xFF3390EC, THEMES[2]);
        assertEquals(colors.bottom, colors.top);
        for (int[] lines : new int[][]{colors.lines, colors.startLines, colors.water}) {
            for (int line : lines) {
                assertEquals(0, line >>> 24);
            }
        }
    }

    @Test
    public void whiteLinesStayWhite() {
        assertEquals(0x0DFFFFFF, WaveColors.turn(0x0DFFFFFF, 0xFF3390EC));
    }
}
