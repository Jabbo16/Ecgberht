package bwem;

import bwapi.WalkPosition;
import ecgberht.Util.Util;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** In package bwem, the only place that can build an Area without a game. */
class TileConnectivityTest {

    private static Area area(int id, int groupId) {
        Area a = new Area(new AreaId(id), new WalkPosition(0, 0), 0, null) {
        };
        a.groupId = groupId;
        return a;
    }

    @Test
    void tileOfAnotherAreaWithItsCornerInTheStartAreaIsConnected() {
        // Jade: the start at (117,7) is in area 2, and so is the corner of tile (112,34) of area 19
        assertTrue(Util.isConnected(area(2, 1), area(19, 1)));
        assertFalse(Util.isConnected(area(2, 1), area(19, 2)));
    }
}
