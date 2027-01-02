package org.telegram.messenger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/**
 * Musigram: what the user would like to hear now, counted from the journal with plain formulas. Knows nothing about
 * Android and messages. All numbers are in {@link WaveWeights}, the formulas are explained in docs/wave-plan.md.
 */
final class WaveModel {

    /** Modes of the wave, {@code wave_mode} of the journal. */
    static final int MODE_USUAL = 1, MODE_FAVORITE = 2, MODE_FORGOTTEN = 3, MODE_UNKNOWN = 4;

    /** Groups of songs. */
    static final int FAMILIAR = 0, FORGOTTEN = 1, NEW = 2;
    /** New ones of similar channels: they are not in the library of the user. */
    static final int SIMILAR = 3;
    /** New ones of channels that posts of the library were forwarded from: they are not in the library either. */
    static final int FORWARDED = 4;

    static final int PLAY = 0, LIKE = 1, PLAYLIST = 2, DISLIKE = 3;

    /** Why a song was chosen, see {@link #reason}. */
    static final int REASON_LIBRARY = 0, REASON_SEED = 1, REASON_SIMILAR = 2, REASON_NEW = 3, REASON_FORGOTTEN = 4, REASON_ARTIST = 5, REASON_SESSION = 6, REASON_HOURS = 7,
        REASON_FORWARDED = 8, REASON_FRESH = 9;

    /** What a song is to the {@link Seed}: of it, like it, or neither. */
    static final int OWN = 1, RELATED = 2, OTHER = 4;

    private static final double DAY = 24 * 60 * 60 * 1000.;

    /** A song of the library, all its copies together. */
    static final class Song {
        /** Equal for all copies of the song. */
        final Object key;
        /** Null when not known. */
        final String artist;
        /** Channels and playlists with the song, and its message in each. */
        final long[] places;
        final int[] posts;
        /** Of the latest post, milliseconds. */
        final long date;
        /** Only in channels that are not of the user: similar ones, or those that posts were forwarded from. */
        final boolean similar;
        /** A sped up or a slowed down version, see {@link MusicSong#altered}. */
        final boolean altered;
        /** Of the {@link #similar} ones: only in channels that posts were forwarded from. */
        final boolean forwarded;
        /** When any copy was first seen on Telegram, milliseconds, 0 when not known: a song that is posted again is not fresh. */
        final long first;
        /** As in {@link WaveGenres}. */
        final long genres;

        Song(Object key, String artist, long[] places, int[] posts, long date) {
            this(key, artist, places, posts, date, false);
        }

        Song(Object key, String artist, long[] places, int[] posts, long date, boolean similar) {
            this(key, artist, places, posts, date, similar, false);
        }

        Song(Object key, String artist, long[] places, int[] posts, long date, boolean similar, boolean altered) {
            this(key, artist, places, posts, date, similar, altered, false, 0, 0);
        }

        Song(Object key, String artist, long[] places, int[] posts, long date, boolean similar, boolean altered, boolean forwarded, long first, long genres) {
            this.key = key;
            this.artist = artist;
            this.places = places;
            this.posts = posts;
            this.date = date;
            this.similar = similar;
            this.altered = altered;
            this.forwarded = forwarded;
            this.first = first;
            this.genres = genres;
        }

        /** @param known milliseconds, 0 when there is none yet @param seconds of posts and files, 0 when not known @return the earliest, milliseconds */
        static long earliest(long known, int... seconds) {
            long result = known;
            for (int date : seconds) {
                if (date > 0 && (result == 0 || date * 1000L < result)) {
                    result = date * 1000L;
                }
            }
            return result;
        }
    }

    /** What happened to a song. */
    static final class Event {
        final int kind;
        final Object song;
        final String artist;
        /** 0 when not known. */
        final long place;
        /** Milliseconds of the clock, 0 when not known: then it was always so. */
        final long time;
        /* of a play */
        int post;
        long listened, duration;
        /** As the journal reads it, one of {@link MusicJournal#END_NONE} and others. */
        int end;
        boolean byHand;
        int mode;
        /** The track was of a channel that is not of the user. */
        boolean similar;
        /** Of the {@link #similar} ones: of a channel that posts were forwarded from. */
        boolean forwarded;
        /** The user asked not to count it: it only keeps the song from coming back too soon. */
        boolean uncounted;
        /** Nobody was near to hear it. */
        boolean background;
        /** As in the journal, 0 when the wave was the usual one. */
        int special;

        Event(int kind, Object song, String artist, long place, long time) {
            this.kind = kind;
            this.song = song;
            this.artist = artist;
            this.place = place;
            this.time = time;
        }

        static Event play(Object song, String artist, long place, int post, long time, long listened, long duration, int end, boolean byHand, int mode) {
            final Event event = new Event(PLAY, song, artist, place, time);
            event.post = post;
            event.listened = listened;
            event.duration = duration;
            event.end = end;
            event.byHand = byHand;
            event.mode = mode;
            return event;
        }

        private double share() {
            return duration <= 0 ? 0 : listened / (double) duration;
        }

        boolean isHeard(WaveWeights weights) {
            return listened >= weights.wholeTime || (duration > 0 ? share() >= weights.half : listened >= weights.unknownLengthTime);
        }

        boolean isEarlySkip(WaveWeights weights) {
            return end == MusicJournal.END_SKIPPED && listened < (duration > 0 ? Math.min(weights.earlyShare * duration, weights.earlyTime) : weights.unknownLengthTime);
        }

        /** From -1 to 1, NaN when the play says nothing about the song. */
        double rating(WaveWeights weights) {
            if (end == MusicJournal.END_DISLIKED) {
                return Double.NaN; // the mark tells it, and is gone when the dislike is taken back
            }
            if (isEarlySkip(weights)) {
                return mode == MODE_UNKNOWN ? weights.earlyRatingUnknown : weights.earlyRating;
            }
            final double share = share();
            if (listened >= weights.wholeTime || share >= weights.whole) {
                return 1;
            }
            if (duration <= 0) {
                return Double.NaN;
            }
            if (share >= weights.half) {
                return between(share, weights.half, weights.whole, weights.halfRating, 1);
            }
            if (end != MusicJournal.END_SKIPPED) {
                return Double.NaN;
            }
            final double early = Math.min(weights.earlyShare, weights.earlyTime / (double) duration);
            return between(share, early, weights.half, weights.leftRating, weights.halfRating);
        }

