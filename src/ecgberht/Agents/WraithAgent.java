package ecgberht.Agents;

import bwem.Base;
import ecgberht.BaseManager;
import ecgberht.Simulation.SimInfo;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import bwapi.Bullet;
import bwapi.BulletType;
import bwapi.Position;
import bwapi.TechType;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;
import bwapi.WeaponType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

public class WraithAgent extends Agent implements Comparable<Unit> {

    private static final int PATH_RECALC_FRAMES = 24;
    private static final int GOAL_RECALC_FRAMES = 36;
    private static final int STEER_MOVE_COOLDOWN_FRAMES = 4;

    public Unit unit;
    public String name;

    private int lastCloakFrame = -1000;
    private int lastDecloakFrame = -1000;
    private int lastSteerMoveFrame = -1000;
    private boolean retreatingForRepair = false;
    private int atHomeRepairWaitStartFrame = -1;
    private int lastRepairCheckHp = -1;
    private int repairRetryBlockUntilFrame = -1000;
    private ThreatMap.SafePathResult cachedPath = null;
    private Position cachedGoal = null;
    private int lastPathFrame = -100;
    private int lastGoalEvalFrame = -100;
    private ThreatMap.SafePathResult cachedHomePath = null;
    private Position cachedHomeGoal = null;
    private int lastHomePathFrame = -100;

    public WraithAgent(Unit unit, String name) {
        super(unit);
        this.unit = unit;
        this.name = name;
    }

