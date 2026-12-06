package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Modules.MacroManager;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.EngineeringBay;

public class ChooseBay extends BrainAction {

    private final boolean urgentOnly;

    public ChooseBay(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseBay(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * In non-proxy TvZ, start Engineering Bay proactively around 04:00 (or once Lair is scouted /
     * Academy is up after 03:30) so Missile Turrets are ready before 05:00-05:30 2-Hatch Mutalisks.
     */
    public static boolean needsProactiveTvZBay(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            boolean hasAcademy,
            boolean enemyHasLair) {
        if (enemyRace != Race.Zerg || isProxy) return false;
        if (enemyHasLair) return true;
        if (hasAcademy && frameCount >= 24 * 210) return true;
        return frameCount >= 24 * 240;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean airOrCloak = IntelligenceAgency.enemyHasAirOrCloakedThreats();
            boolean hasAcademy = Util.countBuildingAll(UnitType.Terran_Academy) > 0;
            boolean enemyHasLair = IntelligenceAgency.enemyHasType(UnitType.Zerg_Lair, UnitType.Zerg_Spire);
            boolean proactiveTvZ = needsProactiveTvZBay(
                    gameState.enemyRace, gameState.getStrat().proxy, gameState.frameCount, hasAcademy, enemyHasLair);
            boolean urgentNeed = airOrCloak || proactiveTvZ;
            int existingBays = Util.countBuildingAll(UnitType.Terran_Engineering_Bay);
            if (urgentOnly) {
                if (!urgentNeed || existingBays > 0) return BrainStatus.FAILURE;
            }
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (!urgentNeed) {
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