        private static double between(double x, double fromX, double toX, double from, double to) {
            return from + (to - from) * (x - fromX) / (toX - fromX);
        }
    }

    /** The wave is from a track, an artist or a place. */
    static final class Seed {
        /** {@link MusicJournalTable#FROM_TRACK} and others. */
        final int kind;
        /** Null when it is not from a track. */
        final Object song;
        final String artist;
        /** 0 when not known. */
        final long place;
        final int post;
        final long started;

        Seed(int kind, Object song, String artist, long place, int post, long started) {
            this.kind = kind;
            this.song = song;
            this.artist = artist;
            this.place = place;
            this.post = post;
            this.started = started;
        }
    }

    /** What the user keeps out of the wave. */
    static final class Excluded {
        final Set<Object> songs = new HashSet<>();
        final Set<String> artists = new HashSet<>();
        /** Hidden playlists too. */
        final Set<Long> places = new HashSet<>();
    }

    /**
     * The songs there are and the likeness of their artists. Is made again only when the library changes. The likeness
     * is counted when it is asked for the first time, so one library belongs to one thread.
     */
    static final class Library {
        final List<Song> songs;
        private final WaveWeights weights;
        private final HashMap<Object, Integer> songIds = new HashMap<>();
        private final HashMap<String, Integer> artistIds = new HashMap<>();
        private final HashMap<Long, Integer> placeIds = new HashMap<>();
        /** By song. */
        private final int[] songArtist;
        private final int[][] songPlaces;
        /** By artist: its places and how many of its songs are in each. */
        private final int[][] artistPlaces, artistCounts;
        /** By place. */
        private final int[][] placeArtists;
        private final double[] placePower;
        /** By artist: the sum of the powers of its places, and the mean likeness to all others. */
        private final double[] power, mean;
        private final int[][] near;
        private final float[][] likeness;
        /**
         * Pairs of artists with posts next to each other, sorted: the first artist in the high half, the second one in
         * the low. There are as many equal ones as there are posts of the two that have the other artist near.
         */
        private final long[] nextTo;
        /** By artist: what part of its posts with genres is of each; null when there are none. */
        private final float[][] artistGenres;
        /** By genre. */
        private final int[][] genreArtists;

        /** @param allSongs a formula without channels that posts were forwarded from knows nothing of them */
        Library(List<Song> allSongs, Set<Long> ownPlaylists, WaveWeights weights) {
            this.songs = weights.forwardedShare > 0 ? allSongs : withoutForwarded(allSongs);
            this.weights = weights;
            songArtist = new int[songs.size()];
            songPlaces = new int[songs.size()][];
            final ArrayList<HashMap<Integer, Integer>> counts = new ArrayList<>();
            final ArrayList<ArrayList<Integer>> members = new ArrayList<>();
            for (int i = 0; i < songs.size(); i++) {
                final Song song = songs.get(i);
                songIds.put(song.key, i);
                songArtist[i] = song.artist == null ? -1 : id(artistIds, song.artist);
                if (songArtist[i] == counts.size()) {
                    counts.add(new HashMap<>());
                }
                songPlaces[i] = new int[song.places.length];
                for (int j = 0; j < song.places.length; j++) {
                    final int place = songPlaces[i][j] = id(placeIds, song.places[j]);
                    if (place == members.size()) {
                        members.add(new ArrayList<>());
                    }
                    if (songArtist[i] >= 0 && counts.get(songArtist[i]).merge(place, 1, Integer::sum) == 1) {
                        members.get(place).add(songArtist[i]);
                    }
                }
            }
            placeArtists = new int[members.size()][];
            placePower = new double[members.size()];
            for (int place = 0; place < placeArtists.length; place++) {
                placeArtists[place] = toArray(members.get(place));
                placePower[place] = Math.log(2) / Math.log(2 + placeArtists[place].length);
            }
            for (Long own : ownPlaylists) {
                final Integer place = placeIds.get(own);
                if (place != null) {
                    placePower[place] *= weights.ownPlaylist;
                }
            }
            final int artists = counts.size();
            artistPlaces = new int[artists][];
            artistCounts = new int[artists][];
            power = new double[artists];
            mean = new double[artists];
            near = new int[artists][];
            likeness = new float[artists][];
            for (int artist = 0; artist < artists; artist++) {
                final HashMap<Integer, Integer> of = counts.get(artist);
                artistPlaces[artist] = toArray(of.keySet());
                Arrays.sort(artistPlaces[artist]);
                artistCounts[artist] = new int[of.size()];
                for (int j = 0; j < of.size(); j++) {
                    artistCounts[artist][j] = of.get(artistPlaces[artist][j]);
                    power[artist] += placePower[artistPlaces[artist][j]];
                }
            }
            // the mean likeness without going over all pairs: every place gives its part to all of its artists at once
            final double[] parts = new double[placeArtists.length];
            for (int place = 0; place < parts.length; place++) {
                for (int artist : placeArtists[place]) {
                    parts[place] += placePower[place] / Math.sqrt(power[artist]);
                }
            }
            for (int artist = 0; artist < artists; artist++) {
                double sum = 0;
                for (int place : artistPlaces[artist]) {
                    sum += parts[place];
                }
                mean[artist] = artists < 2 || power[artist] == 0 ? 0 : Math.max(0, sum / Math.sqrt(power[artist]) - 1) / (artists - 1);
            }
            nextTo = weights.nearPostsLikeness > 0 ? findNextTo() : new long[0];
            artistGenres = new float[artists][];
            genreArtists = new int[WaveGenres.COUNT][];
            if (weights.genreLikeness > 0) {
                findGenres();
            }
        }

