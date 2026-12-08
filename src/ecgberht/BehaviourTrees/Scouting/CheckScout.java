package ecgberht.BehaviourTrees.Scouting;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.type.UnitType;

public class CheckScout extends BrainAction {

    public CheckScout(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Pure SCV scout launch timing check:
     * - 2-player maps: wait for first Supply Depot (standard ~8-9 SCVs).
     * - 3-4 player maps: wait until we actually have >= 7 SCVs (never pull a worker at frame 7 / 4 SCVs).
     */
    public static boolean shouldLaunchScvScout(
            int mapSize,
            int scvCount,
            int supplyDepots,
            boolean hasEnemyMainBase,
            boolean hasScoutAlready,
            boolean hasScoutSLs) {
        if (hasScoutAlready || hasEnemyMainBase || !hasScoutSLs) return false;
        if (mapSize == 2 && supplyDepots == 0) return false;
        return scvCount >= 7;
    }

    @Override
    public BrainStatus execute() {
        try {
            String strat = gameState.getStrat().name;
            if (strat.equals("PlasmaWraithHell")) {
                if (gameState.sqManager.squads.isEmpty()) return BrainStatus.FAILURE;
                return BrainStatus.SUCCESS;
            }
            if ((strat.equals("ProxyBBS") || strat.equals("ProxyEightRax")) && gameState.mapSize == 2) {
                for (Base b : gameState.SLs) {
                    if (gameState.mainCC != null && b.equals(gameState.mainCC.first)) continue;
                    gameState.enemyMainBase = b;
                    return BrainStatus.FAILURE;
                }
            }
            if (shouldLaunchScvScout(
                    gameState.mapSize,
                    Util.countUnitTypeSelf(UnitType.Terran_SCV),
                    Util.countUnitTypeSelf(UnitType.Terran_Supply_Depot),
                    gameState.enemyMainBase != null,
                    gameState.chosenScout != null,
                    !gameState.scoutSLs.isEmpty())) {
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






