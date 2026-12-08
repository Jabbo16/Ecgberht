package ecgberht.Util;

import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.UnitCommandType;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.Mechanical;
import org.openbw.bwapi4j.unit.SCV;
import org.openbw.bwapi4j.unit.Unit;
import org.openbw.bwapi4j.unit.UnitImpl;
import org.openbw.bwapi4j.unit.Worker;

import java.lang.reflect.Method;

/**
 * Non-queued replacements for BWAPI4J commands that hardcode {@code extra = -1}.
 * BWAPI reads {@code extra} as the shift-queue flag for Repair / Move / Return_Cargo /
 * Right_Click_Unit, so the stock {@code SCV.repair}, {@code Worker.returnCargo()},
 * {@code BuildingImpl.move} and {@code SCV.resumeBuilding} always shift-queue. Re-issuing
 * them every few frames fills the 8-slot waypoint queue ("Unit's waypoints full").
 */
public final class UnitCommands {

    private static final Method ISSUE_COMMAND;

    static {
        Method m = null;
        try {
            m = UnitImpl.class.getDeclaredMethod("issueCommand",
                    int.class, UnitCommandType.class, int.class, int.class, int.class, int.class);
            m.setAccessible(true);
        } catch (Exception e) {
            System.err.println("UnitCommands: issueCommand reflection unavailable, falling back to queued BWAPI4J calls");
        }
        ISSUE_COMMAND = m;
    }

    private UnitCommands() {
    }

    private static Boolean issue(Unit unit, UnitCommandType type, int targetId, int x, int y) {
        if (ISSUE_COMMAND == null || !(unit instanceof UnitImpl)) return null;
        try {
            return (Boolean) ISSUE_COMMAND.invoke(unit, unit.getId(), type, targetId, x, y, 0);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean repair(SCV scv, Mechanical target) {
        if (scv == null || target == null) return false;
        Boolean r = issue(scv, UnitCommandType.Repair, target.getId(), -1, -1);
        return r != null ? r : scv.repair(target);
    }

    public static boolean returnCargo(Worker worker) {
        if (worker == null) return false;
        return worker.returnCargo(false);
    }

    public static boolean move(Building building, Position p) {
        if (building == null || p == null) return false;
        Boolean r = issue(building, UnitCommandType.Move, -1, p.getX(), p.getY());
        if (r != null) return r;
        if (building instanceof org.openbw.bwapi4j.unit.FlyingBuilding) {
            return ((org.openbw.bwapi4j.unit.FlyingBuilding) building).move(p);
        }
        return false;
    }

    public static boolean resumeBuilding(SCV scv, Building building) {
        if (scv == null || building == null) return false;
        Boolean r = issue(scv, UnitCommandType.Right_Click_Unit, building.getId(), -1, -1);
        return r != null ? r : scv.resumeBuilding(building);
    }
}
