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
        // Entering REGROUP from ATTACK is immediate via 4-arg default (urgentRetreat=true)
        assertEquals(Squad.Status.REGROUP,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.REGROUP, 2, false));

        // Non-urgent ATTACK -> REGROUP waits for ATTACK_TO_REGROUP_MIN_HOLD_FRAMES (12) to stop 4-8 frame thrashing
        assertEquals(Squad.Status.ATTACK,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.REGROUP, 6, false, false));
        assertEquals(Squad.Status.REGROUP,
                SquadMovement.resolveStatusWithHysteresis(
                        Squad.Status.ATTACK, Squad.Status.REGROUP, SquadMovement.ATTACK_TO_REGROUP_MIN_HOLD_FRAMES, false, false));
        // Urgent retreat (medic-only or overwhelming numerical loss) enters REGROUP immediately
        assertEquals(Squad.Status.REGROUP,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.REGROUP, 2, false, true));

        // Under globalDefense=true, DEFENSE must still hold for DEFENSE_MIN_HOLD_FRAMES before exiting to ATTACK/ADVANCE/IDLE
        assertEquals(Squad.Status.DEFENSE,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.DEFENSE, Squad.Status.ATTACK, 10, true));
        assertEquals(Squad.Status.DEFENSE,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.DEFENSE, Squad.Status.ADVANCE, 10, true));
        assertEquals(Squad.Status.DEFENSE,
                SquadMovement.resolveStatusWithHysteresis(Squad.Status.DEFENSE, Squad.Status.IDLE, 10, true));
        assertEquals(Squad.Status.ATTACK,
                SquadMovement.resolveStatusWithHysteresis(
                        Squad.Status.DEFENSE, Squad.Status.ATTACK, SquadMovement.DEFENSE_MIN_HOLD_FRAMES, true));

        // Helper checks for urgent retreat and stop cooldown
        assertTrue(SquadMovement.isUrgentRetreat(true, false, 3, 0));
        assertFalse(SquadMovement.isUrgentRetreat(false, true, 10, 10));
        assertTrue(SquadMovement.isUrgentRetreat(false, true, 4, 8));
        assertFalse(SquadMovement.shouldIssueStopCommand(105, 100));
        assertTrue(SquadMovement.shouldIssueStopCommand(106, 100));
    }

    @Test
    void isCaught_onlyByFasterEnemiesThatReachUsBeforeHome() {
        assertTrue(SquadMovement.isCaught(400, 6.0, 4.0, 2000));
        assertFalse(SquadMovement.isCaught(1100, 6.0, 4.0, 2000), "too far behind");
        assertFalse(SquadMovement.isCaught(400, 6.0, 4.0, 600), "home is close");
        assertFalse(SquadMovement.isCaught(100, 4.0, 4.0, 2000), "not faster");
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

        // Cohesion radius scales with ground squad size (big bio balls must not be yanked to center)
        assertEquals(280.0, SquadMovement.scaleCohesionRadiusForSquadSize(280.0, 6), 0.001);
        double r40 = SquadMovement.scaleCohesionRadiusForSquadSize(280.0, 40);
        assertTrue(r40 > 380.0 && r40 <= 280.0 * 2.2, "40-unit army should tolerate ~400px spread");
        assertEquals(280.0 * 2.2, SquadMovement.scaleCohesionRadiusForSquadSize(280.0, 500), 0.001);
        assertFalse(SquadMovement.shouldRegroupUnitToCenter(350.0, false,
                SquadMovement.scaleCohesionRadiusForSquadSize(280.0, 40),
                SquadMovement.scaleCohesionRadiusForSquadSize(180.0, 40)));

        // Units ahead across a choke hold instead of being pulled back through it
        assertTrue(SquadMovement.isAheadAcrossChoke(true, 150.0, 20.0, false));
        assertFalse(SquadMovement.isAheadAcrossChoke(true, -50.0, 20.0, false), "Laggers behind still regroup");
        assertFalse(SquadMovement.isAheadAcrossChoke(false, 150.0, 20.0, false));
        assertFalse(SquadMovement.isAheadAcrossChoke(true, 150.0, 20.0, true), "Never while in combat");

        // Bunker boarding guard: never spam rightClick into a full Bunker (4/4)
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(4, false, false, 30));
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, true, false, 30));
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, false, true, 30));
        assertFalse(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, false, false, 10));
        assertTrue(ecgberht.SquadManager.shouldOrderMarineIntoBunker(2, false, false, 16));
    }

    @Test
    void neutralBlockerRoutingAndClearing_guardsChokeSkippingAndDestructibleAttacks() {
        // Must not skip a choke at 180px (previously 192px caused corner-cutting into blocked bridges)
        assertFalse(SquadMovement.shouldAdvancePastChoke(180.0, true));
        assertTrue(SquadMovement.shouldAdvancePastChoke(96.0, true));

        // Direct ground move allowed only in same area without neutral blocker on segment
        assertTrue(SquadMovement.shouldUseDirectGroundMove(true, false, 240.0));
        assertFalse(SquadMovement.shouldUseDirectGroundMove(false, false, 240.0),
                "Cross-area short move across a cliff/neutral bridge must use choke waypoints");
        assertFalse(SquadMovement.shouldUseDirectGroundMove(true, true, 160.0),
                "Same-area move crossing a neutral static blocker must route around it");
        assertFalse(SquadMovement.shouldUseDirectGroundMove(true, false, 500.0));

        // Destructible neutral blocker identification
        assertTrue(SquadMovement.isDestructibleNeutralBlocker(true, true, false, 500, true, false));
        assertFalse(SquadMovement.isDestructibleNeutralBlocker(true, true, true, 500, true, false),
                "Invincible neutral doodad must never be attacked");
        assertFalse(SquadMovement.isDestructibleNeutralBlocker(true, true, false, 1500, false, true),
                "Mineral patches/geysers must not be attacked as neutral buildings");

        // Attacking destructible neutral blockers: only when unstacked, mandatory (no open detour), and no enemy in range
        assertTrue(SquadMovement.shouldAttackNeutralBlocker(true, true, false, 320.0, 160.0, false),
                "Unstacked mandatory blocker with no unblocked path must be attacked");
        assertFalse(SquadMovement.shouldAttackNeutralBlocker(true, true, true, 180.0, 160.0, false),
                "Stacked neutral blockers must never be attacked");
        assertFalse(SquadMovement.shouldAttackNeutralBlocker(true, false, false, 180.0, 160.0, false),
                "When an open detour exists, units must route around instead of shooting neutral buildings");
        assertFalse(SquadMovement.shouldAttackNeutralBlocker(true, true, false, 120.0, 160.0, true),
                "Never shoot a neutral building while an enemy combat threat is in range");
    }
}
