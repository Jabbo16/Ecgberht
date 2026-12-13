package ecgberht.BehaviourTrees.Harass;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.SCV;
import org.openbw.bwapi4j.unit.Unit;

public class ChooseBuilderToHarass extends BrainAction {

    public ChooseBuilderToHarass(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.enemyRace != Race.Terran || gameState.enemyMainBase == null) return BrainStatus.FAILURE;
            bwem.Area enemyMainArea = gameState.bwem.getMap().getArea(gameState.enemyMainBase.getLocation());
            Unit aux = null;
            for (UnitInfo ui : gameState.unitStorage.getVisibleEnemyUnits()) {
                if (ui.unitType != UnitType.Terran_SCV || !(ui.unit instanceof SCV)) continue;
                SCV scv = (SCV) ui.unit;
                if (!scv.isConstructing() || ui.tileposition == null) continue;
                bwem.Area uArea = gameState.bwem.getMap().getArea(ui.tileposition);
                if (uArea != null && uArea.equals(enemyMainArea)) {
                    if (scv.getBuildType().canProduce()) {
                        gameState.chosenUnitToHarass = scv;
                        return BrainStatus.SUCCESS;
                    }
                    aux = scv;
                }
            }
            if (aux != null) {
                gameState.chosenUnitToHarass = aux;
                return BrainStatus.SUCCESS;
            }
            gameState.chosenUnitToHarass = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






