package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Armory;
import org.openbw.bwapi4j.unit.Building;

public class ChooseArmory extends BrainAction {

    private final boolean urgentOnly;

    public ChooseArmory(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseArmory(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * Against confirmed air threats (Mutalisks, Carriers, Scouts, Wraiths, Stargate), Armory is essential
     * to unlock Goliaths and Charon Boosters rather than optional late-game tech.
     */
    public static boolean needsUrgentAirArmory(boolean enemyHasAirThreat, int factoryCount, int existingArmories) {
        return needsUrgentAirArmory(enemyHasAirThreat, factoryCount, existingArmories, false);
    }

    /**
     * In BioMech (which already has Marines + Turrets for early anti-air), do not let urgent
     * Armory steal gas before Siege Mode or the first Siege Tank is underway against Lurkers,
     * unless heavy air (3+ Mutalisks) forces immediate Goliath transition.
     */
    public static boolean needsUrgentAirArmory(
            boolean enemyHasAirThreat,
            int factoryCount,
            int existingArmories,
            boolean bioMechNeedsSiegeOrTankFirst) {
        if (bioMechNeedsSiegeOrTankFirst) return false;
        return enemyHasAirThreat && factoryCount >= 1 && existingArmories == 0;
    }

    public static boolean needsUrgentAirArmory(
            boolean enemyHasAirThreat,
            int factoryCount,
            int existingArmories,
            boolean isBioMech,
            boolean hasSiegeOrTank,
            int enemyMutalisks) {
        boolean bioMechNeedsSiegeOrTankFirst = isBioMech && !hasSiegeOrTank && enemyMutalisks < 3;
        return needsUrgentAirArmory(enemyHasAirThreat, factoryCount, existingArmories, bioMechNeedsSiegeOrTankFirst);
    }

    /**
     * Pure helper: in dedicated Mech strategies (FullMech/MechGreedyFE), start Armory as soon as
     * Siege Mode is researching or researched once we reach facForArmory Factories, instead of
     * waiting for Siege Mode to finish and delaying +1 Vehicle Weapons / Goliaths past 09:00.
     */
    public static boolean canStartStandardArmory(
            String stratName,
            int factoryCount,
            int facForArmory,
            boolean siegeResearched,
            boolean siegeResearching,
            boolean delayNonEssentialTech) {
        boolean pureMech = "FullMech".equals(stratName) || "MechGreedyFE".equals(stratName)
                || "SiegeExpand".equals(stratName) || "TwoFacVultureTank".equals(stratName)
                || "OneFacFE".equals(stratName) || "OneOneOne".equals(stratName);
        return canStartStandardArmory(
                stratName, factoryCount, facForArmory, siegeResearched, siegeResearching, delayNonEssentialTech, pureMech);
    }

    public static boolean canStartStandardArmory(
            String stratName,
            int factoryCount,
            int facForArmory,
            boolean siegeResearched,
            boolean siegeResearching,
            boolean delayNonEssentialTech,
            boolean isMechStrategy) {
        if (factoryCount <= 0 || factoryCount < facForArmory) return false;
        if (delayNonEssentialTech) return false;
        boolean pureMech = isMechStrategy || "FullMech".equals(stratName) || "MechGreedyFE".equals(stratName);
        if (pureMech) {
            return siegeResearched || siegeResearching;
        }
        return siegeResearched;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean enemyAir = IntelligenceAgency.enemyHasType(
                    UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire, UnitType.Zerg_Mutalisk, UnitType.Zerg_Guardian,
                    UnitType.Protoss_Stargate, UnitType.Protoss_Carrier, UnitType.Protoss_Scout, UnitType.Protoss_Shuttle,
                    UnitType.Terran_Starport, UnitType.Terran_Wraith, UnitType.Terran_Battlecruiser);
            int existingArmories = Util.countBuildingAll(UnitType.Terran_Armory);
            boolean isBioMech = gameState.getStrat().name.contains("BioMech");
            boolean hasSiegeOrTank = gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode)
                    || gameState.getPlayer().isResearching(TechType.Tank_Siege_Mode)
                    || Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode) > 0;
            int enemyMutalisks = 0;
            for (UnitInfo u : gameState.unitStorage.getEnemyUnits().values()) {
                if (u != null && u.unitType == UnitType.Zerg_Mutalisk) enemyMutalisks++;
            }
            boolean urgentAir = needsUrgentAirArmory(
                    enemyAir, gameState.tech.Fs.size(), existingArmories, isBioMech, hasSiegeOrTank, enemyMutalisks);

            if (urgentOnly && !urgentAir) {
                return BrainStatus.FAILURE;
            }
            if (!urgentAir) {
                boolean siegeResearched = gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode);
                boolean siegeResearching = gameState.getPlayer().isResearching(TechType.Tank_Siege_Mode);
                boolean delayNonEssential = gameState.macro.shouldDelayNonEssentialTech(gameState.macro.buildContext(gameState));
                if (!canStartStandardArmory(
                        gameState.getStrat().name,
                        gameState.tech.Fs.size(),
                        gameState.getStrat().facForArmory,
                        siegeResearched,
                        siegeResearching,
                        delayNonEssential,
                        gameState.getStrat().isMechStrategy())) {
                    return BrainStatus.FAILURE;
                }
            }
            int targetArmories = urgentAir ? Math.max(1, gameState.getStrat().numArmories) : gameState.getStrat().numArmories;
            if (Util.countUnitTypeSelf(UnitType.Terran_Armory) < targetArmories) {
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Armory) return BrainStatus.FAILURE;
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof Armory) return BrainStatus.FAILURE;
                }
                gameState.chosenToBuild = UnitType.Terran_Armory;
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
