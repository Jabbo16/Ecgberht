package ecgberht.Util;

import ecgberht.Squad;
import ecgberht.UnitInfo;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.SiegeTank;

import java.util.Collection;
import java.util.HashMap;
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
    public static final int IDLE_UNSIEGE_MIN_DIST = 360;   // only unsiege in IDLE if > 360px away (hysteresis)
    public static final int LEAPFROG_PUSH_ZONE_PX = 680;   // begin staggered leapfrog within 680px of threats
    public static final int LEAPFROG_STEP_AHEAD_PX = 160;  // vanguard sieges once >= 160px ahead of rear siege line
    public static final int ESCORT_MAX_LEAD_PX = 200;      // escorts hold near tank line instead of overextending

    public static final int MIN_SIEGE_HOLD_FRAMES = 120;       // ~5.0s minimum hold after sieging (prevents yo-yo)
    public static final int LEAPFROG_MAX_VANGUARD_HOLD_FRAMES = 24 * 8; // ~8s cap to prevent leapfrog deadlock
    public static final int TARGET_LOST_GRACE_FRAMES = 48;     // ~2.0s grace against fog flicker
    public static final int MIN_UNSIEGE_REENGAGE_FRAMES = 72;  // ~3.0s before re-sieging after unsieging

    private static final Map<Integer, TankState> tankStates = new HashMap<>();

    public static class TankState {
        public int lastSiegeFrame = -1000;
        public int lastUnsiegeFrame = -1000;
        public int lastThreatSeenFrame = -1000;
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

        // Positioning (IDLE / ADVANCE / DEFENSE)
        public int distToMoveTarget = 0;
        public boolean blockingChoke = false;
        public boolean canStopHere = true;
        public boolean hasMoveTarget = false;

        // Leapfrog / coordinated army push state
        public boolean inPushZone = false;
        public boolean isVanguardTank = false;
        public int totalSquadTanks = 1;
        public int siegedSquadTanks = 0;
        public boolean farAheadOfSiegeLine = false;
        public boolean hasHighGroundDefenseAhead = false;

        // Per-tank history
        public int lastSiegeFrame = -1000;
        public int lastUnsiegeFrame = -1000;
        public int lastThreatSeenFrame = -1000;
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
     * Pure tactical decision function for a Siege Tank.
     */
    public static TankAction decideAction(TankDecisionContext ctx) {
        if (ctx.isAttackingFrame || ctx.isTransitioning) {
            return TankAction.WAIT;
        }

        boolean holdLockActive = (ctx.frameCount - ctx.lastSiegeFrame) < MIN_SIEGE_HOLD_FRAMES;
        boolean unsiegeCooldownActive = (ctx.frameCount - ctx.lastUnsiegeFrame) < MIN_UNSIEGE_REENGAGE_FRAMES;
        boolean recentlySawThreat = (ctx.frameCount - ctx.lastThreatSeenFrame) < TARGET_LOST_GRACE_FRAMES;

        switch (ctx.squadStatus) {
            case ATTACK:
            case DEFENSE:
                if (ctx.isSieged) {
                    // Emergency unsiege: melee units swarming inside minRange with no escort or nothing else to shoot
                    boolean unpeeledMeleeSwarm = ctx.hasDangerousMeleeInsideMinRange
                            && (ctx.nearbyAlliedEscorts == 0 || ctx.meleeInsideMinRangeCount >= 3 || !ctx.hasCombatSiegeTarget);
                    if (unpeeledMeleeSwarm) {
                        return TankAction.UNSIEGE;
                    }
                    // If we have any valid target in siege range (combat, static defense, or fallback building/worker), fire!
                    if (ctx.hasAnyValidSiegeTarget) {
                        return TankAction.FIRE_SIEGED;
                    }
                    // No target in siege range right now: stay sieged if threat hovers in keep range or within grace/hold lock
                    if (ctx.hasThreatInKeepRange || recentlySawThreat || holdLockActive) {
                        return TankAction.WAIT;
                    }
                    return TankAction.UNSIEGE;
                } else {
                    // Unsieged in combat: decide whether to siege up
                    if (ctx.siegeResearched
                            && ctx.hasSiegeWorthyThreatInTriggerRange
                            && !ctx.hasEnemyCloseWhenUnsieged
                            && !ctx.hasDangerousMeleeInsideMinRange
                            && (!unsiegeCooldownActive || ctx.hasHighPriorityStaticOrSiegedTarget)) {
                        return TankAction.SIEGE;
                    }
                    return TankAction.TANK_MODE_COMBAT;
                }

            case REGROUP:
                if (ctx.isSieged) {
                    boolean unpeeledMeleeSwarm = ctx.hasDangerousMeleeInsideMinRange
                            && (ctx.nearbyAlliedEscorts == 0 || ctx.meleeInsideMinRangeCount >= 3 || !ctx.hasCombatSiegeTarget);
                    // If safe (enemies cannot hit us) or Defense Matrixed, give covering fire while sieged!
                    if (ctx.defenseMatrixed || ctx.farFromFight) {
                        if (ctx.hasAnyValidSiegeTarget) {
                            return TankAction.FIRE_SIEGED;
                        }
                        // No targets left while regrouping & safe -> unsiege after short grace to rejoin army
                        if (!recentlySawThreat && !holdLockActive) {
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
                    // Under active threat during REGROUP -> unsiege and retreat
                    return TankAction.UNSIEGE;
                } else {
                    if (ctx.defenseMatrixed || ctx.farFromFight) {
                        // Safe outside enemy range while regrouping (e.g. ASS marks unsieged tanks as losing vs Cannons/Sunkens/Bunkers):
                        // siege up and shell static defense / sieged tanks from out of range!
                        if (ctx.siegeResearched
                                && ctx.hasHighPriorityStaticOrSiegedTarget
                                && !ctx.hasEnemyCloseWhenUnsieged
                                && !ctx.hasDangerousMeleeInsideMinRange) {
                            return TankAction.SIEGE;
                        }
                        return TankAction.WAIT;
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
                    // Do not instantly unsiege on 1-frame fog flicker or if remembered static defense/tanks are ahead
                    if (recentlySawThreat || ctx.hasRememberedThreatAhead || holdLockActive) {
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
                // Siege immediately when spotting static defense, sieged tanks, or high-ground defenses while advancing
                if (ctx.siegeResearched
                        && (ctx.hasHighPriorityStaticOrSiegedTarget
                        || (ctx.hasHighGroundDefenseAhead && !unsiegeCooldownActive))
                        && !ctx.hasEnemyCloseWhenUnsieged
                        && !ctx.hasDangerousMeleeInsideMinRange) {
                    return TankAction.SIEGE;
                }
                // Staggered leapfrog siege-up:
                // 1) If nobody is covering yet in the push zone, rear tanks anchor first.
                // 2) Once vanguard bounds >= LEAPFROG_STEP_AHEAD_PX ahead of the sieged line, vanguard sieges up.
                if (ctx.siegeResearched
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
                if (!ctx.hasMoveTarget) {
                    return TankAction.WAIT;
                }
                if (ctx.isSieged) {
                    // Unsiege in IDLE only if far from defend position (> 360px hysteresis), not defending, and lock elapsed
                    if (ctx.distToMoveTarget > IDLE_UNSIEGE_MIN_DIST && !ctx.globalDefense && !holdLockActive) {
                        return TankAction.UNSIEGE;
                    }
                    return TankAction.WAIT;
                } else {
                    if (ctx.distToMoveTarget > IDLE_SIEGE_MAX_DIST) {
                        return TankAction.MOVE_TO_POSITION;
                    }
                    // Within defensive zone: never siege right on top of a choke blocking our army!
                    if (ctx.blockingChoke) {
                        return TankAction.MOVE_TO_POSITION;
                    }
                    if (ctx.canStopHere) {
                        if (ctx.siegeResearched && !unsiegeCooldownActive) {
                            return TankAction.SIEGE;
                        }
                        return TankAction.STOP;
                    }
                    return TankAction.WAIT;
                }
        }
        return TankAction.WAIT;
    }

    /**
     * Estimates effective Arclite Shockcannon direct damage (70 base, explosive damage type:
     * 100% vs Large, 75% vs Medium, 50% vs Small) for overkill reservation across sieged tanks.
     */
    public static int estimateSiegeShellDamage(UnitType targetType) {
        if (targetType == null) return 70;
        org.openbw.bwapi4j.type.UnitSizeType size = targetType.size();
        if (size == org.openbw.bwapi4j.type.UnitSizeType.Small) return 35;
        if (size == org.openbw.bwapi4j.type.UnitSizeType.Medium) return 52;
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
                    if (oPos != null && ePos.getDistance(oPos) <= SPLASH_RADIUS) {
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
                    if (aPos != null && ePos.getDistance(aPos) <= SPLASH_RADIUS) {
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
                    ? reservedDamageByEnemyId.getOrDefault(e.unit.getId(), 0)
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

    public static boolean isTransitioning(SiegeTank st, Order currentOrder) {
        if (currentOrder == Order.Sieging || currentOrder == Order.Unsieging) return true;
        Order liveOrder = st.getOrder();
        return liveOrder == Order.Sieging || liveOrder == Order.Unsieging;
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
