package org.telegram.ui.Music;

import java.util.Arrays;

/**
 * Musigram: the colors of the page of the wave, in one of three looks.
 * <p>
 * The bright one was drawn for the coral of the app; with another accent every color turns to its hue and keeps its
 * luminance, so the white signs over the sea are as easy to read with any theme. The pale one stands on the background of
 * the app, light or dark, with a hint of the accent in the water. Without the sea the page looks like the usual player.
 */
final class WaveColors {

    /** The saturation of the coral as in HSV: a dimmer accent makes the sea dimmer. */
    private static final float CORAL_SATURATION = saturation(MusicUi.CORAL);
    /** The deeper, the closer to this hue: coral goes there through crimson, blue through indigo. */
    private static final float DEEP_HUE = 270;

    /** How easy the texts have to be to read over the water of the pale wave. */
    private static final double WATER_CONTRAST = 6;
    /** How much of the accent the water of a mode has in the pale wave. */
    private static final float[] TINTS = {0.26f, 0.33f, 0.2f, 0.3f};

    /** What the colors were made of, see {@link #get}. */
    private final int[] source;
    /** One of {@link MusicUi#WAVE_BRIGHT}, {@link MusicUi#WAVE_PALE} and {@link MusicUi#WAVE_OFF}. */
    final int look;
    /** The page is dark: the signs of the system over it are light. */
    final boolean dark;
    /** The sky of the sea from the top to the bottom, which is also the color of the system bar. */
    final int top, bottom;
    /** Under the player and before the music, as the lines of {@link WaveView}. */
    final int[] lines, startLines;
    /** Of the modes in the order of their tabs. */
    final int[] water;
    /** The tint of the glass. */
    final int glass;
    /** The button of the player and other big things that are on, and the sign on them. */
    final int button, buttonPressed, play, onButton;
    /** Texts, secondary ones in the same color as the time of the track, the words that are not sung now. */
    final int text, pale, time, words;
    final int artist;
    /** The line of the track. */
    final int seek;
    /** The small signs under the player, and those of them that are on. */
    final int sign, active;
    /** A check on a small white circle, only for the bright look: the others have the usual colors. */
    final int onWhite;
    /** The tabs and the modes, which look the same: a chosen one, its spot, the others. */
    final int tabOn, tabSpot, tab;
    final int ripple;

    private static WaveColors current;

    /** For the theme and the look now. */
    static WaveColors get() {
        final int look = MusicUi.waveLook();
        final boolean dark = MusicUi.isDark(), off = look == MusicUi.WAVE_OFF;
        final int[] source = {
            look, dark ? 1 : 0, MusicUi.bright(), MusicUi.onBright(), MusicUi.accent(),
            off ? MusicUi.card() : MusicUi.background(),
            // white glass is not seen on a white card
            off && !dark ? MusicUi.background() : MusicUi.dock() | 0xFF000000,
            MusicUi.text(), MusicUi.gray(), MusicUi.ripple()
        };
        if (current == null || !Arrays.equals(current.source, source)) {
            current = look == MusicUi.WAVE_BRIGHT ? new WaveColors(source[2], source) : new WaveColors(source);
        }
        return current;
    }

    /**
     * The pale look and the one without the sea.
     *
     * @param source the look, 1 for a dark theme, the accent, a sign on it, the accent for texts, the background, the
     *               glass, texts, secondary texts, the ripple
     */
    WaveColors(int... source) {
        this.source = source;
        look = source[0];
        dark = source[1] == 1;
        final int accent = source[2], ground = source[5];
        text = tab = source[7];
        pale = time = words = sign = source[8];
        active = tabOn = source[4];
        tabSpot = alpha(tabOn, 0x17);
        ripple = source[9];
        button = seek = accent | 0xFF000000;
        buttonPressed = mix(button, 0xFFFFFFFF, 0.15f);
        play = onButton = source[3];
        onWhite = 0;
        bottom = ground;
        if (look == MusicUi.WAVE_OFF) {
            artist = source[4];
            top = ground;
            lines = new int[5];
            startLines = new int[5];
            water = new int[TINTS.length];
            glass = source[6];
            return;
        }
        artist = text;
        final int light = turn(0xFFE04A2E, accent), deep = turn(0xFFA82440, accent);
        final int far = dark ? 0xFFFFFF : light;
        top = calm(mix(ground, light, 0.07f), ground, text);
        lines = new int[]{alpha(far, 0x08), alpha(far, 0x08), alpha(light, 0x1C), alpha(deep, 0x1C), alpha(ground, 0)};
        startLines = new int[]{alpha(far, 0x08), alpha(far, 0x0A), 0, alpha(ground, 0x66), alpha(ground, 0x80)};
        water = new int[TINTS.length];
        for (int i = 0; i < water.length; i++) {
            water[i] = alpha(calm(mix(ground, i == 1 ? light : deep, TINTS[i]), ground, text), 0xDB);
        }
        glass = calm(mix(source[6], light, 0.05f), source[6], text);
    }

