package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;

public class ChooseScience extends BrainAction {

    private final boolean urgentOnly;

    public ChooseScience(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseScience(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean urgentDtScience = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives,
                    UnitType.Protoss_Arbiter, UnitType.Protoss_Arbiter_Tribunal,
                    UnitType.Zerg_Lurker, UnitType.Zerg_Defiler);
            if (urgentOnly && !urgentDtScience) {
                return BrainStatus.FAILURE;
            }
            if (gameState.tech.MBs.isEmpty() || gameState.tech.Fs.isEmpty() || gameState.tech.Ps.isEmpty()
                    || (!urgentDtScience && gameState.getStrat().numCCForScience > Util.getNumberCCs())) {
                return BrainStatus.FAILURE;
            }
            if (!urgentOnly && !urgentDtScience
                    && gameState.macro.shouldDelayNonEssentialTech(gameState.macro.buildContext(gameState))) {
                return BrainStatus.FAILURE;
            }
            if (Util.countBuildingAll(UnitType.Terran_Science_Facility) == 0) {
                gameState.chosenToBuild = UnitType.Terran_Science_Facility;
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






