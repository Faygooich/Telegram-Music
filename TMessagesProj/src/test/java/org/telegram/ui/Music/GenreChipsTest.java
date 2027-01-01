package org.telegram.ui.Music;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class GenreChipsTest {

    @Test
    public void noChipIsLeftAlone() {
        // one by one they would go as 4, 4 and 1
        assertArrayEquals(new int[]{3, 6, 9}, GenreChips.rows(new int[]{20, 20, 20, 20, 20, 20, 20, 20, 20}, 5, 100));
    }

    @Test
    public void rowsAreAsFewAsTheyCanBe() {
        assertArrayEquals(new int[]{4}, GenreChips.rows(new int[]{20, 20, 20, 20}, 5, 95));
        assertArrayEquals(new int[]{2, 4}, GenreChips.rows(new int[]{20, 20, 20, 20}, 5, 94));
    }

    @Test
    public void tooLongChipHasItsOwnRow() {
        assertArrayEquals(new int[]{1, 2, 3}, GenreChips.rows(new int[]{20, 200, 20}, 5, 100));
        assertArrayEquals(new int[0], GenreChips.rows(new int[0], 5, 100));
    }
}
