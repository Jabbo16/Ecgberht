package ecgberht.BehaviourTrees.Recollection;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Unit;

import java.util.Map.Entry;

public class CollectGas extends BrainAction {

    public CollectGas(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.getPlayer().gas() >= 400 * Math.max(1, gameState.CCs.size()) || gameState.savesForFirstBase()) return BrainStatus.FAILURE;
            Unit chosen = gameState.chosenWorker;
            if (!gameState.eco.refineriesAssigned.isEmpty()) {
                Unit closestGeyser = null;
                int workerGas = gameState.getStrat().workerGas == 0 ? 3 : gameState.getStrat().workerGas;
                bwem.Area workerArea = gameState.bwem.getMap().getArea(chosen.getTilePosition());
                if (workerArea == null) workerArea = gameState.bwem.getMap().getNearestArea(chosen.getTilePosition());
                for (Entry<Unit, Integer> g : gameState.eco.refineriesAssigned.entrySet()) {
                    bwem.Area geyserArea = gameState.bwem.getMap().getArea(g.getKey().getTilePosition());
                    if (geyserArea == null) geyserArea = gameState.bwem.getMap().getNearestArea(g.getKey().getTilePosition());
                    if (workerArea != null && geyserArea != null && !workerArea.isAccessibleFrom(geyserArea))
                        continue;
                    if ((closestGeyser == null || chosen.getDistance(g.getKey()) < chosen.getDistance(closestGeyser)) && g.getValue() < workerGas && gameState.eco.mining > 3) {
                        closestGeyser = g.getKey();
                    }
                }
                if (closestGeyser != null) {
                    if (chosen.gather(closestGeyser, false)) {
                        Integer aux = gameState.eco.refineriesAssigned.get(closestGeyser);
                        aux++;
                        gameState.eco.refineriesAssigned.put(closestGeyser, aux);
                        gameState.workerIdle.remove(chosen);
                        gameState.eco.workerGas.put(chosen, closestGeyser);
                        gameState.chosenWorker = null;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






