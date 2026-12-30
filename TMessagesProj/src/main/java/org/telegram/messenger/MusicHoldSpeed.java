package org.telegram.messenger;

/** Musigram: how many times faster a track goes while "next" is held; "previous" slows it down as much. */
public final class MusicHoldSpeed {

    public static final float DEFAULT = 2f;
    private static final String KEY = "musigramHoldSpeed";

    private MusicHoldSpeed() {}

    public static float get() {
        return MessagesController.getGlobalMainSettings().getFloat(KEY, DEFAULT);
    }

    public static void set(float value) {
        MessagesController.getGlobalMainSettings().edit().putFloat(KEY, value).apply();
    }
}
