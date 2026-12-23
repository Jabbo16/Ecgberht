package ecgberht.BehaviourTrees.IslandExpansion;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

public class MoveIsland extends BrainAction {

    public MoveIsland(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            Unit chosen = gameState.chosenWorkerDrop;
            if (chosen == null || !chosen.exists() || gameState.chosenIsland == null) return BrainStatus.FAILURE;
            UnitType chosenType = UnitType.Terran_Command_Center;
            TilePosition chosenTile = gameState.chosenIsland.getLocation();
            Position realEnd = Util.getUnitCenterPosition(chosenTile.toPosition(), chosenType);
            boolean movedOrNear = chosen.getDistance(realEnd) <= 96 || chosen.move(realEnd);
            if (movedOrNear) {
                gameState.workerIdle.remove(chosen);
                if (gameState.eco.workerMining.containsKey(chosen)) {
                    Unit mineral = gameState.eco.workerMining.remove(chosen);
                    if (mineral != null && gameState.eco.mineralsAssigned.containsKey(mineral)) {
                        gameState.eco.mining = Math.max(0, gameState.eco.mining - 1);
                        gameState.eco.mineralsAssigned.put(mineral,
                                Math.max(0, gameState.eco.mineralsAssigned.get(mineral) - 1));
                    }
                }
                gameState.eco.workerBuild.put(chosen, new MutablePair<>(chosenType, chosenTile));
                gameState.eco.deltaCash.first += chosenType.mineralPrice();
                gameState.eco.deltaCash.second += chosenType.gasPrice();
                gameState.chosenWorkerDrop = null;
                gameState.chosenIsland = null;
                gameState.mil.chosenDropShip = null;
                gameState.islandExpand = false;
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






