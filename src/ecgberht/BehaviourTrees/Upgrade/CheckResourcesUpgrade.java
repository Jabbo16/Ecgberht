package ecgberht.BehaviourTrees.Upgrade;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;

public class CheckResourcesUpgrade extends BrainAction {

    public CheckResourcesUpgrade(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenUpgrade != null) {
                int level = gameState.getPlayer().getUpgradeLevel(gameState.chosenUpgrade);
                if (gameState.macro.canAfford(gameState, gameState.chosenUpgrade.mineralPrice(level), gameState.chosenUpgrade.gasPrice(level))) {
                    return BrainStatus.SUCCESS;
                }
            } else if (gameState.chosenResearch != null) {
                if (gameState.macro.canAfford(gameState, gameState.chosenResearch.mineralPrice(), gameState.chosenResearch.gasPrice())) {
                    return BrainStatus.SUCCESS;
                }
            }
            gameState.chosenUpgrade = null;
            gameState.chosenResearch = null;
            gameState.tech.chosenUnitUpgrader = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






