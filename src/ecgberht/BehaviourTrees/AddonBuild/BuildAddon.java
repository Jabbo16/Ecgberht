package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.Util.Util;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.TilePosition;
import bwapi.UnitType;

public class BuildAddon extends BrainAction {

    private static final int ADDON_RETRY_COOLDOWN_FRAMES = 48;
    private final java.util.Map<Integer, Integer> lastAddonAttemptFrame = new java.util.HashMap<>();

    public BuildAddon(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Pure latency/retry throttle preventing 13x consecutive ComSat/MachineShop addon spam
     * when the 2x2 addon slot is temporarily obstructed by a unit.
     */
    public static boolean shouldIssueAddonBuild(
            boolean hasAddon,
            boolean isBuildingAddon,
            int currentFrame,
            int lastAttemptFrame,
            int bwapiLastCommandFrame) {
        if (hasAddon || isBuildingAddon) return false;
        if (currentFrame - lastAttemptFrame < ADDON_RETRY_COOLDOWN_FRAMES) return false;
        return currentFrame - bwapiLastCommandFrame >= 24;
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
            int bid = gameState.tech.chosenBuildingAddon.getID();
            int lastAttempt = lastAddonAttemptFrame.getOrDefault(bid, -1000);
            if (!shouldIssueAddonBuild(
                    gameState.tech.chosenBuildingAddon.getAddon() != null,
                    Util.isBuildingAddon(gameState.tech.chosenBuildingAddon),
                    gameState.frameCount,
                    lastAttempt,
                    gameState.tech.chosenBuildingAddon.getLastCommandFrame())) {
                gameState.tech.chosenBuildingAddon = null;
                gameState.chosenAddon = null;
                return BrainStatus.FAILURE;
            }
            lastAddonAttemptFrame.put(bid, gameState.frameCount);
            if (gameState.tech.chosenBuildingAddon.buildAddon(gameState.chosenAddon)) {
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






