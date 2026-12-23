package ecgberht.BehaviourTrees.Harass;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Order;
import bwapi.Unit;

public class ChooseWorkerToHarass extends BrainAction {

    public ChooseWorkerToHarass(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            UnitInfo chosen = gameState.unitStorage.getEnemyUnit(gameState.chosenUnitToHarass);
            if (chosen != null && chosen.unitType.isWorker()) return BrainStatus.FAILURE;
            if (gameState.enemyMainBase == null) {
                gameState.chosenUnitToHarass = null;
                return BrainStatus.FAILURE;
            }
            for (UnitInfo ui : gameState.unitStorage.getVisibleEnemyUnits()) {
                if (ui.unitType == null || !ui.unitType.isWorker() || !ui.unitType.isWorker()) continue;
                Unit w = ui.unit;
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






