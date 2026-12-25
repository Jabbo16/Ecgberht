package ecgberht.bweb;

import bwem.Area;
import bwem.ChokePoint;
import ecgberht.Ecgberht;
import bwapi.Game;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.UnitType;

import java.util.*;
import java.util.function.Predicate;

public class WallSolver {

    private static final int SEARCH_RADIUS = 7;
    private static final int BFS_RADIUS = 15;
    private static final int MAX_CANDIDATES_PER_SIZE = 48;
    private static final int MAX_DFS_CHECKS = 4000;
    private static final long MAX_SOLVE_TIME_MS = 10000L; // Runs before the first frame, and the slowest ladder map takes 3,500 ms
    private static final int OPENING_RESERVE_TILES = 3;

    public static boolean solveWall(Wall wall) {
        if (wall == null || wall.getChoke() == null || wall.getArea() == null) return false;

        ChokePoint choke = wall.getChoke();
        Area insideArea = wall.getArea();
        Area outsideArea = getOtherArea(choke, insideArea);
        if (outsideArea == null) return false;

        TilePosition chokeCenter = choke.getCenter().toTilePosition();
        TilePosition insideTile = findAreaAnchorTile(chokeCenter, insideArea);
        TilePosition outsideTile = findAreaAnchorTile(chokeCenter, outsideArea);
        if (insideTile == null || outsideTile == null) return false;

        // Skip chokes that are closed or already as narrow as a wall opening
        boolean[][] terrain = readTerrain(chokeCenter);
        if (WallOpening.findPath(terrain, WallOpening.MAX_SIZE + 1,
                toGrid(insideTile, chokeCenter), toGrid(outsideTile, chokeCenter)).isEmpty()) {
            return false;
        }

        List<List<UnitType>> combinations = Arrays.asList(
                Collections.singletonList(UnitType.Terran_Barracks),
                Arrays.asList(UnitType.Terran_Barracks, UnitType.Terran_Supply_Depot),
                Arrays.asList(UnitType.Terran_Barracks, UnitType.Terran_Supply_Depot, UnitType.Terran_Supply_Depot),
                Arrays.asList(UnitType.Terran_Supply_Depot, UnitType.Terran_Supply_Depot),
                Arrays.asList(UnitType.Terran_Supply_Depot, UnitType.Terran_Supply_Depot, UnitType.Terran_Supply_Depot)
        );

        BestWall best = null;
        List<UnitType> bestPieces = null;
        long deadline = System.currentTimeMillis() + MAX_SOLVE_TIME_MS;

        for (List<UnitType> pieces : combinations) {
            if (System.currentTimeMillis() > deadline) break;
            BestWall candidate = findBestWall(choke, insideArea, pieces, chokeCenter, terrain, insideTile, outsideTile, deadline);
            if (candidate != null) {
                if (best == null || candidate.score < best.score) {
                    best = candidate;
                    bestPieces = pieces;
                }
                // Stop early if we found a Barracks wall without gaps between its pieces
                if (best.maxGap < 23 && bestPieces.contains(UnitType.Terran_Barracks)) {
                    break;
                }
            }
        }

        if (System.currentTimeMillis() > deadline) System.err.println("Wall search cut after " + MAX_SOLVE_TIME_MS + " ms");
        if (best == null || bestPieces == null) {
            return false;
        }

        int sumX = 0, sumY = 0;
        for (int i = 0; i < bestPieces.size(); i++) {
            UnitType type = bestPieces.get(i);
            TilePosition pos = best.placements.get(i);
            if (type.tileWidth() >= 4) {
                wall.getLargeDisplays().put(pos, type);
            } else if (type.tileWidth() == 3) {
                wall.getMediumDisplays().put(pos, type);
            } else {
                wall.getSmallDisplays().put(pos, type);
            }
            sumX += pos.getX() * 32 + type.tileWidth() * 16;
            sumY += pos.getY() * 32 + type.tileHeight() * 16;
        }
        Position centroid = new Position(sumX / bestPieces.size(), sumY / bestPieces.size());
        wall.setCentroid(centroid);

        // Find a defensive Bunker tile just behind the wall inside insideArea
        WallOpening opening = best.opening;
        boolean[][] free = withPieces(terrain, best.placements, bestPieces, chokeCenter);
        int[] from = toGrid(insideTile, chokeCenter), to = toGrid(outsideTile, chokeCenter);
        TilePosition bunkerTile = findWallBunkerTile(best.placements, bestPieces, insideArea, insideTile, centroid,
                t -> !WallOpening.findPath(withBunker(free, t, chokeCenter), opening.size, from, to).isEmpty());
        if (bunkerTile != null) {
            wall.getDefenses().add(bunkerTile);
        }
        boolean[][] freeWithBunker = bunkerTile == null ? free : withBunker(free, bunkerTile, chokeCenter);
        reserveOpening(wall, opening, WallOpening.findPath(freeWithBunker, opening.size, from, to), chokeCenter);

        return true;
    }

