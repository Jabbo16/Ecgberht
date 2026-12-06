package ecgberht.bweb;

import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;

import java.util.*;
import java.util.function.Function;

public class PathFind {
    private static final int[][] EIGHT_DIR = {
        {0, 1}, {1, 0}, {-1, 0}, {0, -1}, {-1, -1}, {-1, 1}, {1, -1}, {1, 1}
    };

    private static class Node implements Comparable<Node> {
        TilePosition tile;
        double f;

        public Node(TilePosition tile, double f) {
            this.tile = tile;
            this.f = f;
        }

        @Override
        public int compareTo(Node rhs) {
            return Double.compare(this.f, rhs.f);
        }
    }

    private static class TileData {
        TilePosition parent;
        double g;
        int lastVisitedId = 0;
        boolean isClosed = false;
    }

    private static int currentId = 0;
    private static TileData[] tileData = new TileData[65536];
    private static Map<Integer, Set<Long>> notReachable = new HashMap<>();

    public static void reset() {
        currentId = 0;
        notReachable.clear();
        for (int i = 0; i < tileData.length; i++) {
            if (tileData[i] != null) {
                tileData[i].lastVisitedId = 0;
                tileData[i].isClosed = false;
                tileData[i].parent = null;
            }
        }
    }

    public static class Path {
        private List<TilePosition> tiles = new ArrayList<>();
        private double dist = 0.0;
        private boolean reachable = false;
        private boolean diagonal = true;
        private boolean cached = true;
        private boolean reverse = false;
        private TilePosition source;
        private TilePosition target;
        private UnitType type;

        public Path(TilePosition source, TilePosition target, UnitType type, boolean diagonal, boolean cached) {
            this.source = source;
            this.target = target;
            this.type = type;
            this.diagonal = diagonal;
            this.cached = cached;
        }

        public List<TilePosition> getTiles() { return tiles; }
        public double getDistance() { return dist; }
        public boolean isReachable() { return reachable; }
        public TilePosition getSource() { return source; }
        public TilePosition getTarget() { return target; }
        public void setReverse(boolean reverse) { this.reverse = reverse; }

        private int oneDim(TilePosition tile) {
            return (tile.getY() * ecgberht.Ecgberht.getGs().getGame().getBWMap().mapWidth()) + tile.getX();
        }

        private long pairKey(TilePosition a, TilePosition b) {
            int ia = oneDim(a);
            int ib = oneDim(b);
            int lo = Math.min(ia, ib);
            int hi = Math.max(ia, ib);
            return (((long) lo) << 20) | (hi & 0xFFFFFL);
        }

        private boolean expectReachable(TilePosition src, TilePosition tgt) {
            if (!cached) return true;
            int frame = ecgberht.Ecgberht.getGs().frameCount;
            Set<Long> nr = notReachable.getOrDefault(frame, Collections.emptySet());
            return !nr.contains(pairKey(src, tgt));
        }

        public void generateAS(Function<TilePosition, Double> heuristic, Function<TilePosition, Boolean> isWalkable) {
            if (source == null || target == null
                    || !ecgberht.Ecgberht.getGs().getGame().getBWMap().isValidPosition(source)
                    || !ecgberht.Ecgberht.getGs().getGame().getBWMap().isValidPosition(target)
                    || !expectReachable(source, target)) {
                return;
            }

            currentId++;
            if (currentId == Integer.MAX_VALUE) {
                currentId = 1;
                for (int i = 0; i < tileData.length; i++) {
                    tileData[i] = new TileData();
                }
            } else if (tileData[0] == null) {
                for (int i = 0; i < tileData.length; i++) {
                    tileData[i] = new TileData();
                }
            }

            PriorityQueue<Node> openQueue = new PriorityQueue<>();

            dist = 0.0;
            reachable = false;
            tiles.clear();

            int startIdx = oneDim(target);
            if (startIdx < 0 || startIdx >= tileData.length) return;
            tileData[startIdx].g = 0;
            tileData[startIdx].lastVisitedId = currentId;
            tileData[startIdx].isClosed = false;
            tileData[startIdx].parent = target;

            double h = source.toPosition().getDistance(target.toPosition());
            openQueue.add(new Node(target, h));

            int dirLimit = diagonal ? EIGHT_DIR.length : 4;
            while (!openQueue.isEmpty()) {
                Node current = openQueue.poll();
                int currIdx = oneDim(current.tile);

                if (tileData[currIdx].isClosed && tileData[currIdx].lastVisitedId == currentId) continue;

                if (current.tile.equals(source)) {
                    reachable = true;
                    dist = tileData[currIdx].g;
                    TilePosition step = current.tile;
                    while (!step.equals(target)) {
                        tiles.add(step);
                        step = tileData[oneDim(step)].parent;
                    }
                    tiles.add(target);
                    if (reverse) Collections.reverse(tiles);
                    return;
                }

                tileData[currIdx].isClosed = true;

                for (int i = 0; i < dirLimit; i++) {
                    int[] d = EIGHT_DIR[i];
                    TilePosition next = new TilePosition(current.tile.getX() + d[0], current.tile.getY() + d[1]);
                    if (!ecgberht.Ecgberht.getGs().getGame().getBWMap().isValidPosition(next)) continue;

                    double moveCost = ((d[0] != 0 && d[1] != 0) ? 45.248 : 32.0) + heuristic.apply(next);
                    double currG = tileData[currIdx].g + moveCost;
                    int nextIdx = oneDim(next);
                    if (nextIdx < 0 || nextIdx >= tileData.length) continue;
                    TileData nextData = tileData[nextIdx];

                    if (!isWalkable.apply(next)) continue;
                    if (d[0] != 0 && d[1] != 0) {
                        if (!isWalkable.apply(new TilePosition(current.tile.getX() + d[0], current.tile.getY()))
                                || !isWalkable.apply(new TilePosition(current.tile.getX(), current.tile.getY() + d[1])))
                            continue;
                    }

                    if (nextData.lastVisitedId != currentId || currG < nextData.g) {
                        nextData.parent = current.tile;
                        nextData.g = currG;
                        nextData.lastVisitedId = currentId;
                        nextData.isClosed = false;

                        double nextH = source.toPosition().getDistance(next.toPosition());
                        openQueue.add(new Node(next, currG + nextH));
                    }
                }
            }

            if (cached) {
                int frame = ecgberht.Ecgberht.getGs().frameCount;
                notReachable.keySet().removeIf(f -> f != frame);
                notReachable.computeIfAbsent(frame, k -> new HashSet<>()).add(pairKey(source, target));
            }
        }

        public boolean terrainWalkable(TilePosition tile) {
            return BWEB.isWalkable(tile, type);
        }

        public boolean unitWalkable(TilePosition tile) {
            return tile.equals(source)
                    || (BWEB.isWalkable(tile, type) && BWEB.isUsed(tile, type.tileWidth(), type.tileHeight()) == null);
        }
    }
}
