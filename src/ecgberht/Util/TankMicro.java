package ecgberht.Util;

import ecgberht.Squad;
import ecgberht.UnitInfo;
import bwapi.Order;
import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitSizeType;
import bwapi.UnitType;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic, hysteresis-based Siege Tank micro controller.
 * Eliminates siege/unsiege yo-yo oscillation, avoids friendly splash damage,
 * respects choke clearance, and provides covering fire when regrouping.
 */
public class TankMicro {

    public static final int SIEGE_MAX_RANGE = 384;         // 12 tiles
    public static final int SIEGE_MIN_RANGE = 64;          // 2 tiles
    public static final int TANK_MAX_RANGE = 224;          // 7 tiles
    public static final int SIEGE_TRIGGER_RANGE = 368;     // maxRange - 16 for mobile units
    public static final int SIEGE_STATIC_TRIGGER = 376;    // maxRange - 8 for static defense / sieged tanks
    public static final int SIEGE_KEEP_RANGE = 448;        // maxRange + 64 hysteresis keep-sieged range
    public static final int SPLASH_RADIUS = 44;            // 40px splash + margin
    public static final int CHOKE_CLEARANCE = 96;          // keep chokes passable when sieging in IDLE
    public static final int IDLE_SIEGE_MAX_DIST = 240;     // siege when within 240px of defend pos
    public static final int IDLE_STOP_HOLD_DIST = 180;     // hysteresis inner band before re-moving in IDLE
    public static final int IDLE_UNSIEGE_MIN_DIST = 360;   // only unsiege in IDLE if > 360px away (hysteresis)
    public static final int SILENT_SIEGE_UNSIEGE_FRAMES = 24 * 6; // unsiege after 6s with no valid target to fire at
    public static final int LEAPFROG_PUSH_ZONE_PX = 680;   // begin staggered leapfrog within 680px of threats
    public static final int LEAPFROG_STEP_AHEAD_PX = 160;  // vanguard sieges once >= 160px ahead of rear siege line
    public static final int ESCORT_MAX_LEAD_PX = 200;      // escorts hold near tank line instead of overextending
    public static final int PREDICT_SIEGE_FRAMES = 24;     // ~1.0s lookahead before committing to siege
    public static final int PREDICTED_MIN_SAFE_SIEGE_DIST = 128; // 4 tiles predicted clearance before sieging
    public static final int FLAT_GROUND_ENGAGE_RADIUS = 320;     // 10 tiles local force-ratio radius
    public static final int TANK_HALF_EXTENT_PX = 16;      // half-width of a Siege Tank for footprint checks
    public static final int LURKER_MEMORY_RANGE = 14 * 32; // 14 tiles memory keep-sieged range for Lurkers

    /** Distances to the closest sieged Tank of the enemy while both sides hold a line. */
    public static final int LINE_MIN_DIST = SIEGE_MAX_RANGE + 32;
    public static final int LINE_CLOSE_DIST = LINE_MIN_DIST + 64;
    public static final int LINE_MAX_DIST = LINE_CLOSE_DIST + 80;
    public static final int LINE_UNSIEGE_DIST = LINE_MAX_DIST + 144;
    public static final int MIN_SIEGE_HOLD_FRAMES = 120;       // ~5.0s minimum hold after sieging (prevents yo-yo)
    public static final int LEAPFROG_MAX_VANGUARD_HOLD_FRAMES = 24 * 8; // ~8s cap to prevent leapfrog deadlock
    public static final int TARGET_LOST_GRACE_FRAMES = 48;     // ~2.0s grace against fog flicker
    public static final int MIN_UNSIEGE_REENGAGE_FRAMES = 36;  // ~1.5s before re-sieging after unsieging
    public static final int LURKER_MEMORY_FRAMES = 24 * 15;    // 15s memory before unsieging near burrowed Lurkers
    public static final int PENDING_TRANSITION_GRACE_FRAMES = 12; // latency window for recently-issued siege/unsiege
    public static final double WITHDRAW_GUARD_MIN_HP_RATIO = 0.30;

    private static final Map<Integer, TankState> tankStates = new HashMap<>();

    public static class TankState {
        public int lastSiegeFrame = -1000;
        public int lastUnsiegeFrame = -1000;
        public int lastThreatSeenFrame = -1000;
        public int noValidTargetSinceFrame = -1;
    }

    public enum TankAction {
        WAIT,
        SIEGE,
        UNSIEGE,
        FIRE_SIEGED,
        TANK_MODE_COMBAT,
        MOVE_TO_POSITION,
        STOP
    }

    /**
     * Pure snapshot of a single Siege Tank's tactical situation for deterministic, unit-testable decisions.
     */
    public static class TankDecisionContext {
        public Squad.Status squadStatus = Squad.Status.IDLE;
        public int frameCount = 0;
        public boolean isSieged = false;
        public boolean isTransitioning = false;
        public boolean isAttackingFrame = false;
        public boolean siegeResearched = true;
        public boolean defenseMatrixed = false;
        public boolean farFromFight = false;
        public boolean globalDefense = false;

