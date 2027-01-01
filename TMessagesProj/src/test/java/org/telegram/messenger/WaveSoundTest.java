package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Random;

/** Tempo and energy of made up sound, where the answer is known. */
public class WaveSoundTest {

    private static final int RATE = 44_100;
    private static final double LENGTH = 120;

    /* made up sound: one channel */

    private static float[] silence(double seconds, int rate) {
        return new float[(int) (seconds * rate)];
    }

    /** Adds a hit at every beat: a low drum and a short noise. */
    private static void drums(float[] sound, int rate, double tempo, double volume, double noise) {
        // the same noise at any rate of the file
        final float[] hiss = new float[16_000];
        final Random random = new Random(1);
        for (int i = 0; i < hiss.length; i++) {
            hiss[i] = random.nextFloat() * 2 - 1;
        }
        for (double at = 0.1; at < sound.length / (double) rate; at += 60 / tempo) {
            final int from = (int) (at * rate);
            for (int i = 0; i < rate / 8 && from + i < sound.length; i++) {
                final double time = i / (double) rate, fade = Math.exp(-time * 30);
                sound[from + i] += volume * fade * (Math.sin(2 * Math.PI * 70 * time) * (1 - noise) + hiss[(int) ((at + time) * hiss.length) % hiss.length] * noise);
            }
        }
    }

    private static void tone(float[] sound, int rate, double frequency, double volume) {
        for (int i = 0; i < sound.length; i++) {
            sound[i] += volume * Math.sin(2 * Math.PI * frequency * i / rate);
        }
    }

    private static float[] beat(double tempo, int rate) {
        final float[] sound = silence(LENGTH, rate);
        tone(sound, rate, 220, 0.05);
        drums(sound, rate, tempo, 0.5, 0.4);
        return sound;
    }

    /** As from a file: every part is found at once. */
    private static WaveSound.Result measure(float[] sound, int rate) {
        final double duration = sound.length / (double) rate;
        final WaveSound result = new WaveSound(duration);
        for (int part = 0; part < WaveSound.PARTS; part++) {
            final int from = (int) (WaveSound.start(part, duration) * rate), count = (int) (WaveSound.length(duration) * rate);
            result.add(part, Arrays.copyOfRange(sound, from, from + count), count, rate);
        }
        return result.finish();
    }

    /** As from the player: small blocks of two channels from the beginning. */
    private static WaveSound.Result listen(float[] sound, int rate) {
        final double duration = sound.length / (double) rate;
        final WaveSound measured = new WaveSound(duration);
        final WaveSound.Result[] result = new WaveSound.Result[1];
        final WaveSound.Cutter cutter = new WaveSound.Cutter(duration, (part, mono, sampleRate, last) -> {
            measured.add(part, mono, mono.length, sampleRate);
            if (last) {
                result[0] = measured.finish();
            }
        });
        final float[] block = new float[512];
        for (int from = 0; from < sound.length; from += 256) {
            final int count = Math.min(256, sound.length - from);
            for (int i = 0; i < count; i++) {
                block[i * 2] = block[i * 2 + 1] = sound[from + i];
            }
            cutter.add(block, count, 2, rate);
        }
        return result[0];
    }

    /* tempo */

    @Test
    public void tempoOfDrums() {
        for (int tempo : new int[]{70, 85, 100, 120, 128, 140, 160}) {
            final WaveSound.Result result = measure(beat(tempo, RATE), RATE);
            assertEquals(tempo, result.tempo, 1);
            assertTrue("confidence " + result.confidence, result.confidence > 0.5);
        }
    }

    /** Twice as slow is the same rhythm: the tempo may be told so, but never as something else, and the energy does not ask for it. */
    @Test
    public void fastTempoMayBeHalved() {
        final float tempo = measure(beat(190, RATE), RATE).tempo;
        assertTrue("tempo " + tempo, Math.abs(tempo - 190) < 2 || Math.abs(tempo - 95) < 1);
    }

    @Test
    public void noRhythm() {
        final Random random = new Random(2);
        final float[] noise = silence(LENGTH, RATE), tone = silence(LENGTH, RATE), rain = silence(LENGTH, RATE);
        for (int i = 0; i < noise.length; i++) {
            noise[i] = (float) (random.nextGaussian() * 0.1);
        }
        tone(tone, RATE, 220, 0.3);
        // hits at any moment
        for (int hit = 0; hit < LENGTH * 2; hit++) {
            final int from = random.nextInt(rain.length - RATE);
            for (int i = 0; i < RATE / 10; i++) {
                rain[from + i] += random.nextGaussian() * 0.2 * Math.exp(-i * 30. / RATE);
            }
        }
        for (float[] sound : new float[][]{noise, tone, rain}) {
            final WaveSound.Result result = measure(sound, RATE);
            assertEquals("confidence " + result.confidence, 0, result.tempo, 0);
            assertTrue(result.energy >= 0 && result.energy <= 1);
        }
    }

