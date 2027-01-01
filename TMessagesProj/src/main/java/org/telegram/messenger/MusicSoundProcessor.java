package org.telegram.messenger;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Musigram: the even loudness and the equalizer of one track, inside its player. The settings are read all the time, so
 * a change is heard without starting the track again.
 * <p>
 * The loudness is measured while the track plays, the way ITU-R BS.1770 does it (LUFS), and is remembered: the first
 * time a track starts as an average loud song and slowly gets to its place, later it starts with the right volume.
 * A limiter goes last, so that nothing that was raised gets distorted. It looks 5 ms ahead.
 */
@OptIn(markerClass = UnstableApi.class)
public final class MusicSoundProcessor extends BaseAudioProcessor {

    /** LUFS every track is brought to. */
    private static final float TARGET = -14f;
    private static final float MAX_CUT = -15f, MAX_BOOST = 9f;
    /** What a track nobody listened to yet is thought to be, and how many seconds of listening this guess is worth. */
    private static final float GUESS = -11f, GUESS_SECONDS = 12f;
    /** This much of a track is enough to know how loud it is. */
    private static final float ENOUGH = 0.7f;
    private static final float MIN_SECONDS = 5f;

    /** Frames handled with the same settings. */
    private static final int BLOCK = 256;
    private static final float CEILING = 0.97f;
    /** dB per second: how fast the volume follows the measurement, and the switch in the settings. */
    private static final float SLOW = 1.5f, FAST = 40f;

    private final String key;
    private final float duration;

    /** From the times it was listened to before. */
    private float knownLoudness, knownSeconds;

    private int sampleRate, channels;
    private boolean floats;
    private float[] block = new float[0];

    MusicSoundProcessor(MessageObject track) {
        key = MusicSound.loudnessKey(track);
        duration = (float) Math.max(0, track.getDuration());
        final float[] saved = MusicSound.getLoudness(key);
        if (saved != null) {
            knownLoudness = saved[0];
            knownSeconds = saved[1];
        }
        knownSilence = MusicSound.getSilence(key);
        cutter = MusicMeasure.listenTo(track);
    }

    /** Takes the sound for its energy to be found out, as it is in the file; null when that is not needed. */
    private WaveSound.Cutter cutter;

    /* silence at the ends */

    /** At the start and at the end, from the times before. */
    private final int[] knownSilence;
    /** Null when there is nothing to find out. */
    private volatile MusicSilence silence;
    private volatile boolean moved;

    /** The player goes to another place of the track, or does not begin with its beginning. */
    void onMoved() {
        moved = true;
        final MusicSilence current = silence;
        if (current != null) {
            current.onMoved();
        }
    }

    private void listenForSilence(int frames) {
        final MusicSilence current = silence;
        if (current == null) {
            return;
        }
        boolean quiet = true;
        for (int i = 0, samples = frames * channels; i < samples && quiet; i++) {
            quiet = Math.abs(block[i]) < MusicSilence.QUIET;
        }
        current.add(frames, quiet);
    }

    private void saveSilence() {
        final MusicSilence current = silence;
        silence = null;
        if (current == null || current.start() == MusicSilence.UNKNOWN && current.end() == MusicSilence.UNKNOWN) {
            return;
        }
        if (knownSilence[0] == MusicSilence.UNKNOWN) {
            knownSilence[0] = current.start();
        }
        if (knownSilence[1] == MusicSilence.UNKNOWN) {
            knownSilence[1] = current.end();
        }
        MusicSound.putSilence(key, knownSilence[0], knownSilence[1]);
    }

    @NonNull
    @Override
    protected AudioFormat onConfigure(@NonNull AudioFormat format) {
        final boolean supported = format.encoding == C.ENCODING_PCM_16BIT || format.encoding == C.ENCODING_PCM_FLOAT;
        return supported ? format : AudioFormat.NOT_SET; // plays as it is
    }

