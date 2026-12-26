package ecgberht.Agents;

import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import bwapi.Position;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Pure, unit-testable tactical decision engine for offensive Vulture Dropship harassment.
 * Controls Dropship production eligibility, safe behind-mineral target scoring,
 * launch readiness, and mid-flight AA abort decisions.
 */
public class VultureDropTactics {

    public static final int ABORT_LOW_HP_THRESHOLD = 65;         // ~43% of 150 HP
    public static final int MIN_HEALTHY_LAUNCH_HP = 115;         // ~77% of 150 HP
    public static final int PICKUP_PARTIAL_LAUNCH_FRAMES = 24 * 10;
    public static final int UNLOAD_RETRY_COOLDOWN_FRAMES = 24;
    static final double BASE_RAID_POINT_RADIUS_PX = 480.0;
    private static final int FRAMES_PER_WORKER_KILL = 24; // 4 Vultures that also have to move
    private static final int EXPECTED_WORKERS = 8; // at a base that we do not see now
    private static final int LOOK_AROUND_FRAMES = 24 * 2;
    public static final int DAMAGE_WINDOW_FRAMES = 48;
    private static final int LANDING_FRAMES = 48;
    private static final int UNLOAD_FRAMES_PER_UNIT = 20;
    public static final int EDGE_MARGIN_PX = 128;
    public static final double DIRECT_FLIGHT_MAX_DIST_PX = 768.0;
    public static final double PERIMETER_WP_REACHED_PX = 224.0;
    private static final double PATH_THREAT_WEIGHT = 3.5;
    private static final double MIN_LANDING_SCORE = -50.0; // avoid suicidal turreted drops

    /**
     * Returns true only when an enemy base is actually confirmed occupied (known depot in BaseManager
     * or known enemy workers/buildings with valid positions near the base). Prevents dropping into
     * empty enemy natural expansions.
     */
    public static boolean isOccupiedEnemyDropBase(
            boolean inConfirmedEnemyBases,
            int knownWorkersNear,
            int knownBuildingsNear) {
        return inConfirmedEnemyBases || knownWorkersNear > 0 || knownBuildingsNear > 0;
    }

    /**
     * Pure throttle check preventing Dropship MoveUnload command spam loops.
     */
    public static boolean shouldIssueUnloadCommand(
            boolean hasLoadedCargo,
            boolean alreadyUnloadingOrder,
            int currentFrame,
            int lastUnloadOrderFrame,
            int bwapiLastCommandFrame) {
        if (!hasLoadedCargo || alreadyUnloadingOrder) return false;
        if (currentFrame - lastUnloadOrderFrame < UNLOAD_RETRY_COOLDOWN_FRAMES) return false;
        return currentFrame - bwapiLastCommandFrame >= 8;
    }

    public static class TrainDropContext {
        public String stratName = "";
        public int completedCCs = 1;
        public int availableVultures = 0;
        public int existingDropships = 0;
        public int vesselCount = 0;
        public boolean enemyHasDarkTemplar = false;
        public boolean underDefense = false;
        public boolean enemyIsRushing = false;
        public boolean vultureSpeedOrMinesReady = false;
    }

    public static boolean supportsVultureDrops(String stratName) {
        if (stratName == null) return false;
        return "FullMech".equals(stratName)
                || "MechGreedyFE".equals(stratName)
                || "SiegeExpand".equals(stratName)
                || "TwoFacVultureTank".equals(stratName)
                || "OneFacFE".equals(stratName)
                || "OneOneOne".equals(stratName)
                || "VultureRush".equals(stratName)
                || stratName.contains("BioMech");
    }

    /**
     * Determines whether we should train an offensive Dropship for Vulture mineral-line drops.
     * Never delays our first Science Vessel when Protoss Dark Templars are detected.
     */
    public static boolean shouldTrainOffensiveDropship(TrainDropContext ctx) {
        if (ctx == null || !supportsVultureDrops(ctx.stratName)) return false;
        if (ctx.existingDropships >= 1) return false;
        if (ctx.underDefense || ctx.enemyIsRushing) return false;
        if (ctx.completedCCs < 2) return false;
        if (ctx.enemyHasDarkTemplar && ctx.vesselCount == 0) return false;
        if (ctx.vultureSpeedOrMinesReady) {
            return ctx.availableVultures >= 3;
        }
        return ctx.availableVultures >= 4;
    }

    /**
     * Scores a candidate enemy base landing zone for a Vulture drop.
     * Strongly favors worker-rich bases with low anti-air and static defense coverage along the drop edge.
     */
    public static double scoreDropBase(
            int estimatedWorkers,
            double landingAirThreat,
            double landingStaticGroundThreat,
            double pathAirThreat,
            double distancePx) {
        return scoreDropBase(estimatedWorkers, true, landingAirThreat, landingStaticGroundThreat, pathAirThreat, distancePx);
    }

