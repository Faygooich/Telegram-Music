package org.telegram.messenger;

import java.util.Arrays;
import java.util.HashMap;

/**
 * Musigram: the energy of songs next to each other: what part of the measured songs of the user is calmer. So it does not
 * matter what the numbers of {@link WaveSound} mean by themselves. Knows nothing about Android.
 */
final class WaveEnergy {

    /** Nothing is known. */
    static final WaveEnergy NONE = new WaveEnergy(new HashMap<>(), new float[0], WaveWeights.CURRENT);

    private final HashMap<Object, Float> songs;
    private final float[] scale;

    /** @param songs measured energy by song @param own the same numbers, only of songs of the user */
    WaveEnergy(HashMap<Object, Float> songs, float[] own, WaveWeights weights) {
        this.songs = songs;
        scale = own.length < weights.energySongs ? new float[0] : own.clone();
        Arrays.sort(scale);
    }

    /** From 0 to 1; NaN when the song is not measured, or too few are. */
    double of(Object song) {
        final Float energy = scale.length == 0 ? null : songs.get(song);
        return energy == null ? Double.NaN : (countBelow(energy, false) + countBelow(energy, true)) / 2. / scale.length;
    }

    private int countBelow(float value, boolean orSame) {
        int from = 0, to = scale.length;
        while (from < to) {
            final int middle = (from + to) >>> 1;
            if (scale[middle] < value || orSame && scale[middle] == value) {
                from = middle + 1;
            } else {
                to = middle;
            }
        }
        return from;
    }

    /** What a song loses after the one before it; nothing when one of them is not measured. */
    static double penalty(double before, double energy, WaveWeights weights) {
        final double jump = Math.abs(energy - before);
        return jump > weights.energyFree ? weights.energyJump * Math.min(1, (jump - weights.energyFree) / (weights.energyFull - weights.energyFree)) : 0;
    }
}
