package ecgberht.Util;

import ecgberht.Squad;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class SquadMovementTest {

    @Test
    void statusHysteresis_preventsRegroupOscillationButAllowsImmediateRetreatOrDefense() {
        // Leaving REGROUP too quickly (< 32 frames) stays in REGROUP
        assertEquals(Squad.Status.REGROUP,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.REGROUP, Squad.Status.ATTACK, 10, false));
        // After hysteresis window (>= 32 frames) -> resumes ATTACK cleanly
        assertEquals(Squad.Status.ATTACK,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.REGROUP, Squad.Status.ATTACK, 40, false));
        // Global defense overrides REGROUP hold immediately
        assertEquals(Squad.Status.DEFENSE,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.REGROUP, Squad.Status.DEFENSE, 5, true));
        // Entering REGROUP from ATTACK is immediate
        assertEquals(Squad.Status.REGROUP,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.REGROUP, 2, false));
    }

    @Test
    void smallReinforcementSquad_mergesIntoMainArmyBeforePushing() {
        assertTrue(SquadMovement.shouldMergeSmallSquad(4, 20, 600.0, false, false));
        // Already close to main squad -> no merge needed
        assertFalse(SquadMovement.shouldMergeSmallSquad(4, 20, 150.0, false, false));
        // Large enough squad -> can operate independently
        assertFalse(SquadMovement.shouldMergeSmallSquad(10, 20, 600.0, false, false));
        // Disabled during proxy or global defense
        assertFalse(SquadMovement.shouldMergeSmallSquad(4, 20, 600.0, true, false));
        assertFalse(SquadMovement.shouldMergeSmallSquad(4, 20, 600.0, false, true));
    }

    @Test
    void pacingAndConcave_pacesFastVanguardAndSpreadsUnitsInArc() {
        assertTrue(SquadMovement.shouldWaitForStragglers(350.0, 100.0, false));
        assertFalse(SquadMovement.shouldWaitForStragglers(200.0, 100.0, false));
        assertFalse(SquadMovement.shouldWaitForStragglers(350.0, 100.0, true));

        int[] slotLeft = SquadMovement.computeConcaveSlot(1000, 1000, 1000, 1400, 0, 5, 220, 0);
        int[] slotMid = SquadMovement.computeConcaveSlot(1000, 1000, 1000, 1400, 2, 5, 220, 0);
        int[] slotRight = SquadMovement.computeConcaveSlot(1000, 1000, 1000, 1400, 4, 5, 220, 0);
        assertTrue(slotLeft[0] != slotRight[0], "Concave outer slots should spread laterally");
        assertTrue((slotLeft[0] - slotMid[0]) * (slotRight[0] - slotMid[0]) < 0,
                "Outer concave slots should flank opposite sides of center slot");

        // ADVANCE regroup-to-center & straggler hysteresis (stops 690 cmds/s 1-frame AttackMove oscillation)
        assertFalse(SquadMovement.shouldRegroupUnitToCenter(250.0, false, 280.0, 180.0));
        assertTrue(SquadMovement.shouldRegroupUnitToCenter(285.0, false, 280.0, 180.0));
        assertTrue(SquadMovement.shouldRegroupUnitToCenter(220.0, true, 280.0, 180.0),
                "Stay regrouping inside hysteresis band until <= 180px");
        assertFalse(SquadMovement.shouldRegroupUnitToCenter(175.0, true, 280.0, 180.0));

        assertTrue(SquadMovement.shouldWaitForStragglersWithHysteresis(330.0, 100.0, false, false));
        assertTrue(SquadMovement.shouldWaitForStragglersWithHysteresis(280.0, 100.0, false, true));
        assertFalse(SquadMovement.shouldWaitForStragglersWithHysteresis(240.0, 100.0, false, true));

        // Bunker boarding guard: never spam rightClick into a full Bunker (4/4)
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(4, false, false, 30));
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, true, false, 30));
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, false, true, 30));
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, false, false, 10));
        assertTrue(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, false, false, 16));
    }
}
