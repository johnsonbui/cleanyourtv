package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class QuickSettingsOrderTest {
    private static List<String> l(String... keys) {
        return Arrays.asList(keys);
    }

    @Test
    public void savedOrderWins() {
        assertEquals(l("c", "a", "b"), QuickSettingsActivity.merge(l("c", "a", "b"), l("a", "b", "c")));
    }

    @Test
    public void newRowFollowsItsDefaultNeighbour() {
        // "n" was added after "b" in a later build; it lands after "b" wherever the owner put "b".
        assertEquals(l("b", "n", "a", "c"), QuickSettingsActivity.merge(l("b", "a", "c"), l("a", "b", "n", "c")));
    }

    @Test
    public void newFirstRowStaysFirst() {
        assertEquals(l("n", "c", "a"), QuickSettingsActivity.merge(l("c", "a"), l("n", "a", "c")));
    }

    @Test
    public void goneRowsAndDuplicatesDrop() {
        assertEquals(l("b", "a"), QuickSettingsActivity.merge(l("x", "b", "b", "a"), l("a", "b")));
    }

    @Test
    public void newRowStaysAboveMore() {
        // "b" was folded under More; "n" follows "b" by default but must not be folded away unseen.
        assertEquals(l("a", "n", "quick_more", "b"),
                QuickSettingsActivity.merge(l("a", "quick_more", "b"), l("a", "b", "n", "quick_more")));
    }

    @Test
    public void moreAddedToAnOldOrderGoesLast() {
        assertEquals(l("b", "a", "quick_more"), QuickSettingsActivity.merge(l("b", "a"), l("a", "b", "quick_more")));
    }
}
