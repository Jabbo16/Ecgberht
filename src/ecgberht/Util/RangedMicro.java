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
        public boolean targetMovingAway = false;
        public boolean hasCloseMeleeThreat = false;
        public double closestMeleeDist = Double.MAX_VALUE;
    }

    /**
     * Pure stutter-step decision function without artificial 10-frame command locks.
     * Fires immediately when weapon is ready; kites smoothly during the entire cooldown window
     * against melee units (Zealots, Zerglings, DTs) and approaching enemies.
     */
    public static RangedAction decideRangedAction(RangedDecisionContext ctx) {
        if (ctx.isAttackFrame || ctx.isStartingAttack) {
            return RangedAction.WAIT_ATTACK_ANIMATION;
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
        boolean targetIsMelee = ctx.targetRange <= 32.0 && ctx.targetTopSpeed > 0.0;
        boolean enemyTooClose = (targetIsMelee && ctx.distToTarget <= ctx.myRange + 32.0)
                || (ctx.hasCloseMeleeThreat && ctx.closestMeleeDist <= 96.0);

        // Unsieged Tanks shouldn't kite excessively unless melee is actually closing in
        if (ctx.isTankMode && !enemyTooClose && ctx.distToSquadCenter < 160.0) {
            return RangedAction.SHOOT_TARGET;
        }

        // Always stutter-step back during cooldown against melee threats (Zealots, Zerglings, DTs)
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

        // Chase fleeing targets during cooldown if near max range
        if (ctx.targetMovingAway && ctx.distToTarget > ctx.myRange - 24.0) {
            return RangedAction.MOVE_CLOSER;
        }

        // Maintain range advantage against shorter-range enemies or kite back from approaching foes
        if (ctx.targetTopSpeed > 0.0 && (ctx.targetRange < ctx.myRange || ctx.distToTarget <= ctx.myRange - 16.0)) {
            return RangedAction.KITE_BACK;
        }

        return RangedAction.SHOOT_TARGET;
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
        if (!hasNaturalChoke) return false;
        if (completedCCs >= 2 || isGoingToExpand) return true;
        if (enemyIsRushing && defendPosIsMainChoke) return false;
        return defendPosIsNaturalChoke || wallNatural || isGreedyOr14CC;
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
}
