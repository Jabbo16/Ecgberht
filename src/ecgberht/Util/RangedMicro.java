package ecgberht.Util;

import bwapi.UnitType;

import java.util.List;

/**
 * Pure, unit-testable stutter-step kiting, anti-Lurker micro, and bunker garrison decision logic
 * for ranged bio/mech units (Marines, Goliaths, Firebats, unsieged Tanks).
 */
public class RangedMicro {

    public static final double BUNKER_DOOR_PX = 128.0; // from here a Marine enters at once
    public static final double LURKER_RANGE_PX = 192.0;          // 6 tiles Lurker attack range
    public static final double LURKER_SPINE_LENGTH_PX = 216.0;   // spine corridor reach including end splash
    public static final double LURKER_SPINE_HALF_WIDTH_PX = 40.0; // 40px half-width spine splash corridor
    public static final double LURKER_SIDESTEP_DIST_PX = 64.0;   // 2 tiles perpendicular step out of spine line
    public static final double LURKER_WAIT_MARGIN_PX = 96.0;     // 3 tiles safe staging margin outside Lurker range
    public static final double LURKER_SAFE_STAGE_RADIUS_PX = LURKER_RANGE_PX + LURKER_WAIT_MARGIN_PX; // 288px (9 tiles)
    public static final int LURKER_BIO_MEMORY_FRAMES = 24 * 15;  // 15s memory of remembered burrowed Lurkers
    public static final double STIM_MEDIC_RADIUS_PX = 6 * 32;    // 6 tiles Medic energy lookback for Stim budgeting
    public static final double MEDIC_ENERGY_PER_STIM = 5.0;      // 10 HP stim cost / 2 HP per Medic energy
    public static final double BUNKER_RANGE_PX = 224.0;           // Marine range with its upgrade, from the Bunker center
    public static final int MARINE_LOW_HP_PULLBACK_THRESHOLD = 20;      // pull wounded Marines (< 20 HP) behind Medics
    public static final int MARINE_LOW_HP_PULLBACK_EXIT_THRESHOLD = 30; // resume fighting once healed >= 30 HP (hysteresis)
    public static final double LURKER_SAFE_STAGE_EXIT_RADIUS_PX = LURKER_SAFE_STAGE_RADIUS_PX + 32.0; // 320px exit hysteresis
    public static final double MEDIC_BEHIND_FRONT_OFFSET_PX = 64.0; // idle Medics stage 2 tiles behind bio front
    public static final double DEFENSIVE_LEASH_RADIUS_PX = 224.0;   // 7 tiles leash around Bunker/Tank defense anchor
    public static final double RETREAT_VOLLEY_MIN_HP_RATIO = 0.35;  // skip retreat stop-shot if critically low HP
    public static final double SCARAB_SCATTER_RADIUS_PX = 96.0;     // 3 tiles scatter radius around Scarab impact
    public static final double SCARAB_STEP_DIST_PX = 80.0;
    public static final double IRRADIATE_ALLY_ISOLATION_RADIUS_PX = 96.0; // 3 tiles isolation from own organics
    public static final double IRRADIATE_RUSH_ENEMY_RANGE_PX = 320.0;     // 10 tiles range to rush enemy organics
    public static final double BUNKER_ANCHOR_SEARCH_RADIUS_PX = 512.0;
    public static final double BUNKER_RETREAT_SEARCH_RADIUS_PX = 750.0;
    public static final double BUNKER_RETREAT_ARRIVE_RADIUS_PX = 96.0;
    public static final double BUNKER_MEDIC_STANDOFF_PX = 56.0;
    public static final double MELEE_FORCE_RETREAT_DIST_PX = 144.0;

    public enum IrradiateAction {
        NONE,
        ISOLATE_FROM_ALLIES,
        RUSH_ENEMY_ORGANIC
    }

    public enum RangedAction {
        WAIT_ATTACK_ANIMATION,
        SHOOT_TARGET,
        KITE_BACK,
        MOVE_CLOSER,
        HOLD_DEFENSIVE_LEASH
    }

    public static class RangedDecisionContext {
        public boolean isAttackFrame = false;
        public boolean isStartingAttack = false;
        public boolean isTankMode = false;
        public int weaponCooldown = 0;
        public int remainingLatencyFrames = 2;
        public double myRange = 128.0;
        public double mySpeed = 4.0;
        public double distToTarget = 128.0;
        public double targetRange = 15.0;
        public double targetTopSpeed = 4.0;
        public double distToSquadCenter = 0.0;
        public boolean targetIsSiegedTank = false;
        public boolean targetIsRepairingBunkerSCV = false;
        public boolean targetIsNonAttackingBuilding = false;
        public boolean targetCanAttackMe = true;
        public boolean targetMovingAway = false;
        public boolean hasCloseMeleeThreat = false;
        public double closestMeleeDist = Double.MAX_VALUE;
        public boolean nearUndetectedLurker = false;
        public boolean targetIsBurrowedLurker = false;
        public int nearbyAlliedAttackers = 0;
        public boolean defensiveLeashActive = false;
        public boolean bunkerAnchorActive = false;
        public boolean targetBeyondDefensiveLeash = false;
        public boolean targetOutrangesOrHarasses = false;
        public double distFromDefenseAnchor = 0.0;
    }

