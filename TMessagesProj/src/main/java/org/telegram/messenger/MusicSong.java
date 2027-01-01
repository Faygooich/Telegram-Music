package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Musigram: what song a file is. Every channel has its own file of the same song, so songs are told by the artist, the
 * title and the length. The length keeps a live version apart from the one of the album. A file whose tags say nothing,
 * like "track_01_final.mp3", is only the same as itself.
 */
public final class MusicSong {

    /** Copies of a song differ by the silence at the ends, seconds. */
    private static final int TOLERANCE = 2;

    /** Artist and title without what people add to them; null when the tags do not tell the song. */
    public final String key;
    /** Seconds, 0 when not known. */
    public final int duration;
    /** The file, 0 when it is not on Telegram. */
    public final long documentId;
    /** What the search looks in. */
    public final String text;
    /** Sped up or slowed down, as far as the tags tell it. */
    final boolean altered;

    public MusicSong(String artist, String title, double duration, long documentId) {
        this.key = keyOf(artist, title);
        this.duration = (int) Math.round(duration);
        this.documentId = documentId;
        this.text = searchable((artist == null ? "" : artist) + " " + (title == null ? "" : title));
        this.altered = isAltered(artist, title, text);
    }

    /** Kept with the track: it is asked for every time a list is built. */
    public static MusicSong of(MessageObject track) {
        if (track.musicSong == null) {
            final TLRPC.Document document = track.getDocument();
            track.musicSong = new MusicSong(track.getMusicAuthor(false), track.getMusicTitle(), track.getDuration(), document == null ? 0 : document.id);
        }
        return track.musicSong;
    }

    /** The first artist as in the {@link #key}: the same for all spellings, null when the tags do not tell the song. */
    public String artist() {
        return key == null ? null : key.substring(0, key.indexOf('\n'));
    }

    /** The same for a name as {@link #artist()} is for a song. */
    static String artistOf(String name) {
        return new MusicSong(name, "a", 0, 0).artist();
    }

    public boolean isSame(MusicSong other) {
        return documentId != 0 && documentId == other.documentId || key != null && key.equals(other.key) && isClose(duration, other.duration);
    }

    public static boolean isSame(MessageObject a, MessageObject b) {
        return MediaController.isSameTrack(a, b) || a != null && b != null && of(a).isSame(of(b));
    }

    private static boolean isClose(int a, int b) {
        return a > 0 && b > 0 && Math.abs(a - b) <= TOLERANCE;
    }

    /** The first copy of every song, in the same order. */
    public static ArrayList<MessageObject> unique(List<MessageObject> tracks) {
        final Index<MessageObject> known = new Index<>();
        final ArrayList<MessageObject> result = new ArrayList<>();
        for (MessageObject track : tracks) {
            if (known.add(of(track), track)) {
                result.add(track);
            }
        }
        return result;
    }

    /** Values by song: finds the one of any copy. */
    public static final class Index<T> {
        private static final class Entry<T> {
            final int duration;
            final T value;

            Entry(int duration, T value) {
                this.duration = duration;
                this.value = value;
            }
        }

        private final HashMap<Long, T> documents = new HashMap<>();
        private final HashMap<String, ArrayList<Entry<T>>> songs = new HashMap<>();

        public T get(MusicSong song) {
            final T same = song.documentId == 0 ? null : documents.get(song.documentId);
            if (same != null) {
                return same;
            }
            final ArrayList<Entry<T>> entries = song.key == null ? null : songs.get(song.key);
            if (entries != null) {
                for (Entry<T> entry : entries) {
                    if (isClose(entry.duration, song.duration)) {
                        return entry.value;
                    }
                }
            }
            return null;
        }

        /** @return false when the song is there already: its value stays, and this copy leads to it from now on */
        public boolean add(MusicSong song, T value) {
            final T known = get(song);
            final T kept = known == null ? value : known;
            if (song.documentId != 0) {
                documents.put(song.documentId, kept);
            }
            if (known == null && song.key != null) {
                ArrayList<Entry<T>> entries = songs.get(song.key);
                if (entries == null) {
                    songs.put(song.key, entries = new ArrayList<>(1));
                }
                entries.add(new Entry<>(song.duration, kept));
            }
            return known == null;
        }
    }

