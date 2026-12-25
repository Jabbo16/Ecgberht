package ecgberht.Agents;

import ecgberht.UnitInfo;
import ecgberht.Util.ThreatMap;
import ecgberht.Util.UtilMicro;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;

import static ecgberht.Ecgberht.getGs;

public abstract class Agent {

    public Unit myUnit;
    public UnitInfo unitInfo;
    Status status = Status.IDLE;
    Position attackPos = null;
    UnitInfo attackUnit = null;
    int frameLastOrder = 0;
    int actualFrame = 0;
    static final int PATH_RECALC_FRAMES = 24;
    ThreatMap.SafePathResult cachedScoutPath = null;
    boolean[][] avoidTiles = null;
    private Position cachedScoutGoal = null;
    private int lastScoutPathFrame = -100;

    Agent(Unit unit) {
        this.unitInfo = getGs().unitStorage.getAllyUnits().get(unit);
        this.myUnit = unit;
    }

    public String statusToString() {
        if (status == Status.ATTACK) return "Attack";
        if (status == Status.KITE) return "Kite";
        if (status == Status.COMBAT) return "Combat";
        if (status == Status.RETREAT) return "Retreat";
        if (status == Status.IDLE) return "Idle";
        if (status == Status.PATROL) return "Patrol";
        if (status == Status.SCOUT) return "Scout";
        return "None";
    }

    public abstract boolean runAgent();

    enum Status {ATTACK, KITE, COMBAT, IDLE, RETREAT, PATROL, SCOUT}

    void moveWithSafeScoutPath(ThreatMap threatMap, Position targetPos) {
        if (targetPos == null) return;
        UtilMicro.move(myUnit, safeScoutWaypoint(threatMap, targetPos));
    }

    Position safeScoutWaypoint(ThreatMap threatMap, Position targetPos) {
        if (threatMap != null) {
            boolean scoutGoalChanged = cachedScoutGoal == null || cachedScoutGoal.getApproxDistance(targetPos) > 160;
            if (cachedScoutPath == null || scoutGoalChanged || getGs().frameCount - lastScoutPathFrame >= PATH_RECALC_FRAMES) {
                TilePosition s = threatMap.toTile(myUnit.getPosition());
                TilePosition g = threatMap.toTile(targetPos);
                ThreatMap.SafePathResult path = threatMap.findSafePath(
                        s.getX(), s.getY(), g.getX(), g.getY(), false, false, 5.0, false, avoidTiles);
                if (ThreatMap.shouldReplacePath(path, scoutGoalChanged, getGs().frameCount - lastScoutPathFrame)) {
                    cachedScoutPath = path;
                    cachedScoutGoal = targetPos;
                    lastScoutPathFrame = getGs().frameCount;
                }
            }
            Position wp = cachedScoutPath != null ? cachedScoutPath.getLookaheadWaypoint(myUnit.getPosition(), avoidTiles != null ? 3 : 6) : null;
            if (wp != null && wp.getApproxDistance(myUnit.getPosition()) > 48) return wp;
        }
        Position wp = UtilMicro.resolveGroundWaypoint(myUnit.getPosition(), targetPos);
        return wp != null ? wp : targetPos;
    }
}
