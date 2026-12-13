package ecgberht.Agents;

import bwem.Base;
import ecgberht.BaseManager;
import ecgberht.Simulation.SimInfo;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.UpgradeType;
import org.openbw.bwapi4j.unit.Bunker;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.Vulture;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class VultureAgent extends Agent implements Comparable<Unit> {

    private static final int PATH_RECALC_FRAMES = 24;
    private static final int GOAL_RECALC_FRAMES = 36;

    public Vulture unit;
    public static VultureAgent designatedScout = null;
    public DropShipAgent assignedDropShip = null;

    private int mines = 3;
    private UnitType type = UnitType.Terran_Vulture;
    private int lastPatrolFrame = 0;
    private int lastMineCancelFrame = -100;
    private int evadeHoldUntilFrame = -1000;
    private int lastSteerMoveFrame = -1000;
    private int dropRaidUntilFrame = -1000;
    private Position dropRaidCenter = null;
    private boolean retreatingForRepair = false;
    private int atHomeRepairWaitStartFrame = -1;
    private int lastRepairCheckHp = -1;
    private int repairRetryBlockUntilFrame = -1000;
    private ThreatMap.SafePathResult cachedPath = null;
    private Position cachedGoal = null;
    private double cachedPathPeakStatic = 0.0;
    private int lastPathFrame = -100;
    private int lastGoalEvalFrame = -100;
    private ThreatMap.SafePathResult cachedHomePath = null;
    private int lastHomePathFrame = -100;
    private ThreatMap.SafePathResult cachedScoutPath = null;
    private Position cachedScoutGoal = null;
    private int lastScoutPathFrame = -100;
    private Position lastProgressPos = null;
    private int lastProgressFrame = -1;
    private int unstickUntilFrame = -1000;
    private Position unstickTarget = null;
    private SimInfo mySim;

    public VultureAgent(Unit unit) {
        super(unit);
        this.unit = (Vulture) unit;
    }

    private boolean placeMineAtChoke() {
        if (actualFrame - lastMineCancelFrame < 24 * 6) return false;
        if (unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(TechType.Spider_Mines)) {
            Position chokeCenter = null;
            double enemyMinDist = 1500.0;
            for (bwem.ChokePoint choke : getGs().enemyChokes) {
                Position cp = choke.getCenter().toPosition();
                int dist = Util.getGroundDistance(unit.getPosition(), cp);
                if (dist != Integer.MAX_VALUE && dist < enemyMinDist) {
                    enemyMinDist = dist;
                    chokeCenter = cp;
                }
            }
            if (chokeCenter != null) {
                ThreatMap tm = getGs().threatMap;
                for (int i = 0; i < 5; i++) {
                    Position target = new Position(
                            chokeCenter.getX() + (int) (Math.random() * 256 - 128),
                            chokeCenter.getY() + (int) (Math.random() * 256 - 128));
                    if (getGs().getGame().getBWMap().isValidPosition(target)
                            && getGs().getGame().getBWMap().isWalkable(target.toWalkPosition())
                            && getGs().getGame().getBWMap().isBuildable(target.toTilePosition(), true)
                            && (tm == null || tm.getStaticGroundThreatAtPos(target) < 12.0)) {
                        if (!hasFriendlyMineNear(target, 160)) {
                            return unit.spiderMine(target);
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean placeMineCombat(boolean underLethalFire) {
        if (underLethalFire || actualFrame - lastMineCancelFrame < 24 * 4) return false;
        if (unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(TechType.Spider_Mines)) {
            if (mySim != null && !mySim.enemies.isEmpty()) {
                int pursuingEnemies = 0;
                for (UnitInfo e : mySim.enemies) {
                    if (e.flying) continue;
                    int d = unitInfo.getDistance(e);
                    if (d >= 96 && d < 300) {
                        pursuingEnemies++;
                    }
                }
                if (pursuingEnemies >= 2 || (pursuingEnemies == 1 && mySim.lose)) {
                    if (!hasFriendlyMineNear(unit.getPosition(), 192)
                            && getGs().getGame().getBWMap().isBuildable(unit.getPosition().toTilePosition(), true)) {
                        return unit.spiderMine(unit.getPosition());
                    }
                }
            }
        }
        return false;
    }

    private boolean hasFriendlyMineNear(Position pos, double radius) {
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally.unitType == UnitType.Terran_Vulture_Spider_Mine && ally.getDistance(pos) < radius) {
                return true;
            }
        }
        return false;
    }

    public void placeMine(Position pos) {
        if (mines > 0) unit.spiderMine(pos);
    }

    public void onDroppedAtEnemyBase(Position dropPos, int frame) {
        this.assignedDropShip = null;
        this.retreatingForRepair = false;
        this.dropRaidCenter = dropPos;
        this.dropRaidUntilFrame = frame + 24 * 25;
    }

    @Override
    public boolean runAgent() {
        try {
            if (!unit.exists() || unitInfo == null) {
                if (designatedScout == this) designatedScout = null;
                assignedDropShip = null;
                return true;
            }
            // If currently embarked in a Dropship or boarding an active Vulture drop, defer control to DropShipAgent
            if (unit.getTransport() != null) {
                return false;
            }
            if (assignedDropShip != null) {
                if (!assignedDropShip.unit.exists() || !assignedDropShip.isBusyWithVultureDrop()) {
                    assignedDropShip = null;
                } else {
                    if (getGs().frameCount - unit.getLastCommandFrame() >= 8 && unit.getOrder() != Order.EnterTransport) {
                        unit.rightClick(assignedDropShip.unit, false);
                    }
                    return false;
                }
            }
            int scoutBases = getGs().baseManager != null ? getGs().baseManager.getScoutingBasesSorted().size() : 0;
            boolean skipBaseScout = ecgberht.Util.ScenarioDetector.shouldSkipBaseScouting(
                    getGs().testScenarioMode, scoutBases, getGs().scoutSLs.size());
            if (!skipBaseScout && getGs().getArmySize() > 5
                    && (designatedScout == null || !designatedScout.unit.exists() || !getGs().mil.agents.containsValue(designatedScout))) {
                designatedScout = this;
            }

            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            if (frameLastOrder == actualFrame) return false;

            mySim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.GROUND);
            ThreatMap threatMap = getGs().threatMap;
            Position myPos = unit.getPosition();

            // Dodge active Psionic Storm immediately
            if (unit.isUnderStorm()) {
                Position retreatHome = getGs().getNearestCC(myPos, true);
                if (retreatHome == null) retreatHome = getGs().getPlayer().getStartLocation().toPosition();
                UtilMicro.move(unit, retreatHome);
                status = Status.RETREAT;
                return false;
            }

            // Cancel mine placement if an enemy gets dangerously close
            if (unit.getOrder() == Order.PlaceMine) {
                if (!mySim.enemies.isEmpty() && (mySim.lose
                        || (unit.getOrderTargetPosition() != null && unit.getDistance(unit.getOrderTargetPosition()) > 64))) {
                    unit.stop(false);
                    lastMineCancelFrame = actualFrame;
                    return false;
                }
                return false;
            }

            // Finish short patrol micro burst
            if (status == Status.PATROL && actualFrame - lastPatrolFrame <= 5 && unit.getOrder() == Order.Patrol) {
                return false;
            }

            boolean speedResearched = getGs().getPlayer().getUpgradeLevel(UpgradeType.Ion_Thrusters) > 0;
            int nearbyAlliedVultures = countNearbyAlliedVultures(myPos, 320);

            // Gather nearby ground enemies (SimInfo + visible unitStorage within 380px)
            Set<UnitInfo> nearbyEnemies = new HashSet<>();
            if (mySim != null && mySim.enemies != null) {
                nearbyEnemies.addAll(mySim.enemies);
            }
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e != null && !e.flying && e.visible && e.lastPosition != null && myPos.getDistance(e.lastPosition) <= 380) {
                    nearbyEnemies.add(e);
                }
            }

            // Evaluate threat profile around this Vulture (ignoring harmless/non-ground-attacking & fleeing enemies)
            boolean onlyKiteableMelees = true;
            boolean hasStaticDefenseThreat = false;
            boolean hasActiveThreatNearby = false;
            double closestThreatDist = Double.MAX_VALUE;
            for (UnitInfo e : nearbyEnemies) {
                if (e == null || e.flying || !e.unit.exists()) continue;
                boolean canHitMe = Util.canAttack(e, unitInfo);
                if (!canHitMe) continue;
                boolean enemyFleeing = e.visible && e.position != null && !e.unitType.isBuilding()
                        && !e.unit.isAttacking() && !e.unit.isStartingAttack()
                        && ecgberht.Util.RangedMicro.isTargetFleeing(
                                myPos.getX(), myPos.getY(),
                                e.position.getX(), e.position.getY(),
                                e.unit.getVelocityX(), e.unit.getVelocityY());
                int dist = unitInfo.getDistance(e);
                if (!enemyFleeing) {
                    hasActiveThreatNearby = true;
                    if (dist < closestThreatDist) closestThreatDist = dist;
                }
                boolean isBunker = e.unit instanceof Bunker || e.unitType == UnitType.Terran_Bunker;
                double eRange = e.groundRange > 0 ? e.groundRange : ThreatMap.getDefaultGroundRangePx(e.unitType);
                if (!enemyFleeing && VultureTactics.isRangedThreatInDangerRange(eRange, isBunker, dist)) {
                    onlyKiteableMelees = false;
                }
                if (Util.isStaticDefense(e.unitType) && e.completed && dist <= eRange + VultureTactics.RANGED_DANGER_BUFFER_PX) {
                    hasStaticDefenseThreat = true;
                    hasActiveThreatNearby = true;
                    onlyKiteableMelees = false;
                }
            }

            boolean inDropRaidMode = actualFrame <= dropRaidUntilFrame
                    && dropRaidCenter != null
                    && myPos.getDistance(dropRaidCenter) <= 520;
            if (actualFrame > dropRaidUntilFrame) {
                dropRaidCenter = null;
            }

            // Select best Concussive target (during drop raids, laser-focus workers in mineral line!)
            UnitInfo bestTarget = chooseBestConcussiveTarget(nearbyEnemies, threatMap, inDropRaidMode);

            // Select best enemy mineral line & plan safe flanking A* route on a cadence (reusing winning A* path!)
            Position raidGoal;
            if (inDropRaidMode) {
                raidGoal = dropRaidCenter;
                if (threatMap != null && raidGoal != null) {
                    boolean goalChanged = cachedGoal == null || cachedGoal.getDistance(raidGoal) > 160;
                    if (cachedPath == null || goalChanged || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES) {
                        TilePosition s = threatMap.toTile(myPos);
                        TilePosition g = threatMap.toTile(raidGoal);
                        cachedPath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0);
                        cachedGoal = raidGoal;
                        cachedPathPeakStatic = computePathPeakStaticThreat(threatMap, cachedPath);
                        lastPathFrame = actualFrame;
                    }
                }
            } else {
                int staggerOffset = Math.abs(unit.getId()) % GOAL_RECALC_FRAMES;
                if (cachedGoal == null || (actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES
                        && (actualFrame % GOAL_RECALC_FRAMES == staggerOffset || actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES * 2))) {
                    refreshBestRaidGoalAndPath(threatMap, nearbyAlliedVultures, speedResearched);
                    lastGoalEvalFrame = actualFrame;
                } else if (threatMap != null && cachedGoal != null
                        && (cachedPath == null || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES)) {
                    TilePosition s = threatMap.toTile(myPos);
                    TilePosition g = threatMap.toTile(cachedGoal);
                    cachedPath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0);
                    cachedPathPeakStatic = computePathPeakStaticThreat(threatMap, cachedPath);
                    lastPathFrame = actualFrame;
                }
                raidGoal = cachedGoal;
            }
            boolean hasViableRaidPath = false;
            double pathTotalThreat = Double.MAX_VALUE;
            double pathPeakStatic = Double.MAX_VALUE;
            if (threatMap != null && raidGoal != null && cachedPath != null) {
                pathTotalThreat = cachedPath.totalThreat;
                pathPeakStatic = cachedPathPeakStatic;
                hasViableRaidPath = VultureTactics.isRaidPathViable(
                        cachedPath.reachable, pathTotalThreat, pathPeakStatic, nearbyAlliedVultures, speedResearched);
            }

            // Build pure decision context
            int cd = unit.getGroundWeapon().cooldown();
            double myRange = unitInfo.groundRange > 0 ? unitInfo.groundRange : 160.0;
            boolean canPatrolShot = false;
            if (bestTarget != null && cd > 0) {
                double dist = unitInfo.getDistance(bestTarget);
                double spd = unitInfo.speed > 0.001 ? unitInfo.speed : type.topSpeed();
                if (spd > 0.001 && Math.max(0.0, dist - myRange) / spd >= cd) {
                    canPatrolShot = true;
                }
            }

            VultureTactics.VultureDecisionContext ctx = new VultureTactics.VultureDecisionContext();
            boolean canRepairAtHome = !ecgberht.Util.ScenarioDetector.shouldDisableRepairRetreat(
                    Util.countUnitTypeSelf(UnitType.Terran_SCV));
            ctx.hp = unit.getHitPoints();
            ctx.retreatingForRepair = retreatingForRepair;
            ctx.allowRepairRetreat = canRepairAtHome && actualFrame >= repairRetryBlockUntilFrame;
            ctx.isDesignatedScout = (this == designatedScout);
            ctx.speedResearched = speedResearched;
            ctx.nearbyAlliedVultures = nearbyAlliedVultures;
            ctx.inOurBases = Util.isInOurBases(unitInfo);
            ctx.hasEnemiesNearby = !nearbyEnemies.isEmpty();
            ctx.hasActiveThreatNearby = hasActiveThreatNearby;
            ctx.onlyKiteableMelees = onlyKiteableMelees;
            ctx.simLose = mySim != null && mySim.lose;
            ctx.hasStaticDefenseThreat = hasStaticDefenseThreat;
            ctx.currentTileGroundThreat = threatMap != null ? threatMap.getGroundThreatAtPos(myPos) : 0.0;
            ctx.currentTileStaticThreat = threatMap != null ? threatMap.getStaticGroundThreatAtPos(myPos) : 0.0;
            ctx.weaponCooldown = cd;
            ctx.closestThreatDist = closestThreatDist;
            ctx.myGroundRange = myRange;
            ctx.hasGoodTarget = bestTarget != null;
            ctx.hasWorkerTarget = bestTarget != null && bestTarget.unitType.isWorker();
            ctx.targetCanAttackMe = bestTarget != null && Util.canAttack(bestTarget, unitInfo);
            ctx.targetMovingAway = bestTarget != null && bestTarget.visible && bestTarget.position != null
                    && !bestTarget.unitType.isBuilding()
                    && !bestTarget.unit.isAttacking() && !bestTarget.unit.isStartingAttack()
                    && ecgberht.Util.RangedMicro.isTargetFleeing(
                            myPos.getX(), myPos.getY(),
                            bestTarget.position.getX(), bestTarget.position.getY(),
                            bestTarget.unit.getVelocityX(), bestTarget.unit.getVelocityY());
            ctx.inDropRaidMode = inDropRaidMode;
            ctx.targetInRange = bestTarget != null && unitInfo.getDistance(bestTarget) <= myRange + 16;
            ctx.canPatrolShot = canPatrolShot;
            ctx.hasViableRaidPath = hasViableRaidPath;
            ctx.raidPathTotalThreat = pathTotalThreat;
            ctx.raidPathPeakStaticThreat = pathPeakStatic;

            VultureTactics.VultureAction action = VultureTactics.decideAction(ctx);
            if (!ctx.allowRepairRetreat) retreatingForRepair = false;

            // Short hysteresis when evading threat so Vultures never ping-pong EVADE <-> RAID every 6 frames
            if (action == VultureTactics.VultureAction.EVADE_THREAT) {
                evadeHoldUntilFrame = actualFrame + 18;
            } else if ((action == VultureTactics.VultureAction.RAID_SAFE_PATH
                    || action == VultureTactics.VultureAction.MAP_CONTROL_SCOUT)
                    && actualFrame < evadeHoldUntilFrame) {
                action = VultureTactics.VultureAction.EVADE_THREAT;
            }

            // Opportunistic Spider Mine laying when safe & useful
            boolean underLethalFire = ctx.currentTileStaticThreat >= 16.0 || (!onlyKiteableMelees && ctx.closestThreatDist < 220);
            if ((action == VultureTactics.VultureAction.KITE_SAFE || action == VultureTactics.VultureAction.EVADE_THREAT)
                    && placeMineCombat(underLethalFire)) {
                return false;
            }
            if ((action == VultureTactics.VultureAction.RAID_SAFE_PATH || action == VultureTactics.VultureAction.MAP_CONTROL_SCOUT)
                    && nearbyEnemies.isEmpty() && placeMineAtChoke()) {
                return false;
            }

            // Track movement progress and unstick Vultures wedged against terrain/buildings
            boolean attemptingMove = (action == VultureTactics.VultureAction.RAID_SAFE_PATH
                    || action == VultureTactics.VultureAction.MAP_CONTROL_SCOUT
                    || action == VultureTactics.VultureAction.RETREAT_REPAIR
                    || action == VultureTactics.VultureAction.EVADE_THREAT)
                    && atHomeRepairWaitStartFrame < 0;
            if (lastProgressPos == null || !attemptingMove || myPos.getDistance(lastProgressPos) >= 24.0) {
                lastProgressPos = myPos;
                lastProgressFrame = actualFrame;
            } else if (actualFrame < unstickUntilFrame && unstickTarget != null) {
                UtilMicro.moveExact(unit, unstickTarget);
                return false;
            } else if (VultureTactics.isStuck(
                    myPos.getX(), myPos.getY(),
                    lastProgressPos.getX(), lastProgressPos.getY(),
                    actualFrame - lastProgressFrame,
                    true)) {
                cachedPath = null;
                cachedHomePath = null;
                cachedScoutPath = null;
                Position escape = findClearUnstickPosition(myPos);
                lastProgressPos = myPos;
                lastProgressFrame = actualFrame;
                if (escape != null) {
                    unstickTarget = escape;
                    unstickUntilFrame = actualFrame + 18;
                    UtilMicro.moveExact(unit, escape);
                } else {
                    unit.stop(false);
                }
                return false;
            }

            switch (action) {
                case RETREAT_REPAIR:
                    retreatingForRepair = true;
                    status = Status.RETREAT;
                    attackUnit = null;
                    navigateSafelyToHome(threatMap);
                    break;

                case EVADE_THREAT:
                    status = Status.RETREAT;
                    attackUnit = null;
                    if (actualFrame - lastSteerMoveFrame >= 10) {
                        evadeMultiThreat(threatMap, raidGoal);
                        lastSteerMoveFrame = actualFrame;
                    }
                    break;

                case ATTACK_TARGET:
                    retreatingForRepair = false;
                    status = Status.COMBAT;
                    if (bestTarget != null) {
                        UtilMicro.attack(unitInfo, bestTarget);
                        attackUnit = bestTarget;
                    }
                    break;

                case CHASE_TARGET:
                    retreatingForRepair = false;
                    status = Status.COMBAT;
                    if (bestTarget != null) {
                        attackUnit = bestTarget;
                        Position predicted = UtilMicro.predictUnitPosition(bestTarget, 4);
                        Position chasePos = (predicted != null && getGs().getGame().getBWMap().isValidPosition(predicted)
                                && getGs().getGame().getBWMap().isWalkable(predicted.toWalkPosition()))
                                ? predicted : bestTarget.lastPosition;
                        if (chasePos != null && unitInfo.getDistance(bestTarget) > 48) {
                            UtilMicro.move(unit, chasePos);
                        } else {
                            UtilMicro.attack(unitInfo, bestTarget);
                        }
                    }
                    break;

                case KITE_SAFE:
                    retreatingForRepair = false;
                    status = Status.KITE;
                    attackUnit = null;
                    kiteSafe(threatMap, nearbyEnemies);
                    break;

                case PATROL_SHOT:
                    retreatingForRepair = false;
                    status = Status.PATROL;
                    attackUnit = null;
                    if (bestTarget != null && unit.getOrder() != Order.Patrol) {
                        Position patrolPos = Util.choosePatrolPositionVulture(unit, bestTarget);
                        if (patrolPos != null && getGs().getGame().getBWMap().isValidPosition(patrolPos)
                                && (threatMap == null || threatMap.getStaticGroundThreatAtPos(patrolPos) < 14.0)) {
                            unit.patrol(patrolPos);
                            lastPatrolFrame = actualFrame;
                            return false;
                        }
                    }
                    kiteSafe(threatMap, nearbyEnemies);
                    break;

                case RAID_SAFE_PATH:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    attackUnit = null;
                    if (cachedPath != null && cachedPath.reachable) {
                        Position wp = cachedPath.getLookaheadWaypoint(myPos, 6);
                        if (wp != null && wp.getDistance(myPos) > 48) {
                            UtilMicro.move(unit, wp);
                            return false;
                        }
                    }
                    if (raidGoal != null) {
                        if (raidGoal.getDistance(myPos) > 160) UtilMicro.move(unit, raidGoal);
                        else UtilMicro.attack(unit, raidGoal);
                    }
                    break;

                case MAP_CONTROL_SCOUT:
                    retreatingForRepair = false;
                    status = Status.SCOUT;
                    attackUnit = null;
                    scoutAndMineBases(threatMap);
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception VultureAgent");
            e.printStackTrace();
        }
        return false;
    }

    private int countNearbyAlliedVultures(Position pos, double radius) {
        int count = 0;
        for (Agent ag : getGs().mil.agents.values()) {
            if (ag instanceof VultureAgent && ag.myUnit != null && ag.myUnit.exists()) {
                if (ag.myUnit.getPosition().getDistance(pos) <= radius) {
                    count++;
                }
            }
        }
        return Math.max(1, count);
    }

    private double computePathPeakStaticThreat(ThreatMap tm, ThreatMap.SafePathResult path) {
        if (tm == null || path == null || !path.reachable) return Double.MAX_VALUE;
        double peak = 0.0;
        for (int i = 1; i < path.tiles.size(); i++) {
            int[] t = path.tiles.get(i);
            double st = tm.getStaticGroundThreat(t[0], t[1]);
            if (st > peak) peak = st;
        }
        return peak;
    }

    private void refreshBestRaidGoalAndPath(ThreatMap threatMap, int nearbyVultures, boolean speedResearched) {
        List<Base> candidateBases = new ArrayList<>();
        if (getGs().baseManager != null) {
            for (BaseManager.Garrison g : getGs().baseManager.getEnemyBases()) {
                if (g.base != null && !g.island && !candidateBases.contains(g.base)) {
                    candidateBases.add(g.base);
                }
            }
        }
        if (getGs().enemyMainBase != null && !candidateBases.contains(getGs().enemyMainBase)) {
            candidateBases.add(getGs().enemyMainBase);
        }
        if (getGs().enemyNaturalBase != null && !candidateBases.contains(getGs().enemyNaturalBase)) {
            candidateBases.add(getGs().enemyNaturalBase);
        }

        if (!candidateBases.isEmpty() && threatMap != null) {
            Position myPos = unit.getPosition();
            TilePosition startTile = threatMap.toTile(myPos);
            Position bestGoal = null;
            ThreatMap.SafePathResult bestPath = null;
            double bestPeak = Double.MAX_VALUE;
            double bestScore = -Double.MAX_VALUE;

            for (Base b : candidateBases) {
                Position raidPt = threatMap.getMineralLineRaidPoint(b);
                if (raidPt == null) continue;
                if (Util.getGroundDistance(myPos, raidPt) == Integer.MAX_VALUE) continue;

                TilePosition goalTile = threatMap.toTile(raidPt);
                ThreatMap.SafePathResult path = threatMap.findSafePath(
                        startTile.getX(), startTile.getY(),
                        goalTile.getX(), goalTile.getY(),
                        false, false, 5.0);
                if (!path.reachable) continue;

                double peakStatic = computePathPeakStaticThreat(threatMap, path);
                int workersNear = countKnownEnemyWorkersNear(b.getCenter(), 320);
                double mineralThreat = threatMap.getGroundThreatAtPos(raidPt);
                double score = VultureTactics.scoreRaidBase(
                        workersNear, mineralThreat, path.totalThreat, peakStatic, myPos.getDistance(raidPt));

                // Strongly prefer viable bases over heavily walled bases
                if (!VultureTactics.isRaidPathViable(true, path.totalThreat, peakStatic, nearbyVultures, speedResearched)) {
                    score -= 1000.0;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestGoal = raidPt;
                    bestPath = path;
                    bestPeak = peakStatic;
                }
            }
            if (bestGoal != null) {
                cachedGoal = bestGoal;
                cachedPath = bestPath;
                cachedPathPeakStatic = bestPeak;
                lastPathFrame = actualFrame;
                return;
            }
        }
        cachedGoal = Util.chooseAttackPosition(unit.getPosition(), false);
        cachedPath = null;
        cachedPathPeakStatic = 0.0;
        if (cachedGoal != null && threatMap != null) {
            TilePosition s = threatMap.toTile(unit.getPosition());
            TilePosition g = threatMap.toTile(cachedGoal);
            cachedPath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 4.0);
            cachedPathPeakStatic = computePathPeakStaticThreat(threatMap, cachedPath);
            lastPathFrame = actualFrame;
        }
    }

    private int countKnownEnemyWorkersNear(Position center, double radius) {
        int count = 0;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || !e.lastPositionValid || !e.unitType.isWorker()) continue;
            if (e.lastPosition.getDistance(center) <= radius) count++;
        }
        return count;
    }

    private UnitInfo chooseBestConcussiveTarget(Set<UnitInfo> enemies, ThreatMap threatMap, boolean inDropRaidMode) {
        UnitInfo chosen = null;
        double bestScore = 0.0; // reject negative-value targets (Dragoons, Tanks, Cannons, Bunkers)
        for (UnitInfo e : enemies) {
            if (e == null || e.flying || !e.visible || !e.unit.exists()) continue;
            if (e.isUndetected()) continue;
            if (e.unitType == UnitType.Zerg_Larva || e.unitType == UnitType.Zerg_Egg) continue;

            double dist = unitInfo.getDistance(e);
            double staticThreat = threatMap != null ? threatMap.getStaticGroundThreatAtPos(e.lastPosition) : 0.0;
            double groundThreat = threatMap != null ? threatMap.getGroundThreatAtPos(e.lastPosition) : 0.0;
            double score = VultureTactics.scoreVultureTarget(
                    e.unitType, e.health, e.unitType.maxHitPoints(),
                    dist, staticThreat, groundThreat, inDropRaidMode);
            if (score > bestScore) {
                bestScore = score;
                chosen = e;
            }
        }
        if (chosen == null && getGs().testScenarioMode && getGs().CCs.isEmpty()) {
            // In pure micro test arenas with no economy, engage the closest visible ground target even if Large
            double closestDist = Double.MAX_VALUE;
            for (UnitInfo e : enemies) {
                if (e == null || e.flying || !e.visible || !e.unit.exists()) continue;
                if (e.isUndetected()) continue;
                if (e.unitType == UnitType.Zerg_Larva || e.unitType == UnitType.Zerg_Egg) continue;
                double d = unitInfo.getDistance(e);
                if (d < closestDist) {
                    closestDist = d;
                    chosen = e;
                }
            }
        }
        return chosen;
    }

    private void navigateSafelyToHome(ThreatMap threatMap) {
        Position home = getHomeRepairPosition();
        if (home == null) return;
        if (unit.getPosition().getDistance(home) <= 180) {
            int hp = unit.getHitPoints();
            if (hp >= VultureTactics.REPAIRED_RESUME_THRESHOLD) {
                retreatingForRepair = false;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                return;
            }
            if (atHomeRepairWaitStartFrame < 0 || hp > lastRepairCheckHp) {
                atHomeRepairWaitStartFrame = actualFrame;
                lastRepairCheckHp = hp;
            } else if (actualFrame - atHomeRepairWaitStartFrame >= 24 * 10) {
                // Failsafe: if no SCV/minerals could repair us for 10s, resume map control instead of softlocking
                retreatingForRepair = false;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                repairRetryBlockUntilFrame = actualFrame + 24 * 15;
            }
            return;
        }
        atHomeRepairWaitStartFrame = -1;
        lastRepairCheckHp = -1;
        if (threatMap != null) {
            if (cachedHomePath == null || actualFrame - lastHomePathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(unit.getPosition());
                TilePosition g = threatMap.toTile(home);
                cachedHomePath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 6.0);
                lastHomePathFrame = actualFrame;
            }
            Position wp = cachedHomePath != null ? cachedHomePath.getLookaheadWaypoint(unit.getPosition(), 6) : null;
            if (wp != null) {
                UtilMicro.move(unit, wp);
                return;
            }
        }
        UtilMicro.move(unit, home);
    }

    private Position findClearUnstickPosition(Position myPos) {
        org.openbw.bwapi4j.BWMap bwMap = getGs().getGame().getBWMap();
        TilePosition curTile = myPos.toTilePosition();
        int[][] dirs = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {2, -2}, {-2, 2}, {-2, -2},
                {3, 0}, {-3, 0}, {0, 3}, {0, -3}};
        Position bestPos = null;
        int bestClearance = -1;
        for (int[] d : dirs) {
            TilePosition tp = new TilePosition(curTile.getX() + d[0], curTile.getY() + d[1]);
            Position center = new Position(tp.getX() * 32 + 16, tp.getY() * 32 + 16);
            if (!bwMap.isValidPosition(center) || !bwMap.isWalkable(center.toWalkPosition())) continue;
            // Count walkable surrounding walk-tiles (3x3 tile clearance proxy) to step away from choke corners
            int clearance = 0;
            for (int ox = -24; ox <= 24; ox += 16) {
                for (int oy = -24; oy <= 24; oy += 16) {
                    Position probe = new Position(center.getX() + ox, center.getY() + oy);
                    if (bwMap.isValidPosition(probe) && bwMap.isWalkable(probe.toWalkPosition())) {
                        clearance++;
                    }
                }
            }
            if (clearance > bestClearance) {
                bestClearance = clearance;
                bestPos = center;
            }
        }
        return bestPos;
    }

    private Position getHomeRepairPosition() {
        Position bestCCWithSCVs = null;
        double bestDist = Double.MAX_VALUE;
        Position myPos = unit.getPosition();
        for (org.openbw.bwapi4j.unit.CommandCenter cc : getGs().CCs.values()) {
            if (cc == null || !cc.exists()) continue;
            Position ccPos = cc.getPosition();
            if (Util.getGroundDistance(myPos, ccPos) == Integer.MAX_VALUE) continue;
            boolean hasNearbySCV = getGs().eco.workerMining.keySet().stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getDistance(ccPos) <= 400)
                    || getGs().workerIdle.stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getDistance(ccPos) <= 400);
            if (hasNearbySCV) {
                double d = myPos.getDistance(ccPos);
                if (d < bestDist) {
                    bestDist = d;
                    bestCCWithSCVs = ccPos;
                }
            }
        }
        if (bestCCWithSCVs != null) return bestCCWithSCVs;
        MutablePair<Base, Unit> cc = getGs().mainCC;
        if (cc != null && cc.second != null && cc.second.exists()) {
            return cc.second.getPosition();
        }
        Position nearest = getGs().getNearestCC(unit.getPosition(), true);
        return nearest != null ? nearest : getGs().getPlayer().getStartLocation().toPosition();
    }

    private void evadeMultiThreat(ThreatMap threatMap, Position raidGoal) {
        Position home = getHomeRepairPosition();
        if (threatMap != null) {
            Position safeDir = threatMap.computeSafeSteering(unit.getPosition(), home, false, false, 0.08, 144);
            if (safeDir != null) {
                UtilMicro.move(unit, safeDir);
                return;
            }
        }
        if (home != null) UtilMicro.move(unit, home);
    }

    private void kiteSafe(ThreatMap threatMap, Set<UnitInfo> nearbyEnemies) {
        Position home = getHomeRepairPosition();
        if (threatMap != null) {
            Position safeStep = threatMap.computeSafeSteering(unit.getPosition(), home, false, false, 0.04, 144);
            if (safeStep != null) {
                UtilMicro.move(unit, safeStep);
                return;
            }
        }
        Position fallback = UtilMicro.kiteAway(unit, nearbyEnemies);
        if (fallback != null && getGs().getGame().getBWMap().isValidPosition(fallback)) {
            UtilMicro.move(unit, fallback);
        } else if (home != null) {
            UtilMicro.move(unit, home);
        }
    }

    private void scoutAndMineBases(ThreatMap threatMap) {
        List<BaseManager.Garrison> bases = getGs().baseManager == null
                ? java.util.Collections.emptyList()
                : getGs().baseManager.getScoutingBasesSorted()
                .stream()
                .filter(g -> !g.island
                        && Util.getGroundDistance(unit.getPosition(), g.tile.toPosition()) != Integer.MAX_VALUE
                        && (threatMap == null || threatMap.getStaticGroundThreatAtPos(g.tile.toPosition()) < 16.0))
                .collect(Collectors.toList());
        if (bases.isEmpty()) {
            Position enemyFallback = Util.chooseAttackPosition(unit.getPosition(), false);
            if (enemyFallback != null && unit.getDistance(enemyFallback) > 160) {
                UtilMicro.move(unit, enemyFallback);
                return;
            }
            Position home = getHomeRepairPosition();
            if (home != null && unit.getDistance(home) > 300) {
                UtilMicro.move(unit, home);
            }
            return;
        }

        BaseManager.Garrison targetGarrison = bases.get(0);
        Position targetPos = targetGarrison.tile.toPosition();

        boolean wantsMineHere = false;
        if (unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(TechType.Spider_Mines)) {
            if (!hasFriendlyMineNear(targetPos, 250) && getGs().getGame().getBWMap().isBuildable(targetGarrison.tile, true)) {
                wantsMineHere = true;
                if (unit.getDistance(targetPos) < 150) {
                    if (unit.spiderMine(targetPos)) {
                        targetGarrison.lastFrameVisible = getGs().frameCount;
                        return;
                    }
                }
            }
        }
        if (!wantsMineHere && (getGs().getGame().getBWMap().isVisible(targetGarrison.tile) || unit.getDistance(targetPos) < 300)) {
            targetGarrison.lastFrameVisible = getGs().frameCount;
            if (bases.size() > 1) {
                targetGarrison = bases.get(1);
                targetPos = targetGarrison.tile.toPosition();
            }
        }

        if (threatMap != null) {
            boolean scoutGoalChanged = cachedScoutGoal == null || cachedScoutGoal.getDistance(targetPos) > 160;
            if (cachedScoutPath == null || scoutGoalChanged || actualFrame - lastScoutPathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(unit.getPosition());
                TilePosition g = threatMap.toTile(targetPos);
                cachedScoutPath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0);
                cachedScoutGoal = targetPos;
                lastScoutPathFrame = actualFrame;
            }
            Position wp = cachedScoutPath != null ? cachedScoutPath.getLookaheadWaypoint(unit.getPosition(), 6) : null;
            if (wp != null && wp.getDistance(unit.getPosition()) > 48) {
                UtilMicro.move(unit, wp);
                return;
            }
        }
        UtilMicro.move(unit, targetPos);
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof VultureAgent)) return false;
        VultureAgent vulture = (VultureAgent) o;
        return unit.equals(vulture.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit.getId());
    }

    @Override
    public int compareTo(Unit v1) {
        return this.unit.getId() - v1.getId();
    }
}
