package org.telegram.messenger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Musigram: in which channels to look for music around a track or an artist. What is posted next to a song in several
 * channels is most often like it. Knows nothing about Android and messages.
 */
final class WaveAround {

    /** A post with a song of the artist. */
    static final class Post {
        final long channel;
        final int id;

        Post(long channel, int id) {
            this.channel = channel;
            this.id = id;
        }
    }

    private WaveAround() {}

    /**
     * One post of every channel, the channels with the most songs of the artist first: they are about such music.
     *
     * @param first the post the wave is from, null when there is none: it goes before all
     */
    static ArrayList<Post> choose(Post first, List<Post> posts, int limit) {
        final HashMap<Long, Integer> counts = new HashMap<>();
        final ArrayList<Post> result = new ArrayList<>();
        for (Post post : posts) {
            if (counts.merge(post.channel, 1, Integer::sum) == 1 && (first == null || post.channel != first.channel)) {
                result.add(post);
            }
        }
        result.sort((a, b) -> counts.get(b.channel) - counts.get(a.channel));
        if (first != null) {
            result.add(0, first);
        }
        return result.size() > limit ? new ArrayList<>(result.subList(0, limit)) : result;
    }
}
