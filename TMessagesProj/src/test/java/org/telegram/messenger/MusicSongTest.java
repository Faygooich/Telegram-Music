package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MusicSongTest {

    private static void same(String artist, String title, String otherArtist, String otherTitle) {
        assertNotNull(MusicSong.keyOf(artist, title));
        assertEquals(MusicSong.keyOf(artist, title), MusicSong.keyOf(otherArtist, otherTitle));
    }

    private static void different(String artist, String title, String otherArtist, String otherTitle) {
        assertNotEquals(MusicSong.keyOf(artist, title), MusicSong.keyOf(otherArtist, otherTitle));
    }

    @Test
    public void alteredVersions() {
        final String[][] altered = {
            {"Artist", "Song (sped up)"}, {"Artist", "Song [Sped-Up Version]"}, {"Artist", "Song (speed up)"}, {"Artist", "Song - slowed"}, {"Artist", "Song (Slowed + Reverb)"},
            {"Artist", "Song slowed + reverb"}, {"Artist", "Song – Nightcore"}, {"Artist", "Song (super slowed)"}, {"Artist", "Song_sped_up.mp3"}, {"Artist", "Artist - Song sped up"},
            {"Artist", "Song (Daycore)"}, {"Артист", "Песня (ускоренная версия)"}, {"Артист", "Песня замедленная"}, {"Nightcore Lab", "Song"}, {"Zen", "Nightcore - Song"}, {null, "Artist - Song (slowed)"}
        };
        for (String[] tags : altered) {
            assertTrue(tags[0] + " / " + tags[1], new MusicSong(tags[0], tags[1], 200, 0).altered);
        }
        final String[][] plain = {
            {"Artist", "Song"}, {"Artist", "Speed Up"}, {"Artist", "Artist - Speed Up"}, {null, "Artist - Speed Up"}, {"Artist", "Slowed"}, {"Slowed", "Song"}, {"Artist", "Slowed Down Heart"},
            {"Artist", "Nightcore"}, {"Artist", "Speed"}, {"Artist", "Need for Speed (Up)"}, {"Artist", "Song (Remix)"}, {"Artist", "Sped up my life"}, {null, null}, {"", ""}
        };
        for (String[] tags : plain) {
            assertFalse(tags[0] + " / " + tags[1], new MusicSong(tags[0], tags[1], 200, 0).altered);
        }
    }

    @Test
    public void copiesAreOneSong() {
        same("Кино", "Группа крови", "КИНО", "Группа Крови ");
        same("Кино", "Звезда по имени Солнце", "Кино", "Звезда по имени Солнце (Official Video) [320 kbps]");
        same("Земфира", "Ещё", "Земфира", "Еще");
        same("Beyoncé", "Halo", "Beyonce", "Halo");
        same("Queen", "Don't Stop Me Now", "Queen", "Dont Stop Me Now - Remastered 2011");
        same("The Beatles", "Help!", "Beatles", "Help");
        same("Eminem", "Stan (feat. Dido)", "Eminem feat. Dido", "Stan");
        same("Eminem, Dido", "Stan", "Eminem & Dido", "Stan");
        same("Кино", "Кукушка", "Кино", "Кукушка (@music_channel)");
        same("Кино", "Кукушка", "Кино", "Кукушка [zaycev.net]");
        same("Кино", "Кукушка", "", "Кино_-_Кукушка_zaycev.net.mp3");
        same("Кино", "Кукушка", "Кино", "Кукушка t.me/music_channel");
    }

    @Test
    public void artistInTheTitle() {
        same("Кино", "Пачка сигарет", "", "Кино - Пачка сигарет.mp3");
        same("Кино", "Пачка сигарет", "Unknown artist", "01. Кино — Пачка сигарет");
        same("Кино", "Пачка сигарет", "Кино", "Кино - Пачка сигарет");
        same("Кино", "Пачка сигарет", null, "Кино_-_Пачка_сигарет");
    }

    /** An artist left out of the wave by the name is the one of the songs. */
    @Test
    public void artistByName() {
        assertEquals(new MusicSong("Beyoncé", "Halo", 0, 0).artist(), MusicSong.artistOf("Beyonce"));
        assertEquals(new MusicSong("Кино", "Кукушка", 0, 0).artist(), MusicSong.artistOf("КИНО "));
        assertEquals(new MusicSong("Eminem feat. Dido", "Stan", 0, 0).artist(), MusicSong.artistOf("Eminem"));
        assertNull(MusicSong.artistOf(null));
        assertNull(MusicSong.artistOf(""));
    }

    @Test
    public void versionsAreOtherSongs() {
        different("Queen", "Love of My Life", "Queen", "Love of My Life (Live)");
        different("Queen", "Love of My Life", "Queen", "Love of My Life - Live at Wembley");
        different("Moby", "Porcelain", "Moby", "Porcelain (Someone Remix)");
        different("Moby", "Porcelain", "Someone", "Porcelain");
        different("Кино", "Кукушка", "Полина Гагарина", "Кукушка");
    }

    @Test
    public void numbersThatBelongToTheTitle() {
        different("Jay-Z", "99 Problems", "Jay-Z", "Problems");
        different("Someone", "Part 1", "Someone", "Part 2");
        assertNotNull(MusicSong.keyOf("Adele", "25"));
    }

    @Test
    public void namelessFilesAreNobodysCopies() {
        assertNull(MusicSong.keyOf("", "track_01_final.mp3"));
        assertNull(MusicSong.keyOf(null, null));
        assertNull(MusicSong.keyOf("Кино", "Track 01"));
        assertNull(MusicSong.keyOf("Unknown artist", "Кукушка"));
        final MusicSong a = new MusicSong("", "track_01_final.mp3", 200, 1), b = new MusicSong("", "track_01_final.mp3", 200, 2);
        assertFalse(a.isSame(b));
        assertTrue(a.isSame(new MusicSong("", "track_01_final.mp3", 200, 1)));
    }

    @Test
    public void lengthTellsVersions() {
        final MusicSong song = new MusicSong("Кино", "Кукушка", 398, 1);
        assertTrue(song.isSame(new MusicSong("Кино", "Кукушка", 400, 2)));
        assertFalse(song.isSame(new MusicSong("Кино", "Кукушка", 401, 2)));
        assertFalse(song.isSame(new MusicSong("Кино", "Кукушка", 0, 2)));
        assertFalse(new MusicSong("Кино", "Кукушка", 0, 1).isSame(new MusicSong("Кино", "Кукушка", 0, 2)));
    }

    @Test
    public void indexFindsAnyCopy() {
        final MusicSong.Index<String> index = new MusicSong.Index<>();
        assertTrue(index.add(new MusicSong("Кино", "Кукушка", 398, 1), "first"));
        assertFalse(index.add(new MusicSong("КИНО", "Кукушка", 399, 2), "copy"));
        assertTrue(index.add(new MusicSong("Кино", "Кукушка", 300, 3), "live"));
        assertTrue(index.add(new MusicSong("", "track 1", 398, 4), "nameless"));
        assertEquals("first", index.get(new MusicSong("", "", 0, 2)));
        assertEquals("first", index.get(new MusicSong("Кино", "Кукушка", 397, 9)));
        assertEquals("live", index.get(new MusicSong("Кино", "Кукушка", 301, 9)));
        assertNull(index.get(new MusicSong("", "track 1", 398, 9)));
    }
}
