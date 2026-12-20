package ecgberht.Util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-unit ground waypoint hysteresis for long SCV moves (scouting, building, repair).
 * Prevents A-B-A waypoint ping-pong: a resolved waypoint is kept until the unit reaches it
 * (or a short timeout expires), and waypoints the unit already reached for the same target
 * are never re-issued (falls back to a direct move to the final target instead).
 */
public final class WaypointHysteresis {

    public static final double ARRIVAL_RADIUS_PX = 64.0;
    public static final double REVISIT_RADIUS_PX = 96.0;
    public static final double TARGET_CHANGE_PX = 96.0;
    public static final double DIRECT_RANGE_PX = 192.0;
    public static final int COMMIT_TIMEOUT_FRAMES = 72;
    public static final int STALE_STATE_FRAMES = 24 * 5;
    private static final int MAX_REACHED = 16;
    private static final int MAX_TRACKED_UNITS = 256;

    private static final class State {
        int targetX, targetY;
        boolean hasCommitted;
        int committedX, committedY, committedFrame;
        int lastFrame;
        final List<int[]> reached = new ArrayList<>();
    }

    private final Map<Integer, State> states = new HashMap<>();

    private static double dist(int ax, int ay, int bx, int by) {
        double dx = ax - bx, dy = ay - by;
        return Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * Returns the waypoint {x, y} the unit should move to.
     *
     * @param candidateX/candidateY freshly resolved waypoint (may equal the target)
     */
    public int[] choose(int unitId, int frame, int unitX, int unitY,
                        int targetX, int targetY, int candidateX, int candidateY) {
        State st = states.get(unitId);
        if (st == null || dist(st.targetX, st.targetY, targetX, targetY) > TARGET_CHANGE_PX
                || frame - st.lastFrame > STALE_STATE_FRAMES || frame < st.lastFrame) {
            if (st == null && states.size() >= MAX_TRACKED_UNITS) states.clear();
            st = new State();
            st.targetX = targetX;
            st.targetY = targetY;
            states.put(unitId, st);
        }
        st.lastFrame = frame;

        if (dist(unitX, unitY, targetX, targetY) <= DIRECT_RANGE_PX) {
            st.hasCommitted = false;
            return new int[]{targetX, targetY};
        }

        if (st.hasCommitted) {
            if (dist(unitX, unitY, st.committedX, st.committedY) <= ARRIVAL_RADIUS_PX) {
                if (st.reached.size() >= MAX_REACHED) st.reached.remove(0);
                st.reached.add(new int[]{st.committedX, st.committedY});
                st.hasCommitted = false;
            } else if (frame - st.committedFrame < COMMIT_TIMEOUT_FRAMES) {
                return new int[]{st.committedX, st.committedY};
            } else {
                if (st.reached.size() >= MAX_REACHED) st.reached.remove(0);
                st.reached.add(new int[]{st.committedX, st.committedY});
                st.hasCommitted = false;
            }
        }

        boolean candidateIsTarget = dist(candidateX, candidateY, targetX, targetY) <= 8.0;
        if (candidateIsTarget) return new int[]{targetX, targetY};

        for (int[] r : st.reached) {
            if (dist(r[0], r[1], candidateX, candidateY) <= REVISIT_RADIUS_PX) {
                // Backtracking to an already reached waypoint: let the engine path to the target.
                return new int[]{targetX, targetY};
            }
        }
        st.hasCommitted = true;
        st.committedX = candidateX;
        st.committedY = candidateY;
        st.committedFrame = frame;
        return new int[]{candidateX, candidateY};
    }

    public void forget(int unitId) {
        states.remove(unitId);
    }

    public void clear() {
        states.clear();
    }
}
