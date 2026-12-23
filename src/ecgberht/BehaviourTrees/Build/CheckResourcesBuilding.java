package ecgberht.BehaviourTrees.Build;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

public class CheckResourcesBuilding extends BrainAction {

    private final boolean allowLookahead;

    public CheckResourcesBuilding(String name, GameState gh) {
        this(name, gh, true);
    }

    public CheckResourcesBuilding(String name, GameState gh, boolean allowLookahead) {
        super(name, gh);
        this.allowLookahead = allowLookahead;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenPosition == null) {
                gameState.chosenWorker = null;
                if (!allowLookahead) gameState.chosenToBuild = UnitType.None;
                return BrainStatus.FAILURE;
            }
            int availMinerals = gameState.macro.getAvailableMinerals(gameState);
            int availGas = gameState.macro.getAvailableGas(gameState);
            Unit chosen = gameState.chosenWorker;
            TilePosition start = chosen.getTilePosition();
            TilePosition end = gameState.chosenPosition;
            Position realEnd = Util.getUnitCenterPosition(end.toPosition(), gameState.chosenToBuild);
            int lookaheadMinerals = allowLookahead ? gameState.getMineralsWhenReaching(start, realEnd.toTilePosition()) : 0;
            if (gameState.getStrat().name.equals("ProxyBBS") && gameState.chosenToBuild == UnitType.Terran_Barracks) {
                if (Util.countBuildingAll(UnitType.Terran_Barracks) < 1) {
                    if (availMinerals + lookaheadMinerals >= (gameState.chosenToBuild.mineralPrice() * 2 + 40) && availGas >= (gameState.chosenToBuild.gasPrice() * 2)) {
                        return BrainStatus.SUCCESS;
                    }
                } else if (Util.countBuildingAll(UnitType.Terran_Barracks) == 1)
                    return BrainStatus.SUCCESS;
                return BrainStatus.FAILURE;
            } else if (availMinerals + lookaheadMinerals >= gameState.chosenToBuild.mineralPrice() && availGas >= gameState.chosenToBuild.gasPrice()) {
                return BrainStatus.SUCCESS;
            }
            gameState.chosenWorker = null;
            gameState.chosenPosition = null;
            if (!allowLookahead) gameState.chosenToBuild = UnitType.None;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






