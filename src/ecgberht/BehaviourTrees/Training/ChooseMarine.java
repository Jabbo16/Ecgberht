package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Player;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;


public class ChooseMarine extends BrainAction {

    public ChooseMarine(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (!gameState.tech.MBs.isEmpty() && gameState.macro.canAffordUnit(gameState, UnitType.Terran_Marine)) {
                if (gameState.isOpeningActive()
                        && ecgberht.Openings.OpeningExecutor.shouldCapMarines(
                                gameState.getStrat().getOpeningPlan(), gameState.buildOpeningSnapshot())) {
                    return BrainStatus.FAILURE;
                }
                String strat = gameState.getStrat().name;
                boolean wantsTanks = gameState.getStrat().trainUnits.contains(UnitType.Terran_Siege_Tank_Tank_Mode);
                int totalTanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
                int marines = Util.countUnitTypeSelf(UnitType.Terran_Marine);
                boolean savingGasForTank = gameState.macro.shouldSaveGasForTankTraining(gameState, totalTanks);
                boolean hasIdleTankFactory = wantsTanks && !savingGasForTank
                        && gameState.tech.Fs.stream().anyMatch(
                                f -> gameState.macro.canFacilityTrainNow(gameState, f, UnitType.Terran_Siege_Tank_Tank_Mode));
                boolean enemyHasLurkers = ecgberht.IntelligenceAgency.getEnemyStrat() == ecgberht.IntelligenceAgency.EnemyStrats.LurkerRush
                        || ecgberht.IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg);
                int availMinerals = gameState.macro.getAvailableMinerals(gameState);
                int availGas = gameState.macro.getAvailableGas(gameState);
                if (ecgberht.Modules.MacroManager.shouldYieldBioForTank(
                        wantsTanks,
                        hasIdleTankFactory,
                        savingGasForTank,
                        ecgberht.Modules.MacroManager.canTrainTankByRatio(strat, totalTanks, marines),
                        availMinerals,
                        availGas,
                        marines,
                        gameState.mil.defense,
                        totalTanks,
                        enemyHasLurkers)) {
                    return BrainStatus.FAILURE;
                }
                if (ecgberht.Modules.MacroManager.shouldYieldBioForSiegeMode(
                        gameState.getStrat().techToResearch.contains(TechType.Tank_Siege_Mode),
                        gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                        gameState.getPlayer().isResearching(TechType.Tank_Siege_Mode),
                        gameState.macro.hasIdleMachineShop(gameState),
                        availMinerals,
                        availGas,
                        totalTanks,
                        marines,
                        gameState.mil.defense)) {
                    return BrainStatus.FAILURE;
                }
                if ((strat.equals("FullMech") || strat.equals("MechGreedyFE")
                        || gameState.getStrat().isMechStrategy()
                        || strat.equals("2PortWraith") || strat.equals("TwoPortWraith"))
                        && marines > (gameState.enemyRace == Race.Zerg ? 4 : 2) && !gameState.mil.defense)
                    return BrainStatus.FAILURE;
                if (strat.equals("VultureRush") && marines > 2 && !gameState.mil.defense)
                    return BrainStatus.FAILURE;
                if (strat.equals("JoyORush") && Util.countBuildingAll(UnitType.Terran_Factory) < 2)
                    return BrainStatus.FAILURE;
                for (Barracks b : gameState.tech.MBs) {
                    if (!gameState.mil.agents.containsKey(b)
                            && gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Marine)) {
                        gameState.chosenUnit = UnitType.Terran_Marine;
                        gameState.chosenTrainingFacility = b;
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






