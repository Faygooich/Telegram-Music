package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/** The numbers expected here are counted by hand from the formulas of docs/wave-plan.md. */
public class WaveModelTest {

    private static final long HOUR = 3600_000L, DAY = 24 * HOUR, LENGTH = 200_000;
    /** Noon. */
    private static final long NOW = 20_000 * DAY + 12 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT;
    /** The likeness of artists counted by hand is without what version 3 has added to it. */
    private static final WaveWeights BEFORE = WaveFormulaTest.version2();
    private WaveWeights weights = WEIGHTS;

    private final ArrayList<WaveModel.Song> songs = new ArrayList<>();
    private final ArrayList<WaveModel.Event> events = new ArrayList<>();
    private final WaveModel.Excluded excluded = new WaveModel.Excluded();

    @Test
    public void ratingOfPlay() {
        // skips: early before 20% or 30 seconds, then evenly to a half
        assertEquals(-1, rating(19, 100, MusicJournal.END_SKIPPED), 0);
        assertEquals(-0.3, rating(20, 100, MusicJournal.END_SKIPPED), 1e-9);
        assertEquals(0.1, rating(35, 100, MusicJournal.END_SKIPPED), 1e-9);
        assertEquals(-1, rating(29, 300, MusicJournal.END_SKIPPED), 0);
        assertEquals(-0.3, rating(30, 300, MusicJournal.END_SKIPPED), 1e-9);
        // from a half on it does not matter how it ended
        for (int end : new int[]{MusicJournal.END_SKIPPED, MusicJournal.END_LEFT, MusicJournal.END_STOPPED, MusicJournal.END_FINISHED, MusicJournal.END_NONE}) {
            assertEquals(0.5, rating(50, 100, end), 1e-9);
            assertEquals(0.75, rating(70, 100, end), 1e-9);
            assertEquals(1, rating(90, 100, end), 0);
            assertEquals(1, rating(240, 2000, end), 0);
        }
        // before it, only a skip says something
        for (int end : new int[]{MusicJournal.END_LEFT, MusicJournal.END_STOPPED, MusicJournal.END_FINISHED, MusicJournal.END_NONE}) {
            assertTrue(Double.isNaN(rating(49, 100, end)));
        }
        assertEquals(-0.5, WaveModel.Event.play("s", "a", 1, 1, NOW, 1_000, LENGTH, MusicJournal.END_SKIPPED, false, WaveModel.MODE_UNKNOWN).rating(WEIGHTS), 0);
    }

    @Test
    public void tasteOfNothing() {
        song("s", "a", 1);
        final WaveModel model = model();
        assertEquals(0.1, model.placeTaste(1), 1e-9);
        assertEquals(0.1, model.artistTaste("a"), 1e-9);
        assertEquals(0.1, model.taste(0), 1e-9);
        // 0,1 − 0,3 − 0,4
        assertEquals(-0.6, model.score(0), 1e-9);
    }

    @Test
    public void tasteGoesFromChannelToArtistToSong() {
        weights = BEFORE;
        song("s", "a", 1);
        song("other", "a", 1);
        song("stranger", "b", 1);
        play("s", "a", 1, 0, 200, MusicJournal.END_FINISHED);
        final WaveModel model = model();
        final double place = 1.8 / 9, artist = (1 + 4 * place) / 5, song = (1 + 2 * artist) / 3;
        assertEquals(place, model.placeTaste(1), 1e-6);
        assertEquals(artist, model.artistTaste("a"), 1e-6);
        assertEquals(song, model.taste(0), 1e-6);
        assertEquals(artist, model.taste(1), 1e-6);
        assertEquals(place, model.taste(2), 1e-6);
    }

    @Test
    public void oldPlaysFade() {
        song("s", "a", 1);
        play("s", "a", 1, 60 * DAY, 200, MusicJournal.END_FINISHED);
        final WaveModel model = model();
        final double artistWeight = Math.pow(0.5, 60 / 90.);
        final double place = (0.5 + 0.8) / 8.5, artist = (artistWeight + 4 * place) / (artistWeight + 4), song = (0.5 + 2 * artist) / 2.5;
        assertEquals(place, model.placeTaste(1), 1e-6);
        assertEquals(artist, model.artistTaste("a"), 1e-6);
        assertEquals(song, model.taste(0), 1e-6);
    }

