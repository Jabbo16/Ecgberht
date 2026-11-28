package ecgberht.Util;

import bwem.Area;
import ecgberht.UnitInfo;
import ecgberht.bweb.BWEB;
import ecgberht.bweb.Wall;
import org.openbw.bwapi4j.BWMap;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.WalkPosition;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.WeaponType;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

public class UtilMicro {

    // workerId -> {lastCheckFrame, lastX, lastY, stuckUntilFrame}
    private static final Map<Integer, int[]> workerProgress = new HashMap<>();
    // workerId -> frame until which mineral walk order is expected to be active
    private static final Map<Integer, Integer> mineralWalkTimers = new HashMap<>();

    public static void resetStaticState() {
        workerProgress.clear();
        mineralWalkTimers.clear();
    }

    public static boolean isMineralWalking(Worker w) {
        if (w == null || !w.exists()) return false;
        Integer until = mineralWalkTimers.get(w.getId());
        if (until == null || until < getGs().frameCount) return false;
        return w.getOrder() == Order.MoveToMinerals || getGs().frameCount - w.getLastCommandFrame() <= 6;
    }

    public static boolean shouldMineralWalkNow(Worker scv, Position target) {
        if (scv == null || !scv.exists() || target == null) return false;
        if (scv.isCarryingMinerals() || scv.isCarryingGas()) return false;
        Position scvPos = scv.getPosition();
        if (scvPos.getDistance(target) <= 96.0) return false;
        boolean stuck = isWorkerStuck(scv);
        Wall crossingWall = findCrossingWall(scvPos, target);
        return findMineralWalkTarget(scv, target, crossingWall, stuck) != null;
    }

    public static boolean moveSCV(Worker scv, Position target) {
        if (scv == null || !scv.exists() || target == null) return false;
        BWMap bwMap = getGs().getGame().getBWMap();
        if (!bwMap.isValidPosition(target)) return false;
        int frame = getGs().frameCount;
        if (frame == scv.getLastCommandFrame()) return true;

        boolean stuck = isWorkerStuck(scv);
        Position scvPos = scv.getPosition();
        double distToTarget = scvPos.getDistance(target);

        if (!scv.isCarryingMinerals() && !scv.isCarryingGas() && distToTarget > 96.0) {
            Wall crossingWall = findCrossingWall(scvPos, target);
            MineralPatch mineral = findMineralWalkTarget(scv, target, crossingWall, stuck);
            if (mineral != null) {
                mineralWalkTimers.put(scv.getId(), frame + 24);
                if (scv.getOrder() == Order.MoveToMinerals && mineral.equals(scv.getTargetUnit())) {
                    return true;
                }
                if (scv.gather(mineral, false)) {
                    return true;
                }
            }
        }

        mineralWalkTimers.remove(scv.getId());
        Position targetPos = scv.getTargetPosition();
        if (!stuck && scv.getOrder() == Order.Move
                && (target.equals(targetPos) || (targetPos != null && target.toTilePosition().equals(targetPos.toTilePosition())))) {
            return true;
        }
        return scv.move(target);
    }

    private static boolean isWorkerStuck(Worker scv) {
        int frame = getGs().frameCount;
        Position pos = scv.getPosition();
        int id = scv.getId();
        int[] state = workerProgress.get(id);
        if (state == null || frame < state[0] || frame - state[0] > 96) {
            workerProgress.put(id, new int[]{frame, pos.getX(), pos.getY(), 0});
            return false;
        }
        if (frame - state[0] >= 18) {
            int dx = pos.getX() - state[1];
            int dy = pos.getY() - state[2];
            if (dx * dx + dy * dy < 12 * 12) {
                state[3] = frame + 48;
            }
            state[0] = frame;
            state[1] = pos.getX();
            state[2] = pos.getY();
        }
        return frame <= state[3];
    }

    private static Area getAreaSafe(Position pos) {
        if (pos == null || getGs().bwem == null) return null;
        TilePosition tp = pos.toTilePosition();
        if (!getGs().getGame().getBWMap().isValidPosition(tp)) return null;
        Area a = getGs().bwem.getMap().getArea(tp);
        if (a == null) a = getGs().bwem.getMap().getNearestArea(tp);
        return a;
    }

