package ecgberht.BehaviourTrees.Repair;
import ecgberht.brain.*;


import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.unit.SCV;
import org.openbw.bwapi4j.unit.Worker;

public class ChooseRepairer extends BrainAction {

    public static final int URGENT_REPAIR_RADIUS_PX = 1200;

    public ChooseRepairer(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenUnitRepair == null || !gameState.chosenUnitRepair.exists()) {
                gameState.chosenUnitRepair = null;
                return BrainStatus.FAILURE;
            }
            SCV closestWorker = null;
            SCV closestCarryingWorker = null;
            Position chosen = gameState.chosenUnitRepair.getPosition();
            org.openbw.bwapi4j.TilePosition chosenTile = gameState.chosenUnitRepair.getTilePosition();
            boolean urgentBuilding = gameState.chosenUnitRepair instanceof org.openbw.bwapi4j.unit.Bunker
                    || gameState.chosenUnitRepair instanceof org.openbw.bwapi4j.unit.CommandCenter;
            int maxDistPx = urgentBuilding ? URGENT_REPAIR_RADIUS_PX : 900;
            int frame = gameState.frameCount;
            for (Worker u : gameState.workerIdle) {
                if (u == null || !u.exists() || u.getLastCommandFrame() == frame) continue;
                if (!ecgberht.Util.Util.isConnected(u.getTilePosition(), chosenTile)) continue;
                double dist = u.getDistance(chosen);
                if (dist > maxDistPx) continue;
                boolean betterHp = closestWorker != null && u.getHitPoints() >= 25 && closestWorker.getHitPoints() < 25;
                boolean avoidWeak = closestWorker != null && u.getHitPoints() < 25 && closestWorker.getHitPoints() >= 25;
                if (closestWorker == null || betterHp || (!avoidWeak && dist < closestWorker.getDistance(chosen))) {
                    closestWorker = (SCV) u;
                }
            }
            for (Worker u : gameState.eco.workerMining.keySet()) {
                if (u == null || !u.exists() || u.getLastCommandFrame() == frame) continue;
                if (!ecgberht.Util.Util.isConnected(u.getTilePosition(), chosenTile)) continue;
                double dist = u.getDistance(chosen);
                if (dist > maxDistPx) continue;
                if (!u.isCarryingMinerals()) {
                    boolean betterHp = closestWorker != null && u.getHitPoints() >= 25 && closestWorker.getHitPoints() < 25;
                    boolean avoidWeak = closestWorker != null && u.getHitPoints() < 25 && closestWorker.getHitPoints() >= 25;
                    if (closestWorker == null || betterHp || (!avoidWeak && dist < closestWorker.getDistance(chosen))) {
                        closestWorker = (SCV) u;
                    }
                } else if (dist <= 320.0) {
                    if (closestCarryingWorker == null || dist < closestCarryingWorker.getDistance(chosen)) {
                        closestCarryingWorker = (SCV) u;
                    }
                }
            }
            // Prefer a local carrying SCV over pulling a non-carrying SCV from another base far away
            if (closestCarryingWorker != null
                    && (closestWorker == null || closestWorker.getDistance(chosen) > 480.0)) {
                closestWorker = closestCarryingWorker;
            }
            // Emergency gas SCV fallback for dying Bunkers, Command Centers, or Dropships
            if (closestWorker == null && (urgentBuilding
                    || gameState.chosenUnitRepair instanceof org.openbw.bwapi4j.unit.Dropship)) {
                for (Worker u : gameState.eco.workerGas.keySet()) {
                    if (u == null || !u.exists() || u.getLastCommandFrame() == frame) continue;
                    if (!ecgberht.Util.Util.isConnected(u.getTilePosition(), chosenTile)) continue;
                    double dist = u.getDistance(chosen);
                    if (dist > maxDistPx) continue;
                    if (closestWorker == null || dist < closestWorker.getDistance(chosen)) {
                        closestWorker = (SCV) u;
                    }
                }
            }
            if (closestWorker != null) {
                gameState.chosenRepairer = closestWorker;
                return BrainStatus.SUCCESS;
            }
            gameState.chosenUnitRepair = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}





