package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Musigram: which channels similar to those of the user the wave takes music from, what has to be asked from Telegram
 * next, and which of the channels rest. Knows nothing about Android, messages and requests.
 */
final class WaveChannels {

    static final class Request {
        /** Asks for channels similar to this one, not for its tracks. */
        final boolean similar;
        final long channel;

        Request(boolean similar, long channel) {
            this.similar = similar;
            this.channel = channel;
        }
    }

    static final class Channel {
        /** When its tracks were asked for, 0 when never. */
        long updated;
        int tracks;
    }

    private final WaveWeights weights;
    /** When the channels of the user to look from were chosen. */
    long started;
    /** The server asked to wait. */
    long pausedUntil;
    /** Channels of the user to look from, with the time of the answer, 0 when it was not asked yet. */
    final LinkedHashMap<Long, Long> seeds = new LinkedHashMap<>();
    /** What was found from each, the most similar first. */
    final HashMap<Long, List<Long>> found = new HashMap<>();
    final HashMap<Long, Channel> channels = new HashMap<>();

    WaveChannels(WaveWeights weights) {
        this.weights = weights;
    }

    /* what to ask for */

    /** It is time to choose anew the channels to look from. */
    boolean isDue(long now) {
        return now >= pausedUntil && (seeds.isEmpty() || now - started >= weights.similarRefresh);
    }

    /** What was found before stays until the new answers come. */
    void start(List<Long> from, long now) {
        if (from.isEmpty()) {
            return;
        }
        started = now;
        seeds.clear();
        for (long seed : from) {
            seeds.put(seed, 0L);
        }
    }

    /** The best liked of the given channels; of equal ones those with more songs. */
    static ArrayList<Long> seeds(WaveModel model, Collection<Long> channels, WaveWeights weights) {
        final HashMap<Long, Integer> songs = new HashMap<>();
        for (WaveModel.Song song : model.library.songs) {
            for (long place : song.places) {
                songs.merge(place, 1, Integer::sum);
            }
        }
        final HashMap<Long, Double> taste = new HashMap<>();
        for (long channel : channels) {
            if (songs.containsKey(channel)) {
                taste.put(channel, model.placeTaste(channel));
            }
        }
        final ArrayList<Long> result = new ArrayList<>(taste.keySet());
        Collections.sort(result, (a, b) -> {
            final int byTaste = Double.compare(taste.get(b), taste.get(a));
            final int bySongs = Integer.compare(songs.get(b), songs.get(a));
            return byTaste != 0 ? byTaste : bySongs != 0 ? bySongs : Long.compare(a, b);
        });
        return result.size() > weights.similarSeeds ? new ArrayList<>(result.subList(0, weights.similarSeeds)) : result;
    }

    /** @param similar null when there was no answer about this channel: then what is known stays */
    void onSimilar(long seed, List<Long> similar, long now) {
        if (!seeds.containsKey(seed)) {
            return;
        }
        seeds.put(seed, now);
        if (similar != null) {
            final ArrayList<Long> list = new ArrayList<>(similar.subList(0, Math.min(similar.size(), weights.similarChannels)));
            found.put(seed, list);
            for (long channel : list) {
                if (!channels.containsKey(channel)) {
                    channels.put(channel, new Channel());
                }
            }
        }
        if (!seeds.containsValue(0L)) {
            found.keySet().retainAll(seeds.keySet());
        }
    }

    void onTracks(long id, int tracks, long now) {
        final Channel channel = channels.get(id);
        if (channel != null) {
            channel.updated = now;
            channel.tracks = tracks;
        }
    }

    /** How long to ask for nothing after an error; 0 when it is only about the channel that was asked for. */
    static long pauseAfter(int code, String text, WaveWeights weights) {
        if (code == 400 || code == 403 || code == 406) {
            return 0;
        }
        long wait = 0;
        if (text != null && text.contains("WAIT_")) {
            try {
                wait = Long.parseLong(text.substring(text.lastIndexOf('_') + 1).trim()) * 1000;
            } catch (NumberFormatException ignore) {
            }
        }
        return Math.max(wait, weights.similarPause);
    }

