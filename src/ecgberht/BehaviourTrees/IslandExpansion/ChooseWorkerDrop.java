package ecgberht.BehaviourTrees.IslandExpansion;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.unit.Worker;

public class ChooseWorkerDrop extends BrainAction {

    public ChooseWorkerDrop(String name, GameState gh) {
        super(name, gh);

    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.mil.chosenDropShip == null || gameState.mil.chosenDropShip.unit == null
                    || !gameState.mil.chosenDropShip.unit.exists()) {
                gameState.mil.chosenDropShip = null;
                gameState.chosenWorker = null;
                gameState.chosenIsland = null;
                return BrainStatus.FAILURE;
            }
            Worker closestWorker = null;
            int frame = gameState.frameCount;
            Position chosen = gameState.mil.chosenDropShip.unit.getPosition();
            bwem.Area startArea = (gameState.bwem != null && gameState.bwem.getMap() != null
                    && gameState.getPlayer() != null)
                    ? gameState.bwem.getMap().getArea(gameState.getPlayer().getStartLocation()) : null;
            int totalAreas = (gameState.bwem != null && gameState.bwem.getMap() != null)
                    ? gameState.bwem.getMap().getAreas().size() : 0;
            if (!gameState.workerIdle.isEmpty()) {
                for (Worker u : gameState.workerIdle) {
                    if (u == null || !u.exists() || u.getTransport() != null) continue;
                    if (u.isCarryingMinerals() || u.isCarryingGas()) continue;
                    if (u.getLastCommandFrame() == frame) continue;
                    if (isWorkerOnIsland(u, totalAreas, startArea)) continue;
                    if (closestWorker == null || u.getDistance(chosen) < closestWorker.getDistance(chosen)) {
                        closestWorker = u;
                    }
                }
            }
            if (!gameState.eco.workerMining.isEmpty()) {
                for (Worker u : gameState.eco.workerMining.keySet()) {
                    if (u == null || !u.exists() || u.getTransport() != null) continue;
                    if (u.isCarryingMinerals() || u.isCarryingGas()) continue;
                    if (u.getLastCommandFrame() == frame) continue;
                    if (isWorkerOnIsland(u, totalAreas, startArea)) continue;
                    if (closestWorker == null || u.getDistance(chosen) < closestWorker.getDistance(chosen)) {
                        closestWorker = u;
                    }
                }
            }
            if (closestWorker != null) {
                gameState.chosenWorker = closestWorker;
                return BrainStatus.SUCCESS;
            }
            gameState.mil.chosenDropShip = null;
            gameState.chosenWorker = null;
            gameState.chosenIsland = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private boolean isWorkerOnIsland(Worker u, int totalAreas, bwem.Area startArea) {
        if (gameState.bwem == null || gameState.bwem.getMap() == null || totalAreas <= 1) return false;
        bwem.Area area = gameState.bwem.getMap().getArea(u.getTilePosition());
        if (area == null) return false;
        boolean sameAsStart = area.equals(startArea);
        int neighbors = area.getAccessibleNeighbors().size();
        return ecgberht.Util.ScenarioDetector.isIslandArea(totalAreas, neighbors, sameAsStart);
    }
}