    @Override
    protected void onFlush() {
        ending = draining = false;
        if (!isActive()) {
            return;
        }
        if (inputAudioFormat.sampleRate != sampleRate || inputAudioFormat.channelCount != channels) {
            if (sampleRate != 0) {
                cutter = null;
            }
            sampleRate = inputAudioFormat.sampleRate;
            channels = inputAudioFormat.channelCount;
            block = new float[BLOCK * channels];
            createMeter();
            createEqualizer();
            createLimiter();
            volume = targetVolume();
            volumeFactor = toFactor(volume);
            evenVolume = MusicSound.isEvenVolumeOn();
            silence = knownSilence[0] == MusicSilence.UNKNOWN || knownSilence[1] == MusicSilence.UNKNOWN ? new MusicSilence(sampleRate, !moved) : null;
        }
        floats = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT;
        resetMeter();
        for (double[] state : equalizerState) {
            Arrays.fill(state, 0);
        }
        resetLimiter();
    }

    @Override
    protected void onReset() {
        saveLoudness();
        saveSilence();
        cutter = null;
        ending = draining = false;
        sampleRate = channels = 0;
    }

    @Override
    public void queueInput(@NonNull ByteBuffer input) {
        final int bytesPerSample = floats ? 4 : 2;
        int frames = input.remaining() / (bytesPerSample * channels);
        if (frames == 0) {
            return;
        }
        final ByteBuffer output = replaceOutputBuffer(input.remaining());
        while (frames > 0) {
            final int count = Math.min(BLOCK, frames);
            final int samples = count * channels;
            for (int i = 0; i < samples; i++) {
                block[i] = floats ? input.getFloat() : input.getShort() / 32768f;
            }
            listenForSilence(count);
            if (moved) {
                cutter = null; // it is not known where in the track this is
            } else if (cutter != null) {
                cutter.add(block, count, channels, sampleRate);
            }
            handleBlock(count);
            limit(count, output);
            frames -= count;
        }
        input.position(input.limit());
        output.flip();
    }

    private void handleBlock(int frames) {
        final boolean even = MusicSound.isEvenVolumeOn();
        if (even && !isKnown()) {
            measure(frames);
        }
        if (even != evenVolume) {
            evenVolume = even;
            hurry = true;
        }
        equalize(frames);
        changeVolume(frames);
        limiting = even || equalizerActive || volume != 0;
    }

    /* the end: what the limiter still holds has to be heard too */

    private boolean ending, draining;

    /** The end is told again and again until the last processor is done: only the first time counts, or the tail never ends. */
    @Override
    protected void onQueueEndOfStream() {
        if (!ending) {
            ending = true;
            draining = isActive();
            final MusicSilence current = silence;
            if (current != null) {
                current.onEnd();
            }
        }
    }

    @NonNull
    @Override
    public ByteBuffer getOutput() {
        if (draining && !hasPendingOutput()) {
            draining = false;
            int frames = lookahead - 1;
            final ByteBuffer output = replaceOutputBuffer(frames * channels * (floats ? 4 : 2));
            while (frames > 0) {
                final int count = Math.min(BLOCK, frames);
                Arrays.fill(block, 0, count * channels, 0);
                limit(count, output);
                frames -= count;
            }
            output.flip();
        }
        return super.getOutput();
    }

    @Override
    public boolean isEnded() {
        return super.isEnded() && !draining;
    }

    /* volume */

    private float volume, volumeFactor = 1f;
    private boolean evenVolume, hurry;

    private static float toFactor(float decibels) {
        return (float) Math.pow(10, decibels / 20);
    }

    private float targetVolume() {
        return MusicSound.isEvenVolumeOn() ? Math.max(MAX_CUT, Math.min(MAX_BOOST, TARGET - loudness())) : 0;
    }

    private void changeVolume(int frames) {
        final float target = targetVolume();
        final float from = volumeFactor;
        if (volume != target) {
            final float step = (hurry ? FAST : SLOW) * frames / sampleRate;
            volume = Math.abs(target - volume) <= step ? target : volume + Math.signum(target - volume) * step;
            volumeFactor = toFactor(volume);
        } else {
            hurry = false;
        }
        if (from == 1f && volumeFactor == 1f) {
            return;
        }
        final float change = (volumeFactor - from) / frames;
        for (int frame = 0, i = 0; frame < frames; frame++) {
            final float factor = from + change * (frame + 1);
            for (int channel = 0; channel < channels; channel++) {
                block[i++] *= factor;
            }
        }
    }

