package ecgberht;

import bwem.CPPath;
import bwem.ChokePoint;
import ecgberht.Agents.VultureTactics;
import ecgberht.Simulation.SimInfo;
import ecgberht.Util.FocusFire;
import ecgberht.Util.MutablePair;
import ecgberht.Util.RangedMicro;
import ecgberht.Util.SquadMovement;
import ecgberht.Util.TankMicro;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import bwapi.*;

import java.util.*;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class Squad implements Comparable<Squad> {

    private static boolean stimResearched;
    private static final Set<Integer> unitsRegroupingInAdvance = new HashSet<>();
    private static final Set<Integer> unitsWaitingForStragglers = new HashSet<>();
    private static final Map<Integer, Integer> unitRegroupRetreatUntilFrame = new HashMap<>();
    private static final Set<Integer> unitsPullingBackLowHp = new HashSet<>();
    private static final Map<Integer, Integer> unitLurkerDodgeUntilFrame = new HashMap<>();
    // unitId -> {lastProgressFrame, lastX, lastY} for detecting ground units jammed on neutral blockers
    private static final Map<Integer, int[]> unitGroundProgress = new HashMap<>();

    public static void resetStaticState() {
        stimResearched = false;
        unitsRegroupingInAdvance.clear();
        unitsWaitingForStragglers.clear();
        unitRegroupRetreatUntilFrame.clear();
        unitsPullingBackLowHp.clear();
        unitLurkerDodgeUntilFrame.clear();
        unitGroundProgress.clear();
    }

    public Position attack;
    public Set<UnitInfo> members = new TreeSet<>();
    public Status status;
    private Position center;
    private Integer id;
    SimInfo squadSim;
    private boolean medicOnly = false;
    boolean lose;
    private Status previousStatus = Status.IDLE;
    private int lastStatusChangeFrame = -1000;
    private double squadMedianForwardProj = 0.0;
    private int squadGroundCount = 0;
    private Map<Integer, Integer> squadSlotIndex = new HashMap<>();
    private Position cachedAdvanceWaypoint = null;

    // Per-frame cached tank push coordination state (computed in runSquad)
    private int squadTankCount = 0;
    private int squadSiegedTankCount = 0;
    private int squadTransitioningTankCount = 0;
    private int withdrawGuardTankId = -1;
    private Position squadTankCenter = null;
    private Position squadSiegedTankCenter = null;
    private boolean squadInPushZone = false;
    private boolean squadTanksShellingStaticDef = false;
    private Set<Integer> vanguardTankIds = new HashSet<>();
    private List<int[]> squadUndetectedLurkerCoords = new ArrayList<>();
    private List<int[]> squadActiveSpineRays = new ArrayList<>();
    /** Enemies that the units may chase. */
    private Set<UnitInfo> squadTargets;
    /** The army fights where it is, because it cannot leave in time. */
    private boolean cornered = false;

    Squad(int id, Position center, SimInfo squadSim) {
        this.id = id;
        this.lose = squadSim.lose;
        this.squadSim = squadSim;
        for (UnitInfo m : squadSim.allies) {
            if (isArmyUnit(m.unit) && !getGs().mil.agents.containsKey(m.unit))
                this.members.add(m);
        }
        status = Status.IDLE;
        this.previousStatus = status;
        this.lastStatusChangeFrame = getGs().frameCount;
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
        if (u.getType().isBuilding())
            return false;
        if (u.getType() == UnitType.Terran_SCV
                && (getGs().getStrat().name.equals("ProxyBBS") || getGs().getStrat().name.equals("ProxyEightRax")))
            return true;
        if (u.getTransport() != null)
            return false;
        return u.getType() == UnitType.Terran_Marine || u.getType() == UnitType.Terran_Medic || Util.isSiegeTank(u.getType()) || u.getType() == UnitType.Terran_Firebat
                || u.getType() == UnitType.Terran_Vulture || u.getType() == UnitType.Terran_Wraith || u.getType() == UnitType.Terran_Goliath || u.getType() == UnitType.Terran_Valkyrie
                || u.getType() == UnitType.Terran_Ghost || u.getType() == UnitType.Terran_Battlecruiser;
    }

    public void setStatus(Status newStatus, int frameCount) {
        if (newStatus == null) return;
        if (this.status != newStatus) {
            this.status = newStatus;
            this.previousStatus = newStatus;
            this.lastStatusChangeFrame = frameCount;
        } else {
            this.previousStatus = newStatus;
        }
    }

    public int getLastStatusChangeFrame() {
        return lastStatusChangeFrame;
    }

    public boolean isLosing() {
        return status == Status.REGROUP && !getGs().sqManager.siegeLine.isHeldBy(this);
    }

    public boolean hasActiveSimEnemies() {
        return squadSim != null && squadSim.enemies != null && !squadSim.enemies.isEmpty();
    }

    /** SendDefenders picks the squads that defend, so the other ones keep their status while the base is attacked. */
    static Status inheritedStatus(Status previous, boolean baseAttacked, int framesSinceChange) {
        boolean defenseOver = previous == Status.DEFENSE && !baseAttacked
                && framesSinceChange >= SquadMovement.DEFENSE_MIN_HOLD_FRAMES;
        return defenseOver ? Status.IDLE : previous;
    }

    public void inheritTemporalState(Squad prev) {
        if (prev == null) return;
        this.previousStatus = prev.status;
        this.lastStatusChangeFrame = prev.lastStatusChangeFrame;
        this.cornered = prev.cornered;
        this.status = inheritedStatus(prev.status, getGs().mil.defense, getGs().frameCount - prev.lastStatusChangeFrame);
        if (prev.attack != null && (this.status == Status.ATTACK || this.status == Status.ADVANCE || this.status == Status.DEFENSE
                || this.status == Status.CONTAIN)) {
            this.attack = prev.attack;
        }
    }

    private Position computeAdvanceWaypoint(Position from, Position to) {
        if (from == null || to == null) return to;
        Position wp = UtilMicro.resolveGroundWaypoint(from, to);
        return wp != null ? wp : to;
    }

    /**
     * Resolves a neutral-blocker-aware waypoint for an individual unit moving toward {@code goal}.
     * Flying units move directly; ground units route via unblocked BWEM chokes and ThreatMap detours.
     */
    private Position resolveUnitGroundGoal(UnitInfo u, Position goal) {
        if (u == null || goal == null || u.flying || u.position == null) return goal;
        Position wp = UtilMicro.resolveGroundWaypoint(u.position, goal);
        return wp != null ? wp : goal;
    }

    /**
     * Tracks whether a ground unit attempting to advance has failed to move >= 16px for >= 36 frames.
     */
    private boolean isGroundUnitStuck(UnitInfo u) {
        if (u == null || u.flying || u.unit == null || u.position == null) return false;
        int uid = u.unit.getID();
        int frame = getGs().frameCount;
        int[] st = unitGroundProgress.get(uid);
        if (st == null || frame < st[0] || frame - st[0] > 180) {
            unitGroundProgress.put(uid, new int[]{frame, u.position.getX(), u.position.getY()});
            return false;
        }
        int dx = u.position.getX() - st[1];
        int dy = u.position.getY() - st[2];
        if (dx * dx + dy * dy >= 16 * 16) {
            st[0] = frame;
            st[1] = u.position.getX();
            st[2] = u.position.getY();
            return false;
        }
        return frame - st[0] >= 36;
    }

    /**
     * If a ground combat unit has no unblocked path to {@code goal} OR is stuck right beside a
     * destructible neutral building blocking its path (with no enemy combat threat in range),
     * issues an explicit attack against the neutral blocker so the squad clears the choke.
     */
    private boolean tryClearDestructibleNeutralBlocker(UnitInfo u, Position goal, boolean hasEnemyInRange) {
        if (u == null || u.flying || u.position == null || goal == null || hasEnemyInRange) return false;
        if (!Util.isAttacker(u.unitType) || u.unitType == UnitType.Terran_Medic) return false;
        if ((getGs().frameCount + u.unit.getID()) % 12 != 0) return false;
        boolean noUnblockedPath = Util.getGroundDistance(u.position, goal) == Integer.MAX_VALUE;
        boolean stuck = isGroundUnitStuck(u);
        if (!noUnblockedPath && !stuck) return false;
        double range = u.groundRange > 0 ? u.groundRange : 128.0;
        Unit blocker = UtilMicro.findDestructibleNeutralBlocker(
                u.position, goal, range, stuck, noUnblockedPath, false);
        if (blocker != null) {
            return UtilMicro.attackNeutral(u, blocker);
        }
        return false;
    }

    public boolean isMedicOnly() {
        return medicOnly;
    }

    public Position getSquadCenter() {
        return center;
    }

    /**
     * Pure guard against choke-arrival deadlocks: never apply backward/lateral formation
     * offsets (e.g. -120px SiegeTank, -60px Medic) to intermediate choke waypoints, which
     * mathematically prevented units from ever arriving within the 112px choke radius.
     */
    public static boolean shouldApplyFormationOffset(double distUnitGoalToFinalAttackPx) {
        return distUnitGoalToFinalAttackPx <= 160.0;
    }

    private Position resolveGoalWithOptionalFormation(UnitInfo u, Position unitGoal, Position finalAttack) {
        if (unitGoal == null) return null;
        if (finalAttack == null || shouldApplyFormationOffset(unitGoal.getApproxDistance(finalAttack))) {
            return getFormationPosition(u, unitGoal, false);
        }
        return unitGoal;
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
                    && center.isValid(getGs().getGame())
                    && (u.flying || getGs().getGame().isWalkable(center.toWalkPosition()))) {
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
            if (u.unitType == UnitType.Terran_Firebat)
                bias = 150;
            else if (u.unitType == UnitType.Terran_Marine)
                bias = 0;
            else if (u.unitType == UnitType.Terran_Medic)
                bias = -60;
            else if (Util.isSiegeTank(u.unitType))
                bias = -120;
            else if (u.unitType == UnitType.Terran_Goliath)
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

        Position targetFormation;
        boolean nearFinalAttack = attack != null && target.equals(attack);
        if (!allowRegroupToCenter && nearFinalAttack && dist <= 480.0 && squadSlotIndex.containsKey(u.unit.getID())) {
            int roleDepth = 0;
            if (u.unitType == UnitType.Terran_Firebat || u.unitType == UnitType.Terran_Vulture) roleDepth = -40;
            else if (u.unitType == UnitType.Terran_Medic) roleDepth = 55;
            else if (Util.isSiegeTank(u.unitType)) roleDepth = 110;
            int[] slot = SquadMovement.computeConcaveSlot(
                    (int) targetX, (int) targetY,
                    center.getX(), center.getY(),
                    squadSlotIndex.get(u.unit.getID()), Math.max(1, squadSlotIndex.size()),
                    (int) Math.min(240.0, Math.max(120.0, dist * 0.55)), roleDepth);
            targetFormation = Util.cropPosition(quantizeToTileCenter(slot[0], slot[1]));
        } else {
            targetFormation = Util.cropPosition(quantizeToTileCenter((int) targetX + offsetX, (int) targetY + offsetY));
        }

        if (targetFormation.isValid(getGs().getGame())
                && (u.flying || getGs().getGame().isWalkable(targetFormation.toWalkPosition()))) {
            return targetFormation;
        }

        return target;
    }

    /** Snaps formation positions to 32px tile centers so tiny squad-center drift doesn't churn AttackMove orders. */
    private static Position quantizeToTileCenter(int x, int y) {
        return new Position((x / 32) * 32 + 16, (y / 32) * 32 + 16);
    }

    /** Deterministic per-unit idle stop factor (0.5..0.9) replacing ThreadLocalRandom to prevent Stop/AttackMove flicker. */
    private static double getDeterministicIdleStopFactor(int unitId) {
        return 0.5 + (Math.abs(unitId) % 5) * 0.1;
    }

    private void stopWithCooldown(Unit unit) {
        if (unit != null && SquadMovement.shouldIssueStopCommand(getGs().frameCount, unit.getLastCommandFrame())) {
            UtilMicro.stop(unit);
        }
    }

    /** @return true when only flyers attack and most of the squad cannot hit them, so to wait for them is useless */
    public boolean leavesToOthers(Collection<UnitInfo> attackers) {
        int airShooters = (int) members.stream().filter(m -> Util.isAirAttacker(m.unitType)).count();
        int fighters = (int) members.stream().filter(m -> m.unitType != UnitType.Terran_Medic).count();
        return !attackers.isEmpty() && attackers.stream().allMatch(e -> e.flying)
                && SquadMovement.leavesFlyersToOthers(attackers.size(), airShooters, fighters);
    }

    public boolean canShootUp() {
        return members.stream().anyMatch(m -> Util.isAirAttacker(m.unitType));
    }

    public void giveAttackOrder(Position pos) {
        if (pos != null && !pos.equals(attack))
            attack = pos;
    }

    int getSquadMembersCount() {
        int count = 0;
        for (UnitInfo u : members) {
            count++;
            if (u.unitType == UnitType.Terran_Goliath || Util.isSiegeTank(u.unitType) || u.unitType == UnitType.Terran_Vulture
                    || u.unitType == UnitType.Terran_Wraith || u.unitType == UnitType.Terran_Valkyrie)
                count++;
        }
        return count;
    }

    private void setSquadStatus() {
        medicOnly = members.stream().noneMatch(u -> u.unitType != UnitType.Terran_Medic);
        if (status == Status.DEFENSE) {
            previousStatus = Status.DEFENSE;
            cornered = false;
            return;
        }
        if (cornered) status = Status.REGROUP; // Only the army of Containment follows its orders
        Status desired = status;
        // To run from a few flyers only gives them more time to shoot
        boolean ignoresFlyers = squadSim.enemies.size() <= SquadMovement.FEW_FLYERS && leavesToOthers(squadSim.enemies);
        Set<UnitInfo> enemies = ignoresFlyers ? Collections.emptySet() : squadSim.enemies;
        boolean holds = cornered && !enemies.isEmpty() && getGs().frameCount - lastStatusChangeFrame < Containment.MIN_HOLD_FRAMES
                && members.stream().anyMatch(u -> Util.isSiegeTank(u.unitType));
        boolean lose = squadSim.lose && !ignoresFlyers || holds;
        Set<UnitInfo> landedEnemies = enemies.stream()
                .filter(e -> !e.isFloatingBuilding()).collect(Collectors.toSet());
        boolean pureMicroScenario = getGs().testScenarioMode && getGs().CCs.isEmpty() && !getGs().hasAnyOwnSCV();
        Containment containment = getGs().sqManager.containment;
        boolean ordered = !medicOnly && (status == Status.CONTAIN || containment.isAttacking(this));
        if (ordered) {
            desired = containment.getOrder();
            if (desired == Status.ATTACK && enemies.isEmpty()) desired = Status.ADVANCE;
        } else if (status != Status.IDLE && ((lose && !pureMicroScenario) || medicOnly))
            desired = Status.REGROUP;
        else if (status == Status.REGROUP && (!lose || pureMicroScenario) && !medicOnly) {
            desired = enemies.isEmpty() ? Status.IDLE : Status.ATTACK;
        } else if (status == Status.ATTACK && enemies.isEmpty())
            desired = Status.ADVANCE;
        else if (status == Status.ADVANCE && !enemies.isEmpty()) {
            desired = (!lose || pureMicroScenario) ? Status.ATTACK : Status.REGROUP;
        } else if (status == Status.IDLE && !landedEnemies.isEmpty() && !IntelligenceAgency.enemyIsRushing()
                && (pureMicroScenario || getGs().mil.defendPosition == null || getGs().mil.defendPosition.getApproxDistance(center) <= 350)) {
            desired = (!lose || pureMicroScenario) ? Status.ATTACK : Status.REGROUP;
            if (desired == Status.ATTACK) {
                UnitInfo closestE = Util.getClosestUnit(members.iterator().next(), landedEnemies, false);
                if (closestE != null && closestE.lastPosition != null) {
                    attack = closestE.lastPosition;
                }
            }
        }
        boolean holdsLine = !ordered && getGs().sqManager.siegeLine.isHeldBy(this);
        if (holdsLine) desired = Status.REGROUP;
        Position target = ordered || medicOnly ? null : getGs().sqManager.siegeLine.getTarget(this);
        if (target != null) {
            attack = target;
            desired = enemies.isEmpty() ? Status.ADVANCE : Status.ATTACK;
        }
        int frame = getGs().frameCount;
        boolean urgentRetreat = ordered || holdsLine || SquadMovement.isUrgentRetreat(
                medicOnly,
                lose,
                members.size(),
                squadSim != null && squadSim.enemies != null ? squadSim.enemies.size() : 0);
        Status resolved = SquadMovement.resolveStatusWithHysteresis(
                previousStatus, desired, frame - lastStatusChangeFrame, false, urgentRetreat); // The defenders returned above
        if (resolved == Status.REGROUP && !medicOnly && (status == Status.ATTACK || status == Status.ADVANCE) && !holdsLine && containment.starts(this))
            resolved = Status.CONTAIN;
        boolean leaves = !medicOnly && !holdsLine && (resolved == Status.REGROUP || resolved == Status.CONTAIN && lose);
        Position stand = null;
        if (leaves) stand = holds && !containment.isUnderFixedThreat(attack) ? attack
                : findStand(resolved == Status.CONTAIN ? containment.getPlace() : null);
        if (stand != null && !cornered) lastStatusChangeFrame = frame;
        cornered = stand != null;
        if (cornered) resolved = Status.CONTAIN;
        if (resolved == Status.CONTAIN) attack = cornered ? stand : containment.getPlace();
        if (resolved != previousStatus) {
            lastStatusChangeFrame = frame;
            previousStatus = resolved;
        }
        status = resolved;
    }

    /**
     * @param goal where the army goes, or null when it goes home
     * @return the middle of our Tanks when most enemies reach them on the way, or null when they can leave
     */
    private Position findStand(Position goal) {
        List<UnitInfo> tanks = members.stream().filter(u -> Util.isSiegeTank(u.unitType)).collect(Collectors.toList());
        if (tanks.size() < Containment.MIN_TANKS || !getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) return null;
        Position middle = new Position((int) tanks.stream().mapToInt(u -> u.lastPosition.getX()).average().orElse(0),
                (int) tanks.stream().mapToInt(u -> u.lastPosition.getY()).average().orElse(0));
        if (getGs().sqManager.containment.isUnderFixedThreat(middle)) return null;
        if (goal == null) goal = getGs().getNearestCC(middle, true);
        if (goal == null) goal = getGs().getPlayer().getStartLocation().toPosition();
        double goalDist = middle.getDistance(goal);
        double speed = getGs().getPlayer().topSpeed(UnitType.Terran_Siege_Tank_Tank_Mode);
        List<UnitInfo> enemies = squadSim.enemies.stream()
                .filter(e -> !e.flying && !e.unitType.isBuilding() && !e.unitType.isWorker() && Util.getWeapon(e.unitType) != WeaponType.None)
                .collect(Collectors.toList());
        long faster = enemies.stream()
                .filter(e -> !e.isUndetected() && SquadMovement.isCaught(middle.getDistance(e.lastPosition), e.player.topSpeed(e.unitType), speed, goalDist))
                .count();
        return faster * 2 > enemies.size() ? middle : null; // A few fast units must not stop the whole army
    }

    boolean isCornered() {
        return cornered;
    }

    void updateSquad() {
        if (members.isEmpty())
            return;
        if (!stimResearched && getGs().getPlayer().hasResearched(TechType.Stim_Packs))
            stimResearched = true;
        setSquadStatus();
    }

    void runSquad() {
        computeTankPushState();
        computeSquadMovementState();
        computeSquadLurkerState();
        squadTargets = status == Status.CONTAIN
                ? getGs().sqManager.containment.getReachable(squadSim.enemies, attack) : squadSim.enemies;
        List<Position> activeFriendlyMineHazards = collectActiveFriendlyMineHazards();
        List<int[]> activeScarabHazards = collectActiveScarabHazards();
        Set<Unit> marinesToHeal = new HashSet<>();
        Map<Integer, Integer> reservedSiegeDamage = new HashMap<>();
        int[] activeTankTransitions = new int[]{ squadTransitioningTankCount };
        int stimsIssuedThisFrame = 0;
        for (UnitInfo u : members) {
            try {
                if (u.unit.isLockedDown() || u.unit.isMaelstrommed() || u.unit.isStasised()
                        || u.unit.getTransport() != null)
                    continue;
                if (u.unitType == UnitType.Terran_Marine && isAssignedToBunker(u))
                    continue;
                if (!activeFriendlyMineHazards.isEmpty() && dodgeFriendlySpiderMine(u, activeFriendlyMineHazards))
                    continue;
                if (!activeScarabHazards.isEmpty() && dodgeIncomingScarab(u, activeScarabHazards))
                    continue;
                if (u.unit.isIrradiated() && handleIrradiatedUnit(u))
                    continue;
                if (u == getGs().sqManager.scoutEjector) {
                    UtilMicro.attack(u, getGs().scoutInBase);
                    continue;
                }
                if ((u.unitType == UnitType.Terran_Marine || u.unitType == UnitType.Terran_Firebat) && shouldStim(u, stimsIssuedThisFrame)) {
                    UtilMicro.stim(u.unit);
                    stimsIssuedThisFrame++;
                }
                if (u.unitType == UnitType.Terran_Medic)
                    microMedic(u, marinesToHeal);
                else if (Util.isSiegeTank(u.unitType))
                    microTank(u, reservedSiegeDamage, activeTankTransitions);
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

    private void computeTankPushState() {
        squadTankCount = 0;
        squadSiegedTankCount = 0;
        squadTransitioningTankCount = 0;
        withdrawGuardTankId = -1;
        squadTankCenter = null;
        squadSiegedTankCenter = null;
        squadInPushZone = false;
        squadTanksShellingStaticDef = false;
        vanguardTankIds.clear();

        int frame = getGs().frameCount;
        List<UnitInfo> tanks = new ArrayList<>();
        long sumX = 0, sumY = 0;
        long siegedSumX = 0, siegedSumY = 0;
        for (UnitInfo m : members) {
            if (m != null && Util.isSiegeTank(m.unitType) && m.unit.exists()) {
                Unit st = m.unit;
                tanks.add(m);
                sumX += m.position.getX();
                sumY += m.position.getY();
                if (st.isSieged()) {
                    squadSiegedTankCount++;
                    siegedSumX += m.position.getX();
                    siegedSumY += m.position.getY();
                }
                TankMicro.TankState stState = TankMicro.getOrCreateState(st.getID());
                if (TankMicro.isTransitioningOrPending(
                        st.isSieged(),
                        TankMicro.isTransitioning(st, m.currentOrder),
                        stState.lastSiegeFrame,
                        stState.lastUnsiegeFrame,
                        frame)) {
                    squadTransitioningTankCount++;
                }
            }
        }
        squadTankCount = tanks.size();
        if (squadTankCount == 0) return;

        squadTankCenter = new Position((int) (sumX / squadTankCount), (int) (sumY / squadTankCount));
        if (squadSiegedTankCount > 0) {
            squadSiegedTankCenter = new Position((int) (siegedSumX / squadSiegedTankCount), (int) (siegedSumY / squadSiegedTankCount));
        }

        // Select 1 front-most sieged tank as withdraw rearguard when squad is regrouping under threat
        if (status == Status.REGROUP && squadTankCount >= 2 && squadSiegedTankCount >= 1) {
            int alliesInDanger = 0;
            boolean hasRetreatingUnsiegedTank = false;
            for (UnitInfo m : members) {
                if (m == null || m.unit == null || !m.unit.exists() || m.flying) continue;
                boolean far = getGs().sim.farFromFight(m, squadSim, false);
                if (!far) {
                    alliesInDanger++;
                }
                if (Util.isSiegeTank(m.unitType) && !m.unit.isSieged() && !far) {
                    hasRetreatingUnsiegedTank = true;
                }
            }
            boolean hasAlliesNeedingCover = alliesInDanger >= 2 || hasRetreatingUnsiegedTank || squadTransitioningTankCount > 0;
            List<TankMicro.WithdrawGuardCandidate> candidates = new ArrayList<>(tanks.size());
            for (UnitInfo t : tanks) {
                Unit st = t.unit;
                boolean isSieged = st.isSieged();
                boolean hasCombatTarget = false;
                int meleeClose = 0;
                int minThreatDist = Integer.MAX_VALUE;
                for (UnitInfo e : squadSim.enemies) {
                    if (e == null || e.flying || !e.visible || e.isUndetected()) continue;
                    boolean isStatic = Util.isStaticDefense(e);
                    boolean isCombat = isStatic || (!e.unitType.isBuilding() && (e.unitType.canAttack() || e.unitType.isSpellcaster()));
                    if (!isCombat) continue;
                    int d = t.getDistance(e);
                    if (d < minThreatDist) minThreatDist = d;
                    if (d >= TankMicro.SIEGE_MIN_RANGE && d <= TankMicro.SIEGE_MAX_RANGE) {
                        hasCombatTarget = true;
                    }
                    boolean isMelee = !e.unitType.isBuilding()
                            && (e.unitType == UnitType.Protoss_Zealot || e.unitType == UnitType.Zerg_Zergling
                            || e.unitType == UnitType.Protoss_Dark_Templar || e.groundRange <= 32);
                    if (isMelee && d < TankMicro.SIEGE_MIN_RANGE + 16) {
                        meleeClose++;
                    }
                }
                int escorts = 0;
                for (UnitInfo ally : squadSim.allies) {
                    if (ally == null || ally == t || ally.flying || !ally.unit.exists()) continue;
                    if (ally.unitType == UnitType.Terran_Marine || ally.unitType == UnitType.Terran_Firebat || ally.unitType == UnitType.Terran_Vulture
                            || ally.unitType == UnitType.Terran_Goliath || ally.unitType == UnitType.Terran_Bunker) {
                        if (t.getDistance(ally) <= 192) escorts++;
                    }
                }
                boolean unpeeledSwarm = meleeClose > 0 && (escorts == 0 || meleeClose >= 3 || !hasCombatTarget);
                candidates.add(new TankMicro.WithdrawGuardCandidate(
                        st.getID(), isSieged, hasCombatTarget, unpeeledSwarm, minThreatDist, t.percentHealth));
            }
            withdrawGuardTankId = TankMicro.selectWithdrawGuardTankId(candidates, hasAlliesNeedingCover);
        }

        if (attack != null) {
            tanks.sort(Comparator.comparingInt(t -> t.getDistance(attack)));
            int vanguardSize = Math.max(1, squadTankCount / 2);
            for (int i = 0; i < vanguardSize && i < tanks.size(); i++) {
                vanguardTankIds.add(tanks.get(i).unit.getID());
            }
            double pushDx = attack.getX() - squadTankCenter.getX();
            double pushDy = attack.getY() - squadTankCenter.getY();
            double pushLen = Math.sqrt(pushDx * pushDx + pushDy * pushDy);
            // In push zone only when still advancing toward attack (>260px away) and a fresh threat lies ahead
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e == null || e.flying || e.lastPosition == null || !e.lastPositionValid) continue;
                boolean isGroundStatic = e.unitType == UnitType.Protoss_Photon_Cannon
                        || e.unitType == UnitType.Zerg_Sunken_Colony
                        || e.unitType == UnitType.Terran_Bunker;
                boolean isFreshMobile = (e.visible || frame - e.lastVisibleFrame <= 24 * 10)
                        && (e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                        || e.unitType == UnitType.Zerg_Lurker
                        || (!e.unitType.isBuilding() && e.unitType.canAttack() && e.visible));
                if (!isGroundStatic && !isFreshMobile) continue;
                double d = squadTankCenter.getApproxDistance(e.lastPosition);
                if (isGroundStatic && d <= TankMicro.SIEGE_MAX_RANGE && squadSiegedTankCount > 0) {
                    squadTanksShellingStaticDef = true;
                }
                if (pushLen > 260.0 && d <= TankMicro.LEAPFROG_PUSH_ZONE_PX) {
                    double forwardDot = ((e.lastPosition.getX() - squadTankCenter.getX()) * pushDx
                            + (e.lastPosition.getY() - squadTankCenter.getY()) * pushDy) / pushLen;
                    if (forwardDot >= -64.0) {
                        squadInPushZone = true;
                    }
                }
            }
        }
    }

    private void computeSquadMovementState() {
        squadSlotIndex.clear();
        squadMedianForwardProj = 0.0;
        squadGroundCount = 0;
        cachedAdvanceWaypoint = attack;
        if (center == null || attack == null || members.isEmpty()) return;

        cachedAdvanceWaypoint = computeAdvanceWaypoint(center, attack);

        double dx = attack.getX() - center.getX();
        double dy = attack.getY() - center.getY();
        double len = Math.sqrt(dx * dx + dy * dy);
        List<UnitInfo> activeMembers = new ArrayList<>();
        List<Double> projs = new ArrayList<>();
        for (UnitInfo m : members) {
            if (m == null || m.unit == null || !m.unit.exists()) continue;
            activeMembers.add(m);
            if (!m.flying) squadGroundCount++;
            if (len > 1.0 && !m.flying) {
                double proj = ((m.position.getX() - center.getX()) * dx + (m.position.getY() - center.getY()) * dy) / len;
                projs.add(proj);
            }
        }
        // Sort concave slots by lateral projection perpendicular to center->attack so units don't cross paths
        if (len > 1.0) {
            double perpX = -dy / len;
            double perpY = dx / len;
            activeMembers.sort(Comparator.comparingDouble(m ->
                    (m.position.getX() - center.getX()) * perpX + (m.position.getY() - center.getY()) * perpY));
        }
        int idx = 0;
        for (UnitInfo m : activeMembers) {
            squadSlotIndex.put(m.unit.getID(), idx++);
        }
        if (!projs.isEmpty()) {
            Collections.sort(projs);
            squadMedianForwardProj = projs.get(projs.size() / 2);
        }
    }

    private double computeForwardProj(UnitInfo u) {
        if (center == null || attack == null || u == null || u.position == null) return 0.0;
        double dx = attack.getX() - center.getX();
        double dy = attack.getY() - center.getY();
        double len = Math.sqrt(dx * dx + dy * dy);
        if (len <= 1.0) return 0.0;
        return ((u.position.getX() - center.getX()) * dx + (u.position.getY() - center.getY()) * dy) / len;
    }

    /** True when a ground unit already crossed a choke (different BWEM area) and leads the squad median. */
    private boolean isUnitAheadAcrossChoke(UnitInfo u) {
        if (u == null || u.flying || center == null || u.tileposition == null) return false;
        if (getGs().bwem == null || getGs().bwem.getMap() == null) return false;
        TilePosition ct = center.toTilePosition();
        if (!ct.isValid(getGs().getGame())
                || !u.tileposition.isValid(getGs().getGame())) return false;
        bwem.Area uArea = getGs().bwem.getMap().getArea(u.tileposition);
        bwem.Area cArea = getGs().bwem.getMap().getArea(ct);
        boolean differentArea = uArea != null && cArea != null && !uArea.equals(cArea);
        return SquadMovement.isAheadAcrossChoke(
                differentArea, computeForwardProj(u), squadMedianForwardProj, !squadSim.enemies.isEmpty());
    }

    /** Overextended units on the far side of a choke hold there instead of walking back through it. */
    private void pullBackOrHold(UnitInfo u) {
        if (isUnitAheadAcrossChoke(u)) {
            UtilMicro.attack(u.unit, u.position);
        } else {
            UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, center));
        }
    }

    private boolean isUnitOverextendedInAdvance(UnitInfo u) {
        if (center == null || attack == null || u == null || u.flying) return false;
        double dx = attack.getX() - center.getX();
        double dy = attack.getY() - center.getY();
        double len = Math.sqrt(dx * dx + dy * dy);
        if (len <= 1.0) return false;
        double proj = ((u.position.getX() - center.getX()) * dx + (u.position.getY() - center.getY()) * dy) / len;
        boolean hasCloseEnemies = !squadSim.enemies.isEmpty();
        int uid = u.unit.getID();
        double maxLead = SquadMovement.scaleCohesionRadiusForSquadSize(
                SquadMovement.MAX_STRAGGLER_LEAD_PX, squadGroundCount);
        boolean waiting = SquadMovement.shouldWaitForStragglersWithHysteresis(
                proj, squadMedianForwardProj, hasCloseEnemies, unitsWaitingForStragglers.contains(uid), maxLead);
        if (waiting) unitsWaitingForStragglers.add(uid);
        else unitsWaitingForStragglers.remove(uid);
        return waiting;
    }

    private boolean shouldAdvanceUnitRegroupToCenter(UnitInfo u, double enterDist, double exitDist) {
        int uid = u.unit.getID();
        if (isUnitAheadAcrossChoke(u)) {
            unitsRegroupingInAdvance.remove(uid);
            return false;
        }
        double enter = SquadMovement.scaleCohesionRadiusForSquadSize(enterDist, squadGroundCount);
        double exit = SquadMovement.scaleCohesionRadiusForSquadSize(exitDist, squadGroundCount);
        double dist = Util.broodWarDistance(u.position, center);
        boolean regroup = SquadMovement.shouldRegroupUnitToCenter(
                dist, unitsRegroupingInAdvance.contains(uid), enter, exit);
        if (regroup) unitsRegroupingInAdvance.add(uid);
        else unitsRegroupingInAdvance.remove(uid);
        return regroup;
    }

    private Position getTankEscortHoldPosition(UnitInfo u) {
        if (squadTankCount == 0 || squadTankCenter == null || attack == null) return null;
        if (!getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode)) return null;
        double dx = attack.getX() - squadTankCenter.getX();
        double dy = attack.getY() - squadTankCenter.getY();
        double dist = Math.sqrt(dx * dx + dy * dy);
        if (dist < 1.0) return null;
        double dirX = dx / dist;
        double dirY = dy / dist;
        double ux = u.position.getX() - squadTankCenter.getX();
        double uy = u.position.getY() - squadTankCenter.getY();
        double forwardProj = ux * dirX + uy * dirY;
        boolean hasCloseEnemy = squadSim.enemies.stream().anyMatch(e -> e != null && e.visible && u.getDistance(e) <= 192);
        if (!TankMicro.shouldEscortHoldForTanks(forwardProj, true, hasCloseEnemy)) {
            return null;
        }
        Position hold = Util.cropPosition(new Position(
                (int) Math.round(squadTankCenter.getX() + dirX * 140.0),
                (int) Math.round(squadTankCenter.getY() + dirY * 140.0)));
        if (hold.isValid(getGs().getGame())
                && (u.flying || getGs().getGame().isWalkable(hold.toWalkPosition()))) {
            return hold;
        }
        return squadTankCenter;
    }

    private boolean isAssignedToBunker(UnitInfo u) {
        if (getGs().tech.DBs.isEmpty()) return false;
        for (Map.Entry<Unit, Set<UnitInfo>> entry : getGs().tech.DBs.entrySet()) {
            if (entry.getKey().exists() && entry.getValue().contains(u)) {
                return true;
            }
        }
        return false;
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
                Position bunkerPos = (!getGs().tech.DBs.isEmpty() && getGs().CCs.size() <= 2)
                        ? findNearestActiveBunker(u.position, 1200.0) : null;
                if (bunkerPos != null) {
                    if (u.currentOrder != Order.Stop)
                        move = bunkerPos;
                } else if (getGs().mil.defendPosition != null) {
                    if (u.currentOrder != Order.Stop)
                        move = getGs().mil.defendPosition;
                } else if (getGs().mainChoke != null && !getGs().learningManager.isNaughty()
                        && !getGs().getStrat().name.equals("ProxyBBS")
                        && !getGs().getStrat().name.equals("ProxyEightRax")) {
                    if (u.currentOrder != Order.Stop)
                        move = getGs().mainChoke.getCenter().toPosition();

                } else if (Util.broodWarDistance(u.position, center) >= 190 && u.currentOrder != Order.Move) {
                    if (getGs().getGame().isWalkable(center.toWalkPosition()))
                        move = center;
                }
                if (move != null && SquadManager.isLurkerOnTheWay(u.position, move)) {
                    stopWithCooldown(u.unit);
                    return;
                }
                if (move != null) {
                    WeaponType weapon = Util.getWeapon(u.unitType);
                    int range2 = weapon == WeaponType.None ? UnitType.Terran_Marine.groundWeapon().maxRange()
                            : weapon.maxRange();
                    if (u.currentOrder == Order.AttackUnit && u.unit.getOrderTarget() != null && u.unit.getOrderTarget().exists()) {
                        return;
                    }
                    if (u.currentOrder == Order.AttackMove) {
                        if (u.getDistance(move) <= range2 * getDeterministicIdleStopFactor(u.unit.getID())
                                && Util.shouldIStop(u.position)) {
                            stopWithCooldown(u.unit);
                            return;
                        }
                    } else if (u.getDistance(move) > range2) {
                        UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, move));
                        return;
                    }
                }
                break;
            case REGROUP:
                if (squadTanksShellingStaticDef && squadTankCenter != null) {
                    // Screen near our sieged tanks instead of walking into Cannons/Sunkens,
                    // while still firing at any enemy already inside weapon range.
                    if (u.getDistance(squadTankCenter) > 192) {
                        UtilMicro.attack(u.unit, squadTankCenter);
                    } else if (Util.isAttacker(u.unitType) && !u.unit.isStartingAttack() && !u.unit.isAttackFrame()) {
                        UnitInfo volley = findInRangeRetreatVolleyTarget(u);
                        if (volley != null) {
                            UtilMicro.attack(u, volley);
                        }
                    }
                    return;
                }
                int uid = u.unit.getID();
                int frame = getGs().frameCount;
                boolean retreatCommitted = frame < unitRegroupRetreatUntilFrame.getOrDefault(uid, -1000);
                boolean isBio = u.unitType == UnitType.Terran_Marine || u.unitType == UnitType.Terran_Firebat;
                Position nearBunker = isBio
                        ? findNearestActiveBunker(u.position, RangedMicro.BUNKER_RETREAT_SEARCH_RADIUS_PX) : null;
                boolean allMelee = squadSim.enemies.stream().noneMatch(e -> Util.getWeapon(e, u).maxRange() > 32);
                double closestMeleeDist = Double.MAX_VALUE;
                if (u.position != null) {
                    for (UnitInfo e : squadSim.enemies) {
                        if (e == null || !e.lastPositionValid || e.lastPosition == null) continue;
                        WeaponType ew = Util.getWeapon(e, u);
                        if (ew != null && ew != WeaponType.None && ew.maxRange() <= 32) {
                            double d = u.position.getApproxDistance(e.lastPosition);
                            if (d < closestMeleeDist) closestMeleeDist = d;
                        }
                    }
                }
                if (!retreatCommitted && (u.unit.isDefenseMatrixed()
                        || (getGs().sim.farFromFight(u, squadSim, false)
                        && !(nearBunker != null && u.position != null && u.position.getApproxDistance(nearBunker) > RangedMicro.BUNKER_RETREAT_ARRIVE_RADIUS_PX))
                        || RangedMicro.shouldBypassRegroupForMeleeOnly(allMelee, nearBunker != null, closestMeleeDist))) {
                    executeRangedAttackLogic(u);
                    return;
                }
                // If only waiting out undetected burrowed Lurkers (no close non-Lurker combat threats),
                // stage safely outside ALL remembered Lurkers instead of fleeing all the way back to Main!
                if (!squadUndetectedLurkerCoords.isEmpty() && !hasCloseNonLurkerCombatThreat(u, 288.0)) {
                    if (handleBioLurkerMicro(u, true)) {
                        return;
                    }
                }
                if (nearBunker != null && u.position != null
                        && RangedMicro.shouldRetreatBioToBunker(true, u.position.getApproxDistance(nearBunker))) {
                    double hpRatio = (double) u.unit.getHitPoints() / Math.max(1, u.unitType.maxHitPoints());
                    if (u.position.getApproxDistance(nearBunker) > RangedMicro.BUNKER_RETREAT_ARRIVE_RADIUS_PX) {
                        if (!u.unit.isAttackFrame() && !u.unit.isStartingAttack()
                                && hpRatio >= RangedMicro.RETREAT_VOLLEY_MIN_HP_RATIO
                                && closestMeleeDist > 64.0) {
                            UnitInfo volleyTarget = findInRangeRetreatVolleyTarget(u);
                            if (volleyTarget != null) {
                                UtilMicro.attack(u, volleyTarget);
                                int shotDmg = FocusFire.estimateShotDamage(u.unitType, volleyTarget.unitType, volleyTarget.flying);
                                FocusFire.reserveDamage(volleyTarget.id, shotDmg, frame);
                                return;
                            }
                        }
                        unitRegroupRetreatUntilFrame.put(uid, frame + 18);
                        UtilMicro.move(u.unit, resolveUnitGroundGoal(u, nearBunker));
                    } else if (!u.unit.isAttackFrame() && !u.unit.isStartingAttack()) {
                        UnitInfo volleyTarget = findInRangeRetreatVolleyTarget(u);
                        if (volleyTarget != null) {
                            UtilMicro.attack(u, volleyTarget);
                            int shotDmg = FocusFire.estimateShotDamage(u.unitType, volleyTarget.unitType, volleyTarget.flying);
                            FocusFire.reserveDamage(volleyTarget.id, shotDmg, frame);
                        }
                    }
                    return;
                }
                // Allow a crisp zero-walk volley while retreating if weapon is ready and an enemy is already in range!
                if (!u.unit.isAttackFrame() && !u.unit.isStartingAttack()) {
                    UnitInfo volleyTarget = findInRangeRetreatVolleyTarget(u);
                    if (volleyTarget != null) {
                        UtilMicro.attack(u, volleyTarget);
                        int shotDmg = FocusFire.estimateShotDamage(u.unitType, volleyTarget.unitType, volleyTarget.flying);
                        FocusFire.reserveDamage(volleyTarget.id, shotDmg, frame);
                        return;
                    }
                }
                Position pos = getGs().getNearestCC(u.position, true);
                if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
                if (Util.broodWarDistance(pos, u.position) >= 400) {
                    unitRegroupRetreatUntilFrame.put(uid, frame + 18);
                    UtilMicro.move(u.unit, resolveUnitGroundGoal(u, pos));
                }
                break;
            case ADVANCE:
                if (handleBioLurkerMicro(u, true)) {
                    return;
                }
                UnitInfo advMine = findSafeEnemyMineToClear(u);
                if (advMine != null) {
                    UtilMicro.attack(u, advMine);
                    return;
                }
                Position escortHold = getTankEscortHoldPosition(u);
                if (escortHold != null) {
                    UtilMicro.attack(u.unit, escortHold);
                    return;
                }
                if (isUnitOverextendedInAdvance(u) && getGs().getGame().isWalkable(center.toWalkPosition())) {
                    pullBackOrHold(u);
                    return;
                }
                if (tryClearDestructibleNeutralBlocker(u, attack, false)) {
                    return;
                }
                if (shouldAdvanceUnitRegroupToCenter(u, 280.0, 180.0)
                        && (u.flying || getGs().getGame().isWalkable(center.toWalkPosition()))) {
                    UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, center));
                    return;
                } else if (attack != null || cachedAdvanceWaypoint != null) {
                    Position unitGoal = attack != null ? resolveUnitGroundGoal(u, attack) : cachedAdvanceWaypoint;
                    UtilMicro.attack(u.unit, resolveGoalWithOptionalFormation(u, unitGoal, attack));
                }
                break;
            case CONTAIN:
                microContain(u);
                break;
        }
    }

    /** Fights what comes out, and otherwise waits around the place. */
    private void microContain(UnitInfo u) {
        if (u.unit.isAttackFrame() || u.unit.isStartingAttack()) return;
        if (dodgePsionicStorm(u) || handleBioLurkerMicro(u, true)) return;
        boolean inDanger = getGs().sqManager.containment.isUnderFixedThreat(u.position);
        if (!inDanger && Util.getRangedTarget(u, squadTargets, attack) != null) {
            executeRangedAttackLogic(u);
            return;
        }
        UnitInfo volleyTarget = findInRangeRetreatVolleyTarget(u);
        if (volleyTarget != null) {
            UtilMicro.attack(u, volleyTarget);
        } else if (u.getDistance(attack) > TankMicro.IDLE_STOP_HOLD_DIST) {
            if (inDanger) UtilMicro.move(u.unit, resolveUnitGroundGoal(u, attack));
            else UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, attack));
        } else if (u.currentOrder != Order.Stop && u.currentOrder != Order.PlayerGuard) {
            stopWithCooldown(u.unit);
        }
    }

    private void microMelee(UnitInfo u) {
        switch (status) {
            case ATTACK:
            case DEFENSE:
                if (u.unit.isAttackFrame() || u.unit.isStartingAttack())
                    return;
                if (squadSim.enemies.isEmpty() && attack != null) {
                    if (!tryClearDestructibleNeutralBlocker(u, attack, false)) {
                        UtilMicro.attack(u.unit, getFormationPosition(u, resolveUnitGroundGoal(u, attack)));
                    }
                    return;
                }
                // Dodge Psionic Storm immediately by stepping radially outside its AoE
                if (dodgePsionicStorm(u)) {
                    return;
                }
                // Pull melee units (Firebats) away from undetected burrowed Lurkers and spine lines
                if (handleBioLurkerMicro(u, true)) {
                    return;
                }
                if (attack != null && !u.unit.isStartingAttack() && !u.unit.isAttacking()) {
                    UnitInfo target = Util.getRangedTarget(u, squadSim.enemies, attack);
                    if (target != null)
                        UtilMicro.attack(u, target);
                    else if (attack != null && !tryClearDestructibleNeutralBlocker(u, attack, false))
                        UtilMicro.attack(u.unit, getFormationPosition(u, resolveUnitGroundGoal(u, attack)));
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
                    if (getGs().getGame().isWalkable(center.toWalkPosition()))
                        move = center;
                }
                if (move != null) {
                    int range2 = UnitType.Terran_Marine.groundWeapon().maxRange();
                    if (u.getDistance(move) > range2) {
                        UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, move));
                        return;
                    } else if ((u.currentOrder == Order.AttackMove || u.currentOrder == Order.Move
                            || u.currentOrder == Order.PlayerGuard)
                            && u.getDistance(move) <= range2 * getDeterministicIdleStopFactor(u.unit.getID())
                            && Util.shouldIStop(u.position)) {
                        stopWithCooldown(u.unit);
                        return;
                    }
                }
                break;
            case REGROUP:
                if (u.unit.isDefenseMatrixed() || getGs().sim.farFromFight(u, squadSim, true))
                    return;
                Position pos = getGs().getNearestCC(u.position, true);
                if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
                if (Util.broodWarDistance(pos, u.position) >= 400) {
                    UtilMicro.move(u.unit, resolveUnitGroundGoal(u, pos));
                }
                break;
            case ADVANCE:
                if (handleBioLurkerMicro(u, true)) {
                    return;
                }
                if (tryClearDestructibleNeutralBlocker(u, attack, false)) {
                    return;
                }
                Position meleeHold = getTankEscortHoldPosition(u);
                if (meleeHold != null) {
                    UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, meleeHold));
                    return;
                }
                if (isUnitOverextendedInAdvance(u) && getGs().getGame().isWalkable(center.toWalkPosition())) {
                    pullBackOrHold(u);
                    return;
                }
                if (shouldAdvanceUnitRegroupToCenter(u, 300.0, 200.0)
                        && getGs().getGame().isWalkable(center.toWalkPosition())) {
                    UtilMicro.attack(u.unit, resolveUnitGroundGoal(u, center));
                    return;
                } else if (attack != null || cachedAdvanceWaypoint != null) {
                    Position unitGoal = attack != null ? resolveUnitGroundGoal(u, attack) : cachedAdvanceWaypoint;
                    UtilMicro.attack(u.unit, resolveGoalWithOptionalFormation(u, unitGoal, attack));
                }
                break;
            case CONTAIN:
                microContain(u);
                break;
        }
    }

    /**
     * Checks whether a tank at {@code tankPos} overlaps any planned construction site,
     * unbuilt Terran addon slot (ComSat / Machine Shop / Control Tower / Science Facility addon),
     * or landing friendly building footprint. Returns the center of the blocked footprint, or null if clear.
     */
    private Position findBlockedBuildOrAddonCenter(Position tankPos) {
        if (tankPos == null) return null;
        int tx = tankPos.getX();
        int ty = tankPos.getY();
        for (MutablePair<UnitType, TilePosition> planned : getGs().eco.workerBuild.values()) {
            if (planned == null || planned.first == null || planned.second == null) continue;
            int w = planned.first.tileWidth();
            int h = planned.first.tileHeight();
            if (TankMicro.overlapsBuildingFootprint(tx, ty, planned.second.getX(), planned.second.getY(), w, h)) {
                return new Position(planned.second.getX() * 32 + w * 16, planned.second.getY() * 32 + h * 16);
            }
        }
        for (Unit cc : getGs().CCs.values()) {
            if (cc == null || !cc.exists() || cc.isFlying() || cc.getAddon() != null) continue;
            TilePosition tp = cc.getTilePosition();
            UnitType bt = cc.getType();
            if (TankMicro.overlapsAddonFootprint(tx, ty, tp.getX(), tp.getY(), bt.tileWidth(), bt.tileHeight())) {
                return new Position((tp.getX() + bt.tileWidth()) * 32 + 32, (tp.getY() + bt.tileHeight() - 2) * 32 + 32);
            }
        }
        for (Unit f : getGs().tech.Fs) {
            if (f == null || !f.exists() || f.isFlying() || f.getAddon() != null) continue;
            TilePosition tp = f.getTilePosition();
            UnitType bt = f.getType();
            if (TankMicro.overlapsAddonFootprint(tx, ty, tp.getX(), tp.getY(), bt.tileWidth(), bt.tileHeight())) {
                return new Position((tp.getX() + bt.tileWidth()) * 32 + 32, (tp.getY() + bt.tileHeight() - 2) * 32 + 32);
            }
        }
        for (Unit p : getGs().tech.Ps) {
            if (p == null || !p.exists() || p.isFlying() || p.getAddon() != null) continue;
            TilePosition tp = p.getTilePosition();
            UnitType bt = p.getType();
            if (TankMicro.overlapsAddonFootprint(tx, ty, tp.getX(), tp.getY(), bt.tileWidth(), bt.tileHeight())) {
                return new Position((tp.getX() + bt.tileWidth()) * 32 + 32, (tp.getY() + bt.tileHeight() - 2) * 32 + 32);
            }
        }
        for (Unit rf : getGs().tech.UBs) {
            if (rf.getType() != UnitType.Terran_Science_Facility) continue;
            if (!rf.exists() || rf.isFlying() || rf.getAddon() != null) continue;
            TilePosition tp = rf.getTilePosition();
            UnitType bt = rf.getType();
            if (TankMicro.overlapsAddonFootprint(tx, ty, tp.getX(), tp.getY(), bt.tileWidth(), bt.tileHeight())) {
                return new Position((tp.getX() + bt.tileWidth()) * 32 + 32, (tp.getY() + bt.tileHeight() - 2) * 32 + 32);
            }
        }
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally.unit == null || !ally.unit.exists() || !ally.unitType.isBuilding()) continue;
            if (ally.currentOrder != Order.BuildingLand) continue;
            Position landPos = ally.unit.getOrderTargetPosition();
            if (landPos == null) continue;
            int w = ally.unitType.tileWidth();
            int h = ally.unitType.tileHeight();
            if (TankMicro.overlapsCenteredFootprint(tx, ty, landPos.getX(), landPos.getY(), w, h)) {
                return landPos;
            }
        }
        return null;
    }

    private void microTank(UnitInfo u, Map<Integer, Integer> reservedSiegeDamage, int[] activeTankTransitions) {
        Unit st = u.unit;
        int frame = getGs().frameCount;
        TankMicro.TankState state = TankMicro.getOrCreateState(st.getID());

        TankMicro.TankDecisionContext ctx = new TankMicro.TankDecisionContext();
        ctx.squadStatus = status;
        ctx.lineDist = getGs().sqManager.siegeLine.getDistance(u, this);
        ctx.frameCount = frame;
        ctx.isSieged = st.isSieged();
        ctx.isTransitioning = TankMicro.isTransitioning(st, u.currentOrder);
        ctx.isAttackingFrame = st.isAttackFrame() || st.isStartingAttack();
        ctx.hasReadySiegeShot = st.isSieged() && st.getGroundWeaponCooldown() <= 12;
        ctx.siegeResearched = getGs().getPlayer().hasResearched(TechType.Tank_Siege_Mode);
        ctx.defenseMatrixed = st.isDefenseMatrixed();
        ctx.farFromFight = getGs().sim.farFromFight(u, squadSim, false);
        ctx.globalDefense = getGs().mil.defense;
        ctx.lastSiegeFrame = state.lastSiegeFrame;
        ctx.lastUnsiegeFrame = state.lastUnsiegeFrame;
        ctx.lastThreatSeenFrame = state.lastThreatSeenFrame;
        ctx.inPushZone = squadInPushZone;
        ctx.totalSquadTanks = Math.max(1, squadTankCount);
        ctx.siegedSquadTanks = squadSiegedTankCount;
        ctx.transitioningSquadTanks = activeTankTransitions != null ? activeTankTransitions[0] : 0;
        ctx.isRetreatRearguard = (st.getID() == withdrawGuardTankId);
        ctx.isVanguardTank = vanguardTankIds.contains(st.getID());
        if (squadSiegedTankCenter != null && attack != null) {
            double dx = attack.getX() - squadSiegedTankCenter.getX();
            double dy = attack.getY() - squadSiegedTankCenter.getY();
            double len = Math.sqrt(dx * dx + dy * dy);
            if (len > 1.0) {
                double forward = ((u.position.getX() - squadSiegedTankCenter.getX()) * dx
                        + (u.position.getY() - squadSiegedTankCenter.getY()) * dy) / len;
                ctx.farAheadOfSiegeLine = forward >= TankMicro.LEAPFROG_STEP_AHEAD_PX;
            }
        }

        if (ctx.isAttackingFrame || ctx.isTransitioning) {
            return;
        }

        // Count nearby allied ground escorts and local ground combat force weight
        int nearbyEscorts = 0;
        int nearbyAlliedGroundWeight = TankMicro.getGroundCombatWeight(u.unitType);
        for (UnitInfo ally : squadSim.allies) {
            if (ally == null || ally == u || ally.flying || !ally.unit.exists()) continue;
            int allyDist = u.getDistance(ally);
            if (allyDist <= TankMicro.FLAT_GROUND_ENGAGE_RADIUS) {
                nearbyAlliedGroundWeight += TankMicro.getGroundCombatWeight(ally.unitType);
            }
            if (ally.unitType == UnitType.Terran_Marine || ally.unitType == UnitType.Terran_Firebat || ally.unitType == UnitType.Terran_Vulture
                    || ally.unitType == UnitType.Terran_Goliath || ally.unitType == UnitType.Terran_Bunker) {
                if (allyDist <= 192) {
                    nearbyEscorts++;
                }
            }
        }
        ctx.nearbyAlliedEscorts = nearbyEscorts;

        // Combine simulation enemies with any visible nearby ground combat threats / static defenses
        // so tanks siege and fire reliably even during ADVANCE or across split enemy clusters
        Set<UnitInfo> tankEnemies = new HashSet<>(squadSim.enemies);
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.flying || !e.visible || e.isUndetected()) continue;
            boolean isGroundCombatOrStatic = Util.isStaticDefense(e)
                    || e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    || e.unitType == UnitType.Terran_Siege_Tank_Tank_Mode
                    || e.unitType == UnitType.Zerg_Lurker
                    || (!e.unitType.isBuilding() && (e.unitType.canAttack() || e.unitType.isSpellcaster()));
            if (isGroundCombatOrStatic && u.getDistance(e) <= TankMicro.SIEGE_KEEP_RANGE) {
                tankEnemies.add(e);
            }
        }

        // Scan enemies in simulation cluster + nearby static defenses
        int visibleThreats = 0;
        for (UnitInfo e : tankEnemies) {
            if (e == null || e.flying || !e.visible) continue;
            if (e.isUndetected()) continue;
            boolean isStaticDef = Util.isStaticDefense(e);
            boolean isCombatThreat = isStaticDef
                    || (!e.unitType.isBuilding() && (e.unitType.canAttack() || e.unitType.isSpellcaster()));
            if (isCombatThreat) visibleThreats++;
        }

        int nearbyEnemyMobileGroundWeight = 0;
        int maxNearbyEnemyHeight = -1;
        int myGroundHeight = (u.tileposition != null)
                ? getGs().getGame().getGroundHeight(u.tileposition) : -1;

        for (UnitInfo e : tankEnemies) {
            if (e == null || e.flying || !e.visible) continue;
            if (e.isUndetected()) continue;
            int distance = u.getDistance(e);
            boolean isStaticDef = Util.isStaticDefense(e);
            boolean isGroundStaticDef = e.unitType == UnitType.Protoss_Photon_Cannon
                    || e.unitType == UnitType.Zerg_Sunken_Colony
                    || e.unitType == UnitType.Terran_Bunker;
            boolean isCombatThreat = isStaticDef
                    || (!e.unitType.isBuilding() && (e.unitType.canAttack() || e.unitType.isSpellcaster()));

            if (distance >= TankMicro.SIEGE_MIN_RANGE && distance <= TankMicro.SIEGE_MAX_RANGE) {
                ctx.hasAnyValidSiegeTarget = true;
                if (isCombatThreat) {
                    ctx.hasCombatSiegeTarget = true;
                }
            }

            if (!isCombatThreat) continue;

            if (!isStaticDef && e.unitType != UnitType.Terran_Siege_Tank_Siege_Mode
                    && e.unitType != UnitType.Zerg_Lurker
                    && distance <= TankMicro.FLAT_GROUND_ENGAGE_RADIUS) {
                nearbyEnemyMobileGroundWeight += TankMicro.getGroundCombatWeight(e.unitType);
                if (e.lastTileposition != null) {
                    int eh = getGs().getGame().getGroundHeight(e.lastTileposition);
                    if (eh > maxNearbyEnemyHeight) maxNearbyEnemyHeight = eh;
                }
            }

            int keepRange = isStaticDef ? TankMicro.SIEGE_MAX_RANGE : TankMicro.SIEGE_KEEP_RANGE;
            if (distance <= keepRange) {
                ctx.hasThreatInKeepRange = true;
                TankMicro.recordThreatSeen(st.getID(), frame);
                ctx.lastThreatSeenFrame = frame;
            }

            boolean isHighValueStaticOrSieged = isGroundStaticDef
                    || e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                    || e.unitType == UnitType.Terran_Siege_Tank_Tank_Mode
                    || e.unitType == UnitType.Zerg_Lurker;
            int triggerRange = (isHighValueStaticOrSieged || isStaticDef)
                    ? TankMicro.SIEGE_STATIC_TRIGGER : TankMicro.SIEGE_TRIGGER_RANGE;
            if (distance >= TankMicro.SIEGE_MIN_RANGE && distance <= triggerRange
                    && (e.health + e.shields >= 60 || visibleThreats >= 2 || isHighValueStaticOrSieged || isStaticDef)) {
                ctx.hasSiegeWorthyThreatInTriggerRange = true;
                if (isHighValueStaticOrSieged) {
                    ctx.hasHighPriorityStaticOrSiegedTarget = true;
                }
            }

            boolean isMeleeThreat = !e.unitType.isBuilding()
                    && (e.unitType == UnitType.Protoss_Zealot || e.unitType == UnitType.Zerg_Zergling
                    || e.unitType == UnitType.Protoss_Dark_Templar || e.groundRange <= 32);
            if (isMeleeThreat && distance < TankMicro.SIEGE_MIN_RANGE + 16) {
                ctx.hasDangerousMeleeInsideMinRange = true;
                ctx.meleeInsideMinRangeCount++;
            }

            if (!ctx.isSieged) {
                double velX = (e.visible && e.unit != null) ? e.unit.getVelocityX() : 0.0;
                double velY = (e.visible && e.unit != null) ? e.unit.getVelocityY() : 0.0;
                double predictedDist = (u.position != null && e.lastPosition != null)
                        ? TankMicro.computePredictedDistance(
                                u.position.getX(), u.position.getY(),
                                e.lastPosition.getX(), e.lastPosition.getY(),
                                velX, velY, distance, TankMicro.PREDICT_SIEGE_FRAMES)
                        : distance;
                if (TankMicro.isPredictedTooCloseToSiege(distance, predictedDist, isMeleeThreat, isStaticDef)) {
                    ctx.hasEnemyCloseWhenUnsieged = true;
                }
            }
        }

        boolean hasHighGroundAdvantage = myGroundHeight >= 0 && maxNearbyEnemyHeight >= 0
                && myGroundHeight > maxNearbyEnemyHeight;
        ctx.outnumberedOnFlatGround = TankMicro.isOutnumberedOnFlatGround(
                nearbyAlliedGroundWeight,
                nearbyEnemyMobileGroundWeight,
                hasHighGroundAdvantage,
                ctx.hasHighPriorityStaticOrSiegedTarget);

        // Remember burrowed/undetected/fogged Lurkers within 14 tiles for 15s before unsieging
        if (ctx.isSieged && !ctx.hasAnyValidSiegeTarget && u.position != null) {
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e == null || e.unitType != UnitType.Zerg_Lurker || e.lastPosition == null || !e.lastPositionValid) continue;
                double d = u.position.getApproxDistance(e.lastPosition);
                if (TankMicro.isRememberedLurkerThreat(
                        e.unitType, e.burrowed, e.visible, e.detected, e.lastPositionValid,
                        frame - e.lastVisibleFrame, d)) {
                    ctx.hasRememberedLurkerNearby = true;
                    break;
                }
            }
        }

        // Check recently-seen enemy static defense or sieged tanks ahead during ADVANCE to avoid unsieging on brief fog flicker
        // (Bounded by age and SIEGE_MAX_RANGE for static defense so tanks never deadlock permanently out of range or in fog)
        if (status == Status.ADVANCE && ctx.isSieged && !ctx.hasAnyValidSiegeTarget) {
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e == null || e.flying || e.lastPosition == null || !e.lastPositionValid) continue;
                boolean isStatic = Util.isStaticDefense(e);
                if (isStatic || e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode || e.unitType == UnitType.Zerg_Lurker) {
                    int maxDist = isStatic ? TankMicro.SIEGE_MAX_RANGE : TankMicro.SIEGE_KEEP_RANGE;
                    if (frame - e.lastVisibleFrame <= TankMicro.TARGET_LOST_GRACE_FRAMES * 2
                            && u.position.getApproxDistance(e.lastPosition) <= maxDist) {
                        ctx.hasRememberedThreatAhead = true;
                        break;
                    }
                }
            }
        }

        // Detect fresh high-ground ground static defense / sieged tanks ahead while advancing unsieged
        // Guarded by a post-unsiege vision cooldown so tanks never loop SIEGE -> 84f -> UNSIEGE -> SIEGE without vision
        if (status == Status.ADVANCE && !ctx.isSieged && u.tileposition != null
                && (frame - state.lastUnsiegeFrame) >= 24 * 8) {
            int myHeight = getGs().getGame().getGroundHeight(u.tileposition);
            for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                if (e == null || e.flying || e.lastPosition == null || e.lastTileposition == null || !e.lastPositionValid) continue;
                boolean isGroundStatic = e.unitType == UnitType.Protoss_Photon_Cannon
                        || e.unitType == UnitType.Zerg_Sunken_Colony
                        || e.unitType == UnitType.Terran_Bunker;
                boolean isFreshEnemyTank = e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode
                        && (e.visible || frame - e.lastVisibleFrame <= 24 * 12);
                if (!isGroundStatic && !isFreshEnemyTank) continue;
                int eHeight = getGs().getGame().getGroundHeight(e.lastTileposition);
                double d = u.position.getApproxDistance(e.lastPosition);
                if (eHeight > myHeight && d >= 224 && d <= 360) {
                    ctx.hasHighGroundDefenseAhead = true;
                    break;
                }
            }
        }

        // Always compute choke-blocking and planned-building/addon-blocking status
        boolean nearMainChoke = getGs().mainChoke != null
                && u.position.getApproxDistance(getGs().mainChoke.getCenter().toPosition()) <= TankMicro.CHOKE_CLEARANCE;
        boolean nearNatChoke = getGs().naturalChoke != null
                && u.position.getApproxDistance(getGs().naturalChoke.getCenter().toPosition()) <= TankMicro.CHOKE_CLEARANCE;
        ctx.blockingChoke = nearMainChoke || nearNatChoke;
        Position blockedFootprintCenter = findBlockedBuildOrAddonCenter(u.position);
        ctx.blockingBuildOrAddon = blockedFootprintCenter != null;

        // Compute target position for IDLE / REGROUP / ADVANCE
        Position moveTarget = null;
        if (status == Status.IDLE) {
            ctx.canStopHere = Util.shouldIStop(u.position);
            if (getGs().mil.defendPosition != null) {
                moveTarget = getGs().mil.defendPosition;
            } else if (!getGs().tech.DBs.isEmpty()) {
                Unit bunker = getGs().tech.DBs.keySet().iterator().next();
                if (Util.broodWarDistance(bunker.getPosition(), center) >= 180
                        && getGs().getArmySize() < getGs().getStrat().armyForAttack
                        && !getGs().getStrat().proxy) {
                    moveTarget = bunker.getPosition();
                }
            } else if (getGs().mainChoke != null && !getGs().learningManager.isNaughty() && !getGs().getStrat().proxy) {
                if (Util.broodWarDistance(getGs().mainChoke.getCenter().toPosition(), center) >= 200
                        && getGs().getArmySize() < getGs().getStrat().armyForAttack) {
                    moveTarget = getGs().mainChoke.getCenter().toPosition();
                }
            } else if (Util.broodWarDistance(u.position, center) >= 180) {
                if (getGs().getGame().isWalkable(center.toWalkPosition())) {
                    moveTarget = center;
                }
            }
            if (moveTarget != null) {
                ctx.hasMoveTarget = true;
                ctx.distToMoveTarget = u.getDistance(moveTarget);
            }
        }

        if (status == Status.CONTAIN) ctx.distToMoveTarget = cornered ? 0 : u.getDistance(attack);

        // Splash-aware target selection with overkill reservation when sieged
        UnitInfo siegeTarget = ctx.isSieged
                ? TankMicro.selectBestSiegeTarget(u, tankEnemies, squadSim.allies, reservedSiegeDamage)
                : null;
        if (ctx.isSieged && siegeTarget == null) {
            ctx.hasAnyValidSiegeTarget = false;
            if (state.noValidTargetSinceFrame < 0) state.noValidTargetSinceFrame = frame;
        } else {
            state.noValidTargetSinceFrame = -1;
        }
        ctx.noValidTargetSinceFrame = state.noValidTargetSinceFrame;
        ctx.currentlyStoppedInIdle = (u.currentOrder == Order.Stop || u.currentOrder == Order.PlayerGuard);

        TankMicro.TankAction action = TankMicro.decideAction(ctx);
        switch (action) {
            case WAIT:
                break;
            case SIEGE:
                if (UtilMicro.siege(st) && activeTankTransitions != null) {
                    activeTankTransitions[0]++;
                }
                break;
            case UNSIEGE:
                if (UtilMicro.unsiege(st) && activeTankTransitions != null) {
                    activeTankTransitions[0]++;
                }
                break;
            case FIRE_SIEGED:
                if (siegeTarget != null) {
                    UtilMicro.attack(u, siegeTarget);
                    if (siegeTarget.unit != null) {
                        int tid = siegeTarget.unit.getID();
                        int dmg = TankMicro.estimateSiegeShellDamage(siegeTarget.unitType);
                        if (reservedSiegeDamage != null) {
                            reservedSiegeDamage.put(tid, reservedSiegeDamage.getOrDefault(tid, 0) + dmg);
                        }
                        FocusFire.reserveDamage(tid, dmg, frame);
                    }
                }
                break;
            case TANK_MODE_COMBAT:
                executeRangedAttackLogic(u);
                break;
            case STOP:
                stopWithCooldown(st);
                break;
            case MOVE_TO_POSITION:
                if (ctx.lineDist >= 0) {
                    UtilMicro.move(st, resolveUnitGroundGoal(u, getGs().sqManager.siegeLine.getGoal(u, ctx.lineDist)));
                } else if (status == Status.IDLE) {
                    if (ctx.blockingBuildOrAddon && blockedFootprintCenter != null) {
                        if (moveTarget != null && blockedFootprintCenter.getApproxDistance(moveTarget) > 96) {
                            UtilMicro.move(st, moveTarget);
                        } else {
                            Position stepOff = UtilMicro.kiteAwayAlt(u.position, blockedFootprintCenter);
                            if (stepOff != null) {
                                UtilMicro.move(st, stepOff);
                            } else if (getGs().mainChoke != null) {
                                UtilMicro.move(st, getGs().mainChoke.getCenter().toPosition());
                            }
                        }
                    } else if (moveTarget != null) {
                        if (TankMicro.shouldPullBackFromChokeInIdle(ctx.blockingChoke, ctx.distToMoveTarget)) {
                            Position retreatPos = getGs().getNearestCC(u.position, false);
                            if (retreatPos != null) UtilMicro.move(st, resolveUnitGroundGoal(u, retreatPos));
                        } else {
                            UtilMicro.attack(st, resolveUnitGroundGoal(u, moveTarget));
                        }
                    }
                } else if (status == Status.REGROUP || status == Status.CONTAIN) {
                    // Allow a crisp zero-walk volley while retreating if weapon is ready and an enemy is already in range
                    if (!u.unit.isAttackFrame() && !u.unit.isStartingAttack()) {
                        UnitInfo volleyTarget = findInRangeRetreatVolleyTarget(u);
                        if (volleyTarget != null) {
                            UtilMicro.attack(u, volleyTarget);
                            int shotDmg = FocusFire.estimateShotDamage(u.unitType, volleyTarget.unitType, volleyTarget.flying);
                            FocusFire.reserveDamage(volleyTarget.id, shotDmg, frame);
                            return;
                        }
                    }
                    Position pos = status == Status.CONTAIN ? attack : getGs().getNearestCC(u.position, true);
                    if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
                    if (status == Status.CONTAIN || Util.broodWarDistance(pos, u.position) >= 400) {
                        UtilMicro.move(st, resolveUnitGroundGoal(u, pos));
                    }
                } else if (status == Status.ADVANCE) {
                    if (tryClearDestructibleNeutralBlocker(u, attack, false)) {
                        return;
                    }
                    if (shouldAdvanceUnitRegroupToCenter(u, 320.0, 210.0)
                            && getGs().getGame().isWalkable(center.toWalkPosition())) {
                        UtilMicro.attack(st, resolveUnitGroundGoal(u, center));
                    } else if (attack != null || cachedAdvanceWaypoint != null) {
                        Position unitGoal = attack != null ? resolveUnitGroundGoal(u, attack) : cachedAdvanceWaypoint;
                        UtilMicro.attack(st, resolveGoalWithOptionalFormation(u, unitGoal, attack));
                    }
                }
                break;
        }
    }

    private void microMedic(UnitInfo uInfo, Set<Unit> marinesToHeal) {
        Unit u = uInfo.unit;
        if (dodgePsionicStorm(uInfo)) {
            return;
        }
        if (handleBioLurkerMicro(uInfo, false)) {
            return;
        }
        // Keep healing an active injured organic patient instead of interrupting with HealMove/Move
        Unit currentPatient = u.getOrderTarget();
        if (currentPatient != null) {
            if (RangedMicro.shouldKeepActiveMedicHeal(
                    u.getOrder() == Order.MedicHeal,
                    currentPatient.exists(),
                    currentPatient.exists() ? currentPatient.getHitPoints() : 0,
                    currentPatient.exists() ? currentPatient.getType().maxHitPoints() : 0,
                    u.getEnergy())) {
                marinesToHeal.add(currentPatient);
                return;
            }
        }
        boolean allowBunkerMedic = !getGs().getStrat().proxy
                && status != Status.ADVANCE
                && (status != Status.ATTACK || !getGs().needToAttack());
        Position nearBunker = allowBunkerMedic
                ? findNearestActiveBunker(u.getPosition(), RangedMicro.BUNKER_RETREAT_SEARCH_RADIUS_PX) : null;
        Position homeCC = nearBunker != null ? getHomeReferenceForBunker(nearBunker) : null;
        Unit healTarget = u.getEnergy() >= 1 ? getHealTarget(u, marinesToHeal) : null;
        if (healTarget != null && nearBunker != null
                && healTarget.getPosition().getApproxDistance(nearBunker) > RangedMicro.DEFENSIVE_LEASH_RADIUS_PX + 64.0
                && !(homeCC != null && RangedMicro.isPositionBehindBunker(
                        healTarget.getPosition().getApproxDistance(homeCC), nearBunker.getApproxDistance(homeCC)))) {
            healTarget = null;
        }
        if (healTarget != null) {
            UtilMicro.heal(u, healTarget);
            marinesToHeal.add(healTarget);
        } else if (status == Status.IDLE) {
            Position bioFront = getBioVanguardCenter();
            if (nearBunker != null && (bioFront == null
                    || bioFront.getApproxDistance(nearBunker) <= RangedMicro.DEFENSIVE_LEASH_RADIUS_PX + 32.0)) {
                Position standOff = getBunkerMedicStandOffPos(nearBunker);
                if (standOff != null && u.getPosition().getApproxDistance(standOff) > 48.0) {
                    UtilMicro.move(u, resolveUnitGroundGoal(uInfo, standOff));
                } else if (Util.shouldIStop(u.getPosition())) {
                    stopWithCooldown(u);
                }
                return;
            }
            Position threatRef = getGs().mil.defendPosition != null ? getGs().mil.defendPosition
                    : (getGs().mainChoke != null ? getGs().mainChoke.getCenter().toPosition() : null);
            if (bioFront != null && threatRef != null && bioFront.getApproxDistance(threatRef) > 16.0) {
                Position rearIdle = getMedicRearGuardPosition(bioFront, threatRef);
                if (rearIdle != null && u.getPosition().getApproxDistance(rearIdle) > 48.0) {
                    UtilMicro.move(u, rearIdle);
                } else if (Util.shouldIStop(u.getPosition())) {
                    stopWithCooldown(u);
                }
            } else if (getGs().mil.defendPosition != null) {
                int range = UnitType.Terran_Marine.groundWeapon().maxRange();
                if (getGs().mil.defendPosition.getApproxDistance(u.getPosition()) <= range * getDeterministicIdleStopFactor(u.getID())
                        && Util.shouldIStop(u.getPosition())) {
                    stopWithCooldown(u);
                } else if (u.getDistance(getGs().mil.defendPosition) > range)
                    UtilMicro.move(u, getGs().mil.defendPosition);
            } else if (center != null && center.getApproxDistance(u.getPosition()) > 32 * 6
                    && getGs().getGame().isWalkable(center.toWalkPosition())) {
                UtilMicro.move(u, center);
            }
        } else if (status == Status.REGROUP) {
            if (medicOnly) {
                Optional<Squad> closest = getGs().sqManager.squads.values().stream()
                        .filter(s -> !s.medicOnly && s.getSquadCenter() != null)
                        .min(Comparator.comparingDouble(s -> u.getDistance(s.getSquadCenter())));
                closest.ifPresent(squad -> {
                    Position sc = squad.getSquadCenter();
                    if (getGs().getGame().isWalkable(sc.toWalkPosition())) {
                        UtilMicro.move(u, sc);
                    } else if (!squad.members.isEmpty()) {
                        UtilMicro.move(u, squad.members.iterator().next().position);
                    }
                });
                return;
            }
            if (nearBunker != null) {
                Position standOff = getBunkerMedicStandOffPos(nearBunker);
                if (standOff != null && u.getPosition().getApproxDistance(standOff) > 80.0) {
                    UtilMicro.move(u, resolveUnitGroundGoal(uInfo, standOff));
                }
                return;
            }
            Position pos = getGs().getNearestCC(u.getPosition(), true);
            if (pos == null) pos = getGs().getPlayer().getStartLocation().toPosition();
            if (Util.broodWarDistance(pos, u.getPosition()) >= 400)
                UtilMicro.heal(u, resolveUnitGroundGoal(uInfo, pos));
        } else if (status == Status.ADVANCE && attack != null) {
            Position bioFront = getBioVanguardCenter();
            Position advGoal = resolveUnitGroundGoal(uInfo, attack);
            if (bioFront != null && RangedMicro.isMedicAheadOfVanguard(
                    u.getPosition().getX(), u.getPosition().getY(),
                    bioFront.getX(), bioFront.getY(),
                    advGoal.getX(), advGoal.getY())) {
                Position rearPos = getMedicRearGuardPosition(bioFront, advGoal);
                if (rearPos != null) {
                    UtilMicro.move(u, rearPos);
                    return;
                }
            }
            if (attack == null || shouldApplyFormationOffset(advGoal.getApproxDistance(attack))) {
                UtilMicro.heal(u, getFormationPosition(uInfo, advGoal, true));
            } else {
                UtilMicro.heal(u, advGoal);
            }
        } else if ((status == Status.ATTACK || status == Status.DEFENSE || status == Status.CONTAIN) && attack != null) {
            Position bioFront = getBioVanguardCenter();
            boolean bioBehindBunker = nearBunker != null && bioFront != null && homeCC != null
                    && RangedMicro.isPositionBehindBunker(bioFront.getApproxDistance(homeCC), nearBunker.getApproxDistance(homeCC));
            if (nearBunker != null && !bioBehindBunker
                    && (bioFront == null
                    || u.getPosition().getApproxDistance(nearBunker) > RangedMicro.DEFENSIVE_LEASH_RADIUS_PX
                    || bioFront.getApproxDistance(nearBunker) > RangedMicro.DEFENSIVE_LEASH_RADIUS_PX)) {
                Position standOff = getBunkerMedicStandOffPos(nearBunker);
                if (standOff != null && u.getPosition().getApproxDistance(standOff) > 48.0) {
                    UtilMicro.move(u, resolveUnitGroundGoal(uInfo, standOff));
                } else if (Util.shouldIStop(u.getPosition())) {
                    stopWithCooldown(u);
                }
                return;
            }
            Position threatRef = getClosestVisibleCombatEnemyPos(bioFront != null ? bioFront : u.getPosition());
            if (threatRef == null) threatRef = attack;
            if (bioFront != null && threatRef != null) {
                Position rearPos = getMedicRearGuardPosition(bioFront, threatRef);
                if (rearPos != null) {
                    if (RangedMicro.isMedicAheadOfVanguard(
                            u.getPosition().getX(), u.getPosition().getY(),
                            bioFront.getX(), bioFront.getY(),
                            threatRef.getX(), threatRef.getY())) {
                        UtilMicro.move(u, rearPos);
                    } else if (u.getPosition().getApproxDistance(rearPos) > 48.0) {
                        UtilMicro.heal(u, rearPos);
                    }
                    return;
                }
            }
            UtilMicro.heal(u, center != null && center.getApproxDistance(u.getPosition()) > 32 * 4 ? center : attack);
        } else if (center != null && center.getApproxDistance(u.getPosition()) > 32 * 6
                && getGs().getGame().isWalkable(center.toWalkPosition())) {
            UtilMicro.heal(u, center);
        }
    }

    private Position getBioVanguardCenter() {
        long sx = 0, sy = 0;
        int count = 0;
        for (UnitInfo m : members) {
            if (m != null && m.unit != null && m.unit.exists() && m.position != null
                    && (m.unitType == UnitType.Terran_Marine || m.unitType == UnitType.Terran_Firebat)) {
                sx += m.position.getX();
                sy += m.position.getY();
                count++;
            }
        }
        // Falling back to center made lone Medics use themselves as the front and back away into a map corner
        if (count == 0) return medicOnly ? null : center;
        return new Position((int) (sx / count), (int) (sy / count));
    }

    private Position getClosestVisibleCombatEnemyPos(Position ref) {
        if (ref == null) return null;
        Position best = null;
        double bestDist = Double.MAX_VALUE;
        for (UnitInfo e : squadSim.enemies) {
            if (e == null || !e.visible || e.isUndetected() || e.lastPosition == null) continue;
            if (!e.unitType.canAttack() && !e.unitType.isSpellcaster() && !Util.isStaticDefense(e)) continue;
            double d = ref.getApproxDistance(e.lastPosition);
            if (d < bestDist) {
                bestDist = d;
                best = e.lastPosition;
            }
        }
        return best;
    }

    private Position getMedicRearGuardPosition(Position bioFront, Position threatRef) {
        if (bioFront == null || threatRef == null) return null;
        int[] pt = RangedMicro.computeMedicBehindFrontPosition(
                bioFront.getX(), bioFront.getY(),
                threatRef.getX(), threatRef.getY(),
                RangedMicro.MEDIC_BEHIND_FRONT_OFFSET_PX);
        Position candidate = Util.cropPosition(new Position(pt[0], pt[1]));
        if (candidate.isValid(getGs().getGame())
                && getGs().getGame().isWalkable(candidate.toWalkPosition())) {
            return candidate;
        }
        return bioFront;
    }

    private boolean shouldStim(UnitInfo stimmer, int stimsIssuedThisFrame) {
        if (!stimResearched)
            return false;
        boolean alreadyStimmed = (stimmer.unitType == UnitType.Terran_Marine && stimmer.unit.isStimmed())
                || (stimmer.unitType == UnitType.Terran_Firebat && stimmer.unit.isStimmed());
        if (alreadyStimmed || stimmer.health <= 25)
            return false;
        Unit target = stimmer.target;
        if (target == null)
            return false;
        UnitInfo targetUI = getGs().unitStorage.getEnemyUnits().get(target);
        boolean targetFlying = targetUI != null ? targetUI.flying : target.isFlying();
        double range = targetFlying ? stimmer.airRange : stimmer.groundRange;
        if (range <= 0) range = stimmer.groundRange;
        double distToTarget = targetUI != null ? stimmer.getDistance(targetUI) : stimmer.getDistance(target);
        UnitType targetType = targetUI != null ? targetUI.unitType : target.getType();
        boolean hasCombatTargetInRange = distToTarget <= (range + 48)
                && (Util.isAttacker(targetType) || targetType.isSpellcaster() || Util.isStaticDefense(targetType));
        if (!hasCombatTargetInRange)
            return false;

        // Budget Stim against nearby Medic energy (<= 6 tiles) minus existing organic wounds
        int nearbyMedics = 0;
        double nearbyMedicEnergy = 0.0;
        int nearbyOrganicMissingHp = 0;
        if (stimmer.position != null) {
            for (UnitInfo ally : members) {
                if (ally == null || ally.unit == null || !ally.unit.exists() || ally.position == null) continue;
                if (stimmer.position.getApproxDistance(ally.position) > RangedMicro.STIM_MEDIC_RADIUS_PX) continue;
                if (ally.unitType == UnitType.Terran_Medic) {
                    nearbyMedics++;
                    nearbyMedicEnergy += ally.unit.getEnergy();
                } else if (ally.unitType == UnitType.Terran_Marine || ally.unitType == UnitType.Terran_Firebat) {
                    int maxHp = ally.unitType.maxHitPoints();
                    int hp = ally.health;
                    if (maxHp > hp) {
                        nearbyOrganicMissingHp += (maxHp - hp);
                    }
                }
            }
        }
        double effectiveEnergy = Math.max(0.0, nearbyMedicEnergy - stimsIssuedThisFrame * RangedMicro.MEDIC_ENERGY_PER_STIM);
        int remainingBudget = RangedMicro.computeAvailableStimBudget(effectiveEnergy, nearbyOrganicMissingHp);
        boolean urgentThreat = targetType == UnitType.Zerg_Mutalisk
                || targetType == UnitType.Zerg_Lurker
                || targetType == UnitType.Protoss_Reaver
                || targetType == UnitType.Protoss_High_Templar
                || targetType == UnitType.Protoss_Dark_Templar
                || targetType == UnitType.Terran_Siege_Tank_Siege_Mode
                || (targetType == UnitType.Protoss_Zealot && distToTarget <= 96.0)
                || (targetType == UnitType.Zerg_Zergling && distToTarget <= 80.0);
        boolean isEmergency = status == Status.DEFENSE || stimmer.unit.isUnderAttack() || urgentThreat;
        return RangedMicro.shouldStimWithMedicBudget(
                stimmer.health,
                stimmer.unitType.maxHitPoints(),
                false,
                true,
                nearbyMedics,
                remainingBudget,
                isEmergency);
    }

    private Unit getHealTarget(final Unit u, final Set<Unit> marinesToHeal) {
        Set<Unit> healables = getHealable(u);
        Unit chosen = null;
        double dist = Double.MAX_VALUE;
        for (Unit m : healables) {
            int maxHp = m.getType().maxHitPoints();
            int hp = m.getHitPoints();
            if (hp >= maxHp) continue;
            // Allow double-healing critically injured (<50% HP) units under focus fire
            boolean critical = maxHp > 0 && hp * 2 < maxHp;
            if (!critical && marinesToHeal.contains(m)) continue;
            double distA = m.getDistance(u);
            if (chosen == null || distA < dist) {
                chosen = m;
                dist = distA;
            }
        }
        return chosen;
    }

    private Set<Unit> getHealable(final Unit medic) {
        Set<Unit> aux = new HashSet<>();
        for (UnitInfo u : this.members) {
            if ((u.unitType == UnitType.Terran_Marine || u.unitType == UnitType.Terran_Firebat) && !u.unit.isIrradiated())
                aux.add(u.unit);
        }
        // Also allow healing injured friendly infantry from neighboring squads within 256px
        if (getGs() != null && getGs().sqManager != null) {
            for (Squad other : getGs().sqManager.squads.values()) {
                if (other == this || other == null) continue;
                for (UnitInfo u : other.members) {
                    if ((u.unitType == UnitType.Terran_Marine || u.unitType == UnitType.Terran_Firebat)
                            && !u.unit.isIrradiated()
                            && u.unit.exists() && u.unit.getDistance(medic) <= 256) {
                        aux.add(u.unit);
                    }
                }
            }
        }
        return aux;
    }

    /**
     * Collects all remembered burrowed/undetected Lurkers (15s memory) and active/predicted spine
     * corridors once per frame for squad bio and BioMech units.
     * Spine ray tuple format: {lurkerX, lurkerY, targetX, targetY, isActiveBulletFlag}.
     */
    private void computeSquadLurkerState() {
        squadUndetectedLurkerCoords.clear();
        squadActiveSpineRays.clear();
        if (center == null) return;
        int frame = getGs().frameCount;

        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.unitType != UnitType.Zerg_Lurker || e.lastPosition == null || !e.lastPositionValid) {
                continue;
            }
            int age = frame - e.lastVisibleFrame;
            double distToCenter = center.getApproxDistance(e.lastPosition);
            if (RangedMicro.isRememberedUndetectedLurkerForBio(
                    true, e.burrowed, e.visible, e.detected, e.lastPositionValid, age, distToCenter)) {
                squadUndetectedLurkerCoords.add(new int[]{e.lastPosition.getX(), e.lastPosition.getY()});
            }
            if ((e.burrowed || !e.visible) && age <= RangedMicro.LURKER_BIO_MEMORY_FRAMES && distToCenter <= 640.0) {
                Position spineTarget = null;
                if (e.visible && e.target != null && e.target.exists()) {
                    spineTarget = e.target.getPosition();
                } else {
                    // Predict spine line toward closest friendly ground unit within Lurker range
                    double bestD = RangedMicro.LURKER_RANGE_PX + 24.0;
                    for (UnitInfo m : members) {
                        if (m == null || m.flying || m.position == null) continue;
                        double d = e.lastPosition.getApproxDistance(m.position);
                        if (d < bestD) {
                            bestD = d;
                            spineTarget = m.position;
                        }
                    }
                }
                if (spineTarget != null) {
                    squadActiveSpineRays.add(new int[]{
                            e.lastPosition.getX(), e.lastPosition.getY(),
                            spineTarget.getX(), spineTarget.getY(), 0
                    });
                }
            }
        }

        // Also capture live Subterranean Spines bullets in flight for immediate perpendicular sidestep
        if (getGs().getGame() != null) {
            for (Bullet b : getGs().bullets) {
                if (b == null || !b.exists()
                        || b.getType() != BulletType.Subterranean_Spines) {
                    continue;
                }
                Position bp = b.getPosition();
                if (bp == null || bp.getApproxDistance(center) > 640.0) continue;
                Position src = (b.getSource() != null && b.getSource().exists()) ? b.getSource().getPosition() : bp;
                Position tgt = b.getTargetPosition();
                if (tgt == null || tgt.getApproxDistance(src) < 1.0) {
                    tgt = new Position(
                            bp.getX() + (int) Math.round(b.getVelocityX() * 16.0),
                            bp.getY() + (int) Math.round(b.getVelocityY() * 16.0));
                }
                if (src != null && tgt != null && src.getApproxDistance(tgt) >= 1.0) {
                    squadActiveSpineRays.add(new int[]{
                            src.getX(), src.getY(), tgt.getX(), tgt.getY(), 1
                    });
                }
            }
        }
    }

    private boolean hasCloseNonLurkerCombatThreat(UnitInfo u, double radiusPx) {
        if (u == null || u.position == null) return false;
        for (UnitInfo e : squadSim.enemies) {
            if (e == null || !e.visible || e.isUndetected() || e.unitType == UnitType.Zerg_Lurker) continue;
            if (!Util.canAttack(e, u)) continue;
            if (u.getDistance(e) <= radiusPx) {
                return true;
            }
        }
        return false;
    }

    /**
     * Multi-Lurker staging & 40px spine-corridor perpendicular sidestep for Bio and BioMech escorts.
     */
    private boolean handleBioLurkerMicro(UnitInfo u, boolean allowStagingHold) {
        if (u == null || u.unit == null || u.position == null || u.flying) return false;
        if (u.unitType.isBuilding() || Util.isSiegeTank(u.unitType)) return false;
        if (u.unit.isAttackFrame() || u.unit.isStartingAttack()) return false;
        if (squadUndetectedLurkerCoords.isEmpty() && squadActiveSpineRays.isEmpty()) return false;

        int ux = u.position.getX();
        int uy = u.position.getY();
        int uid = u.unit.getID();
        int frame = getGs().frameCount;
        boolean lurkerDodgeHeld = frame < unitLurkerDodgeUntilFrame.getOrDefault(uid, -1000);
        double dangerRadius = lurkerDodgeHeld
                ? RangedMicro.LURKER_SAFE_STAGE_EXIT_RADIUS_PX
                : RangedMicro.LURKER_SAFE_STAGE_RADIUS_PX;

        // 1. Inside danger radius of ANY remembered undetected Lurker -> move to safe multi-Lurker stage spot
        if (!squadUndetectedLurkerCoords.isEmpty()
                && RangedMicro.isInsideAnyLurkerDanger(ux, uy, squadUndetectedLurkerCoords, dangerRadius)) {
            Position home = getGs().getNearestCC(u.position, false);
            if (home == null) home = getGs().getPlayer().getStartLocation().toPosition();
            int[] stage = RangedMicro.computeMultiLurkerSafeStagePos(
                    ux, uy, home.getX(), home.getY(),
                    squadUndetectedLurkerCoords, RangedMicro.LURKER_SAFE_STAGE_EXIT_RADIUS_PX);
            Position stagePos = Util.cropPosition(new Position(stage[0], stage[1]));
            if (stagePos.isValid(getGs().getGame())
                    && getGs().getGame().isWalkable(stagePos.toWalkPosition())) {
                unitLurkerDodgeUntilFrame.put(uid, frame + 14);
                UtilMicro.move(u.unit, stagePos);
                return true;
            }
            int[] closest = squadUndetectedLurkerCoords.get(0);
            Position fallback = UtilMicro.kiteAwayAlt(u.position, new Position(closest[0], closest[1]));
            if (fallback != null) {
                unitLurkerDodgeUntilFrame.put(uid, frame + 14);
                UtilMicro.move(u.unit, fallback);
                return true;
            }
        }
        if (lurkerDodgeHeld) {
            // Let an active sidestep/stage move settle for 14f instead of ping-ponging back on the next frame
            return true;
        }

        // 2. Inside a 40px Lurker spine corridor -> step perpendicularly out of the spine line (also in BioMech!)
        if (!squadActiveSpineRays.isEmpty()) {
            int cd = Util.isGroundAttacker(u.unitType) ? u.unit.getGroundWeaponCooldown() : 99;
            boolean isMedic = u.unitType == UnitType.Terran_Medic;
            for (int[] ray : squadActiveSpineRays) {
                if (!RangedMicro.isInLurkerSpineLine(
                        ux, uy, ray[0], ray[1], ray[2], ray[3], RangedMicro.LURKER_SPINE_HALF_WIDTH_PX)) {
                    continue;
                }
                boolean activeBullet = ray[4] == 1;
                double myDistToLurker = Math.hypot(ux - ray[0], uy - ray[1]);
                double primaryDistToLurker = Math.hypot(ray[2] - ray[0], ray[3] - ray[1]);
                boolean standingBehindPrimary = myDistToLurker > primaryDistToLurker + 12.0;
                if (activeBullet || isMedic || cd > 1 || standingBehindPrimary) {
                    int[] side = RangedMicro.computePerpendicularSpineSidestep(
                            ux, uy, ray[0], ray[1], ray[2], ray[3],
                            u.unit.getID(), RangedMicro.LURKER_SIDESTEP_DIST_PX);
                    Position sidePos = Util.cropPosition(new Position(side[0], side[1]));
                    if (sidePos.isValid(getGs().getGame())
                            && getGs().getGame().isWalkable(sidePos.toWalkPosition())) {
                        unitLurkerDodgeUntilFrame.put(uid, frame + 14);
                        UtilMicro.move(u.unit, sidePos);
                        return true;
                    }
                }
            }
        }

        // 3. Safely outside ALL remembered undetected Lurkers -> hold poised staging position for Scan/Vessel
        if (allowStagingHold && !squadUndetectedLurkerCoords.isEmpty()) {
            double checkRadius = Math.max(192.0, u.groundRange + 32.0);
            boolean hasCloseNonLurker = hasCloseNonLurkerCombatThreat(u, checkRadius);
            if (RangedMicro.shouldHoldLurkerStaging(ux, uy, squadUndetectedLurkerCoords, hasCloseNonLurker)) {
                if (u.currentOrder != Order.Stop && u.currentOrder != Order.PlayerGuard
                        && u.currentOrder != Order.MedicHeal) {
                    stopWithCooldown(u.unit);
                }
                return true;
            }
        }
        return false;
    }

    private boolean dodgePsionicStorm(UnitInfo u) {
        if (u == null || u.position == null || u.unitType.isBuilding()) return false;
        if (u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode) return false;
        Unit mu = u.unit;
        Position stormCenter = null;
        double closestStorm = 104.0;
        if (getGs().getGame() != null) {
            for (Bullet b : getGs().bullets) {
                if (b == null || !b.exists() || b.getType() != BulletType.Psionic_Storm) {
                    continue;
                }
                Position bp = b.getPosition();
                if (bp != null) {
                    double d = u.position.getApproxDistance(bp);
                    if (d < closestStorm) {
                        closestStorm = d;
                        stormCenter = bp;
                    }
                }
            }
        }
        if (!mu.isUnderStorm() && stormCenter == null) return false;
        if (stormCenter != null) {
            int[] esc = RangedMicro.computeStormEscapePosition(
                    u.position.getX(), u.position.getY(), stormCenter.getX(), stormCenter.getY(), 128);
            Position safePos = Util.cropPosition(new Position(esc[0], esc[1]));
            if (safePos.isValid(getGs().getGame())
                    && (u.flying || getGs().getGame().isWalkable(safePos.toWalkPosition()))) {
                UtilMicro.move(mu, safePos);
                return true;
            }
        }
        Position closestCC = getGs().getNearestCC(u.position, true);
        if (closestCC != null) {
            UtilMicro.move(mu, closestCC);
            return true;
        }
        return false;
    }

    /**
     * Collects hazard positions of enemies currently chased by an unburrowed friendly Spider Mine.
     */
    private List<Position> collectActiveFriendlyMineHazards() {
        List<Position> hazards = new ArrayList<>();
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally.unit == null || !ally.unit.exists()
                    || ally.unitType != UnitType.Terran_Vulture_Spider_Mine) {
                continue;
            }
            if (ally.burrowed) continue;
            Position hazardPos = null;
            boolean hasTarget = ally.target != null && ally.target.exists();
            if (hasTarget) {
                UnitInfo targetInfo = getGs().unitStorage.getEnemyUnits().get(ally.target);
                hazardPos = (targetInfo != null && targetInfo.lastPosition != null)
                        ? targetInfo.lastPosition : ally.position;
            }
            double closestEnemyDist = Double.MAX_VALUE;
            if (!hasTarget && ally.position != null) {
                for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
                    if (e == null || e.flying || !e.visible || e.lastPosition == null) continue;
                    double d = ally.position.getApproxDistance(e.lastPosition);
                    if (d < closestEnemyDist) {
                        closestEnemyDist = d;
                        hazardPos = e.lastPosition;
                    }
                }
            }
            boolean moving = Math.hypot(ally.unit.getVelocityX(), ally.unit.getVelocityY()) > 0.1;
            if (VultureTactics.isFriendlyMineActivelyChasing(
                    true, ally.burrowed, hasTarget, moving, closestEnemyDist)) {
                Position hPos = hazardPos != null ? hazardPos : ally.position;
                if (hPos != null) {
                    hazards.add(hPos);
                }
            }
        }
        return hazards;
    }

    /**
     * Retreats allied mobile ground units within 6 tiles of an enemy chased by a friendly Spider Mine.
     */
    private boolean dodgeFriendlySpiderMine(UnitInfo u, List<Position> hazards) {
        if (u == null || u.unit == null || u.position == null || u.unitType.isBuilding()) return false;
        boolean isSiegedTank = u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode;
        if (u.flying || isSiegedTank) return false;
        if (Util.isSiegeTank(u.unitType) && TankMicro.isTransitioning(u.unit, u.currentOrder)) {
            return false;
        }
        Position nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (Position h : hazards) {
            double d = u.position.getApproxDistance(h);
            if (VultureTactics.shouldFleeFriendlyMineSplash(false, false, d) && d < nearestDist) {
                nearestDist = d;
                nearest = h;
            }
        }
        if (nearest == null) return false;
        Position safe = UtilMicro.kiteAwayAlt(u.position, nearest);
        if (safe != null) {
            UtilMicro.move(u.unit, safe);
            return true;
        }
        return false;
    }

    /**
     * Collects active enemy Reaver Scarabs and their predicted impact points once per frame.
     * Tuple format: {scarabX, scarabY, impactX, impactY, targetUnitId}.
     */
    private List<int[]> collectActiveScarabHazards() {
        List<int[]> hazards = new ArrayList<>();
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || !e.visible || e.unitType != UnitType.Protoss_Scarab || e.lastPosition == null) {
                continue;
            }
            int sx = e.lastPosition.getX();
            int sy = e.lastPosition.getY();
            int ix = sx;
            int iy = sy;
            int targetId = -1;
            if (e.target != null && e.target.exists()) {
                Position tp = e.target.getPosition();
                if (tp != null) {
                    ix = tp.getX();
                    iy = tp.getY();
                    targetId = e.target.getID();
                }
            } else {
                // Fallback: closest friendly ground unit to the incoming Scarab within 256px
                double bestD = 256.0;
                for (UnitInfo m : members) {
                    if (m == null || m.flying || m.position == null) continue;
                    double d = e.lastPosition.getApproxDistance(m.position);
                    if (d < bestD) {
                        bestD = d;
                        ix = m.position.getX();
                        iy = m.position.getY();
                        targetId = m.id;
                    }
                }
            }
            hazards.add(new int[]{sx, sy, ix, iy, targetId});
        }
        return hazards;
    }

    /**
     * Scatters ground units away from an incoming Reaver Scarab's target/impact point, while
     * dragging the targeted unit away from nearby friendly units.
     */
    private boolean dodgeIncomingScarab(UnitInfo u, List<int[]> hazards) {
        if (u == null || u.unit == null || u.position == null || u.unitType.isBuilding()) return false;
        boolean isSiegedTank = u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode;
        if (u.flying || isSiegedTank) return false;
        if (Util.isSiegeTank(u.unitType) && TankMicro.isTransitioning(u.unit, u.currentOrder)) {
            return false;
        }
        int ux = u.position.getX();
        int uy = u.position.getY();
        for (int[] h : hazards) {
            double distToScarab = Math.hypot(ux - h[0], uy - h[1]);
            double distToImpact = Math.hypot(ux - h[2], uy - h[3]);
            if (!RangedMicro.shouldScatterFromScarab(false, false, distToImpact, distToScarab)) {
                continue;
            }
            boolean amTarget = (u.id == h[4]);
            int allyCx = center != null ? center.getX() : ux;
            int allyCy = center != null ? center.getY() : uy;
            if (amTarget) {
                long sx = 0, sy = 0;
                int cnt = 0;
                for (UnitInfo ally : members) {
                    if (ally == null || ally == u || ally.flying || ally.position == null) continue;
                    if (u.position.getApproxDistance(ally.position) <= 160.0) {
                        sx += ally.position.getX();
                        sy += ally.position.getY();
                        cnt++;
                    }
                }
                if (cnt > 0) {
                    allyCx = (int) (sx / cnt);
                    allyCy = (int) (sy / cnt);
                }
            }
            int[] scatter = RangedMicro.computeScarabScatterPos(
                    ux, uy, h[2], h[3], h[0], h[1], amTarget, allyCx, allyCy,
                    u.unit.getID(), RangedMicro.SCARAB_STEP_DIST_PX);
            Position dest = Util.cropPosition(new Position(scatter[0], scatter[1]));
            if (dest.isValid(getGs().getGame())
                    && getGs().getGame().isWalkable(dest.toWalkPosition())) {
                UtilMicro.move(u.unit, dest);
                return true;
            }
            Position fallback = UtilMicro.kiteAwayAlt(u.position, new Position(h[2], h[3]));
            if (fallback != null) {
                UtilMicro.move(u.unit, fallback);
                return true;
            }
        }
        return false;
    }

    /**
     * Isolates an irradiated friendly unit away from own organic allies, or rushes it into nearby
     * enemy organic clusters when doing so does not drag Irradiate across our own infantry.
     */
    private boolean handleIrradiatedUnit(UnitInfo u) {
        if (u == null || u.unit == null || u.position == null || u.unitType.isBuilding()) return false;
        if (u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode) return false;
        if (Util.isSiegeTank(u.unitType) && TankMicro.isTransitioning(u.unit, u.currentOrder)) {
            return false;
        }
        int ux = u.position.getX();
        int uy = u.position.getY();

        // Compute nearby friendly organic centroid within isolation radius
        long allySx = 0, allySy = 0;
        int allyOrganicCount = 0;
        for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
            if (ally == null || ally == u || ally.unit == null || !ally.unit.exists() || ally.position == null) continue;
            if (!RangedMicro.isOrganicUnitType(ally.unitType) || ally.unit.isIrradiated()) continue;
            if (u.position.getApproxDistance(ally.position) <= RangedMicro.IRRADIATE_ALLY_ISOLATION_RADIUS_PX) {
                allySx += ally.position.getX();
                allySy += ally.position.getY();
                allyOrganicCount++;
            }
        }

        // Find closest visible enemy organic unit within rush range
        UnitInfo closestEnemyOrg = null;
        double closestEnemyOrgDist = Double.MAX_VALUE;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || !e.visible || e.isUndetected() || e.lastPosition == null) continue;
            if (e.flying && !u.flying) continue;
            if (!RangedMicro.isOrganicUnitType(e.unitType)) continue;
            double d = u.position.getApproxDistance(e.lastPosition);
            if (d <= RangedMicro.IRRADIATE_RUSH_ENEMY_RANGE_PX && d < closestEnemyOrgDist) {
                closestEnemyOrgDist = d;
                closestEnemyOrg = e;
            }
        }

        // Check if rushing toward that enemy organic would drag Irradiate through our own organic cluster
        boolean pathCrossesAllies = false;
        if (closestEnemyOrg != null && allyOrganicCount > 0) {
            int acx = (int) (allySx / allyOrganicCount);
            int acy = (int) (allySy / allyOrganicCount);
            double ex = closestEnemyOrg.lastPosition.getX() - ux;
            double ey = closestEnemyOrg.lastPosition.getY() - uy;
            double ax = acx - ux;
            double ay = acy - uy;
            if (ex * ax + ey * ay > 0.0) {
                pathCrossesAllies = true;
            }
        }

        RangedMicro.IrradiateAction action = RangedMicro.decideIrradiatedUnitAction(
                true,
                closestEnemyOrg != null,
                closestEnemyOrgDist,
                pathCrossesAllies,
                allyOrganicCount > 0);
        if (action == RangedMicro.IrradiateAction.RUSH_ENEMY_ORGANIC && closestEnemyOrg != null) {
            UtilMicro.move(u.unit, closestEnemyOrg.lastPosition);
            return true;
        }
        if (action == RangedMicro.IrradiateAction.ISOLATE_FROM_ALLIES && allyOrganicCount > 0) {
            int acx = (int) (allySx / allyOrganicCount);
            int acy = (int) (allySy / allyOrganicCount);
            int[] iso = RangedMicro.computeIrradiateIsolatePos(
                    ux, uy, acx, acy, u.unit.getID(), RangedMicro.IRRADIATE_ALLY_ISOLATION_RADIUS_PX);
            Position isoPos = Util.cropPosition(new Position(iso[0], iso[1]));
            if (isoPos.isValid(getGs().getGame())
                    && (u.flying || getGs().getGame().isWalkable(isoPos.toWalkPosition()))) {
                UtilMicro.move(u.unit, isoPos);
                return true;
            }
            Position fallback = UtilMicro.kiteAwayAlt(u.position, new Position(acx, acy));
            if (fallback != null) {
                UtilMicro.move(u.unit, fallback);
                return true;
            }
        }
        return false;
    }

    /**
     * Finds a detected enemy Spider Mine that this ranged ground unit can safely destroy
     * from outside its 3-tile trigger radius (or immediately if unburrowed).
     */
    private UnitInfo findSafeEnemyMineToClear(UnitInfo u) {
        if (u == null || u.flying || u.unit == null || !Util.isGroundAttacker(u.unitType)) return null;
        double myRange = u.groundRange > 0 ? u.groundRange : u.unitType.groundWeapon().maxRange();
        if (myRange < VultureTactics.SAFE_MINE_CLEAR_MIN_DIST_PX) return null;
        UnitInfo best = null;
        double bestDist = Double.MAX_VALUE;
        for (UnitInfo e : getGs().unitStorage.getEnemyUnits().values()) {
            if (e == null || e.unitType != UnitType.Terran_Vulture_Spider_Mine) continue;
            double d = u.getDistance(e);
            if (VultureTactics.shouldClearEnemyMineNow(
                    e.unitType, e.visible, e.isUndetected(), e.burrowed, myRange, d)
                    && d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    private void executeRangedAttackLogic(UnitInfo u) {
        if (u.unit.isAttackFrame() || u.unit.isStartingAttack())
            return;
        if (getGs().frameCount == u.unit.getLastCommandFrame())
            return;
        if (dodgePsionicStorm(u))
            return;
        UnitInfo safeEnemyMine = findSafeEnemyMineToClear(u);
        if (safeEnemyMine != null && u.unit.getGroundWeaponCooldown() <= 2) {
            UtilMicro.attack(u, safeEnemyMine);
            return;
        }
        if (handleBioLurkerMicro(u, true)) {
            return;
        }
        // Pull critically wounded Marines (< 20 HP enter, >= 30 HP exit hysteresis) behind a nearby Medic with energy
        if (u.unitType == UnitType.Terran_Marine && u.position != null) {
            int mId = u.unit.getID();
            boolean wasPullingBack = unitsPullingBackLowHp.contains(mId);
            int hpCap = wasPullingBack
                    ? RangedMicro.MARINE_LOW_HP_PULLBACK_EXIT_THRESHOLD
                    : RangedMicro.MARINE_LOW_HP_PULLBACK_THRESHOLD;
            if (u.health >= hpCap) {
                unitsPullingBackLowHp.remove(mId);
            } else {
                UnitInfo nearestMedic = null;
                double nearestMedicDist = Double.MAX_VALUE;
                for (UnitInfo ally : getGs().unitStorage.getAllyUnits().values()) {
                    if (ally == null || ally.unit == null || !ally.unit.exists() || ally.position == null) continue;
                    if (ally.unitType != UnitType.Terran_Medic || ally.unit.getEnergy() < 5) continue;
                    double d = u.position.getApproxDistance(ally.position);
                    if (d < nearestMedicDist) {
                        nearestMedicDist = d;
                        nearestMedic = ally;
                    }
                }
                if (nearestMedic != null) {
                    Position closestThreatPos = null;
                    double closestThreatDist = Double.MAX_VALUE;
                    boolean insideThreatRange = false;
                    for (UnitInfo e : squadSim.enemies) {
                        if (e == null || !e.visible || e.isUndetected() || e.lastPosition == null) continue;
                        if (!Util.canAttack(e, u)) continue;
                        double d = u.getDistance(e);
                        int eRange = Util.getAttackRange(e, u);
                        if (d <= Math.max(eRange + 32, 160)) {
                            insideThreatRange = true;
                            if (d < closestThreatDist) {
                                closestThreatDist = d;
                                closestThreatPos = e.lastPosition;
                            }
                        }
                    }
                    if (closestThreatPos != null && RangedMicro.shouldLowHpMarinePullback(
                            true, u.health, true, nearestMedicDist, insideThreatRange, wasPullingBack)) {
                        unitsPullingBackLowHp.add(mId);
                        int[] pull = RangedMicro.computePullbackBehindMedicPos(
                                u.position.getX(), u.position.getY(),
                                nearestMedic.position.getX(), nearestMedic.position.getY(),
                                closestThreatPos.getX(), closestThreatPos.getY(), 48.0);
                        Position pullPos = Util.cropPosition(new Position(pull[0], pull[1]));
                        if (pullPos.isValid(getGs().getGame())
                                && getGs().getGame().isWalkable(pullPos.toWalkPosition())) {
                            UtilMicro.move(u.unit, pullPos);
                        } else {
                            UtilMicro.move(u.unit, nearestMedic.position);
                        }
                        return;
                    } else {
                        unitsPullingBackLowHp.remove(mId);
                    }
                } else {
                    unitsPullingBackLowHp.remove(mId);
                }
            }
        }
        UnitInfo target = Util.getRangedTarget(u, squadTargets, attack);
        if (target == null) {
            // Preserve live AttackUnit target instead of overwriting with AttackMove every 2 frames
            Unit curTgt = u.unit.getOrderTarget();
            if (u.currentOrder == Order.AttackUnit && curTgt != null && curTgt.exists() && curTgt.isVisible()) {
                return;
            }
            if (attack != null && !tryClearDestructibleNeutralBlocker(u, attack, false))
                UtilMicro.attack(u.unit, getFormationPosition(u, resolveUnitGroundGoal(u, attack)));
            return;
        }
        double distToTarget = u.getDistance(target);
        WeaponType w = Util.getWeapon(u, target);
        double range = u.player.weaponMaxRange(w);
        int rawCooldown = target.flying ? u.unit.getAirWeaponCooldown()
                : u.unit.getGroundWeaponCooldown();
        boolean targetCanAttackMe = Util.canAttack(target, u);
        int targetRange = targetCanAttackMe ? Util.getAttackRange(target, u) : 0;

        // Check for any close active (non-fleeing) melee threats (Zealots, Zerglings, DTs, Firebats)
        boolean hasCloseMelee = false;
        double closestMeleeDist = Double.MAX_VALUE;
        for (UnitInfo e : squadSim.enemies) {
            if (e == null || e.flying || !e.visible || e.unitType.isBuilding()) continue;
            if (!Util.canAttack(e, u)) continue;
            int eRange = Util.getAttackRange(e, u);
            if (eRange > 0 && eRange <= 32) {
                boolean meleeFleeing = e.position != null && !e.unit.isAttacking() && !e.unit.isStartingAttack()
                        && RangedMicro.isTargetFleeing(
                                u.position.getX(), u.position.getY(),
                                e.position.getX(), e.position.getY(),
                                e.unit.getVelocityX(), e.unit.getVelocityY());
                if (meleeFleeing) continue;
                double d = u.getDistance(e);
                if (d < closestMeleeDist) closestMeleeDist = d;
                if (d <= 96) hasCloseMelee = true;
            }
        }

        Position predictedPosition = UtilMicro.predictUnitPosition(target, 2);
        boolean targetMovingAway = false;
        if (target.visible && target.position != null && !target.unitType.isBuilding()
                && !target.unit.isAttacking() && !target.unit.isStartingAttack()) {
            targetMovingAway = RangedMicro.isTargetFleeing(
                    u.position.getX(), u.position.getY(),
                    target.position.getX(), target.position.getY(),
                    target.unit.getVelocityX(), target.unit.getVelocityY());
        }

        RangedMicro.RangedDecisionContext ctx = new RangedMicro.RangedDecisionContext();
        ctx.isAttackFrame = u.unit.isAttackFrame();
        ctx.isStartingAttack = u.unit.isStartingAttack();
        ctx.isTankMode = u.unitType == UnitType.Terran_Siege_Tank_Tank_Mode;
        ctx.weaponCooldown = rawCooldown;
        ctx.remainingLatencyFrames = getGs().getGame().getRemainingLatencyFrames();
        ctx.myRange = range;
        ctx.mySpeed = u.speed > 0.01 ? u.speed : u.unitType.topSpeed();
        ctx.distToTarget = distToTarget;
        ctx.targetRange = targetRange;
        ctx.targetTopSpeed = target.unitType.topSpeed();
        ctx.distToSquadCenter = center != null ? u.getDistance(center) : 0.0;
        ctx.targetIsSiegedTank = target.unitType == UnitType.Terran_Siege_Tank_Siege_Mode;
        ctx.targetIsRepairingBunkerSCV = target.unitType == UnitType.Terran_SCV
                && target.unit.isRepairing()
                && target.unit.getOrderTarget() != null
                && target.unit.getOrderTarget().getType() == UnitType.Terran_Bunker;
        ctx.targetIsNonAttackingBuilding = target.unitType.isBuilding() && !targetCanAttackMe;
        ctx.targetCanAttackMe = targetCanAttackMe;
        ctx.targetMovingAway = targetMovingAway;
        ctx.hasCloseMeleeThreat = hasCloseMelee;
        ctx.closestMeleeDist = closestMeleeDist;
        ctx.nearUndetectedLurker = !u.flying && !squadUndetectedLurkerCoords.isEmpty()
                && RangedMicro.isInsideAnyLurkerDanger(
                        u.position.getX(), u.position.getY(),
                        squadUndetectedLurkerCoords, RangedMicro.LURKER_SAFE_STAGE_RADIUS_PX);
        ctx.targetIsBurrowedLurker = target.unitType == UnitType.Zerg_Lurker && target.burrowed;
        Position defenseAnchor = null;
        boolean isBio = u.unitType == UnitType.Terran_Marine || u.unitType == UnitType.Terran_Firebat;
        // Beside the Bunker they would watch the enemy kill the SCVs
        boolean helpsMiners = SquadManager.isRaidingMiners(target)
                || target.unitType == UnitType.Zerg_Mutalisk && Util.isInOurBases(target);
        boolean allowBunkerAnchor = isBio && !helpsMiners && !getGs().getStrat().proxy
                && (status == Status.DEFENSE || status == Status.REGROUP || (status == Status.ATTACK && !getGs().needToAttack()));
        if (allowBunkerAnchor) {
            Position bunkerAnchor = findNearestActiveBunker(u.position, RangedMicro.BUNKER_ANCHOR_SEARCH_RADIUS_PX);
            if (bunkerAnchor != null) {
                Position homeCC = getHomeReferenceForBunker(bunkerAnchor);
                if (target.lastPosition == null || homeCC == null
                        || !RangedMicro.isPositionBehindBunker(
                                target.lastPosition.getApproxDistance(homeCC), bunkerAnchor.getApproxDistance(homeCC))) {
                    defenseAnchor = bunkerAnchor;
                    ctx.bunkerAnchorActive = true;
                    ctx.defensiveLeashActive = true;
                    ctx.distFromDefenseAnchor = u.position != null ? u.position.getApproxDistance(bunkerAnchor) : 0.0;
                    ctx.targetBeyondDefensiveLeash = target.lastPosition != null
                            && target.lastPosition.getApproxDistance(bunkerAnchor) > RangedMicro.DEFENSIVE_LEASH_RADIUS_PX;
                }
            }
        }
        if (defenseAnchor == null && !helpsMiners && status == Status.DEFENSE && !Util.isSiegeTank(u.unitType)) {
            defenseAnchor = findDefensiveCoverAnchor(u);
            if (defenseAnchor != null) {
                ctx.defensiveLeashActive = true;
                ctx.distFromDefenseAnchor = u.position != null ? u.position.getApproxDistance(defenseAnchor) : 0.0;
                ctx.targetBeyondDefensiveLeash = target.lastPosition != null
                        && target.lastPosition.getApproxDistance(defenseAnchor) > RangedMicro.DEFENSIVE_LEASH_RADIUS_PX + 32.0;
            }
        }
        if (defenseAnchor != null) {
            ctx.targetOutrangesOrHarasses = targetRange > range + 8.0
                    || target.unitType == UnitType.Protoss_Dragoon
                    || target.unitType == UnitType.Protoss_Shuttle
                    || target.unitType == UnitType.Protoss_Reaver
                    || target.flying;
        }
        if (ctx.targetIsBurrowedLurker) {
            int attackersNear = 0;
            for (UnitInfo ally : members) {
                if (ally != null && ally.unit != null && ally.unit.exists()
                        && (ally.unitType == UnitType.Terran_Marine || ally.unitType == UnitType.Terran_Goliath || ally.unitType == UnitType.Terran_Firebat || Util.isSiegeTank(ally.unitType))
                        && ally.getDistance(target) <= 320) {
                    attackersNear++;
                }
            }
            ctx.nearbyAlliedAttackers = attackersNear;
        }

        RangedMicro.RangedAction action = RangedMicro.decideRangedAction(ctx);
        switch (action) {
            case WAIT_ATTACK_ANIMATION:
                return;
            case HOLD_DEFENSIVE_LEASH:
                // canFire before mayAdvance: if ANY other valid enemy is already in range, shoot it!
                UnitInfo inRangeOther = findBestInRangeTarget(u, range);
                if (inRangeOther != null) {
                    UtilMicro.attack(u, inRangeOther);
                    if (rawCooldown <= 3) {
                        int shotDmg = FocusFire.estimateShotDamage(u.unitType, inRangeOther.unitType, inRangeOther.flying);
                        FocusFire.reserveDamage(inRangeOther.id, shotDmg, getGs().frameCount);
                    }
                    return;
                }
                double holdDist = ctx.bunkerAnchorActive ? 128.0 : RangedMicro.DEFENSIVE_LEASH_RADIUS_PX;
                if (defenseAnchor != null && ctx.distFromDefenseAnchor > holdDist) {
                    UtilMicro.move(u.unit, defenseAnchor);
                } else if (u.currentOrder != Order.Stop && u.currentOrder != Order.PlayerGuard
                        && Util.shouldIStop(u.position)) {
                    stopWithCooldown(u.unit);
                }
                return;
            case SHOOT_TARGET:
                UtilMicro.attack(u, target);
                if (rawCooldown <= 3) {
                    int shotDmg = FocusFire.estimateShotDamage(u.unitType, target.unitType, target.flying);
                    FocusFire.reserveDamage(target.id, shotDmg, getGs().frameCount);
                }
                return;
            case MOVE_CLOSER:
                if (target.unitType == UnitType.Terran_Vulture_Spider_Mine && target.burrowed
                        && distToTarget <= VultureTactics.SAFE_MINE_CLEAR_MIN_DIST_PX + 24.0) {
                    UtilMicro.attack(u, target);
                    return;
                }
                Position moveGoal = (predictedPosition != null && predictedPosition.isValid(getGs().getGame()))
                        ? predictedPosition : target.lastPosition;
                if (moveGoal != null && !tryClearDestructibleNeutralBlocker(u, moveGoal, false)) {
                    UtilMicro.move(u.unit, resolveUnitGroundGoal(u, moveGoal));
                }
                return;
            case KITE_BACK:
                if (ctx.targetIsBurrowedLurker && ctx.nearbyAlliedAttackers >= 4 && target.lastPosition != null) {
                    int[] spread = RangedMicro.computeLurkerSpreadOffset(
                            u.position.getX(), u.position.getY(),
                            target.lastPosition.getX(), target.lastPosition.getY(),
                            u.unit.getID(), (int) Math.max(128.0, range - 8.0));
                    Position spreadPos = Util.cropPosition(new Position(spread[0], spread[1]));
                    if (spreadPos.isValid(getGs().getGame())
                            && getGs().getGame().isWalkable(spreadPos.toWalkPosition())) {
                        UtilMicro.move(u.unit, spreadPos);
                        return;
                    }
                }
                Position safeFallback = findNearestActiveBunker(u.position, RangedMicro.BUNKER_RETREAT_SEARCH_RADIUS_PX);
                if (safeFallback == null) {
                    safeFallback = getGs().getNearestCC(u.position, false);
                }
                ThreatMap tm = getGs().threatMap;
                // Compute slight lateral divergence away from clumped nearby allies and prefer high ground on 360-deg kite
                if (tm != null && safeFallback != null && target.lastPosition != null) {
                    double divX = 0.0, divY = 0.0;
                    int divCount = 0;
                    for (UnitInfo ally : members) {
                        if (ally == null || ally == u || ally.flying != u.flying || ally.position == null) continue;
                        if (u.position.getApproxDistance(ally.position) <= 64.0) {
                            divX += (u.position.getX() - ally.position.getX());
                            divY += (u.position.getY() - ally.position.getY());
                            divCount++;
                        }
                    }
                    if (divCount > 0) {
                        divX /= divCount;
                        divY /= divCount;
                    }
                    Position safeKite = tm.compute360EscapePosition(
                            u.position, target.lastPosition, safeFallback, u.flying, false,
                            divX, divY, getGs().getGame(), 72);
                    if (safeKite != null && safeKite.isValid(getGs().getGame())) {
                        UtilMicro.move(u.unit, safeKite);
                        return;
                    }
                }
                Position kitePos = target.lastPosition != null
                        ? UtilMicro.kiteAwayAlt(u.position, target.lastPosition) : null;
                if (kitePos != null) {
                    UtilMicro.move(u.unit, kitePos);
                } else {
                    kitePos = UtilMicro.kiteAway(u.unit, squadSim.enemies);
                    if (kitePos != null) UtilMicro.move(u.unit, kitePos);
                    else UtilMicro.attack(u, target);
                }
                return;
        }
    }

    private Position findNearestActiveBunker(Position ref, double maxDistPx) {
        if (ref == null || getGs().tech.DBs.isEmpty()) return null;
        Position defPos = getGs().mil.defendPosition;
        bwem.Area mainArea = (getGs().mainCC != null && getGs().mainCC.first != null)
                ? getGs().mainCC.first.getArea() : null;
        bwem.Area natArea = getGs().naturalArea;
        boolean expandedToNatural = getGs().holdsNaturalLine();

        Position bestActive = null;
        double bestActiveDist = Double.MAX_VALUE;
        Position bestFallback = null;
        double bestFallbackDist = Double.MAX_VALUE;
        for (Unit b : getGs().tech.DBs.keySet()) {
            if (b == null || !b.exists() || !b.isCompleted()) continue;
            Position bPos = b.getPosition();
            if (bPos == null) continue;
            double d = ref.getApproxDistance(bPos);
            if (d > maxDistPx) continue;
            bwem.Area bunkerArea = (getGs().bwem != null && getGs().bwem.getMap() != null)
                    ? getGs().bwem.getMap().getArea(b.getTilePosition()) : null;
            boolean bunkerInMain = mainArea != null && mainArea.equals(bunkerArea);
            boolean bunkerInNat = natArea != null && natArea.equals(bunkerArea);
            double distToDef = defPos != null ? bPos.getApproxDistance(defPos) : 0.0;
            boolean obsoleteMain = RangedMicro.isObsoleteMainBunker(
                    expandedToNatural, bunkerInMain, bunkerInNat, distToDef);
            if (!obsoleteMain) {
                if (d < bestActiveDist) {
                    bestActiveDist = d;
                    bestActive = bPos;
                }
            } else if (!bunkerInMain && d < bestFallbackDist) {
                bestFallbackDist = d;
                bestFallback = bPos;
            }
        }
        return bestActive != null ? bestActive : bestFallback;
    }

    private Position getHomeReferenceForBunker(Position bunkerPos) {
        Position pos = bunkerPos != null ? getGs().getNearestCC(bunkerPos, true) : null;
        if (pos == null) {
            pos = getGs().getPlayer().getStartLocation().toPosition();
        }
        return pos;
    }

    private Position getBunkerMedicStandOffPos(Position bunkerPos) {
        if (bunkerPos == null) return null;
        Position home = getHomeReferenceForBunker(bunkerPos);
        if (home == null) return bunkerPos;
        int[] pt = RangedMicro.computeBunkerMedicStandOffPos(
                bunkerPos.getX(), bunkerPos.getY(),
                home.getX(), home.getY(),
                RangedMicro.BUNKER_MEDIC_STANDOFF_PX);
        return Util.cropPosition(new Position(pt[0], pt[1]));
    }

    private Position findDefensiveCoverAnchor(UnitInfo u) {
        if (u == null || u.position == null) return null;
        if (getGs().CCs.size() > 2 && getGs().frameCount > 24 * 60 * 9) return null;
        Position best = null;
        double bestDist = 384.0;
        for (Unit b : getGs().tech.DBs.keySet()) {
            if (b == null || !b.exists() || !b.isCompleted()) continue;
            double d = u.position.getApproxDistance(b.getPosition());
            if (d < bestDist) {
                bestDist = d;
                best = b.getPosition();
            }
        }
        for (UnitInfo m : members) {
            if (m == null || !Util.isSiegeTank(m.unitType) || !m.unit.exists() || m.position == null) continue;
            if (!m.unit.isSieged()) continue;
            double d = u.position.getApproxDistance(m.position);
            if (d < bestDist) {
                bestDist = d;
                best = m.position;
            }
        }
        return best;
    }

    private UnitInfo findBestInRangeTarget(UnitInfo u, double myRangePx) {
        Set<UnitInfo> inRange = new HashSet<>();
        for (UnitInfo e : squadSim.enemies) {
            if (e == null || !e.visible || e.isUndetected()) continue;
            if (e.flying && !Util.isAirAttacker(u.unitType)) continue;
            if (!e.flying && !Util.isGroundAttacker(u.unitType)) continue;
            WeaponType w = Util.getWeapon(u, e);
            if (w == WeaponType.None) continue;
            double r = u.player.weaponMaxRange(w);
            if (r <= 0) r = myRangePx;
            if (u.getDistance(e) <= r + 8.0) {
                inRange.add(e);
            }
        }
        return inRange.isEmpty() ? null : Util.getRangedTarget(u, inRange, attack);
    }

    private UnitInfo findInRangeRetreatVolleyTarget(UnitInfo u) {
        if (u == null || u.unit == null || u.position == null) return null;
        if (Util.isSiegeTank(u.unitType) && u.unit.isSieged()) return null;
        boolean inHazard = u.unit.isUnderStorm()
                || (!u.flying && !squadUndetectedLurkerCoords.isEmpty()
                && RangedMicro.isInsideAnyLurkerDanger(
                        u.position.getX(), u.position.getY(),
                        squadUndetectedLurkerCoords, RangedMicro.LURKER_SAFE_STAGE_RADIUS_PX));
        int latency = getGs().getGame().getRemainingLatencyFrames();
        Set<UnitInfo> eligible = new HashSet<>();
        for (UnitInfo e : squadSim.enemies) {
            if (e == null || !e.visible || e.isUndetected()) continue;
            if (e.flying && !Util.isAirAttacker(u.unitType)) continue;
            if (!e.flying && !Util.isGroundAttacker(u.unitType)) continue;
            WeaponType w = Util.getWeapon(u, e);
            if (w == WeaponType.None) continue;
            double r = u.player.weaponMaxRange(w);
            int cd = e.flying ? u.unit.getAirWeaponCooldown()
                    : u.unit.getGroundWeaponCooldown();
            double d = u.getDistance(e);
            if (RangedMicro.canFireRetreatVolley(
                    u.unit.isAttackFrame(), u.unit.isStartingAttack(),
                    cd, latency, d, r, u.percentHealth, inHazard)) {
                eligible.add(e);
            }
        }
        return eligible.isEmpty() ? null : Util.getRangedTarget(u, eligible, attack);
    }

    public void giveMoveOrder(Position retreat) {
        if (retreat == null) return;
        int frameCount = getGs().frameCount;
        for (UnitInfo u : members) {
            Unit pU = u.unit;
            if (u.unitType == UnitType.Terran_Siege_Tank_Siege_Mode) {
                TankMicro.TankState stState = TankMicro.getOrCreateState(pU.getID());
                if (frameCount - stState.lastSiegeFrame >= TankMicro.MIN_SIEGE_HOLD_FRAMES) {
                    UtilMicro.unsiege(pU);
                }
                continue;
            }
            if (u.unitType == UnitType.Terran_Siege_Tank_Tank_Mode && pU.getOrder() == Order.Sieging)
                continue;
            UtilMicro.move(u.unit, retreat);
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
        ATTACK, IDLE, REGROUP, ADVANCE, DEFENSE,
        /** Waits outside the enemy base, see {@link Containment}. */
        CONTAIN
    }
}