    /** Found channels: first those that are similar to more of the channels of the user, then the closest ones. */
    private ArrayList<Long> ranked() {
        final HashMap<Long, int[]> places = new HashMap<>();
        for (List<Long> list : found.values()) {
            for (int i = 0; i < list.size(); i++) {
                final int[] place = places.get(list.get(i));
                if (place == null) {
                    places.put(list.get(i), new int[]{1, i});
                } else {
                    place[0]++;
                    place[1] = Math.min(place[1], i);
                }
            }
        }
        final ArrayList<Long> result = new ArrayList<>(places.keySet());
        Collections.sort(result, (a, b) -> {
            final int[] first = places.get(a), second = places.get(b);
            return first[0] != second[0] ? Integer.compare(second[0], first[0]) : first[1] != second[1] ? Integer.compare(first[1], second[1]) : Long.compare(a, b);
        });
        return result;
    }

    private boolean isOld(Channel channel, long now) {
        // a channel without music is not likely to get some in a week
        return channel.updated == 0 || now - channel.updated >= (channel.tracks == 0 ? weights.trialRest : weights.similarRefresh);
    }

    /** @param banned channels that may not play @return null when there is nothing to ask for now */
    Request next(Set<Long> banned, long now) {
        if (now < pausedUntil) {
            return null;
        }
        for (Map.Entry<Long, Long> seed : seeds.entrySet()) {
            if (seed.getValue() == 0) {
                return new Request(true, seed.getKey());
            }
        }
        int kept = 0, tries = 0;
        for (long id : ranked()) {
            if (banned.contains(id)) {
                continue;
            }
            if (kept == weights.similarChannels || tries++ == weights.similarTries) {
                break;
            }
            final Channel channel = channels.get(id);
            if (isOld(channel, now)) {
                return new Request(false, id);
            }
            if (channel.tracks > 0) {
                kept++;
            }
        }
        return null;
    }

    /** Channels to play from. */
    ArrayList<Long> kept(Set<Long> banned) {
        final ArrayList<Long> result = new ArrayList<>();
        for (long id : ranked()) {
            if (result.size() == weights.similarChannels) {
                break;
            }
            if (!banned.contains(id) && channels.get(id).tracks > 0) {
                result.add(id);
            }
        }
        return result;
    }

    /** Takes out the channels that are not similar to anything any more. @return them */
    ArrayList<Long> forgetLost() {
        final HashSet<Long> there = new HashSet<>();
        for (List<Long> list : found.values()) {
            there.addAll(list);
        }
        final ArrayList<Long> result = new ArrayList<>();
        for (long id : channels.keySet()) {
            if (!there.contains(id)) {
                result.add(id);
            }
        }
        channels.keySet().removeAll(result);
        return result;
    }

    /* the trial */

    static boolean isResting(Long since, long now, WaveWeights weights) {
        return since != null && now - since < weights.trialRest;
    }

    private static final int GOOD = 1, BAD = -1;

    /** What the play says about its channel, 0 when nothing. */
    private static int outcome(WaveModel.Event play, WaveWeights weights) {
        if (play.end == MusicJournal.END_DISLIKED || play.isEarlySkip(weights)) {
            return BAD;
        }
        return play.end == MusicJournal.END_SKIPPED || !Double.isNaN(play.rating(weights)) ? GOOD : 0;
    }

    /**
     * Channels whose first tracks were all skipped at once or disliked. After a rest a channel is tried anew.
     *
     * @param plays from the first one
     * @param rests by channel, when its latest rest began
     * @return new rests only
     */
    static HashMap<Long, Long> newRests(List<WaveModel.Event> plays, Map<Long, Long> rests, WaveWeights weights) {
        final HashMap<Long, int[]> trials = new HashMap<>();
        final HashMap<Long, Long> result = new HashMap<>();
        for (WaveModel.Event play : plays) {
            if (!play.similar || play.place == 0 || play.uncounted) {
                continue;
            }
            final Long rest = result.containsKey(play.place) ? result.get(play.place) : rests.get(play.place);
            if (rest != null && play.time < rest + weights.trialRest) {
                continue; // of an earlier trial
            }
            final int outcome = outcome(play, weights);
            int[] trial = trials.get(play.place);
            if (trial == null) {
                trials.put(play.place, trial = new int[2]);
            }
            if (outcome == 0 || trial[0] == weights.trialTracks) {
                continue;
            }
            trial[0]++;
            trial[1] += outcome == BAD ? 1 : 0;
            if (trial[1] == weights.trialTracks) {
                result.put(play.place, play.time);
                trials.remove(play.place);
            }
        }
        return result;
    }
}
