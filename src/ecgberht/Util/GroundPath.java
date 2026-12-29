package ecgberht.Util;

import bwapi.Position;
import bwapi.TilePosition;
import bwapi.WalkPosition;
import bwem.Area;
import bwem.BWMap;
import bwem.CPPath;
import bwem.ChokePoint;
import bwem.util.BwemExt;
import bwem.util.Utils;

import java.util.HashMap;
import java.util.Map;

/**
 * getPath and getPathLength of BWMap with the same results, keeping the nearest area of the places without one.
 * BWEM searches it tile by tile on every call. It only changes when a neutral unit dies, so call reset then.
 */
public class GroundPath {
    private static final Map<WalkPosition, Area> nearestByWalk = new HashMap<>();
    private static final Map<TilePosition, Area> nearestByTile = new HashMap<>();

    public static void reset() {
        nearestByWalk.clear();
        nearestByTile.clear();
    }

    public static Area nearestArea(BWMap map, TilePosition tile) {
        Area area = map.getArea(tile);
        return area != null ? area : nearestByTile.computeIfAbsent(tile, map::getNearestArea);
    }

    private static Area nearestArea(BWMap map, WalkPosition walk) {
        Area area = map.getArea(walk);
        return area != null ? area : nearestByWalk.computeIfAbsent(walk, map::getNearestArea);
    }

    /** @return the chokes to cross, or null where BWEM gives the empty path */
    public static CPPath path(BWMap map, Position a, Position b) {
        Area areaA = nearestArea(map, a.toWalkPosition());
        Area areaB = nearestArea(map, b.toWalkPosition());
        if (areaA.equals(areaB) || !areaA.isAccessibleFrom(areaB)) return null;
        ChokePoint[] ends = bestEnds(areaA, areaB, a, b);
        // With every choke blocked, BWEM reports the error itself
        return ends == null ? map.getPath(a, b) : ends[0].getPathTo(ends[1]);
    }

    public static int length(BWMap map, Position a, Position b) {
        Area areaA = nearestArea(map, a.toWalkPosition());
        Area areaB = nearestArea(map, b.toWalkPosition());
        if (areaA.equals(areaB)) return a.getApproxDistance(b);
        if (!areaA.isAccessibleFrom(areaB)) return -1;
        ChokePoint[] ends = bestEnds(areaA, areaB, a, b);
        if (ends == null) return map.getPathLength(a, b);
        int length = distanceThrough(ends[0], ends[1], a, b);
        if (ends[0].getPathTo(ends[1]).size() != 1) return length;
        if (!ends[0].equals(ends[1])) return map.getPathLength(a, b);
        Position end1 = BwemExt.center(ends[0].getNodePosition(ChokePoint.Node.END1));
        Position end2 = BwemExt.center(ends[0].getNodePosition(ChokePoint.Node.END2));
        if (Utils.intersect(a.getX(), a.getY(), b.getX(), b.getY(), end1.getX(), end1.getY(), end2.getX(), end2.getY())) {
            return a.getApproxDistance(b);
        }
        length = Math.min(length, a.getApproxDistance(end1) + b.getApproxDistance(end1));
        return Math.min(length, a.getApproxDistance(end2) + b.getApproxDistance(end2));
    }

    private static int distanceThrough(ChokePoint cpA, ChokePoint cpB, Position a, Position b) {
        return a.getApproxDistance(cpA.getCenter().toPosition()) + b.getApproxDistance(cpB.getCenter().toPosition())
                + cpA.distanceFrom(cpB);
    }

    // The first of the shortest pairs wins, as in BWEM
    private static ChokePoint[] bestEnds(Area areaA, Area areaB, Position a, Position b) {
        int best = Integer.MAX_VALUE;
        ChokePoint[] ends = null;
        for (ChokePoint cpA : areaA.getChokePoints()) {
            if (cpA.isBlocked()) continue;
            for (ChokePoint cpB : areaB.getChokePoints()) {
                if (cpB.isBlocked()) continue;
                int distance = distanceThrough(cpA, cpB, a, b);
                if (distance < best) {
                    best = distance;
                    ends = new ChokePoint[]{cpA, cpB};
                }
            }
        }
        return ends;
    }
}