    /** Every part has a rhythm of its own. */
    @Test
    public void partsThatDoNotAgreeHaveNoTempo() {
        final float[] sound = silence(LENGTH, RATE);
        final double[] tempos = {71, 103, 149};
        for (int part = 0; part < 3; part++) {
            final float[] beat = beat(tempos[part], RATE);
            System.arraycopy(beat, 0, sound, part * sound.length / 3, sound.length / 3);
        }
        final WaveSound.Result result = measure(sound, RATE);
        assertEquals("confidence " + result.confidence, 0, result.tempo, 0);
    }

    /* silence */

    @Test
    public void silenceIsNotMeasured() {
        assertNull(measure(silence(LENGTH, RATE), RATE));
        final float[] hiss = silence(LENGTH, RATE);
        tone(hiss, RATE, 1000, 1e-4);
        assertNull(measure(hiss, RATE));
    }

    @Test
    public void shortTracks() {
        assertFalse(WaveSound.canMeasure(0));
        assertFalse(WaveSound.canMeasure(5));
        assertTrue(WaveSound.canMeasure(20));
        final float[] sound = silence(24, RATE);
        drums(sound, RATE, 120, 0.5, 0.4);
        assertEquals(120, measure(sound, RATE).tempo, 1);
        // the file is much shorter than its tags say
        final WaveSound cut = new WaveSound(200);
        cut.add(0, sound, sound.length, RATE);
        assertNull(cut.finish());
    }

    @Test
    public void partsAreInsideTheTrack() {
        for (double duration = 10; duration < 1000; duration += 0.7) {
            double end = 0;
            for (int part = 0; part < WaveSound.PARTS; part++) {
                final double start = WaveSound.start(part, duration);
                assertTrue(start >= end - 1e-6);
                end = start + WaveSound.length(duration);
            }
            assertTrue(end <= duration + 1e-6);
        }
    }

    /* energy */

    @Test
    public void loudnessIsNotEnergy() {
        final float[] loud = beat(120, RATE), quiet = loud.clone();
        for (int i = 0; i < quiet.length; i++) {
            quiet[i] *= 0.1f; // 20 dB
        }
        final WaveSound.Result a = measure(loud, RATE), b = measure(quiet, RATE);
        assertEquals(a.energy, b.energy, 0.001);
        assertEquals(a.tempo, b.tempo, 0);
    }

    @Test
    public void livelyTrackHasMoreEnergy() {
        final float[] calm = silence(LENGTH, RATE), soft = silence(LENGTH, RATE), hard = silence(LENGTH, RATE);
        tone(calm, RATE, 220, 0.4); // the loudest one
        for (float[] sound : new float[][]{soft, hard}) {
            tone(sound, RATE, 220, 0.1);
        }
        drums(soft, RATE, 70, 0.1, 0.05);
        drums(hard, RATE, 140, 0.3, 0.5);
        drums(hard, RATE, 280, 0.2, 0.9);
        final float a = measure(calm, RATE).energy, b = measure(soft, RATE).energy, c = measure(hard, RATE).energy;
        assertTrue(a + " " + b + " " + c, a + 0.05 < b && b + 0.1 < c);
    }

    @Test
    public void rateOfTheFileDoesNotMatter() {
        final WaveSound.Result usual = measure(beat(110, RATE), RATE);
        for (int rate : new int[]{22_050, 32_000, 48_000, 96_000}) {
            final WaveSound.Result other = measure(beat(110, rate), rate);
            assertEquals(110, other.tempo, 1);
            assertEquals("rate " + rate, usual.energy, other.energy, 0.06);
        }
    }

    @Test
    public void playedIsTheSameAsTheFile() {
        for (int rate : new int[]{RATE, 48_000}) {
            final float[] sound = beat(97, rate);
            final WaveSound.Result file = measure(sound, rate), played = listen(sound, rate);
            assertNotNull(played);
            assertEquals(file.tempo, played.tempo, 0.5);
            assertEquals(file.energy, played.energy, 0.005);
        }
    }

    /** On this computer, not on a phone, and without reading the file. */
    @Test
    public void timeOfOneTrack() {
        final float[] sound = beat(120, RATE);
        final double[] times = new double[7];
        for (int i = 0; i < times.length; i++) {
            final long start = System.nanoTime();
            measure(sound, RATE);
            times[i] = (System.nanoTime() - start) / 1e6;
        }
        final double first = times[0];
        Arrays.sort(times);
        System.out.printf("sound of one track on the computer: %.0f ms at first, then %.0f ms median, %.0f ms worst%n", first, times[times.length / 2], times[times.length - 1]);
        assertTrue(times[times.length / 2] < 5_000); // only against a wrong turn
    }
}
