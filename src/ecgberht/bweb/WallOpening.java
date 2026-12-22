package ecgberht.bweb;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Square of free tiles that is the only way through a wall. */
final class WallOpening {

    static final int MIN_SIZE = 2; // Tanks get stuck in 1 tile between buildings
    static final int MAX_SIZE = 3;
    private static final int[][] DIRS = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};

    final int x;
    final int y;
    final int size;

    private WallOpening(int x, int y, int size) {
        this.x = x;
        this.y = y;
        this.size = size;
    }

    /** Returns null when the wall is closed, too open, or has more than one way through. */
    static WallOpening find(boolean[][] free, int[] from, int[] to) {
        if (!findPath(free, MAX_SIZE + 1, from, to).isEmpty()) return null;
        for (int size = MAX_SIZE; size >= MIN_SIZE; size--) {
            List<int[]> path = findPath(free, size, from, to);
            if (path.isEmpty()) continue;
            for (int[] square : path) {
                if (contains(square[0], square[1], size, from) || contains(square[0], square[1], size, to)) continue;
                if (countBlockedAround(free, square, size) < 2) continue;
                if (findPath(without(free, square[0], square[1], size, size), 1, from, to).isEmpty()) {
                    return new WallOpening(square[0], square[1], size);
                }
            }
            return null;
        }
        return null;
    }

    /** Top-left tiles of the squares that lead from one tile to the other, or empty if a square of that size cannot pass. */
    static List<int[]> findPath(boolean[][] free, int size, int[] from, int[] to) {
        int w = free.length, h = free[0].length;
        int[][] clear = largestFreeSquares(free);
        int[] parent = new int[w * h]; // 0 = not visited, -1 = start, else parent index + 1
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int x = Math.max(0, from[0] - size + 1); x <= from[0]; x++) {
            for (int y = Math.max(0, from[1] - size + 1); y <= from[1]; y++) {
                if (clear[x][y] < size) continue;
                parent[x * h + y] = -1;
                queue.add(x * h + y);
            }
        }
        while (!queue.isEmpty()) {
            int current = queue.poll();
            int cx = current / h, cy = current % h;
            if (contains(cx, cy, size, to)) return toPath(parent, current, h);
            for (int[] d : DIRS) {
                int nx = cx + d[0], ny = cy + d[1];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int next = nx * h + ny;
                if (parent[next] != 0 || clear[nx][ny] < size) continue;
                parent[next] = current + 1;
                queue.add(next);
            }
        }
        return Collections.emptyList();
    }

    static boolean[][] without(boolean[][] free, int x, int y, int width, int height) {
        boolean[][] result = new boolean[free.length][];
        for (int i = 0; i < free.length; i++) result[i] = free[i].clone();
        for (int i = Math.max(0, x); i < Math.min(free.length, x + width); i++) {
            for (int j = Math.max(0, y); j < Math.min(free[i].length, y + height); j++) result[i][j] = false;
        }
        return result;
    }

    private static List<int[]> toPath(int[] parent, int last, int h) {
        List<int[]> path = new ArrayList<>();
        int current = last;
        path.add(new int[]{current / h, current % h});
        while (parent[current] != -1) {
            current = parent[current] - 1;
            path.add(new int[]{current / h, current % h});
        }
        Collections.reverse(path);
        return path;
    }

    private static int[][] largestFreeSquares(boolean[][] free) {
        int w = free.length, h = free[0].length;
        int[][] clear = new int[w][h];
        for (int x = w - 1; x >= 0; x--) {
            for (int y = h - 1; y >= 0; y--) {
                if (!free[x][y]) continue;
                boolean edge = x == w - 1 || y == h - 1;
                clear[x][y] = edge ? 1 : 1 + Math.min(clear[x + 1][y + 1], Math.min(clear[x + 1][y], clear[x][y + 1]));
            }
        }
        return clear;
    }

    private static boolean contains(int x, int y, int size, int[] tile) {
        return tile[0] >= x && tile[0] < x + size && tile[1] >= y && tile[1] < y + size;
    }

    private static int countBlockedAround(boolean[][] free, int[] square, int size) {
        int count = 0;
        for (int x = square[0] - 1; x <= square[0] + size; x++) {
            for (int y = square[1] - 1; y <= square[1] + size; y++) {
                if (x < 0 || y < 0 || x >= free.length || y >= free[0].length || !free[x][y]) count++;
            }
        }
        return count;
    }
}
