package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;

/** What the user asks the wave for: to be from something, to be shaken, not to count. */
public class WaveSeedTest {

    private static final long HOUR = 3600_000L, DAY = 24 * HOUR, LENGTH = 200_000;
    private static final long NOW = 20_000 * DAY + 20 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT;

    private final ArrayList<WaveModel.Song> songs = new ArrayList<>();
    private final ArrayList<WaveModel.Event> events = new ArrayList<>();
    private final WaveModel.Excluded excluded = new WaveModel.Excluded();
    private WaveModel.Seed seed;
    private long shaken;

    /* the wave from something */

    @Test
    public void everyThirdIsOfTheArtist() {
        twoWorlds();
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a0", 0, 0, NOW);
        final WaveModel model = model(NOW);
        final List<WaveModel.Song> chosen = new WavePicker(model, WaveModel.MODE_USUAL, new Random(1)).next(12);
        for (int i = 0; i < chosen.size(); i++) {
            assertEquals("track " + i, i % 3 == 0, "a0".equals(chosen.get(i).artist));
            assertTrue(chosen.get(i).artist.startsWith("a")); // the others are like it
        }
    }

    /** The share is kept when every track is a count of its own, as in the app. */
    @Test
    public void shareOfArtistGoesOn() {
        twoWorlds();
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a0", 0, 0, NOW);
        int own = 0;
        for (int i = 0; i < 18; i++) {
            final WaveModel.Song song = new WavePicker(model(NOW + i * LENGTH), WaveModel.MODE_USUAL, new Random(i)).next(9).get(0);
            own += "a0".equals(song.artist) ? 1 : 0;
            final WaveModel.Event event = WaveModel.Event.play(song.key, song.artist, song.places[0], song.posts[0], NOW + i * LENGTH, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, WaveModel.MODE_USUAL);
            event.special = MusicJournalTable.FROM_ARTIST;
            events.add(event);
        }
        assertEquals(6, own);
    }

    @Test
    public void halfIsOfThePlace() {
        twoWorlds();
        seed = new WaveModel.Seed(MusicJournalTable.FROM_PLACE, null, null, 1, 0, NOW);
        int own = 0;
        for (WaveModel.Song song : new WavePicker(model(NOW), WaveModel.MODE_USUAL, new Random(1)).next(12)) {
            own += song.places[0] == 1 ? 1 : 0;
            assertTrue(song.artist.startsWith("a"));
        }
        assertEquals(6, own);
    }

    @Test
    public void trackIsFollowedByMusicLikeIt() {
        twoWorlds();
        seed = new WaveModel.Seed(MusicJournalTable.FROM_TRACK, "a1-3", "a1", 1, 31, NOW);
        final WavePicker picker = new WavePicker(model(NOW), WaveModel.MODE_USUAL, new Random(1));
        picker.keep("a1-3");
        for (WaveModel.Song song : picker.next(15)) {
            assertTrue(song.artist.startsWith("a"));
            assertFalse(song.key.equals("a1-3"));
        }
    }

    /** The user has one song of the artist, the others were found: the artist plays on, and other music does not come in. */
    @Test
    public void foundSongsKeepArtistPlaying() {
        for (int i = 0; i < 40; i++) {
            song("b" + i, "b" + i, 3);
        }
        song("own", "a", 1);
        for (int i = 0; i < 20; i++) {
            songs.add(new WaveModel.Song("found" + i, "a", new long[0], new int[0], 0, true));
            songs.add(new WaveModel.Song("near" + i, "n" + i, new long[]{100 + i % 2}, new int[]{i}, 0, true));
        }
        songs.add(new WaveModel.Song("post", "a", new long[]{100, 101}, new int[]{10, 10}, 0, true));
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a", 0, 0, NOW);
        for (int mode = WaveModel.MODE_USUAL; mode <= WaveModel.MODE_UNKNOWN; mode++) {
            int own = 0;
            for (WaveModel.Song song : new WavePicker(model(NOW), mode, new Random(mode), WaveEnergy.NONE, WEIGHTS.seedFound).next(12)) {
                own += song.artist.equals("a") ? 1 : 0;
                assertFalse("mode " + mode, song.artist.startsWith("b"));
            }
            assertEquals("mode " + mode, 4, own);
        }
    }

    /** Few songs are like the seed: the artist comes again before anything else does. */
    @Test
    public void artistIsBetterThanOtherMusic() {
        for (int i = 0; i < 10; i++) {
            song("a" + i, "a", 1);
            song("b" + i, "b" + i, 3);
        }
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a", 0, 0, NOW);
        for (WaveModel.Song song : new WavePicker(model(NOW), WaveModel.MODE_USUAL, new Random(1)).next(10)) {
            assertEquals("a", song.artist);
        }
    }

