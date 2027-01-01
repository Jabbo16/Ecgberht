package ecgberht.Agents;

import bwem.Area;
import bwem.Base;
import ecgberht.BuildingMap;
import ecgberht.IntelligenceAgency;
import ecgberht.Simulation.SimInfo;
import ecgberht.UnitInfo;
import ecgberht.Util.ColorUtil;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.bk.ass.path.Result;
import bwapi.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static ecgberht.Ecgberht.getGs;

public class WorkerScoutAgent extends Agent {
    private Unit unit;
    private final Map<TilePosition, Zone> zones = new HashMap<>();
    private final Map<TilePosition, Integer> lastSeen = new HashMap<>();
    private TilePosition scoutTile = null;
    private Base enemyBase;
    private Status status = Status.IDLE;
    private Unit disrupter = null;
    private Unit proxier = null;
    private boolean stoppedDisrupting = false;
    private boolean finishedDisrupting = false;
    private SimInfo mySim;
    private List<TilePosition> validTiles = new ArrayList<>();
    private boolean ableToProxy = false;
    private TilePosition proxyTile = null;
    private int totalBlockFrames = 0;
    private int holdOutsideStartFrame = -1;
    private int escapeLockUntilFrame = -1000;
    private double coreSeen = 0.0;
    private int lastNaturalVisitFrame = -1000;
    private int blockDancePhase = 0;
    private Position exploreTarget = null;
    private int droneFrame = -1000;
    private Position hidingPosition = null;
    private int hidingFrame = -1000;
    private int exploreTargetDist = 0;
    private int exploreProgressFrame = 0;
    private boolean wayBlocked = false;
    private Position lureTarget = null;
    private int lastChasedFrame = -1;

    public static final int SCOUT_RETREAT_HP = 28;
    public static final int SCOUT_BLOCK_MIN_HP = 34;
    private static final int SCOUT_HURT_HP = 48;
    public static final int MAX_NATURAL_BLOCK_FRAMES = 24 * 24; // ~24s max blocking so we still scout tech
    public static final int REPOKE_INTERVAL_FRAMES = 24 * 22;   // ~22s between safe re-pokes into main
    public static final int ESCAPE_COMMIT_FRAMES = 28;          // ~1.2s commit after threat escape (stops 1-frame ping-pong)
    public static final double NATURAL_PEEK_THREAT_CLEAR_DIST = 320.0;
    private static final int WAY_BLOCKED_FRAMES = 24 * 5;
    private static final int MAX_SLOW_THREATS = 2;
    private static final int MAX_RANGED_THREATS = 1;
    private static final int DODGE_DIST = 320;
    private static final int LURE_REACHED_DIST = 320;
    private static final int CHASE_OVER_FRAMES = 24 * 4;
    private static final int HIDING_MARGIN = 64;
    private static final int STEP_PX = 96;
    private static final int STEP_DIRECTIONS = 24;
    private static final double SAFE_GAP = 64.0;
    private static final double SCV_RADIUS = 12.0;
    private static final int SCV_REACH = 32;
    private static final int CORE_RADIUS = 250;
    private static final int CREEP_RADIUS = 384;
    private static final int NATURAL_RADIUS = 160;
    private static final int MINERAL_LINE_DIST = 96;
    private static final int WORKER_LINE_MARGIN = 64;
    private static final int DEAD_END_DIST = 224;
    private static final int DRONE_COMING_DIST = 320;
    private static final int DRONE_GONE_FRAMES = 24 * 10;
    /** A 9 Pool has started its Spawning Pool by now. */
    private static final int LATE_POOL_FRAME = 24 * 88;
    private static final int CORE_MAX_AGE = 24 * 20;
    private static final double CORE_SEEN_TO_BLOCK = 0.8;

    /**
     * Pure survival check: determines when the SCV scout should exit the enemy main
     * instead of circling inside to its death.
     */
    public static boolean shouldRetreatFromMain(
            int hp,
            boolean fastThreatClose,
            boolean enemyStaticDefClose,
            int slowThreatsClose,
            int rangedThreatsClose,
            boolean multipleWorkersAttacking,
            boolean singleWorkerThreatAtLowHp) {
        if (fastThreatClose || enemyStaticDefClose) return true;
        if (slowThreatsClose > (hp <= SCOUT_RETREAT_HP ? 0 : MAX_SLOW_THREATS)) return true;
        if (rangedThreatsClose > (hp <= SCOUT_HURT_HP ? 0 : MAX_RANGED_THREATS)) return true;
        return multipleWorkersAttacking || singleWorkerThreatAtLowHp;
    }

    /** Frame in which a place is worth another look. The scout goes to the lowest one. */
    static int nextLookFrame(Zone zone, int lastSeen, Race enemyRace, int enemyBases) {
        switch (zone) {
            case CORE:
                return lastSeen + 24 * 5;
            case MAIN:
                return lastSeen + 24 * 33;
            case OUTER:
                // Zerg builds only on creep
                return enemyRace == Race.Zerg ? Integer.MAX_VALUE : lastSeen + 24 * 33;
            default:
                if (enemyBases > 1) return Integer.MAX_VALUE;
                return lastSeen + (enemyRace == Race.Zerg ? 24 * 25 : 24 * 40);
        }
    }

    /** The SCV already blocks for free, so the building waits for a Drone that comes to expand. */
    static boolean shouldDropBlocker(boolean needsMinerals, boolean worthIt) {
        return !needsMinerals && worthIt;
    }

