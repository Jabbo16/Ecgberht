package ecgberht.Agents;

import bwem.Base;
import ecgberht.Simulation.SimInfo;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Bunker;
import org.openbw.bwapi4j.unit.Unit;
import java.util.stream.Collectors;
import org.openbw.bwapi4j.unit.Vulture;

import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

public class VultureAgent extends Agent implements Comparable<Unit> {

    public Vulture unit;
    public static VultureAgent designatedScout = null;

    private int mines = 3;
    private UnitType type = UnitType.Terran_Vulture;
    private int lastPatrolFrame = 0;
    private int lastMineCancelFrame = -100;
    private SimInfo mySim;

    public VultureAgent(Unit unit) {
        super(unit);
        this.unit = (Vulture) unit;
    }

    private boolean placeMineAtChoke() {
        if (actualFrame - lastMineCancelFrame < 24 * 6) return false;
        if (unit.getSpiderMineCount() > 0 && ecgberht.Ecgberht.getGs().getPlayer().hasResearched(org.openbw.bwapi4j.type.TechType.Spider_Mines)) {
            org.openbw.bwapi4j.Position chokeCenter = null;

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
                for (int i = 0; i < 5; i++) {
                    org.openbw.bwapi4j.Position target = new org.openbw.bwapi4j.Position(chokeCenter.getX() + (int) (Math.random() * 256 - 128), chokeCenter.getY() + (int) (Math.random() * 256 - 128));
                    if (ecgberht.Ecgberht.getGs().getGame().getBWMap().isValidPosition(target)
                            && ecgberht.Ecgberht.getGs().getGame().getBWMap().isWalkable(target.toWalkPosition())
                            && ecgberht.Ecgberht.getGs().getGame().getBWMap().isBuildable(target.toTilePosition(), true)) {
                        boolean mineNearby = false;
                        for (ecgberht.UnitInfo ally : ecgberht.Ecgberht.getGs().unitStorage.getAllyUnits().values()) {
                            if (ally.unitType == org.openbw.bwapi4j.type.UnitType.Terran_Vulture_Spider_Mine && ally.getDistance(target) < 160) {
                                mineNearby = true;
                                break;
                            }
                        }
                        if (!mineNearby) {
                            return unit.spiderMine(target);
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean placeMineCombat() {
        if (unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(org.openbw.bwapi4j.type.TechType.Spider_Mines)) {
            if (mySim != null && !mySim.enemies.isEmpty()) {
                int closeEnemies = 0;
                for (UnitInfo e : mySim.enemies) {
                    if (!e.flying && unitInfo.getDistance(e) < 320) {
                        closeEnemies++;
                    }
                }
                if (closeEnemies >= 2 || (closeEnemies == 1 && mySim.lose)) {
                    boolean mineNearby = false;
                    for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
                        if (ally.unitType == UnitType.Terran_Vulture_Spider_Mine && ally.getDistance(unitInfo) < 192) {
                            mineNearby = true;
                            break;
                        }
                    }
                    if (!mineNearby && getGs().getGame().getBWMap().isBuildable(unit.getPosition().toTilePosition(), true)) {
                        return unit.spiderMine(unit.getPosition());
                    }
                }
            }
        }
        return false;
    }

    public void placeMine(Position pos) {
        if (mines > 0) unit.spiderMine(pos);
    }

    @Override
    public boolean runAgent() {
        try {
            if (!unit.exists() || unitInfo == null) {
                if (designatedScout == this) designatedScout = null;
                return true;
            }
            if (getGs().getArmySize() > 5
                    && (designatedScout == null || !designatedScout.unit.exists() || !getGs().mil.agents.containsValue(designatedScout))) {
                designatedScout = this;
            }
            if (unit.getHitPoints() <= 30) {
                if (designatedScout == this) designatedScout = null;
                MutablePair<Base, Unit> cc = getGs().mainCC;
                if (cc != null && cc.second != null) {
                    Position ccPos = cc.second.getPosition();
                    if (getGs().getGame().getBWMap().isValidPosition(ccPos)) {
                        unit.move(ccPos);
                        getGs().mil.myArmy.add(unitInfo);
                        return true;
                    }
                }
                unit.move(getGs().getPlayer().getStartLocation().toPosition());
                getGs().mil.myArmy.add(unitInfo);
                return true;
            }
            mySim = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.GROUND);
            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            if (frameLastOrder == actualFrame) return false;
            if (unit.getOrder() == Order.PlaceMine) {
                if (!mySim.enemies.isEmpty() && (mySim.lose || (unit.getOrderTargetPosition() != null && unit.getDistance(unit.getOrderTargetPosition()) > 64))) {
                    unit.stop(false);
                    lastMineCancelFrame = actualFrame;
                    return false;
                } else {
                    return false;
                }
            }
            //Status old = status;
            getNewStatus();

            if (this == designatedScout && mySim.enemies.isEmpty()) {
                status = Status.SCOUT;
            }

            //if (old == status && status != Status.COMBAT && status != Status.ATTACK) return false;
            if (status != Status.COMBAT && status != Status.PATROL && status != Status.SCOUT) attackUnit = null;
            if (status == Status.ATTACK || status == Status.COMBAT || status == Status.KITE || status == Status.PATROL) {
                if (placeMineCombat()) return false;
                if (status == Status.ATTACK && mySim.enemies.isEmpty() && placeMineAtChoke()) return false;
            }
            if ((status == Status.ATTACK) && (unit.isIdle() || unit.getOrder() == Order.PlayerGuard)) {
                Position pos = Util.chooseAttackPosition(unit.getPosition(), false);
                if (pos == null || !getGs().getGame().getBWMap().isValidPosition(pos)) return false;
                UtilMicro.move(unit, pos);
                status = Status.ATTACK;
                return false;

            }
            switch (status) {
                case ATTACK:
                    attack();
                    break;
                case IDLE:
                    UtilMicro.stop(unit);
                    break;
                case COMBAT:
                    combat();
                    break;
                case KITE:
                    kite();
                    break;
                case RETREAT:
                    retreat();
                    break;
                case PATROL:
                    patrol();
                    break;
                case SCOUT:
                    scoutBases();
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception VultureAgent");
            e.printStackTrace();
        }
        return false;
    }

    private void patrol() {
        if (unit.getOrder() == Order.Patrol) return;
        if (attackUnit != null && unit.getOrder() != Order.Patrol) {
            Position pos = Util.choosePatrolPositionVulture(unit, attackUnit);
            if (pos != null && getGs().getGame().getBWMap().isValidPosition(pos)) {
                unit.patrol(pos);
                attackUnit = null;
                lastPatrolFrame = actualFrame;
                return;
            }
        }
        attackUnit = null;
    }

    private void scoutBases() {
        java.util.List<ecgberht.BaseManager.Garrison> bases = getGs().baseManager.getScoutingBasesSorted()
                .stream()
                .filter(g -> !g.island && Util.getGroundDistance(unit.getPosition(), g.tile.toPosition()) != Integer.MAX_VALUE)
                .collect(Collectors.toList());
        if (bases.isEmpty()) {
            status = Status.ATTACK;
            attack();
            return;
        }

        ecgberht.BaseManager.Garrison targetGarrison = bases.get(0);
        Position targetPos = targetGarrison.tile.toPosition();

        boolean wantsMineHere = false;
        if (unit.getSpiderMineCount() > 0 && getGs().getPlayer().hasResearched(org.openbw.bwapi4j.type.TechType.Spider_Mines)) {
            boolean mineNearby = false;
            for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
                if (ally.unitType == UnitType.Terran_Vulture_Spider_Mine && ally.getDistance(targetPos) < 250) {
                    mineNearby = true;
                    break;
                }
            }
            if (!mineNearby && getGs().getGame().getBWMap().isBuildable(targetGarrison.tile, true)) {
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
            } else {
                status = Status.ATTACK;
                attack();
                return;
            }
        }
        UtilMicro.move(unit, targetPos);
    }

    private void combat() {
        UnitInfo toAttack = Util.getRangedTarget(unitInfo, mySim.enemies);
        if (toAttack != null) {
            if (attackUnit != null && attackUnit.equals(toAttack)) return;
            UtilMicro.attack(unitInfo, toAttack);
            attackUnit = toAttack;
        }
    }

    private Position selectNewAttack() {
        Position p = Util.chooseAttackPosition(myUnit.getPosition(), false);
        if (p != null && getGs().getGame().getBWMap().isValidPosition(p)) return p;
        if (getGs().enemyMainBase != null) return getGs().enemyMainBase.getLocation().toPosition();
        return null;
    }

    private UnitInfo getUnitToAttack(Set<UnitInfo> enemies) {
        UnitInfo chosen = null;
        double distB = Double.MAX_VALUE;
        for (UnitInfo u : enemies) {
            if (u.flying || u.unit.isCloaked()) continue;
            double distA = unitInfo.getDistance(u);
            if (chosen == null || distA < distB) {
                chosen = u;
                distB = distA;
            }
        }
        return chosen;
    }

    private void retreat() {
        Position CC = getGs().getNearestCC(myUnit.getPosition(), true);
        if (CC != null) UtilMicro.move(unit, CC);
        else UtilMicro.move(unit, getGs().getPlayer().getStartLocation().toPosition());
        attackPos = null;
        attackUnit = null;
    }

    private void getNewStatus() {
        if (mySim.enemies.isEmpty()) {
            boolean hover = false;
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e.unitType.isBuilding() && e.completed && Util.getWeapon(e, unitInfo).maxRange() > 0) {
                    if (unitInfo.getDistance(e.lastPosition) < 450) {
                        hover = true;
                        break;
                    }
                }
            }
            if (hover && this != designatedScout) {
                status = Status.IDLE;
            } else {
                status = Status.ATTACK;
            }
        } else {
            boolean meleeOnly = checkOnlyMelees();
            if (!meleeOnly && getGs().sim.getSimulation(unitInfo, SimInfo.SimType.GROUND).lose) {
                if (this == designatedScout) {
                    boolean speedAdvantage = true;
                    for (UnitInfo e : mySim.enemies) {
                        if (e.unitType.isBuilding() || e.speed >= unitInfo.speed || (e.flying && !unitInfo.flying) || e.groundRange > unitInfo.groundRange) {
                            speedAdvantage = false;
                            break;
                        }
                    }
                    if (speedAdvantage) {
                        status = Status.KITE;
                        return;
                    }
                }
                boolean hasStaticDefense = mySim.enemies.stream().anyMatch(e -> e.unitType.isBuilding() && e.completed && Util.getWeapon(e, unitInfo).maxRange() > 0);
                if (hasStaticDefense) {
                    status = Status.KITE;
                    if (this == designatedScout) {
                        for (ecgberht.BaseManager.Garrison g : getGs().baseManager.getScoutingBasesSorted()) {
                            if (!g.island && unit.getDistance(g.tile.toPosition()) < 500) {
                                g.lastFrameVisible = getGs().frameCount;
                                break;
                            }
                        }
                    }
                    return;
                }
                status = Util.isInOurBases(unitInfo) ? Status.KITE : Status.RETREAT;
                return;
            }
            if (status == Status.PATROL && actualFrame - lastPatrolFrame > 5) {
                status = Status.COMBAT;
                return;
            }
            int cd = unit.getGroundWeapon().cooldown();
            UnitInfo closestAttacker = Util.getClosestUnit(unitInfo, mySim.enemies, true);
            if (closestAttacker != null && (cd != 0 || unitInfo.getDistance(closestAttacker) < unitInfo.groundRange * 0.6)) {
                status = Status.KITE;
                return;
            }
            if (status == Status.COMBAT || status == Status.ATTACK) {
                /*if (attackUnit != null) {
                    int weaponRange = attackUnit instanceof GroundAttacker ? ((GroundAttacker) attackUnit).getGroundWeaponMaxRange() : 0;
                    if (weaponRange > type.groundWeapon().maxRange()) return;
                }*/
                if (cd > 0) {
                    if (attackUnit != null) {
                        Position predictedPosition = UtilMicro.predictUnitPosition(attackUnit, 2);
                        if (predictedPosition != null && getGs().getGame().getBWMap().isValidPosition(predictedPosition)) {
                            double distPredicted = unit.getDistance(predictedPosition);
                            double distCurrent = unitInfo.getDistance(attackUnit);
                            if (distPredicted > distCurrent) {
                                status = Status.COMBAT;
                                return;
                            } else {
                                attackUnit = null;
                                attackPos = null;
                                status = Status.KITE;
                                return;
                            }
                        }
                    }
                    if (mySim.enemies.isEmpty()) {
                        status = Status.ATTACK;
                        return;
                    }
                    status = Status.COMBAT;
                    return;
                }
            }
            if (status == Status.KITE) {
                UnitInfo closest = getUnitToAttack(mySim.enemies);
                if (closest != null) {
                    double dist = unitInfo.getDistance(closest);
                    double speed = type.topSpeed();
                    double timeToEnter = 0.0;
                    if (speed > .00001) timeToEnter = Math.max(0.0, dist - type.groundWeapon().maxRange()) / speed;
                    if (timeToEnter >= cd) {
                        //status = Status.COMBAT;
                        status = Status.PATROL;
                        attackUnit = closest;
                        return;
                    }
                } else {
                    status = Status.ATTACK;
                    return;
                }
                if (cd == 0) status = Status.COMBAT;
            }
        }
    }

    private boolean checkOnlyMelees() {
        for (UnitInfo e : mySim.enemies) {
            int weaponRange = (int) e.groundRange;
            if ((weaponRange > 32 || e.unit instanceof Bunker) && e.unit.getDistance(unit) < weaponRange)
                return false;
        }
        return true;
    }

    private void kite() {
        //Position kite = UtilMicro.kiteAway(unit, closeEnemies);
        Optional<UnitInfo> closestUnit = mySim.enemies.stream().min(Comparator.comparing(u -> unitInfo.getDistance(u)));
        Position kite = closestUnit.map(unit1 -> UtilMicro.kiteAwayAlt(unit.getPosition(), unit1.position)).orElse(null);
        if (kite == null || !getGs().getGame().getBWMap().isValidPosition(kite)) {
            kite = UtilMicro.kiteAway(unit, mySim.enemies);
            if (kite == null || !getGs().getGame().getBWMap().isValidPosition(kite)) {
                retreat();
                return;
            }
        }
        UtilMicro.move(unit, kite);
    }

    private void attack() {
        if (unit.isAttackFrame()) return;
        attackPos = selectNewAttack();
        if (attackPos == null || !getGs().bw.getBWMap().isValidPosition(attackPos)) {
            attackUnit = null;
            attackPos = null;
            return;
        }
        UtilMicro.attack(unit, attackPos);
        attackUnit = null;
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