    /** Artists of two common channels are close, those of a huge one are not: they wait, even when they are liked. */
    @Test
    public void distantMusicWaits() {
        song("seed", "a", 1);
        songs.add(new WaveModel.Song("seed2", "a", new long[]{2, 9}, new int[]{0, 0}, 0));
        for (int i = 0; i < 10; i++) {
            songs.add(new WaveModel.Song("near" + i, "n" + i, new long[]{1, 2}, new int[]{i * 1000, i * 1000}, 0));
        }
        for (int i = 0; i < 300; i++) {
            song("far" + i, "f" + i, 9);
            if (i < 50) {
                events.add(new WaveModel.Event(WaveModel.LIKE, "far" + i, "f" + i, 9, 0));
            }
            song("x" + i, "x" + i, 20 + i % 30);
        }
        seed = new WaveModel.Seed(MusicJournalTable.FROM_TRACK, "seed", "a", 1, 0, NOW);
        final WavePicker picker = new WavePicker(model(NOW), WaveModel.MODE_USUAL, new Random(1));
        picker.keep("seed");
        for (WaveModel.Song song : picker.next(9)) {
            assertTrue(song.artist, song.artist.startsWith("n") || song.artist.equals("a"));
        }
    }

    /** Nothing is like the seed: the music does not stop. */
    @Test
    public void unknownSeedStillPlays() {
        twoWorlds();
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "nobody", 0, 0, NOW);
        final WaveModel model = model(NOW);
        final List<WaveModel.Song> chosen = new WavePicker(model, WaveModel.MODE_USUAL, new Random(1)).next(9);
        assertEquals(9, chosen.size());
        for (WaveModel.Song song : chosen) {
            assertEquals(WaveModel.OTHER, model.side(model.indexOf(song.key)));
        }
    }

    @Test
    public void bansHoldInEveryKind() {
        twoWorlds();
        for (int i = 0; i < 10; i++) {
            excluded.songs.add("a0-" + i);
        }
        excluded.artists.add("a2");
        excluded.places.add(2L);
        play("a3-1", "a3", 1, 2 * HOUR, 0);
        final WaveModel.Seed[] seeds = {
            new WaveModel.Seed(MusicJournalTable.FROM_TRACK, "a1-3", "a1", 1, 31, NOW), new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a0", 0, 0, NOW),
            new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a2", 0, 0, NOW), new WaveModel.Seed(MusicJournalTable.FROM_PLACE, null, null, 1, 0, NOW),
            new WaveModel.Seed(MusicJournalTable.FROM_PLACE, null, null, 2, 0, NOW)
        };
        for (WaveModel.Seed from : seeds) {
            seed = from;
            for (int mode = WaveModel.MODE_USUAL; mode <= WaveModel.MODE_UNKNOWN; mode++) {
                for (WaveModel.Song song : new WavePicker(model(NOW), mode, new Random(mode)).next(40)) {
                    assertFalse(excluded.songs.contains(song.key));
                    assertFalse("a2".equals(song.artist));
                    assertFalse(song.places.length == 1 && song.places[0] == 2);
                    assertFalse("a3-1".equals(song.key));
                }
            }
        }
    }

    /** What the special wave played does not change the shares of the usual one. */
    @Test
    public void sharesOfUsualWaveAreKeptApart() {
        twoWorlds();
        final WaveModel.Event usual = play("a1-1", "a1", 1, 3 * HOUR, WaveModel.MODE_USUAL), special = play("a1-2", "a1", 1, 2 * HOUR, WaveModel.MODE_USUAL);
        special.special = MusicJournalTable.FROM_ARTIST;
        assertEquals(0, usual.special);
        assertEquals(1, model(NOW).waveGroups(WaveModel.MODE_USUAL).size());
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a0", 0, 0, NOW - 2 * HOUR - 1);
        assertEquals(1, model(NOW).waveGroups(WaveModel.MODE_USUAL).size());
        assertEquals(Collections.singletonList(false), model(NOW).seedPicks());
    }

    /* shaking */

    @Test
    public void shakingForgetsSessionAndNotTaste() {
        song("s", "a", 1);
        song("t", "a", 2);
        play("s", "a", 1, 10 * 60_000, 0);
        final WaveModel before = model(NOW);
        shaken = NOW;
        final WaveModel after = model(NOW);
        assertEquals(before.taste(1), after.taste(1), 0);
        assertEquals(WEIGHTS.session * 0.6 / 1.1, before.score(1) - after.score(1), 1e-3);
    }

    @Test
    public void shakingBringsForgottenForSixteenTracks() {
        forgettable();
        shaken = NOW;
        final int[] forgotten = new int[2];
        for (int i = 0; i < 32; i++) {
            final long now = NOW + i * LENGTH;
            final WaveModel model = model(now);
            assertEquals(i < 16, model.isShaken());
            assertEquals(i < 16 ? 0.5 : 0.25, WavePicker.shares(model, WaveModel.MODE_USUAL)[WaveModel.FORGOTTEN], 0);
            final WaveModel.Song song = new WavePicker(model, WaveModel.MODE_USUAL, new Random(i)).next(9).get(0);
            forgotten[i / 16] += model.group(model.indexOf(song.key)) == WaveModel.FORGOTTEN ? 1 : 0;
            final WaveModel.Event event = WaveModel.Event.play(song.key, song.artist, 1, 0, now, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, WaveModel.MODE_USUAL);
            event.special = i < 16 ? MusicJournalTable.SHAKEN : 0;
            events.add(event);
        }
        assertEquals(8, forgotten[0], 1);
        assertEquals(4, forgotten[1], 1); // as if nothing had happened
    }

    @Test
    public void shakingLeavesOtherModesAlone() {
        forgettable();
        final double[] before = WavePicker.shares(model(NOW), WaveModel.MODE_FAVORITE);
        shaken = NOW;
        assertTrue(Arrays.equals(before, WavePicker.shares(model(NOW), WaveModel.MODE_FAVORITE)));
    }

    /* not counted */

    @Test
    public void uncountedChangesNothingButRepeats() {
        song("s", "a", 1);
        song("t", "a", 1);
        song("old", "b", 1);
        play("old", "b", 1, 40 * DAY, 0);
        final WaveModel before = model(NOW);
        for (int i = 0; i < 5; i++) {
            play("s", "a", 1, 20 * 60_000 + i, 0).uncounted = true;
            final WaveModel.Event skip = play("old", "b", 1, 10 * 60_000 + i, 0);
            skip.uncounted = true;
            skip.listened = 1_000;
            skip.end = MusicJournal.END_SKIPPED;
        }
        final WaveModel after = model(NOW);
        for (int song = 0; song < 3; song++) {
            assertEquals(before.taste(song), after.taste(song), 0);
            assertEquals(before.score(song), after.score(song), 0);
            assertEquals(before.group(song), after.group(song));
        }
        assertEquals(before.newShare(), after.newShare(), 0);
        assertTrue(after.isBanned(0));
        assertFalse(after.isBanned(1));
        assertTrue(after.isBanned(2));
        assertFalse(model(NOW + 12 * HOUR).isBanned(2)); // an early skip that is not counted does not last a week
    }

    @Test
    public void uncountedSkipsAreNoTrial() {
        final ArrayList<WaveModel.Event> plays = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final WaveModel.Event skip = WaveModel.Event.play("s" + i, "a", -5, i, NOW + i, 1_000, LENGTH, MusicJournal.END_SKIPPED, false, WaveModel.MODE_UNKNOWN);
            skip.similar = true;
            plays.add(skip);
        }
        assertEquals(1, WaveChannels.newRests(plays, new java.util.HashMap<>(), WEIGHTS).size());
        plays.get(1).uncounted = true;
        assertTrue(WaveChannels.newRests(plays, new java.util.HashMap<>(), WEIGHTS).isEmpty());
    }

    /* reasons */

    @Test
    public void reasonIsOfTheGroupFirst() {
        song("new", "a", 1);
        song("old", "b", 2);
        song("plain", "c", 3);
        songs.add(new WaveModel.Song("similar", "d", new long[]{9}, new int[]{0}, 0, true));
        play("old", "b", 2, 40 * DAY, 0);
        final WaveModel.Event left = play("plain", "c", 3, 2 * DAY, 0);
        left.listened = LENGTH / 4; // neither good nor bad
        left.end = MusicJournal.END_SKIPPED;
        final WaveModel model = model(NOW);
        assertEquals(WaveModel.REASON_NEW, model.reason(0));
        assertEquals(WaveModel.REASON_FORGOTTEN, model.reason(1));
        assertEquals(WaveModel.REASON_LIBRARY, model.reason(2));
        assertEquals(WaveModel.REASON_SIMILAR, model.reason(3));
    }

    @Test
    public void reasonIsTheLargestPart() {
        song("loved", "a", 1);
        for (int i = 0; i < 20; i++) {
            events.add(new WaveModel.Event(WaveModel.LIKE, i == 0 ? "loved" : "x" + i, "a", 0, 0));
        }
        assertEquals(WaveModel.REASON_ARTIST, model(NOW).reason(0));

        songs.clear();
        events.clear();
        // another artist, but the next post of the channel that plays now
        songs.add(new WaveModel.Song("s", "a", new long[]{1}, new int[]{10}, 0));
        songs.add(new WaveModel.Song("next", "b", new long[]{1}, new int[]{11}, 0));
        events.add(new WaveModel.Event(WaveModel.LIKE, "next", null, 0, 0));
        events.add(WaveModel.Event.play("s", "a", 1, 10, NOW - LENGTH, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, 0));
        assertEquals(WaveModel.REASON_SESSION, model(NOW).reason(1));
    }

    @Test
    public void reasonOfSeedIsBeforeAll() {
        twoWorlds();
        seed = new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a0", 0, 0, NOW);
        final WaveModel model = model(NOW);
        assertEquals(WaveModel.REASON_SEED, model.reason(model.indexOf("a0-1")));
        assertEquals(WaveModel.REASON_SEED, model.reason(model.indexOf("a1-1")));
        assertEquals(WaveModel.REASON_NEW, model.reason(model.indexOf("b1-1")));
    }

    @Test
    public void tenThousandSongsFromChannel() {
        final Random random = new Random(8);
        final int similar = WEIGHTS.similarChannels * WEIGHTS.similarTracks;
        for (int i = 0; i < 10_000 + similar; i++) {
            final boolean own = i < 10_000;
            songs.add(new WaveModel.Song("s" + i, "a" + random.nextInt(own ? 2_500 : 4_000), new long[]{own ? 1 + random.nextInt(60) : 100 + i % 30}, new int[]{i}, i, !own));
        }
        for (int i = 0; i < 10_000; i++) {
            final WaveModel.Song song = songs.get(random.nextInt(songs.size()));
            play(song.key.toString(), song.artist, song.places[0], i * HOUR / 2, 0);
        }
        seed = new WaveModel.Seed(MusicJournalTable.FROM_PLACE, null, null, 1, 0, NOW);
        final WaveModel.Library library = new WaveModel.Library(songs, Collections.emptySet(), WEIGHTS);
        final double[] times = new double[25];
        for (int i = 0; i < times.length; i++) {
            final long start = System.nanoTime();
            final WaveModel model = new WaveModel(library, events, excluded, seed, 0, NOW + i, TimeZone.getTimeZone("UTC"), WEIGHTS);
            assertEquals(9, new WavePicker(model, WaveModel.MODE_UNKNOWN, new Random(i)).next(9).size());
            times[i] = (System.nanoTime() - start) / 1e6;
        }
        final double first = times[0];
        Arrays.sort(times);
        System.out.printf("wave from a channel: 10 000 songs and %d similar on the computer: %.0f ms at first, then %.1f ms median, %.1f ms worst%n", similar, first, times[times.length / 2], times[times.length - 1]);
        assertTrue(times[times.length / 2] < 1000); // only against a wrong turn: the goal is measured on the phone
    }

    /* made up music */

    /** Artists a0–a7 live in channels 1 and 2, b0–b7 in 3 and 4. */
    private void twoWorlds() {
        for (int world = 0; world < 2; world++) {
            for (int artist = 0; artist < 8; artist++) {
                for (int i = 0; i < 20; i++) {
                    final String name = (world == 0 ? "a" : "b") + artist;
                    songs.add(new WaveModel.Song(name + "-" + i, name, new long[]{1 + world * 2 + i % 2}, new int[]{artist * 1000 + i * 100}, 0));
                }
            }
        }
    }

    private void forgettable() {
        for (int i = 0; i < 60; i++) {
            song("old" + i, "a" + i, 1);
            song("known" + i, "b" + i, 1);
            song("new" + i, "c" + i, 1);
            play("old" + i, "a" + i, 1, 30 * DAY + i * HOUR, 0);
            play("known" + i, "b" + i, 1, 3 * DAY + i * HOUR, 0);
        }
    }

    private void song(String key, String artist, long place) {
        songs.add(new WaveModel.Song(key, artist, new long[]{place}, new int[]{songs.size() * 1000}, 0));
    }

    private WaveModel.Event play(String song, String artist, long place, long ago, int mode) {
        final WaveModel.Event event = WaveModel.Event.play(song, artist, place, 1_000_000, NOW - ago, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, mode);
        events.add(event);
        return event;
    }

    private WaveModel model(long now) {
        return new WaveModel(new WaveModel.Library(songs, Collections.emptySet(), WEIGHTS), events, excluded, seed, shaken, now, TimeZone.getTimeZone("UTC"), WEIGHTS);
    }
}
