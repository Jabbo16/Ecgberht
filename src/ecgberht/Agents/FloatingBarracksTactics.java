package ecgberht.Agents;

/**
 * Pure, unit-testable tactical decision engine for a floating Barracks spotter/scout in Mech strategies.
 * Provides high-ground vision for Siege Tanks, scouts enemy expansions safely via ThreatMap,
 * and retreats home for SCV repair when damaged.
 */
public class FloatingBarracksTactics {

    public static final int LOW_HP_RETREAT_THRESHOLD = 420;      // 42% of 1000 HP
    public static final int REPAIRED_RESUME_THRESHOLD = 850;     // 85% of 1000 HP
    public static final int WALL_LIFT_MIN_FRAME = 24 * 60 * 5;   // 5:00 minimum before lifting a wall piece

    public enum FloatingAction {
        LIFT_OFF,
        RETREAT_REPAIR,
        EVADE_AA,
        SPOT_FOR_TANKS,
        SCOUT_ENEMY,
        HOLD_HOME
    }

    public static class LiftContext {
        public String stratName = "";
        public int frameCount = 0;
        public boolean enemyIsRushing = false;
        public boolean globalDefense = false;
        public int completedFactories = 0;
        public int tankCount = 0;
        public int marineCount = 0;
        public boolean barracksCompleted = true;
        public boolean barracksTraining = false;
        public boolean barracksFlying = false;
        public boolean isWallPiece = false;
        public boolean alreadyHasFloatingBarracks = false;
    }

    public static class FloatingContext {
        public boolean isFlying = true;
        public int hp = 1000;
        public boolean retreatingForRepair = false;
        public double currentTileAirThreat = 0.0;
        public boolean hasTankPushToSpot = false;
        public boolean hasScoutTarget = false;
    }

    public static boolean isMechStrategy(String stratName) {
        return "FullMech".equals(stratName) || "MechGreedyFE".equals(stratName);
    }

    /**
     * Determines whether an idle Barracks in a Mech strategy is safe to lift off as a flying spotter.
     */
    public static boolean shouldLiftBarracksForMech(LiftContext ctx) {
        if (ctx == null || !isMechStrategy(ctx.stratName)) return false;
        if (ctx.alreadyHasFloatingBarracks) return false;
        if (ctx.enemyIsRushing || ctx.globalDefense) return false;
        if (!ctx.barracksCompleted || ctx.barracksTraining || ctx.barracksFlying) return false;

        boolean enoughMechInfra = ctx.completedFactories >= 2
                || (ctx.completedFactories >= 1 && ctx.tankCount >= 2);
        if (!enoughMechInfra) return false;

        if (ctx.isWallPiece && (ctx.frameCount < WALL_LIFT_MIN_FRAME || ctx.tankCount < 2)) {
            return false;
        }
        return true;
    }

    /**
     * Pure tactical decision function for a Floating Barracks agent.
     */
    public static FloatingAction decideAction(FloatingContext ctx) {
        if (!ctx.isFlying) {
            return FloatingAction.LIFT_OFF;
        }

        // 1. Repair hysteresis: survive with 1000 HP buffer and get repaired cleanly at base
        if (ctx.retreatingForRepair) {
            if (ctx.hp < REPAIRED_RESUME_THRESHOLD) {
                return FloatingAction.RETREAT_REPAIR;
            }
        } else if (ctx.hp <= LOW_HP_RETREAT_THRESHOLD) {
            return FloatingAction.RETREAT_REPAIR;
        }

        // 2. Evade lethal concentrated AA (Goliaths/Dragoons/Turrets/Hydras)
        if (ctx.currentTileAirThreat >= 24.0 || (ctx.currentTileAirThreat >= 16.0 && ctx.hp < 750)) {
            return FloatingAction.EVADE_AA;
        }

        // 3. Primary value in Mech: spot high-ground & range-12 targets for advancing Siege Tanks
        if (ctx.hasTankPushToSpot) {
            return FloatingAction.SPOT_FOR_TANKS;
        }

        // 4. Secondary value: scout enemy bases / expansions while army is at home
        if (ctx.hasScoutTarget) {
            return FloatingAction.SCOUT_ENEMY;
        }

        return FloatingAction.HOLD_HOME;
    }
}
