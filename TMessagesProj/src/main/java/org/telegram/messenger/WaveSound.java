package org.telegram.messenger;

import java.util.Arrays;

/**
 * Musigram: the tempo and the energy of a track, counted from its sound with plain formulas. Knows nothing about Android.
 * <p>
 * Three parts of the track are looked at, the same ones in a file and in a track that plays. Every 10 ms the sound is
 * split into bands, and what matters is how they change against the loudness of the track itself: the same record made
 * louder or quieter gives the same numbers. A change of the formulas is a new {@link #VERSION}: tracks are measured again.
 */
final class WaveSound {

    static final int VERSION = 1;

    static final int PARTS = 3;
    /** Seconds of a part, and where the middles of the parts are. A track too short for them is heard whole. */
    private static final double PART = 30;
    private static final double[] MIDDLES = {0.2, 0.5, 0.8};
    /** A shorter track is not measured, seconds. */
    private static final double SHORTEST = 10;

    /** Looks at the sound in a second. */
    private static final int STEPS = 100;
    private static final double WINDOW = 0.03;
    private static final int BANDS = 24;
    private static final double LOW = 40, HIGH = 10_000, BRIGHT = 2_000;
    /** Quieter than this on average is silence: -70 dB. */
    private static final double SILENCE = 1e-7;
    /** How much the quiet bands matter next to the loud ones. */
    private static final double QUIET_BANDS = 300;

    private static final double SLOWEST = 60, FASTEST = 200, TEMPO_STEP = 0.25, USUAL_TEMPO = 120;
    private static final int BEATS = 4;
    /** From 0 to 1, how much the sound repeats with the beat: less than this is no rhythm. */
    private static final double MIN_CONFIDENCE = 0.2;
    /** The sound hardly changes at all: whatever repeats there is not a beat. */
    private static final double MIN_CHANGE = 0.01;

    /** A hit is a change so much above the usual one, and as strong a one as 1 counts whole. */
    private static final double HIT = 0.2;
    /** Hits in a second that make a track lively. */
    private static final double LIVELY = 3;
    private static final double HITS_WEIGHT = 0.5, BRIGHT_WEIGHT = 0.25, DENSE_WEIGHT = 0.25;
    /** dB: part of the high sound in the whole that is none at all, and the one that is the most. */
    private static final double DARKEST = -30, BRIGHTEST = -5;
    /** dB between the usual and the loudest moments that make a track sparse. */
    private static final double SPARSE = 20;

    static final class Result {
        /** Beats in a minute, 0 when there is no rhythm. May be twice or half of what a person would count. */
        final float tempo;
        /** From 0 to 1. */
        final float confidence;
        /** From 0 to 1, says something only next to the energy of other tracks. */
        final float energy;

        Result(double tempo, double confidence, double energy) {
            this.tempo = (float) tempo;
            this.confidence = (float) confidence;
            this.energy = (float) energy;
        }
    }

    /* the parts */

    static boolean canMeasure(double duration) {
        return duration >= SHORTEST;
    }

    /** Seconds. */
    static double length(double duration) {
        return Math.min(PART, duration / PARTS);
    }

    static double start(int part, double duration) {
        return duration * (MIDDLES[1] - MIDDLES[0]) < PART ? part * duration / PARTS : MIDDLES[part] * duration - PART / 2;
    }

    interface Sink {
        /** @param sound one channel, belongs to the one who gets it @param last nothing more is to come */
        void onSound(int part, float[] sound, int sampleRate, boolean last);
    }

    /** Cuts the parts out of a track that plays from its beginning, without doing anything else with them. */
    static final class Cutter {
        private final Sink sink;
        private final double duration;
        private long frames;
        private int part, size;
        private float[] held;

        Cutter(double duration, Sink sink) {
            this.duration = duration;
            this.sink = sink;
        }

