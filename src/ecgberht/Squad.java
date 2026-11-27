package ecgberht;

import ecgberht.Simulation.SimInfo;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.WeaponType;
import org.openbw.bwapi4j.unit.*;

import java.util.*;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class Squad implements Comparable<Squad> {

    private static boolean stimResearched;

    public static void resetStaticState() {
        stimResearched = false;
    }

    public Position attack;
    public Set<UnitInfo> members = new TreeSet<>();
    public Status status;
    private Position center;
    private Integer id;
    private SimInfo squadSim;
    private boolean medicOnly = false;
    boolean lose;

    Squad(int id, Position center, SimInfo squadSim) {
        this.id = id;
        this.lose = squadSim.lose;
        this.squadSim = squadSim;
        for (UnitInfo m : squadSim.allies) {
            if (isArmyUnit(m.unit) && !getGs().mil.agents.containsKey(m.unit))
                this.members.add(m);
        }
        status = getGs().mil.defense ? Status.DEFENSE : Status.IDLE;
        if (getGs().mil.defendPosition != null)
            attack = getGs().mil.defendPosition;
        else if (!getGs().tech.DBs.isEmpty())
            attack = getGs().tech.DBs.keySet().iterator().next().getPosition();
        else {
            Position closestCC = getGs().getNearestCC(center, false);
            if (closestCC != null)
                attack = closestCC;
            else
                attack = center;
        }
        this.center = center;
    }

    private boolean isArmyUnit(Unit u) {
        if (!u.exists())
            return false;
        if (u instanceof Building)
            return false;
        if (u instanceof SCV
                && (getGs().getStrat().name.equals("ProxyBBS") || getGs().getStrat().name.equals("ProxyEightRax")))
            return true;
        if (u instanceof MobileUnit && ((MobileUnit) u).getTransport() != null)
            return false;
        return u instanceof Marine || u instanceof Medic || u instanceof SiegeTank || u instanceof Firebat
                || u instanceof Vulture || u instanceof Wraith || u instanceof Goliath || u instanceof Valkyrie;
    }

    public Position getSquadCenter() {
        return center;
    }

    private Position getFormationPosition(UnitInfo u, Position target) {
        return getFormationPosition(u, target, false);
    }

    private Position getFormationPosition(UnitInfo u, Position target, boolean allowRegroupToCenter) {
        if (center == null || target == null)
            return target;

        // During ADVANCE, if unit is too far from the squad center and center is walkable, regroup
        if (allowRegroupToCenter) {
            double distToCenter = Util.broodWarDistance(u.position, center);
            if (distToCenter > 300
                    && getGs().getGame().getBWMap().isValidPosition(center)
                    && (u.flying || getGs().getGame().getBWMap().isWalkable(center.toWalkPosition()))) {
                return center;
            }
        }

        double dx = target.getX() - center.getX();
        double dy = target.getY() - center.getY();
        double dist = Math.sqrt(dx * dx + dy * dy);

        int offsetX = u.position.getX() - center.getX();
        int offsetY = u.position.getY() - center.getY();

        double targetX = target.getX();
        double targetY = target.getY();

        if (dist > 1.0) {
            double dirX = dx / dist;
            double dirY = dy / dist;
            double rightX = -dirY;
            double rightY = dirX;

            double lateralOffset = offsetX * rightX + offsetY * rightY;

            double bias = 0;
            if (u.unit instanceof Firebat)
                bias = 150;
            else if (u.unit instanceof Marine)
                bias = 0;
            else if (u.unit instanceof Medic)
                bias = -60;
            else if (u.unit instanceof SiegeTank)
                bias = -120;
            else if (u.unit instanceof Goliath)
                bias = 30;

            if (lateralOffset > 150)
                lateralOffset = 150;
            if (lateralOffset < -150)
                lateralOffset = -150;

            offsetX = (int) (rightX * lateralOffset + dirX * bias);
            offsetY = (int) (rightY * lateralOffset + dirY * bias);
        } else {
            if (offsetX > 150)
                offsetX = 150;
            if (offsetX < -150)
                offsetX = -150;
            if (offsetY > 150)
                offsetY = 150;
            if (offsetY < -150)
                offsetY = -150;
        }

        Position targetFormation = new Position((int) targetX + offsetX, (int) targetY + offsetY);

        if (getGs().getGame().getBWMap().isValidPosition(targetFormation)
                && (u.flying || getGs().getGame().getBWMap().isWalkable(targetFormation.toWalkPosition()))) {
            return targetFormation;
        }

        return target;
    }

    public void giveAttackOrder(Position pos) {
        if (!pos.equals(attack))
            attack = pos;
    }

    int getSquadMembersCount() {
        int count = 0;
        for (UnitInfo u : members) {
            count++;
            if (u.unit instanceof Goliath || u.unit instanceof SiegeTank || u.unit instanceof Vulture
                    || u.unit instanceof Wraith || u.unit instanceof Valkyrie)
                count++;
        }
        return count;
    }

    private void setSquadStatus() {
        medicOnly = members.stream().noneMatch(u -> u.unitType != UnitType.Terran_Medic);
        if (status == Status.DEFENSE)
            return;
        if (status != Status.IDLE && (squadSim.lose || medicOnly))
            status = Status.REGROUP;
        else if (status == Status.ATTACK && squadSim.enemies.isEmpty())
            status = Status.ADVANCE;
        else if (status == Status.ADVANCE && !squadSim.enemies.isEmpty()) {
            if (!squadSim.lose)
                status = Status.ATTACK;
            else
                status = Status.REGROUP;
        } else if (status == Status.IDLE && !squadSim.enemies.isEmpty() && !IntelligenceAgency.enemyIsRushing()
                && (getGs().mil.defendPosition == null || getGs().mil.defendPosition.getDistance(center) <= 350)) {
            if (!squadSim.lose)
                status = Status.ATTACK;
            else
                status = Status.REGROUP;
        }
    }

    void updateSquad() {
        if (members.isEmpty())
            return;
        if (!stimResearched && getGs().getPlayer().hasResearched(TechType.Stim_Packs))
            stimResearched = true;
        setSquadStatus();
    }

    void runSquad() {
        Set<Unit> marinesToHeal = new HashSet<>();
        for (UnitInfo u : members) {
            try {
                if (u.unit.isLockedDown() || u.unit.isMaelstrommed() || ((MobileUnit) u.unit).isStasised()
                        || ((MobileUnit) u.unit).getTransport() != null)
                    continue;
                if (u.unit instanceof Marine && shouldStim(u))
                    ((Marine) u.unit).stimPack();
                if (u.unit instanceof Firebat && shouldStim(u))
                    ((Firebat) u.unit).stimPack();
                if (u.unit instanceof Medic)
                    microMedic(u, marinesToHeal);
                else if (u.unit instanceof SiegeTank)
                    microTank(u);
                else if (u.unitType.groundWeapon().maxRange() > 32 || u.unitType.airWeapon().maxRange() > 32)
                    microRanged(u);
                else
                    microMelee(u);
            } catch (Exception e) {
                System.err.println("runSquad Error on unit " + u.unit);
                e.printStackTrace();
            }
        }
    }

    // Based on @Locutus micro logic
    private void microRanged(UnitInfo u) {
        switch (status) {
            case ATTACK:
            case DEFENSE:
                executeRangedAttackLogic(u);
                break;
            case IDLE:
                if (getGs().getStrat().proxy)
                    return;
                Position move = null;
                if (getGs().mil.defendPosition != null) {
                    if (u.currentOrder != Order.Stop)
                        move = getGs().mil.defendPosition;
                } else if (!getGs().tech.DBs.isEmpty()) {
                    Unit bunker = getGs().tech.DBs.keySet().iterator().next();
                    if (u.currentOrder != Order.Stop)
                        move = bunker.getPosition();
                } else if (getGs().mainChoke != null && !getGs().learningManager.isNaughty()
                        && !getGs().getStrat().name.equals("ProxyBBS")
                        && !getGs().getStrat().name.equals("ProxyEightRax")) {
                    if (u.currentOrder != Order.Stop)
                        move = getGs().mainChoke.getCenter().toPosition();

                } else if (Util.broodWarDistance(u.position, center) >= 190 && u.currentOrder != Order.Move) {
                    if (getGs().getGame().getBWMap().isWalkable(center.toWalkPosition()))
                        move = center;
                }
                if (move != null) {
                    WeaponType weapon = Util.getWeapon(u.unitType);
                    int range2 = weapon == WeaponType.None ? UnitType.Terran_Marine.groundWeapon().maxRange()
                            : weapon.maxRange();
                    if (u.currentOrder == Order.AttackMove) {
                        if (u.getDistance(move) <= range2
                                * ((double) (java.util.concurrent.ThreadLocalRandom.current().nextInt(4, 11))) / 10.0
                                && Util.shouldIStop(u.position)) {
                            UtilMicro.stop((MobileUnit) u.unit);
                            return;
                        }
                    } else if (u.getDistance(move) > range2) {
                        UtilMicro.attack((MobileUnit) u.unit, move);
                        return;
                    }
                }
                break;
            case REGROUP:
                if (((MobileUnit) u.unit).isDefenseMatrixed() || getGs().sim.farFromFight(u, squadSim, false)
                        || squadSim.enemies.stream().noneMatch(e -> Util.getWeapon(e, u).maxRange() > 32)) {
                    executeRangedAttackLogic(u);
                    return;
                }
                Position pos = getGs().getNearestCC(u.position, true);
                if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
                if (Util.broodWarDistance(pos, u.position) >= 400) {
                    UtilMicro.move((MobileUnit) u.unit, pos);
                }
                break;
            case ADVANCE:
                double dist = Util.broodWarDistance(u.position, center);
                if (dist >= 240 && (u.flying || getGs().getGame().getBWMap().isWalkable(center.toWalkPosition()))) {
                    UtilMicro.move((MobileUnit) u.unit, center);
                    return;
                } else if (attack != null) {
                    UtilMicro.move((MobileUnit) u.unit, getFormationPosition(u, attack, true));
                }
                break;
        }
    }

    private void microMelee(UnitInfo u) {
        switch (status) {
            case ATTACK:
            case DEFENSE:
                if (u.unit.isAttackFrame() || u.unit.isStartingAttack())
                    return;
                if (squadSim.enemies.isEmpty() && attack != null) {
                    UtilMicro.attack((MobileUnit) u.unit, getFormationPosition(u, attack));
                    return;
                }
                // Experimental storm dodging?
                if (((MobileUnit) u.unit).isUnderStorm()) {
                    Position closestCC = getGs().getNearestCC(u.position, true);
                    if (closestCC != null) {
                        UtilMicro.move((MobileUnit) u.unit, closestCC);
                        return;
                    }
                }
                if (attack != null && !u.unit.isStartingAttack() && !u.unit.isAttacking()) {
                    UnitInfo target = Util.getRangedTarget(u, squadSim.enemies, attack);
                    if (target != null)
                        UtilMicro.attack(u, target);
                    else if (attack != null)
                        UtilMicro.attack((MobileUnit) u.unit, getFormationPosition(u, attack));
                }
                break;
            case IDLE:
                if (getGs().getStrat().proxy)
                    return;
                Position move = null;
                if (getGs().mil.defendPosition != null) {
                    if (u.currentOrder != Order.Stop)
                        move = getGs().mil.defendPosition;
                } else if (!getGs().tech.DBs.isEmpty()) {
                    Unit bunker = getGs().tech.DBs.keySet().iterator().next();
                    if (u.currentOrder != Order.Stop)
                        move = bunker.getPosition();
                } else if (getGs().mainChoke != null && !getGs().learningManager.isNaughty()
                        && !getGs().getStrat().name.equals("ProxyBBS")
                        && !getGs().getStrat().name.equals("ProxyEightRax")) {
                    if (u.currentOrder != Order.Stop)
                        move = getGs().mainChoke.getCenter().toPosition();

                } else if (Util.broodWarDistance(u.position, center) >= 190 && u.currentOrder != Order.Move) {
                    if (getGs().getGame().getBWMap().isWalkable(center.toWalkPosition()))
                        move = center;
                }
                if (move != null) {
                    int range2 = UnitType.Terran_Marine.groundWeapon().maxRange();
                    if (u.getDistance(move) > range2) {
                        UtilMicro.attack((MobileUnit) u.unit, move);
                        return;
                    } else if ((u.currentOrder == Order.AttackMove || u.currentOrder == Order.Move
                            || u.currentOrder == Order.PlayerGuard)
                            && u.getDistance(move) <= range2
                                    * ((double) (java.util.concurrent.ThreadLocalRandom.current().nextInt(4, 11))) / 10.0
                            && Util.shouldIStop(u.position)) {
                        UtilMicro.stop((MobileUnit) u.unit);
                        return;
                    }
                }
                break;
            case REGROUP:
                if (((MobileUnit) u.unit).isDefenseMatrixed() || getGs().sim.farFromFight(u, squadSim, true))
                    return;
                Position pos = getGs().getNearestCC(u.position, true);
                if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
                if (Util.broodWarDistance(pos, u.position) >= 400) {
                    UtilMicro.move((MobileUnit) u.unit, pos);
                }
                break;
            case ADVANCE:
                double dist = Util.broodWarDistance(u.position, center);
                if (dist >= 260 && getGs().getGame().getBWMap().isWalkable(center.toWalkPosition())) {
                    UtilMicro.move((MobileUnit) u.unit, center);
                    return;
                } else if (attack != null) {
                    UtilMicro.move((MobileUnit) u.unit, getFormationPosition(u, attack, true));
                }
                break;
        }
    }

    private void microTank(UnitInfo u) {
        SiegeTank st = (SiegeTank) u.unit;
        if (st.isAttackFrame() || st.isStartingAttack() || st.isSieged() && u.currentOrder == Order.Unsieging)
            return;
        if (!st.isSieged() && u.currentOrder == Order.Sieging)
            return;
        if (u.currentOrder == Order.Unsieging || u.currentOrder == Order.Sieging)
            return;
        switch (status) {
            case ATTACK:
            case DEFENSE:
                boolean found = false;
                boolean close = false;
                boolean dangerousMelee = false;
                int threats = (int) squadSim.enemies.stream().filter(
                        e -> e.visible && !((e.unit.isCloaked() || e.burrowed) && !e.unit.isDetected())
                                && (e.unitType.canAttack() || e.unitType.isSpellcaster() || Util.isStaticDefense(e.unitType)))
                        .count();
                for (UnitInfo e : squadSim.enemies) {
                    if (!e.visible || ((e.unit.isCloaked() || e.burrowed) && !e.unit.isDetected()))
                        continue;
                    if (e.flying || e.unit instanceof Worker || e.unit instanceof Medic
                            || (e.unitType.isBuilding() && !Util.isStaticDefense(e))
                            || (!e.unitType.isBuilding() && !e.unitType.canAttack() && !e.unitType.isSpellcaster()))
                        continue;
                    int distance = u.getDistance(e);
                    if (distance < 128 && !e.unitType.isBuilding()
                            && (e.unitType == UnitType.Protoss_Zealot || e.unitType == UnitType.Zerg_Zergling
                                    || e.unitType == UnitType.Protoss_Dark_Templar || e.groundRange <= 32)) {
                        dangerousMelee = true;
                    }
                    if (!found && distance <= UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange() - 8
                            && (e.health + e.shields >= 60 || threats > 2)) {
                        found = true;
                    }

                    int minR = UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().minRange();
                    if (!st.isSieged()) {
                        if (e.groundRange <= 32 && distance < minR + 128)
                            close = true;
                        else if (distance < minR + 64)
                            close = true;
                    } else {
                        if (distance < minR)
                            close = true;
                    }
                }
                if (found && !close && !dangerousMelee) {
                    if (!st.isSieged() && getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) {
                        st.siege();
                        return;
                    }
                }
                if (status == Status.DEFENSE && st.isSieged() && getGs().mil.defendPosition != null) {
                    double range = u.groundRange - 8;
                    if (u.getDistance(getGs().mil.defendPosition) > range) {
                        st.unsiege();
                        return;
                    }
                }
                if (st.isSieged()) {
                    Set<UnitInfo> tankTargets = squadSim.enemies.stream()
                            .filter(e -> !e.flying && e.visible
                                    && !((e.unit.isCloaked() || e.burrowed) && !e.unit.isDetected()))
                            .collect(Collectors.toSet());
                    tankTargets.removeIf(
                            e -> u.getDistance(e) > UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon().maxRange() - 8
                                    || u.getDistance(e) < UnitType.Terran_Siege_Tank_Siege_Mode.groundWeapon()
                                            .minRange()
                                    || (e.unitType.isBuilding() && !Util.isStaticDefense(e))
                                    || (!e.unitType.isBuilding() && !e.unitType.canAttack()
                                            && !e.unitType.isSpellcaster()));
                    if (tankTargets.isEmpty() || (close && dangerousMelee)) {
                        st.unsiege();
                        return;
                    }
                    UnitInfo target = Util.getTankTarget(u, tankTargets);
                    if (target != null)
                        UtilMicro.attack(u, target);
                    else if (attack != null) {
                        if (Math.random() * 10 <= 2.5)
                            st.unsiege();
                    }
                } else {
                    executeRangedAttackLogic(u);
                }
                break;
            case IDLE:
                Position move = null;
                if (getGs().mil.defendPosition != null) {
                    move = getGs().mil.defendPosition;
                } else if (!getGs().tech.DBs.isEmpty()) {
                    Unit bunker = getGs().tech.DBs.keySet().iterator().next();
                    if (Util.broodWarDistance(bunker.getPosition(), center) >= 180 &&
                            getGs().getArmySize() < getGs().getStrat().armyForAttack
                            && !getGs().getStrat().name.equals("ProxyBBS")
                            && !getGs().getStrat().name.equals("ProxyEightRax")) {
                        if (u.currentOrder != Order.Move)
                            move = bunker.getPosition();
                    }
                } else if (getGs().mainChoke != null && !getGs().learningManager.isNaughty()
                        && !getGs().getStrat().name.equals("ProxyBBS")
                        && !getGs().getStrat().name.equals("ProxyEightRax")) {
                    if (Util.broodWarDistance(getGs().mainChoke.getCenter().toPosition(), center) >= 200 &&
                            getGs().getArmySize() < getGs().getStrat().armyForAttack) {
                        if (u.currentOrder != Order.Move)
                            move = getGs().mainChoke.getCenter().toPosition();
                    }
                } else if (Util.broodWarDistance(u.position, center) >= 180 && u.currentOrder != Order.Move) {
                    if (getGs().getGame().getBWMap().isWalkable(center.toWalkPosition()))
                        move = center;
                }
                if (move != null) {
                    WeaponType weapon = Util.getWeapon(u.unitType);
                    int range = weapon.maxRange();
                    if (u.getDistance(move) > range) {
                        if (st.isSieged()) {
                            if (!getGs().mil.defense) st.unsiege();
                        } else {
                            UtilMicro.attack(st, move);
                        }
                        return;
                    } else if ((u.currentOrder == Order.AttackMove || u.currentOrder == Order.PlayerGuard
                            || u.currentOrder == Order.Move)
                            && u.getDistance(move) <= range
                                    * ((double) (java.util.concurrent.ThreadLocalRandom.current().nextInt(4, 11))) / 10.0
                            && Util.shouldIStop(u.position)) {
                        if (!st.isSieged() && getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) {
                            st.siege();
                        } else if (!st.isSieged()) {
                            UtilMicro.stop(st);
                        }
                        return;
                    }
                }
                break;
            case REGROUP:
                if (st.isDefenseMatrixed() || getGs().sim.farFromFight(u, squadSim, false))
                    return;
                if (st.isSieged()) {
                    st.unsiege();
                    return;
                }
                Position pos = getGs().getNearestCC(u.position, true);
                if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
                if (Util.broodWarDistance(pos, u.position) >= 400)
                    UtilMicro.move(st, pos);
                break;
            case ADVANCE:
                if (st.isSieged()) {
                    if (Math.random() * 10 <= 6)
                        st.unsiege();
                    return;
                }
                double dist = Util.broodWarDistance(u.position, center);
                if (dist >= 300 && getGs().getGame().getBWMap().isWalkable(center.toWalkPosition())) {
                    UtilMicro.attack(st, center);
                    return;
                } else if (attack != null) {
                    UtilMicro.move(st, getFormationPosition(u, attack, true));
                }
                break;
        }
    }

    private void microMedic(UnitInfo uInfo, Set<Unit> marinesToHeal) {
        Medic u = (Medic) uInfo.unit;
        PlayerUnit healTarget = u.getEnergy() >= 1 ? getHealTarget(u, marinesToHeal) : null;
        if (healTarget != null) {
            UtilMicro.heal(u, healTarget);
            marinesToHeal.add(healTarget);
        } else if (status == Status.IDLE) {
            if (getGs().mil.defendPosition != null) {
                int range = UnitType.Terran_Marine.groundWeapon().maxRange();
                if (getGs().mil.defendPosition.getDistance(u.getPosition()) <= range
                        * ((double) (java.util.concurrent.ThreadLocalRandom.current().nextInt(4, 11))) / 10.0
                        && Util.shouldIStop(u.getPosition())) {
                    UtilMicro.stop(u);
                } else if (u.getDistance(getGs().mil.defendPosition) > range)
                    UtilMicro.move(u, getGs().mil.defendPosition);
            } else if (center != null && center.getDistance(u.getPosition()) > 32 * 6
                    && getGs().getGame().getBWMap().isWalkable(center.toWalkPosition())) {
                UtilMicro.move(u, center);
            }
        } else if (status == Status.REGROUP) {
            if (medicOnly) {
                Optional<Squad> closest = getGs().sqManager.squads.values().stream()
                        .filter(s -> !s.medicOnly && s.getSquadCenter() != null)
                        .min(Comparator.comparingDouble(s -> u.getDistance(s.getSquadCenter())));
                closest.ifPresent(squad -> {
                    Position sc = squad.getSquadCenter();
                    if (getGs().getGame().getBWMap().isWalkable(sc.toWalkPosition())) {
                        UtilMicro.move(u, sc);
                    } else if (!squad.members.isEmpty()) {
                        UtilMicro.move(u, squad.members.iterator().next().position);
                    }
                });
                return;
            }
            Position pos = getGs().getNearestCC(u.getPosition(), true);
            if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
            if (Util.broodWarDistance(pos, u.getPosition()) >= 400)
                UtilMicro.heal(u, pos);
        } else if (status == Status.ADVANCE && attack != null) {
            UtilMicro.move(u, getFormationPosition(uInfo, attack, true));
        } else if (center != null && center.getDistance(u.getPosition()) > 32 * 6
                && getGs().getGame().getBWMap().isWalkable(center.toWalkPosition())) {
            UtilMicro.move(u, center);
        }
    }

    private boolean shouldStim(UnitInfo stimmer) {
        if (!stimResearched)
            return false;
        if (stimmer.health <= 25)
            return false;
        if (stimmer.unitType == UnitType.Terran_Marine && ((Marine) stimmer.unit).isStimmed())
            return false;
        if (stimmer.unitType == UnitType.Terran_Firebat && ((Firebat) stimmer.unit).isStimmed())
            return false;
        Unit target = stimmer.target;
        if (target == null)
            return false;
        UnitInfo targetUI = getGs().unitStorage.getEnemyUnits().get(target);
        double range = stimmer.groundRange;
        double distToTarget;
        if (targetUI != null)
            distToTarget = stimmer.getDistance(targetUI);
        else
            distToTarget = stimmer.getDistance(target);
        return distToTarget > (range - 32) && (target instanceof Attacker || target instanceof SpellCaster
                || Util.isStaticDefense(target.getType()));
    }

    private PlayerUnit getHealTarget(final Unit u, final Set<Unit> marinesToHeal) {
        Set<PlayerUnit> healables = getHealable();
        PlayerUnit chosen = null;
        double dist = Double.MAX_VALUE;
        for (PlayerUnit m : healables) {
            if (m.getHitPoints() == m.getType().maxHitPoints() || marinesToHeal.contains(m))
                continue;
            double distA = m.getDistance(u);
            if (chosen == null || distA < dist) {
                chosen = m;
                dist = distA;
            }
        }
        return chosen;
    }

    private Set<PlayerUnit> getHealable() {
        Set<PlayerUnit> aux = new HashSet<>();
        for (UnitInfo u : this.members) {
            if (u.unit instanceof Marine || u.unit instanceof Firebat)
                aux.add(u.unit);
        }
        return aux;
    }

    private void executeRangedAttackLogic(UnitInfo u) {
        if (u.unit.isAttackFrame() || u.unit.isStartingAttack())
            return;
        UnitInfo target = Util.getRangedTarget(u, squadSim.enemies, attack);
        if (target == null) {
            if (attack != null)
                UtilMicro.attack((MobileUnit) u.unit, getFormationPosition(u, attack));
            return;
        }
        double distToTarget = u.getDistance(target);
        Optional<UnitInfo> bunker = squadSim.allies.stream().filter(ally -> ally.unitType == UnitType.Terran_Bunker)
                .findFirst();
        if (status == Status.DEFENSE && IntelligenceAgency.enemyIsRushing() && bunker.isPresent()
                && u.getDistance(bunker.get()) > distToTarget) {
            UtilMicro.move((MobileUnit) u.unit, bunker.get().lastPosition);
            return;
        }
        double speed = u.speed;
        if (getGs().frameCount - u.unit.getLastCommandFrame() <= 10)
            return;
        WeaponType w = Util.getWeapon(u, target);
        double range = u.player.getUnitStatCalculator().weaponMaxRange(w);

        int cooldown = (target.flying ? ((AirAttacker) u.unit).getAirWeaponCooldown()
                : ((GroundAttacker) u.unit).getGroundWeaponCooldown()) - getGs().getIH().getRemainingLatencyFrames()
                - 2;
        int framesToFiringRange = (int) Math.ceil(Math.max(0, distToTarget - range) / speed);
        if (cooldown <= framesToFiringRange) {
            UtilMicro.attack(u, target);
            return;
        }
        Position predictedPosition = null;
        int targetRange = target.player.getUnitStatCalculator().weaponMaxRange(Util.getWeapon(target, u));
        boolean kite = true;
        boolean enemyTooClose = distToTarget <= 3 * 32 && targetRange <= 32;
        boolean moveCloser = target.unitType == UnitType.Terran_Siege_Tank_Siege_Mode ||
                (target.unit instanceof SCV && ((SCV) target.unit).isRepairing() && target.unit.getOrderTarget() != null
                        && target.unit.getOrderTarget().getType() == UnitType.Terran_Bunker)
                ||
                (target.unitType.isBuilding() && !Util.canAttack(target, u));
        if (!moveCloser) {
            predictedPosition = UtilMicro.predictUnitPosition(target, 2);
            if (predictedPosition != null && getGs().getGame().getBWMap().isValidPosition(predictedPosition)) {
                double distPredicted = u.getDistance(predictedPosition);
                double distCurrent = u.getDistance(target);
                if (distPredicted > distCurrent) {
                    kite = false;
                    if (distToTarget > (range - 24))
                        moveCloser = true;
                } else if (distCurrent == distPredicted && range >= (targetRange + 64) && distToTarget > (range - 48)) {
                    moveCloser = true;
                }
            }
        }
        if (moveCloser && !enemyTooClose) {
            if (distToTarget > 32 && !u.unit.isStartingAttack() && !u.unit.isAttackFrame()) {
                if (predictedPosition != null)
                    UtilMicro.move((MobileUnit) u.unit, predictedPosition);
                else
                    UtilMicro.move((MobileUnit) u.unit, target.lastPosition);
            } else
                UtilMicro.attack(u, target);
            return;
        }
        if ((kite || enemyTooClose) && target.unitType.topSpeed() > 0) {
            if (u.unitType == UnitType.Terran_Siege_Tank_Tank_Mode && !enemyTooClose && u.getDistance(center) < 160) {
                UtilMicro.attack(u, target); // Tanks shouldn't kite too aggressively, it ruins their positioning
                return;
            }
            Position kitePos = UtilMicro.kiteAwayAlt(u.position, target.lastPosition);
            if (kitePos != null)
                UtilMicro.move((MobileUnit) u.unit, kitePos);
            else {
                kitePos = UtilMicro.kiteAway(u.unit, squadSim.enemies);
                if (kitePos != null)
                    UtilMicro.move((MobileUnit) u.unit, kitePos);
            }
        } else
            UtilMicro.attack(u, target);
    }

    public void giveMoveOrder(Position retreat) {
        if (retreat == null) return;
        int frameCount = getGs().frameCount;
        for (UnitInfo u : members) {
            PlayerUnit pU = u.unit;
            if (u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode) {
                if (pU.getOrder() != Order.Unsieging && frameCount != pU.getLastCommandFrame()) {
                    ((SiegeTank) pU).unsiege();
                }
                continue;
            }
            if (u.unitType == UnitType.Terran_Siege_Tank_Tank_Mode && pU.getOrder() == Order.Sieging)
                continue;
            Position lastTarget = ((MobileUnit) u.unit).getTargetPosition() == null ? pU.getOrderTargetPosition()
                    : ((MobileUnit) u.unit).getTargetPosition();
            if (lastTarget != null && lastTarget.equals(retreat))
                continue;
            if (frameCount != pU.getLastCommandFrame())
                ((MobileUnit) u.unit).move(retreat);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == this)
            return true;
        if (!(o instanceof Squad))
            return false;
        Squad s = (Squad) o;
        return id.equals(s.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public int compareTo(Squad o) {
        return this.id.compareTo(o.id);
    }

    public enum Status {
        ATTACK, IDLE, REGROUP, ADVANCE, DEFENSE
    }
}
