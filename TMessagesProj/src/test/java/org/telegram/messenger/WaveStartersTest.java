package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

public class WaveStartersTest {

    /* the list */

    /** The app and GitHub have the same list, and nothing in it is passed by as a mistake. */
    @Test
    public void bundledListIsTheOneOfDocs() throws IOException {
        File docs = new File("docs/wave-starters.txt");
        if (!docs.exists()) {
            docs = new File("../docs/wave-starters.txt"); // the tests run in the folder of the module
        }
        final StringBuilder lines = new StringBuilder();
        for (String line : new String(Files.readAllBytes(docs.toPath()), StandardCharsets.UTF_8).split("\r?\n")) {
            if (!line.startsWith("#") && !line.isEmpty()) {
                lines.append(line).append("\n");
            }
        }
        assertEquals(lines.toString(), WaveStarters.BUNDLED);
        final StringBuilder parsed = new StringBuilder();
        for (String genre : WaveStarters.genres()) {
            parsed.append(genre).append(": ").append(String.join(" ", WaveStarters.parse(WaveStarters.BUNDLED).get(genre))).append("\n");
        }
        assertEquals(WaveStarters.BUNDLED, parsed.toString());
    }

    @Test
    public void linesThatSayNothingArePassedBy() {
        assertTrue(WaveStarters.parse(null).isEmpty());
        // an answer that is not the list changes nothing
        assertEquals(WaveStarters.channels(WaveStarters.genres(), null), WaveStarters.channels(WaveStarters.genres(), "404: Not Found"));
        assertTrue(WaveStarters.parse("# pop: channel\n\nno colon\n: noname\npop:\n").isEmpty());
        assertEquals(Collections.singletonMap("pop", Arrays.asList("good_one", "other1")),
            WaveStarters.parse("pop: good_one a-b https://t.me/x abc 1digit other1\r\n"));
    }

    @Test
    public void genresGoInTurn() {
        final String fresh = "pop: pop_1 pop_2 common\nrock: rock_1 COMMON rock_3\nnobody: new_genre";
        assertEquals(Arrays.asList("pop_1", "rock_1", "pop_2", "COMMON", "rock_3"), WaveStarters.channels(Arrays.asList("pop", "rock"), fresh));
        // a genre the new list does not have is taken from the app, one the app does not know is not there
        assertEquals(WaveStarters.parse(WaveStarters.BUNDLED).get("jazz"), WaveStarters.channels(Arrays.asList("jazz", "nobody"), fresh));
        assertTrue(WaveStarters.channels(new ArrayList<>(), null).isEmpty());
    }

    @Test
    public void everyGenreIsHeard() {
        final List<String> channels = WaveStarters.channels(WaveStarters.genres().subList(0, 5), null);
        assertEquals(WaveStarters.CHANNELS, channels.size());
        assertEquals(channels.size(), new HashSet<>(channels).size());
        for (String genre : WaveStarters.genres().subList(0, 5)) {
            assertFalse(genre, Collections.disjoint(channels, WaveStarters.parse(WaveStarters.BUNDLED).get(genre)));
        }
    }

    @Test
    public void notAskedIsNotTheSameAsNothing() {
        assertNull(WaveStarters.load(null));
        assertTrue(WaveStarters.load(WaveStarters.save(new ArrayList<>())).isEmpty());
        assertEquals(Arrays.asList("rock", "jazz"), WaveStarters.load(WaveStarters.save(Arrays.asList("rock", "jazz"))));
        assertEquals(Collections.singletonList("rock"), WaveStarters.load("rock,gone"));
    }

    @Test
    public void guestsLeaveAsTheLibraryGrows() {
        assertEquals(1, WaveStarters.share(0), 0);
        assertEquals(0.5, WaveStarters.share(75), 1e-9);
        assertEquals(0, WaveStarters.share(150), 0);
        assertEquals(0, WaveStarters.share(5000), 0);
    }

    /* what is not music */

    @Test
    public void junkIsNotMusic() {
        assertTrue(WaveJunk.isJunk(10, true, true)); // a ringtone
        assertTrue(WaveJunk.isJunk(3600, true, true)); // a lecture
        assertTrue(WaveJunk.isJunk(200, false, false)); // a record without a name
        assertFalse(WaveJunk.isJunk(200, true, false));
        assertFalse(WaveJunk.isJunk(200, false, true));
        assertFalse(WaveJunk.isJunk(0, true, false)); // not known is not short
        assertFalse(WaveJunk.isJunk(45, true, false));
        assertFalse(WaveJunk.isJunk(900, true, false));
    }

    @Test
    public void channelOfMusicHasArtists() {
        assertFalse(WaveJunk.isMusic(9, 9));
        assertTrue(WaveJunk.isMusic(10, 5));
        assertFalse(WaveJunk.isMusic(11, 5));
    }
}
