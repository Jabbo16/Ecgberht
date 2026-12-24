package ecgberht.Simulation;

import ecgberht.Util.MutablePair;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulationTheoryTest {
    @Test
    void sideThatKeepsTheSmallerShareLoses() {
        MutablePair<Integer, Integer> before = new MutablePair<>(1000, 4000);
        assertTrue(SimulationTheory.losesBiggerShare(before, new MutablePair<>(400, 2000)));
        assertFalse(SimulationTheory.losesBiggerShare(before, new MutablePair<>(600, 2000)));
        assertFalse(SimulationTheory.losesBiggerShare(before, before), "nobody lost anything");
        assertTrue(SimulationTheory.losesBiggerShare(before, new MutablePair<>(600, 2320)), "40% against 42% is too close to call it a win");
    }

    @Test
    void bigArmiesDoNotOverflow() {
        assertTrue(SimulationTheory.losesBiggerShare(new MutablePair<>(100000, 100000), new MutablePair<>(50000, 60000)));
    }
}
