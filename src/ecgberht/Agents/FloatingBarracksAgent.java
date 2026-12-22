package ecgberht.Agents;

import bwem.Base;
import ecgberht.BaseManager;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.CommandCenter;
import org.openbw.bwapi4j.unit.SiegeTank;
import org.openbw.bwapi4j.unit.Unit;

import java.util.List;
import java.util.Objects;

import static ecgberht.Ecgberht.getGs;

/**
 * Floating Barracks spotter & scout agent for Mech strategies (FullMech, MechGreedyFE).
 * Grants high-ground & range-12 vision for Siege Tanks without spending Comsat scans,
 * scouts unvisited bases when idle, and retreats home for SCV repair when damaged.
 */
public class FloatingBarracksAgent extends Agent implements Comparable<Unit> {

    private static final int PATH_RECALC_FRAMES = 24;
    private static final int MOVE_COOLDOWN_FRAMES = 24;
    private static final int URGENT_EVADE_COOLDOWN_FRAMES = 12;
    private static final int SAME_TARGET_REISSUE_FRAMES = 72;

    public Barracks unit;
    private boolean mapClearedAfterLift = false;
    private TilePosition pendingLiftTile = null;
    private boolean retreatingForRepair = false;
    private int atHomeWaitStartFrame = -1;
    private int lastRepairHp = -1;
    private int repairBlockUntilFrame = -1000;
    private ThreatMap.SafePathResult cachedPath = null;
    private Position cachedGoal = null;
    private int lastPathFrame = -100;
    private Position lastTankAnchor = null;
    private int lastMoveCommandFrame = -100;
    private Position lastMoveTarget = null;

    public FloatingBarracksAgent(Barracks unit) {
        super(unit);
        this.unit = unit;
    }

    public boolean isWaitingForRepair() {
        return retreatingForRepair || status == Status.RETREAT || status == Status.IDLE;
    }