    @Override
    public boolean runAgent() {
        try {
            if (!unit.exists() || unitInfo == null) return true;
            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            if (frameLastOrder == actualFrame) return false;

            ThreatMap threatMap = getGs().threatMap;
            Position myPos = unit.getPosition();

            // Predictive +16f Psionic Storm dodge before inertia carries the Wraith into Storm AoE
            Position stormThreat = findPredictiveStormForFlyer(myPos, unit.getVelocityX(), unit.getVelocityY());
            if (stormThreat != null) {
                Position home = getHomeRepairPosition();
                int[] esc = ThreatMap.computeCornerSafeRetreatPos(
                        myPos.getX(), myPos.getY(),
                        stormThreat.getX(), stormThreat.getY(),
                        home != null ? home.getX() : getGs().mapCenter.getX(),
                        home != null ? home.getY() : getGs().mapCenter.getY(),
                        getGs().getGame().mapWidth() * 32,
                        getGs().getGame().mapHeight() * 32,
                        144.0);
                UtilMicro.move(unit, Util.cropPosition(new Position(esc[0], esc[1])));
                status = Status.RETREAT;
                return false;
            }

            boolean cloakResearched = getGs().getPlayer().hasResearched(TechType.Cloaking_Field);
            boolean isCloaked = unit.isCloaked();
            // In BWAPI, isDetected() is always true for uncloaked units; only meaningful once cloaked!
            boolean isDetected = isCloaked && unit.isDetected();
            boolean inDetectorGrid = threatMap != null
                    && threatMap.isPredictivelyDetected(myPos, unit.getVelocityX(), unit.getVelocityY());
            boolean safelyCloaked = isCloaked && !isDetected && !inDetectorGrid
                    && unit.getEnergy() > WraithTactics.CLOAK_LOW_ENERGY_RETREAT;

            // Gather nearby enemy targets (both from SimInfo and visible unitStorage within 420px)
            Set<UnitInfo> candidates = new HashSet<>();
            SimInfo mixSim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.MIX);
            if (mixSim != null && mixSim.enemies != null) {
                candidates.addAll(mixSim.enemies);
            }
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e != null && e.visible && e.lastPosition != null && myPos.getApproxDistance(e.lastPosition) <= 450) {
                    candidates.add(e);
                }
            }

            // Detect nearby active (non-fleeing) AA threats that can actually shoot air
            boolean hasNonDetectorAA = false;
            boolean hasStaticAirDefenseNearby = false;
            boolean attackedByAirThreat = false;
            boolean hasVisibleFleeingAAOnly = true;
            boolean sawAnyVisibleAA = false;
            UnitInfo closestAirAttacker = null;
            double closestAirAttackerDist = Double.MAX_VALUE;
            SimInfo airSim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.AIR);
            if (airSim != null && airSim.enemies != null) {
                for (UnitInfo e : airSim.enemies) {
                    if (e == null || !e.visible) continue;
                    boolean isScourge = e.unitType == UnitType.Zerg_Scourge;
                    if (!isScourge && !Util.canAttack(e, unitInfo)) continue;
                    double dist = unitInfo.getPredictedDistance(e);
                    int eAirRange = isScourge ? 160 : Util.getAttackRange(e, unitInfo);
                    int dangerMargin = (e.flying || isScourge) ? 160 : 96;
                    if (dist <= eAirRange + dangerMargin) {
                        sawAnyVisibleAA = true;
                        if (Util.isStaticDefense(e.unitType) || e.unitType == UnitType.Terran_Missile_Turret
                                || e.unitType == UnitType.Zerg_Spore_Colony || e.unitType == UnitType.Protoss_Photon_Cannon
                                || e.unitType == UnitType.Terran_Bunker) {
                            hasStaticAirDefenseNearby = true;
                        }
                        boolean fleeing = !e.unitType.isBuilding() && e.position != null
                                && !e.unit.isAttacking() && !e.unit.isStartingAttack()
                                && ecgberht.Util.RangedMicro.isTargetFleeing(
                                        myPos.getX(), myPos.getY(),
                                        e.position.getX(), e.position.getY(),
                                        e.unit.getVelocityX(), e.unit.getVelocityY());
                        if (!fleeing) {
                            hasVisibleFleeingAAOnly = false;
                            if (!ThreatMap.isDetectorType(e.unitType)) {
                                hasNonDetectorAA = true;
                            }
                            if (e.flying || isScourge) {
                                attackedByAirThreat = true;
                                if (dist < closestAirAttackerDist) {
                                    closestAirAttackerDist = dist;
                                    closestAirAttacker = e;
                                }
                            }
                        }
                    }
                }
            }
            double curAirThreat = threatMap != null
                    ? threatMap.getPredictiveAirThreat(myPos, unit.getVelocityX(), unit.getVelocityY(), false)
                    : 0.0;
            // Don't trigger ghost DODGE_AA from stale mobile ThreatMap memory when we have vision and see no AA
            boolean aaThreatActivelyEngaging = sawAnyVisibleAA
                    ? !hasVisibleFleeingAAOnly
                    : (curAirThreat >= 18.0);
            boolean canWinLocalAirFight = !hasStaticAirDefenseNearby
                    && sawAnyVisibleAA && !hasVisibleFleeingAAOnly
                    && airSim != null && !airSim.lose;

            int nearbyAlliedWraiths = countNearbyAlliedWraiths(myPos, 320);
            boolean supportingWinningSquad = hasNearbyActiveCombatSquad(myPos, 480.0)
                    && mixSim != null && !mixSim.lose;
            boolean canWinMixedFight = mixSim != null && !mixSim.lose
                    && (canWinLocalAirFight || supportingWinningSquad
                            || (nearbyAlliedWraiths >= 3 && !hasStaticAirDefenseNearby)
                            || nearbyAlliedWraiths >= 4);
            Squad supportSquad = findActiveCombatSquadToSupport();

            // Evaluate best harass mineral-line raid point or isolated Overlord on a staggered cadence
            int staggerOffset = Math.abs(unit.getID()) % GOAL_RECALC_FRAMES;
            if (cachedGoal == null || (actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES
                    && (actualFrame % GOAL_RECALC_FRAMES == staggerOffset || actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES * 2))) {
                refreshBestHarassGoalAndPath(threatMap, safelyCloaked, cloakResearched, nearbyAlliedWraiths);
                lastGoalEvalFrame = actualFrame;
            } else if (threatMap != null && cachedGoal != null
                    && (cachedPath == null || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES)) {
                TilePosition startTile = threatMap.toTile(myPos);
                TilePosition goalTile = threatMap.toTile(cachedGoal);
                ThreatMap.SafePathResult path = threatMap.findSafePath(startTile.getX(), startTile.getY(),
                        goalTile.getX(), goalTile.getY(), true, safelyCloaked, 5.0, true);
                if (ThreatMap.shouldReplacePath(path, false, actualFrame - lastPathFrame)) {
                    cachedPath = path;
                    lastPathFrame = actualFrame;
                }
            }
            Position raidGoal = cachedGoal;
            Position homeRepairPos = getHomeRepairPosition();
            boolean enRouteToMineralRaid = raidGoal != null && myPos.getApproxDistance(raidGoal) > 240
                    && !supportingWinningSquad
                    && !(getGs().mil.defense && homeRepairPos != null && myPos.getApproxDistance(homeRepairPos) <= 900.0);
            boolean selfDefenseMode = !hasStaticAirDefenseNearby && (canWinLocalAirFight || attackedByAirThreat);
            UnitInfo bestTarget = chooseBestTarget(candidates, threatMap, safelyCloaked, enRouteToMineralRaid,
                    cloakResearched, nearbyAlliedWraiths, selfDefenseMode,
                    supportingWinningSquad, canWinMixedFight);

            // Build decision context
            WraithTactics.WraithDecisionContext ctx = new WraithTactics.WraithDecisionContext();
            boolean canRepairAtHome = !ecgberht.Util.ScenarioDetector.shouldDisableRepairRetreat(
                    Util.countUnitTypeSelf(UnitType.Terran_SCV));
            ctx.frameCount = actualFrame;
            ctx.hp = unit.getHitPoints();
            ctx.energy = unit.getEnergy();
            ctx.retreatingForRepair = retreatingForRepair;
            ctx.allowRepairRetreat = canRepairAtHome && actualFrame >= repairRetryBlockUntilFrame;
            ctx.cloakResearched = cloakResearched;
            ctx.isCloaked = isCloaked;
            ctx.isDetected = isDetected;
            ctx.inDetectorGrid = inDetectorGrid;
            ctx.lastCloakFrame = lastCloakFrame;
            ctx.currentTileAirThreat = curAirThreat;
            ctx.hasNonDetectorAirThreatNearby = hasNonDetectorAA;
            ctx.aaThreatActivelyEngaging = aaThreatActivelyEngaging;
            ctx.hasStaticAirDefenseNearby = hasStaticAirDefenseNearby;
            ctx.canWinLocalAirFight = canWinLocalAirFight;
            ctx.attackedByAirThreat = attackedByAirThreat;
            ctx.hasSafeRaidPath = cachedPath != null && cachedPath.reachable;
            ctx.nearbyAlliedWraiths = nearbyAlliedWraiths;
            ctx.supportingWinningSquad = supportingWinningSquad;
            ctx.canWinMixedFight = canWinMixedFight;
            ctx.hasActiveSquadToSupport = (supportSquad != null);

            if (bestTarget != null) {
                WeaponType myWeapon = bestTarget.flying ? unitInfo.unitType.airWeapon() : unitInfo.unitType.groundWeapon();
                int wRange = myWeapon.maxRange();
                ctx.hasValidTarget = true;
                ctx.targetInWeaponRange = unitInfo.getDistance(bestTarget) <= wRange;
                ctx.weaponReady = (bestTarget.flying ? unit.getAirWeaponCooldown() : unit.getGroundWeaponCooldown()) == 0;
                ctx.targetTileAirThreat = threatMap != null ? threatMap.getAirThreatAtPos(bestTarget.lastPosition) : 0.0;
                ctx.targetIsHighValue = WraithTactics.isHighValueHarassType(bestTarget.unitType);
            }

            WraithTactics.WraithAction action = WraithTactics.decideAction(ctx);
            if (!ctx.allowRepairRetreat) retreatingForRepair = false;
            switch (action) {
                case RETREAT_REPAIR:
                    retreatingForRepair = true;
                    status = Status.RETREAT;
                    navigateSafelyToHome(threatMap, safelyCloaked);
                    break;

                case CLOAK:
                    if (unit.cloak()) {
                        lastCloakFrame = actualFrame;
                    }
                    break;

                case DECLOAK:
                    // The unit still shows as cloaked until the order arrives
                    if (actualFrame - lastDecloakFrame >= 8 && unit.decloak()) lastDecloakFrame = actualFrame;
                    break;

                case DODGE_AA:
                    status = Status.KITE;
                    if (actualFrame - lastSteerMoveFrame < STEER_MOVE_COOLDOWN_FRAMES) return false;
                    Position homeRef = getHomeRepairPosition();
                    Position threatRef = (closestAirAttacker != null && closestAirAttacker.lastPosition != null)
                            ? closestAirAttacker.lastPosition : null;
                    // Corner-safe 360-degree escape scan when dodging AA or cut off from home
                    if (threatMap != null) {
                        Position escape360 = threatMap.compute360EscapePosition(
                                myPos, threatRef, homeRef != null ? homeRef : raidGoal,
                                true, safelyCloaked, 0.0, 0.0, null, 144);
                        if (escape360 != null) {
                            UtilMicro.move(unit, escape360);
                            lastSteerMoveFrame = actualFrame;
                            return false;
                        }
                    }
                    if (threatRef != null && homeRef != null) {
                        int[] blend = ThreatMap.computeCornerSafeRetreatPos(
                                myPos.getX(), myPos.getY(),
                                threatRef.getX(), threatRef.getY(),
                                homeRef.getX(), homeRef.getY(),
                                getGs().getGame().mapWidth() * 32,
                                getGs().getGame().mapHeight() * 32,
                                144.0);
                        UtilMicro.move(unit, Util.cropPosition(new Position(blend[0], blend[1])));
                        lastSteerMoveFrame = actualFrame;
                        return false;
                    }
                    navigateSafelyToHome(threatMap, safelyCloaked);
                    break;

                case ATTACK_TARGET:
                    retreatingForRepair = false;
                    status = Status.COMBAT;
                    attackUnit = bestTarget;
                    if (bestTarget != null) {
                        if (ctx.supportingWinningSquad || ctx.canWinMixedFight) {
                            UtilMicro.attack(unitInfo, bestTarget);
                        } else if (ctx.targetInWeaponRange || safelyCloaked || threatMap == null) {
                            // Angle-gated air shot: stay at full cruise speed while aligning nose toward target
                            double distToTarget = unitInfo.getDistance(bestTarget);
                            if (ctx.weaponReady && ctx.targetInWeaponRange
                                    && bestTarget.lastPosition != null
                                    && (safelyCloaked || ctx.targetTileAirThreat < 12.0)
                                    && actualFrame - lastSteerMoveFrame >= STEER_MOVE_COOLDOWN_FRAMES
                                    && !WraithTactics.isHeadingAlignedForAirShot(
                                            unit.getAngle(),
                                            bestTarget.lastPosition.getX() - myPos.getX(),
                                            bestTarget.lastPosition.getY() - myPos.getY(),
                                            distToTarget)) {
                                UtilMicro.move(unit, bestTarget.lastPosition);
                                lastSteerMoveFrame = actualFrame;
                            } else {
                                UtilMicro.attack(unitInfo, bestTarget);
                            }
                        } else {
                            // Skirt around AA while closing into weapon range
                            if (actualFrame - lastSteerMoveFrame < STEER_MOVE_COOLDOWN_FRAMES) return false;
                            Position approach = threatMap.computeSafeSteering(myPos, bestTarget.lastPosition, true, false, 0.25, 144);
                            if (approach != null) {
                                UtilMicro.move(unit, approach);
                                lastSteerMoveFrame = actualFrame;
                            } else {
                                UtilMicro.attack(unitInfo, bestTarget);
                            }
                        }
                    }
                    break;

                case SUPPORT_SQUAD:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    if (supportSquad != null) {
                        Position goal = supportSquad.getSquadCenter() != null
                                ? supportSquad.getSquadCenter()
                                : supportSquad.attack;
                        if (goal != null) {
                            if (myPos.getApproxDistance(goal) <= 320.0) {
                                UtilMicro.attack(unit, goal);
                            } else if (threatMap != null) {
                                if (actualFrame - lastSteerMoveFrame >= STEER_MOVE_COOLDOWN_FRAMES) {
                                    Position steer = threatMap.computeSafeSteering(myPos, goal, true, safelyCloaked, 0.25, 144);
                                    UtilMicro.move(unit, steer != null ? steer : goal);
                                    lastSteerMoveFrame = actualFrame;
                                }
                            } else {
                                UtilMicro.move(unit, goal);
                            }
                        }
                    }
                    break;

                case NAVIGATE_SAFE_PATH:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    if (cachedPath != null && cachedPath.reachable) {
                        Position wp = cachedPath.getLookaheadWaypoint(myPos, 7);
                        if (wp != null && wp.getApproxDistance(myPos) > 48) {
                            if (actualFrame - lastSteerMoveFrame >= STEER_MOVE_COOLDOWN_FRAMES) {
                                UtilMicro.move(unit, wp);
                                lastSteerMoveFrame = actualFrame;
                            }
                            return false;
                        }
                    }
                    if (raidGoal != null) {
                        if (threatMap != null) {
                            if (actualFrame - lastSteerMoveFrame < STEER_MOVE_COOLDOWN_FRAMES) return false;
                            Position steer = threatMap.computeSafeSteering(myPos, raidGoal, true, safelyCloaked, 0.25, 144);
                            if (steer != null) {
                                UtilMicro.move(unit, steer);
                                lastSteerMoveFrame = actualFrame;
                                return false;
                            }
                        }
                        if (raidGoal.getApproxDistance(myPos) >= 32 * 4) UtilMicro.move(unit, raidGoal);
                        else UtilMicro.attack(unit, raidGoal);
                    }
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception WraithAgent");
            e.printStackTrace();
        }
        return false;
    }

    private void navigateSafelyToHome(ThreatMap threatMap, boolean safelyCloaked) {
        Position home = getHomeRepairPosition();
        if (home == null) return;
        Position myPos = unit.getPosition();
        if (myPos.getApproxDistance(home) <= 180) {
            int hp = unit.getHitPoints();
            if (hp >= WraithTactics.REPAIRED_RESUME_THRESHOLD) {
                retreatingForRepair = false;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                return;
            }
            if (myPos.getApproxDistance(home) > 96) {
                UtilMicro.moveExact(unit, home);
            }
            if (atHomeRepairWaitStartFrame < 0 || hp > lastRepairCheckHp) {
                atHomeRepairWaitStartFrame = actualFrame;
                lastRepairCheckHp = hp;
            } else if (actualFrame - atHomeRepairWaitStartFrame >= 24 * 10) {
                // Failsafe: if no SCV/minerals could repair us for 10s, resume operating instead of softlocking
                retreatingForRepair = false;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                repairRetryBlockUntilFrame = actualFrame + 24 * 15;
            }
            return;
        }
        atHomeRepairWaitStartFrame = -1;
        lastRepairCheckHp = -1;
        if (myPos.getApproxDistance(home) <= 280) {
            UtilMicro.moveExact(unit, home);
            return;
        }
        if (threatMap != null) {
            if (cachedHomePath == null || actualFrame - lastHomePathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(myPos);
                TilePosition g = threatMap.toTile(home);
                ThreatMap.SafePathResult path = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), true, safelyCloaked, 5.5, true);
                boolean homeChanged = cachedHomeGoal == null || cachedHomeGoal.getApproxDistance(home) > 160;
                if (ThreatMap.shouldReplacePath(path, homeChanged, actualFrame - lastHomePathFrame)) {
                    cachedHomePath = path;
                    cachedHomeGoal = home;
                    lastHomePathFrame = actualFrame;
                }
            }
            Position wp = cachedHomePath != null ? cachedHomePath.getLookaheadWaypoint(myPos, 7) : null;
            if (wp != null) {
                UtilMicro.move(unit, wp);
                return;
            }
        }
        UtilMicro.move(unit, home);
    }

    private Position getHomeRepairPosition() {
        // Prefer a Command Center that actually has SCVs nearby to repair us
        Position bestCCWithSCVs = null;
        double bestDist = Double.MAX_VALUE;
        Position myPos = unit.getPosition();
        for (Unit cc : getGs().CCs.values()) {
            if (cc == null || !cc.exists()) continue;
            Position ccPos = cc.getPosition();
            boolean hasNearbySCV = getGs().eco.workerMining.keySet().stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getApproxDistance(ccPos) <= 400)
                    || getGs().workerIdle.stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getApproxDistance(ccPos) <= 400);
            if (hasNearbySCV) {
                double d = myPos.getApproxDistance(ccPos);
                if (d < bestDist) {
                    bestDist = d;
                    bestCCWithSCVs = ccPos;
                }
            }
        }
        if (bestCCWithSCVs != null) return bestCCWithSCVs;
        MutablePair<Base, Unit> mainCC = getGs().mainCC;
        if (mainCC != null && mainCC.second != null && mainCC.second.exists()) {
            return mainCC.second.getPosition();
        }
        return getGs().getPlayer().getStartLocation().toPosition();
    }

    private boolean hasNearbyActiveCombatSquad(Position myPos, double radiusPx) {
        if (myPos == null || getGs().sqManager == null || getGs().sqManager.squads == null) return false;
        for (Squad s : getGs().sqManager.squads.values()) {
            if (s == null || s.status == null) continue;
            if (s.status != Squad.Status.ATTACK
                    && s.status != Squad.Status.DEFENSE
                    && s.status != Squad.Status.ADVANCE) {
                continue;
            }
            Position center = s.getSquadCenter();
            if (center != null && countCombatMembers(s) > 0 && center.getApproxDistance(myPos) <= radiusPx) {
                return true;
            }
        }
        return false;
    }

    private Squad findActiveCombatSquadToSupport() {
        if (getGs().sqManager == null || getGs().sqManager.squads == null) return null;
        Squad best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Squad s : getGs().sqManager.squads.values()) {
            if (s == null || s.status == null) continue;
            if (s.status != Squad.Status.ATTACK
                    && s.status != Squad.Status.DEFENSE
                    && s.status != Squad.Status.ADVANCE
                    && s.status != Squad.Status.CONTAIN) {
                continue;
            }
            int combatMembers = countCombatMembers(s);
            if (combatMembers <= 0) continue;
            Position goal = s.getSquadCenter() != null ? s.getSquadCenter() : s.attack;
            if (goal == null) continue;
            int statusPriority = (s.status == Squad.Status.ATTACK || s.status == Squad.Status.DEFENSE) ? 1000 : 0;
            int score = statusPriority + combatMembers;
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    private int countCombatMembers(Squad s) {
        if (s == null || s.members == null || s.members.isEmpty()) return 0;
        int count = 0;
        for (UnitInfo m : s.members) {
            if (m != null && m.unitType != UnitType.Terran_Medic) {
                count++;
            }
        }
        return count;
    }

    private int countNearbyAlliedWraiths(Position pos, double radius) {
        int count = 0;
        for (Agent ag : getGs().mil.agents.values()) {
            if (ag instanceof WraithAgent && ag.myUnit != null && ag.myUnit.exists()) {
                if (ag.myUnit.getPosition().getApproxDistance(pos) <= radius) {
                    count++;
                }
            }
        }
        return Math.max(1, count);
    }

    private void refreshBestHarassGoalAndPath(
            ThreatMap threatMap,
            boolean safelyCloaked,
            boolean cloakResearched,
            int alliedWraithCount) {
        List<Base> candidateBases = getGs().getConfirmedEnemyBases(false);

        if (threatMap != null) {
            Position myPos = unit.getPosition();
            TilePosition startTile = threatMap.toTile(myPos);
            Position bestPoint = null;
            ThreatMap.SafePathResult bestPath = null;
            double bestScore = -Double.MAX_VALUE;
            boolean searchesSpent = false;

            for (Base b : candidateBases) {
                List<Position> raidPoints = threatMap.getMineralLineRaidPoints(b);
                if (raidPoints.isEmpty()) continue;
                double[] threats = new double[raidPoints.size()];
                boolean[] detected = new boolean[raidPoints.size()];
                double[] dists = new double[raidPoints.size()];
                for (int i = 0; i < raidPoints.size(); i++) {
                    Position pt = raidPoints.get(i);
                    threats[i] = threatMap.getAirThreatAtPos(pt);
                    detected[i] = threatMap.isDetectedAtPos(pt);
                    dists[i] = myPos.getApproxDistance(pt);
                }
                int bestPtIdx = WraithTactics.selectBestRaidPointIndex(threats, detected, dists, safelyCloaked);
                Position raidPt = raidPoints.get(bestPtIdx);
                int workersNear = countKnownEnemyWorkersNear(b.getCenter(), 320);
                double mineralThreat = threats[bestPtIdx];
                boolean mineralDetected = detected[bestPtIdx];
                TilePosition goalTile = threatMap.toTile(raidPt);
                ThreatMap.SafePathResult path = threatMap.findSafePath(
                        startTile.getX(), startTile.getY(),
                        goalTile.getX(), goalTile.getY(),
                        true, safelyCloaked, 5.0, true);
                if (path == null) {
                    searchesSpent = true;
                    break;
                }
                double score = WraithTactics.scoreHarassBase(
                        workersNear, mineralThreat, path.totalThreat,
                        dists[bestPtIdx], safelyCloaked, mineralDetected);
                if (score > bestScore) {
                    bestScore = score;
                    bestPoint = raidPt;
                    bestPath = path;
                }
            }

            // Also evaluate isolated enemy Overlords (via enemy memory) as high-value TvZ hunting targets
            UnitInfo bestOverlord = null;
            double bestOvBaseScore = -1e8;
            for (UnitInfo ov : getGs().unitStorage.getEnemyUnitsOfType(UnitType.Zerg_Overlord)) {
                if (ov == null || ov.lastPosition == null || !ov.lastPositionValid) continue;
                double ovThreat = threatMap.getAirThreatAtPos(ov.lastPosition);
                double ovDist = myPos.getApproxDistance(ov.lastPosition);
                double ovScore = WraithTactics.scoreOverlordHuntTarget(ovDist, ovThreat, cloakResearched, alliedWraithCount);
                if (ovScore > bestOvBaseScore) {
                    bestOvBaseScore = ovScore;
                    bestOverlord = ov;
                }
            }
            if (bestOverlord != null && bestOvBaseScore > bestScore) {
                TilePosition goalTile = threatMap.toTile(bestOverlord.lastPosition);
                ThreatMap.SafePathResult ovPath = threatMap.findSafePath(
                        startTile.getX(), startTile.getY(),
                        goalTile.getX(), goalTile.getY(),
                        true, safelyCloaked, 5.0, true);
                if (ovPath == null) {
                    searchesSpent = true;
                } else if (ovPath.reachable) {
                    double effectivePathThreat = safelyCloaked ? ovPath.totalThreat * 0.25 : ovPath.totalThreat;
                    double finalOvScore = bestOvBaseScore - effectivePathThreat * 4.0;
                    if (finalOvScore > bestScore) {
                        bestScore = finalOvScore;
                        bestPoint = bestOverlord.lastPosition;
                        bestPath = ovPath;
                    }
                }
            }

            if (bestPoint != null) {
                cachedGoal = bestPoint;
                cachedPath = bestPath;
                lastPathFrame = actualFrame;
                return;
            }
            if (searchesSpent && cachedGoal != null) return;
        }

        cachedGoal = Util.chooseAttackPosition(unit.getPosition(), true);
        cachedPath = null;
    }

    private int countKnownEnemyWorkersNear(Position center, double radius) {
        int count = 0;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || !e.lastPositionValid || !e.unitType.isWorker()) continue;
            if (e.lastPosition.getApproxDistance(center) <= radius) count++;
        }
        return count;
    }

    private UnitInfo chooseBestTarget(
            Set<UnitInfo> candidates,
            ThreatMap threatMap,
            boolean safelyCloaked,
            boolean enRouteToMineralRaid,
            boolean cloakResearched,
            int alliedWraithCount,
            boolean selfDefenseMode,
            boolean supportingWinningSquad,
            boolean canWinMixedFight) {
        // Check if nearby friendly Wraiths are already focusing a high-value target for 1-volley kills
        Set<UnitInfo> allyFocusTargets = new HashSet<>();
        Position myPos = unit.getPosition();
        for (Agent ag : getGs().mil.agents.values()) {
            if (ag instanceof WraithAgent && ag != this && ag.myUnit != null && ag.myUnit.exists()
                    && ag.attackUnit != null && ag.myUnit.getPosition().getApproxDistance(myPos) <= 224) {
                allyFocusTargets.add(ag.attackUnit);
            }
        }
        UnitInfo chosen = null;
        double maxScore = -10.0; // reject strongly negative suicidal targets
        for (UnitInfo u : candidates) {
            if (u == null || !u.visible || !u.unit.exists()) continue;
            if (u.isUndetected()) continue;
            if (u.unitType == UnitType.Zerg_Larva || u.unitType == UnitType.Zerg_Egg) continue;

            WeaponType weapon = Util.getWeapon(unitInfo, u);
            if (weapon == null || weapon == WeaponType.None) continue;

            double dist = unitInfo.getDistance(u);
            double tileThreat = threatMap != null ? threatMap.getAirThreatAtPos(u.lastPosition) : 0.0;
            boolean tileDetected = threatMap != null && threatMap.isDetectedAtPos(u.lastPosition);
            double score = WraithTactics.scoreWraithTarget(
                    u.unitType, u.health, u.unitType.maxHitPoints(),
                    dist, weapon.maxRange(), tileThreat, tileDetected, safelyCloaked, enRouteToMineralRaid,
                    cloakResearched, alliedWraithCount, supportingWinningSquad, canWinMixedFight);
            if (selfDefenseMode && (u.unitType == UnitType.Zerg_Scourge || Util.canAttack(u, unitInfo))) {
                // Boost actively attacking enemy AA/air threats in a winnable self-defense fight
                score += u.flying ? 24.0 : 14.0;
            }
            if (score > 0.0 && allyFocusTargets.contains(u)
                    && (WraithTactics.isHighValueHarassType(u.unitType) || selfDefenseMode)) {
                score += 8.0;
            }
            if (score > maxScore) {
                maxScore = score;
                chosen = u;
            }
        }
        return chosen;
    }

    private Position findPredictiveStormForFlyer(Position myPos, double velX, double velY) {
        if (myPos == null || getGs().getGame() == null) return null;
        for (Bullet b : getGs().bullets) {
            if (b == null || !b.exists() || b.getType() != BulletType.Psionic_Storm) {
                continue;
            }
            Position bp = b.getPosition();
            if (bp != null && ThreatMap.isPredictiveStormHazard(
                    myPos.getX(), myPos.getY(), velX, velY, bp.getX(), bp.getY(), 108.0)) {
                return bp;
            }
        }
        return null;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this.unit) return true;
        if (!(o instanceof WraithAgent)) return false;
        WraithAgent wraith = (WraithAgent) o;
        return unit.equals(wraith.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit.getID());
    }

    @Override
    public int compareTo(Unit v1) {
        return this.unit.getID() - v1.getID();
    }
}
