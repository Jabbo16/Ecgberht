package ecgberht.Agents;

import org.openbw.bwapi4j.type.UnitType;

/**
 * Pure, unit-testable tactical decision engine for Wraith harassment agents.
 * Handles anti-air avoidance, mineral-line target selection, cloak hysteresis,
 * and low-HP survival retreat.
 */
public class WraithTactics {

    public static final int CLOAK_MIN_ENERGY_TO_ACTIVATE = 35;
    public static final int CLOAK_LOW_ENERGY_RETREAT = 15;
    public static final int CLOAK_MIN_HOLD_FRAMES = 48; // ~2 seconds minimum cloak hold
    public static final int LOW_HP_RETREAT_THRESHOLD = 42; // 35% of 120 HP
    public static final int REPAIRED_RESUME_THRESHOLD = 84; // 70% of 120 HP

    public enum WraithAction {
        RETREAT_REPAIR,
        CLOAK,
        DECLOAK,
        DODGE_AA,
        ATTACK_TARGET,
        NAVIGATE_SAFE_PATH,
        SUPPORT_SQUAD
    }

    public static class WraithDecisionContext {
        public int frameCount = 0;
        public int hp = 120;
        public int energy = 50;
        public boolean retreatingForRepair = false;
        public boolean allowRepairRetreat = true;
        public boolean cloakResearched = false;
        public boolean isCloaked = false;
        public boolean isDetected = false;
        public boolean inDetectorGrid = false;
        public int lastCloakFrame = -1000;

        public double currentTileAirThreat = 0.0;
        public boolean hasNonDetectorAirThreatNearby = false;
        public boolean aaThreatActivelyEngaging = true;
        public boolean hasStaticAirDefenseNearby = false;
        public boolean canWinLocalAirFight = false;
        public boolean attackedByAirThreat = false;
        public boolean hasValidTarget = false;
        public boolean targetInWeaponRange = false;
        public double targetTileAirThreat = 0.0;
        public boolean targetIsHighValue = false; // worker, overlord, shuttle, dropship, tank, caster
        public boolean weaponReady = true;
        public boolean hasSafeRaidPath = false;
        public int nearbyAlliedWraiths = 1;
        public boolean supportingWinningSquad = false;
        public boolean canWinMixedFight = false;
        public boolean hasActiveSquadToSupport = false;
    }

    public static boolean canCommitToWinningFight(
            boolean supportingWinningSquad,
            boolean canWinMixedFight,
            boolean hasStaticAirDefenseNearby,
            int hp,
            int nearbyAlliedWraiths) {
        return hp > LOW_HP_RETREAT_THRESHOLD
                && (supportingWinningSquad
                        || (canWinMixedFight && (!hasStaticAirDefenseNearby || nearbyAlliedWraiths >= 4)));
    }

