package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.Agents.WorkerScoutAgent;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Player;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;

import ecgberht.Modules.MacroManager;

public class ChooseFactory extends BrainAction {

    private final boolean urgentOnly;

    public ChooseFactory(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseFactory(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            String strat = gameState.getStrat().name;
            int totalFac = Util.countBuildingAll(UnitType.Terran_Factory);
            boolean urgentDtFactory = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar) && totalFac == 0;
            boolean urgentLurkerFactory = totalFac == 0
                    && strat.contains("BioMech")
                    && Util.countBuildingAll(UnitType.Terran_Academy) > 0
                    && (IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg)
                            || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush);
            boolean urgentSpecialFactory = urgentDtFactory || urgentLurkerFactory;
            if (urgentOnly) {
                if (!urgentSpecialFactory && (totalFac > 0 || !gameState.macro.isFactoryOpeningStrategy(strat))) {
                    return BrainStatus.FAILURE;
                }
            }
            if (strat.equals("FullMech") || strat.equals("MechGreedyFE")) {
                Player self = gameState.getPlayer();
                if (totalFac > 1 &&
                        !self.isResearching(TechType.Tank_Siege_Mode) && !self.hasResearched(TechType.Tank_Siege_Mode)) {
                    return BrainStatus.FAILURE;
                }
            }
            if (gameState.tech.MBs.isEmpty()
                    || (!urgentSpecialFactory && gameState.getStrat().numRaxForFac > Util.countBuildingAll(UnitType.Terran_Barracks))
                    || (totalFac > 0 && gameState.getStrat().facPerCC == 0)) {
                return BrainStatus.FAILURE;
            }
            if (urgentSpecialFactory) {
                gameState.chosenToBuild = UnitType.Terran_Factory;
                return BrainStatus.SUCCESS;
            }
            if (totalFac == 0 && gameState.getStrat().facPerCC == 0) {
                if (!urgentOnly && gameState.macro.shouldDelayNonEssentialTech(gameState.macro.buildContext(gameState))) {
                    return BrainStatus.FAILURE;
                }
                gameState.chosenToBuild = UnitType.Terran_Factory;
                return BrainStatus.SUCCESS;
            }
            int strategyMax = gameState.getStrat().facPerCC * Util.getNumberCCs();
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (gameState.macro.shouldBuildDuplicateFactory(ctx, totalFac, strategyMax)) {
                if (strat.equals("TwoPortWraith") && gameState.naughtySCV != null && gameState.tech.Fs.isEmpty() && gameState.proxyBuilding == null) {
                    WorkerScoutAgent w = (WorkerScoutAgent) gameState.mil.agents.get(gameState.naughtySCV);
                    if (w != null && w.statusToString().equals("Proxying")) {
                        gameState.chosenToBuild = UnitType.None;
                        return BrainStatus.SUCCESS;
                    }
                }
                gameState.chosenToBuild = UnitType.Terran_Factory;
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