        // Combat targets & threats
        public boolean hasSiegeWorthyThreatInTriggerRange = false;
        public boolean hasHighPriorityStaticOrSiegedTarget = false;
        public boolean hasThreatInKeepRange = false;
        public boolean hasAnyValidSiegeTarget = false;
        public boolean hasCombatSiegeTarget = false;
        public boolean hasReadySiegeShot = false;
        public boolean hasEnemyCloseWhenUnsieged = false;
        public boolean hasDangerousMeleeInsideMinRange = false;
        public int meleeInsideMinRangeCount = 0;
        public int nearbyAlliedEscorts = 0;
        public boolean hasRememberedThreatAhead = false;
        public boolean hasRememberedLurkerNearby = false;
        public boolean outnumberedOnFlatGround = false;

        // Positioning (IDLE / ADVANCE / DEFENSE)
        public int distToMoveTarget = 0;
        public boolean blockingChoke = false;
        public boolean blockingBuildOrAddon = false;
        public boolean canStopHere = true;
        public boolean hasMoveTarget = false;
        /** Distance to the closest sieged Tank that closes us in, or -1 when this Tank holds no line. */
        public int lineDist = -1;

        // Leapfrog / coordinated army push & retreat state
        public boolean inPushZone = false;
        public boolean isVanguardTank = false;
        public int totalSquadTanks = 1;
        public int siegedSquadTanks = 0;
        public int transitioningSquadTanks = 0;
        public boolean isRetreatRearguard = false;
        public boolean farAheadOfSiegeLine = false;
        public boolean hasHighGroundDefenseAhead = false;

        // Per-tank history
        public int lastSiegeFrame = -1000;
        public int lastUnsiegeFrame = -1000;
        public int lastThreatSeenFrame = -1000;
        public int noValidTargetSinceFrame = -1;
        public boolean currentlyStoppedInIdle = false;
    }

    public static void resetStaticState() {
        tankStates.clear();
    }

    public static TankState getOrCreateState(int tankId) {
        return tankStates.computeIfAbsent(tankId, id -> new TankState());
    }

    public static void recordSiege(int tankId, int frame) {
        getOrCreateState(tankId).lastSiegeFrame = frame;
    }

    public static void recordUnsiege(int tankId, int frame) {
        getOrCreateState(tankId).lastUnsiegeFrame = frame;
    }

    public static void recordThreatSeen(int tankId, int frame) {
        getOrCreateState(tankId).lastThreatSeenFrame = frame;
    }

    /**
     * Pure snapshot of a tank candidate for covering a squad retreat as rearguard.
     */
    public static class WithdrawGuardCandidate {
        public final int tankId;
        public final boolean isSieged;
        public final boolean hasCombatTarget;
        public final boolean unpeeledMeleeSwarm;
        public final int distToThreat;
        public final double hpRatio;

        public WithdrawGuardCandidate(
                int tankId,
                boolean isSieged,
                boolean hasCombatTarget,
                boolean unpeeledMeleeSwarm,
                int distToThreat,
                double hpRatio) {
            this.tankId = tankId;
            this.isSieged = isSieged;
            this.hasCombatTarget = hasCombatTarget;
            this.unpeeledMeleeSwarm = unpeeledMeleeSwarm;
            this.distToThreat = distToThreat;
            this.hpRatio = hpRatio;
        }
    }

    /**
     * Limits simultaneous mode transitions so > 50% of a tank group never folds at once.
     */
    public static boolean canStartModeTransition(int totalSquadTanks, int transitioningSquadTanks) {
        if (totalSquadTanks <= 1) return true;
        int maxSimultaneous = Math.max(1, totalSquadTanks / 2);
        return transitioningSquadTanks < maxSimultaneous;
    }

    /**
     * Combat weight for local ground force-ratio estimation when deciding whether to siege on flat ground.
     */
    public static int getGroundCombatWeight(UnitType type) {
        if (type == null || type == UnitType.None || type == UnitType.Unknown) return 0;
        if (type == UnitType.Terran_Siege_Tank_Siege_Mode
                || type == UnitType.Terran_Siege_Tank_Tank_Mode
                || type == UnitType.Terran_Bunker
                || type == UnitType.Protoss_Archon
                || type == UnitType.Protoss_Reaver
                || type == UnitType.Zerg_Ultralisk) {
            return 3;
        }
        if (type == UnitType.Protoss_Dragoon
                || type == UnitType.Protoss_Zealot
                || type == UnitType.Protoss_Dark_Templar
                || type == UnitType.Terran_Goliath
                || type == UnitType.Terran_Vulture
                || type == UnitType.Zerg_Hydralisk
                || type == UnitType.Zerg_Lurker) {
            return 2;
        }
        if (!type.isBuilding() && type.canAttack() && !type.isWorker()) {
            return 1;
        }
        return 0;
    }

