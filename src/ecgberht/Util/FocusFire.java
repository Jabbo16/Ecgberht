package ecgberht.Util;

import org.openbw.bwapi4j.type.DamageType;
import org.openbw.bwapi4j.type.UnitSizeType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.WeaponType;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-frame soft-overkill focus-fire tracker shared across Squads (Marines, Goliaths, Tanks, Firebats)
 * and VultureAgent raid packs. Concentrates enough fire to eliminate high-priority targets quickly
 * (constructing workers, Scourge, casters) while redirecting excess shots once reserved incoming damage
 * crosses the soft-overkill threshold ({@code hp + shields - reservedDamage <= -10}).
 */
public class FocusFire {

    public static final int SOFT_OVERKILL_THRESHOLD = -10;
    public static final int OVERKILL_HARD_PENALTY = 900;
    public static final int OVERKILL_SOFT_PENALTY = 420;
    public static final int LETHAL_FINISH_BONUS = 140;
    public static final int FOCUS_CONCENTRATION_BONUS = 65;
    // Above FOCUS_CONCENTRATION_BONUS, below LETHAL_FINISH_BONUS and one priority level (160)
    public static final int CURRENT_TARGET_BONUS = 96;

    private static int trackedFrame = -1;
    private static final Map<Integer, Integer> reservedDamageByEnemyId = new HashMap<>();

    public static void resetStaticState() {
        trackedFrame = -1;
        reservedDamageByEnemyId.clear();
    }

    private static void ensureFrame(int currentFrame) {
        if (currentFrame != trackedFrame) {
            reservedDamageByEnemyId.clear();
            trackedFrame = currentFrame;
        }
    }

    public static int getReservedDamage(int enemyUnitId, int currentFrame) {
        ensureFrame(currentFrame);
        return reservedDamageByEnemyId.getOrDefault(enemyUnitId, 0);
    }

    public static void reserveDamage(int enemyUnitId, int damage, int currentFrame) {
        if (enemyUnitId < 0 || damage <= 0) return;
        ensureFrame(currentFrame);
        reservedDamageByEnemyId.put(enemyUnitId, reservedDamageByEnemyId.getOrDefault(enemyUnitId, 0) + damage);
    }

    public static int computeRemainingEffectiveHp(int hp, int shields, int reservedDamage) {
        return Math.max(0, hp) + Math.max(0, shields) - Math.max(0, reservedDamage);
    }

    public static boolean isSoftOverkilled(int hp, int shields, int reservedDamage) {
        return computeRemainingEffectiveHp(hp, shields, reservedDamage) <= SOFT_OVERKILL_THRESHOLD;
    }

    /**
     * Estimates effective single-volley damage of {@code attackerType} against {@code targetType},
     * accounting for Explosive / Concussive damage modifiers vs target size.
     */
    public static int estimateShotDamage(UnitType attackerType, UnitType targetType, boolean targetFlying) {
        if (attackerType == null || targetType == null) return 6;
        UnitSizeType size = resolveTargetSize(targetType);
        if (attackerType == UnitType.Terran_Siege_Tank_Siege_Mode) {
            return scaleByDamageType(70, DamageType.Explosive, size);
        }
        if (attackerType == UnitType.Terran_Siege_Tank_Tank_Mode) {
            return scaleByDamageType(30, DamageType.Explosive, size);
        }
        if (attackerType == UnitType.Terran_Marine) {
            return 6;
        }
        if (attackerType == UnitType.Terran_Goliath) {
            return targetFlying ? scaleByDamageType(20, DamageType.Explosive, size) : 12;
        }
        if (attackerType == UnitType.Terran_Vulture) {
            return scaleByDamageType(20, DamageType.Concussive, size);
        }
        if (attackerType == UnitType.Terran_Firebat) {
            return scaleByDamageType(16, DamageType.Concussive, size);
        }
        if (attackerType == UnitType.Terran_Wraith) {
            return targetFlying ? scaleByDamageType(20, DamageType.Explosive, size) : 8;
        }
        if (attackerType == UnitType.Terran_Valkyrie) {
            return scaleByDamageType(24, DamageType.Explosive, size);
        }
        if (attackerType == UnitType.Terran_Battlecruiser) {
            return 25;
        }
        if (attackerType == UnitType.Terran_Ghost) {
            return scaleByDamageType(10, DamageType.Concussive, size);
        }
        WeaponType weapon = targetFlying ? attackerType.airWeapon() : attackerType.groundWeapon();
        if (weapon == null || weapon == WeaponType.None) return 6;
        return scaleByDamageType(weapon.damageAmount(), weapon.damageType(), size);
    }

