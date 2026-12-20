package ecgberht.Agents;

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
                - pathAirThreat * 3.5
                - distancePx * 0.015;
        if (landingAirThreat >= 22.0 || landingStaticGroundThreat >= 24.0) {
            score -= 250.0; // reject heavily turreted/cannoned drop zones
        }
        return score;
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

    /**
     * Returns true when enough Vultures are loaded to launch the drop without waiting forever.
     */
    public static boolean shouldLaunchDrop(int loadedVultures, int remainingWantedVultures, int pickupElapsedFrames) {
        if (loadedVultures >= 4) return true;
        if (loadedVultures >= 3 && remainingWantedVultures == 0) return true;
        if (loadedVultures >= 3 && pickupElapsedFrames >= 24 * 6) return true;
        return loadedVultures >= 2 && (remainingWantedVultures == 0 || pickupElapsedFrames >= PICKUP_PARTIAL_LAUNCH_FRAMES);
    }
}