    /**
     * Returns true when an unsieged tank faces a stronger mobile enemy ground force on flat ground
     * (no high-ground advantage and not shelling static defense/sieged tanks), so fighting/kiting in
     * Tank Mode is safer than locking into a 65-frame siege transition.
     */
    public static boolean isOutnumberedOnFlatGround(
            int nearbyAlliedGroundWeight,
            int nearbyEnemyMobileGroundWeight,
            boolean hasHighGroundAdvantage,
            boolean hasHighPriorityStaticOrSiegedTarget) {
        if (hasHighGroundAdvantage || hasHighPriorityStaticOrSiegedTarget) return false;
        return nearbyEnemyMobileGroundWeight > 0 && nearbyEnemyMobileGroundWeight > nearbyAlliedGroundWeight;
    }

    /**
     * Computes edge-consistent predicted distance between a stationary tank and a moving enemy
     * {@code framesAhead} frames from now, preserving exact BWAPI edge distance when velocity is zero.
     */
    public static double computePredictedDistance(
            int tankX,
            int tankY,
            int enemyX,
            int enemyY,
            double enemyVelX,
            double enemyVelY,
            int currentEdgeDistPx,
            int framesAhead) {
        if (framesAhead <= 0 || (enemyVelX == 0.0 && enemyVelY == 0.0)) {
            return currentEdgeDistPx;
        }
        double curCenterDist = Math.hypot(enemyX - tankX, enemyY - tankY);
        double futureX = enemyX + enemyVelX * framesAhead;
        double futureY = enemyY + enemyVelY * framesAhead;
        double futureCenterDist = Math.hypot(futureX - tankX, futureY - tankY);
        return Math.max(0.0, currentEdgeDistPx + (futureCenterDist - curCenterDist));
    }

    /**
     * Returns true if an enemy is already too close or (for melee threats) predicted to close
     * inside safe siege clearance within {@link #PREDICT_SIEGE_FRAMES} frames.
     * Ranged enemies stop at their firing range rather than diving inside min-range, so only
     * current close proximity blocks sieging against non-melee threats.
     */
    public static boolean isPredictedTooCloseToSiege(
            int currentDistPx,
            double predictedDistPx,
            boolean isMeleeThreat,
            boolean isStaticDef) {
        if (isStaticDef) return false;
        if (isMeleeThreat) {
            return currentDistPx < SIEGE_MIN_RANGE + 80 || predictedDistPx < PREDICTED_MIN_SAFE_SIEGE_DIST;
        }
        return currentDistPx < SIEGE_MIN_RANGE + 32;
    }

    /**
     * In IDLE, only pull back from a choke when the tank has already reached its defensive zone
     * around that choke; tanks in transit through a rear choke toward a further defend position
     * must continue through the choke rather than ping-ponging back to the main base.
     */
    public static boolean shouldPullBackFromChokeInIdle(boolean blockingChoke, int distToMoveTarget) {
        return blockingChoke && distToMoveTarget <= IDLE_SIEGE_MAX_DIST;
    }

    /**
     * Returns true if a tank centered at (tankX, tankY) overlaps the given tile footprint.
     */
    public static boolean overlapsBuildingFootprint(
            int tankX,
            int tankY,
            int buildTileX,
            int buildTileY,
            int tileWidth,
            int tileHeight) {
        if (tileWidth <= 0 || tileHeight <= 0) return false;
        int left = buildTileX * 32;
        int top = buildTileY * 32;
        int right = (buildTileX + tileWidth) * 32;
        int bottom = (buildTileY + tileHeight) * 32;
        return tankX + TANK_HALF_EXTENT_PX > left
                && tankX - TANK_HALF_EXTENT_PX < right
                && tankY + TANK_HALF_EXTENT_PX > top
                && tankY - TANK_HALF_EXTENT_PX < bottom;
    }

    /**
     * Returns true if a tank centered at (tankX, tankY) overlaps the 2x2 addon footprint
     * attached to a Terran building of size (parentTileWidth x parentTileHeight) at (parentTileX, parentTileY).
     */
    public static boolean overlapsAddonFootprint(
            int tankX,
            int tankY,
            int parentTileX,
            int parentTileY,
            int parentTileWidth,
            int parentTileHeight) {
        return overlapsBuildingFootprint(
                tankX,
                tankY,
                parentTileX + parentTileWidth,
                parentTileY + parentTileHeight - 2,
                2,
                2);
    }

    /**
     * Returns true if a tank centered at (tankX, tankY) overlaps a building landing footprint
     * centered at (landingCenterX, landingCenterY).
     */
    public static boolean overlapsCenteredFootprint(
            int tankX,
            int tankY,
            int landingCenterX,
            int landingCenterY,
            int tileWidth,
            int tileHeight) {
        if (tileWidth <= 0 || tileHeight <= 0) return false;
        int halfW = tileWidth * 16;
        int halfH = tileHeight * 16;
        return tankX + TANK_HALF_EXTENT_PX > landingCenterX - halfW
                && tankX - TANK_HALF_EXTENT_PX < landingCenterX + halfW
                && tankY + TANK_HALF_EXTENT_PX > landingCenterY - halfH
                && tankY - TANK_HALF_EXTENT_PX < landingCenterY + halfH;
    }