    /**
     * Pure tactical decision function for a Wraith.
     */
    public static WraithAction decideAction(WraithDecisionContext ctx) {
        boolean safelyCloaked = ctx.isCloaked
                && !ctx.isDetected
                && !ctx.inDetectorGrid
                && ctx.energy > CLOAK_LOW_ENERGY_RETREAT;

        boolean commitFight = canCommitToWinningFight(
                ctx.supportingWinningSquad,
                ctx.canWinMixedFight,
                ctx.hasStaticAirDefenseNearby,
                ctx.hp,
                ctx.nearbyAlliedWraiths);

        // 1. Low-HP survival retreat to friendly base for SCV repair
        if (ctx.allowRepairRetreat) {
            if (ctx.retreatingForRepair) {
                if (ctx.hp < REPAIRED_RESUME_THRESHOLD) {
                    return WraithAction.RETREAT_REPAIR;
                }
            } else if (ctx.hp <= LOW_HP_RETREAT_THRESHOLD && (ctx.currentTileAirThreat > 0.0 || ctx.isDetected)) {
                return WraithAction.RETREAT_REPAIR;
            }
        }

        // 2. Cloak management: activate cloak when facing non-detector AA (Marines/Hydras/Dragoons/Mutas/Scourge)
        //    with sufficient energy. Note: in BWAPI unit.isDetected() is always TRUE while uncloaked,
        //    so before cloaking we check !ctx.inDetectorGrid (actual enemy detector coverage), NOT !ctx.isDetected!
        if (!ctx.isCloaked
                && ctx.cloakResearched
                && !ctx.inDetectorGrid
                && ctx.energy >= CLOAK_MIN_ENERGY_TO_ACTIVATE
                && (ctx.hasNonDetectorAirThreatNearby || ctx.currentTileAirThreat > 0.0 || ctx.attackedByAirThreat)
                && (ctx.hasValidTarget || ctx.currentTileAirThreat >= 6.0 || ctx.attackedByAirThreat)) {
            return WraithAction.CLOAK;
        }

        // Decloak if revealed by a detector, or if safely out of all threat after hold hysteresis
        if (ctx.isCloaked) {
            boolean holdElapsed = (ctx.frameCount - ctx.lastCloakFrame) >= CLOAK_MIN_HOLD_FRAMES;
            if (ctx.isDetected || ctx.inDetectorGrid) {
                return WraithAction.DECLOAK;
            }
            if (holdElapsed && ctx.currentTileAirThreat <= 0.0 && !ctx.hasNonDetectorAirThreatNearby) {
                return WraithAction.DECLOAK;
            }
            // Running out of cloak energy while surrounded by anti-air -> disengage BEFORE decloaking!
            if (ctx.energy <= CLOAK_LOW_ENERGY_RETREAT && (ctx.currentTileAirThreat > 0.0 || ctx.hasNonDetectorAirThreatNearby)) {
                return WraithAction.DODGE_AA;
            }
        }

        // 3. Anti-air self-defense vs evasion when NOT safely cloaked (light-air hit-and-run pattern)
        if (!safelyCloaked) {
            if (commitFight && ctx.hasValidTarget) {
                if (ctx.weaponReady) {
                    return WraithAction.ATTACK_TARGET;
                }
                if (!ctx.supportingWinningSquad && ctx.currentTileAirThreat >= 22.0) {
                    return WraithAction.DODGE_AA;
                }
                return WraithAction.ATTACK_TARGET;
            }
            boolean canFightBack = !ctx.hasStaticAirDefenseNearby
                    && ctx.hasValidTarget
                    && ctx.hp > LOW_HP_RETREAT_THRESHOLD
                    && (ctx.canWinLocalAirFight || ctx.attackedByAirThreat);
            if (canFightBack) {
                if (ctx.weaponReady) {
                    return WraithAction.ATTACK_TARGET;
                }
                if (ctx.aaThreatActivelyEngaging || ctx.currentTileAirThreat > 0.0) {
                    return WraithAction.DODGE_AA;
                }
            }
            // Otherwise fleeing is better (static AA, outnumbered/losing sim, or low HP): dodge unless safe snipe
            if (ctx.currentTileAirThreat >= 12.0) {
                if (ctx.hasValidTarget && ctx.targetInWeaponRange && ctx.weaponReady
                        && ctx.targetIsHighValue && ctx.currentTileAirThreat < 20.0 && ctx.hp > 70) {
                    return WraithAction.ATTACK_TARGET;
                }
                return WraithAction.DODGE_AA;
            }
            if (ctx.currentTileAirThreat > 0.0 && !ctx.weaponReady && ctx.aaThreatActivelyEngaging) {
                return WraithAction.DODGE_AA;
            }
        }

        // 4. Attack safe high-priority target (or any target over non-detector AA while safely cloaked!)
        if (ctx.hasValidTarget) {
            boolean selfDefenseEngage = !ctx.hasStaticAirDefenseNearby
                    && ctx.hp > LOW_HP_RETREAT_THRESHOLD
                    && (ctx.canWinLocalAirFight || ctx.attackedByAirThreat);
            // Allow healthy uncloaked Wraiths to engage a single medium AA unit or winable air fight
            boolean targetSafe = safelyCloaked || selfDefenseEngage || commitFight || ctx.targetTileAirThreat < 12.0
                    || (ctx.targetTileAirThreat <= 12.0 && ctx.hp > 70);
            if (targetSafe) {
                if (ctx.targetInWeaponRange || !ctx.hasSafeRaidPath) {
                    return WraithAction.ATTACK_TARGET;
                }
                // Move along safe path toward target if target itself is safe
                return WraithAction.ATTACK_TARGET;
            }
            // Target is under heavy AA and we are not safely cloaked -> skirt around instead of diving in
            if (ctx.currentTileAirThreat > 0.0) {
                return WraithAction.DODGE_AA;
            }
        }

        // 5. Navigate along ThreatMap A* safe path to best enemy mineral line (or support active squad)
        if (!ctx.hasSafeRaidPath && ctx.hasActiveSquadToSupport) {
            return WraithAction.SUPPORT_SQUAD;
        }
        return WraithAction.NAVIGATE_SAFE_PATH;
    }

