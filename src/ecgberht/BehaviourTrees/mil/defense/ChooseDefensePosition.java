package ecgberht.BehaviourTrees.mil.defense;

import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.UnitType;

public class ChooseDefensePosition extends BrainAction {

    public ChooseDefensePosition(String name, GameState gh) {
        super(name, gh);
    }

    private Position getDefensePosition() {
        if (gameState.mil.defendPosition != null) return gameState.mil.defendPosition;
        if (gameState.initDefensePosition != null)
            return gameState.initDefensePosition.toPosition();
        if (gameState.mainChoke != null)
            return gameState.mainChoke.getCenter().toPosition();
        return gameState.getPlayer().getStartLocation().toPosition();
    }

    private Position chooseDefensePosition() {
        Position chosen = null;
        double maxScore = 0;
        Position defOrigin = getDefensePosition();
        for (UnitInfo ui : gameState.enemyInBase) {
            if (ui == null) continue;
            Position pos = (ui.visible && ui.position != null) ? ui.position : ui.lastPosition;
            if (pos == null || !gameState.getGame().getBWMap().isValidPosition(pos)) continue;
            double influence = getScore(ui);
            double dist = Util.getGroundDistance(defOrigin, pos);
            if (dist == Integer.MAX_VALUE) {
                if (ui.flying) {
                    dist = Util.broodWarDistance(defOrigin, pos);
                } else {
                    continue;
                }
            }
            double score = influence / Math.max(1.0, 2.5 * dist);
            if (score > maxScore) {
                chosen = pos;
                maxScore = score;
            }
        }
        return chosen;
    }

    private double getScore(UnitInfo ui) {
        UnitType type = ui.unitType;
        if (type == null || type == UnitType.None || type == UnitType.Unknown) return 1;
        if ((type.isBuilding() && type.canAttack()) || type == UnitType.Terran_Bunker) return 6;
        else if (type.isBuilding()) return 5;
        else if (type.spaceProvided() > 0) return 4;
        else if (type.isWorker()) return 1;
        else if (type.isMechanical()) return 3;
        else if (type.isOrganic()) return 2;
        return 1;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.mil.defense) {
                Position chosenDefensePosition = chooseDefensePosition();
                if (chosenDefensePosition != null) {
                    gameState.mil.attackPosition = chosenDefensePosition;
                    return BrainStatus.SUCCESS;
                }
                gameState.mil.defense = false;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






