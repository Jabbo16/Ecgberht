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

    /**
     * Prevents urgent Science Facility rebuilds from starving unit production and feeding SCVs
     * while cloaked/air enemies are actively attacking our base.
     */
    public static boolean shouldAllowUrgentScienceFacility(
            boolean urgentCloakThreat,
            boolean underAttack,
            int availMinerals,
            int myArmySize) {
        if (!urgentCloakThreat) return false;
        if (underAttack && (availMinerals < 350 || myArmySize < 12)) return false;
        return true;
    }

    /**
     * Gas-aware urgent Science Facility check so a player contained on 1 base by Lurkers/DTs
     * can still tech to Science Vessel once enough minerals and gas are banked.
     */
    public static boolean shouldAllowUrgentScienceFacility(
            boolean urgentCloakThreat,
            boolean underAttack,
            int availMinerals,
            int availGas,
            int myArmySize) {
        if (!urgentCloakThreat) return false;
        if (!underAttack) return true;
        if (availMinerals >= 350 && availGas >= 250) return true;
        if (availMinerals >= 200 && availGas >= 200 && myArmySize >= 8) return true;
        return availMinerals >= 350 && myArmySize >= 12;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean urgentDtScience = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives,
                    UnitType.Protoss_Arbiter, UnitType.Protoss_Arbiter_Tribunal,
                    UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg,
                    UnitType.Zerg_Hive, UnitType.Zerg_Defiler_Mound, UnitType.Zerg_Defiler);
            ecgberht.Modules.MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (urgentOnly && !shouldAllowUrgentScienceFacility(
                    urgentDtScience,
                    ctx.underAttack,
                    ctx.availMinerals,
                    ctx.availGas,
                    ctx.myArmySize)) {
                return BrainStatus.FAILURE;
            }
            if (gameState.tech.MBs.isEmpty() || gameState.tech.Fs.isEmpty() || gameState.tech.Ps.isEmpty()
                    || (!urgentDtScience && gameState.getStrat().numCCForScience > Util.getNumberCCs())) {
                return BrainStatus.FAILURE;
            }
            if (!urgentOnly && gameState.macro.shouldDelayNonEssentialTech(ctx)) {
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






