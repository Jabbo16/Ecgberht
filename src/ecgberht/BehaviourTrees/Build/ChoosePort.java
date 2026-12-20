package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Strategy;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Player;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;

import ecgberht.Modules.MacroManager;

public class ChoosePort extends BrainAction {

    private final boolean urgentOnly;

    public ChoosePort(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChoosePort(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            Strategy strategy = gameState.getStrat();
            String strat = strategy.name;
            int totalPort = Util.countBuildingAll(UnitType.Terran_Starport);
            boolean urgentDtPort = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar) && totalPort == 0;
            if (urgentOnly) {
                if (!urgentDtPort && (!gameState.macro.isAirOpeningStrategy(strat) || totalPort >= 2)) {
                    return BrainStatus.FAILURE;
                }
            }
            if (!urgentDtPort && (strat.equals("FullMech") || strat.equals("MechGreedyFE") || strategy.isMechStrategy())) {
                if (!"OneOneOne".equals(strat) && Util.getNumberCCs() < 2) return BrainStatus.FAILURE;
                Player self = gameState.getPlayer();
                if (totalPort >= 1 &&
                        !self.isResearching(TechType.Tank_Siege_Mode) && !self.hasResearched(TechType.Tank_Siege_Mode)) {
                    return BrainStatus.FAILURE;
                }
            }
            if (gameState.tech.MBs.isEmpty()
                    || gameState.tech.Fs.isEmpty()
                    || (!urgentDtPort && (gameState.tech.Fs.size() < Math.max(1, gameState.getStrat().numFacForPort)
                    || gameState.getStrat().numCCForPort > Util.getNumberCCs()))
                    || (totalPort > 0 && gameState.getStrat().portPerCC == 0)) {
                return BrainStatus.FAILURE;
            }
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (!urgentOnly && !urgentDtPort && gameState.macro.shouldDelayNonEssentialTech(ctx)) {
                return BrainStatus.FAILURE;
            }
            if (urgentDtPort) {
                gameState.chosenToBuild = UnitType.Terran_Starport;
                return BrainStatus.SUCCESS;
            }
            if (totalPort == 0 && gameState.getStrat().portPerCC == 0) {
                gameState.chosenToBuild = UnitType.Terran_Starport;
                return BrainStatus.SUCCESS;
            }
            int strategyMax = gameState.getStrat().portPerCC * Util.getNumberCCs();
            if (gameState.macro.shouldBuildDuplicateStarport(ctx, totalPort, strategyMax)) {
                gameState.chosenToBuild = UnitType.Terran_Starport;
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






