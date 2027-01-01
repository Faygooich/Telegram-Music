package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;

public class WavePickerTest {

    private static final long HOUR = 3600_000L, DAY = 24 * HOUR, LENGTH = 200_000;
    private static final long NOW = 20_000 * DAY + 20 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT;

    private final ArrayList<WaveModel.Song> songs = new ArrayList<>();
    private final ArrayList<WaveModel.Event> events = new ArrayList<>();
    private final WaveModel.Excluded excluded = new WaveModel.Excluded();

    /** A thousand of picks from libraries that are never the same: nothing forbidden among them. */
    @Test
    public void bansHold() {
        int picks = 0;
        for (int seed = 0; picks < 1000; seed++) {
            final Random random = new Random(seed);
            clear();
            fill(random, 300 + random.nextInt(300), 40, 10, 400, 40);
            for (int i = 0; i < 20; i++) {
                excluded.songs.add("s" + random.nextInt(songs.size()));
            }
            excluded.artists.add("a" + random.nextInt(40));
            excluded.places.add(1L + random.nextInt(10));
            final HashSet<Object> played = new HashSet<>();
            for (WaveModel.Event event : events) {
                if (NOW - event.time < 12 * HOUR || event.isEarlySkip(WEIGHTS) && NOW - event.time < 7 * DAY) {
                    played.add(event.song);
                }
            }
            final WaveModel model = model();
            final List<String> artists = new ArrayList<>(model.lastArtists());
            Collections.reverse(artists);
            final WavePicker picker = new WavePicker(model, 1 + seed % 4, random);
            final ArrayList<WaveModel.Song> chosen = new ArrayList<>();
            chosen.add(picker.first());
            chosen.addAll(picker.next(49));
            assertEquals("seed " + seed, 50, chosen.size());
            for (WaveModel.Song song : chosen) {
                assertFalse(excluded.songs.contains(song.key));
                assertFalse(excluded.artists.contains(song.artist));
                assertFalse(song.places.length == 1 && excluded.places.contains(song.places[0]));
                assertTrue("again, seed " + seed, played.add(song.key));
                assertFalse("near, seed " + seed, artists.subList(artists.size() - 5, artists.size()).contains(song.artist));
                artists.add(song.artist);
                picks++;
            }
        }
    }

    @Test
    public void sameSeedSameTracks() {
        fill(new Random(1), 300, 40, 10, 300, 60);
        assertEquals(new WavePicker(model(), 1, new Random(5)).next(20), new WavePicker(model(), 1, new Random(5)).next(20));
    }

    /** An hour of the wave, every track by a count of its own, as the app does it. */
    @Test
    public void goesOnWithoutRepeats() {
        fill(new Random(3), 500, 60, 10, 300, 60);
        final HashSet<Object> played = new HashSet<>();
        final int[] groups = new int[3];
        for (int i = 0; i < 60; i++) {
            final long now = NOW + i * LENGTH;
            final WaveModel model = model(now);
            final WaveModel.Song song = new WavePicker(model, WaveModel.MODE_USUAL, new Random(i)).next(9).get(0);
            assertTrue(played.add(song.key));
            groups[model.group(model.indexOf(song.key))]++;
            final boolean skipped = i % 3 == 0;
            events.add(WaveModel.Event.play(song.key, song.artist, song.places[0], song.posts[0], now, skipped ? 5_000 : LENGTH, LENGTH,
                skipped ? MusicJournal.END_SKIPPED : MusicJournal.END_FINISHED, false, WaveModel.MODE_USUAL));
        }
        assertTrue("forgotten " + groups[1], groups[1] >= 13 && groups[1] <= 17);
        assertTrue("new " + groups[2], groups[2] >= 5 && groups[2] <= 21);
    }

    @Test
    public void sharesOfModes() {
        fill(new Random(4), 2000, 200, 10, 600, 90);
        assertGroups(WaveModel.MODE_FAVORITE, 16, 4, 0);
        assertGroups(WaveModel.MODE_FORGOTTEN, 2, 18, 0);
        assertGroups(WaveModel.MODE_UNKNOWN, 0, 0, 20);
    }

    private void assertGroups(int mode, int... expected) {
        final WaveModel model = model();
        final int[] groups = new int[3];
        for (WaveModel.Song song : new WavePicker(model, mode, new Random(1)).next(20)) {
            groups[model.group(model.indexOf(song.key))]++;
        }
        org.junit.Assert.assertArrayEquals("mode " + mode, expected, groups);
    }

    @Test
    public void youngJournalHasNothingForgotten() {
        fill(new Random(4), 300, 40, 10, 100, 10);
        assertEquals(0, WavePicker.shares(model(), WaveModel.MODE_FORGOTTEN)[WaveModel.FORGOTTEN], 0);
        assertEquals(1, WavePicker.shares(model(), WaveModel.MODE_FORGOTTEN)[WaveModel.FAMILIAR], 0);
    }

