package ecgberht.Util;

/**
 * Pure, unit-testable stutter-step kiting and bunker garrison decision logic
 * for ranged bio/mech units (Marines, Goliaths, Firebats, unsieged Tanks).
 */
public class RangedMicro {

    public enum RangedAction {
        WAIT_ATTACK_ANIMATION,
        SHOOT_TARGET,
        KITE_BACK,
        MOVE_CLOSER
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

        // 1. Ready to fire (or need to step into range just in time for cooldown == 0)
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

        // Unsieged Tanks shouldn't kite excessively unless melee is actually closing in
        if (ctx.isTankMode && !enemyTooClose && ctx.distToSquadCenter < 160.0) {
            return RangedAction.SHOOT_TARGET;
        }

        // Always stutter-step back during cooldown against active melee threats (Zealots, Zerglings, DTs)
        if (enemyTooClose) {
            return RangedAction.KITE_BACK;
        }

        // Close distance against sieged tanks, repairing bunker SCVs, or defenseless buildings
        boolean shouldCloseIn = ctx.targetIsSiegedTank
                || ctx.targetIsRepairingBunkerSCV
                || ctx.targetIsNonAttackingBuilding;
        if (shouldCloseIn) {
            return ctx.distToTarget > 32.0 ? RangedAction.MOVE_CLOSER : RangedAction.SHOOT_TARGET;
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
}
