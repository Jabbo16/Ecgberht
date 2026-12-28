package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Position;
import bwapi.Race;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseBunker extends BrainAction {

    public ChooseBunker(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Allows building a forward natural Bunker when we have expanded (or are expanding)
     * and our only existing Bunker is stranded back in the main base.
     */
    public static boolean shouldBuildForwardNaturalBunker(
            int totalBunkers,
            int completedCCs,
            boolean isGoingToExpand,
            boolean hasNaturalChoke,
            boolean hasBunkerNearNatural) {
        if (totalBunkers != 1 || !hasNaturalChoke || hasBunkerNearNatural) return false;
        return completedCCs >= 2 || isGoingToExpand;
    }

    private boolean hasBunkerNearNatural() {
        if (gameState.naturalChoke == null) return false;
        Position natChokePos = gameState.naturalChoke.getCenter().toPosition();
        for (Unit b : gameState.tech.DBs.keySet()) {
            if (b != null && b.exists() && b.getPosition().getApproxDistance(natChokePos) <= 384.0) return true;
        }
        for (Unit b : gameState.eco.workerTask.values()) {
            if (b.getType() == UnitType.Terran_Bunker && b.exists() && b.getPosition().getApproxDistance(natChokePos) <= 384.0) return true;
        }
        for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Bunker && w.second != null
                    && w.second.toPosition().getApproxDistance(natChokePos) <= 384.0) return true;
        }
        return false;
    }

    public static boolean shouldBuildBunkerNow(
            boolean openingActive,
            boolean emergencyNeedBunker,
            boolean stratWantsBunker) {
        return openingActive ? emergencyNeedBunker : (emergencyNeedBunker || stratWantsBunker);
    }

    /**
     * Skip building an empty Bunker past 03:30 when we have no bio units to garrison it
     * (e.g., right after losing a fight or exiting a proxy with 0 Marines at home) so those
     * 100 minerals go into Barracks / Marines instead of an undefended shell.
     */
    public static boolean shouldSkipEmptyBunker(
            int frameCount,
            int friendlyBioCount,
            boolean isEarlyZerglingRush) {
        if (isEarlyZerglingRush && frameCount < 24 * 240) return false;
        return frameCount >= 24 * 210 && friendlyBioCount == 0;
    }

    // Marine rushes arrive from 03:02, and a Bunker that is not finished by then only costs SCVs
    private static final int RUSH_BUNKER_LAST_FRAME = 24 * 165;

    public static boolean isTooLateForRushBunker(boolean marineRush, int bunkers, int frame) {
        return marineRush && bunkers < 1 && frame >= RUSH_BUNKER_LAST_FRAME && frame < 24 * 210;
    }

    public static boolean shouldBuildRushBunkerFirst(boolean marineRush, int barracks, int depots, int bunkers, int frame) {
        return marineRush && barracks >= 1 && depots >= 1 && bunkers < 1 && frame < RUSH_BUNKER_LAST_FRAME;
    }

    private static final int BUILDER_WALK_FRAMES = 24 * 6;

    /** Against an early Pool the SCV walks while the Barracks finishes. */
    public static boolean canSendBuilder(int completedBarracks, boolean earlyPool, int framesToBarracks) {
        return completedBarracks >= 1 || earlyPool && framesToBarracks <= BUILDER_WALK_FRAMES;
    }

    private int framesToBarracks() {
        Unit barracks = gameState.firstBarracks();
        return barracks == null ? Integer.MAX_VALUE : barracks.getRemainingBuildTime();
    }

    static boolean isRushBunkerPending(GameState gameState, int barracks) {
        return !isMapWithoutBunkers(gameState) && shouldBuildRushBunkerFirst(
                isMarineRush(), barracks,
                Util.countBuildingAll(UnitType.Terran_Supply_Depot),
                Util.countBuildingAll(UnitType.Terran_Bunker), gameState.frameCount);
    }

    private static boolean isMarineRush() {
        return IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.MarineRush;
    }

    private static boolean isMapWithoutBunkers(GameState gameState) {
        return gameState.getGame().mapHash().equals("6f5295624a7e3887470f3f2e14727b1411321a67");
    }

    @Override
    public BrainStatus execute() {
        try {
            if (isMapWithoutBunkers(gameState) || isTooLateForRushBunker(
                    isMarineRush(), Util.countBuildingAll(UnitType.Terran_Bunker), gameState.frameCount)) {
                return BrainStatus.FAILURE;
            }
            if (gameState.isOpeningWaitingForMarine()) return BrainStatus.FAILURE;
            int friendlyBio = Util.countUnitTypeSelf(UnitType.Terran_Marine)
                    + Util.countUnitTypeSelf(UnitType.Terran_Firebat);
            boolean earlyPoolRush = gameState.learningManager.isNaughty()
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.EarlyPool
                    || IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.NinePool;
            if (shouldSkipEmptyBunker(gameState.frameCount, friendlyBio, earlyPoolRush)) {
                return BrainStatus.FAILURE;
            }
            boolean emergencyBunker = needBunker() || isNaturalAtRisk()
                    || IntelligenceAgency.enemyIsRushing()
                    || gameState.learningManager.isNaughty()
                    || ecgberht.Modules.MacroManager.isUnderRealBaseAttack(gameState);
            boolean wantBunker = gameState.wantsNexusBunker() || shouldBuildBunkerNow(
                    gameState.isOpeningActive(), emergencyBunker, gameState.getStrat().bunker);
            int totalBunkers = Util.countBuildingAll(UnitType.Terran_Bunker);
            boolean needFirst = totalBunkers == 0;
            boolean needForwardNat = shouldBuildForwardNaturalBunker(
                    totalBunkers, gameState.CCs.size(), gameState.isGoingToExpand(),
                    gameState.naturalChoke != null, hasBunkerNearNatural());
            if (wantBunker && (needFirst || needForwardNat)
                    && canSendBuilder(gameState.tech.MBs.size(),
                    earlyPoolRush && gameState.enemyRace == Race.Zerg, framesToBarracks())) {
                gameState.chosenToBuild = UnitType.Terran_Bunker;
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private boolean isNaturalAtRisk() {
        // Other plans place the Bunker in the main until the Command Center finishes
        boolean natural = gameState.CCs.size() > 1 || gameState.getStrat().isFastExpandOpening()
                && Util.countBuildingAll(UnitType.Terran_Command_Center) > 1;
        // The Bunker must not delay the first Tank, which stops the Vultures that run past it
        boolean hasTank = gameState.countMyUnits(UnitType.Terran_Siege_Tank_Tank_Mode, false)
                + gameState.countMyUnits(UnitType.Terran_Siege_Tank_Siege_Mode, false) > 0;
        return gameState.enemyRace == Race.Terran && natural && hasTank && gameState.isRivalPressing();
    }

    private boolean needBunker() {
        return gameState.enemyRace == Race.Zerg && !gameState.getStrat().name.equals("ProxyBBS")
                && !gameState.getStrat().name.equals("ProxyEightRax") && !gameState.getStrat().name.equals("TwoPortWraith");
    }
}






