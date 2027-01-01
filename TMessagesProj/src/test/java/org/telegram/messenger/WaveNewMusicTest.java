package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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

/** What version 4 of the formula has added to version 3: channels of forwarded posts, fresh posts and genres. */
public class WaveNewMusicTest {

    private static final long HOUR = 3600_000L, DAY = 24 * HOUR, LENGTH = 200_000;
    private static final long NOW = 20_000 * DAY + 20 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT, BEFORE = version3();
    private static final HashSet<Long> NONE = new HashSet<>();

    static WaveWeights version3() {
        final WaveWeights weights = WaveWeights.previous();
        weights.version = 3;
        weights.forwardedShare = 0;
        weights.similarShare = 0.5;
        weights.fresh = 0;
        weights.genreLikeness = 0;
        return weights;
    }

    private final ArrayList<WaveModel.Song> songs = new ArrayList<>();
    private final ArrayList<WaveModel.Event> events = new ArrayList<>();
    private final WaveModel.Excluded excluded = new WaveModel.Excluded();

    /* channels of forwarded posts */

    @Test
    public void oneForwardIsNotEnough() {
        assertEquals(Arrays.asList(3L, 2L), WaveChannels.rankForwarded(Arrays.asList(
            forward(1, "a", false), forward(1, "a", false), // the same song twice
            forward(2, "a", false), forward(2, "b", false),
            forward(3, "c", false), forward(3, "c", true)), WEIGHTS));
    }

    @Test
    public void forwardedTakeTheirPlacesAndNoMore() {
        final WaveChannels plan = plan(60, 40);
        final HashSet<Long> asked = askAll(plan, 50);
        assertEquals(WEIGHTS.similarChannels, asked.size());
        final ArrayList<Long> kept = plan.kept(NONE), forwarded = plan.keptForwarded(NONE);
        assertEquals(30, kept.size());
        assertEquals(10, forwarded.size());
        assertEquals(forwarded, kept.subList(20, 30));
        assertEquals(asked, new HashSet<>(kept));
    }

    @Test
    public void similarTakeTheFreePlaces() {
        final WaveChannels plan = plan(60, 3);
        askAll(plan, 50);
        assertEquals(3, plan.keptForwarded(NONE).size());
        assertEquals(30, plan.kept(NONE).size());
        final WaveChannels alone = plan(0, 40);
        askAll(alone, 50);
        assertEquals(10, alone.kept(NONE).size());
    }

    @Test
    public void triesAreLimited() {
        assertEquals(WEIGHTS.forwardedTries, askAll(plan(0, 100), 0).size());
        final HashSet<Long> asked = askAll(plan(200, 100), 0);
        assertEquals(WEIGHTS.similarTries, asked.size());
        asked.removeIf(channel -> channel < 1000);
        assertEquals(WEIGHTS.forwardedTries, asked.size()); // similar ones without music do not take their tries
    }

    @Test
    public void channelOfBothIsSimilar() {
        final WaveChannels plan = plan(5, 0);
        plan.startForwarded(Arrays.asList(100L, 101L, 500L), NOW);
        askAll(plan, 50);
        assertEquals(Collections.singletonList(500L), plan.keptForwarded(NONE));
        assertEquals(6, new HashSet<>(plan.kept(NONE)).size());
        assertEquals(6, plan.kept(NONE).size());
    }

    /** One that is similar, but not enough for the places that are sure, does not play twice. */
    @Test
    public void noChannelIsKeptTwice() {
        final WaveChannels plan = plan(60, 0);
        final ArrayList<Long> from = new ArrayList<>();
        for (long id = 100; id < 160; id++) {
            from.add(id);
        }
        plan.startForwarded(from, NOW);
        askAll(plan, 50);
        final ArrayList<Long> kept = plan.kept(NONE);
        assertEquals(30, kept.size());
        assertEquals(30, new HashSet<>(kept).size());
    }

