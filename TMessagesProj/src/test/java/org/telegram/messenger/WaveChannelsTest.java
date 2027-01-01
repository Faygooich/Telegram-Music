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
import java.util.Map;
import java.util.Random;
import java.util.TimeZone;

public class WaveChannelsTest {

    private static final long MINUTE = 60_000L, HOUR = 60 * MINUTE, DAY = 24 * HOUR, LENGTH = 200_000;
    private static final long NOW = 20_000 * DAY + 12 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT;
    private static final HashSet<Long> NONE = new HashSet<>();

    private final ArrayList<WaveModel.Event> plays = new ArrayList<>();
    private final HashMap<Long, Long> rests = new HashMap<>();

    /* the trial */

    @Test
    public void restsAfterThreeSkips() {
        play(1, 0, 5_000, MusicJournal.END_SKIPPED);
        play(1, 1, 5_000, MusicJournal.END_SKIPPED);
        assertTrue(newRests().isEmpty());
        play(1, 2, 60_000, MusicJournal.END_DISLIKED); // however long it played
        assertEquals(Collections.singletonMap(1L, NOW + 2 * MINUTE), newRests());
    }

    @Test
    public void oneGoodTrackPassesTheTrial() {
        play(1, 0, 5_000, MusicJournal.END_SKIPPED);
        play(1, 1, 80_000, MusicJournal.END_SKIPPED); // not at once
        for (int i = 2; i < 10; i++) {
            play(1, i, 5_000, MusicJournal.END_SKIPPED);
        }
        assertTrue(newRests().isEmpty());
    }

    @Test
    public void whatSaysNothingIsNotCounted() {
        play(1, 0, 5_000, MusicJournal.END_SKIPPED);
        play(1, 1, 5_000, MusicJournal.END_LEFT); // "previous", or a dislike that was taken back
        play(1, 2, 5_000, MusicJournal.END_STOPPED);
        play(1, 3, 5_000, MusicJournal.END_NONE);
        play(1, 4, 5_000, MusicJournal.END_SKIPPED);
        assertTrue(newRests().isEmpty());
        play(1, 5, 5_000, MusicJournal.END_SKIPPED);
        assertEquals(Collections.singletonMap(1L, NOW + 5 * MINUTE), newRests());
    }

    @Test
    public void channelsAreTriedApartAndOwnOnesNever() {
        for (int i = 0; i < 3; i++) {
            play(1 + i % 2, i, 5_000, MusicJournal.END_SKIPPED);
            play(7, i, 5_000, MusicJournal.END_SKIPPED).similar = false;
        }
        assertTrue(newRests().isEmpty());
    }

    @Test
    public void restEndsInAMonth() {
        assertFalse(WaveChannels.isResting(null, NOW, WEIGHTS));
        assertTrue(WaveChannels.isResting(NOW, NOW, WEIGHTS));
        assertTrue(WaveChannels.isResting(NOW, NOW + 30 * DAY - 1, WEIGHTS));
        assertFalse(WaveChannels.isResting(NOW, NOW + 30 * DAY, WEIGHTS));
    }

    @Test
    public void triedAnewAfterTheRest() {
        for (int i = 0; i < 3; i++) {
            play(1, i, 5_000, MusicJournal.END_SKIPPED);
        }
        rests.putAll(newRests());
        assertTrue(newRests().isEmpty()); // known already
        final int month = 31 * 24 * 60;
        play(1, month, 5_000, MusicJournal.END_SKIPPED);
        play(1, month + 1, 5_000, MusicJournal.END_SKIPPED);
        assertTrue(newRests().isEmpty());
        play(1, month + 2, 5_000, MusicJournal.END_SKIPPED);
        assertEquals(Collections.singletonMap(1L, NOW + (month + 2) * MINUTE), newRests());
    }

    /* channels of the chosen genres */

