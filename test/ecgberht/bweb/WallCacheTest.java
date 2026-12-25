package ecgberht.bweb;

import bwapi.Position;
import bwapi.TilePosition;
import bwapi.UnitType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

public class WallCacheTest {

    private static final TilePosition BASE = new TilePosition(7, 116);
    private static final Predicate<Wall> NO_SEARCH = wall -> fail("The wall was known");

    /** Search that finds a Barracks at the given column. */
    private static Predicate<Wall> barracksAt(int x) {
        return wall -> {
            wall.addBuilding(new TilePosition(x, 20), UnitType.Terran_Barracks);
            wall.addBuilding(new TilePosition(x + 4, 21), UnitType.Terran_Supply_Depot);
            wall.getDefenses().add(new TilePosition(x, 25));
            wall.getOpening().add(new TilePosition(x - 1, 20));
            wall.setDoor(new TilePosition(x - 1, 20));
            wall.setCentroid(new Position(x * 32, 640));
            return true;
        };
    }

    private static Wall solve(Path root, String kind, Predicate<Wall> search, boolean expected) {
        Wall wall = new Wall(null, null);
        assertEquals(expected, new WallCache(root, "hash").solve(wall, kind, BASE, search));
        return wall;
    }

    private static void moveWritten(Path root, String folder) throws IOException {
        Files.createDirectories(root.resolve(folder));
        Files.move(root.resolve("write/walls_hash.json"), root.resolve(folder).resolve("walls_hash.json"));
    }

    @Test
    void searchedWallsAreReadInTheNextGame(@TempDir Path root) throws IOException {
        Wall searched = solve(root, "main", barracksAt(30), true);
        moveWritten(root, "read");

        Wall read = solve(root, "main", NO_SEARCH, true);
        assertEquals(searched.getLargeDisplays(), read.getLargeDisplays());
        assertEquals(searched.getMediumDisplays(), read.getMediumDisplays());
        assertEquals(searched.getDefenses(), read.getDefenses());
        assertEquals(searched.getOpening(), read.getOpening());
        assertEquals(searched.getDoor(), read.getDoor());
        assertEquals(searched.getCentroid(), read.getCentroid());
        assertFalse(Files.exists(root.resolve("write/walls_hash.json")), "Known walls are not written again");
    }

    @Test
    void placesWithoutAWallAreNotSearchedAgainAndNewOnesJoinTheFile(@TempDir Path root) throws IOException {
        solve(root, "natural", wall -> false, false);
        moveWritten(root, "read");
        solve(root, "main", barracksAt(30), true);
        Files.delete(root.resolve("read/walls_hash.json"));
        moveWritten(root, "read");

        solve(root, "natural", NO_SEARCH, false);
        solve(root, "main", NO_SEARCH, true);
    }

    @Test
    void wallsOfTheBotReplaceLearnedOnes(@TempDir Path root) throws IOException {
        solve(root, "main", barracksAt(30), true);
        moveWritten(root, "AI");
        Files.createDirectories(root.resolve("empty"));
        solve(root.resolve("empty"), "main", barracksAt(50), true);
        Files.createDirectories(root.resolve("read"));
        Files.move(root.resolve("empty/write/walls_hash.json"), root.resolve("read/walls_hash.json"));

        assertTrue(solve(root, "main", NO_SEARCH, true).getLargeDisplays().containsKey(new TilePosition(30, 20)));
    }

    @Test
    void damagedFilesAndOtherVersionsAreIgnored(@TempDir Path root) throws IOException {
        Files.createDirectories(root.resolve("AI"));
        Files.write(root.resolve("AI/walls_hash.json"), "{\"version\":0,\"walls\":{\"main 7,116\":{}}}".getBytes());
        Files.createDirectories(root.resolve("read"));
        Files.write(root.resolve("read/walls_hash.json"), "{broken".getBytes());

        assertTrue(solve(root, "main", barracksAt(30), true).isValid());
    }

    @Test
    void damagedWallsAreSearchedAgain(@TempDir Path root) throws IOException {
        Files.createDirectories(root.resolve("AI"));
        for (String wall : new String[]{"{}", "null", "{\"buildings\":{\"Nothing\":[[1,2]]},\"bunkers\":[],\"opening\":[]}"}) {
            String json = "{\"version\":" + WallCache.VERSION + ",\"walls\":{\"main 7,116\":" + wall + "}}";
            Files.write(root.resolve("AI/walls_hash.json"), json.getBytes());
            assertTrue(solve(root, "main", barracksAt(30), true).isValid(), wall);
        }
    }
}
