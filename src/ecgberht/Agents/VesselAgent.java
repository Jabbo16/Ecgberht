package ecgberht.Agents;

import ecgberht.Simulation.SimInfo;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.TankMicro;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import bwapi.*;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class VesselAgent extends Agent implements Comparable<Unit> {

    public Unit unit;
    public Squad follow = null;
    private Status status = Status.IDLE;
    private Set<UnitInfo> airAttackers = new TreeSet<>();
    private Position center;
    private Unit target;
    private Unit oldTarget;
    private int lastSpellCastFrame = -100;
    private static final int SPELL_CAST_COOLDOWN = 16;
    private boolean retreatingForRepair = false;
    private Position tankSpot;

    public static final double FOLLOW_ENTER_DIST_PX = 260.0;
    public static final double HOVER_ENTER_DIST_PX = 160.0;
    public static final double KITE_EXIT_DIST_PX = 180.0;
    public static final int REPAIR_RETREAT_HP = 110;
    public static final int REPAIR_RESUME_HP = 180;
    private static final int TANK_SPOT_LEAD_PX = 160; // with the 320 px of sight it covers the 384 px of a Tank
    private static final int MIN_TANKS_FOR_SECOND_VESSEL = 2;
    private static final int BURROWED_NEAR_PX = 384;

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

    /** @return the farthest safe point from the Tank to the aim, or null when not even the Tank is in a safe one */
    public static Position spotAhead(Position tank, Position aim, int maxLead, Predicate<Position> isSafe) {
        double dist = Math.max(1.0, tank.getDistance(aim));
        for (int lead = (int) Math.min(maxLead, dist); lead >= 0; lead -= 32) {
            Position spot = new Position(tank.getX() + (int) ((aim.getX() - tank.getX()) * lead / dist),
                    tank.getY() + (int) ((aim.getY() - tank.getY()) * lead / dist));
            if (isSafe.test(spot)) return spot;
        }
        return null;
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

    /** SCVs are organic too, but they are not worth the energy. */
    public static boolean isIrradiable(UnitType type) {
        return type.isOrganic() && type != UnitType.Terran_SCV;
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
        if (isSiegedTankInDanger(type, isUnderAttack, enemiesInRange)) base = 10_000.0;
        else if (type == UnitType.Terran_Siege_Tank_Siege_Mode || type == UnitType.Terran_Siege_Tank_Tank_Mode) base = 10.0;
        else if (type == UnitType.Terran_Science_Vessel) base = 9.0;
        else if (type.isMechanical()) base = 8.0;
        else if (type == UnitType.Terran_Marine || type == UnitType.Terran_Firebat) base = 3.0;
        double dmgFactor = (double) maxHp / (double) Math.max(1, hp);
        return base * dmgFactor * (isUnderAttack ? 1.4 : 1.0);
    }

    public static boolean isSiegedTankInDanger(UnitType type, boolean isUnderAttack, boolean enemiesInRange) {
        return type == UnitType.Terran_Siege_Tank_Siege_Mode && (isUnderAttack || enemiesInRange);
    }

    /** With Tanks around, the energy of one Defensive Matrix waits for those that are attacked in Siege Mode. */
    public static boolean hasEnergyForMatrix(int energy, boolean siegedTankInDanger, boolean squadHasTanks) {
        int cost = TechType.Defensive_Matrix.energyCost();
        return energy >= (squadHasTanks && !siegedTankInDanger ? 2 * cost : cost);
    }

    public VesselAgent(Unit unit) {
        super(unit);
        this.unit = unit;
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
            tankSpot = follow != null && !hasOtherVessel(follow) ? findTankSpot(follow) : null;
            center = tankSpot != null ? tankSpot : follow != null ? follow.getSquadCenter() : agentFollowCenter;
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
        if (tankSpot == null && attack != null && center.getApproxDistance(attack) > 32.0) {
            double dx = attack.getX() - center.getX();
            double dy = attack.getY() - center.getY();
            double len = Math.hypot(dx, dy);
            targetPos = Util.cropPosition(new Position(
                    center.getX() + (int) Math.round((dx / len) * 80.0),
                    center.getY() + (int) Math.round((dy / len) * 80.0)));
        }
        if (!targetPos.isValid(getGs().getGame())) return;
        if (unit.getPosition().getApproxDistance(targetPos) > 48.0) {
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
        Squad best = bestSquad(s -> true);
        if (best == null || !hasOtherVessel(best)) return best;
        Squad withoutVessel = bestSquad(s -> !hasOtherVessel(s)
                && (tanksOf(s).size() >= MIN_TANKS_FOR_SECOND_VESSEL || hasBurrowedEnemyNear(s)));
        return withoutVessel != null ? withoutVessel : best;
    }

    private Squad bestSquad(Predicate<Squad> filter) {
        Squad chosen = null;
        double scoreMax = -Double.MAX_VALUE;
        for (Squad s : getGs().sqManager.squads.values()) {
            if (s.members.isEmpty() || s.getSquadCenter() == null || !filter.test(s)) continue;
            double dist = Math.max(1.0, unitInfo.getDistance(s.getSquadCenter()));
            double score = Math.pow(s.members.size(), 3) / dist;
            if (chosen == null || score > scoreMax) {
                chosen = s;
                scoreMax = score;
            }
        }
        return chosen;
    }

    /** Squads are new every frame, so only the Vessels that have already run in this one count. */
    private boolean hasOtherVessel(Squad squad) {
        return getGs().mil.agents.values().stream()
                .filter(ag -> ag != this && ag instanceof VesselAgent).map(ag -> (VesselAgent) ag)
                .anyMatch(vessel -> vessel.follow == squad && !vessel.retreatingForRepair);
    }

    private static boolean hasBurrowedEnemyNear(Squad squad) {
        return getGs().unitStorage.getEnemyUnits().values().stream().anyMatch(e -> e.burrowed && e.lastPositionValid
                && e.lastPosition.getApproxDistance(squad.getSquadCenter()) <= BURROWED_NEAR_PX);
    }

    private static List<UnitInfo> tanksOf(Squad squad) {
        return squad.members.stream().filter(m -> Util.isSiegeTank(m.unitType)).collect(Collectors.toList());
    }

    /** Tanks shoot farther than they see, so the Vessel looks from ahead of them where no enemy can shoot it. */
    private Position findTankSpot(Squad squad) {
        List<UnitInfo> tanks = tanksOf(squad);
        ThreatMap tm = getGs().threatMap;
        if (tanks.isEmpty() || tm == null) return null;
        Position aim = getGs().unitStorage.getEnemyUnits().values().stream()
                .filter(e -> Util.isStaticDefense(e) || Util.isSiegeTank(e.unitType))
                .filter(e -> e.lastPosition != null && (e.visible || e.lastPositionValid))
                .filter(e -> tanks.stream().anyMatch(t -> t.getDistance(e) <= TankMicro.SIEGE_MAX_RANGE))
                .min(Comparator.comparingInt(unitInfo::getDistance))
                .map(e -> e.lastPosition).orElse(squad.attack);
        if (aim == null) return null;
        UnitInfo front = tanks.stream().min(Comparator.comparingInt(t -> t.getDistance(aim))).get();
        int lead = squad.status == Squad.Status.REGROUP ? 0 : TANK_SPOT_LEAD_PX;
        return spotAhead(front.position, aim, lead, p -> tm.getAirThreatAtPos(p) == 0);
    }

    private void emp() {
        if (actualFrame - lastSpellCastFrame < SPELL_CAST_COOLDOWN) return;
        UnitInfo targetInfo = getGs().unitStorage.getEnemyUnit(target);
        if (unitInfo.currentOrder == Order.CastEMPShockwave) {
            if (targetInfo != null && oldTarget != null && !target.equals(oldTarget)) {
                UtilMicro.emp(unit, targetInfo.lastPosition);
                getGs().wizard.addEMPed(unit, target);
                oldTarget = target;
                lastSpellCastFrame = actualFrame;
            }
        } else if (targetInfo != null && target.exists() && unitInfo.currentOrder != Order.CastEMPShockwave) {
            UtilMicro.emp(unit, targetInfo.lastPosition);
            getGs().wizard.addEMPed(unit, target);
            oldTarget = target;
            lastSpellCastFrame = actualFrame;
        }
        if (oldTarget != null && (!oldTarget.exists() || oldTarget.getShields() <= 1))
            oldTarget = null;
        if (target != null && (!target.exists() || target.getShields() <= 1))
            target = null;
    }

    private void irradiate() {
        if (actualFrame - lastSpellCastFrame < SPELL_CAST_COOLDOWN) return;
        if (unitInfo.currentOrder == Order.CastIrradiate) {
            if (target != null && oldTarget != null && !target.equals(oldTarget)) {
                UtilMicro.irradiate(unit, target);
                getGs().wizard.addIrradiated(unit, target);
                oldTarget = target;
                lastSpellCastFrame = actualFrame;
            }
        } else if (target != null && target.exists() && unitInfo.currentOrder != Order.CastIrradiate) {
            UtilMicro.irradiate(unit, target);
            getGs().wizard.addIrradiated(unit, target);
            oldTarget = target;
            lastSpellCastFrame = actualFrame;
        }
        if (oldTarget != null && (!oldTarget.exists() || oldTarget.isIrradiated())) oldTarget = null;
        if (target != null && (!target.exists() || target.isIrradiated())) target = null;
    }

    private void dMatrix() {
        if (actualFrame - lastSpellCastFrame < SPELL_CAST_COOLDOWN) return;
        if (unitInfo.currentOrder == Order.CastDefensiveMatrix) {
            if (target != null && oldTarget != null && !target.equals(oldTarget)) {
                UtilMicro.defenseMatrix(unit, target);
                getGs().wizard.addDefenseMatrixed(unit, target);
                oldTarget = target;
                lastSpellCastFrame = actualFrame;
            }
        } else if (target != null && target.exists() && unitInfo.currentOrder != Order.CastDefensiveMatrix) {
            UtilMicro.defenseMatrix(unit, target);
            getGs().wizard.addDefenseMatrixed(unit, target);
            oldTarget = target;
            lastSpellCastFrame = actualFrame;
        }
        if (oldTarget != null && (!oldTarget.exists() || oldTarget.isDefenseMatrixed()))
            oldTarget = null;
        if (target != null && (!target.exists() || target.isDefenseMatrixed())) target = null;
    }

    private Position findPredictiveStorm(Position myPos) {
        if (myPos == null || getGs().getGame() == null) return null;
        double vx = unit.getVelocityX();
        double vy = unit.getVelocityY();
        for (Bullet b : getGs().bullets) {
            if (b == null || !b.exists() || b.getType() != BulletType.Psionic_Storm) {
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
                double d = myPos.getApproxDistance(e.lastPosition);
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
                    getGs().getGame().mapWidth() * 32,
                    getGs().getGame().mapHeight() * 32,
                    144.0);
            UtilMicro.move(unit, Util.cropPosition(new Position(blend[0], blend[1])));
            return;
        }
        Position kite = UtilMicro.kiteAway(unit, airAttackers);
        if (kite == null || !kite.isValid(getGs().getGame())) return;
        UtilMicro.move(unit, kite);
    }

    private void followSquad() {
        if (center == null || !center.isValid(getGs().getGame())) return;
        UtilMicro.move(unit, center);
    }

    private void getNewStatus() {
        SimInfo mySimAir = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.AIR);
        airAttackers.addAll(mySimAir.enemies);
        SimInfo mySimMix = getGs().sim.getSimulation(unitInfo, SimInfo.SimType.MIX);
        boolean chasenByScourge = false;
        boolean sporeColony = false;
        double maxScore = 0;
        Unit chosen = null;
        if (getGs().enemyRace == Race.Zerg && !mySimAir.enemies.isEmpty()) {
            for (UnitInfo u : mySimAir.enemies) {
                if (u.unitType == UnitType.Zerg_Scourge && unit.equals(u.target)) chasenByScourge = true;
                else if (u.unitType == UnitType.Zerg_Spore_Colony && unitInfo.getDistance(u) < u.airRange * 1.2)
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
        if (isCastingOnUnit()) return;
        if (!mySimMix.enemies.isEmpty()) {
            // Irradiate
            Set<UnitInfo> irradiateTargets = new TreeSet<>(mySimMix.enemies);
            for (UnitInfo t : mySimMix.allies) {
                if (Util.isSiegeTank(t.unitType)) {
                    boolean nearFriendlyBio = mySimMix.allies.stream().anyMatch(ally ->
                            ally != t && isIrradiable(ally.unitType) && t.getDistance(ally) <= 64);
                    if (!nearFriendlyBio) irradiateTargets.add(t);
                }
            }
            if (!irradiateTargets.isEmpty() && getGs().getPlayer().hasResearched(TechType.Irradiate) && unit.getEnergy() >= TechType.Irradiate.energyCost()) {
                for (UnitInfo u : irradiateTargets) {
                    if (!u.visible) continue;
                    if (u.unitType.isBuilding() || (u.unitType == UnitType.Zerg_Egg || u.unitType == UnitType.Zerg_Lurker_Egg) || (!isIrradiable(u.unitType) && !Util.isSiegeTank(u.unitType)))
                        continue;
                    if (u.unit.isIrradiated() || u.unit.isStasised())
                        continue;
                    if (getGs().wizard.isUnitIrradiated(u.unit)) continue;
                    int closeUnits = 0;
                    for (UnitInfo close : irradiateTargets) {
                        if (u.equals(close) || !isIrradiable(close.unitType) || close.burrowed) continue;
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
                    if (!u.visible || u.unitType.isBuilding() || u.unitType.isWorker()
                            || u.unit.isIrradiated() || u.unit.isStasised())
                        continue;
                    if (getGs().wizard.isUnitEMPed(u.unit)) continue;
                    double closeShieldScore = 0;
                    for (UnitInfo close : empTargets) {
                        if (u.equals(close)) continue;
                        if (close.lastPosition.getApproxDistance(u.lastPosition) <= WeaponType.EMP_Shockwave.innerSplashRadius())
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
                boolean squadHasTanks = follow != null && !tanksOf(follow).isEmpty();
                for (UnitInfo u : matrixTargets) {
                    if (u.unitType.isBuilding()) continue;
                    if (u.unit.isDefenseMatrixed() || getGs().wizard.isDefenseMatrixed(u.unit))
                        continue;
                    boolean enemyInRange = false;
                    for (UnitInfo e : mySimMix.enemies) {
                        if (e != null && Util.canAttack(e, u) && u.getDistance(e) <= Util.getAttackRange(e, u) + 64) {
                            enemyInRange = true;
                            break;
                        }
                    }
                    boolean tankInDanger = isSiegedTankInDanger(u.unitType, u.unit.isUnderAttack(), enemyInRange);
                    if (!hasEnergyForMatrix(unit.getEnergy(), tankInDanger, squadHasTanks)) continue;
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
                mySimAir.lose && tankSpot == null); // no enemy reaches that place, and alone it loses every simulation
    }

    /** The target is already reserved, so a new choice before the spell goes out would take another one every time. */
    private boolean isCastingOnUnit() {
        return target != null && target.exists()
                && (unitInfo.currentOrder == Order.CastDefensiveMatrix || unitInfo.currentOrder == Order.CastIrradiate);
    }

    private Position repairSpot;

    private void retreat() {
        Position CC = getGs().getNearestCC(myUnit.getPosition(), true);
        if (CC == null) CC = getGs().getPlayer().getStartLocation().toPosition();
        // Beside the CC, not on top of it: SCVs cannot reach a Vessel over a building
        if (repairSpot == null || repairSpot.getApproxDistance(CC) > 320) {
            repairSpot = DropShipAgent.findWalkablePosition(CC, 0, null, false);
        }
        if (unit.getPosition().getApproxDistance(repairSpot) <= 180) UtilMicro.moveExact(unit, repairSpot);
        else UtilMicro.move(unit, repairSpot);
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
        return this.unit.getID() - v1.getID();
    }

    public enum Status {DMATRIX, KITE, FOLLOW, IDLE, RETREAT, IRRADIATE, HOVER, EMP}

}





