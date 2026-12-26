package ecgberht.Util;

import bwapi.Order;
import bwapi.UnitType;
import ecgberht.Util.UtilMicro.CommandKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class UtilMicroTest {

    @Test
    void positionCommands_throttleSmallDriftButAllowOrderSwitchAndLargeShift() {
        // Same-frame command is always skipped
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 500, 500,
                CommandKind.MOVE, 100, 900, 900,
                false, false, 0, 0, 6, 48));

        // 1-5 frames later with small formation/kite drift (32px) -> skipped (prevents per-frame spam)
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 500, 500,
                CommandKind.MOVE, 103, 532, 500,
                true, true, 500, 500, 6, 48));

        // Switching from ATTACK_UNIT to MOVE -> allowed immediately on next frame!
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_UNIT, 100, 500, 500,
                CommandKind.MOVE, 101, 436, 500,
                false, false, 0, 0, 6, 48));

        // After cooldown expires, small drift inside tolerance while still executing Move -> skipped
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 500, 500,
                CommandKind.MOVE, 110, 530, 510,
                true, true, 500, 500, 6, 48));

        // After cooldown expires, meaningful destination change (> tolerance) -> allowed
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 500, 500,
                CommandKind.MOVE, 110, 600, 500,
                true, true, 500, 500, 6, 48));

        // Dramatic direction/target override (> 160px) -> allowed even before cooldown expires
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 500, 500,
                CommandKind.MOVE, 102, 700, 500,
                true, true, 500, 500, 6, 48));

        // Moves wait for the latency of the game, whatever it is, but never delay the move after a shot
        assertTrue(UtilMicro.isMovePending(CommandKind.MOVE, 2, 3));
        assertFalse(UtilMicro.isMovePending(CommandKind.MOVE, 3, 3));
        assertTrue(UtilMicro.isMovePending(CommandKind.MOVE, 5, 6));
        assertFalse(UtilMicro.isMovePending(CommandKind.ATTACK_UNIT, 1, 6));

        // 1-frame MOVE <-> ATTACK_POS oscillation (Chris Coxe REGROUP spike) -> blocked for 4 frames
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 3792, 3808,
                CommandKind.ATTACK_POS, 101, 3706, 3136,
                false, false, 0, 0, 14, 84));
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_POS, 100, 3706, 3136,
                CommandKind.MOVE, 102, 3792, 3808,
                false, false, 0, 0, 6, 48));
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.MOVE, 100, 3792, 3808,
                CommandKind.ATTACK_POS, 104, 3706, 3136,
                false, false, 0, 0, 14, 84));

        // Idle Medics hold Order.Medic -> treated as already stopped (stops 160+ Stop spam/Medic)
        assertTrue(UtilMicro.isAlreadyStoppedOrder(Order.Stop));
        assertTrue(UtilMicro.isAlreadyStoppedOrder(Order.PlayerGuard));
        assertTrue(UtilMicro.isAlreadyStoppedOrder(Order.Medic));
        assertFalse(UtilMicro.isAlreadyStoppedOrder(Order.Move));
    }

    @Test
    void repeatedMoves_waitLongerEachTimeUpToTwoSeconds() {
        assertEquals(6, UtilMicro.getRepeatCooldown(6, 0));
        assertEquals(12, UtilMicro.getRepeatCooldown(6, 1));
        assertEquals(48, UtilMicro.getRepeatCooldown(6, 600));
        assertEquals(48, UtilMicro.getRepeatCooldown(14, 2));
    }

    @Test
    void unitCommands_preventLatencySpamAndTargetFlickerWhileAllowingImmediateSwitchWhenTargetDies() {
        // Already targeting same unit -> skip
        assertTrue(UtilMicro.shouldSkipUnitCommand(
                CommandKind.ATTACK_UNIT, 90, 42,
                CommandKind.ATTACK_UNIT, 105, 42,
                true, true, 8, 4));

        // Same unit during latency window even before BWAPI reflects order -> skip
        assertTrue(UtilMicro.shouldSkipUnitCommand(
                CommandKind.ATTACK_UNIT, 100, 42,
                CommandKind.ATTACK_UNIT, 104, 42,
                false, false, 8, 4));

        // Switching from MOVE to ATTACK_UNIT -> allowed immediately on next frame!
        assertFalse(UtilMicro.shouldSkipUnitCommand(
                CommandKind.MOVE, 100, -1,
                CommandKind.ATTACK_UNIT, 101, 42,
                false, false, 8, 4));

        // Rapid 1-frame target flicker while previous target is still alive -> skipped
        assertTrue(UtilMicro.shouldSkipUnitCommand(
                CommandKind.ATTACK_UNIT, 100, 42,
                CommandKind.ATTACK_UNIT, 102, 99,
                false, true, 8, 4));

        // Previous target died -> immediate switch allowed!
        assertFalse(UtilMicro.shouldSkipUnitCommand(
                CommandKind.ATTACK_UNIT, 100, 42,
                CommandKind.ATTACK_UNIT, 101, 99,
                false, false, 8, 4));
    }

    @Test
    void mineralWalkCandidate_onlyAllowsWallCrossingOrNearbyStuckAndBlocksCrossMapTraps() {
        // Open-field movement (neither crossing a wall nor stuck) must NEVER mineral-walk
        // (prevents Lukas Moravec own-mineral bounce and Venator 100-tile main-mineral loop)
        assertFalse(UtilMicro.isValidMineralWalkCandidate(
                200.0, 1600.0, 0.99, 0.0, Double.MAX_VALUE, 200, false, false));
        assertFalse(UtilMicro.isValidMineralWalkCandidate(
                3200.0, 600.0, 0.92, 0.0, Double.MAX_VALUE, 3300, false, false));

        // Stuck SCV must not latch onto a mineral patch far across the map or way past its target
        assertFalse(UtilMicro.isValidMineralWalkCandidate(
                3200.0, 600.0, 0.95, 0.0, Double.MAX_VALUE, 3300, false, true));
        assertFalse(UtilMicro.isValidMineralWalkCandidate(
                400.0, 200.0, 0.95, 0.0, Double.MAX_VALUE, 400, false, true));
        // Stuck SCV CAN use a nearby aligned mineral patch along the way
        assertTrue(UtilMicro.isValidMineralWalkCandidate(
                260.0, 600.0, 0.85, 0.0, Double.MAX_VALUE, 280, false, true));

        // Crossing a BWEB wall allows mineral-walking to a mineral on the other side up to 768px
        assertTrue(UtilMicro.isValidMineralWalkCandidate(
                420.0, 800.0, 0.50, 0.60, 150.0, 460, true, false));
        assertFalse(UtilMicro.isValidMineralWalkCandidate(
                2500.0, 800.0, 0.90, 0.90, 150.0, 2600, true, false));
    }

    @Test
    void cruiseOvershoot_projectsShortMovesBeyondHaltingDistanceAndClampsToMapBounds() {
        assertEquals(288, UtilMicro.getMinCruiseOvershootPx(UnitType.Terran_Dropship));
        assertEquals(256, UtilMicro.getMinCruiseOvershootPx(UnitType.Terran_Wraith));
        assertEquals(112, UtilMicro.getMinCruiseOvershootPx(UnitType.Terran_Vulture));
        assertEquals(0, UtilMicro.getMinCruiseOvershootPx(UnitType.Terran_Marine));

        // Short 100px horizontal move for Wraith -> projected to 256px
        int[] proj = UtilMicro.computeOvershootPosition(500, 500, 600, 500, 256, 4096, 4096, 24);
        assertEquals(756, proj[0]);
        assertEquals(500, proj[1]);

        // Already far enough (400px > 256px) -> unchanged
        int[] far = UtilMicro.computeOvershootPosition(500, 500, 900, 500, 256, 4096, 4096, 24);
        assertEquals(900, far[0]);
        assertEquals(500, far[1]);

        // Near map edge -> clamped cleanly inside [margin, mapWidth - margin - 1]
        int[] edge = UtilMicro.computeOvershootPosition(4000, 500, 4050, 500, 288, 4096, 4096, 24);
        assertEquals(4096 - 24 - 1, edge[0]);
        assertEquals(500, edge[1]);
    }

    @Test
    void attackMoveHardCooldown_stopsPerFrameFormationSpamWhilePreservingFastMoveOverrides() {
        // Large shift on ATTACK_POS within 6 frames must still be throttled (kills 1,540 cmds/s Select+AttackMove spikes)
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_POS, 100, 500, 500,
                CommandKind.ATTACK_POS, 102, 900, 500,
                true, true, 500, 500, 14, 96));
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_POS, 100, 500, 500,
                CommandKind.ATTACK_POS, 105, 900, 500,
                true, true, 500, 500, 14, 96));
        // After hard 6-frame floor, a truly large shift (>256px) is allowed
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_POS, 100, 500, 500,
                CommandKind.ATTACK_POS, 106, 900, 500,
                true, true, 500, 500, 14, 96));
        // Medium shift (200px <= 256px) inside 14f ATTACK_POS cooldown stays throttled
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_POS, 100, 500, 500,
                CommandKind.ATTACK_POS, 108, 700, 500,
                true, true, 500, 500, 14, 96));

        // ATTACK_UNIT -> ATTACK_POS within 10 frames is skipped (kills Attack1 <-> AttackMove clash)
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_UNIT, 100, 500, 500,
                CommandKind.ATTACK_POS, 102, 700, 500,
                false, false, 0, 0, 14, 96));
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_UNIT, 100, 500, 500,
                CommandKind.ATTACK_POS, 110, 700, 500,
                false, false, 0, 0, 14, 96));
        // ATTACK_UNIT -> MOVE remains instant for stutter-step kiting!
        assertFalse(UtilMicro.shouldSkipPositionCommand(
                CommandKind.ATTACK_UNIT, 100, 500, 500,
                CommandKind.MOVE, 101, 450, 500,
                false, false, 0, 0, 6, 48));

        // HEAL_UNIT -> HEAL_POS/MOVE within 10 frames is skipped (protects active MedicHeal)
        assertTrue(UtilMicro.shouldSkipPositionCommand(
                CommandKind.HEAL_UNIT, 100, 0, 0,
                CommandKind.HEAL_POS, 104, 600, 500,
                false, false, 0, 0, 8, 96));
        assertTrue(RangedMicro.shouldKeepActiveMedicHeal(true, true, 25, 40, 20));
        assertFalse(RangedMicro.shouldKeepActiveMedicHeal(true, true, 40, 40, 20));
    }

    @Test
    void unitsMovedOffABuildingPlaceIgnoreSquadPositionsForAWhile() {
        assertTrue(UtilMicro.isMovingAside(148, 147));
        assertFalse(UtilMicro.isMovingAside(148, 148));
        assertFalse(UtilMicro.isMovingAside(null, 100));
    }

    @Test
    void unitThatDoesNotLeaveABuildingPlaceIsFrozen() {
        int[] start = {100, 1124, 241};
        assertTrue(UtilMicro.isFrozen(start, 1124, 241, 124));
        assertFalse(UtilMicro.isFrozen(start, 1124, 241, 123));
        assertFalse(UtilMicro.isFrozen(start, 1125, 241, 124));
        assertFalse(UtilMicro.isFrozen(null, 1124, 241, 124));
    }
}