    /**
     * Selects 1 front-most sieged tank to hold covering fire while the rest of the squad withdraws.
     * Returns -1 if no tank should act as rearguard.
     */
    public static int selectWithdrawGuardTankId(
            List<WithdrawGuardCandidate> candidates,
            boolean hasAlliesNeedingCover) {
        if (!hasAlliesNeedingCover || candidates == null || candidates.size() < 2) {
            return -1;
        }
        WithdrawGuardCandidate best = null;
        for (WithdrawGuardCandidate c : candidates) {
            if (c == null || !c.isSieged || !c.hasCombatTarget || c.unpeeledMeleeSwarm) continue;
            if (c.hpRatio < WITHDRAW_GUARD_MIN_HP_RATIO) continue;
            if (best == null
                    || c.distToThreat < best.distToThreat
                    || (c.distToThreat == best.distToThreat && c.hpRatio > best.hpRatio)
                    || (c.distToThreat == best.distToThreat && c.hpRatio == best.hpRatio && c.tankId < best.tankId)) {
                best = c;
            }
        }
        return best != null ? best.tankId : -1;
    }

    /**
     * Returns true when a burrowed or recently-fogged/undetected Lurker is remembered within
     * {@link #LURKER_MEMORY_RANGE} for up to {@link #LURKER_MEMORY_FRAMES} (15s), preventing premature unsiege.
     */
    public static boolean isRememberedLurkerThreat(
            UnitType type,
            boolean burrowed,
            boolean visible,
            boolean detected,
            boolean lastPositionValid,
            int framesSinceLastSeen,
            double distancePx) {
        if (type != UnitType.Zerg_Lurker || !lastPositionValid) return false;
        if (distancePx > LURKER_MEMORY_RANGE) return false;
        if (framesSinceLastSeen < 0 || framesSinceLastSeen > LURKER_MEMORY_FRAMES) return false;
        return burrowed || !visible || !detected;
    }