    @Override
    public boolean runAgent() {
        try {
            if (unit == null || !unit.exists()) return true;
            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            if (frameLastOrder == actualFrame) return false;

            boolean flying = unit.isFlying();
            if (flying && !mapClearedAfterLift) {
                if (pendingLiftTile != null) {
                    getGs().map.updateMap(pendingLiftTile, UnitType.Terran_Barracks, true);
                    getGs().testMap = getGs().map.clone();
                    pendingLiftTile = null;
                }
                mapClearedAfterLift = true;
            }

            ThreatMap threatMap = getGs().threatMap;
            Position myPos = unit.getPosition();

            Position tankSpotTarget = findTankSpotPosition(threatMap);
            Position scoutTarget = (tankSpotTarget == null || getGs().enemyMainBase == null)
                    ? findScoutPosition(threatMap) : null;

            FloatingBarracksTactics.FloatingContext ctx = new FloatingBarracksTactics.FloatingContext();
            boolean canRepairAtHome = !ecgberht.Util.ScenarioDetector.shouldDisableRepairRetreat(
                    Util.countUnitTypeSelf(UnitType.Terran_SCV));
            ctx.isFlying = flying;
            ctx.hp = unit.getHitPoints();
            ctx.retreatingForRepair = retreatingForRepair;
            ctx.allowRepairRetreat = canRepairAtHome && actualFrame >= repairBlockUntilFrame;
            ctx.currentTileAirThreat = threatMap != null ? threatMap.getAirThreatAtPos(myPos) : 0.0;
            ctx.predictiveAirThreat = threatMap != null
                    ? threatMap.getPredictiveAirThreat(myPos, unit.getVelocityX(), unit.getVelocityY(), false) : 0.0;
            ctx.underAttack = unit.isUnderAttack();
            ctx.abortLiftForDefense = getGs().mil.defense;
            ctx.hasTankPushToSpot = tankSpotTarget != null;
            ctx.hasScoutTarget = scoutTarget != null;

            FloatingBarracksTactics.FloatingAction action = FloatingBarracksTactics.decideAction(ctx);
            if (!ctx.allowRepairRetreat) retreatingForRepair = false;

            switch (action) {
                case LIFT_OFF:
                    status = Status.IDLE;
                    if (!unit.isTraining()) {
                        TilePosition oldTile = unit.getTilePosition();
                        if (unit.lift()) {
                            pendingLiftTile = oldTile;
                        }
                    }
                    break;

                case RETREAT_REPAIR:
                    retreatingForRepair = true;
                    status = Status.RETREAT;
                    navigateHomeForRepair(threatMap);
                    break;

                case EVADE_AA:
                    status = Status.KITE;
                    Position fallbackAnchor = lastTankAnchor != null ? lastTankAnchor : getHomeRepairPosition();
                    if (threatMap != null) {
                        Position safe = threatMap.computeSafeSteering(myPos, fallbackAnchor, true, false, 0.08, 160);
                        if (safe != null) {
                            moveFlying(safe, true);
                            return false;
                        }
                    }
                    if (fallbackAnchor != null) moveFlying(fallbackAnchor, true);
                    else navigateHomeForRepair(threatMap);
                    break;

                case SPOT_FOR_TANKS:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    if (tankSpotTarget != null) {
                        double spotThreat = threatMap != null ? threatMap.getAirThreatAtPos(tankSpotTarget) : 0.0;
                        boolean directSafe = spotThreat < FloatingBarracksTactics.EVADE_AA_THREAT_THRESHOLD
                                && ctx.currentTileAirThreat < FloatingBarracksTactics.EVADE_AA_THREAT_THRESHOLD;
                        if (myPos.getDistance(tankSpotTarget) <= 640 && directSafe) {
                            if (myPos.getDistance(tankSpotTarget) > 48) {
                                moveFlying(tankSpotTarget);
                            }
                        } else {
                            navigateSafelyTo(threatMap, tankSpotTarget, false);
                        }
                    }
                    break;

                case SCOUT_ENEMY:
                    retreatingForRepair = false;
                    status = Status.SCOUT;
                    navigateSafelyTo(threatMap, scoutTarget, true);
                    break;

                case HOLD_HOME:
                    retreatingForRepair = false;
                    status = Status.IDLE;
                    Position home = getHomeRepairPosition();
                    if (home != null && myPos.getDistance(home) > 260) {
                        navigateSafelyTo(threatMap, home, false);
                    }
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception FloatingBarracksAgent");
            e.printStackTrace();
            return false;
        }
    }

    private Position findTankSpotPosition(ThreatMap threatMap) {
        Squad bestTankSquad = null;
        int bestScore = -1;
        java.util.List<UnitInfo> bestTanks = null;
        boolean bestHasSieged = false;

        for (Squad s : getGs().sqManager.squads.values()) {
            if (s == null || s.members.isEmpty()) continue;
            java.util.List<UnitInfo> tanks = new java.util.ArrayList<>();
            boolean hasSieged = false;
            for (UnitInfo m : s.members) {
                if (m != null && m.unit instanceof SiegeTank && m.unit.exists()) {
                    tanks.add(m);
                    if (((SiegeTank) m.unit).isSieged()) hasSieged = true;
                }
            }
            if (tanks.isEmpty()) continue;
            // Follow Tank army in ALL statuses, strongly prioritizing active combat/push/defense squads
            int score = FloatingBarracksTactics.scoreTankSquadForSpotting(
                    tanks.size(), hasSieged, s.status != Squad.Status.IDLE);
            if (score > bestScore) {
                bestScore = score;
                bestTankSquad = s;
                bestTanks = tanks;
                bestHasSieged = hasSieged;
            }
        }
        if (bestTankSquad == null || bestTanks == null || bestTanks.isEmpty()) {
            lastTankAnchor = null;
            return null;
        }

        // Determine outward facing aim direction for vision
        Position aim = null;
        if (bestTankSquad.status != Squad.Status.IDLE && bestTankSquad.attack != null) {
            aim = bestTankSquad.attack;
        } else if (getGs().enemyMainBase != null) {
            aim = getGs().enemyMainBase.getCenter();
        } else if (getGs().mapCenter != null) {
            aim = getGs().mapCenter;
        }

        // Anchor on the frontmost sieged tanks (or frontmost tanks overall) toward the aim point
        java.util.List<UnitInfo> anchorPool = new java.util.ArrayList<>();
        if (bestHasSieged) {
            for (UnitInfo t : bestTanks) {
                if (((SiegeTank) t.unit).isSieged()) anchorPool.add(t);
            }
        }
        if (anchorPool.isEmpty()) anchorPool.addAll(bestTanks);

        if (aim != null) {
            final Position aimRef = aim;
            anchorPool.sort(java.util.Comparator.comparingDouble(t -> t.position.getDistance(aimRef)));
        }
        int vanguardCount = Math.min(3, anchorPool.size());
        long sumX = 0, sumY = 0;
        for (int i = 0; i < vanguardCount; i++) {
            sumX += anchorPool.get(i).position.getX();
            sumY += anchorPool.get(i).position.getY();
        }
        Position frontAnchor = new Position((int) (sumX / vanguardCount), (int) (sumY / vanguardCount));
        lastTankAnchor = frontAnchor;

        if (aim == null || frontAnchor.getDistance(aim) < 64) {
            Position home = getHomeRepairPosition();
            if (home != null && frontAnchor.getDistance(home) > 32) {
                // Face outward away from our base
                aim = Util.cropPosition(new Position(
                        frontAnchor.getX() + (frontAnchor.getX() - home.getX()),
                        frontAnchor.getY() + (frontAnchor.getY() - home.getY())));
            } else {
                aim = getGs().mapCenter != null ? getGs().mapCenter : frontAnchor;
            }
        }

        // Look for any fogged or high-ground enemy static defense / sieged tank / lurker in extended siege range (<= 448px)
        Position foggedThreatPos = null;
        double bestThreatDist = Double.MAX_VALUE;
        int anchorHeight = getGs().getGame().getBWMap().isValidPosition(frontAnchor.toTilePosition())
                ? getGs().getGame().getBWMap().getGroundHeight(frontAnchor.toTilePosition()) : 0;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.flying || e.lastPosition == null || !e.lastPositionValid) continue;
            boolean isKeySiegeTarget = Util.isStaticDefense(e.unitType)
                    || e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    || e.unitType == UnitType.Terran_Siege_Tank_Tank_Mode
                    || e.unitType == UnitType.Zerg_Lurker
                    || e.unitType == UnitType.Protoss_Dragoon
                    || e.unitType == UnitType.Protoss_Reaver
                    || e.unitType == UnitType.Terran_Goliath
                    || e.unitType == UnitType.Protoss_High_Templar;
            if (!isKeySiegeTarget) continue;
            if (!e.unitType.isBuilding() && !e.visible && actualFrame - e.lastVisibleFrame > 24 * 15) continue;
            double d = frontAnchor.getDistance(e.lastPosition);
            if (d > 448.0) continue;
            boolean higherGround = e.lastTileposition != null
                    && getGs().getGame().getBWMap().isValidPosition(e.lastTileposition)
                    && getGs().getGame().getBWMap().getGroundHeight(e.lastTileposition) > anchorHeight;
            if (!e.visible || higherGround || d > FloatingBarracksTactics.SIEGE_TANK_SIGHT_RANGE_PX - 16) {
                if (d < bestThreatDist) {
                    bestThreatDist = d;
                    foggedThreatPos = e.lastPosition;
                }
            }
        }

