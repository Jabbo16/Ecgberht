package ecgberht.Util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class WaypointHysteresisTest {

    @Test
    void alternatingWaypoints_commitsUntilArrivalAndNeverBacktracks() {
        WaypointHysteresis h = new WaypointHysteresis();
        int unitId = 42;
        int ax = 1552, ay = 2320;
        int bx = 1680, by = 2480;
        int tx = 3808, ty = 1168;

        // First call commits to A
        int[] wp1 = h.choose(unitId, 100, 1400, 2200, tx, ty, ax, ay);
        assertArrayEquals(new int[]{ax, ay}, wp1);

        // Candidate flips to B within timeout while still far from A -> stays committed to A
        int[] wp2 = h.choose(unitId, 120, 1450, 2250, tx, ty, bx, by);
        assertArrayEquals(new int[]{ax, ay}, wp2);

        // Unit arrives within ARRIVAL_RADIUS_PX (64px) of A -> accepts B
        int[] wp3 = h.choose(unitId, 140, 1550, 2325, tx, ty, bx, by);
        assertArrayEquals(new int[]{bx, by}, wp3);

        // Unit arrives at B and candidate flips back to A (revisit) -> falls back to direct target
        int[] wp4 = h.choose(unitId, 160, 1675, 2485, tx, ty, ax, ay);
        assertArrayEquals(new int[]{tx, ty}, wp4);
    }

    @Test
    void commitTimeout_abandonsUnreachableWaypointAndFallsBackToTarget() {
        WaypointHysteresis h = new WaypointHysteresis();
        int unitId = 7;
        int ax = 1552, ay = 2320;
        int tx = 3808, ty = 1168;

        assertArrayEquals(new int[]{ax, ay}, h.choose(unitId, 100, 1000, 2000, tx, ty, ax, ay));
        // Before timeout -> still holds A
        assertArrayEquals(new int[]{ax, ay}, h.choose(unitId, 171, 1050, 2010, tx, ty, ax, ay));
        // At timeout (>= 72 frames) without reaching A -> marks A abandoned, re-proposing A falls back to target
        assertArrayEquals(new int[]{tx, ty}, h.choose(unitId, 172, 1050, 2010, tx, ty, ax, ay));
    }

    @Test
    void withinDirectRange_returnsTargetDirectly() {
        WaypointHysteresis h = new WaypointHysteresis();
        int tx = 1000, ty = 1000;
        // Unit is 150px from target (<= DIRECT_RANGE_PX 192px)
        assertArrayEquals(new int[]{tx, ty}, h.choose(1, 50, 850, 1000, tx, ty, 600, 800));
    }

    @Test
    void targetChange_resetsReachedWaypointsAndCommitsCleanly() {
        WaypointHysteresis h = new WaypointHysteresis();
        int unitId = 9;
        int ax = 1552, ay = 2320;
        int bx = 1680, by = 2480;
        int t1x = 3808, t1y = 1168;
        int t2x = 928, t2y = 240;

        // Reach A for target 1
        assertArrayEquals(new int[]{ax, ay}, h.choose(unitId, 100, 1400, 2200, t1x, t1y, ax, ay));
        assertArrayEquals(new int[]{bx, by}, h.choose(unitId, 120, 1552, 2320, t1x, t1y, bx, by));

        // Target changes by > TARGET_CHANGE_PX (96px) -> reached list cleared, A can be committed again
        assertArrayEquals(new int[]{ax, ay}, h.choose(unitId, 130, 1552, 2320, t2x, t2y, ax, ay));
    }
}
