package ecgberht.Util;

import bwapi.Position;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class DetourSimTest {

    private static final int HALF_WIDTH_PX = 16;

    /** Tanks used to stay for minutes against the first of these buildings, which stand corner to corner. */
    @Test
    void tanksWalkAroundARowOfNeutralBuildings() {
        ThreatMap tm = new ThreatMap(128, 128);
        tm.stampStaticBlocker(47, 73, 4, 3);
        tm.stampStaticBlocker(51, 71, 4, 3);
        tm.stampStaticBlocker(55, 69, 4, 3);

        for (int goalY = 1600; goalY <= 3200; goalY += 200) {
            for (int startY = 2300; startY <= 2500; startY += 20) {
                for (int startX = 1300; startX <= 1480; startX += 30) {
                    assertTrue(arrives(tm, startX, startY, new Position(2800, goalY)),
                            "stuck from " + startX + "," + startY + " to 2800," + goalY);
                }
            }
        }
    }

    private static boolean arrives(ThreatMap tm, int x, int y, Position goal) {
        Position waypoint = goal;
        for (int frame = 0; frame < 1500; frame++) {
            Position from = new Position(x, y);
            if (from.getDistance(goal) < 200) return true;
            if (frame % 18 == 0) {
                waypoint = tm.lineCrossesStaticBlocker(from, goal) ? tm.detourWaypoint(tm.findSafePath(
                        x / 32, y / 32, goal.getX() / 32, goal.getY() / 32, false, false, 0.0), from) : goal;
            }
            double distance = Math.max(4.0, from.getDistance(waypoint));
            double stepX = 4 * (waypoint.getX() - x) / distance;
            double stepY = 4 * (waypoint.getY() - y) / distance;
            int nextX = x + (int) Math.round(stepX);
            int nextY = y + (int) Math.round(stepY);
            // Next to a wall, a unit slides along it
            if (isFree(tm, nextX, nextY)) {
                x = nextX;
                y = nextY;
            } else if (stepX != 0 && isFree(tm, x + (int) Math.signum(stepX), y)) {
                x += (int) Math.signum(stepX);
            } else if (isFree(tm, x, y + (int) Math.signum(stepY))) {
                y += (int) Math.signum(stepY);
            }
        }
        return false;
    }

    private static boolean isFree(ThreatMap tm, int x, int y) {
        for (int cornerX : new int[]{x - HALF_WIDTH_PX, x + HALF_WIDTH_PX - 1}) {
            for (int cornerY : new int[]{y - HALF_WIDTH_PX, y + HALF_WIDTH_PX - 1}) {
                if (tm.isStaticBlockerTile(cornerX / 32, cornerY / 32)) return false;
            }
        }
        return true;
    }
}
