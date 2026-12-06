package ecgberht.BehaviourTrees.IslandExpansion;

import ecgberht.Agents.DropShipAgent;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.Worker;


public class CheckDropped extends BrainAction {

    public CheckDropped(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            Worker scv = gameState.chosenWorkerDrop;
            DropShipAgent ship = gameState.mil.chosenDropShip;
            if (scv == null || !scv.exists()) {
                gameState.chosenWorkerDrop = null;
                gameState.mil.chosenDropShip = null;
                gameState.chosenIsland = null;
                gameState.islandExpand = false;
                return BrainStatus.FAILURE;
            }
            boolean onIsland = gameState.chosenIsland != null
                    && gameState.bwem != null && gameState.bwem.getMap() != null
                    && gameState.chosenIsland.getArea() != null
                    && gameState.chosenIsland.getArea().equals(gameState.bwem.getMap().getArea(scv.getTilePosition()));
            if (ship == null) {
                if (onIsland) return BrainStatus.SUCCESS;
                gameState.workerIdle.add(scv);
                gameState.chosenWorkerDrop = null;
                gameState.chosenIsland = null;
                gameState.islandExpand = false;
                return BrainStatus.FAILURE;
            }
            if (ship.statusToString().equals("RETREAT")) {
                Unit transport = scv.getTransport();
                if (transport == null) {
                    gameState.mil.chosenDropShip = null;
                    if (onIsland) return BrainStatus.SUCCESS;
                    gameState.workerIdle.add(scv);
                    gameState.chosenWorkerDrop = null;
                    gameState.chosenIsland = null;
                    gameState.islandExpand = false;
                    return BrainStatus.FAILURE;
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






