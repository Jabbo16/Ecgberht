package ecgberht.Util;

import bwem.BWEM;
import bwem.Base;
import bwem.Mineral;
import bwem.StaticBuilding;
import ecgberht.GameState;
import ecgberht.UnitInfo;
import bwapi.Game;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tile-resolution tactical Threat Map & Threat-Aware A* pathfinder for raiding agents
 * (Wraiths and Vultures). Maintains air threat, detector coverage, and ground threat layers.
 */
public class ThreatMap {

    private static final int UPDATE_INTERVAL_FRAMES = 6;
    private static final int MOBILE_MEMORY_FRAMES = 24 * 12; // 12 seconds
    private static final int SIEGED_MEMORY_FRAMES = 24 * 60;
    private static final int MAX_ASTAR_EXPANSIONS = 3500;
    private static final int TANK_HALF_WIDTH_PX = 15; // of the 16, so a Tank next to a building can go along it
    private static final int DETOUR_LOOKAHEAD_TILES = 7;
    private static final int MAX_ASTAR_EDGE_AIR_EXPANSIONS = 8000;
    private static final double AVOID_TILE_COST = 20.0;
    public static final int MAX_ASTAR_CALLS_PER_FRAME = 10;
    static final int MAX_OLD_PATH_FRAMES = 48;
    public static final int PREDICTIVE_FLYER_FRAMES = 16; // ~0.67s lookahead for flyers with inertia
    public static final double CORNER_AVOID_MARGIN_PX = 256.0;
    public static final int ESCAPE_360_STEPS = 12; // 30-degree steps across full 360 degrees
    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DY = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final double[] STEP_COST = {1.0, 1.0, 1.0, 1.0, 1.414, 1.414, 1.414, 1.414};

    public final int width;
    public final int height;

    private final double[][] airThreat;
    private final double[][] inferredAirDanger;
    private final boolean[][] detectorGrid;
    private final double[][] groundThreat;
    private final double[][] staticGroundThreat;
    private final boolean[][] terrainWalkable;
    private final boolean[][] walkable;
    private final int[][] staticBlockerCount;
    private final Map<Integer, int[]> stampedNeutralFootprints = new HashMap<>();

    // Reusable A* scratch buffers to avoid per-call heap allocations
    private final double[] gScoreBuf;
    private final int[] parentBuf;
    private final boolean[] closedBuf;
    private final IndexHeap openHeap = new IndexHeap();

    private int lastUpdateFrame = -100;
    private int astarBudgetFrame = -1;
    private int astarCallsThisFrame = 0;

    /**
     * Resets the per-frame global A* call budget so a single frame cannot stall on dozens
     * of simultaneous path searches in large late-game battles.
     */
    public void beginFrame(int frame) {
        if (frame != astarBudgetFrame) {
            astarBudgetFrame = frame;
            astarCallsThisFrame = 0;
        }
    }

    public int getAstarCallsThisFrame() {
        return astarCallsThisFrame;
    }

    /** A null search did not run, because the frame had no searches left. A recent path to the same goal stays in use. */
    public static boolean shouldReplacePath(SafePathResult searched, boolean goalChanged, int oldPathAge) {
        return searched != null || goalChanged || oldPathAge > MAX_OLD_PATH_FRAMES;
    }

    public boolean tryConsumeAstarBudget() {
        if (astarBudgetFrame < 0) {
            return true;
        }
        if (astarCallsThisFrame >= MAX_ASTAR_CALLS_PER_FRAME) {
            return false;
        }
        astarCallsThisFrame++;
        return true;
    }

    public static class SafePathResult {
        public final boolean reachable;
        public final List<int[]> tiles;
        public final double totalThreat;
        public final double maxTileThreat;

        public SafePathResult(boolean reachable, List<int[]> tiles, double totalThreat, double maxTileThreat) {
            this.reachable = reachable;
            this.tiles = tiles;
            this.totalThreat = totalThreat;
            this.maxTileThreat = maxTileThreat;
        }

        public Position getLookaheadWaypoint(int tilesAhead) {
            return getLookaheadWaypoint(null, tilesAhead);
        }

