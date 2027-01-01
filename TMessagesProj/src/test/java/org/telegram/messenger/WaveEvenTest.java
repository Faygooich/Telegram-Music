package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;

/** What version 5 of the formula has added to version 4: the energy does not jump from track to track. */
public class WaveEvenTest {

    private static final long HOUR = 3600_000L, DAY = 24 * HOUR, LENGTH = 200_000;
    private static final long NOW = 20_000 * DAY + 20 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT, BEFORE = WaveWeights.PREVIOUS;
    private static final int[] MODES = {WaveModel.MODE_USUAL, WaveModel.MODE_FAVORITE, WaveModel.MODE_FORGOTTEN, WaveModel.MODE_UNKNOWN};

    private final ArrayList<WaveModel.Song> songs = new ArrayList<>();
    private final ArrayList<WaveModel.Event> events = new ArrayList<>();
    private final WaveModel.Excluded excluded = new WaveModel.Excluded();
    private final HashMap<Object, Float> energy = new HashMap<>();

    /* the scale */

    @Test
    public void energyIsThePlaceAmongOwnSongs() {
        final float[] own = new float[100];
        for (int i = 0; i < own.length; i++) {
            own[own.length - 1 - i] = i / 1000f;
            energy.put(i, i / 1000f);
        }
        energy.put("foreign", 0.9f);
        final WaveEnergy energies = new WaveEnergy(energy, own, WEIGHTS);
        assertEquals(0.005, energies.of(0), 1e-9);
        assertEquals(0.505, energies.of(50), 1e-9);
        assertEquals(1, energies.of("foreign"), 1e-9);
        assertTrue(Double.isNaN(energies.of("unknown")));
        // all are the same: nobody is calmer than the others
        final float[] same = new float[60];
        assertEquals(0.5, new WaveEnergy(new HashMap<>(Collections.singletonMap("a", 0f)), same, WEIGHTS).of("a"), 1e-9);
    }

    @Test
    public void fewMeasuredSongsSayNothing() {
        energy.put("a", 0.5f);
        assertTrue(Double.isNaN(new WaveEnergy(energy, new float[WEIGHTS.energySongs - 1], WEIGHTS).of("a")));
        assertFalse(Double.isNaN(new WaveEnergy(energy, new float[WEIGHTS.energySongs], WEIGHTS).of("a")));
    }

    @Test
    public void onlyLargeJumpsCost() {
        assertEquals(0, WaveEnergy.penalty(0.5, 0.69, WEIGHTS), 0);
        assertEquals(0.15, WaveEnergy.penalty(0.1, 0.45, WEIGHTS), 1e-9);
        assertEquals(0.15, WaveEnergy.penalty(0.45, 0.1, WEIGHTS), 1e-9);
        assertEquals(0.3, WaveEnergy.penalty(0, 0.5, WEIGHTS), 1e-9);
        assertEquals(0.3, WaveEnergy.penalty(0, 1, WEIGHTS), 1e-9);
        assertEquals(0, WaveEnergy.penalty(Double.NaN, 1, WEIGHTS), 0);
        assertEquals(0, WaveEnergy.penalty(0, Double.NaN, WEIGHTS), 0);
    }

    /* the order */

    @Test
    public void orderIsEvenerThanBefore() {
        for (int mode : MODES) {
            double[] even = new double[2], was = new double[2];
            for (int seed = 0; seed < 20; seed++) {
                fill(new Random(seed), 1500, 150, 1);
                add(even, jumps(pick(WEIGHTS, mode, seed, 50)));
                add(was, jumps(pick(BEFORE, mode, seed, 50)));
            }
            System.out.printf("mode %d: a difference of %.2f and %.0f%% of jumps with formula 5, %.2f and %.0f%% with formula 4%n", mode, even[0] / 20, even[1] * 5, was[0] / 20, was[1] * 5);
            assertTrue(even[0] < was[0] * 0.75);
            assertTrue(even[1] < was[1] * 0.5);
        }
    }

