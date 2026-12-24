package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitType;

public class Move extends BrainAction {

    public Move(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            Unit chosen = gameState.chosenWorker;
            Position realEnd = Util.getUnitCenterPosition(gameState.chosenPosition.toPosition(), gameState.chosenToBuild);
            if (ecgberht.Util.UtilMicro.moveSCV(chosen, realEnd)) {
                if (gameState.workerIdle.contains(chosen)) gameState.workerIdle.remove(chosen);
                else if (gameState.eco.workerMining.containsKey(chosen)) {
                    Unit mineral = gameState.eco.workerMining.get(chosen);
                    gameState.eco.workerMining.remove(chosen);
                    if (gameState.eco.mineralsAssigned.containsKey(mineral)) {
                        gameState.eco.mining--;
                        gameState.eco.mineralsAssigned.put(mineral, gameState.eco.mineralsAssigned.get(mineral) - 1);
                    }
                }
                bwem.Area buildArea = (gameState.bwem != null && gameState.bwem.getMap() != null)
                        ? gameState.bwem.getMap().getArea(gameState.chosenPosition) : null;
                if (gameState.chosenToBuild == UnitType.Terran_Command_Center
                        && buildArea != null && (buildArea.equals(gameState.naturalArea) || gameState.CCs.size() == 1 && buildArea.equals(gameState.BLs.get(0).getArea()))
                        && gameState.naturalChoke != null) {
                    gameState.mil.defendPosition = gameState.naturalChoke.getCenter().toPosition();
                }
                gameState.eco.workerBuild.put(chosen, new MutablePair<>(gameState.chosenToBuild, gameState.chosenPosition));
                gameState.eco.deltaCash.first += gameState.chosenToBuild.mineralPrice();
                gameState.eco.deltaCash.second += gameState.chosenToBuild.gasPrice();
                gameState.chosenWorker = null;
                gameState.chosenToBuild = UnitType.None;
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






