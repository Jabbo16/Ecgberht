package ecgberht.BehaviourTrees.Scouting;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.BaseLocationComparator;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.unit.PlayerUnit;
import org.openbw.bwapi4j.unit.Worker;

import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

public class CheckEnemyBaseVisible extends BrainAction {

    public CheckEnemyBaseVisible(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenScout == null || gameState.getIH().enemy() == null) return BrainStatus.FAILURE;
            List<PlayerUnit> enemies = gameState.getGame().getUnits(gameState.getIH().enemy());
            if (!enemies.isEmpty()) {
                for (UnitInfo u : gameState.unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType.isBuilding()).collect(Collectors.toSet())) {
                    if (Util.broodWarDistance(gameState.chosenScout.getPosition(), u.lastPosition) <= 500) {
                        gameState.enemyMainBase = Util.getClosestBaseLocation(u.lastPosition);
                        gameState.scoutSLs = new HashSet<>();
                        if (!gameState.getStrat().name.equals("PlasmaWraithHell") && gameState.chosenScout instanceof Worker) {
                            gameState.chosenHarasser = (Worker) gameState.chosenScout;
                        }
                        gameState.chosenScout = null;
                        Util.sendText("!");
                        gameState.playSound("gearthere.mp3");
                        if (gameState.enemyStartBase == null && gameState.enemyMainBase != null) {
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