    /* words */

    /** Lower case, "ё" as "е": the same letters whatever way they are typed. */
    public static String searchable(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
    }

    /** A part of a title made of these and of numbers says nothing about the song. */
    private static final HashSet<String> NOISE = new HashSet<>(Arrays.asList(
        "official", "video", "audio", "music", "lyric", "lyrics", "clip", "visualizer", "mv", "hd", "hq", "4k", "kbps", "320kbps", "mp3", "flac",
        "remaster", "remastered", "explicit", "album", "single", "version", "premiere",
        "официальный", "официальное", "официальная", "клип", "видео", "аудио", "текст", "премьера", "трека", "песни", "клипа", "альбом", "альбома", "версия", "ремастер"
    ));
    /** A title of these and of numbers is not a title. */
    private static final HashSet<String> NAMELESS = new HashSet<>(Arrays.asList(
        "track", "трек", "дорожка", "audio", "аудио", "аудиозапись", "запись", "record", "recording", "voice", "untitled", "unknown", "title", "final", "new", "без", "названия", "неизвестный", "неизвестно"
    ));
    private static final HashSet<String> NOBODY = new HashSet<>(Arrays.asList(
        "unknown", "unknown artist", "artist", "various artists", "va", "no artist", "неизвестен", "неизвестный", "неизвестный исполнитель", "неизвестный артист", "исполнитель"
    ));
    private static final HashSet<String> GUESTS = new HashSet<>(Arrays.asList("feat", "ft", "featuring", "prod"));
    /** Versions made by changing the speed; "sped up" and "speed up" are told apart from other words in {@link #alteredAt}. */
    private static final HashSet<String> ALTERED = new HashSet<>(Arrays.asList("slowed", "nightcore", "daycore", "ускоренная", "замедленная"));
    /** What may stand after them: "slowed + reverb", "ускоренная версия". */
    private static final HashSet<String> ALTERED_ENDS = new HashSet<>(Arrays.asList("and", "n", "reverb", "version", "версия"));
    private static final String[] EXTENSIONS = {".mp3", ".flac", ".m4a", ".ogg", ".opus", ".wav", ".aac", ".wma"};
    private static final String[] SITES = {".ru", ".com", ".net", ".org", ".me", ".cc", ".info", ".su", ".рф"};

    static String keyOf(String rawArtist, String rawTitle) {
        String artist = clean(rawArtist), title = withoutNumber(clean(rawTitle));
        if (NOBODY.contains(join(words(artist)))) {
            artist = "";
        }
        final int dash = title.indexOf(" - ");
        if (dash > 0) {
            final String before = title.substring(0, dash);
            // "Artist - Title" in the title, or in the name of a file without tags
            if (artist.isEmpty() || primary(before).equals(primary(artist))) {
                final String after = title.substring(dash + 3);
                if (!words(after).isEmpty()) {
                    artist = artist.isEmpty() ? before : artist;
                    title = after;
                }
            }
        }
        final String who = primary(artist);
        final ArrayList<String> what = titleWords(title);
        if (who.isEmpty() || what.isEmpty() || isNameless(what)) {
            return null;
        }
        return who + "\n" + join(what);
    }

    /**
     * The name of such a version is in brackets, or it ends the title or a part of it after a dash; the name of an artist
     * tells only "nightcore". A song that is just called so is not one.
     */
    private static boolean isAltered(String rawArtist, String rawTitle, String text) {
        if (!text.contains("sped") && !text.contains("speed") && !text.contains("slowed") && !text.contains("nightcore") && !text.contains("daycore")
            && !text.contains("ускоренная") && !text.contains("замедленная")) {
            return false; // nearly all songs
        }
        final String artist = clean(rawArtist), title = withoutNumber(clean(rawTitle));
        if (words(artist).contains("nightcore")) {
            return true;
        }
        boolean named = false;
        int start = 0;
        char opened = ' ';
        for (int i = 0; i <= title.length(); i++) {
            final boolean end = i == title.length();
            final char c = end ? ' ' : title.charAt(i);
            final boolean open = c == '(' || c == '[' || c == '{', close = c == ')' || c == ']' || c == '}';
            final boolean dash = !end && title.startsWith(" - ", i);
            if (!end && !open && !close && !dash) {
                continue;
            }
            final String raw = title.substring(start, i);
            final ArrayList<String> part = words(raw);
            if (dash && !named) {
                if (part.contains("nightcore")) {
                    return true; // "Nightcore - Title"
                }
                if (words(artist).isEmpty() || primary(raw).equals(primary(artist))) {
                    part.clear(); // "Artist - Title": the title only begins here
                }
            }
            for (int j = 0; j < part.size(); j++) {
                final int after = alteredAt(part, j);
                if (after > j && (opened == '(' || (named || j > 0) && ALTERED_ENDS.containsAll(part.subList(after, part.size())))) {
                    return true;
                }
            }
            named |= !part.isEmpty();
            opened = open ? '(' : ' ';
            start = i + 1;
        }
        return false;
    }

