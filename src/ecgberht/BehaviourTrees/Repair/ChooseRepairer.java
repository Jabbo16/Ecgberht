package ecgberht.BehaviourTrees.Repair;
import ecgberht.brain.*;


import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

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
            Unit closestWorker = null;
            Unit closestCarryingWorker = null;
            Position chosen = gameState.chosenUnitRepair.getPosition();
            TilePosition chosenTile = gameState.chosenUnitRepair.getTilePosition();
            boolean urgentBuilding = gameState.chosenUnitRepair.getType() == UnitType.Terran_Bunker
                    || gameState.chosenUnitRepair.getType() == UnitType.Terran_Command_Center;
            int maxDistPx = urgentBuilding ? URGENT_REPAIR_RADIUS_PX : 900;
            int frame = gameState.frameCount;
            for (Unit u : gameState.workerIdle) {
                if (u == null || !u.exists() || u.getLastCommandFrame() == frame) continue;
                if (!ecgberht.Util.Util.isConnected(u.getTilePosition(), chosenTile)) continue;
                double dist = u.getDistance(chosen);
                if (dist > maxDistPx) continue;
                boolean betterHp = closestWorker != null && u.getHitPoints() >= 25 && closestWorker.getHitPoints() < 25;
                boolean avoidWeak = closestWorker != null && u.getHitPoints() < 25 && closestWorker.getHitPoints() >= 25;
                if (closestWorker == null || betterHp || (!avoidWeak && dist < closestWorker.getDistance(chosen))) {
                    closestWorker = u;
                }
            }
            for (Unit u : gameState.eco.workerMining.keySet()) {
                if (u == null || !u.exists() || u.getLastCommandFrame() == frame) continue;
                if (!ecgberht.Util.Util.isConnected(u.getTilePosition(), chosenTile)) continue;
                double dist = u.getDistance(chosen);
                if (dist > maxDistPx) continue;
                if (!u.isCarryingMinerals()) {
                    boolean betterHp = closestWorker != null && u.getHitPoints() >= 25 && closestWorker.getHitPoints() < 25;
                    boolean avoidWeak = closestWorker != null && u.getHitPoints() < 25 && closestWorker.getHitPoints() >= 25;
                    if (closestWorker == null || betterHp || (!avoidWeak && dist < closestWorker.getDistance(chosen))) {
                        closestWorker = u;
                    }
                } else if (dist <= 320.0) {
                    if (closestCarryingWorker == null || dist < closestCarryingWorker.getDistance(chosen)) {
                        closestCarryingWorker = u;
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
                    || gameState.chosenUnitRepair.getType() == UnitType.Terran_Dropship)) {
                for (Unit u : gameState.eco.workerGas.keySet()) {
                    if (u == null || !u.exists() || u.getLastCommandFrame() == frame) continue;
                    if (!ecgberht.Util.Util.isConnected(u.getTilePosition(), chosenTile)) continue;
                    double dist = u.getDistance(chosen);
                    if (dist > maxDistPx) continue;
                    if (closestWorker == null || dist < closestWorker.getDistance(chosen)) {
                        closestWorker = u;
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





