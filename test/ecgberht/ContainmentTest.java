package ecgberht;

import bwapi.Position;
import bwapi.UnitType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContainmentTest {

    /** From the enemy at x = 0 to us at x = 39. */
    private static List<int[]> path() {
        List<int[]> path = new ArrayList<>();
        for (int x = 0; x < 40; x++) path.add(new int[]{x, 0});
        return path;
    }

    @Test
    void placeIsTheClosestToTheEnemyOutsideItsGround() {
        assertEquals(12, Containment.choosePlace(path(), t -> t[0] < 12, t -> true)[0]);
        assertEquals(15, Containment.choosePlace(path(), t -> t[0] < 12, t -> t[0] >= 15)[0], "a narrow choke is no place");
    }

    @Test
    void placeIsNotBehindOtherDefences() {
        assertEquals(26, Containment.choosePlace(path(), t -> t[0] < 12 || t[0] > 20 && t[0] < 26, t -> true)[0]);
        assertNull(Containment.choosePlace(path(), t -> t[0] > 30, t -> t[0] < 30));
    }

    @Test
    void onlyDefencesThatReachTheGroundCountAsThreats() {
        assertTrue(Containment.isFixedThreat(UnitType.Protoss_Photon_Cannon));
        assertTrue(Containment.isFixedThreat(UnitType.Zerg_Sunken_Colony));
        assertTrue(Containment.isFixedThreat(UnitType.Terran_Bunker));
        assertTrue(Containment.isFixedThreat(UnitType.Terran_Siege_Tank_Siege_Mode));
        assertFalse(Containment.isFixedThreat(UnitType.Terran_Siege_Tank_Tank_Mode));
        assertFalse(Containment.isFixedThreat(UnitType.Terran_Missile_Turret));
        assertFalse(Containment.isFixedThreat(UnitType.Zerg_Spore_Colony));

        List<int[]> cannon = Collections.singletonList(new int[]{1000, 1000, 224});
        assertTrue(Containment.isCovered(1000, 1270, cannon, 48));
        assertFalse(Containment.isCovered(1000, 1273, cannon, 48));
    }

    @Test
    void enemiesThatChaseTheDropDoNotDefendTheNatural() {
        Position natural = new Position(2000, 2000);
        List<Position> raiders = Collections.singletonList(new Position(1200, 1200));
        assertTrue(Containment.isBusy(new Position(1300, 1300), natural, raiders));
        assertFalse(Containment.isBusy(new Position(1500, 1500), natural, raiders), "a reserve at the ramp stays");
        assertFalse(Containment.isBusy(new Position(1300, 1300), natural, Collections.emptyList()));
        assertFalse(Containment.isBusy(new Position(2250, 2000), natural,
                Collections.singletonList(new Position(2300, 2000))), "a drop at the natural itself pulls nobody away");
    }

    @Test
    void armyLeavesItsPlaceOnlyForAReason() {
        assertEquals(Squad.Status.CONTAIN, Containment.nextStatus(true, 0, false));
        assertEquals(Squad.Status.ATTACK, Containment.nextStatus(true, 0, true));
        assertEquals(Squad.Status.CONTAIN, Containment.nextStatus(true, 2, false), "close simulations change their winner");
        assertEquals(Squad.Status.REGROUP, Containment.nextStatus(true, 3, false));
        assertEquals(Squad.Status.REGROUP, Containment.nextStatus(false, 0, false));
    }

    @Test
    void attackStopsWhenTheWholeArmyLosesOrNobodyHelpsTheFirstSquad() {
        assertFalse(Containment.stopsAttack(false, 0, 7), "the rest of the army is on its way");
        assertTrue(Containment.stopsAttack(false, 0, 8));
        assertFalse(Containment.stopsAttack(false, 2, 2));
        assertTrue(Containment.stopsAttack(false, 3, 3));
        assertFalse(Containment.stopsAttack(true, 3, 8), "a maxed army trades");
    }

    @Test
    void maxedArmyAttacksUntilItLosesEnough() {
        assertFalse(Containment.isMaxed(false, 378));
        assertTrue(Containment.isMaxed(false, 380));
        assertTrue(Containment.isMaxed(true, 320));
        assertFalse(Containment.isMaxed(true, 318));
    }

    @Test
    void mergedSquadKeepsWaitingWhenMostOfItArrived() {
        int arrived = SquadManager.overlapScore(9, Squad.Status.ATTACK, 12, true);
        assertTrue(SquadManager.overlapScore(3, Squad.Status.CONTAIN, 12, true) > arrived);
        assertTrue(SquadManager.overlapScore(0, Squad.Status.CONTAIN, 12, true) < arrived);

        int atHome = SquadManager.overlapScore(11, Squad.Status.IDLE, 12, false);
        assertTrue(SquadManager.overlapScore(1, Squad.Status.CONTAIN, 12, false) < atHome, "one unit that comes back");
    }

    @Test
    void reinforcementsLeaveInGroups() {
        assertTrue(Containment.waitsForGroup(true, Squad.Status.IDLE, 2));
        assertFalse(Containment.waitsForGroup(true, Squad.Status.IDLE, 6));
        assertFalse(Containment.waitsForGroup(true, Squad.Status.ADVANCE, 2), "units on their way go on");
        assertFalse(Containment.waitsForGroup(false, Squad.Status.IDLE, 2));
    }

    @Test
    void simulatedAttackStartsNextToTheGoal() {
        assertArrayEquals(new int[]{1520, 0}, Containment.shiftNextTo(0, 0, 2000, 0));
        assertArrayEquals(new int[]{0, 0}, Containment.shiftNextTo(0, 0, 300, 0));
    }
}
