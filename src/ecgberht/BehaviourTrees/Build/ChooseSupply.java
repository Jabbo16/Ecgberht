package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Race;
import bwapi.UnitType;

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
        int requiredBuffer = Math.min(36, Math.max(4, prodBuffer));
        int maxSupplyDepots = 1;
        if (minerals >= 700) maxSupplyDepots = 4;
        else if (requiredBuffer >= 24 && minerals >= 300 && !isGoingToExpand) maxSupplyDepots = 3;
        else if ((minerals >= 350 && !isGoingToExpand) || (requiredBuffer >= 16 && !isGoingToExpand)) {
            maxSupplyDepots = 2;
        }
        if (inProgressDepots >= maxSupplyDepots) return false;
        int effectiveFree = (supplyTotal - supplyUsed) + inProgressDepots * 16;
        return effectiveFree <= requiredBuffer;
    }

    /**
     * Pure mineral-reservation gate used by Tier-1 training (ChooseNothingTrain):
     * prevents ChooseSCV/ChooseMarine from spending the last 50m right at 9/10 or 16/18 supply
     * before buildTree can queue the 100m Supply Depot (fixing 10/10 supply blocks seen in 10/10 traces).
     */
    public static boolean shouldReserveMineralsForDepot(
            int supplyUsed,
            int supplyTotal,
            int inProgressDepots,
            int numCCs,
            int numBarracks,
            int numFactories,
            int numStarports,
            int availMinerals,
            boolean skipForProxyOrNaughty,
            boolean underDefense) {
        if (supplyTotal >= 400 || skipForProxyOrNaughty) return false;
        if (availMinerals >= 100) return false;
        int freeNow = supplyTotal - supplyUsed;
        int effectiveFree = freeNow + inProgressDepots * 16;
        if (inProgressDepots > 0) {
            // Only reserve for a 2nd parallel depot when actively supply-blocked or 1 supply away with heavy production
            int prodBuffer = Math.max(1, numCCs) * 4 + numBarracks * 4 + numFactories * 6 + numStarports * 6;
            return !underDefense && prodBuffer >= 20 && freeNow <= 2 && inProgressDepots < 2;
        }
        // Under active defense, only reserve when 1 supply (2 half-supply) away from hard supply block
        if (underDefense) {
            return effectiveFree <= 2;
        }
        // At 8/10 (16/20, effectiveFree=4) or 15/18 (30/36, effectiveFree=6): hold 100m so Depot starts on time!
        int reserveThreshold = (supplyTotal <= 20) ? 4 : 6;
        return effectiveFree <= reserveThreshold;
    }

    /** The first Bunker goes before another Depot while 2 more Marines fit. */
    public static boolean bunkerGoesFirst(int barracks, int bunkers, int freeSupply) {
        return bunkers < 1 && (barracks == 1 || barracks > 1 && freeSupply >= 4);
    }

    public static boolean shouldDelaySupplyForProxyEightRax(
            int totalBarracks,
            int pendingBarracks,
            int supplyUsed) {
        return totalBarracks < 1 && pendingBarracks < 1 && supplyUsed < 18;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.getPlayer().supplyTotal() >= 400) return BrainStatus.FAILURE;
            String strat = gameState.getStrat().name;
            if (strat.equals("ProxyBBS") && Util.countBuildingAll(UnitType.Terran_Barracks) < 2) return BrainStatus.FAILURE;
            if (strat.equals("ProxyEightRax")) {
                int totalBarracks = Util.countUnitTypeSelf(UnitType.Terran_Barracks);
                int pendingBarracks = (int) gameState.eco.workerBuild.values().stream()
                        .filter(u -> u.first == UnitType.Terran_Barracks).count();
                if (shouldDelaySupplyForProxyEightRax(totalBarracks, pendingBarracks, gameState.getPlayer().supplyUsed())) {
                    return BrainStatus.FAILURE;
                }
            }
            boolean poolRushExpected = gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg
                    && IntelligenceAgency.enemyIsRushing();
            if (poolRushExpected && Util.countBuildingAll(UnitType.Terran_Barracks) < 1) {
                return BrainStatus.FAILURE;
            }
            if (poolRushExpected
                    && Util.countBuildingAll(UnitType.Terran_Supply_Depot) > 0
                    && bunkerGoesFirst(Util.countBuildingAll(UnitType.Terran_Barracks),
                    Util.countBuildingAll(UnitType.Terran_Bunker),
                    gameState.getPlayer().supplyTotal() - gameState.getPlayer().supplyUsed())) {
                return BrainStatus.FAILURE;
            }
            if (gameState.isOpeningWaitingForMarine()) return BrainStatus.FAILURE;
            // The Bunker needs a finished Barracks, and holding the Depot before that only blocks the supply
            if (ChooseBunker.isRushBunkerPending(gameState, gameState.tech.MBs.size())) return BrainStatus.FAILURE;
            int workerDepots = (int) (gameState.eco.workerBuild.values().stream()
                    .filter(u -> u.first == UnitType.Terran_Supply_Depot).count()
                    + gameState.eco.workerTask.values().stream().filter(u -> u.getType() == UnitType.Terran_Supply_Depot).count());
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
