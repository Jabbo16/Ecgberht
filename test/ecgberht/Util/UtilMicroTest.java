package ecgberht.Util;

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
        assertTrue(UtilMicro.isAlreadyStoppedOrder(org.openbw.bwapi4j.type.Order.Stop));
        assertTrue(UtilMicro.isAlreadyStoppedOrder(org.openbw.bwapi4j.type.Order.PlayerGuard));
        assertTrue(UtilMicro.isAlreadyStoppedOrder(org.openbw.bwapi4j.type.Order.Medic));
        assertFalse(UtilMicro.isAlreadyStoppedOrder(org.openbw.bwapi4j.type.Order.Move));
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
}
