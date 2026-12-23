package ecgberht.BehaviourTrees.Repair;
import ecgberht.brain.*;


import bwem.Area;
import bwem.Base;
import ecgberht.Agents.Agent;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;

public class CheckBuildingFlames extends BrainAction {

    private static final int BASE_REPAIR_RADIUS_PX = 450;
    private static final int MOBILE_REPAIR_RELEASE_RADIUS_PX = 580;
    public static final int REPAIR_REISSUE_COOLDOWN_FRAMES = 18;
    public static final int STUCK_REPAIRER_TIMEOUT_FRAMES = 24 * 12;
    private static final int FAILED_TARGET_COOLDOWN_FRAMES = 24 * 10;

    private final java.util.Map<Integer, Integer> repairAssignFrame = new java.util.HashMap<>();
    private final java.util.Map<Integer, Integer> failedRepairTargets = new java.util.HashMap<>();

    public static boolean shouldIssueRepairCommand(
            boolean isRepairing,
            boolean alreadyTargetingSameUnit,
            boolean isFollowingOrRepairOrder,
            int framesSinceLastCommand) {
        if (isRepairing || alreadyTargetingSameUnit || isFollowingOrRepairOrder) return false;
        return framesSinceLastCommand >= REPAIR_REISSUE_COOLDOWN_FRAMES;
    }

    /**
     * Pure helper deciding how many SCVs should repair a damaged building/unit:
     * - Bunkers under fire/defense/cheese get 2 (or 3 if heavily damaged under active attack)
     * - Missile Turrets under fire or < 70% HP get 2 SCVs so they survive Mutalisk/Wraith focus
     * - Command Centers under fire below 75% HP get 2 SCVs
     * - Everything else gets 1 SCV
     */
    public static int computeDesiredRepairers(
            boolean isBunker,
            boolean isTurret,
            boolean isCommandCenter,
            int currentHp,
            int maxHp,
            boolean underAttack,
            boolean globalDefense,
            boolean bunkerPrePosition) {
        if (maxHp <= 0) return 0;
        boolean damaged = currentHp < maxHp;
        if (isBunker) {
            if (!damaged && !bunkerPrePosition) return 0;
            if (underAttack && currentHp < (maxHp * 65) / 100) return 3;
            if (globalDefense || underAttack || bunkerPrePosition) return 2;
            return 1;
        }
        if (!damaged) return 0;
        if (isTurret) {
            return (underAttack || currentHp < (maxHp * 70) / 100) ? 2 : 1;
        }
        if (isCommandCenter) {
            return (underAttack && currentHp < (maxHp * 75) / 100) ? 2 : 1;
        }
        return 1;
    }

    /**
     * Pure timeout guard for stuck/unreachable repairers: releases an SCV that has been
     * assigned for >12s without actually repairing and is either idle or still far away.
     */
    public static boolean isRepairerStuck(
            int elapsedAssignedFrames,
            boolean isRepairing,
            boolean isIdle,
            double distToTargetPx) {
        if (isRepairing) return false;
        if (elapsedAssignedFrames < STUCK_REPAIRER_TIMEOUT_FRAMES) return false;
        return isIdle || distToTargetPx > 96.0;
    }

    /** The time an SCV waits next to an undamaged Bunker is not time stuck. */
    public static boolean shouldResetStuckTimer(boolean targetDamaged, boolean isRepairing) {
        return !targetDamaged || isRepairing;
    }

    static boolean isEarlyRushRepairWindow(int frame) {
        IntelligenceAgency.EnemyStrats enemyStrat = IntelligenceAgency.getEnemyStrat();
        return shouldPrePositionBunkerRepair(
                enemyStrat == IntelligenceAgency.EnemyStrats.ZealotRush
                        || enemyStrat == IntelligenceAgency.EnemyStrats.MarineRush,
                IntelligenceAgency.enemyHasType(UnitType.Protoss_Cybernetics_Core, UnitType.Terran_Factory), frame);
    }

