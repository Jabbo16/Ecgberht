package ecgberht.BehaviourTrees.Upgrade;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.MachineShop;
import org.openbw.bwapi4j.unit.ResearchingFacility;

public class ChooseSiegeMode extends BrainAction {

    public ChooseSiegeMode(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * In TvP against pure-Zealot pressure (2+ Gateways with no Assimilator/Cyber) or active
     * early pressure, prioritize Spider Mines on the first Machine Shop before Tank Siege Mode.
     */
    public static boolean shouldPreferMinesOverSiegeVsProtoss(
            Race enemyRace,
            boolean stratWantsMines,
            boolean minesResearched,
            boolean minesResearching,
            int machineShopCount,
            int tankCount,
            int enemyGateways,
            boolean enemyHasGasOrCyber,
            boolean underPressure) {
        if (enemyRace != Race.Protoss
                || !stratWantsMines
                || minesResearched
                || minesResearching
                || machineShopCount >= 2
                || tankCount > 0) {
            return false;
        }
        return (enemyGateways >= 2 && !enemyHasGasOrCyber) || underPressure;
    }

    public static boolean shouldPreferMinesOverSiegeVsProtoss(GameState gs) {
        if (gs == null || gs.getStrat() == null || gs.getPlayer() == null) return false;
        int machineShops = 0;
        for (ResearchingFacility u : gs.tech.UBs) {
            if (u instanceof MachineShop && u.exists() && u.isCompleted()) machineShops++;
        }
        int tanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
        int enemyGateways = 0;
        boolean enemyHasGasOrCyber = false;
        for (UnitInfo u : gs.unitStorage.getEnemyUnits().values()) {
            if (u == null) continue;
            if (u.unitType == UnitType.Protoss_Gateway) {
                enemyGateways++;
            } else if (u.unitType == UnitType.Protoss_Assimilator
                    || u.unitType == UnitType.Protoss_Cybernetics_Core) {
                enemyHasGasOrCyber = true;
            }
        }
        boolean underPressure = gs.macro.buildContext(gs).underAttack
                || IntelligenceAgency.enemyIsRushing();
        return shouldPreferMinesOverSiegeVsProtoss(
                gs.enemyRace,
                gs.getStrat().techToResearch.contains(TechType.Spider_Mines),
                gs.getPlayer().hasResearched(TechType.Spider_Mines),
                gs.getPlayer().isResearching(TechType.Spider_Mines),
                machineShops,
                tanks,
                enemyGateways,
                enemyHasGasOrCyber,
                underPressure);
    }

    /**
     * Prevents spending 150m/150g on Tank Siege Mode with 0 Tanks and < 2 Factory units while
     * actively under attack or being rushed (e.g. 1-base FullMech dying to 2-Rax Bio with 0 units).
     */
    public static boolean shouldDelaySiegeModeForFirstUnits(
            boolean underAttackOrRush,
            int tankCount,
            int factoryUnitCount,
            int availMinerals,
            int availGas) {
        if (!underAttackOrRush) return false;
        if (tankCount > 0 || factoryUnitCount >= 2) return false;
        return availMinerals < 300 || availGas < 250;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.isEmpty()) return BrainStatus.FAILURE;
            if (shouldPreferMinesOverSiegeVsProtoss(gameState)) {
                return BrainStatus.FAILURE;
            }
            boolean underPressure = gameState.macro.buildContext(gameState).underAttack
                    || IntelligenceAgency.enemyIsRushing();
            int tanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
            int factoryUnits = tanks
                    + Util.countUnitTypeSelf(UnitType.Terran_Vulture)
                    + Util.countUnitTypeSelf(UnitType.Terran_Goliath);
            if (shouldDelaySiegeModeForFirstUnits(
                    underPressure,
                    tanks,
                    factoryUnits,
                    gameState.macro.getAvailableMinerals(gameState),
                    gameState.macro.getAvailableGas(gameState))) {
                return BrainStatus.FAILURE;
            }
            for (ResearchingFacility u : gameState.tech.UBs) {
                if (!(u instanceof MachineShop)) continue;
                if (!gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode) && u.canResearch(TechType.Tank_Siege_Mode) && !u.isResearching() && !u.isUpgrading()) {
                    gameState.tech.chosenUnitUpgrader = u;
                    gameState.chosenResearch = TechType.Tank_Siege_Mode;
                    return BrainStatus.SUCCESS;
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