    /**
     * Pure vector check: returns true if the target unit is actively moving away from our unit
     * along the line connecting us to the target (radial velocity away > 0.75 px/frame).
     */
    public static boolean isTargetFleeing(
            double myX, double myY,
            double targetX, double targetY,
            double targetVx, double targetVy) {
        double dx = targetX - myX;
        double dy = targetY - myY;
        double dist = Math.hypot(dx, dy);
        if (dist < 1.0) return false;
        double radialVelocityAway = (dx * targetVx + dy * targetVy) / dist;
        return radialVelocityAway > 0.75;
    }

    /**
     * Pure stutter-step decision function without artificial 10-frame command locks.
     * Fires immediately when weapon is ready; kites smoothly during the entire cooldown window
     * against melee threats, but never kites away from fleeing targets or units that cannot attack us.
     */
    public static RangedAction decideRangedAction(RangedDecisionContext ctx) {
        if (ctx.isAttackFrame || ctx.isStartingAttack) {
            return RangedAction.WAIT_ATTACK_ANIMATION;
        }

        // Never walk clumped bio/ranged units into an undetected burrowed Lurker's spine line!
        if (ctx.nearUndetectedLurker) {
            return RangedAction.KITE_BACK;
        }

        // Do not trickle 1-3 isolated ranged units into a burrowed Lurker; wait for mass/tanks
        if (ctx.targetIsBurrowedLurker && !ctx.isTankMode && ctx.nearbyAlliedAttackers > 0 && ctx.nearbyAlliedAttackers < 4) {
            return RangedAction.KITE_BACK;
        }

        int effectiveCooldown = Math.max(0, ctx.weaponCooldown - Math.max(0, ctx.remainingLatencyFrames));
        double safeSpeed = Math.max(0.1, ctx.mySpeed);
        int framesToFiringRange = (int) Math.ceil(Math.max(0.0, ctx.distToTarget - ctx.myRange) / safeSpeed);

        // 1. canFire BEFORE mayAdvance: always shoot immediately when target is ALREADY inside weapon range!
        boolean targetInWeaponRange = ctx.distToTarget <= ctx.myRange + 8.0;
        if (effectiveCooldown <= 1 && targetInWeaponRange) {
            return RangedAction.SHOOT_TARGET;
        }

        // Defensive leash: never chase outranging/harassing enemies (Dragoons, Shuttles, Reavers)
        // outside Bunker/Tank cover when they are beyond our weapon range.
        if (shouldHoldDefensiveLeash(
                ctx.defensiveLeashActive,
                ctx.targetBeyondDefensiveLeash,
                ctx.targetOutrangesOrHarasses,
                ctx.distToTarget,
                ctx.myRange)) {
            return RangedAction.HOLD_DEFENSIVE_LEASH;
        }
        if (shouldHoldBunkerAnchor(
                ctx.bunkerAnchorActive,
                ctx.targetBeyondDefensiveLeash,
                ctx.distToTarget,
                ctx.myRange)) {
            return RangedAction.HOLD_DEFENSIVE_LEASH;
        }

        if (effectiveCooldown <= 1) {
            return RangedAction.SHOOT_TARGET;
        }
        if (ctx.distToTarget > ctx.myRange && effectiveCooldown <= framesToFiringRange && !ctx.hasCloseMeleeThreat) {
            return RangedAction.SHOOT_TARGET;
        }

        // 2. Weapon is on cooldown (effectiveCooldown > 1): decide between KITE_BACK and MOVE_CLOSER
        boolean targetIsThreateningMelee = ctx.targetCanAttackMe
                && ctx.targetRange > 0.0
                && ctx.targetRange <= 32.0
                && ctx.targetTopSpeed > 0.0
                && !ctx.targetMovingAway;
        boolean enemyTooClose = (targetIsThreateningMelee && ctx.distToTarget <= ctx.myRange + 32.0)
                || (ctx.hasCloseMeleeThreat && ctx.closestMeleeDist <= 96.0);

        // Unsieged Tanks shouldn't kite excessively or dive into 32px melee unless melee is actually closing in
        if (ctx.isTankMode && !enemyTooClose) {
            return RangedAction.SHOOT_TARGET;
        }

        // Always stutter-step back during cooldown against active melee threats (Zealots, Zerglings, DTs)
        if (enemyTooClose) {
            return RangedAction.KITE_BACK;
        }

        // Close distance against sieged tanks or repairing bunker SCVs (never for unsieged Tanks!);
        // for stationary non-attacking buildings, only step closer when near the edge of range to avoid Move<->Attack1 churn!
        if (!ctx.isTankMode && (ctx.targetIsSiegedTank || ctx.targetIsRepairingBunkerSCV)) {
            return ctx.distToTarget > 32.0 ? RangedAction.MOVE_CLOSER : RangedAction.SHOOT_TARGET;
        }
        if (ctx.targetIsNonAttackingBuilding) {
            return ctx.distToTarget > Math.max(32.0, ctx.myRange - 24.0)
                    ? RangedAction.MOVE_CLOSER : RangedAction.SHOOT_TARGET;
        }

        // Never kite targets that cannot attack us (Overlords, Shuttles, Medics, High Templars, ground vs air, etc.)
        if (!ctx.targetCanAttackMe) {
            if (ctx.targetMovingAway || ctx.distToTarget > Math.max(32.0, ctx.myRange - 40.0)) {
                return RangedAction.MOVE_CLOSER;
            }
            return RangedAction.SHOOT_TARGET;
        }

        // Never kite fleeing targets; chase them during weapon cooldown so they stay in range
        if (ctx.targetMovingAway) {
            if (ctx.distToTarget > Math.max(32.0, ctx.myRange - 48.0)) {
                return RangedAction.MOVE_CLOSER;
            }
            return RangedAction.SHOOT_TARGET;
        }

        // Maintain range advantage against shorter-range enemies or kite back from approaching foes
        if (ctx.targetIsBurrowedLurker && !ctx.isTankMode) {
            return RangedAction.KITE_BACK;
        }
        // Maintain range advantage against shorter-range enemies (never kite backward against a strictly longer-range foe)
        if (ctx.targetTopSpeed > 0.0 && ctx.targetRange <= ctx.myRange
                && (ctx.targetRange < ctx.myRange || ctx.distToTarget <= ctx.myRange - 16.0)) {
            return RangedAction.KITE_BACK;
        }

        return RangedAction.SHOOT_TARGET;
    }