    @Test
    public void weightsOfSignals() {
        song("s", "a", 1);
        events.add(new WaveModel.Event(WaveModel.LIKE, "s", "a", 1, 0));
        assertEquals(1.8 / 9, model().placeTaste(1), 1e-9);
        assertEquals((3 + 2 * 0.36) / 5, model().taste(0), 1e-9);

        events.set(0, new WaveModel.Event(WaveModel.PLAYLIST, "s", "a", 1, 0));
        assertEquals(0.1, model().placeTaste(1), 1e-9);
        double artist = (1.5 + 0.4) / 5.5;
        assertEquals((4 + 2 * artist) / 6, model().taste(0), 1e-9);

        events.set(0, new WaveModel.Event(WaveModel.DISLIKE, "s", "a", 1, NOW));
        final double place = -0.2 / 9;
        assertEquals(place, model().placeTaste(1), 1e-9);
        assertEquals((-3 + 4 * place) / 7, model().artistTaste("a"), 1e-9);
    }

    @Test
    public void chosenByHandWeighsMore() {
        song("s", "a", 1);
        play("s", "a", 1, 0, 200, MusicJournal.END_FINISHED).byHand = true;
        assertEquals((1.5 + 0.8) / 9.5, model().placeTaste(1), 1e-6);
        // but not when it was not listened to
        events.get(0).listened = 5_000;
        events.get(0).end = MusicJournal.END_SKIPPED;
        assertEquals(-0.2 / 9, model().placeTaste(1), 1e-6);
    }

    @Test
    public void repeatWeighsMore() {
        song("s", "a", 1);
        song("t", "b", 2);
        play("s", "a", 1, 10 * 60_000, 200, MusicJournal.END_FINISHED);
        play("s", "a", 1, 5 * 60_000, 200, MusicJournal.END_FINISHED);
        assertEquals((3 + 0.8) / 11, model().placeTaste(1), 1e-4);
        // taken back to the start in the middle
        play("t", "b", 2, 60_000, 300, MusicJournal.END_FINISHED);
        assertEquals((2 + 0.8) / 10, model().placeTaste(2), 1e-4);
    }

    @Test
    public void leavingEarlySaysNothing() {
        song("s", "a", 1);
        play("s", "a", 1, 0, 60, MusicJournal.END_LEFT);
        play("s", "a", 1, 0, 60, MusicJournal.END_STOPPED);
        assertEquals(0.1, model().taste(0), 1e-9);
        assertEquals(WaveModel.NEW, model().group(0));
    }

    @Test
    public void dislikeIsTakenBackWithItsMark() {
        song("s", "a", 1);
        play("s", "a", 1, 0, 60, MusicJournal.END_DISLIKED);
        assertEquals(0.1, model().taste(0), 1e-9);
        assertFalse(Math.abs(model().score(0) - (0.1 - 0.7)) > 1e-6);
        excluded.songs.add("s");
        assertTrue(model().score(0) < -0.9); // similar songs go down until the end of the session
        assertTrue(model().isBanned(0));
    }

    @Test
    public void likenessOfArtists() {
        weights = BEFORE;
        // powers of places: 1 = 1/log2(4) = 0,5 with a and b; 2 = 1/log2(3) with c; so C(a, b) = 1, the rest 0
        song("1", "a", 1);
        song("2", "b", 1);
        song("3", "c", 2);
        // e = 0,5 for a and b
        WaveModel.Library library = new WaveModel.Library(songs, Collections.emptySet(), BEFORE);
        assertEquals(1, library.likeness("a", "b"), 1e-6);
        assertEquals(0, library.likeness("a", "c"), 0);

        // c shares the small place with a: C(a, b) = 0,5 / √(1 · 0,5), and the same for c
        songs.clear();
        song("1", "a", 1, 2);
        song("2", "b", 1);
        song("3", "c", 2);
        library = new WaveModel.Library(songs, Collections.emptySet(), BEFORE);
        final double alike = Math.sqrt(0.5), expected = (alike + alike / 2) / 2;
        assertEquals((alike - expected) / (1 - expected), library.likeness("a", "b"), 1e-6);
        assertEquals(library.likeness("b", "a"), library.likeness("c", "a"), 1e-6);

        // the same with an own playlist: 1,5 against 0,5
        library = new WaveModel.Library(songs, Collections.singleton(2L), BEFORE);
        final double toB = 0.5 / Math.sqrt(2 * 0.5), toC = 1.5 / Math.sqrt(2 * 1.5), mean = (toB + toC) / 2;
        final double between = (mean + toC / 2) / 2;
        assertEquals((toC - between) / (1 - between), library.likeness("a", "c"), 1e-6);
        assertTrue(library.likeness("a", "c") > library.likeness("a", "b"));
    }

