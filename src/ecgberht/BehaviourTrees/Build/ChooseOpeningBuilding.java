package ecgberht.BehaviourTrees.Build;

import ecgberht.GameState;
import ecgberht.Openings.OpeningExecutor;
import ecgberht.Openings.OpeningSnapshot;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.type.UnitType;

/**
 * Selects the next building dictated by the active {@link ecgberht.Openings.OpeningPlan}.
 */
public class ChooseOpeningBuilding extends BrainAction {

    public ChooseOpeningBuilding(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.openingFinished
                    || gameState.getStrat() == null
                    || gameState.getStrat().getOpeningPlan() == null) {
                return BrainStatus.FAILURE;
            }
            OpeningSnapshot snap = gameState.buildOpeningSnapshot();
            UnitType next = OpeningExecutor.evaluateNextBuilding(gameState.getStrat().getOpeningPlan(), snap);
            if (next != null && next != UnitType.None) {
                gameState.chosenToBuild = next;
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