    @Test
    public void startersAreAskedFirst() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        assertFalse(plan.isStarting(NONE, NOW));
        assertTrue(plan.setStarters(Arrays.asList("first", "gone", "second")));
        assertFalse(plan.setStarters(Arrays.asList("first", "gone", "second")));
        assertTrue(plan.isStarting(NONE, NOW));
        assertFalse(plan.isDue(NOW)); // it is not known yet what to look for similar ones from
        assertEquals("first", plan.next(NONE, NOW).name);
        plan.onNamed("first", -1L);
        assertRequest(plan.next(NONE, NOW), false, -1); // the tracks at once
        assertTrue(plan.isStarting(NONE, NOW));
        plan.onTracks(-1, 5, NOW);
        assertFalse(plan.isStarting(NONE, NOW));
        assertEquals("gone", plan.next(NONE, NOW).name);
        plan.onNamed("gone", null);
        assertEquals("second", plan.next(NONE, NOW).name);
        plan.onNamed("second", -2L);
        plan.onTracks(-2, 0, NOW); // no music there
        assertEquals(Arrays.asList(-1L, -2L), plan.starterIds());
        assertTrue(plan.isDue(NOW));
        assertEquals(Arrays.asList(-7L, -1L), plan.withStarters(Collections.singletonList(-7L)));
        assertEquals(Collections.singletonList(-1L), plan.withStarters(new ArrayList<>()));
    }

    @Test
    public void nothingToWaitFor() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        plan.setStarters(Arrays.asList("first", "second"));
        plan.onNamed("first", null);
        plan.onNamed("second", -2L);
        assertTrue(plan.isStarting(NONE, NOW));
        assertFalse(plan.isStarting(Collections.singleton(-2L), NOW)); // the user has taken it out of the wave
        plan.onTracks(-2, 0, NOW);
        assertFalse(plan.isStarting(NONE, NOW));
    }

    @Test
    public void otherGenresKeepWhatIsKnown() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        plan.setStarters(Arrays.asList("first", "second"));
        plan.onNamed("first", -1L);
        plan.onNamed("second", -2L);
        plan.onTracks(-1, 5, NOW);
        plan.onTracks(-2, 5, NOW);
        plan.setStarters(Arrays.asList("third", "second"));
        assertEquals(Collections.singletonList(-2L), plan.starterIds());
        assertEquals("third", plan.next(NONE, NOW).name);
        assertEquals(Collections.singletonList(-1L), plan.forgetLost());
        plan.onNamed("first", -1L); // a late answer
        assertEquals(Collections.singletonList(-2L), plan.starterIds());
        plan.setStarters(new ArrayList<>());
        assertEquals(Collections.singletonList(-2L), plan.forgetLost());
    }

    /* what to ask for */

    @Test
    public void asksChannelsThenTracks() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        assertTrue(plan.isDue(NOW));
        assertNull(plan.next(NONE, NOW));
        plan.start(Arrays.asList(1L, 2L), NOW);
        assertFalse(plan.isDue(NOW));
        assertRequest(plan.next(NONE, NOW), true, 1);
        plan.onSimilar(1, Arrays.asList(11L, 12L), NOW);
        assertRequest(plan.next(NONE, NOW), true, 2);
        plan.onSimilar(2, Arrays.asList(13L, 12L), NOW);
        assertRequest(plan.next(NONE, NOW), false, 12); // found from both
        plan.onTracks(12, 0, NOW); // no music there
        assertRequest(plan.next(NONE, NOW), false, 11);
        plan.onTracks(11, 50, NOW);
        assertRequest(plan.next(NONE, NOW), false, 13);
        plan.onTracks(13, 7, NOW);
        assertNull(plan.next(NONE, NOW));
        assertEquals(Arrays.asList(11L, 13L), plan.kept(NONE));
        // in a week those with music are asked again, and the channels are chosen anew
        assertNull(plan.next(NONE, NOW + 7 * DAY - 1));
        assertRequest(plan.next(NONE, NOW + 7 * DAY), false, 11);
        assertTrue(plan.isDue(NOW + 7 * DAY));
    }

    @Test
    public void emptyAnswer() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        plan.start(Collections.emptyList(), NOW); // nothing to look from: may be tried at any time
        assertTrue(plan.isDue(NOW));
        plan.start(Arrays.asList(1L, 2L), NOW);
        plan.onSimilar(1, Collections.emptyList(), NOW);
        plan.onSimilar(2, null, NOW);
        assertNull(plan.next(NONE, NOW));
        assertTrue(plan.kept(NONE).isEmpty());
        assertFalse(plan.isDue(NOW + DAY));
    }

    @Test
    public void serverRefuses() {
        assertEquals(HOUR, WaveChannels.pauseAfter(420, "FLOOD_WAIT_30", WEIGHTS));
        assertEquals(7200_000, WaveChannels.pauseAfter(420, "FLOOD_WAIT_7200", WEIGHTS));
        assertEquals(7200_000, WaveChannels.pauseAfter(420, "FLOOD_PREMIUM_WAIT_7200", WEIGHTS));
        assertEquals(HOUR, WaveChannels.pauseAfter(420, "FLOOD_WAIT_", WEIGHTS));
        assertEquals(HOUR, WaveChannels.pauseAfter(500, null, WEIGHTS));
        assertEquals(0, WaveChannels.pauseAfter(400, "CHANNEL_PRIVATE", WEIGHTS)); // only this channel
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        plan.start(Collections.singletonList(1L), NOW);
        plan.onSimilar(1, Arrays.asList(11L, 12L), NOW);
        plan.onTracks(11, 50, NOW);
        plan.pausedUntil = NOW + HOUR;
        assertNull(plan.next(NONE, NOW));
        assertEquals(Collections.singletonList(11L), plan.kept(NONE)); // what is there plays on
        assertFalse(plan.isDue(NOW + HOUR - 1));
        assertRequest(plan.next(NONE, NOW + HOUR), false, 12);
    }

    @Test
    public void bannedChannelIsReplaced() {
        final WaveChannels plan = plan(40);
        int asked = 0;
        for (WaveChannels.Request request; (request = plan.next(NONE, NOW)) != null; asked++) {
            plan.onTracks(request.channel, 50, NOW);
        }
        assertEquals(WEIGHTS.similarChannels, asked);
        final ArrayList<Long> kept = plan.kept(NONE);
        assertEquals(WEIGHTS.similarChannels, kept.size());
        final HashSet<Long> banned = new HashSet<>(Collections.singleton(kept.get(3)));
        assertFalse(plan.kept(banned).contains(kept.get(3)));
        final WaveChannels.Request next = plan.next(banned, NOW);
        assertFalse(next.similar);
        assertFalse(kept.contains(next.channel));
        plan.onTracks(next.channel, 50, NOW);
        assertEquals(WEIGHTS.similarChannels, plan.kept(banned).size());
        assertEquals(kept, plan.kept(NONE)); // it comes back to its place
    }

    @Test
    public void givesUpWhenThereIsNoMusic() {
        final WaveChannels plan = plan(200);
        int asked = 0;
        for (WaveChannels.Request request; (request = plan.next(NONE, NOW)) != null; asked++) {
            plan.onTracks(request.channel, 0, NOW);
        }
        assertEquals(WEIGHTS.similarTries, asked);
    }

    /** What was found plays until all the new channels are asked about, and only then is forgotten. */
    @Test
    public void newRoundKeepsTheOldOnes() {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        plan.start(Collections.singletonList(1L), NOW);
        plan.onSimilar(1, Collections.singletonList(11L), NOW);
        plan.onTracks(11, 50, NOW);
        plan.start(Arrays.asList(2L, 3L), NOW + 7 * DAY);
        plan.onSimilar(2, Collections.singletonList(12L), NOW + 7 * DAY);
        assertEquals(Collections.singletonList(11L), plan.kept(NONE));
        plan.onSimilar(3, Collections.emptyList(), NOW + 7 * DAY);
        assertEquals(Collections.singletonList(11L), plan.forgetLost());
        assertEquals(Collections.singleton(12L), plan.channels.keySet());
    }

    @Test
    public void looksFromTheBestLiked() {
        final ArrayList<WaveModel.Song> songs = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            songs.add(new WaveModel.Song("s" + i, "a" + i, new long[]{1 + i % 15}, new int[1], 0));
        }
        songs.add(new WaveModel.Song("more", "more", new long[]{9}, new int[1], 0));
        final WaveModel.Event heard = WaveModel.Event.play("s4", "a4", 5, 0, NOW - HOUR, LENGTH, LENGTH, MusicJournal.END_FINISHED, false, 0);
        final WaveModel model = new WaveModel(new WaveModel.Library(songs, NONE, WEIGHTS), Collections.singletonList(heard), new WaveModel.Excluded(), NOW, TimeZone.getTimeZone("UTC"), WEIGHTS);
        final ArrayList<Long> all = new ArrayList<>();
        for (long channel = 1; channel <= 20; channel++) { // the last ones have no songs
            all.add(channel);
        }
        final ArrayList<Long> seeds = WaveChannels.seeds(model, all, WEIGHTS);
        assertEquals(WEIGHTS.similarSeeds, seeds.size());
        assertEquals(Arrays.asList(5L, 9L, 1L), seeds.subList(0, 3));
        assertTrue(WaveChannels.seeds(model, Arrays.asList(16L, 17L), WEIGHTS).isEmpty());
    }

    private WaveChannels plan(int channels) {
        final WaveChannels plan = new WaveChannels(WEIGHTS);
        final ArrayList<Long> seeds = new ArrayList<>();
        for (long seed = 1; seed <= 10; seed++) {
            seeds.add(seed);
        }
        plan.start(seeds, NOW);
        for (int seed = 0; seed < 10; seed++) {
            final List<Long> found = new ArrayList<>();
            for (int i = seed; i < channels; i += 10) {
                found.add(100L + i);
            }
            plan.onSimilar(seed + 1, found, NOW);
        }
        return plan;
    }

    private static void assertRequest(WaveChannels.Request request, boolean similar, long channel) {
        assertEquals(similar, request.similar);
        assertEquals(channel, request.channel);
    }

    private WaveModel.Event play(long channel, int minute, long listened, int end) {
        final WaveModel.Event event = WaveModel.Event.play("s" + plays.size(), "a", channel, 0, NOW + minute * MINUTE, listened, LENGTH, end, false, WaveModel.MODE_UNKNOWN);
        event.similar = true;
        plays.add(event);
        return event;
    }

    private Map<Long, Long> newRests() {
        return WaveChannels.newRests(plays, rests, WEIGHTS);
    }

    /* in the choice */

    private static ArrayList<WaveModel.Song> library(int own, int similar) {
        final ArrayList<WaveModel.Song> songs = new ArrayList<>();
        for (int i = 0; i < own + similar; i++) {
            songs.add(i < own ? new WaveModel.Song("s" + i, "a" + i % 50, new long[]{1 + i % 7}, new int[]{i}, i)
                : new WaveModel.Song("s" + i, "b" + i % 50, new long[]{100 + i % 5}, new int[]{i}, i, true));
        }
        return songs;
    }

    private static WaveModel model(List<WaveModel.Song> songs, List<WaveModel.Event> events, WaveModel.Excluded excluded) {
        return new WaveModel(new WaveModel.Library(songs, NONE, WEIGHTS), events, excluded, NOW, TimeZone.getTimeZone("UTC"), WEIGHTS);
    }

    private static int similarOf(List<WaveModel.Song> chosen) {
        int count = 0;
        for (WaveModel.Song song : chosen) {
            count += song.similar ? 1 : 0;
        }
        return count;
    }

    /** Even when the own ones are liked much more. */
    @Test
    public void halfOfTheUnknown() {
        final ArrayList<WaveModel.Event> likes = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            likes.add(new WaveModel.Event(WaveModel.LIKE, "s" + i, "a" + i, 1 + i % 7, 0));
        }
        final WaveModel model = model(library(400, 100), likes, new WaveModel.Excluded());
        assertEquals(20, similarOf(new WavePicker(model, WaveModel.MODE_UNKNOWN, new Random(1)).next(40)), 1);
        for (int mode : new int[]{WaveModel.MODE_USUAL, WaveModel.MODE_FAVORITE, WaveModel.MODE_FORGOTTEN}) {
            assertEquals(0, similarOf(new WavePicker(model, mode, new Random(1)).next(40)));
        }
    }

    @Test
    public void partsStandInForEachOther() {
        assertEquals(20, similarOf(new WavePicker(model(library(0, 100), plays, new WaveModel.Excluded()), WaveModel.MODE_UNKNOWN, new Random(1)).next(20)));
        final ArrayList<WaveModel.Song> chosen = new WavePicker(model(library(100, 0), plays, new WaveModel.Excluded()), WaveModel.MODE_UNKNOWN, new Random(1)).next(20);
        assertEquals(20, chosen.size());
        assertEquals(0, similarOf(chosen));
    }

    @Test
    public void bansHoldForSimilar() {
        final WaveModel.Excluded excluded = new WaveModel.Excluded();
        excluded.places.add(101L);
        excluded.artists.add("b2");
        excluded.songs.add("s403");
        final List<WaveModel.Song> chosen = new WavePicker(model(library(400, 100), plays, excluded), WaveModel.MODE_UNKNOWN, new Random(2)).next(300);
        assertTrue(similarOf(chosen) > 50);
        for (WaveModel.Song song : chosen) {
            assertFalse(song.places[0] == 101 || "b2".equals(song.artist) || "s403".equals(song.key));
        }
    }

    /** Plays of similar channels do not change how much is new in the usual wave; other new ones do. */
    @Test
    public void usualShareOfNewStays() {
        for (int i = 0; i < 5; i++) {
            play(100, i - 100, 5_000, MusicJournal.END_SKIPPED);
        }
        final double before = model(library(50, 0), new ArrayList<>(), new WaveModel.Excluded()).newShare();
        assertEquals(before, model(library(50, 0), plays, new WaveModel.Excluded()).newShare(), 0);
        for (WaveModel.Event play : plays) {
            play.similar = false;
        }
        assertTrue(model(library(50, 0), plays, new WaveModel.Excluded()).newShare() < before);
    }

    /** On this computer, not on a phone: as many tracks of similar channels as there may be. */
    @Test
    public void tenThousandSongsAndSimilar() {
        final Random random = new Random(8);
        final ArrayList<WaveModel.Song> songs = new ArrayList<>();
        final int similar = WEIGHTS.similarChannels * WEIGHTS.similarTracks;
        for (int i = 0; i < 10_000 + similar; i++) {
            final boolean own = i < 10_000;
            songs.add(new WaveModel.Song("s" + i, "a" + random.nextInt(own ? 2_500 : 4_000), new long[]{own ? 1 + random.nextInt(60) : 100 + i % 30}, new int[]{i}, i, !own));
        }
        final ArrayList<WaveModel.Event> events = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            final WaveModel.Song song = songs.get((int) (songs.size() * Math.pow(random.nextDouble(), 2)));
            final WaveModel.Event event = WaveModel.Event.play(song.key, song.artist, song.places[0], 0, NOW - (10_000 - i) * 50 * MINUTE, random.nextInt((int) LENGTH), LENGTH,
                random.nextBoolean() ? MusicJournal.END_FINISHED : MusicJournal.END_SKIPPED, false, WaveModel.MODE_UNKNOWN);
            event.similar = song.similar;
            events.add(event);
        }
        final WaveModel.Library library = new WaveModel.Library(songs, NONE, WEIGHTS);
        final double[] times = new double[25];
        for (int i = 0; i < times.length; i++) {
            final long start = System.nanoTime();
            WaveChannels.newRests(events, rests, WEIGHTS);
            final WaveModel model = new WaveModel(library, events, new WaveModel.Excluded(), NOW + i, TimeZone.getTimeZone("UTC"), WEIGHTS);
            assertEquals(9, new WavePicker(model, WaveModel.MODE_UNKNOWN, new Random(i)).next(9).size());
            times[i] = (System.nanoTime() - start) / 1e6;
        }
        final double first = times[0];
        Arrays.sort(times);
        System.out.printf("wave: 10 000 songs and %d similar on the computer: %.0f ms at first, then %.1f ms median, %.1f ms worst%n", similar, first, times[times.length / 2], times[times.length - 1]);
        assertTrue(times[times.length / 2] < 1000); // only against a wrong turn: the goal is measured on the phone
    }
}