    /** Groups and artists stand above the energy. */
    @Test
    public void bansAndSharesHold() {
        int picks = 0;
        for (int seed = 0; seed < 40; seed++) {
            final Random random = new Random(seed);
            fill(random, 500 + random.nextInt(300), 60, 0.7);
            for (int i = 0; i < 20; i++) {
                excluded.songs.add("s" + random.nextInt(songs.size()));
            }
            excluded.artists.add("a" + random.nextInt(60));
            excluded.places.add(1L + random.nextInt(10));
            final int mode = MODES[seed % 4];
            final HashSet<Object> played = new HashSet<>();
            for (WaveModel.Event event : events) {
                if (NOW - event.time < 12 * HOUR || event.isEarlySkip(WEIGHTS) && NOW - event.time < 7 * DAY) {
                    played.add(event.song);
                }
            }
            final int[][] groups = new int[2][5];
            for (WaveWeights weights : new WaveWeights[]{WEIGHTS, BEFORE}) {
                final WaveModel model = model(weights, null, 0);
                final List<String> artists = new ArrayList<>(model.lastArtists());
                Collections.reverse(artists);
                final HashSet<Object> again = new HashSet<>(played);
                for (WaveModel.Song song : pick(weights, mode, seed, 40)) {
                    assertFalse(excluded.songs.contains(song.key) || excluded.artists.contains(song.artist) || excluded.places.contains(song.places[0]));
                    assertTrue("again, seed " + seed, again.add(song.key));
                    assertFalse("near, seed " + seed, artists.subList(artists.size() - 5, artists.size()).contains(song.artist));
                    artists.add(song.artist);
                    groups[weights == WEIGHTS ? 0 : 1][model.group(model.indexOf(song.key))]++;
                    picks++;
                }
            }
            assertEquals(Arrays.toString(groups[1]), Arrays.toString(groups[0]));
        }
        assertEquals(40 * 2 * 40, picks);
    }

    /**
     * Nearly as many of them as without the energy, whatever part of the library they are. A few less, because a good
     * measured song that did not fit stays among the best ones for the next time.
     */
    @Test
    public void notMeasuredAreNotWorse() {
        for (double measured : new double[]{0.2, 0.5, 0.8}) {
            int even = 0, was = 0, all = 0;
            for (int seed = 0; seed < 200; seed++) {
                fill(new Random(seed), 600, 100, measured);
                for (WaveModel.Song song : pick(WEIGHTS, WaveModel.MODE_USUAL, seed, 30)) {
                    even += energy.containsKey(song.key) ? 0 : 1;
                    all++;
                }
                for (WaveModel.Song song : pick(BEFORE, WaveModel.MODE_USUAL, seed, 30)) {
                    was += energy.containsKey(song.key) ? 0 : 1;
                }
            }
            System.out.printf("measured %.0f%%: not measured ones are %.1f%% of the wave, %.1f%% without the energy%n", measured * 100, even * 100. / all, was * 100. / all);
            assertEquals(was / (double) all, even / (double) all, 0.05);
        }
    }

    @Test
    public void nothingMeasuredChangesNothing() {
        fill(new Random(1), 500, 60, 0);
        for (int mode : MODES) {
            assertEquals(keys(pick(BEFORE, mode, 7, 30)), keys(pick(WEIGHTS, mode, 7, 30)));
        }
    }

    /** Only so much of the score is given for the energy. */
    @Test
    public void muchBetterSongGoesFirst() {
        final WaveModel model = two(0.9f);
        assertEquals("loved", pickAfter(model, "calm", 200, "loved"));
    }

    private WaveModel two(float ofLoved) {
        for (int i = 0; i < 60; i++) {
            energy.put("other" + i, i / 60f);
        }
        song("calm", "x", 0.1f);
        song("loved", "a", ofLoved);
        song("so-so", "b", 0.1f);
        for (int day = 12; day <= 18; day++) { // long enough ago not to be tired of them
            events.add(play("loved", "a", day * DAY, LENGTH));
            events.add(play("so-so", "b", day * DAY + HOUR, LENGTH / 4));
        }
        for (int i = 0; i < 5; i++) {
            events.add(play("gone" + i, "c" + i, 11 * DAY + i * HOUR, LENGTH)); // the two artists are far enough
        }
        return model(WEIGHTS, null, 0);
    }

    /** What comes after the song most often. */
    private String pickAfter(WaveModel model, String after, int times, String expected) {
        int found = 0;
        for (int i = 0; i < times; i++) {
            final WavePicker picker = new WavePicker(model, WaveModel.MODE_FAVORITE, new Random(i), energies());
            picker.skip("calm");
            picker.after(after);
            found += picker.next(1).get(0).key.equals(expected) ? 1 : 0;
        }
        return found * 2 > times ? expected : "other";
    }

