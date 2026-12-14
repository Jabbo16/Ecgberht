package ecgberht.Util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class FocusFireTest {

    @BeforeEach
    void setUp() {
        FocusFire.resetStaticState();
    }

    @Test
    void frameKeyedReservations_accumulateWithinFrameAndAutoResetNextFrame() {
        FocusFire.reserveDamage(101, 20, 500);
        FocusFire.reserveDamage(101, 20, 500);
        assertEquals(40, FocusFire.getReservedDamage(101, 500));
        assertEquals(0, FocusFire.getReservedDamage(102, 500));

        // Next frame automatically clears stale reservations
        assertEquals(0, FocusFire.getReservedDamage(101, 501));
    }

    @Test
    void shotDamageEstimation_accountsForExplosiveAndConcussiveModifiers() {
        assertEquals(6, FocusFire.estimateShotDamage(UnitType.Terran_Marine, UnitType.Zerg_Zergling, false));
        // Goliath air 20 explosive: 100% Large (Carrier/Mutalisk is Small -> 10, Battlecruiser Large -> 20, Corsair Medium -> 15)
        assertEquals(10, FocusFire.estimateShotDamage(UnitType.Terran_Goliath, UnitType.Zerg_Mutalisk, true));
        assertEquals(15, FocusFire.estimateShotDamage(UnitType.Terran_Goliath, UnitType.Protoss_Corsair, true));
        assertEquals(20, FocusFire.estimateShotDamage(UnitType.Terran_Goliath, UnitType.Protoss_Carrier, true));
        // Vulture concussive: 20 vs Small (Probe/Marine), 10 vs Medium (Hydra), 5 vs Large (Dragoon)
        assertEquals(20, FocusFire.estimateShotDamage(UnitType.Terran_Vulture, UnitType.Protoss_Probe, false));
        assertEquals(10, FocusFire.estimateShotDamage(UnitType.Terran_Vulture, UnitType.Zerg_Hydralisk, false));
        assertEquals(5, FocusFire.estimateShotDamage(UnitType.Terran_Vulture, UnitType.Protoss_Dragoon, false));
    }

    @Test
    void softOverkillScoring_focusesToLethalThenRedirectsPastMinusTenThreshold() {
        // Target with 35 HP (Zergling): 5 Marines reserve 30 dmg -> remaining 5 HP <= 6 dmg -> LETHAL FINISH BONUS!
        int finishScore = FocusFire.adjustRangedScoreForFocusFire(1000, 35, 0, 30, 6);
        assertEquals(1000 + FocusFire.LETHAL_FINISH_BONUS, finishScore);

        // Once 36 dmg is reserved (remaining = -1, within soft-overkill band -9..0) -> soft penalty (-420)
        int softOverkillScore = FocusFire.adjustRangedScoreForFocusFire(1000, 35, 0, 36, 6);
        assertEquals(1000 - FocusFire.OVERKILL_SOFT_PENALTY, softOverkillScore);
        assertFalse(FocusFire.isSoftOverkilled(35, 0, 36));

        // Once 48 dmg is reserved (remaining = -13 <= -10) -> hard overkill penalty (-900)!
        assertTrue(FocusFire.isSoftOverkilled(35, 0, 48));
        int hardOverkillScore = FocusFire.adjustRangedScoreForFocusFire(1000, 35, 0, 48, 6);
        assertEquals(1000 - FocusFire.OVERKILL_HARD_PENALTY, hardOverkillScore);

        // Vulture raid pack vs 40 EHP Probes (20 HP + 20 shields):
        // 1st Vulture reserves 20 -> 2nd Vulture gets finish bonus (*1.25) to secure kill!
        // 2nd Vulture reserves 20 (total 40 -> remaining 0) -> 3rd Vulture switches to fresh Probe!
        double probe1After1Shot = FocusFire.adjustVultureScoreForFocusFire(40.0, 20, 20, 20, 20);
        double probe1After2Shots = FocusFire.adjustVultureScoreForFocusFire(40.0, 20, 20, 40, 20);
        double probe2Fresh = 40.0;
        assertTrue(probe1After1Shot > probe2Fresh, "2nd Vulture should finish Probe 1");
        assertTrue(probe2Fresh > probe1After2Shots, "3rd Vulture should switch to Probe 2 instead of overkilling Probe 1");
    }

    @Test
    void priorityBoosts_elevateConstructingWorkersScourgeAndDetectedCasters() {
        assertEquals(3, FocusFire.getPriorityBoost(UnitType.Terran_SCV, true, true));
        assertEquals(0, FocusFire.getPriorityBoost(UnitType.Terran_SCV, false, true));
        assertEquals(2, FocusFire.getPriorityBoost(UnitType.Zerg_Scourge, false, true));
        assertEquals(2, FocusFire.getPriorityBoost(UnitType.Protoss_High_Templar, false, true));
        assertEquals(2, FocusFire.getPriorityBoost(UnitType.Zerg_Defiler, false, true));
        assertEquals(2, FocusFire.getPriorityBoost(UnitType.Zerg_Queen, false, true));
        assertEquals(0, FocusFire.getPriorityBoost(UnitType.Protoss_Arbiter, false, false));
        assertEquals(0, FocusFire.getPriorityBoost(UnitType.Protoss_Zealot, false, true));
    }
}