    private static UnitSizeType resolveTargetSize(UnitType type) {
        UnitSizeType raw = type.size();
        if (raw != null && raw != UnitSizeType.Unknown && raw != UnitSizeType.None) {
            return raw;
        }
        // Fallback table for standalone unit tests without native BWAPI UnitType metadata init
        if (type == UnitType.Terran_SCV || type == UnitType.Protoss_Probe || type == UnitType.Zerg_Drone
                || type == UnitType.Terran_Marine || type == UnitType.Terran_Firebat || type == UnitType.Terran_Medic
                || type == UnitType.Terran_Ghost || type == UnitType.Terran_Vulture_Spider_Mine
                || type == UnitType.Protoss_Zealot || type == UnitType.Protoss_Dark_Templar
                || type == UnitType.Protoss_High_Templar || type == UnitType.Protoss_Observer
                || type == UnitType.Zerg_Zergling || type == UnitType.Zerg_Mutalisk || type == UnitType.Zerg_Scourge) {
            return UnitSizeType.Small;
        }
        if (type == UnitType.Terran_Vulture || type == UnitType.Protoss_Corsair
                || type == UnitType.Zerg_Hydralisk || type == UnitType.Zerg_Lurker
                || type == UnitType.Zerg_Defiler || type == UnitType.Zerg_Queen) {
            return UnitSizeType.Medium;
        }
        return UnitSizeType.Large;
    }

    static int scaleByDamageType(int baseDamage, DamageType damageType, UnitSizeType targetSize) {
        if (baseDamage <= 0) return 1;
        if (damageType == DamageType.Explosive) {
            if (targetSize == UnitSizeType.Small) return Math.max(1, baseDamage / 2);
            if (targetSize == UnitSizeType.Medium) return Math.max(1, (baseDamage * 3) / 4);
        } else if (damageType == DamageType.Concussive) {
            if (targetSize == UnitSizeType.Medium) return Math.max(1, baseDamage / 2);
            if (targetSize == UnitSizeType.Large) return Math.max(1, baseDamage / 4);
        }
        return baseDamage;
    }

    /**
     * Adjusts a ranged target's integer priority score for soft-overkill avoidance and focus-fire
     * concentration: rewards finishing off a wounded/focused target, penalizes soft-overkill
     * ({@code remaining <= 0}), and strongly redirects away once {@code remaining <= -10}.
     */
    public static int adjustRangedScoreForFocusFire(
            int baseScore,
            int hp,
            int shields,
            int reservedDamage,
            int myShotDamage) {
        if (reservedDamage <= 0) return baseScore;
        int remaining = computeRemainingEffectiveHp(hp, shields, reservedDamage);
        if (remaining <= SOFT_OVERKILL_THRESHOLD) {
            return baseScore - OVERKILL_HARD_PENALTY;
        }
        if (remaining <= 0) {
            return baseScore - OVERKILL_SOFT_PENALTY;
        }
        if (remaining <= Math.max(1, myShotDamage)) {
            return baseScore + LETHAL_FINISH_BONUS;
        }
        return baseScore + FOCUS_CONCENTRATION_BONUS;
    }

    /**
     * Adjusts a Vulture's Concussive target score (double scale) for soft-overkill avoidance so a
     * Vulture raid pack kills multiple workers per volley instead of overkilling 1 Probe with 4 shots.
     */
    public static double adjustVultureScoreForFocusFire(
            double baseScore,
            int hp,
            int shields,
            int reservedDamage,
            int myShotDamage) {
        if (reservedDamage <= 0 || baseScore <= 0.0) return baseScore;
        int remaining = computeRemainingEffectiveHp(hp, shields, reservedDamage);
        if (remaining <= SOFT_OVERKILL_THRESHOLD) {
            return baseScore * 0.15;
        }
        if (remaining <= 0) {
            return baseScore * 0.35;
        }
        if (remaining <= Math.max(1, myShotDamage)) {
            return baseScore * 1.25;
        }
        return baseScore * 1.10;
    }

    private static boolean isWorkerType(UnitType type) {
        return type == UnitType.Terran_SCV
                || type == UnitType.Protoss_Probe
                || type == UnitType.Zerg_Drone
                || type.isWorker();
    }

    /**
     * Returns priority boost for high-leverage targets: constructing/repairing workers,
     * Scourge, and enemy spellcasters.
     */
    public static int getPriorityBoost(
            UnitType targetType,
            boolean isWorkerConstructingOrRepairing,
            boolean targetDetected) {
        if (targetType == null) return 0;
        if (isWorkerType(targetType) && isWorkerConstructingOrRepairing) {
            return 3;
        }
        if (targetType == UnitType.Zerg_Scourge) {
            return 2;
        }
        if (targetType == UnitType.Protoss_High_Templar
                || targetType == UnitType.Zerg_Defiler
                || targetType == UnitType.Protoss_Dark_Archon
                || targetType == UnitType.Zerg_Queen
                || targetType == UnitType.Protoss_Arbiter
                || targetType == UnitType.Terran_Science_Vessel) {
            return targetDetected ? 2 : 0;
        }
        return 0;
    }
}
