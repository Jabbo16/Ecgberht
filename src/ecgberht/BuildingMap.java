package ecgberht;

import bwem.Area;
import bwem.BWEM;
import bwem.Base;
import bwem.ChokePoint;
import ecgberht.Util.Util;
import bwapi.*;

import java.io.FileWriter;
import java.io.IOException;
import java.util.*;

import static ecgberht.Ecgberht.getGs;

public class BuildingMap implements Cloneable {

    private static final int HOME_CC_MIN_CHOKE_DISTANCE = 10 * 32;
    public final static Map<Area, Set<TilePosition>> tilesArea = new HashMap<>();
    private final static Map<String, Integer> failedPlacements = new HashMap<>();
    private final static Map<String, Integer> failedPlacementCounts = new HashMap<>();
    private final static Map<TilePosition, Integer> destroyedCCCooldowns = new HashMap<>();
    private final static Map<String, int[]> killedBuildingZones = new HashMap<>();
    private final static Map<String, Integer> killedZoneCounts = new HashMap<>();

    public static void resetStaticState() {
        tilesArea.clear();
        failedPlacements.clear();
        failedPlacementCounts.clear();
        destroyedCCCooldowns.clear();
        killedBuildingZones.clear();
        killedZoneCounts.clear();
    }

    public static int computeBackoffDuration(int failureCount, int baseDurationFrames) {
        if (failureCount <= 1) return baseDurationFrames;
        if (failureCount == 2) return baseDurationFrames * 3;
        return baseDurationFrames * 10;
    }

    public static void blacklistPlacement(TilePosition tp, UnitType type, int untilFrame) {
        if (tp == null || type == null) return;
        failedPlacements.put(placementKey(tp, type), untilFrame);
    }

    public static void blacklistPlacementWithBackoff(TilePosition tp, UnitType type, int currentFrame, int baseDurationFrames) {
        if (tp == null || type == null) return;
        String key = placementKey(tp, type);
        int count = failedPlacementCounts.merge(key, 1, Integer::sum);
        int duration = computeBackoffDuration(count, baseDurationFrames);
        failedPlacements.put(key, currentFrame + duration);
    }

    public static void markDestroyedCCBase(TilePosition baseTile, int currentFrame, int cooldownFrames) {
        if (baseTile == null) return;
        destroyedCCCooldowns.put(baseTile, currentFrame + cooldownFrames);
    }

    public static boolean isBaseRecentlyDestroyed(TilePosition baseTile, int currentFrame) {
        if (baseTile == null || destroyedCCCooldowns.isEmpty()) return false;
        Integer until = destroyedCCCooldowns.get(baseTile);
        if (until == null) return false;
        if (currentFrame >= until) {
            destroyedCCCooldowns.remove(baseTile);
            return false;
        }
        return true;
    }

    /**
     * Records a local cooldown around a building that was just destroyed or cancelled under fire,
     * with exponential backoff on repeated losses in the same 4x4 tile sector to stop 18-36x
     * cancel-and-rebuild loops on contested spots.
     */
    public static void markKilledBuildingZone(TilePosition tp, UnitType type, int currentFrame, int cooldownFrames) {
        if (tp == null || type == null || cooldownFrames <= 0) return;
        String sectorKey = (tp.getX() / 4) + "," + (tp.getY() / 4) + ":" + type.id;
        int repeatCount = killedZoneCounts.merge(sectorKey, 1, Integer::sum);
        int effectiveDuration = computeBackoffDuration(repeatCount, cooldownFrames);
        killedBuildingZones.put(placementKey(tp, type), new int[]{tp.getX(), tp.getY(), type.id, currentFrame + effectiveDuration});
    }

