package ecgberht;

import ecgberht.BehaviourTrees.Repair.CheckBuildingFlames;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class RepairLogicTest {

    @Test
    void concurrentRepairCapAndResourceChecks_protectEconomyAndPreventZeroGasStalls() {
        assertEquals(2, CheckBuildingFlames.computeMaxConcurrentRepairers(6, false));
        assertEquals(5, CheckBuildingFlames.computeMaxConcurrentRepairers(15, false));
        assertEquals(7, CheckBuildingFlames.computeMaxConcurrentRepairers(15, true));
        assertEquals(8, CheckBuildingFlames.computeMaxConcurrentRepairers(50, false));
        assertEquals(10, CheckBuildingFlames.computeMaxConcurrentRepairers(50, true));

        assertFalse(CheckBuildingFlames.hasEnoughResourcesForRepair(4, 100, true, true));
        assertTrue(CheckBuildingFlames.hasEnoughResourcesForRepair(5, 0, false, false));
        assertFalse(CheckBuildingFlames.hasEnoughResourcesForRepair(5, 0, true, false));
        assertTrue(CheckBuildingFlames.hasEnoughResourcesForRepair(5, 0, true, true));
        assertTrue(CheckBuildingFlames.hasEnoughResourcesForRepair(5, 10, true, false));
    }

    @Test
    void turretScalingAndZeroMineralBunkerRelease_workCleanly() {
        assertEquals(0, CheckBuildingFlames.computeTurretRepairersForThreats(200, 200, false, 0, 0));
        assertEquals(1, CheckBuildingFlames.computeTurretRepairersForThreats(180, 200, false, 0, 0));
        assertEquals(2, CheckBuildingFlames.computeTurretRepairersForThreats(180, 200, true, 2, 0));
        assertEquals(3, CheckBuildingFlames.computeTurretRepairersForThreats(200, 200, true, 5, 0));
        assertEquals(4, CheckBuildingFlames.computeTurretRepairersForThreats(200, 200, true, 8, 0));
        assertEquals(4, CheckBuildingFlames.computeTurretRepairersForThreats(200, 200, false, 0, 1));

        assertFalse(CheckBuildingFlames.shouldReleaseExcessBunkerRepairerAtZeroMinerals(0, true, 100, 4));
        assertFalse(CheckBuildingFlames.shouldReleaseExcessBunkerRepairerAtZeroMinerals(5, true, 100, 0));
        assertTrue(CheckBuildingFlames.shouldReleaseExcessBunkerRepairerAtZeroMinerals(0, true, 40, 0));
    }

    @Test
    void waitingNextToAnUndamagedBunkerDoesNotCountAsStuck() {
        assertTrue(CheckBuildingFlames.shouldResetStuckTimer(false, false));
        assertTrue(CheckBuildingFlames.shouldResetStuckTimer(true, true));
        assertFalse(CheckBuildingFlames.shouldResetStuckTimer(true, false));
    }

    @Test
    void bunkerRepairersStayForLateMassZealotAttack() {
        // One recent attack came at 05:54
        assertTrue(CheckBuildingFlames.shouldPrePositionBunkerRepair(true, false, 24 * 354));
        assertFalse(CheckBuildingFlames.shouldPrePositionBunkerRepair(true, true, 24 * 354));
        assertFalse(CheckBuildingFlames.shouldPrePositionBunkerRepair(true, false, 24 * 451));
        assertFalse(CheckBuildingFlames.shouldPrePositionBunkerRepair(false, false, 24 * 200));
    }
}