    /* loudness */

    private static final int LEVELS = 160;
    private static final float LOWEST = -70f, LEVEL_STEP = 0.5f;
    private static final float PART_SECONDS = 0.4f;

    /** Every 0.4 seconds of the track by their loudness, from {@link #LOWEST} up: how many and the sum of their energy. */
    private final int[] levelCount = new int[LEVELS];
    private final double[] levelEnergy = new double[LEVELS];
    private double measuredEnergy;
    private int measuredParts;

    private final double[] shelf = new double[5], pass = new double[5];
    private double[] shelfState = new double[0], passState = new double[0];
    private double partEnergy;
    private int partFrames;

    /** The two filters of BS.1770: how the head and the ear change the sound. */
    private void createMeter() {
        double k = Math.tan(Math.PI * 1681.974450955533 / sampleRate), q = 0.7071752369554196;
        final double high = Math.pow(10, 3.999843853973347 / 20), middle = Math.pow(high, 0.4996667741545416);
        double a0 = 1 + k / q + k * k;
        shelf[0] = (high + middle * k / q + k * k) / a0;
        shelf[1] = 2 * (k * k - high) / a0;
        shelf[2] = (high - middle * k / q + k * k) / a0;
        shelf[3] = 2 * (k * k - 1) / a0;
        shelf[4] = (1 - k / q + k * k) / a0;

        k = Math.tan(Math.PI * 38.13547087602444 / sampleRate);
        q = 0.5003270373238773;
        a0 = 1 + k / q + k * k;
        pass[0] = 1;
        pass[1] = -2;
        pass[2] = 1;
        pass[3] = 2 * (k * k - 1) / a0;
        pass[4] = (1 - k / q + k * k) / a0;

        shelfState = new double[channels * 2];
        passState = new double[channels * 2];
    }

    private void resetMeter() {
        Arrays.fill(shelfState, 0);
        Arrays.fill(passState, 0);
        partEnergy = 0;
        partFrames = 0;
    }

    private static double filter(double[] filter, double[] state, int channel, double in) {
        final int s = channel * 2;
        final double out = filter[0] * in + state[s];
        state[s] = filter[1] * in - filter[3] * out + state[s + 1];
        state[s + 1] = filter[2] * in - filter[4] * out;
        return out;
    }

    private void measure(int frames) {
        for (int i = 0, samples = frames * channels; i < samples; ) {
            for (int channel = 0; channel < channels; channel++) {
                final double value = filter(pass, passState, channel, filter(shelf, shelfState, channel, block[i++]));
                partEnergy += value * value;
            }
        }
        partFrames += frames;
        if (partFrames < PART_SECONDS * sampleRate) {
            return;
        }
        // one channel is heard by both ears
        final double energy = partEnergy / partFrames * (channels == 1 ? 2 : 1);
        partEnergy = 0;
        partFrames = 0;
        final int level = (int) Math.floor((toLoudness(energy) - LOWEST) / LEVEL_STEP);
        if (level < 0) {
            return; // silence
        }
        levelCount[Math.min(level, LEVELS - 1)]++;
        levelEnergy[Math.min(level, LEVELS - 1)] += energy;
        sumLevels();
    }

    /** Quiet places, 10 dB under the average, do not count: a long intro does not make a song quiet. */
    private void sumLevels() {
        double energy = 0;
        int count = 0;
        for (int i = 0; i < LEVELS; i++) {
            energy += levelEnergy[i];
            count += levelCount[i];
        }
        final int from = Math.max(0, (int) Math.floor((toLoudness(energy / count) - 10 - LOWEST) / LEVEL_STEP));
        energy = 0;
        count = 0;
        for (int i = from; i < LEVELS; i++) {
            energy += levelEnergy[i];
            count += levelCount[i];
        }
        measuredEnergy = count == 0 ? 0 : energy / count;
        measuredParts = count;
    }

