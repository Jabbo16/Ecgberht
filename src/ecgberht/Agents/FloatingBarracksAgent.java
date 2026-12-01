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

    public Barracks unit;
    private boolean mapClearedAfterLift = false;
    private boolean retreatingForRepair = false;
    private int atHomeWaitStartFrame = -1;
    private int lastRepairHp = -1;
    private int repairBlockUntilFrame = -1000;
    private ThreatMap.SafePathResult cachedPath = null;
    private Position cachedGoal = null;
    private int lastPathFrame = -100;

    public FloatingBarracksAgent(Barracks unit) {
        super(unit);
        this.unit = unit;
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
                mapClearedAfterLift = true;
            }

            ThreatMap threatMap = getGs().threatMap;
            Position myPos = unit.getPosition();

            Position tankSpotTarget = findTankSpotPosition();
            Position scoutTarget = tankSpotTarget == null ? findScoutPosition() : null;

            FloatingBarracksTactics.FloatingContext ctx = new FloatingBarracksTactics.FloatingContext();
            ctx.isFlying = flying;
            ctx.hp = unit.getHitPoints();
            ctx.retreatingForRepair = retreatingForRepair;
            ctx.currentTileAirThreat = threatMap != null ? threatMap.getAirThreatAtPos(myPos) : 0.0;
            ctx.hasTankPushToSpot = tankSpotTarget != null;
            ctx.hasScoutTarget = scoutTarget != null;

            FloatingBarracksTactics.FloatingAction action = FloatingBarracksTactics.decideAction(ctx);
            if (action == FloatingBarracksTactics.FloatingAction.RETREAT_REPAIR && actualFrame < repairBlockUntilFrame) {
                retreatingForRepair = false;
                action = tankSpotTarget != null
                        ? FloatingBarracksTactics.FloatingAction.SPOT_FOR_TANKS
                        : (scoutTarget != null ? FloatingBarracksTactics.FloatingAction.SCOUT_ENEMY : FloatingBarracksTactics.FloatingAction.HOLD_HOME);
            }

            switch (action) {
                case LIFT_OFF:
                    status = Status.IDLE;
                    if (!unit.isTraining()) {
                        TilePosition oldTile = unit.getTilePosition();
                        if (unit.lift()) {
                            getGs().map.updateMap(oldTile, UnitType.Terran_Barracks, true);
                            getGs().testMap = getGs().map.clone();
                            mapClearedAfterLift = true;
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
                    Position dodgeGoal = tankSpotTarget != null ? tankSpotTarget : getHomeRepairPosition();
                    if (threatMap != null) {
                        Position safe = threatMap.computeSafeSteering(myPos, dodgeGoal, true, false, 0.04, 96);
                        if (safe != null) {
                            moveFlying(safe);
                            return false;
                        }
                    }
                    navigateHomeForRepair(threatMap);
                    break;

                case SPOT_FOR_TANKS:
                    retreatingForRepair = false;
                    status = Status.ATTACK;
                    navigateSafelyTo(threatMap, tankSpotTarget, false);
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

    private Position findTankSpotPosition() {
        Squad bestTankSquad = null;
        int maxTanks = 0;
        Position bestTankCenter = null;
        for (Squad s : getGs().sqManager.squads.values()) {
            if (s == null || s.members.isEmpty()) continue;
            if (s.status == Squad.Status.IDLE && !getGs().mil.defense) continue;
            int tankCount = 0;
            long sumX = 0, sumY = 0;
            for (UnitInfo m : s.members) {
                if (m != null && m.unit instanceof SiegeTank && m.unit.exists()) {
                    tankCount++;
                    sumX += m.position.getX();
                    sumY += m.position.getY();
                }
            }
            if (tankCount > maxTanks) {
                maxTanks = tankCount;
                bestTankSquad = s;
                bestTankCenter = new Position((int) (sumX / tankCount), (int) (sumY / tankCount));
            }
        }
        if (bestTankSquad == null || bestTankCenter == null) return null;
        Position aim = bestTankSquad.attack != null ? bestTankSquad.attack : bestTankCenter;
        double dx = aim.getX() - bestTankCenter.getX();
        double dy = aim.getY() - bestTankCenter.getY();
        double len = Math.sqrt(dx * dx + dy * dy);
        if (len <= 1.0) return bestTankCenter;
        return Util.cropPosition(new Position(
                (int) Math.round(bestTankCenter.getX() + (dx / len) * 160.0),
                (int) Math.round(bestTankCenter.getY() + (dy / len) * 160.0)));
    }

    private Position findScoutPosition() {
        if (getGs().baseManager == null) return null;
        List<BaseManager.Garrison> bases = getGs().baseManager.getScoutingBasesSorted();
        if (bases.isEmpty()) return null;
        BaseManager.Garrison target = bases.get(0);
        Position pos = target.tile.toPosition();
        if (getGs().getGame().getBWMap().isVisible(target.tile) || unit.getPosition().getDistance(pos) < 260) {
            target.lastFrameVisible = actualFrame;
            if (bases.size() > 1) {
                pos = bases.get(1).tile.toPosition();
            }
        }
        return pos;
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
                Position wp = cachedPath.getLookaheadWaypoint(5);
                if (wp != null && wp.getDistance(myPos) > 48) {
                    moveFlying(wp);
                    return;
                }
            }
        }
        moveFlying(goal);
    }

    private void navigateHomeForRepair(ThreatMap threatMap) {
        Position home = getHomeRepairPosition();
        if (home == null) return;
        if (unit.getPosition().getDistance(home) <= 200) {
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
            } else if (actualFrame - atHomeWaitStartFrame >= 24 * 12) {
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
        if (target == null || !getGs().getGame().getBWMap().isValidPosition(target)) return;
        Position currentTarget = unit.getOrderTargetPosition();
        if (currentTarget != null && currentTarget.toTilePosition().equals(target.toTilePosition())) return;
        unit.move(target);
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