    /** Pure mass-Zealot openings hit after 05:30, so repairers stay until 07:30 unless the enemy teched. */
    public static boolean shouldPrePositionBunkerRepair(boolean zealotRush, boolean enemyHasCore, int frame) {
        return zealotRush && frame >= 24 * 132 && frame <= 24 * (enemyHasCore ? 330 : 450);
    }

    public CheckBuildingFlames(String name, GameState gh) {
        super(name, gh);
    }

    public static int computeMaxConcurrentRepairers(int miningWorkers, boolean bunkerUnderAttack) {
        return Math.min(8, Math.max(2, miningWorkers / 3)) + (bunkerUnderAttack ? 2 : 0);
    }

    public static boolean hasEnoughResourcesForRepair(int minerals, int gas, boolean costsGas, boolean hasGasIncome) {
        if (minerals < REPAIR_ASSIGN_MIN_MINERALS) return false;
        if (costsGas && gas < 2 && !hasGasIncome) return false;
        return true;
    }

    public static int computeTurretRepairersForThreats(
            int currentHp, int maxHp, boolean underAttack, int nearbyMutas, int nearbyDts) {
        if (maxHp <= 0) return 0;
        if (nearbyDts > 0) return 4;
        if (nearbyMutas >= 4) return Math.min(4, 1 + nearbyMutas / 2);
        if (currentHp >= maxHp && nearbyMutas < 4) return 0;
        return (underAttack || currentHp < (maxHp * 70) / 100) ? 2 : 1;
    }

    private boolean isNearOwnBase(Mechanical target, int maxRadiusPx) {
        if (target == null || !target.exists()) return false;
        Position pos = target.getPosition();
        Area unitArea = gameState.bwem.getMap().getArea(target.getTilePosition());
        for (Entry<Base, CommandCenter> entry : gameState.CCs.entrySet()) {
            Base b = entry.getKey();
            CommandCenter cc = entry.getValue();
            if (unitArea != null && b.getArea() != null && b.getArea().equals(unitArea)) {
                return true;
            }
            if (cc != null && cc.exists() && cc.getPosition().getDistance(pos) <= maxRadiusPx) {
                return true;
            }
        }
        for (Entry<Base, CommandCenter> entry : gameState.islandCCs.entrySet()) {
            Base b = entry.getKey();
            CommandCenter cc = entry.getValue();
            if (unitArea != null && b.getArea() != null && b.getArea().equals(unitArea)) {
                return true;
            }
            if (cc != null && cc.exists() && cc.getPosition().getDistance(pos) <= maxRadiusPx) {
                return true;
            }
        }
        if (gameState.naturalChoke != null && gameState.naturalChoke.getCenter() != null
                && gameState.naturalChoke.getCenter().toPosition().getDistance(pos) <= maxRadiusPx) {
            return true;
        }
        return false;
    }