    @Test
    public void forgottenTakesPlaceOfFamiliar() {
        for (int i = 0; i < 40; i++) {
            song("old" + i, "a" + i, 1);
            song("new" + i, "b" + i, 1);
            play("old" + i, "a" + i, 30 * DAY + i * HOUR, LENGTH, MusicJournal.END_FINISHED);
        }
        final WaveModel model = model();
        int fresh = 0;
        for (WaveModel.Song song : new WavePicker(model, WaveModel.MODE_USUAL, new Random(1)).next(20)) {
            fresh += model.group(model.indexOf(song.key)) == WaveModel.NEW ? 1 : 0;
        }
        assertEquals(Math.round(20 * model.newShare()), fresh, 1);
    }

    @Test
    public void startsWithTheSurest() {
        fill(new Random(6), 300, 40, 10, 300, 15);
        final WaveModel model = model();
        final int first = model.indexOf(new WavePicker(model, WaveModel.MODE_USUAL, new Random(1)).first().key);
        assertEquals(WaveModel.FAMILIAR, model.group(first));
        final List<String> last = model.lastArtists();
        for (int song = 0; song < songs.size(); song++) {
            if (model.group(song) == WaveModel.FAMILIAR && !model.isBanned(song) && !last.contains(songs.get(song).artist)) {
                assertTrue(model.taste(song) <= model.taste(first) + 1e-9);
            }
        }
        final int unknown = model.indexOf(new WavePicker(model, WaveModel.MODE_UNKNOWN, new Random(1)).first().key);
        assertEquals(WaveModel.NEW, model.group(unknown));
    }

