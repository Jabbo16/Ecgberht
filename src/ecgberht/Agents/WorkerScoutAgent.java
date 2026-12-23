package ecgberht.Agents;

import bwem.Area;
import bwem.Base;
import ecgberht.BuildingMap;
import ecgberht.IntelligenceAgency;
import ecgberht.Simulation.SimInfo;
import ecgberht.UnitInfo;
import ecgberht.Util.ColorUtil;
import ecgberht.Util.UnitCommands;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.bk.ass.path.Result;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.WalkPosition;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

// Based on SteamHammer worker scout management, props to @JayScott
public class WorkerScoutAgent extends Agent {
    private SCV unit;
    private int currentVertex;
    private int explorationDirection = 1;
    private int lastDirectionFlipFrame = -100;
    private List<Position> enemyBaseBorders = new ArrayList<>();
    private Base enemyBase;
    private Status status = Status.IDLE;
    private int enemyNaturalIndex = -1;
    private Building disrupter = null;
    private Building proxier = null;
    private boolean stoppedDisrupting = false;
    private boolean finishedDisrupting = false;
    private SimInfo mySim;
    private List<TilePosition> validTiles = new ArrayList<>();
    private boolean removedIndex = false;
    private boolean ableToProxy = false;
    private TilePosition proxyTile = null;
    private int blockStartFrame = -1;
    private int totalBlockFrames = 0;
    private int holdOutsideStartFrame = -1;
    private int escapeLockUntilFrame = -1000;
    private int lastMainScoutFrame = -1000;
    private int lastNaturalVisitFrame = -1000;
    private int blockDancePhase = 0;

    public static final int SCOUT_RETREAT_HP = 28;
    public static final int SCOUT_BLOCK_MIN_HP = 34;
    public static final int MAX_NATURAL_BLOCK_FRAMES = 24 * 24; // ~24s max blocking so we still scout tech
    public static final int REPOKE_INTERVAL_FRAMES = 24 * 22;   // ~22s between safe re-pokes into main
    public static final int ESCAPE_COMMIT_FRAMES = 28;          // ~1.2s commit after threat escape (stops 1-frame ping-pong)
    public static final double NATURAL_PEEK_THREAT_CLEAR_DIST = 320.0;

    /**
     * Pure survival check: determines when the SCV scout should exit the enemy main
     * instead of circling inside to its death.
     */
    public static boolean shouldRetreatFromMain(
            int hp,
            boolean enemyCombatClose,
            boolean rangedThreatClose,
            boolean multipleWorkersAttacking,
            boolean singleWorkerThreatAtLowHp,
            boolean enemyStaticDefClose) {
        if (hp <= SCOUT_RETREAT_HP) return true;
        if (enemyCombatClose || rangedThreatClose || enemyStaticDefClose) return true;
        return multipleWorkersAttacking || singleWorkerThreatAtLowHp;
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
            boolean isZerg,
            int enemyBases,
            int framesSinceNaturalVisit,
            int hp,
            boolean anyThreatNearby,
            double closestThreatDist,
            int frameCount,
            int escapeLockUntilFrame) {
        if (!isZerg || enemyBases > 1) return false;
        if (hp <= SCOUT_RETREAT_HP) return false;
        if (anyThreatNearby || closestThreatDist <= NATURAL_PEEK_THREAT_CLEAR_DIST) return false;
        if (frameCount < escapeLockUntilFrame) return false;
        return framesSinceNaturalVisit >= 24 * 14;
    }

    /**
     * Decide when a surviving scout watching outside the enemy natural should safely re-poke
     * to gather updated tech timings (Pool, Gas, Lair, Hydralisk Den, Spire, expansion).
     */
    public static boolean shouldRepokeMain(int framesOutside, int hp, boolean threatsNearby, int frameCount) {
        if (threatsNearby || hp <= SCOUT_RETREAT_HP) return false;
        if (frameCount > 24 * 60 * 7) return false;
        return framesOutside >= REPOKE_INTERVAL_FRAMES;
    }