    /**
     * Pure tactical decision function for a Siege Tank.
     */
    public static TankAction decideAction(TankDecisionContext ctx) {
        if (ctx.isAttackingFrame || ctx.isTransitioning) {
            return TankAction.WAIT;
        }

        boolean holdLockActive = (ctx.frameCount - ctx.lastSiegeFrame) < MIN_SIEGE_HOLD_FRAMES;
        boolean unsiegeCooldownActive = (ctx.frameCount - ctx.lastUnsiegeFrame) < MIN_UNSIEGE_REENGAGE_FRAMES;
        boolean recentlySawThreat = (ctx.frameCount - ctx.lastThreatSeenFrame) < TARGET_LOST_GRACE_FRAMES;
        boolean canTransition = canStartModeTransition(ctx.totalSquadTanks, ctx.transitioningSquadTanks);
        // Emergency unsiege: melee units swarming inside minRange with no escort or nothing else to shoot
        boolean unpeeledMeleeSwarm = ctx.hasDangerousMeleeInsideMinRange
                && (ctx.nearbyAlliedEscorts == 0 || ctx.meleeInsideMinRangeCount >= 3 || !ctx.hasCombatSiegeTarget);

        if (ctx.lineDist >= 0) return holdLine(ctx, unpeeledMeleeSwarm, !holdLockActive && canTransition, unsiegeCooldownActive);

        switch (ctx.squadStatus) {
            case ATTACK:
            case DEFENSE:
                if (ctx.isSieged) {
                    if (unpeeledMeleeSwarm) {
                        return TankAction.UNSIEGE;
                    }
                    // If we have any valid target in siege range (combat, static defense, or fallback building/worker), fire!
                    if (ctx.hasAnyValidSiegeTarget) {
                        return TankAction.FIRE_SIEGED;
                    }
                    // No target in siege range right now: stay sieged if threat hovers in keep range,
                    // a burrowed/undetected Lurker is remembered nearby (15s), within grace/hold lock,
                    // or > 50% of tanks are already transitioning.
                    boolean silentTooLong = ctx.noValidTargetSinceFrame >= 0
                            && (ctx.frameCount - ctx.noValidTargetSinceFrame) >= SILENT_SIEGE_UNSIEGE_FRAMES
                            && !ctx.hasHighPriorityStaticOrSiegedTarget
                            && !ctx.hasRememberedLurkerNearby;
                    if (!silentTooLong && (ctx.hasThreatInKeepRange || ctx.hasRememberedLurkerNearby || recentlySawThreat
                            || holdLockActive || !canTransition)) {
                        return TankAction.WAIT;
                    }
                    if (silentTooLong && !canTransition) {
                        return TankAction.WAIT;
                    }
                    return TankAction.UNSIEGE;
                } else {
                    // Unsieged in active combat: siege immediately whenever a siege-worthy threat is in
                    // trigger range at safe distance (never throttle combat SIEGE or drive unsieged tanks
                    // forward into melee while other tanks transition).
                    if (ctx.siegeResearched
                            && ctx.hasSiegeWorthyThreatInTriggerRange
                            && !ctx.hasEnemyCloseWhenUnsieged
                            && !ctx.hasDangerousMeleeInsideMinRange
                            && (!unsiegeCooldownActive || ctx.hasHighPriorityStaticOrSiegedTarget)) {
                        return TankAction.SIEGE;
                    }
                    return TankAction.TANK_MODE_COMBAT;
                }

            case CONTAIN:
                if (ctx.isSieged) {
                    boolean leftBehind = ctx.distToMoveTarget > IDLE_UNSIEGE_MIN_DIST && !holdLockActive && canTransition;
                    if (unpeeledMeleeSwarm || leftBehind) return TankAction.UNSIEGE;
                    return ctx.hasAnyValidSiegeTarget ? TankAction.FIRE_SIEGED : TankAction.WAIT;
                }
                if (ctx.distToMoveTarget > (ctx.currentlyStoppedInIdle ? IDLE_SIEGE_MAX_DIST : IDLE_STOP_HOLD_DIST)) {
                    return TankAction.MOVE_TO_POSITION;
                }
                if (ctx.hasEnemyCloseWhenUnsieged || ctx.hasDangerousMeleeInsideMinRange) {
                    return TankAction.TANK_MODE_COMBAT;
                }
                if (ctx.siegeResearched && !unsiegeCooldownActive
                        && (canTransition || ctx.hasSiegeWorthyThreatInTriggerRange)) {
                    return TankAction.SIEGE;
                }
                return TankAction.STOP;

            case REGROUP:
                if (ctx.isSieged) {
                    // Designated retreat rearguard holds fire to cover withdrawing allies unless swarmed in minRange
                    if (ctx.isRetreatRearguard && !unpeeledMeleeSwarm && ctx.hasAnyValidSiegeTarget) {
                        return TankAction.FIRE_SIEGED;
                    }
                    // If safe (enemies cannot hit us) or Defense Matrixed, give covering fire while sieged!
                    if (ctx.defenseMatrixed || ctx.farFromFight) {
                        if (ctx.hasAnyValidSiegeTarget) {
                            return TankAction.FIRE_SIEGED;
                        }
                        // No targets left while regrouping & safe -> unsiege after short grace to rejoin army
                        if (!recentlySawThreat && !holdLockActive && !ctx.hasRememberedLurkerNearby && canTransition) {
                            return TankAction.UNSIEGE;
                        }
                        return TankAction.WAIT;
                    }
                    // Never thrash Siege->Unsiege within holdLockActive or abort an imminent 70-dmg volley
                    // unless swarmed inside minimum range without escorts!
                    if (!unpeeledMeleeSwarm && ctx.hasAnyValidSiegeTarget
                            && (holdLockActive || (ctx.hasCombatSiegeTarget && ctx.hasReadySiegeShot))) {
                        return TankAction.FIRE_SIEGED;
                    }
                    if (!unpeeledMeleeSwarm && !canTransition) {
                        return ctx.hasAnyValidSiegeTarget ? TankAction.FIRE_SIEGED : TankAction.WAIT;
                    }
                    // Under active threat during REGROUP -> unsiege and retreat
                    return TankAction.UNSIEGE;
                } else {
                    if (ctx.defenseMatrixed || ctx.farFromFight) {
                        // Safe outside enemy range while regrouping (e.g. ASS marks unsieged tanks as losing vs Cannons/Sunkens/Bunkers):
                        // siege up and shell static defense / sieged tanks from out of range!
                        if (ctx.siegeResearched
                                && canTransition
                                && !ctx.blockingBuildOrAddon
                                && ctx.hasHighPriorityStaticOrSiegedTarget
                                && !ctx.hasEnemyCloseWhenUnsieged
                                && !ctx.hasDangerousMeleeInsideMinRange) {
                            return TankAction.SIEGE;
                        }
                        return TankAction.MOVE_TO_POSITION;
                    }
                    return TankAction.MOVE_TO_POSITION;
                }

            case ADVANCE:
                int minCoveringTanks = ctx.totalSquadTanks >= 2 ? Math.max(1, ctx.totalSquadTanks / 2) : 0;
                if (ctx.isSieged) {
                    // Even during ADVANCE, if an enemy happens to be in siege range, shoot it!
                    if (ctx.hasAnyValidSiegeTarget) {
                        return TankAction.FIRE_SIEGED;
                    }
                    // Do not instantly unsiege on 1-frame fog flicker, remembered static/lurker threats, or transition cap
                    if (recentlySawThreat || ctx.hasRememberedThreatAhead || ctx.hasRememberedLurkerNearby
                            || holdLockActive || !canTransition) {
                        return TankAction.WAIT;
                    }
                    // Staggered leapfrog: in a contested push zone with >= 2 tanks, vanguard stays sieged
                    // to cover until enough tanks are sieged for the rearguard to bound forward (bounded to avoid deadlock)
                    if (ctx.inPushZone && ctx.totalSquadTanks >= 2
                            && (ctx.frameCount - ctx.lastSiegeFrame) < LEAPFROG_MAX_VANGUARD_HOLD_FRAMES) {
                        if (ctx.isVanguardTank) {
                            return TankAction.WAIT;
                        }
                        if (ctx.siegedSquadTanks <= minCoveringTanks) {
                            return TankAction.WAIT;
                        }
                    }
                    return TankAction.UNSIEGE;
                }
                // Siege immediately when spotting static defense, sieged tanks, high-ground defenses,
                // or a siege-worthy combat army while advancing so tanks never walk unsieged into range!
                if (ctx.siegeResearched
                        && (ctx.hasHighPriorityStaticOrSiegedTarget
                        || ((ctx.hasHighGroundDefenseAhead || ctx.hasSiegeWorthyThreatInTriggerRange) && !unsiegeCooldownActive))
                        && !ctx.hasEnemyCloseWhenUnsieged
                        && !ctx.hasDangerousMeleeInsideMinRange) {
                    return TankAction.SIEGE;
                }
                // Staggered leapfrog siege-up:
                // 1) If nobody is covering yet in the push zone, rear tanks anchor first.
                // 2) Once vanguard bounds >= LEAPFROG_STEP_AHEAD_PX ahead of the sieged line, vanguard sieges up.
                if (ctx.siegeResearched
                        && canTransition
                        && !ctx.blockingBuildOrAddon
                        && ctx.inPushZone
                        && ctx.totalSquadTanks >= 2
                        && !unsiegeCooldownActive
                        && !ctx.blockingChoke
                        && !ctx.hasEnemyCloseWhenUnsieged
                        && !ctx.hasDangerousMeleeInsideMinRange) {
                    if (ctx.siegedSquadTanks < minCoveringTanks && !ctx.isVanguardTank) {
                        return TankAction.SIEGE;
                    }
                    if (ctx.isVanguardTank && ctx.farAheadOfSiegeLine) {
                        return TankAction.SIEGE;
                    }
                }
                return TankAction.MOVE_TO_POSITION;

            case IDLE:
                if (ctx.isSieged) {
                    // Always clear planned building / addon / landing footprints once hold lock has elapsed
                    if (ctx.blockingBuildOrAddon && !holdLockActive && canTransition) {
                        return TankAction.UNSIEGE;
                    }
                    if (!ctx.hasMoveTarget) {
                        return TankAction.WAIT;
                    }
                    // Unsiege in IDLE only if far from defend position (> 360px hysteresis), not defending, and lock elapsed
                    if (ctx.distToMoveTarget > IDLE_UNSIEGE_MIN_DIST && !ctx.globalDefense && !holdLockActive && canTransition) {
                        return TankAction.UNSIEGE;
                    }
                    return TankAction.WAIT;
                } else {
                    if (ctx.blockingBuildOrAddon) {
                        return TankAction.MOVE_TO_POSITION;
                    }
                    if (!ctx.hasMoveTarget) {
                        return TankAction.WAIT;
                    }
                    int idleMoveThreshold = ctx.currentlyStoppedInIdle ? IDLE_SIEGE_MAX_DIST : IDLE_STOP_HOLD_DIST;
                    if (ctx.distToMoveTarget > idleMoveThreshold) {
                        return TankAction.MOVE_TO_POSITION;
                    }
                    // Within defensive zone: never siege right on top of a choke blocking our army!
                    if (ctx.blockingChoke) {
                        return TankAction.MOVE_TO_POSITION;
                    }
                    if (ctx.canStopHere) {
                        if (ctx.siegeResearched && !unsiegeCooldownActive && canTransition) {
                            return TankAction.SIEGE;
                        }
                        return TankAction.STOP;
                    }
                    return TankAction.MOVE_TO_POSITION;
                }
        }
        return TankAction.WAIT;
    }

