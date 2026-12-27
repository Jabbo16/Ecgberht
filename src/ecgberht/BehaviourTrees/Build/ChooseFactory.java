package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.Agents.WorkerScoutAgent;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Player;
import bwapi.TechType;
import bwapi.UnitType;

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

    /**
     * Pure helper: allows building an urgent first Factory (bypassing numRaxForFac) against
     * Lurkers in BioMech*, or against Lurkers / Spire-Mutalisk threats in FullBio/FullBioFE once
     * Academy is started and enough gas is banked to follow up with Starport/Vessel or Tanks.
     */
    public static boolean shouldBuildUrgentTechFactory(
            String stratName,
            int totalFac,
            int totalAcademies,
            boolean enemyHasLurker,
            boolean enemyHasAirThreat,
            int availGas) {
        if (totalFac > 0 || totalAcademies <= 0 || stratName == null) return false;
        if (stratName.contains("BioMech")) {
            return enemyHasLurker;
        }
        if ("FullBio".equals(stratName) || "FullBioFE".equals(stratName)) {
            if (enemyHasAirThreat && availGas >= 200) return true;
            return enemyHasLurker && availGas >= 150;
        }
        return false;
    }

    @Override
    public BrainStatus execute() {
        try {
            String strat = gameState.getStrat().name;
            int totalFac = Util.countBuildingAll(UnitType.Terran_Factory);
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            boolean urgentDtFactory = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar) && totalFac == 0;
            boolean enemyHasLurker = IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg)
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush;
            boolean enemyHasAirThreat = IntelligenceAgency.enemyHasType(
                    UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire, UnitType.Zerg_Mutalisk)
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.MutaliskRush;
            boolean urgentLurkerOrAirFactory = shouldBuildUrgentTechFactory(
                    strat,
                    totalFac,
                    Util.countBuildingAll(UnitType.Terran_Academy),
                    enemyHasLurker,
                    enemyHasAirThreat,
                    ctx.availGas);
            boolean urgentSpecialFactory = urgentDtFactory || urgentLurkerOrAirFactory;
            if (urgentOnly) {
                // While the Zealot rush is live, Marines come first and the macro tree builds this Factory
                boolean holdForZealotRush = ctx.isBioMech && ctx.enemyIsRushing
                        && ctx.enemyStrat == IntelligenceAgency.EnemyStrats.ZealotRush;
                if (!urgentSpecialFactory && (totalFac > 0 || holdForZealotRush
                        || !gameState.macro.isFactoryOpeningStrategy(strat))) {
                    return BrainStatus.FAILURE;
                }
            }
            // The Bunker needs its 4 Marines before a second Factory
            if (totalFac > 0 && IntelligenceAgency.isBioPushComing() && Util.countUnitTypeSelf(UnitType.Terran_Marine) < 4) {
                return BrainStatus.FAILURE;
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






