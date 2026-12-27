package ecgberht;

import org.junit.jupiter.api.Test;

import static ecgberht.Agents.FloatingCommandCenterAgent.canSettle;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FloatingCommandCenterTest {

    @Test
    void floatsToTheNaturalWhenItIsFreeOrWeCanHoldIt() {
        assertTrue(canSettle(false, false, 0, 0));
        assertFalse(canSettle(true, false, 2, 0));
        assertFalse(canSettle(true, true, 1, 3));
        assertTrue(canSettle(true, true, 2, 0));
        assertTrue(canSettle(true, false, 0, 4));
    }

    @Test
    void leavesTheNaturalOnlyWhenABigGroupWinsWithoutABunkerThere() {
        assertTrue(GameState.losesNatural(12, false, false));
        assertFalse(GameState.losesNatural(12, true, false));
        assertFalse(GameState.losesNatural(12, false, true));
        assertFalse(GameState.losesNatural(2, false, false));
    }
}
