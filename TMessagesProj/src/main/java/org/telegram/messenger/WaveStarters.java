package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Musigram: public channels the wave starts from when the user has little music: by the genres the user has chosen. Also
 * how much of the wave they take. Knows nothing about Android and requests.
 */
public final class WaveStarters {

    /** With fewer own songs the wave asks for genres. */
    static final int ASK_UNDER = 50;
    /** With so many own songs the usual wave plays nothing of other channels; it goes there evenly. */
    static final int ENOUGH = 150;
    /** The most channels for all the chosen genres. */
    static final int CHANNELS = 12;
    /** In the usual wave a channel of others does not come again within so many tracks, while there are more of them. */
    static final int APART = 3;

    /** As in docs/wave-starters.txt, which the app asks for anew: this is for when it does not get it. */
    static final String BUNDLED = ""
        + "pop: musicacosmo coolmusicbest pesni_vk_treky topmusicauto\n"
        + "rock: rok_muzyka RocknRollZone rock_albums\n"
        + "metal: rock_albums heart_c0re metallos\n"
        + "punk: AllNewPunk postpankm heart_c0re\n"
        + "rap: hip_hop_classic houseofrealrapandrnb tMusicRap\n"
        + "electronic: fresh_electronic_music Ele_music breakbeatmusic secretmusicbox\n"
        + "house: deephouse_musik_sound minimal_techno_deep labutenmusic techtroit\n"
        + "dnb: Drum_and_Bass_music UNDERGROUNDSOUND breakbeatmusic\n"
        + "phonk: nephonk pb_brazil phonkline\n"
        + "kpop: newkpopmusic\n"
        + "jazz: jazzclub ShadesOfGoodTaste JazzBluesSoulFunk Nujazzz\n"
        + "classical: classmus chiline\n"
        + "medieval: medievalmusic celtic_music nordic_music\n"
        + "chill: lofi_hiphop musicbuddhabar musicforelax chillhop\n"
        + "ost: deltaruneost omorimusic touhou_ost SuperProSound undertaleostbytobyfox doujinmusic_tg personaost mysoundtrackset animeostsoundtrack bandas_sonorasBSO\n"
        + "retro: eurodiscoteka Music80l90l2000l2010 muzicussr\n"
        + "latin: bachatamusic SalsaSong KizombaSong\n";

    private WaveStarters() {}

    /** Genres in the order they are shown. */
    public static List<String> genres() {
        return new ArrayList<>(parse(BUNDLED).keySet());
    }

    /** What part of the usual wave is of channels that are not of the user. @param songs of the user */
    static double share(int songs) {
        return Math.max(0, 1 - songs / (double) ENOUGH);
    }

    /** Names of channels by genre; lines that say nothing are passed by. */
    static LinkedHashMap<String, List<String>> parse(String text) {
        final LinkedHashMap<String, List<String>> result = new LinkedHashMap<>();
        for (String line : text == null ? new String[0] : text.split("\n")) {
            final int colon = line.indexOf(':');
            if (colon <= 0 || line.startsWith("#")) {
                continue;
            }
            final ArrayList<String> names = new ArrayList<>();
            for (String name : line.substring(colon + 1).trim().split("\\s+")) {
                if (name.matches("[A-Za-z][A-Za-z0-9_]{3,31}")) {
                    names.add(name);
                }
            }
            if (!names.isEmpty()) {
                result.put(line.substring(0, colon).trim(), names);
            }
        }
        return result;
    }

    /** Channels of the genres, one of each genre in turn. @param fresh the list of GitHub, null when there is none; a genre it does not have is taken from the app */
    static ArrayList<String> channels(Collection<String> genres, String fresh) {
        final Map<String, List<String>> known = parse(BUNDLED);
        for (Map.Entry<String, List<String>> line : parse(fresh).entrySet()) {
            if (known.containsKey(line.getKey())) {
                known.put(line.getKey(), line.getValue());
            }
        }
        final ArrayList<String> result = new ArrayList<>();
        final ArrayList<String> there = new ArrayList<>(); // names are the same in any case
        boolean more = true;
        for (int i = 0; more; i++) {
            more = false;
            for (String genre : genres) {
                final List<String> names = known.containsKey(genre) ? known.get(genre) : Collections.emptyList();
                if (i >= names.size()) {
                    continue;
                }
                more = true;
                if (result.size() < CHANNELS && !there.contains(names.get(i).toLowerCase(Locale.ROOT))) {
                    there.add(names.get(i).toLowerCase(Locale.ROOT));
                    result.add(names.get(i));
                }
            }
        }
        return result;
    }

    /** As it is kept: null when the user was not asked, empty when the user has chosen nothing. */
    static ArrayList<String> load(String saved) {
        if (saved == null) {
            return null;
        }
        final ArrayList<String> result = new ArrayList<>(genres());
        result.retainAll(Arrays.asList(saved.split(",")));
        return result;
    }

    static String save(Collection<String> genres) {
        return String.join(",", genres);
    }
}
