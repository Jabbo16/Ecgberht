package ecgberht.bweb;

import bwem.Area;
import bwem.ChokePoint;
import ecgberht.Strategy;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.UnitType;

import java.util.*;

public class Wall {
    private Area area;
    private ChokePoint choke;
    private List<TilePosition> defenses = new ArrayList<>();
    private Map<TilePosition, UnitType> large = new LinkedHashMap<>();
    private Map<TilePosition, UnitType> medium = new LinkedHashMap<>();
    private Map<TilePosition, UnitType> small = new LinkedHashMap<>();
    private Set<TilePosition> opening = new LinkedHashSet<>();
    private TilePosition door;
    private Position centroid;

    public Wall(Area area, ChokePoint choke) {
        this.area = area;
        this.choke = choke;
    }

    public Area getArea() { return area; }
    public ChokePoint getChoke() { return choke; }
    public List<TilePosition> getDefenses() { return defenses; }
    public Map<TilePosition, UnitType> getLargeDisplays() { return large; }
    public Map<TilePosition, UnitType> getMediumDisplays() { return medium; }
    public Map<TilePosition, UnitType> getSmallDisplays() { return small; }
    public TilePosition getDoor() { return door; }
    public Position getCentroid() { return centroid; }

    /** Tiles that must stay free so our own units can walk through the wall. */
    public Set<TilePosition> getOpening() { return opening; }

    public boolean isValid() {
        return !large.isEmpty() || !medium.isEmpty() || !small.isEmpty();
    }

    private boolean isStarted() {
        for (TilePosition t : large.keySet()) if (BWEB.isUsed(t, 1, 1) != null) return true;
        for (TilePosition t : medium.keySet()) if (BWEB.isUsed(t, 1, 1) != null) return true;
        return false;
    }

    void addBuilding(TilePosition pos, UnitType type) {
        (type.tileWidth() >= 4 ? large : type.tileWidth() == 3 ? medium : small).put(pos, type);
    }

    public void setDoor(TilePosition door) { this.door = door; }
    public void setCentroid(Position centroid) { this.centroid = centroid; }

    public void reserveTiles() {
        for (Map.Entry<TilePosition, UnitType> e : large.entrySet()) {
            BWEB.addReserve(e.getKey(), e.getValue().tileWidth(), e.getValue().tileHeight());
        }
        for (Map.Entry<TilePosition, UnitType> e : medium.entrySet()) {
            BWEB.addReserve(e.getKey(), e.getValue().tileWidth(), e.getValue().tileHeight());
        }
        for (Map.Entry<TilePosition, UnitType> e : small.entrySet()) {
            BWEB.addReserve(e.getKey(), e.getValue().tileWidth(), e.getValue().tileHeight());
        }
        for (TilePosition tile : opening) BWEB.addReserve(tile, 1, 1);
        for (TilePosition def : defenses) {
            BWEB.addReserve(def, UnitType.Terran_Bunker.tileWidth(), UnitType.Terran_Bunker.tileHeight());
        }
    }

    public static class Walls {
        private static List<Wall> allWalls = new ArrayList<>();
        private static Wall mainWall = null;
        private static Wall naturalWall = null;

        public static List<Wall> getWalls() { return allWalls; }
        public static Wall getMainWall() { return mainWall; }
        public static Wall getNaturalWall() { return naturalWall; }

        /** Wall that the strategy builds, or null. */
        public static Wall getActiveWall(Strategy strat) {
            if (strat == null || strat.proxy) return null;
            if (strat.wallNatural && naturalWall != null) return naturalWall;
            return strat.wallMain ? mainWall : null;
        }

        public static Wall getClosestWall(TilePosition here) {
            Wall best = null;
            double distBest = Double.MAX_VALUE;
            for (Wall w : allWalls) {
                if (w.getCentroid() == null) continue;
                double dist = here.getDistance(w.getCentroid().toTilePosition());
                if (dist < distBest) {
                    distBest = dist;
                    best = w;
                }
            }
            return best;
        }

        public static String describe() {
            return "Main wall: " + describe(mainWall) + ", natural wall: " + describe(naturalWall);
        }

        private static String describe(Wall w) {
            return w == null ? "none" : w.large.keySet() + " " + w.medium.keySet() + " door " + w.door;
        }

        public static boolean blocksOpening(TilePosition pos, UnitType type) {
            if (allWalls.isEmpty()) return false;
            int width = type.tileWidth() + (type.canBuildAddon() ? 2 : 0);
            Wall active = getActiveWall(ecgberht.Ecgberht.getGs().getStrat());
            for (Wall w : allWalls) {
                if (w != active && !w.isStarted()) continue;
                for (TilePosition t : w.opening) {
                    if (t.getX() >= pos.getX() && t.getX() < pos.getX() + width
                            && t.getY() >= pos.getY() && t.getY() < pos.getY() + type.tileHeight()) return true;
                }
            }
            return false;
        }

        public static void findWalls() {
            allWalls.clear();
            mainWall = null;
            naturalWall = null;

            WallCache cache = new WallCache(ecgberht.Ecgberht.getGs().getGame().mapHash());
            Station startMain = Station.Stations.getStartingMain();
            if (startMain != null && startMain.getChoke() != null && startMain.getBase().getArea() != null) {
                Wall wall = new Wall(startMain.getBase().getArea(), startMain.getChoke());
                if (cache.solve(wall, "main", startMain.getBase().getLocation())) {
                    wall.reserveTiles();
                    mainWall = wall;
                    allWalls.add(wall);
                }
            }

            Station startNat = Station.Stations.getStartingNatural();
            if (startNat != null && startNat.getChoke() != null && startNat.getBase().getArea() != null) {
                Wall wall = new Wall(startNat.getBase().getArea(), startNat.getChoke());
                if (cache.solve(wall, "natural", startNat.getBase().getLocation())) {
                    wall.reserveTiles();
                    naturalWall = wall;
                    allWalls.add(wall);
                }
            }
        }
    }
}