    /* what the next track comes after */

    /** Tracks the user has put to the queue stay, and the wave goes on from the last of them. */
    @Test
    public void goesOnFromTheLastKeptTrack() {
        assertTrue(meanAfter(0.05f, null, false) < 0.4);
        assertTrue(meanAfter(0.95f, null, false) > 0.6);
        assertTrue(meanAfter(0.05f, 0.95f, false) > 0.6);
        // after a shake, and after a track that is not measured, anything may come
        assertEquals(0.5, meanAfter(0.05f, null, true), 0.1);
        assertEquals(0.5, meanAfter(0.05f, Float.NaN, false), 0.1);
    }

    /** The mean energy of what comes after a track that plays and maybe one that is kept in the queue. */
    private double meanAfter(float playing, Float kept, boolean shaken) {
        double sum = 0;
        for (int seed = 0; seed < 100; seed++) {
            fill(new Random(seed), 300, 50, 1);
            energy.put("playing", playing);
            if (kept != null && !kept.isNaN()) {
                energy.put("kept", kept);
            }
            final WaveEnergy energies = energies();
            final WavePicker picker = new WavePicker(model(WEIGHTS, null, 0), WaveModel.MODE_USUAL, new Random(seed), energies);
            picker.after("playing");
            if (kept != null) {
                picker.keep("kept");
            }
            if (shaken) {
                picker.afterNothing();
            }
            sum += energies.of(picker.next(1).get(0).key);
        }
        return sum / 100;
    }

    /** The wave from an artist keeps its share, and is even too. */
    @Test
    public void seedKeepsItsShare() {
        final double[] even = new double[2], was = new double[2];
        for (int seed = 0; seed < 20; seed++) {
            fill(new Random(seed), 1500, 50, 1);
            final WaveModel.Seed from = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a3", 0, 0, NOW);
            for (WaveWeights weights : new WaveWeights[]{WEIGHTS, BEFORE}) {
                final List<WaveModel.Song> chosen = new WavePicker(model(weights, from, 0), WaveModel.MODE_USUAL, new Random(seed), energies()).next(30);
                int own = 0;
                for (WaveModel.Song song : chosen) {
                    own += song.artist.equals("a3") ? 1 : 0;
                }
                assertEquals(10, own);
                add(weights == WEIGHTS ? even : was, jumps(chosen));
            }
        }
        assertTrue(even[0] + " " + was[0], even[0] < was[0] * 0.9);
    }

    /** There are only a few files on the phone: they play even when the energy jumps. */
    @Test
    public void fewSongsStillPlay() {
        fill(new Random(5), 500, 60, 1);
        for (int i = 12; i < 500; i++) {
            excluded.songs.add("s" + i);
        }
        events.clear();
        assertEquals(12, pick(WEIGHTS, WaveModel.MODE_USUAL, 1, 30).size());
    }

    /** On this computer, not on a phone. */
    @Test
    public void tenThousandMeasuredSongs() {
        final Random random = new Random(8);
        for (int i = 0; i < 11_500; i++) {
            final boolean own = i < 10_000;
            songs.add(new WaveModel.Song("s" + i, "a" + random.nextInt(own ? 2_500 : 4_000), new long[]{own ? 1 + random.nextInt(60) : 100 + i % 30}, new int[]{i}, i,
                !own, false, !own && i % 30 >= 20, NOW - random.nextInt(1000) * DAY, random.nextInt(3) != 0 ? 0 : 1L << random.nextInt(WaveGenres.COUNT)));
            energy.put("s" + i, random.nextFloat());
        }
        for (int i = 0; i < 10_000; i++) {
            final WaveModel.Song song = songs.get(random.nextInt(songs.size()));
            events.add(WaveModel.Event.play(song.key, song.artist, song.places[0], 0, NOW - (10_000 - i) * 50 * 60_000L, random.nextInt((int) LENGTH), LENGTH, MusicJournal.END_SKIPPED, false, i % 5));
        }
        final WaveModel.Library[] libraries = {new WaveModel.Library(songs, new HashSet<>(), WEIGHTS), new WaveModel.Library(songs, new HashSet<>(), BEFORE)};
        for (int mode : new int[]{WaveModel.MODE_USUAL, WaveModel.MODE_UNKNOWN}) {
            final double[][] times = new double[2][25];
            for (int i = 0; i < 50; i++) {
                final WaveWeights weights = i % 2 == 0 ? WEIGHTS : BEFORE;
                final long start = System.nanoTime();
                final WaveModel model = new WaveModel(libraries[i % 2], events, excluded, NOW + i, TimeZone.getTimeZone("UTC"), weights);
                final WavePicker picker = new WavePicker(model, mode, new Random(i), energies());
                picker.after("s1");
                assertEquals(9, picker.next(9).size());
                times[i % 2][i / 2] = (System.nanoTime() - start) / 1e6;
            }
            Arrays.sort(times[0]);
            Arrays.sort(times[1]);
            System.out.printf("mode %d, 10 000 songs and 1 500 foreign, all measured, on the computer: formula 5 %.1f ms median, %.1f ms worst; formula 4 %.1f ms median%n", mode, times[0][12], times[0][24], times[1][12]);
            assertTrue(times[0][12] < 1000); // only against a wrong turn: the goal is measured on the phone
        }
    }

