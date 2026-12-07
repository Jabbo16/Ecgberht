package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.CommandCenter;

import java.util.Map;

public class ChooseSCV extends BrainAction {

    public ChooseSCV(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Yields one CC's SCV slot for ~2-3s when our Academy is done, we have 0 ComSats,
     * and gas is nearly at 50 (25..49) with active gas income — preventing the CC from locking
     * into another 12.5s SCV cycle right before ComSat becomes affordable.
     */
    public static boolean shouldYieldCCForFirstComsat(
            boolean wantsComsat,
            boolean hasCompletedAcademy,
            boolean ccHasNoAddon,
            boolean hasAnyComsat,
            int scvCount,
            int availMinerals,
            int availGas,
            boolean hasGasIncome) {
        if (!wantsComsat || !hasCompletedAcademy || !ccHasNoAddon || hasAnyComsat) return false;
        if (scvCount < 16 || availMinerals < 50 || !hasGasIncome) return false;
        return availGas >= 25 && availGas < 50;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (!gameState.macro.canAffordUnit(gameState, UnitType.Terran_SCV)) {
                return BrainStatus.FAILURE;
            }
            String strat = gameState.getStrat().name;
            if (strat.equals("ProxyBBS") || strat.equals("ProxyEightRax")) {
                boolean notTraining = false;
                for (Barracks b : gameState.tech.MBs) {
                    if (!b.isTraining()) {
                        notTraining = true;
                        break;
                    }
                }
                if (notTraining) return BrainStatus.FAILURE;
            }
            // Under active early attack with low army, prioritize combat units over SCVs when minerals are tight
            if (gameState.mil.defense && gameState.getArmySize() < 8
                    && Util.countUnitTypeSelf(UnitType.Terran_SCV) >= 12
                    && gameState.macro.getAvailableMinerals(gameState) < 100
                    && (gameState.macro.countIdleBarracks(gameState) > 0 || gameState.macro.countIdleFactories(gameState) > 0)) {
                return BrainStatus.FAILURE;
            }
            if (gameState.enemyRace == Race.Zerg && gameState.learningManager.isNaughty()
                    && Util.countBuildingAll(UnitType.Terran_Barracks) > 0
                    && Util.countBuildingAll(UnitType.Terran_Bunker) < 1 && gameState.getCash().first < 150) {
                return BrainStatus.FAILURE;
            }
            if (Util.countUnitTypeSelf(UnitType.Terran_SCV) <= 65 && Util.countUnitTypeSelf(UnitType.Terran_SCV) <= gameState.eco.mineralsAssigned.size() * 2 + gameState.eco.refineriesAssigned.size() * 3 + gameState.getStrat().extraSCVs && !gameState.CCs.isEmpty()) {
                for (Map.Entry<Base, CommandCenter> b : gameState.islandCCs.entrySet()) {
                    if (gameState.macro.canFacilityTrainNow(gameState, b.getValue(), UnitType.Terran_SCV) && Util.hasFreePatches(b.getKey())) {
                        gameState.chosenUnit = UnitType.Terran_SCV;
                        gameState.chosenTrainingFacility = b.getValue();
                        return BrainStatus.SUCCESS;
                    }
                }
                boolean wantsComsat = gameState.getStrat().buildAddons.contains(UnitType.Terran_Comsat_Station);
                boolean hasCompletedAcademy = gameState.tech.UBs.stream()
                        .anyMatch(u -> u instanceof org.openbw.bwapi4j.unit.Academy && u.exists() && u.isCompleted());
                boolean hasAnyComsat = !gameState.tech.CSs.isEmpty()
                        || gameState.CCs.values().stream().anyMatch(c -> c.getAddon() != null || c.isBuildingAddon());
                int scvCount = Util.countUnitTypeSelf(UnitType.Terran_SCV);
                int availMin = gameState.macro.getAvailableMinerals(gameState);
                int availGas = gameState.macro.getAvailableGas(gameState);
                boolean hasGasIncome = !gameState.eco.workerGas.isEmpty() || !gameState.eco.refineriesAssigned.isEmpty();
                for (Map.Entry<Base, CommandCenter> b : gameState.CCs.entrySet()) {
                    CommandCenter cc = b.getValue();
                    if (shouldYieldCCForFirstComsat(
                            wantsComsat, hasCompletedAcademy,
                            cc.getAddon() == null && !cc.isBuildingAddon(),
                            hasAnyComsat, scvCount, availMin, availGas, hasGasIncome)) {
                        continue;
                    }
                    if (gameState.macro.canFacilityTrainNow(gameState, cc, UnitType.Terran_SCV) && Util.hasFreePatches(b.getKey())) {
                        gameState.chosenUnit = UnitType.Terran_SCV;
                        gameState.chosenTrainingFacility = cc;
                        return BrainStatus.SUCCESS;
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