    /**
     * Compute a safe escape/kite destination away from the closest threat, blended slightly
     * toward an anchor (e.g. enemy natural choke / our base) to avoid cornering the SCV.
     */
    public static int[] computeSafeEscapePoint(
            int myX, int myY,
            int threatX, int threatY,
            int anchorX, int anchorY,
            int stepPx) {
        double awayX = myX - threatX;
        double awayY = myY - threatY;
        double awayLen = Math.hypot(awayX, awayY);
        if (awayLen < 1.0) {
            awayX = anchorX - myX;
            awayY = anchorY - myY;
            awayLen = Math.hypot(awayX, awayY);
        }
        if (awayLen < 1.0) {
            return new int[]{myX + stepPx, myY};
        }
        awayX /= awayLen;
        awayY /= awayLen;

        double toAnchorX = anchorX - myX;
        double toAnchorY = anchorY - myY;
        double anchorLen = Math.hypot(toAnchorX, toAnchorY);
        if (anchorLen >= 1.0) {
            toAnchorX /= anchorLen;
            toAnchorY /= anchorLen;
            // Only blend toward anchor if it doesn't point back into the threat
            double dot = awayX * toAnchorX + awayY * toAnchorY;
            if (dot > -0.25) {
                double bx = awayX * 0.72 + toAnchorX * 0.28;
                double by = awayY * 0.72 + toAnchorY * 0.28;
                double bLen = Math.hypot(bx, by);
                if (bLen >= 0.1) {
                    awayX = bx / bLen;
                    awayY = by / bLen;
                }
            }
        }
        int step = Math.max(96, stepPx);
        return new int[]{
                (int) Math.round(myX + awayX * step),
                (int) Math.round(myY + awayY * step)
        };
    }