    private static double toLoudness(double energy) {
        return energy <= 0 ? -200 : -0.691 + 10 * Math.log10(energy);
    }

    private static double toEnergy(double loudness) {
        return Math.pow(10, (loudness + 0.691) / 10);
    }

    private boolean isKnown() {
        return knownSeconds >= ENOUGH * (duration > 0 ? duration : 180);
    }

    /** What was known before together with what is heard now, and with the guess until enough is known. */
    private float loudness() {
        return isKnown() ? knownLoudness : average(GUESS_SECONDS);
    }

    private float average(float guessSeconds) {
        final double seconds = measuredParts * PART_SECONDS;
        final double energy = toEnergy(GUESS) * guessSeconds + toEnergy(knownLoudness) * knownSeconds + measuredEnergy * seconds;
        return (float) toLoudness(energy / (guessSeconds + knownSeconds + seconds));
    }

    private void saveLoudness() {
        final float seconds = measuredParts * PART_SECONDS;
        if (seconds < MIN_SECONDS) {
            return;
        }
        knownLoudness = average(0);
        knownSeconds += seconds;
        Arrays.fill(levelCount, 0);
        Arrays.fill(levelEnergy, 0);
        measuredEnergy = 0;
        measuredParts = 0;
        MusicSound.putLoudness(key, knownLoudness, knownSeconds);
    }

    /* equalizer */

    private static final int BANDS = MusicSound.BANDS.length;
    private static final double BAND_Q = 1.1;

    private final float[] bandGain = new float[BANDS];
    private final double[][] equalizer = new double[BANDS][5];
    private double[][] equalizerState = new double[0][];
    private float headroom;
    private boolean equalizerActive;

    private void createEqualizer() {
        equalizerState = new double[BANDS][channels * 2];
        final float[] gains = MusicSound.getGains();
        for (int band = 0; band < BANDS; band++) {
            bandGain[band] = MusicSound.isEqualizerOn() ? gains[band] : 0;
            createBand(band);
        }
        headroom = targetHeadroom();
    }

    /** Part of the raise is taken off the whole sound, the rest is left to the limiter. */
    private float targetHeadroom() {
        float most = 0;
        for (float gain : bandGain) {
            most = Math.max(most, gain);
        }
        return -most / 2;
    }

    /** The well known filters of Robert Bristow-Johnson: shelves at the ends, bells between them. */
    private void createBand(int band) {
        final double[] f = equalizer[band];
        final double w = 2 * Math.PI * Math.min(MusicSound.BANDS[band], sampleRate * 0.45) / sampleRate;
        final double cos = Math.cos(w), a = Math.pow(10, bandGain[band] / 40);
        final double a0;
        if (band > 0 && band < BANDS - 1) {
            final double alpha = Math.sin(w) / (2 * BAND_Q);
            a0 = 1 + alpha / a;
            f[0] = 1 + alpha * a;
            f[1] = -2 * cos;
            f[2] = 1 - alpha * a;
            f[3] = -2 * cos;
            f[4] = 1 - alpha / a;
        } else {
            final double root = 2 * Math.sqrt(a) * Math.sin(w) * Math.sqrt(0.5);
            final double side = band == 0 ? 1 : -1; // the high shelf is the low one mirrored
            a0 = (a + 1) + side * (a - 1) * cos + root;
            f[0] = a * ((a + 1) - side * (a - 1) * cos + root);
            f[1] = side * 2 * a * ((a - 1) - side * (a + 1) * cos);
            f[2] = a * ((a + 1) - side * (a - 1) * cos - root);
            f[3] = side * -2 * ((a - 1) + side * (a + 1) * cos);
            f[4] = (a + 1) + side * (a - 1) * cos - root;
        }
        for (int i = 0; i < f.length; i++) {
            f[i] /= a0;
        }
    }