    /**
     * Scores an enemy base as a Wraith harassment target.
     * Prefers lightly-defended mineral lines over heavily turreted bases.
     */
    public static double scoreHarassBase(
            int estimatedWorkers,
            double mineralLineAirThreat,
            double pathAirThreat,
            double distancePx,
            boolean safelyCloaked,
            boolean mineralLineDetected) {
        double value = Math.max(3, estimatedWorkers) * 25.0;
        double effectiveMineralThreat = (safelyCloaked && !mineralLineDetected) ? 0.0 : mineralLineAirThreat;
        double effectivePathThreat = safelyCloaked ? pathAirThreat * 0.25 : pathAirThreat;
        return value - effectiveMineralThreat * 14.0 - effectivePathThreat * 4.0 - distancePx * 0.025;
    }

    /**
     * Scores an individual target for a Wraith, strongly prioritizing uncovered workers
     * and high-value utility/tech targets while penalizing anti-air coverage.
     */
    public static double scoreWraithTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            int weaponRangePx,
            double targetTileAirThreat,
            boolean targetTileDetected,
            boolean safelyCloaked) {
        return scoreWraithTarget(type, health, maxHealth, distancePx, weaponRangePx,
                targetTileAirThreat, targetTileDetected, safelyCloaked, false);
    }

    /**
     * Scores an individual target for a Wraith, strongly prioritizing uncovered workers
     * and high-value utility/tech targets while penalizing anti-air coverage.
     * When {@code enRouteToMineralRaid} is true, low-value distractions (buildings, Zealots, Zerglings)
     * are rejected so Wraiths reach enemy mineral lines directly instead of stopping en route.
     */
    public static double scoreWraithTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            int weaponRangePx,
            double targetTileAirThreat,
            boolean targetTileDetected,
            boolean safelyCloaked,
            boolean enRouteToMineralRaid) {
        return scoreWraithTarget(type, health, maxHealth, distancePx, weaponRangePx,
                targetTileAirThreat, targetTileDetected, safelyCloaked, enRouteToMineralRaid, false, 1);
    }

    public static double scoreWraithTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            int weaponRangePx,
            double targetTileAirThreat,
            boolean targetTileDetected,
            boolean safelyCloaked,
            boolean enRouteToMineralRaid,
            boolean cloakResearched,
            int alliedWraithCount) {
        return scoreWraithTarget(type, health, maxHealth, distancePx, weaponRangePx,
                targetTileAirThreat, targetTileDetected, safelyCloaked, enRouteToMineralRaid,
                cloakResearched, alliedWraithCount, false, false);
    }

    public static double scoreWraithTarget(
            UnitType type,
            int health,
            int maxHealth,
            double distancePx,
            int weaponRangePx,
            double targetTileAirThreat,
            boolean targetTileDetected,
            boolean safelyCloaked,
            boolean enRouteToMineralRaid,
            boolean cloakResearched,
            int alliedWraithCount,
            boolean supportingSquad,
            boolean canWinFight) {
        if (type == null || type == UnitType.None) return -1e9;
        double baseValue = getTargetBaseValue(type, cloakResearched, alliedWraithCount);
        if (baseValue <= 0.0) return -1e9;

        boolean squadOrWinnableFight = supportingSquad || canWinFight;
        if (enRouteToMineralRaid && !squadOrWinnableFight
                && !isHighValueHarassType(type) && !type.isFlyer()) {
            return -25.0; // skip low-value ground/building distractions while flying to enemy minerals
        }

        int safeHp = Math.max(1, health);
        int safeMaxHp = Math.max(safeHp, maxHealth);
        // Prefer low-HP units for quick kills (capped to avoid extreme spikes)
        double killBonus = Math.min(2.5, (double) safeMaxHp / safeHp);
        double rangeFactor = distancePx <= weaponRangePx ? 1.45 : Math.max(0.5, 1.15 - distancePx / 900.0);

        double effectiveThreat = (safelyCloaked && !targetTileDetected) ? 0.0 : targetTileAirThreat;
        double threatMultiplier = squadOrWinnableFight ? 0.6 : 1.8;
        double score = baseValue * killBonus * rangeFactor - effectiveThreat * threatMultiplier;

        if (squadOrWinnableFight) {
            score += getSquadCombatTargetBoost(type);
        }

        // Heavily reject targets sitting under turrets/cannons/spores when not safely cloaked
        boolean allowModerateStaticAA = squadOrWinnableFight
                && (supportingSquad || alliedWraithCount >= 4)
                && targetTileAirThreat < 32.0;
        if (!safelyCloaked && targetTileAirThreat >= 18.0 && !allowModerateStaticAA) {
            score -= 40.0;
        }
        return score;
    }

    private static double getSquadCombatTargetBoost(UnitType type) {
        if (type == UnitType.Protoss_Reaver || type == UnitType.Protoss_High_Templar
                || type == UnitType.Protoss_Shuttle || type == UnitType.Protoss_Carrier
                || type == UnitType.Protoss_Arbiter || type == UnitType.Zerg_Mutalisk
                || type == UnitType.Zerg_Guardian || type == UnitType.Terran_Siege_Tank_Siege_Mode
                || type == UnitType.Terran_Siege_Tank_Tank_Mode || type == UnitType.Zerg_Lurker
                || type == UnitType.Terran_Wraith) {
            return 14.0;
        }
        if (type == UnitType.Protoss_Dragoon || type == UnitType.Zerg_Hydralisk
                || type == UnitType.Terran_Marine || type == UnitType.Terran_Goliath) {
            return 8.0;
        }
        return 0.0;
    }

    /**
     * Selects the safest mineral-line flank point among candidate positions around a base.
     */
    public static int selectBestRaidPointIndex(
            double[] pointAirThreats,
            boolean[] pointDetected,
            double[] pointDistances,
            boolean safelyCloaked) {
        if (pointAirThreats == null || pointAirThreats.length == 0) return -1;
        int bestIdx = 0;
        double bestScore = -Double.MAX_VALUE;
        for (int i = 0; i < pointAirThreats.length; i++) {
            boolean det = pointDetected != null && i < pointDetected.length && pointDetected[i];
            double dist = pointDistances != null && i < pointDistances.length ? pointDistances[i] : 0.0;
            double effThreat = (safelyCloaked && !det) ? 0.0 : pointAirThreats[i];
            double score = -effThreat * 16.0 - dist * 0.02;
            if (score > bestScore) {
                bestScore = score;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    /**
     * Scores an isolated enemy Overlord as a low-risk Wraith hunting target in TvZ.
     * Wraiths deal full 20 explosive air damage vs Overlords (2.5x ground damage), supply-blocking
     * Zerg and clearing mobile detectors before cloaking into mineral lines.
     */
    public static double scoreOverlordHuntTarget(
            double distancePx,
            double airThreat,
            boolean cloakResearched,
            int alliedWraithCount) {
        if (airThreat >= 10.0) return -1e9;
        double base = cloakResearched ? 125.0 : 95.0;
        if (alliedWraithCount >= 2) base += 25.0;
        return base - airThreat * 12.0 - distancePx * 0.03;
    }

    /**
     * Angle-gated shooting check for fast flyers:
     * avoids braking in place to rotate when a Wraith can stay at speed to align its heading.
     */
    public static boolean isHeadingAlignedForAirShot(double currentAngleRad, double dx, double dy, double distancePx) {
        if (distancePx <= 48.0) return true;
        double targetAngle = Math.atan2(dy, dx);
        double diff = Math.abs(targetAngle - currentAngleRad);
        while (diff > Math.PI) diff = Math.abs(diff - 2.0 * Math.PI);
        return diff <= 0.35; // ~20 degrees
    }

    public static double getTargetBaseValue(UnitType type) {
        return getTargetBaseValue(type, false, 1);
    }

    public static double getTargetBaseValue(UnitType type, boolean cloakResearched, int alliedWraithCount) {
        if (type == UnitType.Zerg_Scourge) return 34.0; // must snipe Scourge immediately before impact
        if (type == UnitType.Zerg_Overlord) {
            // Prioritize Overlords above Drones when we have Cloak (removes detector!) or 2+ Wraiths (fast snipe)
            return (cloakResearched || alliedWraithCount >= 2) ? 28.0 : 21.0;
        }
        if (type == UnitType.Terran_SCV || type == UnitType.Protoss_Probe || type == UnitType.Zerg_Drone) return 26.0;
        if (type == UnitType.Protoss_Shuttle || type == UnitType.Terran_Dropship || type == UnitType.Protoss_Reaver
                || type == UnitType.Protoss_High_Templar || type == UnitType.Zerg_Defiler) return 20.0;
        if (type == UnitType.Terran_Wraith || type == UnitType.Zerg_Mutalisk
                || type == UnitType.Protoss_Corsair || type == UnitType.Terran_Valkyrie) return 18.0;
        if (type == UnitType.Terran_Siege_Tank_Siege_Mode || type == UnitType.Terran_Siege_Tank_Tank_Mode
                || type == UnitType.Zerg_Lurker) return 15.0;
        if (type == UnitType.Protoss_Observer) return 14.0;
        if (type == UnitType.Terran_Medic || type == UnitType.Protoss_Dark_Templar || type == UnitType.Protoss_Zealot
                || type == UnitType.Zerg_Zergling || type == UnitType.Terran_Vulture) return 9.0;
        if (type.isBuilding() && !type.canAttack()) return 2.0;
        return 4.0;
    }

    public static boolean isHighValueHarassType(UnitType type) {
        return getTargetBaseValue(type) >= 15.0;
    }
}
