package ecgberht.BehaviourTrees.Upgrade;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.unit.ControlTower;
import org.openbw.bwapi4j.unit.ResearchingFacility;

public class ChooseWraithCloak extends BrainAction {

    public ChooseWraithCloak(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Pure gate preventing BioMech/BioMechFE from wasting 150m/150g (and Control Tower demand)
     * on Cloaking Field when 0-1 Wraiths exist.
     */
    public static boolean shouldResearchCloakingField(
            String stratName, int wraithCount, int wraithsTrained, boolean isIslandMap) {
        if (isIslandMap || "TwoPortWraith".equals(stratName) || "PlasmaWraithHell".equals(stratName)) {
            return true;
        }
        return Math.max(wraithCount, wraithsTrained) >= 2;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.isEmpty()) return BrainStatus.FAILURE;
            String stratName = gameState.getStrat() != null ? gameState.getStrat().name : "";
            int wraithCount = ecgberht.Util.Util.countUnitTypeSelf(org.openbw.bwapi4j.type.UnitType.Terran_Wraith);
            if (!shouldResearchCloakingField(stratName, wraithCount, gameState.mil.wraithsTrained, !gameState.islandBases.isEmpty())) {
                return BrainStatus.FAILURE;
            }
            for (ResearchingFacility u : gameState.tech.UBs) {
                if (!(u instanceof ControlTower)) continue;
                if (!gameState.getPlayer().hasResearched(TechType.Cloaking_Field) && u.canResearch(TechType.Cloaking_Field) && !u.isResearching() && !u.isUpgrading()) {
                    gameState.tech.chosenUnitUpgrader = u;
                    gameState.chosenResearch = TechType.Cloaking_Field;
                    return BrainStatus.SUCCESS;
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






