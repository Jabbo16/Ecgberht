package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.Bunker;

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
        for (Bunker b : gameState.tech.DBs.keySet()) {
            if (b != null && b.exists() && b.getPosition().getDistance(natChokePos) <= 384.0) return true;
        }
        for (Building b : gameState.eco.workerTask.values()) {
            if (b instanceof Bunker && b.exists() && b.getPosition().getDistance(natChokePos) <= 384.0) return true;
        }
        for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Bunker && w.second != null
                    && w.second.toPosition().getDistance(natChokePos) <= 384.0) return true;
        }
        return false;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.getGame().getBWMap().mapHash().equals("6f5295624a7e3887470f3f2e14727b1411321a67")) {
                return BrainStatus.FAILURE;
            }
            boolean wantBunker = needBunker() || gameState.getStrat().bunker
                    || IntelligenceAgency.enemyIsRushing() || gameState.learningManager.isNaughty();
            int totalBunkers = Util.countBuildingAll(UnitType.Terran_Bunker);
            boolean needFirst = totalBunkers == 0;
            boolean needForwardNat = shouldBuildForwardNaturalBunker(
                    totalBunkers, gameState.CCs.size(), gameState.isGoingToExpand(),
                    gameState.naturalChoke != null, hasBunkerNearNatural());
            if (wantBunker && gameState.tech.MBs.size() >= 1 && (needFirst || needForwardNat)) {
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

    private boolean needBunker() {
        return gameState.enemyRace == Race.Zerg && !gameState.getStrat().name.equals("ProxyBBS")
                && !gameState.getStrat().name.equals("ProxyEightRax") && !gameState.getStrat().name.equals("TwoPortWraith");
    }
}






