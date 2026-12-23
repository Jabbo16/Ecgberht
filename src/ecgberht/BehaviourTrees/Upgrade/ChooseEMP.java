package ecgberht.BehaviourTrees.Upgrade;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Race;
import bwapi.TechType;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseEMP extends BrainAction {

    public ChooseEMP(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.enemyRace != Race.Protoss) return BrainStatus.FAILURE;
            boolean found = false;
            Unit chosen = null;
            for (Unit r : gameState.tech.UBs) {
                if (r.getType() == UnitType.Terran_Science_Facility && r.exists() && !r.isFlying() && !r.isResearching()) {
                    found = true;
                    chosen = r;
                    break;
                }
            }
            if (!found) return BrainStatus.FAILURE;
            if (!gameState.getPlayer().isResearching(TechType.EMP_Shockwave) &&
                    !gameState.getPlayer().hasResearched(TechType.EMP_Shockwave)) {
                gameState.tech.chosenUnitUpgrader = chosen;
                gameState.chosenResearch = TechType.EMP_Shockwave;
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