    @Test
    public void oneSharedPlaceSaysNothing() {
        weights = BEFORE;
        song("1", "a", 1);
        song("2", "b", 1);
        song("3", "c", 1);
        assertEquals(0, new WaveModel.Library(songs, Collections.emptySet(), BEFORE).likeness("a", "b"), 0);
    }

    @Test
    public void tasteGoesToArtistsAlike() {
        song("1", "a", 1);
        song("2", "b", 1);
        song("3", "c", 2);
        events.add(new WaveModel.Event(WaveModel.PLAYLIST, "1", "a", 0, 0));
        final WaveModel model = model();
        // likeness 1, the playlist gives 1,5 to the artist
        assertEquals((0.4 + 1.5) / 5.5, model.artistTaste("b"), 1e-6);
        assertEquals(0.1, model.artistTaste("c"), 1e-9);
    }

    @Test
    public void sessionMovesScore() {
        song("s", "a", 1);
        song("t", "a", 2);
        song("u", "b", 3);
        play("s", "a", 1, 5 * 60_000, 5, MusicJournal.END_SKIPPED);
        WaveModel model = model();
        // the same artist: 0,8 · (−0,6 / 1,1), and what the artist lost in this half of the day
        final double artistData = 1, session = -0.6 / 1.1, hours = -1.1 / 6;
        assertEquals(model.taste(1) + 0.8 * session + 0.8 * hours - 0.3 / Math.sqrt(1 + artistData) - 0.4 / Math.sqrt(1.5), model.score(1), 1e-3);
        assertEquals(model.taste(2) - 0.7, model.score(2), 1e-3);
        // an hour later nothing is left of the session
        events.clear();
        play("s", "a", 1, 2 * HOUR, 5, MusicJournal.END_SKIPPED);
        model = model();
        assertEquals(model.taste(1) + 0.8 * hours - 0.3 / Math.sqrt(2) - 0.4 / Math.sqrt(1.5), model.score(1), 1e-3);
    }

    @Test
    public void nearPostsOfChannel() {
        weights = BEFORE;
        songs.add(new WaveModel.Song("s", "a", new long[]{1}, new int[]{100}, 0));
        songs.add(new WaveModel.Song("near", "b", new long[]{1}, new int[]{105}, 0));
        songs.add(new WaveModel.Song("far", "c", new long[]{1}, new int[]{900}, 0));
        events.add(WaveModel.Event.play("s", "a", 1, 100, NOW - 300_000, 200_000, LENGTH, MusicJournal.END_FINISHED, false, 0));
        final WaveModel model = model();
        final double like = 0.7 * Math.exp(-1);
        assertEquals(0.8 * like / (like + 0.5), model.score(1) - model.score(2), 1e-6);
    }

    @Test
    public void hoursOfDay() {
        song("s", "a", 1);
        song("t", "a", 1);
        play("s", "a", 1, 13 * HOUR, 200, MusicJournal.END_FINISHED); // 23:00
        final double evening = model().score(1);
        events.clear();
        play("s", "a", 1, 5 * HOUR, 200, MusicJournal.END_FINISHED);  // 7:00
        assertEquals(0.8 * 0.9 / 6, model().score(1) - evening, 3e-3);
    }

