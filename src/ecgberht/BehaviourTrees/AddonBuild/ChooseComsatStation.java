package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Academy;
import org.openbw.bwapi4j.unit.CommandCenter;
import org.openbw.bwapi4j.unit.ResearchingFacility;

public class ChooseComsatStation extends BrainAction {

    private final boolean urgentOnly;

    public ChooseComsatStation(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseComsatStation(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean urgentDetection = IntelligenceAgency.enemyHasAirOrCloakedThreats()
                    || IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Protoss_Dark_Templar);
            if (urgentOnly) {
                boolean hasAnyComsat = !gameState.tech.CSs.isEmpty()
                        || gameState.CCs.values().stream().anyMatch(c -> c.getAddon() != null || c.isBuildingAddon());
                if (hasAnyComsat || (!urgentDetection && Util.countUnitTypeSelf(UnitType.Terran_SCV) < 16)) {
                    gameState.tech.chosenBuildingAddon = null;
                    gameState.chosenAddon = null;
                    return BrainStatus.FAILURE;
                }
            }
            if (!urgentDetection && gameState.macro.shouldSaveGasForCriticalTech(gameState)) {
                gameState.tech.chosenBuildingAddon = null;
                gameState.chosenAddon = null;
                return BrainStatus.FAILURE;
            }
            if (!gameState.CCs.isEmpty()) {
                for (CommandCenter c : gameState.CCs.values()) {
                    if (!c.isTraining() && !c.isBuildingAddon() && c.getAddon() == null) {
                        for (ResearchingFacility u : gameState.tech.UBs) {
                            if (u instanceof Academy) {
                                gameState.tech.chosenBuildingAddon = c;
                                gameState.chosenAddon = UnitType.Terran_Comsat_Station;
                                return BrainStatus.SUCCESS;
                            }
                        }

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






