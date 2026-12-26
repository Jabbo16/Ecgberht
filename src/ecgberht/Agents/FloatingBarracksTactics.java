package ecgberht.Agents;

/**
 * Pure, unit-testable tactical decision engine for a floating Barracks spotter/scout in Mech strategies.
 * Provides high-ground vision for Siege Tanks, scouts enemy expansions safely via ThreatMap,
 * and retreats home for SCV repair when damaged.
 */
public class FloatingBarracksTactics {

    public static final int LOW_HP_RETREAT_THRESHOLD = 450;      // 45% of 1000 HP
    public static final int REPAIRED_RESUME_THRESHOLD = 880;     // 88% of 1000 HP
    public static final double EVADE_AA_THREAT_THRESHOLD = 11.0; // react to single Dragoon/Hydra/Muta/Wraith (12.0+)
    public static final int WALL_LIFT_MIN_FRAME = 24 * 60 * 5;   // 5:00 minimum before lifting a wall piece

    // Vision & siege geometry constants (pixels)
    public static final int BARRACKS_SIGHT_RANGE_PX = 256;       // 8 tiles
    public static final int SIEGE_TANK_SIGHT_RANGE_PX = 320;     // 10 tiles
    public static final int SIEGE_TANK_FIRE_RANGE_PX = 384;      // 12 tiles
    public static final int SPOT_LEAD_SIEGED_PX = 220;           // 220 + 256 sight = 476px > 384px siege range
    public static final int SPOT_LEAD_ADVANCE_PX = 190;
    public static final int SPOT_LEAD_IDLE_PX = 180;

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
        public boolean nexusBunker = false;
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
        public boolean allowRepairRetreat = true;
        public double currentTileAirThreat = 0.0;
        public double predictiveAirThreat = 0.0;
        public boolean underAttack = false;
        public boolean abortLiftForDefense = false;
        public boolean hasTankPushToSpot = false;
        public boolean hasScoutTarget = false;
    }

    public static boolean isMechStrategy(String stratName) {
        return "FullMech".equals(stratName)
                || "MechGreedyFE".equals(stratName)
                || "SiegeExpand".equals(stratName)
                || "TwoFacVultureTank".equals(stratName)
                || "OneFacFE".equals(stratName)
                || "OneOneOne".equals(stratName);
    }

    /**
     * Determines whether an idle Barracks in a Mech strategy is safe to lift off as a flying spotter.
     */
    public static boolean shouldLiftBarracksForMech(LiftContext ctx) {
        if (ctx == null || !isMechStrategy(ctx.stratName)) return false;
        if (ctx.alreadyHasFloatingBarracks) return false;
        if (ctx.enemyIsRushing || ctx.globalDefense) return false;
        if (!ctx.barracksCompleted || ctx.barracksTraining || ctx.barracksFlying) return false;
        if (ctx.nexusBunker && ctx.marineCount < 4) return false;

        boolean enoughMechInfra = ctx.completedFactories >= 2
                || (ctx.completedFactories >= 1 && ctx.tankCount >= 2);
        if (!enoughMechInfra) return false;

        if (ctx.isWallPiece && (ctx.frameCount < WALL_LIFT_MIN_FRAME || ctx.tankCount < 2)) {
            return false;
        }
        return true;
    }

    /**
     * Scores a Tank squad for Floating Barracks vision priority so active combat/push/defense
     * squads always outrank idle home guards.
     */
    public static int scoreTankSquadForSpotting(int tankCount, boolean hasSieged, boolean isActivePushOrDefense) {
        return tankCount * 10 + (hasSieged ? 15 : 0) + (isActivePushOrDefense ? 30 : 0);
    }

    /**
     * Pure tactical decision function for a Floating Barracks agent.
     */
    public static FloatingAction decideAction(FloatingContext ctx) {
        if (!ctx.isFlying) {
            return ctx.abortLiftForDefense ? FloatingAction.HOLD_HOME : FloatingAction.LIFT_OFF;
        }

        // 1. Repair hysteresis: survive with 1000 HP buffer and get repaired cleanly at base
        if (ctx.allowRepairRetreat) {
            if (ctx.retreatingForRepair) {
                if (ctx.hp < REPAIRED_RESUME_THRESHOLD) {
                    return FloatingAction.RETREAT_REPAIR;
                }
            } else if (ctx.hp <= LOW_HP_RETREAT_THRESHOLD) {
                return FloatingAction.RETREAT_REPAIR;
            }
        }

        // 2. Evade AA proactively using both current tile and predictive lookahead threat
        double effThreat = Math.max(ctx.currentTileAirThreat, ctx.predictiveAirThreat);
        if (effThreat >= EVADE_AA_THREAT_THRESHOLD || (ctx.underAttack && ctx.hp < 850)) {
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

    /**
     * Computes the optimal spotting position for the Floating Barracks ahead of our frontmost
     * Siege Tank anchor so sieged tanks get full 12-tile (384px) & high-ground vision.
     */
    public static int[] computeTankSpotPosition(
            int anchorX,
            int anchorY,
            int aimX,
            int aimY,
            boolean hasSiegedTanks,
            boolean squadRegrouping,
            boolean squadIdle,
            boolean hasFoggedThreat,
            int threatX,
            int threatY,
            double aaThreatAtFront,
            int currentHp) {
        if (squadRegrouping) {
            return new int[]{anchorX, anchorY};
        }

        if (hasFoggedThreat) {
            double dx = threatX - anchorX;
            double dy = threatY - anchorY;
            double dist = Math.hypot(dx, dy);
            if (dist > 1.0) {
                // Place Barracks so the fogged/high-ground target stays inside 256px sight radius
                // with maximum safe stand-off from enemy AA.
                double lead = Math.max(120.0, Math.min(240.0, dist - 208.0));
                if (aaThreatAtFront >= EVADE_AA_THREAT_THRESHOLD && currentHp < 800) {
                    lead = Math.max(96.0, lead - 64.0);
                }
                return new int[]{
                        (int) Math.round(anchorX + (dx / dist) * lead),
                        (int) Math.round(anchorY + (dy / dist) * lead)
                };
            }
        }

        double dx = aimX - anchorX;
        double dy = aimY - anchorY;
        double len = Math.hypot(dx, dy);
        if (len <= 1.0) {
            return new int[]{anchorX, anchorY};
        }
        double lead = hasSiegedTanks
                ? SPOT_LEAD_SIEGED_PX
                : (squadIdle ? SPOT_LEAD_IDLE_PX : SPOT_LEAD_ADVANCE_PX);
        if (aaThreatAtFront >= EVADE_AA_THREAT_THRESHOLD && currentHp < 800) {
            lead = Math.max(80.0, lead - 80.0);
        }
        return new int[]{
                (int) Math.round(anchorX + (dx / len) * lead),
                (int) Math.round(anchorY + (dy / len) * lead)
        };
    }
}
