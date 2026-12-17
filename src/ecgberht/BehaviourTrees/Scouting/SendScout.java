package ecgberht.BehaviourTrees.Scouting;
import ecgberht.brain.*;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.unit.MobileUnit;
import org.openbw.bwapi4j.unit.Worker;

import java.util.ArrayList;
import java.util.List;

public class SendScout extends BrainAction {

    public SendScout(String name, GameState gh) {
        super(name, gh);
    }

    public static boolean shouldKeepScouting(boolean hasEnemyMainBase, int remainingScoutStartLocations) {
        // CheckVisibleBase sets enemyMainBase once only 1 start location remains, while keeping it in
        // scoutSLs until scouted/visible so the scout still finishes walking there.
        return remainingScoutStartLocations > 0 && (!hasEnemyMainBase || remainingScoutStartLocations == 1);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (shouldKeepScouting(gameState.enemyMainBase != null, gameState.scoutSLs.size())) {
                List<Base> aux = new ArrayList<>();
                for (Base b : gameState.scoutSLs) {
                    if (gameState.fortressSpecialBLs.containsKey(b)) continue;
                    if (gameState.getStrat().name.equals("PlasmaWraithHell")) {
                        ecgberht.Util.UtilMicro.move((MobileUnit) gameState.chosenScout, b.getLocation().toPosition());
                        return BrainStatus.SUCCESS;
                    } else if (Util.isConnected(b.getLocation(), gameState.chosenScout.getTilePosition())) {
                        boolean moved = gameState.chosenScout instanceof Worker
                                ? ecgberht.Util.UtilMicro.moveSCV((Worker) gameState.chosenScout, b.getLocation().toPosition())
                                : true;
                        if (!(gameState.chosenScout instanceof Worker)) {
                            ecgberht.Util.UtilMicro.move((MobileUnit) gameState.chosenScout, b.getLocation().toPosition());
                        }
                        if (moved) {
                            return BrainStatus.SUCCESS;
                        }
                    } else aux.add(b);
                }
                gameState.scoutSLs.removeAll(aux);
            }
            if (gameState.getStrat().name.equals("PlasmaWraithHell")) {
                ((MobileUnit) gameState.chosenScout).stop(false);
                gameState.chosenScout = null;
                return BrainStatus.FAILURE;
            }
            gameState.workerIdle.add((Worker) gameState.chosenScout);
            ((MobileUnit) gameState.chosenScout).stop(false);
            gameState.chosenScout = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