        double frontAaThreat = threatMap != null
                ? threatMap.getAirThreatAtPos(foggedThreatPos != null ? foggedThreatPos : frontAnchor)
                : 0.0;
        int[] spot = FloatingBarracksTactics.computeTankSpotPosition(
                frontAnchor.getX(),
                frontAnchor.getY(),
                aim.getX(),
                aim.getY(),
                bestHasSieged,
                bestTankSquad.status == Squad.Status.REGROUP,
                bestTankSquad.status == Squad.Status.IDLE,
                foggedThreatPos != null,
                foggedThreatPos != null ? foggedThreatPos.getX() : 0,
                foggedThreatPos != null ? foggedThreatPos.getY() : 0,
                frontAaThreat,
                unit.getHitPoints());
        Position spotPos = Util.cropPosition(new Position(spot[0], spot[1]));
        if (threatMap != null) {
            double spotAa = threatMap.getAirThreatAtPos(spotPos);
            if (spotAa >= FloatingBarracksTactics.EVADE_AA_THREAT_THRESHOLD && unit.getHitPoints() < 800) {
                int[] pulledBack = FloatingBarracksTactics.computeTankSpotPosition(
                        frontAnchor.getX(), frontAnchor.getY(), aim.getX(), aim.getY(),
                        bestHasSieged, bestTankSquad.status == Squad.Status.REGROUP,
                        bestTankSquad.status == Squad.Status.IDLE, foggedThreatPos != null,
                        foggedThreatPos != null ? foggedThreatPos.getX() : 0,
                        foggedThreatPos != null ? foggedThreatPos.getY() : 0,
                        spotAa, unit.getHitPoints());
                spotPos = Util.cropPosition(new Position(pulledBack[0], pulledBack[1]));
            }
        }
        return spotPos;
    }

    private Position findScoutPosition(ThreatMap threatMap) {
        if (getGs().baseManager == null) return null;
        List<BaseManager.Garrison> bases = getGs().baseManager.getScoutingBasesSorted();
        if (bases.isEmpty()) return null;
        for (BaseManager.Garrison target : bases) {
            Position pos = target.tile.toPosition();
            if (threatMap != null && threatMap.getAirThreatAtPos(pos) >= FloatingBarracksTactics.EVADE_AA_THREAT_THRESHOLD) {
                continue;
            }
            if (getGs().getGame().getBWMap().isVisible(target.tile) || unit.getPosition().getDistance(pos) < 260) {
                target.lastFrameVisible = actualFrame;
                continue;
            }
            return pos;
        }
        return null;
    }

    private void navigateSafelyTo(ThreatMap threatMap, Position goal, boolean preferEdges) {
        if (goal == null) return;
        Position myPos = unit.getPosition();
        if (myPos.getDistance(goal) <= 96) return;
        if (threatMap != null) {
            boolean goalChanged = cachedGoal == null || cachedGoal.getDistance(goal) > 160;
            if (cachedPath == null || goalChanged || actualFrame - lastPathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(myPos);
                TilePosition g = threatMap.toTile(goal);
                cachedPath = threatMap.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), true, false, 5.0, preferEdges);
                cachedGoal = goal;
                lastPathFrame = actualFrame;
            }
            if (cachedPath != null && cachedPath.reachable) {
                Position wp = cachedPath.getLookaheadWaypoint(myPos, 5);
                if (wp != null && wp.getDistance(myPos) > 48) {
                    moveFlying(wp);
                    return;
                }
            }
        }
        moveFlying(goal);
    }

    private Position findWalkableRepairHoverPos(Position home) {
        if (home == null) return null;
        org.openbw.bwapi4j.BWMap bwMap = getGs().getGame().getBWMap();
        if (bwMap.isValidPosition(home) && bwMap.isWalkable(home.toWalkPosition())) return home;
        TilePosition baseTile = home.toTilePosition();
        for (int r = 1; r <= 5; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    if (Math.abs(dx) != r && Math.abs(dy) != r) continue;
                    TilePosition tp = new TilePosition(baseTile.getX() + dx, baseTile.getY() + dy);
                    Position p = new Position(tp.getX() * 32 + 16, tp.getY() * 32 + 16);
                    if (bwMap.isValidPosition(p) && bwMap.isWalkable(p.toWalkPosition())) {
                        return p;
                    }
                }
            }
        }
        return home;
    }

    private void navigateHomeForRepair(ThreatMap threatMap) {
        Position home = findWalkableRepairHoverPos(getHomeRepairPosition());
        if (home == null) return;
        double distHome = unit.getPosition().getDistance(home);
        if (distHome <= 200) {
            if (distHome > 64) {
                moveFlying(home);
            } else if (Math.hypot(unit.getVelocityX(), unit.getVelocityY()) > 0.3
                    && actualFrame - lastMoveCommandFrame >= URGENT_EVADE_COOLDOWN_FRAMES
                    && ecgberht.Util.UnitCommands.move(unit, home)) {
                lastMoveCommandFrame = actualFrame;
            }
            int hp = unit.getHitPoints();
            if (hp >= FloatingBarracksTactics.REPAIRED_RESUME_THRESHOLD) {
                retreatingForRepair = false;
                atHomeWaitStartFrame = -1;
                lastRepairHp = -1;
                return;
            }
            if (atHomeWaitStartFrame < 0 || hp > lastRepairHp) {
                atHomeWaitStartFrame = actualFrame;
                lastRepairHp = hp;
            } else if (actualFrame - atHomeWaitStartFrame >= 24 * 16) {
                retreatingForRepair = false;
                atHomeWaitStartFrame = -1;
                lastRepairHp = -1;
                repairBlockUntilFrame = actualFrame + 24 * 15;
            }
            return;
        }
        atHomeWaitStartFrame = -1;
        lastRepairHp = -1;
        navigateSafelyTo(threatMap, home, false);
    }

    private Position getHomeRepairPosition() {
        Position myPos = unit.getPosition();
        Position bestCC = null;
        double bestDist = Double.MAX_VALUE;
        for (CommandCenter cc : getGs().CCs.values()) {
            if (cc == null || !cc.exists()) continue;
            Position ccPos = cc.getPosition();
            boolean hasSCV = getGs().eco.workerMining.keySet().stream()
                    .anyMatch(w -> w != null && w.exists() && w.getPosition().getDistance(ccPos) <= 400);
            if (hasSCV) {
                double d = myPos.getDistance(ccPos);
                if (d < bestDist) {
                    bestDist = d;
                    bestCC = ccPos;
                }
            }
        }
        if (bestCC != null) return bestCC;
        MutablePair<Base, Unit> mainCC = getGs().mainCC;
        if (mainCC != null && mainCC.second != null && mainCC.second.exists()) {
            return mainCC.second.getPosition();
        }
        return getGs().getPlayer().getStartLocation().toPosition();
    }

    private void moveFlying(Position target) {
        moveFlying(target, false);
    }

    private void moveFlying(Position target, boolean urgent) {
        if (target == null || !getGs().getGame().getBWMap().isValidPosition(target)) return;
        int cooldown = urgent ? URGENT_EVADE_COOLDOWN_FRAMES : MOVE_COOLDOWN_FRAMES;
        if (lastMoveTarget != null) {
            double dist = lastMoveTarget.getDistance(target);
            if (dist <= 48 && unit.getOrder() == org.openbw.bwapi4j.type.Order.Move
                    && actualFrame - lastMoveCommandFrame < SAME_TARGET_REISSUE_FRAMES) {
                return;
            }
            if (actualFrame - lastMoveCommandFrame < cooldown && dist <= 160) {
                return;
            }
        }
        Position currentTarget = unit.getOrderTargetPosition();
        if (currentTarget != null && currentTarget.getDistance(target) <= 48) return;
        if (ecgberht.Util.UnitCommands.move(unit, target)) {
            lastMoveCommandFrame = actualFrame;
            lastMoveTarget = target;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == this || o == this.unit) return true;
        if (!(o instanceof FloatingBarracksAgent)) return false;
        FloatingBarracksAgent other = (FloatingBarracksAgent) o;
        return unit.equals(other.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit.getId());
    }

    @Override
    public int compareTo(Unit other) {
        return this.unit.getId() - other.getId();
    }
}
