package ecgberht.BehaviourTrees.Upgrade;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Race;
import bwapi.TechType;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseVultureMines extends BrainAction {

    public ChooseVultureMines(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * In TvT mech openings or vs Lurkers, always research Tank Siege Mode before Spider Mines
     * on a single Machine Shop so we don't fall behind in tank siege line control or Lurker range.
     */
    public static boolean shouldDelayMinesForSiegeMode(
            Race enemyRace,
            boolean stratWantsSiege,
            boolean siegeResearched,
            boolean siegeResearching,
            int machineShopCount) {
        return shouldDelayMinesForSiegeMode(
                enemyRace, stratWantsSiege, siegeResearched, siegeResearching, machineShopCount, false);
    }

    public static boolean shouldDelayMinesForSiegeMode(
            Race enemyRace,
            boolean stratWantsSiege,
            boolean siegeResearched,
            boolean siegeResearching,
            int machineShopCount,
            boolean enemyHasLurkers) {
        if (enemyRace != Race.Terran && !enemyHasLurkers) return false;
        if (!stratWantsSiege || siegeResearched || siegeResearching) return false;
        return machineShopCount < 2;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.isEmpty()
                    || gameState.getPlayer().hasResearched(TechType.Spider_Mines)
                    || gameState.getPlayer().isResearching(TechType.Spider_Mines)) {
                return BrainStatus.FAILURE;
            }
            int machineShops = 0;
            for (Unit u : gameState.tech.UBs) {
                if (u.getType() == UnitType.Terran_Machine_Shop && u.exists() && u.isCompleted()) machineShops++;
            }
            boolean enemyHasLurkers = ecgberht.IntelligenceAgency.getEnemyStrat() == ecgberht.IntelligenceAgency.EnemyStrats.LurkerRush
                    || ecgberht.IntelligenceAgency.enemyHasType(
                            UnitType.Zerg_Lurker,
                            UnitType.Zerg_Lurker_Egg);
            if (shouldDelayMinesForSiegeMode(
                    gameState.enemyRace,
                    gameState.getStrat().techToResearch.contains(TechType.Tank_Siege_Mode),
                    gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                    gameState.getPlayer().isResearching(TechType.Tank_Siege_Mode),
                    machineShops,
                    enemyHasLurkers)) {
                return BrainStatus.FAILURE;
            }
            for (Unit u : gameState.tech.UBs) {
                if (u.getType() != UnitType.Terran_Machine_Shop) continue;
                if (!gameState.getPlayer().hasResearched(TechType.Spider_Mines) && u.canResearch(TechType.Spider_Mines) && !u.isResearching() && !u.isUpgrading()) {
                    gameState.tech.chosenUnitUpgrader = u;
                    gameState.chosenResearch = TechType.Spider_Mines;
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






