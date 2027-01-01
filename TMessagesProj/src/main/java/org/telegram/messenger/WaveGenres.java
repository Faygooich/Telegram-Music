package org.telegram.messenger;

import java.util.Collection;
import java.util.HashMap;

/**
 * Musigram: genres of a post by its hashtags. Only those of this list count: names of channels, advertising, years and
 * moods are not in it. Genres are bits of a number. Knows nothing about Android and messages.
 */
final class WaveGenres {

    /** A post with more of them names everything to be found by anyone. */
    private static final int MOST = 4;

    /** A line is a genre with all its spellings, without signs and spaces. One in two lines is of both genres. */
    private static final String[] GENRES = {
        "rock рок hardrock хардрок classicrock indierock индирок altrock alternativerock альтернативныйрок punkrock панкрок poprock попрок folkrock фолкрок rusrock русскийрок",
        "indie инди indierock индирок indiepop индипоп",
        "alternative альтернатива alternativerock altrock альтернативныйрок",
        "punk панк punkrock панкрок poppunk поппанк postpunk постпанк",
        "metal метал металл heavymetal хевиметал blackmetal блэкметал deathmetal дэтметал numetal ньюметал metalcore металкор thrashmetal doommetal",
        "hardcore хардкор posthardcore постхардкор",
        "grunge гранж",
        "postrock построк",
        "shoegaze шугейз шугейзинг",
        "pop поп popmusic попмузыка indiepop индипоп poprock попрок poppunk поппанк",
        "synthpop синтипоп синтпоп",
        "kpop кпоп кейпоп",
        "hiphop хипхоп rap рэп реп русскийрэп rusrap",
        "trap трэп трап",
        "drill дрилл",
        "phonk фонк",
        "rnb рнб арэнби randb",
        "soul соул neosoul неосоул",
        "funk фанк",
        "disco диско nudisco нудиско eurodisco евродиско",
        "jazz джаз",
        "blues блюз",
        "country кантри",
        "folk фолк folkrock фолкрок indiefolk индифолк",
        "reggae регги рэгги",
        "latin latino латина латино reggaeton реггетон",
        "electronic electronica electro электроника электро электронная edm",
        "house хаус deephouse дипхаус techhouse теххаус progressivehouse",
        "techno техно",
        "trance транс psytrance псайтранс",
        "drumandbass drumnbass dnb днб драмнбейс драмнбэйс драмэндбейс",
        "dubstep дабстеп",
        "garage ukgarage гэридж",
        "ambient эмбиент",
        "lofi лоуфай лофай",
        "chillout чиллаут чилаут",
        "triphop трипхоп",
        "synthwave синтвейв retrowave ретровейв",
        "classical классика классическая",
        "chanson шансон",
    };
    static final int COUNT = GENRES.length;
    private static final String[] ENDS = {"music", "музыка"};

    private static final HashMap<String, Long> KNOWN = new HashMap<>();
    static {
        for (int i = 0; i < COUNT; i++) {
            for (String name : GENRES[i].split(" ")) {
                KNOWN.merge(name, 1L << i, (a, b) -> a | b);
            }
        }
    }

    private WaveGenres() {}

    /** @param hashtags of one post, with the sign or without @return 0 when they tell nothing */
    static long of(Collection<String> hashtags) {
        long result = 0;
        for (String hashtag : hashtags) {
            result |= of(hashtag);
        }
        return limited(result);
    }

    private static long limited(long genres) {
        return Long.bitCount(genres) > MOST ? 0 : genres;
    }

    private static long of(String hashtag) {
        final int at = hashtag.indexOf('@'); // "#rock@channel" looks only in that channel
        final String text = MusicSong.searchable(at < 0 ? hashtag : hashtag.substring(0, at));
        final StringBuilder letters = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) {
                letters.append(text.charAt(i));
            }
        }
        final String name = letters.toString();
        Long known = KNOWN.get(name);
        for (int i = 0; i < ENDS.length && known == null; i++) {
            known = name.endsWith(ENDS[i]) ? KNOWN.get(name.substring(0, name.length() - ENDS[i].length())) : null;
        }
        return known == null ? 0 : known;
    }

    /** Tracks that were sent together have one text for all, and it is with one of them. */
    static final class Albums {
        private final HashMap<Long, Long> genres = new HashMap<>();

        /** @param album 0 when the track was sent alone */
        void add(long album, long ofTrack) {
            if (album != 0 && ofTrack != 0) {
                genres.merge(album, ofTrack, (a, b) -> a | b);
            }
        }

        /** To be asked when all tracks are added. */
        long of(long album, long ofTrack) {
            final Long all = ofTrack != 0 || album == 0 ? null : genres.get(album);
            return all == null ? ofTrack : limited(all);
        }
    }
}
