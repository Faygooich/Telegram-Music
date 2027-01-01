package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/** Musigram: takes the next tracks of the wave from what {@link WaveModel} thinks of the library. */
final class WavePicker {

    /** Of all sides of the seed. */
    private static final int ANY = 0;

    private final WaveModel model;
    private final WaveWeights weights;
    private final int mode;
    private final Random random;
    /** By group. */
    private final double[] shares;
    /** Groups and artists of the latest tracks, the last one first; the chosen ones are added. */
    private final List<Integer> groups;
    private final List<String> artists;
    /** Which of the latest tracks were of the seed itself. */
    private final List<Boolean> seedPicks;
    private final HashSet<Integer> taken = new HashSet<>();

    WavePicker(WaveModel model, int mode, Random random) {
        this.model = model;
        this.weights = model.weights;
        this.mode = mode;
        this.random = random;
        this.shares = shares(model, mode);
        this.groups = model.waveGroups(mode);
        this.artists = model.lastArtists();
        this.seedPicks = model.seedPicks();
    }

    static double[] shares(WaveModel model, int mode) {
        final WaveWeights weights = model.weights;
        final double fresh = mode == WaveModel.MODE_UNKNOWN ? 1 : mode == WaveModel.MODE_USUAL ? model.newShare() : 0;
        double forgotten = mode == WaveModel.MODE_UNKNOWN ? 0 : mode == WaveModel.MODE_FAVORITE ? weights.favoriteForgottenShare
            : mode == WaveModel.MODE_FORGOTTEN ? weights.forgottenForgottenShare : model.isShaken() ? weights.shakenShare : weights.forgottenShare;
        if (!model.canForget()) {
            forgotten = 0;
        }
        final double similar = mode == WaveModel.MODE_UNKNOWN ? weights.similarShare : 0, forwarded = mode == WaveModel.MODE_UNKNOWN ? weights.forwardedShare : 0;
        return new double[]{1 - fresh - forgotten, forgotten, fresh - similar - forwarded, similar, forwarded};
    }

    /** A track that stays in the queue before those to be picked. */
    void keep(Object song) {
        final int index = model.indexOf(song);
        if (index >= 0) {
            take(index);
        }
    }

    /** A track that must not be picked. */
    void skip(Object song) {
        final int index = model.indexOf(song);
        if (index >= 0) {
            taken.add(index);
        }
    }

    /** The track to start with: the one that is liked the most for sure. Null when there is nothing to play. */
    WaveModel.Song first() {
        final boolean unknown = mode == WaveModel.MODE_UNKNOWN;
        final int[] order = unknown ? new int[]{WaveModel.NEW, WaveModel.SIMILAR, WaveModel.FORWARDED, WaveModel.FAMILIAR, WaveModel.FORGOTTEN} : new int[]{WaveModel.FAMILIAR, WaveModel.FORGOTTEN, WaveModel.NEW};
        for (int gap : weights.artistGaps) {
            for (int group : order) {
                final int[] found = best(group, gap, 1, !unknown && group != WaveModel.NEW, ANY);
                if (found.length > 0) {
                    return take(found[0]);
                }
            }
        }
        return null;
    }

    /** Fewer than asked for when the library has no more. */
    ArrayList<WaveModel.Song> next(int count) {
        final ArrayList<WaveModel.Song> result = new ArrayList<>();
        while (result.size() < count) {
            final WaveModel.Song song = next();
            if (song == null) {
                break;
            }
            result.add(song);
        }
        return result;
    }

    private WaveModel.Song next() {
        if (!model.hasSeed()) {
            return next(weights.artistGaps, ANY);
        }
        // other music comes only when there is nothing like the seed
        final int[] sides = wantsSeed() ? new int[]{WaveModel.OWN, WaveModel.RELATED, WaveModel.OTHER} : new int[]{WaveModel.RELATED, WaveModel.OTHER, WaveModel.OWN};

        final int[] last = {weights.artistGaps[weights.artistGaps.length - 1]};
        final int[] gaps = Arrays.copyOf(weights.artistGaps, weights.artistGaps.length - 1);
        for (int side : sides) {
            final WaveModel.Song song = next(side == WaveModel.OWN && model.isFromArtist() ? last : gaps, side);
            if (song != null) {
                return song;
            }
        }
        return next(last, ANY);
    }

    private boolean wantsSeed() {
        final int size = Math.min(seedPicks.size(), weights.window);
        double count = 0;
        for (int i = 0; i < size; i++) {
            count += seedPicks.get(i) ? 1 : 0;
        }
        return model.seedShare() * (size + 1) - count > 1e-9;
    }

