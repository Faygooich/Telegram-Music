package org.telegram.messenger;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class WaveAroundTest {

    private static final List<WaveAround.Post> POSTS = Arrays.asList(post(-1, 10), post(-2, 20), post(-2, 21), post(-3, 30), post(-2, 22), post(-3, 31));

    @Test
    public void channelsWithMostSongsGoFirst() {
        assertEquals("[-2/20, -3/30, -1/10]", names(WaveAround.choose(null, POSTS, 5)));
        assertEquals("[-2/20, -3/30]", names(WaveAround.choose(null, POSTS, 2)));
    }

    @Test
    public void postOfTheTrackIsBeforeAll() {
        assertEquals("[-3/35, -2/20, -1/10]", names(WaveAround.choose(post(-3, 35), POSTS, 5)));
        assertEquals("[-9/1]", names(WaveAround.choose(post(-9, 1), new ArrayList<>(), 5)));
    }

    private static WaveAround.Post post(long channel, int id) {
        return new WaveAround.Post(channel, id);
    }

    private static String names(List<WaveAround.Post> posts) {
        final ArrayList<String> result = new ArrayList<>();
        for (WaveAround.Post post : posts) {
            result.add(post.channel + "/" + post.id);
        }
        return result.toString();
    }
}
