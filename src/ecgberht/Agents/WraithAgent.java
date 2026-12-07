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
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.WeaponType;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.Weapon;
import org.openbw.bwapi4j.unit.Wraith;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

public class WraithAgent extends Agent implements Comparable<Unit> {

    private static final int PATH_RECALC_FRAMES = 24;
    private static final int GOAL_RECALC_FRAMES = 36;
    private static final int STEER_MOVE_COOLDOWN_FRAMES = 10;

    public Wraith unit;
    public String name;

    private int lastCloakFrame = -1000;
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
    private int lastHomePathFrame = -100;

    public WraithAgent(Unit unit, String name) {
        super(unit);
        this.unit = (Wraith) unit;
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

            boolean cloakResearched = getGs().getPlayer().hasResearched(TechType.Cloaking_Field);
            boolean isCloaked = unit.isCloaked();
            boolean isDetected = unit.isDetected();
            boolean inDetectorGrid = threatMap != null && threatMap.isDetectedAtPos(myPos);
            boolean safelyCloaked = isCloaked && !isDetected && !inDetectorGrid
                    && unit.getEnergy() > WraithTactics.CLOAK_LOW_ENERGY_RETREAT;

            // Gather nearby enemy targets (both from SimInfo and visible unitStorage within 420px)
            Set<UnitInfo> candidates = new HashSet<>();
            SimInfo mixSim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.MIX);
            if (mixSim != null && mixSim.enemies != null) {
                candidates.addAll(mixSim.enemies);
            }
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e != null && e.visible && e.lastPosition != null && myPos.getDistance(e.lastPosition) <= 450) {
                    candidates.add(e);
                }
            }

            // Detect nearby active (non-fleeing) AA threats that can actually shoot air
            boolean hasNonDetectorAA = false;
            boolean hasVisibleFleeingAAOnly = true;
            boolean sawAnyVisibleAA = false;
            SimInfo airSim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.AIR);
            if (airSim != null && airSim.enemies != null) {
                for (UnitInfo e : airSim.enemies) {
                    if (e == null || !e.visible || !Util.canAttack(e, unitInfo)) continue;
                    double dist = unitInfo.getPredictedDistance(e);
                    int eAirRange = Util.getAttackRange(e, unitInfo);
                    if (dist <= eAirRange + 96) {
                        sawAnyVisibleAA = true;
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
                        }
                    }
                }
            }
            double curAirThreat = threatMap != null ? threatMap.getAirThreatAtPos(myPos) : 0.0;
            // Don't trigger ghost DODGE_AA from stale mobile ThreatMap memory when we have vision and see no AA
            boolean aaThreatActivelyEngaging = sawAnyVisibleAA
                    ? !hasVisibleFleeingAAOnly
                    : (curAirThreat >= 18.0);

            // Evaluate best harass mineral-line raid point on a staggered cadence per unit ID to avoid CPU spikes
            int staggerOffset = Math.abs(unit.getId()) % GOAL_RECALC_FRAMES;
            if (cachedGoal == null || (actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES
                    && (actualFrame % GOAL_RECALC_FRAMES == staggerOffset || actualFrame - lastGoalEvalFrame >= GOAL_RECALC_FRAMES * 2))) {
                refreshBestHarassGoalAndPath(threatMap, safelyCloaked);
                lastGoalEvalFrame = actualFrame;
            } else if (threatMap != null && cachedGoal != null
                    && (cachedPath == null || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES)) {
                TilePosition startTile = threatMap.toTile(myPos);
                TilePosition goalTile = threatMap.toTile(cachedGoal);
                cachedPath = threatMap.findSafePath(startTile.getX(), startTile.getY(),
                        goalTile.getX(), goalTile.getY(), true, safelyCloaked, 5.0, true);
                lastPathFrame = actualFrame;
            }
            Position raidGoal = cachedGoal;
            boolean enRouteToMineralRaid = raidGoal != null && myPos.getDistance(raidGoal) > 240;
            UnitInfo bestTarget = chooseBestTarget(candidates, threatMap, safelyCloaked, enRouteToMineralRaid);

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
            ctx.hasSafeRaidPath = cachedPath != null && cachedPath.reachable;

            if (bestTarget != null) {
                Weapon myWeapon = bestTarget.flying ? unit.getAirWeapon() : unit.getGroundWeapon();
                int wRange = myWeapon != null ? myWeapon.maxRange() : 160;
                ctx.hasValidTarget = true;
                ctx.targetInWeaponRange = unitInfo.getDistance(bestTarget) <= wRange;
                ctx.weaponReady = myWeapon == null || myWeapon.cooldown() == 0;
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
                    unit.decloak();
                    break;

                case DODGE_AA:
                    status = Status.KITE;
                    Position dodgeGoal = bestTarget != null ? bestTarget.lastPosition : raidGoal;
                    if (threatMap != null) {
                        if (actualFrame - lastSteerMoveFrame < STEER_MOVE_COOLDOWN_FRAMES) return false;
                        Position safeStep = threatMap.computeSafeSteering(myPos, dodgeGoal, true, safelyCloaked, 0.05, 96);
                        if (safeStep != null) {
                            UtilMicro.move(unit, safeStep);
                            lastSteerMoveFrame = actualFrame;
                            return false;
                        }
                    }
                    navigateSafelyToHome(threatMap, safelyCloaked);
                    break;

                case ATTACK_TARGET:
                    retreatingForRepair = false;
                    status = Status.COMBAT;
                    attackUnit = bestTarget;
                    if (bestTarget != null) {
                        if (ctx.targetInWeaponRange || safelyCloaked || threatMap == null) {
                            UtilMicro.attack(unitInfo, bestTarget);
                        } else {
                            // Skirt around AA while closing into weapon range
                            if (actualFrame - lastSteerMoveFrame < STEER_MOVE_COOLDOWN_FRAMES) return false;
                            Position approach = threatMap.computeSafeSteering(myPos, bestTarget.lastPosition, true, false, 0.25, 80);
                            if (approach != null) {
                                UtilMicro.move(unit, approach);
                                lastSteerMoveFrame = actualFrame;
                            } else {
                                UtilMicro.attack(unitInfo, bestTarget);
                            }
                        }
                    }
                    break;

                case NAVIGATE_SAFE_PATH:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    if (cachedPath != null && cachedPath.reachable) {
                        Position wp = cachedPath.getLookaheadWaypoint(5);
                        if (wp != null && wp.getDistance(myPos) > 48) {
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
                            Position steer = threatMap.computeSafeSteering(myPos, raidGoal, true, safelyCloaked, 0.25, 96);
                            if (steer != null) {
                                UtilMicro.move(unit, steer);
                                lastSteerMoveFrame = actualFrame;
                                return false;
                            }
                        }
                        if (raidGoal.getDistance(myPos) >= 32 * 4) UtilMicro.move(unit, raidGoal);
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
        if (unit.getPosition().getDistance(home) <= 180) {
            int hp = unit.getHitPoints();
            if (hp >= WraithTactics.REPAIRED_RESUME_THRESHOLD) {
                retreatingForRepair = false;
                atHomeRepairWaitStartFrame = -1;
                lastRepairCheckHp = -1;
                return;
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
        if (threatMap != null) {
            if (cachedHomePath == null || actualFrame - lastHomePathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(unit.getPosition());
                TilePosition g = threatMap.toTile(home);
                cachedHomePath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), true, safelyCloaked, 5.5, true);
                lastHomePathFrame = actualFrame;
            }
            Position wp = cachedHomePath != null ? cachedHomePath.getLookaheadWaypoint(5) : null;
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
        for (org.openbw.bwapi4j.unit.CommandCenter cc : getGs().CCs.values()) {
            if (cc == null || !cc.exists()) continue;
            Position ccPos = cc.getPosition();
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
        MutablePair<Base, Unit> mainCC = getGs().mainCC;
        if (mainCC != null && mainCC.second != null && mainCC.second.exists()) {
            return mainCC.second.getPosition();
        }
        return getGs().getPlayer().getStartLocation().toPosition();
    }

    private void refreshBestHarassGoalAndPath(ThreatMap threatMap, boolean safelyCloaked) {
        List<Base> candidateBases = new ArrayList<>();
        if (getGs().baseManager != null) {
            for (BaseManager.Garrison g : getGs().baseManager.getEnemyBases()) {
                if (g.base != null && !candidateBases.contains(g.base)) {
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
            Position bestPoint = null;
            ThreatMap.SafePathResult bestPath = null;
            double bestScore = -Double.MAX_VALUE;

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
                    dists[i] = myPos.getDistance(pt);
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
                double score = WraithTactics.scoreHarassBase(
                        workersNear, mineralThreat, path.totalThreat,
                        dists[bestPtIdx], safelyCloaked, mineralDetected);
                if (score > bestScore) {
                    bestScore = score;
                    bestPoint = raidPt;
                    bestPath = path;
                }
            }
            if (bestPoint != null) {
                cachedGoal = bestPoint;
                cachedPath = bestPath;
                lastPathFrame = actualFrame;
                return;
            }
        }

        cachedGoal = Util.chooseAttackPosition(unit.getPosition(), true);
        cachedPath = null;
    }

    private int countKnownEnemyWorkersNear(Position center, double radius) {
        int count = 0;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.lastPosition == null || !e.unitType.isWorker()) continue;
            if (e.lastPosition.getDistance(center) <= radius) count++;
        }
        return count;
    }

    private UnitInfo chooseBestTarget(Set<UnitInfo> candidates, ThreatMap threatMap, boolean safelyCloaked, boolean enRouteToMineralRaid) {
        // Check if nearby friendly Wraiths are already focusing a high-value target for 1-volley kills
        Set<UnitInfo> allyFocusTargets = new HashSet<>();
        Position myPos = unit.getPosition();
        for (Agent ag : getGs().mil.agents.values()) {
            if (ag instanceof WraithAgent && ag != this && ag.myUnit != null && ag.myUnit.exists()
                    && ag.attackUnit != null && ag.myUnit.getPosition().getDistance(myPos) <= 224) {
                allyFocusTargets.add(ag.attackUnit);
            }
        }
        UnitInfo chosen = null;
        double maxScore = -10.0; // reject strongly negative suicidal targets
        for (UnitInfo u : candidates) {
            if (u == null || !u.visible || !u.unit.exists()) continue;
            if ((u.unit.isCloaked() || u.burrowed) && !u.unit.isDetected()) continue;
            if (u.unitType == UnitType.Zerg_Larva || u.unitType == UnitType.Zerg_Egg) continue;

            WeaponType weapon = Util.getWeapon(unitInfo, u);
            if (weapon == null || weapon == WeaponType.None) continue;

            double dist = unitInfo.getDistance(u);
            double tileThreat = threatMap != null ? threatMap.getAirThreatAtPos(u.lastPosition) : 0.0;
            boolean tileDetected = threatMap != null && threatMap.isDetectedAtPos(u.lastPosition);
            double score = WraithTactics.scoreWraithTarget(
                    u.unitType, u.health, u.unitType.maxHitPoints(),
                    dist, weapon.maxRange(), tileThreat, tileDetected, safelyCloaked, enRouteToMineralRaid);
            if (score > 0.0 && allyFocusTargets.contains(u) && WraithTactics.isHighValueHarassType(u.unitType)) {
                score += 8.0;
            }
            if (score > maxScore) {
                maxScore = score;
                chosen = u;
            }
        }
        return chosen;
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
        return Objects.hash(unit.getId());
    }

    @Override
    public int compareTo(Unit v1) {
        return this.unit.getId() - v1.getId();
    }
}