    private static boolean isWallActive(Wall w) {
        if (w == null || !w.isValid() || w.getCentroid() == null || w.getArea() == null) return false;
        for (TilePosition t : w.getLargeDisplays().keySet()) {
            if (BWEB.isUsed(t, 1, 1) != null) return true;
        }
        for (TilePosition t : w.getMediumDisplays().keySet()) {
            if (BWEB.isUsed(t, 1, 1) != null) return true;
        }
        for (TilePosition t : w.getSmallDisplays().keySet()) {
            if (BWEB.isUsed(t, 1, 1) != null) return true;
        }
        return false;
    }

    private static Wall findCrossingWall(Position scvPos, Position targetPos) {
        Area scvArea = getAreaSafe(scvPos);
        Area targetArea = getAreaSafe(targetPos);
        Wall best = null;
        double bestDist = Double.MAX_VALUE;
        for (Wall w : Wall.Walls.getWalls()) {
            if (!isWallActive(w)) continue;
            double distToWall = scvPos.getDistance(w.getCentroid());
            boolean crossing = scvArea != null && targetArea != null && !scvArea.equals(targetArea)
                    && (scvArea.equals(w.getArea()) || targetArea.equals(w.getArea()));
            if ((crossing && distToWall <= 420.0) || distToWall <= 192.0) {
                if (distToWall < bestDist) {
                    bestDist = distToWall;
                    best = w;
                }
            }
        }
        return best;
    }

    private static boolean isTerrainClearForMineralWalk(Position from, Position to, double maxDist) {
        BWMap bwMap = getGs().getGame().getBWMap();
        double totalDist = from.getDistance(to);
        if (totalDist < 1.0) return true;
        double checkDist = Math.min(totalDist, maxDist);
        int steps = Math.max(1, (int) (checkDist / 16.0));
        double dx = (to.getX() - from.getX()) / totalDist;
        double dy = (to.getY() - from.getY()) / totalDist;
        int blockedSamples = 0;
        for (int i = 1; i <= steps; i++) {
            double d = (checkDist * i) / steps;
            int x = (int) Math.round(from.getX() + dx * d);
            int y = (int) Math.round(from.getY() + dy * d);
            Position p = new Position(x, y);
            if (!bwMap.isValidPosition(p)) return false;
            WalkPosition wp = p.toWalkPosition();
            if (!bwMap.isWalkable(wp)) {
                blockedSamples++;
                if (blockedSamples > 1) return false;
            }
        }
        return true;
    }