        /**
         * Advances along the cached path from the tile closest to {@code currentPos},
         * preventing air/hover units from braking into a stale start-relative waypoint.
         */
        public Position getLookaheadWaypoint(Position currentPos, int tilesAhead) {
            if (!reachable || tiles.isEmpty()) return null;
            int closestIdx = 0;
            if (currentPos != null) {
                double bestDistSq = Double.MAX_VALUE;
                int cx = currentPos.getX();
                int cy = currentPos.getY();
                for (int i = 0; i < tiles.size(); i++) {
                    int[] t = tiles.get(i);
                    double dx = (t[0] * 32 + 16) - cx;
                    double dy = (t[1] * 32 + 16) - cy;
                    double dSq = dx * dx + dy * dy;
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq;
                        closestIdx = i;
                    }
                }
            }
            int idx = Math.min(closestIdx + Math.max(0, tilesAhead), tiles.size() - 1);
            int[] t = tiles.get(idx);
            return new Position(t[0] * 32 + 16, t[1] * 32 + 16);
        }
    }

    public ThreatMap(int tileWidth, int tileHeight) {
        this.width = Math.max(1, tileWidth);
        this.height = Math.max(1, tileHeight);
        this.airThreat = new double[this.width][this.height];
        this.inferredAirDanger = new double[this.width][this.height];
        this.detectorGrid = new boolean[this.width][this.height];
        this.groundThreat = new double[this.width][this.height];
        this.staticGroundThreat = new double[this.width][this.height];
        this.terrainWalkable = new boolean[this.width][this.height];
        this.walkable = new boolean[this.width][this.height];
        this.staticBlockerCount = new int[this.width][this.height];
        for (int x = 0; x < this.width; x++) {
            Arrays.fill(this.terrainWalkable[x], true);
            Arrays.fill(this.walkable[x], true);
        }
        int totalCells = this.width * this.height;
        this.gScoreBuf = new double[totalCells];
        this.parentBuf = new int[totalCells];
        this.closedBuf = new boolean[totalCells];
    }

    public void initWalkability(Game bwMap) {
        if (bwMap == null) return;
        for (int tx = 0; tx < width; tx++) {
            for (int ty = 0; ty < height; ty++) {
                int walkableCount = 0;
                for (int wx = 1; wx <= 2; wx++) {
                    for (int wy = 1; wy <= 2; wy++) {
                        if (bwMap.isWalkable(tx * 4 + wx, ty * 4 + wy)) {
                            walkableCount++;
                        }
                    }
                }
                terrainWalkable[tx][ty] = walkableCount >= 3;
                walkable[tx][ty] = terrainWalkable[tx][ty] && staticBlockerCount[tx][ty] == 0;
            }
        }
    }

    /**
     * Stamps all live neutral static buildings and blocking minerals as unwalkable so ground A*
     * never routes through neutral buildings that BWAPI reports as walkable terrain.
     */
    public void initNeutralBlockers(BWEM bwem, Game bw) {
        if (bwem != null && bwem.getMap() != null && bwem.getMap().getNeutralData() != null) {
            for (StaticBuilding sb : bwem.getMap().getNeutralData().getStaticBuildings()) {
                if (sb == null || sb.getTopLeft() == null || sb.getSize() == null) continue;
                int id = sb.getUnit() != null ? sb.getUnit().getID() : -1;
                stampNeutralFootprint(id, sb.getTopLeft().getX(), sb.getTopLeft().getY(),
                        sb.getSize().getX(), sb.getSize().getY());
            }
            for (Mineral m : bwem.getMap().getNeutralData().getMinerals()) {
                if (m == null || !m.isBlocking() || m.getTopLeft() == null || m.getSize() == null) continue;
                int id = m.getUnit() != null ? m.getUnit().getID() : -1;
                stampNeutralFootprint(id, m.getTopLeft().getX(), m.getTopLeft().getY(),
                        m.getSize().getX(), m.getSize().getY());
            }
        }
        if (bw != null) {
            for (Unit u : bw.getAllUnits()) {
                if (u == null || !u.exists()) continue;
                UnitType type = u.getType();
                if (!isNeutralStaticBlockerType(type)) continue;
                boolean isNeutral = type.isNeutral()
                        || (u.getType().isSpecialBuilding())
                        || (u.getPlayer() != null
                        && u.getPlayer().isNeutral());
                if (!isNeutral) continue;
                TilePosition tl = u.getTilePosition();
                if (tl == null) continue;
                stampNeutralFootprint(u.getID(), tl.getX(), tl.getY(),
                        Math.max(1, type.tileWidth()), Math.max(1, type.tileHeight()));
            }
        }
    }

    public static boolean isNeutralStaticBlockerType(UnitType type) {
        if (type == null || type == UnitType.None || type == UnitType.Unknown) return false;
        if (type.isMineralField() || type == UnitType.Resource_Vespene_Geyser) return false;
        if (type.isCritter() || type.isFlyer()) return false;
        return type.isBuilding() || type.isSpecialBuilding() || type == UnitType.Zerg_Egg;
    }

    private void stampNeutralFootprint(int unitId, int topLeftTx, int topLeftTy, int tileWidth, int tileHeight) {
        if (unitId >= 0 && stampedNeutralFootprints.containsKey(unitId)) return;
        stampStaticBlocker(topLeftTx, topLeftTy, tileWidth, tileHeight);
        if (unitId >= 0) {
            stampedNeutralFootprints.put(unitId, new int[]{topLeftTx, topLeftTy, tileWidth, tileHeight});
        }
    }

    /**
     * Reopens tiles when a previously stamped neutral static building or blocking mineral is destroyed.
     */
    public void onNeutralUnitDestroyed(Unit u) {
        if (u == null) return;
        int[] fp = stampedNeutralFootprints.remove(u.getID());
        if (fp != null) {
            clearStaticBlocker(fp[0], fp[1], fp[2], fp[3]);
        }
    }

    public void stampStaticBlocker(int topLeftTx, int topLeftTy, int tileWidth, int tileHeight) {
        int w = Math.max(1, tileWidth);
        int h = Math.max(1, tileHeight);
        for (int tx = topLeftTx; tx < topLeftTx + w; tx++) {
            for (int ty = topLeftTy; ty < topLeftTy + h; ty++) {
                if (inBounds(tx, ty)) {
                    staticBlockerCount[tx][ty]++;
                    walkable[tx][ty] = false;
                }
            }
        }
    }

    public void clearStaticBlocker(int topLeftTx, int topLeftTy, int tileWidth, int tileHeight) {
        int w = Math.max(1, tileWidth);
        int h = Math.max(1, tileHeight);
        for (int tx = topLeftTx; tx < topLeftTx + w; tx++) {
            for (int ty = topLeftTy; ty < topLeftTy + h; ty++) {
                if (inBounds(tx, ty)) {
                    if (staticBlockerCount[tx][ty] > 0) {
                        staticBlockerCount[tx][ty]--;
                    }
                    walkable[tx][ty] = terrainWalkable[tx][ty] && staticBlockerCount[tx][ty] == 0;
                }
            }
        }
    }

    /** The farthest point of the path that a Tank reaches in a straight line, or it gets stuck at the corner of a building. */
    public Position detourWaypoint(SafePathResult path, Position from) {
        int ahead = DETOUR_LOOKAHEAD_TILES;
        Position wp = path.getLookaheadWaypoint(from, ahead);
        while (ahead > 1 && lineCrossesStaticBlocker(from, wp)) {
            wp = path.getLookaheadWaypoint(from, --ahead);
        }
        return wp;
    }

    public boolean isStaticBlockerTile(int tx, int ty) {
        return inBounds(tx, ty) && staticBlockerCount[tx][ty] > 0;
    }

    public boolean lineCrossesStaticBlocker(Position from, Position to) {
        if (from == null || to == null) return false;
        return lineCrossesStaticBlocker(from.getX(), from.getY(), to.getX(), to.getY());
    }

    /**
     * Returns true if a Tank that goes straight from (x1, y1) to (x2, y2) touches any live
     * neutral static blocker tile.
     */
    public boolean lineCrossesStaticBlocker(int x1, int y1, int x2, int y2) {
        double dist = Math.hypot(x2 - x1, y2 - y1);
        int steps = Math.max(1, (int) Math.ceil(dist / 16.0));
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            int px = (int) Math.round(x1 + (x2 - x1) * t);
            int py = (int) Math.round(y1 + (y2 - y1) * t);
            if (isStaticBlockerTile((px - TANK_HALF_WIDTH_PX) / 32, (py - TANK_HALF_WIDTH_PX) / 32)
                    || isStaticBlockerTile((px + TANK_HALF_WIDTH_PX) / 32, (py - TANK_HALF_WIDTH_PX) / 32)
                    || isStaticBlockerTile((px - TANK_HALF_WIDTH_PX) / 32, (py + TANK_HALF_WIDTH_PX) / 32)
                    || isStaticBlockerTile((px + TANK_HALF_WIDTH_PX) / 32, (py + TANK_HALF_WIDTH_PX) / 32)) {
                return true;
            }
        }
        return false;
    }

    public void setWalkable(int tx, int ty, boolean isWalkable) {
        if (inBounds(tx, ty)) {
            terrainWalkable[tx][ty] = isWalkable;
            walkable[tx][ty] = isWalkable && staticBlockerCount[tx][ty] == 0;
        }
    }

    public boolean isWalkable(int tx, int ty) {
        return inBounds(tx, ty) && walkable[tx][ty];
    }

    public boolean inBounds(int tx, int ty) {
        return tx >= 0 && ty >= 0 && tx < width && ty < height;
    }

    public void clearThreats() {
        for (int x = 0; x < width; x++) {
            Arrays.fill(airThreat[x], 0.0);
            Arrays.fill(inferredAirDanger[x], 0.0);
            Arrays.fill(detectorGrid[x], false);
            Arrays.fill(groundThreat[x], 0.0);
            Arrays.fill(staticGroundThreat[x], 0.0);
        }
    }

    public void stampInferredAirDanger(int centerTx, int centerTy, int radiusPx, double weight) {
        int rTiles = Math.max(1, (int) Math.ceil(radiusPx / 32.0));
        double rSq = (double) radiusPx * radiusPx;
        for (int tx = Math.max(0, centerTx - rTiles); tx <= Math.min(width - 1, centerTx + rTiles); tx++) {
            for (int ty = Math.max(0, centerTy - rTiles); ty <= Math.min(height - 1, centerTy + rTiles); ty++) {
                double dx = (tx - centerTx) * 32.0;
                double dy = (ty - centerTy) * 32.0;
                double distSq = dx * dx + dy * dy;
                if (distSq <= rSq) {
                    double falloff = 1.0 - 0.5 * (distSq / Math.max(1.0, rSq));
                    inferredAirDanger[tx][ty] += weight * falloff;
                }
            }
        }
    }

    /** A sieged Tank stays where it is, and it reaches farther than most units see. */
    static double memoryFactor(UnitType type, int age) {
        if (type == UnitType.Terran_Siege_Tank_Siege_Mode) return age <= SIEGED_MEMORY_FRAMES ? 1 : 0;
        return age > MOBILE_MEMORY_FRAMES ? 0 : Math.max(0.35, 1.0 - (double) age / MOBILE_MEMORY_FRAMES);
    }

    public void updateIfNeeded(GameState gs) {
        if (gs == null) return;
        beginFrame(gs.frameCount);
        if (gs.frameCount - lastUpdateFrame < UPDATE_INTERVAL_FRAMES && lastUpdateFrame >= 0) {
            return;
        }
        lastUpdateFrame = gs.frameCount;
        clearThreats();

        for (UnitInfo u : gs.unitStorage.getEnemyUnits().values()) {
            if (u == null || u.unitType == null || u.unitType == UnitType.None) continue;
            if (!u.visible && !u.lastPositionValid) continue;
            Position pos = u.visible && u.position != null ? u.position : u.lastPosition;
            if (pos == null) continue;

            boolean isBuilding = u.unitType.isBuilding();
            if (isBuilding && !u.completed) continue;

            double ageFactor = 1.0;
            if (!isBuilding && !u.visible) {
                ageFactor = memoryFactor(u.unitType, gs.frameCount - u.lastVisibleFrame);
                if (ageFactor <= 0) continue;
            }

            int cx = clamp(pos.getX() / 32, 0, width - 1);
            int cy = clamp(pos.getY() / 32, 0, height - 1);

            // Detector coverage
            if (isDetectorType(u.unitType)) {
                int detRangePx = getDetectorRangePx(u.unitType);
                stampDetectorCircle(cx, cy, detRangePx + 48);
            }

            // Air threat
            double airWeight = getAirThreatWeight(u.unitType) * ageFactor;
            if (airWeight > 0.0) {
                int rangePx = (u.airRange > 0 ? (int) u.airRange : getDefaultAirRangePx(u.unitType)) + 64;
                stampAirThreat(cx, cy, rangePx, airWeight);
            }

            // Ground threat
            double groundWeight = getGroundThreatWeight(u.unitType) * ageFactor;
            if (groundWeight > 0.0) {
                int rangePx = (u.groundRange > 0 ? (int) u.groundRange : getDefaultGroundRangePx(u.unitType)) + 64;
                boolean isStaticOrTank = Util.isStaticDefense(u.unitType)
                        || u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                        || u.unitType == UnitType.Terran_Siege_Tank_Tank_Mode
                        || u.unitType == UnitType.Zerg_Lurker;
                stampGroundThreat(cx, cy, rangePx, groundWeight, isStaticOrTank);
            }
        }

        // Stamp soft inferred air danger around enemy chokes and production front so Wraiths flank via map edges
        if (gs.enemyChokes != null) {
            for (bwem.ChokePoint cp : gs.enemyChokes) {
                if (cp == null || cp.getCenter() == null) continue;
                Position p = cp.getCenter().toPosition();
                stampInferredAirDanger(clamp(p.getX() / 32, 0, width - 1), clamp(p.getY() / 32, 0, height - 1), 224, 3.5);
            }
        }
        if (gs.enemyNaturalBase != null && gs.enemyNaturalBase.getCenter() != null) {
            Position nat = gs.enemyNaturalBase.getCenter();
            stampInferredAirDanger(clamp(nat.getX() / 32, 0, width - 1), clamp(nat.getY() / 32, 0, height - 1), 192, 2.5);
        }
    }

    public void stampAirThreat(int centerTx, int centerTy, int radiusPx, double weight) {
        int rTiles = Math.max(1, (int) Math.ceil(radiusPx / 32.0));
        double rSq = (double) radiusPx * radiusPx;
        for (int tx = Math.max(0, centerTx - rTiles); tx <= Math.min(width - 1, centerTx + rTiles); tx++) {
            for (int ty = Math.max(0, centerTy - rTiles); ty <= Math.min(height - 1, centerTy + rTiles); ty++) {
                double dx = (tx - centerTx) * 32.0;
                double dy = (ty - centerTy) * 32.0;
                double distSq = dx * dx + dy * dy;
                if (distSq <= rSq) {
                    // Stronger weight near center, smooth falloff near outer margin
                    double falloff = 1.0 - 0.35 * (distSq / Math.max(1.0, rSq));
                    airThreat[tx][ty] += weight * falloff;
                }
            }
        }
    }

    public void stampDetectorCircle(int centerTx, int centerTy, int radiusPx) {
        int rTiles = Math.max(1, (int) Math.ceil(radiusPx / 32.0));
        double rSq = (double) radiusPx * radiusPx;
        for (int tx = Math.max(0, centerTx - rTiles); tx <= Math.min(width - 1, centerTx + rTiles); tx++) {
            for (int ty = Math.max(0, centerTy - rTiles); ty <= Math.min(height - 1, centerTy + rTiles); ty++) {
                double dx = (tx - centerTx) * 32.0;
                double dy = (ty - centerTy) * 32.0;
                if (dx * dx + dy * dy <= rSq) {
                    detectorGrid[tx][ty] = true;
                }
            }
        }
    }

    public void stampGroundThreat(int centerTx, int centerTy, int radiusPx, double weight, boolean isStaticOrTank) {
        int rTiles = Math.max(1, (int) Math.ceil(radiusPx / 32.0));
        double rSq = (double) radiusPx * radiusPx;
        for (int tx = Math.max(0, centerTx - rTiles); tx <= Math.min(width - 1, centerTx + rTiles); tx++) {
            for (int ty = Math.max(0, centerTy - rTiles); ty <= Math.min(height - 1, centerTy + rTiles); ty++) {
                double dx = (tx - centerTx) * 32.0;
                double dy = (ty - centerTy) * 32.0;
                double distSq = dx * dx + dy * dy;
                if (distSq <= rSq) {
                    double falloff = 1.0 - 0.35 * (distSq / Math.max(1.0, rSq));
                    double value = weight * falloff;
                    groundThreat[tx][ty] += value;
                    if (isStaticOrTank) {
                        staticGroundThreat[tx][ty] += value;
                    }
                }
            }
        }
    }

    public double getAirThreat(int tx, int ty) {
        return inBounds(tx, ty) ? airThreat[tx][ty] : 100.0;
    }

    public double getAirThreatAtPos(Position pos) {
        if (pos == null) return 0.0;
        return getAirThreat(pos.getX() / 32, pos.getY() / 32);
    }

    public boolean isDetected(int tx, int ty) {
        return inBounds(tx, ty) && detectorGrid[tx][ty];
    }

    public boolean isDetectedAtPos(Position pos) {
        if (pos == null) return false;
        return isDetected(pos.getX() / 32, pos.getY() / 32);
    }

    public double getGroundThreat(int tx, int ty) {
        return inBounds(tx, ty) ? groundThreat[tx][ty] : 100.0;
    }

    public double getGroundThreatAtPos(Position pos) {
        if (pos == null) return 0.0;
        return getGroundThreat(pos.getX() / 32, pos.getY() / 32);
    }

    public double getStaticGroundThreat(int tx, int ty) {
        return inBounds(tx, ty) ? staticGroundThreat[tx][ty] : 100.0;
    }

    public double getStaticGroundThreatAtPos(Position pos) {
        if (pos == null) return 0.0;
        return getStaticGroundThreat(pos.getX() / 32, pos.getY() / 32);
    }

    /**
     * Effective threat at tile (tx, ty) for either a flying unit (optionally safely cloaked) or ground unit.
     */
    public double getEffectiveThreat(int tx, int ty, boolean flying, boolean safelyCloaked) {
        if (!inBounds(tx, ty)) return 100.0;
        if (flying) {
            if (safelyCloaked) {
                return detectorGrid[tx][ty] ? (airThreat[tx][ty] + 12.0) : 0.0;
            }
            return airThreat[tx][ty];
        }
        return groundThreat[tx][ty];
    }

    /**
     * Threat-aware 8-directional A* pathfinding on the tile grid.
     * Routes Wraiths around anti-air circles and Vultures around static defenses / enemy chokes.
     */
    public SafePathResult findSafePath(
            int startTx, int startTy,
            int goalTx, int goalTy,
            boolean flying,
            boolean safelyCloaked,
            double threatWeight) {
        return findSafePath(startTx, startTy, goalTx, goalTy, flying, safelyCloaked, threatWeight, false);
    }

    /**
     * Threat-aware 8-directional A* pathfinding on the tile grid.
     * When {@code preferMapEdges} is true for flying units, softly penalizes map interior
     * and inferred enemy front/choke zones so air raiders hug map edges toward mineral lines.
     *
     * @return null when the searches of this frame are spent, which does not mean that the goal is unreachable
     */
    public SafePathResult findSafePath(
            int startTx, int startTy,
            int goalTx, int goalTy,
            boolean flying,
            boolean safelyCloaked,
            double threatWeight,
            boolean preferMapEdges) {
        return findSafePath(startTx, startTy, goalTx, goalTy, flying, safelyCloaked, threatWeight, preferMapEdges, null);
    }

    /** {@code avoid} marks tiles that the path only crosses when the way around is much longer. */
    public SafePathResult findSafePath(
            int startTx, int startTy,
            int goalTx, int goalTy,
            boolean flying,
            boolean safelyCloaked,
            double threatWeight,
            boolean preferMapEdges,
            boolean[][] avoid) {
        startTx = clamp(startTx, 0, width - 1);
        startTy = clamp(startTy, 0, height - 1);
        goalTx = clamp(goalTx, 0, width - 1);
        goalTy = clamp(goalTy, 0, height - 1);

        if (startTx == goalTx && startTy == goalTy) {
            List<int[]> single = Collections.singletonList(new int[]{startTx, startTy});
            double t = getEffectiveThreat(startTx, startTy, flying, safelyCloaked);
            return new SafePathResult(true, single, t, t);
        }

        if (!tryConsumeAstarBudget()) return null;

        // If ground start or goal tile is slightly unwalkable (e.g. ramp edge or mineral patch), snap to nearest walkable neighbor
        if (!flying && !walkable[startTx][startTy]) {
            int[] snappedStart = findNearestWalkableTile(startTx, startTy, 4);
            if (snappedStart == null) {
                return new SafePathResult(false, Collections.emptyList(), Double.MAX_VALUE, Double.MAX_VALUE);
            }
            startTx = snappedStart[0];
            startTy = snappedStart[1];
        }
        if (!flying && !walkable[goalTx][goalTy]) {
            int[] snapped = findNearestWalkableTile(goalTx, goalTy, 4);
            if (snapped == null) {
                return new SafePathResult(false, Collections.emptyList(), Double.MAX_VALUE, Double.MAX_VALUE);
            }
            goalTx = snapped[0];
            goalTy = snapped[1];
        }

        double[] gScore = this.gScoreBuf;
        Arrays.fill(gScore, Double.POSITIVE_INFINITY);
        int[] parent = this.parentBuf;
        Arrays.fill(parent, -1);
        boolean[] closed = this.closedBuf;
        Arrays.fill(closed, false);

        int startIdx = startTy * width + startTx;
        int goalIdx = goalTy * width + goalTx;
        gScore[startIdx] = 0.0;

        // Slightly weighted heuristic keeps long detours around blocked bridges fast on 128x128 maps
        double heuristicWeight = flying ? (preferMapEdges ? 1.25 : 1.0) : 1.15;

        openHeap.clear();
        openHeap.add(startIdx, heuristicWeight * octileHeuristic(startTx, startTy, goalTx, goalTy));

        int expansions = 0;
        int bestIdx = startIdx;
        double bestH = octileHeuristic(startTx, startTy, goalTx, goalTy);

        int maxExpansions = (flying && preferMapEdges) ? MAX_ASTAR_EDGE_AIR_EXPANSIONS : MAX_ASTAR_EXPANSIONS;
        while (!openHeap.isEmpty() && expansions < maxExpansions) {
            int curIdx = openHeap.poll();
            if (closed[curIdx]) continue;
            closed[curIdx] = true;
            expansions++;

            int cx = curIdx % width;
            int cy = curIdx / width;

            double curH = octileHeuristic(cx, cy, goalTx, goalTy);
            if (curH < bestH) {
                bestH = curH;
                bestIdx = curIdx;
            }
            if (curIdx == goalIdx) {
                bestIdx = goalIdx;
                break;
            }

            double curG = gScore[curIdx];
            for (int d = 0; d < 8; d++) {
                int nx = cx + DX[d];
                int ny = cy + DY[d];
                if (!inBounds(nx, ny)) continue;
                int nIdx = ny * width + nx;
                if (closed[nIdx]) continue;

                if (!flying) {
                    if (!walkable[nx][ny]) continue;
                    // Avoid diagonal corner cutting through unwalkable tiles
                    if (d >= 4 && (!walkable[cx + DX[d]][cy] || !walkable[cx][cy + DY[d]])) continue;
                }

                double tileThreat = getEffectiveThreat(nx, ny, flying, safelyCloaked);
                double edgeBias = 0.0;
                if (flying && preferMapEdges) {
                    int distToEdge = Math.min(Math.min(nx, width - 1 - nx), Math.min(ny, height - 1 - ny));
                    edgeBias = Math.min(0.45, Math.max(0, distToEdge - 4) * 0.035);
                    if (!safelyCloaked) {
                        edgeBias += inferredAirDanger[nx][ny] * 0.65;
                    }
                }
                double step = STEP_COST[d] + tileThreat * threatWeight + edgeBias;
                if (avoid != null && avoid[nx][ny]) step += AVOID_TILE_COST;
                double tentativeG = curG + step;
                if (tentativeG < gScore[nIdx]) {
                    gScore[nIdx] = tentativeG;
                    parent[nIdx] = curIdx;
                    double f = tentativeG + heuristicWeight * octileHeuristic(nx, ny, goalTx, goalTy);
                    openHeap.add(nIdx, f);
                }
            }
        }

        boolean reached = (bestIdx == goalIdx) || (bestH <= 2.5);
        if (!reached && bestIdx == startIdx) {
            return new SafePathResult(false, Collections.emptyList(), Double.MAX_VALUE, Double.MAX_VALUE);
        }

        List<int[]> path = new ArrayList<>();
        double sumThreat = 0.0;
        double peakThreat = 0.0;
        int trace = bestIdx;
        while (trace != -1) {
            int tx = trace % width;
            int ty = trace / width;
            path.add(new int[]{tx, ty});
            if (trace != startIdx) {
                double t = getEffectiveThreat(tx, ty, flying, safelyCloaked);
                sumThreat += t;
                if (t > peakThreat) peakThreat = t;
            }
            trace = parent[trace];
        }
        Collections.reverse(path);
        return new SafePathResult(reached, path, sumThreat, peakThreat);
    }

    /**
     * Predicts a flyer's pixel position {@code frames} ahead clamped safely inside map bounds.
     */
    public static int[] predictFlyerPosition(
            int curX,
            int curY,
            double velX,
            double velY,
            int frames,
            int mapWidthPx,
            int mapHeightPx) {
        int px = (int) Math.round(curX + velX * Math.max(0, frames));
        int py = (int) Math.round(curY + velY * Math.max(0, frames));
        int maxX = Math.max(16, mapWidthPx - 16);
        int maxY = Math.max(16, mapHeightPx - 16);
        return new int[]{clamp(px, 16, maxX), clamp(py, 16, maxY)};
    }

    /**
     * Checks whether a flyer is already inside or predicted (+16f) to enter a Psionic Storm AoE.
     */
    public static boolean isPredictiveStormHazard(
            int curX,
            int curY,
            double velX,
            double velY,
            int stormX,
            int stormY,
            double stormRadiusPx) {
        if (Math.hypot(curX - stormX, curY - stormY) <= stormRadiusPx) {
            return true;
        }
        double predX = curX + velX * PREDICTIVE_FLYER_FRAMES;
        double predY = curY + velY * PREDICTIVE_FLYER_FRAMES;
        return Math.hypot(predX - stormX, predY - stormY) <= stormRadiusPx;
    }

    /**
     * Returns the maximum effective air threat between the flyer's current position and its
     * predicted position +16 frames ahead so flyers veer off before momentum carries them into AA.
     */
    public double getPredictiveAirThreat(Position curPos, double velX, double velY, boolean safelyCloaked) {
        if (curPos == null) return 0.0;
        TilePosition curTile = toTile(curPos);
        double nowThreat = getEffectiveThreat(curTile.getX(), curTile.getY(), true, safelyCloaked);
        if (velX == 0.0 && velY == 0.0) {
            return nowThreat;
        }
        int[] pred = predictFlyerPosition(
                curPos.getX(), curPos.getY(), velX, velY,
                PREDICTIVE_FLYER_FRAMES, width * 32, height * 32);
        TilePosition predTile = toTile(new Position(pred[0], pred[1]));
        double futureThreat = getEffectiveThreat(predTile.getX(), predTile.getY(), true, safelyCloaked);
        return Math.max(nowThreat, futureThreat);
    }

    /**
     * Returns true if either the flyer's current position or its +16f predicted position is covered by an enemy detector.
     */
    public boolean isPredictivelyDetected(Position curPos, double velX, double velY) {
        if (curPos == null) return false;
        if (isDetectedAtPos(curPos)) return true;
        if (velX == 0.0 && velY == 0.0) return false;
        int[] pred = predictFlyerPosition(
                curPos.getX(), curPos.getY(), velX, velY,
                PREDICTIVE_FLYER_FRAMES, width * 32, height * 32);
        return isDetectedAtPos(new Position(pred[0], pred[1]));
    }

    /**
     * Computes a corner-safe blended retreat point combining the vector away from the threat
     * with a pull toward home (and inward from map edges/corners so units never trap themselves).
     */
    public static int[] computeCornerSafeRetreatPos(
            int myX,
            int myY,
            int threatX,
            int threatY,
            int homeX,
            int homeY,
            int mapWidthPx,
            int mapHeightPx,
            double stepPx) {
        double ax = myX - threatX;
        double ay = myY - threatY;
        double aLen = Math.hypot(ax, ay);
        if (aLen > 1e-6) {
            ax /= aLen;
            ay /= aLen;
        }
        double hx = homeX - myX;
        double hy = homeY - myY;
        double hLen = Math.hypot(hx, hy);
        if (hLen > 1e-6) {
            hx /= hLen;
            hy /= hLen;
        }
        boolean nearEdge = myX < CORNER_AVOID_MARGIN_PX
                || myX > mapWidthPx - CORNER_AVOID_MARGIN_PX
                || myY < CORNER_AVOID_MARGIN_PX
                || myY > mapHeightPx - CORNER_AVOID_MARGIN_PX;
        double awayWeight = nearEdge ? 0.45 : 0.65;
        double homeWeight = nearEdge ? 0.55 : 0.35;
        double dx = ax * awayWeight + hx * homeWeight;
        double dy = ay * awayWeight + hy * homeWeight;

        // Add gentle inward push from any close map border so retreating units glide off corners
        if (myX < 192) dx += 0.35;
        else if (myX > mapWidthPx - 192) dx -= 0.35;
        if (myY < 192) dy += 0.35;
        else if (myY > mapHeightPx - 192) dy -= 0.35;

        double len = Math.hypot(dx, dy);
        if (len < 0.25 && aLen > 1e-6) {
            // Enemy directly blocks the path to home -> pivot perpendicularly toward map interior
            double px1 = -ay, py1 = ax;
            double px2 = ay, py2 = -ax;
            double cx = mapWidthPx * 0.5 - myX;
            double cy = mapHeightPx * 0.5 - myY;
            if (px1 * cx + py1 * cy >= px2 * cx + py2 * cy) {
                dx = px1;
                dy = py1;
            } else {
                dx = px2;
                dy = py2;
            }
            len = Math.hypot(dx, dy);
        }
        if (len < 1e-6) {
            dx = 1.0;
            dy = 0.0;
            len = 1.0;
        }
        double step = Math.max(64.0, stepPx);
        int rx = clamp((int) Math.round(myX + (dx / len) * step), 32, Math.max(32, mapWidthPx - 32));
        int ry = clamp((int) Math.round(myY + (dy / len) * step), 32, Math.max(32, mapHeightPx - 32));
        return new int[]{rx, ry};
    }

    /**
     * Pure cost function for 360-degree retreat / divergent high-ground kite candidate evaluation.
     * Lower cost is better.
     */
    public static double scoreKiteCandidate(
            double threatCost,
            double distAwayFromThreat,
            double distToHome,
            double allyDivergenceDot,
            int myGroundHeight,
            int candidateGroundHeight,
            boolean nearMapEdge) {
        double cost = threatCost;
        cost -= distAwayFromThreat * 0.45;
        cost += distToHome * 0.08;
        cost -= allyDivergenceDot * 28.0;
        if (myGroundHeight >= 0 && candidateGroundHeight >= 0) {
            if (candidateGroundHeight > myGroundHeight) {
                cost -= 42.0; // prefer kiting onto high ground
            } else if (candidateGroundHeight < myGroundHeight) {
                cost += 18.0; // discourage stepping off high ground needlessly
            }
        }
        if (nearMapEdge) {
            cost += 35.0;
        }
        return cost;
    }

    /**
     * Full 360-degree escape scan in 30-degree steps (12 directions) used when an enemy cuts off
     * the direct path home or when kiting with slight ally divergence and high-ground preference.
     */
    public Position compute360EscapePosition(
            Position currentPos,
            Position threatPos,
            Position homePos,
            boolean flying,
            boolean safelyCloaked,
            double allyDivX,
            double allyDivY,
            Game bwMap,
            int stepPixels) {
        if (currentPos == null) return null;
        int mapMaxX = width * 32 - 16;
        int mapMaxY = height * 32 - 16;
        int myHeight = (!flying && bwMap != null) ? bwMap.getGroundHeight(currentPos.toTilePosition()) : -1;

        double divLen = Math.hypot(allyDivX, allyDivY);
        double ndx = divLen > 1e-6 ? allyDivX / divLen : 0.0;
        double ndy = divLen > 1e-6 ? allyDivY / divLen : 0.0;

        // Anchor scan around the corner-safe blended retreat angle
        double startAngle = 0.0;
        if (threatPos != null && homePos != null) {
            int[] blend = computeCornerSafeRetreatPos(
                    currentPos.getX(), currentPos.getY(),
                    threatPos.getX(), threatPos.getY(),
                    homePos.getX(), homePos.getY(),
                    width * 32, height * 32, stepPixels);
            startAngle = Math.atan2(blend[1] - currentPos.getY(), blend[0] - currentPos.getX());
        } else if (threatPos != null) {
            startAngle = Math.atan2(currentPos.getY() - threatPos.getY(), currentPos.getX() - threatPos.getX());
        } else if (homePos != null) {
            startAngle = Math.atan2(homePos.getY() - currentPos.getY(), homePos.getX() - currentPos.getX());
        }

        Position bestPos = null;
        double bestCost = Double.POSITIVE_INFINITY;
        double stepRad = (2.0 * Math.PI) / ESCAPE_360_STEPS; // 30 degrees

        for (int i = 0; i < ESCAPE_360_STEPS; i++) {
            double angle = startAngle + i * stepRad;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            int cx = (int) Math.round(currentPos.getX() + cos * stepPixels);
            int cy = (int) Math.round(currentPos.getY() + sin * stepPixels);
            if (cx < 16 || cy < 16 || cx > mapMaxX || cy > mapMaxY) continue;

            int tx = cx / 32;
            int ty = cy / 32;
            if (!flying) {
                if (!isWalkable(tx, ty)) continue;
                int midTx = ((currentPos.getX() + cx) / 2) / 32;
                int midTy = ((currentPos.getY() + cy) / 2) / 32;
                if (!isWalkable(midTx, midTy)) continue;
            }

            double threat = getEffectiveThreat(tx, ty, flying, safelyCloaked);
            int lookX = clamp((int) Math.round(currentPos.getX() + cos * (stepPixels * 1.6)) / 32, 0, width - 1);
            int lookY = clamp((int) Math.round(currentPos.getY() + sin * (stepPixels * 1.6)) / 32, 0, height - 1);
            double lookThreat = getEffectiveThreat(lookX, lookY, flying, safelyCloaked);
            double threatCost = threat * 50.0 + lookThreat * 22.0;
            if (!flying && !isWalkable(lookX, lookY)) {
                threatCost += 120.0;
            }

            double distAway = threatPos != null
                    ? Math.hypot(cx - threatPos.getX(), cy - threatPos.getY())
                    : 0.0;
            double distHome = homePos != null
                    ? Math.hypot(cx - homePos.getX(), cy - homePos.getY())
                    : 0.0;
            double divDot = (divLen > 1e-6) ? (cos * ndx + sin * ndy) : 0.0;
            int candHeight = (!flying && bwMap != null) ? bwMap.getGroundHeight(new TilePosition(tx, ty)) : -1;
            int edgePad = flying ? 128 : 96;
            boolean nearEdge = cx < edgePad || cx > width * 32 - edgePad
                    || cy < edgePad || cy > height * 32 - edgePad;

            double cost = scoreKiteCandidate(
                    threatCost, distAway, distHome, divDot, myHeight, candHeight, nearEdge);
            if (cost < bestCost) {
                bestCost = cost;
                bestPos = new Position(cx, cy);
            }
        }
        return bestPos;
    }

    /**
     * Evaluates 16 candidate directions around currentPos to evade multiple simultaneous
     * threats while steering toward desiredGoal (or away from danger if desiredGoal is null).
     */
    public Position computeSafeSteering(
            Position currentPos,
            Position desiredGoal,
            boolean flying,
            boolean safelyCloaked,
            double goalWeight,
            int stepPixels) {
        if (currentPos == null) return null;
        int mapMaxX = width * 32 - 16;
        int mapMaxY = height * 32 - 16;

        Position bestPos = null;
        double bestCost = Double.POSITIVE_INFINITY;

        for (int i = 0; i < 16; i++) {
            double angle = i * (Math.PI / 8.0);
            int cx = (int) Math.round(currentPos.getX() + Math.cos(angle) * stepPixels);
            int cy = (int) Math.round(currentPos.getY() + Math.sin(angle) * stepPixels);
            if (cx < 16 || cy < 16 || cx > mapMaxX || cy > mapMaxY) continue;

            int tx = cx / 32;
            int ty = cy / 32;
            if (!flying) {
                if (!isWalkable(tx, ty)) continue;
                int midTx = ((currentPos.getX() + cx) / 2) / 32;
                int midTy = ((currentPos.getY() + cy) / 2) / 32;
                if (!isWalkable(midTx, midTy)) continue;
            }

            double threat = getEffectiveThreat(tx, ty, flying, safelyCloaked);
            // Sample slightly further ahead in the same direction to avoid walking into a wall of turrets/cannons
            int lookX = clamp((int) Math.round(currentPos.getX() + Math.cos(angle) * (stepPixels * 1.75)) / 32, 0, width - 1);
            int lookY = clamp((int) Math.round(currentPos.getY() + Math.sin(angle) * (stepPixels * 1.75)) / 32, 0, height - 1);
            double lookThreat = getEffectiveThreat(lookX, lookY, flying, safelyCloaked);

            double cost = threat * 45.0 + lookThreat * 20.0;
            if (!flying && !isWalkable(lookX, lookY)) {
                cost += 120.0; // discourage backing into dead-end walls/corners
            }
            if (desiredGoal != null) {
                double dx = desiredGoal.getX() - cx;
                double dy = desiredGoal.getY() - cy;
                cost += Math.sqrt(dx * dx + dy * dy) * goalWeight;
            }

            if (cost < bestCost) {
                bestCost = cost;
                bestPos = new Position(cx, cy);
            }
        }
        return bestPos;
    }

    /**
     * Computes multiple candidate harassment points along the back arc of a base's mineral line
     * (left flank, center back, right flank, and outer behind-minerals spots) so Wraiths can
     * exploit whichever edge of the mineral line is uncovered by anti-air defenses.
     */
    public List<Position> getMineralLineRaidPoints(Base base) {
        List<Position> points = new ArrayList<>();
        if (base == null) return points;
        Position center = base.getCenter();
        List<Mineral> minerals = base.getMinerals();
        if (minerals == null || minerals.isEmpty()) {
            points.add(center);
            return points;
        }

        double sumX = 0.0;
        double sumY = 0.0;
        int count = 0;
        for (Mineral m : minerals) {
            if (m == null || m.getCenter() == null) continue;
            sumX += m.getCenter().getX();
            sumY += m.getCenter().getY();
            count++;
        }
        if (count == 0) {
            points.add(center);
            return points;
        }

        double avgX = sumX / count;
        double avgY = sumY / count;
        double vx = avgX - center.getX();
        double vy = avgY - center.getY();
        double len = Math.sqrt(vx * vx + vy * vy);
        if (len <= 1.0) {
            points.add(center);
            return points;
        }

        double dirX = vx / len;
        double dirY = vy / len;
        double perpX = -dirY;
        double perpY = dirX;

        // 1. Center behind mineral strip (slightly behind minerals for air safety)
        points.add(clampedPos(center.getX() + vx * 1.05, center.getY() + vy * 1.05));
        // 2. Left flank behind minerals
        points.add(clampedPos(avgX + dirX * 36.0 + perpX * 112.0, avgY + dirY * 36.0 + perpY * 112.0));
        // 3. Right flank behind minerals
        points.add(clampedPos(avgX + dirX * 36.0 - perpX * 112.0, avgY + dirY * 36.0 - perpY * 112.0));
        // 4. Deep behind mineral line (safe hover over cliff/minerals at max Wraith range)
        points.add(clampedPos(avgX + dirX * 88.0, avgY + dirY * 88.0));
        return points;
    }

    private Position clampedPos(double x, double y) {
        return new Position(clamp((int) Math.round(x), 32, width * 32 - 32),
                clamp((int) Math.round(y), 32, height * 32 - 32));
    }

    /**
     * Computes an optimal harassment point behind a base's mineral line (opposite the resource depot).
     */
    public Position getMineralLineRaidPoint(Base base) {
        if (base == null) return null;
        Position center = base.getCenter();
        List<Mineral> minerals = base.getMinerals();
        if (minerals == null || minerals.isEmpty()) return center;

        double sumX = 0.0;
        double sumY = 0.0;
        int count = 0;
        for (Mineral m : minerals) {
            if (m == null || m.getCenter() == null) continue;
            sumX += m.getCenter().getX();
            sumY += m.getCenter().getY();
            count++;
        }
        if (count == 0) return center;

        double avgX = sumX / count;
        double avgY = sumY / count;
        double vx = avgX - center.getX();
        double vy = avgY - center.getY();
        double len = Math.sqrt(vx * vx + vy * vy);
        int targetX = (int) Math.round(avgX);
        int targetY = (int) Math.round(avgY);
        if (len > 1.0) {
            // Aim right in the worker strip between depot and minerals (slightly offset toward minerals)
            targetX = (int) Math.round(center.getX() + vx * 0.85);
            targetY = (int) Math.round(center.getY() + vy * 0.85);
        }
        targetX = clamp(targetX, 32, width * 32 - 32);
        targetY = clamp(targetY, 32, height * 32 - 32);
        return new Position(targetX, targetY);
    }

    private int[] findNearestWalkableTile(int gx, int gy, int maxRadius) {
        for (int r = 1; r <= maxRadius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    if (Math.abs(dx) != r && Math.abs(dy) != r) continue;
                    int nx = gx + dx;
                    int ny = gy + dy;
                    if (isWalkable(nx, ny)) return new int[]{nx, ny};
                }
            }
        }
        return null;
    }

    private static double octileHeuristic(int x1, int y1, int x2, int y2) {
        int dx = Math.abs(x1 - x2);
        int dy = Math.abs(y1 - y2);
        return Math.max(dx, dy) + 0.414 * Math.min(dx, dy);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static boolean isDetectorType(UnitType t) {
        return t == UnitType.Terran_Missile_Turret
                || t == UnitType.Protoss_Photon_Cannon
                || t == UnitType.Zerg_Spore_Colony
                || t == UnitType.Protoss_Observer
                || t == UnitType.Zerg_Overlord
                || t == UnitType.Terran_Science_Vessel;
    }

    public static int getDetectorRangePx(UnitType t) {
        if (t == UnitType.Terran_Missile_Turret || t == UnitType.Protoss_Photon_Cannon || t == UnitType.Zerg_Spore_Colony) {
            return 224; // 7 tiles sight/detection
        }
        if (t == UnitType.Protoss_Observer || t == UnitType.Zerg_Overlord || t == UnitType.Terran_Science_Vessel) {
            return 288; // 9 tiles sight/detection
        }
        return 224;
    }

    public static double getAirThreatWeight(UnitType t) {
        if (t == UnitType.Terran_Missile_Turret || t == UnitType.Protoss_Photon_Cannon || t == UnitType.Zerg_Spore_Colony) return 22.0;
        if (t == UnitType.Terran_Bunker) return 24.0;
        if (t == UnitType.Terran_Goliath || t == UnitType.Protoss_Corsair || t == UnitType.Terran_Valkyrie
                || t == UnitType.Zerg_Scourge || t == UnitType.Zerg_Devourer || t == UnitType.Protoss_Carrier
                || t == UnitType.Terran_Battlecruiser) return 18.0;
        if (t == UnitType.Protoss_Dragoon || t == UnitType.Zerg_Hydralisk || t == UnitType.Zerg_Mutalisk
                || t == UnitType.Terran_Wraith || t == UnitType.Protoss_Archon || t == UnitType.Protoss_Scout) return 12.0;
        if (t == UnitType.Terran_Marine || t == UnitType.Terran_Ghost || t == UnitType.Protoss_High_Templar) return 8.0;
        return 0.0;
    }

    public static int getDefaultAirRangePx(UnitType t) {
        if (t == UnitType.Terran_Goliath) return 256;
        if (t == UnitType.Terran_Missile_Turret || t == UnitType.Protoss_Photon_Cannon || t == UnitType.Zerg_Spore_Colony) return 224;
        if (t == UnitType.Protoss_Dragoon || t == UnitType.Terran_Bunker || t == UnitType.Terran_Wraith) return 192;
        if (t == UnitType.Zerg_Hydralisk || t == UnitType.Terran_Marine) return 160;
        return 160;
    }

    public static double getGroundThreatWeight(UnitType t) {
        if (t == UnitType.Protoss_Photon_Cannon || t == UnitType.Zerg_Sunken_Colony || t == UnitType.Terran_Bunker) return 26.0;
        if (t == UnitType.Terran_Siege_Tank_Siege_Mode || t == UnitType.Zerg_Lurker || t == UnitType.Protoss_Reaver
                || t == UnitType.Protoss_Carrier) return 24.0;
        if (t == UnitType.Protoss_High_Templar || t == UnitType.Zerg_Guardian || t == UnitType.Terran_Battlecruiser) return 18.0;
        if (t == UnitType.Terran_Siege_Tank_Tank_Mode || t == UnitType.Protoss_Dragoon || t == UnitType.Protoss_Archon
                || t == UnitType.Zerg_Ultralisk || t == UnitType.Terran_Goliath) return 14.0;
        if (t == UnitType.Terran_Ghost) return 10.0;
        if (t == UnitType.Zerg_Hydralisk || t == UnitType.Terran_Marine || t == UnitType.Terran_Vulture
                || t == UnitType.Terran_Firebat || t == UnitType.Zerg_Mutalisk || t == UnitType.Terran_Wraith) return 8.0;
        if (t == UnitType.Protoss_Zealot || t == UnitType.Protoss_Dark_Templar || t == UnitType.Zerg_Zergling) return 4.0;
        return 0.0;
    }

    public static int getDefaultGroundRangePx(UnitType t) {
        if (t == UnitType.Terran_Siege_Tank_Siege_Mode) return 384;
        if (t == UnitType.Protoss_High_Templar) return 288;
        if (t == UnitType.Protoss_Reaver || t == UnitType.Zerg_Guardian || t == UnitType.Protoss_Carrier) return 256;
        if (t == UnitType.Protoss_Photon_Cannon || t == UnitType.Zerg_Sunken_Colony
                || t == UnitType.Terran_Siege_Tank_Tank_Mode || t == UnitType.Terran_Ghost) return 224;
        if (t == UnitType.Protoss_Dragoon || t == UnitType.Terran_Bunker || t == UnitType.Zerg_Lurker
                || t == UnitType.Terran_Goliath || t == UnitType.Terran_Battlecruiser) return 192;
        if (t == UnitType.Zerg_Hydralisk || t == UnitType.Terran_Marine || t == UnitType.Terran_Vulture
                || t == UnitType.Terran_Wraith) return 160;
        return 64;
    }

    /**
     * Samples effective air threat + inferred air danger every 96px along the segment from -> to.
     */
    public double sampleSegmentAirThreat(Position from, Position to, boolean safelyCloaked) {
        if (from == null || to == null) return 0.0;
        double dist = Math.hypot(to.getX() - from.getX(), to.getY() - from.getY());
        if (dist < 1e-6) {
            int tx = clamp(from.getX() / 32, 0, width - 1);
            int ty = clamp(from.getY() / 32, 0, height - 1);
            return getEffectiveThreat(tx, ty, true, safelyCloaked)
                    + (safelyCloaked ? 0.0 : inferredAirDanger[tx][ty] * 4.0);
        }
        int steps = Math.max(1, (int) Math.ceil(dist / 96.0));
        double total = 0.0;
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            int px = (int) Math.round(from.getX() + (to.getX() - from.getX()) * t);
            int py = (int) Math.round(from.getY() + (to.getY() - from.getY()) * t);
            int tx = clamp(px / 32, 0, width - 1);
            int ty = clamp(py / 32, 0, height - 1);
            total += getEffectiveThreat(tx, ty, true, safelyCloaked)
                    + (safelyCloaked ? 0.0 : inferredAirDanger[tx][ty] * 4.0);
        }
        return total;
    }

    /**
     * Samples cumulative air threat along a polyline starting at {@code start} through {@code waypoints}.
     */
    public double sampleRouteAirThreat(Position start, List<int[]> waypoints, boolean safelyCloaked) {
        if (start == null || waypoints == null || waypoints.isEmpty()) return 0.0;
        double total = 0.0;
        Position prev = start;
        for (int[] wp : waypoints) {
            if (wp == null || wp.length < 2) continue;
            Position next = new Position(wp[0], wp[1]);
            total += sampleSegmentAirThreat(prev, next, safelyCloaked);
            prev = next;
        }
        return total;
    }

    public TilePosition toTile(Position pos) {
        return new TilePosition(clamp(pos.getX() / 32, 0, width - 1), clamp(pos.getY() / 32, 0, height - 1));
    }
}
