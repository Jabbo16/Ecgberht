package ecgberht.BehaviourTrees.IslandExpansion;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.unit.Worker;


public class CheckIslands extends BrainAction {

    public CheckIslands(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.islandBases.isEmpty() || !gameState.islandExpand) return BrainStatus.FAILURE;
            if (gameState.chosenWorkerDrop != null && !gameState.chosenWorkerDrop.exists()) {
                gameState.chosenWorkerDrop = null;
                gameState.chosenIsland = null;
                gameState.mil.chosenDropShip = null;
            }
            if (gameState.chosenWorkerDrop != null && gameState.chosenIsland != null) {
                if (gameState.hasPendingIslandCC(gameState.chosenIsland)) {
                    gameState.chosenWorkerDrop = null;
                    gameState.chosenIsland = null;
                    gameState.mil.chosenDropShip = null;
                    gameState.islandExpand = false;
                    return BrainStatus.FAILURE;
                }
                return BrainStatus.SUCCESS;
            }
            for (Base b : gameState.islandBases) {
                if (!gameState.isIslandBaseEligible(b)) continue;
                // Pass 1: reuse an SCV already stranded/idle on this island instead of sending a second Dropship/SCV
                Worker stranded = gameState.findAvailableWorkerOnIsland(b);
                if (stranded != null) {
                    gameState.workerIdle.remove(stranded);
                    gameState.chosenIsland = b;
                    gameState.chosenWorkerDrop = stranded;
                    gameState.mil.chosenDropShip = null;
                    return BrainStatus.SUCCESS;
                }
            }
            for (Base b : gameState.islandBases) {
                if (!gameState.isIslandBaseEligible(b)) continue;
                // Pass 2: only send a new Dropship worker if the eligible island has no live SCVs already on it
                if (GameState.shouldSendNewDropshipWorkerToIsland(gameState.countWorkersOnIsland(b))) {
                    return BrainStatus.SUCCESS;
                }
            }
            gameState.mil.chosenDropShip = null;
            gameState.chosenWorker = null;
            gameState.chosenIsland = null;
            gameState.islandExpand = false;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






