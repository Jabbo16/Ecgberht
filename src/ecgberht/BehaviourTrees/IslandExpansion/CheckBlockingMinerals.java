package ecgberht.BehaviourTrees.IslandExpansion;

import bwem.Mineral;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.MineralPatch;
import org.openbw.bwapi4j.unit.Worker;


public class CheckBlockingMinerals extends BrainAction {

    public CheckBlockingMinerals(String name, GameState gh) {
        super(name, gh);
    }

    public static boolean canIssueBlockingMineralGather(
            int frameCount,
            int lastCommandFrame,
            boolean alreadyTargetingSamePatch) {
        return !alreadyTargetingSamePatch && (frameCount - lastCommandFrame >= 8);
    }

    public static boolean shouldStopWorkerAfterClearingMinerals(
            Order currentOrder,
            int frameCount,
            int lastCommandFrame) {
        if (currentOrder == null || frameCount - lastCommandFrame < 8) return false;
        return currentOrder == Order.ReturnMinerals
                || currentOrder == Order.MoveToMinerals
                || currentOrder == Order.MiningMinerals
                || currentOrder == Order.WaitForMinerals;
    }

    @Override
    public BrainStatus execute() {
        try {
            Worker scv = gameState.chosenWorkerDrop;
            if (scv == null || !scv.exists() || gameState.chosenIsland == null) return BrainStatus.FAILURE;
            MineralPatch chosen = null;
            for (Mineral p : gameState.chosenIsland.getBlockingMinerals()) {
                if (p == null || p.getUnit() == null || !p.getUnit().exists()) continue;
                chosen = (MineralPatch) p.getUnit();
                break;
            }
            if (chosen == null) {
                // Also check any live mineral patch overlapping the 4x3 Command Center footprint
                TilePosition ccTile = gameState.chosenIsland.getLocation();
                int ccW = UnitType.Terran_Command_Center.tileWidth();
                int ccH = UnitType.Terran_Command_Center.tileHeight();
                for (MineralPatch mp : gameState.getGame().getMineralPatches()) {
                    if (mp == null || !mp.exists()) continue;
                    TilePosition mt = mp.getTilePosition();
                    if (mt.getX() + 1 >= ccTile.getX() && mt.getX() < ccTile.getX() + ccW
                            && mt.getY() >= ccTile.getY() && mt.getY() < ccTile.getY() + ccH) {
                        chosen = mp;
                        break;
                    }
                }
            }
            if (chosen != null) {
                boolean alreadyTargetingSamePatch = scv.getOrderTarget() != null && scv.getOrderTarget().equals(chosen);
                if (canIssueBlockingMineralGather(gameState.frameCount, scv.getLastCommandFrame(), alreadyTargetingSamePatch)) {
                    scv.gather(chosen);
                }
                return BrainStatus.FAILURE;
            }
            // If SCV just finished mining a blocking mineral, stop ReturnMinerals/mining order before building CC
            if (shouldStopWorkerAfterClearingMinerals(scv.getOrder(), gameState.frameCount, scv.getLastCommandFrame())) {
                scv.stop(false);
            }
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