    private static MineralPatch findMineralWalkTarget(Worker scv, Position target, Wall crossingWall, boolean stuck) {
        Position scvPos = scv.getPosition();
        double distPT = scvPos.getDistance(target);
        if (distPT <= 96.0) return null;

        double vPTx = (target.getX() - scvPos.getX()) / distPT;
        double vPTy = (target.getY() - scvPos.getY()) / distPT;

        Area targetArea = getAreaSafe(target);
        Area wallArea = crossingWall != null ? crossingWall.getArea() : null;
        Position wallCentroid = crossingWall != null ? crossingWall.getCentroid() : null;
        boolean targetInsideWall = wallArea != null && targetArea != null && targetArea.equals(wallArea);
        double distToWall = wallCentroid != null ? scvPos.getDistance(wallCentroid) : Double.MAX_VALUE;
        double vPWx = 0.0, vPWy = 0.0;
        if (wallCentroid != null && distToWall > 1.0) {
            vPWx = (wallCentroid.getX() - scvPos.getX()) / distToWall;
            vPWy = (wallCentroid.getY() - scvPos.getY()) / distToWall;
        }

        Unit currentTarget = scv.getOrder() == Order.MoveToMinerals ? scv.getTargetUnit() : null;
        MineralPatch best = null;
        double bestScore = -Double.MAX_VALUE;

        for (MineralPatch m : getGs().getGame().getMineralPatches()) {
            if (m == null || !m.exists() || !m.isVisible()) continue;
            Position mPos = m.getPosition();
            double distPM = scvPos.getDistance(mPos);
            // Stop mineral-walking before getting close enough to start harvesting
            if (distPM <= 80.0) continue;

            double vPMx = (mPos.getX() - scvPos.getX()) / distPM;
            double vPMy = (mPos.getY() - scvPos.getY()) / distPM;
            double cosTarget = vPTx * vPMx + vPTy * vPMy;

            if (crossingWall != null && wallArea != null && targetArea != null) {
                Area mArea = getAreaSafe(mPos);
                if (mArea == null) continue;
                boolean mineralInsideWall = mArea.equals(wallArea);
                if (mineralInsideWall != targetInsideWall) continue;

                double cosWall = vPWx * vPMx + vPWy * vPMy;
                if (cosTarget < 0.05 && !(distToWall <= 220.0 && cosWall >= 0.35)) continue;

                int groundDist = Util.getGroundDistance(scvPos, mPos);
                if (groundDist == Integer.MAX_VALUE || groundDist > distPM * 1.55) continue;
                if (!isTerrainClearForMineralWalk(scvPos, mPos, Math.min(distPM - 32.0, 192.0))) continue;

                double score = cosTarget + (distToWall <= 220.0 ? 0.35 * cosWall : 0.0);
                if (m.equals(currentTarget)) score += 0.08;
                if (score > bestScore) {
                    bestScore = score;
                    best = m;
                }
            } else if (stuck) {
                if (cosTarget < 0.50) continue;
                int groundDist = Util.getGroundDistance(scvPos, mPos);
                if (groundDist == Integer.MAX_VALUE || groundDist > distPM * 1.45) continue;
                if (!isTerrainClearForMineralWalk(scvPos, mPos, Math.min(distPM - 32.0, 192.0))) continue;

                double score = cosTarget;
                if (m.equals(currentTarget)) score += 0.08;
                if (score > bestScore) {
                    bestScore = score;
                    best = m;
                }
            } else if (distPT > 160.0) {
                if (cosTarget < 0.88) continue;
                int groundDist = Util.getGroundDistance(scvPos, mPos);
                if (groundDist == Integer.MAX_VALUE || groundDist > distPM * 1.35) continue;
                if (!isTerrainClearForMineralWalk(scvPos, mPos, Math.min(distPM - 32.0, 192.0))) continue;

                double score = cosTarget;
                if (m.equals(currentTarget)) score += 0.08;
                if (score > bestScore) {
                    bestScore = score;
                    best = m;
                }
            }
        }
        return best;
    }

    public static void attack(MobileUnit attacker, Position pos) {
        if (pos == null || attacker == null || !attacker.exists() || attacker.isAttackFrame() || attacker.isStartingAttack())
            return;
        if (getGs().frameCount == attacker.getLastCommandFrame()) return;
        Position targetPos = attacker.getTargetPosition();
        if (attacker.getOrder() == Order.AttackMove
                && (pos.equals(targetPos) || (targetPos != null && pos.toTilePosition().equals(targetPos.toTilePosition()))))
            return;
        if (!getGs().getGame().getBWMap().isValidPosition(pos)) return;
        attacker.attack(pos);
    }

    public static void attack(UnitInfo attacker, UnitInfo target) {
        try {
            if (!(attacker.unit instanceof Attacker)) return;
            Attacker attackerUnit = (Attacker) attacker.unit;
            if (target == null || !attackerUnit.exists() || attackerUnit.isStartingAttack() || attackerUnit.isAttackFrame())
                return;
            if (getGs().frameCount == attackerUnit.getLastCommandFrame()) return;
            Unit targetUnit = attackerUnit.getTargetUnit();
            if (target.unit.equals(targetUnit)) return;
            if (target.visible) {
                attackerUnit.attack(target.unit);
            } else if (attackerUnit instanceof MobileUnit
                    && !(attackerUnit instanceof SiegeTank && ((SiegeTank) attackerUnit).isSieged())) {
                attack((MobileUnit) attackerUnit, target.lastPosition);
            }
        } catch (Exception e) {
            System.err.println("UtilMicro Attack Exception");
            e.printStackTrace();
        }
    }

