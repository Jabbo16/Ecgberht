package ecgberht;

import ecgberht.BehaviourTrees.Repair.CheckBuildingFlames;
import ecgberht.Clustering.Cluster;
import ecgberht.Simulation.SimInfo;
import ecgberht.Util.RangedMicro;
import ecgberht.Util.SquadMovement;
import ecgberht.Util.Util;
import bwapi.Order;
import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static ecgberht.Ecgberht.getGs;

public class SquadManager {

    public Map<Integer, Squad> squads = new TreeMap<>();
    UnitInfo scoutEjector = null;
    final Containment containment = new Containment();
    final SiegeLine siegeLine = new SiegeLine(containment);
    private final Map<Integer, Integer> lastBunkerUnloadFrame = new java.util.HashMap<>();
    private final Set<Integer> bunkersHelpingMiners = new java.util.HashSet<>();
    private int lastRaidFrame = -RAID_MEMORY_FRAMES;
    private final Map<Integer, Integer> lastBunkerGarrisonFrame = new java.util.HashMap<>();
    private final Map<Integer, Integer> lastBunkerUnloadLoadedCount = new java.util.HashMap<>();
    private final Map<Integer, Integer> bunkerFailedUnloadStreak = new java.util.HashMap<>();

    private static final int MIN_ZERGLINGS_TO_WAIT = 4;
    private static final int RAID_RADIUS_PX = 320;
    private static final int RAID_MEMORY_FRAMES = 48;
    public static final int BUNKER_MIN_GARRISON_HOLD_FRAMES = 120; // 5s hysteresis before unloading

    /**
     * Pure guard for Bunker boarding commands: stops spamming rightClick against a full Bunker
     * (4/4 Marines) or re-issuing EnterTransport every 8 frames.
     */
    public static boolean shouldOrderMarineIntoBunker(
            int bunkerLoadedCount,
            boolean marineInTransport,
            boolean alreadyEnteringThisBunker,
            int framesSinceLastCmd) {
        if (bunkerLoadedCount >= 4 || marineInTransport || alreadyEnteringThisBunker) return false;
        return framesSinceLastCmd >= 16;
    }

    /**
     * Pure hysteresis and backoff guard for Bunker.unloadAll(): prevents load/unload chatter
     * when enemies hover near 576px and prevents 150+ UnloadAll loops if a Bunker exit is blocked.
     */
    public static boolean shouldUnloadBunker(
            int loadedCount,
            boolean shouldGarrison,
            int framesSinceGarrison,
            int framesSinceLastUnload,
            int failedUnloadStreak) {
        if (loadedCount <= 0 || shouldGarrison) return false;
        if (framesSinceGarrison < BUNKER_MIN_GARRISON_HOLD_FRAMES) return false;
        int minCooldown = failedUnloadStreak <= 0 ? 48 : (failedUnloadStreak == 1 ? 120 : 240);
        return framesSinceLastUnload >= minCooldown;
    }

    /** Reinforcements that reach the army that waits join it, even when they are more. */
    static int overlapScore(int overlap, Squad.Status previous, int squadSize, boolean mayJoin) {
        return mayJoin && overlap > 0 && previous == Squad.Status.CONTAIN ? overlap + squadSize : overlap;
    }

    /** Away from the place, one unit that comes back must not send the army at home out. */
    private boolean mayJoinArmy(Squad squad, Map<Integer, Squad> previousSquads) {
        return !getGs().mil.defense && containment.isNearPlace(squad.getSquadCenter())
                && previousSquads.values().stream().noneMatch(p -> p.status == Squad.Status.DEFENSE
                && p.members.stream().anyMatch(squad.members::contains));
    }

