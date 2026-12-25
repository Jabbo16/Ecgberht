package ecgberht.BehaviourTrees.Repair;

import bwapi.Position;
import bwapi.Unit;
import bwapi.UnitType;
import bwapi.WalkPosition;
import bwem.ChokePoint;
import ecgberht.GameState;
import ecgberht.UnitInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Keeps the SCVs that repair a Bunker on the side away from the Lurkers, or from the choke when there are none. */
public class BunkerRepairSide {

    private static final int SCV_HALF_PX = 12;
    private static final int SPOT_STEP_PX = 24;
    private static final int LURKER_ALERT_PX = 352;
    private static final int IN_PLACE_PX = 12;
    private static final int TAKEN_PX = 20;
    private static final int NEAR_PX = 64;
    private static final int CHANGE_SIDE_FRAMES = 24 * 3;
    private static final int RETRY_FRAMES = 24 * 20;

    private final Map<Integer, Integer> changeStart = new HashMap<>();
    private final Map<Integer, Position> claimed = new HashMap<>();

    /** Places for an SCV around a building in the half away from the danger, the farthest first. */
    static List<Position> spotsAwayFrom(Position danger, int left, int top, int right, int bottom) {
        int x0 = left - SCV_HALF_PX, x1 = right + SCV_HALF_PX, y0 = top - SCV_HALF_PX, y1 = bottom + SCV_HALF_PX;
        List<Position> spots = new ArrayList<>();
        int columns = (x1 - x0) / SPOT_STEP_PX, rows = (y1 - y0) / SPOT_STEP_PX;
        for (int i = 0; i <= columns; i++) {
            int x = x0 + (x1 - x0) * i / columns;
            spots.add(new Position(x, y0));
            spots.add(new Position(x, y1));
        }
        for (int i = 1; i < rows; i++) {
            int y = y0 + (y1 - y0) * i / rows;
            spots.add(new Position(x0, y));
            spots.add(new Position(x1, y));
        }
        Position center = new Position((left + right) / 2, (top + bottom) / 2);
        spots.removeIf(p -> distance(p, danger) <= distance(center, danger));
        spots.sort(Comparator.comparingDouble((Position p) -> -distance(p, danger)));
        return spots;
    }

    private static double distance(Position a, Position b) {
        return Math.hypot(a.getX() - b.getX(), a.getY() - b.getY());
    }

    void forgetAllBut(Collection<Integer> repairerIds) {
        changeStart.keySet().retainAll(repairerIds);
        claimed.keySet().retainAll(repairerIds);
    }

    /** Where the SCV has to go before it repairs, or null when it can repair from where it is. */
    Position spotFor(GameState gs, Unit scv, Unit bunker) {
        Position lurker = nearestLurker(gs, bunker.getPosition());
        Position danger = lurker != null ? lurker : chokeOf(gs, bunker);
        boolean repairNow = lurker == null && bunker.getHitPoints() < bunker.getType().maxHitPoints();
        if (danger == null || !mayChangeSide(scv, bunker, repairNow, gs.frameCount)) return null;
        List<Unit> others = gs.eco.repairerTask.entrySet().stream()
                .filter(r -> bunker.equals(r.getValue()) && !scv.equals(r.getKey()))
                .map(Map.Entry::getKey).collect(Collectors.toList());
        Position spot = spotsAwayFrom(danger, bunker.getLeft(), bunker.getTop(), bunker.getRight(), bunker.getBottom())
                .stream().filter(p -> others.stream().noneMatch(o -> isTakenBy(o, p)) && isFree(gs, p))
                .findFirst().orElse(null);
        boolean inPlace = spot != null && scv.getDistance(bunker) <= IN_PLACE_PX
                && distance(scv.getPosition(), danger) + IN_PLACE_PX >= distance(spot, danger);
        if (spot == null || inPlace) {
            claimed.remove(scv.getID());
            return null;
        }
        claimed.put(scv.getID(), spot);
        return spot;
    }

    private boolean isTakenBy(Unit repairer, Position spot) {
        Position claim = claimed.getOrDefault(repairer.getID(), repairer.getPosition());
        return distance(claim, spot) < TAKEN_PX;
    }

    /** An SCV that cannot reach its place repairs from where it is and tries again later. */
    private boolean mayChangeSide(Unit scv, Unit bunker, boolean repairNow, int frame) {
        boolean near = scv.getDistance(bunker) <= NEAR_PX;
        if (near && repairNow) return false;
        Integer start = changeStart.get(scv.getID());
        if (start == null || !near || frame - start >= RETRY_FRAMES) {
            changeStart.put(scv.getID(), frame);
            return true;
        }
        return frame - start < CHANGE_SIDE_FRAMES;
    }

    private static Position nearestLurker(GameState gs, Position center) {
        return gs.unitStorage.getEnemyUnitsWithValidPosition().stream()
                .filter(e -> e.unitType == UnitType.Zerg_Lurker && distance(e.lastPosition, center) <= LURKER_ALERT_PX)
                .map((UnitInfo e) -> e.lastPosition).min(Comparator.comparingDouble(p -> distance(p, center))).orElse(null);
    }

    private static Position chokeOf(GameState gs, Unit bunker) {
        boolean inNatural = gs.naturalArea != null
                && gs.naturalArea.equals(gs.bwem.getMap().getArea(bunker.getTilePosition()));
        ChokePoint choke = inNatural ? gs.naturalChoke : gs.mainChoke;
        return choke == null ? null : choke.getCenter().toPosition();
    }

    private static boolean isFree(GameState gs, Position p) {
        if (!p.isValid(gs.getGame()) || !gs.getGame().isWalkable(new WalkPosition(p))) return false;
        return gs.getGame().getUnitsInRectangle(p.getX() - SCV_HALF_PX + 2, p.getY() - SCV_HALF_PX + 2,
                p.getX() + SCV_HALF_PX - 2, p.getY() + SCV_HALF_PX - 2).stream()
                .noneMatch(u -> (u.getType().isBuilding() && !u.isFlying()) || u.getType().isResourceContainer());
    }
}
