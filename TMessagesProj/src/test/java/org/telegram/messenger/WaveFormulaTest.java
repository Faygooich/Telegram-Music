package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;

/** What version 3 of the formula has added to version 2. */
public class WaveFormulaTest {

    private static final long HOUR = 3600_000L, DAY = 24 * HOUR, LENGTH = 200_000;
    private static final long NOW = 20_000 * DAY + 20 * HOUR;
    private static final WaveWeights NOW_WEIGHTS = WaveWeights.CURRENT, BEFORE = version2();

    static WaveWeights version2() {
        final WaveWeights weights = WaveNewMusicTest.version3();
        weights.version = 2;
        weights.newApart = false;
        weights.skipAltered = false;
        weights.backgroundWeight = 1;
        weights.nearPostsLikeness = 0;
        return weights;
    }

    private final ArrayList<WaveModel.Song> songs = new ArrayList<>();
    private final ArrayList<WaveModel.Event> events = new ArrayList<>();

    @Test
    public void versions() {
        assertEquals(5, WaveWeights.CURRENT.version);
        assertEquals(4, WaveWeights.PREVIOUS.version);
    }

    /* a new song between two familiar ones */

    @Test
    public void newOnesAreApart() {
        for (int i = 0; i < 80; i++) {
            song("known" + i, "k" + i, 1, i, false);
            song("new" + i, "n" + i, 1, 100 + i, false);
            song("old" + i, "o" + i, 1, 200 + i, false);
            play("known" + i, "k" + i, 2 * DAY + i * HOUR);
            play("old" + i, "o" + i, 30 * DAY + i * HOUR);
        }
        for (int i = 0; i < 20; i++) {
            final List<Integer> groups = groups(NOW_WEIGHTS, WaveModel.MODE_USUAL, i, 30);
            assertEquals(30, groups.size());
            assertTrue(groups.contains(WaveModel.NEW));
            for (int j = 1; j < groups.size(); j++) {
                assertFalse(groups.get(j) == WaveModel.NEW && groups.get(j - 1) == WaveModel.NEW);
            }
        }
        // the last one that has played counts too
        final WaveModel.Event last = play("new0", "n0", LENGTH);
        last.mode = WaveModel.MODE_USUAL;
        for (int i = 0; i < 20; i++) {
            assertTrue(groups(NOW_WEIGHTS, WaveModel.MODE_USUAL, i, 1).get(0) != WaveModel.NEW);
        }
        assertEquals(Collections.nCopies(10, WaveModel.NEW), groups(NOW_WEIGHTS, WaveModel.MODE_UNKNOWN, 1, 10));
    }

    @Test
    public void newOnesGoOnWithoutFamiliar() {
        for (int i = 0; i < 20; i++) {
            song("new" + i, "n" + i, 1, i, false);
        }
        song("known", "k", 1, 50, false);
        play("known", "k", 2 * DAY);
        assertEquals(21, groups(NOW_WEIGHTS, WaveModel.MODE_USUAL, 1, 21).size());
    }

    /* changed versions */

    @Test
    public void alteredPlayOnlyWhenLiked() {
        for (int i = 0; i < 6; i++) {
            song("s" + i, "a" + i, 1, i, i % 2 == 0);
        }
        play("s4", "a4", 2 * DAY); // listened to, but not liked
        events.add(new WaveModel.Event(WaveModel.LIKE, "s0", "a0", 1, 0));
        events.add(new WaveModel.Event(WaveModel.PLAYLIST, "s2", "a2", 0, 0));
        WaveModel model = model(NOW_WEIGHTS, null);
        for (int i = 0; i < 6; i++) {
            assertEquals("s" + i, i == 4, model.isBanned(i));
        }
        assertFalse(model(BEFORE, null).isBanned(4));
        for (int mode = WaveModel.MODE_USUAL; mode <= WaveModel.MODE_UNKNOWN; mode++) {
            for (WaveModel.Seed seed : new WaveModel.Seed[]{null, new WaveModel.Seed(MusicJournalTable.FROM_ARTIST, null, "a4", 0, 0, NOW), new WaveModel.Seed(MusicJournalTable.FROM_PLACE, null, null, 1, 0, NOW)}) {
                model = model(NOW_WEIGHTS, seed);
                for (WaveModel.Song song : new WavePicker(model, mode, new Random(1)).next(6)) {
                    assertFalse("s4".equals(song.key));
                }
            }
        }
    }

    /* music nobody was near to hear */

    @Test
    public void backgroundWeighsLess() {
        song("s", "a", 1, 1, false);
        final WaveModel.Event play = play("s", "a", 0);
        play.background = true;
        final double w = 0.3;
        // place: (0,8 + w) / (8 + w); artist and song as the formulas of the plan, with w for the weight of the play
        final double place = (0.8 + w) / (8 + w), artist = (w + 4 * place) / (w + 4), song = (w + 2 * artist) / (w + 2);
        final WaveModel model = model(NOW_WEIGHTS, null);
        assertEquals(place, model.placeTaste(1), 1e-9);
        assertEquals(artist, model.artistTaste("a"), 1e-9);
        assertEquals(song, model.taste(0), 1e-9);
        assertTrue(model.isBanned(0)); // it does not come back sooner

        final WaveModel before = model(BEFORE, null);
        assertEquals((0.8 + 1) / 9, before.placeTaste(1), 1e-9);
        play.background = false;
        assertEquals(before.taste(0), model(NOW_WEIGHTS, null).taste(0), 1e-9);
    }

