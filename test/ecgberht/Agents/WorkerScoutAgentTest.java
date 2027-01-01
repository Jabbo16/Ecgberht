package ecgberht.Agents;

import bwapi.Position;
import bwapi.Race;
import ecgberht.Agents.WorkerScoutAgent.Danger;
import ecgberht.Agents.WorkerScoutAgent.Zone;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

public class WorkerScoutAgentTest {

    private static int nextLook(Zone zone, int lastSeen, Race race, int enemyBases) {
        return WorkerScoutAgent.nextLookFrame(zone, lastSeen, race, enemyBases);
    }

    @Test
    void looksFirstAtThePlaceThatWaitsLongest() {
        assertTrue(nextLook(Zone.CORE, 3000, Race.Protoss, 1) < nextLook(Zone.MAIN, 3000, Race.Protoss, 1));
        assertTrue(nextLook(Zone.MAIN, 2000, Race.Protoss, 1) < nextLook(Zone.CORE, 3000, Race.Protoss, 1),
                "A far corner not seen for 40 s goes before the Nexus");
        assertTrue(nextLook(Zone.NATURAL, 3000, Race.Zerg, 1) < nextLook(Zone.NATURAL, 3000, Race.Terran, 1));
    }

    @Test
    void skipsPlacesWithNothingToLearn() {
        int never = Integer.MAX_VALUE;
        assertEquals(never, nextLook(Zone.OUTER, 0, Race.Zerg, 1), "Zerg builds only on creep");
        assertNotEquals(never, nextLook(Zone.OUTER, 0, Race.Terran, 1));
        assertEquals(never, nextLook(Zone.NATURAL, 3000, Race.Terran, 2), "It already expanded");
    }

    @Test
    void staysWithSlowEnemiesAndLeavesTheRest() {
        assertFalse(WorkerScoutAgent.shouldRetreatFromMain(60, false, false, 2, 1, false, false),
                "Two Zealots and a Marine cannot catch an SCV");
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(60, false, false, 3, 0, false, false));
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(60, false, false, 0, 2, false, false));
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(60, true, false, 0, 0, false, false),
                "Zerglings, Vultures and Dragoons are faster");
    }

    @Test
    void workerLineIsBetweenDepotAndMinerals() {
        Position depot = new Position(500, 500);
        Position mineral = new Position(300, 500);

        assertTrue(WorkerScoutAgent.isInWorkerLine(new Position(420, 520), depot, mineral));
        assertFalse(WorkerScoutAgent.isInWorkerLine(new Position(600, 500), depot, mineral), "The other side of the depot");
        assertTrue(WorkerScoutAgent.isInWorkerLine(new Position(150, 510), depot, mineral), "The dead end behind the minerals");
        assertFalse(WorkerScoutAgent.isInWorkerLine(new Position(50, 500), depot, mineral), "Far behind the minerals");
    }

    @Test
    void goesAroundAnEnemyOnItsWay() {
        Position scout = new Position(1000, 1000);
        Danger zealot = new Danger(new Position(1110, 1000), 40);

        Position step = WorkerScoutAgent.chooseStep(scout, new Position(1300, 1000), Collections.singletonList(zealot), p -> true);

        assertTrue(zealot.gapTo(step) >= zealot.gapTo(scout), "Never closer to the Zealot: " + step);
        assertTrue(Math.abs(step.getY() - 1000) > 48, "To one side: " + step);
    }

    @Test
    void keepsGoingWhenTheEnemyIsBehind() {
        Danger zealot = new Danger(new Position(900, 1000), 40);

        Position step = WorkerScoutAgent.chooseStep(new Position(1000, 1000), new Position(1300, 1000),
                Collections.singletonList(zealot), p -> true);

        assertEquals(1096, step.getX());
        assertEquals(1000, step.getY());
    }

    @Test
    void leavesThroughTheGapBetweenEnemies() {
        Position scout = new Position(1000, 1000);
        Danger left = new Danger(new Position(930, 1000), 40);
        Danger right = new Danger(new Position(1070, 1000), 40);

        Position step = WorkerScoutAgent.chooseStep(scout, new Position(1300, 1000), Arrays.asList(left, right),
                p -> p.getY() >= 990);

        assertTrue(step.getY() > 1080, "Down is the only way out: " + step);
    }

    /** Start frames of real openings: Pool, gas, and then the frame of the natural Hatchery. */
    @Test
    void readsFromTheMainIfTheZergWillExpand() {
        assertFalse(WorkerScoutAgent.willExpand(2100, 956, -1), "4 Pool");
        assertFalse(WorkerScoutAgent.willExpand(2100, 1839, -1), "9 Pool, natural at 8890");
        assertFalse(WorkerScoutAgent.willExpand(2300, 2201, 1825), "Gas before the Pool, natural at 8563");
        assertFalse(WorkerScoutAgent.willExpand(2150, -1, 1825), "The same one before its Pool");
        assertFalse(WorkerScoutAgent.willExpand(1900, -1, -1), "Too early to rule out a 9 Pool");

        assertTrue(WorkerScoutAgent.willExpand(2150, -1, -1), "12 Hatch, natural at 2431");
        assertTrue(WorkerScoutAgent.willExpand(2600, 2494, 2515), "12 Pool, natural at 3326");
        assertTrue(WorkerScoutAgent.willExpand(3100, 2996, -1), "12 Pool, natural at 3885");
    }

    @Test
    void attacksTheDroneOnlyFromThePlaceOfTheHatchery() {
        Position hatchery = new Position(1000, 1000);

        assertTrue(WorkerScoutAgent.isInReachFromHatchery(new Position(1090, 930), hatchery));
        assertFalse(WorkerScoutAgent.isInReachFromHatchery(new Position(1120, 1000), hatchery), "It would leave the place free");
        assertFalse(WorkerScoutAgent.isInReachFromHatchery(new Position(1000, 1100), hatchery));
    }

    @Test
    void blockingBuildingNeedsSpareMinerals() {
        assertTrue(WorkerScoutAgent.shouldDropBlocker(false, true));
        assertFalse(WorkerScoutAgent.shouldDropBlocker(true, true), "Our opening needs the minerals");
        assertFalse(WorkerScoutAgent.shouldDropBlocker(false, false), "It failed against this opponent");
    }

    @Test
    void scoutsAgainOnlyAfterTheChase() {
        assertFalse(WorkerScoutAgent.shouldScoutAgain(-1, false, 5000), "Nobody chased it");
        assertFalse(WorkerScoutAgent.shouldScoutAgain(4950, false, 5000), "They may still be close");
        assertFalse(WorkerScoutAgent.shouldScoutAgain(4800, true, 5000));
        assertTrue(WorkerScoutAgent.shouldScoutAgain(4800, false, 5000));
    }
}
