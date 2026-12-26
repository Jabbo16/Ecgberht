package ecgberht.Agents;

import ecgberht.Agents.VultureDropTactics.TrainDropContext;
import ecgberht.Util.MutablePair;
import ecgberht.Util.ThreatMap;
import org.junit.jupiter.api.Test;
import bwapi.Position;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class VultureDropTacticsTest {

    private TrainDropContext readyDropCtx() {
        TrainDropContext ctx = new TrainDropContext();
        ctx.stratName = "FullMech";
        ctx.completedCCs = 2;
        ctx.availableVultures = 4;
        ctx.existingDropships = 0;
        ctx.vultureSpeedOrMinesReady = true;
        return ctx;
    }

    @Test
    void chooseLanding_keepsTheDropWhenThePathSearchesAreSpent() {
        Position near = new Position(500, 500);
        Position far = new Position(3000, 3000);
        List<MutablePair<Position, Double>> landings = Arrays.asList(new MutablePair<>(far, 80.0), new MutablePair<>(near, 100.0));
        ThreatMap.SafePathResult safe = new ThreatMap.SafePathResult(true, Collections.emptyList(), 0.0, 0.0);
        ThreatMap.SafePathResult risky = new ThreatMap.SafePathResult(true, Collections.emptyList(), 20.0, 20.0);
        ThreatMap.SafePathResult blocked = new ThreatMap.SafePathResult(false, Collections.emptyList(), Double.MAX_VALUE, Double.MAX_VALUE);

        assertEquals(near, VultureDropTactics.chooseLanding(landings, pt -> null));
        assertEquals(near, VultureDropTactics.chooseLanding(landings, pt -> pt.equals(near) ? risky : null));
        assertEquals(far, VultureDropTactics.chooseLanding(landings, pt -> pt.equals(near) ? risky : safe));
        assertNull(VultureDropTactics.chooseLanding(landings, pt -> blocked));
        assertNull(VultureDropTactics.chooseLanding(Collections.singletonList(new MutablePair<>(near, -60.0)), pt -> null));
    }

    @Test
    void trainTrigger_trainsInMechOnTwoBasesAndNeverDelaysFirstVesselAgainstDTs() {
        TrainDropContext ctx = readyDropCtx();
        assertTrue(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        // Do not train in pure Bio or when already have a Dropship or on 1 base
        ctx.stratName = "FullBio";
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        ctx = readyDropCtx();
        ctx.existingDropships = 1;
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        ctx = readyDropCtx();
        ctx.completedCCs = 1;
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));

        // Against Dark Templars with 0 Science Vessels -> prioritize Vessel first!
        ctx = readyDropCtx();
        ctx.enemyHasDarkTemplar = true;
        ctx.vesselCount = 0;
        assertFalse(VultureDropTactics.shouldTrainOffensiveDropship(ctx));
        ctx.vesselCount = 1;
        assertTrue(VultureDropTactics.shouldTrainOffensiveDropship(ctx));
    }

    @Test
    void targetScoring_prefersUndefendedWorkerBaseOverTurretedBase() {
        double openThird = VultureDropTactics.scoreDropBase(10, 0.0, 0.0, 5.0, 1800.0);
        double turretedMain = VultureDropTactics.scoreDropBase(14, 24.0, 26.0, 30.0, 1200.0);
        assertTrue(openThird > turretedMain);
        assertTrue(turretedMain < 0.0);
    }

    @Test
    void launchAndAbortDecisions_preventStalledPickupsAndSuicidalDrops() {
        assertTrue(VultureDropTactics.shouldLaunchDrop(4, 0, 0));
        assertTrue(VultureDropTactics.shouldLaunchDrop(3, 0, 0));
        assertFalse(VultureDropTactics.shouldLaunchDrop(2, 2, 24 * 3));
        assertTrue(VultureDropTactics.shouldLaunchDrop(2, 2, VultureDropTactics.PICKUP_PARTIAL_LAUNCH_FRAMES));

        assertTrue(VultureDropTactics.shouldAbortDrop(60, 0.0, true));
        assertTrue(VultureDropTactics.shouldAbortDrop(100, 24.0, true));
        assertFalse(VultureDropTactics.shouldAbortDrop(145, 10.0, true));
        assertFalse(VultureDropTactics.shouldAbortDrop(50, 24.0, false));
    }

    @Test
    void killableWorkers_countOnlyUntilTheDefendersArrive() {
        assertEquals(5, VultureDropTactics.killableWorkers(20, true, 24 * 5));
        assertEquals(8, VultureDropTactics.killableWorkers(0, false, 24 * 15), "a far base that we do not see");
        assertEquals(0, VultureDropTactics.killableWorkers(0, true, Integer.MAX_VALUE));
    }

    @Test
    void crew_leavesWhenHurtAndLosingOrNothingIsLeftToKill() {
        assertTrue(VultureDropTactics.shouldPickUpCrew(true, 120, 240, 10, 10));
        assertFalse(VultureDropTactics.shouldPickUpCrew(true, 160, 240, 10, 10), "it kills workers while it can");
        assertFalse(VultureDropTactics.shouldPickUpCrew(false, 80, 240, 10, 100));
        assertFalse(VultureDropTactics.shouldPickUpCrew(false, 240, 240, 0, 10), "it sees the workers a moment after the landing");
        assertTrue(VultureDropTactics.shouldPickUpCrew(false, 240, 240, 0, 100));
        assertTrue(VultureDropTactics.shouldPickUpCrew(false, 240, 240, 10, 24 * 25));
    }

    @Test
    void redirect_skipsOnlyTheBaseAlreadyTried() {
        List<Position> tried = Collections.singletonList(new Position(300, 300));
        Position main = new Position(500, 400);
        Position closeNatural = new Position(300, 750);
        Position third = new Position(1400, 600);
        List<Position> centers = Arrays.asList(main, closeNatural, third);
        assertTrue(VultureDropTactics.isTriedBase(main, centers, tried));
        assertFalse(VultureDropTactics.isTriedBase(closeNatural, centers, tried));
        assertFalse(VultureDropTactics.isTriedBase(third, centers, tried));
    }

    @Test
    void emergencyUnload_onlyWhenDamageRateKillsTheShipBeforeItCanEmpty() {
        assertTrue(VultureDropTactics.shouldEmergencyUnload(80, 40, 4));
        assertFalse(VultureDropTactics.shouldEmergencyUnload(150, 20, 4));
        assertFalse(VultureDropTactics.shouldEmergencyUnload(40, 0, 4));
        assertFalse(VultureDropTactics.shouldEmergencyUnload(20, 60, 0));
    }

    @Test
    void occupiedBaseFilterAndUnloadThrottle_rejectEmptyNaturalsAndPreventMoveUnloadSpam() {
        // Empty enemy natural (not in BaseManager, 0 workers, 0 buildings) must be rejected!
        assertFalse(VultureDropTactics.isOccupiedEnemyDropBase(false, 0, 0));
        assertTrue(VultureDropTactics.isOccupiedEnemyDropBase(true, 0, 0));
        assertTrue(VultureDropTactics.isOccupiedEnemyDropBase(false, 2, 0));
        assertTrue(VultureDropTactics.isOccupiedEnemyDropBase(false, 0, 1));

        double emptyNatural = VultureDropTactics.scoreDropBase(0, false, 0.0, 0.0, 0.0, 800.0);
        double occupiedMain = VultureDropTactics.scoreDropBase(8, true, 6.0, 0.0, 4.0, 1400.0);
        assertTrue(emptyNatural < -1e6, "Empty unconfirmed natural must be rejected");
        assertTrue(occupiedMain > 0.0 && occupiedMain > emptyNatural);

        // MoveUnload throttle prevents 8-frame infinite spam
        assertFalse(VultureDropTactics.shouldIssueUnloadCommand(false, false, 500, 0, 0));
        assertFalse(VultureDropTactics.shouldIssueUnloadCommand(true, true, 500, 0, 0));
        assertFalse(VultureDropTactics.shouldIssueUnloadCommand(true, false, 510, 500, 490),
                "Must wait UNLOAD_RETRY_COOLDOWN_FRAMES (24f) before retrying unloadAll");
        assertTrue(VultureDropTactics.shouldIssueUnloadCommand(true, false, 530, 500, 500));
    }

    @Test
    void perimeterRoute_crossMapFlightsHugMapEdgesNeverCenter() {
        int w = 4096;
        int h = 4096;
        for (boolean cw : new boolean[]{true, false}) {
            List<int[]> route = VultureDropTactics.computePerimeterRoute(400, 400, 3700, 3700, w, h, cw);
            assertTrue(route.size() >= 3, "Cross-map route should include edge/corner waypoints before goal");
            int[] last = route.get(route.size() - 1);
            assertArrayEquals(new int[]{3700, 3700}, last);
            for (int i = 0; i < route.size() - 1; i++) {
                int x = route.get(i)[0];
                int y = route.get(i)[1];
                int minEdgeDist = Math.min(Math.min(x, w - x), Math.min(y, h - y));
                assertTrue(minEdgeDist <= 160,
                        "Intermediate waypoint (" + x + "," + y + ") must hug perimeter, edgeDist=" + minEdgeDist);
                boolean inCenterBox = x > 1024 && x < 3072 && y > 1024 && y < 3072;
                assertFalse(inCenterBox, "Intermediate waypoint must never cut through map center");
            }
        }
    }

    @Test
    void perimeterRoute_shortHopsReturnSingletonGoalDirectly() {
        List<int[]> shortHop = VultureDropTactics.computePerimeterRoute(400, 400, 900, 700, 4096, 4096, true);
        assertEquals(1, shortHop.size());
        assertArrayEquals(new int[]{900, 700}, shortHop.get(0));

        List<int[]> boundaryHop = VultureDropTactics.computePerimeterRoute(0, 0, 768, 0, 4096, 4096, false);
        assertEquals(1, boundaryHop.size());
        assertArrayEquals(new int[]{768, 0}, boundaryHop.get(0));
    }

    @Test
    void chooseSaferPerimeterRoute_prefersCleanerPerimeterOverShorterHighThreatPerimeter() {
        int startX = 400;
        int startY = 400;
        List<int[]> cwRoute = VultureDropTactics.computePerimeterRoute(startX, startY, 3700, 3700, 4096, 4096, true);
        List<int[]> ccwRoute = VultureDropTactics.computePerimeterRoute(startX, startY, 3700, 3700, 4096, 4096, false);

        // Make CW (normally shorter or equal) heavily defended along its edge via ThreatMap
        ThreatMap map = new ThreatMap(128, 128);
        map.stampAirThreat(64, 4, 288, 22.0); // Top-edge turret cluster blocking CW route
        double cwThreat = map.sampleRouteAirThreat(new Position(startX, startY), cwRoute, false);
        double ccwThreat = map.sampleRouteAirThreat(new Position(startX, startY), ccwRoute, false);

        assertTrue(cwThreat > 20.0);
        assertEquals(0.0, ccwThreat, 1e-6);

        List<int[]> chosen = VultureDropTactics.chooseSaferPerimeterRoute(
                startX, startY, cwRoute, cwThreat, ccwRoute, ccwThreat);
        assertEquals(ccwRoute, chosen, "Must pick cleaner CCW perimeter over high-threat CW perimeter");

        // Null/empty safety
        assertEquals(ccwRoute, VultureDropTactics.chooseSaferPerimeterRoute(
                startX, startY, Collections.emptyList(), 0.0, ccwRoute, 10.0));
        assertTrue(VultureDropTactics.chooseSaferPerimeterRoute(
                startX, startY, null, 0.0, Collections.emptyList(), 0.0).isEmpty());
    }
}
