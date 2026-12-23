package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import bwem.Area;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseWorker extends BrainAction {

    public ChooseWorker(String name, GameState gh) {
        super(name, gh);

    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenPosition == null) {
                gameState.chosenToBuild = UnitType.None;
                return BrainStatus.FAILURE;
            }
            Unit closestWorker = null;
            int frame = gameState.frameCount;
            Position chosen = gameState.chosenPosition.toPosition();
            Area posArea = (gameState.bwem != null && gameState.bwem.getMap() != null)
                    ? gameState.bwem.getMap().getArea(gameState.chosenPosition) : null;
            if (!gameState.workerIdle.isEmpty()) {
                for (Unit u : gameState.workerIdle) {
                    if (u.getLastCommandFrame() == frame) continue;
                    Area workerArea = (gameState.bwem != null && gameState.bwem.getMap() != null)
                            ? gameState.bwem.getMap().getArea(u.getTilePosition()) : null;
                    if (posArea != null && workerArea != null && !posArea.equals(workerArea) && !posArea.isAccessibleFrom(workerArea)) {
                        continue;
                    }
                    if ((closestWorker == null || u.getDistance(chosen) < closestWorker.getDistance(chosen)))
                        closestWorker = u;
                }
            }
            if (!gameState.eco.workerMining.isEmpty()) {
                for (Unit u : gameState.eco.workerMining.keySet()) {
                    if (u.getLastCommandFrame() == frame) continue;
                    Area workerArea = (gameState.bwem != null && gameState.bwem.getMap() != null)
                            ? gameState.bwem.getMap().getArea(u.getTilePosition()) : null;
                    if (posArea != null && workerArea != null && !posArea.equals(workerArea) && !posArea.isAccessibleFrom(workerArea)) {
                        continue;
                    }
                    if ((closestWorker == null || u.getDistance(chosen) < closestWorker.getDistance(chosen)) && !u.isCarryingMinerals()) {
                        closestWorker = u;
                    }
                }
            }
            if (closestWorker != null) {
                gameState.chosenWorker = closestWorker;
                return BrainStatus.SUCCESS;
            }
            gameState.chosenToBuild = UnitType.None;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}





