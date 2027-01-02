package ecgberht.Simulation;

import bwapi.UnitType;
import ecgberht.Util.MutablePair;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulationTheoryTest {
    @Test
    void sideThatKeepsTheSmallerShareLoses() {
        MutablePair<Integer, Integer> before = new MutablePair<>(1000, 4000);
        assertTrue(SimulationTheory.losesBiggerShare(before, new MutablePair<>(400, 2000), 0));
        assertFalse(SimulationTheory.losesBiggerShare(before, new MutablePair<>(600, 2000), 0));
        assertFalse(SimulationTheory.losesBiggerShare(before, before, 0), "nobody lost anything");
        assertTrue(SimulationTheory.losesBiggerShare(before, new MutablePair<>(600, 2320), 0), "40% against 42% is too close to call it a win");
        assertTrue(SimulationTheory.losesBiggerShare(before, new MutablePair<>(600, 2000), 0, 150), "40% against 50% is no clear win");
    }

    @Test
    void unitsThatDoNotFightDoNotHideOurLosses() {
        // 4 Marines die next to a Command Center, and half of the enemy
        MutablePair<Integer, Integer> before = new MutablePair<>(1600, 400);
        MutablePair<Integer, Integer> after = new MutablePair<>(1200, 200);
        assertTrue(SimulationTheory.losesBiggerShare(before, after, 1200));
        assertFalse(SimulationTheory.losesBiggerShare(before, after, 0));
        assertTrue(SimulationTheory.isBystander(UnitType.Terran_Command_Center));
        assertTrue(SimulationTheory.isBystander(UnitType.Terran_Science_Vessel));
        assertFalse(SimulationTheory.isBystander(UnitType.Terran_Bunker));
        assertFalse(SimulationTheory.isBystander(UnitType.Terran_Medic));
    }

    @Test
    void bigArmiesDoNotOverflow() {
        assertTrue(SimulationTheory.losesBiggerShare(new MutablePair<>(100000, 100000), new MutablePair<>(50000, 60000), 0));
    }
}