    /** Between two lines of sieged Tanks, the first Tank that walks into the range of the other line dies. */
    private static TankAction holdLine(TankDecisionContext ctx, boolean unpeeledMeleeSwarm, boolean mayUnsiege, boolean unsiegeCooldownActive) {
        if (ctx.isSieged) {
            if (unpeeledMeleeSwarm) return TankAction.UNSIEGE;
            if (ctx.hasAnyValidSiegeTarget) return TankAction.FIRE_SIEGED;
            return ctx.lineDist > LINE_UNSIEGE_DIST && mayUnsiege ? TankAction.UNSIEGE : TankAction.WAIT;
        }
        if (ctx.lineDist <= LINE_MIN_DIST) return TankAction.MOVE_TO_POSITION;
        if (ctx.hasEnemyCloseWhenUnsieged || ctx.hasDangerousMeleeInsideMinRange) return TankAction.TANK_MODE_COMBAT;
        boolean inTheWay = (ctx.blockingChoke || ctx.blockingBuildOrAddon) && ctx.lineDist > LINE_CLOSE_DIST;
        if (ctx.lineDist > LINE_MAX_DIST || inTheWay) return TankAction.MOVE_TO_POSITION;
        return ctx.siegeResearched && !unsiegeCooldownActive ? TankAction.SIEGE : TankAction.STOP;
    }

