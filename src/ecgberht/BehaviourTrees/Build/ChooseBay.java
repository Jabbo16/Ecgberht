package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.EngineeringBay;

import ecgberht.Modules.MacroManager;

public class ChooseBay extends BrainAction {

    private final boolean urgentOnly;

    public ChooseBay(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseBay(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean airOrCloak = IntelligenceAgency.enemyHasAirOrCloakedThreats();
            int existingBays = Util.countBuildingAll(UnitType.Terran_Engineering_Bay);
            if (urgentOnly) {
                if (!airOrCloak || existingBays > 0) return BrainStatus.FAILURE;
            }
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (!airOrCloak) {
                if (gameState.macro.shouldDelayNonEssentialTech(ctx)) return BrainStatus.FAILURE;
                if (gameState.getArmySize() < gameState.getStrat().armyForBay) return BrainStatus.FAILURE;
                if (gameState.getStrat().name.contains("BioMech") && gameState.CCs.size() < 2) return BrainStatus.FAILURE;
            }
            if (existingBays >= 1 && !gameState.macro.shouldBuildSecondBay(ctx)) {
                return BrainStatus.FAILURE;
            }
            if (Util.countUnitTypeSelf(UnitType.Terran_Engineering_Bay) < gameState.getStrat().numBays) {
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Engineering_Bay) return BrainStatus.FAILURE;
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof EngineeringBay) return BrainStatus.FAILURE;
                }
                gameState.chosenToBuild = UnitType.Terran_Engineering_Bay;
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






