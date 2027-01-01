package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.Arrays;

/** Musigram: how the music sounds: the equalizer and the even loudness. Read by {@link MusicSoundProcessor} while it plays. */
public final class MusicSound {

    /** Hz. The first and the last band move everything below and above them. */
    public static final int[] BANDS = {60, 150, 350, 800, 1800, 4000, 8500, 14000};
    /** The most a band is raised or lowered, dB. */
    public static final float MAX_GAIN = 12f;

    public static final int[] PRESET_NAMES = {
        R.string.MusigramEqFlat, R.string.MusigramEqBass, R.string.MusigramEqVocal, R.string.MusigramEqRock,
        R.string.MusigramEqElectronic, R.string.MusigramEqAcoustic, R.string.MusigramEqTreble
    };
    private static final float[][] PRESETS = {
        {0, 0, 0, 0, 0, 0, 0, 0},
        {6, 4.5f, 2, 0, 0, 0, 0, 0},
        {-3, -2, 0, 2, 4, 3, 1, 0},
        {4, 2.5f, -1, -2, 0, 2, 3.5f, 4},
        {5, 3.5f, 0, -1.5f, 0, 1, 3, 4},
        {2, 2, 1, 0, 1, 2, 2.5f, 2},
        {0, 0, 0, 0, 1, 3, 5, 6}
    };

    private static final String KEY_EQUALIZER = "musigramEqualizer", KEY_GAINS = "musigramEqualizerGains", KEY_EVEN = "musigramEvenVolume", KEY_SILENCE = "musigramSkipSilence";

    private static boolean loaded;
    private static volatile boolean equalizer, evenVolume, skipSilence;
    /** Never changed in place: the thread of the player reads it. */
    private static volatile float[] gains = new float[BANDS.length];

    private MusicSound() {}

    private static synchronized void load() {
        if (loaded) {
            return;
        }
        final SharedPreferences prefs = MessagesController.getGlobalMainSettings();
        equalizer = prefs.getBoolean(KEY_EQUALIZER, false);
        evenVolume = prefs.getBoolean(KEY_EVEN, true);
        skipSilence = prefs.getBoolean(KEY_SILENCE, true);
        final String[] saved = prefs.getString(KEY_GAINS, "").split(",");
        if (saved.length == BANDS.length) {
            final float[] values = new float[BANDS.length];
            try {
                for (int i = 0; i < values.length; i++) {
                    values[i] = clampGain(Float.parseFloat(saved[i]));
                }
                gains = values;
            } catch (NumberFormatException e) {
                FileLog.e(e);
            }
        }
        loaded = true;
    }

    private static float clampGain(float gain) {
        return Math.max(-MAX_GAIN, Math.min(MAX_GAIN, gain));
    }

    public static boolean isEqualizerOn() {
        load();
        return equalizer;
    }

    public static void setEqualizerOn(boolean on) {
        load();
        equalizer = on;
        MessagesController.getGlobalMainSettings().edit().putBoolean(KEY_EQUALIZER, on).apply();
    }

    public static boolean isEvenVolumeOn() {
        load();
        return evenVolume;
    }

    public static void setEvenVolumeOn(boolean on) {
        load();
        evenVolume = on;
        MessagesController.getGlobalMainSettings().edit().putBoolean(KEY_EVEN, on).apply();
    }

    /** Silence at the ends of the tracks is left out. */
    public static boolean isSkipSilenceOn() {
        load();
        return skipSilence;
    }

    public static void setSkipSilenceOn(boolean on) {
        load();
        skipSilence = on;
        MessagesController.getGlobalMainSettings().edit().putBoolean(KEY_SILENCE, on).apply();
    }

    /** dB for every band. Not to be changed. */
    public static float[] getGains() {
        load();
        return gains;
    }

    /** Heard at once, kept only after {@link #saveGains()}: a finger moves a band many times a second. */
    public static void setGain(int band, float gain) {
        load();
        final float[] values = gains.clone();
        values[band] = clampGain(gain);
        gains = values;
    }

    public static void saveGains() {
        final StringBuilder text = new StringBuilder();
        for (float gain : getGains()) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(gain);
        }
        MessagesController.getGlobalMainSettings().edit().putString(KEY_GAINS, text.toString()).apply();
    }

    public static void setPreset(int preset) {
        load();
        gains = PRESETS[preset].clone();
        saveGains();
    }

    /** -1 when the bands were set by hand. */
    public static int getPreset() {
        final float[] values = getGains();
        for (int i = 0; i < PRESETS.length; i++) {
            if (Arrays.equals(PRESETS[i], values)) {
                return i;
            }
        }
        return -1;
    }

    /* what is known about the loudness of the tracks */

    private static SharedPreferences loudnessPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("musigram_loudness", Context.MODE_PRIVATE);
    }

    /** null when there is nothing to remember the track by. */
    static String loudnessKey(MessageObject track) {
        if (track.getDocument() != null && track.getDocument().id != 0) {
            return Long.toString(track.getDocument().id);
        }
        return track.messageOwner == null || TextUtils.isEmpty(track.messageOwner.attachPath) ? null : track.messageOwner.attachPath;
    }

    /** {LUFS, how many seconds were listened to}, or null. */
    static float[] getLoudness(String key) {
        final String saved = key == null ? null : loudnessPrefs().getString(key, null);
        final int space = saved == null ? -1 : saved.indexOf(' ');
        if (space < 0) {
            return null;
        }
        try {
            return new float[]{Float.parseFloat(saved.substring(0, space)), Float.parseFloat(saved.substring(space + 1))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static void putLoudness(String key, float loudness, float seconds) {
        if (key != null) {
            loudnessPrefs().edit().putString(key, loudness + " " + seconds).apply();
        }
    }

    /* and about the silence at their ends: see {@link MusicSilence} */

    private static SharedPreferences silencePrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("musigram_silence", Context.MODE_PRIVATE);
    }

    /** At the start and at the end, milliseconds; {@link MusicSilence#UNKNOWN} for what was not measured. */
    static int[] getSilence(String key) {
        final String saved = key == null ? null : silencePrefs().getString(key, null);
        final int space = saved == null ? -1 : saved.indexOf(' ');
        if (space > 0) {
            try {
                return new int[]{Integer.parseInt(saved.substring(0, space)), Integer.parseInt(saved.substring(space + 1))};
            } catch (NumberFormatException e) {
                FileLog.e(e);
            }
        }
        return new int[]{MusicSilence.UNKNOWN, MusicSilence.UNKNOWN};
    }

    static void putSilence(String key, int start, int end) {
        if (key != null) {
            silencePrefs().edit().putString(key, start + " " + end).apply();
        }
    }

    /** Milliseconds to leave out at the start and at the end of the track. */
    static long[] getTrims(MessageObject track) {
        final int[] silence = getSilence(loudnessKey(track));
        return MusicSilence.trims(silence[0], silence[1], (long) (track.getDuration() * 1000));
    }
}
