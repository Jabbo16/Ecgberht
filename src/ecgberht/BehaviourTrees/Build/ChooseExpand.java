package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.CommandCenter;
import org.openbw.bwapi4j.unit.SiegeTank;

import ecgberht.Modules.MacroManager;

public class ChooseExpand extends BrainAction {

    private final boolean urgentOnly;

    public ChooseExpand(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseExpand(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            String strat = gameState.getStrat().name;
            if (strat.equals("ProxyBBS") || strat.equals("ProxyEightRax") || ((strat.equals("JoyORush") || strat.equals("TheNitekat")) && gameState.getCash().first <= 550))
                return BrainStatus.FAILURE;
            if (strat.equals("FullMech") && (gameState.mil.myArmy.stream().noneMatch(u -> u.unit instanceof SiegeTank) || !gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode)) && gameState.firstExpand)
                return BrainStatus.FAILURE;
            for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                if (w.first == UnitType.Terran_Command_Center) return BrainStatus.FAILURE;
            }
            for (Building w : gameState.eco.workerTask.values()) {
                if (w instanceof CommandCenter) return BrainStatus.FAILURE;
            }
            if (strat.equals("PlasmaWraithHell") && Util.countUnitTypeSelf(UnitType.Terran_Command_Center) > 2) {
                return BrainStatus.FAILURE;
            }
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            boolean isUrgentFastExpand = gameState.CCs.size() == 1 && !ctx.underAttack && !ctx.enemyIsRushing && (
                    gameState.iReallyWantToExpand
                            || (strat.equals("14CC") && gameState.supplyMan.getSupplyUsed() >= 28)
                            || ((strat.equals("BioGreedyFE") || strat.equals("MechGreedyFE")
                            || strat.equals("BioMechGreedyFE") || strat.equals("PlasmaWraithHell"))
                            && !gameState.tech.MBs.isEmpty())
            );
            if (urgentOnly) {
                if (isUrgentFastExpand) {
                    gameState.chosenToBuild = UnitType.Terran_Command_Center;
                    return BrainStatus.SUCCESS;
                }
                return BrainStatus.FAILURE;
            }
            if (isUrgentFastExpand) {
                gameState.chosenToBuild = UnitType.Terran_Command_Center;
                return BrainStatus.SUCCESS;
            }
            int effectiveArmyReq = gameState.macro.effectiveArmyForExpand(ctx, gameState.getStrat().armyForExpand);
            if (ctx.posture == MacroManager.MacroPosture.EMERGENCY_DEFENSE && ctx.availMinerals < 650) {
                return BrainStatus.FAILURE;
            }
            if (gameState.iReallyWantToExpand || (ctx.availMinerals >= 550 && gameState.getArmySize() >= effectiveArmyReq)) {
                gameState.chosenToBuild = UnitType.Terran_Command_Center;
                return BrainStatus.SUCCESS;
            }
            int workers = gameState.workerIdle.size();
            for (Integer wt : gameState.eco.mineralsAssigned.values()) workers += wt;
            if (gameState.eco.mineralsAssigned.size() * 2 <= workers - 1 &&
                    gameState.getArmySize() >= effectiveArmyReq) {
                gameState.chosenToBuild = UnitType.Terran_Command_Center;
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