    /**
     * Estimates effective Arclite Shockcannon direct damage (70 base, explosive damage type:
     * 100% vs Large, 75% vs Medium, 50% vs Small) for overkill reservation across sieged tanks.
     */
    public static int estimateSiegeShellDamage(UnitType targetType) {
        if (targetType == null) return 70;
        UnitSizeType size = targetType.size();
        if (size == UnitSizeType.Small) return 35;
        if (size == UnitSizeType.Medium) return 52;
        return 70;
    }

    /**
     * Pure splash-aware scoring function with overkill penalty so multiple sieged tanks split fire
     * across distinct clusters instead of firing 4 shells into a single already-doomed unit.
     */
    public static int scoreSiegeTarget(
            int basePriority,
            int distance,
            boolean isCombatOrDefense,
            int nearbyEnemyGroundCount,
            int nearbyFriendlyGroundCount,
            int nearbyLowHpFriendlyCount,
            boolean isStaticDefense) {
        return scoreSiegeTarget(basePriority, distance, isCombatOrDefense, nearbyEnemyGroundCount,
                nearbyFriendlyGroundCount, nearbyLowHpFriendlyCount, isStaticDefense, 100, 0);
    }

    public static int scoreSiegeTarget(
            int basePriority,
            int distance,
            boolean isCombatOrDefense,
            int nearbyEnemyGroundCount,
            int nearbyFriendlyGroundCount,
            int nearbyLowHpFriendlyCount,
            boolean isStaticDefense,
            int targetEffectiveHp,
            int reservedIncomingDamage) {
        int score = basePriority * 100;
        if (isCombatOrDefense) {
            score += 400;
        }
        if (isStaticDefense) {
            score += 180;
        }
        // Reward AoE splash value on clustered enemies
        score += nearbyEnemyGroundCount * 90;
        // Penalize overkill when other sieged tanks already reserved lethal damage on this target
        if (reservedIncomingDamage > 0 && targetEffectiveHp > 0) {
            if (reservedIncomingDamage >= targetEffectiveHp) {
                score -= (nearbyEnemyGroundCount >= 2 ? 320 : 650);
            } else {
                score -= 100;
            }
        }
        // Prefer targets safely away from minRange and closer within siege range
        score -= distance / 8;
        // Heavily penalize splashing our own ground units
        score -= nearbyFriendlyGroundCount * 280;
        score -= nearbyLowHpFriendlyCount * 220;
        return score;
    }

    public static UnitInfo selectBestSiegeTarget(
            UnitInfo tank,
            Collection<UnitInfo> enemies,
            Collection<UnitInfo> allies) {
        return selectBestSiegeTarget(tank, enemies, allies, null);
    }

