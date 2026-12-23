package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import bwem.Area;
import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Order;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.Map;

public class CheckMineralWalkGoldRush extends BrainAction {

    public CheckMineralWalkGoldRush(String name, GameState gh) {
        super(name, gh);
    }

    private Unit getCloserMineral(Map.Entry<Unit, MutablePair<UnitType, TilePosition>> entry) {
        double bestDist = Double.MAX_VALUE;
        Unit closerMineral = null;
        Unit scv = entry.getKey();
        Position buildTarget = entry.getValue().second.toPosition();
        for (Unit mineralPatch : gameState.walkingMinerals) {
            if (!mineralPatch.isVisible() || scv.getDistance(mineralPatch) <= 32 * 4) continue;
            double dist = mineralPatch.getDistance(buildTarget) * 1.2;
            if (dist > scv.getDistance(buildTarget)) continue;
            Area mineralArea = gameState.bwem.getMap().getArea(mineralPatch.getInitialTilePosition());
            Area workerArea = gameState.bwem.getMap().getArea(scv.getTilePosition());
            if (mineralPatch.equals(scv.getTarget()) && mineralArea != null && mineralArea.equals(workerArea))
                continue;
            if (dist < bestDist) {
                bestDist = dist;
                closerMineral = mineralPatch;
            }
        }
        return closerMineral;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.walkingMinerals.isEmpty()) return BrainStatus.SUCCESS;
            for (Map.Entry<Unit, MutablePair<UnitType, TilePosition>> u : gameState.eco.workerBuild.entrySet()) {
                if (u.getValue().first != UnitType.Terran_Command_Center) continue;
                Unit scv = u.getKey();
                Unit movingMineral = u.getKey().getTarget();
                if (movingMineral == null) {
                    Unit target = getCloserMineral(u);
                    if (target == null) {
                        if (scv.getOrderTarget() != null && scv.getOrder() != Order.Move) {
                            scv.move(u.getValue().second.toPosition());
                        }
                        continue;
                    }
                    if (!target.equals(scv.getTarget()))
                        scv.rightClick(target, false);
                } else if (scv.getDistance(movingMineral) < 32) {
                    scv.move(u.getValue().second.toPosition());
                }
            }
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






