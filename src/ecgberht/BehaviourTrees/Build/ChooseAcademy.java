package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Strategy;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Academy;
import org.openbw.bwapi4j.unit.Building;

public class ChooseAcademy extends BrainAction {

    private final boolean urgentOnly;

    public ChooseAcademy(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseAcademy(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * In pure Mech strategies (FullMech / MechGreedyFE), Academy is only needed for ComSat Station.
     * Build it immediately against cloaked threats, otherwise wait until 2+ bases and 3+ Factories
     * (or 08:00 with 2+ Factories) so early 1-base/2-Factory Mech isn't slowed down by 150m+50m/50g.
     */
    public static boolean shouldBuildMechAcademy(
            int completedCCs,
            int completedFactories,
            int frameCount,
            boolean urgentCloakThreat) {
        if (urgentCloakThreat) return true;
        if (completedCCs >= 2 && completedFactories >= 3) return true;
        return frameCount >= 24 * 60 * 8 && completedFactories >= 2;
    }

    /**
     * Determines whether non-pure-mech strategies have enough production/tech prerequisites
     * to start an Academy. Normally waits for {@code numRaxForAca} Barracks, but in BioMech
     * allows building the Academy off 1 Barracks once a Factory is up or gas >= 100 is banked
     * (e.g. after pivoting from SiegeExpand / OneFacFE).
     */
    public static boolean hasBarracksForAcademy(
            String stratName,
            int totalBarracks,
            int numRaxForAca,
            int totalFactories,
            int availableGas) {
        if (totalBarracks >= numRaxForAca) return true;
        return stratName != null
                && stratName.contains("BioMech")
                && totalBarracks >= 1
                && (totalFactories >= 1 || availableGas >= 100);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (Util.countBuildingAll(UnitType.Terran_Refinery) == 0 || Util.countBuildingAll(UnitType.Terran_Academy) > 0) {
                return BrainStatus.FAILURE;
            }
            if (ChooseBunker.isRushBunkerPending(gameState, Util.countBuildingAll(UnitType.Terran_Barracks))) {
                return BrainStatus.FAILURE;
            }
            Strategy strat = gameState.getStrat();
            boolean urgentCloakThreat = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives, UnitType.Protoss_Arbiter,
                    UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg, UnitType.Terran_Wraith)
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush;
            if (urgentOnly && !strat.buildUnits.contains(UnitType.Terran_Academy) && !urgentCloakThreat) {
                return BrainStatus.FAILURE;
            }
            if (urgentOnly && (strat.name.equals("FullMech") || strat.name.equals("MechGreedyFE") || strat.isMechStrategy())
                    && !urgentCloakThreat) {
                return BrainStatus.FAILURE;
            }
            if (strat.name.equals("FullMech") || strat.name.equals("MechGreedyFE") || strat.isMechStrategy()) {
                if (shouldBuildMechAcademy(
                        gameState.CCs.size(),
                        gameState.tech.Fs.size(),
                        gameState.frameCount,
                        urgentCloakThreat)) {
                    gameState.chosenToBuild = UnitType.Terran_Academy;
                    return BrainStatus.SUCCESS;
                } else return BrainStatus.FAILURE;
            }
            int totalRax = Util.countBuildingAll(UnitType.Terran_Barracks);
            int totalFac = Util.countBuildingAll(UnitType.Terran_Factory);
            int availGas = gameState.macro != null
                    ? gameState.macro.getAvailableGas(gameState)
                    : Math.max(0, gameState.getPlayer().gas() - gameState.eco.deltaCash.second);
            if (hasBarracksForAcademy(strat.name, totalRax, strat.numRaxForAca, totalFac, availGas)) {
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Academy) return BrainStatus.FAILURE;
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof Academy) return BrainStatus.FAILURE;
                }
                gameState.chosenToBuild = UnitType.Terran_Academy;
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