    /* made up music */

    /** @param measured what part of the songs is */
    private void fill(Random random, int count, int artists, double measured) {
        songs.clear();
        events.clear();
        energy.clear();
        excluded.songs.clear();
        excluded.artists.clear();
        excluded.places.clear();
        for (int i = 0; i < count; i++) {
            songs.add(new WaveModel.Song("s" + i, "a" + i % artists, new long[]{1 + i % artists % 10}, new int[]{i * 100}, NOW - random.nextInt(500) * DAY));
            if (random.nextDouble() < measured) {
                energy.put("s" + i, random.nextFloat());
            }
        }
        for (int i = 0; i < count; i++) {
            final WaveModel.Song song = songs.get(random.nextInt(count / 2));
            final boolean liked = random.nextInt(3) > 0;
            events.add(play((String) song.key, song.artist, HOUR * 13 + (long) (random.nextDouble() * 90 * DAY), liked ? LENGTH : random.nextInt((int) LENGTH / 2)));
        }
    }

    private void song(String key, String artist, float energy) {
        songs.add(new WaveModel.Song(key, artist, new long[]{1}, new int[]{songs.size() * 1000}, 0));
        this.energy.put(key, energy);
    }

    private static WaveModel.Event play(String song, String artist, long ago, long listened) {
        return WaveModel.Event.play(song, artist, 1, 1_000_000, NOW - ago, listened, LENGTH, listened == LENGTH ? MusicJournal.END_FINISHED : MusicJournal.END_SKIPPED, false, 0);
    }

    private WaveEnergy energies() {
        final float[] own = new float[energy.size()];
        int i = 0;
        for (float value : energy.values()) {
            own[i++] = value;
        }
        return new WaveEnergy(energy, own, WEIGHTS);
    }

    private WaveModel model(WaveWeights weights, WaveModel.Seed seed, long shaken) {
        return new WaveModel(new WaveModel.Library(songs, new HashSet<>(), weights), events, excluded, seed, shaken, NOW, TimeZone.getTimeZone("UTC"), weights);
    }

    private ArrayList<WaveModel.Song> pick(WaveWeights weights, int mode, int seed, int count) {
        return new WavePicker(model(weights, null, 0), mode, new Random(seed), energies()).next(count);
    }

    private static List<Object> keys(List<WaveModel.Song> songs) {
        final ArrayList<Object> result = new ArrayList<>();
        for (WaveModel.Song song : songs) {
            result.add(song.key);
        }
        return result;
    }

    /** The mean difference of two measured neighbours, and what part of the differences are jumps. */
    private double[] jumps(List<WaveModel.Song> chosen) {
        final WaveEnergy energies = energies();
        final double[] result = new double[2];
        int count = 0;
        for (int i = 1; i < chosen.size(); i++) {
            final double jump = Math.abs(energies.of(chosen.get(i).key) - energies.of(chosen.get(i - 1).key));
            if (!Double.isNaN(jump)) {
                result[0] += jump;
                result[1] += jump > WEIGHTS.energySharp ? 1 : 0;
                count++;
            }
        }
        result[0] /= count;
        result[1] /= count;
        return result;
    }

    private static void add(double[] to, double[] what) {
        for (int i = 0; i < to.length; i++) {
            to[i] += what[i];
        }
    }
}