    /** The bright look. */
    private WaveColors(int accent, int[] source) {
        this.source = source;
        look = MusicUi.WAVE_BRIGHT;
        dark = true;
        top = turn(0xFFE04A2E, accent);
        bottom = turn(0xFFA82440, accent);
        lines = turn(new int[]{0x0DFFFFFF, 0x0DFFFFFF, 0x475A0A23, 0x525A0A23, 0x005A0A23}, accent);
        startLines = turn(new int[]{0x12FFFFFF, 0x14FFFFFF, 0, 0x4D320218, 0x57320218}, accent);
        water = turn(new int[]{0xD18A2038, 0xD1BA1E34, 0xDB581434, 0xD64A0A3A}, accent);
        glass = turn(0xFF5E1226, accent);
        button = 0xFFFFFFFF;
        buttonPressed = turn(0xFFFFE3DE, accent);
        play = turn(0xFFDB3520, accent);
        onButton = onWhite = turn(0xFFA3202F, accent);
        pale = turn(0xFFF3C9CF, accent);
        active = turn(0xFFFF9E8A, accent);
        text = artist = seek = sign = 0xFFFFFFFF;
        time = 0xCCFFFFFF;
        words = 0x99FFFFFF;
        tabOn = turn(MusicUi.CORAL, accent); // the accent, as on the other pages, but never too dark for the glass
        tabSpot = alpha(tabOn, 0x17);
        tab = pale;
        ripple = 0x26FFFFFF;
    }

    private static int[] turn(int[] colors, int accent) {
        for (int i = 0; i < colors.length; i++) {
            colors[i] = turn(colors[i], accent);
        }
        return colors;
    }

    /** A color of the coral wave for another accent, with the same alpha and luminance. */
    static int turn(int color, int accent) {
        final float max = max(color), min = min(color);
        if ((accent & 0xFFFFFF) == (MusicUi.CORAL & 0xFFFFFF) || max == min) {
            return color;
        }
        final float light = (max + min) / 2;
        float saturation = (max - min) / (1 - Math.abs(2 * light - 1));
        saturation *= Math.min(1, saturation(accent) / CORAL_SATURATION);

        final float coral = hue(MusicUi.CORAL), to = hue(accent);
        float hue = difference(coral, hue(color));
        if (difference(to, DEEP_HUE) > 0) {
            hue = -hue; // from the coral the way to the deep goes down
        }
        hue = (to + hue + 360) % 360;

        final double luminance = luminance(color);
        float from = 0, until = 1;
        for (int i = 0; i < 16; i++) {
            final float middle = (from + until) / 2;
            if (luminance(ofHsl(hue, saturation, middle)) < luminance) {
                from = middle;
            } else {
                until = middle;
            }
        }
        return color & 0xFF000000 | ofHsl(hue, saturation, until) & 0xFFFFFF;
    }

    private static int alpha(int color, int alpha) {
        return alpha << 24 | color & 0xFFFFFF;
    }

    private static int mix(int from, int to, float part) {
        int color = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) {
            color = color << 8 | Math.round(255 * (part(from, shift) * (1 - part) + part(to, shift) * part));
        }
        return color;
    }

    /** As much closer to the background as the text over it needs. */
    private static int calm(int color, int ground, int text) {
        int result = color;
        for (int i = 1; i <= 10 && contrast(result, text) < WATER_CONTRAST; i++) {
            result = mix(color, ground, i / 10f);
        }
        return result;
    }

    static double contrast(int one, int other) {
        final double a = luminance(one) + 0.05, b = luminance(other) + 0.05;
        return Math.max(a, b) / Math.min(a, b);
    }

    /* without the classes of Android, so that it can be tested */

    private static float part(int color, int shift) {
        return (color >> shift & 0xFF) / 255f;
    }

    private static float max(int color) {
        return Math.max(part(color, 16), Math.max(part(color, 8), part(color, 0)));
    }

    private static float min(int color) {
        return Math.min(part(color, 16), Math.min(part(color, 8), part(color, 0)));
    }

    private static float saturation(int color) {
        final float max = max(color);
        return max == 0 ? 0 : (max - min(color)) / max;
    }

    static float hue(int color) {
        final float r = part(color, 16), g = part(color, 8), b = part(color, 0), max = max(color), range = max - min(color);
        if (range == 0) {
            return 0;
        }
        final float hue = max == r ? (g - b) / range : max == g ? 2 + (b - r) / range : 4 + (r - g) / range;
        return (hue * 60 + 360) % 360;
    }

    /** The short way from one hue to another, from -180 to 180. */
    private static float difference(float from, float to) {
        return (to - from + 540) % 360 - 180;
    }

    static double luminance(int color) {
        return 0.2126 * linear(part(color, 16)) + 0.7152 * linear(part(color, 8)) + 0.0722 * linear(part(color, 0));
    }

    private static double linear(float value) {
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static int ofHsl(float hue, float saturation, float light) {
        final float reach = saturation * Math.min(light, 1 - light);
        int color = 0xFF;
        for (int start : new int[]{0, 8, 4}) {
            final float k = (start + hue / 30) % 12;
            color = color << 8 | Math.round(255 * (light - reach * Math.max(-1, Math.min(1, Math.min(k - 3, 9 - k)))));
        }
        return color;
    }
}