    /**
     * Scores a candidate enemy base landing zone for a Vulture drop, rejecting unconfirmed/empty bases.
     */
    public static double scoreDropBase(
            int estimatedWorkers,
            boolean confirmedOccupied,
            double landingAirThreat,
            double landingStaticGroundThreat,
            double pathAirThreat,
            double distancePx) {
        if (!confirmedOccupied && estimatedWorkers <= 0) {
            return -1e9;
        }
        double value = Math.max(3, estimatedWorkers) * 30.0;
        double score = value
                - landingAirThreat * 18.0
                - landingStaticGroundThreat * 14.0
                - pathAirThreat * PATH_THREAT_WEIGHT
                - distancePx * 0.015;
        if (landingAirThreat >= 22.0 || landingStaticGroundThreat >= 24.0) {
            score -= 250.0; // reject heavily turreted/cannoned drop zones
        }
        return score;
    }

    /**
     * Picks the best landing. The given scores leave out the threat on the way, which only lowers them.
     * Once the path searches of the frame are spent, the best landing found so far wins.
     */
    public static Position chooseLanding(List<MutablePair<Position, Double>> landings,
                                         Function<Position, ThreatMap.SafePathResult> findPath) {
        List<MutablePair<Position, Double>> bestFirst = new ArrayList<>(landings);
        bestFirst.sort(Comparator.comparingDouble(l -> -l.second));
        Position best = null;
        double bestScore = MIN_LANDING_SCORE;
        for (MutablePair<Position, Double> landing : bestFirst) {
            if (landing.second <= bestScore) break;
            ThreatMap.SafePathResult path = findPath.apply(landing.first);
            if (path == null) return best != null ? best : landing.first;
            double score = landing.second - path.totalThreat * PATH_THREAT_WEIGHT;
            if (path.reachable && score > bestScore) {
                best = landing.first;
                bestScore = score;
            }
        }
        return best;
    }

    /**
     * Returns true if the Dropship should abort the drop mid-flight and retreat safely
     * instead of donating the transport and loaded Vultures to heavy anti-air fire.
     */
    public static boolean shouldAbortDrop(int dropshipHp, double currentTileAirThreat, boolean hasLoadedCargo) {
        if (!hasLoadedCargo) return false;
        if (dropshipHp <= ABORT_LOW_HP_THRESHOLD) return true;
        return currentTileAirThreat >= 22.0 && dropshipHp < 110;
    }

    /** True when one of the raid points this drop already gave up on belongs to that base. */
    public static boolean isTriedBase(Position baseCenter, List<Position> baseCenters, List<Position> triedRaidPoints) {
        return triedRaidPoints.stream().anyMatch(p -> p.getApproxDistance(baseCenter) <= BASE_RAID_POINT_RADIUS_PX
                && baseCenters.stream().noneMatch(c -> p.getApproxDistance(c) < p.getApproxDistance(baseCenter)));
    }

    /**
     * True when, at the damage rate of the last {@link #DAMAGE_WINDOW_FRAMES}, the Dropship would die
     * before it could land and let every unit out one by one.
     */
    public static boolean shouldEmergencyUnload(int hp, int recentDamage, int loadedUnits) {
        if (loadedUnits <= 0 || recentDamage <= 0) return false;
        int framesToUnload = LANDING_FRAMES + UNLOAD_FRAMES_PER_UNIT * loadedUnits;
        return hp * DAMAGE_WINDOW_FRAMES <= recentDamage * framesToUnload;
    }

    /**
     * Returns true when enough Vultures are loaded to launch the drop without waiting forever.
     */
    public static boolean shouldLaunchDrop(int loadedVultures, int remainingWantedVultures, int pickupElapsedFrames) {
        if (loadedVultures >= 4) return true;
        if (loadedVultures >= 3 && remainingWantedVultures == 0) return true;
        if (loadedVultures >= 3 && pickupElapsedFrames >= 24 * 6) return true;
        return loadedVultures >= 2 && (remainingWantedVultures == 0 || pickupElapsedFrames >= PICKUP_PARTIAL_LAUNCH_FRAMES);
    }

    /** Workers that the drop can kill before the defenders arrive, so a far base can beat a rich one. */
    public static int killableWorkers(int knownWorkers, boolean visible, int framesUntilHelp) {
        int workers = visible ? knownWorkers : Math.max(EXPECTED_WORKERS, knownWorkers);
        return Math.min(workers, framesUntilHelp / FRAMES_PER_WORKER_KILL);
    }

    /** Two thirds of the workers die before the Vultures lose half of their HP, so they only flee after that. */
    public static boolean shouldPickUpCrew(boolean losesFight, int crewHp, int landedHp, int workersNear, int framesSinceLanding) {
        return losesFight && crewHp * 2 <= landedHp || framesSinceLanding >= VultureAgent.DROP_RAID_FRAMES
                || workersNear == 0 && framesSinceLanding >= LOOK_AROUND_FRAMES;
    }