    @Test
    public void groups() {
        song("new", "a", 1);
        song("familiar", "b", 1);
        song("forgotten", "c", 1);
        song("liked", "d", 1);
        play("familiar", "b", 1, 20 * DAY, 200, MusicJournal.END_FINISHED);
        play("forgotten", "c", 1, 22 * DAY, 200, MusicJournal.END_FINISHED);
        events.add(new WaveModel.Event(WaveModel.LIKE, "liked", "d", 1, 0));
        final WaveModel model = model();
        assertEquals(WaveModel.NEW, model.group(0));
        assertEquals(WaveModel.FAMILIAR, model.group(1));
        assertEquals(WaveModel.FORGOTTEN, model.group(2));
        assertEquals(WaveModel.FAMILIAR, model.group(3));
        assertTrue(model.canForget());
    }

    @Test
    public void newShareFollowsLuck() {
        assertEquals(0.15, model().newShare(), 1e-9);
        for (int i = 0; i < 40; i++) {
            play("s" + i, "a", 1, (40 - i) * HOUR, 5, MusicJournal.END_SKIPPED);
        }
        assertEquals(0.08, model().newShare(), 1e-9);
        for (WaveModel.Event event : events) {
            event.listened = LENGTH;
        }
        assertEquals(0.3 * (2 + sumOfFading(40)) / (4 + sumOfFading(40)), model().newShare(), 1e-9);
    }

    private static double sumOfFading(int count) {
        return (1 - Math.pow(0.97, count)) / 0.03;
    }

    /** Twenty songs of an artist in one evening weigh as three, and move the next day only a little more than three do. */
    @Test
    public void bingeIsLimited() {
        for (int i = 0; i < 25; i++) {
            song("a" + i, "a", 1);
        }
        for (int i = 0; i < 3; i++) {
            play("a" + i, "a", 1, 15 * HOUR - i * 4 * 60_000, 200, MusicJournal.END_FINISHED);
        }
        final double three = model().artistTaste("a"), place = model().placeTaste(1);
        events.clear();
        for (int i = 0; i < 20; i++) {
            play("a" + i, "a", 1, 15 * HOUR - i * 4 * 60_000, 200, MusicJournal.END_FINISHED);
        }
        assertEquals(three, model().artistTaste("a"), 2e-3);
        assertEquals(place, model().placeTaste(1), 2e-3);
        // a song that was not played is moved the same, and one that was keeps its whole weight
        assertEquals(three, model().taste(24), 2e-3);
        assertEquals((1 + 2 * three) / 3, model().taste(0), 5e-3);
    }

    @Test
    public void bingeOverMidnightIsOneDay() {
        song("s", "a", 1);
        for (int i = 0; i < 20; i++) {
            play("a" + i, "a", 1, 13 * HOUR - i * 6 * 60_000, 200, MusicJournal.END_FINISHED); // 23:00 – 0:54
        }
        assertEquals((3 + 0.8) / 11, model().placeTaste(1), 3e-3);
    }

    @Test
    public void likesAreNotLimited() {
        song("s", "a", 1);
        for (int i = 0; i < 20; i++) {
            events.add(new WaveModel.Event(WaveModel.LIKE, "a" + i, "a", 1, 0));
        }
        assertEquals(20.8 / 28, model().placeTaste(1), 1e-9);
    }

    private double rating(int listened, int duration, int end) {
        return WaveModel.Event.play("s", "a", 1, 1, NOW, listened * 1000L, duration * 1000L, end, false, 0).rating(WEIGHTS);
    }

    private void song(String key, String artist, long... places) {
        final int[] posts = new int[places.length];
        // far from each other
        Arrays.fill(posts, songs.size() * 1000);
        songs.add(new WaveModel.Song(key, artist, places, posts, 0));
    }

    private WaveModel.Event play(String song, String artist, long place, long ago, int seconds, int end) {
        final WaveModel.Event event = WaveModel.Event.play(song, artist, place, 1_000_000, NOW - ago, seconds * 1000L, LENGTH, end, false, 0);
        events.add(event);
        return event;
    }

    private WaveModel model() {
        final List<WaveModel.Event> given = new ArrayList<>(events);
        Collections.reverse(given); // the order must not matter
        return new WaveModel(new WaveModel.Library(songs, Collections.emptySet(), weights), given, excluded, NOW, TimeZone.getTimeZone("UTC"), weights);
    }
}
