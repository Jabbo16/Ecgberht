package ecgberht;

import bwem.Area;
import bwem.Base;
import bwem.Mineral;
import ecgberht.BehaviourTrees.Repair.CheckBuildingFlames;
import ecgberht.BehaviourTrees.Repair.ChooseRepairer;
import ecgberht.Strategies.*;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import bwapi.*;

import java.util.*;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static ecgberht.Ecgberht.getGs;

public class IntelligenceAgency {

    static Map<Player, TreeSet<UnitInfo>> enemyBases;
    private static final int RUSH_END_FRAME = 24 * 60 * 6;
    static final int BIO_PUSH_UNITS = 6;
    private static final double MAIN_EXPLORED_SHARE = 0.9;
    /** A Spawning Pool at 12 supply, the normal opening, starts at frame 2,184 and takes 1,200 frames. Early ones finish before 3,010. */
    private static final int NINE_POOL_LATEST_FINISH = 24 * 135;
    private static final int TWELVE_POOL_FIRST_ZERGLINGS = 24 * 158;
    private static int poolFinishFrame = -1;
    static Map<Player, HashSet<UnitType>> enemyTypes;
    private static Player mainEnemy;
    private static Set<Unit> enemyWorkers;
    private static List<Bullet> enemyBullets;
    private static List<Bullet> allyBullets;
    private static EnemyStrats enemyStrat = EnemyStrats.Unknown;
    private static EnemyStrats enemyOpening = EnemyStrats.Unknown;
    private static String startStrat = null;
    private static boolean exploredMinerals = false;
    private static Map<UnitType, Integer> mainEnemyUnitTypeAmount;
    private static Map<Unit, UnitType> trackedMainEnemyUnits;
    private static boolean cloakedThreats = false;
    private static final int DEFEND_NATURAL_SIM_FRAMES = 24 * 10;
    /** Distance that a Marine walks in the simulated time. */
    private static final int DEFENDER_REACH_PX = 4 * DEFEND_NATURAL_SIM_FRAMES;

    private static int getNumEnemyWorkers() {
        return enemyWorkers.size();
    }

    static String getStartStrat() {
        return startStrat;
    }

    static void setStartStrat(String strat) {
        startStrat = strat;
    }

    static void onStartIntelligenceAgency(Player enemy) {
        enemyBases = new HashMap<>();
        enemyTypes = new HashMap<>();
        mainEnemy = enemy;
        enemyWorkers = new TreeSet<>();
        enemyBullets = new ArrayList<>();
        allyBullets = new ArrayList<>();
        enemyStrat = EnemyStrats.Unknown;
        enemyOpening = EnemyStrats.Unknown;
        startStrat = null;
        exploredMinerals = false;
        mainEnemyUnitTypeAmount = new HashMap<>();
        trackedMainEnemyUnits = new HashMap<>();
        cloakedThreats = false;
        poolFinishFrame = -1;
    }

    public static EnemyStrats getEnemyStrat() {
        return enemyStrat;
    }

    public static void setEnemyStrat(EnemyStrats newEnemyStrat) {
        enemyStrat = newEnemyStrat;
    }

    /** The opening that the history stores, also when the enemy moves on to Mutalisks or Lurkers later. */
    static EnemyStrats getEnemyOpening() {
        return enemyOpening != EnemyStrats.Unknown ? enemyOpening : enemyStrat;
    }

    static void setMidGameStrat(EnemyStrats midGameStrat) {
        if (enemyOpening == EnemyStrats.Unknown) enemyOpening = enemyStrat;
        enemyStrat = midGameStrat;
    }