        private static List<Song> withoutForwarded(List<Song> songs) {
            final HashSet<Long> forwarded = new HashSet<>();
            for (Song song : songs) {
                if (song.forwarded) {
                    for (long place : song.places) {
                        forwarded.add(place);
                    }
                }
            }
            if (forwarded.isEmpty()) {
                return songs;
            }
            final ArrayList<Song> result = new ArrayList<>(songs.size());
            for (Song song : songs) {
                if (song.forwarded) {
                    continue;
                }
                int count = 0;
                final long[] places = new long[song.places.length];
                final int[] posts = new int[places.length];
                for (int i = 0; i < places.length; i++) {
                    if (!forwarded.contains(song.places[i])) {
                        places[count] = song.places[i];
                        posts[count++] = song.posts[i];
                    }
                }
                result.add(count == places.length ? song
                    : new Song(song.key, song.artist, Arrays.copyOf(places, count), Arrays.copyOf(posts, count), song.date, song.similar, song.altered, false, song.first, song.genres));
            }
            return result;
        }

        private void findGenres() {
            final int[] tagged = new int[artistGenres.length];
            final int[] sizes = new int[genreArtists.length];
            for (int i = 0; i < songArtist.length; i++) {
                final long genres = songs.get(i).genres;
                final int artist = songArtist[i];
                if (genres == 0 || artist < 0) {
                    continue;
                }
                if (artistGenres[artist] == null) {
                    artistGenres[artist] = new float[genreArtists.length];
                }
                tagged[artist]++;
                for (long left = genres; left != 0; left &= left - 1) {
                    final int genre = Long.numberOfTrailingZeros(left);
                    sizes[genre] += artistGenres[artist][genre] == 0 ? 1 : 0;
                    artistGenres[artist][genre] += 1f / Long.bitCount(genres);
                }
            }
            for (int genre = 0; genre < sizes.length; genre++) {
                genreArtists[genre] = new int[sizes[genre]];
            }
            for (int artist = 0; artist < tagged.length; artist++) {
                for (int genre = 0; tagged[artist] > 0 && genre < sizes.length; genre++) {
                    if (artistGenres[artist][genre] > 0) {
                        artistGenres[artist][genre] /= tagged[artist];
                        genreArtists[genre][--sizes[genre]] = artist;
                    }
                }
            }
        }

        /** What is added to the likeness of the artist to the others for the same genres; a genre of everyone says little. */
        private double[] ofGenres(int artist) {
            final double[] result = new double[power.length];
            final float[] own = artistGenres[artist];
            for (int genre = 0; own != null && genre < own.length; genre++) {
                if (own[genre] == 0) {
                    continue;
                }
                final double says = weights.genreLikeness * Math.min(1, Math.sqrt(weights.genreArtists / genreArtists[genre].length));
                for (int other : genreArtists[genre]) {
                    result[other] += says * Math.min(own[genre], artistGenres[other][genre]);
                }
            }
            return result;
        }

        private long[] findNextTo() {
            final int[] sizes = new int[placeArtists.length];
            for (int[] places : songPlaces) {
                for (int place : places) {
                    sizes[place]++;
                }
            }
            // by place: the post in the high half, the artist in the low
            final long[][] posts = new long[sizes.length][];
            int total = 0;
            for (int place = 0; place < sizes.length; place++) {
                posts[place] = new long[sizes[place]];
                total += sizes[place];
            }
            for (int song = 0; song < songPlaces.length; song++) {
                for (int i = 0; i < songPlaces[song].length; i++) {
                    final int place = songPlaces[song][i];
                    posts[place][--sizes[place]] = pair(songs.get(song).posts[i], songArtist[song]);
                }
            }
            final int reach = weights.nearPosts;
            final long[] result = new long[total * reach * 4];
            final int[] seen = new int[reach * 2];
            int count = 0;
            for (long[] of : posts) {
                Arrays.sort(of);
                for (int i = 0; i < of.length; i++) {
                    final int artist = (int) of[i];
                    int found = 0;
                    for (int j = Math.max(0, i - reach); artist >= 0 && j < Math.min(of.length, i + reach + 1); j++) {
                        final int other = (int) of[j];
                        boolean isNew = other >= 0 && other != artist;
                        for (int k = 0; k < found && isNew; k++) {
                            isNew = seen[k] != other;
                        }
                        if (isNew) {
                            seen[found++] = other;
                            result[count++] = pair(artist, other);
                            result[count++] = pair(other, artist);
                        }
                    }
                }
            }
            final long[] sorted = Arrays.copyOf(result, count);
            Arrays.sort(sorted);
            return sorted;
        }

        private static long pair(int high, int low) {
            return (long) high << 32 | low & 0xFFFFFFFFL;
        }

        /** What is added to the likeness of the artist to the others: the part of the posts of both that are near to each other. */
        private double[] ofNextTo(int artist) {
            final double[] result = new double[power.length];
            int i = Arrays.binarySearch(nextTo, pair(artist, 0));
            if (i < 0) {
                i = -i - 1;
            }
            while (i > 0 && nextTo[i - 1] == pair(artist, 0)) {
                i--;
            }
            for (; i < nextTo.length && nextTo[i] >> 32 == artist; i++) {
                result[(int) nextTo[i]]++;
            }
            final int own = postsOf(artist);
            for (int other = 0; other < result.length; other++) {
                if (result[other] > 0) {
                    result[other] *= weights.nearPostsLikeness / (own + postsOf(other));
                }
            }
            return result;
        }

        private int postsOf(int artist) {
            int result = 0;
            for (int count : artistCounts[artist]) {
                result += count;
            }
            return result;
        }

        private void findNear(int artist) {
            final double[] common = new double[power.length];
            for (int place : artistPlaces[artist]) {
                for (int other : placeArtists[place]) {
                    common[other] += placePower[place];
                }
            }
            final double[] nextTo = ofNextTo(artist), genres = ofGenres(artist);
            final int[] found = new int[common.length];
            final float[] values = new float[common.length];
            int count = 0;
            for (int other = 0; other < common.length; other++) {
                if (other == artist || common[other] == 0 && genres[other] == 0) {
                    continue;
                }
                final double expected = (mean[artist] + mean[other]) / 2;
                // when everyone is in the same places, that says nothing
                final double together = expected >= 1 - 1e-9 ? 0 : (common[other] / Math.sqrt(power[artist] * power[other]) - expected) / (1 - expected);
                // places that say the two are not alike do not take away what the genres say
                final double value = Math.min(1, Math.max(0, together + nextTo[other]) + genres[other]);
                if (value > weights.minLikeness) {
                    found[count] = other;
                    values[count++] = (float) value;
                }
            }
            near[artist] = Arrays.copyOf(found, count);
            likeness[artist] = Arrays.copyOf(values, count);
        }

