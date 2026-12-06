package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;

public class BuildAddon extends BrainAction {

    public BuildAddon(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenToBuild == UnitType.Terran_Command_Center
                    && gameState.macro.getAvailableMinerals(gameState) < UnitType.Terran_Command_Center.mineralPrice() + gameState.chosenAddon.mineralPrice()
                    && gameState.macro.shouldPauseTrainingForExpand(gameState.macro.buildContext(gameState))) {
                boolean found = false;
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Command_Center) {
                        found = true;
                        break;
                    }
                }
                if (!found) return BrainStatus.FAILURE;
            }
            if (gameState.tech.chosenBuildingAddon.getAddon() == null && gameState.tech.chosenBuildingAddon.build(gameState.chosenAddon)) {
                gameState.eco.recordFrameSpend(gameState.chosenAddon.mineralPrice(), gameState.chosenAddon.gasPrice());
                gameState.tech.chosenBuildingAddon = null;
                gameState.chosenAddon = null;
                return BrainStatus.SUCCESS;
            }
            gameState.tech.chosenBuildingAddon = null;
            gameState.chosenAddon = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