    /**
     * Selects the best target for a sieged tank, preferring combat/static defense threats,
     * rewarding clustered enemies, avoiding friendly splash and overkill, and falling back to enemy
     * buildings/workers in range if no combat targets exist.
     */
    public static UnitInfo selectBestSiegeTarget(
            UnitInfo tank,
            Collection<UnitInfo> enemies,
            Collection<UnitInfo> allies,
            Map<Integer, Integer> reservedDamageByEnemyId) {
        UnitInfo bestCombat = null;
        int bestCombatScore = Integer.MIN_VALUE;
        UnitInfo bestFallback = null;
        int bestFallbackScore = Integer.MIN_VALUE;

        for (UnitInfo e : enemies) {
            if (e == null || e.flying || !e.visible) continue;
            if (e.isUndetected()) continue;
            int dist = tank.getDistance(e);
            if (dist < SIEGE_MIN_RANGE || dist > SIEGE_MAX_RANGE) continue;

            boolean isStaticDef = Util.isStaticDefense(e);
            boolean isCombatOrDefense = isStaticDef
                    || (!e.unitType.isBuilding() && (e.unitType.canAttack() || e.unitType.isSpellcaster()));

            int nearbyEnemies = 0;
            Position ePos = e.lastPosition != null ? e.lastPosition : e.position;
            if (ePos != null) {
                for (UnitInfo other : enemies) {
                    if (other == null || other == e || other.flying || !other.visible) continue;
                    Position oPos = other.lastPosition != null ? other.lastPosition : other.position;
                    if (oPos != null && ePos.getApproxDistance(oPos) <= SPLASH_RADIUS) {
                        nearbyEnemies++;
                    }
                }
            }

            int nearbyFriendlies = 0;
            int nearbyLowHpFriendlies = 0;
            if (ePos != null && allies != null) {
                for (UnitInfo ally : allies) {
                    if (ally == null || ally.flying || !ally.unit.exists()) continue;
                    Position aPos = ally.position != null ? ally.position : ally.lastPosition;
                    if (aPos != null && ePos.getApproxDistance(aPos) <= SPLASH_RADIUS) {
                        nearbyFriendlies++;
                        if (ally.percentHealth < 0.5) nearbyLowHpFriendlies++;
                    }
                }
            }

            // Do not fire a shell that splashes 2+ friendlies unless it hits 2+ enemies too
            if (nearbyFriendlies >= 2 && nearbyEnemies < 2) {
                continue;
            }
            if (!isStaticDef && nearbyLowHpFriendlies >= 1 && nearbyEnemies == 0) {
                continue;
            }

            int basePrio = getSiegeBasePriority(e.unitType, isStaticDef);
            int effectiveHp = Math.max(1, e.health + e.shields);
            int reservedDmg = (reservedDamageByEnemyId != null && e.unit != null)
                    ? reservedDamageByEnemyId.getOrDefault(e.unit.getID(), 0)
                    : 0;
            int score = scoreSiegeTarget(basePrio, dist, isCombatOrDefense, nearbyEnemies,
                    nearbyFriendlies, nearbyLowHpFriendlies, isStaticDef, effectiveHp, reservedDmg);

            if (isCombatOrDefense) {
                if (score > bestCombatScore) {
                    bestCombatScore = score;
                    bestCombat = e;
                }
            } else {
                if (score > bestFallbackScore) {
                    bestFallbackScore = score;
                    bestFallback = e;
                }
            }
        }
        return bestCombat != null ? bestCombat : bestFallback;
    }

    public static int getSiegeBasePriority(UnitType type, boolean isStaticDefense) {
        if (type == null) return 1;
        if (type == UnitType.Terran_Siege_Tank_Siege_Mode || type == UnitType.Terran_Siege_Tank_Tank_Mode) return 12;
        if (type == UnitType.Protoss_High_Templar || type == UnitType.Protoss_Reaver || type == UnitType.Zerg_Defiler) return 12;
        if (type == UnitType.Zerg_Lurker || type == UnitType.Protoss_Dark_Templar) return 11;
        if (isStaticDefense) return 10;
        if (type == UnitType.Protoss_Dragoon || type == UnitType.Zerg_Hydralisk || type == UnitType.Terran_Goliath
                || type == UnitType.Protoss_Archon || type == UnitType.Zerg_Ultralisk) return 9;
        if (type == UnitType.Protoss_Zealot || type == UnitType.Terran_Marine || type == UnitType.Terran_Firebat
                || type == UnitType.Terran_Vulture || type == UnitType.Zerg_Zergling) return 7;
        if (type == UnitType.Terran_Medic || type == UnitType.Terran_SCV || type == UnitType.Protoss_Probe || type == UnitType.Zerg_Drone) return 4;
        if (type.isResourceDepot()) return 3;
        return 2;
    }

    public static boolean isTransitioning(Unit st, Order currentOrder) {
        if (currentOrder == Order.Sieging || currentOrder == Order.Unsieging) return true;
        Order liveOrder = st.getOrder();
        return liveOrder == Order.Sieging || liveOrder == Order.Unsieging;
    }

    /**
     * Pure helper checking whether a tank is actively transitioning or within the short
     * command-latency grace window after issuing a siege/unsiege command.
     */
    public static boolean isTransitioningOrPending(
            boolean isSieged,
            boolean orderTransitioning,
            int lastSiegeFrame,
            int lastUnsiegeFrame,
            int currentFrame) {
        if (orderTransitioning) return true;
        if (!isSieged && currentFrame >= lastSiegeFrame
                && (currentFrame - lastSiegeFrame) <= PENDING_TRANSITION_GRACE_FRAMES) {
            return true;
        }
        return isSieged && currentFrame >= lastUnsiegeFrame
                && (currentFrame - lastUnsiegeFrame) <= PENDING_TRANSITION_GRACE_FRAMES;
    }

    /**
     * Returns true if a frontline escort unit has pushed too far ahead of its squad's Siege Tank line
     * along the push vector toward the attack target and should hold/screen near the tanks.
     */
    public static boolean shouldEscortHoldForTanks(
            double escortForwardProjectionPx,
            boolean squadHasSiegeCapableTanks,
            boolean hasImmediateCloseThreat) {
        if (!squadHasSiegeCapableTanks || hasImmediateCloseThreat) return false;
        return escortForwardProjectionPx > ESCORT_MAX_LEAD_PX;
    }
}
