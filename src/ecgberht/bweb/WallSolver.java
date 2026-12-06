package ecgberht.bweb;

import bwem.Area;
import bwem.ChokePoint;
import ecgberht.Ecgberht;
import org.openbw.bwapi4j.BWMap;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;

import java.util.*;

public class WallSolver {

    private static final int SEARCH_RADIUS = 7;
    private static final int BFS_RADIUS = 15;
    private static final int MAX_CANDIDATES_PER_SIZE = 48;
    private static final int MAX_DFS_CHECKS = 4000;
    private static final long MAX_SOLVE_TIME_MS = 65L;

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

        // Verify inside and outside are currently connected before trying to wall them off
        if (isTightWall(Collections.emptyList(), Collections.emptyList(), chokeCenter, insideTile, outsideTile)) {
            return false;
        }

        List<List<UnitType>> combinations = Arrays.asList(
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
            BestWall candidate = findBestWall(choke, insideArea, pieces, chokeCenter, insideTile, outsideTile, deadline);
            if (candidate != null) {
                if (best == null || candidate.score < best.score) {
                    best = candidate;
                    bestPieces = pieces;
                }
                // Stop early if we found a Zealot-tight 2- or 3-piece Barracks wall
                if (best.maxGap < 23 && bestPieces.contains(UnitType.Terran_Barracks)) {
                    break;
                }
            }
        }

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
        TilePosition bunkerTile = findWallBunkerTile(best.placements, bestPieces, insideArea, insideTile, centroid);
        if (bunkerTile != null) {
            wall.getDefenses().add(bunkerTile);
        }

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
        BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();
        TilePosition best = null;
        double bestScore = Double.MAX_VALUE;
        Position targetHint = !targetArea.getBases().isEmpty()
                ? targetArea.getBases().get(0).getCenter()
                : targetArea.getTop().toPosition();

