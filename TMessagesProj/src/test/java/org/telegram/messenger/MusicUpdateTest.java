package org.telegram.messenger;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MusicUpdateTest {

    @Test
    public void newerVersions() {
        assertTrue(MusicUpdate.isNewer("0.2.1", "0.2.0"));
        assertTrue(MusicUpdate.isNewer("0.10.0", "0.9.1"));
        assertTrue(MusicUpdate.isNewer("1.0", "0.9.9"));
        assertTrue(MusicUpdate.isNewer("0.3.0-beta", "0.2.0"));
        assertTrue(MusicUpdate.isNewer("0.2.0.1", "0.2.0"));
    }

    @Test
    public void sameAndOlderVersions() {
        assertFalse(MusicUpdate.isNewer("0.2.0", "0.2.0"));
        assertFalse(MusicUpdate.isNewer("0.2", "0.2.0"));
        assertFalse(MusicUpdate.isNewer("0.1.9", "0.2.0"));
    }

    @Test
    public void notVersions() {
        assertFalse(MusicUpdate.isNewer(null, "0.2.0"));
        assertFalse(MusicUpdate.isNewer("", "0.2.0"));
        assertFalse(MusicUpdate.isNewer("nightly", "0.2.0"));
        assertFalse(MusicUpdate.isNewer("1..2", "0.2.0"));
    }
}