    @Test
    public void keptTrackIsNotTakenAgain() {
        for (int i = 0; i < 10; i++) {
            song("s" + i, "a" + i, 1);
        }
        final WavePicker picker = new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1));
        picker.keep("s3");
        final ArrayList<WaveModel.Song> next = picker.next(20);
        assertEquals(9, next.size());
        assertFalse(next.contains(songs.get(3)));
    }

    /* edges */

    @Test
    public void emptyLibrary() {
        assertNull(new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1)).first());
        assertTrue(new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1)).next(9).isEmpty());
    }

    @Test
    public void emptyJournalPlaysFreshPosts() {
        for (int i = 0; i < 100; i++) {
            songs.add(new WaveModel.Song("s" + i, "a" + i, new long[]{1 + i % 7}, new int[]{i}, i));
        }
        for (int mode = WaveModel.MODE_USUAL; mode <= WaveModel.MODE_UNKNOWN; mode++) {
            final WavePicker picker = new WavePicker(model(), mode, new Random(1));
            assertEquals("s99", picker.first().key);
            for (WaveModel.Song song : picker.next(9)) {
                assertTrue(song.date >= 80);
            }
        }
    }

    @Test
    public void emptyJournalStartsWithLikes() {
        for (int i = 0; i < 100; i++) {
            song("s" + i, "a" + i, 1);
        }
        events.add(new WaveModel.Event(WaveModel.LIKE, "s42", "a42", 1, 0));
        assertEquals("s42", new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1)).first().key);
    }

    @Test
    public void oneSong() {
        song("s", "a", 1);
        final WavePicker picker = new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1));
        assertNotNull(picker.first());
        assertTrue(picker.next(9).isEmpty());
    }

    @Test
    public void oneArtist() {
        for (int i = 0; i < 30; i++) {
            song("s" + i, "a", 1);
        }
        play("s0", "a", HOUR, LENGTH, MusicJournal.END_FINISHED);
        final WavePicker picker = new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1));
        assertNotNull(picker.first());
        assertEquals(28, new HashSet<>(picker.next(40)).size());
    }

    @Test
    public void unknownArtistsAreNotOneArtist() {
        for (int i = 0; i < 10; i++) {
            song("s" + i, null, 1);
        }
        play("s0", null, HOUR, LENGTH, MusicJournal.END_FINISHED);
        assertEquals(9, new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1)).next(9).size());
    }

    @Test
    public void everythingDisliked() {
        for (int i = 0; i < 50; i++) {
            song("s" + i, "a" + i % 5, 1);
            excluded.songs.add("s" + i);
            events.add(new WaveModel.Event(WaveModel.DISLIKE, "s" + i, "a" + i % 5, 1, NOW - i * HOUR));
        }
        for (int mode = WaveModel.MODE_USUAL; mode <= WaveModel.MODE_UNKNOWN; mode++) {
            assertNull(new WavePicker(model(), mode, new Random(1)).first());
            assertTrue(new WavePicker(model(), mode, new Random(1)).next(9).isEmpty());
        }
    }

    @Test
    public void copyInAnotherChannelMayPlay() {
        song("both", "a", 1, 2);
        song("only", "b", 1);
        excluded.places.add(1L);
        final ArrayList<WaveModel.Song> next = new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1)).next(9);
        assertEquals(1, next.size());
        assertEquals("both", next.get(0).key);
    }

    /** Twenty songs of an artist in an evening against three: how much of the wave it takes the next day. */
    @Test
    public void bingeDoesNotTakeNextDay() {
        final double none = shareAfterBinge(0, WEIGHTS), three = shareAfterBinge(3, WEIGHTS), twenty = shareAfterBinge(20, WEIGHTS);
        System.out.printf("wave: share of the artist the next day: %.3f before, %.3f after 3 songs, %.3f after 20%n", none, three, twenty);
        assertTrue(twenty < 0.03);
        // the limit of the hours is needed too
        final WaveWeights unlimited = new WaveWeights();
        unlimited.hoursDayLimit = 1000;
        assertTrue(shareAfterBinge(20, unlimited) > twenty);
    }

    @Test
    public void skippedInTheQueueIsNotPicked() {
        fill(new Random(6), 60, 60, 10, 0, 60);
        final WavePicker picker = new WavePicker(model(), WaveModel.MODE_USUAL, new Random(1));
        final HashSet<Object> played = new HashSet<>();
        for (int i = 0; i < 30; i++) {
            played.add(songs.get(i).key);
            picker.skip(songs.get(i).key);
        }
        picker.skip("not in the library");
        final java.util.List<WaveModel.Song> next = picker.next(20);
        assertEquals(20, next.size());
        for (WaveModel.Song song : next) {
            assertFalse(played.contains(song.key));
        }
    }

    private double shareAfterBinge(int count, WaveWeights weights) {
        int found = 0, all = 0;
        for (int seed = 0; seed < 200; seed++) {
            clear();
            fill(new Random(seed), 600, 30, 10, 400, 60);
            for (int i = 0; i < songs.size(); i++) {
                final WaveModel.Song song = songs.get(i);
                if (count > 0 && "a7".equals(song.artist) && i % 30 == 7 && i / 30 < count) {
                    events.add(WaveModel.Event.play(song.key, song.artist, song.places[0], song.posts[0], NOW - 22 * HOUR + i / 30 * LENGTH, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, 0));
                }
            }
            final WaveModel model = new WaveModel(new WaveModel.Library(songs, Collections.singleton(1L), weights), events, excluded, NOW, TimeZone.getTimeZone("UTC"), weights);
            for (WaveModel.Song song : new WavePicker(model, WaveModel.MODE_USUAL, new Random(seed)).next(40)) {
                found += "a7".equals(song.artist) ? 1 : 0;
                all++;
            }
        }
        return found / (double) all;
    }

    /** On this computer, not on a phone. */
    @Test
    public void tenThousandSongs() {
        fill(new Random(8), 10_000, 2_500, 60, 10_000, 365);
        long start = System.nanoTime();
        final WaveModel.Library library = new WaveModel.Library(songs, Collections.singleton(1L), WEIGHTS);
        model(library, NOW);
        final double first = (System.nanoTime() - start) / 1e6;
        final double[] times = new double[25];
        for (int i = 0; i < times.length; i++) {
            start = System.nanoTime();
            final WaveModel model = model(library, NOW + i);
            assertEquals(9, new WavePicker(model, WaveModel.MODE_USUAL, new Random(i)).next(9).size());
            times[i] = (System.nanoTime() - start) / 1e6;
        }
        java.util.Arrays.sort(times);
        System.out.printf("wave: 10 000 songs, 2 500 artists, 60 channels, 10 000 plays on the computer: with the likeness %.0f ms, then %.1f ms median, %.1f ms worst%n",
            first, times[times.length / 2], times[times.length - 1]);
        assertTrue(times[times.length / 2] < 1000); // only against a wrong turn: the goal is measured on the phone
    }

    /* made up music */

    /* channels of the chosen genres, while there is little own music */

    private WaveModel withGuests(int own, int... channels) {
        clear();
        for (int i = 0; i < own; i++) {
            song("own" + i, "a" + i, 1);
        }
        final ArrayList<WaveModel.Song> all = new ArrayList<>(songs);
        for (int channel = 0; channel < channels.length; channel++) {
            for (int i = 0; i < channels[channel]; i++) {
                all.add(new WaveModel.Song("g" + channel + "_" + i, "g" + channel + "_" + i, new long[]{-10 - channel}, new int[]{i}, NOW - i * HOUR, true));
            }
        }
        return model(new WaveModel.Library(all, Collections.singleton(1L), WEIGHTS), NOW);
    }

    private static int guestsOf(List<WaveModel.Song> chosen) {
        int result = 0;
        for (WaveModel.Song song : chosen) {
            result += song.places[0] < 0 ? 1 : 0;
        }
        return result;
    }

    @Test
    public void guestsFillAnEmptyLibrary() {
        final WaveModel model = withGuests(0, 60, 60, 60, 60, 60);
        assertNull(new WavePicker(model, WaveModel.MODE_USUAL, new Random(1)).first()); // as it was
        final WavePicker picker = new WavePicker(model, WaveModel.MODE_USUAL, new Random(1), WaveEnergy.NONE, 1);
        assertNotNull(picker.first());
        assertEquals(30, picker.next(30).size());
    }

    @Test
    public void guestsTakeTheirShare() {
        final WaveModel model = withGuests(75, 60, 60, 60, 60, 60);
        final int guests = guestsOf(new WavePicker(model, WaveModel.MODE_USUAL, new Random(1), WaveEnergy.NONE, 0.5).next(40));
        assertTrue("guests " + guests, guests >= 17 && guests <= 23);
        assertEquals(0, guestsOf(new WavePicker(model, WaveModel.MODE_USUAL, new Random(1), WaveEnergy.NONE, 0).next(40)));
        for (int mode : new int[]{WaveModel.MODE_FAVORITE, WaveModel.MODE_FORGOTTEN}) {
            assertEquals(0, guestsOf(new WavePicker(model, mode, new Random(1), WaveEnergy.NONE, 0.5).next(20)));
        }
        double sum = 0;
        for (double share : WavePicker.shares(model, WaveModel.MODE_USUAL, 0.5)) {
            sum += share;
        }
        assertEquals(1, sum, 1e-9);
    }

    /** One channel posts ten times more than the others. */
    @Test
    public void guestsComeFromAllChannelsInTurn() {
        final List<WaveModel.Song> chosen = new WavePicker(withGuests(0, 300, 30, 30, 30, 30), WaveModel.MODE_USUAL, new Random(1), WaveEnergy.NONE, 1).next(40);
        assertEquals(40, chosen.size());
        for (int i = 1; i < chosen.size(); i++) {
            for (int j = Math.max(0, i - WaveStarters.APART); j < i; j++) {
                assertTrue("near " + i, chosen.get(i).places[0] != chosen.get(j).places[0]);
            }
        }
        // with a single channel there is nothing to take turns with
        assertEquals(20, new WavePicker(withGuests(0, 60), WaveModel.MODE_USUAL, new Random(1), WaveEnergy.NONE, 1).next(20).size());
    }

    private void clear() {
        songs.clear();
        events.clear();
        excluded.songs.clear();
        excluded.artists.clear();
        excluded.places.clear();
    }

    /** Artists live mostly in two channels of their own, and the listener likes a third of them. */
    private void fill(Random random, int count, int artists, int places, int plays, int days) {
        for (int i = 0; i < count; i++) {
            final int artist = i % artists;
            final long home = 1 + (artist + (random.nextInt(4) == 0 ? 1 : 0)) % places, other = 1 + random.nextInt(places);
            final boolean two = random.nextInt(5) == 0 && other != home;
            songs.add(new WaveModel.Song("s" + i, "a" + artist, two ? new long[]{home, other} : new long[]{home},
                two ? new int[]{i, random.nextInt(count)} : new int[]{i}, NOW - random.nextInt(500) * DAY));
        }
        for (int i = 0; i < plays; i++) {
            final WaveModel.Song song = songs.get((int) (count * Math.pow(random.nextDouble(), 2)));
            final boolean liked = Integer.parseInt(song.artist.substring(1)) % 3 == 0 ? random.nextInt(10) < 8 : random.nextInt(10) < 4;
            events.add(WaveModel.Event.play(song.key, song.artist, song.places[0], song.posts[0],
                NOW - (long) (random.nextDouble() * days * DAY) - LENGTH, liked ? LENGTH : random.nextInt((int) LENGTH / 2), LENGTH,
                liked ? MusicJournal.END_FINISHED : MusicJournal.END_SKIPPED, random.nextInt(8) == 0, 0));
        }
    }

    private void song(String key, String artist, long... places) {
        songs.add(new WaveModel.Song(key, artist, places, new int[places.length], 0));
    }

    private void play(String song, String artist, long ago, long listened, int end) {
        events.add(WaveModel.Event.play(song, artist, 1, 0, NOW - ago, listened, LENGTH, end, false, 0));
    }

    private WaveModel model() {
        return model(NOW);
    }

    private WaveModel model(long now) {
        return model(new WaveModel.Library(songs, Collections.singleton(1L), WEIGHTS), now);
    }

    private WaveModel model(WaveModel.Library library, long now) {
        return new WaveModel(library, events, excluded, now, TimeZone.getTimeZone("UTC"), WEIGHTS);
    }
}