    private static Area getOtherArea(ChokePoint choke, Area area) {
        Area first = choke.getAreas().getFirst();
        Area second = choke.getAreas().getSecond();
        if (area.equals(first)) return second;
        if (area.equals(second)) return first;
        return null;
    }

    private static TilePosition findAreaAnchorTile(TilePosition chokeCenter, Area targetArea) {
        Game bwMap = Ecgberht.getGs().getGame();
        TilePosition best = null;
        double bestScore = Double.MAX_VALUE;
        Position targetHint = !targetArea.getBases().isEmpty()
                ? targetArea.getBases().get(0).getCenter()
                : targetArea.getTop().toPosition();

        for (int dx = -12; dx <= 12; dx++) {
            for (int dy = -12; dy <= 12; dy++) {
                TilePosition t = new TilePosition(chokeCenter.getX() + dx, chokeCenter.getY() + dy);
                if (!t.isValid(bwMap)) continue;
                double distChoke = t.getDistance(chokeCenter);
                if (distChoke < 3.5 || distChoke > 12.0) continue;
                if (!isWalkable(t, Collections.emptyList(), Collections.emptyList())) continue;
                Area a = BWEB.mapBWEM.getMap().getArea(t);
                if (a == null || !a.equals(targetArea)) continue;

                double distHint = t.toPosition().getApproxDistance(targetHint);
                double score = distHint + Math.abs(distChoke - 6.5) * 20.0 + (hasRoomAround(t) ? 0.0 : 1000.0);
                if (score < bestScore) {
                    bestScore = score;
                    best = t;
                }
            }
        }
        return best;
    }

    private static class BestWall {
        List<TilePosition> placements;
        int maxGap;
        double score;
        WallOpening opening;

        BestWall(List<TilePosition> placements, int maxGap, double score, WallOpening opening) {
            this.placements = placements;
            this.maxGap = maxGap;
            this.score = score;
            this.opening = opening;
        }
    }

    private static BestWall findBestWall(ChokePoint choke, Area insideArea, List<UnitType> pieces,
                                         TilePosition center, boolean[][] terrain,
                                         TilePosition insideTile, TilePosition outsideTile, long deadline) {
        Set<TilePosition> chokeGeo = BWEB.getChokeTiles(choke);
        List<TilePosition> largeCandidates = buildCandidateList(UnitType.Terran_Barracks, center, chokeGeo, insideTile, outsideTile);
        List<TilePosition> mediumCandidates = buildCandidateList(UnitType.Terran_Supply_Depot, center, chokeGeo, insideTile, outsideTile);

        List<List<TilePosition>> candidatesPerPiece = new ArrayList<>(pieces.size());
        for (UnitType piece : pieces) {
            List<TilePosition> list = piece.tileWidth() >= 4 ? largeCandidates : mediumCandidates;
            if (list.isEmpty()) return null;
            candidatesPerPiece.add(list);
        }

        List<TilePosition> current = new ArrayList<>(pieces.size());
        BestWall[] bestHolder = new BestWall[1];
        int[] checks = new int[1];

        dfs(pieces, 0, -1, current, candidatesPerPiece, insideArea, center, terrain, chokeGeo, insideTile, outsideTile, bestHolder, checks, deadline);
        return bestHolder[0];
    }