    /**
     * Pure 12-Hatch disruption check: zero-mineral body-block on the enemy natural Hatchery tile
     * when Zerg is on 1 base with no Zerglings/completed Pool yet.
     */
    public static boolean shouldBlockEnemyNatural(
            Race enemyRace,
            int frameCount,
            int enemyBaseCount,
            boolean enemyHasCombatUnits,
            boolean enemyPoolCompleted,
            int totalBlockFrames,
            int hp,
            boolean isProxyStrat) {
        if (enemyRace != Race.Zerg || isProxyStrat) return false;
        if (enemyBaseCount > 1 || enemyHasCombatUnits) return false;
        if (hp < SCOUT_BLOCK_MIN_HP) return false;
        if (totalBlockFrames >= MAX_NATURAL_BLOCK_FRAMES) return false;
        if (frameCount < 24 * 55 || frameCount > 24 * 170) return false;
        // Stop blocking once Spawning Pool is completed (Zerglings imminent)
        return !enemyPoolCompleted;
    }

    /**
     * When blocking a Zerg 12-Hatch at the enemy natural, an SCV (60 HP) wins 1v1 against
     * a lone Drone (40 HP): attack it to kill or force a retreat while keeping the natural blocked.
     */
    public static boolean shouldAttackNaturalDrone(
            int myHp,
            int dronesNearNatural,
            boolean enemyCombatNearby,
            double distToNaturalCenter,
            int droneHp) {
        if (enemyCombatNearby || dronesNearNatural != 1) return false;
        if (distToNaturalCenter > 160.0) return false;
        return myHp > SCOUT_RETREAT_HP && myHp >= droneHp;
    }

    /**
     * Pure worker hostility check: passive enemy workers mining nearby must NOT trigger
     * a main-base retreat; only count workers actively attacking or targeting our scout.
     */
    public static boolean isEnemyWorkerHostileToScout(
            boolean inAttackers,
            boolean targetingScout,
            boolean isAttackingAny,
            double distPx) {
        if (inAttackers || targetingScout) return true;
        return isAttackingAny && distPx <= 64.0;
    }

    /**
     * Pure hysteresis guard for peeking the enemy natural while in HOLD_OUTSIDE:
     * requires the escape commit timer to expire and nearby threats to be safely clear
     * so the SCV never 1-frame ping-pongs between escape vector and natural center.
     */
    public static boolean shouldPeekNaturalFromOutside(
            int enemyBases,
            int framesSinceNaturalVisit,
            int hp,
            boolean anyThreatNearby,
            double closestThreatDist,
            int frameCount,
            int escapeLockUntilFrame) {
        if (enemyBases > 1) return false;
        if (hp <= SCOUT_RETREAT_HP) return false;
        if (anyThreatNearby || closestThreatDist <= NATURAL_PEEK_THREAT_CLEAR_DIST) return false;
        if (frameCount < escapeLockUntilFrame) return false;
        return framesSinceNaturalVisit >= 24 * 14;
    }

    /**
     * Decide when a surviving scout watching outside the enemy natural should safely re-poke
     * to gather updated tech timings (Pool, Gas, Lair, Hydralisk Den, Spire, expansion).
     */
    public static boolean shouldRepokeMain(int framesOutside, boolean threatsNearby, int frameCount) {
        if (threatsNearby) return false;
        if (frameCount > 24 * 60 * 7) return false;
        return framesOutside >= REPOKE_INTERVAL_FRAMES;
    }

    /** The chasers gave up, so the enemy main is worth another look. */
    static boolean shouldScoutAgain(int lastChasedFrame, boolean threatsNearby, int frameCount) {
        return lastChasedFrame >= 0 && !threatsNearby && frameCount - lastChasedFrame >= CHASE_OVER_FRAMES;
    }

    public WorkerScoutAgent(Unit unit, Base enemyBase) {
        super(unit);
        this.unit = unit;
        this.enemyBase = enemyBase;
        canProxyInThisMap();
    }

    private void canProxyInThisMap() {
        if (this.enemyBase == null || getGs().enemyNaturalBase == null) return;
        Area enemyArea = this.enemyBase.getArea();
        Set<TilePosition> tilesArea = getGs().map.getTilesArea(enemyArea);
        if (tilesArea == null) return;
        Result path = getGs().silentCartographer.getWalkablePath(enemyBase.getLocation().toWalkPosition(), getGs().enemyNaturalBase.getLocation().toWalkPosition());
        for (TilePosition t : tilesArea) {
            if (!getGs().map.tileBuildable(t, UnitType.Terran_Factory)) continue;
            if (t.getDistance(Util.getUnitCenterPosition(enemyBase.getLocation().toPosition(), UnitType.Zerg_Hatchery).toTilePosition()) <= 13)
                continue;
            if (enemyBase.getGeysers().stream().anyMatch(u -> t.getDistance(u.getCenter().toTilePosition()) <= 9))
                continue;
            if (path.path.stream().anyMatch(u -> t.getDistance(new WalkPosition(u.x, u.y).toTilePosition()) <= 10))
                continue;
            validTiles.add(t);
        }
        if (validTiles.isEmpty()) return;
        double bestDist = 0.0;
        for (TilePosition p : validTiles) {
            double dist = p.getDistance(enemyBase.getLocation());
            if (dist > bestDist) {
                bestDist = dist;
                proxyTile = p;
            }
        }
        if (proxyTile != null) ableToProxy = true;
    }

