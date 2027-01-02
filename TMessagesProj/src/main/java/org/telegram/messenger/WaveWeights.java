package org.telegram.messenger;

/**
 * Musigram: every number of the wave. They are set by hand and never by the app itself. A change of any of them is a new
 * {@link #version}: it is written with every play, and plays of different formulas can be told apart later.
 */
final class WaveWeights {

    static final WaveWeights CURRENT = new WaveWeights(), PREVIOUS = previous();

    int version = 5;

    /* what version 5 has added: the energy of a track is its place among the measured ones of the user, from 0 to 1 */

    /** The most a track loses for a jump of the energy from the one before it; 0 when the order does not look at it. */
    double energyJump = 0.3;
    /** A smaller difference costs nothing, and from the second one on it costs the most. */
    double energyFree = 0.2, energyFull = 0.5;
    /** Songs of the user that have to be measured before their places say anything. */
    int energySongs = 50;
    /** The diary counts larger differences as jumps: in a random order every fourth one is. */
    double energySharp = 0.5;

    /* what version 4 has added */

    /** What part of the unknown music is of channels that posts were forwarded from; without it there are none of them. */
    double forwardedShare = 0.2;
    /** Added to a song not heard yet of a loved artist on the day of its first post; goes evenly down to nothing in so many days. */
    double fresh = 0.3, freshDays = 14;
    /** An artist is loved from this taste on, when what has happened to the songs weighs at least so much. */
    double lovedTaste = 0.4, lovedWeight = 1.5;
    /** Artists are alike more when their posts have the same genres: by this much when all are the same. */
    double genreLikeness = 0.3;
    /** A genre of more artists than this says less about each. */
    double genreArtists = 20;

    /* what version 3 has added */

    /** In the usual mode a new song does not come right after another new one, while there are others to play. */
    boolean newApart = true;
    /** Sped up and slowed down versions play only when the user has liked them or put them to a playlist. */
    boolean skipAltered = true;
    /** What a play weighs that nobody was near to hear. */
    double backgroundWeight = 0.3;
    /** The user is not near after so long without touching the app or the buttons of the player, milliseconds. */
    long backgroundAfter = 60 * 60 * 1000L;
    /** Artists are alike more when their posts are this near in a channel, counted in posts with music: by this much when all are. */
    int nearPosts = 3;
    double nearPostsLikeness = 0.3;

    /** The formula before this one, to compare them. */
    static WaveWeights previous() {
        final WaveWeights weights = new WaveWeights();
        weights.version = 4;
        weights.energyJump = 0;
        return weights;
    }

    /** Every such session goes by {@link #PREVIOUS}. */
    int previousEvery = 5;

    /* measuring the sound of files */

    /** Not while the battery is this warm, degrees. */
    double measureHeat = 40;
    /** How often it is looked for files to measure, milliseconds. */
    long measureEvery = 10 * 60 * 1000L;

    /* tracks kept on the phone for the time without the network */

    int reserveTracks = 20;
    /** All the files together, and the largest one, bytes. */
    long reserveBytes = 300L * 1024 * 1024, reserveFile = 50L * 1024 * 1024;
    /** A track that has not played for so long is replaced, milliseconds. */
    long reserveTime = 14 * 24 * 60 * 60 * 1000L;

    /* a play: what share of the track was heard, and what it says about the song */

    /** A skip before this share or this time of the track, whichever comes first, is an early one. */
    double earlyShare = 0.2;
    long earlyTime = 30_000;
    double earlyRating = -1, earlyRatingUnknown = -0.5;
    /** The rating goes evenly from the first to the second up to a half, and on to 1 up to the whole. */
    double leftRating = -0.3, halfRating = 0.5;
    double half = 0.5, whole = 0.9;
    /** Listening this long is always the whole. */
    long wholeTime = 240_000;
    /** A track without a length: less than this says it was not listened to. */
    long unknownLengthTime = 30_000;

    /* weights of what happened */

    double play = 1, playByHand = 1.5, replay = 1;
    /** More than this share of the length heard in one play: it was taken back to the start. */
    double replayShare = 1.3;
    double likeSong = 3, likeArtist = 1, likePlace = 1;
    double playlistSong = 4, playlistArtist = 1.5;
    double dislikeArtist = 3, dislikePlace = 1;