    private static List<TilePosition> buildCandidateList(UnitType type, TilePosition center, Set<TilePosition> chokeGeo,
                                                         TilePosition insideTile, TilePosition outsideTile) {
        Game bwMap = Ecgberht.getGs().getGame();
        List<TilePosition> list = new ArrayList<>();
        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int y = center.getY() - SEARCH_RADIUS; y <= center.getY() + SEARCH_RADIUS; y++) {
                TilePosition t = new TilePosition(x, y);
                if (!t.isValid(bwMap)) continue;
                if (!BWEB.isPlaceable(type, t, false)) continue;
                if (containsTile(t, type, insideTile) || containsTile(t, type, outsideTile)) continue;
                list.add(t);
            }
        }
        list.sort(Comparator.comparingDouble(t -> distanceToChoke(t, type, center, chokeGeo)));
        if (list.size() > MAX_CANDIDATES_PER_SIZE) {
            return new ArrayList<>(list.subList(0, MAX_CANDIDATES_PER_SIZE));
        }
        return list;
    }

    private static double distanceToChoke(TilePosition t, UnitType type, TilePosition center, Set<TilePosition> chokeGeo) {
        double cx = t.getX() + type.tileWidth() / 2.0;
        double cy = t.getY() + type.tileHeight() / 2.0;
        if (chokeGeo.isEmpty()) {
            return Math.hypot(cx - center.getX(), cy - center.getY());
        }
        double best = Double.MAX_VALUE;
        for (TilePosition ct : chokeGeo) {
            double d = Math.hypot(cx - ct.getX(), cy - ct.getY());
            if (d < best) best = d;
        }
        return best;
    }

    private static void dfs(List<UnitType> pieces, int index, int prevCandidateIdx,
                            List<TilePosition> current, List<List<TilePosition>> candidatesPerPiece,
                            Area insideArea, TilePosition center, boolean[][] terrain, Set<TilePosition> chokeGeo,
                            TilePosition insideTile, TilePosition outsideTile,
                            BestWall[] bestHolder, int[] checks, long deadline) {
        if (checks[0] >= MAX_DFS_CHECKS || System.currentTimeMillis() > deadline) return;

        if (index == pieces.size()) {
            checks[0]++;
            WallOpening opening = WallOpening.find(withPieces(terrain, current, pieces, center),
                    toGrid(insideTile, center), toGrid(outsideTile, center));
            if (opening == null) return;

            int maxGap = computeMaxAdjacentGap(current, pieces);
            double distSum = 0.0;
            boolean barracksHasInsideExit = true;
            for (int i = 0; i < pieces.size(); i++) {
                distSum += distanceToChoke(current.get(i), pieces.get(i), center, chokeGeo);
                if (pieces.get(i) == UnitType.Terran_Barracks) {
                    barracksHasInsideExit = hasWalkableSideInArea(current.get(i), pieces.get(i), insideArea, current, pieces);
                }
            }
            if (!barracksHasInsideExit) return;

            // Lower score is better: prioritize smallest maxGap (tightness), then fewer pieces, then proximity to choke
            double gapPenalty = maxGap >= 23 ? 1000.0 + maxGap * 10.0 : maxGap * 10.0;
            double score = gapPenalty + pieces.size() * 15.0 + distSum + opening.size * 10.0;
            if (bestHolder[0] == null || score < bestHolder[0].score) {
                bestHolder[0] = new BestWall(new ArrayList<>(current), maxGap, score, opening);
            }
            return;
        }

        UnitType type = pieces.get(index);
        List<TilePosition> candidates = candidatesPerPiece.get(index);
        boolean sameAsPrev = index > 0 && pieces.get(index) == pieces.get(index - 1);

        for (int i = 0; i < candidates.size(); i++) {
            if (checks[0] >= MAX_DFS_CHECKS || System.currentTimeMillis() > deadline) return;
            TilePosition t = candidates.get(i);

            if (overlapsAny(t, type, current, pieces, index)) continue;

            // Each subsequent piece must touch at least one already-placed piece (tile gap == 0)
            if (index > 0) {
                boolean touchesPrev = tileDistance(t, type, current.get(index - 1), pieces.get(index - 1)) == 0;
                boolean touchesOlder = false;
                for (int j = 0; j < index - 1 && !touchesOlder; j++) {
                    touchesOlder = tileDistance(t, type, current.get(j), pieces.get(j)) == 0;
                }
                if (!touchesPrev && !touchesOlder) continue;
                // The same two pieces are also tried in the other order
                if (sameAsPrev && i < prevCandidateIdx && (index == 1 || touchesOlder)) continue;
            } else {
                // First piece should be reasonably close to the choke
                if (distanceToChoke(t, type, center, chokeGeo) > 5.5) continue;
            }

            current.add(t);
            dfs(pieces, index + 1, i, current, candidatesPerPiece, insideArea, center, terrain, chokeGeo, insideTile, outsideTile, bestHolder, checks, deadline);
            current.remove(current.size() - 1);
        }
    }

    private static boolean overlapsAny(TilePosition t, UnitType type, List<TilePosition> current, List<UnitType> pieces, int count) {
        int x1 = t.getX(), y1 = t.getY(), w1 = type.tileWidth(), h1 = type.tileHeight();
        for (int i = 0; i < count; i++) {
            TilePosition p = current.get(i);
            UnitType pt = pieces.get(i);
            if (x1 < p.getX() + pt.tileWidth() && x1 + w1 > p.getX()
                    && y1 < p.getY() + pt.tileHeight() && y1 + h1 > p.getY()) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsTile(TilePosition origin, UnitType type, TilePosition tile) {
        return tile.getX() >= origin.getX() && tile.getX() < origin.getX() + type.tileWidth()
                && tile.getY() >= origin.getY() && tile.getY() < origin.getY() + type.tileHeight();
    }

    private static int tileDistance(TilePosition t1, UnitType type1, TilePosition t2, UnitType type2) {
        int dx = Math.max(0, Math.max(t1.getX() - (t2.getX() + type2.tileWidth()), t2.getX() - (t1.getX() + type1.tileWidth())));
        int dy = Math.max(0, Math.max(t1.getY() - (t2.getY() + type2.tileHeight()), t2.getY() - (t1.getY() + type1.tileHeight())));
        return Math.max(dx, dy);
    }

    private static int computeMaxAdjacentGap(List<TilePosition> placements, List<UnitType> pieces) {
        int maxGap = 0;
        for (int i = 0; i < placements.size(); i++) {
            for (int j = i + 1; j < placements.size(); j++) {
                TilePosition a = placements.get(i);
                UnitType ta = pieces.get(i);
                TilePosition b = placements.get(j);
                UnitType tb = pieces.get(j);

                boolean xOverlap = a.getX() < b.getX() + tb.tileWidth() && a.getX() + ta.tileWidth() > b.getX();
                boolean yOverlap = a.getY() < b.getY() + tb.tileHeight() && a.getY() + ta.tileHeight() > b.getY();

                if (yOverlap && a.getX() + ta.tileWidth() == b.getX()) {
                    int gap = rightPad(ta) + leftPad(tb);
                    if (gap > maxGap) maxGap = gap;
                } else if (yOverlap && b.getX() + tb.tileWidth() == a.getX()) {
                    int gap = rightPad(tb) + leftPad(ta);
                    if (gap > maxGap) maxGap = gap;
                } else if (xOverlap && a.getY() + ta.tileHeight() == b.getY()) {
                    int gap = downPad(ta) + upPad(tb);
                    if (gap > maxGap) maxGap = gap;
                } else if (xOverlap && b.getY() + tb.tileHeight() == a.getY()) {
                    int gap = downPad(tb) + upPad(ta);
                    if (gap > maxGap) maxGap = gap;
                } else if (tileDistance(a, ta, b, tb) == 0) {
                    // Diagonal corner touch leaves a passable corner gap for small units
                    int hGap = (a.getX() + ta.tileWidth() == b.getX())
                            ? (rightPad(ta) + leftPad(tb))
                            : (rightPad(tb) + leftPad(ta));
                    int vGap = (a.getY() + ta.tileHeight() == b.getY())
                            ? (downPad(ta) + upPad(tb))
                            : (downPad(tb) + upPad(ta));
                    int diagGap = hGap + vGap;
                    if (diagGap > maxGap) maxGap = diagGap;
                }
            }
        }
        return maxGap;
    }

    private static int leftPad(UnitType t) { return t.tileWidth() * 16 - t.dimensionLeft(); }
    private static int rightPad(UnitType t) { return t.tileWidth() * 16 - 1 - t.dimensionRight(); }
    private static int upPad(UnitType t) { return t.tileHeight() * 16 - t.dimensionUp(); }
    private static int downPad(UnitType t) { return t.tileHeight() * 16 - 1 - t.dimensionDown(); }

    private static boolean hasWalkableSideInArea(TilePosition pos, UnitType type, Area insideArea,
                                                 List<TilePosition> current, List<UnitType> pieces) {
        Game bwMap = Ecgberht.getGs().getGame();
        for (int x = pos.getX() - 1; x <= pos.getX() + type.tileWidth(); x++) {
            for (int y = pos.getY() - 1; y <= pos.getY() + type.tileHeight(); y++) {
                boolean insideFootprint = x >= pos.getX() && x < pos.getX() + type.tileWidth()
                        && y >= pos.getY() && y < pos.getY() + type.tileHeight();
                if (insideFootprint) continue;
                TilePosition adj = new TilePosition(x, y);
                if (!adj.isValid(bwMap)) continue;
                if (!isWalkable(adj, current, pieces)) continue;
                Area a = BWEB.mapBWEM.getMap().getArea(adj);
                if (a != null && a.equals(insideArea)) return true;
            }
        }
        return false;
    }

    private static TilePosition findWallBunkerTile(List<TilePosition> wallPlacements, List<UnitType> wallPieces,
                                                   Area insideArea, TilePosition insideTile, Position wallCentroid,
                                                   Predicate<TilePosition> keepsOpening) {
        Game bwMap = Ecgberht.getGs().getGame();
        TilePosition centroidTile = wallCentroid.toTilePosition();
        TilePosition best = null;
        double bestScore = Double.MAX_VALUE;
        UnitType bunker = UnitType.Terran_Bunker;

        for (int dx = -7; dx <= 7; dx++) {
            for (int dy = -7; dy <= 7; dy++) {
                TilePosition t = new TilePosition(centroidTile.getX() + dx, centroidTile.getY() + dy);
                if (!t.isValid(bwMap)) continue;
                if (!BWEB.isPlaceable(bunker, t, false)) continue;
                if (overlapsAny(t, bunker, wallPlacements, wallPieces, wallPlacements.size())) continue;
                Area a = BWEB.mapBWEM.getMap().getArea(t);
                if (a == null || !a.equals(insideArea)) continue;
                // Must be on the inside side of the wall (closer to insideTile than wallCentroid is, or close to inside)
                Position bCenter = new Position(t.getX() * 32 + 48, t.getY() * 32 + 32);
                double distToWall = bCenter.getApproxDistance(wallCentroid);
                double distToInside = bCenter.getApproxDistance(insideTile.toPosition());
                if (distToWall < 64 || distToWall > 224) continue;
                double score = distToWall + distToInside * 0.6;
                if (score < bestScore && keepsOpening.test(t)) {
                    bestScore = score;
                    best = t;
                }
            }
        }
        return best;
    }

    /** Walkable tiles around the choke, indexed from its top-left corner. */
    private static boolean[][] readTerrain(TilePosition center) {
        int size = 2 * BFS_RADIUS + 1;
        boolean[][] free = new boolean[size][size];
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < size; y++) {
                TilePosition t = new TilePosition(center.getX() - BFS_RADIUS + x, center.getY() - BFS_RADIUS + y);
                free[x][y] = isWalkable(t, Collections.emptyList(), Collections.emptyList());
            }
        }
        return free;
    }

    private static int[] toGrid(TilePosition t, TilePosition center) {
        return new int[]{t.getX() - center.getX() + BFS_RADIUS, t.getY() - center.getY() + BFS_RADIUS};
    }

    private static boolean[][] withPieces(boolean[][] free, List<TilePosition> placements, List<UnitType> pieces,
                                          TilePosition center) {
        boolean[][] result = free;
        for (int i = 0; i < placements.size(); i++) {
            int[] at = toGrid(placements.get(i), center);
            result = WallOpening.without(result, at[0], at[1], pieces.get(i).tileWidth(), pieces.get(i).tileHeight());
        }
        return result;
    }

    private static boolean[][] withBunker(boolean[][] free, TilePosition t, TilePosition center) {
        return withPieces(free, Collections.singletonList(t), Collections.singletonList(UnitType.Terran_Bunker), center);
    }

    /** The search for wide gaps moves a square of this size, so it has to fit on the start and end tiles. */
    private static boolean hasRoomAround(TilePosition t) {
        int size = WallOpening.MAX_SIZE + 1;
        for (int x = t.getX() - size + 1; x <= t.getX(); x++) {
            for (int y = t.getY() - size + 1; y <= t.getY(); y++) {
                if (isSquareFree(x, y, size)) return true;
            }
        }
        return false;
    }

    private static boolean isSquareFree(int left, int top, int size) {
        for (int x = left; x < left + size; x++) {
            for (int y = top; y < top + size; y++) {
                if (!isWalkable(new TilePosition(x, y), Collections.emptyList(), Collections.emptyList())) return false;
            }
        }
        return true;
    }

    /** Command Center sites and pieces of walls solved before are empty now, but will be solid later. */
    private static boolean isPlannedBuilding(TilePosition t) {
        for (Station s : Station.Stations.getStations()) {
            TilePosition cc = s.getBase().getLocation();
            if (containsTile(cc, UnitType.Terran_Command_Center, t)) return true;
            if (containsTile(new TilePosition(cc.getX() + 4, cc.getY() + 1), UnitType.Terran_Comsat_Station, t)) return true;
        }
        for (Wall w : Wall.Walls.getWalls()) {
            for (TilePosition p : w.getLargeDisplays().keySet()) if (containsTile(p, UnitType.Terran_Barracks, t)) return true;
            for (TilePosition p : w.getMediumDisplays().keySet()) if (containsTile(p, UnitType.Terran_Supply_Depot, t)) return true;
            for (TilePosition p : w.getDefenses()) if (containsTile(p, UnitType.Terran_Bunker, t)) return true;
        }
        return false;
    }

    /** Keeps the opening and the first tiles of the way to it free of our own buildings. */
    private static void reserveOpening(Wall wall, WallOpening opening, List<int[]> path, TilePosition center) {
        int left = center.getX() - BFS_RADIUS, top = center.getY() - BFS_RADIUS;
        wall.setDoor(new TilePosition(left + opening.x, top + opening.y));
        for (int[] square : path) {
            if (Math.max(Math.abs(square[0] - opening.x), Math.abs(square[1] - opening.y)) > OPENING_RESERVE_TILES) continue;
            for (int x = 0; x < opening.size; x++) {
                for (int y = 0; y < opening.size; y++) {
                    wall.getOpening().add(new TilePosition(left + square[0] + x, top + square[1] + y));
                }
            }
        }
    }

    private static boolean isWalkable(TilePosition t, List<TilePosition> current, List<UnitType> pieces) {
        if (!BWEB.isWalkable(t, UnitType.Zerg_Zergling)) return false;
        if (BWEB.isUsed(t, 1, 1) != null) return false;
        if (isPlannedBuilding(t)) return false;

        for (int i = 0; i < current.size(); i++) {
            TilePosition p = current.get(i);
            UnitType pt = pieces.get(i);
            if (t.getX() >= p.getX() && t.getX() < p.getX() + pt.tileWidth()
                    && t.getY() >= p.getY() && t.getY() < p.getY() + pt.tileHeight()) {
                return false;
            }
        }
        return true;
    }
}