        /** @param sampleRate must not change */
        void add(float[] sound, int count, int channels, int sampleRate) {
            if (part == PARTS) {
                return;
            }
            long from = (long) (start(part, duration) * sampleRate), to = from + (long) (length(duration) * sampleRate);
            if (frames + count <= from) {
                frames += count;
                return;
            }
            for (int frame = 0; frame < count; frame++, frames++) {
                if (frames < from) {
                    continue;
                }
                if (held == null) {
                    held = new float[sampleRate / 2];
                }
                held[size++] = mix(sound, frame, channels);
                final boolean end = frames + 1 >= to;
                if (!end && size < held.length) {
                    continue;
                }
                sink.onSound(part, size == held.length ? held : Arrays.copyOf(held, size), sampleRate, end && part == PARTS - 1);
                held = null;
                size = 0;
                if (end) {
                    if (++part == PARTS) {
                        return;
                    }
                    from = (long) (start(part, duration) * sampleRate);
                    to = from + (long) (length(duration) * sampleRate);
                }
            }
        }
    }

    static float mix(float[] sound, int frame, int channels) {
        float sum = 0;
        for (int channel = 0; channel < channels; channel++) {
            sum += sound[frame * channels + channel];
        }
        return sum / channels;
    }

    /* the sound of a part as it comes */

    private static final class Part {
        final int sampleRate, size;
        final float[] window;
        final int[] edges = new int[BANDS + 1];
        final Fourier fourier;
        final double[] re, im;
        /** What is not looked at yet, from the sample {@link #heldFrom} on. */
        float[] held = new float[0];
        int heldCount;
        long heldFrom;
        /** Energy of the bands, step after step. */
        float[] bands = new float[BANDS * 1024];
        int steps;
        double squares;
        long samples;