    private WaveModel.Song next(int[] gaps, int sides) {
        for (int gap : gaps) {
            final int[][] found = new int[shares.length][];
            for (int group = 0; group < found.length; group++) {
                found[group] = best(group, gap, weights.best, false, sides);
            }
            final int group = lagging(found);
            if (group >= 0) {
                return take(choose(found[group]));
            }
        }
        return null;
    }

    /**
     * The group that is the furthest behind its share, of those with something to play; -1 when none has. Familiar and
     * forgotten songs stand in for each other, so that new ones do not take more than their share, and so do the two kinds
     * of channels that are not of the user.
     */
    private int lagging(int[][] found) {
        final int size = Math.min(groups.size(), weights.window);
        final double[] share = shares.clone(), count = new double[share.length];
        for (int i = 0; i < size; i++) {
            count[groups.get(i)]++;
        }
        standIn(found, share, count, WaveModel.FAMILIAR, WaveModel.FORGOTTEN);
        standIn(found, share, count, WaveModel.SIMILAR, WaveModel.FORWARDED);
        final boolean afterNew = weights.newApart && mode == WaveModel.MODE_USUAL && size > 0 && groups.get(0) == WaveModel.NEW
            && found[WaveModel.FAMILIAR].length + found[WaveModel.FORGOTTEN].length > 0;
        int result = -1;
        double most = 0;
        for (int group = 0; group < share.length; group++) {
            if (found[group].length == 0 || afterNew && group == WaveModel.NEW) {
                continue;
            }
            // a group without a share is only for when there is nothing else
            final double lag = share[group] == 0 ? Double.NEGATIVE_INFINITY : share[group] * (size + 1) - count[group];
            if (result < 0 || lag > most) {
                result = group;
                most = lag;
            }
        }
        return result;
    }

    /** When only one of the two groups has something to play, it takes the share of both. */
    private static void standIn(int[][] found, double[] share, double[] count, int a, int b) {
        final boolean nothing = found[a].length == 0;
        if (nothing != (found[b].length == 0)) {
            final int from = nothing ? a : b, to = nothing ? b : a;
            share[to] += share[from];
            count[to] += count[from];
        }
    }

    /** The best songs of a group that may play now, from the best one. Of equal ones the fresher post goes first. */
    private int[] best(int group, int gap, int limit, boolean byTaste, int sides) {
        final HashSet<String> near = new HashSet<>(artists.subList(0, Math.min(gap, artists.size())));
        final List<WaveModel.Song> songs = model.library.songs;
        final int[] result = new int[limit];
        int size = 0;
        for (int song = 0; song < songs.size(); song++) {
            if (model.group(song) != group || model.isBanned(song) || size == limit && !isBetter(song, result[size - 1], byTaste)
                || taken.contains(song) || near.contains(songs.get(song).artist) || sides != ANY && (model.side(song) & sides) == 0) {
                continue;
            }
            int at = size < limit ? size++ : size - 1;
            while (at > 0 && isBetter(song, result[at - 1], byTaste)) {
                result[at] = result[at - 1];
                at--;
            }
            result[at] = song;
        }
        return Arrays.copyOf(result, size);
    }

    private boolean isBetter(int a, int b, boolean byTaste) {
        final double difference = byTaste ? model.taste(a) - model.taste(b) : model.score(a) - model.score(b);
        // the same numbers added in another order are not quite the same
        return Math.abs(difference) > 1e-9 ? difference > 0 : model.library.songs.get(a).date > model.library.songs.get(b).date;
    }

    private int choose(int[] songs) {
        final double[] chances = new double[songs.length];
        double sum = 0;
        for (int i = 0; i < songs.length; i++) {
            sum += chances[i] = Math.exp((model.score(songs[i]) - model.score(songs[0])) / weights.randomness);
        }
        double left = random.nextDouble() * sum;
        for (int i = 0; i < songs.length; i++) {
            left -= chances[i];
            if (left < 0) {
                return songs[i];
            }
        }
        return songs[0];
    }

    private WaveModel.Song take(int index) {
        final WaveModel.Song song = model.library.songs.get(index);
        taken.add(index);
        groups.add(0, model.group(index));
        artists.add(0, song.artist == null ? "" : song.artist);
        if (model.hasSeed()) {
            seedPicks.add(0, model.side(index) == WaveModel.OWN);
        }
        return song;
    }
}
