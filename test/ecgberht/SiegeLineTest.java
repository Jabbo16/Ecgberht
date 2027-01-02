package ecgberht;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiegeLineTest {

    @Test
    void changesOnlyAfterSeveralEqualSimulations() {
        SiegeLine line = new SiegeLine(null);
        line.check(true);
        line.check(true);
        line.check(false);
        line.check(true);
        line.check(true);
        assertFalse(line.isAttacking(), "close simulations must not move the army");
        line.check(true);
        assertTrue(line.isAttacking());

        line.check(false);
        line.check(false);
        assertTrue(line.isAttacking());
        line.check(false);
        assertFalse(line.isAttacking());
    }
}
