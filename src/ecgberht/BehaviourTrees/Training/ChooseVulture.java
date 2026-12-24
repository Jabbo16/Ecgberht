package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Unit;
import bwapi.UnitType;


public class ChooseVulture extends BrainAction {

    public ChooseVulture(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.isOpeningActive() && ecgberht.Openings.OpeningExecutor.isPending(
                    gameState.getStrat().getOpeningPlan(), gameState.buildOpeningSnapshot(), UnitType.Terran_Siege_Tank_Tank_Mode)) {
                return BrainStatus.FAILURE;
            }
            if (!gameState.tech.Fs.isEmpty() && gameState.macro.canAffordUnit(gameState, UnitType.Terran_Vulture)) {
                Unit addonFreeIdle = null;
                Unit anyIdle = null;
                for (Unit b : gameState.tech.Fs) {
                    if (gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Vulture)) {
                        if (b.getAddon() == null && addonFreeIdle == null) addonFreeIdle = b;
                        if (anyIdle == null) anyIdle = b;
                    }
                }
                if (anyIdle == null) return BrainStatus.FAILURE;
                int vultures = Util.countUnitTypeSelf(UnitType.Terran_Vulture);
                int totalTanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
                if (ecgberht.Modules.MacroManager.canTrainVultureNow(
                        gameState.getStrat().name,
                        vultures,
                        totalTanks,
                        addonFreeIdle != null,
                        gameState.macro.getAvailableMinerals(gameState),
                        gameState.macro.getAvailableGas(gameState))) {
                    gameState.chosenUnit = UnitType.Terran_Vulture;
                    gameState.chosenTrainingFacility = addonFreeIdle != null ? addonFreeIdle : anyIdle;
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