        private int[] near(int artist) {
            if (near[artist] == null) {
                findNear(artist);
            }
            return near[artist];
        }

        /** How much more often two artists are met together than any two, up to 1; 0 when that is not enough to tell. */
        double likeness(String a, String b) {
            final Integer first = artistIds.get(a), second = artistIds.get(b);
            if (first == null || second == null) {
                return 0;
            }
            final int at = Arrays.binarySearch(near(first), second);
            return at < 0 ? 0 : likeness[first][at];
        }

        private static <K> int id(HashMap<K, Integer> ids, K key) {
            final Integer known = ids.get(key);
            if (known != null) {
                return known;
            }
            ids.put(key, ids.size());
            return ids.size() - 1;
        }

        private static int[] toArray(Collection<Integer> list) {
            final int[] result = new int[list.size()];
            int i = 0;
            for (int value : list) {
                result[i++] = value;
            }
            return result;
        }
    }

    /** Sums of the weights and of the weighted ratings by number, as they are at {@link #now}. */
    private final class Sums {
        final double halfLife;
        double[] weight, rated;
        /** Of what does not get old. */
        double[] keptWeight, keptRated;

        Sums(int size, double halfLife) {
            this.halfLife = halfLife * DAY;
            weight = new double[size];
            rated = new double[size];
            keptWeight = new double[size];
            keptRated = new double[size];
        }

        /** What a weight of the time is now. */
        double fade(long time) {
            return Math.pow(0.5, (now - time) / halfLife);
        }

        void add(int id, double weight, double rated) {
            this.weight[id] += weight;
            this.rated[id] += rated;
        }

        void keep(int id, double weight) {
            keptWeight[id] += weight;
            keptRated[id] += weight;
        }

        /** @param fade of the moment that is looked from: later plays are not there yet, and the earlier ones were fresher */
        double weight(int id, double fade) {
            return keptWeight[id] + weight[id] / fade;
        }

        double rated(int id, double fade) {
            return keptRated[id] + rated[id] / fade;
        }
    }

    /** Plays of an artist in the current day, to keep them all under the limit. */
    private static final class ArtistDay {
        long day = Long.MIN_VALUE;
        double raw, scale = 1, weight, rated, hoursCount;
        double hoursScale = 1, hoursWeight, hoursRated;
        final ArrayList<double[]> places = new ArrayList<>();
    }

    private static final class Heard {
        final int artist, place, post;
        final double rating, weight;

        Heard(int artist, int place, int post, double rating, double weight) {
            this.artist = artist;
            this.place = place;
            this.post = post;
            this.rating = rating;
            this.weight = weight;
        }
    }

    final Library library;
    final long now;
    final WaveWeights weights;
    private final TimeZone zone;

    private final HashMap<Object, Integer> moreSongs = new HashMap<>();
    private final HashMap<String, Integer> moreArtists = new HashMap<>();
    private final HashMap<Long, Integer> morePlaces = new HashMap<>();

    private final Sums songSums, artistSums, placeSums;
    /** Of the current half of the day: how much better than expected the artist was. */
    private final double[] hoursWeight, hoursRated;
    private final ArtistDay[] days;
    /** Where an artist that is not in the library was heard, by the number after the library. */
    private final int[] morePlaceOf;
    private final boolean[] known;
    /** Liked or in a playlist of the user. */
    private final boolean[] chosen;
    private final long[] lastPlay, lastEarlySkip, lastUncounted;
    private final double[] tired;
    private final boolean[] banned;
    private long firstPlay;
    private double newHeard, newAll;
    private final ArrayDeque<Heard> session = new ArrayDeque<>();
    /** By mode: groups of the latest tracks of the wave. */
    private final ArrayList<ArrayDeque<Integer>> waveGroups = new ArrayList<>();
    private final Seed seed;
    /** Numbers in the library, -1 when there is none. */
    private final int seedSong, seedArtist, seedPlace;
    /** What was heard before this is not of the session, 0 when the wave was not shaken. */
    private final long shaken;
    private final boolean isShaken;
    /** While the wave is a special one its shares are kept apart: since when, 0 when it is the usual one. */
    private final long specialSince;
    private final ArrayDeque<Integer> specialGroups = new ArrayDeque<>();
    /** Whether the latest tracks were of the seed itself. */
    private final ArrayDeque<Boolean> seedPicks = new ArrayDeque<>();
    /** The latest one first. */
    private final ArrayDeque<String> lastArtists = new ArrayDeque<>();
    private final ArrayDeque<Long> lastPlaces = new ArrayDeque<>();

    /** By song of the library. */
    private final double[] taste, score;
    /** Parts of the score, and how much a song is like the seed. */
    private final float[] ofSession, ofHours, ofSeed, ofFresh;
    /** From this likeness to the seed on a song is {@link #RELATED}. */
    private double related;
    private final int[] group;
    private final double[] artistTaste;

    /** @param events in any order; those of songs out of the library count for their artists and channels */
    WaveModel(Library library, List<Event> events, Excluded excluded, long now, TimeZone zone, WaveWeights weights) {
        this(library, events, excluded, null, 0, now, zone, weights);
    }

