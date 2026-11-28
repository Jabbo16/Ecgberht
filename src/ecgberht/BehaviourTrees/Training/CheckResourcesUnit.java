package ecgberht.BehaviourTrees.Training;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.type.UnitType;

public class CheckResourcesUnit extends BrainAction {

    public CheckResourcesUnit(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.macro.canAffordUnit(gameState, gameState.chosenUnit)) {
                return BrainStatus.SUCCESS;
            }
            gameState.chosenTrainingFacility = null;
            gameState.chosenUnit = UnitType.None;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






