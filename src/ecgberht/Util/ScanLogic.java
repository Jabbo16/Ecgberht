package ecgberht.Util;

import bwapi.Position;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Pure, unit-testable Comsat Scanner Sweep decision engine.
 * Prevents wasting scans when allied units cannot kill the cloaked enemy,
 * deduplicates overlapping sweeps, prioritizes high-threat cloaked units and
 * high-ground static defenses for sieged tanks, and reserves energy against cloaked tech.
 */
public class ScanLogic {

    public static final int SCAN_DURATION_FRAMES = 210;    // ~8.75s effective overlap window
    private static final int SCAN_START_FRAMES = 48;
    public static final int SCAN_OVERLAP_RADIUS_PX = 260;  // Scanner Sweep sight/detect radius ~320px
    public static final int MIN_FIELD_FIREPOWER = 4;       // e.g. 4 Marines, 2 Vultures/Goliaths, or 1 Tank + escort
    public static final int MIN_BASE_DEFENSE_FIREPOWER = 2;

    private static final List<ActiveScan> activeScans = new ArrayList<>();

    public static class ActiveScan {
        public final Position pos;
        public final int expireFrame;

        public ActiveScan(Position pos, int expireFrame) {
            this.pos = pos;
            this.expireFrame = expireFrame;
        }
    }

    public static class CloakedScanContext {
        public UnitType targetType = UnitType.None;
        public boolean inOurBase = false;
        public int readyAlliedFirepower = 0;
        public int nearbyCloakedCount = 1;
        public boolean hasNearbyAlliedVessel = false;
        public boolean coveredByActiveScan = false;
        public int totalAvailableScans = 1;
    }

    public static void resetStaticState() {
        activeScans.clear();
    }

    public static void recordScan(Position pos, int frameCount) {
        if (pos == null) return;
        pruneExpired(frameCount);
        activeScans.add(new ActiveScan(pos, frameCount + SCAN_DURATION_FRAMES));
    }

    public static boolean hasActiveScanNear(Position pos, int frameCount) {
        if (pos == null) return false;
        pruneExpired(frameCount);
        for (ActiveScan scan : activeScans) {
            if (scan.pos.getApproxDistance(pos) <= SCAN_OVERLAP_RADIUS_PX) {
                return true;
            }
        }
        return false;
    }

    /** A scan needs some frames to start, and until then a hidden enemy can still be there. */
    public static boolean hasRevealed(Position pos, int frameCount) {
        return activeScans.stream().anyMatch(s -> s.pos.getApproxDistance(pos) <= SCAN_OVERLAP_RADIUS_PX
                && frameCount < s.expireFrame
                && frameCount >= s.expireFrame - SCAN_DURATION_FRAMES + SCAN_START_FRAMES);
    }

    /** Burrowed units do not move, and UnitInfo drops their position once a detector shows that they left. */
    public static boolean isStillThere(boolean burrowed, boolean lastPositionValid, int framesSinceVisible) {
        return burrowed && lastPositionValid || framesSinceVisible <= 24 * 6;
    }

    private static void pruneExpired(int frameCount) {
        Iterator<ActiveScan> it = activeScans.iterator();
        while (it.hasNext()) {
            if (it.next().expireFrame <= frameCount) {
                it.remove();
            }
        }
    }

    /**
     * Returns true only if scanning this cloaked/burrowed enemy is worthwhile and our army
     * actually has the firepower in range to punish/kill it during the scan duration.
     */
    public static boolean shouldScanCloakedTarget(CloakedScanContext ctx) {
        if (ctx == null || ctx.targetType == null || ctx.targetType == UnitType.None) return false;
        if (ctx.coveredByActiveScan || ctx.hasNearbyAlliedVessel) return false;

        boolean highThreatCloaked = isHighThreatCloakedType(ctx.targetType);
        if (!highThreatCloaked) {
            // Do not waste scans on harmless burrowed Zerglings/Drones or isolated Observers unless energy is abundant
            if (ctx.targetType == UnitType.Protoss_Observer) {
                return ctx.totalAvailableScans >= 2 && ctx.readyAlliedFirepower >= MIN_FIELD_FIREPOWER;
            }
            return ctx.totalAvailableScans >= 3 && ctx.readyAlliedFirepower >= MIN_FIELD_FIREPOWER;
        }

        int minFirepower = ctx.inOurBase ? MIN_BASE_DEFENSE_FIREPOWER : MIN_FIELD_FIREPOWER;
        return ctx.readyAlliedFirepower >= minFirepower;
    }

    /**
     * Priority score for selecting the best cloaked target to scan when multiple exist.
     */
    public static int scoreCloakedScanCandidate(CloakedScanContext ctx) {
        if (!shouldScanCloakedTarget(ctx)) return Integer.MIN_VALUE;
        int score = 0;
        if (ctx.targetType == UnitType.Protoss_Dark_Templar) score += 100;
        else if (ctx.targetType == UnitType.Zerg_Lurker) score += 95;
        else if (ctx.targetType == UnitType.Protoss_Arbiter) score += 85;
        else if (ctx.targetType == UnitType.Terran_Ghost) score += 80;
        else if (ctx.targetType == UnitType.Terran_Wraith) score += 70;
        else if (ctx.targetType == UnitType.Protoss_Observer) score += 35;
        else score += 20;

        if (ctx.inOurBase) score += 50;
        score += Math.min(4, Math.max(0, ctx.nearbyCloakedCount - 1)) * 25;
        score += Math.min(10, ctx.readyAlliedFirepower) * 4;
        return score;
    }

    /**
     * Determines whether we should spend a scan to see enemy static defenses or
     * sieged tanks when our own Siege Tanks are sieged and ready to fire.
     */
    public static boolean shouldScanForTanks(
            int siegedTanksInRange,
            boolean coveredByActiveScan,
            int maxComsatEnergy,
            boolean enemyHasCloakedTech) {
        if (coveredByActiveScan) return false;
        if (siegedTanksInRange == 0) return false;
        int requiredEnergy = enemyHasCloakedTech ? 100 : 50;
        if (siegedTanksInRange == 1) requiredEnergy += 50; // it kills one Tank per scan, so another scan has to be left
        return maxComsatEnergy >= requiredEnergy;
    }

    /**
     * Determines whether surplus Comsat energy may be spent on a scouting scan without
     * starving detection reserves against cloaked/burrowed enemy tech.
     */
    public static boolean shouldScoutScan(int maxComsatEnergy, int totalAvailableScans, boolean enemyHasCloakedTech) {
        if (enemyHasCloakedTech) {
            return maxComsatEnergy >= 195 && totalAvailableScans >= 3;
        }
        return maxComsatEnergy >= 180;
    }

    public static int getAllyFirepowerWeight(UnitType type) {
        if (type == null || type == UnitType.None) return 0;
        if (type == UnitType.Terran_Bunker) return 4;
        if (type == UnitType.Terran_Siege_Tank_Siege_Mode || type == UnitType.Terran_Siege_Tank_Tank_Mode) return 3;
        if (type == UnitType.Terran_Goliath || type == UnitType.Terran_Vulture || type == UnitType.Terran_Wraith
                || type == UnitType.Terran_Valkyrie) return 2;
        if (type == UnitType.Terran_Marine || type == UnitType.Terran_Firebat) return 1;
        return 0;
    }

    public static boolean isHighThreatCloakedType(UnitType type) {
        return type == UnitType.Protoss_Dark_Templar
                || type == UnitType.Zerg_Lurker
                || type == UnitType.Protoss_Arbiter
                || type == UnitType.Terran_Wraith
                || type == UnitType.Terran_Ghost;
    }
}
