package org.telegram.messenger;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The next track of a queue without the network. */
public class MusicOfflineTest {

    /** @param phone a plus for every track that is on the phone */
    private static int next(String phone, int current, int direction) {
        return MusicOffline.next(phone.length(), current, direction, index -> phone.charAt(index) == '+');
    }

    @Test
    public void goesToTheNextOneOnThePhone() {
        assertEquals(3, next("+--+-+", 0, 1));
        assertEquals(5, next("+--+-+", 3, 1));
        assertEquals(0, next("+--+-+", 3, -1));
        assertEquals(1, next("++++", 0, 1));
    }

    @Test
    public void beginsAgainOverTheEnd() {
        assertEquals(1, next("-+-+-", 3, 1));
        assertEquals(3, next("-+-+-", 1, -1));
        assertEquals(0, next("+++", 2, 1));
        assertEquals(2, next("+++", 0, -1));
    }

    /** Nothing else can play: not a neighbour that is not on the phone. */
    @Test
    public void staysWhenThereIsNothingElse() {
        assertEquals(1, next("-+--", 1, 1));
        assertEquals(1, next("-+--", 1, -1));
        assertEquals(2, next("----", 2, 1));
        assertEquals(0, next("+", 0, 1));
        assertEquals(-1, next("", -1, 1));
    }

    @Test
    public void documentByTheNameOfTheFile() {
        assertEquals(5301234567890L, MusicOffline.documentOf("2_5301234567890.mp3"));
        assertEquals(5301234567890L, MusicOffline.documentOf("2_5301234567890"));
        assertEquals(0, MusicOffline.documentOf("Artist_Song.mp3"));
        assertEquals(0, MusicOffline.documentOf("song.mp3"));
        assertEquals(0, MusicOffline.documentOf(""));
    }
}
