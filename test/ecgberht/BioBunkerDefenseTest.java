package ecgberht;

import bwapi.TilePosition;
import ecgberht.Util.RangedMicro;
import ecgberht.Util.RangedMicro.RangedAction;
import ecgberht.Util.RangedMicro.RangedDecisionContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class BioBunkerDefenseTest {

    @Test
    void shouldHoldBunkerAnchor_respectsInRangeFireAndAnchorToggle() {
        // Target already inside weapon range (+8px tolerance) always wins over anchor hold
        assertFalse(RangedMicro.shouldHoldBunkerAnchor(true, true, 128.0, 128.0));
        assertFalse(RangedMicro.shouldHoldBunkerAnchor(true, true, 136.0, 128.0));

        // Target beyond leash and outside weapon range holds when bunker anchor is active
        assertTrue(RangedMicro.shouldHoldBunkerAnchor(true, true, 180.0, 128.0));

        // Disabled bunker anchor or target still inside leash never holds
        assertFalse(RangedMicro.shouldHoldBunkerAnchor(false, true, 180.0, 128.0));
        assertFalse(RangedMicro.shouldHoldBunkerAnchor(true, false, 180.0, 128.0));
    }

    @Test
    void holdsNaturalLine_fromTheOrderOfTheNaturalUnlessTheMainIsAttacked() {
        // Natural Command Center ordered or under construction, defense at its choke
        assertTrue(RangedMicro.holdsNaturalLine(2, 0.0, false));
        // No natural or cancelled, defense elsewhere, or main under attack
        assertFalse(RangedMicro.holdsNaturalLine(1, 0.0, false));
        assertFalse(RangedMicro.holdsNaturalLine(2, 900.0, false));
        assertFalse(RangedMicro.holdsNaturalLine(2, 0.0, true));
    }

    @Test
    void shouldBypassRegroupForMeleeOnly_requiresNoBunkerAndSafeMeleeMargin() {
        // Never bypass when a friendly Bunker is nearby
        assertFalse(RangedMicro.shouldBypassRegroupForMeleeOnly(true, true, 240.0));
        assertFalse(RangedMicro.shouldBypassRegroupForMeleeOnly(true, true, 96.0));

        // Never bypass when melee threat is within 144px even with no Bunker
        assertFalse(RangedMicro.shouldBypassRegroupForMeleeOnly(true, false, 144.0));
        assertFalse(RangedMicro.shouldBypassRegroupForMeleeOnly(true, false, 80.0));

        // Never bypass when ranged threats exist
        assertFalse(RangedMicro.shouldBypassRegroupForMeleeOnly(false, false, 240.0));

        // Bypass only when all enemies are melee, no Bunker nearby, and closest melee > 144px
        assertTrue(RangedMicro.shouldBypassRegroupForMeleeOnly(true, false, 145.0));
        assertTrue(RangedMicro.shouldBypassRegroupForMeleeOnly(true, false, Double.MAX_VALUE));
    }

    @Test
    void shouldRetreatBioToBunker_checksPresenceAndRadius() {
        assertTrue(RangedMicro.shouldRetreatBioToBunker(true, 100.0));
        assertTrue(RangedMicro.shouldRetreatBioToBunker(true, RangedMicro.BUNKER_RETREAT_SEARCH_RADIUS_PX));

        assertFalse(RangedMicro.shouldRetreatBioToBunker(true, RangedMicro.BUNKER_RETREAT_SEARCH_RADIUS_PX + 1.0));
        assertFalse(RangedMicro.shouldRetreatBioToBunker(false, 100.0));
    }

    @Test
    void computeBunkerMedicStandOffPos_stepsTowardHomeAndHandlesDegenerateInput() {
        int[] standOff = RangedMicro.computeBunkerMedicStandOffPos(
                500, 400, 200, 400, RangedMicro.BUNKER_MEDIC_STANDOFF_PX);
        assertEquals(500 - 56, standOff[0]);
        assertEquals(400, standOff[1]);

        int[] diag = RangedMicro.computeBunkerMedicStandOffPos(
                100, 100, 400, 500, 50.0);
        // 3-4-5 triangle -> step (30, 40)
        assertEquals(130, diag[0]);
        assertEquals(140, diag[1]);

        // Degenerate bunker == home (< 4px separation) returns bunker position unchanged
        int[] degenerate = RangedMicro.computeBunkerMedicStandOffPos(
                300, 250, 302, 251, RangedMicro.BUNKER_MEDIC_STANDOFF_PX);
        assertArrayEquals(new int[]{300, 250}, degenerate);
    }

    @Test
    void decideRangedAction_bunkerAnchorHoldsOutOfRangeZealotAndDragoonThenFiresInRange() {
        // Out-of-range Zealot beyond leash -> HOLD_DEFENSIVE_LEASH (does not chase out of Bunker cover)
        RangedDecisionContext zealotCtx = new RangedDecisionContext();
        zealotCtx.myRange = 128.0;
        zealotCtx.distToTarget = 200.0;
        zealotCtx.targetRange = 15.0;
        zealotCtx.targetOutrangesOrHarasses = false;
        zealotCtx.bunkerAnchorActive = true;
        zealotCtx.defensiveLeashActive = true;
        zealotCtx.targetBeyondDefensiveLeash = true;
        assertEquals(RangedAction.HOLD_DEFENSIVE_LEASH, RangedMicro.decideRangedAction(zealotCtx));

        // Out-of-range Dragoon beyond leash -> HOLD_DEFENSIVE_LEASH
        RangedDecisionContext dragoonCtx = new RangedDecisionContext();
        dragoonCtx.myRange = 128.0;
        dragoonCtx.distToTarget = 192.0;
        dragoonCtx.targetRange = 192.0;
        dragoonCtx.targetOutrangesOrHarasses = true;
        dragoonCtx.bunkerAnchorActive = true;
        dragoonCtx.defensiveLeashActive = true;
        dragoonCtx.targetBeyondDefensiveLeash = true;
        assertEquals(RangedAction.HOLD_DEFENSIVE_LEASH, RangedMicro.decideRangedAction(dragoonCtx));

        // When enemy enters Marine weapon range, canFire always wins -> SHOOT_TARGET
        zealotCtx.distToTarget = 128.0;
        dragoonCtx.distToTarget = 132.0;
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(zealotCtx));
        assertEquals(RangedAction.SHOOT_TARGET, RangedMicro.decideRangedAction(dragoonCtx));
    }

    @Test
    void isPositionBehindBunker_checks64PxMarginTowardHome() {
        // Strictly more than 64px closer to home than the Bunker -> behind the Bunker
        assertTrue(RangedMicro.isPositionBehindBunker(100.0, 200.0));
        assertTrue(RangedMicro.isPositionBehindBunker(135.9, 200.0));

        // Exactly 64px closer or farther away -> NOT behind the Bunker
        assertFalse(RangedMicro.isPositionBehindBunker(136.0, 200.0));
        assertFalse(RangedMicro.isPositionBehindBunker(200.0, 200.0));
        assertFalse(RangedMicro.isPositionBehindBunker(350.0, 200.0));
    }

    @Test
    void bunkerInTheMainLeavesTheComsatPlaceFree() {
        TilePosition commandCenter = new TilePosition(7, 116);
        assertTrue(GameState.coversComsatPlace(new TilePosition(11, 116), commandCenter));
        assertTrue(GameState.coversComsatPlace(new TilePosition(9, 118), commandCenter));
        assertFalse(GameState.coversComsatPlace(new TilePosition(13, 116), commandCenter));
        assertFalse(GameState.coversComsatPlace(new TilePosition(11, 119), commandCenter));
    }
}