    @Test
    public void bannedForwardedAreNeverAskedOrKept() {
        final WaveChannels plan = plan(0, 12);
        final HashSet<Long> banned = new HashSet<>(Arrays.asList(1000L, 1005L));
        for (WaveChannels.Request request; (request = plan.next(banned, NOW)) != null; ) {
            assertFalse(banned.contains(request.channel));
            plan.onTracks(request.channel, 50, NOW);
        }
        assertEquals(10, plan.keptForwarded(banned).size());
        assertTrue(Collections.disjoint(plan.kept(banned), banned));
        plan.pausedUntil = NOW + HOUR;
        assertNull(plan.next(NONE, NOW));
    }

    @Test
    public void forwardedAreChosenWeekly() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        assertTrue(plan.isForwardedDue(NOW));
        plan.startForwarded(Collections.emptyList(), NOW); // the library may not be read to the end
        assertFalse(plan.isForwardedDue(NOW + HOUR - 1));
        assertTrue(plan.isForwardedDue(NOW + HOUR));
        plan.startForwarded(Collections.singletonList(5L), NOW);
        assertFalse(plan.isForwardedDue(NOW + 7 * DAY - 1));
        assertTrue(plan.isForwardedDue(NOW + 7 * DAY));
        plan.startForwarded(Collections.singletonList(6L), NOW);
        assertEquals(Collections.singletonList(5L), plan.forgetLost());
    }

    @Test
    public void forwardedChannelIsTriedToo() {
        for (int i = 0; i < 3; i++) {
            final WaveModel.Event play = WaveModel.Event.play("s" + i, "a", 9, 0, NOW + i, 5_000, LENGTH, MusicJournal.END_SKIPPED, false, WaveModel.MODE_UNKNOWN);
            play.similar = play.forwarded = true;
            events.add(play);
        }
        assertEquals(Collections.singletonMap(9L, NOW + 2), WaveChannels.newRests(events, new HashMap<>(), WEIGHTS));
    }

    /* their part in the choice */

    @Test
    public void partsOfTheUnknown() {
        three(200, 100, 100);
        assertParts(20, 12, 8, WEIGHTS);
        assertParts(20, 20, 0, BEFORE);
    }

    @Test
    public void foreignOnesStandInForEachOther() {
        three(200, 0, 100);
        assertParts(20, 0, 20, WEIGHTS);
        songs.clear();
        three(200, 100, 0);
        assertParts(20, 20, 0, WEIGHTS);
        songs.clear();
        three(0, 100, 100);
        assertEquals(0, parts(WEIGHTS)[WaveModel.NEW]);
    }

    @Test
    public void forwardedPlayOnlyAsUnknown() {
        three(200, 100, 100);
        for (int mode : new int[]{WaveModel.MODE_USUAL, WaveModel.MODE_FAVORITE, WaveModel.MODE_FORGOTTEN}) {
            for (WaveModel.Song song : new WavePicker(model(WEIGHTS), mode, new Random(1)).next(40)) {
                assertFalse(song.similar);
            }
        }
    }

    @Test
    public void bansHoldOnEveryWay() {
        for (int i = 0; i < 300; i++) {
            final boolean own = i < 100, forwarded = i >= 200;
            songs.add(new WaveModel.Song("s" + i, "a" + i % 30, new long[]{(own ? 1 : forwarded ? 200 : 100) + i % 5}, new int[]{i}, 0, !own, false, forwarded, NOW - DAY, 1));
        }
        for (int i = 0; i < 30; i++) {
            events.add(new WaveModel.Event(WaveModel.LIKE, "x" + i, "a" + i, 0, 0));
            events.add(new WaveModel.Event(WaveModel.LIKE, "y" + i, "a" + i, 0, 0)); // everyone is loved, every post is fresh, every genre is the same
        }
        excluded.places.addAll(Arrays.asList(1L, 101L, 201L));
        excluded.artists.add("a7");
        excluded.songs.addAll(Arrays.asList("s2", "s103", "s204"));
        for (WaveWeights weights : new WaveWeights[]{WEIGHTS, BEFORE}) {
            for (int seed = 0; seed < 5; seed++) {
                final List<WaveModel.Song> chosen = new WavePicker(model(weights), WaveModel.MODE_UNKNOWN, new Random(seed)).next(300);
                assertTrue(chosen.size() > 100);
                for (WaveModel.Song song : chosen) {
                    assertFalse(excluded.places.contains(song.places[0]) || excluded.artists.contains(song.artist) || excluded.songs.contains(song.key));
                    assertTrue(weights == WEIGHTS || !song.forwarded);
                }
            }
        }
    }

    /** The formula before knows nothing of these channels: neither their songs nor that the own ones are there too. */
    @Test
    public void formulaBeforeIsAsItWas() {
        final Random random = new Random(3);
        final ArrayList<WaveModel.Song> plain = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            final String artist = "a" + random.nextInt(40);
            final long place = 1 + random.nextInt(6);
            plain.add(new WaveModel.Song("s" + i, artist, new long[]{place}, new int[]{i}, i));
            songs.add(new WaveModel.Song("s" + i, artist, i % 3 == 0 ? new long[]{place, 50} : new long[]{place}, i % 3 == 0 ? new int[]{i, i} : new int[]{i}, i, false, false, false, NOW - DAY, 1L << i % 5));
            if (i % 4 == 0) {
                events.add(play("s" + i, artist, place, i * HOUR));
            }
        }
        for (int i = 0; i < 20; i++) {
            songs.add(new WaveModel.Song("f" + i, "a" + i, new long[]{50}, new int[]{i}, 0, true, false, true, NOW - DAY, 1));
        }
        final WaveModel now = model(BEFORE);
        final WaveModel was = new WaveModel(new WaveModel.Library(plain, NONE, BEFORE), events, excluded, NOW, TimeZone.getTimeZone("UTC"), BEFORE);
        for (int i = 0; i < 300; i++) {
            assertEquals(was.score(i), now.score(now.indexOf("s" + i)), 1e-9);
        }
        assertEquals(-1, now.indexOf("f1"));
        assertTrue(model(WEIGHTS).indexOf("f1") >= 0);
    }


    /* fresh posts */

    @Test
    public void freshnessGoesDownInTwoWeeks() {
        loved("a");
        final double old = scoreAt(100);
        assertEquals(0.3, scoreAt(0) - old, 1e-6);
        assertEquals(0.15, scoreAt(7) - old, 1e-6);
        assertEquals(0.3 / 14, scoreAt(13) - old, 1e-6);
        assertEquals(0, scoreAt(14) - old, 1e-6);
        assertEquals(0.3, scoreAt(-1) - old, 1e-6); // the clock of the phone is late
    }

    private double scoreAt(int days) {
        songs.clear();
        fresh("s", "a", NOW - days * DAY);
        return model(WEIGHTS).score(0);
    }

    @Test
    public void onlyLovedArtistsAndUnheardSongs() {
        loved("a");
        events.add(new WaveModel.Event(WaveModel.LIKE, "l", "once", 0, 0)); // one like says too little
        for (int i = 0; i < 6; i++) { // listened to and skipped as often
            final WaveModel.Event skip = WaveModel.Event.play("k" + i, "so-so", 0, 0, NOW - (i + 2) * DAY, i % 2 == 0 ? 5_000 : LENGTH, LENGTH, i % 2 == 0 ? MusicJournal.END_SKIPPED : MusicJournal.END_FINISHED, false, 0);
            events.add(skip);
        }
        events.add(play("heard", "a", 1, 2 * DAY));
        fresh("new", "a", NOW - DAY);
        fresh("heard", "a", NOW - DAY);
        fresh("first", "once", NOW - DAY);
        fresh("second", "so-so", NOW - DAY);
        fresh("unknown", "b", NOW - DAY);
        fresh("undated", "a", 0);
        final WaveModel model = model(WEIGHTS);
        for (int i = 0; i < songs.size(); i++) {
            assertEquals(songs.get(i).key.toString(), i == 0, model.isFresh(i));
        }
        assertEquals(WaveModel.REASON_FRESH, model.reason(0));
        assertEquals(WaveModel.REASON_NEW, model.reason(2));
        assertFalse(model(BEFORE).isFresh(0));
        assertEquals(WaveModel.REASON_NEW, model(BEFORE).reason(0));
    }

    @Test
    public void channelIsNamedBeforeFreshness() {
        loved("a");
        songs.add(new WaveModel.Song("f", "a", new long[]{50}, new int[]{1}, 0, true, false, true, NOW, 0));
        songs.add(new WaveModel.Song("s", "a", new long[]{60}, new int[]{1}, 0, true, false, false, NOW, 0));
        final WaveModel model = model(WEIGHTS);
        assertTrue(model.isFresh(0) && model.isFresh(1));
        assertEquals(WaveModel.REASON_FORWARDED, model.reason(0));
        assertEquals(WaveModel.REASON_SIMILAR, model.reason(1));
    }

    @Test
    public void reasonOfFreshnessEndsWhenItIsSmall() {
        loved("a");
        fresh("s9", "a", NOW - 9 * DAY);
        fresh("s10", "a", NOW - 10 * DAY);
        final WaveModel model = model(WEIGHTS);
        assertEquals(WaveModel.REASON_FRESH, model.reason(0));
        assertEquals(WaveModel.REASON_NEW, model.reason(1));
    }

    /** An old song that is posted again: its file, the post it was forwarded from or another copy tells how old it is. */
    @Test
    public void repostIsNotFresh() {
        assertEquals(100_000, WaveModel.Song.earliest(0, 500, 0, 100));
        assertEquals(50_000, WaveModel.Song.earliest(100_000, 500, 50, 400));
        assertEquals(100_000, WaveModel.Song.earliest(100_000, 0, 0, 0));
        assertEquals(0, WaveModel.Song.earliest(0, 0));
    }

    /* genres */

    @Test
    public void hashtags() {
        final long rock = genres("#rock");
        assertEquals(1, Long.bitCount(rock));
        for (String same : new String[]{"#рок", "#Rock", "#РОК", "#rock_music", "#rockmusic", "#рокмузыка", "#rock@some_channel"}) {
            assertEquals(same, rock, genres(same));
        }
        assertEquals(genres("#hiphop"), genres("#hip_hop"));
        assertEquals(genres("#hiphop"), genres("#рэп"));
        assertEquals(genres("#rnb"), genres("#рнб"));
        assertEquals(genres("#dnb"), genres("#drum_and_bass"));
        assertEquals(genres("#lofi"), genres("#lo_fi"));
        assertEquals(genres("#indie", "#rock"), genres("#indierock"));
        for (String other : new String[]{"#реклама", "#ad", "#my_channel", "#rockchannel", "#2024", "#music", "#музыка", "#", "", "#sad", "#rocket"}) {
            assertEquals(other, 0, genres(other));
        }
        assertEquals(rock, genres("#rock", "#реклама"));
        assertEquals(4, Long.bitCount(genres("#rock", "#pop", "#jazz", "#blues")));
        assertEquals(0, genres("#rock", "#pop", "#jazz", "#blues", "#folk")); // names everything
        assertEquals(40, WaveGenres.COUNT);
    }

    @Test
    public void textOfAnAlbumIsForAllItsTracks() {
        final WaveGenres.Albums albums = new WaveGenres.Albums();
        final long rock = genres("#rock"), jazz = genres("#jazz");
        albums.add(7, rock);
        albums.add(7, 0);
        albums.add(0, jazz);
        assertEquals(rock, albums.of(7, 0));
        assertEquals(jazz, albums.of(7, jazz)); // its own text is better
        assertEquals(0, albums.of(8, 0));
        assertEquals(0, albums.of(0, 0));
    }

    @Test
    public void sameGenreMakesArtistsAlike() {
        final long rock = genres("#rock"), jazz = genres("#jazz");
        tagged("a", 1, rock);
        tagged("b", 2, rock);
        tagged("c", 3, rock | jazz);
        tagged("d", 4, jazz);
        tagged("e", 5, 0);
        final WaveModel.Library library = library(WEIGHTS);
        assertEquals(0.3, library.likeness("a", "b"), 1e-6);
        assertEquals(0.3, library.likeness("b", "a"), 1e-6);
        assertEquals(0, library.likeness("a", "c"), 0); // a half is not enough by itself
        assertEquals(0, library.likeness("a", "d"), 0);
        assertEquals(0, library.likeness("a", "e"), 0);
        assertEquals(0, library(BEFORE).likeness("a", "b"), 0);
    }

    @Test
    public void genreOfManySaysLess() {
        for (int i = 0; i < 79; i++) {
            tagged("a" + i, 1 + i, 1);
            if (i == 39) {
                assertEquals(0.3 * Math.sqrt(0.5), library(WEIGHTS).likeness("a0", "a1"), 1e-6);
            }
        }
        assertTrue(library(WEIGHTS).likeness("a0", "a1") > 0.15);
        tagged("a79", 80, 1);
        tagged("a80", 81, 1);
        assertEquals(0, library(WEIGHTS).likeness("a0", "a1"), 0);
    }

    @Test
    public void genresNeverTakeLikenessAway() {
        final Random random = new Random(5);
        for (int i = 0; i < 600; i++) {
            tagged("a" + random.nextInt(60), 1 + random.nextInt(12), random.nextInt(3) == 0 ? 1L << random.nextInt(6) : 0);
        }
        final WaveModel.Library before = library(BEFORE), now = library(WEIGHTS);
        for (int i = 0; i < 60; i++) {
            for (int j = 0; j < 60; j++) {
                final double was = before.likeness("a" + i, "a" + j), is = now.likeness("a" + i, "a" + j);
                assertEquals(is, now.likeness("a" + j, "a" + i), 1e-6);
                assertTrue(is >= was - 1e-6 && is <= 1);
            }
        }
    }

    /** On this computer, not on a phone. Every third post has genres, and a few genres are of most artists. */
    @Test
    public void tenThousandSongsWithGenres() {
        final Random random = new Random(8);
        final int foreign = WEIGHTS.similarChannels * WEIGHTS.similarTracks;
        for (int i = 0; i < 10_000 + foreign; i++) {
            final boolean own = i < 10_000;
            final long genres = random.nextInt(3) != 0 ? 0 : 1L << (int) (random.nextDouble() * random.nextDouble() * WaveGenres.COUNT) | 1L << random.nextInt(WaveGenres.COUNT);
            songs.add(new WaveModel.Song("s" + i, "a" + random.nextInt(own ? 2_500 : 4_000), new long[]{own ? 1 + random.nextInt(60) : 100 + i % 30}, new int[]{i}, i,
                !own, false, !own && i % 30 >= 20, NOW - random.nextInt(1000) * DAY, genres));
        }
        for (int i = 0; i < 10_000; i++) {
            final WaveModel.Song song = songs.get(random.nextInt(songs.size()));
            events.add(WaveModel.Event.play(song.key, song.artist, song.places[0], 0, NOW - (10_000 - i) * 50 * 60_000L, random.nextInt((int) LENGTH), LENGTH, MusicJournal.END_SKIPPED, false, i % 5));
        }
        for (WaveWeights weights : new WaveWeights[]{WEIGHTS, BEFORE}) {
            long start = System.nanoTime();
            final WaveModel.Library library = library(weights);
            final double made = (System.nanoTime() - start) / 1e6;
            final double[] times = new double[25];
            for (int i = 0; i < times.length; i++) {
                start = System.nanoTime();
                final WaveModel model = new WaveModel(library, events, excluded, NOW + i, TimeZone.getTimeZone("UTC"), weights);
                assertEquals(9, new WavePicker(model, WaveModel.MODE_UNKNOWN, new Random(i)).next(9).size());
                times[i] = (System.nanoTime() - start) / 1e6;
            }
            final double first = times[0];
            Arrays.sort(times);
            System.out.printf("formula %d, 10 000 songs and %d foreign on the computer: library %.0f ms, %.0f ms at first, then %.1f ms median, %.1f ms worst%n", weights.version, foreign, made, first, times[times.length / 2], times[times.length - 1]);
            assertTrue(times[times.length / 2] < 1000); // only against a wrong turn: the goal is measured on the phone
        }
    }

    /* made up music */

    private static long genres(String... hashtags) {
        return WaveGenres.of(Arrays.asList(hashtags));
    }

    private static WaveChannels.Forward forward(long channel, String song, boolean kept) {
        return new WaveChannels.Forward(channel, song, kept);
    }

    /** Similar channels from 100 on, those of forwarded posts from 1000 on. */
    private static WaveChannels plan(int similar, int forwarded) {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        final ArrayList<Long> seeds = new ArrayList<>();
        for (long seed = 1; seed <= 10; seed++) {
            seeds.add(seed);
        }
        plan.start(seeds, NOW);
        for (int seed = 0; seed < 10; seed++) {
            final ArrayList<Long> found = new ArrayList<>();
            for (int i = seed; i < similar; i += 10) {
                found.add(100L + i);
            }
            plan.onSimilar(seed + 1, found, NOW);
        }
        final ArrayList<Long> from = new ArrayList<>();
        for (int i = 0; i < forwarded; i++) {
            from.add(1000L + i);
        }
        plan.startForwarded(from, NOW);
        return plan;
    }

    private static HashSet<Long> askAll(WaveChannels plan, int tracks) {
        final HashSet<Long> asked = new HashSet<>();
        for (WaveChannels.Request request; (request = plan.next(NONE, NOW)) != null; ) {
            assertFalse(request.similar);
            assertTrue(asked.add(request.channel));
            plan.onTracks(request.channel, tracks, NOW);
        }
        return asked;
    }

    private void three(int own, int similar, int forwarded) {
        for (int i = 0; i < own + similar + forwarded; i++) {
            final int kind = i < own ? 0 : i < own + similar ? 1 : 2;
            songs.add(new WaveModel.Song("s" + i, "a" + kind + "-" + i % 50, new long[]{kind * 100 + 1 + i % 5}, new int[]{i}, i, kind > 0, false, kind == 2, 0, 0));
        }
    }

    private int[] parts(WaveWeights weights) {
        final WaveModel model = model(weights);
        final int[] result = new int[5];
        for (WaveModel.Song song : new WavePicker(model, WaveModel.MODE_UNKNOWN, new Random(1)).next(40)) {
            result[model.group(model.indexOf(song.key))]++;
        }
        return result;
    }

    private void assertParts(int own, int similar, int forwarded, WaveWeights weights) {
        final int[] parts = parts(weights);
        assertEquals(own, parts[WaveModel.NEW], 1);
        assertEquals(similar, parts[WaveModel.SIMILAR], 1);
        assertEquals(forwarded, parts[WaveModel.FORWARDED], forwarded == 0 ? 0 : 1);
    }

    private void loved(String artist) {
        for (int i = 0; i < 3; i++) {
            events.add(play("loved" + i, artist, 0, (i + 2) * DAY));
        }
    }

    private void fresh(String key, String artist, long first) {
        songs.add(new WaveModel.Song(key, artist, new long[]{1}, new int[]{songs.size() * 1000}, NOW, false, false, false, first, 0));
    }

    private void tagged(String artist, long place, long genres) {
        songs.add(new WaveModel.Song("s" + songs.size(), artist, new long[]{place}, new int[]{songs.size() * 1000}, 0, false, false, false, 0, genres));
    }

    private static WaveModel.Event play(String song, String artist, long place, long ago) {
        return WaveModel.Event.play(song, artist, place, 1_000_000, NOW - ago, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, 0);
    }

    private WaveModel.Library library(WaveWeights weights) {
        return new WaveModel.Library(songs, NONE, weights);
    }

    private WaveModel model(WaveWeights weights) {
        return new WaveModel(library(weights), events, excluded, NOW, TimeZone.getTimeZone("UTC"), weights);
    }
}
