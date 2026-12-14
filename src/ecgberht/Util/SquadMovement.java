package ecgberht.Util;

import ecgberht.Squad;

/**
 * Pure, unit-testable movement, cohesion, pacing, hysteresis, and concave formation
 * calculations for army squads.
 */
public class SquadMovement {

    public static final int REGROUP_MIN_HOLD_FRAMES = 32;
    public static final int ATTACK_MIN_HOLD_FRAMES = 24;
    public static final int DEFENSE_MIN_HOLD_FRAMES = 36;
    public static final int SMALL_SQUAD_MERGE_THRESHOLD = 8;
    public static final int MAX_STRAGGLER_LEAD_PX = 220;

    /**
     * Applies temporal hysteresis to squad status transitions to eliminate 3-12 frame thrashing
     * (REGROUP <-> ATTACK, IDLE <-> ATTACK, DEFENSE <-> IDLE).
     * Entering DEFENSE or REGROUP is immediate; leaving REGROUP/ATTACK/DEFENSE back to IDLE/ATTACK
     * waits for its minimum hold window unless globalDefense requires immediate defense.
     */
    public static Squad.Status resolveStatusWithHysteresis(
            Squad.Status previousStatus,
            Squad.Status desiredStatus,
            int framesSinceLastChange,
            boolean globalDefense) {
        if (desiredStatus == null) return previousStatus != null ? previousStatus : Squad.Status.IDLE;
        if (previousStatus == null || previousStatus == desiredStatus) return desiredStatus;
        if (desiredStatus == Squad.Status.DEFENSE || desiredStatus == Squad.Status.REGROUP) {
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
        if (previousStatus == Squad.Status.DEFENSE && desiredStatus == Squad.Status.IDLE
                && framesSinceLastChange < DEFENSE_MIN_HOLD_FRAMES) {
            return Squad.Status.DEFENSE;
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
        if (hasCloseEnemies) return false;
        double threshold = currentlyWaiting ? (MAX_STRAGGLER_LEAD_PX - 70.0) : MAX_STRAGGLER_LEAD_PX;
        return (unitForwardProjPx - medianForwardProjPx) > threshold;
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
}
