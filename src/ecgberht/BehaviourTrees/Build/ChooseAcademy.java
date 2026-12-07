package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Strategy;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Academy;
import org.openbw.bwapi4j.unit.Building;

public class ChooseAcademy extends BrainAction {

    private final boolean urgentOnly;

    public ChooseAcademy(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseAcademy(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (Util.countBuildingAll(UnitType.Terran_Refinery) == 0 || Util.countBuildingAll(UnitType.Terran_Academy) > 0) {
                return BrainStatus.FAILURE;
            }
            Strategy strat = gameState.getStrat();
            boolean urgentCloakThreat = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar)
                    || IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker)
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush;
            if (urgentOnly && !strat.buildUnits.contains(UnitType.Terran_Academy) && !urgentCloakThreat) {
                return BrainStatus.FAILURE;
            }
            if (urgentOnly && (strat.name.equals("FullMech") || strat.name.equals("MechGreedyFE"))
                    && !urgentCloakThreat) {
                return BrainStatus.FAILURE;
            }
            if (strat.name.equals("FullMech") || strat.name.equals("MechGreedyFE")) {
                if (gameState.tech.Fs.size() >= strat.facPerCC || urgentCloakThreat) {
                    gameState.chosenToBuild = UnitType.Terran_Academy;
                    return BrainStatus.SUCCESS;
                } else return BrainStatus.FAILURE;
            }
            if (Util.countBuildingAll(UnitType.Terran_Barracks) >= gameState.getStrat().numRaxForAca) {
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Academy) return BrainStatus.FAILURE;
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof Academy) return BrainStatus.FAILURE;
                }
                gameState.chosenToBuild = UnitType.Terran_Academy;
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