        for (int dx = -12; dx <= 12; dx++) {
            for (int dy = -12; dy <= 12; dy++) {
                TilePosition t = new TilePosition(chokeCenter.getX() + dx, chokeCenter.getY() + dy);
                if (!bwMap.isValidPosition(t)) continue;
                double distChoke = t.getDistance(chokeCenter);
                if (distChoke < 3.5 || distChoke > 12.0) continue;
                if (!BWEB.isWalkable(t, UnitType.Zerg_Zergling) || BWEB.isUsed(t, 1, 1) != null) continue;
                Area a = BWEB.mapBWEM.getMap().getArea(t);
                if (a == null || !a.equals(targetArea)) continue;

                double distHint = t.toPosition().getDistance(targetHint);
                double score = distHint + Math.abs(distChoke - 6.5) * 20.0;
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

        BestWall(List<TilePosition> placements, int maxGap, double score) {
            this.placements = placements;
            this.maxGap = maxGap;
            this.score = score;
        }
    }

    private static BestWall findBestWall(ChokePoint choke, Area insideArea, List<UnitType> pieces,
                                         TilePosition center, TilePosition insideTile, TilePosition outsideTile,
                                         long deadline) {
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

        dfs(pieces, 0, -1, current, candidatesPerPiece, insideArea, center, chokeGeo, insideTile, outsideTile, bestHolder, checks, deadline);
        return bestHolder[0];
    }

    private static List<TilePosition> buildCandidateList(UnitType type, TilePosition center, Set<TilePosition> chokeGeo,
                                                         TilePosition insideTile, TilePosition outsideTile) {
        BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();
        List<TilePosition> list = new ArrayList<>();
        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int y = center.getY() - SEARCH_RADIUS; y <= center.getY() + SEARCH_RADIUS; y++) {
                TilePosition t = new TilePosition(x, y);
                if (!bwMap.isValidPosition(t)) continue;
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
                            Area insideArea, TilePosition center, Set<TilePosition> chokeGeo,
                            TilePosition insideTile, TilePosition outsideTile,
                            BestWall[] bestHolder, int[] checks, long deadline) {
        if (checks[0] >= MAX_DFS_CHECKS || System.currentTimeMillis() > deadline) return;

        if (index == pieces.size()) {
            checks[0]++;
            if (!isTightWall(current, pieces, center, insideTile, outsideTile)) return;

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
            double score = gapPenalty + pieces.size() * 15.0 + distSum;
            if (bestHolder[0] == null || score < bestHolder[0].score) {
                bestHolder[0] = new BestWall(new ArrayList<>(current), maxGap, score);
            }
            return;
        }

        UnitType type = pieces.get(index);
        List<TilePosition> candidates = candidatesPerPiece.get(index);
        boolean sameAsPrev = index > 0 && pieces.get(index) == pieces.get(index - 1);
        int startIdx = sameAsPrev ? prevCandidateIdx + 1 : 0;

        for (int i = startIdx; i < candidates.size(); i++) {
            if (checks[0] >= MAX_DFS_CHECKS || System.currentTimeMillis() > deadline) return;
            TilePosition t = candidates.get(i);

            if (overlapsAny(t, type, current, pieces, index)) continue;

            // Each subsequent piece must touch at least one already-placed piece (tile gap == 0)
            if (index > 0) {
                boolean touches = false;
                for (int j = 0; j < index; j++) {
                    if (tileDistance(t, type, current.get(j), pieces.get(j)) == 0) {
                        touches = true;
                        break;
                    }
                }
                if (!touches) continue;
            } else {
                // First piece should be reasonably close to the choke
                if (distanceToChoke(t, type, center, chokeGeo) > 5.5) continue;
            }

            current.add(t);
            dfs(pieces, index + 1, i, current, candidatesPerPiece, insideArea, center, chokeGeo, insideTile, outsideTile, bestHolder, checks, deadline);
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
        BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();
        for (int x = pos.getX() - 1; x <= pos.getX() + type.tileWidth(); x++) {
            for (int y = pos.getY() - 1; y <= pos.getY() + type.tileHeight(); y++) {
                boolean insideFootprint = x >= pos.getX() && x < pos.getX() + type.tileWidth()
                        && y >= pos.getY() && y < pos.getY() + type.tileHeight();
                if (insideFootprint) continue;
                TilePosition adj = new TilePosition(x, y);
                if (!bwMap.isValidPosition(adj)) continue;
                if (!isWalkable(adj, current, pieces)) continue;
                Area a = BWEB.mapBWEM.getMap().getArea(adj);
                if (a != null && a.equals(insideArea)) return true;
            }
        }
        return false;
    }

    private static TilePosition findWallBunkerTile(List<TilePosition> wallPlacements, List<UnitType> wallPieces,
                                                   Area insideArea, TilePosition insideTile, Position wallCentroid) {
        BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();
        TilePosition centroidTile = wallCentroid.toTilePosition();
        TilePosition best = null;
        double bestScore = Double.MAX_VALUE;
        UnitType bunker = UnitType.Terran_Bunker;

        for (int dx = -7; dx <= 7; dx++) {
            for (int dy = -7; dy <= 7; dy++) {
                TilePosition t = new TilePosition(centroidTile.getX() + dx, centroidTile.getY() + dy);
                if (!bwMap.isValidPosition(t)) continue;
                if (!BWEB.isPlaceable(bunker, t, false)) continue;
                if (overlapsAny(t, bunker, wallPlacements, wallPieces, wallPlacements.size())) continue;
                Area a = BWEB.mapBWEM.getMap().getArea(t);
                if (a == null || !a.equals(insideArea)) continue;
                // Must be on the inside side of the wall (closer to insideTile than wallCentroid is, or close to inside)
                Position bCenter = new Position(t.getX() * 32 + 48, t.getY() * 32 + 32);
                double distToWall = bCenter.getDistance(wallCentroid);
                double distToInside = bCenter.getDistance(insideTile.toPosition());
                if (distToWall < 64 || distToWall > 224) continue;
                double score = distToWall + distToInside * 0.6;
                if (score < bestScore) {
                    bestScore = score;
                    best = t;
                }
            }
        }
        return best;
    }

    private static boolean isTightWall(List<TilePosition> current, List<UnitType> pieces,
                                       TilePosition center, TilePosition inside, TilePosition outside) {
        int[][] dirs = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        BWMap bwMap = Ecgberht.getGs().getGame().getBWMap();
        int mapW = bwMap.mapWidth();
        int mapH = bwMap.mapHeight();

        int minX = Math.max(0, center.getX() - BFS_RADIUS);
        int maxX = Math.min(mapW - 1, center.getX() + BFS_RADIUS);
        int minY = Math.max(0, center.getY() - BFS_RADIUS);
        int maxY = Math.min(mapH - 1, center.getY() + BFS_RADIUS);

        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        if (inside.getX() < minX || inside.getX() > maxX || inside.getY() < minY || inside.getY() > maxY) return false;
        if (outside.getX() < minX || outside.getX() > maxX || outside.getY() < minY || outside.getY() > maxY) return false;

        boolean[] visited = new boolean[w * h];
        ArrayDeque<TilePosition> q = new ArrayDeque<>();
        q.add(inside);
        visited[(inside.getY() - minY) * w + (inside.getX() - minX)] = true;

        while (!q.isEmpty()) {
            TilePosition curr = q.poll();
            if (curr.equals(outside)) return false;

            for (int[] d : dirs) {
                int nx = curr.getX() + d[0];
                int ny = curr.getY() + d[1];
                if (nx < minX || nx > maxX || ny < minY || ny > maxY) continue;
                int vIdx = (ny - minY) * w + (nx - minX);
                if (visited[vIdx]) continue;

                TilePosition next = new TilePosition(nx, ny);
                if (!isWalkable(next, current, pieces)) continue;

                if (d[0] != 0 && d[1] != 0) {
                    TilePosition adj1 = new TilePosition(curr.getX() + d[0], curr.getY());
                    TilePosition adj2 = new TilePosition(curr.getX(), curr.getY() + d[1]);
                    if (!isWalkable(adj1, current, pieces) || !isWalkable(adj2, current, pieces)) continue;
                }

                visited[vIdx] = true;
                q.add(next);
            }
        }
        return true;
    }

    private static boolean isWalkable(TilePosition t, List<TilePosition> current, List<UnitType> pieces) {
        if (!BWEB.isWalkable(t, UnitType.Zerg_Zergling)) return false;
        if (BWEB.isUsed(t, 1, 1) != null) return false;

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