    /** @param seed null for the usual wave @param shaken when the user asked to forget the session, 0 when never */
    WaveModel(Library library, List<Event> events, Excluded excluded, Seed seed, long shaken, long now, TimeZone zone, WaveWeights weights) {
        this.library = library;
        this.seed = seed;
        this.shaken = shaken;
        this.now = now;
        this.zone = zone;
        this.weights = weights;

        seedSong = seed == null ? -1 : numberOf(library.songIds, seed.song);
        seedArtist = seed == null ? -1 : numberOf(library.artistIds, seed.artist);
        seedPlace = seed == null ? -1 : numberOf(library.placeIds, seed.place);

        final ArrayList<Event> sorted = new ArrayList<>(events);
        Collections.sort(sorted, (a, b) -> Long.compare(a.time, b.time));
        final int[] songs = new int[sorted.size()], artists = new int[sorted.size()], places = new int[sorted.size()];
        for (int i = 0; i < songs.length; i++) {
            final Event event = sorted.get(i);
            songs[i] = id(library.songIds, moreSongs, event.song);
            artists[i] = event.artist == null ? -1 : id(library.artistIds, moreArtists, event.artist);
            places[i] = event.place == 0 ? -1 : id(library.placeIds, morePlaces, event.place);
        }
        final int songCount = library.songIds.size() + moreSongs.size();
        final int artistCount = library.artistIds.size() + moreArtists.size();
        songSums = new Sums(songCount, weights.songHalfLife);
        artistSums = new Sums(artistCount, weights.artistHalfLife);
        placeSums = new Sums(library.placeIds.size() + morePlaces.size(), weights.placeHalfLife);
        hoursWeight = new double[artistCount];
        hoursRated = new double[artistCount];
        days = new ArtistDay[artistCount];
        morePlaceOf = new int[moreArtists.size()];
        Arrays.fill(morePlaceOf, -1);
        known = new boolean[songCount];
        chosen = new boolean[songCount];
        lastPlay = new long[songCount];
        lastEarlySkip = new long[songCount];
        lastUncounted = new long[songCount];
        tired = new double[songCount];
        for (int mode = 0; mode <= MODE_UNKNOWN; mode++) {
            waveGroups.add(new ArrayDeque<>());
        }
        int sinceShaken = 0;
        for (Event event : sorted) {
            sinceShaken += shaken != 0 && event.mode > 0 && event.time >= shaken ? 1 : 0;
        }
        isShaken = shaken != 0 && sinceShaken < weights.shakenTracks;
        specialSince = seed != null ? seed.started : isShaken ? shaken : 0;

        replay(sorted, songs, artists, places, excluded);

        artistTaste = new double[library.artistIds.size()];
        taste = new double[library.songs.size()];
        score = new double[taste.length];
        ofSession = new float[taste.length];
        ofHours = new float[taste.length];
        ofSeed = new float[taste.length];
        ofFresh = new float[taste.length];
        group = new int[taste.length];
        banned = new boolean[taste.length];
        count(excluded);
    }

    private static int numberOf(HashMap<?, Integer> ids, Object key) {
        final Integer number = ids.get(key);
        return number == null ? -1 : number;
    }

    private static <K> int id(HashMap<K, Integer> library, HashMap<K, Integer> more, K key) {
        final Integer known = library.get(key);
        return known != null ? known : library.size() + Library.id(more, key);
    }

    /* the past, from the first event to the last: at every play it is seen what was expected of it then */

    private void replay(ArrayList<Event> events, int[] songs, int[] artists, int[] places, Excluded excluded) {
        final boolean isDay = isDay(now);
        int lastSong = -1;
        long lastEnd = 0;
        for (int i = 0; i < songs.length; i++) {
            final Event event = events.get(i);
            final int song = songs[i], artist = artists[i], place = places[i];
            if (artist >= library.artistIds.size() && place >= 0) {
                morePlaceOf[artist - library.artistIds.size()] = place;
            }
            final long time = Math.min(event.time, now);
            if (event.kind == LIKE || event.kind == PLAYLIST) {
                final boolean like = event.kind == LIKE;
                known[song] = chosen[song] = true;
                songSums.keep(song, like ? weights.likeSong : weights.playlistSong);
                if (artist >= 0) {
                    artistSums.keep(artist, like ? weights.likeArtist : weights.playlistArtist);
                }
                if (like && place >= 0) {
                    placeSums.keep(place, weights.likePlace);
                }
                continue;
            }
            if (event.kind == DISLIKE) {
                if (artist >= 0) {
                    final double weight = weights.dislikeArtist * artistSums.fade(time);
                    artistSums.add(artist, weight, -weight);
                }
                if (place >= 0) {
                    final double weight = weights.dislikePlace * placeSums.fade(time);
                    placeSums.add(place, weight, -weight);
                }
                continue;
            }

            if (event.mode > 0 && event.mode < waveGroups.size()) {
                final int played = event.similar && !known[song] ? event.forwarded ? FORWARDED : SIMILAR : groupAt(song, time);
                if (specialSince != 0 && time >= specialSince) {
                    push(specialGroups, played, weights.window);
                    push(seedPicks, isOfSeed(song, artist, place), weights.window);
                } else if (event.special == 0) {
                    push(waveGroups.get(event.mode), played, weights.window);
                }
            }
            // ArrayDeque takes no null
            push(lastArtists, event.artist == null ? "" : event.artist, weights.artistGaps[0]);
            push(lastPlaces, event.place, WaveStarters.APART);
            if (event.uncounted) {
                lastUncounted[song] = time;
                continue;
            }
            if (firstPlay == 0) {
                firstPlay = time;
            }
            final boolean inSession = lastEnd != 0 && time - lastEnd <= weights.sessionGap;
            if (!inSession) {
                session.clear();
            }

            final double rating = event.rating(weights);
            final boolean isDisliked = event.end == MusicJournal.END_DISLIKED && excluded.songs.contains(event.song);
            final double seen = isDisliked ? -1 : rating;
            final double share = event.background ? weights.backgroundWeight : 1;
            if (!Double.isNaN(seen)) {
                if (time >= shaken) {
                    push(session, new Heard(artist, place, event.post, seen, share), weights.sessionSize);
                }
                if (artist >= 0 && isDay(time) == isDay) {
                    addHours(artist, time, share, seen - tasteAt(song, artist, place, time));
                }
            }
            if (!Double.isNaN(rating)) {
                final boolean heard = event.isHeard(weights);
                if (!known[song]) {
                    if (!event.similar) { // those have a share of their own
                        newAll = newAll * weights.newFade + share;
                        newHeard = newHeard * weights.newFade + (heard ? share : 0);
                    }
                    known[song] = true;
                }
                double weight = heard && event.byHand ? weights.playByHand : weights.play;
                double rated = weight * rating;
                if (heard && (inSession && lastSong == song || event.share() >= weights.replayShare)) {
                    weight += weights.replay;
                    rated += weights.replay;
                }
                weight *= share;
                rated *= share;
                final double fade = songSums.fade(time);
                songSums.add(song, weight * fade, rated * fade);
                addPlay(artist, place, time, weight, rated);
                if (heard) {
                    tired[song] += share * Math.pow(0.5, (now - time) / (weights.fatigueHalfLife * DAY));
                }
            }
            if (event.isEarlySkip(weights)) {
                lastEarlySkip[song] = time;
            }
            lastPlay[song] = time;
            lastSong = song;
            lastEnd = time + event.listened;
        }
        if (now - lastEnd > weights.sessionGap) {
            session.clear();
        }
    }

