package ecgberht.BehaviourTrees.IslandExpansion;

import ecgberht.Agents.DropShipAgent;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.Worker;


public class CheckDropped extends BrainAction {

    public enum DropCheckOutcome {
        READY_TO_BUILD,
        WAIT,
        ABORT_AND_RELEASE
    }

    /**
     * Pure state evaluation for island expansion drop progress.
     * Prevents permanent {@code islandExpand} deadlocks when the Dropship dies, aborts to IDLE,
     * or finishes unloading on the island before switching to RETREAT.
     */
    public static DropCheckOutcome evaluateDropState(
            boolean scvAlive,
            boolean onIsland,
            boolean scvInTransport,
            boolean shipAlive,
            String shipStatus) {
        if (!scvAlive) return DropCheckOutcome.ABORT_AND_RELEASE;
        if (onIsland && !scvInTransport) return DropCheckOutcome.READY_TO_BUILD;
        if (!shipAlive) return DropCheckOutcome.ABORT_AND_RELEASE;
        if ("RETREAT".equals(shipStatus) && !scvInTransport) {
            return DropCheckOutcome.ABORT_AND_RELEASE;
        }
        if ("IDLE".equals(shipStatus) && !scvInTransport) {
            return DropCheckOutcome.ABORT_AND_RELEASE;
        }
        return DropCheckOutcome.WAIT;
    }

    public CheckDropped(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            Worker scv = gameState.chosenWorkerDrop;
            DropShipAgent ship = gameState.mil.chosenDropShip;
            boolean scvAlive = scv != null && scv.exists();
            boolean onIsland = scvAlive && gameState.chosenIsland != null
                    && gameState.bwem != null && gameState.bwem.getMap() != null
                    && gameState.chosenIsland.getArea() != null
                    && gameState.chosenIsland.getArea().equals(gameState.bwem.getMap().getArea(scv.getTilePosition()));
            boolean scvInTransport = scvAlive && scv.getTransport() != null;
            boolean shipAlive = ship != null && ship.unit != null && ship.unit.exists();
            String shipStatus = shipAlive ? ship.statusToString() : "DEAD";

            DropCheckOutcome outcome = evaluateDropState(scvAlive, onIsland, scvInTransport, shipAlive, shipStatus);
            if (outcome == DropCheckOutcome.READY_TO_BUILD) {
                gameState.mil.chosenDropShip = null;
                return BrainStatus.SUCCESS;
            }
            if (outcome == DropCheckOutcome.ABORT_AND_RELEASE) {
                if (scvAlive) {
                    gameState.workerIdle.add(scv);
                }
                gameState.chosenWorkerDrop = null;
                gameState.mil.chosenDropShip = null;
                gameState.chosenIsland = null;
                gameState.islandExpand = false;
                return BrainStatus.FAILURE;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






