package org.telegram.messenger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;

/** The wave without the network, its reserve, sessions of two formulas, and silence at the ends of the tracks. */
public class WaveOfflineTest {

    private static final long MINUTE = 60_000, HOUR = 60 * MINUTE, DAY = 24 * HOUR, MB = 1024 * 1024;
    private static final long NOW = 20_000 * DAY + 20 * HOUR;
    private static final WaveWeights WEIGHTS = WaveWeights.CURRENT;

    /* what plays without the network */

    private static int copyOf(boolean[] hidden, boolean[] onPhone, boolean offline) {
        return WaveFiles.copyOf(hidden.length, i -> hidden[i], i -> onPhone[i], offline);
    }

    @Test
    public void copyOnPhoneGoesFirst() {
        final boolean[] none = new boolean[3], last = {false, false, true};
        assertEquals(0, copyOf(none, none, false));
        assertEquals(2, copyOf(none, last, false));
        assertEquals(2, copyOf(none, last, true));
        assertEquals(-1, copyOf(none, none, true));
        assertEquals(-1, copyOf(new boolean[0], new boolean[0], false));
    }

    @Test
    public void hiddenCopyNeverPlays() {
        final boolean[] first = {true, false}, both = {true, true};
        assertEquals(1, copyOf(first, first, false));
        assertEquals(-1, copyOf(first, first, true)); // the only file is of a hidden channel
        assertEquals(1, copyOf(first, both, true));
        assertEquals(-1, copyOf(both, both, true));
        assertEquals(-1, copyOf(both, both, false));
    }

    /** As the wave does it: a song without a playable copy is kept out, in every mode and with a seed. */
    @Test
    public void onlyDownloadedPlaysOffline() {
        final ArrayList<WaveModel.Song> songs = new ArrayList<>();
        final WaveModel.Excluded excluded = new WaveModel.Excluded();
        for (int i = 0; i < 40; i++) {
            final int song = i;
            songs.add(new WaveModel.Song("s" + i, "a" + i, new long[]{1}, new int[]{i}, NOW - DAY, false, false));
            if (WaveFiles.copyOf(1, copy -> song == 4, copy -> song % 4 == 0, true) < 0) {
                excluded.songs.add("s" + i);
            }
        }
        for (WaveWeights weights : new WaveWeights[]{WEIGHTS, WaveWeights.PREVIOUS}) {
            final WaveModel.Library library = new WaveModel.Library(songs, Collections.emptySet(), weights);
            for (WaveModel.Seed seed : new WaveModel.Seed[]{null, new WaveModel.Seed(MusicJournalTable.FROM_PLACE, null, null, 1, 0, NOW)}) {
                for (int mode = WaveModel.MODE_USUAL; mode <= WaveModel.MODE_UNKNOWN; mode++) {
                    final WaveModel model = new WaveModel(library, new ArrayList<>(), excluded, seed, 0, NOW, TimeZone.getTimeZone("UTC"), weights);
                    final List<WaveModel.Song> chosen = new WavePicker(model, mode, new Random(1)).next(40);
                    assertEquals(9, chosen.size());
                    for (WaveModel.Song song : chosen) {
                        final int number = Integer.parseInt(((String) song.key).substring(1));
                        assertTrue(number % 4 == 0 && number != 4);
                    }
                }
            }
        }
    }

    /* the reserve */

    private static int fate(long age, boolean inQueue, boolean allowed, boolean played, boolean chosen) {
        return WaveFiles.fate(NOW - age, NOW, inQueue, allowed, played, chosen, WEIGHTS);
    }

    @Test
    public void reserveIsRenewed() {
        assertEquals(WaveFiles.KEEP, fate(DAY, false, true, false, false));
        assertEquals(WaveFiles.DELETE, fate(DAY, false, true, true, false));
        assertEquals(WaveFiles.KEEP, fate(14 * DAY, false, true, false, false));
        assertEquals(WaveFiles.DELETE, fate(14 * DAY + 1, false, true, false, false));
        assertEquals(WaveFiles.DELETE, fate(DAY, false, false, false, false)); // was hidden
        assertEquals(WaveFiles.KEEP, fate(15 * DAY, true, false, true, false)); // plays right now
        assertEquals(WaveFiles.GIVE, fate(15 * DAY, false, true, true, true));
    }

    @Test
    public void reserveHasLimits() {
        assertEquals(Arrays.asList(0, 2), WaveFiles.take(new long[]{50 * MB, 50 * MB + 1, 5 * MB, 0}, 0, 0, WEIGHTS));
        final long[] sizes = new long[30];
        Arrays.fill(sizes, 8 * MB);
        assertEquals(20, WaveFiles.take(sizes, 0, 0, WEIGHTS).size());
        assertEquals(3, WaveFiles.take(sizes, 17, 0, WEIGHTS).size());
        assertEquals(0, WaveFiles.take(sizes, 20, 0, WEIGHTS).size());
        Arrays.fill(sizes, 40 * MB);
        assertEquals(7, WaveFiles.take(sizes, 0, 0, WEIGHTS).size());
        sizes[1] = 10 * MB;
        assertEquals(Collections.singletonList(1), WaveFiles.take(sizes, 5, 290 * MB, WEIGHTS)); // a smaller one still fits
    }

