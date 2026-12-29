package bwapi;

import bwem.BWEM;
import bwem.BWMap;
import bwem.CPPath;
import ecgberht.Util.GroundPath;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// In package bwapi to build a Game on a map made here
class GroundPathTest {
    private static final int TILES = 96;

    // 9 rooms with walls, gaps and random rocks, where the last room has no way in
    private static BWMap map() {
        Game game = new Game();
        game.botClientData().setBuffer(new WrappedBuffer(ClientData.GameData.SIZE));
        game.setConfiguration(BWClientConfiguration.DEFAULT);
        ClientData.GameData data = game.botClientData().gameData();
        data.setMapWidth(TILES);
        data.setMapHeight(TILES);
        data.setPlayerCount(1);
        Random random = new Random(1);
        int size = TILES * 4;
        boolean[][] walkable = new boolean[size][size];
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) {
                boolean wall = x % 128 < 8 || y % 128 < 8;
                boolean gap = (x % 128 >= 56 && x % 128 < 72) || (y % 128 >= 56 && y % 128 < 72);
                boolean closed = x >= 256 && y >= 256;
                walkable[x][y] = !wall || gap && !closed;
            }
        }
        for (int rock = 0; rock < 60; rock++) {
            int x = random.nextInt(size - 24);
            int y = random.nextInt(size - 24);
            int width = 4 + random.nextInt(20);
            int height = 4 + random.nextInt(20);
            for (int i = x; i < x + width; i++) {
                for (int j = y; j < y + height; j++) walkable[i][j] = false;
            }
        }
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) data.setIsWalkable(x, y, walkable[x][y]);
        }
        game.init();
        BWEM bwem = new BWEM(game);
        bwem.initialize();
        return bwem.getMap();
    }

    @Test
    void sameResultsAsTheMapOfBwem() {
        BWMap map = map();
        GroundPath.reset();
        Random random = new Random(2);
        int crossing = 0;
        int outside = 0;
        Position[] places = new Position[600];
        for (int i = 0; i < places.length; i++) {
            places[i] = new Position(random.nextInt(TILES * 32), random.nextInt(TILES * 32));
        }
        for (int i = 0; i < 5000; i++) {
            Position a = places[random.nextInt(places.length)];
            Position b = places[random.nextInt(places.length)];
            CPPath expected = map.getPath(a, b);
            CPPath path = GroundPath.path(map, a, b);
            assertEquals(expected.size(), path == null ? 0 : path.size(), a + " " + b);
            for (int j = 0; j < expected.size(); j++) assertEquals(expected.get(j), path.get(j), a + " " + b);
            assertEquals(map.getPathLength(a, b), GroundPath.length(map, a, b), a + " " + b);
            assertEquals(map.getNearestArea(a.toTilePosition()), GroundPath.nearestArea(map, a.toTilePosition()));
            if (expected.size() > 0) crossing++;
            if (map.getArea(a.toWalkPosition()) == null) outside++;
        }
        assertTrue(map.getChokePoints().size() > 4 && crossing > 1000 && outside > 500,
                map.getChokePoints().size() + " " + crossing + " " + outside);
    }
}
