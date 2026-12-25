package ecgberht.bweb;

import bwapi.Position;
import bwapi.TilePosition;
import bwapi.UnitType;
import com.google.gson.Gson;
import ecgberht.LearningManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/** Keeps the walls of each map: the bot brings some in bwapi-data/AI, and it adds the ones that it had to search for. */
final class WallCache {

    /** Raise it with every change of WallSolver that moves a wall, because files of other versions are ignored. */
    static final int VERSION = 1;

    private final Path root;
    private final String fileName;
    private final MapWalls known = new MapWalls();
    private boolean searchCut;

    WallCache(String mapHash) {
        this(Paths.get("bwapi-data"), mapHash);
    }

    WallCache(Path root, String mapHash) {
        this.root = root;
        fileName = "walls_" + mapHash + ".json";
        for (String folder : new String[]{"read", "AI"}) { // The walls that come with the bot replace the learned ones
            MapWalls file = LearningManager.readFirstValid(new Gson(), MapWalls.class, root.resolve(folder).resolve(fileName).toString());
            if (file == null || file.version != VERSION || file.walls == null) continue;
            file.walls.values().removeIf(WallCache::isDamaged);
            known.walls.putAll(file.walls);
        }
    }

    private static boolean isDamaged(SavedWall saved) {
        try {
            saved.fill(new Wall(null, null));
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** Fills the wall from the files, or searches for it and writes the result. False when that place has no wall. */
    boolean solve(Wall wall, String kind, TilePosition base) {
        return solve(wall, kind, base, WallSolver::solveWall);
    }

    boolean solve(Wall wall, String kind, TilePosition base, Predicate<Wall> search) {
        String key = kind + " " + base.getX() + "," + base.getY();
        SavedWall saved = known.walls.get(key);
        if (saved != null) return saved.fill(wall);
        boolean found = search.test(wall);
        searchCut |= WallSolver.wasSearchCut(); // The natural wall depends on the main one
        if (!searchCut) {
            known.walls.put(key, new SavedWall(wall));
            write();
        }
        return found;
    }

    private void write() {
        try {
            Path folder = root.resolve("write");
            folder.toFile().mkdirs(); // On the ladders it is a link, and Files.createDirectories fails with it
            String json = new Gson().toJson(known);
            Files.write(folder.resolve(fileName), json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            System.err.println("Could not write " + fileName + ": " + e);
        }
    }

    static final class MapWalls {
        int version = VERSION;
        Map<String, SavedWall> walls = new TreeMap<>();
    }

    /** Tiles as x,y pairs. Places without a wall have no buildings, so that they are not searched again. */
    static final class SavedWall {
        Map<String, List<int[]>> buildings = new TreeMap<>();
        List<int[]> bunkers = new ArrayList<>();
        List<int[]> opening = new ArrayList<>();
        int[] door;
        int[] centroid;

        SavedWall(Wall wall) {
            wall.getLargeDisplays().forEach(this::add);
            wall.getMediumDisplays().forEach(this::add);
            wall.getSmallDisplays().forEach(this::add);
            wall.getDefenses().forEach(t -> bunkers.add(pair(t)));
            wall.getOpening().forEach(t -> opening.add(pair(t)));
            if (wall.getDoor() != null) door = pair(wall.getDoor());
            if (wall.getCentroid() != null) centroid = new int[]{wall.getCentroid().getX(), wall.getCentroid().getY()};
        }

        private void add(TilePosition tile, UnitType type) {
            buildings.computeIfAbsent(type.toString(), t -> new ArrayList<>()).add(pair(tile));
        }

        private static int[] pair(TilePosition tile) {
            return new int[]{tile.getX(), tile.getY()};
        }

        private static TilePosition tile(int[] pair) {
            return new TilePosition(pair[0], pair[1]);
        }

        boolean fill(Wall wall) {
            buildings.forEach((name, tiles) -> {
                UnitType type = UnitType.valueOf(name);
                tiles.forEach(t -> wall.addBuilding(tile(t), type));
            });
            bunkers.forEach(t -> wall.getDefenses().add(tile(t)));
            opening.forEach(t -> wall.getOpening().add(tile(t)));
            if (door != null) wall.setDoor(tile(door));
            if (centroid != null) wall.setCentroid(new Position(centroid[0], centroid[1]));
            return wall.isValid();
        }
    }
}
