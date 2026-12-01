package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.brain.*;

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
            boolean urgentDtTower = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar)
                    && gameState.tech.Ps.stream().noneMatch(p -> p.getAddon() != null || p.isBuildingAddon());
            if (gameState.macro.needsControlTower(gameState)
                    && (urgentDtTower || !gameState.macro.shouldSaveGasForCriticalTech(gameState))) {
                for (Starport c : gameState.tech.Ps) {
                    if (!c.isTraining() && !c.isBuildingAddon() && c.getAddon() == null) {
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






