package org.telegram.messenger;

import java.util.List;

/**
 * Musigram: sessions of the wave by their numbers. Every fifth one goes by the formula before this one from the start to
 * the end, for the diary to tell which is better. An hour of silence ends a session, as in {@link WaveModel}.
 */
final class WaveSessions {

    private WaveSessions() {}

    /** Of the session that goes on, or of a new one. @param plays everything that was played, the latest last */
    static int number(List<MusicJournal.WavePlay> plays, long now, WaveWeights weights) {
        boolean goesOn = true;
        long next = now;
        for (int i = plays.size() - 1; i >= 0; i--) {
            final MusicJournal.WavePlay play = plays.get(i);
            goesOn = goesOn && next - (play.time + play.listened) <= weights.sessionGap;
            if (play.session != 0) {
                return goesOn ? play.session : play.session + 1;
            }
            next = play.time;
        }
        return 1;
    }

    static WaveWeights formula(int session) {
        return session % WaveWeights.CURRENT.previousEvery == 0 ? WaveWeights.PREVIOUS : WaveWeights.CURRENT;
    }
}