        Part(int sampleRate) {
            this.sampleRate = sampleRate;
            int size = 256;
            while (size < sampleRate * WINDOW) {
                size *= 2;
            }
            this.size = size;
            window = new float[size];
            for (int i = 0; i < size; i++) {
                window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / size));
            }
            for (int i = 0; i <= BANDS; i++) {
                edges[i] = (int) Math.round(LOW * Math.pow(HIGH / LOW, i / (double) BANDS) * size / sampleRate);
            }
            fourier = new Fourier(size);
            re = new double[size];
            im = new double[size];
        }

        private long startOf(int step) {
            return (long) step * sampleRate / STEPS;
        }

        void add(float[] sound, int count) {
            if (heldCount + count > held.length) {
                held = Arrays.copyOf(held, Math.max(heldCount + count, held.length * 2));
            }
            System.arraycopy(sound, 0, held, heldCount, count);
            heldCount += count;
            samples += count;
            for (int i = 0; i < count; i++) {
                squares += sound[i] * sound[i];
            }
            // two steps are looked at together: one is the real part, and the other one the imaginary
            while (startOf(steps + 1) + size <= heldFrom + heldCount) {
                final int first = (int) (startOf(steps) - heldFrom), second = (int) (startOf(steps + 1) - heldFrom);
                for (int i = 0; i < size; i++) {
                    re[i] = held[first + i] * window[i];
                    im[i] = held[second + i] * window[i];
                }
                fourier.transform(re, im);
                if ((steps + 2) * BANDS > bands.length) {
                    bands = Arrays.copyOf(bands, bands.length * 2);
                }
                for (int band = 0; band < BANDS; band++) {
                    double one = 0, other = 0;
                    for (int i = Math.max(1, edges[band]); i < Math.min(size / 2, Math.max(edges[band] + 1, edges[band + 1])); i++) {
                        final double a = re[i] + re[size - i], b = im[i] - im[size - i], c = im[i] + im[size - i], d = re[size - i] - re[i];
                        one += a * a + b * b;
                        other += c * c + d * d;
                    }
                    bands[steps * BANDS + band] = (float) one;
                    bands[(steps + 1) * BANDS + band] = (float) other;
                }
                steps += 2;
            }
            final int done = (int) Math.min(heldCount, startOf(steps) - heldFrom);
            System.arraycopy(held, done, held, 0, heldCount - done);
            heldCount -= done;
            heldFrom += done;
        }
    }

    private final double duration;
    private final Part[] parts = new Part[PARTS];

    /** @param duration seconds */
    WaveSound(double duration) {
        this.duration = duration;
    }

    /** @param sound one channel */
    void add(int part, float[] sound, int count, int sampleRate) {
        if (parts[part] == null) {
            parts[part] = new Part(sampleRate);
        }
        parts[part].add(sound, count);
    }

    /** @return null when nothing is heard, or too little of the track has come */
    Result finish() {
        int heard = 0;
        double squares = 0, samples = 0;
        for (Part part : parts) {
            if (part != null && part.steps >= length(duration) * STEPS / 2) {
                parts[heard++] = part;
                squares += part.squares;
                samples += part.samples;
            }
        }
        if (heard < 2 || !(squares / samples >= SILENCE)) {
            return null;
        }
        double all = 0, bright = 0;
        int steps = 0;
        for (int i = 0; i < heard; i++) {
            for (int band = 0; band < BANDS; band++) {
                double sum = 0;
                for (int step = 0; step < parts[i].steps; step++) {
                    sum += parts[i].bands[step * BANDS + band];
                }
                all += sum;
                bright += LOW * Math.pow(HIGH / LOW, (band + 0.5) / BANDS) >= BRIGHT ? sum : 0;
            }
            steps += parts[i].steps;
        }
        if (!(all > 0)) {
            return null; // all of it is below or above what is looked at
        }

        final double[][] changes = new double[heard][];
        double hits = 0;
        for (int i = 0; i < heard; i++) {
            changes[i] = changes(parts[i], all / steps / BANDS);
            hits += hits(changes[i]);
        }
        final double lively = 1 - Math.exp(-hits * STEPS / steps / LIVELY);
        final double brightness = clamp((10 * Math.log10(Math.max(1e-10, bright / all)) - DARKEST) / (BRIGHTEST - DARKEST));
        final double energy = HITS_WEIGHT * lively + BRIGHT_WEIGHT * brightness + DENSE_WEIGHT * density(heard, steps);

        final double[] tempo = tempo(changes);
        return new Result(tempo[0], tempo[1], energy);
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    /** From 1, when the track is as loud all the time as in its loudest moments, down to 0. */
    private double density(int heard, int steps) {
        final double[] levels = new double[steps];
        int count = 0;
        for (int i = 0; i < heard; i++) {
            for (int step = 0; step < parts[i].steps; step++, count++) {
                for (int band = 0; band < BANDS; band++) {
                    levels[count] += parts[i].bands[step * BANDS + band];
                }
            }
        }
        Arrays.sort(levels);
        return clamp(1 + 10 * Math.log10(Math.max(1e-10, levels[steps / 2] / levels[steps * 95 / 100])) / SPARSE);
    }

    /** How much louder the bands get at every step, above what is usual around it. */
    private static double[] changes(Part part, double usual) {
        final double[] raw = new double[part.steps];
        final double[] level = new double[part.steps * BANDS];
        for (int i = 0; i < level.length; i++) {
            level[i] = Math.log(1 + QUIET_BANDS * part.bands[i] / usual);
        }
        for (int step = 2; step < raw.length; step++) {
            for (int band = 0; band < BANDS; band++) {
                raw[step] += Math.max(0, level[step * BANDS + band] - level[(step - 2) * BANDS + band]) / BANDS;
            }
        }
        final double[] sums = new double[raw.length + 1];
        for (int i = 0; i < raw.length; i++) {
            sums[i + 1] = sums[i] + raw[i];
        }
        final double[] result = new double[raw.length];
        for (int i = 0; i < raw.length; i++) {
            final int from = Math.max(0, i - STEPS / 2), to = Math.min(raw.length, i + STEPS / 2 + 1);
            result[i] = Math.max(0, raw[i] - (sums[to] - sums[from]) / (to - from));
        }
        return result;
    }

    /** All hits together, a weak one counts as a part of one. */
    private static double hits(double[] changes) {
        final int near = STEPS / 20;
        double result = 0;
        for (int i = 0; i < changes.length; i++) {
            boolean top = changes[i] >= HIT;
            for (int j = Math.max(0, i - near); top && j < Math.min(changes.length, i + near + 1); j++) {
                top = changes[j] < changes[i] || changes[j] == changes[i] && j >= i;
            }
            result += top ? Math.min(1, changes[i]) : 0;
        }
        return result;
    }

    /* tempo: after how long the changes come again, and after two, three and four times as long */

    /** @return the tempo and the confidence; the tempo is 0 when there is no rhythm or the parts do not agree */
    private static double[] tempo(double[][] changes) {
        final int longest = (int) Math.ceil(STEPS * 60 / SLOWEST * BEATS) + 2;
        final double[][] again = new double[changes.length][];
        final double[] sum = new double[longest];
        for (int part = 0; part < changes.length; part++) {
            again[part] = again(changes[part], longest);
            for (int i = 0; i < longest; i++) {
                sum[i] += again[part][i] / changes.length;
            }
        }
        double best = 0, most = 0;
        for (double tempo = SLOWEST; tempo <= FASTEST; tempo += TEMPO_STEP) {
            final double octaves = Math.log(tempo / USUAL_TEMPO) / Math.log(2);
            final double value = rhythm(sum, tempo) * Math.exp(-octaves * octaves / 2);
            if (value > most) {
                most = value;
                best = tempo;
            }
        }
        final double confidence = best == 0 ? 0 : clamp(rhythm(sum, best));
        int agree = 0;
        for (double[] part : again) {
            agree += best != 0 && rhythm(part, best) >= MIN_CONFIDENCE / 2 ? 1 : 0;
        }
        return new double[]{confidence >= MIN_CONFIDENCE && agree * 2 > again.length ? best : 0, confidence};
    }

    private static double rhythm(double[] again, double tempo) {
        double result = 0;
        for (int beat = 1; beat <= BEATS; beat++) {
            final double at = STEPS * 60 / tempo * beat;
            final int i = (int) at;
            result += (again[i] + (again[i + 1] - again[i]) * (at - i)) / BEATS;
        }
        return result;
    }

    /** How much the changes are like themselves so many steps later: 1 when they are the same, about 0 when they have nothing in common. */
    private static double[] again(double[] changes, int longest) {
        final double[] result = new double[longest];
        final double[] x = new double[changes.length];
        double mean = 0;
        for (int i = 0; i < x.length; i++) {
            // a hit that falls between two steps is still the same hit
            x[i] = (changes[Math.max(0, i - 1)] + 2 * changes[i] + changes[Math.min(x.length - 1, i + 1)]) / 4;
            mean += x[i] / x.length;
        }
        double power = 0;
        for (int i = 0; i < x.length; i++) {
            x[i] -= mean;
            power += x[i] * x[i] / x.length;
        }
        if (Math.sqrt(power) < MIN_CHANGE) {
            return result;
        }
        for (int lag = 0; lag < longest && lag < x.length / 2; lag++) {
            double sum = 0;
            for (int i = lag; i < x.length; i++) {
                sum += x[i] * x[i - lag];
            }
            result[lag] = sum / (x.length - lag) / power;
        }
        return result;
    }

    /** The fast Fourier transform for a size that is a power of two. */
    private static final class Fourier {
        private final int size;
        private final double[] cos, sin;
        private final int[] places;

        Fourier(int size) {
            this.size = size;
            cos = new double[size / 2];
            sin = new double[size / 2];
            for (int i = 0; i < size / 2; i++) {
                cos[i] = Math.cos(2 * Math.PI * i / size);
                sin[i] = -Math.sin(2 * Math.PI * i / size);
            }
            places = new int[size];
            final int shift = 32 - Integer.numberOfTrailingZeros(size);
            for (int i = 0; i < size; i++) {
                places[i] = Integer.reverse(i) >>> shift;
            }
        }

        void transform(double[] re, double[] im) {
            for (int i = 0; i < size; i++) {
                final int j = places[i];
                if (j > i) {
                    final double a = re[i], b = im[i];
                    re[i] = re[j];
                    im[i] = im[j];
                    re[j] = a;
                    im[j] = b;
                }
            }
            for (int half = 1; half < size; half *= 2) {
                final int step = size / half / 2;
                for (int from = 0; from < size; from += half * 2) {
                    for (int i = from, k = 0; i < from + half; i++, k += step) {
                        final int j = i + half;
                        final double a = re[j] * cos[k] - im[j] * sin[k], b = re[j] * sin[k] + im[j] * cos[k];
                        re[j] = re[i] - a;
                        im[j] = im[i] - b;
                        re[i] += a;
                        im[i] += b;
                    }
                }
            }
        }
    }
}