    private boolean hasWalkableGroundBelow(Mechanical target) {
        if (target == null || !target.exists()) return false;
        boolean flying = (target instanceof Building && ((Building) target).isFlying())
                || (target instanceof MobileUnit && ((MobileUnit) target).isFlying());
        if (!flying) return true;
        org.openbw.bwapi4j.BWMap bwMap = gameState.getGame().getBWMap();
        org.openbw.bwapi4j.TilePosition tp = target.getTilePosition();
        if (tp == null) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                org.openbw.bwapi4j.TilePosition p = new org.openbw.bwapi4j.TilePosition(tp.getX() + dx, tp.getY() + dy);
                if (bwMap.isValidPosition(p) && bwMap.isWalkable(p.toWalkPosition())) {
                    return true;
                }
            }
        }
        return false;
    }

    private int countAssignedRepairers(Mechanical target) {
        int count = 0;
        for (Mechanical r : gameState.eco.repairerTask.values()) {
            if (target.equals(r)) count++;
        }
        return count;
    }

    private boolean isTargetOnCooldown(Mechanical target) {
        if (target == null) return true;
        Integer until = failedRepairTargets.get(target.getId());
        if (until == null) return false;
        if (gameState.frameCount >= until) {
            failedRepairTargets.remove(target.getId());
            return false;
        }
        return true;
    }

    private boolean hasConnectedRepairer(Mechanical target, int maxDistPx) {
        if (target == null || !target.exists()) return false;
        if (!hasWalkableGroundBelow(target)) return false;
        Position tPos = target.getPosition();
        org.openbw.bwapi4j.TilePosition tTile = target.getTilePosition();
        for (Worker w : gameState.workerIdle) {
            if (w == null || !w.exists() || w.getLastCommandFrame() == gameState.frameCount) continue;
            if (!Util.isConnected(w.getTilePosition(), tTile)) continue;
            if (w.getDistance(tPos) <= maxDistPx) return true;
        }
        for (Worker w : gameState.eco.workerMining.keySet()) {
            if (w == null || !w.exists() || w.getLastCommandFrame() == gameState.frameCount) continue;
            if (!Util.isConnected(w.getTilePosition(), tTile)) continue;
            double dist = w.getDistance(tPos);
            if (dist > maxDistPx) continue;
            // Align with ChooseRepairer: only accept carrying SCVs within 320px
            if (!w.isCarryingMinerals() || dist <= 320.0) return true;
        }
        if (target instanceof Bunker || target instanceof CommandCenter || target instanceof Dropship) {
            for (Worker w : gameState.eco.workerGas.keySet()) {
                if (w == null || !w.exists() || w.getLastCommandFrame() == gameState.frameCount) continue;
                if (!Util.isConnected(w.getTilePosition(), tTile)) continue;
                if (w.getDistance(tPos) <= maxDistPx) return true;
            }
        }
        return false;
    }

    private boolean isNonBunkerTargetUnderLethalFire(Mechanical target) {
        if (target == null || !target.exists() || target instanceof Bunker) return false;
        Position pos = target.getPosition();
        if (pos == null) return false;
        for (UnitInfo e : gameState.unitStorage.getEnemyUnits().values()) {
            if (e == null || !e.lastPositionValid || e.lastPosition == null || e.unitType == null) continue;
            if (gameState.frameCount - e.lastVisibleFrame > 24 * 6) continue;
            if (e.unitType == UnitType.Zerg_Lurker && e.lastPosition.getDistance(pos) <= 224.0) return true;
            if (e.unitType == UnitType.Terran_Siege_Tank_Siege_Mode && e.lastPosition.getDistance(pos) <= 384.0) return true;
            if (e.unitType == UnitType.Protoss_Carrier && e.lastPosition.getDistance(pos) <= 320.0) return true;
            if (e.unitType == UnitType.Protoss_Reaver && e.lastPosition.getDistance(pos) <= 288.0) return true;
            if (e.unitType == UnitType.Protoss_Dragoon && e.lastPosition.getDistance(pos) <= 224.0) return true;
            if (e.unitType == UnitType.Zerg_Hydralisk && e.lastPosition.getDistance(pos) <= 192.0) return true;
            if (e.unitType == UnitType.Protoss_Dark_Templar && !(target instanceof MissileTurret) && e.lastPosition.getDistance(pos) <= 128.0) return true;
            if (e.unitType == UnitType.Zerg_Ultralisk && e.lastPosition.getDistance(pos) <= 128.0) return true;
            if (e.unitType == UnitType.Protoss_Archon && e.lastPosition.getDistance(pos) <= 160.0) return true;
        }
        return false;
    }

    public static final int REPAIR_ASSIGN_MIN_MINERALS = 5;
    public static final int REPAIR_LOW_MINERAL_GRACE_FRAMES = 36;

    /**
     * Hysteresis guard for low-mineral repair release: avoids 6-frame Move->Stop->Harvest1 loops
     * when minerals briefly dip to 0 as a Marine/SCV queues up and immediately returns to 8m.
     */
    public static boolean shouldReleaseRepairerForLowMinerals(
            int minerals,
            boolean isBunker,
            int assignedElapsedFrames) {
        if (isBunker || minerals >= 2) return false;
        return assignedElapsedFrames >= REPAIR_LOW_MINERAL_GRACE_FRAMES;
    }

    public static boolean shouldReleaseExcessBunkerRepairerAtZeroMinerals(
            int minerals,
            boolean isBunker,
            int assignedElapsedFrames,
            int miningWorkerCount) {
        return isBunker && minerals == 0 && miningWorkerCount == 0
                && assignedElapsedFrames >= REPAIR_LOW_MINERAL_GRACE_FRAMES;
    }

    /**
     * Releases an SCV immediately when a repaired mobile unit (Vulture, Wraith, Tank, Dropship)
     * decides to depart (active non-retreat agent, non-idle squad, or moving away from the SCV),
     * preventing repair SCVs from chasing departing units across the base.
     */
    public static boolean shouldReleaseDepartingMobileTarget(
            boolean isMobileUnit,
            boolean agentActiveNonRetreat,
            boolean squadNotIdle,
            boolean targetMovingAway,
            double targetSpeedPxPerFrame,
            double distToTargetPx) {
        if (!isMobileUnit) return false;
        if (agentActiveNonRetreat && (targetSpeedPxPerFrame > 1.2 || distToTargetPx > 96.0)) return true;
        if (squadNotIdle && (targetSpeedPxPerFrame > 1.0 || distToTargetPx > 96.0)) return true;
        return targetMovingAway && targetSpeedPxPerFrame > 1.5 && distToTargetPx > 48.0;
    }

    private boolean isDepartingMobileTarget(SCV repairer, Mechanical target) {
        if (target instanceof Barracks && ((Barracks) target).isFlying()) {
            Agent ag = gameState.mil.agents.get(target);
            if (ag instanceof ecgberht.Agents.FloatingBarracksAgent) {
                ecgberht.Agents.FloatingBarracksAgent fba = (ecgberht.Agents.FloatingBarracksAgent) ag;
                if (!fba.isWaitingForRepair()) return true;
            }
            return !isNearOwnBase(target, MOBILE_REPAIR_RELEASE_RADIUS_PX);
        }
        if (!(target instanceof MobileUnit)) return false;
        MobileUnit mu = (MobileUnit) target;
        if (mu.getTransport() != null) return true;
        double speed = Math.hypot(mu.getVelocityX(), mu.getVelocityY());
        double dist = repairer.getDistance(mu);
        boolean movingAway = ecgberht.Util.RangedMicro.isTargetFleeing(
                repairer.getPosition().getX(), repairer.getPosition().getY(),
                mu.getPosition().getX(), mu.getPosition().getY(),
                mu.getVelocityX(), mu.getVelocityY());
        Agent ag = gameState.mil.agents.get(mu);
        boolean agentActiveNonRetreat = false;
        if (ag != null) {
            String st = ag.statusToString();
            agentActiveNonRetreat = !("Retreat".equalsIgnoreCase(st) || "Idle".equalsIgnoreCase(st));
        }
        boolean squadNotIdle = false;
        if (gameState.sqManager != null) {
            for (Squad s : gameState.sqManager.squads.values()) {
                if (s != null && s.status != Squad.Status.IDLE
                        && s.status != Squad.Status.DEFENSE
                        && s.status != Squad.Status.REGROUP) {
                    for (UnitInfo m : s.members) {
                        if (m != null && mu.equals(m.unit)) {
                            squadNotIdle = true;
                            break;
                        }
                    }
                }
                if (squadNotIdle) break;
            }
        }
        return shouldReleaseDepartingMobileTarget(
                true, agentActiveNonRetreat, squadNotIdle, movingAway, speed, dist);
    }

    private boolean canAffordTargetRepair(Mechanical mech) {
        if (mech == null) return false;
        boolean costsGas = mech.getType().gasPrice() > 0;
        boolean hasGasIncome = !gameState.eco.workerGas.isEmpty();
        return hasEnoughResourcesForRepair(
                gameState.getPlayer().minerals(), gameState.getPlayer().gas(), costsGas, hasGasIncome);
    }

    private boolean canAssignBuildingRepair(Building b, int desiredCount, int maxDistPx) {
        if (b == null || !b.exists() || !b.isCompleted() || b.isFlying() || !(b instanceof Mechanical)) return false;
        if (desiredCount <= 0) return false;
        Mechanical mech = (Mechanical) b;
        if (!canAffordTargetRepair(mech)) return false;
        if (countAssignedRepairers(mech) >= desiredCount) return false;
        if (isTargetOnCooldown(mech)) return false;
        if (isNonBunkerTargetUnderLethalFire(mech)) return false;
        return hasConnectedRepairer(mech, maxDistPx);
    }

    private int countNearbyEnemyType(Position pos, UnitType type, double radiusPx) {
        int count = 0;
        if (pos == null) return 0;
        for (UnitInfo e : gameState.unitStorage.getEnemyUnitsWithValidPosition()) {
            if (e != null && e.unitType == type && e.lastPosition != null
                    && gameState.frameCount - e.lastVisibleFrame <= 24 * 8
                    && e.lastPosition.getDistance(pos) <= radiusPx) {
                count++;
            }
        }
        return count;
    }

    @Override
    public BrainStatus execute() {
        try {
            int frame = gameState.frameCount;
            repairAssignFrame.keySet().removeIf(id -> gameState.eco.repairerTask.keySet().stream().noneMatch(s -> s.getId() == id));
            failedRepairTargets.entrySet().removeIf(e -> frame >= e.getValue());

            boolean cheesed = isEarlyRushRepairWindow(frame);
            boolean fastExpanding = gameState.getStrat().name.contains("GreedyFE")
                    && Util.countBuildingAll(UnitType.Terran_Command_Center) == 2
                    && gameState.CCs.size() < 2 && gameState.firstExpand;

            List<SCV> toRemove = new ArrayList<>();
            for (Entry<SCV, Mechanical> u : gameState.eco.repairerTask.entrySet()) {
                SCV repairer = u.getKey();
                Mechanical target = u.getValue();
                if (repairer == null || !repairer.exists()) {
                    toRemove.add(repairer);
                    continue;
                }
                int assignedAt = repairAssignFrame.computeIfAbsent(repairer.getId(), k -> frame);
                if (target == null || !target.exists()
                        || (target instanceof Building && ((Building) target).isFlying() && !isNearOwnBase(target, MOBILE_REPAIR_RELEASE_RADIUS_PX))) {
                    if (!repairer.isIdle() && !repairer.isGatheringMinerals()) {
                        ecgberht.Util.UtilMicro.stop(repairer);
                    }
                    gameState.workerIdle.add(repairer);
                    toRemove.add(repairer);
                    continue;
                }
                boolean mobileLeftBase = (target instanceof MobileUnit
                        || (target instanceof Building && ((Building) target).isFlying()))
                        && !isNearOwnBase(target, MOBILE_REPAIR_RELEASE_RADIUS_PX);
                boolean mobileDeparting = isDepartingMobileTarget(repairer, target);
                boolean outOfMinerals = shouldReleaseRepairerForLowMinerals(
                        gameState.getPlayer().minerals(), target instanceof Bunker, frame - assignedAt)
                        || shouldReleaseExcessBunkerRepairerAtZeroMinerals(
                        gameState.getPlayer().minerals(), target instanceof Bunker, frame - assignedAt,
                        gameState.eco.workerMining.size());
                boolean keepBunkerPrePos = target instanceof Bunker
                        && ((cheesed && Util.countBuildingAll(UnitType.Terran_Command_Center) < 2) || fastExpanding);
                boolean stuckRepairer = target.maxHitPoints() != target.getHitPoints()
                        && isRepairerStuck(frame - assignedAt, repairer.isRepairing(), repairer.isIdle(), repairer.getDistance(target));
                if (mobileLeftBase || mobileDeparting || outOfMinerals || stuckRepairer) {
                    if (stuckRepairer) {
                        failedRepairTargets.put(target.getId(), frame + FAILED_TARGET_COOLDOWN_FRAMES);
                    } else if (mobileDeparting) {
                        failedRepairTargets.put(target.getId(), frame + 24 * 4);
                    }
                    if (!repairer.isIdle() && !repairer.isGatheringMinerals()) {
                        ecgberht.Util.UtilMicro.stop(repairer);
                    }
                    gameState.workerIdle.add(repairer);
                    toRemove.add(repairer);
                    continue;
                }
                boolean targetDamaged = target.maxHitPoints() != target.getHitPoints();
                if (shouldResetStuckTimer(targetDamaged, repairer.isRepairing())) {
                    repairAssignFrame.put(repairer.getId(), frame);
                }
                if (targetDamaged) {
                    if (repairer.getDistance(target) > 128
                            && ecgberht.Util.UtilMicro.shouldMineralWalkNow(repairer, target.getPosition())) {
                        ecgberht.Util.UtilMicro.moveSCV(repairer, target.getPosition());
                    } else if (shouldIssueRepairCommand(
                            repairer.isRepairing(),
                            target.equals(repairer.getOrderTarget()) && !repairer.isIdle(),
                            (repairer.getOrder() == Order.Follow || repairer.getOrder() == Order.Repair)
                                    && target.equals(repairer.getOrderTarget()) && !repairer.isIdle(),
                            frame - repairer.getLastCommandFrame())) {
                        ecgberht.Util.UnitCommands.repair(repairer, target);
                    }
                } else if (keepBunkerPrePos) {
                    if (repairer.getDistance(target) > 3 * 32)
                        ecgberht.Util.UtilMicro.moveSCV(repairer, target.getPosition());
                } else {
                    if (!repairer.isIdle() && !repairer.isGatheringMinerals()) {
                        ecgberht.Util.UtilMicro.stop(repairer);
                    }
                    gameState.workerIdle.add(repairer);
                    toRemove.add(repairer);
                }
            }
            for (SCV s : toRemove) {
                gameState.eco.repairerTask.remove(s);
                if (s != null) repairAssignFrame.remove(s.getId());
            }

            // 1. Bunkers (highest priority)
            boolean anyBunkerUnderAttack = false;
            for (Bunker w : gameState.tech.DBs.keySet()) {
                if (w == null || !w.exists() || !w.isCompleted()) continue;
                if (w.isUnderAttack()) anyBunkerUnderAttack = true;
                boolean prePos = (cheesed && Util.countBuildingAll(UnitType.Terran_Command_Center) < 2) || fastExpanding;
                int desired = computeDesiredRepairers(
                        true, false, false,
                        w.getHitPoints(), UnitType.Terran_Bunker.maxHitPoints(),
                        w.isUnderAttack(), gameState.mil.defense, prePos);
                if (desired > 0 && countAssignedRepairers(w) < desired && !isTargetOnCooldown(w)
                        && hasConnectedRepairer(w, 1200)) {
                    gameState.chosenUnitRepair = w;
                    return BrainStatus.SUCCESS;
                }
            }
            // Global repair cap protects economy from splash/harass pulling all SCVs off minerals
            int maxRepairers = computeMaxConcurrentRepairers(
                    gameState.eco.workerMining.size() + gameState.workerIdle.size(), anyBunkerUnderAttack);
            if (gameState.eco.repairerTask.size() >= maxRepairers) {
                return BrainStatus.FAILURE;
            }
            // Do not assign new non-Bunker repair tasks when minerals are low
            if (gameState.getPlayer().minerals() < REPAIR_ASSIGN_MIN_MINERALS) {
                return BrainStatus.FAILURE;
            }
            // 2. Missile Turrets (scales up to 4 SCVs vs Muta packs or DTs)
            for (MissileTurret b : gameState.tech.Ts) {
                if (b == null || !b.exists() || !b.isCompleted()) continue;
                int nearbyMutas = countNearbyEnemyType(b.getPosition(), UnitType.Zerg_Mutalisk, 256.0);
                int nearbyDts = countNearbyEnemyType(b.getPosition(), UnitType.Protoss_Dark_Templar, 256.0);
                int desired = computeTurretRepairersForThreats(
                        b.getHitPoints(), UnitType.Terran_Missile_Turret.maxHitPoints(),
                        b.isUnderAttack(), nearbyMutas, nearbyDts);
                if (canAssignBuildingRepair(b, desired, 900)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            // 3. Command Centers (including island CCs)
            for (CommandCenter b : gameState.CCs.values()) {
                if (b == null || !b.exists() || !b.isCompleted() || b.isFlying()) continue;
                int desired = computeDesiredRepairers(
                        false, false, true,
                        b.getHitPoints(), UnitType.Terran_Command_Center.maxHitPoints(),
                        b.isUnderAttack(), gameState.mil.defense, false);
                if (canAssignBuildingRepair(b, desired, 1200)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            for (CommandCenter b : gameState.islandCCs.values()) {
                if (b == null || !b.exists() || !b.isCompleted() || b.isFlying()) continue;
                if (b.getHitPoints() >= b.maxHitPoints() / 2) continue;
                int desired = computeDesiredRepairers(
                        false, false, true,
                        b.getHitPoints(), UnitType.Terran_Command_Center.maxHitPoints(),
                        b.isUnderAttack(), gameState.mil.defense, false);
                if (canAssignBuildingRepair(b, desired, 900)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            // 4. Mechanical Agents (Vultures, Wraiths, Vessels, Dropships, Floating Rax) near our bases
            for (Agent agent : gameState.mil.agents.values()) {
                if (agent == null || agent.myUnit == null || !agent.myUnit.exists()) continue;
                if (!(agent.myUnit instanceof Mechanical)) continue;
                if (agent.myUnit instanceof MobileUnit && ((MobileUnit) agent.myUnit).getTransport() != null) continue;
                Mechanical mech = (Mechanical) agent.myUnit;
                if (mech.getHitPoints() >= mech.maxHitPoints()) continue;
                if (!canAffordTargetRepair(mech)) continue;
                if (agent instanceof ecgberht.Agents.FloatingBarracksAgent
                        && !((ecgberht.Agents.FloatingBarracksAgent) agent).isWaitingForRepair()) {
                    continue;
                }
                // Don't assign an SCV to chase an active departing agent (only repair hovering/idle/retreating agents)
                String st = agent.statusToString();
                boolean agentWantsToLeave = !("Retreat".equalsIgnoreCase(st) || "Idle".equalsIgnoreCase(st));
                if (agentWantsToLeave && agent.myUnit instanceof MobileUnit) {
                    MobileUnit mu = (MobileUnit) agent.myUnit;
                    if (Math.hypot(mu.getVelocityX(), mu.getVelocityY()) > 1.2) continue;
                }
                if (!isNearOwnBase(mech, BASE_REPAIR_RADIUS_PX)) continue;
                if (countAssignedRepairers(mech) == 0 && !isTargetOnCooldown(mech) && hasConnectedRepairer(mech, 900)) {
                    gameState.chosenUnitRepair = mech;
                    return BrainStatus.SUCCESS;
                }
            }
            // 5. Squad Mechanical units (IDLE, DEFENSE, or REGROUP) within 15 tiles (480px) of owned bases/natural choke
            for (Squad s : gameState.sqManager.squads.values()) {
                if (s.status != Squad.Status.IDLE && s.status != Squad.Status.DEFENSE && s.status != Squad.Status.REGROUP) {
                    continue;
                }
                for (UnitInfo u : s.members) {
                    if (u.unit instanceof Mechanical && u.health < u.unitType.maxHitPoints()) {
                        Mechanical mech = (Mechanical) u.unit;
                        if (!canAffordTargetRepair(mech)) continue;
                        if (countAssignedRepairers(mech) > 0 || isTargetOnCooldown(mech)) continue;
                        if (isNonBunkerTargetUnderLethalFire(mech)) continue;
                        if (isNearOwnBase(mech, 480) && hasConnectedRepairer(mech, 900)) {
                            gameState.chosenUnitRepair = mech;
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
            }
            // 5b. Refineries
            for (Unit ref : gameState.eco.refineriesAssigned.keySet()) {
                if (!(ref instanceof Building) || !(ref instanceof Mechanical)) continue;
                Building bld = (Building) ref;
                if (bld.getHitPoints() >= bld.maxHitPoints()) continue;
                if (canAssignBuildingRepair(bld, 1, 600)) {
                    gameState.chosenUnitRepair = (Mechanical) bld;
                    return BrainStatus.SUCCESS;
                }
            }
            // 6. Production, Tech & Supply buildings
            if (!gameState.getStrat().proxy) {
                for (Barracks b : gameState.tech.MBs) {
                    if (b == null || gameState.mil.agents.containsKey(b)) continue;
                    int desired = computeDesiredRepairers(false, false, false,
                            b.getHitPoints(), UnitType.Terran_Barracks.maxHitPoints(), b.isUnderAttack(), false, false);
                    if (canAssignBuildingRepair(b, desired, 900)) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (Factory b : gameState.tech.Fs) {
                if (b == null || b.equals(gameState.proxyBuilding)) continue;
                int desired = computeDesiredRepairers(false, false, false,
                        b.getHitPoints(), UnitType.Terran_Factory.maxHitPoints(), b.isUnderAttack(), false, false);
                if (canAssignBuildingRepair(b, desired, 900)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            for (ResearchingFacility b : gameState.tech.UBs) {
                if (b == null || !(b instanceof Building)) continue;
                Building bld = (Building) b;
                int desired = computeDesiredRepairers(false, false, false,
                        bld.getHitPoints(), bld.getType().maxHitPoints(), bld.isUnderAttack(), false, false);
                if (canAssignBuildingRepair(bld, desired, 900)) {
                    gameState.chosenUnitRepair = (Mechanical) b;
                    return BrainStatus.SUCCESS;
                }
            }
            for (SupplyDepot b : gameState.SBs) {
                if (b == null) continue;
                int desired = computeDesiredRepairers(false, false, false,
                        b.getHitPoints(), UnitType.Terran_Supply_Depot.maxHitPoints(), b.isUnderAttack(), false, false);
                if (canAssignBuildingRepair(b, desired, 900)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            for (ComsatStation b : gameState.tech.CSs) {
                if (b == null) continue;
                int desired = computeDesiredRepairers(false, false, false,
                        b.getHitPoints(), UnitType.Terran_Comsat_Station.maxHitPoints(), b.isUnderAttack(), false, false);
                if (canAssignBuildingRepair(b, desired, 900)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            for (Starport b : gameState.tech.Ps) {
                if (b == null) continue;
                int desired = computeDesiredRepairers(false, false, false,
                        b.getHitPoints(), UnitType.Terran_Starport.maxHitPoints(), b.isUnderAttack(), false, false);
                if (canAssignBuildingRepair(b, desired, 900)) {
                    gameState.chosenUnitRepair = b;
                    return BrainStatus.SUCCESS;
                }
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