    @Test
    public void nightWeighsLessThanEvening() {
        song("s", "a", 1, 1, false);
        for (int i = 0; i < 20; i++) {
            play("x" + i, "a", 10 * HOUR + i * 4 * 60_000);
        }
        final double day = model(NOW_WEIGHTS, null).artistTaste("a");
        events.clear();
        for (int i = 0; i < 2; i++) {
            play("x" + i, "a", 10 * HOUR + i * 4 * 60_000).background = true;
        }
        assertTrue(model(NOW_WEIGHTS, null).artistTaste("a") < day);
    }

    /* posts next to each other */

    @Test
    public void nearPostsMakeArtistsAlike() {
        // one channel says nothing by itself: all that is left is what stands near
        final String[] artists = {"a", "b", "x", "y", "z", "c"};
        for (int i = 0; i < artists.length; i++) {
            song(artists[i], artists[i], 1, i * 1000, false); // near is counted in posts with music
        }
        final WaveModel.Library library = library(NOW_WEIGHTS);
        assertEquals(0.3, library.likeness("a", "b"), 1e-6);
        assertEquals(0.3, library.likeness("b", "a"), 1e-6);
        assertEquals(0.3, library.likeness("a", "y"), 1e-6);
        assertEquals(0, library.likeness("a", "z"), 0);
        assertEquals(0, library.likeness("a", "c"), 0);
        assertEquals(0, library(BEFORE).likeness("a", "b"), 0);
    }

    @Test
    public void nearPostsCountByTheirPart() {
        // a: two posts, one of them near b; b: one post. Two posts of three are near to the other artist
        song("a1", "a", 1, 1, false);
        song("b1", "b", 1, 2, false);
        for (int i = 0; i < 3; i++) {
            song("m" + i, "m" + i, 1, 10 + i, false);
        }
        song("a2", "a", 1, 20, false);
        assertEquals(0.3 * 2 / 3, library(NOW_WEIGHTS).likeness("a", "b"), 1e-6);
    }

    @Test
    public void otherChannelIsNotNear() {
        song("a", "a", 1, 1, false);
        song("b", "b", 2, 2, false);
        assertEquals(0, library(NOW_WEIGHTS).likeness("a", "b"), 0);
    }

    @Test
    public void likenessNeverFallsAndGrowsUpToTheLimit() {
        final Random random = new Random(5);
        for (int i = 0; i < 600; i++) {
            song("s" + i, "a" + random.nextInt(60), 1 + random.nextInt(12), random.nextInt(5000), false);
        }
        final WaveModel.Library before = library(BEFORE), now = library(NOW_WEIGHTS);
        int more = 0;
        for (int i = 0; i < 60; i++) {
            for (int j = 0; j < 60; j++) {
                final double was = before.likeness("a" + i, "a" + j), is = now.likeness("a" + i, "a" + j);
                assertEquals(is, now.likeness("a" + j, "a" + i), 1e-6);
                assertTrue(is >= was - 1e-6 && is <= 1);
                // below the least likeness it was not zero, only not told
                assertTrue(is <= Math.max(was, NOW_WEIGHTS.minLikeness) + 0.3 + 1e-6);
                more += is > was + 1e-6 ? 1 : 0;
            }
        }
        assertTrue(more > 0);
    }

    /* made up music */

    private void song(String key, String artist, long place, int post, boolean altered) {
        songs.add(new WaveModel.Song(key, artist, new long[]{place}, new int[]{post}, 0, false, altered));
    }

    private WaveModel.Event play(String song, String artist, long ago) {
        final WaveModel.Event event = WaveModel.Event.play(song, artist, 1, 1_000_000, NOW - ago, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, 0);
        events.add(event);
        return event;
    }

    private WaveModel.Library library(WaveWeights weights) {
        return new WaveModel.Library(songs, Collections.emptySet(), weights);
    }

    private WaveModel model(WaveWeights weights, WaveModel.Seed seed) {
        return new WaveModel(library(weights), events, new WaveModel.Excluded(), seed, 0, NOW, TimeZone.getTimeZone("UTC"), weights);
    }

    private List<Integer> groups(WaveWeights weights, int mode, int seed, int count) {
        final WaveModel model = model(weights, null);
        final ArrayList<Integer> result = new ArrayList<>();
        for (WaveModel.Song song : new WavePicker(model, mode, new Random(seed)).next(count)) {
            result.add(model.group(model.indexOf(song.key)));
        }
        return result;
    }
}