    /**
     * Computes a lateral anti-splash spread position perpendicular to the unit->Lurker line
     * so Marines/Goliaths fan out in an arc rather than lining up for Lurker spines.
     */
    public static int[] computeLurkerSpreadOffset(
            int unitX, int unitY, int lurkerX, int lurkerY, int unitId, int desiredDistPx) {
        double dx = unitX - lurkerX;
        double dy = unitY - lurkerY;
        double len = Math.sqrt(dx * dx + dy * dy);
        if (len < 1.0) {
            dx = 1.0;
            dy = 0.0;
            len = 1.0;
        }
        double dirX = dx / len;
        double dirY = dy / len;
        double perpX = -dirY;
        double perpY = dirX;
        double lateralSign = (unitId % 2 == 0) ? 1.0 : -1.0;
        double lateralStep = 48.0 * lateralSign;
        double radialDist = Math.max(desiredDistPx, len);
        int tx = (int) Math.round(lurkerX + dirX * radialDist + perpX * lateralStep);
        int ty = (int) Math.round(lurkerY + dirY * radialDist + perpY * lateralStep);
        return new int[]{tx, ty};
    }

    /**
     * Determines whether a new Bunker should be placed at the natural choke or main choke.
     * Prevents building an isolated natural Bunker while defending the main choke against an early rush.
     */
    public static boolean shouldPlaceBunkerAtNatural(
            boolean hasNaturalChoke,
            boolean defendPosIsMainChoke,
            boolean defendPosIsNaturalChoke,
            boolean enemyIsRushing,
            int completedCCs,
            boolean isGoingToExpand,
            boolean wallNatural,
            boolean isGreedyOr14CC) {
        return shouldPlaceBunkerAtNatural(
                hasNaturalChoke, defendPosIsMainChoke, defendPosIsNaturalChoke,
                enemyIsRushing, completedCCs, isGoingToExpand, wallNatural, isGreedyOr14CC, false);
    }

    public static boolean shouldPlaceBunkerAtNatural(
            boolean hasNaturalChoke,
            boolean defendPosIsMainChoke,
            boolean defendPosIsNaturalChoke,
            boolean enemyIsRushing,
            int completedCCs,
            boolean isGoingToExpand,
            boolean wallNatural,
            boolean isGreedyOr14CC,
            boolean enemyThreatAtNatural) {
        if (!hasNaturalChoke) return false;
        if (completedCCs >= 2 || isGoingToExpand) return true;
        if (enemyThreatAtNatural) return false;
        if (enemyIsRushing && defendPosIsMainChoke) return false;
        return defendPosIsNaturalChoke || wallNatural || isGreedyOr14CC;
    }

    /** The army has moved to the natural, so Bunkers of the main stop holding it. */
    public static boolean holdsNaturalLine(int ccsOrderedOrBuilt, double defendPosToNaturalChoke, boolean mainUnderAttack) {
        return ccsOrderedOrBuilt >= 2 && defendPosToNaturalChoke <= 320.0 && !mainUnderAttack;
    }

    /**
     * Identifies an obsolete rear/main-base Bunker once we have expanded to the natural
     * and shifted our defense line forward to the natural choke.
     */
    public static boolean isObsoleteMainBunker(
            boolean expandedToNatural,
            boolean bunkerInMainArea,
            boolean bunkerInNaturalArea,
            double distToDefendPos) {
        if (!expandedToNatural || bunkerInNaturalArea) return false;
        return bunkerInMainArea || distToDefendPos > 384.0;
    }

    /** Mutalisks fly around a Bunker to the SCVs, so the Marines only wait inside for those in its range. */
    public static boolean threatensBunker(boolean isMutalisk, boolean hasMarines, double dist, double approachRadius) {
        // A Mutalisk at the edge must not send the same Marines in and out
        double mutaliskRadius = hasMarines ? BUNKER_RANGE_PX + 96 : BUNKER_RANGE_PX;
        return dist <= (isMutalisk ? mutaliskRadius : approachRadius);
    }

    /**
     * Determines whether Marines should actively garrison/stay inside a completed Bunker.
     */
    public static boolean shouldGarrisonBunker(
            boolean hasEnemiesNearBunker,
            boolean enemyIsRushing,
            boolean globalDefense,
            boolean hasEnemiesApproachingBunker) {
        return hasEnemiesNearBunker || enemyIsRushing || globalDefense || hasEnemiesApproachingBunker;
    }

