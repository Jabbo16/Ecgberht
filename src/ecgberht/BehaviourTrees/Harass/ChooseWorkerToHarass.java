package ecgberht.BehaviourTrees.Harass;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.unit.Worker;

public class ChooseWorkerToHarass extends BrainAction {

    public ChooseWorkerToHarass(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenUnitToHarass instanceof Worker) return BrainStatus.FAILURE;
            if (gameState.enemyMainBase == null) {
                gameState.chosenUnitToHarass = null;
                return BrainStatus.FAILURE;
            }
            for (UnitInfo ui : gameState.unitStorage.getVisibleEnemyUnits()) {
                if (ui.unitType == null || !ui.unitType.isWorker() || !(ui.unit instanceof Worker)) continue;
                Worker w = (Worker) ui.unit;
                if (w.isGatheringGas() || ui.position == null) continue;
                if (ui.currentOrder != Order.Move && ui.currentOrder != Order.PlaceBuilding) continue;
                if (Util.broodWarDistance(gameState.enemyMainBase.getLocation().toPosition(), ui.position) <= 700) {
                    gameState.chosenUnitToHarass = w;
                    return BrainStatus.SUCCESS;
                }
            }
            gameState.chosenUnitToHarass = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






