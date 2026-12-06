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
}