    /**
     * Computes a perimeter-hugging waypoint route around the map border (either clockwise or
     * counter-clockwise) so Dropships avoid flying straight across defended map interiors.
     */
    public static List<int[]> computePerimeterRoute(
            int startX,
            int startY,
            int goalX,
            int goalY,
            int mapWidthPx,
            int mapHeightPx,
            boolean clockwise) {
        if (Math.hypot(goalX - startX, goalY - startY) <= DIRECT_FLIGHT_MAX_DIST_PX) {
            return Collections.singletonList(new int[]{goalX, goalY});
        }
        int margin = Math.min(EDGE_MARGIN_PX, Math.min(mapWidthPx, mapHeightPx) / 4);
        int startEdge = nearestEdge(startX, startY, mapWidthPx, mapHeightPx);
        int goalEdge = nearestEdge(goalX, goalY, mapWidthPx, mapHeightPx);
        int[] entryEdge = projectToEdge(startX, startY, startEdge, margin, mapWidthPx, mapHeightPx);
        int[] exitEdge = projectToEdge(goalX, goalY, goalEdge, margin, mapWidthPx, mapHeightPx);
        int[][] corners = new int[][]{
                {mapWidthPx - margin, margin},
                {mapWidthPx - margin, mapHeightPx - margin},
                {margin, mapHeightPx - margin},
                {margin, margin}
        };

        List<int[]> raw = new ArrayList<>();
        if (Math.hypot(entryEdge[0] - startX, entryEdge[1] - startY) > 200.0) {
            raw.add(entryEdge);
        }
        int cur = startEdge;
        while (cur != goalEdge) {
            if (clockwise) {
                raw.add(corners[cur]);
                cur = (cur + 1) % 4;
            } else {
                int prev = (cur + 3) % 4;
                raw.add(corners[prev]);
                cur = prev;
            }
        }
        raw.add(exitEdge);
        raw.add(new int[]{goalX, goalY});

        List<int[]> dedup = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            int[] wp = raw.get(i);
            boolean isGoal = (i == raw.size() - 1);
            if (isGoal || dedup.isEmpty()) {
                dedup.add(wp);
            } else {
                int[] prev = dedup.get(dedup.size() - 1);
                if (Math.hypot(wp[0] - prev[0], wp[1] - prev[1]) > 200.0) {
                    dedup.add(wp);
                }
            }
        }
        return dedup;
    }

    /**
     * Sums Euclidean segment lengths from (startX, startY) through all waypoints.
     */
    public static double computeRouteLength(int startX, int startY, List<int[]> waypoints) {
        if (waypoints == null || waypoints.isEmpty()) return 0.0;
        double total = 0.0;
        int prevX = startX;
        int prevY = startY;
        for (int[] wp : waypoints) {
            if (wp == null || wp.length < 2) continue;
            total += Math.hypot(wp[0] - prevX, wp[1] - prevY);
            prevX = wp[0];
            prevY = wp[1];
        }
        return total;
    }

    /**
     * Lower-is-better perimeter route score balancing cumulative air threat and flight distance.
     */
    public static double scorePerimeterRoute(double totalAirThreat, double totalDistancePx) {
        return totalAirThreat * 120.0 + totalDistancePx;
    }

    /**
     * Chooses between clockwise and counter-clockwise perimeter routes by minimizing scorePerimeterRoute.
     */
    public static List<int[]> chooseSaferPerimeterRoute(
            int startX,
            int startY,
            List<int[]> cwRoute,
            double cwThreat,
            List<int[]> ccwRoute,
            double ccwThreat) {
        boolean cwEmpty = cwRoute == null || cwRoute.isEmpty();
        boolean ccwEmpty = ccwRoute == null || ccwRoute.isEmpty();
        if (cwEmpty && ccwEmpty) return Collections.emptyList();
        if (cwEmpty) return ccwRoute;
        if (ccwEmpty) return cwRoute;
        double cwScore = scorePerimeterRoute(cwThreat, computeRouteLength(startX, startY, cwRoute));
        double ccwScore = scorePerimeterRoute(ccwThreat, computeRouteLength(startX, startY, ccwRoute));
        return cwScore <= ccwScore ? cwRoute : ccwRoute;
    }

    private static int nearestEdge(int x, int y, int mapWidthPx, int mapHeightPx) {
        int[] dists = new int[]{y, mapWidthPx - x, mapHeightPx - y, x};
        int bestEdge = 0;
        for (int e = 1; e < 4; e++) {
            if (dists[e] < dists[bestEdge]) {
                bestEdge = e;
            }
        }
        return bestEdge;
    }

    private static int[] projectToEdge(int x, int y, int edge, int margin, int mapWidthPx, int mapHeightPx) {
        int maxX = Math.max(margin, mapWidthPx - margin);
        int maxY = Math.max(margin, mapHeightPx - margin);
        switch (edge) {
            case 0:
                return new int[]{clampInt(x, margin, maxX), margin};
            case 1:
                return new int[]{maxX, clampInt(y, margin, maxY)};
            case 2:
                return new int[]{clampInt(x, margin, maxX), maxY};
            default:
                return new int[]{margin, clampInt(y, margin, maxY)};
        }
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