    public void createSquads(List<Cluster> friendly) {
        Map<Integer, Squad> previousSquads = new TreeMap<>(squads);
        squads.clear();
        int counter = 0;
        for (Cluster c : friendly) {
            Squad s = new Squad(counter, new Position((int) c.modeX, (int) c.modeY), getGs().sim.getSimulation(c));
            // Preserve previous squad state (status, hysteresis timestamp, attack target) via maximum member overlap
            Squad bestPrev = null;
            int bestOverlap = 0;
            boolean mayJoin = mayJoinArmy(s, previousSquads);
            for (Squad prev : previousSquads.values()) {
                if (prev == null || prev.members.isEmpty()) continue;
                int overlap = 0;
                for (UnitInfo m : s.members) {
                    if (prev.members.contains(m)) overlap++;
                }
                overlap = overlapScore(overlap, prev.status, s.members.size(), mayJoin);
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    bestPrev = prev;
                }
            }
            if (bestPrev != null) {
                s.inheritTemporalState(bestPrev);
            }
            squads.put(counter, s);
            counter++;
        }
    }

    public static boolean shouldEjectScout(boolean loneScoutInBase, boolean proxy, boolean enemyIsRushing) {
        return loneScoutInBase && !proxy && !enemyIsRushing;
    }

    /** The closest free Marine in our base shoots the enemy scout. */
    private UnitInfo chooseScoutEjector() {
        UnitInfo scout = getGs().scoutInBase;
        if (!shouldEjectScout(scout != null && Util.isInOurBases(scout), getGs().getStrat().proxy,
                IntelligenceAgency.enemyIsRushing())) return null;
        return squads.values().stream().flatMap(s -> s.members.stream())
                .filter(u -> u.unitType == UnitType.Terran_Marine && u.unit.getTransport() == null && Util.isInOurBases(u)
                        && getGs().tech.DBs.values().stream().noneMatch(assigned -> assigned.contains(u)))
                .min(Comparator.comparingDouble(u -> u.getDistance(scout))).orElse(null);
    }

    void updateSquadOrderAndMicro() {
        int scoutBases = getGs().baseManager != null ? getGs().baseManager.getScoutingBasesSorted().size() : 0;
        boolean skipBaseScout = ecgberht.Util.ScenarioDetector.shouldSkipBaseScouting(
                getGs().testScenarioMode, scoutBases, getGs().scoutSLs.size());
        if (!skipBaseScout && getGs().getArmySize() > 5) {
            boolean hasVultureScout = ecgberht.Agents.VultureAgent.designatedScout != null
                    && ecgberht.Agents.VultureAgent.designatedScout.unit.exists()
                    && getGs().mil.agents.containsValue(ecgberht.Agents.VultureAgent.designatedScout);
            if (hasVultureScout && getGs().designatedBaseScout != null) {
                Unit oldScout = getGs().designatedBaseScout.myUnit;
                getGs().mil.agents.remove(oldScout);
                if (oldScout.exists()) {
                    if (oldScout.getType() == UnitType.Terran_Wraith
                            && !getGs().getStrat().name.equals("PlasmaWraithHell")) {
                        getGs().mil.agents.put(oldScout, new ecgberht.Agents.WraithAgent(oldScout, getGs().pickShipName()));
                    } else {
                        UnitInfo oldUI = getGs().unitStorage.getAllyUnits().get(oldScout);
                        if (oldUI != null) getGs().mil.myArmy.add(oldUI);
                    }
                }
                getGs().designatedBaseScout = null;
            }
            if (!hasVultureScout && (getGs().designatedBaseScout == null || !getGs().designatedBaseScout.myUnit.exists())) {
                UnitInfo scoutInfo = null;
                for (Squad s : squads.values()) {
                    for (UnitInfo u : s.members) {
                        if (u.unitType == UnitType.Terran_Marine) {
                            boolean assignedToBunker = getGs().tech.DBs.values().stream().anyMatch(set -> set.contains(u));
                            if (assignedToBunker) continue;
                            scoutInfo = u;
                            break;
                        }
                    }
                    if (scoutInfo != null) {
                        s.members.remove(scoutInfo);
                        break;
                    }
                }
                if (scoutInfo == null) {
                    for (Map.Entry<Unit, ecgberht.Agents.Agent> entry : getGs().mil.agents.entrySet()) {
                        Unit u = entry.getKey();
                        if (u.getType() == UnitType.Terran_Wraith) {
                            if (entry.getValue() instanceof ecgberht.Agents.WraithAgent) {
                                getGs().shipNames.add(((ecgberht.Agents.WraithAgent) entry.getValue()).name);
                            }
                            scoutInfo = getGs().unitStorage.getAllyUnits().get(u);
                            break;
                        }
                    }
                }

                if (scoutInfo != null) {
                    getGs().designatedBaseScout = new ecgberht.Agents.BaseScoutAgent(scoutInfo.unit);
                    getGs().mil.agents.put(scoutInfo.unit, getGs().designatedBaseScout);
                    getGs().mil.myArmy.remove(scoutInfo);
                }
            }
        }

        // Find the largest main combat squad so small newly-trained reinforcement groups rally to it first
        Squad mainSquad = null;
        int mainSquadPower = 0;
        for (Squad s : squads.values()) {
            if (s.members.isEmpty() || s.getSquadCenter() == null) continue;
            int power = s.getSquadMembersCount();
            if (power > mainSquadPower) {
                mainSquadPower = power;
                mainSquad = s;
            }
        }
        boolean globalDefense = getGs().mil.defense;
        boolean isProxy = getGs().getStrat() != null && getGs().getStrat().proxy;
        int enemyKnownBases = getGs().baseManager != null ? getGs().baseManager.getEnemyBases().size() : 0;
        for (Squad s : squads.values()) {
            if (s.members.isEmpty()) continue;
            if (mainSquad != null && s != mainSquad && s.getSquadCenter() != null && mainSquad.getSquadCenter() != null) {
                boolean onSeparateRaid = enemyKnownBases >= 2
                        && s.getSquadMembersCount() >= 4
                        && s.attack != null && mainSquad.attack != null
                        && s.attack.getApproxDistance(mainSquad.attack) > 512.0;
                if (onSeparateRaid) continue;
                double dist = s.getSquadCenter().getApproxDistance(mainSquad.getSquadCenter());
                if (SquadMovement.shouldMergeSmallSquad(s.getSquadMembersCount(), mainSquadPower, dist, globalDefense, isProxy)
                        && (s.status == Squad.Status.ATTACK || s.status == Squad.Status.ADVANCE)
                        && !containment.isAttacking(s)) {
                    s.giveAttackOrder(mainSquad.getSquadCenter());
                }
            }
        }

        UnitInfo previousEjector = scoutEjector;
        scoutEjector = chooseScoutEjector();
        // An idle Marine keeps its attack order, so it would follow the scout out of the base
        if (previousEjector != null && previousEjector != scoutEjector && previousEjector.unit.exists()
                && previousEjector.unit.getLastCommandFrame() != getGs().frameCount) {
            previousEjector.unit.stop(false);
        }
        containment.update();
        siegeLine.update();
        squads.values().stream().filter(u -> !u.members.isEmpty()).forEach(Squad::updateSquad);
        squads.values().stream().filter(u -> !u.members.isEmpty()).forEach(Squad::runSquad);
    }

    /** Outside, the first Marines would meet the Zerglings before they reach the Bunker. */
    /** Zealots that run past the Bunker kill the miners out of its range. */
    static boolean isRaidingMiners(UnitInfo e) {
        return e.unitType == UnitType.Protoss_Zealot && e.visible && getGs().frameCount <= IntelligenceAgency.RUSH_END_FRAME
                && getGs().CCs.values().stream().anyMatch(cc -> cc.getDistance(e.lastPosition) <= RAID_RADIUS_PX);
    }

    private static boolean waitsForZerglings(boolean bunkerInNatural) {
        return bunkerInNatural && getGs().getArmySize() < CheckBuildingFlames.SAFE_ARMY_SIZE
                && IntelligenceAgency.countKnownEnemies(UnitType.Zerg_Zergling) >= MIN_ZERGLINGS_TO_WAIT;
    }

    static boolean isLurkerOnTheWay(Position from, Position to) {
        return getGs().unitStorage.getEnemyUnits().values().stream().anyMatch(e -> e.unitType == UnitType.Zerg_Lurker && e.lastPosition != null
                && ecgberht.Util.RangedMicro.isRememberedUndetectedLurkerForBio(true, e.burrowed, e.visible, e.detected, e.lastPositionValid,
                getGs().frameCount - e.lastVisibleFrame, 0)
                && ecgberht.Util.RangedMicro.isLurkerOnTheWay(from.getX(), from.getY(), to.getX(), to.getY(),
                e.lastPosition.getX(), e.lastPosition.getY()));
    }

    void updateBunkers() {
        int frame = getGs().frameCount;
        Position defPos = getGs().mil.defendPosition;
        bwem.Area mainArea = (getGs().mainCC != null && getGs().mainCC.first != null)
                ? getGs().mainCC.first.getArea() : null;
        bwem.Area natArea = getGs().naturalArea;
        boolean expandedToNatural = getGs().holdsNaturalLine();
        if (getGs().unitStorage.getEnemyUnits().values().stream().anyMatch(SquadManager::isRaidingMiners)) lastRaidFrame = frame;
        boolean raided = frame - lastRaidFrame < RAID_MEMORY_FRAMES;
        boolean defendsBase = getGs().mil.defense
                && getGs().enemyInBase.stream().anyMatch(e -> e.unitType != UnitType.Zerg_Mutalisk);
        if (!raided) bunkersHelpingMiners.clear();

        // Process frontline/natural bunkers closest to defendPosition FIRST so rear bunkers never steal Marines
        List<Map.Entry<Unit, Set<UnitInfo>>> sortedBunkers = new ArrayList<>(getGs().tech.DBs.entrySet());
        if (defPos != null) {
            sortedBunkers.sort(Comparator.comparingDouble(e ->
                    (e.getKey() != null && e.getKey().exists())
                            ? e.getKey().getPosition().getApproxDistance(defPos)
                            : Double.MAX_VALUE));
        }

        for (Map.Entry<Unit, Set<UnitInfo>> bunkerEntry : sortedBunkers) {
            Unit bunker = bunkerEntry.getKey();
            Set<UnitInfo> assigned = bunkerEntry.getValue();
            if (bunker == null || !bunker.exists() || !bunker.isCompleted()) continue;

            // Clean up dead or non-existent Marines from assigned tracking
            assigned.removeIf(u -> u == null || u.unit == null || !u.unit.exists());

            bwem.Area bunkerArea = (getGs().bwem != null && getGs().bwem.getMap() != null)
                    ? getGs().bwem.getMap().getArea(bunker.getTilePosition()) : null;
            boolean bunkerInMain = mainArea != null && mainArea.equals(bunkerArea);
            boolean bunkerInNat = natArea != null && natArea.equals(bunkerArea);
            double distToDef = defPos != null ? bunker.getPosition().getApproxDistance(defPos) : 0.0;
            boolean obsoleteMain = ecgberht.Util.RangedMicro.isObsoleteMainBunker(
                    expandedToNatural, bunkerInMain, bunkerInNat, distToDef);

            UnitInfo bunkerUI = getGs().unitStorage.getAllyUnits().get(bunker);
            SimInfo bunkerSim = bunkerUI != null ? getGs().sim.getSimulation(bunkerUI, SimInfo.SimType.MIX) : null;
            boolean hasSimEnemies = bunkerSim != null
                    && bunkerSim.enemies.stream().anyMatch(e -> e.unitType != UnitType.Zerg_Mutalisk);

            boolean currentlyLoaded = !bunker.getLoadedUnits().isEmpty();
            // Hysteresis: keep loaded Marines inside while enemies remain within 640px (prevents load/unload ping-pong)
            double approachRadius = currentlyLoaded ? 640.0 : 480.0;
            boolean hasApproachingEnemies = false;
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e == null || e.lastPosition == null || !e.lastPositionValid || e.unitType.isBuilding() || e.unitType.isWorker()) continue;
                boolean stealthThreat = e.burrowed || e.cloaked
                        || e.unitType == UnitType.Zerg_Lurker
                        || e.unitType == UnitType.Protoss_Dark_Templar;
                int maxMemoryFrames = stealthThreat ? 24 * 15 : 24 * 8;
                if (!e.visible && frame - e.lastVisibleFrame > maxMemoryFrames) continue;
                boolean isThreat = e.unitType.canAttack() || e.unitType.isSpellcaster()
                        || e.unitType == UnitType.Protoss_Carrier
                        || e.unitType == UnitType.Protoss_Reaver;
                if (!isThreat) continue;
                if (RangedMicro.threatensBunker(e.unitType == UnitType.Zerg_Mutalisk, currentlyLoaded || !assigned.isEmpty(),
                        bunker.getPosition().getApproxDistance(e.lastPosition), approachRadius)) {
                    hasApproachingEnemies = true;
                    break;
                }
            }

            // The next Zealot at the Bunker does not call the Marines back from the fight
            boolean passedBy = raided && getGs().unitStorage.getEnemyUnits().values().stream().noneMatch(e ->
                    e.visible && !e.unitType.isBuilding() && !e.unitType.isWorker()
                            && !(e.unitType == UnitType.Protoss_Zealot && bunkersHelpingMiners.contains(bunker.getID()))
                            && bunker.getDistance(e.lastPosition) <= RAID_RADIUS_PX);
            if (passedBy) bunkersHelpingMiners.add(bunker.getID());

            boolean shouldGarrison = !passedBy && ecgberht.Util.RangedMicro.shouldGarrisonBunker(
                    hasSimEnemies,
                    IntelligenceAgency.enemyIsRushing(),
                    defendsBase,
                    // Dragoons kill the Marines outside before they can enter
                    hasApproachingEnemies || waitsForZerglings(bunkerInNat) || bunkerInNat && getGs().wantsNexusBunker(),
                    obsoleteMain);

            if (shouldGarrison) {
                int loadedCount = bunker.getLoadedUnits().size();
                if (loadedCount > 0) {
                    lastBunkerGarrisonFrame.put(bunker.getID(), frame);
                    bunkerFailedUnloadStreak.remove(bunker.getID());
                    lastBunkerUnloadLoadedCount.remove(bunker.getID());
                }
                // Count Marines already inside or walking to this Bunker
                int walkingCount = 0;
                for (UnitInfo u : assigned) {
                    if (u.unitType == UnitType.Terran_Marine && u.unit.getTransport() == null) {
                        walkingCount++;
                    }
                }
                int slotsNeeded = Math.max(0, 4 - loadedCount - walkingCount);

                // Search across ALL Marines in our army/squads (obsolete main bunkers only pull very local Marines)
                double maxPullDist = obsoleteMain ? 384.0 : (getGs().mil.defense ? 1100.0 : 750.0);
                while (slotsNeeded > 0) {
                    UnitInfo bestMarine = null;
                    double bestDist = Double.MAX_VALUE;
                    for (UnitInfo u : getGs().mil.myArmy) {
                        if (u == null || u.unitType != UnitType.Terran_Marine || !u.unit.exists()) continue;
                        Unit m = u.unit;
                        if (m.getTransport() != null) continue;
                        boolean alreadyAssignedSomewhere = getGs().tech.DBs.values().stream().anyMatch(s -> s.contains(u));
                        if (alreadyAssignedSomewhere || isLurkerOnTheWay(m.getPosition(), bunker.getPosition())) continue;
                        double dist = m.getDistance(bunker);
                        if (dist <= maxPullDist && dist < bestDist) {
                            bestDist = dist;
                            bestMarine = u;
                        }
                    }
                    if (bestMarine == null) break;
                    assigned.add(bestMarine);
                    slotsNeeded--;
                }

                assigned.removeIf(u -> {
                    if (u.unitType != UnitType.Terran_Marine || u.unit.getTransport() != null
                            || !isLurkerOnTheWay(u.unit.getPosition(), bunker.getPosition())) return false;
                    if (u.unit.getOrder() == Order.EnterTransport) u.unit.stop();
                    return true;
                });
                // Release overflow unloaded Marines once the Bunker is full so they fight instead of spamming rightClick
                if (bunker.getLoadedUnits().size() >= 4) {
                    assigned.removeIf(u -> u.unitType == UnitType.Terran_Marine && u.unit.getTransport() == null);
                }

                // Actively order all assigned unloaded Marines to enter the Bunker
                int currentLoaded = bunker.getLoadedUnits().size();
                for (UnitInfo u : assigned) {
                    if (u.unitType != UnitType.Terran_Marine) continue;
                    Unit m = u.unit;
                    boolean alreadyEntering = m.getOrder() == Order.EnterTransport
                            && bunker.equals(m.getOrderTarget());
                    if (!shouldOrderMarineIntoBunker(
                            currentLoaded, m.getTransport() != null, alreadyEntering, frame - m.getLastCommandFrame())) {
                        continue;
                    }
                    m.rightClick(bunker, false);
                }
            } else {
                int bid = bunker.getID();
                int loadedNow = bunker.getLoadedUnits().size();
                if (loadedNow == 0) {
                    bunkerFailedUnloadStreak.remove(bid);
                    lastBunkerUnloadLoadedCount.remove(bid);
                } else {
                    int lastUnload = lastBunkerUnloadFrame.getOrDefault(bid, -1000);
                    int lastGarrison = lastBunkerGarrisonFrame.getOrDefault(bid, -1000);
                    int streak = bunkerFailedUnloadStreak.getOrDefault(bid, 0);
                    if (shouldUnloadBunker(loadedNow, false, passedBy ? BUNKER_MIN_GARRISON_HOLD_FRAMES : frame - lastGarrison, frame - lastUnload, streak)
                            && frame - bunker.getLastCommandFrame() >= 8) {
                        Integer prevLoaded = lastBunkerUnloadLoadedCount.get(bid);
                        if (prevLoaded != null && loadedNow >= prevLoaded) {
                            bunkerFailedUnloadStreak.put(bid, streak + 1);
                        } else {
                            bunkerFailedUnloadStreak.put(bid, 0);
                        }
                        lastBunkerUnloadLoadedCount.put(bid, loadedNow);
                        lastBunkerUnloadFrame.put(bid, frame);
                        bunker.unloadAll();
                    }
                }
                assigned.clear();
            }
        }
    }
}




