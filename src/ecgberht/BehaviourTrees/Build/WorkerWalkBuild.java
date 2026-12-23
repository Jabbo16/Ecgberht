package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import bwem.Area;
import bwem.Base;
import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.Map.Entry;

public class WorkerWalkBuild extends BrainAction {

    public WorkerWalkBuild(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            for (Entry<Unit, MutablePair<UnitType, TilePosition>> u : gameState.eco.workerBuild.entrySet()) {
                Unit chosen = u.getKey();
                if (gameState.frameCount - chosen.getLastCommandFrame() < 8) continue;
                if (u.getValue().first != UnitType.Terran_Command_Center
                        || gameState.getGame().isVisible(u.getValue().second)
                        || !gameState.fortressSpecialBLsTiles.contains(u.getValue().second))
                    continue;
                Base myBase = Util.getClosestBaseLocation(u.getValue().second.toPosition());
                MutablePair<Unit, Unit> minerals = gameState.fortressSpecialBLs.get(myBase);
                Area scvArea = gameState.bwem.getMap().getArea(chosen.getTilePosition());
                if (!u.getValue().second.equals(new TilePosition(7, 118))) {
                    if (scvArea != null && scvArea.equals(myBase.getArea())) {
                        if (chosen.getDistance(minerals.first) > 3 * 32) {
                            chosen.move(u.getValue().second.toPosition());
                            continue;
                        }
                        if (minerals.second.isVisible()) {
                            chosen.gather(minerals.second);
                            continue;
                        }
                    }
                    if (minerals.second.isVisible()) {
                        chosen.gather(minerals.second);
                        continue;
                    }
                    if (minerals.first.isVisible()) {
                        chosen.gather(minerals.first);
                    }
                } else { // Weird logic :/
                    if (scvArea != null && scvArea.equals(myBase.getArea())) {
                        if (chosen.getDistance(minerals.first) > 3 * 32) {
                            chosen.move(u.getValue().second.toPosition());
                            continue;
                        } else {
                            chosen.gather(minerals.second);
                            continue;
                        }
                    }
                    chosen.gather(minerals.first);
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