    private ArtistDay dayOf(int artist, long time) {
        // a day goes from morning to morning, for an evening not to be cut at midnight
        final long number = Math.floorDiv(local(time) - weights.dayFrom * 3600_000L, (long) DAY);
        if (days[artist] == null || days[artist].day != number) {
            days[artist] = new ArtistDay();
            days[artist].day = number;
        }
        return days[artist];
    }

    /** @param share what the play weighs @param surprise how much better it went than expected */
    private void addHours(int artist, long time, double share, double surprise) {
        final ArtistDay day = dayOf(artist, time);
        hoursWeight[artist] -= day.hoursWeight * day.hoursScale;
        hoursRated[artist] -= day.hoursRated * day.hoursScale;
        final double weight = share * Math.pow(0.5, (now - time) / (weights.hoursHalfLife * DAY));
        day.hoursWeight += weight;
        day.hoursRated += weight * surprise;
        day.hoursScale = Math.min(1, weights.hoursDayLimit / (day.hoursCount += share));
        hoursWeight[artist] += day.hoursWeight * day.hoursScale;
        hoursRated[artist] += day.hoursRated * day.hoursScale;
    }

    /** Puts a play to its artist and channel; when the artist had enough for the day, all plays of the day get lighter. */
    private void addPlay(int artist, int place, long time, double weight, double rated) {
        final double placeFade = placeSums.fade(time);
        if (artist < 0) {
            if (place >= 0) {
                placeSums.add(place, weight * placeFade, rated * placeFade);
            }
            return;
        }
        final ArtistDay day = dayOf(artist, time);
        final double before = day.scale;
        artistSums.add(artist, -day.weight * before, -day.rated * before);
        for (double[] part : day.places) {
            placeSums.add((int) part[0], -part[1] * before, -part[2] * before);
        }
        final double fade = artistSums.fade(time);
        day.raw += weight;
        day.weight += weight * fade;
        day.rated += rated * fade;
        if (place >= 0) {
            day.places.add(new double[]{place, weight * placeFade, rated * placeFade});
        }
        day.scale = Math.min(1, weights.artistDayLimit / day.raw);
        artistSums.add(artist, day.weight * day.scale, day.rated * day.scale);
        for (double[] part : day.places) {
            placeSums.add((int) part[0], part[1] * day.scale, part[2] * day.scale);
        }
    }

    private static <T> void push(ArrayDeque<T> to, T value, int limit) {
        to.addFirst(value);
        if (to.size() > limit) {
            to.removeLast();
        }
    }

    private long local(long time) {
        return time + zone.getOffset(time);
    }

    private boolean isDay(long time) {
        final long hour = Math.floorMod(local(time), (long) DAY) / 3600_000;
        return hour >= weights.dayFrom && hour < weights.dayTo;
    }

    private int groupAt(int song, long time) {
        return !known[song] ? NEW : lastPlay[song] != 0 && time - lastPlay[song] > weights.forgottenAfter * DAY ? FORGOTTEN : FAMILIAR;
    }

    /* taste: the channel is expected to be so-so, the artist as the channel and artists alike, the song as the artist */

    private double placeTaste(int place, double fade) {
        return (placeSums.rated(place, fade) + weights.placePriorSum) / (placeSums.weight(place, fade) + weights.placePrior);
    }

    /** Of all places of an artist, by the number of its songs there. */
    private double placesTaste(int artist, double fade) {
        final int[] places = library.artistPlaces[artist], counts = library.artistCounts[artist];
        double sum = 0;
        int count = 0;
        for (int i = 0; i < places.length; i++) {
            sum += counts[i] * placeTaste(places[i], fade);
            count += counts[i];
        }
        return count == 0 ? weights.placePriorSum / weights.placePrior : sum / count;
    }

    private double tasteAt(int song, int artist, int place, long time) {
        final double placeFade = placeSums.fade(time), artistFade = artistSums.fade(time), songFade = songSums.fade(time);
        double sum, weight = weights.artistPrior;
        if (artist < library.artistIds.size()) {
            sum = weight * placesTaste(artist, placeFade);
            final int[] near = library.near(artist);
            final float[] likeness = library.likeness[artist];
            for (int i = 0; i < near.length; i++) {
                final double heard = artistSums.weight(near[i], artistFade);
                if (heard != 0) {
                    final double square = likeness[i] * likeness[i];
                    weight += square * heard;
                    sum += square * artistSums.rated(near[i], artistFade);
                }
            }
        } else {
            sum = weight * (place < 0 ? weights.placePriorSum / weights.placePrior : placeTaste(place, placeFade));
        }
        final double ofArtist = artistTaste(artist, sum / weight, artistFade);
        return songTaste(song, ofArtist, songFade);
    }

    private double artistTaste(int artist, double expected, double fade) {
        return (artistSums.rated(artist, fade) + weights.artistPrior * expected) / (artistSums.weight(artist, fade) + weights.artistPrior);
    }

    private double songTaste(int song, double expected, double fade) {
        return (songSums.rated(song, fade) + weights.songPrior * expected) / (songSums.weight(song, fade) + weights.songPrior);
    }

    /* the present */