    public static void attack(Attacker attacker, UnitInfo target) {
        try {
            if (attacker == null || target == null || !attacker.exists() || attacker.isStartingAttack() || attacker.isAttackFrame())
                return;
            if (getGs().frameCount == attacker.getLastCommandFrame()) return;
            Unit targetUnit = attacker.getTargetUnit();
            if (target.unit.equals(targetUnit)) return;
            if (target.visible) attacker.attack(target.unit);
            else if (attacker instanceof MobileUnit
                    && !(attacker instanceof SiegeTank && ((SiegeTank) attacker).isSieged())) {
                attack((MobileUnit) attacker, target.lastPosition);
            }
        } catch (Exception e) {
            System.err.println("UtilMicro Attack Exception");
            e.printStackTrace();
        }
    }

    public static void irradiate(ScienceVessel vessel, PlayerUnit target) {
        if (vessel == null || target == null || !vessel.exists() || !target.exists()) return;
        if (vessel.getOrder() == Order.CastIrradiate) {
            Unit targetUnit = vessel.getTargetUnit();
            if (target.equals(targetUnit)) return;
        }
        vessel.irradiate(target);
    }

    public static void defenseMatrix(ScienceVessel vessel, MobileUnit target) {
        if (vessel == null || target == null || !vessel.exists() || !target.exists()) return;
        if (vessel.getOrder() == Order.CastDefensiveMatrix) {
            Unit targetUnit = vessel.getTargetUnit();
            if (target.equals(targetUnit)) return;
        }
        vessel.defensiveMatrix(target);
    }

    public static void emp(ScienceVessel vessel, Position pos) {
        if (pos == null || vessel == null || !vessel.exists()) return;
        if (vessel.getOrder() == Order.CastEMPShockwave) {
            Position targetPos = vessel.getTargetPosition();
            if (pos.equals(targetPos)) return;
        }
        vessel.empShockWave(pos);
    }

    public static void move(MobileUnit u, Position pos) {
        if (pos == null || u == null || !u.exists()) return;
        if (u instanceof Worker) {
            moveSCV((Worker) u, pos);
            return;
        }
        if (getGs().frameCount == u.getLastCommandFrame()) return;
        Position targetPos = u.getTargetPosition();
        if (u.getOrder() == Order.Move
                && (pos.equals(targetPos) || (targetPos != null && pos.toTilePosition().equals(targetPos.toTilePosition()))))
            return;
        if (!getGs().getGame().getBWMap().isValidPosition(pos)) return;
        if (!u.isFlying() && !getGs().getGame().getBWMap().isWalkable(pos.toWalkPosition())) return;
        u.move(pos);
    }

    // Credits to @Yegers for a better kite method
    public static Position kiteAway(final Unit unit, final Set<UnitInfo> enemies) {
        try {
            if (enemies.isEmpty()) return null;
            Position ownPosition = unit.getPosition();
            List<MutablePair<Double, Double>> vectors = new ArrayList<>();

            //double minDistance = Double.MAX_VALUE;
            for (final UnitInfo enemy : enemies) {
                final Position enemyPosition = enemy.position;
                Position sub = ownPosition.subtract(enemyPosition);
                MutablePair<Double, Double> unitV = new MutablePair<>((double) sub.getX(), (double) sub.getY());
                //final double distance = enemy.getDistance(unit);
                /*if (distance < minDistance) {
                    minDistance = distance;
                }*/
                /*unitV.first = unitV.first / distance;
                unitV.second = unitV.second / distance;*/
                vectors.add(unitV);
            }
            //minDistance *= 2;
            /*for (MutablePair<Double, Double> vector : vectors){
                vector.first *= minDistance;
                vector.second *= minDistance;
            }*/
            //return GenericMath.add(ownPosition, GenericMath.multiply(1. / vectors.size(), GenericMath.sumAll(vectors)));
            MutablePair<Double, Double> sumAll = Util.sumPosition(vectors);
            double avgX = sumAll.first / vectors.size();
            double avgY = sumAll.second / vectors.size();
            double length = Math.sqrt(avgX * avgX + avgY * avgY);
            if (length < 1e-6) return null;
            Position res = Util.cropPosition(Util.sumPosition(ownPosition, new Position((int) (avgX / length * 64.0), (int) (avgY / length * 64.0))));
            if (!unit.isFlying() && !verifyPosition(res)) return null;
            return res;
        } catch (Exception e) {
            System.err.println("KiteAway Exception");
            e.printStackTrace();
            return null;
        }
    }

