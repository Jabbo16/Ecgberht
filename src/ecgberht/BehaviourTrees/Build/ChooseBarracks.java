package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.Factory;

import ecgberht.Modules.MacroManager;

public class ChooseBarracks extends BrainAction {

    private final boolean urgentOnly;

    public ChooseBarracks(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseBarracks(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * When we have transitioned out of a proxy opener into a standard strategy, do not let a
     * stranded mid-map proxy Barracks count as a home Barracks; build our 1st home Barracks urgently.
     */
    public static int countEffectiveBarracks(int totalRax, int strandedProxyRax, boolean isProxyStrategy) {
        if (isProxyStrategy) return totalRax;
        return Math.max(0, totalRax - Math.max(0, strandedProxyRax));
    }

    private int countStrandedProxyBarracks() {
        if (gameState.getStrat().proxy) return 0;
        org.openbw.bwapi4j.Position mainPos = (gameState.mainCC != null && gameState.mainCC.first != null)
                ? gameState.mainCC.first.getLocation().toPosition()
                : gameState.getPlayer().getStartLocation().toPosition();
        int stranded = 0;
        for (Barracks b : gameState.tech.MBs) {
            if (b == null || !b.exists()) continue;
            // Flying/agent-controlled scouting Barracks (e.g. FullMech floating spotter) are NOT stranded proxies!
            if (b.isFlying() || gameState.mil.agents.containsKey(b)) continue;
            bwem.Area area = (gameState.bwem != null && gameState.bwem.getMap() != null)
                    ? gameState.bwem.getMap().getArea(b.getTilePosition()) : null;
            boolean inMainOrNat = area != null && (area.equals(gameState.naturalArea)
                    || (gameState.mainCC != null && gameState.mainCC.first != null
                            && area.equals(gameState.mainCC.first.getArea())));
            if (!inMainOrNat && b.getPosition().getDistance(mainPos) > 1200.0) {
                stranded++;
            }
        }
        return stranded;
    }

    /**
     * 14CC delays its first Barracks until the 2nd Command Center is started, EXCEPT when
     * expansion is blocked by a real attack/rush or has failed to start past 03:00 (preventing
     * a permanent 0-Barracks / 1-CC deadlock).
     */
    public static boolean shouldDelayBarracksFor14CC(
            String stratName,
            int totalCommandCenters,
            boolean underAttack,
            boolean enemyIsRushing,
            int frameCount) {
        return shouldDelayBarracksFor14CC(stratName, totalCommandCenters, underAttack, enemyIsRushing, frameCount, false);
    }

    public static boolean shouldDelayBarracksFor14CC(
            String stratName,
            int totalCommandCenters,
            boolean underAttack,
            boolean enemyIsRushing,
            int frameCount,
            boolean ccRecentlyCancelled) {
        if (!"14CC".equals(stratName) || totalCommandCenters >= 2) return false;
        if (underAttack || enemyIsRushing || ccRecentlyCancelled) return false;
        return frameCount < 24 * 60 * 3;
    }

    /** The completed 1st Barracks lets the Bunker go first; the 2nd Barracks then precedes Academy and Factory. */
    public static boolean needsSecondBarracksVsZealotRush(
            boolean zealotRush, int completedRax, int totalRax, int raxPerCC) {
        return zealotRush && completedRax == 1 && totalRax == 1 && raxPerCC >= 2;
    }

    @Override
    public BrainStatus execute() {
        try {
            String strat = gameState.getStrat().name;
            int rawTotalRax = Util.countBuildingAll(UnitType.Terran_Barracks);
            int totalRax = countEffectiveBarracks(rawTotalRax, countStrandedProxyBarracks(), gameState.getStrat().proxy);
            if (urgentOnly) {
                if (needsSecondBarracksVsZealotRush(
                        IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.ZealotRush,
                        gameState.tech.MBs.size(), rawTotalRax, gameState.getStrat().raxPerCC)) {
                    gameState.chosenToBuild = UnitType.Terran_Barracks;
                    return BrainStatus.SUCCESS;
                }
                boolean isUrgentCount = totalRax == 0 || ("ProxyBBS".equals(strat) && rawTotalRax < 2);
                if (!isUrgentCount) return BrainStatus.FAILURE;
            }
            if ((strat.equals("BioGreedyFE") || strat.equals("MechGreedyFE") || strat.equals("BioMechGreedyFE")) &&
                    Util.countBuildingAll(UnitType.Terran_Command_Center) == 1 &&
                    totalRax > 1 &&
                    gameState.frameCount <= 24 * 240) {
                return BrainStatus.FAILURE;
            }
            if ("14CC".equals(strat) && shouldDelayBarracksFor14CC(
                    strat,
                    Util.countBuildingAll(UnitType.Terran_Command_Center),
                    gameState.macro.buildContext(gameState).underAttack,
                    ecgberht.IntelligenceAgency.enemyIsRushing(),
                    gameState.frameCount,
                    gameState.frameCount - gameState.lastCancelledCCFrame < 24 * 90)) {
                return BrainStatus.FAILURE;
            }
            if (!gameState.getStrat().techToResearch.contains(TechType.Stim_Packs) && gameState.getStrat().raxPerCC == 1
                    && totalRax > 0) {
                return BrainStatus.FAILURE;
            }
            if (gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg
                    && IntelligenceAgency.enemyIsRushing()
                    && totalRax == 1
                    && Util.countBuildingAll(UnitType.Terran_Bunker) < 1) {
                return BrainStatus.FAILURE;
            }
            if (!strat.equals("ProxyBBS") && !strat.equals("ProxyEightRax")) {
                if (!gameState.tech.MBs.isEmpty() && totalRax == gameState.getStrat().numRaxForAca && Util.countBuildingAll(UnitType.Terran_Academy) == 0) {
                    return BrainStatus.FAILURE;
                }
                if (totalRax == gameState.getStrat().numRaxForAca && Util.countBuildingAll(UnitType.Terran_Refinery) == 0) {
                    return BrainStatus.FAILURE;
                }
            } else if (gameState.getPlayer().supplyUsed() < 16) return BrainStatus.FAILURE;
            if (gameState.getStrat().buildUnits.contains(UnitType.Terran_Factory)) {
                int count = 0;
                boolean found = false;
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Barracks) count++;
                    if (w.first == UnitType.Terran_Factory) found = true;
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof Barracks) count++;
                    if (w instanceof Factory) found = true;
                }
                if (!gameState.tech.Fs.isEmpty()) found = true;
                if (count + Math.max(0, totalRax - count) > gameState.getStrat().numRaxForFac && !found) return BrainStatus.FAILURE;
            }
            if (Util.countBuildingAll(UnitType.Terran_Academy) == 0 && totalRax >= 2 && !strat.equals("ProxyBBS")) {
                return BrainStatus.FAILURE;
            }
            int strategyMax = gameState.getStrat().raxPerCC * Util.getNumberCCs();
            MacroManager.MacroContext ctx = gameState.macro.buildContext(gameState);
            if (gameState.macro.shouldBuildDuplicateBarracks(ctx, totalRax, strategyMax)) {
                gameState.chosenToBuild = UnitType.Terran_Barracks;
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