    private void count(Excluded excluded) {
        final int artists = artistTaste.length;
        final double[] nearWeight = new double[artists], nearRated = new double[artists];
        final double[] hoursSum = Arrays.copyOf(hoursRated, artists), hoursTotal = Arrays.copyOf(hoursWeight, artists);
        for (int artist = 0; artist < artists; artist++) {
            final double weight = artistSums.weight(artist, 1), rated = artistSums.rated(artist, 1);
            if (weight == 0 && hoursWeight[artist] == 0) {
                continue;
            }
            final int[] near = library.near(artist);
            final float[] likeness = library.likeness[artist];
            for (int i = 0; i < near.length; i++) {
                final double square = likeness[i] * likeness[i];
                nearWeight[near[i]] += square * weight;
                nearRated[near[i]] += square * rated;
                hoursTotal[near[i]] += square * hoursWeight[artist];
                hoursSum[near[i]] += square * hoursRated[artist];
            }
        }
        for (int artist = 0; artist < artists; artist++) {
            final double expected = (weights.artistPrior * placesTaste(artist, 1) + nearRated[artist]) / (weights.artistPrior + nearWeight[artist]);
            artistTaste[artist] = artistTaste(artist, expected, 1);
        }

        final Heard[] heard = session.toArray(new Heard[0]);
        final float[][] alike = new float[heard.length][];
        for (int i = 0; i < heard.length; i++) {
            if (heard[i].artist >= 0 && heard[i].artist < artists) {
                alike[i] = new float[artists];
                final int[] near = library.near(heard[i].artist);
                for (int j = 0; j < near.length; j++) {
                    alike[i][near[j]] = library.likeness[heard[i].artist][j];
                }
            }
        }

        final float[] alikeSeed = seed == null ? null : alikeSeed(artists);
        final Heard heardSeed = seed == null ? null : new Heard(seedArtist, seed.kind == MusicJournalTable.FROM_TRACK ? seedPlace : -1, seed.post, 1, 1);

        for (int song = 0; song < taste.length; song++) {
            final Song info = library.songs.get(song);
            final int artist = library.songArtist[song];
            double ofArtist;
            if (artist >= 0) {
                ofArtist = artistTaste[artist];
            } else {
                ofArtist = library.songPlaces[song].length == 0 ? weights.placePriorSum / weights.placePrior : 0;
                for (int place : library.songPlaces[song]) {
                    ofArtist += placeTaste(place, 1) / library.songPlaces[song].length;
                }
            }
            taste[song] = songTaste(song, ofArtist, 1);
            group[song] = groupAt(song, now);

            final double artistData = artist < 0 ? 0 : artistSums.weight(artist, 1);
            if (seed != null) {
                ofSeed[song] = (float) (seed.kind == MusicJournalTable.FROM_PLACE && isOfSeed(song, artist, -1) ? weights.samePlace : likeTo(heardSeed, alikeSeed, song, artist));
            }
            final double fits = weights.session * sessionOf(song, artist, heard, alike);
            final double atThisTime = artist < 0 ? 0 : weights.hours * hoursSum[artist] / (hoursTotal[artist] + weights.hoursPrior);
            ofSession[song] = (float) fits;
            ofHours[song] = (float) atThisTime;
            double value = taste[song];
            value += fits;
            value += atThisTime;
            value += weights.seedCloseness * ofSeed[song];
            value -= weights.fatigue * (1 - Math.exp(-tired[song] / weights.fatigueScale));
            if (group[song] == FORGOTTEN) {
                value += weights.forgotten * Math.min(1, ((now - lastPlay[song]) / DAY - weights.forgottenAfter) / weights.forgottenFull);
            } else if (group[song] == NEW) {
                value -= weights.novelty / Math.sqrt(1 + artistData);
                if (artist >= 0 && info.first != 0 && artistData >= weights.lovedWeight && artistTaste[artist] >= weights.lovedTaste) {
                    final double age = Math.max(0, (now - info.first) / DAY);
                    ofFresh[song] = (float) (weights.fresh * Math.max(0, 1 - age / weights.freshDays));
                    value += ofFresh[song];
                }
            }
            value -= weights.caution / Math.sqrt(1 + songSums.weight(song, 1) + weights.cautionArtist * artistData);
            score[song] = value;
            if (group[song] == NEW && info.similar) {
                group[song] = info.forwarded ? FORWARDED : SIMILAR;
            }

            banned[song] = excluded.songs.contains(info.key) || info.artist != null && excluded.artists.contains(info.artist)
                || lastPlay[song] != 0 && now - lastPlay[song] < weights.songGap
                || lastUncounted[song] != 0 && now - lastUncounted[song] < weights.songGap
                || lastEarlySkip[song] != 0 && now - lastEarlySkip[song] < weights.earlySkipGap
                || weights.skipAltered && info.altered && !chosen[song]
                || isOnlyIn(info.places, excluded.places);
        }
        related = seed == null ? 0 : relatedFrom(artists);
    }

    /** How much a song has to be like the seed: when there are enough artists close to it, distant ones are not wanted. */
    private double relatedFrom(int artists) {
        final double[] closest = new double[artists];
        for (int song = 0; song < taste.length; song++) {
            final int artist = library.songArtist[song];
            if (artist >= 0 && artist != seedArtist && !banned[song] && !isOfSeed(song, artist, -1)) {
                closest[artist] = Math.max(closest[artist], ofSeed[song]);
            }
        }
        Arrays.sort(closest);
        // less than this is a likeness of artists that says nothing
        final double least = weights.likeArtists * weights.minLikeness;
        return artists < weights.seedArtists ? least : Math.max(least, weights.seedFar * closest[artists - weights.seedArtists]);
    }

    private static boolean isOnlyIn(long[] places, Set<Long> excluded) {
        for (long place : places) {
            if (!excluded.contains(place)) {
                return false;
            }
        }
        return places.length > 0;
    }

    /** How well songs like this one go now. The seed is as a song that is always heard last and to the end. */
    private double sessionOf(int song, int artist, Heard[] heard, float[][] alike) {
        double sum = ofSeed[song], total = weights.sessionPrior + ofSeed[song], value = 1;
        for (int i = 0; i < heard.length; i++, value *= weights.sessionFade) {
            final double like = likeTo(heard[i], alike[i], song, artist);
            sum += value * heard[i].weight * heard[i].rating * like;
            total += value * heard[i].weight * like;
        }
        return sum / total;
    }

