package ecgberht.bweb;

import bwem.BWEM;
import bwem.ChokePoint;
import org.openbw.bwapi4j.BWMap;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.WalkPosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.MineralPatch;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.VespeneGeyser;

import java.util.*;

import static ecgberht.Ecgberht.getGs;

public class BWEB {
    public static final double M_PI_D4 = 0.78539816339744830961;
    public static final double M_PI_D2 = 1.57079632679489661923;
    public static final double M_PI = 3.14159265358979323846;
    public static final double M_PI_T2 = 6.28318530717958647692;

    public static BWEM mapBWEM;

    private static int[][] reserveGrid = new int[256][256];
    private static UnitType[][] usedGrid = new UnitType[256][256];
    private static boolean[][] walkGridLarge = new boolean[256][256];
    private static boolean[][] walkGridMedium = new boolean[256][256];
    private static boolean[][] walkGridSmall = new boolean[256][256];
    private static boolean[][] walkGridFull = new boolean[256][256];

    private static Map<ChokePoint, Set<TilePosition>> chokeTiles = new HashMap<>();
    private static Map<Unit, TilePosition> trackedBuildings = new HashMap<>();
    private static Map<Unit, UnitType> trackedBuildingTypes = new HashMap<>();

    public static void onStart(BWEM bwemMap) {
        mapBWEM = bwemMap;
        resetGrids();
        PathFind.reset();
        initializeGrids();
        initializeChokeGeo();
        initializeNeutrals();
        Station.Stations.findStations();
        Wall.Walls.findWalls();
        Block.Blocks.findBlocks();
    }

    private static void resetGrids() {
        for (int x = 0; x < 256; x++) {
            Arrays.fill(reserveGrid[x], 0);
            Arrays.fill(usedGrid[x], null);
            Arrays.fill(walkGridLarge[x], false);
            Arrays.fill(walkGridMedium[x], false);
            Arrays.fill(walkGridSmall[x], false);
            Arrays.fill(walkGridFull[x], false);
        }
        chokeTiles.clear();
        trackedBuildings.clear();
        trackedBuildingTypes.clear();
    }