    /** @return where the name of a changed version that begins here ends, the same place when there is none */
    private static int alteredAt(ArrayList<String> words, int at) {
        final String word = words.get(at);
        if (ALTERED.contains(word)) {
            return at + 1;
        }
        return (word.equals("sped") || word.equals("speed")) && at + 1 < words.size() && words.get(at + 1).equals("up") ? at + 2 : at;
    }

    /** Lower case, plain dashes and spaces, no extension of a file, no links and names of channels. */
    private static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = searchable(plain(raw));
        for (String extension : EXTENSIONS) {
            if (text.endsWith(extension)) {
                text = text.substring(0, text.length() - extension.length());
                break;
            }
        }
        final StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            result.append(Character.isWhitespace(c) || c == '\u00A0' ? ' ' : c == '–' || c == '—' || c == '−' ? '-' : c);
        }
        final StringBuilder kept = new StringBuilder(result.length());
        for (String word : result.toString().split(" ")) {
            if (isLink(word)) {
                continue;
            }
            // names of files have "_" for a space, but the one of a channel is whole
            for (String part : word.split("_")) {
                if (part.isEmpty() || isSite(part)) {
                    continue;
                }
                if (kept.length() > 0) {
                    kept.append(' ');
                }
                kept.append(part);
            }
        }
        return kept.toString();
    }

    /** Without the marks over the letters: "Beyoncé" is typed as "Beyonce" just as often. */
    private static String plain(String text) {
        boolean marked = false;
        for (int i = 0; i < text.length() && !marked; i++) {
            final char c = text.charAt(i);
            marked = c >= 0xC0 && (c < 0x410 || c > 0x44F);
        }
        if (!marked) {
            return text;
        }
        final String parts = Normalizer.normalize(text, Normalizer.Form.NFD);
        final StringBuilder result = new StringBuilder(parts.length());
        for (int i = 0; i < parts.length(); i++) {
            final char c = parts.charAt(i);
            // "й" is a letter of its own, not "и" with a mark
            if (Character.getType(c) != Character.NON_SPACING_MARK || c == '\u0306') {
                result.append(c);
            }
        }
        return Normalizer.normalize(result, Normalizer.Form.NFC);
    }

    private static boolean isLink(String word) {
        final String bare = withoutBrackets(word);
        return bare.startsWith("@") && bare.length() > 1 || bare.startsWith("www.") || bare.contains("://") || bare.contains("t.me/");
    }

    private static boolean isSite(String word) {
        final String bare = withoutBrackets(word);
        for (String site : SITES) {
            if (bare.length() > site.length() && bare.endsWith(site)) {
                return true;
            }
        }
        return false;
    }

    private static String withoutBrackets(String word) {
        int from = 0, to = word.length();
        while (from < to && "([{«\"".indexOf(word.charAt(from)) >= 0) {
            from++;
        }
        while (to > from && ")]}»\",".indexOf(word.charAt(to - 1)) >= 0) {
            to--;
        }
        return word.substring(from, to);
    }

    /** "01. Title", "1) Title", "01 - Title" and "01 Title" of a rip, but not "99 problems". */
    private static String withoutNumber(String title) {
        int digits = 0;
        while (digits < title.length() && Character.isDigit(title.charAt(digits))) {
            digits++;
        }
        if (digits == 0 || digits > 2 || digits == title.length()) {
            return title;
        }
        final char next = title.charAt(digits);
        final boolean numbered = title.startsWith(" - ", digits)
            || (next == '.' || next == ')') && digits + 1 < title.length() && !Character.isDigit(title.charAt(digits + 1))
            || digits == 2 && title.charAt(0) == '0' && (next == ' ' || next == '-');
        if (!numbered) {
            return title;
        }
        int start = digits;
        while (start < title.length() && " .)-".indexOf(title.charAt(start)) >= 0) {
            start++;
        }
        return start == title.length() ? title : title.substring(start);
    }

    /** The first of the artists: the guests are named in one copy and forgotten in another. */
    private static String primary(String artist) {
        int start = 0;
        for (int i = 0; i <= artist.length(); i++) {
            if (i == artist.length() || ",;&/+".indexOf(artist.charAt(i)) >= 0) {
                final ArrayList<String> name = new ArrayList<>();
                for (String word : words(artist.substring(start, i))) {
                    if (!name.isEmpty() && (GUESTS.contains(word) || word.equals("x") || word.equals("х") || word.equals("vs"))) {
                        break;
                    }
                    name.add(word);
                }
                if (name.size() > 1 && name.get(0).equals("the")) {
                    name.remove(0);
                }
                if (!name.isEmpty()) {
                    return join(name);
                }
                start = i + 1;
            }
        }
        return artist.trim(); // only signs, as in "!!!"
    }

    /** Words of a title. What is in brackets or after a dash stays when it names a version: a remix is another song. */
    private static ArrayList<String> titleWords(String title) {
        final ArrayList<String> result = new ArrayList<>();
        int start = 0;
        boolean aside = false;
        for (int i = 0; i <= title.length(); i++) {
            final boolean end = i == title.length();
            final char c = end ? ' ' : title.charAt(i);
            final boolean open = c == '(' || c == '[' || c == '{', close = c == ')' || c == ']' || c == '}';
            final boolean dash = !end && title.startsWith(" - ", i);
            if (!end && !open && !close && !dash) {
                continue;
            }
            addPart(result, words(title.substring(start, i)), aside);
            start = i + 1;
            aside = open || dash;
        }
        if (result.isEmpty() && !title.trim().isEmpty()) {
            final ArrayList<String> all = words(title); // nothing but asides, or signs only
            if (all.isEmpty()) {
                all.add(title.trim());
            }
            return all;
        }
        return result;
    }

    private static void addPart(ArrayList<String> to, ArrayList<String> part, boolean aside) {
        if (aside && (isNoise(part) || !part.isEmpty() && GUESTS.contains(part.get(0)))) {
            return;
        }
        for (int i = 0; i < part.size(); i++) {
            if (GUESTS.contains(part.get(i)) && i > 0) {
                return;
            }
            to.add(part.get(i));
        }
    }

    private static boolean isNoise(ArrayList<String> part) {
        if (part.size() == 2 && part.get(0).equals("original") && part.get(1).equals("mix")) {
            return true;
        }
        for (String word : part) {
            if (!NOISE.contains(word) && !isNumber(word)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNameless(ArrayList<String> title) {
        boolean named = false;
        for (String word : title) {
            if (NAMELESS.contains(word)) {
                named = true;
            } else if (!isNumber(word)) {
                return false;
            }
        }
        return named;
    }

    private static boolean isNumber(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (!Character.isDigit(word.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Letters and digits; an apostrophe does not break a word. */
    private static ArrayList<String> words(String text) {
        final ArrayList<String> result = new ArrayList<>();
        final StringBuilder word = new StringBuilder();
        for (int i = 0; i <= text.length(); i++) {
            final char c = i == text.length() ? ' ' : text.charAt(i);
            if (Character.isLetterOrDigit(c) || Character.isSurrogate(c) || Character.getType(c) == Character.NON_SPACING_MARK) {
                word.append(c);
            } else if (c != '\'' && c != '’' && c != '`' && word.length() > 0) {
                result.add(word.toString());
                word.setLength(0);
            }
        }
        return result;
    }

    private static String join(ArrayList<String> words) {
        final StringBuilder result = new StringBuilder();
        for (String word : words) {
            if (result.length() > 0) {
                result.append(' ');
            }
            result.append(word);
        }
        return result.toString();
    }
}
