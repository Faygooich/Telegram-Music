package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MusicPlayTest {

    private static final long DURATION = 203_000;

    @Test
    public void backgroundIsWithoutTheUser() {
        final WaveWeights weights = WaveWeights.CURRENT;
        final long hour = 3600_000;
        assertFalse(MusicPlay.isInBackground(false, false, hour - 1, weights));
        assertTrue(MusicPlay.isInBackground(false, false, hour, weights));
        assertTrue(MusicPlay.isInBackground(false, true, 60_000, weights)); // the timer is on
        assertFalse(MusicPlay.isInBackground(false, true, 300, weights)); // "previous" was just tapped
        assertFalse(MusicPlay.isInBackground(true, true, 0, weights));
        assertFalse(MusicPlay.isInBackground(true, false, hour, weights));
    }

    @Test
    public void playedThrough() {
        final MusicPlay play = new MusicPlay();
        for (long at = 0; at <= 200_000; at += 200) {
            play.progress(at, DURATION, 1_000 + at);
        }
        assertEquals(200_000, play.listened);
        assertEquals(200_000, play.position);
        assertEquals(DURATION, play.duration);
    }

    @Test
    public void jumpsAreNotListening() {
        final MusicPlay play = new MusicPlay();
        play.progress(0, DURATION, 0);
        play.progress(6_000, DURATION, 6_000);
        play.progress(180_000, DURATION, 6_200); // forward
        play.progress(181_000, DURATION, 7_200);
        assertEquals(7_800, play.listened);
        play.progress(10_000, DURATION, 7_400); // back
        play.progress(11_000, DURATION, 8_400);
        assertEquals(8_800, play.listened);
        assertEquals(11_000, play.position);
    }

    @Test
    public void pauseIsNotListening() {
        final MusicPlay play = new MusicPlay();
        play.progress(0, DURATION, 0);
        play.progress(5_000, DURATION, 5_000);
        play.pause();
        play.progress(90_000, DURATION, 3_600_000); // moved while it was paused
        play.progress(91_000, 0, 3_601_000);
        assertEquals(6_000, play.listened);
        assertEquals(DURATION, play.duration);
    }

    @Test
    public void onlyNextIsSkip() {
        final MusicPlay play = new MusicPlay();
        play.progress(0, DURATION, 0);
        play.progress(5_000, DURATION, 5_000);
        assertEquals(MusicJournal.END_SKIPPED, play.endOnLeaving(true));
        assertEquals(MusicJournal.END_LEFT, play.endOnLeaving(false));
    }

    @Test
    public void brokenFileIsNotSkip() {
        final MusicPlay play = new MusicPlay();
        play.fail();
        play.progress(0, DURATION, 0);
        assertEquals(MusicJournal.END_LEFT, play.endOnLeaving(true));
        play.progress(200, DURATION, 200); // it plays after all
        assertEquals(MusicJournal.END_SKIPPED, play.endOnLeaving(true));
    }
}
