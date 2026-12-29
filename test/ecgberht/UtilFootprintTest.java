package ecgberht;

import bwapi.TilePosition;
import bwapi.UnitType;
import ecgberht.Util.Util;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UtilFootprintTest {

    @Test
    void footprintMatchesTheSetOfItsTiles() {
        UnitType type = UnitType.Terran_Command_Center;
        TilePosition topLeft = new TilePosition(10, 20);
        Set<TilePosition> tiles = new HashSet<>();
        for (int dx = 0; dx < type.tileWidth(); dx++) {
            for (int dy = 0; dy < type.tileHeight(); dy++) tiles.add(topLeft.add(new TilePosition(dx, dy)));
        }
        for (int x = 5; x < 20; x++) {
            for (int y = 15; y < 30; y++) {
                TilePosition tile = new TilePosition(x, y);
                assertEquals(tiles.contains(tile), Util.isOnFootprint(tile, topLeft, type), x + "," + y);
            }
        }
    }
}
