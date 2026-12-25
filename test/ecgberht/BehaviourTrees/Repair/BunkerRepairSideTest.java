package ecgberht.BehaviourTrees.Repair;

import bwapi.Position;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class BunkerRepairSideTest {

    @Test
    void firstSpotsAreOnTheSideAwayFromTheDanger() {
        List<Position> dangerOnTheLeft = BunkerRepairSide.spotsAwayFrom(new Position(800, 1000), 968, 976, 1032, 1016);
        List<Position> dangerBelow = BunkerRepairSide.spotsAwayFrom(new Position(1000, 1200), 968, 976, 1032, 1016);
        for (int i = 0; i < 3; i++) {
            assertTrue(dangerOnTheLeft.get(i).getX() > 1032);
            assertTrue(dangerBelow.get(i).getY() < 976);
        }
        assertTrue(dangerOnTheLeft.stream().allMatch(p -> p.getX() >= 1000));
        assertEquals(dangerOnTheLeft.size(), dangerOnTheLeft.stream().distinct().count());
    }
}
