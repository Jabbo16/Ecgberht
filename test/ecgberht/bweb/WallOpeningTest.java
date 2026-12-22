package ecgberht.bweb;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class WallOpeningTest {

    private static final int[] INSIDE = {5, 1};
    private static final int[] OUTSIDE = {5, 9};

    /** 11x11 room with a wall in row 5 that is open only at the given columns. */
    private static boolean[][] wallWithGaps(int... gaps) {
        boolean[][] free = new boolean[11][11];
        for (boolean[] column : free) Arrays.fill(column, true);
        free = WallOpening.without(free, 0, 5, 11, 1);
        for (int x : gaps) free[x][5] = true;
        return free;
    }

    @Test
    void findsTheOnlyOpening() {
        WallOpening two = WallOpening.find(wallWithGaps(2, 3), INSIDE, OUTSIDE);
        assertNotNull(two);
        assertEquals(2, two.size);
        assertEquals(2, two.x);

        WallOpening three = WallOpening.find(wallWithGaps(2, 3, 4), INSIDE, OUTSIDE);
        assertNotNull(three);
        assertEquals(3, three.size);
    }

    @Test
    void rejectsWallsThatAreClosedOrTooOpen() {
        assertNull(WallOpening.find(wallWithGaps(), INSIDE, OUTSIDE), "our own units could not leave");
        assertNull(WallOpening.find(wallWithGaps(2), INSIDE, OUTSIDE), "too narrow for Tanks");
        assertNull(WallOpening.find(wallWithGaps(2, 3, 4, 5), INSIDE, OUTSIDE), "too wide");
        assertNull(WallOpening.find(wallWithGaps(2, 3, 8), INSIDE, OUTSIDE), "second way through");
    }
}