    private static void initializeGrids() {
        BWMap bwMap = getGs().getGame().getBWMap();
        int width = bwMap.mapWidth();
        int height = bwMap.mapHeight();

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int cnt = 0;
                for (int dx = x * 4; dx < (x * 4) + 4; dx++) {
                    for (int dy = y * 4; dy < (y * 4) + 4; dy++) {
                        WalkPosition w = new WalkPosition(dx, dy);
                        if (bwMap.isValidPosition(w) && bwMap.isWalkable(w)) {
                            cnt++;
                        }
                    }
                }
                if (cnt >= 14) {
                    walkGridFull[x][y] = true;
                }
            }
        }

        for (VespeneGeyser gas : getGs().getGame().getVespeneGeysers()) {
            TilePosition t = gas.getTilePosition();
            for (int x = t.getX(); x < t.getX() + 4; x++) {
                for (int y = t.getY(); y < t.getY() + 2; y++) {
                    if (x >= 0 && x < width && y >= 0 && y < height) {
                        usedGrid[x][y] = gas.getType();
                        walkGridFull[x][y] = false;
                    }
                }
            }
        }

        for (MineralPatch mineral : getGs().getGame().getMineralPatches()) {
            TilePosition t = mineral.getTilePosition();
            for (int x = t.getX(); x < t.getX() + 2; x++) {
                for (int y = t.getY(); y < t.getY() + 1; y++) {
                    if (x >= 0 && x < width && y >= 0 && y < height) {
                        usedGrid[x][y] = mineral.getType();
                        walkGridFull[x][y] = false;
                    }
                }
            }
        }

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                TilePosition t = new TilePosition(x, y);
                if (walkGridFull[x][y]) {
                    if (isLargeWalkable(t, bwMap)) walkGridLarge[x][y] = true;
                    if (isMediumWalkable(t, bwMap)) walkGridMedium[x][y] = true;
                    if (isSmallWalkable(t, bwMap)) walkGridSmall[x][y] = true;
                }
            }
        }
    }

    private static boolean isWalkable(BWMap map, WalkPosition w) {
        if (w.getX() < 0 || w.getX() >= map.mapWidth() * 4 || w.getY() < 0 || w.getY() >= map.mapHeight() * 4) return false;
        return map.isWalkable(w);
    }

    private static boolean isLargeWalkable(TilePosition t, BWMap map) {
        int wx = t.getX() * 4;
        int wy = t.getY() * 4;
        WalkPosition w = new WalkPosition(wx, wy);

        boolean offset1 = isWalkable(map, new WalkPosition(wx - 2, wy)) && isWalkable(map, new WalkPosition(wx - 2, wy + 1)) && isWalkable(map, new WalkPosition(wx - 2, wy + 2)) && isWalkable(map, new WalkPosition(wx - 2, wy + 3));
        boolean offset2 = isWalkable(map, new WalkPosition(wx - 1, wy)) && isWalkable(map, new WalkPosition(wx - 1, wy + 1)) && isWalkable(map, new WalkPosition(wx - 1, wy + 2)) && isWalkable(map, new WalkPosition(wx - 1, wy + 3));
        boolean offset3 = isWalkable(map, new WalkPosition(wx + 4, wy)) && isWalkable(map, new WalkPosition(wx + 4, wy + 1)) && isWalkable(map, new WalkPosition(wx + 4, wy + 2)) && isWalkable(map, new WalkPosition(wx + 4, wy + 3));
        boolean offset4 = isWalkable(map, new WalkPosition(wx + 5, wy)) && isWalkable(map, new WalkPosition(wx + 5, wy + 1)) && isWalkable(map, new WalkPosition(wx + 5, wy + 2)) && isWalkable(map, new WalkPosition(wx + 5, wy + 3));

        boolean cornersWalkable = isWalkable(map, w) && isWalkable(map, new WalkPosition(wx + 3, wy)) && isWalkable(map, new WalkPosition(wx, wy + 3)) && isWalkable(map, new WalkPosition(wx + 3, wy + 3));

        return (offset1 && offset2 && cornersWalkable) || (cornersWalkable && offset3 && offset4);
    }

    private static boolean isMediumWalkable(TilePosition t, BWMap map) {
        int wx = t.getX() * 4;
        int wy = t.getY() * 4;
        boolean offset1 = isWalkable(map, new WalkPosition(wx - 2, wy)) && isWalkable(map, new WalkPosition(wx - 2, wy + 1)) && isWalkable(map, new WalkPosition(wx - 2, wy + 2)) && isWalkable(map, new WalkPosition(wx - 2, wy + 3));
        boolean offset2 = isWalkable(map, new WalkPosition(wx - 1, wy)) && isWalkable(map, new WalkPosition(wx - 1, wy + 1)) && isWalkable(map, new WalkPosition(wx - 1, wy + 2)) && isWalkable(map, new WalkPosition(wx - 1, wy + 3));
        boolean offset3 = isWalkable(map, new WalkPosition(wx + 4, wy)) && isWalkable(map, new WalkPosition(wx + 4, wy + 1)) && isWalkable(map, new WalkPosition(wx + 4, wy + 2)) && isWalkable(map, new WalkPosition(wx + 4, wy + 3));
        boolean offset4 = isWalkable(map, new WalkPosition(wx + 5, wy)) && isWalkable(map, new WalkPosition(wx + 5, wy + 1)) && isWalkable(map, new WalkPosition(wx + 5, wy + 2)) && isWalkable(map, new WalkPosition(wx + 5, wy + 3));

        return (offset1 && offset2) || (offset2 && offset3) || (offset3 && offset4);
    }

    private static boolean isSmallWalkable(TilePosition t, BWMap map) {
        return true; // As long as tile is walkable
    }

    private static void initializeChokeGeo() {
        for (bwem.Area area : mapBWEM.getMap().getAreas()) {
            for (ChokePoint choke : area.getChokePoints()) {
                chokeTiles.putIfAbsent(choke, new HashSet<>());
                for (WalkPosition geo : choke.getGeometry()) {
                    chokeTiles.get(choke).add(geo.toTilePosition());
                }
            }
        }
    }

    private static void initializeNeutrals() {
        for (Unit unit : getGs().getGame().getAllUnits()) {
            if (!unit.getType().isNeutral()) continue;
            if (unit.exists() && unit.getType().topSpeed() == 0.0) {
                addReserve(unit.getTilePosition(), unit.getType().tileWidth(), unit.getType().tileHeight());
            }
            if (unit.getType().isBuilding() || unit.getType().isMineralField() || unit.getType() == UnitType.Resource_Vespene_Geyser) {
                addUsed(unit.getTilePosition(), unit.getType());
            }
        }
    }

    public static void onFrame() {
        if (mapBWEM == null) return;
        Iterator<Map.Entry<Unit, TilePosition>> it = trackedBuildings.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Unit, TilePosition> entry = it.next();
            Unit u = entry.getKey();
            TilePosition oldTile = entry.getValue();
            UnitType oldType = trackedBuildingTypes.get(u);
            if (u == null || !u.exists()) {
                boolean foggedEnemy = u instanceof org.openbw.bwapi4j.unit.PlayerUnit
                        && ((org.openbw.bwapi4j.unit.PlayerUnit) u).getPlayer() != null
                        && ((org.openbw.bwapi4j.unit.PlayerUnit) u).getPlayer().isEnemy()
                        && oldTile != null
                        && !getGs().getGame().getBWMap().isVisible(oldTile);
                if (foggedEnemy) continue;
                if (oldTile != null && oldType != null && !oldType.isRefinery()) {
                    removeUsed(oldTile, oldType.tileWidth(), oldType.tileHeight());
                }
                it.remove();
                trackedBuildingTypes.remove(u);
                continue;
            }
            if (u.isFlying()) {
                if (oldTile != null && oldType != null) {
                    removeUsed(oldTile, oldType.tileWidth(), oldType.tileHeight());
                    entry.setValue(null);
                }
            } else {
                TilePosition curTile = u.getTilePosition();
                UnitType curType = u.getType();
                if (oldTile == null || !oldTile.equals(curTile) || curType != oldType) {
                    if (oldTile != null && oldType != null) {
                        removeUsed(oldTile, oldType.tileWidth(), oldType.tileHeight());
                    }
                    addUsed(curTile, curType);
                    entry.setValue(curTile);
                    trackedBuildingTypes.put(u, curType);
                }
            }
        }
    }

    public static void onUnitDiscover(Unit unit) {
        if (mapBWEM == null || unit == null) return;
        TilePosition tile = unit.getTilePosition();
        UnitType type = unit.getType();
        if (tile == null || type == null) return;
        boolean gameStart = getGs().frameCount == 0;
        boolean isStaticBuilding = type.isBuilding() && !unit.isFlying();
        boolean isStaticNeutral = gameStart && type.topSpeed() == 0.0 && type.isNeutral();

        if (isStaticBuilding) {
            TilePosition prev = trackedBuildings.get(unit);
            UnitType prevType = trackedBuildingTypes.get(unit);
            if (prev != null && prevType != null && (!prev.equals(tile) || prevType != type)) {
                removeUsed(prev, prevType.tileWidth(), prevType.tileHeight());
            }
            addUsed(tile, type);
            trackedBuildings.put(unit, tile);
            trackedBuildingTypes.put(unit, type);
        } else if (isStaticNeutral) {
            addUsed(tile, type);
        }
    }

    public static void onUnitDestroy(Unit unit) {
        if (mapBWEM == null || unit == null) return;
        TilePosition trackedTile = trackedBuildings.remove(unit);
        UnitType trackedType = trackedBuildingTypes.remove(unit);
        TilePosition tile = trackedTile != null ? trackedTile : unit.getTilePosition();
        UnitType type = trackedType != null ? trackedType : unit.getType();
        if (tile == null || type == null) return;

        boolean gameStart = getGs().frameCount == 0;
        boolean okayToRemove = (type.isBuilding() && !unit.isFlying())
                || (!gameStart && type.topSpeed() == 0.0 && type.isNeutral())
                || trackedTile != null;

        if (okayToRemove) {
            if (!type.isRefinery()) {
                removeUsed(tile, type.tileWidth(), type.tileHeight());
            }
            if (type.isMineralField()) {
                removeReserve(tile, type.tileWidth(), type.tileHeight());
                BWMap bwMap = getGs().getGame().getBWMap();
                for (int x = tile.getX(); x < tile.getX() + type.tileWidth(); x++) {
                    for (int y = tile.getY(); y < tile.getY() + type.tileHeight(); y++) {
                        if (x >= 0 && x < bwMap.mapWidth() && y >= 0 && y < bwMap.mapHeight()) {
                            walkGridFull[x][y] = true;
                            walkGridSmall[x][y] = true;
                        }
                    }
                }
            }
        }
    }

    public static void addReserve(TilePosition t, int w, int h) {
        if (t == null) return;
        BWMap bwMap = getGs().getGame().getBWMap();
        for (int x = t.getX(); x < t.getX() + w; x++) {
            for (int y = t.getY(); y < t.getY() + h; y++) {
                if (x >= 0 && x < bwMap.mapWidth() && y >= 0 && y < bwMap.mapHeight()) {
                    reserveGrid[x][y]++;
                }
            }
        }
    }

    public static void removeReserve(TilePosition t, int w, int h) {
        if (t == null) return;
        BWMap bwMap = getGs().getGame().getBWMap();
        for (int x = t.getX(); x < t.getX() + w; x++) {
            for (int y = t.getY(); y < t.getY() + h; y++) {
                if (x >= 0 && x < bwMap.mapWidth() && y >= 0 && y < bwMap.mapHeight()) {
                    reserveGrid[x][y] = Math.max(0, reserveGrid[x][y] - 1);
                }
            }
        }
    }

    public static boolean isReserved(TilePosition here, int width, int height) {
        if (here == null) return true;
        BWMap bwMap = getGs().getGame().getBWMap();
        for (int x = here.getX(); x < here.getX() + width; x++) {
            for (int y = here.getY(); y < here.getY() + height; y++) {
                if (x < 0 || y < 0 || x >= bwMap.mapWidth() || y >= bwMap.mapHeight())
                    return true;
                if (reserveGrid[x][y] > 0) return true;
            }
        }
        return false;
    }

    public static void addUsed(TilePosition t, UnitType type) {
        if (t == null || type == null) return;
        BWMap bwMap = getGs().getGame().getBWMap();
        for (int x = t.getX(); x < t.getX() + type.tileWidth(); x++) {
            for (int y = t.getY(); y < t.getY() + type.tileHeight(); y++) {
                if (x >= 0 && x < bwMap.mapWidth() && y >= 0 && y < bwMap.mapHeight()) {
                    usedGrid[x][y] = type;
                }
            }
        }
    }

    public static void removeUsed(TilePosition t, int w, int h) {
        if (t == null) return;
        BWMap bwMap = getGs().getGame().getBWMap();
        for (int x = t.getX(); x < t.getX() + w; x++) {
            for (int y = t.getY(); y < t.getY() + h; y++) {
                if (x >= 0 && x < bwMap.mapWidth() && y >= 0 && y < bwMap.mapHeight()) {
                    usedGrid[x][y] = null;
                }
            }
        }
    }

    public static UnitType isUsed(TilePosition here, int width, int height) {
        if (here == null) return null;
        BWMap bwMap = getGs().getGame().getBWMap();
        for (int x = here.getX(); x < here.getX() + width; x++) {
            for (int y = here.getY(); y < here.getY() + height; y++) {
                if (x < 0 || y < 0 || x >= bwMap.mapWidth() || y >= bwMap.mapHeight())
                    continue;
                UnitType type = usedGrid[x][y];
                if (type != null) return type;
            }
        }
        return null;
    }

    public static boolean isWalkableTerrain(TilePosition here) {
        if (here == null) return false;
        BWMap bwMap = getGs().getGame().getBWMap();
        if (here.getX() < 0 || here.getY() < 0 || here.getX() >= bwMap.mapWidth() || here.getY() >= bwMap.mapHeight())
            return false;
        return walkGridFull[here.getX()][here.getY()];
    }

    public static boolean isWalkable(TilePosition here, UnitType type) {
        if (here == null || type == null) return false;
        BWMap bwMap = getGs().getGame().getBWMap();
        if (here.getX() < 0 || here.getY() < 0 || here.getX() >= bwMap.mapWidth() || here.getY() >= bwMap.mapHeight())
            return false;
        if (type.width() >= 30 || type.height() >= 30)
            return walkGridLarge[here.getX()][here.getY()];
        if (type.width() >= 20 || type.height() >= 20)
            return walkGridMedium[here.getX()][here.getY()];
        if (type.width() >= 10 || type.height() >= 10)
            return walkGridSmall[here.getX()][here.getY()];
        return walkGridFull[here.getX()][here.getY()];
    }

    public static boolean isPlaceable(UnitType type, TilePosition location) {
        return isPlaceable(type, location, false);
    }

    public static boolean isPlaceable(UnitType type, TilePosition location, boolean ignoreReserve) {
        if (type == null || location == null) return false;
        BWMap bwMap = getGs().getGame().getBWMap();
        if (type.isResourceDepot() && !bwMap.isBuildable(location, true)) return false;

        for (int x = location.getX(); x < location.getX() + type.tileWidth(); x++) {
            for (int y = location.getY(); y < location.getY() + type.tileHeight(); y++) {
                TilePosition tile = new TilePosition(x, y);
                if (!bwMap.isValidPosition(tile)
                        || !bwMap.isBuildable(tile, false)
                        || isUsed(tile, 1, 1) != null
                        || (!ignoreReserve && isReserved(tile, 1, 1))) {
                    return false;
                }
            }
        }

        if (type.canBuildAddon()) {
            int ax = location.getX() + type.tileWidth();
            int ay = location.getY() + type.tileHeight() - 2;
            for (int x = ax; x < ax + 2; x++) {
                for (int y = ay; y < ay + 2; y++) {
                    TilePosition tile = new TilePosition(x, y);
                    if (!bwMap.isValidPosition(tile)
                            || !bwMap.isBuildable(tile, false)
                            || isUsed(tile, 1, 1) != null
                            || (!ignoreReserve && isReserved(tile, 1, 1))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public static Set<TilePosition> getChokeTiles(ChokePoint choke) {
        return chokeTiles.getOrDefault(choke, Collections.emptySet());
    }

    public static Position getClosestChokeTile(ChokePoint choke, Position here) {
        double best = Double.MAX_VALUE;
        Position posBest = null;
        Set<TilePosition> tiles = chokeTiles.get(choke);
        if (tiles != null) {
            for (TilePosition tile : tiles) {
                Position p = new Position(tile.getX() * 32 + 16, tile.getY() * 32 + 16);
                double dist = p.getDistance(here);
                if (dist < best) {
                    posBest = p;
                    best = dist;
                }
            }
        }
        return posBest;
    }
}
