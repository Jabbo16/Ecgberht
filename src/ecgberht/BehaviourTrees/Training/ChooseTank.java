package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Factory;


public class ChooseTank extends BrainAction {

    public ChooseTank(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (!gameState.tech.Fs.isEmpty()) {
                if (gameState.getStrat().portPerCC > 0
                        && !gameState.tech.Ps.isEmpty()
                        && gameState.getStrat().trainUnits.contains(UnitType.Terran_Wraith)
                        && gameState.maxWraiths - Util.countUnitTypeSelf(UnitType.Terran_Wraith) > 0
                        && Math.random() * 10 <= 1) {
                    return BrainStatus.FAILURE;
                }
                String strat = gameState.getStrat().name;
                int totalTanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
                if (strat.equals("JoyORush") && gameState.mil.tanksTrained == 3 && totalTanks == 3)
                    return BrainStatus.FAILURE;
                int marines = Util.countUnitTypeSelf(UnitType.Terran_Marine);
                if (ecgberht.Modules.MacroManager.canTrainTankByRatio(strat, totalTanks, marines)) {
                    if (!gameState.macro.canAffordUnit(gameState, UnitType.Terran_Siege_Tank_Tank_Mode)
                            || gameState.macro.shouldSaveGasForTankTraining(gameState, totalTanks)) return BrainStatus.FAILURE;
                    for (Factory b : gameState.tech.Fs) {
                        if (gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Siege_Tank_Tank_Mode)) {
                            gameState.chosenUnit = UnitType.Terran_Siege_Tank_Tank_Mode;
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






