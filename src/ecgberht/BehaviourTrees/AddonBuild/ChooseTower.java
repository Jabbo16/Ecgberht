package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.brain.*;

import ecgberht.BehaviourTrees.Build.ChoosePosition;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Starport;

public class ChooseTower extends BrainAction {

    private final boolean urgentOnly;

    public ChooseTower(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseTower(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * In pure Wraith openings (TwoPortWraith), only one Control Tower is needed to research
     * Cloaking Field; building a 2nd tower pauses Wraith production on the second Starport.
     */
    public static boolean shouldBuildAnotherControlTower(
            String stratName,
            int existingOrBuildingTowers,
            boolean hasScienceFacility) {
        if (existingOrBuildingTowers <= 0) return true;
        if ("TwoPortWraith".equals(stratName) && !hasScienceFacility) {
            return false;
        }
        return true;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (urgentOnly) {
                boolean hasAnyTower = gameState.tech.Ps.stream().anyMatch(p -> p.getAddon() != null || p.isBuildingAddon());
                if (hasAnyTower) {
                    gameState.tech.chosenBuildingAddon = null;
                    gameState.chosenAddon = null;
                    return BrainStatus.FAILURE;
                }
            }
            int existingOrBuildingTowers = (int) gameState.tech.Ps.stream()
                    .filter(p -> p != null && p.exists() && (p.getAddon() != null || p.isBuildingAddon()))
                    .count();
            boolean hasScience = ecgberht.Util.Util.countBuildingAll(UnitType.Terran_Science_Facility) > 0;
            if (!shouldBuildAnotherControlTower(
                    gameState.getStrat() != null ? gameState.getStrat().name : "",
                    existingOrBuildingTowers,
                    hasScience)) {
                gameState.tech.chosenBuildingAddon = null;
                gameState.chosenAddon = null;
                return BrainStatus.FAILURE;
            }
            boolean urgentDtTower = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar)
                    && existingOrBuildingTowers == 0;
            if (gameState.macro.needsControlTower(gameState)
                    && (urgentDtTower || !gameState.macro.shouldSaveGasForCriticalTech(gameState))) {
                for (Starport c : gameState.tech.Ps) {
                    if (c.exists() && !c.isFlying() && !c.isTraining() && !c.isBuildingAddon() && c.getAddon() == null) {
                        org.openbw.bwapi4j.TilePosition addonTile = new org.openbw.bwapi4j.TilePosition(
                                c.getTilePosition().getX() + c.getType().tileWidth(),
                                c.getTilePosition().getY() + c.getType().tileHeight() - 2);
                        if (!gameState.getGame().canBuildHere(addonTile, UnitType.Terran_Control_Tower)) continue;
                        if (!ChoosePosition.isTileSafeFromEnemyGround(gameState, addonTile, UnitType.Terran_Control_Tower)) continue;
                        gameState.tech.chosenBuildingAddon = c;
                        gameState.chosenAddon = UnitType.Terran_Control_Tower;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            gameState.tech.chosenBuildingAddon = null;
            gameState.chosenAddon = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






