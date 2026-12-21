package ecgberht.BehaviourTrees.Scouting;

import bwem.Base;
import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.BaseLocationComparator;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;

public class CheckVisibleBase extends BrainAction {

    public CheckVisibleBase(String name, GameState gh) {
        super(name, gh);
    }

    public static boolean isStartBaseEffectivelyScouted(
            boolean centerTileVisible,
            double scoutDistPx,
            int enemyBuildingsNearBase) {
        return centerTileVisible || (scoutDistPx <= 220.0 && enemyBuildingsNearBase > 0);
    }

    public static boolean shouldRemoveScoutStartLocation(
            boolean centerTileVisible,
            double scoutDistPx,
            int enemyBuildingsNearBase,
            int remainingStartLocations) {
        if (!isStartBaseEffectivelyScouted(centerTileVisible, scoutDistPx, enemyBuildingsNearBase)) {
            return false;
        }
        return remainingStartLocations > 1 || enemyBuildingsNearBase > 0 || scoutDistPx <= 280.0;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenScout == null) return BrainStatus.FAILURE;
            if (gameState.scoutSLs.size() == 1 && gameState.enemyMainBase == null) {
                gameState.enemyMainBase = gameState.scoutSLs.iterator().next();
                gameState.enemyBLs.clear();
                gameState.enemyBLs.addAll(gameState.BLs);
                gameState.enemyBLs.sort(new BaseLocationComparator(gameState.enemyMainBase));
                if (gameState.firstScout) {
                    gameState.enemyStartBase = gameState.enemyMainBase;
                    gameState.enemyMainArea = gameState.enemyStartBase.getArea();
                    if (gameState.enemyBLs.size() > 1) {
                        gameState.enemyNaturalBase = gameState.enemyBLs.get(1);
                        gameState.enemyNaturalArea = gameState.enemyNaturalBase.getArea();
                    }
                }
            }
            if (!gameState.scoutSLs.isEmpty()) {
                int remainingStartLocations = gameState.scoutSLs.size();
                for (Base b : gameState.scoutSLs) {
                    boolean centerTileVisible = gameState.getGame().getBWMap().isVisible(b.getLocation());
                    double scoutDistPx = gameState.chosenScout.getDistance(b.getCenter());
                    int enemyBuildingsNearBase = 0;
                    for (UnitInfo u : gameState.unitStorage.getEnemyUnitsWithValidPosition()) {
                        if (u.unitType == null || !u.unitType.isBuilding()) continue;
                        if (u.lastPosition.getDistance(b.getCenter()) <= 500.0) {
                            enemyBuildingsNearBase++;
                        }
                    }
                    if (shouldRemoveScoutStartLocation(
                            centerTileVisible, scoutDistPx, enemyBuildingsNearBase, remainingStartLocations)) {
                        gameState.scoutSLs.remove(b);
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






