package ecgberht.Util;

import ecgberht.Squad;

/**
 * Pure, unit-testable movement, cohesion, pacing, hysteresis, and concave formation
 * calculations for army squads.
 */
public class SquadMovement {

    public static final int REGROUP_MIN_HOLD_FRAMES = 32;
    public static final int ATTACK_MIN_HOLD_FRAMES = 24;
    public static final int ATTACK_TO_REGROUP_MIN_HOLD_FRAMES = 12;
    public static final int ADVANCE_MIN_HOLD_FRAMES = 12;
    public static final int DEFENSE_MIN_HOLD_FRAMES = 36;
    public static final int FEW_FLYERS = 2;
    public static final int STOP_COMMAND_COOLDOWN_FRAMES = 6;
    public static final int SMALL_SQUAD_MERGE_THRESHOLD = 8;
    public static final int MAX_STRAGGLER_LEAD_PX = 220;

    /**
     * Returns true if a squad should skip the ATTACK -> REGROUP hold window and retreat immediately
     * (medic-only squad or overwhelming numerical disadvantage).
     */
    public static boolean leavesFlyersToOthers(int flyers, int airShooters, int members) {
        return airShooters == 0 || flyers <= FEW_FLYERS && airShooters * 2 < members;
    }

    public static boolean isCaught(double enemyDist, double enemySpeed, double ownSpeed, double goalDist) {
        return enemySpeed > ownSpeed && enemyDist * ownSpeed < goalDist * (enemySpeed - ownSpeed);
    }

    public static boolean isUrgentRetreat(boolean medicOnly, boolean simLose, int allyCount, int enemyCount) {
        if (medicOnly) return true;
        return simLose && enemyCount >= Math.max(4, allyCount * 2);
    }

    /**
     * Returns true if enough frames have elapsed since a unit's last BWAPI command before issuing Stop.
     */
    public static boolean shouldIssueStopCommand(int frameCount, int lastCommandFrame) {
        return frameCount - lastCommandFrame >= STOP_COMMAND_COOLDOWN_FRAMES;
    }

    /**
     * Applies temporal hysteresis to squad status transitions to eliminate 3-12 frame thrashing
     * (REGROUP <-> ATTACK, IDLE <-> ATTACK, DEFENSE <-> IDLE).
     * Preserves 4-argument compatibility where REGROUP entry is immediate.
     */
    public static Squad.Status resolveStatusWithHysteresis(
            Squad.Status previousStatus,
            Squad.Status desiredStatus,
            int framesSinceLastChange,
            boolean globalDefense) {
        return resolveStatusWithHysteresis(
                previousStatus, desiredStatus, framesSinceLastChange, globalDefense, true);
    }

    /**
     * Applies temporal hysteresis to squad status transitions. When urgentRetreat is false,
     * ATTACK -> REGROUP waits for ATTACK_TO_REGROUP_MIN_HOLD_FRAMES to damp borderline sim thrashing.
     * Leaving DEFENSE toward ATTACK/ADVANCE/IDLE always respects DEFENSE_MIN_HOLD_FRAMES, even under globalDefense.
     */
    public static Squad.Status resolveStatusWithHysteresis(
            Squad.Status previousStatus,
            Squad.Status desiredStatus,
            int framesSinceLastChange,
            boolean globalDefense,
            boolean urgentRetreat) {
        if (desiredStatus == null) return previousStatus != null ? previousStatus : Squad.Status.IDLE;
        if (previousStatus == null || previousStatus == desiredStatus) return desiredStatus;
        if (previousStatus == Squad.Status.DEFENSE
                && (desiredStatus == Squad.Status.ATTACK
                        || desiredStatus == Squad.Status.ADVANCE
                        || desiredStatus == Squad.Status.IDLE)
                && framesSinceLastChange < DEFENSE_MIN_HOLD_FRAMES) {
            return Squad.Status.DEFENSE;
        }
        if (desiredStatus == Squad.Status.DEFENSE) {
            return desiredStatus;
        }
        if (desiredStatus == Squad.Status.REGROUP) {
            if (previousStatus == Squad.Status.ATTACK
                    && !urgentRetreat
                    && framesSinceLastChange < ATTACK_TO_REGROUP_MIN_HOLD_FRAMES) {
                return Squad.Status.ATTACK;
            }
            return desiredStatus;
        }
        if (globalDefense) {
            return desiredStatus;
        }
        if (previousStatus == Squad.Status.REGROUP && framesSinceLastChange < REGROUP_MIN_HOLD_FRAMES) {
            return Squad.Status.REGROUP;
        }
        if (previousStatus == Squad.Status.ATTACK
                && (desiredStatus == Squad.Status.IDLE || desiredStatus == Squad.Status.ADVANCE)
                && framesSinceLastChange < ATTACK_MIN_HOLD_FRAMES) {
            return Squad.Status.ATTACK;
        }
        if (previousStatus == Squad.Status.ADVANCE && desiredStatus == Squad.Status.IDLE
                && framesSinceLastChange < ADVANCE_MIN_HOLD_FRAMES) {
            return Squad.Status.ADVANCE;
        }
        return desiredStatus;
    }