    public boolean runAgent() {
        try {
            if (unit == null || !unit.exists() || unitInfo == null || !getGs().firstScout) {
                getGs().firstScout = false;
                if (getGs().proxyBuilding != null && !getGs().proxyBuilding.isCompleted())
                    getGs().proxyBuilding.cancelConstruction();
                if (unit != null && unit.exists()) {
                    getGs().workerIdle.add(unit);
                }
                return true;
            }
            if (status == Status.EXPLORE && getGs().getStrat().proxy && mySim != null && mySim.allies.stream().anyMatch(u -> u.unitType == UnitType.Terran_Marine)) {
                getGs().mil.myArmy.add(unitInfo);
                getGs().firstScout = false;
                if (getGs().proxyBuilding != null && !getGs().proxyBuilding.isCompleted())
                    getGs().proxyBuilding.cancelConstruction();
                return true;
            }
            if (zones.isEmpty()) initZones();
            mySim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.GROUND);
            scoutTile = chooseScoutTile();
            updateDisrupter();
            if (getGs().enemyNaturalBase != null
                    && getGs().getGame().isVisible(getGs().enemyNaturalBase.getLocation())) {
                lastNaturalVisitFrame = getGs().frameCount;
            }
            status = chooseNewStatus();
            if (status != Status.EXPLORE) exploreTarget = null;
            switch (status) {
                case EXPLORE:
                    explore();
                    break;
                case BLOCK_NATURAL:
                    blockNatural();
                    break;
                case HOLD_OUTSIDE:
                    holdOutside();
                    break;
                case DISRUPTING:
                    disrupt();
                    break;
                case PROXYING:
                    proxy();
                    break;
                case IDLE:
                    break;
            }
            if (disrupter != null)
                getGs().getGame().drawTextMap(disrupter.getPosition().add(new Position(0, -16)), ColorUtil.formatText("BM!", ColorUtil.White));
            return false;
        } catch (Exception e) {
            System.err.println("Exception WorkerScoutAgent");
            e.printStackTrace();
            return false;
        }
    }

    private void updateDisrupter() {
        if (disrupter != null) {
            if (!disrupter.exists()) finishedDisrupting = true;
            return;
        }
        Unit started = unit.getBuildUnit();
        if (started == null || started.getType() != UnitType.Terran_Engineering_Bay) return;
        disrupter = started;
        status = Status.DISRUPTING;
        getGs().disrupterBuilding = disrupter;
        // It never gives us any technology
        getGs().tech.UBs.remove(disrupter);
        getGs().disrupterFrame = getGs().frameCount;
        getGs().learningManager.onBlockStarted();
    }

    private void proxy() {
        if (proxyTile == null) {
            ableToProxy = false;
            return;
        }
        if (proxier == null) {
            if (unit.getBuildUnit() != null) {
                proxier = unit.getBuildUnit();
                return;
            }
            if (unit.getOrder() != Order.PlaceBuilding) {
                if (proxyTile.getDistance(unitInfo.tileposition) <= 3) {
                    if (!getGs().getGame().canBuildHere(proxyTile, UnitType.Terran_Factory, unit)) {
                        ableToProxy = false;
                        proxyTile = null;
                        return;
                    }
                    if (getGs().frameCount - unit.getLastCommandFrame() >= 8) {
                        unit.build(UnitType.Terran_Factory, proxyTile);
                    }
                } else UtilMicro.move(unit, proxyTile.toPosition());
            }
        }
    }

    private void disrupt() {
        if (disrupter == null) {
            TilePosition natLoc = getGs().enemyNaturalBase.getLocation();
            // The build order fails while the place is unexplored
            if (unit.getPosition().getApproxDistance(getGs().enemyNaturalBase.getCenter()) > NATURAL_RADIUS
                    || !getGs().getGame().canBuildHere(natLoc, UnitType.Terran_Engineering_Bay, unit)) {
                blockNatural();
            } else if (unit.getOrder() != Order.PlaceBuilding && getGs().frameCount - unit.getLastCommandFrame() >= 8) {
                unit.build(UnitType.Terran_Engineering_Bay, natLoc);
            }
            return;
        }
        if (disrupter.getRemainingBuildTime() <= 25) {
            // Unfinished it still blocks, and it can be cancelled for most of its price
            unit.haltConstruction();
            finishedDisrupting = true;
            stoppedDisrupting = true;
            return;
        }
        if (stoppedDisrupting) return;
        if (mySim.enemies.stream().anyMatch(u -> u.unitType == UnitType.Zerg_Zergling && unitInfo.getDistance(u) <= 4 * 32)
                || unit.getHitPoints() <= SCOUT_RETREAT_HP
                || mySim.lose && !unitInfo.attackers.isEmpty()) {
            unit.haltConstruction();
            stoppedDisrupting = true;
            return;
        }
        if (!unitInfo.attackers.isEmpty()) {
            // An SCV that builds has to stop before it can fight back
            if (unit.isConstructing()) unit.haltConstruction();
            else UtilMicro.attack(unitInfo, unitInfo.attackers.iterator().next());
        } else if (!unit.isConstructing() && getGs().frameCount - unit.getLastCommandFrame() >= 8) {
            unit.rightClick(disrupter);
        }
    }

    private static class ThreatScan {
        UnitInfo closestThreat = null;
        double closestThreatDist = Double.MAX_VALUE;
        final List<Danger> dangers = new ArrayList<>();
        boolean fastThreatClose = false;
        boolean enemyStaticDefClose = false;
        int slowThreatsClose = 0;
        int rangedThreatsClose = 0;
        int attackingWorkers = 0;
        boolean anyThreatNearby = false;
        boolean enemyHasCombatVisible = false;
    }

    private ThreatScan scanThreats() {
        ThreatScan scan = new ThreatScan();
        if (mySim == null || mySim.enemies == null) return scan;
        for (UnitInfo e : mySim.enemies) {
            if (e == null || e.unitType == null) continue;
            // A Creep Colony counts as static defense, but it does not shoot
            if (e.unitType == UnitType.Zerg_Creep_Colony || !e.unitType.canAttack() && !Util.isStaticDefense(e)) continue;
            double d = unitInfo.getDistance(e);
            if (Util.isStaticDefense(e)) {
                scan.enemyHasCombatVisible = true;
                if (!e.completed) continue;
                if (d <= DODGE_DIST) scan.dangers.add(dangerOf(e));
                if (d <= e.groundRange + 32) scan.enemyStaticDefClose = true;
                if (d <= Math.max(224.0, e.groundRange + 64.0)) scan.anyThreatNearby = true;
                if (d < scan.closestThreatDist) {
                    scan.closestThreatDist = d;
                    scan.closestThreat = e;
                }
                continue;
            }
            if (e.unitType.isWorker()) {
                boolean targetingUs = e.visible && e.unit != null
                        && unit.equals(e.unit.getOrderTarget());
                boolean attackingAny = e.visible && e.unit != null && e.unit.isAttacking();
                boolean hostile = isEnemyWorkerHostileToScout(
                        unitInfo.attackers.contains(e), targetingUs, attackingAny, d);
                if (hostile) {
                    if (d <= 128.0) scan.attackingWorkers++;
                    if (d <= DODGE_DIST) scan.dangers.add(dangerOf(e));
                    if (d <= 160.0) scan.anyThreatNearby = true;
                    if (d < scan.closestThreatDist) {
                        scan.closestThreatDist = d;
                        scan.closestThreat = e;
                    }
                }
                continue;
            }
            // Non-worker combat unit (Zergling, Marine, Zealot, Hydra, Dragoon, etc.)
            scan.enemyHasCombatVisible = true;
            boolean isRanged = e.groundRange > 48.0;
            if (d <= (isRanged ? e.groundRange + 96.0 : 176.0)) {
                scan.anyThreatNearby = true;
                // The siege tank and the Reaver kill the scout with one hit
                if (e.speed > unitInfo.speed || e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode || e.unitType == UnitType.Protoss_Reaver) scan.fastThreatClose = true;
                else if (isRanged) scan.rangedThreatsClose++;
                else scan.slowThreatsClose++;
            }
            if (d <= DODGE_DIST) scan.dangers.add(dangerOf(e));
            if (d <= 256.0) scan.anyThreatNearby = true;
            if (d < scan.closestThreatDist) {
                scan.closestThreatDist = d;
                scan.closestThreat = e;
            }
        }
        return scan;
    }

    private boolean isEnemyPoolCompleted() {
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e != null && e.unitType == UnitType.Zerg_Spawning_Pool) {
                if (e.completed || (e.visible && e.unit != null && e.unit.isCompleted())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The place in a Protoss main that is farthest out of sight of all the enemies we know, or null if there is none. */
    private Position getHidingPosition() {
        // From outside it would have to pass the army on the ramp
        if (getGs().enemyRace != Race.Protoss || !isInEnemyMain()) return null;
        if (getGs().frameCount - hidingFrame < 24) return hidingPosition;
        hidingFrame = getGs().frameCount;
        List<Danger> eyes = new ArrayList<>();
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e.lastPosition != null) eyes.add(new Danger(e.lastPosition, e.unitType.sightRange() + HIDING_MARGIN));
        }
        hidingPosition = zones.entrySet().stream().filter(z -> z.getValue() != Zone.NATURAL).map(z -> centerOf(z.getKey()))
                .filter(p -> eyes.stream().allMatch(e -> e.gapTo(p) > 0))
                .max(Comparator.comparingDouble(p -> eyes.stream().mapToDouble(e -> e.gapTo(p)).min().orElse(0)))
                .orElse(null);
        return hidingPosition;
    }

    private Position getSafeOutsideWatchPosition() {
        Position myStart = getGs().getPlayer().getStartLocation().toPosition();
        Position ref = getGs().enemyNaturalBase != null
                ? getGs().enemyNaturalBase.getCenter()
                : (enemyBase != null ? enemyBase.getCenter() : getGs().mapCenter);
        if (ref == null) return myStart;
        double dx = myStart.getX() - ref.getX();
        double dy = myStart.getY() - ref.getY();
        double len = Math.hypot(dx, dy);
        if (len < 1.0) return ref;
        // The center of the map is too far from the enemy to look again soon
        for (int dist = 288; dist >= 160; dist -= 64) {
            int tx = (int) Math.round(ref.getX() + (dx / len) * dist);
            int ty = (int) Math.round(ref.getY() + (dy / len) * dist);
            Position watch = new Position(
                    Math.max(32, Math.min(getGs().getGame().mapWidth() * 32 - 32, tx)),
                    Math.max(32, Math.min(getGs().getGame().mapHeight() * 32 - 32, ty)));
            if (watch.isValid(getGs().getGame())
                    && getGs().getGame().isWalkable(watch.toWalkPosition())) {
                return watch;
            }
        }
        return getGs().mapCenter != null ? getGs().mapCenter : myStart;
    }

    private void blockNatural() {
        if (getGs().enemyNaturalBase == null) return;
        Position natCenter = Util.getUnitCenterPosition(
                getGs().enemyNaturalBase.getLocation().toPosition(), UnitType.Zerg_Hatchery);
        double distToNat = unit.getPosition().getApproxDistance(natCenter);
        if (distToNat <= NATURAL_RADIUS) totalBlockFrames++;

        UnitInfo natDrone = findNaturalDrone();
        if (natDrone != null) {
            UtilMicro.attack(unitInfo, natDrone);
            return;
        }

        // Dance slightly inside the Hatchery footprint so a Zerg Drone cannot drop a 12-Hatch
        if (distToNat <= 40 && getGs().frameCount % 16 == 0) {
            blockDancePhase = (blockDancePhase + 1) % 4;
        }
        int ox = (blockDancePhase == 0 || blockDancePhase == 1) ? 20 : -20;
        int oy = (blockDancePhase == 0 || blockDancePhase == 2) ? 16 : -16;
        Position target = natCenter.add(new Position(ox, oy));
        if (target.isValid(getGs().getGame())) {
            UtilMicro.move(unit, target);
        } else {
            UtilMicro.move(unit, natCenter);
        }
    }

    /** Empty bases keep the chasers busy, and the way home would only bring them to us. */
    private Position getLureTarget(UnitInfo chaser) {
        Position pos = unit.getPosition();
        if (lureTarget != null && pos.getApproxDistance(lureTarget) > LURE_REACHED_DIST) return lureTarget;
        List<Position> places = getGs().bwem.getMap().getBases().stream().filter(this::isEmptyBase).map(Base::getCenter)
                .filter(p -> pos.getApproxDistance(p) > LURE_REACHED_DIST
                        && Util.getGroundDistance(pos, p) != Integer.MAX_VALUE)
                .collect(Collectors.toList());
        Position myStart = getGs().getPlayer().getStartLocation().toPosition();
        lureTarget = places.stream()
                .filter(p -> Util.getGroundDistance(pos, p) < Util.getGroundDistance(chaser.lastPosition, p))
                .max(Comparator.comparingInt(p -> Math.min(Util.getGroundDistance(myStart, p),
                        Util.getGroundDistance(enemyBase.getCenter(), p))))
                .orElseGet(() -> places.stream()
                        .max(Comparator.comparingInt(p -> Util.getGroundDistance(chaser.lastPosition, p)))
                        .orElse(myStart));
        return lureTarget;
    }

    private boolean isEmptyBase(Base base) {
        return !getGs().CCs.containsKey(base) && !base.equals(enemyBase) && !base.equals(getGs().enemyNaturalBase)
                && !base.getArea().equals(getGs().naturalArea)
                && getGs().unitStorage.getEnemyUnits().values().stream().noneMatch(e -> e.unitType.isBuilding()
                && e.lastPosition != null && e.lastPosition.getApproxDistance(base.getCenter()) <= LURE_REACHED_DIST);
    }

    private void holdOutside() {
        int frame = getGs().frameCount;
        if (holdOutsideStartFrame < 0) holdOutsideStartFrame = frame;
        ThreatScan scan = scanThreats();
        // A threat near us puts the next look at the natural off, so the scout does not go back and forth
        if (scan.closestThreatDist <= NATURAL_PEEK_THREAT_CLEAR_DIST) lastNaturalVisitFrame = frame;
        boolean threatClose = scan.closestThreat != null && scan.closestThreatDist <= 224.0;
        boolean escapeCommitted = frame < escapeLockUntilFrame
                && scan.closestThreat != null && scan.closestThreatDist <= 300.0;
        if (threatClose || escapeCommitted) {
            if (threatClose) {
                escapeLockUntilFrame = frame + ESCAPE_COMMIT_FRAMES;
            }
            if (threatClose && !isInEnemyMain()) lastChasedFrame = frame;
            moveAwayFrom(scan.dangers, isInEnemyMain() ? getSafeOutsideWatchPosition() : getLureTarget(scan.closestThreat));
            return;
        }
        // A small lead does not end the chase
        if (lureTarget != null) {
            if (scan.anyThreatNearby) lastChasedFrame = frame;
            if (frame - lastChasedFrame < CHASE_OVER_FRAMES) {
                moveAwayFrom(scan.dangers, lureTarget);
                return;
            }
            lureTarget = null;
        }
        // Periodically peek at the enemy natural expansion while the enemy has 1 base and threats are safely clear
        Position hiding = getHidingPosition();
        if (hiding == null && getGs().enemyNaturalBase != null
                && shouldPeekNaturalFromOutside(
                                IntelligenceAgency.getNumEnemyBases(getGs().getGame().enemy()),
                        frame - lastNaturalVisitFrame,
                        unit.getHitPoints(),
                        scan.anyThreatNearby,
                        scan.closestThreatDist,
                        frame,
                        escapeLockUntilFrame)) {
            moveWithSafeScoutPath(getGs().threatMap, getGs().enemyNaturalBase.getCenter());
            return;
        }
        Position watch = hiding != null ? hiding : getSafeOutsideWatchPosition();
        if (unit.getPosition().getApproxDistance(watch) > 96.0) {
            moveWithSafeScoutPath(getGs().threatMap, watch);
        }
    }

    private Status chooseNewStatus() {
        if (disrupter != null && status == Status.DISRUPTING) {
            if (finishedDisrupting) return Status.EXPLORE;
            if (stoppedDisrupting) return Status.HOLD_OUTSIDE;
            return Status.DISRUPTING;
        }
        if (status == Status.PROXYING) {
            // With a Factory at home there is never money for this one
            if (proxyTile == null || (proxier != null && !proxier.exists())
                    || proxier == null && unit.getBuildUnit() == null && Util.countBuildingAll(UnitType.Terran_Factory) > 0) {
                ableToProxy = false;
            } else {
                if (proxier != null && proxier.isCompleted()) {
                    ableToProxy = false;
                    getGs().proxyBuilding = proxier;
                } else {
                    double dist = unitInfo.tileposition.getDistance(proxyTile);
                    if (dist <= 3) {
                        if (!unitInfo.attackers.isEmpty()) {
                            if (proxier != null && proxier.isBeingConstructed()) {
                                unit.haltConstruction();
                                ableToProxy = false;
                                proxier.cancelConstruction();
                                proxier = null;
                                return Status.HOLD_OUTSIDE;
                            }
                        }
                    }
                    return Status.PROXYING;
                }
            }
        }

        ThreatScan scan = scanThreats();
        int hp = unit.getHitPoints();
        // While 1v1 fighting a lone Zerg Drone during natural block, stay in the fight down to SCOUT_RETREAT_HP
        boolean fightingLoneNaturalDrone = status == Status.BLOCK_NATURAL
                && getGs().enemyRace == Race.Zerg
                && scan.attackingWorkers == 1
                && !scan.fastThreatClose && scan.slowThreatsClose + scan.rangedThreatsClose == 0
                && !scan.enemyStaticDefClose;
        boolean singleWorkerLowHp = !fightingLoneNaturalDrone && scan.attackingWorkers >= 1 && hp <= 38;
        boolean mustRetreat = shouldRetreatFromMain(
                hp,
                scan.fastThreatClose,
                scan.enemyStaticDefClose,
                scan.slowThreatsClose,
                scan.rangedThreatsClose,
                scan.attackingWorkers >= 2,
                singleWorkerLowHp);

        // The first one kills the scout a few seconds later
        boolean vultureOut = IntelligenceAgency.countKnownEnemies(UnitType.Terran_Vulture) > 0;
        if (mustRetreat || wayBlocked || (vultureOut && status == Status.EXPLORE)) {
            wayBlocked = false;
            holdOutsideStartFrame = getGs().frameCount;
            return Status.HOLD_OUTSIDE;
        }

        if (status == Status.HOLD_OUTSIDE) {
            int framesOutside = holdOutsideStartFrame >= 0 ? getGs().frameCount - holdOutsideStartFrame : 0;
            if (!vultureOut && (shouldRepokeMain(framesOutside, scan.anyThreatNearby, getGs().frameCount)
                    || hp > SCOUT_RETREAT_HP && shouldScoutAgain(lastChasedFrame, scan.anyThreatNearby, getGs().frameCount))) {
                holdOutsideStartFrame = -1;
                lastChasedFrame = -1;
                lureTarget = null;
                return Status.EXPLORE;
            }
            return Status.HOLD_OUTSIDE;
        }

        String strat = getGs().getStrat().name;
        if (getGs().luckyDraw >= 0.7 && ableToProxy && strat.equals("TwoPortWraith")
                && !getGs().learningManager.isNaughty() && !getGs().tech.MBs.isEmpty() && !getGs().eco.refineriesAssigned.isEmpty()) {
            return Status.PROXYING;
        }

        // Zero-mineral 12-Hatch body-block against Zerg when safe and Zerg is still on 1 base
        if (getGs().enemyNaturalBase != null) {
            int enemyBases = IntelligenceAgency.getNumEnemyBases(getGs().getGame().enemy());
            boolean enemyCombat = scan.enemyHasCombatVisible
                    || IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Zergling) > 0;
            boolean poolDone = isEnemyPoolCompleted();
            boolean droneComing = isDroneComing();
            if (droneComing) {
                droneFrame = getGs().frameCount;
                totalBlockFrames = 0;
            }
            boolean hatcheryComing = getGs().frameCount - droneFrame <= DRONE_GONE_FRAMES || willExpand(getGs().frameCount,
                    startFrameOf(UnitType.Zerg_Spawning_Pool), startFrameOf(UnitType.Zerg_Extractor));
            boolean shouldBlock = disrupter == null && hatcheryComing && shouldBlockEnemyNatural(
                    getGs().enemyRace,
                    getGs().frameCount,
                    enemyBases,
                    enemyCombat,
                    poolDone,
                    totalBlockFrames,
                    hp,
                    getGs().getStrat().proxy);
            // The Pool tells what to expect, and the Hatchery goes down soon after
            if (shouldBlock && (status == Status.BLOCK_NATURAL || status == Status.DISRUPTING || coreSeen >= CORE_SEEN_TO_BLOCK)) {
                boolean dropBlocker = shouldDropBlocker(
                        getGs().getStrat().name.contains("GreedyFE") || getGs().learningManager.isNaughty(),
                        getGs().learningManager.isBlockWorthIt());
                int minerals = getGs().macro.getAvailableMinerals(getGs()) + getGs().eco.blockerReserve();
                if (dropBlocker) getGs().eco.blockerReserveFrame = getGs().frameCount;
                // With a Drone there, the SCV itself is in the way or attacks it, and it builds once the Drone leaves
                return dropBlocker && !droneComing && minerals >= UnitType.Terran_Engineering_Bay.mineralPrice()
                        ? Status.DISRUPTING : Status.BLOCK_NATURAL;
            }
        }
        return Status.EXPLORE;
    }

    /**
     * Zerg openings with an early Pool, or with gas before the Pool, stay on 1 base. The others take the
     * natural soon after. Buildings that we have not seen have a start frame of -1.
     */
    static boolean willExpand(int frame, int poolStart, int gasStart) {
        if (poolStart < 0) return frame >= LATE_POOL_FRAME && gasStart < 0;
        return poolStart >= LATE_POOL_FRAME && (gasStart < 0 || gasStart >= poolStart);
    }

    /** Start frame of the first enemy building of this type, or the frame when we saw it complete. */
    private static int startFrameOf(UnitType type) {
        return getGs().unitStorage.getEnemyUnits().values().stream().filter(e -> e.unitType == type)
                .mapToInt(e -> e.estimatedCompletionFrame > 0 ? e.estimatedCompletionFrame - type.buildTime() : e.firstSeenFrame)
                .min().orElse(-1);
    }

    /** The SCV can hit a Drone here and still stand on the place of the Hatchery (4x3 tiles). */
    static boolean isInReachFromHatchery(Position drone, Position hatchery) {
        return Math.abs(drone.getX() - hatchery.getX()) <= 64 + SCV_REACH
                && Math.abs(drone.getY() - hatchery.getY()) <= 48 + SCV_REACH;
    }

    /** The Drone that goes alone to the natural, when the SCV can beat it (60 HP against 40) and keep blocking. */
    private UnitInfo findNaturalDrone() {
        Position natural = getGs().enemyNaturalBase.getCenter();
        int drones = 0;
        boolean combatNearby = false;
        UnitInfo drone = null;
        for (UnitInfo e : mySim.enemies) {
            if (!e.visible || e.lastPosition == null || e.lastPosition.getApproxDistance(natural) > DRONE_COMING_DIST) continue;
            if (e.unitType == UnitType.Zerg_Drone) {
                drones++;
                drone = e;
            } else if (Util.isStaticDefense(e) || !e.unitType.isWorker() && e.unitType.canAttack()) {
                combatNearby = true;
            }
        }
        return drone != null && isInReachFromHatchery(drone.lastPosition, natural) && shouldAttackNaturalDrone(unit.getHitPoints(), drones, combatNearby,
                unit.getPosition().getApproxDistance(natural), drone.health) ? drone : null;
    }

    private boolean isDroneComing() {
        Position natural = getGs().enemyNaturalBase.getCenter();
        return mySim.enemies.stream().anyMatch(e -> e.unitType == UnitType.Zerg_Drone && e.visible
                && e.lastPosition.getApproxDistance(natural) <= DRONE_COMING_DIST);
    }

    private static Position centerOf(TilePosition tile) {
        return tile.toPosition().add(new Position(16, 16));
    }

    private void initZones() {
        Set<TilePosition> mainTiles = enemyBase == null ? null : BuildingMap.tilesArea.get(enemyBase.getArea());
        if (mainTiles == null) return;
        // Workers surround the scout between the depot and its resources
        avoidTiles = new boolean[getGs().getGame().mapWidth()][getGs().getGame().mapHeight()];
        for (TilePosition tile : mainTiles) {
            double dist = centerOf(tile).getApproxDistance(enemyBase.getCenter());
            if (Stream.concat(enemyBase.getMinerals().stream(), enemyBase.getGeysers().stream())
                    .anyMatch(r -> isInWorkerLine(centerOf(tile), enemyBase.getCenter(), r.getUnit().getInitialPosition()))) {
                avoidTiles[tile.getX()][tile.getY()] = true;
                continue;
            }
            addZone(tile, enemyBase, dist > CREEP_RADIUS ? Zone.OUTER : dist > CORE_RADIUS ? Zone.MAIN : Zone.CORE);
        }
        dropEnclosedTiles();
        Base natural = getGs().enemyNaturalBase;
        if (natural == null) return;
        TilePosition loc = natural.getLocation();
        for (int x = loc.getX() - 3; x < loc.getX() + 7; x++) {
            for (int y = loc.getY() - 3; y < loc.getY() + 6; y++) {
                TilePosition tile = new TilePosition(x, y);
                if (centerOf(tile).getApproxDistance(natural.getCenter()) <= NATURAL_RADIUS) {
                    addZone(tile, natural, Zone.NATURAL);
                }
            }
        }
    }

    /** Next to the minerals or gas, on the way from there to the depot, or in the dead end behind them. */
    static boolean isInWorkerLine(Position p, Position depot, Position resource) {
        double toResource = p.getDistance(resource);
        double toDepot = p.getDistance(depot);
        double line = depot.getDistance(resource);
        return toResource <= MINERAL_LINE_DIST
                || toResource + toDepot <= line + WORKER_LINE_MARGIN
                || toResource <= DEAD_END_DIST && line + toResource <= toDepot + WORKER_LINE_MARGIN;
    }

    /** Corners that only the worker line leads to are dropped. */
    private void dropEnclosedTiles() {
        TilePosition entry = zones.keySet().stream().filter(t -> zones.get(t) != Zone.NATURAL)
                .min(Comparator.comparingDouble(t -> centerOf(t).getDistance(getSafeOutsideWatchPosition()))).orElse(null);
        if (entry == null) return;
        Set<TilePosition> mainTiles = BuildingMap.tilesArea.get(enemyBase.getArea());
        Set<TilePosition> reached = new HashSet<>(Collections.singleton(entry));
        Deque<TilePosition> open = new ArrayDeque<>(reached);
        while (!open.isEmpty()) {
            TilePosition t = open.poll();
            for (TilePosition next : Arrays.asList(new TilePosition(t.getX() + 1, t.getY()), new TilePosition(t.getX() - 1, t.getY()),
                    new TilePosition(t.getX(), t.getY() + 1), new TilePosition(t.getX(), t.getY() - 1))) {
                if (mainTiles.contains(next) && !avoidTiles[next.getX()][next.getY()] && reached.add(next)) open.add(next);
            }
        }
        zones.entrySet().removeIf(e -> e.getValue() != Zone.NATURAL && !reached.contains(e.getKey()));
    }

    /** Higher ground stays out, because a place that the SCV cannot see would hold it there. */
    private void addZone(TilePosition tile, Base base, Zone zone) {
        Game bw = getGs().getGame();
        if (!tile.isValid(bw) || !bw.isBuildable(tile)) return;
        if (bw.getGroundHeight(tile) > bw.getGroundHeight(base.getLocation())) return;
        zones.put(tile, zone);
    }

    private TilePosition chooseScoutTile() {
        Game bw = getGs().getGame();
        int enemyBases = IntelligenceAgency.getNumEnemyBases(bw.enemy());
        Position pos = unit.getPosition();
        TilePosition best = null;
        int bestFrame = Integer.MAX_VALUE;
        double bestDist = Double.MAX_VALUE;
        int core = 0;
        int coreKnown = 0;
        for (Map.Entry<TilePosition, Zone> e : zones.entrySet()) {
            TilePosition tile = e.getKey();
            if (bw.isVisible(tile)) lastSeen.put(tile, getGs().frameCount);
            if (e.getValue() == Zone.CORE) {
                core++;
                if (lastSeen.containsKey(tile)) coreKnown++;
            }
            // First all around the depot. Then the places that are due count the same, and the closest one wins
            boolean urgent = e.getValue() == Zone.CORE
                    && getGs().frameCount - lastSeen.getOrDefault(tile, -CORE_MAX_AGE) > CORE_MAX_AGE;
            int next = urgent ? 0 : Math.max(getGs().frameCount,
                    nextLookFrame(e.getValue(), lastSeen.getOrDefault(tile, 0), getGs().enemyRace, enemyBases));
            if (next == Integer.MAX_VALUE || next > bestFrame) continue;
            if (getGs().threatMap != null && getGs().threatMap.getStaticGroundThreat(tile.getX(), tile.getY()) > 0) continue;
            double dist = centerOf(tile).getApproxDistance(pos);
            if (next < bestFrame || dist < bestDist) {
                best = tile;
                bestFrame = next;
                bestDist = dist;
            }
        }
        // Gas tells as much as the Pool about what a Zerg will do
        boolean gasSeen = enemyBase.getGeysers().stream().allMatch(g -> bw.isExplored(g.getCenter().toTilePosition()));
        coreSeen = core == 0 || !gasSeen ? 0.0 : (double) coreKnown / core;
        return best;
    }

    private void explore() {
        Position next = scoutTile != null ? centerOf(scoutTile) : enemyBase.getCenter();
        checkProgress(isInEnemyMain() || zones.get(scoutTile) == Zone.NATURAL ? next : enemyBase.getCenter());
        moveAwayFrom(scanThreats().dangers, next);
    }

    private static Danger dangerOf(UnitInfo e) {
        double radius = Math.max(e.unitType.width(), e.unitType.height()) / 2.0;
        return new Danger(e.lastPosition, e.groundRange + radius + SCV_RADIUS);
    }

    /** Walks to the goal by a safe path, and steps around the enemies that are close. */
    private void moveAwayFrom(List<Danger> dangers, Position goal) {
        Position waypoint = safeScoutWaypoint(getGs().threatMap, goal);
        if (!dangers.isEmpty()) {
            Position step = chooseStep(unit.getPosition(), waypoint, dangers, this::isFree);
            if (step != null) waypoint = step;
        }
        UtilMicro.move(unit, waypoint);
    }

    private boolean isFree(Position p) {
        if (!p.isValid(getGs().getGame()) || !getGs().getGame().isWalkable(p.toWalkPosition())) return false;
        if (avoidTiles != null && avoidTiles[p.getX() / 32][p.getY() / 32]) return false;
        return getGs().unitStorage.getEnemyUnits().values().stream().noneMatch(u -> u.unitType.isBuilding()
                && u.lastPosition != null
                && Math.abs(u.lastPosition.getX() - p.getX()) < u.unitType.width() / 2 + SCV_RADIUS
                && Math.abs(u.lastPosition.getY() - p.getY()) < u.unitType.height() / 2 + SCV_RADIUS);
    }

    /**
     * Among the steps out of every reach, the closest to the goal. When there is none, the one that ends
     * farthest from the enemies, and not in a dead end.
     */
    static Position chooseStep(Position self, Position goal, List<Danger> dangers, Predicate<Position> free) {
        Position best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < STEP_DIRECTIONS; i++) {
            double angle = 2 * Math.PI * i / STEP_DIRECTIONS;
            Position half = stepTo(self, angle, STEP_PX / 2);
            Position end = stepTo(self, angle, STEP_PX);
            if (!free.test(half) || !free.test(end)) continue;
            double gap = Double.MAX_VALUE;
            for (Danger d : dangers) gap = Math.min(gap, Math.min(d.gapTo(half), d.gapTo(end)));
            double score;
            if (gap >= SAFE_GAP) {
                score = 100_000 - Math.hypot(goal.getX() - end.getX(), goal.getY() - end.getY());
            } else {
                score = dangers.stream().mapToDouble(d -> d.gapTo(end)).min().orElse(0) + gap;
                if (!free.test(stepTo(self, angle, 2 * STEP_PX))) score -= SAFE_GAP;
            }
            if (score > bestScore) {
                bestScore = score;
                best = end;
            }
        }
        return best;
    }

    private static Position stepTo(Position from, double angle, int px) {
        return new Position((int) Math.round(from.getX() + Math.cos(angle) * px),
                (int) Math.round(from.getY() + Math.sin(angle) * px));
    }

    /** Without progress, it gives up on this place inside the main, or on the way in from outside. */
    private void checkProgress(Position goal) {
        int frame = getGs().frameCount;
        int dist = Util.getGroundDistance(unit.getPosition(), goal);
        if (!goal.equals(exploreTarget) || dist < exploreTargetDist - 32) {
            exploreTarget = goal;
            exploreTargetDist = dist;
            exploreProgressFrame = frame;
        }
        if (frame - exploreProgressFrame <= WAY_BLOCKED_FRAMES) return;
        if (!isInEnemyMain()) {
            wayBlocked = true;
            return;
        }
        for (TilePosition tile : zones.keySet()) {
            if (centerOf(tile).getApproxDistance(goal) <= 96) lastSeen.put(tile, frame);
        }
    }

    private boolean isInEnemyMain() {
        return enemyBase != null && enemyBase.getArea().equals(getGs().bwem.getMap().getArea(unitInfo.tileposition));
    }

    /** CORE is around the depot, and OUTER is out of the first creep. */
    enum Zone {
        CORE, MAIN, OUTER, NATURAL
    }

    /** An enemy that can hit the scout, and how far it reaches from its center to ours. */
    static class Danger {
        final Position pos;
        final double reach;

        Danger(Position pos, double reach) {
            this.pos = pos;
            this.reach = reach;
        }

        double gapTo(Position p) {
            return Math.hypot(p.getX() - pos.getX(), p.getY() - pos.getY()) - reach;
        }
    }

    enum Status {
        EXPLORE, BLOCK_NATURAL, HOLD_OUTSIDE, DISRUPTING, IDLE, PROXYING
    }

    public String statusToString() {
        if (status == Status.EXPLORE) return "Exploring";
        if (status == Status.BLOCK_NATURAL) return "Blocking Natural";
        if (status == Status.HOLD_OUTSIDE) return "Holding Outside";
        if (status == Status.DISRUPTING) return "Disrupting";
        if (status == Status.PROXYING) return "Proxying";
        if (status == Status.IDLE) return "Idle";
        return "None";
    }
}





