package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Starport;

public class ChooseWraith extends BrainAction {

    public ChooseWraith(String name, GameState gh) {
        super(name, gh);
    }

    public static int computeEnemyHeavyAA(
            int enemyGoliaths,
            int enemyValkyries,
            int enemyCorsairs,
            int enemyScourge,
            int enemyMutalisks,
            int enemyWraiths) {
        return Math.max(0, enemyGoliaths)
                + Math.max(0, enemyValkyries)
                + Math.max(0, enemyCorsairs)
                + Math.max(0, enemyScourge)
                + (enemyMutalisks >= 6 ? 4 : 0)
                + (enemyWraiths >= 6 ? 4 : 0);
    }

    /**
     * Avoid bleeding resources into Wraiths when the opponent already has mass anti-air + detection
     * (e.g. Observers + Dragoons, Goliaths, Corsairs, Valkyries), unless on an island map or PlasmaWraithHell.
     */
    public static int computeEffectiveMaxWraiths(
            int baseMaxWraiths,
            String stratName,
            boolean isIslandMap,
            boolean enemyHasObserver,
            int enemyDragoons,
            int enemyHeavyAA) {
        if (isIslandMap || "PlasmaWraithHell".equals(stratName)) return baseMaxWraiths;
        if (enemyHasObserver && enemyDragoons >= 6) return Math.min(baseMaxWraiths, 2);
        if (enemyHeavyAA >= 4) return Math.min(baseMaxWraiths, 2);
        return baseMaxWraiths;
    }

    /**
     * Yield Starport and gas to the first Science Vessel when facing Lurkers, Hive/Defilers,
     * Dark Templars, or Arbiters instead of draining 100g+ per Wraith.
     */
    public static boolean shouldYieldStarportForUrgentVessel(
            String stratName,
            boolean isIslandMap,
            boolean urgentVesselThreat,
            int aliveVessels,
            boolean hasScienceFacilityOrPlanned) {
        if (isIslandMap || !urgentVesselThreat || aliveVessels > 0 || !hasScienceFacilityOrPlanned) return false;
        if ("PlasmaWraithHell".equals(stratName) || "TwoPortWraith".equals(stratName) || "2PortWraith".equals(stratName)) {
            return false;
        }
        return true;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (!gameState.tech.Ps.isEmpty()
                    && gameState.macro.canAffordUnit(gameState, UnitType.Terran_Wraith)
                    && !gameState.macro.shouldSaveGasForCriticalTech(gameState)) {
                boolean isIsland = !gameState.islandBases.isEmpty();
                String stratName = gameState.getStrat() != null ? gameState.getStrat().name : "";
                boolean urgentVesselThreat = IntelligenceAgency.enemyHasType(
                        UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives,
                        UnitType.Protoss_Arbiter, UnitType.Protoss_Arbiter_Tribunal,
                        UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg,
                        UnitType.Zerg_Hive, UnitType.Zerg_Defiler_Mound, UnitType.Zerg_Defiler);
                boolean hasScienceFacilityOrPlanned = Util.countBuildingAll(UnitType.Terran_Science_Facility) > 0
                        || (gameState.getStrat() != null && gameState.getStrat().buildUnits.contains(UnitType.Terran_Science_Facility));
                if (shouldYieldStarportForUrgentVessel(
                        stratName,
                        isIsland,
                        urgentVesselThreat,
                        Util.countUnitTypeSelf(UnitType.Terran_Science_Vessel),
                        hasScienceFacilityOrPlanned)) {
                    return BrainStatus.FAILURE;
                }
                boolean enemyHasObserver = IntelligenceAgency.enemyHasType(UnitType.Protoss_Observer);
                int enemyDragoons = IntelligenceAgency.getNumberEnemyType(UnitType.Protoss_Dragoon);
                int enemyHeavyAA = computeEnemyHeavyAA(
                        IntelligenceAgency.getNumberEnemyType(UnitType.Terran_Goliath),
                        IntelligenceAgency.getNumberEnemyType(UnitType.Terran_Valkyrie),
                        IntelligenceAgency.getNumberEnemyType(UnitType.Protoss_Corsair),
                        IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Scourge),
                        IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Mutalisk),
                        IntelligenceAgency.getNumberEnemyType(UnitType.Terran_Wraith));
                int effectiveMax = computeEffectiveMaxWraiths(
                        gameState.maxWraiths,
                        stratName,
                        isIsland,
                        enemyHasObserver,
                        enemyDragoons,
                        enemyHeavyAA);
                if (Util.countUnitTypeSelf(UnitType.Terran_Wraith) < effectiveMax) {
                    for (Starport b : gameState.tech.Ps) {
                        if (gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Wraith)) {
                            gameState.chosenUnit = UnitType.Terran_Wraith;
                            gameState.chosenTrainingFacility = b;
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