    public static void heal(Medic u, PlayerUnit heal) {
        if (u == null || heal == null || u.getLastCommandFrame() == getGs().frameCount) return;
        Unit targetUnit = u.getTargetUnit();
        if (heal.equals(targetUnit)) return;
        u.heal(heal);
    }

    public static void heal(Medic u, Position heal) {
        if (u == null || heal == null || !getGs().bw.getBWMap().isValidPosition(heal)) return;
        if (u.getLastCommandFrame() == getGs().frameCount) return;
        Position targetPos = u.getTargetPosition();
        if (u.getOrder() == Order.HealMove
                && (heal.equals(targetPos) || (targetPos != null && heal.toTilePosition().equals(targetPos.toTilePosition()))))
            return;
        u.heal(heal);
    }

    public static void stop(MobileUnit u) {
        if (getGs().frameCount == u.getLastCommandFrame()) return;
        if (u.getOrder() == Order.Stop) return;
        u.stop(false);
    }

    public static boolean siege(SiegeTank st) {
        if (st == null || !st.exists() || st.isSieged()) return false;
        if (getGs().frameCount == st.getLastCommandFrame()) return false;
        Order order = st.getOrder();
        if (order == Order.Sieging || order == Order.Unsieging) return false;
        if (st.siege()) {
            TankMicro.recordSiege(st.getId(), getGs().frameCount);
            return true;
        }
        return false;
    }

    public static boolean unsiege(SiegeTank st) {
        if (st == null || !st.exists() || !st.isSieged()) return false;
        if (getGs().frameCount == st.getLastCommandFrame()) return false;
        Order order = st.getOrder();
        if (order == Order.Sieging || order == Order.Unsieging) return false;
        if (st.unsiege()) {
            TankMicro.recordUnsiege(st.getId(), getGs().frameCount);
            return true;
        }
        return false;
    }

    public static Position predictUnitPosition(UnitInfo unit, int frames) {
        if (unit == null) return null;
        if (unit.speed == 0.0) return unit.lastPosition;
        return unit.lastPosition.add(new Position((int) (frames * unit.unit.getVelocityX()), (int) (frames * unit.unit.getVelocityY())));
    }

    private static boolean verifyPosition(Position position) {
        if (!getGs().getGame().getBWMap().isValidPosition(position)) return false;
        if (getGs().map.getMap()[position.getY() / 32][position.getX() / 32].equals("0")) return false;
        return getGs().getGame().getBWMap().isWalkable(position.toWalkPosition());
    }

    // Based on @Locutus micro logic, credits to him.
    public static Position kiteAwayAlt(Position unitPos, Position fleePos) {
        Position delta = fleePos.subtract(unitPos);
        double angleToTarget = Math.atan2(delta.getY(), delta.getX());
        Position bestPosition = null;
        boolean shouldBreak = false;
        for (int i = 0; i <= 3; i++) {
            if (shouldBreak) break;
            for (int sign = -1; i == 0 ? sign == -1 : sign <= 1; sign += 2) {
                double a = angleToTarget + (i * sign * Math.PI / 6);
                Position position = new Position(unitPos.getX() - (int) Math.round(64.0 * Math.cos(a)),
                        unitPos.getY() - (int) Math.round(64.0 * Math.sin(a)));
                if (!verifyPosition(position) || !verifyPosition(position.add(new Position(-16, -16))) ||
                        !verifyPosition(position.add(new Position(16, -16))) ||
                        !verifyPosition(position.add(new Position(16, 16))) ||
                        !verifyPosition(position.add(new Position(-16, 16)))) {
                    continue;
                }
                bestPosition = position;
                shouldBreak = true;
            }
        }
        if (bestPosition != null && getGs().getGame().getBWMap().isValidPosition(bestPosition)) {
            return bestPosition;
        }
        return null;
    }

}





