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

    /**
     * Allows a first Starport on 1 base against urgent cloak/air threats or in late-game
     * gas surplus (>= 08:00 and >= 250 gas) so 1-base containment cannot lock out Starport tech.
     */
    public static boolean shouldAllowOneBaseStarport(
            int totalPort,
            boolean urgentCloakOrAirThreat,
            int frameCount,
            int availGas) {
        if (totalPort > 0) return false;
        return urgentCloakOrAirThreat || (frameCount >= 24 * 60 * 8 && availGas >= 250);
    }

    @Override
    public BrainStatus execute() {
        try {
            Strategy strategy = gameState.getStrat();
            String strat = strategy.name;
            int totalPort = Util.countBuildingAll(UnitType.Terran_Starport);
            boolean urgentDtPort = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar) && totalPort == 0;
            boolean urgentCloakOrAirThreat = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar,
                    UnitType.Protoss_Stargate,
                    UnitType.Protoss_Carrier,
                    UnitType.Protoss_Arbiter,
                    UnitType.Zerg_Lurker,
                    UnitType.Zerg_Lurker_Egg,
                    UnitType.Zerg_Spire,
                    UnitType.Zerg_Greater_Spire,
                    UnitType.Zerg_Mutalisk)
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.MutaliskRush;
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            boolean allowOneBasePort = shouldAllowOneBaseStarport(
                    totalPort, urgentCloakOrAirThreat, gameState.frameCount, ctx.availGas);
            boolean urgentThreatPort = urgentCloakOrAirThreat && totalPort == 0;
            if (urgentOnly) {
                if (!urgentThreatPort && (!gameState.macro.isAirOpeningStrategy(strat) || totalPort >= 2)) {
                    return BrainStatus.FAILURE;
                }
            }
            if (!(allowOneBasePort && totalPort == 0)
                    && (strat.equals("FullMech") || strat.equals("MechGreedyFE") || strategy.isMechStrategy())) {
                if (!"OneOneOne".equals(strat) && Util.getNumberCCs() < 2) return BrainStatus.FAILURE;
                Player self = gameState.getPlayer();
                if (totalPort >= 1 &&
                        !self.isResearching(TechType.Tank_Siege_Mode) && !self.hasResearched(TechType.Tank_Siege_Mode)) {
                    return BrainStatus.FAILURE;
                }
            }
            if (gameState.tech.MBs.isEmpty()
                    || gameState.tech.Fs.isEmpty()
                    || (!urgentDtPort && gameState.tech.Fs.size() < Math.max(1, gameState.getStrat().numFacForPort))
                    || (!allowOneBasePort && gameState.getStrat().numCCForPort > Util.getNumberCCs())
                    || (totalPort > 0 && gameState.getStrat().portPerCC == 0)) {
                return BrainStatus.FAILURE;
            }
            if (!urgentOnly && !urgentThreatPort && gameState.macro.shouldDelayNonEssentialTech(ctx)) {
                return BrainStatus.FAILURE;
            }
            if (urgentThreatPort) {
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






