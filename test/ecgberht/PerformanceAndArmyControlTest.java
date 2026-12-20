package ecgberht;

import ecgberht.Util.ThreatMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class PerformanceAndArmyControlTest {

    @Test
    void threatMapAstarBudget_capsCallsPerFrameAndResetsOnNextFrame() {
        ThreatMap tm = new ThreatMap(32, 32);
        tm.beginFrame(100);
        for (int i = 0; i < ThreatMap.MAX_ASTAR_CALLS_PER_FRAME; i++) {
            ThreatMap.SafePathResult res = tm.findSafePath(1, 1, 20, 20, false, false, 0.0);
            assertTrue(res.reachable);
        }
        assertEquals(ThreatMap.MAX_ASTAR_CALLS_PER_FRAME, tm.getAstarCallsThisFrame());
        ThreatMap.SafePathResult capped = tm.findSafePath(1, 1, 20, 20, false, false, 0.0);
        assertFalse(capped.reachable);

        // Next frame resets the budget
        tm.beginFrame(101);
        assertEquals(0, tm.getAstarCallsThisFrame());
        assertTrue(tm.findSafePath(1, 1, 20, 20, false, false, 0.0).reachable);
    }
}
