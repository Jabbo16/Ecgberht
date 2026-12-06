package ecgberht.Util;

/**
 * Pure, unit-testable rules for detecting and safely handling small custom test environments
 * (e.g., Chaoslauncher micro arenas, 0-1 base custom maps, flat 1-area maps, or future OpenBW harnesses)
 * without altering standard ladder/SSCAIT match behavior.
 */
public class ScenarioDetector {

    public static final int SMALL_MAP_MAX_TILES = 64;

    /**
     * A BWEM base is only an island if the map actually has multiple areas AND the base's area
     * has no accessible neighbors AND it is not in the same area as our start location.
     * Prevents flat 1-area custom maps (0 chokes) from misclassifying every base as an island.
     */
    public static boolean isIslandArea(int totalAreasCount, int accessibleNeighborsCount, boolean sameAreaAsStart) {
        if (sameAreaAsStart) return false;
        if (totalAreasCount <= 1) return false;
        return accessibleNeighborsCount == 0;
    }

    /**
     * Detects whether the current match is a small custom test scenario (micro arena / sandbox)
     * rather than a standard melee game.
     */
    public static boolean isCustomTestScenario(
            boolean configForceTestMode,
            int groundBasesCount,
            int mapWidthTiles,
            int mapHeightTiles,
            boolean hasAnyCommandCenter,
            boolean hasAnyWorker,
            boolean hasPreSpawnedCombatUnits) {
        if (configForceTestMode) return true;
        if (groundBasesCount < 2) return true;
        if (mapWidthTiles <= SMALL_MAP_MAX_TILES && mapHeightTiles <= SMALL_MAP_MAX_TILES) return true;
        return hasPreSpawnedCombatUnits && !hasAnyCommandCenter && !hasAnyWorker;
    }

    /**
     * In a pure combat/micro test scenario (no economy/CCs, or small test scenario with visible enemies),
     * forces squads to engage instead of waiting forever for full melee armyForAttack thresholds.
     */
    public static boolean shouldAutoAttackInScenario(
            boolean testScenarioMode,
            boolean hasCCsOrWorkers,
            int armySize,
            boolean hasAnyKnownEnemy) {
        if (armySize <= 0 || !hasAnyKnownEnemy) return false;
        if (!hasCCsOrWorkers) return true;
        return testScenarioMode && armySize >= 1;
    }

    /**
     * Returns true when repairing at home is impossible because we own zero SCVs.
     * Prevents damaged Vultures/Wraiths/FloatingBarracks from flying to (0,0) in micro arenas.
     */
    public static boolean shouldDisableRepairRetreat(int ownScvCount) {
        return ownScvCount <= 0;
    }

    /**
     * Returns true when base-scouting agents should not be stolen from combat squads
     * (e.g., micro arenas with 0 scouting bases).
     */
    public static boolean shouldSkipBaseScouting(
            boolean testScenarioMode,
            int scoutingBasesCount,
            int scoutStartLocationsCount) {
        if (scoutingBasesCount <= 0 && scoutStartLocationsCount <= 0) return true;
        return testScenarioMode && scoutingBasesCount <= 1;
    }
}