    /* sessions */

    private final ArrayList<MusicJournal.WavePlay> plays = new ArrayList<>();

    private void play(long time, long listened, int session) {
        final MusicJournal.WavePlay play = new MusicJournal.WavePlay();
        play.time = time;
        play.listened = listened;
        play.session = session;
        plays.add(play);
    }

    private int session(long now) {
        return WaveSessions.number(plays, now, WEIGHTS);
    }

    @Test
    public void sessionsAreCounted() {
        assertEquals(1, session(NOW));
        play(NOW, 3 * MINUTE, 0); // not of the wave
        assertEquals(1, session(NOW + 5 * MINUTE));
        play(NOW + 5 * MINUTE, 3 * MINUTE, 1);
        assertEquals(1, session(NOW + 8 * MINUTE));
        assertEquals(1, session(NOW + 68 * MINUTE));
        assertEquals(2, session(NOW + 68 * MINUTE + 1));
        // other music in between does not end it
        play(NOW + 50 * MINUTE, 3 * MINUTE, 0);
        play(NOW + 100 * MINUTE, 3 * MINUTE, 0);
        assertEquals(1, session(NOW + 150 * MINUTE));
        play(NOW + 300 * MINUTE, 3 * MINUTE, 0);
        assertEquals(2, session(NOW + 304 * MINUTE));
    }

    @Test
    public void everyFifthSessionIsOfPreviousFormula() {
        final ArrayList<Integer> versions = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            final long start = NOW + i * DAY;
            final int number = session(start);
            assertEquals(i, number);
            for (int j = 0; j < 3; j++) {
                assertSame(WaveSessions.formula(number), WaveSessions.formula(session(start + j * 4 * MINUTE)));
                play(start + j * 4 * MINUTE, 3 * MINUTE, number);
            }
            versions.add(WaveSessions.formula(number).version);
        }
        assertEquals(Arrays.asList(5, 5, 5, 5, 4, 5, 5, 5, 5, 4), versions);
    }

    /* silence */

    private static final int RATE = 44_100;

    private static MusicSilence heard(boolean fromStart, double... seconds) {
        final MusicSilence silence = new MusicSilence(RATE, fromStart);
        add(silence, seconds);
        return silence;
    }

    /** Silence and sound by turns. */
    private static void add(MusicSilence silence, double... seconds) {
        for (int i = 0; i < seconds.length; i++) {
            for (int j = 0; j < 100; j++) {
                silence.add((int) (seconds[i] * RATE / 100), i % 2 == 0);
            }
        }
    }

    @Test
    public void silenceIsFoundAtBothEnds() {
        final MusicSilence silence = heard(true, 2, 60, 5, 60, 3);
        assertEquals(MusicSilence.UNKNOWN, silence.end()); // may still go on
        silence.onEnd();
        assertEquals(2_000, silence.start(), 10);
        assertEquals(3_000, silence.end(), 10);
    }

    @Test
    public void endInTheMiddleIsNotTheEnd() {
        final MusicSilence silence = heard(true, 0, 60, 3);
        silence.onEnd(); // as when the speed is changed
        add(silence, 2, 60);
        assertEquals(MusicSilence.UNKNOWN, silence.end());
        silence.onEnd();
        assertEquals(0, silence.end());
        assertEquals(0, silence.start());
    }

    @Test
    public void startIsKnownOnlyFromTheStart() {
        assertEquals(MusicSilence.UNKNOWN, heard(false, 2, 60).start());
        MusicSilence silence = heard(true, 2);
        silence.onMoved();
        add(silence, 3, 10, 4);
        silence.onEnd();
        assertEquals(MusicSilence.UNKNOWN, silence.start());
        assertEquals(4_000, silence.end(), 10);
        silence = heard(true, 2, 10);
        silence.onMoved(); // the start was heard already
        assertEquals(2_000, silence.start(), 10);
        silence = heard(true, 10);
        silence.onEnd();
        assertEquals(MusicSilence.UNKNOWN, silence.end()); // there was nothing but silence
    }

    @Test
    public void onlyLongSilenceIsLeftOut() {
        assertArrayEquals(new long[]{0, 0}, MusicSilence.trims(MusicSilence.UNKNOWN, 999, 200_000));
        assertArrayEquals(new long[]{800, 2_800}, MusicSilence.trims(1_000, 3_000, 200_000));
        assertArrayEquals(new long[]{15_000, 15_000}, MusicSilence.trims(16_000, 90_000, 200_000));
        assertArrayEquals(new long[]{0, 0}, MusicSilence.trims(9_000, 9_000, 30_000)); // little would be left
        assertFalse(MusicSilence.QUIET > Math.pow(10, -49.9 / 20));
    }
}
