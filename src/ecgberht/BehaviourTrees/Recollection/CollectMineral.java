package ecgberht.BehaviourTrees.Recollection;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Unit;

import java.util.Map.Entry;

public class CollectMineral extends BrainAction {

    public CollectMineral(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            Unit chosen = gameState.chosenWorker;
            if (!gameState.eco.mineralsAssigned.isEmpty()) {
                Unit closestMineral = null;
                int workerPerPatch = 2;
                if (gameState.eco.workerMining.size() < 7) workerPerPatch = 1;
                bwem.Area workerArea = gameState.bwem.getMap().getArea(chosen.getTilePosition());
                if (workerArea == null) workerArea = gameState.bwem.getMap().getNearestArea(chosen.getTilePosition());
                for (Entry<Unit, Integer> m : gameState.eco.mineralsAssigned.entrySet()) {
                    bwem.Area mineralArea = gameState.bwem.getMap().getArea(m.getKey().getInitialTilePosition());
                    if (mineralArea == null) mineralArea = gameState.bwem.getMap().getNearestArea(m.getKey().getInitialTilePosition());
                    if (workerArea != null && mineralArea != null && !workerArea.isAccessibleFrom(mineralArea))
                        continue;
                    if ((closestMineral == null || chosen.getDistance(m.getKey()) < chosen.getDistance(closestMineral))
                            && m.getValue() < workerPerPatch) {
                        closestMineral = m.getKey();
                    }
                }
                if (closestMineral == null) {
                    for (Entry<Unit, Integer> m : gameState.eco.mineralsAssigned.entrySet()) {
                        bwem.Area mineralArea = gameState.bwem.getMap().getArea(m.getKey().getInitialTilePosition());
                        if (mineralArea == null) mineralArea = gameState.bwem.getMap().getNearestArea(m.getKey().getInitialTilePosition());
                        if (workerArea != null && mineralArea != null && !workerArea.isAccessibleFrom(mineralArea))
                            continue;
                        if (closestMineral == null || chosen.getDistance(m.getKey()) < chosen.getDistance(closestMineral)) {
                            closestMineral = m.getKey();
                        }
                    }
                }
                if (closestMineral != null && chosen.gather(closestMineral, false)) {
                    gameState.eco.mineralsAssigned.put(closestMineral, gameState.eco.mineralsAssigned.get(closestMineral) + 1);
                    gameState.eco.workerMining.put(chosen, closestMineral);
                    gameState.workerIdle.remove(chosen);
                    gameState.chosenWorker = null;
                    gameState.eco.mining++;
                    return BrainStatus.SUCCESS;
                }
            }
            if (chosen != null) {
                gameState.workerIdle.remove(chosen);
                gameState.workerIdle.add(chosen);
                gameState.chosenWorker = null;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