    /**
     * Returns true if a small newly-trained reinforcement squad should rally to the main army squad
     * rather than pushing into the enemy alone.
     */
    public static boolean shouldMergeSmallSquad(
            int squadPower,
            int mainSquadPower,
            double distToMainSquadPx,
            boolean globalDefense,
            boolean isProxyStrategy) {
        if (globalDefense || isProxyStrategy) return false;
        if (squadPower <= 0 || squadPower >= SMALL_SQUAD_MERGE_THRESHOLD) return false;
        if (mainSquadPower < squadPower + 4) return false;
        return distToMainSquadPx > 240.0;
    }

    /**
     * Returns true if a fast vanguard unit is too far ahead of the squad's median progress
     * while advancing without immediate combat contact, so it should pace with the main group.
     */
    public static boolean shouldWaitForStragglers(
            double unitForwardProjPx,
            double medianForwardProjPx,
            boolean hasCloseEnemies) {
        return shouldWaitForStragglersWithHysteresis(unitForwardProjPx, medianForwardProjPx, hasCloseEnemies, false);
    }

    /**
     * Hysteresis-backed vanguard pacing check (220px enter / 150px exit) so units hovering on
     * the threshold do not ping-pong between squad center and advance waypoint every frame.
     */
    public static boolean shouldWaitForStragglersWithHysteresis(
            double unitForwardProjPx,
            double medianForwardProjPx,
            boolean hasCloseEnemies,
            boolean currentlyWaiting) {
        return shouldWaitForStragglersWithHysteresis(
                unitForwardProjPx, medianForwardProjPx, hasCloseEnemies, currentlyWaiting, MAX_STRAGGLER_LEAD_PX);
    }

    public static boolean shouldWaitForStragglersWithHysteresis(
            double unitForwardProjPx,
            double medianForwardProjPx,
            boolean hasCloseEnemies,
            boolean currentlyWaiting,
            double maxLeadPx) {
        if (hasCloseEnemies) return false;
        double threshold = currentlyWaiting ? (maxLeadPx - 70.0) : maxLeadPx;
        return (unitForwardProjPx - medianForwardProjPx) > threshold;
    }

    /**
     * Scales cohesion radii (regroup-to-center and vanguard pacing) with the number of ground units.
     * A 40+ unit bio ball naturally spans far more than 280px, so fixed radii kept yanking the outer
     * ring back to the center every frame, making big armies crawl and pile up inside chokes.
     */
    public static double scaleCohesionRadiusForSquadSize(double basePx, int groundUnits) {
        int extra = Math.max(0, groundUnits - 6);
        return Math.min(basePx * 2.2, basePx + 22.0 * Math.sqrt(extra));
    }

    /**
     * Units that already passed a choke (different BWEM area than the squad center) and are ahead
     * of the median must never be pulled back through it: that two-way traffic is what jams chokes.
     * They hold on the far side instead while the rest of the squad flows through.
     */
    public static boolean isAheadAcrossChoke(
            boolean differentAreaThanCenter,
            double unitForwardProjPx,
            double medianForwardProjPx,
            boolean hasCloseEnemies) {
        if (hasCloseEnemies || !differentAreaThanCenter) return false;
        return unitForwardProjPx >= medianForwardProjPx;
    }

    /**
     * Hysteresis-backed regroup-to-center check during ADVANCE (prevents 1-frame AttackMove
     * ping-pong when a unit hovers right on the 240-300px distance boundary).
     */
    public static boolean shouldRegroupUnitToCenter(
            double distToCenterPx,
            boolean currentlyRegrouping,
            double enterThresholdPx,
            double exitThresholdPx) {
        return currentlyRegrouping ? distToCenterPx > exitThresholdPx : distToCenterPx >= enterThresholdPx;
    }