    public WorkerScoutAgent(Unit unit, Base enemyBase) {
        super(unit);
        this.unit = (SCV) unit;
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
                if (disrupter != null) getGs().disrupterBuilding = disrupter;
                getGs().firstScout = false;
                if (getGs().proxyBuilding != null && !getGs().proxyBuilding.isCompleted())
                    getGs().proxyBuilding.cancelConstruction();
                if (unit != null && unit.exists()) {
                    getGs().workerIdle.add(unit);
                }
                return true;
            }
            if (status == Status.EXPLORE && getGs().getStrat().proxy && mySim != null && mySim.allies.stream().anyMatch(u -> u.unit instanceof Marine)) {
                getGs().mil.myArmy.add(unitInfo);
                getGs().firstScout = false;
                if (getGs().proxyBuilding != null && !getGs().proxyBuilding.isCompleted())
                    getGs().proxyBuilding.cancelConstruction();
                return true;
            }
            if (enemyBaseBorders.isEmpty()) updateBorders();
            mySim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.GROUND);
            if (enemyNaturalIndex != -1 && enemyNaturalIndex < enemyBaseBorders.size()
                    && IntelligenceAgency.getNumEnemyBases(getGs().getIH().enemy()) > 1) {
                enemyBaseBorders.remove(enemyNaturalIndex);
                if (!enemyBaseBorders.isEmpty()) {
                    currentVertex = currentVertex % enemyBaseBorders.size();
                } else {
                    currentVertex = -1;
                }
                enemyNaturalIndex = -1;
                removedIndex = true;
            }
            if (getGs().enemyNaturalBase != null
                    && getGs().getGame().getBWMap().isVisible(getGs().enemyNaturalBase.getLocation())) {
                lastNaturalVisitFrame = getGs().frameCount;
            }
            if (enemyBase != null && unit.getPosition().getDistance(enemyBase.getCenter()) <= 384) {
                lastMainScoutFrame = getGs().frameCount;
            }
            status = chooseNewStatus();
            cancelDisrupter();
            switch (status) {
                case EXPLORE:
                    followPerimeter();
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
                getGs().getGame().getMapDrawer().drawTextMap(disrupter.getPosition().add(new Position(0, -16)), ColorUtil.formatText("BM!", ColorUtil.White));
            return false;
        } catch (Exception e) {
            System.err.println("Exception WorkerScoutAgent");
            e.printStackTrace();
            return false;
        }
    }

    private void cancelDisrupter() {
        if (stoppedDisrupting && disrupter != null && disrupter.getHitPoints() <= 20) {
            disrupter.cancelConstruction();
            disrupter = null;
        }
    }

    private void proxy() {
        if (proxyTile == null) {
            ableToProxy = false;
            return;
        }
        if (proxier == null) {
            if (unit.getBuildUnit() != null) {
                proxier = (Building) unit.getBuildUnit();
                return;
            }
            if (unit.getOrder() != Order.PlaceBuilding) {
                if (proxyTile.getDistance(unitInfo.tileposition) <= 3) {
                    if (!getGs().getGame().canBuildHere(proxyTile, UnitType.Terran_Factory)) {
                        ableToProxy = false;
                        proxyTile = null;
                        return;
                    }
                    if (getGs().frameCount - unit.getLastCommandFrame() >= 8) {
                        unit.build(proxyTile, UnitType.Terran_Factory);
                    }
                } else UtilMicro.move(unit, proxyTile.toPosition());
            }
        }
    }

    private void disrupt() {
        if (getGs().enemyNaturalBase == null) {
            finishedDisrupting = true;
            return;
        }
        if (disrupter == null) {
            if (unit.getBuildUnit() != null) {
                disrupter = (Building) unit.getBuildUnit();
                return;
            }
            TilePosition natLoc = getGs().enemyNaturalBase.getLocation();
            if (unitInfo.tileposition.getDistance(natLoc) <= 4
                    && !getGs().getGame().canBuildHere(natLoc, UnitType.Terran_Engineering_Bay)) {
                finishedDisrupting = true;
                return;
            }
            if (unit.getOrder() != Order.PlaceBuilding && getGs().frameCount - unit.getLastCommandFrame() >= 8) {
                unit.build(natLoc, UnitType.Terran_Engineering_Bay);
            }
        } else if (disrupter.getRemainingBuildTime() <= 25) {
            unit.haltConstruction();
            finishedDisrupting = true;
            stoppedDisrupting = true;
            removedIndex = true;
        } else if (!stoppedDisrupting) {
            if (mySim.enemies.stream().anyMatch(u -> unitInfo.getDistance(u) <= 4 * 32)) {
                if (mySim.enemies.stream().anyMatch(u -> u.unit instanceof Zergling)) {
                    unit.haltConstruction();
                    stoppedDisrupting = true;
                    if (!removedIndex) {
                        enemyBaseBorders.remove(enemyNaturalIndex);
                        enemyNaturalIndex = -1;
                        removedIndex = true;
                    }
                    return;
                }
                if (mySim.enemies.size() == 1) {
                    UnitInfo closest = mySim.enemies.iterator().next();
                    Area enemyArea = getGs().bwem.getMap().getArea(closest.tileposition);
                    if (closest.unit instanceof Drone && enemyArea != null && enemyArea.equals(getGs().enemyNaturalArea)) {
                        if (mySim.lose) {
                            unit.haltConstruction();
                            stoppedDisrupting = true;
                            if (!removedIndex) {
                                enemyBaseBorders.remove(enemyNaturalIndex);
                                enemyNaturalIndex = -1;
                                removedIndex = true;
                            }
                        }
                    }
                }
            }
        } else if (mySim.enemies.isEmpty() && disrupter != null && !finishedDisrupting) {
            if (!unit.isConstructing() && getGs().frameCount - unit.getLastCommandFrame() >= 8) {
                UnitCommands.resumeBuilding(unit, disrupter);
            }
        } else if (!mySim.enemies.isEmpty() && (unitInfo.attackers.isEmpty() || !mySim.lose)) {
            UnitInfo target = Util.getRangedTarget(unitInfo, mySim.enemies);
            if (target != null) UtilMicro.attack(unitInfo, target);
            else if (disrupter != null && !finishedDisrupting && !unit.isConstructing()
                    && getGs().frameCount - unit.getLastCommandFrame() >= 8) {
                UnitCommands.resumeBuilding(unit, disrupter);
            }
        }
        if (disrupter != null && !finishedDisrupting && !stoppedDisrupting && !unit.isConstructing()
                && getGs().frameCount - unit.getLastCommandFrame() >= 8) {
            UnitCommands.resumeBuilding(unit, disrupter);
        }
    }

    private static class ThreatScan {
        UnitInfo closestThreat = null;
        double closestThreatDist = Double.MAX_VALUE;
        boolean enemyCombatClose = false;
        boolean rangedThreatClose = false;
        boolean enemyStaticDefClose = false;
        int attackingWorkers = 0;
        boolean anyThreatNearby = false;
        boolean enemyHasCombatVisible = false;
    }

    private ThreatScan scanThreats() {
        ThreatScan scan = new ThreatScan();
        if (mySim == null || mySim.enemies == null) return scan;
        for (UnitInfo e : mySim.enemies) {
            if (e == null || e.unitType == null) continue;
            if (!e.unitType.canAttack() && !Util.isStaticDefense(e)) continue;
            double d = unitInfo.getDistance(e);
            if (Util.isStaticDefense(e)) {
                scan.enemyHasCombatVisible = true;
                double staticRange = Math.max(224.0, e.groundRange + 64.0);
                if (d <= staticRange) {
                    scan.enemyStaticDefClose = true;
                    scan.anyThreatNearby = true;
                }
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
            if (isRanged && d <= e.groundRange + 96.0) {
                scan.rangedThreatClose = true;
                scan.anyThreatNearby = true;
            } else if (!isRanged && d <= 176.0) {
                scan.enemyCombatClose = true;
                scan.anyThreatNearby = true;
            }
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
        int tx = (int) Math.round(ref.getX() + (dx / len) * 288.0);
        int ty = (int) Math.round(ref.getY() + (dy / len) * 288.0);
        Position watch = new Position(
                Math.max(32, Math.min(getGs().getGame().getBWMap().mapWidth() * 32 - 32, tx)),
                Math.max(32, Math.min(getGs().getGame().getBWMap().mapHeight() * 32 - 32, ty)));
        if (getGs().getGame().getBWMap().isValidPosition(watch)
                && getGs().getGame().getBWMap().isWalkable(watch.toWalkPosition())) {
            return watch;
        }
        return getGs().mapCenter != null ? getGs().mapCenter : myStart;
    }

    private void blockNatural() {
        if (getGs().enemyNaturalBase == null) return;
        if (blockStartFrame < 0) blockStartFrame = getGs().frameCount;
        totalBlockFrames++;
        Position natCenter = Util.getUnitCenterPosition(
                getGs().enemyNaturalBase.getLocation().toPosition(), UnitType.Zerg_Hatchery);
        double distToNat = unit.getPosition().getDistance(natCenter);

        // If we are blocking the natural and a lone Zerg Drone is trying to expand/fight, attack it (SCV 60 HP > Drone 40 HP)
        if (mySim != null && mySim.enemies != null) {
            int dronesNearNat = 0;
            boolean combatNearby = false;
            UnitInfo natDrone = null;
            for (UnitInfo e : mySim.enemies) {
                if (e == null || e.unitType == null || !e.visible || e.lastPosition == null) continue;
                if (Util.isStaticDefense(e) || (!e.unitType.isWorker() && e.unitType.canAttack())) {
                    if (e.lastPosition.getDistance(natCenter) <= 320.0) {
                        combatNearby = true;
                        break;
                    }
                } else if (e.unitType == UnitType.Zerg_Drone && e.lastPosition.getDistance(natCenter) <= 176.0) {
                    dronesNearNat++;
                    natDrone = e;
                }
            }
            if (natDrone != null && natDrone.unit != null
                    && shouldAttackNaturalDrone(unit.getHitPoints(), dronesNearNat, combatNearby, distToNat, natDrone.health)) {
                UtilMicro.attack(unitInfo, natDrone);
                return;
            }
        }

        // Dance slightly inside the Hatchery footprint so a Zerg Drone cannot drop a 12-Hatch
        if (distToNat <= 40 && getGs().frameCount % 16 == 0) {
            blockDancePhase = (blockDancePhase + 1) % 4;
        }
        int ox = (blockDancePhase == 0 || blockDancePhase == 1) ? 20 : -20;
        int oy = (blockDancePhase == 0 || blockDancePhase == 2) ? 16 : -16;
        Position target = natCenter.add(new Position(ox, oy));
        if (getGs().getGame().getBWMap().isValidPosition(target)) {
            UtilMicro.move(unit, target);
        } else {
            UtilMicro.move(unit, natCenter);
        }
    }

    private void holdOutside() {
        int frame = getGs().frameCount;
        if (holdOutsideStartFrame < 0) holdOutsideStartFrame = frame;
        ThreatScan scan = scanThreats();
        Position myStart = getGs().getPlayer().getStartLocation().toPosition();
        boolean threatClose = scan.closestThreat != null && scan.closestThreatDist <= 224.0;
        boolean escapeCommitted = frame < escapeLockUntilFrame
                && scan.closestThreat != null && scan.closestThreatDist <= 300.0;
        if (threatClose || escapeCommitted) {
            if (threatClose) {
                escapeLockUntilFrame = frame + ESCAPE_COMMIT_FRAMES;
            }
            Position tp = scan.closestThreat.lastPosition;
            int[] esc = computeSafeEscapePoint(
                    unit.getPosition().getX(), unit.getPosition().getY(),
                    tp.getX(), tp.getY(),
                    myStart.getX(), myStart.getY(),
                    160);
            Position escPos = new Position(
                    Math.max(32, Math.min(getGs().getGame().getBWMap().mapWidth() * 32 - 32, esc[0])),
                    Math.max(32, Math.min(getGs().getGame().getBWMap().mapHeight() * 32 - 32, esc[1])));
            if (getGs().getGame().getBWMap().isValidPosition(escPos)) {
                UtilMicro.move(unit, escPos);
                return;
            }
        }
        // Periodically peek at the enemy natural expansion if Zerg still has 1 base and threats are safely clear
        if (getGs().enemyNaturalBase != null
                && shouldPeekNaturalFromOutside(
                        getGs().enemyRace == Race.Zerg,
                        IntelligenceAgency.getNumEnemyBases(getGs().getIH().enemy()),
                        frame - lastNaturalVisitFrame,
                        unit.getHitPoints(),
                        scan.anyThreatNearby,
                        scan.closestThreatDist,
                        frame,
                        escapeLockUntilFrame)) {
            UtilMicro.move(unit, getGs().enemyNaturalBase.getCenter());
            return;
        }
        Position watch = getSafeOutsideWatchPosition();
        if (unit.getPosition().getDistance(watch) > 96.0) {
            UtilMicro.move(unit, watch);
        }
    }

    private Status chooseNewStatus() {
        if (status == Status.DISRUPTING) {
            if (finishedDisrupting || (stoppedDisrupting && !unitInfo.attackers.isEmpty() && mySim.lose))
                return Status.HOLD_OUTSIDE;
            return Status.DISRUPTING;
        }
        if (status == Status.PROXYING) {
            if (proxyTile == null || (proxier != null && !proxier.exists())) {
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
                && !scan.enemyCombatClose && !scan.rangedThreatClose && !scan.enemyStaticDefClose;
        boolean singleWorkerLowHp = !fightingLoneNaturalDrone && scan.attackingWorkers >= 1 && hp <= 38;
        boolean mustRetreat = shouldRetreatFromMain(
                hp,
                scan.enemyCombatClose,
                scan.rangedThreatClose,
                scan.attackingWorkers >= 2,
                singleWorkerLowHp,
                scan.enemyStaticDefClose);

        if (mustRetreat) {
            holdOutsideStartFrame = getGs().frameCount;
            blockStartFrame = -1;
            return Status.HOLD_OUTSIDE;
        }

        if (status == Status.HOLD_OUTSIDE) {
            int framesOutside = holdOutsideStartFrame >= 0 ? getGs().frameCount - holdOutsideStartFrame : 0;
            if (shouldRepokeMain(framesOutside, hp, scan.anyThreatNearby, getGs().frameCount)) {
                holdOutsideStartFrame = -1;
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
            int enemyBases = IntelligenceAgency.getNumEnemyBases(getGs().getIH().enemy());
            boolean enemyCombat = scan.enemyHasCombatVisible
                    || IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Zergling) > 0;
            boolean poolDone = isEnemyPoolCompleted();
            boolean shouldBlock = shouldBlockEnemyNatural(
                    getGs().enemyRace,
                    getGs().frameCount,
                    enemyBases,
                    enemyCombat,
                    poolDone,
                    totalBlockFrames,
                    hp,
                    getGs().getStrat().proxy);
            if (shouldBlock) {
                // First confirm the main base at least once (or if we're already passing by the natural)
                boolean nearNatural = unit.getPosition().getDistance(getGs().enemyNaturalBase.getCenter()) <= 360.0;
                boolean alreadySawMain = lastMainScoutFrame > 0;
                if (status == Status.BLOCK_NATURAL || (alreadySawMain && nearNatural) || currentVertex == enemyNaturalIndex) {
                    return Status.BLOCK_NATURAL;
                }
            }
        }
        blockStartFrame = -1;
        return Status.EXPLORE;
    }

    private Position getNextPosition() {
        if (enemyBaseBorders.isEmpty()) return getGs().getPlayer().getStartLocation().toPosition();
        if (currentVertex < 0 || currentVertex >= enemyBaseBorders.size()) {
            int closestPolygonIndex = getClosestVertexIndex();
            if (closestPolygonIndex == -1) return getGs().getPlayer().getStartLocation().toPosition();
            currentVertex = closestPolygonIndex;
            return enemyBaseBorders.get(closestPolygonIndex);
        }
        if (currentVertex == enemyNaturalIndex && getGs().enemyNaturalBase != null
                && getGs().getGame().getBWMap().isVisible(getGs().enemyNaturalBase.getLocation())) {
            currentVertex = (currentVertex + explorationDirection + enemyBaseBorders.size()) % enemyBaseBorders.size();
            return enemyBaseBorders.get(currentVertex);
        }

        ThreatScan scan = scanThreats();
        if (scan.closestThreat != null && scan.closestThreatDist < 192.0 && getGs().frameCount - lastDirectionFlipFrame > 18) {
            double enemyToVertex = scan.closestThreat.getDistance(enemyBaseBorders.get(currentVertex));
            double myToVertex = unit.getDistance(enemyBaseBorders.get(currentVertex));
            if (enemyToVertex < myToVertex + 32.0) {
                explorationDirection *= -1;
                lastDirectionFlipFrame = getGs().frameCount;
                currentVertex = (currentVertex + explorationDirection + enemyBaseBorders.size()) % enemyBaseBorders.size();
            }
        }

        double distanceFromCurrentVertex = enemyBaseBorders.get(currentVertex).getDistance(unit.getPosition());
        int steps = 0;
        while (distanceFromCurrentVertex < 128 && steps < enemyBaseBorders.size()) {
            currentVertex = (currentVertex + explorationDirection + enemyBaseBorders.size()) % enemyBaseBorders.size();
            distanceFromCurrentVertex = enemyBaseBorders.get(currentVertex).getDistance(unit.getPosition());
            steps++;
        }
        return enemyBaseBorders.get(currentVertex);
    }

    private int getClosestVertexIndex() {
        int chosen = -1;
        double distMax = Double.MAX_VALUE;
        for (int ii = 0; ii < enemyBaseBorders.size(); ii++) {
            double dist = enemyBaseBorders.get(ii).getDistance(unit.getPosition());
            if (dist < distMax) {
                chosen = ii;
                distMax = dist;
            }
        }
        return chosen;
    }

    private void followPerimeter() {
        UtilMicro.move(unit, getNextPosition());
    }

    private void updateBorders() {
        if (enemyBase == null) return;
        final Area enemyRegion = enemyBase.getArea();
        if (enemyRegion == null) return;
        Set<TilePosition> areaTiles = BuildingMap.tilesArea.get(enemyRegion);
        if (areaTiles == null || areaTiles.isEmpty()) return;
        final Position enemyCenter = enemyBase.getLocation().toPosition().add(new Position(64, 48));
        final List<TilePosition> closestTobase = new ArrayList<>(areaTiles);
        List<Position> unsortedVertices = new ArrayList<>();
        for (TilePosition tp : closestTobase) {
            if (getGs().bwem.getMap().getArea(tp) != enemyRegion) continue;
            TilePosition right = new TilePosition(tp.getX() + 1, tp.getY());
            TilePosition bottom = new TilePosition(tp.getX(), tp.getY() + 1);
            TilePosition left = new TilePosition(tp.getX() - 1, tp.getY());
            TilePosition up = new TilePosition(tp.getX(), tp.getY() - 1);
            final boolean edge =
                    (!getGs().getGame().getBWMap().isValidPosition(right) || getGs().bwem.getMap().getArea(right) != enemyRegion || !getGs().getGame().getBWMap().isBuildable(right))
                            || (!getGs().getGame().getBWMap().isValidPosition(bottom) || getGs().bwem.getMap().getArea(bottom) != enemyRegion || !getGs().getGame().getBWMap().isBuildable(bottom))
                            || (!getGs().getGame().getBWMap().isValidPosition(left) || getGs().bwem.getMap().getArea(left) != enemyRegion || !getGs().getGame().getBWMap().isBuildable(left))
                            || (!getGs().getGame().getBWMap().isValidPosition(up) || getGs().bwem.getMap().getArea(up) != enemyRegion || !getGs().getGame().getBWMap().isBuildable(up));
            if (edge && getGs().getGame().getBWMap().isBuildable(tp)) {
                Position vertex = tp.toPosition().add(new Position(16, 16));
                double dist = enemyCenter.getDistance(vertex);
                if (dist > 368.0) {
                    double pullBy = Math.min(dist - 368.0, 120.0);
                    if (vertex.getX() == enemyCenter.getX()) {
                        vertex = vertex.add(new Position(0, vertex.getY() > enemyCenter.getY() ? (int) (-pullBy) : (int) pullBy));
                    } else {
                        double m = (double) (enemyCenter.getY() - vertex.getY()) / (double) (enemyCenter.getX() - vertex.getX());
                        double x = vertex.getX() + (vertex.getX() > enemyCenter.getX() ? -1.0 : 1.0) * pullBy / (Math.sqrt(1 + m * m));
                        double y = m * (x - vertex.getX()) + vertex.getY();
                        vertex = new Position((int) x, (int) y);
                    }
                }
                if (getGs().getGame().getBWMap().isValidPosition(vertex) && getGs().getGame().getBWMap().isWalkable(vertex.toWalkPosition()))
                    unsortedVertices.add(vertex);
            }
        }
        if (unsortedVertices.isEmpty()) return;
        List<Position> sortedVertices = new ArrayList<>();
        Position current = unsortedVertices.get(0);
        enemyBaseBorders.add(current);
        unsortedVertices.remove(current);
        while (!unsortedVertices.isEmpty()) {
            double bestDist = 1000000;
            Position bestPos = null;
            for (final Position pos : unsortedVertices) {
                double dist = pos.getDistance(current);
                if (dist < bestDist) {
                    bestDist = dist;
                    bestPos = pos;
                }
            }
            current = bestPos;
            sortedVertices.add(sortedVertices.size(), bestPos);
            unsortedVertices.remove(bestPos);
        }

        int distanceThreshold = 100;
        while (true) {
            int maxFarthest = 0;
            int maxFarthestStart = 0;
            int maxFarthestEnd = 0;
            for (int i = 0; i < sortedVertices.size(); ++i) {
                int farthest = 0;
                int farthestIndex = 0;
                for (int j = 1; j < sortedVertices.size() / 2; ++j) {
                    int jindex = (i + j) % sortedVertices.size();
                    if (sortedVertices.get(i).getDistance(sortedVertices.get(jindex)) < distanceThreshold) {
                        farthest = j;
                        farthestIndex = jindex;
                    }
                }
                if (farthest > maxFarthest) {
                    maxFarthest = farthest;
                    maxFarthestStart = i;
                    maxFarthestEnd = farthestIndex;
                }
            }
            if (maxFarthest < 4) break;
            List<Position> temp = new ArrayList<>();
            for (int s = maxFarthestEnd; s != maxFarthestStart; s = (s + 1) % sortedVertices.size()) {
                temp.add(temp.size(), sortedVertices.get(s));
            }
            sortedVertices = temp;
        }
        enemyBaseBorders = sortedVertices;
        currentVertex = 0;
        if (!getGs().learningManager.isNaughty()) {
            Base enemyNatural = getGs().enemyNaturalBase;
            if (enemyNatural != null) {
                Position enemyNaturalPos = enemyNatural.getLocation().toPosition();
                int index = -1;
                double distMax = Double.MAX_VALUE;
                for (int ii = 0; ii < enemyBaseBorders.size(); ii++) {
                    double dist = Util.getGroundDistance(enemyBaseBorders.get(ii), enemyNaturalPos);
                    if (dist == Integer.MAX_VALUE) continue;
                    if (index == -1 || dist < distMax) {
                        index = ii;
                        distMax = dist;
                    }
                }
                if (index != -1) {
                    enemyBaseBorders.add(index, enemyNaturalPos);
                    this.enemyNaturalIndex = index;
                } else {
                    this.enemyNaturalIndex = -1;
                    removedIndex = true;
                }
            }
        } else {
            enemyNaturalIndex = -1;
            removedIndex = true;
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