    /**
     * Expansion-aware Bunker garrison check: once we have expanded to the natural, never pull
     * Marines back into an obsolete main-base Bunker solely due to global defense/rush flags —
     * only garrison it when enemies are actually threatening that Bunker itself.
     */
    public static boolean shouldGarrisonBunker(
            boolean hasEnemiesNearBunker,
            boolean enemyIsRushing,
            boolean globalDefense,
            boolean hasEnemiesApproachingBunker,
            boolean isObsoleteMainBunker) {
        if (isObsoleteMainBunker) {
            return hasEnemiesNearBunker || hasEnemiesApproachingBunker;
        }
        return shouldGarrisonBunker(hasEnemiesNearBunker, enemyIsRushing, globalDefense, hasEnemiesApproachingBunker);
    }

    /**
     * Compute a direct radial escape position out of a Psionic Storm AoE (radius ~96px).
     */
    public static int[] computeStormEscapePosition(int unitX, int unitY, int stormX, int stormY, int escapeDistPx) {
        double dx = unitX - stormX;
        double dy = unitY - stormY;
        double len = Math.hypot(dx, dy);
        if (len < 1.0) {
            dx = 1.0;
            dy = 0.0;
            len = 1.0;
        }
        int step = Math.max(96, escapeDistPx);
        int tx = (int) Math.round(stormX + (dx / len) * step);
        int ty = (int) Math.round(stormY + (dy / len) * step);
        return new int[]{tx, ty};
    }

    /**
     * Pure guard preventing squad HealMove/Move orders from interrupting a Medic
     * that is actively healing an injured organic ally.
     */
    public static boolean shouldKeepActiveMedicHeal(
            boolean isOrderMedicHeal,
            boolean targetExists,
            int targetHp,
            int targetMaxHp,
            int medicEnergy) {
        return isOrderMedicHeal && targetExists && medicEnergy >= 1 && targetHp > 0 && targetHp < targetMaxHp;
    }

    /**
     * Returns true if a unit at (unitX, unitY) lies inside a Lurker's 40px-half-width spine corridor
     * running from (lurkerX, lurkerY) through (targetX, targetY) up to {@link #LURKER_SPINE_LENGTH_PX}.
     */
    public static boolean isInLurkerSpineLine(
            int unitX,
            int unitY,
            int lurkerX,
            int lurkerY,
            int targetX,
            int targetY,
            double halfWidthPx) {
        double dx = targetX - lurkerX;
        double dy = targetY - lurkerY;
        double rayLen = Math.hypot(dx, dy);
        if (rayLen < 1.0) return false;
        double rx = dx / rayLen;
        double ry = dy / rayLen;
        double ux = unitX - lurkerX;
        double uy = unitY - lurkerY;
        double proj = ux * rx + uy * ry;
        if (proj < 0.0 || proj > LURKER_SPINE_LENGTH_PX) return false;
        double perpDist = Math.abs(ux * (-ry) + uy * rx);
        return perpDist <= halfWidthPx;
    }

    /**
     * Computes a perpendicular sidestep out of a Lurker spine corridor, stepping toward the side
     * the unit already leans toward (or splitting left/right deterministically by unitId if dead-center)
     * with a slight backward component away from the Lurker.
     */
    public static int[] computePerpendicularSpineSidestep(
            int unitX,
            int unitY,
            int lurkerX,
            int lurkerY,
            int targetX,
            int targetY,
            int unitId,
            double stepPx) {
        double dx = targetX - lurkerX;
        double dy = targetY - lurkerY;
        double rayLen = Math.hypot(dx, dy);
        if (rayLen < 1.0) {
            return new int[]{unitX + (unitId % 2 == 0 ? (int) stepPx : -(int) stepPx), unitY};
        }
        double rx = dx / rayLen;
        double ry = dy / rayLen;
        double perpX = -ry;
        double perpY = rx;
        double signedPerp = (unitX - lurkerX) * perpX + (unitY - lurkerY) * perpY;
        double side;
        if (Math.abs(signedPerp) >= 6.0) {
            side = signedPerp > 0.0 ? 1.0 : -1.0;
        } else {
            side = (unitId % 2 == 0) ? 1.0 : -1.0;
        }
        // Combine perpendicular escape (1.0) with slight backward retreat (+0.25 along lurker->target)
        double moveX = perpX * side + rx * 0.25;
        double moveY = perpY * side + ry * 0.25;
        double norm = Math.hypot(moveX, moveY);
        double dist = Math.max(48.0, stepPx);
        return new int[]{
                (int) Math.round(unitX + (moveX / norm) * dist),
                (int) Math.round(unitY + (moveY / norm) * dist)
        };
    }

    /**
     * Returns true if a remembered burrowed/undetected Lurker should be treated as an active staging hazard for bio.
     */
    public static boolean isRememberedUndetectedLurkerForBio(
            boolean isLurker,
            boolean burrowed,
            boolean visible,
            boolean detected,
            boolean lastPositionValid,
            int framesSinceLastSeen,
            double distPx) {
        if (!isLurker || !lastPositionValid) return false;
        if (framesSinceLastSeen < 0 || framesSinceLastSeen > LURKER_BIO_MEMORY_FRAMES) return false;
        if (distPx > LURKER_SAFE_STAGE_RADIUS_PX + 192.0) return false;
        return (burrowed || !visible) && (!visible || !detected);
    }

