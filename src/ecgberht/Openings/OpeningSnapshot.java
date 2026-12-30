package ecgberht.Openings;

import bwapi.UnitType;

import java.util.HashMap;
import java.util.Map;

/**
 * Pure value object capturing the game-state snapshot needed to evaluate an {@link OpeningPlan}
 * without depending on live BWAPI {@code Game} or {@code Player} objects.
 */
public class OpeningSnapshot {

    public int frameCount;
    /**
     * BWAPI doubled supply used (1 SCV = 2, 1 Marine = 2).
     */
    public int supplyUsed;
    public int availMinerals;
    public int availGas;
    public int marineCount;
    /**
     * Total counts of each building type (completed + in-progress + queued, e.g. from Util.countBuildingAll).
     */
    public Map<UnitType, Integer> totalCounts = new HashMap<>();
    public int completedCCs;
    public int completedBarracks;
    public boolean canTrainMarine;
    public int completedFactories;
    public int completedStarports;
    public int freeGeysers;
    public boolean underRealAttack;
    public boolean loneInvader;
    public boolean enemyIsRushing;
    public boolean wallStopsRush;
    public boolean naturalThreatened;
    public boolean ccCancelCooldown;
    /** The Protoss expanded first, so its attack comes later and the opening needs no Bunker. */
    public boolean fastNexus;
    public boolean hasAvailableExpansion;

    public int countTotal(UnitType type) {
        if (totalCounts == null || type == null) {
            return 0;
        }
        return totalCounts.getOrDefault(type, 0);
    }
}