    /** @param alike likeness of all artists to the one that was heard, null when it is not in the library */
    private double likeTo(Heard heard, float[] alike, int song, int artist) {
        final int[] places = library.songPlaces[song], posts = library.songs.get(song).posts;
        double like = 0;
        if (artist >= 0) {
            like = heard.artist == artist ? weights.sameArtist : alike == null ? 0 : weights.likeArtists * alike[artist];
        }
        for (int j = 0; j < places.length; j++) {
            if (places[j] == heard.place) {
                like = Math.max(like, weights.samePlace * Math.exp(-Math.abs(posts[j] - heard.post) / weights.placeSpread));
            }
        }
        return like;
    }

    /* the seed */

    /** Likeness of all artists to the artist of the seed, or to the closest one of its place. */
    private float[] alikeSeed(int artists) {
        final float[] result = new float[artists];
        final boolean ofPlace = seed.kind == MusicJournalTable.FROM_PLACE;
        final int[] from = ofPlace ? seedPlace < 0 ? new int[0] : library.placeArtists[seedPlace] : seedArtist < 0 ? new int[0] : new int[]{seedArtist};
        for (int artist : from) {
            final int[] near = library.near(artist);
            for (int i = 0; i < near.length; i++) {
                result[near[i]] = Math.max(result[near[i]], library.likeness[artist][i]);
            }
        }
        if (ofPlace) {
            for (int artist : from) {
                result[artist] = 1;
            }
        }
        return result;
    }

    /** @param place where it was heard, for a song that is not in the library any more */
    private boolean isOfSeed(int song, int artist, int place) {
        if (seed == null) {
            return false;
        }
        if (seed.kind == MusicJournalTable.FROM_TRACK) {
            return song == seedSong;
        }
        if (seed.kind == MusicJournalTable.FROM_ARTIST) {
            return artist >= 0 && artist == seedArtist;
        }
        if (seedPlace >= 0 && song < library.songPlaces.length) {
            for (int other : library.songPlaces[song]) {
                if (other == seedPlace) {
                    return true;
                }
            }
        }
        return place >= 0 && place == seedPlace;
    }

    /* results */

    int indexOf(Object song) {
        final Integer index = library.songIds.get(song);
        return index == null ? -1 : index;
    }

    /** How much the song is liked at all, from -1 to 1: {@code expected} of the journal. */
    double taste(int song) {
        return taste[song];
    }

    /** How good the song would be now. */
    double score(int song) {
        return score[song];
    }

    int group(int song) {
        return group[song];
    }

    /** A fresh post of a loved artist: it was helped to come sooner. */
    boolean isFresh(int song) {
        return ofFresh[song] > 0;
    }

    /** Must not play now, whatever its score is. */
    boolean isBanned(int song) {
        return banned[song];
    }

    boolean hasSeed() {
        return seed != null;
    }

    /** {@link #OWN}, {@link #RELATED} or {@link #OTHER}. */
    int side(int song) {
        return isOfSeed(song, library.songArtist[song], -1) ? OWN : ofSeed[song] >= related ? RELATED : OTHER;
    }

    /** What part of the wave should be of the seed itself. */
    double seedShare() {
        return seed.kind == MusicJournalTable.FROM_ARTIST ? weights.seedArtistShare : seed.kind == MusicJournalTable.FROM_PLACE ? weights.seedPlaceShare : 0;
    }

    /** The user wants to hear the same artist often. */
    boolean isFromArtist() {
        return seed != null && seed.kind == MusicJournalTable.FROM_ARTIST;
    }

    /** Whether the latest tracks since the wave is from the seed were of the seed itself, the last one first. */
    List<Boolean> seedPicks() {
        return new ArrayList<>(seedPicks);
    }

    /** The session was forgotten not long ago. */
    boolean isShaken() {
        return isShaken;
    }

    /** The one reason to name: what the wave is from, then the group of the song, then the largest part of its score. */
    int reason(int song) {
        if (seed != null && side(song) != OTHER) {
            return REASON_SEED;
        }
        if (group[song] != FAMILIAR) {
            return group[song] == SIMILAR ? REASON_SIMILAR : group[song] == FORWARDED ? REASON_FORWARDED
                : group[song] == FORGOTTEN ? REASON_FORGOTTEN : ofFresh[song] >= weights.reasonMin ? REASON_FRESH : REASON_NEW;
        }
        final int artist = library.songArtist[song];
        final double loved = artist < 0 ? 0 : artistTaste[artist] - weights.placePriorSum / weights.placePrior;
        final double most = Math.max(loved, Math.max(ofSession[song], ofHours[song]));
        return most < weights.reasonMin ? REASON_LIBRARY : most == loved ? REASON_ARTIST : most == ofSession[song] ? REASON_SESSION : REASON_HOURS;
    }

    double artistTaste(String artist) {
        return artistTaste[library.artistIds.get(artist)];
    }

    double placeTaste(long place) {
        return placeTaste(library.placeIds.get(place), 1);
    }

    /** What part of the wave new songs should take: the more of them were listened to, the more. */
    double newShare() {
        final double share = weights.newShare * (weights.newHeardPrior + newHeard) / (weights.newPrior + newAll);
        return Math.max(weights.newMin, Math.min(weights.newMax, share));
    }

    /** The journal goes back far enough for songs to be forgotten. */
    boolean canForget() {
        return firstPlay != 0 && now - firstPlay >= weights.forgottenAfter * DAY;
    }

    /** Groups of the latest tracks of the wave in this mode, the last one first. */
    List<Integer> waveGroups(int mode) {
        return new ArrayList<>(specialSince != 0 ? specialGroups : waveGroups.get(mode));
    }

    /** Channels and playlists of the latest tracks, the last one first; 0 when not known. */
    List<Long> lastPlaces() {
        return new ArrayList<>(lastPlaces);
    }

    /** Artists of the latest tracks, the last one first; empty when not known. */
    List<String> lastArtists() {
        return new ArrayList<>(lastArtists);
    }
}