    /** Marines that walk to a Bunker over a Lurker die before they enter. Those that it already reaches run on. */
    public static boolean isLurkerOnTheWay(int marineX, int marineY, int bunkerX, int bunkerY, int lurkerX, int lurkerY) {
        double dist = Math.hypot(marineX - bunkerX, marineY - bunkerY);
        if (dist <= BUNKER_DOOR_PX || Math.hypot(marineX - lurkerX, marineY - lurkerY) <= LURKER_RANGE_PX) return false;
        double doorX = bunkerX + (marineX - bunkerX) * BUNKER_DOOR_PX / dist;
        double doorY = bunkerY + (marineY - bunkerY) * BUNKER_DOOR_PX / dist;
        return java.awt.geom.Line2D.ptSegDist(marineX, marineY, doorX, doorY, lurkerX, lurkerY) <= LURKER_RANGE_PX;
    }

    /**
     * Returns true if (x, y) lies inside {@code safeRadiusPx} of any remembered Lurker position.
     */
    public static boolean isInsideAnyLurkerDanger(int x, int y, List<int[]> lurkerPositions, double safeRadiusPx) {
        if (lurkerPositions == null || lurkerPositions.isEmpty()) return false;
        for (int[] lp : lurkerPositions) {
            if (lp != null && lp.length >= 2 && Math.hypot(x - lp[0], y - lp[1]) < safeRadiusPx) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true when a bio unit is already safely staged outside ALL remembered undetected Lurkers
     * (waiting for Scan/Vessel) without fleeing all the way back to the main base.
     */
    public static boolean shouldHoldLurkerStaging(
            int unitX,
            int unitY,
            List<int[]> undetectedLurkerPositions,
            boolean hasCloseNonLurkerThreat) {
        if (hasCloseNonLurkerThreat || undetectedLurkerPositions == null || undetectedLurkerPositions.isEmpty()) {
            return false;
        }
        double minSafeDist = LURKER_SAFE_STAGE_RADIUS_PX - 32.0; // 256px (safely outside 192px spine reach)
        double maxWatchDist = LURKER_SAFE_STAGE_RADIUS_PX + 160.0; // 448px (14 tiles)
        boolean anyWithinWatchRange = false;
        for (int[] lp : undetectedLurkerPositions) {
            if (lp == null || lp.length < 2) continue;
            double d = Math.hypot(unitX - lp[0], unitY - lp[1]);
            if (d < minSafeDist) {
                return false; // still too close -> must step back to safe staging position first!
            }
            if (d <= maxWatchDist) {
                anyWithinWatchRange = true;
            }
        }
        return anyWithinWatchRange;
    }

    /**
     * Computes a nearby safe staging position outside {@code safeRadiusPx} of ALL remembered Lurkers
     * by combining repulsive vectors from every nearby Lurker with a mild pull toward home,
     * keeping bio poised right outside spine range instead of fleeing across the map to Main.
     */
    public static int[] computeMultiLurkerSafeStagePos(
            int unitX,
            int unitY,
            int homeX,
            int homeY,
            List<int[]> lurkerPositions,
            double safeRadiusPx) {
        if (lurkerPositions == null || lurkerPositions.isEmpty()) {
            return new int[]{unitX, unitY};
        }
        double repX = 0.0;
        double repY = 0.0;
        double maxDeficit = 0.0;
        for (int[] lp : lurkerPositions) {
            if (lp == null || lp.length < 2) continue;
            double dx = unitX - lp[0];
            double dy = unitY - lp[1];
            double d = Math.hypot(dx, dy);
            if (d < safeRadiusPx + 128.0) {
                double safeD = Math.max(16.0, d);
                double weight = 1.0 / safeD;
                if (d < 1.0) {
                    // Dead on top of lurker -> push toward home
                    dx = homeX - unitX;
                    dy = homeY - unitY;
                    double hLen = Math.hypot(dx, dy);
                    if (hLen < 1.0) {
                        dx = 1.0;
                        dy = 0.0;
                    } else {
                        dx /= hLen;
                        dy /= hLen;
                    }
                    repX += dx * weight;
                    repY += dy * weight;
                } else {
                    repX += (dx / d) * weight;
                    repY += (dy / d) * weight;
                }
                double deficit = safeRadiusPx - d;
                if (deficit > maxDeficit) maxDeficit = deficit;
            }
        }
        double repLen = Math.hypot(repX, repY);
        double hx = homeX - unitX;
        double hy = homeY - unitY;
        double hLen = Math.hypot(hx, hy);
        double dirX;
        double dirY;
        if (repLen > 1e-6) {
            dirX = repX / repLen;
            dirY = repY / repLen;
            if (hLen > 1.0) {
                dirX = dirX * 0.78 + (hx / hLen) * 0.22;
                dirY = dirY * 0.78 + (hy / hLen) * 0.22;
                double n = Math.hypot(dirX, dirY);
                if (n > 1e-6) {
                    dirX /= n;
                    dirY /= n;
                }
            }
        } else if (hLen > 1.0) {
            dirX = hx / hLen;
            dirY = hy / hLen;
        } else {
            return new int[]{unitX, unitY};
        }

        double baseAngle = Math.atan2(dirY, dirX);
        double step = Math.max(80.0, maxDeficit + 32.0);
        // Prefer the smallest angular deviation that clears ALL remembered Lurkers
        double[] angleOffsets = {0.0, Math.PI / 6, -Math.PI / 6, Math.PI / 3, -Math.PI / 3,
                Math.PI / 2, -Math.PI / 2, 2 * Math.PI / 3, -2 * Math.PI / 3};
        for (double mult : new double[]{1.0, 1.35}) {
            double r = step * mult;
            for (double off : angleOffsets) {
                double a = baseAngle + off;
                int cx = (int) Math.round(unitX + Math.cos(a) * r);
                int cy = (int) Math.round(unitY + Math.sin(a) * r);
                if (!isInsideAnyLurkerDanger(cx, cy, lurkerPositions, safeRadiusPx)) {
                    return new int[]{cx, cy};
                }
            }
        }
        return new int[]{
                (int) Math.round(unitX + Math.cos(baseAngle) * Math.max(128.0, step * 1.5)),
                (int) Math.round(unitY + Math.sin(baseAngle) * Math.max(128.0, step * 1.5))
        };
    }

    /**
     * Computes how many Stims nearby Medics can afford to heal back up after accounting for
     * existing organic wounds (1 Medic energy heals 2 HP; 1 Stim costs 10 HP = 5 energy).
     */
    public static int computeAvailableStimBudget(double totalNearbyMedicEnergy, int totalNearbyOrganicMissingHp) {
        double energyForWounds = Math.max(0, totalNearbyOrganicMissingHp) * 0.5;
        double spareEnergy = totalNearbyMedicEnergy - energyForWounds;
        if (spareEnergy < MEDIC_ENERGY_PER_STIM) {
            return 0;
        }
        return (int) Math.floor(spareEnergy / MEDIC_ENERGY_PER_STIM);
    }

    /**
     * Decides whether a Marine/Firebat should Stim given nearby Medic energy budget.
     * Prevents draining Marines down to 10-20 HP when Medics are absent or out of energy,
     * while allowing an emergency Stim for near-full-HP infantry in urgent fights.
     */
    public static boolean shouldStimWithMedicBudget(
            int unitHp,
            int unitMaxHp,
            boolean alreadyStimmed,
            boolean hasCombatTargetInRange,
            int nearbyMedicCount,
            int remainingStimBudget,
            boolean isEmergencyCombat) {
        if (alreadyStimmed || !hasCombatTargetInRange || unitHp <= 25) {
            return false;
        }
        if (nearbyMedicCount > 0 && remainingStimBudget > 0) {
            return true;
        }
        return isEmergencyCombat && unitHp >= Math.max(30, unitMaxHp - 5);
    }

    /**
     * Returns true when a wounded Marine (< 20 HP) under active close threat should step back
     * behind a nearby Medic with energy so healthier Marines soak front-line fire.
     */
    public static boolean shouldLowHpMarinePullback(
            boolean isMarine,
            int hp,
            boolean hasNearbyMedicWithEnergy,
            double distToNearestMedicPx,
            boolean enemyInsideThreatRange) {
        return shouldLowHpMarinePullback(
                isMarine, hp, hasNearbyMedicWithEnergy, distToNearestMedicPx, enemyInsideThreatRange, false);
    }

    /**
     * Hysteresis-backed low-HP Marine pullback (< 20 HP enter, >= 30 HP exit) preventing
     * 19 <-> 20 HP oscillation every 2 frames while a Medic heals the retreating Marine.
     */
    public static boolean shouldLowHpMarinePullback(
            boolean isMarine,
            int hp,
            boolean hasNearbyMedicWithEnergy,
            double distToNearestMedicPx,
            boolean enemyInsideThreatRange,
            boolean currentlyPullingBack) {
        if (!isMarine || !hasNearbyMedicWithEnergy || !enemyInsideThreatRange) {
            return false;
        }
        if (hp <= 0) return false;
        int threshold = currentlyPullingBack ? MARINE_LOW_HP_PULLBACK_EXIT_THRESHOLD : MARINE_LOW_HP_PULLBACK_THRESHOLD;
        if (hp >= threshold) {
            return false;
        }
        return distToNearestMedicPx <= 256.0;
    }

    /**
     * Computes a safe pullback position tucked behind a nearby Medic away from the closest threat.
     */
    public static int[] computePullbackBehindMedicPos(
            int marineX,
            int marineY,
            int medicX,
            int medicY,
            int threatX,
            int threatY,
            double behindOffsetPx) {
        double dx = medicX - threatX;
        double dy = medicY - threatY;
        double len = Math.hypot(dx, dy);
        if (len < 1.0) {
            dx = marineX - threatX;
            dy = marineY - threatY;
            len = Math.hypot(dx, dy);
        }
        if (len < 1.0) {
            return new int[]{medicX, medicY};
        }
        double offset = Math.max(32.0, behindOffsetPx);
        return new int[]{
                (int) Math.round(medicX + (dx / len) * offset),
                (int) Math.round(medicY + (dy / len) * offset)
        };
    }

    /**
     * Computes an idle Medic staging position tucked behind the bio vanguard relative to the threat/attack axis.
     */
    public static int[] computeMedicBehindFrontPosition(
            int vanguardX,
            int vanguardY,
            int threatOrAttackX,
            int threatOrAttackY,
            double behindOffsetPx) {
        double dx = vanguardX - threatOrAttackX;
        double dy = vanguardY - threatOrAttackY;
        double dist = Math.hypot(dx, dy);
        if (dist < 1.0) {
            return new int[]{vanguardX, vanguardY};
        }
        double offset = Math.max(48.0, behindOffsetPx);
        return new int[]{
                (int) Math.round(vanguardX + (dx / dist) * offset),
                (int) Math.round(vanguardY + (dy / dist) * offset)
        };
    }

    /**
     * Returns true if an idle Medic has drifted onto or ahead of the bio vanguard toward the threat.
     */
    public static boolean isMedicAheadOfVanguard(
            int medicX,
            int medicY,
            int vanguardX,
            int vanguardY,
            int threatOrAttackX,
            int threatOrAttackY) {
        double tx = threatOrAttackX - vanguardX;
        double ty = threatOrAttackY - vanguardY;
        double len = Math.hypot(tx, ty);
        if (len < 1.0) return false;
        double forwardProj = ((medicX - vanguardX) * tx + (medicY - vanguardY) * ty) / len;
        return forwardProj > -24.0;
    }

    /**
     * Defensive leash gate implementing {@code canFire} before {@code mayAdvance}:
     * never blocks firing at any enemy already within weapon range, but prevents early defenders
     * from chasing outranging/harassing units (Dragoons, Shuttles, Reavers) past Bunker/Tank cover.
     */
    public static boolean shouldHoldDefensiveLeash(
            boolean defensiveLeashActive,
            boolean targetBeyondLeash,
            boolean targetOutrangesOrHarasses,
            double distToTargetPx,
            double myRangePx) {
        if (distToTargetPx <= myRangePx + 8.0) {
            return false; // canFire always wins when target is in range!
        }
        return defensiveLeashActive && targetBeyondLeash && targetOutrangesOrHarasses;
    }

    /**
     * Bunker anchor gate: holds ranged bio units near an active Bunker instead of chasing
     * out-of-range enemies beyond the defensive leash, while always allowing shots when in range.
     */
    public static boolean shouldHoldBunkerAnchor(
            boolean bunkerAnchorActive,
            boolean targetBeyondLeash,
            double distToTargetPx,
            double myRangePx) {
        if (distToTargetPx <= myRangePx + 8.0) {
            return false;
        }
        return bunkerAnchorActive && targetBeyondLeash;
    }

    /**
     * Allows bypassing REGROUP against melee-only enemies only when no active friendly Bunker
     * is nearby and all melee threats are still farther than {@link #MELEE_FORCE_RETREAT_DIST_PX}.
     */
    public static boolean shouldBypassRegroupForMeleeOnly(
            boolean allEnemiesMelee,
            boolean hasFriendlyBunkerNearby,
            double closestMeleeDistPx) {
        return allEnemiesMelee && !hasFriendlyBunkerNearby && closestMeleeDistPx > MELEE_FORCE_RETREAT_DIST_PX;
    }

    /**
     * Returns true when a bio unit should retreat toward a nearby active Bunker instead of the main CC.
     */
    public static boolean shouldRetreatBioToBunker(boolean hasNearbyActiveBunker, double distToBunkerPx) {
        return hasNearbyActiveBunker && distToBunkerPx <= BUNKER_RETREAT_SEARCH_RADIUS_PX;
    }

    /**
     * Computes a safe Medic standoff position stepping {@code offsetPx} from the Bunker toward home.
     */
    public static int[] computeBunkerMedicStandOffPos(
            int bunkerX,
            int bunkerY,
            int homeX,
            int homeY,
            double offsetPx) {
        double dx = homeX - bunkerX;
        double dy = homeY - bunkerY;
        double len = Math.hypot(dx, dy);
        if (len < 4.0) {
            return new int[]{bunkerX, bunkerY};
        }
        return new int[]{
                (int) Math.round(bunkerX + (dx / len) * offsetPx),
                (int) Math.round(bunkerY + (dy / len) * offsetPx)
        };
    }

    /**
     * Allows a retreating ranged unit to fire 1 crisp zero-walk volley whenever its weapon is
     * immediately ready and an enemy is already inside weapon range (unless critically low HP or in a hazard).
     */
    public static boolean canFireRetreatVolley(
            boolean isAttackFrame,
            boolean isStartingAttack,
            int weaponCooldown,
            int remainingLatencyFrames,
            double distToTargetPx,
            double myRangePx,
            double hpRatio,
            boolean inHazard) {
        if (isAttackFrame || isStartingAttack || inHazard) {
            return false;
        }
        if (hpRatio < RETREAT_VOLLEY_MIN_HP_RATIO) {
            return false;
        }
        int effectiveCd = Math.max(0, weaponCooldown - Math.max(0, remainingLatencyFrames));
        if (effectiveCd > 0) {
            return false;
        }
        return distToTargetPx <= myRangePx;
    }

    /**
     * Returns true when a mobile ground unit is inside an incoming Reaver Scarab's splash zone
     * and should immediately scatter away from the impact point.
     */
    public static boolean shouldScatterFromScarab(
            boolean myUnitIsFlying,
            boolean myUnitIsSiegedTank,
            double distToImpactPx,
            double distToScarabPx) {
        if (myUnitIsFlying || myUnitIsSiegedTank) return false;
        return distToImpactPx <= SCARAB_SCATTER_RADIUS_PX || distToScarabPx <= 80.0;
    }

    /**
     * Computes a Scarab scatter destination:
     * - Bystanders scatter radially away from the targeted impact point.
     * - The targeted unit drags the Scarab away from the friendly army centroid (never into allies!).
     */
    public static int[] computeScarabScatterPos(
            int myX,
            int myY,
            int impactX,
            int impactY,
            int scarabX,
            int scarabY,
            boolean amIScarabTarget,
            int allyCentroidX,
            int allyCentroidY,
            int unitId,
            double stepPx) {
        double dx;
        double dy;
        if (amIScarabTarget) {
            double ax = myX - allyCentroidX;
            double ay = myY - allyCentroidY;
            double aLen = Math.hypot(ax, ay);
            if (aLen > 1e-6) {
                ax /= aLen;
                ay /= aLen;
            }
            double sx = myX - scarabX;
            double sy = myY - scarabY;
            double sLen = Math.hypot(sx, sy);
            if (sLen > 1e-6) {
                sx /= sLen;
                sy /= sLen;
            }
            dx = ax * 0.65 + sx * 0.35;
            dy = ay * 0.65 + sy * 0.35;
        } else {
            dx = myX - impactX;
            dy = myY - impactY;
        }
        double len = Math.hypot(dx, dy);
        double minLen = amIScarabTarget ? 0.05 : 4.0;
        if (len < minLen) {
            double angle = (Math.abs(unitId) % 8) * (Math.PI / 4.0);
            dx = Math.cos(angle);
            dy = Math.sin(angle);
            len = 1.0;
        }
        double step = Math.max(64.0, stepPx);
        return new int[]{
                (int) Math.round(myX + (dx / len) * step),
                (int) Math.round(myY + (dy / len) * step)
        };
    }

    /**
     * Checks whether a unit type is organic (vulnerable to Irradiate splash), with explicit fallback
     * for standalone unit tests without native BWAPI metadata initialization.
     */
    public static boolean isOrganicUnitType(UnitType type) {
        if (type == null || type == UnitType.None || type == UnitType.Unknown) return false;
        if (type.isOrganic()) return true;
        return type == UnitType.Terran_Marine
                || type == UnitType.Terran_Firebat
                || type == UnitType.Terran_Medic
                || type == UnitType.Terran_Ghost
                || type == UnitType.Terran_SCV
                || type == UnitType.Protoss_Zealot
                || type == UnitType.Protoss_High_Templar
                || type == UnitType.Protoss_Dark_Templar
                || type == UnitType.Protoss_Dark_Archon
                || type == UnitType.Zerg_Drone
                || type == UnitType.Zerg_Zergling
                || type == UnitType.Zerg_Hydralisk
                || type == UnitType.Zerg_Lurker
                || type == UnitType.Zerg_Mutalisk
                || type == UnitType.Zerg_Scourge
                || type == UnitType.Zerg_Queen
                || type == UnitType.Zerg_Defiler
                || type == UnitType.Zerg_Ultralisk
                || type == UnitType.Zerg_Guardian
                || type == UnitType.Zerg_Devourer
                || type == UnitType.Zerg_Overlord;
    }

    /**
     * Decides micro for an irradiated friendly unit: rush into nearby enemy organic clusters when
     * the path does not cross our own organic allies; otherwise isolate cleanly away from friendly organics.
     */
    public static IrradiateAction decideIrradiatedUnitAction(
            boolean isIrradiated,
            boolean hasNearbyEnemyOrganic,
            double distToEnemyOrganicPx,
            boolean pathPassesNearFriendlyOrganic,
            boolean hasFriendlyOrganicNearby) {
        if (!isIrradiated) return IrradiateAction.NONE;
        if (hasNearbyEnemyOrganic && distToEnemyOrganicPx <= IRRADIATE_RUSH_ENEMY_RANGE_PX
                && !pathPassesNearFriendlyOrganic) {
            return IrradiateAction.RUSH_ENEMY_ORGANIC;
        }
        if (hasFriendlyOrganicNearby) {
            return IrradiateAction.ISOLATE_FROM_ALLIES;
        }
        return IrradiateAction.NONE;
    }

    /**
     * Computes an isolation destination stepping radially away from the nearby friendly organic centroid.
     */
    public static int[] computeIrradiateIsolatePos(
            int myX,
            int myY,
            int allyOrganicCentroidX,
            int allyOrganicCentroidY,
            int unitId,
            double stepPx) {
        double dx = myX - allyOrganicCentroidX;
        double dy = myY - allyOrganicCentroidY;
        double len = Math.hypot(dx, dy);
        if (len < 4.0) {
            double angle = (Math.abs(unitId) % 8) * (Math.PI / 4.0);
            dx = Math.cos(angle);
            dy = Math.sin(angle);
            len = 1.0;
        }
        double step = Math.max(80.0, stepPx);
        return new int[]{
                (int) Math.round(myX + (dx / len) * step),
                (int) Math.round(myY + (dy / len) * step)
        };
    }

    /**
     * Returns true when a position is significantly closer to our home base than our Bunker
     * (by more than 64px), indicating an enemy or defender behind the Bunker line.
     */
    public static boolean isPositionBehindBunker(double posToHomePx, double bunkerToHomePx) {
        return posToHomePx + 64.0 < bunkerToHomePx;
    }
}