    public static boolean isNearKilledBuildingZone(TilePosition tp, UnitType type, int currentFrame, double radiusTiles) {
        if (tp == null || type == null || killedBuildingZones.isEmpty()) return false;
        int typeId = type.id;
        double maxDistSq = radiusTiles * radiusTiles;
        Iterator<Map.Entry<String, int[]>> it = killedBuildingZones.entrySet().iterator();
        while (it.hasNext()) {
            int[] entry = it.next().getValue();
            if (currentFrame >= entry[3]) {
                it.remove();
                continue;
            }
            if (entry[2] != typeId) continue;
            double dx = tp.getX() - entry[0];
            double dy = tp.getY() - entry[1];
            if (dx * dx + dy * dy <= maxDistSq) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPlacementBlacklisted(TilePosition tp, UnitType type, int currentFrame) {
        if (tp == null || type == null) return false;
        if (type != UnitType.Terran_Command_Center && ecgberht.bweb.Wall.Walls.blocksOpening(tp, type)) return true;
        if (failedPlacements.isEmpty()) return false;
        String key = placementKey(tp, type);
        Integer until = failedPlacements.get(key);
        if (until == null) return false;
        if (currentFrame >= until) {
            failedPlacements.remove(key);
            return false;
        }
        return true;
    }

    private static String placementKey(TilePosition tp, UnitType type) {
        return tp.getX() + "," + tp.getY() + ":" + type.id;
    }

    private static int currentFrameSafe() {
        return getGs() != null ? getGs().frameCount : 0;
    }
    private Player self;
    private int height;
    private int width;
    private String[][] map;
    private Game bw;
    private BWEM bwem;

    BuildingMap(Game bw, Player self, BWEM bwem) {
        this.bw = bw;
        this.self = self;
        this.height = bw.mapHeight();
        this.width = bw.mapWidth();
        this.map = new String[this.height][this.width];
        this.bwem = bwem;
        if (tilesArea.isEmpty()) initTilesArea();
    }

    private BuildingMap(Game bw, Player self, int height, int width, String[][] map, BWEM bwem) {
        this.bw = bw;
        this.self = self;
        this.height = height;
        this.width = width;
        this.map = copyMap(map);
        this.bwem = bwem;
        if (tilesArea.isEmpty()) initTilesArea();
    }

    private void initTilesArea() {
        if (bwem == null || bwem.getMap() == null) return;
        boolean startOrdered = false;
        boolean naturalOrdered = false;
        TilePosition startTile = self != null ? self.getStartLocation() : null;
        Area startArea = (startTile != null && startTile.isValid(bw))
                ? bwem.getMap().getArea(startTile) : null;
        Area natArea = getGs() != null ? getGs().naturalArea : null;
        TilePosition natTile = (getGs() != null && getGs().BLs.size() > 1)
                ? getGs().BLs.get(1).getLocation() : null;
        for (Area a : bwem.getMap().getAreas()) {
            if (!startOrdered && startArea != null && startArea.equals(a)) {
                tilesArea.put(a, new TreeSet<>(new tilesAreaComparator(startTile)));
                startOrdered = true;
            } else if (!naturalOrdered && natArea != null && natTile != null && natArea.equals(a)) {
                tilesArea.put(a, new TreeSet<>(new tilesAreaComparator(natTile)));
                naturalOrdered = true;
            } else if (a.getBases().size() == 1)
                tilesArea.put(a, new TreeSet<>(new tilesAreaComparator(a.getBases().get(0).getLocation())));
            else tilesArea.put(a, new TreeSet<>(new tilesAreaComparator(a.getTop().toTilePosition())));
        }
        for (int jj = 0; jj < height; jj++) {
            for (int ii = 0; ii < width; ii++) {
                TilePosition x = new TilePosition(ii, jj);
                Area a = bwem.getMap().getArea(x);
                if (a != null && tilesArea.containsKey(a)) tilesArea.get(a).add(x);
            }
        }
    }

    public Set<TilePosition> getTilesArea(Area area) {
        return tilesArea.get(area);
    }

    /** Copies the content of another map of the same size without creating new arrays. */
    void copyFrom(BuildingMap other) {
        for (int ii = 0; ii < map.length; ii++) {
            System.arraycopy(other.map[ii], 0, map[ii], 0, map[ii].length);
        }
    }

    private String[][] copyMap(String[][] map) {
        String[][] copiedMap = new String[map.length][map[0].length];
        for (int ii = 0; ii < map.length; ii++) {
            System.arraycopy(map[ii], 0, copiedMap[ii], 0, map[0].length);
        }
        return copiedMap;
    }

    public String[][] getMap() {
        return this.map;
    }

    @Override
    public BuildingMap clone() {
        return new BuildingMap(bw, self, height, width, map, bwem);
    }

    // Generates an initial building map
    void initMap() {
        //Find valid and no valid positions for building
        for (int jj = 0; jj < height; jj++) {
            for (int ii = 0; ii < width; ii++) {
                TilePosition x = new TilePosition(ii, jj);
                //if (bw.getBWMap().isBuildable(x, false)) map[jj][ii] = "6";
                if (bw.isBuildable(x, true)) map[jj][ii] = "6";
                else map[jj][ii] = "0";
            }
        }
        // Finds minerals
        for (Unit resource : bw.getMinerals()) {
            TilePosition resourceTile = resource.getInitialTilePosition();
            TilePosition resourceSize = resource.getInitialType().tileSize();
            for (int i = resourceTile.getY(); i < resourceTile.getY() + resourceSize.getY(); i++) {
                for (int j = resourceTile.getX(); j < resourceTile.getX() + resourceSize.getX(); j++) {
                    if (i < 0 || i >= height || j < 0 || j >= width) continue;
                    if (!map[i][j].equals("V")) map[i][j] = "M";
                }
            }
        }
        // Finds geysers
        for (Unit resource : bw.getGeysers()) {
            TilePosition resourceTile = resource.getInitialTilePosition();
            TilePosition resourceSize = resource.getInitialType().tileSize();
            for (int i = resourceTile.getY(); i < resourceTile.getY() + resourceSize.getY(); i++) {
                for (int j = resourceTile.getX(); j < resourceTile.getX() + resourceSize.getX(); j++) {
                    if (i < 0 || i >= height || j < 0 || j >= width) continue;
                    map[i][j] = "V";
                }
            }
        }
        // Finds weird neutral buildings
        for (Unit resource : bw.getAllUnits()) {
            if (!resource.getType().isSpecialBuilding()) continue;
            TilePosition resourceTile = resource.getTilePosition();
            TilePosition resourceSize = resource.getType().tileSize();
            for (int i = resourceTile.getY(); i < resourceTile.getY() + resourceSize.getY(); i++) {
                for (int j = resourceTile.getX(); j < resourceTile.getX() + resourceSize.getX(); j++) {
                    if (i < 0 || i >= height || j < 0 || j >= width) continue;
                    map[i][j] = "E";
                }
            }
        }

        if (bwem != null && bwem.getMap() != null) {
            for (Area a : bwem.getMap().getAreas()) {
                for (Base b : a.getBases()) {
                    TilePosition starting = b.getLocation();
                    for (int i = starting.getY(); i < starting.getY() + UnitType.Terran_Command_Center.tileHeight(); i++) {
                        for (int j = starting.getX(); j < starting.getX() + UnitType.Terran_Command_Center.tileWidth(); j++) {
                            if (i < 0 || i >= height || j < 0 || j >= width) continue;
                            map[i][j] = "E";
                        }
                    }
                    int addonX1 = starting.getX() + UnitType.Terran_Command_Center.tileWidth();
                    int addonX2 = addonX1 + 1;
                    int addonY1 = starting.getY() + 1;
                    int addonY2 = starting.getY() + 2;
                    if (addonY1 >= 0 && addonY1 < height && addonX1 >= 0 && addonX1 < width) map[addonY1][addonX1] = "E";
                    if (addonY2 >= 0 && addonY2 < height && addonX1 >= 0 && addonX1 < width) map[addonY2][addonX1] = "E";
                    if (addonY1 >= 0 && addonY1 < height && addonX2 >= 0 && addonX2 < width) map[addonY1][addonX2] = "E";
                    if (addonY2 >= 0 && addonY2 < height && addonX2 >= 0 && addonX2 < width) map[addonY2][addonX2] = "E";
                }
            }
        }
        map = fillMap(map);
    }

    // Fills the map with the correct values for each tile
    private String[][] fillMap(String[][] map) {
        int height = map.length;
        int width = map[0].length;
        for (int jj = height - 1; jj >= 0; jj--) {
            if (!map[jj][width - 1].equals("M") && !map[jj][width - 1].equals("V") && !map[jj][width - 1].equals("0")
                    && !map[jj][width - 1].equals("E") && !map[jj][width - 1].equals("B")
                    && (jj == this.height - 1 || width - 1 == this.width - 1)) {
                map[jj][width - 1] = "1";
            }
        }
        for (int ii = width - 1; ii >= 0; ii--) {
            if (!map[height - 1][ii].equals("M") && !map[height - 1][ii].equals("V") && !map[height - 1][ii].equals("0")
                    && !map[height - 1][ii].equals("E") && !map[height - 1][ii].equals("B")
                    && (height - 1 == this.height - 1 || ii == this.width - 1)) {
                map[height - 1][ii] = "1";
            }
        }
        // Sets to "B" adjacent tiles to 0,M,V by the left and top with value "6"
        for (int jj = height - 1; jj >= 0; jj--) {
            for (int ii = width - 1; ii >= 0; ii--) {
                if (map[jj][ii].equals("E") || map[jj][ii].equals("M") || map[jj][ii].equals("V")) {
                    if (jj - 1 >= 0 && map[jj - 1][ii].equals("6")) map[jj - 1][ii] = "B";
                    if (ii - 1 >= 0 && map[jj][ii - 1].equals("6")) map[jj][ii - 1] = "B";
                    if (jj - 1 >= 0 && ii - 1 >= 0 && map[jj - 1][ii - 1].equals("6")) map[jj - 1][ii - 1] = "B";
                    if (jj + 1 < height && map[jj + 1][ii].equals("6")) map[jj + 1][ii] = "B";
                    if (ii + 1 < width && map[jj][ii + 1].equals("6")) map[jj][ii + 1] = "B";
                    if (jj + 1 < height && ii + 1 < width && map[jj + 1][ii + 1].equals("6")) map[jj + 1][ii + 1] = "B";
                    if (jj - 1 >= 0 && ii + 1 < width && map[jj - 1][ii + 1].equals("6")) map[jj - 1][ii + 1] = "B";
                    if (jj + 1 < height && ii - 1 >= 0 && map[jj + 1][ii - 1].equals("6")) map[jj + 1][ii - 1] = "B";
                }
            }
        }
        for (int jj = height - 1; jj > 0; jj--) {
            for (int ii = width - 1; ii > 0; ii--) {
                if (map[jj][ii].equals("B") || map[jj][ii].equals("0") || map[jj][ii].equals("M")
                        || map[jj][ii].equals("V") || map[jj][ii].equals("E")) {
                    if (map[jj - 1][ii].equals("6")) map[jj - 1][ii] = "1";
                    if (map[jj][ii - 1].equals("6")) map[jj][ii - 1] = "1";
                    if (map[jj - 1][ii - 1].equals("6")) map[jj - 1][ii - 1] = "1";
                }
            }
        }
        for (int jj = height - 1; jj > 0; jj--) {
            for (int ii = width - 1; ii > 0; ii--) {
                if (map[jj][ii].equals("1")) {
                    if (map[jj - 1][ii].equals("6")) map[jj - 1][ii] = "2";
                    if (map[jj][ii - 1].equals("6")) map[jj][ii - 1] = "2";
                    if (map[jj - 1][ii - 1].equals("6")) map[jj - 1][ii - 1] = "2";
                }
            }
        }
        for (int jj = height - 1; jj > 0; jj--) {
            for (int ii = width - 1; ii > 0; ii--) {
                if (map[jj][ii].equals("2")) {
                    if (map[jj - 1][ii].equals("6")) map[jj - 1][ii] = "3";
                    if (map[jj][ii - 1].equals("6")) map[jj][ii - 1] = "3";
                    if (map[jj - 1][ii - 1].equals("6")) map[jj - 1][ii - 1] = "3";
                }
            }
        }
        for (int jj = height - 1; jj > 0; jj--) {
            for (int ii = width - 1; ii > 0; ii--) {
                if (map[jj][ii].equals("3")) {
                    if (map[jj - 1][ii].equals("6")) map[jj - 1][ii] = "4";
                    if (map[jj][ii - 1].equals("6")) map[jj][ii - 1] = "4";
                    if (map[jj - 1][ii - 1].equals("6")) map[jj - 1][ii - 1] = "4";
                }
            }
        }
        for (int jj = height - 1; jj > 0; jj--) {
            for (int ii = width - 1; ii > 0; ii--) {
                if (map[jj][ii].equals("4")) {
                    if (map[jj - 1][ii].equals("6")) map[jj - 1][ii] = "5";
                    if (map[jj][ii - 1].equals("6")) map[jj][ii - 1] = "5";
                    if (map[jj - 1][ii - 1].equals("6")) map[jj - 1][ii - 1] = "5";
                }
            }
        }
        return map;
    }

    // Updates a portion of the map around the building
    public void updateMap(TilePosition position, UnitType building, boolean destroyed) {
        TilePosition buildingSize = building.tileSize();
        int tamY = buildingSize.getY();
        int tamX = buildingSize.getX();
        // Updates only the building's own footprint (never corrupting perimeter M/V/E/0/B tiles)
        for (int i = position.getY(); i < position.getY() + tamY; i++) {
            for (int j = position.getX(); j < position.getX() + tamX; j++) {
                if (i < 0 || i >= height || j < 0 || j >= width) continue;
                if (destroyed) {
                    if (map[i][j].equals("E") || (building == UnitType.Terran_Bunker && map[i][j].equals("0"))) {
                        map[i][j] = "6";
                    }
                } else if (!map[i][j].equals("M") && !map[i][j].equals("V") && !map[i][j].equals("0")
                        && !map[i][j].equals("E") && !map[i][j].equals("B")) {
                    if (building == UnitType.Terran_Bunker) map[i][j] = "0";
                    else map[i][j] = "E";
                }
            }
        }
        if (building.canBuildAddon()) {
            for (int i = position.getY() + tamY - 2; i < position.getY() + tamY; i++) {
                for (int j = position.getX() + tamX; j < position.getX() + tamX + 2; j++) {
                    if (i < 0 || i >= height || j < 0 || j >= width) continue;
                    if (destroyed) {
                        if (map[i][j].equals("E")) map[i][j] = "6";
                    } else if (!map[i][j].equals("M") && !map[i][j].equals("V") && !map[i][j].equals("0")
                            && !map[i][j].equals("E") && !map[i][j].equals("B")) {
                        map[i][j] = "E";
                    }
                }
            }
        }
        // Only recompute the affected local window (with +6 bottom/right context margin so fillMap matches full-map output)
        int addonExtraX = building.canBuildAddon() ? 2 : 0;
        int writeInitI = Math.max(0, position.getY() - 5);
        int writeEndI = Math.min(height, position.getY() + tamY + 1);
        int writeInitJ = Math.max(0, position.getX() - 5);
        int writeEndJ = Math.min(width, position.getX() + tamX + addonExtraX + 1);
        int subEndI = Math.min(height, writeEndI + 5);
        int subEndJ = Math.min(width, writeEndJ + 5);
        if (subEndI <= writeInitI || subEndJ <= writeInitJ) return;
        String[][] submap = new String[subEndI - writeInitI][subEndJ - writeInitJ];
        for (int ii = writeInitI; ii < subEndI; ii++) {
            for (int jj = writeInitJ; jj < subEndJ; jj++) {
                String cell = map[ii][jj];
                if (cell.equals("M") || cell.equals("V") || cell.equals("0")
                        || cell.equals("E") || cell.equals("B")) {
                    submap[ii - writeInitI][jj - writeInitJ] = cell;
                } else {
                    submap[ii - writeInitI][jj - writeInitJ] = "6";
                }
            }
        }
        submap = fillMap(submap);
        for (int ii = writeInitI; ii < writeEndI; ii++) {
            for (int jj = writeInitJ; jj < writeEndJ; jj++) {
                map[ii][jj] = submap[ii - writeInitI][jj - writeInitJ];
            }
        }
    }

    private TilePosition findPositionArea(UnitType buildingType, Area a) {
        TilePosition buildingSize = buildingType.tileSize();
        int size = Math.max(buildingSize.getY(), buildingSize.getX());
        if (buildingType.canBuildAddon()) size = Math.max(buildingSize.getY(), buildingSize.getX() + 2);
        Set<TilePosition> tilesToCheck = tilesArea.get(a);
        if (tilesToCheck == null) return null;
        for (TilePosition t : tilesToCheck) {
            int ii = t.getY();
            int jj = t.getX();
            if (!map[ii][jj].equals("M") && !map[ii][jj].equals("V") && !map[ii][jj].equals("E") && !map[ii][jj].equals("B")
                    && Integer.parseInt(map[ii][jj]) >= size
                    && !isPlacementBlacklisted(t, buildingType, currentFrameSafe())
                    && checkUnitsChosenBuildingGrid(t, buildingType)) {
                return t;
            }
        }
        return null;
    }

    /** Free place in our main for a Command Center, as near to the natural as possible but away from the choke. */
    public TilePosition findHomeCommandCenter(Area main, TilePosition natural, Position choke) {
        Set<TilePosition> tiles = tilesArea.get(main);
        if (tiles == null) return null;
        UnitType type = UnitType.Terran_Command_Center;
        int size = type.tileWidth() + 2; // with its Comsat Station
        return tiles.stream()
                .filter(t -> map[t.getY()][t.getX()].matches("\\d") && Integer.parseInt(map[t.getY()][t.getX()]) >= size)
                .filter(t -> t.toPosition().getDistance(choke) >= HOME_CC_MIN_CHOKE_DISTANCE)
                .filter(t -> !isPlacementBlacklisted(t, type, currentFrameSafe()) && checkUnitsChosenBuildingGrid(t, type))
                .min(Comparator.comparingDouble(t -> t.getDistance(natural))).orElse(null);
    }

    // Finds a valid position in the map for a specific building type starting with a given tileposition, searches owned areas
    public TilePosition findPositionNew(UnitType buildingType, TilePosition starting) {
        if (buildingType == UnitType.Terran_Bunker || buildingType == UnitType.Terran_Missile_Turret)
            return findPosition(buildingType, starting);
        if (starting == null || bwem == null || bwem.getMap() == null || !starting.isValid(bw))
            return findPosition(buildingType, starting);
        Area find = bwem.getMap().getArea(starting);
        if (find == null) return findPosition(buildingType, starting);
        TilePosition tile = findPositionArea(buildingType, find);
        if (tile != null) return tile;
        for (Base b : getGs().CCs.keySet()) {
            if (b == null || b.getArea() == null) continue;
            if (find.equals(b.getArea()) || (getGs().fortressSpecialBLs.containsKey(b) && buildingType != UnitType.Terran_Starport))
                continue;
            tile = findPositionArea(buildingType, b.getArea());
            if (tile != null) return tile;
        }
        return findPosition(buildingType, starting);
    }

    // Finds a valid position in the map for a specific building type starting with a given tileposition
    private TilePosition findPosition(UnitType buildingType, TilePosition starting) {
        TilePosition buildingSize = buildingType.tileSize();
        int size = Math.max(buildingSize.getY(), buildingSize.getX());
        if (buildingType.canBuildAddon()) size = Math.max(buildingSize.getY(), buildingSize.getX() + 2);
        if (starting == null) starting = getGs().getPlayer().getStartLocation();
        Area preferredBunkerArea = null;
        if (buildingType == UnitType.Terran_Bunker) {
            preferredBunkerArea = bwem.getMap().getArea(starting);
            if (preferredBunkerArea == null) preferredBunkerArea = bwem.getMap().getNearestArea(starting);
            if (preferredBunkerArea == null) preferredBunkerArea = bwem.getMap().getArea(self.getStartLocation());
        }
        int x = starting.getY();
        int y = starting.getX();
        int maxRadius = Math.max(width, height);
        int areaRadiusLimit = Math.min(20, maxRadius);
        for (int pass = 0; pass < 2; pass++) {
            boolean enforceArea = (pass == 0 && buildingType == UnitType.Terran_Bunker && preferredBunkerArea != null);
            int limit = enforceArea ? areaRadiusLimit : maxRadius;
            for (int r = 2; r <= limit; r++) {
                for (int ii = (x - r); ii <= (x + r); ii++) {
                    for (int jj = (y - r); jj <= (y + r); jj++) {
                        if ((ii >= 0 && ii < height) && (jj >= 0 && jj < width) && (!map[ii][jj].equals("M")
                                && !map[ii][jj].equals("V") && !map[ii][jj].equals("E") && !map[ii][jj].equals("B"))
                                && Integer.parseInt(map[ii][jj]) >= size) {
                            TilePosition cand = new TilePosition(jj, ii);
                            if (enforceArea) {
                                Area bunk = bwem.getMap().getArea(cand);
                                if (bunk != null && !bunk.equals(preferredBunkerArea)) continue;
                            }
                            if (!isPlacementBlacklisted(cand, buildingType, currentFrameSafe())
                                    && checkUnitsChosenBuildingGrid(cand, buildingType)) {
                                return cand;
                            }
                        }
                    }
                }
            }
            if (!enforceArea) break;
        }
        return null;
    }


    public boolean tileBuildable(TilePosition pos, UnitType type) {
        int x = pos.getY();
        int y = pos.getX();
        if (x < 0 || x >= map.length || y < 0 || y >= map[0].length) return false;
        int size = Math.max(type.tileSize().getY(), type.tileSize().getX());
        return !map[x][y].equals("M") && !map[x][y].equals("V") && !map[x][y].equals("E") && !map[x][y].equals("B") && Integer.parseInt(map[x][y]) >= size;
    }

    public boolean tileBuildableExact(TilePosition pos, UnitType type) {
        if (pos == null || type == null) return false;
        if (isPlacementBlacklisted(pos, type, currentFrameSafe())) return false;
        int startX = pos.getX();
        int startY = pos.getY();
        int endX = startX + type.tileWidth();
        int endY = startY + type.tileHeight();

        for (int y = startY; y < endY; y++) {
            for (int x = startX; x < endX; x++) {
                if (y < 0 || y >= map.length || x < 0 || x >= map[0].length) return false;
                if (map[y][x].equals("M") || map[y][x].equals("V") || map[y][x].equals("E") || map[y][x].equals("0")) {
                    return false;
                }
            }
        }
        if (ecgberht.bweb.BWEB.isUsed(pos, type.tileWidth(), type.tileHeight()) != null) {
            return false;
        }
        if (type.canBuildAddon()) {
            int addonX = startX + type.tileWidth();
            int addonY = startY + type.tileHeight() - 2;
            for (int y = addonY; y < addonY + 2; y++) {
                for (int x = addonX; x < addonX + 2; x++) {
                    if (y < 0 || y >= map.length || x < 0 || x >= map[0].length) return false;
                    if (map[y][x].equals("M") || map[y][x].equals("V") || map[y][x].equals("E") || map[y][x].equals("0")) {
                        return false;
                    }
                    if (!bw.isBuildable(x, y, true)) {
                        return false;
                    }
                }
            }
            if (ecgberht.bweb.BWEB.isUsed(new TilePosition(addonX, addonY), 2, 2) != null) {
                return false;
            }
        }
        if (bw.isVisible(pos) && !bw.canBuildHere(pos, type)) {
            return false;
        }
        return true;
    }

    public TilePosition findBunkerPosition(ChokePoint choke) {
        TilePosition buildingSize = UnitType.Terran_Bunker.tileSize();
        int size = Math.max(buildingSize.getY(), buildingSize.getX());
        double chokeWidth = Util.getChokeWidth(choke);
        Position starting = choke.getCenter().toPosition();
        int x = starting.toTilePosition().getY();
        int y = starting.toTilePosition().getX();
        int i = 10;
        int j = 10;
        boolean expandBunker = choke.equals(getGs().naturalChoke);
        Area mainArea = bwem.getMap().getArea(self.getStartLocation());
        boolean keepInMain = !expandBunker && mainArea != null && mainArea.getChokePoints().contains(choke);
        // Finds the first valid tileposition starting around the given tileposition
        TilePosition position = null;
        double dist = Double.MAX_VALUE;
        for (int ii = (x - i); ii <= (x + i); ii++) {
            for (int jj = (y - j); jj <= (y + j); jj++) {
                if ((ii >= 0 && ii < height) && (jj >= 0 && jj < width)) {
                    if ((!map[ii][jj].equals("M") && !map[ii][jj].equals("V") && !map[ii][jj].equals("E")
                            && !map[ii][jj].equals("B")) && Integer.parseInt(map[ii][jj]) >= size) {
                        Area area = bwem.getMap().getArea(new TilePosition(jj, ii));
                        if (area != null && area.equals(getGs().naturalArea) && !expandBunker) continue;
                        if (area != null && keepInMain && !area.equals(mainArea)) continue;
                        if (area != null && !area.equals(getGs().naturalArea) && expandBunker) continue;
                        TilePosition candBunk = new TilePosition(jj, ii);
                        if (!isPlacementBlacklisted(candBunk, UnitType.Terran_Bunker, currentFrameSafe())
                                && checkUnitsChosenBuildingGrid(candBunk, UnitType.Terran_Bunker)) {
                            TilePosition newPosition = candBunk;
                            Position centerBunker = Util.getUnitCenterPosition(newPosition.toPosition(), UnitType.Terran_Bunker);
                            if (chokeWidth <= 64.0 && Util.broodWarDistance(choke.getCenter().toPosition(), centerBunker) <= 64)
                                continue;
                            double newDist = Util.broodWarDistance(centerBunker, starting);
                            if (position == null || newDist < dist) {
                                position = newPosition;
                                dist = newDist;
                            }
                        }
                    }
                }
            }
        }
        return position;
    }

    private boolean checkUnitsChosenBuildingGrid(TilePosition BL, UnitType type) {
        try {
            Position topLeft = new Position(BL.getX() * TilePosition.SIZE_IN_PIXELS, BL.getY() * TilePosition.SIZE_IN_PIXELS);
            Position bottomRight = new Position(topLeft.getX() + type.tileWidth() * TilePosition.SIZE_IN_PIXELS, topLeft.getY() + type.tileHeight() * TilePosition.SIZE_IN_PIXELS);
            List<Unit> blockers = Util.getUnitsInRectangle(topLeft, bottomRight); // Test
            if (blockers.isEmpty() && !getGs().getGame().canBuildHere(BL, type)) return false;
            if (blockers.isEmpty()) return true;
            if (blockers.size() > 1) return false;
            else {
                Unit blocker = blockers.get(0);
                return blocker.getPlayer().getID() == self.getID() && blocker.getType().isWorker() &&
                        blocker.getBuildType() == type;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    public TilePosition findBunkerPositionAntiPool() {
        Unit barracks = getGs().firstBarracks();
        if (barracks == null || getGs().mainChoke == null) return null;
        TilePosition starting = barracks.getTilePosition();
        TilePosition buildingSize = UnitType.Terran_Bunker.tileSize();
        int size = Math.max(buildingSize.getY(), buildingSize.getX());
        int x = starting.getY();
        int y = starting.getX();
        ChokePoint choke = getGs().mainChoke;
        int i = 4;
        int j = 4;
        //Finds the first valid tileposition starting around the given tileposition
        TilePosition bunkerPlace = null;
        double dist = Double.MAX_VALUE;
        for (int ii = (x - i); ii <= (x + i); ii++) {
            for (int jj = (y - j); jj <= (y + j); jj++) {
                if ((ii >= 0 && ii < height) && (jj >= 0 && jj < width)) {
                    if ((!map[ii][jj].equals("M") && !map[ii][jj].equals("V") && !map[ii][jj].equals("E")
                            && !map[ii][jj].equals("B")) && Integer.parseInt(map[ii][jj]) >= size) {
                        Area tileArea = bwem != null && bwem.getMap() != null ? bwem.getMap().getArea(new TilePosition(jj, ii)) : null;
                        if (tileArea != null && tileArea.equals(getGs().naturalArea)) continue;
                        TilePosition candBunk = new TilePosition(jj, ii);
                        if (!isPlacementBlacklisted(candBunk, UnitType.Terran_Bunker, currentFrameSafe())
                                && checkUnitsChosenBuildingGrid(candBunk, UnitType.Terran_Bunker)) {
                            TilePosition newPosition = candBunk;
                            double newDist = Util.broodWarDistance(Util.getUnitCenterPosition(newPosition.toPosition(), UnitType.Terran_Bunker), choke.getCenter().toPosition());
                            if (bunkerPlace == null || newDist < dist) {
                                bunkerPlace = newPosition;
                                dist = newDist;
                            }
                        }
                    }
                }
            }
        }
        return bunkerPlace;
    }

    // Writes the map to a file
    public void writeMap(String fileName) {
        FileWriter sw = null;
        try {
            sw = new FileWriter(fileName);
            for (int ii = 0; ii < height; ii++) {
                for (int jj = 0; jj < width; jj++) {
                    try {
                        sw.write(map[ii][jj]);
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }
                if (ii != height - 1) {
                    try {
                        sw.write("\n");
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }
            }
            sw.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static class tilesAreaComparator implements Comparator<TilePosition> {

        private TilePosition center;

        private tilesAreaComparator(TilePosition center) {
            this.center = center;
        }

        @Override
        public int compare(TilePosition o1, TilePosition o2) {
            if (o1.equals(o2)) return 0;
            int cmp = Double.compare(o1.getDistance(center), o2.getDistance(center));
            if (cmp != 0) return cmp;
            cmp = Integer.compare(o1.getX(), o2.getX());
            if (cmp != 0) return cmp;
            return Integer.compare(o1.getY(), o2.getY());
        }
    }
}





