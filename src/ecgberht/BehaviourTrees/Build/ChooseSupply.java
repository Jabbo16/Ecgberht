package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.SupplyDepot;

public class ChooseSupply extends BrainAction {

    public ChooseSupply(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Pure supply-depot trigger using BWAPI doubled supply values (1 SCV/Marine = 2, 1 Tank = 4, 1 Depot = 16).
     * Accounts for Command Centers, active production buildings, and already-planned/building Depots
     * so we avoid the recurring 10/10, 18/18, 26/26, 34/34 early supply blocks.
     */
    public static boolean shouldBuildSupplyDepot(
            int supplyUsed,
            int supplyTotal,
            int inProgressDepots,
            int numCCs,
            int numBarracks,
            int numFactories,
            int numStarports,
            int minerals,
            boolean isGoingToExpand) {
        if (supplyTotal >= 400) return false;
        int prodBuffer = Math.max(1, numCCs) * 4
                + numBarracks * 4
                + numFactories * 6
                + numStarports * 6;
        int requiredBuffer = Math.min(32, Math.max(4, prodBuffer));
        int maxSupplyDepots = 1;
        if (minerals >= 800) maxSupplyDepots = 4;
        else if ((minerals >= 400 && !isGoingToExpand) || (requiredBuffer >= 20 && !isGoingToExpand)) {
            maxSupplyDepots = 2;
        }
        if (inProgressDepots >= maxSupplyDepots) return false;
        int effectiveFree = (supplyTotal - supplyUsed) + inProgressDepots * 16;
        return effectiveFree <= requiredBuffer;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.getPlayer().supplyTotal() >= 400) return BrainStatus.FAILURE;
            String strat = gameState.getStrat().name;
            if (strat.equals("ProxyBBS") && Util.countBuildingAll(UnitType.Terran_Barracks) < 2) return BrainStatus.FAILURE;
            if (strat.equals("ProxyEightRax") && Util.countBuildingAll(UnitType.Terran_Barracks) < 1)
                return BrainStatus.FAILURE;
            if (gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg
                    && Util.countBuildingAll(UnitType.Terran_Barracks) < 1) {
                return BrainStatus.FAILURE;
            }
            if (gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg
                    && Util.countBuildingAll(UnitType.Terran_Barracks) == 1
                    && Util.countBuildingAll(UnitType.Terran_Supply_Depot) > 0
                    && Util.countBuildingAll(UnitType.Terran_Bunker) < 1) {
                return BrainStatus.FAILURE;
            }
            int workerDepots = (int) (gameState.eco.workerBuild.values().stream()
                    .filter(u -> u.first == UnitType.Terran_Supply_Depot).count()
                    + gameState.eco.workerTask.values().stream().filter(u -> u instanceof SupplyDepot).count());
            int incompleteDepots = Math.max(0,
                    Util.countBuildingAll(UnitType.Terran_Supply_Depot) - gameState.SBs.size());
            int inProgressDepots = Math.max(workerDepots, incompleteDepots);
            if (shouldBuildSupplyDepot(
                    gameState.getPlayer().supplyUsed(),
                    gameState.getPlayer().supplyTotal(),
                    inProgressDepots,
                    Math.max(1, gameState.CCs.size()),
                    gameState.tech.MBs.size(),
                    gameState.tech.Fs.size(),
                    gameState.tech.Ps.size(),
                    gameState.getCash().first,
                    gameState.isGoingToExpand())) {
                gameState.chosenToBuild = UnitType.Terran_Supply_Depot;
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
