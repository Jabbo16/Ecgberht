package ecgberht.Util;

import ecgberht.UnitInfo;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.WeaponType;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

public class UtilMicro {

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