    /**
     * Returns the number of bases or resource depots that a {@link bwapi.Player} owns
     *
     * @param player Player to check
     * @return Number of bases
     */
    public static int countKnownEnemies(UnitType type) {
        return (int) getGs().unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType == type).count();
    }

    static boolean hasExpanded(Player player) {
        return enemyBases.containsKey(player) && hasExpanded(
                enemyBases.get(player).stream().map(u -> u.lastTileposition).collect(Collectors.toList()),
                getGs().getGame().getStartLocations());
    }

    /** The scout may see the natural and never the main base, so one depot away from the start positions is enough. */
    static boolean hasExpanded(List<TilePosition> depots, List<TilePosition> startLocations) {
        return depots.size() >= 2 || !startLocations.containsAll(depots);
    }

    public static int getNumEnemyBases(Player player) {
        if (enemyBases.containsKey(player)) return enemyBases.get(player).size();
        return 0;
    }

    /**
     * Updates visible bullets
     */
    static void updateBullets() {
        enemyBullets.clear();
        allyBullets.clear();
        for (Bullet b : getGs().getGame().getBullets()) {
            if (!b.exists()) continue;
            if (b.getPlayer() != null && getGs().getPlayer().isEnemy(b.getPlayer())) enemyBullets.add(b);
            else allyBullets.add(b);
        }
    }

    public static boolean enemyHasType(UnitType type) {
        for (Set<UnitType> known : enemyTypes.values()) {
            if (known.contains(type)) return true;
        }
        return false;
    }

    public static boolean playerHasType(Player player, UnitType type) {
        Set<UnitType> types = enemyTypes.get(player);
        return types != null && types.contains(type);
    }

    public static boolean enemyHasType(UnitType... types) {
        for (UnitType type : types) {
            if (enemyHasType(type)) return true;
        }
        return false;
    }

    public static boolean mainEnemyHasType(UnitType type) {
        if (mainEnemy == null || enemyTypes == null) return false;
        Set<UnitType> types = enemyTypes.get(mainEnemy);
        return types != null && types.contains(type);
    }

    public static boolean mainEnemyHasType(UnitType... types) {
        if (mainEnemy == null || enemyTypes == null) return false;
        Set<UnitType> known = enemyTypes.get(mainEnemy);
        return known != null && Arrays.stream(types).anyMatch(known::contains);
    }

    public static void printEnemyTypes() {
        for (Entry<Player, HashSet<UnitType>> entry : enemyTypes.entrySet()) {
            for (UnitType type : entry.getValue()) {
                System.out.println(entry.getKey() + ": " + type);
            }
        }
    }

    public static int getNumberEnemyType(UnitType type) {
        Integer number = mainEnemyUnitTypeAmount.get(type);
        return number == null ? 0 : number;
    }

    static void onShow(Unit unit, UnitType type) {
        Player player = unit.getPlayer();
        if (player != null && player.equals(mainEnemy)) {
            UnitType previousType = trackedMainEnemyUnits.get(unit);
            if (previousType == null) {
                trackedMainEnemyUnits.put(unit, type);
                mainEnemyUnitTypeAmount.merge(type, 1, Integer::sum);
            } else if (previousType != type) {
                Integer prevCount = mainEnemyUnitTypeAmount.get(previousType);
                if (prevCount != null) {
                    mainEnemyUnitTypeAmount.put(previousType, Math.max(0, prevCount - 1));
                }
                trackedMainEnemyUnits.put(unit, type);
                mainEnemyUnitTypeAmount.merge(type, 1, Integer::sum);
            }
        }
        if (unit.getType().isWorker()) enemyWorkers.add(unit);
        // Bases
        if (type.isResourceDepot() && player != null && enemyBases.containsKey(player)) {
            UnitInfo uInfo = getGs().unitStorage.getEnemyUnits().get(unit);
            if (uInfo != null) {
                if (enemyBases.get(player).contains(uInfo)) return;
                for (Base b : getGs().BLs) {
                    if (b.getLocation().equals(unit.getTilePosition())) {
                        enemyBases.get(player).add(uInfo);
                        break;
                    }
                }
            }
        }
        if (player == null || !enemyTypes.containsKey(player)) return;
        // If player and type known skip
        if (enemyTypes.get(player).contains(type)) return;
        // Normal units
        if (!(unit.getType() == UnitType.Zerg_Egg || unit.getType() == UnitType.Zerg_Lurker_Egg)) enemyTypes.get(player).add(type);
        // Eggs
        if (type == UnitType.Zerg_Lurker_Egg) enemyTypes.get(player).add(UnitType.Zerg_Lurker);
            // Buildings
        else if (type.isBuilding()) {
            inferEnemyTechFromBuilding(player, type);
        }
    }

    private static void inferEnemyTechFromBuilding(Player player, UnitType type) {
        if (player == null || !enemyTypes.containsKey(player)) return;
        // Protoss tech
        if (type == UnitType.Protoss_Arbiter_Tribunal) enemyTypes.get(player).add(UnitType.Protoss_Arbiter);
        else if (type == UnitType.Protoss_Templar_Archives) {
            enemyTypes.get(player).add(UnitType.Protoss_Dark_Templar);
            enemyTypes.get(player).add(UnitType.Protoss_High_Templar);
        } else if (type == UnitType.Protoss_Fleet_Beacon) enemyTypes.get(player).add(UnitType.Protoss_Carrier);
        else if (type == UnitType.Protoss_Robotics_Support_Bay) enemyTypes.get(player).add(UnitType.Protoss_Reaver);
            // Zerg tech
        else if (type == UnitType.Zerg_Spawning_Pool) enemyTypes.get(player).add(UnitType.Zerg_Zergling);
        else if (type == UnitType.Zerg_Spire) enemyTypes.get(player).add(UnitType.Zerg_Mutalisk);
        else if (type == UnitType.Zerg_Hydralisk_Den) enemyTypes.get(player).add(UnitType.Zerg_Hydralisk);
        else if (type == UnitType.Zerg_Queens_Nest) enemyTypes.get(player).add(UnitType.Zerg_Queen);
        else if (type == UnitType.Zerg_Defiler_Mound) enemyTypes.get(player).add(UnitType.Zerg_Defiler);
    }

    static void onMorph(Unit unit, UnitType newType) {
        if (unit == null || newType == null) return;
        Player player = unit.getPlayer();
        if (player != null && player.equals(mainEnemy)) {
            UnitType previousType = trackedMainEnemyUnits.get(unit);
            if (previousType != null && previousType != newType) {
                Integer prevCount = mainEnemyUnitTypeAmount.get(previousType);
                if (prevCount != null) {
                    mainEnemyUnitTypeAmount.put(previousType, Math.max(0, prevCount - 1));
                }
                trackedMainEnemyUnits.put(unit, newType);
                mainEnemyUnitTypeAmount.merge(newType, 1, Integer::sum);
            } else if (previousType == null) {
                trackedMainEnemyUnits.put(unit, newType);
                mainEnemyUnitTypeAmount.merge(newType, 1, Integer::sum);
            }
        }
        if (enemyTypes.containsKey(player)) {
            if (newType == UnitType.Zerg_Lurker_Egg || newType == UnitType.Zerg_Lurker) {
                enemyTypes.get(player).add(UnitType.Zerg_Lurker);
            } else if (!(unit.getType() == UnitType.Zerg_Egg || unit.getType() == UnitType.Zerg_Lurker_Egg)) {
                enemyTypes.get(player).add(newType);
                if (newType.isBuilding()) {
                    inferEnemyTechFromBuilding(player, newType);
                }
            }
        }
    }

    static void onDestroy(Unit unit, UnitType type) {
        Player player = unit.getPlayer();
        if (player != null && player.equals(mainEnemy)) {
            UnitType tracked = trackedMainEnemyUnits.remove(unit);
            if (tracked != null) {
                Integer value = mainEnemyUnitTypeAmount.get(tracked);
                if (value != null) mainEnemyUnitTypeAmount.put(tracked, Math.max(0, value - 1));
            }
        }
        if (type.isResourceDepot() && player != null && enemyBases.containsKey(player)) {
            UnitInfo uInfo = getGs().unitStorage.getEnemyUnits().get(unit);
            if (uInfo != null) enemyBases.get(player).remove(uInfo);
        }
        if (getGs().enemyRace == Race.Zerg && type == UnitType.Zerg_Drone) enemyWorkers.remove(unit);
    }

    /**
     * Detects if the enemy its doing a 4 or 5 Pool getStrat()
     */
    private static Position getRushDefenseAnchor() {
        if (!getGs().tech.DBs.isEmpty()) {
            return getGs().tech.DBs.keySet().iterator().next().getPosition();
        }
        for (Unit b : getGs().eco.workerTask.values()) {
            if (b.getType() == UnitType.Terran_Bunker && b.exists()) return b.getPosition();
        }
        for (ecgberht.Util.MutablePair<UnitType, TilePosition> w : getGs().eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Bunker && w.second != null) return w.second.toPosition();
        }
        return getGs().mainChoke != null ? getGs().mainChoke.getCenter().toPosition() : getGs().mil.defendPosition;
    }

    /**
     * Pure Zerg opening timing classifier: uses Spawning Pool timing/progress, early Zergling
     * timings, Hatchery count, and Drone count so early pools are detected reliably even if
     * the scout could not explore every mineral patch before retreating.
     */
    public static EnemyStrats classifyZergOpening(
            int frameCount,
            boolean hasPool,
            boolean poolCompleted,
            int poolRemainingBuildTime,
            int enemyBases,
            int enemyDrones,
            int enemyZerglings,
            boolean exploredMinerals) {
        if (frameCount < 24 * 150 && enemyBases < 2) {
            boolean poolTimingVeryEarly = hasPool
                    && (poolCompleted ? frameCount <= 24 * 120
                    : (poolRemainingBuildTime >= 0 && frameCount + poolRemainingBuildTime <= 24 * 120));
            boolean poolKnownLateForEarly = hasPool && !poolCompleted
                    && poolRemainingBuildTime >= 0 && frameCount + poolRemainingBuildTime > 24 * 120;
            boolean veryEarlyLings = enemyZerglings >= 2 && frameCount <= 24 * 135;
            boolean lowDronePool = exploredMinerals && hasPool && !poolKnownLateForEarly && enemyDrones <= 6;
            if (poolTimingVeryEarly || veryEarlyLings || lowDronePool) {
                return EnemyStrats.EarlyPool;
            }
        }
        if (frameCount <= 24 * 185 && enemyBases < 2) {
            boolean poolTimingNinePool = hasPool
                    && (poolCompleted ? frameCount <= 24 * 140
                    : (poolRemainingBuildTime >= 0 && frameCount + poolRemainingBuildTime <= NINE_POOL_LATEST_FINISH));
            boolean poolKnownLateForNine = hasPool && !poolCompleted
                    && poolRemainingBuildTime >= 0 && frameCount + poolRemainingBuildTime > NINE_POOL_LATEST_FINISH;
            boolean earlyLings = enemyZerglings >= 2 && frameCount <= TWELVE_POOL_FIRST_ZERGLINGS;
            boolean midDronePool = exploredMinerals && hasPool && !poolKnownLateForNine && enemyDrones >= 7 && enemyDrones <= 10;
            if (poolTimingNinePool || earlyLings || midDronePool) {
                return EnemyStrats.NinePool;
            }
        }
        if (frameCount <= 24 * 210 && enemyBases >= 2 && (enemyDrones <= 14 || !exploredMinerals)) {
            return EnemyStrats.FastHatch;
        }
        return EnemyStrats.Unknown;
    }

    /**
     * Detect early Lurker tech (Lair + Hydralisk Den, 1-base early Hydralisk Den, or Lurker/Egg)
     * BEFORE Lurkers arrive so Terran starts Engineering Bay, Turrets, and Academy/Comsat in time.
     */
    public static boolean isEarlyLurkerThreat(
            int frameCount,
            boolean hasHydraDen,
            boolean hasLair,
            boolean hasLurkerOrEgg,
            int enemyBases) {
        if (hasLurkerOrEgg) return true;
        if (!hasHydraDen) return false;
        if (hasLair && frameCount <= 24 * 60 * 7) return true;
        return enemyBases <= 1 && frameCount <= 24 * 60 * 5;
    }

    private static int getEarliestPoolRemainingTime(boolean[] completedOut) {
        int bestRemaining = -1;
        for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values()) {
            if (u == null || u.unitType != UnitType.Zerg_Spawning_Pool) continue;
            if (u.completed || (u.visible && u.unit != null && u.unit.isCompleted())) {
                completedOut[0] = true;
                return 0;
            }
            if (u.estimatedCompletionFrame > 0) {
                poolFinishFrame = u.estimatedCompletionFrame;
                int rem = Math.max(0, u.estimatedCompletionFrame - getGs().frameCount);
                if (bestRemaining == -1 || rem < bestRemaining) bestRemaining = rem;
            }
        }
        return bestRemaining;
    }

    /**
     * Clears a historical naughty/early-pool assumption when scouting proves the Zerg opponent
     * is playing a macro or standard-timing opening instead of an early pool rush.
     */
    public static boolean shouldClearNaughtyAssumption(
            int frameCount,
            boolean hasPool,
            boolean poolCompleted,
            int poolRemainingBuildTime,
            int enemyBases,
            int enemyZerglings) {
        if (enemyZerglings >= 2 && frameCount <= 24 * 165) return false;
        if (enemyBases >= 2 && frameCount <= 24 * 210) return true;
        if (hasPool && !poolCompleted && poolRemainingBuildTime >= 0
                && frameCount + poolRemainingBuildTime > NINE_POOL_LATEST_FINISH) {
            return true;
        }
        return frameCount >= 24 * 165
                && (!hasPool || (!poolCompleted && poolRemainingBuildTime >= 0
                && frameCount + poolRemainingBuildTime > NINE_POOL_LATEST_FINISH));
    }

    /**
     * Pure classifier for early Zergling rushes when the scout has not yet found the enemy main
     * base (e.g. blocked or delayed scout). Triggers EarlyPool/NinePool based on early ling
     * sightings or lings arriving near our main/natural.
     */
    public static EnemyStrats classifyUnscoutedZerglingRush(
            int frameCount,
            int enemyZerglings,
            int zerglingsNearOurBase) {
        if (enemyZerglings >= 2 && frameCount <= 24 * 155) {
            return EnemyStrats.EarlyPool;
        }
        if (zerglingsNearOurBase >= 2 && frameCount <= 24 * 210) {
            return frameCount <= 24 * 175 ? EnemyStrats.EarlyPool : EnemyStrats.NinePool;
        }
        if (enemyZerglings >= 4 && frameCount <= 24 * 195) {
            return EnemyStrats.NinePool;
        }
        return EnemyStrats.Unknown;
    }

    private static int countEnemyZerglingsNearOurBase() {
        return countEnemiesNearOurBase(UnitType.Zerg_Zergling);
    }

    private static int countEnemiesNearOurBase(UnitType type) {
        int count = 0;
        Position mainPos = !getGs().BLs.isEmpty() && getGs().BLs.get(0) != null
                ? getGs().BLs.get(0).getCenter() : null;
        Position natPos = getGs().BLs.size() > 1 && getGs().BLs.get(1) != null
                ? getGs().BLs.get(1).getCenter() : null;
        for (UnitInfo u : getGs().unitStorage.getEnemyUnitsWithValidPosition()) {
            if (u == null || u.unitType != type || u.lastPosition == null) continue;
            if (getGs().enemyInBase.contains(u)
                    || (mainPos != null && u.lastPosition.getApproxDistance(mainPos) <= 1000.0)
                    || (natPos != null && u.lastPosition.getApproxDistance(natPos) <= 900.0)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Pure guard deciding whether an in-progress Command Center should be cancelled when
     * aborting a fast-expand opening due to an early rush or pressure.
     */
    public static boolean shouldCancelNaturalCCOnRushAbort(
            boolean isNaturalCC,
            boolean isCompleted,
            int remainingBuildTime,
            int totalBuildTime,
            boolean canDefend) {
        if (!isNaturalCC || isCompleted || canDefend) {
            return false;
        }
        // GameState.cancelDyingThings still refunds a CC that is about to die
        return totalBuildTime > 0 && remainingBuildTime > (totalBuildTime * 35L) / 100L;
    }

    /**
     * Simulates our squads, the manned Bunkers and the SCVs that would repair them against the enemies in our base.
     */
    static boolean canDefendNatural(GameState gs) {
        Set<UnitInfo> invaders = gs.enemyInBase.stream().filter(u -> u.visible)
                .collect(Collectors.toCollection(TreeSet::new));
        if (invaders.isEmpty()) return !gs.tech.DBs.isEmpty();
        // The simulation counts a fight that nobody reaches as a win
        Set<UnitInfo> friends = gs.sqManager.squads.values().stream().flatMap(s -> s.members.stream())
                .filter(u -> invaders.stream().anyMatch(i -> u.getDistance(i) <= DEFENDER_REACH_PX))
                .collect(Collectors.toCollection(TreeSet::new));
        boolean bunker = false;
        for (Entry<Unit, Set<UnitInfo>> e : gs.tech.DBs.entrySet()) {
            UnitInfo bunkerInfo = gs.unitStorage.getAllyUnits().get(e.getKey());
            // shortcut: the simulator gives every Bunker 4 Marines, replace it if half-empty Bunkers lose too often
            if (bunkerInfo == null || e.getValue().isEmpty()) continue;
            bunker = true;
            friends.removeAll(e.getValue());
            friends.add(bunkerInfo);
            friends.addAll(getLikelyRepairers(gs, e.getKey()));
        }
        MutablePair<Boolean, Boolean> battle = gs.sim.simulateDefenseBattle(
                friends, invaders, DEFEND_NATURAL_SIM_FRAMES, bunker);
        return battle.first && !battle.second;
    }

    private static List<UnitInfo> getLikelyRepairers(GameState gs, Unit bunker) {
        int repairers = CheckBuildingFlames.computeDesiredRepairers(true, false, false,
                bunker.getHitPoints(), bunker.getType().maxHitPoints(), true, true, true);
        return Stream.of(gs.eco.repairerTask.keySet(), gs.workerIdle, gs.eco.workerMining.keySet())
                .flatMap(Set::stream)
                .filter(w -> w.exists() && w.getDistance(bunker) <= ChooseRepairer.URGENT_REPAIR_RADIUS_PX)
                .sorted(Comparator.comparingDouble(w -> w.getDistance(bunker)))
                .limit(repairers)
                .map(w -> gs.unitStorage.getAllyUnits().get(w))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    private static boolean isNaturalTile(GameState gs, TilePosition tile) {
        if (gs == null || tile == null) return false;
        if (gs.BLs != null && gs.BLs.size() > 1 && gs.BLs.get(1) != null
                && tile.equals(gs.BLs.get(1).getLocation())) {
            return true;
        }
        if (gs.naturalArea != null && gs.bwem != null && gs.bwem.getMap() != null
                && gs.getGame() != null && gs.getGame() != null
                && tile.isValid(gs.getGame())) {
            bwem.Area area = gs.bwem.getMap().getArea(tile);
            return gs.naturalArea.equals(area);
        }
        return false;
    }

    /**
     * Cleans up any unplaced natural Command Center build assignment in {@code eco.workerBuild}
     * and cancels an in-progress natural Command Center when {@link #shouldCancelNaturalCCOnRushAbort}
     * returns true.
     */
    public static void cleanupAbortedNaturalCommandCenter() {
        GameState gs = getGs();
        if (gs == null) return;
        boolean canDefend = canDefendNatural(gs);

        boolean removedBuild = false;
        if (gs.eco != null && gs.eco.workerBuild != null) {
            Iterator<Entry<Unit, MutablePair<UnitType, TilePosition>>> buildIt = gs.eco.workerBuild.entrySet().iterator();
            while (buildIt.hasNext()) {
                Entry<Unit, MutablePair<UnitType, TilePosition>> entry = buildIt.next();
                MutablePair<UnitType, TilePosition> pair = entry.getValue();
                if (pair != null && pair.first == UnitType.Terran_Command_Center && isNaturalTile(gs, pair.second)) {
                    Unit scv = entry.getKey();
                    buildIt.remove();
                    removedBuild = true;
                    if (scv != null && scv.exists()) {
                        scv.stop(false);
                        gs.workerIdle.add(scv);
                    }
                }
            }
            if (removedBuild) {
                gs.eco.recomputeDeltaCash();
            }
        }

        int totalCCBuildTime = UnitType.Terran_Command_Center.buildTime();
        boolean cancelledCC = false;
        if (gs.eco != null && gs.eco.workerTask != null) {
            Iterator<Entry<Unit, Unit>> taskIt = gs.eco.workerTask.entrySet().iterator();
            while (taskIt.hasNext()) {
                Entry<Unit, Unit> entry = taskIt.next();
                Unit b = entry.getValue();
                if (b.getType() != UnitType.Terran_Command_Center || !b.exists()) continue;
                boolean isNat = isNaturalTile(gs, b.getTilePosition());
                if (shouldCancelNaturalCCOnRushAbort(
                        isNat,
                        b.isCompleted(),
                        b.getRemainingBuildTime(),
                        totalCCBuildTime,
                        canDefend)) {
                    b.cancelConstruction();
                    gs.lastCancelledCCFrame = gs.frameCount;
                    cancelledCC = true;
                    Unit scv = entry.getKey();
                    taskIt.remove();
                    if (scv != null && scv.exists()) {
                        scv.stop(false);
                        gs.workerIdle.add(scv);
                    }
                    if (gs.tech != null) {
                        gs.tech.buildingLot.remove(b);
                        if (b.equals(gs.tech.chosenBuildingLot)) {
                            gs.tech.chosenBuildingLot = null;
                        }
                    }
                }
            }
        }

        if (gs.tech != null && gs.tech.buildingLot != null) {
            Iterator<Unit> lotIt = gs.tech.buildingLot.iterator();
            while (lotIt.hasNext()) {
                Unit b = lotIt.next();
                if (b.getType() != UnitType.Terran_Command_Center || !b.exists()) continue;
                boolean isNat = isNaturalTile(gs, b.getTilePosition());
                if (shouldCancelNaturalCCOnRushAbort(
                        isNat,
                        b.isCompleted(),
                        b.getRemainingBuildTime(),
                        totalCCBuildTime,
                        canDefend)) {
                    b.cancelConstruction();
                    gs.lastCancelledCCFrame = gs.frameCount;
                    cancelledCC = true;
                    lotIt.remove();
                    if (b.equals(gs.tech.chosenBuildingLot)) {
                        gs.tech.chosenBuildingLot = null;
                    }
                }
            }
        }

        if (cancelledCC && gs.CCs.size() < 2) {
            Unit b = !gs.tech.DBs.isEmpty() ? gs.tech.DBs.keySet().iterator().next() : null;
            if (b != null) gs.mil.defendPosition = b.getPosition();
            else if (gs.mainChoke != null) gs.mil.defendPosition = gs.mainChoke.getCenter().toPosition();
        }
    }

    private static boolean detectEarlyPool() {
        int frame = getGs().frameCount;
        int lings = getNumberEnemyType(UnitType.Zerg_Zergling);
        EnemyStrats cls = EnemyStrats.Unknown;
        if (frame < 24 * 60 * 2.5 && getGs().enemyStartBase != null) {
            int drones = IntelligenceAgency.getNumEnemyWorkers();
            boolean foundPool = enemyHasType(UnitType.Zerg_Spawning_Pool);
            boolean[] poolDone = new boolean[]{false};
            int poolRem = getEarliestPoolRemainingTime(poolDone);
            cls = classifyZergOpening(
                    frame, foundPool, poolDone[0], poolRem,
                    getNumEnemyBases(mainEnemy), drones, lings, exploredMinerals);
        }
        if (cls != EnemyStrats.EarlyPool && frame <= 24 * 210) {
            if (classifyUnscoutedZerglingRush(frame, lings, countEnemyZerglingsNearOurBase()) == EnemyStrats.EarlyPool) {
                cls = EnemyStrats.EarlyPool;
            }
        }
        if (cls == EnemyStrats.EarlyPool) {
            enemyStrat = EnemyStrats.EarlyPool;
            getGs().learningManager.setNaughty(true);
            getGs().dropPendingDepot();
            Util.sendText("Bad zerg!, bad!");
            getGs().playSound("rushed.mp3");
            String strat = getGs().getStrat().name;
            if (strat.contains("GreedyFE") || strat.equals("14CC") || strat.equals("OneRaxFE")) {
                getGs().openingFinished = true;
                cleanupAbortedNaturalCommandCenter();
                Util.sendText("Aborting opening " + strat + " to FullBio due to early pool");
                getGs().setStrat(new FullBio());
                getGs().mil.defendPosition = getRushDefenseAnchor();
                Ecgberht.transition();
            }
            return true;
        }
        return false;
    }

    /**
     * Pure strategy pivot against Protoss 2-Gate Zealot Rush:
     * Never permanently downgrade FullMech/14CC/BioMech into pure FullBio (0 Tanks/Vultures),
     * which dies to Zealot/Dragoon/Storm midgame. Instead pivot into BioMech
     * so Bunkers + Marines hold early Zealots and Siege Tanks/Vultures come online right after.
     */
    public static String chooseAntiZealotRushStrategyName(String currentStratName) {
        if (currentStratName == null) return null;
        if (currentStratName.contains("GreedyFE")
                || currentStratName.equals("FullMech")
                || currentStratName.equals("14CC")
                || currentStratName.equals("SiegeExpand")
                || currentStratName.equals("OneFacFE")
                || currentStratName.equals("OneOneOne")
                || currentStratName.equals("TwoFacVultureTank")) {
            return "BioMech";
        }
        return null;
    }

    /** Other openings take gas before the 2nd Gateway, and the scout rarely sees all the minerals. */
    public static boolean isZealotRush(int frame, int gateways, int probes, boolean foundGas, boolean exploredGeysers) {
        return frame <= 24 * 170 && gateways >= 2 && probes <= 13 && !foundGas && exploredGeysers;
    }

    /**
     * Detects if the enemy its doing a "Zealot Rush" getStrat()
     */
    private static boolean detectZealotRush() {
        if (getGs().enemyStartBase != null) {
            int countGates = (int) getGs().unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType == UnitType.Protoss_Gateway).count();
            int probes = IntelligenceAgency.getNumEnemyWorkers();
            boolean foundGas = enemyHasType(UnitType.Protoss_Assimilator);
            boolean exploredGeysers = getGs().enemyStartBase.getGeysers().stream()
                    .allMatch(g -> getGs().getGame().isExplored(g.getUnit().getInitialTilePosition()));
            if (isZealotRush(getGs().frameCount, countGates, probes, foundGas, exploredGeysers)) {
                enemyStrat = EnemyStrats.ZealotRush;
                Util.sendText("Nice gates you got there");
                getGs().playSound("rushed.mp3");
                pivotAgainstEarlyRush("zealot rush");
                return true;
            }
        }
        return false;
    }

    private static void pivotAgainstEarlyRush(String rush) {
        String strat = getGs().getStrat().name;
        String pivot = chooseAntiZealotRushStrategyName(strat);
        if ("BioMech".equals(pivot)) {
            getGs().openingFinished = true;
            cleanupAbortedNaturalCommandCenter();
            Util.sendText("Aborting opening " + strat + " to BioMech due to " + rush);
            getGs().setStrat(new BioMech());
            getGs().mil.defendPosition = getRushDefenseAnchor();
            Ecgberht.transition();
        } else if (strat.equals("BioMech") || strat.equals("BioMechFE")) {
            getGs().mil.defendPosition = getRushDefenseAnchor();
        }
        // += 13 left BioMech at 31 and blocked its 3rd base for the whole game
        getGs().getStrat().armyForExpand = Math.max(getGs().getStrat().armyForExpand, 21);
    }

    /**
     * Detects if the enemy its doing a "Mech Rush" strat
     */
    private static boolean detectMechRush() {
        if (getGs().frameCount < 24 * 210 && getGs().enemyStartBase != null && exploredMinerals) {
            int countFactories = 0;
            int countRax = 0;
            boolean foundGas = false;
            for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType.isBuilding()).collect(Collectors.toSet())) {
                if (u.unitType == UnitType.Terran_Factory) countFactories++;
                if (u.unitType == UnitType.Terran_Refinery) foundGas = true;
                if (u.unitType == UnitType.Terran_Barracks) countRax++;
            }
            if (countFactories >= 1 && foundGas && countRax == 1) {
                enemyStrat = EnemyStrats.MechRush;
                Util.sendText("Nice Mech getStrat() you got there");
                getGs().playSound("rushed.mp3");
                if (getGs().getStrat().name.equals("BioGreedyFE")) {
                    getGs().setStrat(new MechGreedyFE());
                    Ecgberht.transition();
                } else if (getGs().getStrat().name.equals("FullBio") || getGs().getStrat().name.equals("FullBioFE")) {
                    getGs().setStrat(new FullMech());
                    Ecgberht.transition();
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Marines from a very early Barracks, or Marines that come to our base with SCVs.
     * Standard openings show their first Marine from 02:27.
     */
    public static boolean isMarineRush(int frame, int enemyMarines, int marinesNearBase, int scvsNearBase, boolean enemyGas) {
        // A rush skips gas, so early Marines behind a Refinery are a normal tech opening
        if (!enemyGas && enemyMarines >= 1 && frame <= 24 * 140) return true;
        // A normal Barracks can have its third Marine at 02:57
        if (!enemyGas && enemyMarines >= 3 && frame <= 24 * 175) return true;
        return marinesNearBase >= 1 && scvsNearBase >= 2 && frame <= 24 * 240;
    }

    /** Normal openings have a Barracks or a Refinery in the main at 02:20. */
    static boolean isHidingBarracks(int frame, boolean techAtHome, boolean expanded) {
        return frame >= 24 * 140 && frame <= 24 * 225 && !techAtHome && !expanded;
    }

    private static boolean enemyHidesBarracks() {
        Base enemyStart = getGs().enemyStartBase;
        if (enemyStart == null || getGs().frameCount % 12 != 0) return false;
        Position ours = getGs().getPlayer().getStartLocation().toPosition();
        Position theirs = enemyStart.getCenter();
        boolean techAtHome = getGs().unitStorage.getEnemyUnits().values().stream()
                .filter(u -> u.unitType == UnitType.Terran_Barracks || u.unitType == UnitType.Terran_Refinery)
                .anyMatch(u -> u.lastPosition != null
                        && u.lastPosition.getDistance(theirs) < u.lastPosition.getDistance(ours));
        return isHidingBarracks(getGs().frameCount, techAtHome, hasExpanded(getGs().getGame().enemy()))
                && hasScoutIn(enemyStart.getArea()) && isExplored(enemyStart.getArea());
    }

    /** Without a scout there, the Barracks may be new. */
    private static boolean hasScoutIn(Area area) {
        return getGs().unitStorage.getAllyUnits().values().stream()
                .anyMatch(u -> area.equals(getGs().bwem.getMap().getArea(u.tileposition)));
    }

    private static boolean isExplored(Area area) {
        int tiles = 0;
        int explored = 0;
        for (int x = area.getTopLeft().getX(); x <= area.getBottomRight().getX(); x++) {
            for (int y = area.getTopLeft().getY(); y <= area.getBottomRight().getY(); y++) {
                TilePosition tile = new TilePosition(x, y);
                if (!area.equals(getGs().bwem.getMap().getArea(tile))) continue;
                tiles++;
                if (getGs().getGame().isExplored(tile)) explored++;
            }
        }
        return explored >= MAIN_EXPLORED_SHARE * tiles;
    }

    private static boolean detectMarineRush() {
        // Our own proxy meets the enemy Marines early, and it needs Marines, not a Bunker
        if (getGs().getStrat().proxy) return false;
        if (!isMarineRush(getGs().frameCount, getNumberEnemyType(UnitType.Terran_Marine),
                countEnemiesNearOurBase(UnitType.Terran_Marine), countEnemiesNearOurBase(UnitType.Terran_SCV),
                getNumberEnemyType(UnitType.Terran_Refinery) > 0) && !enemyHidesBarracks()) {
            return false;
        }
        enemyStrat = EnemyStrats.MarineRush;
        Util.sendText("Marine rush detected");
        getGs().playSound("rushed.mp3");
        getGs().configureWalling(getGs().getStrat());
        if (getGs().getStrat().wallNatural) {
            getGs().mil.defendPosition = getGs().naturalChoke.getCenter().toPosition();
            return true;
        }
        pivotAgainstEarlyRush("marine rush");
        if (getGs().CCs.size() < 2) {
            getGs().mil.defendPosition = getRushDefenseAnchor();
        }
        return true;
    }

    private static void detectEnemyStrategy() {
        // The rush can show after the buildings already gave another strategy
        if (getGs().enemyRace == Race.Terran && enemyStrat != EnemyStrats.MarineRush && detectMarineRush()) return;
        if (enemyStrat != EnemyStrats.Unknown) return;
        if (!exploredMinerals && getGs().enemyStartBase != null) exploredMinerals = checkExploredEnemyMinerals();
        switch (getGs().enemyRace) {
            case Zerg:
                if (detectEarlyPool()) return;
                if (detectNinePool()) return;
                if (detectFastHatch()) return;
                if (getGs().learningManager.isNaughty() && getGs().enemyStartBase != null) {
                    boolean foundPool = enemyHasType(UnitType.Zerg_Spawning_Pool);
                    boolean[] poolDone = new boolean[]{false};
                    int poolRem = getEarliestPoolRemainingTime(poolDone);
                    int lings = getNumberEnemyType(UnitType.Zerg_Zergling);
                    if (shouldClearNaughtyAssumption(
                            getGs().frameCount, foundPool, poolDone[0], poolRem,
                            getNumEnemyBases(mainEnemy), lings)) {
                        getGs().learningManager.setNaughty(false);
                    }
                }
                break;
            case Terran:
                if (detectMechRush()) return;
                if (detectBioPush()) return;
                break;
            case Protoss:
                if (detectZealotRush()) return;
                if (detectProtossFE()) return;
                if (detectCannonRush()) return;
                break;
        }
    }

    /** Two early Barracks, or an army that the scout sees without having seen them. */
    static boolean isBioPush(int frame, int barracks, int factories, int bio) {
        if (factories > 0) return false;
        return barracks > 1 && frame <= 24 * 210 || bio >= BIO_PUSH_UNITS && frame <= RUSH_END_FRAME;
    }

    /** The second base needs Marines for its Bunker before the bio arrives, from about 05:30. */
    public static boolean isBioPushComing() {
        return enemyStrat == EnemyStrats.BioPush && getGs().frameCount <= RUSH_END_FRAME;
    }

    private static boolean detectBioPush() {
        if (getGs().frameCount <= RUSH_END_FRAME && getGs().enemyStartBase != null) {
            int countFactories = 0;
            int countRax = 0;
            for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType.isBuilding()).collect(Collectors.toSet())) {
                if (u.unitType == UnitType.Terran_Factory) countFactories++;
                if (u.unitType == UnitType.Terran_Barracks) countRax++;
            }
            int bio = getNumberEnemyType(UnitType.Terran_Marine) + getNumberEnemyType(UnitType.Terran_Firebat)
                    + getNumberEnemyType(UnitType.Terran_Medic);
            if (isBioPush(getGs().frameCount, countRax, countFactories, bio)) {
                enemyStrat = EnemyStrats.BioPush;
                getGs().getStrat().bunker = true;
                Util.sendText("Nice Bio strat");
                return true;
            }
        }
        return false;
    }

    private static boolean detectFastHatch() {
        if (getGs().frameCount <= 24 * 60 * 3.5 && getGs().enemyStartBase != null) {
            int drones = IntelligenceAgency.getNumEnemyWorkers();
            EnemyStrats cls = classifyZergOpening(
                    getGs().frameCount, enemyHasType(UnitType.Zerg_Spawning_Pool), false, -1,
                    getNumEnemyBases(mainEnemy), drones, getNumberEnemyType(UnitType.Zerg_Zergling), exploredMinerals);
            if (cls == EnemyStrats.FastHatch) {
                enemyStrat = EnemyStrats.FastHatch;
                if (getGs().learningManager.isNaughty()) {
                    getGs().learningManager.setNaughty(false);
                }
                Util.sendText("Nice 12 Hatch");
                if (!getGs().getStrat().name.contains("GreedyFE") && !getGs().getStrat().proxy && !getGs().getStrat().trainUnits.contains(UnitType.Terran_Wraith)) {
                    getGs().iReallyWantToExpand = true;
                    if (getGs().naturalChoke != null)
                        getGs().mil.defendPosition = getGs().naturalChoke.getCenter().toPosition();
                    Ecgberht.transition();
                }
                return true;
            }
        }
        return false;
    }

    private static boolean detectNinePool() {
        int frame = getGs().frameCount;
        int drones = IntelligenceAgency.getNumEnemyWorkers();
        boolean foundExtractor = enemyHasType(UnitType.Zerg_Extractor);
        int lings = getNumberEnemyType(UnitType.Zerg_Zergling);
        EnemyStrats cls = EnemyStrats.Unknown;
        if (frame <= 24 * 185 && getGs().enemyStartBase != null) {
            boolean foundPool = enemyHasType(UnitType.Zerg_Spawning_Pool);
            boolean[] poolDone = new boolean[]{false};
            int poolRem = getEarliestPoolRemainingTime(poolDone);
            cls = classifyZergOpening(
                    frame, foundPool, poolDone[0], poolRem,
                    getNumEnemyBases(mainEnemy), drones, lings, exploredMinerals);
        }
        if (poolFinishFrame > NINE_POOL_LATEST_FINISH) cls = EnemyStrats.Unknown;
        if (cls != EnemyStrats.NinePool && frame <= 24 * 210) {
            int lingsWithoutPool = enemyHasType(UnitType.Zerg_Spawning_Pool) ? 0 : lings; // A known Pool already tells its opening
            if (classifyUnscoutedZerglingRush(frame, lingsWithoutPool, countEnemyZerglingsNearOurBase()) == EnemyStrats.NinePool) {
                cls = EnemyStrats.NinePool;
            }
        }
        if (cls == EnemyStrats.NinePool) {
            enemyStrat = EnemyStrats.NinePool;
            Util.sendText(drones == 10 || foundExtractor ? "Nice Overpool" : "Nice 9 pool");
            getGs().getStrat().bunker = true;
            String strat = getGs().getStrat().name;
            if (strat.equals("14CC") || strat.contains("GreedyFE") || strat.equals("OneRaxFE")) { // TODO cancel 14CC??
                getGs().openingFinished = true;
                getGs().setStrat(new FullBio());
                getGs().mil.defendPosition = getRushDefenseAnchor();
                Ecgberht.transition();
            }
            return true;
        }
        return false;
    }

    private static boolean detectProtossFE() {
        if (getGs().frameCount <= 24 * 210 && getGs().enemyStartBase != null) {
            int probes = IntelligenceAgency.getNumEnemyWorkers();
            if (getNumEnemyBases(mainEnemy) > 1 && probes <= 16) {
                enemyStrat = EnemyStrats.ProtossFE;
                Util.sendText("Nice FE");
                String strat = getGs().getStrat().name;
                if (strat.equals("FullBio") || strat.equals("FullBioFE")) getGs().setStrat(new BioGreedyFE());
                if (strat.equals("BioMech") || strat.equals("BioMechFE")) getGs().setStrat(new BioMechGreedyFE());
                if (strat.equals("FullMech")) getGs().setStrat(new MechGreedyFE());
                if (strat.contains("GreedyFE")) getGs().getStrat().armyForAttack += 10;
                if (getGs().naturalChoke != null)
                    getGs().mil.defendPosition = getGs().naturalChoke.getCenter().toPosition();
                Ecgberht.transition();
                return true;
            }
        }
        return false;
    }

    static void onFrame() {
        updateMaxAmountTypes();
        detectEnemyStrategy();
        detectMidGameTransitions();
    }
    
    private static void detectMidGameTransitions() {
        if (getGs().enemyRace == Race.Zerg) {
            if (getGs().frameCount > 24 * 60 * 2) {
                boolean hasHydraDen = mainEnemyHasType(UnitType.Zerg_Hydralisk_Den);
                boolean hasLair = mainEnemyHasType(UnitType.Zerg_Lair, UnitType.Zerg_Hive);
                boolean hasLurker = mainEnemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg);
                if (isEarlyLurkerThreat(getGs().frameCount, hasHydraDen, hasLair, hasLurker, getNumEnemyBases(mainEnemy))) {
                    cloakedThreats = true;
                    if (mainEnemy != null && enemyTypes.containsKey(mainEnemy)) {
                        enemyTypes.get(mainEnemy).add(UnitType.Zerg_Lurker);
                    }
                    if (getGs().getStrat().numBays == 0) getGs().getStrat().numBays = 1;
                    if (enemyStrat != EnemyStrats.LurkerRush && enemyStrat != EnemyStrats.MutaliskRush) {
                        setMidGameStrat(EnemyStrats.LurkerRush);
                        Util.sendText("Lurker tech detected, preparing detection");
                    }
                }
            }
            if (getGs().frameCount > 24 * 60 * 4) {
                boolean spire = mainEnemyHasType(UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire);
                int mutas = mainEnemyUnitTypeAmount.getOrDefault(UnitType.Zerg_Mutalisk, 0);
                if ((spire || mutas >= 3) && enemyStrat != EnemyStrats.MutaliskRush) {
                    setMidGameStrat(EnemyStrats.MutaliskRush);
                    Util.sendText("Spire detected, adapting");
                    getGs().playSound("rushed.mp3");
                }
            }
        }
    }

    private static int updateValkyries() {
        if (getGs().enemyRace != Race.Zerg) return 0;
        int valkyries = 0;
        boolean spire = mainEnemyHasType(UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire);
        if (spire) valkyries += 2;
        Integer amount = mainEnemyUnitTypeAmount.get(UnitType.Zerg_Mutalisk);
        if (amount != null && amount > 0) valkyries += Math.ceil(amount / 4.0);
        return Math.min(6, valkyries);
    }

    public static int computeDesiredZergGoliaths(boolean hasSpire, int mutalisks, int guardians) {
        int goliaths = hasSpire ? 4 : 0;
        goliaths += (int) Math.ceil(Math.max(0, mutalisks) * 0.75);
        goliaths += Math.max(0, guardians) * 2;
        return Math.min(24, goliaths);
    }

    public static int computeProactiveProtossGoliaths(
            boolean isMechStrategy, int frameCount, boolean hasCompletedArmory, int currentTarget) {
        if (isMechStrategy && hasCompletedArmory && frameCount >= 24 * 60 * 8) {
            return Math.max(currentTarget, 3);
        }
        return currentTarget;
    }

    /** The Goliaths are spread over the squads, and a few of them die one by one to a Battlecruiser. */
    public static int computeDesiredTerranGoliaths(int wraiths, int battlecruisers) {
        return (int) Math.ceil(wraiths / 2.0) + battlecruisers * 6;
    }

    private static int updateGoliaths() {
        int goliaths = 0;
        Integer amount;
        switch (getGs().enemyRace) {
            case Zerg:
                // Mutas & Guardians
                boolean spire = mainEnemyHasType(UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire);
                int mutas = mainEnemyUnitTypeAmount.getOrDefault(UnitType.Zerg_Mutalisk, 0);
                int guardians = mainEnemyUnitTypeAmount.getOrDefault(UnitType.Zerg_Guardian, 0);
                return computeDesiredZergGoliaths(spire, mutas, guardians);
            case Terran:
                goliaths = computeDesiredTerranGoliaths(mainEnemyUnitTypeAmount.getOrDefault(UnitType.Terran_Wraith, 0),
                        mainEnemyUnitTypeAmount.getOrDefault(UnitType.Terran_Battlecruiser, 0));
                break;
            case Protoss:
                // Scouts!!
                amount = mainEnemyUnitTypeAmount.get(UnitType.Protoss_Scout);
                goliaths += amount != null ? amount : 0;

                // Carriers
                Integer stargateAmount = mainEnemyUnitTypeAmount.get(UnitType.Protoss_Stargate);
                if (stargateAmount != null && stargateAmount > 0) goliaths += 3;
                amount = mainEnemyUnitTypeAmount.get(UnitType.Protoss_Carrier);
                goliaths += amount != null ? (amount * 3) : 0;

                boolean hasCompletedArmory = getGs().tech.UBs.stream().anyMatch(u -> u.getType() == UnitType.Terran_Armory);
                goliaths = computeProactiveProtossGoliaths(
                        getGs().getStrat().isMechStrategy(), getGs().frameCount, hasCompletedArmory, goliaths);
                break;
        }
        boolean carrierFleet = mainEnemyUnitTypeAmount.getOrDefault(UnitType.Protoss_Carrier, 0) >= 4;
        return Math.min(carrierFleet ? 36 : 20, goliaths);
    }

    private static int updateVessels() {
        Strategy strat = getGs().getStrat();
        String stratName = strat.name.toLowerCase();
        boolean dtThreat = getGs().enemyRace == Race.Protoss && enemyHasType(UnitType.Protoss_Dark_Templar);
        if (dtThreat) {
            return enemyHasType(UnitType.Protoss_Arbiter) ? 4 : 2;
        }
        if (getGs().getArmySize() <= 12) return 0;
        if (getGs().enemyRace == Race.Zerg) {
            if (stratName.contains("bio")) {
                int mm = (int) getGs().mil.myArmy.stream().filter(u -> u.unitType == UnitType.Terran_Marine || u.unitType == UnitType.Terran_Medic).count();
                if (stratName.contains("full") || stratName.contains("greedy")) return Math.max(3, mm / 14);
                return Math.max(3, mm / 18);
            }
        }
        return getGs().enemyRace == Race.Protoss && enemyHasType(UnitType.Protoss_Arbiter) ? 4 : 2;
    }

    public static int computeDesiredFirebats(int enemyZerglings, int myMarines, boolean enemyEarlyPool) {
        if (myMarines < 4) return 0;
        if (enemyZerglings <= 0 && !enemyEarlyPool) return 0;
        int lingTarget = enemyEarlyPool
                ? Math.max(2, (int) Math.ceil(enemyZerglings / 6.0))
                : Math.max(1, (int) Math.ceil(enemyZerglings / 8.0));
        int marineCap = Math.max(1, myMarines / 4);
        return Math.min(6, Math.min(lingTarget, marineCap));
    }

    public static int computeDesiredFirebats(
            int enemyZerglings,
            int myMarines,
            boolean enemyEarlyPool,
            boolean enemyHasMutasOrSpire,
            int enemyMutalisks) {
        if (enemyMutalisks >= 4) return 0;
        int desired = computeDesiredFirebats(enemyZerglings, myMarines, enemyEarlyPool);
        return (enemyHasMutasOrSpire || enemyMutalisks > 0) ? Math.min(desired, 2) : desired;
    }

    private static int updateFirebats() {
        int myMarines = Util.countUnitTypeSelf(UnitType.Terran_Marine);
        boolean earlyPool = enemyStrat == EnemyStrats.EarlyPool || enemyStrat == EnemyStrats.NinePool;
        boolean enemyMutasOrSpire = enemyHasType(UnitType.Zerg_Mutalisk, UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire);
        int enemyMutas = getNumberEnemyType(UnitType.Zerg_Mutalisk);
        return computeDesiredFirebats(
                getNumberEnemyType(UnitType.Zerg_Zergling), myMarines, earlyPool, enemyMutasOrSpire, enemyMutas);
    }

    private static boolean canTrainVessels() {
        boolean tower = false;
        boolean science = false;
        for (Unit u : getGs().tech.UBs) {
            if (u.getType() == UnitType.Terran_Control_Tower) tower = true;
            else if (u.getType() == UnitType.Terran_Science_Facility) science = true;
            if (science && tower) break;
        }
        return science && tower;
    }

    private static void updateMaxAmountTypes() {
        if (getGs().getStrat().trainUnits.contains(UnitType.Terran_Goliath)) getGs().maxGoliaths = updateGoliaths();
        if (canTrainVessels()) getGs().maxVessels = updateVessels();
        if (getGs().getStrat().trainUnits.contains(UnitType.Terran_Firebat)) getGs().maxBats = updateFirebats();
        getGs().maxValkyries = updateValkyries();
    }

    /**
     * Detects if the enemy its doing a "Cannon Rush" strat
     */
    private static boolean detectCannonRush() {
        if (getGs().frameCount < 24 * 210 && getGs().enemyStartBase != null) {
            boolean foundForge = false;
            boolean foundGas = enemyHasType(UnitType.Protoss_Assimilator);
            if (exploredMinerals) {
                for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType.isBuilding()).collect(Collectors.toSet())) {
                    if (u.unitType == UnitType.Protoss_Forge && getGs().enemyMainArea != null
                            && getGs().enemyMainArea.equals(getGs().bwem.getMap().getArea(u.tileposition))) {
                        foundForge = true;
                        break;
                    }
                }
            }
            boolean somethingInMyBase = false;
            if (getGs().BLs.size() >= 2) {
                for (UnitInfo u : getGs().unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType.isBuilding()).collect(Collectors.toSet())) {
                    bwem.Area uArea = getGs().bwem.getMap().getArea(u.tileposition);
                    if (uArea != null && (u.unitType == UnitType.Protoss_Pylon || u.unitType == UnitType.Protoss_Photon_Cannon) &&
                            (uArea.equals(getGs().BLs.get(0).getArea())
                                    || uArea.equals(getGs().BLs.get(1).getArea()))) {
                        somethingInMyBase = true;
                        break;
                    }
                }
            }
            if ((foundForge && !foundGas) || somethingInMyBase) {
                enemyStrat = EnemyStrats.CannonRush;
                Util.sendText("Cannon rusher T_T");
                getGs().playSound("rushed.mp3");
                getGs().setStrat(new FullMech());
                getGs().getStrat().armyForExpand += 10; // TODO add preconditions for expanding
                getGs().mil.defendPosition = getRushDefenseAnchor();
                Ecgberht.transition();
                return true;
            }
        }
        return false;
    }

    private static boolean checkExploredEnemyMinerals() {
        if (getGs().enemyStartBase == null) return false;
        for (Mineral m : getGs().enemyStartBase.getMinerals()) {
            if (!getGs().getGame().isExplored(m.getUnit().getInitialTilePosition())) return false;
        }
        return true;
    }

    /**
     * Pure gate deciding whether a detected early-game rush (EarlyPool, NinePool, ZealotRush,
     * CannonRush, or naughty history) is still actively threatening us.
     * Previously hardcoded to 08:00, which trapped Ecgberht on 1 base for 8-14 minutes against
     * 9-Pool -> 3-Hatch Zerg macro transitions.
     */
    public static boolean isEarlyRushStillActive(
            int frameCount,
            boolean rushStratDetected,
            int myArmySize,
            boolean hasCompletedBunker,
            boolean enemyTransitionedToTech) {
        if (!rushStratDetected) return false;
        if (frameCount > 24 * 60 * 5) return false;
        if (frameCount >= 24 * 60 * 4 && (myArmySize >= 8 || (hasCompletedBunker && myArmySize >= 5))) {
            return false;
        }
        if (enemyTransitionedToTech && frameCount >= 24 * 225 && (hasCompletedBunker || myArmySize >= 6)) {
            return false;
        }
        return true;
    }

    public static boolean enemyIsRushing() {
        if (getGs().frameCount > RUSH_END_FRAME) return false;
        boolean rushStratDetected = enemyStrat == EnemyStrats.ZealotRush || enemyStrat == EnemyStrats.EarlyPool
                || enemyStrat == EnemyStrats.CannonRush || enemyStrat == EnemyStrats.NinePool
                || enemyStrat == EnemyStrats.MarineRush || getGs().learningManager.isNaughty();
        boolean enemyTech = enemyHasType(
                UnitType.Zerg_Lair, UnitType.Zerg_Spire, UnitType.Zerg_Hydralisk_Den,
                UnitType.Protoss_Cybernetics_Core, UnitType.Terran_Factory);
        if (isEarlyRushStillActive(
                getGs().frameCount,
                rushStratDetected,
                getGs().getArmySize(),
                !getGs().tech.DBs.isEmpty(),
                enemyTech)) {
            return true;
        }
        boolean raceCheck = false;
        switch (getGs().enemyRace) {
            case Zerg:
                if (getGs().enemyInBase.stream().filter(u -> u != null && u.unitType == UnitType.Zerg_Zergling).count() >= 4 && getGs().mil.myArmy.size() < 4)
                    raceCheck = true;
                break;
            case Terran:
                if (getGs().enemyInBase.stream().filter(u -> u != null && u.unitType == UnitType.Terran_SCV).count() >= 3 && getGs().mil.myArmy.size() < 3)
                    raceCheck = true;
                else if (getGs().enemyInBase.stream().filter(u -> u != null && u.unitType == UnitType.Terran_Marine).count() > getGs().mil.myArmy.size())
                    raceCheck = true;
                break;
            case Protoss:
                if (getGs().enemyInBase.stream().filter(u -> u != null && u.unitType == UnitType.Protoss_Probe).count() >= 3 && getGs().mil.myArmy.size() < 3)
                    raceCheck = true;
                else if (getGs().enemyInBase.stream().filter(u -> u != null && u.unitType == UnitType.Protoss_Zealot).count() >= 3 && getGs().mil.myArmy.size() < 6)
                    raceCheck = true;
                break;
        }
        return raceCheck;
    }

    public static boolean enemyHasAirOrCloakedThreats() {
        if (cloakedThreats) return true;
        switch (getGs().enemyRace) {
            case Zerg:
                cloakedThreats = mainEnemyHasType(UnitType.Zerg_Lurker) || mainEnemyHasType(UnitType.Zerg_Mutalisk)
                        || isEarlyLurkerThreat(
                                getGs().frameCount,
                                mainEnemyHasType(UnitType.Zerg_Hydralisk_Den),
                                mainEnemyHasType(UnitType.Zerg_Lair, UnitType.Zerg_Hive),
                                mainEnemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg),
                                getNumEnemyBases(mainEnemy));
                break;
            case Terran:
                cloakedThreats = mainEnemyHasType(UnitType.Terran_Wraith, UnitType.Terran_Starport);                break;
            case Protoss:
                cloakedThreats = mainEnemyHasType(UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives)
                        || mainEnemyHasType(UnitType.Protoss_Carrier);
                break;
        }
        if (cloakedThreats && getGs().getStrat().numBays == 0) getGs().getStrat().numBays++;
        return cloakedThreats;
    }

    public enum EnemyStrats {Unknown, EarlyPool, ZealotRush, MarineRush, CannonRush, ProtossFE, NinePool, FastHatch, BioPush, MechRush, MutaliskRush, LurkerRush}
}







