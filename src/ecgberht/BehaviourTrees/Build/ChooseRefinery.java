package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.Refinery;
import org.openbw.bwapi4j.unit.VespeneGeyser;

import java.util.Map.Entry;

public class ChooseRefinery extends BrainAction {

    private final boolean urgentOnly;

    public ChooseRefinery(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseRefinery(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * Pure gate deciding whether we have reached the timing to start our first Refinery:
     * normally waits for the strategy's supply threshold, except past 03:30 in non-proxy play
     * (e.g. right after transitioning out of a proxy or holding an early rush at low supply).
     */
    public static boolean reachedFirstRefineryTiming(
            int supplyUsed,
            int supplyForFirstRefinery,
            int frameCount,
            boolean isProxy,
            int existingRefineries) {
        if (supplyUsed >= supplyForFirstRefinery) return true;
        return existingRefineries == 0 && !isProxy && frameCount >= 24 * 210;
    }

    @Override
    public BrainStatus execute() {
        try {
            int existingRefineries = Util.countBuildingAll(UnitType.Terran_Refinery);
            if (urgentOnly && existingRefineries > 0) {
                return BrainStatus.FAILURE;
            }
            String strat = gameState.getStrat().name;
            if (!reachedFirstRefineryTiming(
                    gameState.getPlayer().supplyUsed(),
                    gameState.getStrat().supplyForFirstRefinery,
                    gameState.frameCount,
                    gameState.getStrat().proxy,
                    existingRefineries)
                    || gameState.getCash().second >= 300 * Math.max(1, gameState.CCs.size())) {
                return BrainStatus.FAILURE;
            }
            if ((strat.equals("BioGreedyFE") || strat.equals("FullBio") || strat.equals("FullBioFE"))
                    && gameState.getCash().second >= 150 * Math.max(1, gameState.CCs.size())) {
                return BrainStatus.FAILURE;
            }
            if (gameState.getStrat().techToResearch.contains(TechType.Tank_Siege_Mode) && gameState.getCash().second >= 250 * Math.max(1, gameState.CCs.size())) {
                return BrainStatus.FAILURE;
            }
            if (gameState.eco.refineriesAssigned.size() == 1) {
                boolean found = false;
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Barracks) {
                        found = true;
                        break;
                    }
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof Barracks) {
                        found = true;
                        break;
                    }
                }
                if (gameState.tech.MBs.isEmpty() && !found) return BrainStatus.FAILURE;
            }
            int count = 0;
            VespeneGeyser geyser = null;
            for (Entry<VespeneGeyser, Boolean> r : gameState.vespeneGeysers.entrySet()) {
                if (r.getValue()) {
                    count++;
                } else geyser = r.getKey();
            }
            if (count == gameState.vespeneGeysers.size()) return BrainStatus.FAILURE;
            for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                if (w.first == UnitType.Terran_Refinery) return BrainStatus.FAILURE;
            }
            for (Building w : gameState.eco.workerTask.values()) {
                if (w instanceof Refinery && geyser != null && w.getTilePosition().equals(geyser.getTilePosition()))
                    return BrainStatus.FAILURE;
            }
            if ((strat.equals("BioGreedyFE") || strat.equals("MechGreedyFE") || strat.equals("BioMechGreedyFE")) &&
                    !gameState.eco.refineriesAssigned.isEmpty()
                    && Util.getNumberCCs() <= 2 && Util.countUnitTypeSelf(UnitType.Terran_SCV) < 30) {
                return BrainStatus.FAILURE;
            }
            gameState.chosenToBuild = UnitType.Terran_Refinery;
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