    /**
     * Computes a spread concave arc position around the approach vector from squad center toward target.
     * Distributes units laterally in a crescent instead of clumping on a single point.
     */
    public static int[] computeConcaveSlot(
            int targetX, int targetY,
            int centerX, int centerY,
            int slotIndex, int totalSlots,
            int arcRadiusPx, int roleDepthOffsetPx) {
        double dx = centerX - targetX;
        double dy = centerY - targetY;
        double dist = Math.sqrt(dx * dx + dy * dy);
        double baseAngle = dist > 1.0 ? Math.atan2(dy, dx) : 0.0;

        int safeTotal = Math.max(1, totalSlots);
        double fraction = safeTotal == 1 ? 0.0 : ((double) slotIndex / (safeTotal - 1)) - 0.5;
        // Fan across up to ~90 degrees (PI/2) around the approach axis
        double spreadAngle = Math.min(Math.PI * 0.55, safeTotal * 0.14);
        double angle = baseAngle + fraction * spreadAngle;

        double radius = Math.max(64.0, arcRadiusPx + roleDepthOffsetPx);
        int px = (int) Math.round(targetX + Math.cos(angle) * radius);
        int py = (int) Math.round(targetY + Math.sin(angle) * radius);
        return new int[]{px, py};
    }

    public static final double CHOKE_ARRIVAL_RADIUS_PX = 112.0;
    public static final double DIRECT_MOVE_MAX_DIST_PX = 384.0;

    /**
     * Returns true only once a unit/squad has actually reached a choke (within 112px)
     * so we do not prematurely skip chokes and cut corners into neutral blocking buildings.
     */
    public static boolean shouldAdvancePastChoke(double distToChokePx, boolean hasNextChoke) {
        if (!hasNextChoke) {
            return distToChokePx <= CHOKE_ARRIVAL_RADIUS_PX;
        }
        return distToChokePx <= CHOKE_ARRIVAL_RADIUS_PX;
    }

    /**
     * Advances past a choke waypoint if the unit is within arrival radius OR is already
     * meaningfully closer to the next waypoint than the choke center is (prevents yanking
     * units backward around wide chokes).
     */
    public static boolean hasPassedChoke(
            double distFromToChokePx,
            double distFromToNextPx,
            double distChokeToNextPx) {
        if (distFromToChokePx <= CHOKE_ARRIVAL_RADIUS_PX) return true;
        return distChokeToNextPx > 0.0 && distFromToNextPx + 32.0 < distChokeToNextPx;
    }

    /**
     * Direct ground movement is safe only within the same BWEM area, with no neutral static
     * blocker along the segment, and within short-to-medium range.
     */
    public static boolean shouldUseDirectGroundMove(
            boolean sameArea,
            boolean lineCrossesStaticBlocker,
            double straightDistPx) {
        if (lineCrossesStaticBlocker) return false;
        return sameArea && straightDistPx <= DIRECT_MOVE_MAX_DIST_PX;
    }

    /**
     * Identifies a neutral static building or neutral egg that can be destroyed by explicit attack.
     * Excludes invincible map doodads, minerals, and vespene geysers.
     */
    public static boolean isDestructibleNeutralBlocker(
            boolean exists,
            boolean isNeutral,
            boolean isInvincible,
            int hitPoints,
            boolean isBuildingOrEgg,
            boolean isMineralOrGeyser) {
        return exists && isNeutral && !isInvincible && hitPoints > 0 && isBuildingOrEgg && !isMineralOrGeyser;
    }

    /**
     * Decides whether a ground combat unit should explicitly attack a destructible neutral blocker
     * (AttackMove ignores neutrals). Only triggers when NO unblocked ground path exists to the goal
     * (never shoots optional or stacked neutral blockers when a pathfinding detour exists).
     */
    public static boolean shouldAttackNeutralBlocker(
            boolean destructible,
            boolean noUnblockedPathToGoal,
            boolean isStackedNeutral,
            double distToBlockerPx,
            double weaponRangePx,
            boolean hasCombatEnemyInRange) {
        if (!destructible || isStackedNeutral || hasCombatEnemyInRange || !noUnblockedPathToGoal) return false;
        return distToBlockerPx <= Math.max(weaponRangePx + 320.0, 512.0);
    }
}
