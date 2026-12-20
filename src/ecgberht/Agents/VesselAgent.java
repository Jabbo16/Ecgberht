package ecgberht.Agents;

import ecgberht.Simulation.SimInfo;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.*;
import org.openbw.bwapi4j.unit.*;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class VesselAgent extends Agent implements Comparable<Unit> {

    public ScienceVessel unit;
    public Squad follow = null;
    private Status status = Status.IDLE;
    private Set<UnitInfo> airAttackers = new TreeSet<>();
    private Position center;
    private Unit target;
    private Unit oldTarget;
    private int lastSpellCastFrame = -100;
    private static final int SPELL_CAST_COOLDOWN = 16;
    private boolean retreatingForRepair = false;

    public static final double FOLLOW_ENTER_DIST_PX = 260.0;
    public static final double HOVER_ENTER_DIST_PX = 160.0;
    public static final double KITE_EXIT_DIST_PX = 180.0;
    public static final int REPAIR_RETREAT_HP = 110;
    public static final int REPAIR_RESUME_HP = 180;

    /**
     * Pure hysteresis helper for Science Vessel FOLLOW <-> HOVER <-> KITE state selection.
     */
    public static Status choosePositionStatus(
            Status currentStatus,
            double distToCenterPx,
            boolean hasAirEnemies,
            boolean airThreatImmediate,
            boolean simAirLose) {
        if (hasAirEnemies) {
            if (airThreatImmediate || simAirLose) return Status.KITE;
            if (currentStatus == Status.KITE && distToCenterPx < KITE_EXIT_DIST_PX) return Status.KITE;
            return distToCenterPx >= HOVER_ENTER_DIST_PX ? Status.FOLLOW : Status.HOVER;
        }
        if (currentStatus == Status.FOLLOW && distToCenterPx > HOVER_ENTER_DIST_PX) return Status.FOLLOW;
        if (distToCenterPx >= FOLLOW_ENTER_DIST_PX) return Status.FOLLOW;
        return Status.HOVER;
    }

    /**
     * Pure scoring helper for Irradiate targets (adds high priority for Defilers & Ultralisks!).
     */
    public static double scoreIrradiateTarget(UnitType type, boolean burrowed, double percentHealth, int closeOrganicCount) {
        double base = 1.0;
        if (type == UnitType.Zerg_Defiler) base = 24.0;
        else if (type == UnitType.Zerg_Lurker) base = burrowed ? 20.0 : 18.0;
        else if (type == UnitType.Zerg_Ultralisk) base = 14.0;
        else if (type == UnitType.Zerg_Mutalisk) base = 8.0;
        else if (type == UnitType.Zerg_Guardian) base = 10.0;
        else if (type == UnitType.Zerg_Hydralisk) base = 5.0;
        else if (type == UnitType.Zerg_Zergling) base = 2.0;
        double score = base * Math.max(0.2, percentHealth);
        double multiplier = (type == UnitType.Terran_Siege_Tank_Tank_Mode || type == UnitType.Terran_Siege_Tank_Siege_Mode) ? 3.75
                : type == UnitType.Zerg_Lurker ? 2.5
                : type == UnitType.Zerg_Mutalisk ? 2.0 : 1.0;
        return score + multiplier * closeOrganicCount;
    }

    /**
     * Pure scoring helper for EMP targets: prioritizes High Templar & Arbiter ENERGY (Storm/Stasis/Recall)
     * as well as Archon / cluster shields, preventing low-shield HTs with full energy from being ignored.
     */
    public static double scoreEmpTarget(UnitType type, int energy, int shields, double percentShield, double splashShieldValue) {
        if (type == UnitType.Protoss_High_Templar) {
            if (energy >= 50) return 20.0 + energy * 0.2 + splashShieldValue;
            return 2.0 + splashShieldValue * 0.5;
        }
        if (type == UnitType.Protoss_Arbiter) {
            return (energy >= 75 ? 18.0 + energy * 0.15 : 8.0 * percentShield) + splashShieldValue;
        }
        if (type == UnitType.Protoss_Archon || type == UnitType.Protoss_Dark_Archon) {
            return (shields >= 80 ? 12.0 * percentShield : 3.0) + splashShieldValue;
        }
        return (shields >= 40 ? 2.0 * percentShield : 0.0) + splashShieldValue;
    }

    /**
     * Pure helper for Defensive Matrix eligibility: works even between shots (when BWAPI isUnderAttack flickers false)
     * if the unit is damaged or has enemies actively in weapon range.
     */
    public static double scoreDefensiveMatrixTarget(
            UnitType type, int hp, int maxHp, boolean isUnderAttack, boolean enemiesInRange) {
        if (maxHp <= 0 || (!isUnderAttack && !enemiesInRange && hp >= maxHp)) return 0.0;
        double base = 1.0;
        if (type == UnitType.Terran_Siege_Tank_Siege_Mode || type == UnitType.Terran_Siege_Tank_Tank_Mode) base = 10.0;
        else if (type == UnitType.Terran_Science_Vessel) base = 9.0;
        else if (type.isMechanical()) base = 8.0;
        else if (type == UnitType.Terran_Marine || type == UnitType.Terran_Firebat) base = 3.0;
        double dmgFactor = (double) maxHp / (double) Math.max(1, hp);
        return base * dmgFactor * (isUnderAttack ? 1.4 : 1.0);
    }

    public VesselAgent(Unit unit) {
        super(unit);
        this.unit = (ScienceVessel) unit;
    }

    public String statusToString() {
        if (status == Status.IRRADIATE) return "Irradiate";
        if (status == Status.DMATRIX) return "DefenseMatrix";
        if (status == Status.KITE) return "Kite";
        if (status == Status.FOLLOW) return "Follow";
        if (status == Status.RETREAT) return "Retreat";
        if (status == Status.IDLE) return "Idle";
        if (status == Status.HOVER) return "Hover";
        if (status == Status.EMP) return "EMP";
        return "None";
    }

    @Override
    public boolean runAgent() {
        try {
            if (!unit.exists() || unitInfo == null) return true;
            actualFrame = getGs().frameCount;
            frameLastOrder = unit.getLastCommandFrame();
            airAttackers.clear();
            if (frameLastOrder == actualFrame) return false;
            follow = chooseVesselSquad();
            Position agentFollowCenter = follow == null ? chooseFallbackAllyPosition() : null;
            if (follow == null && agentFollowCenter == null) {
                status = Status.RETREAT;
                retreat();
                return false;
            }
            switch (status) {
                case DMATRIX:
                    if (unitInfo.energy < TechType.Defensive_Matrix.energyCost()) {
                        getGs().wizard.defenseMatrixedUnits.remove(unit);
                        status = Status.IDLE;
                        target = null;
                        oldTarget = null;
                    }
                    break;
                case IRRADIATE:
                    if (unitInfo.energy < TechType.Irradiate.energyCost()) {
                        getGs().wizard.irradiatedUnits.remove(unit);
                        status = Status.IDLE;
                        target = null;
                        oldTarget = null;
                    }
                    break;
                case EMP:
                    if (unitInfo.energy < TechType.EMP_Shockwave.energyCost()) {
                        getGs().wizard.EMPedUnits.remove(unit);
                        status = Status.IDLE;
                        target = null;
                        oldTarget = null;
                    }
                    break;
            }
            center = follow != null ? follow.getSquadCenter() : agentFollowCenter;
            if (center == null) {
                status = Status.RETREAT;
                retreat();
                return false;
            }
            getNewStatus();
            switch (status) {
                case IRRADIATE:
                    irradiate();
                    break;
                case DMATRIX:
                    dMatrix();
                    break;
                case KITE:
                    kite();
                    break;
                case FOLLOW:
                    followSquad();
                    break;
                case RETREAT:
                    retreat();
                    break;
                case HOVER:
                    hover();
                    break;
                case EMP:
                    emp();
                    break;
            }
            return false;
        } catch (Exception e) {
            System.err.println("Exception VesselAgent");
            e.printStackTrace();
        }
        return false;
    }

    private void hover() {
        if (center == null) return;
        Position targetPos = center;
        Position attack = follow != null ? follow.attack : null;
        if (attack != null && center.getDistance(attack) > 32.0) {
            double dx = attack.getX() - center.getX();
            double dy = attack.getY() - center.getY();
            double len = Math.hypot(dx, dy);
            targetPos = Util.cropPosition(new Position(
                    center.getX() + (int) Math.round((dx / len) * 80.0),
                    center.getY() + (int) Math.round((dy / len) * 80.0)));
        }
        if (!getGs().getGame().getBWMap().isValidPosition(targetPos)) return;
        if (unit.getPosition().getDistance(targetPos) > 48.0) {
            UtilMicro.moveExact(unit, targetPos);
        }
    }

    private Position chooseFallbackAllyPosition() {
        Position best = null;
        double bestDist = Double.MAX_VALUE;
        for (Agent ag : getGs().mil.agents.values()) {
            if (ag == null || ag == this || ag.myUnit == null || !ag.myUnit.exists()) continue;
            if (ag instanceof VultureAgent || ag instanceof WraithAgent) {
                double d = unitInfo.getDistance(ag.myUnit.getPosition());
                if (d < bestDist) {
                    bestDist = d;
                    best = ag.myUnit.getPosition();
                }
            }
        }
        return best;
    }

    private Squad chooseVesselSquad() {
        Squad chosen = null;
        double scoreMax = -Double.MAX_VALUE;
        for (Squad s : getGs().sqManager.squads.values()) {
            if (s.members.isEmpty() || s.getSquadCenter() == null) continue;
            double dist = Math.max(1.0, unitInfo.getDistance(s.getSquadCenter()));
            double score = Math.pow(s.members.size(), 3) / dist;
            if (chosen == null || score > scoreMax) {
                chosen = s;
                scoreMax = score;
            }
        }
        return chosen;
    }

    private void emp() {
        if (actualFrame - lastSpellCastFrame < SPELL_CAST_COOLDOWN) return;
        if (unitInfo.currentOrder == Order.CastEMPShockwave) {
            if (target != null && oldTarget != null && !target.equals(oldTarget)) {
                UtilMicro.emp(unit, target.getPosition());
                getGs().wizard.addEMPed(unit, (PlayerUnit) target);
                oldTarget = target;
                lastSpellCastFrame = actualFrame;
            }
        } else if (target != null && target.exists() && unitInfo.currentOrder != Order.CastEMPShockwave) {
            UtilMicro.emp(unit, target.getPosition());
            getGs().wizard.addEMPed(unit, (PlayerUnit) target);
            oldTarget = target;
            lastSpellCastFrame = actualFrame;
        }
        if (oldTarget != null && (!oldTarget.exists() || (((PlayerUnit) oldTarget).getShields() <= 1
                && (!(oldTarget instanceof SpellCaster) || ((SpellCaster) oldTarget).getEnergy() < 50))))
            oldTarget = null;
        if (target != null && (!target.exists() || (((PlayerUnit) target).getShields() <= 1
                && (!(target instanceof SpellCaster) || ((SpellCaster) target).getEnergy() < 50))))
            target = null;
    }

    private void irradiate() {
        if (actualFrame - lastSpellCastFrame < SPELL_CAST_COOLDOWN) return;
        if (unitInfo.currentOrder == Order.CastIrradiate) {
            if (target != null && oldTarget != null && !target.equals(oldTarget)) {
                UtilMicro.irradiate(unit, (PlayerUnit) target);
                getGs().wizard.addIrradiated(unit, (PlayerUnit) target);
                oldTarget = target;
                lastSpellCastFrame = actualFrame;
            }
        } else if (target != null && target.exists() && unitInfo.currentOrder != Order.CastIrradiate) {
            UtilMicro.irradiate(unit, (PlayerUnit) target);
            getGs().wizard.addIrradiated(unit, (PlayerUnit) target);
            oldTarget = target;
            lastSpellCastFrame = actualFrame;
        }
        if (oldTarget != null && (!oldTarget.exists() || ((PlayerUnit) oldTarget).isIrradiated())) oldTarget = null;
        if (target != null && (!target.exists() || ((PlayerUnit) target).isIrradiated())) target = null;
    }

    private void dMatrix() {
        if (actualFrame - lastSpellCastFrame < SPELL_CAST_COOLDOWN) return;
        if (unitInfo.currentOrder == Order.CastDefensiveMatrix) {
            if (target != null && oldTarget != null && !target.equals(oldTarget)) {
                UtilMicro.defenseMatrix(unit, (MobileUnit) target);
                getGs().wizard.addDefenseMatrixed(unit, (MobileUnit) target);
                oldTarget = target;
                lastSpellCastFrame = actualFrame;
            }
        } else if (target != null && target.exists() && unitInfo.currentOrder != Order.CastDefensiveMatrix) {
            UtilMicro.defenseMatrix(unit, (MobileUnit) target);
            getGs().wizard.addDefenseMatrixed(unit, (MobileUnit) target);
            oldTarget = target;
            lastSpellCastFrame = actualFrame;
        }
        if (oldTarget != null && (!oldTarget.exists() || ((MobileUnit) oldTarget).isDefenseMatrixed()))
            oldTarget = null;
        if (target != null && (!target.exists() || ((MobileUnit) target).isDefenseMatrixed())) target = null;
    }

    private Position findPredictiveStorm(Position myPos) {
        if (myPos == null || getGs().getGame() == null || getGs().getGame().getBullets() == null) return null;
        double vx = unit.getVelocityX();
        double vy = unit.getVelocityY();
        for (org.openbw.bwapi4j.Bullet b : getGs().getGame().getBullets()) {
            if (b == null || !b.isExists() || b.getType() != org.openbw.bwapi4j.type.BulletType.Psionic_Storm) {
                continue;
            }
            Position bp = b.getPosition();
            if (bp != null && ThreatMap.isPredictiveStormHazard(
                    myPos.getX(), myPos.getY(), vx, vy, bp.getX(), bp.getY(), 108.0)) {
                return bp;
            }
        }
        return null;
    }

    private void kite() {
        Position myPos = unit.getPosition();
        Position home = getGs().getNearestCC(myPos, true);
        if (home == null) home = getGs().getPlayer().getStartLocation().toPosition();
        Position stormThreat = findPredictiveStorm(myPos);
        Position closestThreat = stormThreat;
        if (closestThreat == null) {
            double bestD = Double.MAX_VALUE;
            for (UnitInfo e : airAttackers) {
                if (e == null || e.lastPosition == null) continue;
                double d = myPos.getDistance(e.lastPosition);
                if (d < bestD) {
                    bestD = d;
                    closestThreat = e.lastPosition;
                }
            }
        }
        ThreatMap tm = getGs().threatMap;
        if (tm != null) {
            Position esc = tm.compute360EscapePosition(myPos, closestThreat, home, true, false, 0.0, 0.0, null, 144);
            if (esc != null) {
                UtilMicro.move(unit, esc);
                return;
            }
        }
        if (closestThreat != null && home != null) {
            int[] blend = ThreatMap.computeCornerSafeRetreatPos(
                    myPos.getX(), myPos.getY(),
                    closestThreat.getX(), closestThreat.getY(),
                    home.getX(), home.getY(),
                    getGs().getGame().getBWMap().mapWidth() * 32,
                    getGs().getGame().getBWMap().mapHeight() * 32,
                    144.0);
            UtilMicro.move(unit, Util.cropPosition(new Position(blend[0], blend[1])));
            return;
        }
        Position kite = UtilMicro.kiteAway(unit, airAttackers);
        if (kite == null || !getGs().getGame().getBWMap().isValidPosition(kite)) return;
        UtilMicro.move(unit, kite);
    }

    private void followSquad() {
        if (center == null || !getGs().getGame().getBWMap().isValidPosition(center)) return;
        UtilMicro.move(unit, center);
    }

    private void getNewStatus() {
        SimInfo mySimAir = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.AIR);
        airAttackers.addAll(mySimAir.enemies);
        SimInfo mySimMix = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.MIX);
        boolean chasenByScourge = false;
        boolean sporeColony = false;
        double maxScore = 0;
        PlayerUnit chosen = null;
        if (getGs().enemyRace == Race.Zerg && !mySimAir.enemies.isEmpty()) {
            for (UnitInfo u : mySimAir.enemies) {
                if (u.unit instanceof Scourge && unit.equals(u.target)) chasenByScourge = true;
                else if (u.unit instanceof SporeColony && unitInfo.getDistance(u) < u.airRange * 1.2)
                    sporeColony = true;
                if (chasenByScourge && sporeColony) break;
            }
        }
        ThreatMap tm = getGs().threatMap;
        double predictiveAirThreat = tm != null
                ? tm.getPredictiveAirThreat(unit.getPosition(), unit.getVelocityX(), unit.getVelocityY(), false)
                : 0.0;
        boolean predictiveStorm = findPredictiveStorm(unit.getPosition()) != null;
        if ((chasenByScourge || sporeColony || predictiveStorm || predictiveAirThreat >= 18.0) && !unit.isDefenseMatrixed()) {
            status = Status.KITE;
            return;
        }
        if (!mySimMix.enemies.isEmpty()) {
            // Irradiate
            Set<UnitInfo> irradiateTargets = new TreeSet<>(mySimMix.enemies);
            for (UnitInfo t : mySimMix.allies) {
                if (t.unit instanceof SiegeTank) {
                    boolean nearFriendlyBio = mySimMix.allies.stream().anyMatch(ally ->
                            ally != t && ally.unit instanceof Organic && t.getDistance(ally) <= 64);
                    if (!nearFriendlyBio) irradiateTargets.add(t);
                }
            }
            if (!irradiateTargets.isEmpty() && getGs().getPlayer().hasResearched(TechType.Irradiate) && unit.getEnergy() >= TechType.Irradiate.energyCost()) {
                for (UnitInfo u : irradiateTargets) {
                    if (!u.visible) continue;
                    if (u.unit instanceof Building || u.unit instanceof Egg || (!(u.unit instanceof Organic) && !(u.unit instanceof SiegeTank)))
                        continue;
                    if (u.unit instanceof MobileUnit && (u.unit.isIrradiated() || ((MobileUnit) u.unit).isStasised()))
                        continue;
                    if (getGs().wizard.isUnitIrradiated(u.unit)) continue;
                    int closeUnits = 0;
                    for (UnitInfo close : irradiateTargets) {
                        if (u.equals(close) || !(close.unit instanceof Organic) || close.burrowed) continue;
                        if (u.getDistance(close) <= 32) closeUnits++;
                    }
                    double score = scoreIrradiateTarget(u.unitType, u.burrowed, u.percentHealth, closeUnits);
                    if (chosen == null || score > maxScore) {
                        chosen = u.unit;
                        maxScore = score;
                    }
                }
                if (maxScore >= 5) {
                    status = Status.IRRADIATE;
                    target = chosen;
                    return;
                }
            }
            chosen = null;
            maxScore = 0;

            // EMP
            Set<UnitInfo> empTargets = new TreeSet<>(mySimMix.enemies);
            if (!empTargets.isEmpty() && getGs().getPlayer().hasResearched(TechType.EMP_Shockwave) && unit.getEnergy() >= TechType.EMP_Shockwave.energyCost()) {
                for (UnitInfo u : empTargets) {
                    if (!u.visible || u.unit instanceof Building || u.unit instanceof Worker
                            || (u.unit instanceof MobileUnit && (u.unit.isIrradiated() || ((MobileUnit) u.unit).isStasised())))
                        continue;
                    if (getGs().wizard.isUnitEMPed(u.unit)) continue;
                    double closeShieldScore = 0;
                    for (UnitInfo close : empTargets) {
                        if (u.equals(close)) continue;
                        if (close.lastPosition.getDistance(u.lastPosition) <= WeaponType.EMP_Shockwave.innerSplashRadius())
                            closeShieldScore += close.shields * 0.15;
                    }
                    double score = scoreEmpTarget(u.unitType, u.energy, u.shields, u.percentShield, closeShieldScore);
                    if (chosen == null || score > maxScore) {
                        chosen = u.unit;
                        maxScore = score;
                    }
                }
                if (maxScore >= 12) {
                    status = Status.EMP;
                    target = chosen;
                    return;
                }
            }
            chosen = null;
            maxScore = 0;
        }
        if (!mySimMix.allies.isEmpty() && !mySimMix.enemies.isEmpty()) {
            // Defensive Matrix (works even between shots when isUnderAttack flickers false!)
            Set<UnitInfo> matrixTargets = new TreeSet<>(mySimMix.allies);
            if (!matrixTargets.isEmpty() && unit.getEnergy() >= TechType.Defensive_Matrix.energyCost()) {
                for (UnitInfo u : matrixTargets) {
                    if (!(u.unit instanceof MobileUnit)) continue;
                    if (((MobileUnit) u.unit).isDefenseMatrixed() || getGs().wizard.isDefenseMatrixed((MobileUnit) u.unit))
                        continue;
                    boolean enemyInRange = false;
                    for (UnitInfo e : mySimMix.enemies) {
                        if (e != null && Util.canAttack(e, u) && u.getDistance(e) <= Util.getAttackRange(e, u) + 64) {
                            enemyInRange = true;
                            break;
                        }
                    }
                    double score = scoreDefensiveMatrixTarget(
                            u.unitType, u.health, u.unitType.maxHitPoints(), u.unit.isUnderAttack(), enemyInRange);
                    if (chosen == null || score > maxScore) {
                        chosen = u.unit;
                        maxScore = score;
                    }
                }
                if (maxScore >= 8.0) {
                    status = Status.DMATRIX;
                    target = chosen;
                    return;
                }
            }
        }
        if ((status == Status.IRRADIATE || status == Status.DMATRIX || status == Status.EMP) && target != null) return;
        int hp = unit.getHitPoints();
        if (hp <= REPAIR_RETREAT_HP) retreatingForRepair = true;
        else if (hp >= REPAIR_RESUME_HP) retreatingForRepair = false;
        if (retreatingForRepair && !getGs().testScenarioMode) {
            status = Status.RETREAT;
            return;
        }
        boolean needDetectionForCloaked = mySimMix.enemies.stream()
                .anyMatch(e -> e != null && (e.unitType == UnitType.Protoss_Dark_Templar || e.burrowed || e.cloaked));
        double distToCenter = Util.broodWarDistance(unit.getPosition(), center);
        if (mySimAir.enemies.isEmpty() && mySimMix.lose && !needDetectionForCloaked) {
            status = Status.RETREAT;
            return;
        }
        status = choosePositionStatus(
                status,
                distToCenter,
                !mySimAir.enemies.isEmpty(),
                unit.isUnderAttack() || chasenByScourge || sporeColony,
                mySimAir.lose);
    }

    private void retreat() {
        Position CC = getGs().getNearestCC(myUnit.getPosition(), true);
        if (CC != null) UtilMicro.move(unit, CC);
        else UtilMicro.move(unit, getGs().getPlayer().getStartLocation().toPosition());
        attackPos = null;
        attackUnit = null;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this.unit) return true;
        if (!(o instanceof VesselAgent)) return false;
        VesselAgent vessel = (VesselAgent) o;
        return unit.equals(vessel.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(unit);
    }

    @Override
    public int compareTo(Unit v1) {
        return this.unit.getId() - v1.getId();
    }

    public enum Status {DMATRIX, KITE, FOLLOW, IDLE, RETREAT, IRRADIATE, HOVER, EMP}

}