    private void equalize(int frames) {
        final boolean on = MusicSound.isEqualizerOn();
        final float[] gains = MusicSound.getGains();
        equalizerActive = false;
        for (int band = 0; band < BANDS; band++) {
            final float target = on ? gains[band] : 0;
            if (bandGain[band] != target) {
                // not at once, a jump clicks
                final float left = target - bandGain[band];
                bandGain[band] = Math.abs(left) < 0.05f ? target : bandGain[band] + left * 0.15f;
                createBand(band);
            }
            if (bandGain[band] == 0) {
                Arrays.fill(equalizerState[band], 0);
                continue;
            }
            equalizerActive = true;
            final double[] filter = equalizer[band], state = equalizerState[band];
            for (int i = 0, samples = frames * channels; i < samples; ) {
                for (int channel = 0; channel < channels; channel++, i++) {
                    block[i] = (float) filter(filter, state, channel, block[i]);
                }
            }
        }
        final float from = headroom;
        headroom = targetHeadroom();
        if (from == 0 && headroom == 0) {
            return;
        }
        final float factor = toFactor(from), change = (toFactor(headroom) - factor) / frames;
        for (int frame = 0, i = 0; frame < frames; frame++) {
            for (int channel = 0; channel < channels; channel++) {
                block[i++] *= factor + change * (frame + 1);
            }
        }
    }

    /* limiter */

    private boolean limiting;
    private int lookahead;
    /** The last frames, waiting until the limiter is ready for them. */
    private float[] delay = new float[0];
    /** How much every one of them has to be turned down, and the least of it for a window that ends there. */
    private float[] least = new float[0];
    /** Frames that may still be the least of the window, the least one first: their numbers and values. */
    private long[] queueFrame = new long[0];
    private float[] queueValue = new float[0];
    private int queueStart, queueSize;
    private double leastSum;
    private float released, releaseStep;
    private long limitedFrames;

    private void createLimiter() {
        lookahead = Math.max(2, sampleRate / 200);
        delay = new float[lookahead * channels];
        least = new float[lookahead];
        queueFrame = new long[lookahead + 1];
        queueValue = new float[lookahead + 1];
        releaseStep = (float) (1 - Math.exp(-1 / (0.15 * sampleRate)));
    }

    private void resetLimiter() {
        Arrays.fill(delay, 0);
        Arrays.fill(least, 1f);
        leastSum = lookahead;
        queueStart = queueSize = 0;
        released = 1f;
        limitedFrames = 0;
    }

    /** Puts the block in and what is ready out: the same sound, {@link #lookahead} - 1 frames later. */
    private void limit(int frames, ByteBuffer output) {
        final int capacity = queueFrame.length;
        for (int frame = 0; frame < frames; frame++) {
            final int place = (int) (limitedFrames % lookahead);
            float peak = 0;
            for (int channel = 0; channel < channels; channel++) {
                final float value = block[frame * channels + channel];
                delay[place * channels + channel] = value;
                peak = Math.max(peak, Math.abs(value));
            }
            // down at once, back slowly
            final float needed = limiting && peak > CEILING ? CEILING / peak : 1f;
            released = needed < released ? needed : released + (needed - released) * releaseStep;
            if (released > 0.99999f) {
                released = Math.min(needed, 1f);
            }

            while (queueSize > 0 && queueValue[(queueStart + queueSize - 1) % capacity] >= released) {
                queueSize--;
            }
            final int end = (queueStart + queueSize++) % capacity;
            queueFrame[end] = limitedFrames;
            queueValue[end] = released;
            if (queueFrame[queueStart] <= limitedFrames - lookahead) {
                queueStart = (queueStart + 1) % capacity;
                queueSize--;
            }
            final float now = queueValue[queueStart];
            leastSum += now - least[place];
            least[place] = now;

            if (++limitedFrames < lookahead) {
                continue;
            }
            // the average of the window is smooth and never more than what the oldest frame needs
            final float factor = (float) (leastSum / lookahead);
            final int oldest = (int) (limitedFrames % lookahead) * channels;
            for (int channel = 0; channel < channels; channel++) {
                final float value = delay[oldest + channel] * factor;
                if (floats) {
                    output.putFloat(value);
                } else {
                    output.putShort((short) Math.max(-32768, Math.min(32767, Math.round(value * 32768f))));
                }
            }
        }
    }
}