    /** Half-lives, days. */
    double songHalfLife = 60, placeHalfLife = 60, artistHalfLife = 90;
    /** All plays of an artist in a day weigh no more than this for the artist and the channels. */
    double artistDayLimit = 3;

    /* likeness of artists */

    double ownPlaylist = 3;
    double minLikeness = 0.15;

    /* taste */

    double placePriorSum = 0.8, placePrior = 8;
    double artistPrior = 4, songPrior = 2;

    /* session */

    /** Silence that ends a session, milliseconds. */
    long sessionGap = 60 * 60 * 1000L;
    int sessionSize = 16;
    double sessionFade = 0.93, sessionPrior = 0.5;
    double sameArtist = 0.6, samePlace = 0.7, placeSpread = 5, likeArtists = 0.6;

    /* time of the day */

    int dayFrom = 5, dayTo = 17;
    double hoursHalfLife = 45, hoursPrior = 5;
    /** As {@link #artistDayLimit}, for the time of the day. */
    double hoursDayLimit = 3;

    /* score */

    double session = 0.8, hours = 0.8, fatigue = 0.6, forgotten = 0.3, novelty = 0.3, caution = 0.4;
    double fatigueHalfLife = 3, fatigueScale = 1.5;
    /** Days without a song that make it forgotten, and how many more give the full bonus. */
    double forgottenAfter = 21, forgottenFull = 60;
    double cautionArtist = 0.5;

    /* choice */

    /** Tracks the shares of the groups are kept over. */
    int window = 20;
    double forgottenShare = 0.25;
    double newShare = 0.3, newHeardPrior = 2, newPrior = 4, newFade = 0.97, newMin = 0.08, newMax = 0.35;
    double favoriteForgottenShare = 0.2, forgottenForgottenShare = 0.9;
    /** A song does not come back sooner, milliseconds. */
    long songGap = 12 * 60 * 60 * 1000L, earlySkipGap = 7 * 24 * 60 * 60 * 1000L;
    /** Tracks before the same artist, less when there is nothing to play. The last one is for a library of one artist. */
    int[] artistGaps = {5, 3, 1, 0};
    int best = 10;
    /** What part of the unknown music is of similar channels. */
    double similarShare = 0.3;
    double randomness = 0.15;

    /* asked for by the user: none of these is used in the usual wave */

    /** What part of the wave from an artist or from a place is of that very artist or place. */
    double seedArtistShare = 1 / 3., seedPlaceShare = 0.5;
    /** What being like the seed adds to the score, for the likeness of 1. */
    double seedCloseness = 1.5;
    /** When so many artists are close to the seed, what is less like it than this part of the last of them counts as other music. */
    int seedArtists = 8;
    double seedFar = 0.5;
    /** What part of the usual wave from a track or an artist is of music found for it in Telegram. */
    double seedFound = 0.5;
    /** Channels to look into for music next to the seed, and how many posts with music on each side. */
    int aroundChannels = 8, aroundPosts = 10;
    /** Forgotten ones in the usual mode after the wave was shaken, and how many tracks that lasts. */
    double shakenShare = 0.5;
    int shakenTracks = 16;
    /** A part of the score smaller than this is no reason to name. It is only about the text. */
    double reasonMin = 0.1;

    /* similar channels */

    /** Own channels to look from, and how many found ones are kept. */
    int similarSeeds = 10, similarChannels = 30;
    /** So many channels are looked into at most: some have no music. */
    int similarTries = 60;
    int similarTracks = 50;
    /** What was asked for is asked for again after this, milliseconds. */
    long similarRefresh = 7 * 24 * 60 * 60 * 1000L;
    /** Between two requests, and the shortest silence after the server refuses. */
    long similarDelay = 3_000, similarPause = 60 * 60 * 1000L;
    /** How many of the {@link #similarChannels} may be those that posts were forwarded from, and how many of them are looked into. */
    int forwardedChannels = 10, forwardedTries = 20;
    /** Every song forwarded from a channel counts as 1, a liked one and one of an own playlist as more; a channel needs at least so much. */
    double forwardedKept = 3, forwardedMin = 2;
    /** So many first tracks of a channel skipped at once, and it rests. */
    int trialTracks = 3;
    long trialRest = 30 * 24 * 60 * 60 * 1000L;
}
