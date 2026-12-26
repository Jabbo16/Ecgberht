package ecgberht.Util;

import bwem.Area;
import bwem.CPPath;
import bwem.ChokePoint;
import bwem.StaticBuilding;
import ecgberht.UnitInfo;
import ecgberht.bweb.BWEB;
import ecgberht.bweb.Wall;
import bwapi.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static ecgberht.Ecgberht.getGs;

public class UtilMicro {

    // workerId -> {lastCheckFrame, lastX, lastY, stuckUntilFrame}
    private static final Map<Integer, int[]> workerProgress = new HashMap<>();
    // workerId -> frame until which mineral walk order is expected to be active
    private static final Map<Integer, Integer> mineralWalkTimers = new HashMap<>();
    // unitId -> last issued micro command record (prevents per-frame command spam)
    private static final Map<Integer, CommandRecord> lastCommands = new HashMap<>();
    private static final Map<Integer, Integer> asideUntil = new HashMap<>();
    private static final int ASIDE_FRAMES = 48;
    // unitId -> {frame, x, y} of a unit that moves aside, since its last change of position
    private static final Map<Integer, int[]> asideStart = new HashMap<>();
    private static final int FROZEN_FRAMES = 24;
    // Cached ThreatMap A* ground detours keyed by quantized (fromTile/3, toTile/3)
    private static final Map<Long, CachedGroundDetour> groundDetourCache = new HashMap<>();
    // Neutral unit IDs that rejected attack() (e.g. map-editor invincible neutral buildings)
    private static final java.util.Set<Integer> invincibleNeutralIds = new java.util.HashSet<>();
    // Per-SCV waypoint commitment / anti-backtrack state for long ground moves
    private static final WaypointHysteresis scvWaypoints = new WaypointHysteresis();

    private static final class CachedGroundDetour {
        final int frame;
        final ThreatMap.SafePathResult path;

        CachedGroundDetour(int frame, ThreatMap.SafePathResult path) {
            this.frame = frame;
            this.path = path;
        }
    }

    public static final int MOVE_COOLDOWN_FRAMES = 6;
    private static final double MAX_MINERAL_WALK_DISTANCE = 768.0;
    public static final int ATTACK_POS_COOLDOWN_FRAMES = 14;
    public static final int ATTACK_UNIT_SAME_COOLDOWN_FRAMES = 8;
    public static final int ATTACK_UNIT_SWITCH_COOLDOWN_FRAMES = 8;
    public static final int HEAL_POS_COOLDOWN_FRAMES = 8;
    public static final int HEAL_UNIT_COOLDOWN_FRAMES = 8;
    public static final int STOP_COOLDOWN_FRAMES = 8;
    public static final int SIEGE_COOLDOWN_FRAMES = 14;
    public static final int SPELL_COOLDOWN_FRAMES = 8;
    public static final int STIM_COOLDOWN_FRAMES = 12;
    public static final int MOVE_TOLERANCE_PX = 48;
    public static final int ATTACK_POS_TOLERANCE_PX = 96;
    public static final int OVERRIDE_DISTANCE_PX = 160;
    public static final int ATTACK_POS_OVERRIDE_DISTANCE_PX = 256;
    public static final int ATTACK_POS_MIN_HARD_COOLDOWN_FRAMES = 6;
    public static final int MAX_REPEAT_COOLDOWN_FRAMES = 48;
    public static final int ATTACK_UNIT_TO_POS_HOLD_FRAMES = 10;
    public static final int HEAL_UNIT_TO_POS_HOLD_FRAMES = 10;

    public enum CommandKind {
        MOVE,
        ATTACK_POS,
        ATTACK_UNIT,
        HEAL_POS,
        HEAL_UNIT,
        STOP,
        SIEGE,
        UNSIEGE,
        GATHER,
        SPELL,
        STIM
    }

    private static final class CommandRecord {
        final int frame;
        final CommandKind kind;
        final int targetX;
        final int targetY;
        final int targetUnitId;
        final int repeats; // times in a row this order was sent to about the same place

        CommandRecord(int frame, CommandKind kind, int targetX, int targetY, int targetUnitId, int repeats) {
            this.frame = frame;
            this.kind = kind;
            this.targetX = targetX;
            this.targetY = targetY;
            this.targetUnitId = targetUnitId;
            this.repeats = repeats;
        }
    }

    private static long totalCommandsIssued = 0;

    public static long getTotalCommandsIssued() {
        return totalCommandsIssued;
    }

    public static void resetStaticState() {
        workerProgress.clear();
        mineralWalkTimers.clear();
        lastCommands.clear();
        asideUntil.clear();
        asideStart.clear();
        groundDetourCache.clear();
        invincibleNeutralIds.clear();
        scvWaypoints.clear();
        totalCommandsIssued = 0;
    }

    /**
     * Pure helper deciding whether a position-targeted command (move, attack-move, heal-move)
     * should be skipped to prevent command spamming while preserving instant order transitions.
     */
    public static boolean shouldSkipPositionCommand(
            CommandKind prevKind,
            int prevFrame,
            int prevX,
            int prevY,
            CommandKind newKind,
            int currentFrame,
            int newX,
            int newY,
            boolean alreadyHasOrder,
            boolean hasOrderTarget,
            int orderTargetX,
            int orderTargetY,
            int minCooldownFrames,
            int tolerancePx) {
        if (prevFrame >= 0 && currentFrame <= prevFrame) {
            return true;
        }
        // Prevent 1-frame MOVE <-> ATTACK_POS ping-pong while still allowing instant ATTACK_UNIT -> MOVE kiting
        if (prevFrame >= 0 && ((prevKind == CommandKind.MOVE && newKind == CommandKind.ATTACK_POS)
                || (prevKind == CommandKind.ATTACK_POS && newKind == CommandKind.MOVE))
                && currentFrame - prevFrame < 4) {
            return true;
        }
        // Prevent consecutive-frame STOP -> ATTACK_POS thrashing (e.g. IDLE stop/attack edge)
        if (prevFrame >= 0 && prevKind == CommandKind.STOP && newKind == CommandKind.ATTACK_POS
                && currentFrame - prevFrame < 6) {
            return true;
        }
        // Never let generic ATTACK_POS overwrite a recent focus-fire ATTACK_UNIT order (stops Attack1 <-> AttackMove thrashing)
        if (prevFrame >= 0 && prevKind == CommandKind.ATTACK_UNIT && newKind == CommandKind.ATTACK_POS
                && currentFrame - prevFrame < ATTACK_UNIT_TO_POS_HOLD_FRAMES) {
            return true;
        }
        // Never let HealMove/Move overwrite an active MedicHeal order within the hold window
        if (prevFrame >= 0 && prevKind == CommandKind.HEAL_UNIT
                && (newKind == CommandKind.HEAL_POS || newKind == CommandKind.MOVE)
                && currentFrame - prevFrame < HEAL_UNIT_TO_POS_HOLD_FRAMES) {
            return true;
        }
        if (prevKind == newKind && prevFrame >= 0) {
            int elapsed = currentFrame - prevFrame;
            double distFromPrev = Math.hypot(newX - prevX, newY - prevY);
            // Hard floor for ATTACK_POS prevents 16x/sec Select+AttackMove bursts when formation slots shift
            if (newKind == CommandKind.ATTACK_POS && elapsed < ATTACK_POS_MIN_HARD_COOLDOWN_FRAMES) {
                return true;
            }
            int overrideDist = (newKind == CommandKind.ATTACK_POS)
                    ? ATTACK_POS_OVERRIDE_DISTANCE_PX
                    : OVERRIDE_DISTANCE_PX;
            if (elapsed < minCooldownFrames && distFromPrev <= overrideDist) {
                return true;
            }
            if (alreadyHasOrder && distFromPrev <= tolerancePx) {
                return true;
            }
        }
        if (alreadyHasOrder && hasOrderTarget) {
            double distFromOrder = Math.hypot(newX - orderTargetX, newY - orderTargetY);
            if (distFromOrder <= tolerancePx) {
                return true;
            }
        }
        return false;
    }

    /**
     * Pure helper deciding whether a unit-targeted command (attack unit, heal unit, spell)
     * should be skipped to prevent latency-frame spam or target flicker.
     */
    public static boolean shouldSkipUnitCommand(
            CommandKind prevKind,
            int prevFrame,
            int prevTargetUnitId,
            CommandKind newKind,
            int currentFrame,
            int newTargetUnitId,
            boolean alreadyTargetingSameUnit,
            boolean hasAliveCurrentTarget,
            int sameTargetCooldownFrames,
            int switchTargetCooldownFrames) {
        if (prevFrame >= 0 && currentFrame <= prevFrame) {
            return true;
        }
        if (alreadyTargetingSameUnit) {
            return true;
        }
        if (prevKind == newKind && prevFrame >= 0) {
            int elapsed = currentFrame - prevFrame;
            if (prevTargetUnitId == newTargetUnitId && elapsed < sameTargetCooldownFrames) {
                return true;
            }
            if (prevTargetUnitId != newTargetUnitId && hasAliveCurrentTarget && elapsed < switchTargetCooldownFrames) {
                return true;
            }
        }
        return false;
    }

    private static void recordCommand(int unitId, int frame, CommandKind kind, int x, int y, int targetUnitId) {
        CommandRecord prev = lastCommands.get(unitId);
        boolean repeated = isSamePlace(prev, kind, x, y) && frame - prev.frame <= 2 * MAX_REPEAT_COOLDOWN_FRAMES;
        int repeats = repeated ? prev.repeats + 1 : 0;
        lastCommands.put(unitId, new CommandRecord(frame, kind, x, y, targetUnitId, repeats));
        totalCommandsIssued++;
    }

    private static boolean isSamePlace(CommandRecord prev, CommandKind kind, int x, int y) {
        return prev != null && prev.kind == kind
                && Math.hypot(x - prev.targetX, y - prev.targetY) <= MOVE_TOLERANCE_PX;
    }

    /** Waits longer after each useless repeat, because blocked or arrived units drop the order at once. */
    public static int getRepeatCooldown(int baseCooldown, int repeats) {
        return Math.min(baseCooldown << Math.min(repeats, 3), MAX_REPEAT_COOLDOWN_FRAMES);
    }

    private static boolean shouldBackOffRepeat(
            CommandRecord prev, CommandKind kind, int frame, int lastCommandFrame, Position pos, int cooldown) {
        // Orders sent outside this class, such as patrol, replace the recorded one
        if (prev != null && lastCommandFrame > prev.frame + getLatencyFrames()) return false;
        return isSamePlace(prev, kind, pos.getX(), pos.getY())
                && frame - prev.frame < getRepeatCooldown(cooldown, prev.repeats);
    }

    /** BWAPI clears the target of a unit that shoots standing still, but keeps its order target. */
    private static Unit getCurrentTarget(Unit unit, Unit targetUnit) {
        Unit orderTarget = unit.getOrderTarget();
        return orderTarget != null ? orderTarget : targetUnit;
    }

    private static int getLatencyAdjustedCooldown(int baseCooldown) {
        return Math.max(baseCooldown, getLatencyFrames() + 2);
    }

    private static int getLatencyFrames() {
        return getGs() != null && getGs().getGame() != null ? getGs().getGame().getLatencyFrames() : 3;
    }

    /** True while the last move has not reached the game yet, when a new one would only replace it. */
    public static boolean isMovePending(CommandKind prevKind, int framesSincePrev, int latencyFrames) {
        return prevKind == CommandKind.MOVE && framesSincePrev < latencyFrames;
    }

    public static boolean isMineralWalking(Unit w) {
        if (w == null || !w.exists()) return false;
        Integer until = mineralWalkTimers.get(w.getID());
        if (until == null || until < getGs().frameCount) return false;
        return w.getOrder() == Order.MoveToMinerals || getGs().frameCount - w.getLastCommandFrame() <= 6;
    }

    public static boolean shouldMineralWalkNow(Unit scv, Position target) {
        if (scv == null || !scv.exists() || target == null) return false;
        if (scv.isCarryingMinerals() || scv.isCarryingGas()) return false;
        Position scvPos = scv.getPosition();
        if (scvPos.getApproxDistance(target) <= 96.0) return false;
        boolean stuck = isWorkerStuck(scv);
        Wall crossingWall = findCrossingWall(scvPos, target);
        return findMineralWalkTarget(scv, target, crossingWall, stuck) != null;
    }

    public static boolean moveSCV(Unit scv, Position target) {
        if (scv == null || !scv.exists() || target == null) return false;
        Game bwMap = getGs().getGame();
        if (!target.isValid(bwMap)) return false;
        int frame = getGs().frameCount;
        if (frame == scv.getLastCommandFrame()) return true;

        boolean stuck = isWorkerStuck(scv);
        Position scvPos = scv.getPosition();
        double distToTarget = scvPos.getApproxDistance(target);

        if (!scv.isCarryingMinerals() && !scv.isCarryingGas() && distToTarget > 96.0) {
            Wall crossingWall = findCrossingWall(scvPos, target);
            Unit mineral = findMineralWalkTarget(scv, target, crossingWall, stuck);
            if (mineral != null) {
                mineralWalkTimers.put(scv.getID(), frame + 24);
                CommandRecord prev = lastCommands.get(scv.getID());
                if (scv.getOrder() == Order.MoveToMinerals && mineral.equals(scv.getTarget())) {
                    return true;
                }
                if (prev != null && prev.kind == CommandKind.GATHER && prev.targetUnitId == mineral.getID()
                        && frame - prev.frame < getLatencyAdjustedCooldown(MOVE_COOLDOWN_FRAMES)) {
                    return true;
                }
                if (scv.gather(mineral, false)) {
                    recordCommand(scv.getID(), frame, CommandKind.GATHER, mineral.getInitialPosition().getX(), mineral.getInitialPosition().getY(), mineral.getID());
                    return true;
                }
            }
        }

        mineralWalkTimers.remove(scv.getID());
        Position navTarget = distToTarget > 192.0 ? resolveGroundWaypoint(scvPos, target) : target;
        if (navTarget == null || !navTarget.isValid(bwMap)) {
            navTarget = target;
        }
        int[] wp = scvWaypoints.choose(scv.getID(), frame, scvPos.getX(), scvPos.getY(),
                target.getX(), target.getY(), navTarget.getX(), navTarget.getY());
        navTarget = new Position(wp[0], wp[1]);
        Position targetPos = scv.getTargetPosition();
        CommandRecord prev = lastCommands.get(scv.getID());
        if (prev != null && isMovePending(prev.kind, frame - prev.frame, getLatencyFrames())) return true;
        if (!stuck && shouldBackOffRepeat(
                prev, CommandKind.MOVE, frame, scv.getLastCommandFrame(), navTarget, MOVE_COOLDOWN_FRAMES)) return true;
        if (stuck && prev != null && prev.kind == CommandKind.MOVE
                && frame - prev.frame < getLatencyAdjustedCooldown(MOVE_COOLDOWN_FRAMES)) {
            return true;
        }
        if (!stuck && shouldSkipPositionCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetX : 0,
                prev != null ? prev.targetY : 0,
                CommandKind.MOVE,
                frame,
                navTarget.getX(),
                navTarget.getY(),
                scv.getOrder() == Order.Move,
                targetPos != null,
                targetPos != null ? targetPos.getX() : 0,
                targetPos != null ? targetPos.getY() : 0,
                getLatencyAdjustedCooldown(MOVE_COOLDOWN_FRAMES),
                MOVE_TOLERANCE_PX)) {
            return true;
        }
        if (scv.move(navTarget)) {
            recordCommand(scv.getID(), frame, CommandKind.MOVE, navTarget.getX(), navTarget.getY(), -1);
            return true;
        }
        return false;
    }

    private static boolean isWorkerStuck(Unit scv) {
        int frame = getGs().frameCount;
        Position pos = scv.getPosition();
        int id = scv.getID();
        int[] state = workerProgress.get(id);
        if (state == null || frame < state[0] || frame - state[0] > 96) {
            workerProgress.put(id, new int[]{frame, pos.getX(), pos.getY(), 0});
            return false;
        }
        if (frame - state[0] >= 18) {
            int dx = pos.getX() - state[1];
            int dy = pos.getY() - state[2];
            if (dx * dx + dy * dy < 12 * 12) {
                state[3] = frame + 48;
            }
            state[0] = frame;
            state[1] = pos.getX();
            state[2] = pos.getY();
        }
        return frame <= state[3];
    }

    private static Area getAreaSafe(Position pos) {
        if (pos == null || getGs().bwem == null) return null;
        TilePosition tp = pos.toTilePosition();
        if (!tp.isValid(getGs().getGame())) return null;
        Area a = getGs().bwem.getMap().getArea(tp);
        if (a == null) a = getGs().bwem.getMap().getNearestArea(tp);
        return a;
    }

    private static boolean isWallActive(Wall w) {
        if (w == null || !w.isValid() || w.getCentroid() == null || w.getArea() == null) return false;
        if (!w.getOpening().isEmpty()) return false; // SCVs can walk through it
        for (TilePosition t : w.getLargeDisplays().keySet()) {
            if (BWEB.isUsed(t, 1, 1) != null) return true;
        }
        for (TilePosition t : w.getMediumDisplays().keySet()) {
            if (BWEB.isUsed(t, 1, 1) != null) return true;
        }
        for (TilePosition t : w.getSmallDisplays().keySet()) {
            if (BWEB.isUsed(t, 1, 1) != null) return true;
        }
        return false;
    }

    private static Wall findCrossingWall(Position scvPos, Position targetPos) {
        Area scvArea = getAreaSafe(scvPos);
        Area targetArea = getAreaSafe(targetPos);
        Wall best = null;
        double bestDist = Double.MAX_VALUE;
        for (Wall w : Wall.Walls.getWalls()) {
            if (!isWallActive(w)) continue;
            double distToWall = scvPos.getApproxDistance(w.getCentroid());
            boolean crossing = scvArea != null && targetArea != null && !scvArea.equals(targetArea)
                    && (scvArea.equals(w.getArea()) || targetArea.equals(w.getArea()));
            if ((crossing && distToWall <= 420.0) || distToWall <= 192.0) {
                if (distToWall < bestDist) {
                    bestDist = distToWall;
                    best = w;
                }
            }
        }
        return best;
    }

    /**
     * Resolves an unblocked ground intermediate waypoint from {@code from} to {@code to}
     * that respects BWEM unblocked chokes AND ThreatMap neutral static building footprints.
     * Prevents StarCraft's built-in pathfinder from jamming ground units against neutral buildings.
     */
    public static Position resolveGroundWaypoint(Position from, Position to) {
        if (from == null || to == null || getGs() == null) return to;
        ThreatMap tm = getGs().threatMap;
        bwem.BWMap bwemMap = (getGs().bwem != null) ? getGs().bwem.getMap() : null;
        Area areaFrom = getAreaSafe(from);
        Area areaTo = getAreaSafe(to);
        boolean sameArea = areaFrom != null && areaFrom.equals(areaTo);
        boolean directHitsNeutral = tm != null && tm.lineCrossesStaticBlocker(from, to);
        double straightDist = from.getApproxDistance(to);

        if (SquadMovement.shouldUseDirectGroundMove(sameArea, directHitsNeutral, straightDist)) {
            return to;
        }

        if (bwemMap != null && !sameArea) {
            CPPath path = bwemMap.getPath(from, to);
            if (path != null && !path.isEmpty()) {
                for (int i = 0; i < path.size(); i++) {
                    ChokePoint cp = path.get(i);
                    if (cp == null || cp.getCenter() == null || cp.isBlocked() || cp.getBlockingNeutral() != null) {
                        continue;
                    }
                    Position cpPos = cp.getCenter().toPosition();
                    Position nextPos = to;
                    for (int j = i + 1; j < path.size(); j++) {
                        ChokePoint ncp = path.get(j);
                        if (ncp != null && ncp.getCenter() != null && !ncp.isBlocked() && ncp.getBlockingNeutral() == null) {
                            nextPos = ncp.getCenter().toPosition();
                            break;
                        }
                    }
                    if (!SquadMovement.hasPassedChoke(
                            from.getApproxDistance(cpPos), from.getApproxDistance(nextPos), cpPos.getApproxDistance(nextPos))) {
                        if (tm != null && tm.lineCrossesStaticBlocker(from, cpPos)) {
                            Position detourWp = getCachedGroundDetourWaypoint(tm, from, cpPos);
                            if (detourWp != null) return detourWp;
                        }
                        return cpPos;
                    }
                }
            }
        }

        if (tm != null && (directHitsNeutral || (!sameArea && straightDist > SquadMovement.DIRECT_MOVE_MAX_DIST_PX))) {
            Position detourWp = getCachedGroundDetourWaypoint(tm, from, to);
            if (detourWp != null) return detourWp;
        }
        return to;
    }

    private static Position getCachedGroundDetourWaypoint(ThreatMap tm, Position from, Position to) {
        if (tm == null || from == null || to == null) return null;
        int frame = getGs() != null ? getGs().frameCount : 0;
        TilePosition s = tm.toTile(from);
        TilePosition g = tm.toTile(to);
        long key = (((long) (s.getX() / 3) & 0xFFFFL) << 48)
                | (((long) (s.getY() / 3) & 0xFFFFL) << 32)
                | (((long) (g.getX() / 3) & 0xFFFFL) << 16)
                | ((long) (g.getY() / 3) & 0xFFFFL);
        CachedGroundDetour cached = groundDetourCache.get(key);
        ThreatMap.SafePathResult res;
        if (cached != null && frame - cached.frame >= 0 && frame - cached.frame < 18) {
            res = cached.path;
        } else {
            if (groundDetourCache.size() >= 512) {
                groundDetourCache.entrySet().removeIf(e -> frame - e.getValue().frame >= 24 || frame < e.getValue().frame);
                if (groundDetourCache.size() >= 512) {
                    groundDetourCache.clear();
                }
            }
            res = tm.findSafePath(s.getX(), s.getY(), g.getX(), g.getY(), false, false, 0.0);
            if (res != null) groundDetourCache.put(key, new CachedGroundDetour(frame, res));
        }
        if (res != null && res.reachable) {
            Position wp = tm.detourWaypoint(res, from);
            if (wp != null && (wp.getApproxDistance(from) > 48.0 || tm.lineCrossesStaticBlocker(from, to))) {
                return wp;
            }
        }
        return null;
    }

    /**
     * Finds the closest unstacked destructible neutral static building blocking {@code from -> goal}
     * ONLY when no unblocked ground path exists. When a detour exists (e.g. stacked neutral blockers
     * sealing a side bridge), units always route around via pathfinding instead of attacking them.
     */
    public static Unit findDestructibleNeutralBlocker(
            Position from,
            Position goal,
            double weaponRangePx,
            boolean unitStuck,
            boolean noUnblockedPath,
            boolean hasCombatEnemyInRange) {
        if (from == null || goal == null || getGs() == null || hasCombatEnemyInRange) return null;
        if (!noUnblockedPath) return null;

        Unit best = null;
        double bestScore = Double.MAX_VALUE;
        bwem.BWMap bwemMap = getGs().bwem != null ? getGs().bwem.getMap() : null;
        java.util.Set<Integer> stackedIds = new java.util.HashSet<>();
        if (bwemMap != null && bwemMap.getNeutralData() != null) {
            for (StaticBuilding sb : bwemMap.getNeutralData().getStaticBuildings()) {
                if (sb == null || sb.getUnit() == null) continue;
                boolean stacked = sb.getNextStacked() != null;
                if (stacked) {
                    stackedIds.add(sb.getUnit().getID());
                    if (sb.getNextStacked().getUnit() != null) {
                        stackedIds.add(sb.getNextStacked().getUnit().getID());
                    }
                    continue;
                }
                Unit u = sb.getUnit();
                double score = scoreNeutralBlockerCandidate(u, from, goal, weaponRangePx, false, true);
                if (score < bestScore) {
                    bestScore = score;
                    best = u;
                }
            }
        }
        java.util.List<Unit> neutralBlockers = new ArrayList<>();
        java.util.Map<TilePosition, Integer> blockerTileCounts = new HashMap<>();
        for (Unit u : getGs().getGame().getAllUnits()) {
            if (u == null || !u.exists() || stackedIds.contains(u.getID())) continue;
            if (!ThreatMap.isNeutralStaticBlockerType(u.getType())) continue;
            neutralBlockers.add(u);
            TilePosition tp = u.getTilePosition();
            blockerTileCounts.merge(tp, 1, Integer::sum);
        }
        for (Unit u : neutralBlockers) {
            if (blockerTileCounts.getOrDefault(u.getTilePosition(), 0) > 1) continue;
            double score = scoreNeutralBlockerCandidate(u, from, goal, weaponRangePx, false, true);
            if (score < bestScore) {
                bestScore = score;
                best = u;
            }
        }
        return best;
    }

    private static double scoreNeutralBlockerCandidate(
            Unit u,
            Position from,
            Position goal,
            double weaponRangePx,
            boolean isStackedNeutral,
            boolean noUnblockedPath) {
        if (u == null || !u.exists() || invincibleNeutralIds.contains(u.getID())) return Double.MAX_VALUE;
        UnitType t = u.getType();
        if (t == null) return Double.MAX_VALUE;
        boolean isMineralOrGeyser = t.isMineralField() || t == UnitType.Resource_Vespene_Geyser;
        boolean isBuildingOrEgg = t.isBuilding() || t.isSpecialBuilding() || t == UnitType.Zerg_Egg;
        boolean isNeutral = t.isNeutral() || (u.getType().isSpecialBuilding())
                || (u.getPlayer() != null
                && u.getPlayer().isNeutral());
        boolean invincible = t.isInvincible();
        int hp = isMineralOrGeyser ? t.maxHitPoints() : u.getHitPoints();
        boolean destructible = SquadMovement.isDestructibleNeutralBlocker(
                u.exists(), isNeutral, invincible, hp, isBuildingOrEgg, isMineralOrGeyser);
        if (!destructible) return Double.MAX_VALUE;

        Position pos = u.getPosition();
        if (pos == null) return Double.MAX_VALUE;
        double distFrom = from.getApproxDistance(pos);
        if (!SquadMovement.shouldAttackNeutralBlocker(
                true, noUnblockedPath, isStackedNeutral, distFrom, weaponRangePx, false)) {
            return Double.MAX_VALUE;
        }
        // Prefer blockers lying generally between the unit and its goal
        double distToGoal = pos.getApproxDistance(goal);
        return distFrom + 0.35 * distToGoal;
    }

    /**
     * Explicit attack against a destructible neutral static building (AttackMove ignores neutrals).
     */
    public static boolean attackNeutral(UnitInfo attackerInfo, Unit neutralTarget) {
        if (attackerInfo == null || attackerInfo.unit == null || neutralTarget == null) return false;
        if (!Util.isAttacker(attackerInfo.unitType) || !attackerInfo.unit.exists() || !neutralTarget.exists()) {
            return false;
        }
        Unit attacker = attackerInfo.unit;
        if (attacker.isAttackFrame() || attacker.isStartingAttack()) return true;
        int frame = getGs().frameCount;
        if (frame == attacker.getLastCommandFrame()) return true;
        Unit currentTarget = getCurrentTarget(attacker, attacker.getTarget());
        boolean sameTarget = neutralTarget.equals(currentTarget);
        CommandRecord prev = lastCommands.get(attacker.getID());
        if (shouldSkipUnitCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetUnitId : -1,
                CommandKind.ATTACK_UNIT,
                frame,
                neutralTarget.getID(),
                sameTarget,
                currentTarget != null && currentTarget.exists(),
                getLatencyAdjustedCooldown(ATTACK_UNIT_SAME_COOLDOWN_FRAMES),
                ATTACK_UNIT_SWITCH_COOLDOWN_FRAMES)) {
            return true;
        }
        if (attacker.attack(neutralTarget)) {
            Position p = neutralTarget.getPosition();
            recordCommand(attacker.getID(), frame, CommandKind.ATTACK_UNIT,
                    p != null ? p.getX() : 0, p != null ? p.getY() : 0, neutralTarget.getID());
            return true;
        }
        invincibleNeutralIds.add(neutralTarget.getID());
        return false;
    }

    private static boolean isTerrainClearForMineralWalk(Position from, Position to, double maxDist) {
        Game bwMap = getGs().getGame();
        ThreatMap tm = getGs().threatMap;
        double totalDist = from.getApproxDistance(to);
        if (totalDist < 1.0) return true;
        double checkDist = Math.min(totalDist, maxDist);
        int steps = Math.max(1, (int) (checkDist / 16.0));
        double dx = (to.getX() - from.getX()) / totalDist;
        double dy = (to.getY() - from.getY()) / totalDist;
        int blockedSamples = 0;
        for (int i = 1; i <= steps; i++) {
            double d = (checkDist * i) / steps;
            int x = (int) Math.round(from.getX() + dx * d);
            int y = (int) Math.round(from.getY() + dy * d);
            Position p = new Position(x, y);
            if (!p.isValid(bwMap)) return false;
            if (tm != null && tm.isStaticBlockerTile(x / 32, y / 32)) return false;
            WalkPosition wp = p.toWalkPosition();
            if (!bwMap.isWalkable(wp)) {
                blockedSamples++;
                if (blockedSamples > 1) return false;
            }
        }
        return true;
    }

    /**
     * Pure mineral-walk candidate validator.
     * Restricts SCV mineral-walking strictly to crossing an active BWEB wall or unsticking a
     * genuinely stuck worker, and bounds distance so scouts/builders never latch onto distant
     * main-base or enemy mineral patches across the map (or bounce endlessly into own minerals).
     */
    public static boolean isValidMineralWalkCandidate(
            double distPM,
            double distPT,
            double cosTarget,
            double cosWall,
            double distToWall,
            int groundDist,
            boolean crossingWall,
            boolean stuck) {
        if (!crossingWall && !stuck) return false;
        if (distPT <= 96.0 || distPM <= 96.0) return false;
        if (groundDist == Integer.MAX_VALUE) return false;
        if (crossingWall) {
            if (distPM > MAX_MINERAL_WALK_DISTANCE) return false;
            if (cosTarget < 0.05 && !(distToWall <= 220.0 && cosWall >= 0.35)) return false;
            return groundDist <= distPM * 1.55;
        }
        // Stuck (not crossing a wall): only use a reasonably nearby mineral aligned toward the target
        if (distPM <= 112.0 || distPM > 480.0) return false;
        if (distPM > distPT + 64.0) return false;
        if (cosTarget < 0.65) return false;
        return groundDist <= distPM * 1.45;
    }

    private static Unit findMineralWalkTarget(Unit scv, Position target, Wall crossingWall, boolean stuck) {
        if (crossingWall == null && !stuck) return null;
        Position scvPos = scv.getPosition();
        double distPT = scvPos.getApproxDistance(target);
        if (distPT <= 96.0) return null;

        double vPTx = (target.getX() - scvPos.getX()) / distPT;
        double vPTy = (target.getY() - scvPos.getY()) / distPT;

        Area targetArea = getAreaSafe(target);
        Area wallArea = crossingWall != null ? crossingWall.getArea() : null;
        Position wallCentroid = crossingWall != null ? crossingWall.getCentroid() : null;
        boolean targetInsideWall = wallArea != null && targetArea != null && targetArea.equals(wallArea);
        double distToWall = wallCentroid != null ? scvPos.getApproxDistance(wallCentroid) : Double.MAX_VALUE;
        double vPWx = 0.0, vPWy = 0.0;
        if (wallCentroid != null && distToWall > 1.0) {
            vPWx = (wallCentroid.getX() - scvPos.getX()) / distToWall;
            vPWy = (wallCentroid.getY() - scvPos.getY()) / distToWall;
        }

        Unit currentTarget = scv.getOrder() == Order.MoveToMinerals ? scv.getTarget() : null;
        Unit best = null;
        double bestScore = -Double.MAX_VALUE;
        boolean hasCrossingWall = crossingWall != null && wallArea != null && targetArea != null;

        for (Unit m : getGs().getGame().getMinerals()) {
            if (m == null || !m.exists() || !m.isVisible()) continue;
            Position mPos = m.getInitialPosition();
            double distPM = scvPos.getApproxDistance(mPos);
            if (distPM <= 96.0 || distPM > MAX_MINERAL_WALK_DISTANCE) continue;

            if (hasCrossingWall) {
                Area mArea = getAreaSafe(mPos);
                if (mArea == null) continue;
                boolean mineralInsideWall = mArea.equals(wallArea);
                if (mineralInsideWall != targetInsideWall) continue;
            }

            double vPMx = (mPos.getX() - scvPos.getX()) / distPM;
            double vPMy = (mPos.getY() - scvPos.getY()) / distPM;
            double cosTarget = vPTx * vPMx + vPTy * vPMy;
            double cosWall = hasCrossingWall ? (vPWx * vPMx + vPWy * vPMy) : 0.0;
            int groundDist = Util.getGroundDistance(scvPos, mPos);

            if (!isValidMineralWalkCandidate(
                    distPM, distPT, cosTarget, cosWall, distToWall, groundDist, hasCrossingWall, stuck)) {
                continue;
            }
            if (!isTerrainClearForMineralWalk(scvPos, mPos, Math.min(distPM - 32.0, 192.0))) continue;

            double score = cosTarget + (hasCrossingWall && distToWall <= 220.0 ? 0.35 * cosWall : 0.0);
            if (m.equals(currentTarget)) score += 0.08;
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        return best;
    }

    public static void attack(Unit attacker, Position pos) {
        if (pos == null || attacker == null || !attacker.exists() || attacker.isAttackFrame() || attacker.isStartingAttack())
            return;
        int frame = getGs().frameCount;
        if (frame == attacker.getLastCommandFrame() || isMovingAside(asideUntil.get(attacker.getID()), frame)) return;
        Position targetPos = attacker.getTargetPosition();
        CommandRecord prev = lastCommands.get(attacker.getID());
        if (shouldBackOffRepeat(prev, CommandKind.ATTACK_POS, frame, attacker.getLastCommandFrame(), pos,
                ATTACK_POS_COOLDOWN_FRAMES)) return;
        // An attack-move that found an enemy shows as AttackUnit. After 2 seconds it is sent again to stop long chases
        boolean attackMoving = attacker.getOrder() == Order.AttackMove
                || (attacker.getOrder() == Order.AttackUnit && prev != null && prev.kind == CommandKind.ATTACK_POS
                && frame - prev.frame < MAX_REPEAT_COOLDOWN_FRAMES);
        if (shouldSkipPositionCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetX : 0,
                prev != null ? prev.targetY : 0,
                CommandKind.ATTACK_POS,
                frame,
                pos.getX(),
                pos.getY(),
                attackMoving,
                targetPos != null,
                targetPos != null ? targetPos.getX() : 0,
                targetPos != null ? targetPos.getY() : 0,
                getLatencyAdjustedCooldown(ATTACK_POS_COOLDOWN_FRAMES),
                ATTACK_POS_TOLERANCE_PX)) {
            return;
        }
        if (!pos.isValid(getGs().getGame())) return;
        if (attacker.attack(pos)) {
            recordCommand(attacker.getID(), frame, CommandKind.ATTACK_POS, pos.getX(), pos.getY(), -1);
        }
    }

    public static void attack(UnitInfo attacker, UnitInfo target) {
        try {
            if (!Util.isAttacker(attacker.unitType)) return;
            attack(attacker.unit, target);
        } catch (Exception e) {
            System.err.println("UtilMicro Attack Exception");
            e.printStackTrace();
        }
    }

    public static void attack(Unit attacker, UnitInfo target) {
        try {
            if (attacker == null || target == null || !attacker.exists() || attacker.isStartingAttack() || attacker.isAttackFrame())
                return;
            int frame = getGs().frameCount;
            if (frame == attacker.getLastCommandFrame()) return;
            Unit targetUnit = getCurrentTarget(attacker, attacker.getTarget());
            boolean sameTarget = target.unit != null && target.unit.equals(targetUnit);
            boolean hasAliveCurrentTarget = targetUnit != null && targetUnit.exists();
            CommandRecord prev = lastCommands.get(attacker.getID());
            int newTargetId = target.unit != null ? target.unit.getID() : -1;
            if (target.visible) {
                if (shouldSkipUnitCommand(
                        prev != null ? prev.kind : null,
                        prev != null ? prev.frame : -1,
                        prev != null ? prev.targetUnitId : -1,
                        CommandKind.ATTACK_UNIT,
                        frame,
                        newTargetId,
                        sameTarget,
                        hasAliveCurrentTarget,
                        getLatencyAdjustedCooldown(ATTACK_UNIT_SAME_COOLDOWN_FRAMES),
                        ATTACK_UNIT_SWITCH_COOLDOWN_FRAMES)) {
                    return;
                }
                if (attacker.attack(target.unit)) {
                    Position p = target.lastPosition != null ? target.lastPosition : target.unit.getPosition();
                    recordCommand(attacker.getID(), frame, CommandKind.ATTACK_UNIT,
                            p != null ? p.getX() : 0, p != null ? p.getY() : 0, newTargetId);
                }
            } else if (!attacker.getType().isBuilding()
                    && !(Util.isSiegeTank(attacker.getType()) && attacker.isSieged())) {
                attack(attacker, target.lastPosition);
            }
        } catch (Exception e) {
            System.err.println("UtilMicro Attack Exception");
            e.printStackTrace();
        }
    }

    public static void irradiate(Unit vessel, Unit target) {
        if (vessel == null || target == null || !vessel.exists() || !target.exists()) return;
        int frame = getGs().frameCount;
        if (frame == vessel.getLastCommandFrame()) return;
        Unit targetUnit = vessel.getTarget();
        boolean same = vessel.getOrder() == Order.CastIrradiate && target.equals(targetUnit);
        CommandRecord prev = lastCommands.get(vessel.getID());
        if (shouldSkipUnitCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetUnitId : -1,
                CommandKind.SPELL,
                frame,
                target.getID(),
                same,
                targetUnit != null && targetUnit.exists(),
                getLatencyAdjustedCooldown(SPELL_COOLDOWN_FRAMES),
                4)) {
            return;
        }
        if (vessel.useTech(TechType.Irradiate, target)) {
            recordCommand(vessel.getID(), frame, CommandKind.SPELL, 0, 0, target.getID());
        }
    }

    public static void defenseMatrix(Unit vessel, Unit target) {
        if (vessel == null || target == null || !vessel.exists() || !target.exists()) return;
        int frame = getGs().frameCount;
        if (frame == vessel.getLastCommandFrame()) return;
        Unit targetUnit = vessel.getTarget();
        boolean same = vessel.getOrder() == Order.CastDefensiveMatrix && target.equals(targetUnit);
        CommandRecord prev = lastCommands.get(vessel.getID());
        if (shouldSkipUnitCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetUnitId : -1,
                CommandKind.SPELL,
                frame,
                target.getID(),
                same,
                targetUnit != null && targetUnit.exists(),
                getLatencyAdjustedCooldown(SPELL_COOLDOWN_FRAMES),
                4)) {
            return;
        }
        if (vessel.useTech(TechType.Defensive_Matrix, target)) {
            recordCommand(vessel.getID(), frame, CommandKind.SPELL, 0, 0, target.getID());
        }
    }

    public static void emp(Unit vessel, Position pos) {
        if (pos == null || vessel == null || !vessel.exists()) return;
        int frame = getGs().frameCount;
        if (frame == vessel.getLastCommandFrame()) return;
        Position targetPos = vessel.getTargetPosition();
        CommandRecord prev = lastCommands.get(vessel.getID());
        if (shouldSkipPositionCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetX : 0,
                prev != null ? prev.targetY : 0,
                CommandKind.SPELL,
                frame,
                pos.getX(),
                pos.getY(),
                vessel.getOrder() == Order.CastEMPShockwave,
                targetPos != null,
                targetPos != null ? targetPos.getX() : 0,
                targetPos != null ? targetPos.getY() : 0,
                getLatencyAdjustedCooldown(SPELL_COOLDOWN_FRAMES),
                32)) {
            return;
        }
        if (vessel.useTech(TechType.EMP_Shockwave, pos)) {
            recordCommand(vessel.getID(), frame, CommandKind.SPELL, pos.getX(), pos.getY(), -1);
        }
    }

    /**
     * Minimum move-target projection distance for air and hovering units so Brood War's flingy
     * halting-distance physics doesn't constantly decelerate them.
     */
    public static int getMinCruiseOvershootPx(UnitType type) {
        if (type == null) return 0;
        if (type == UnitType.Terran_Dropship) return 288;
        if (type == UnitType.Terran_Wraith || type == UnitType.Terran_Valkyrie) return 256;
        if (type == UnitType.Terran_Science_Vessel || type == UnitType.Terran_Battlecruiser) return 192;
        if (type == UnitType.Terran_Vulture) return 112;
        return 0;
    }

    /**
     * Projects a short move target beyond {@code minOvershootPx} along the unit's movement ray,
     * clamped inside playable map bounds with {@code marginPx} so BWAPI never rejects out-of-bounds moves.
     */
    public static int[] computeOvershootPosition(
            int curX,
            int curY,
            int targetX,
            int targetY,
            int minOvershootPx,
            int mapWidthPx,
            int mapHeightPx,
            int marginPx) {
        int maxX = Math.max(marginPx, mapWidthPx - marginPx - 1);
        int maxY = Math.max(marginPx, mapHeightPx - marginPx - 1);
        int clampedTx = Math.max(marginPx, Math.min(maxX, targetX));
        int clampedTy = Math.max(marginPx, Math.min(maxY, targetY));
        if (minOvershootPx <= 0) {
            return new int[]{clampedTx, clampedTy};
        }
        double dx = clampedTx - curX;
        double dy = clampedTy - curY;
        double dist = Math.hypot(dx, dy);
        if (dist < 1.0 || dist >= minOvershootPx) {
            return new int[]{clampedTx, clampedTy};
        }
        int projX = (int) Math.round(curX + (dx / dist) * minOvershootPx);
        int projY = (int) Math.round(curY + (dy / dist) * minOvershootPx);
        return new int[]{
                Math.max(marginPx, Math.min(maxX, projX)),
                Math.max(marginPx, Math.min(maxY, projY))
        };
    }

    private static boolean isGroundFootprintWalkable(Game bwMap, Position pos, int halfBoxPx) {
        if (pos == null || !pos.isValid(bwMap)) return false;
        if (!bwMap.isWalkable(pos.toWalkPosition())) return false;
        int[][] offsets = {{halfBoxPx, halfBoxPx}, {-halfBoxPx, halfBoxPx}, {halfBoxPx, -halfBoxPx}, {-halfBoxPx, -halfBoxPx}};
        for (int[] o : offsets) {
            Position corner = new Position(pos.getX() + o[0], pos.getY() + o[1]);
            if (!corner.isValid(bwMap) || !bwMap.isWalkable(corner.toWalkPosition())) {
                return false;
            }
        }
        return true;
    }

    /** Clears a building place. Squads would send the unit back at once, so it ignores their positions for a while. */
    public static void moveAside(Unit u, Position pos) {
        int id = u.getID();
        int frame = getGs().frameCount;
        int[] start = isMovingAside(asideUntil.remove(id), frame) ? asideStart.get(id) : null;
        if (isFrozen(start, u.getX(), u.getY(), frame)) {
            stop(u);
            start = null;
        } else move(u, pos);
        if (start == null || start[1] != u.getX() || start[2] != u.getY()) {
            asideStart.put(id, new int[]{frame, u.getX(), u.getY()});
        }
        asideUntil.put(id, frame + ASIDE_FRAMES);
    }

    /** A move order that cuts a shot short can leave the unit frozen until it gets a stop order. */
    static boolean isFrozen(int[] start, int x, int y, int frame) {
        return start != null && start[1] == x && start[2] == y && frame - start[0] >= FROZEN_FRAMES;
    }

    static boolean isMovingAside(Integer until, int frame) {
        return until != null && frame < until;
    }

    public static void move(Unit u, Position pos) {
        move(u, pos, true);
    }

    /** Moves without flingy overshoot (for precise stops, hover repair, or drop landing). */
    public static void moveExact(Unit u, Position pos) {
        move(u, pos, false);
    }

    public static void move(Unit u, Position pos, boolean allowOvershoot) {
        if (pos == null || u == null || !u.exists()) return;
        if (u.getType().isWorker()) {
            moveSCV(u, pos);
            return;
        }
        int frame = getGs().frameCount;
        if (frame == u.getLastCommandFrame() || isMovingAside(asideUntil.get(u.getID()), frame)) return;
        Game bwMap = getGs().getGame();
        UnitType type = u.getType();
        Position movePos = pos;
        if (allowOvershoot && type != null) {
            int overshootPx = getMinCruiseOvershootPx(type);
            if (overshootPx > 0) {
                Position cur = u.getPosition();
                int margin = u.isFlying() ? 24 : 16;
                int[] proj = computeOvershootPosition(
                        cur.getX(), cur.getY(), pos.getX(), pos.getY(),
                        overshootPx, bwMap.mapWidth() * 32, bwMap.mapHeight() * 32, margin);
                Position candidate = new Position(proj[0], proj[1]);
                if (u.isFlying()) {
                    movePos = candidate;
                } else if (isGroundFootprintWalkable(bwMap, candidate, 14)) {
                    // Walkability-guarded overshoot for hovering Vultures
                    movePos = candidate;
                }
            }
        }
        if (!movePos.isValid(bwMap)) return;
        if (!u.isFlying() && !bwMap.isWalkable(movePos.toWalkPosition())) {
            // Snap corner-clipped ground targets to tile center before giving up
            Position tileCenter = new Position((movePos.getX() / 32) * 32 + 16, (movePos.getY() / 32) * 32 + 16);
            if (tileCenter.isValid(bwMap) && bwMap.isWalkable(tileCenter.toWalkPosition())) {
                movePos = tileCenter;
            } else {
                return;
            }
        }
        Position targetPos = u.getTargetPosition();
        CommandRecord prev = lastCommands.get(u.getID());
        int baseCooldown = type == UnitType.Terran_Wraith ? 3 : MOVE_COOLDOWN_FRAMES;
        if (prev != null && isMovePending(prev.kind, frame - prev.frame, getLatencyFrames())) return;
        if (shouldBackOffRepeat(prev, CommandKind.MOVE, frame, u.getLastCommandFrame(), movePos, baseCooldown)) return;
        if (shouldSkipPositionCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetX : 0,
                prev != null ? prev.targetY : 0,
                CommandKind.MOVE,
                frame,
                movePos.getX(),
                movePos.getY(),
                u.getOrder() == Order.Move,
                targetPos != null,
                targetPos != null ? targetPos.getX() : 0,
                targetPos != null ? targetPos.getY() : 0,
                getLatencyAdjustedCooldown(baseCooldown),
                MOVE_TOLERANCE_PX)) {
            return;
        }
        if (u.move(movePos)) {
            recordCommand(u.getID(), frame, CommandKind.MOVE, movePos.getX(), movePos.getY(), -1);
        }
    }

    // Credits to @Yegers for a better kite method
    public static Position kiteAway(final Unit unit, final Set<UnitInfo> enemies) {
        try {
            if (enemies.isEmpty()) return null;
            Position ownPosition = unit.getPosition();
            List<MutablePair<Double, Double>> vectors = new ArrayList<>();

            //double minDistance = Double.MAX_VALUE;
            for (final UnitInfo enemy : enemies) {
                final Position enemyPosition = enemy.position;
                Position sub = ownPosition.subtract(enemyPosition);
                MutablePair<Double, Double> unitV = new MutablePair<>((double) sub.getX(), (double) sub.getY());
                //final double distance = enemy.getDistance(unit);
                /*if (distance < minDistance) {
                    minDistance = distance;
                }*/
                /*unitV.first = unitV.first / distance;
                unitV.second = unitV.second / distance;*/
                vectors.add(unitV);
            }
            //minDistance *= 2;
            /*for (MutablePair<Double, Double> vector : vectors){
                vector.first *= minDistance;
                vector.second *= minDistance;
            }*/
            //return GenericMath.add(ownPosition, GenericMath.multiply(1. / vectors.size(), GenericMath.sumAll(vectors)));
            MutablePair<Double, Double> sumAll = Util.sumPosition(vectors);
            double avgX = sumAll.first / vectors.size();
            double avgY = sumAll.second / vectors.size();
            double length = Math.sqrt(avgX * avgX + avgY * avgY);
            if (length < 1e-6) return null;
            Position res = Util.cropPosition(Util.sumPosition(ownPosition, new Position((int) (avgX / length * 64.0), (int) (avgY / length * 64.0))));
            if (!unit.isFlying() && !verifyPosition(res)) return null;
            return res;
        } catch (Exception e) {
            System.err.println("KiteAway Exception");
            e.printStackTrace();
            return null;
        }
    }

    public static void heal(Unit u, Unit heal) {
        if (u == null || heal == null || !u.exists() || !heal.exists()) return;
        int frame = getGs().frameCount;
        if (u.getLastCommandFrame() == frame) return;
        Unit targetUnit = getCurrentTarget(u, u.getTarget());
        CommandRecord prev = lastCommands.get(u.getID());
        if (shouldSkipUnitCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetUnitId : -1,
                CommandKind.HEAL_UNIT,
                frame,
                heal.getID(),
                heal.equals(targetUnit),
                targetUnit != null && targetUnit.exists(),
                getLatencyAdjustedCooldown(HEAL_UNIT_COOLDOWN_FRAMES),
                4)) {
            return;
        }
        if (u.useTech(TechType.Healing, heal)) {
            recordCommand(u.getID(), frame, CommandKind.HEAL_UNIT, 0, 0, heal.getID());
        }
    }

    public static void heal(Unit u, Position heal) {
        if (u == null || heal == null || !u.exists() || !heal.isValid(getGs().bw)) return;
        int frame = getGs().frameCount;
        if (u.getLastCommandFrame() == frame) return;
        Position targetPos = u.getTargetPosition();
        CommandRecord prev = lastCommands.get(u.getID());
        if (shouldSkipPositionCommand(
                prev != null ? prev.kind : null,
                prev != null ? prev.frame : -1,
                prev != null ? prev.targetX : 0,
                prev != null ? prev.targetY : 0,
                CommandKind.HEAL_POS,
                frame,
                heal.getX(),
                heal.getY(),
                u.getOrder() == Order.HealMove,
                targetPos != null,
                targetPos != null ? targetPos.getX() : 0,
                targetPos != null ? targetPos.getY() : 0,
                getLatencyAdjustedCooldown(HEAL_POS_COOLDOWN_FRAMES),
                ATTACK_POS_TOLERANCE_PX)) {
            return;
        }
        if (u.attack(heal)) {
            recordCommand(u.getID(), frame, CommandKind.HEAL_POS, heal.getX(), heal.getY(), -1);
        }
    }

    /**
     * Pure helper: idle Medics hold Order.Medic (not Order.Stop / Order.PlayerGuard),
     * so treating Order.Medic as already stopped prevents 160+ Stop commands per Medic.
     */
    public static boolean isAlreadyStoppedOrder(Order order) {
        return order == Order.Stop || order == Order.PlayerGuard || order == Order.Medic;
    }

    public static void stop(Unit u) {
        if (u == null || !u.exists()) return;
        int frame = getGs().frameCount;
        if (frame == u.getLastCommandFrame()) return;
        if (isAlreadyStoppedOrder(u.getOrder())) return;
        CommandRecord prev = lastCommands.get(u.getID());
        if (prev != null && prev.kind == CommandKind.STOP && frame - prev.frame < getLatencyAdjustedCooldown(STOP_COOLDOWN_FRAMES)) {
            return;
        }
        if (prev != null && prev.kind == CommandKind.ATTACK_POS && frame - prev.frame < 6) {
            return;
        }
        if (u.stop(false)) {
            recordCommand(u.getID(), frame, CommandKind.STOP, 0, 0, -1);
        }
    }

    public static void stim(Unit u) {
        if (u == null || !u.exists()) return;
        int frame = getGs().frameCount;
        if (frame == u.getLastCommandFrame()) return;
        CommandRecord prev = lastCommands.get(u.getID());
        if (prev != null && prev.kind == CommandKind.STIM && frame - prev.frame < getLatencyAdjustedCooldown(STIM_COOLDOWN_FRAMES)) {
            return;
        }
        boolean stimmed = false;
        if (u.getType() == UnitType.Terran_Marine && !u.isStimmed()) {
            stimmed = u.useTech(TechType.Stim_Packs);
        } else if (u.getType() == UnitType.Terran_Firebat && !u.isStimmed()) {
            stimmed = u.useTech(TechType.Stim_Packs);
        }
        if (stimmed) {
            recordCommand(u.getID(), frame, CommandKind.STIM, 0, 0, -1);
        }
    }

    public static boolean siege(Unit st) {
        if (st == null || !st.exists() || st.isSieged()) return false;
        int frame = getGs().frameCount;
        if (frame == st.getLastCommandFrame()) return false;
        Order order = st.getOrder();
        if (order == Order.Sieging || order == Order.Unsieging) return false;
        CommandRecord prev = lastCommands.get(st.getID());
        if (prev != null && prev.kind == CommandKind.SIEGE && frame - prev.frame < getLatencyAdjustedCooldown(SIEGE_COOLDOWN_FRAMES)) {
            return false;
        }
        if (st.siege()) {
            recordCommand(st.getID(), frame, CommandKind.SIEGE, 0, 0, -1);
            TankMicro.recordSiege(st.getID(), frame);
            return true;
        }
        return false;
    }

    public static boolean unsiege(Unit st) {
        if (st == null || !st.exists() || !st.isSieged()) return false;
        int frame = getGs().frameCount;
        if (frame == st.getLastCommandFrame()) return false;
        Order order = st.getOrder();
        if (order == Order.Sieging || order == Order.Unsieging) return false;
        CommandRecord prev = lastCommands.get(st.getID());
        if (prev != null && prev.kind == CommandKind.UNSIEGE && frame - prev.frame < getLatencyAdjustedCooldown(SIEGE_COOLDOWN_FRAMES)) {
            return false;
        }
        if (st.unsiege()) {
            recordCommand(st.getID(), frame, CommandKind.UNSIEGE, 0, 0, -1);
            TankMicro.recordUnsiege(st.getID(), frame);
            return true;
        }
        return false;
    }

    public static Position predictUnitPosition(UnitInfo unit, int frames) {
        if (unit == null || unit.lastPosition == null) return null;
        if (!unit.visible || unit.unit == null || unit.speed == 0.0) return unit.lastPosition;
        return unit.lastPosition.add(new Position((int) (frames * unit.unit.getVelocityX()), (int) (frames * unit.unit.getVelocityY())));
    }

    private static boolean verifyPosition(Position position) {
        if (!position.isValid(getGs().getGame())) return false;
        if (getGs().map.getMap()[position.getY() / 32][position.getX() / 32].equals("0")) return false;
        return getGs().getGame().isWalkable(position.toWalkPosition());
    }

    // Based on @Locutus micro logic, credits to him.
    public static Position kiteAwayAlt(Position unitPos, Position fleePos) {
        Position delta = fleePos.subtract(unitPos);
        double angleToTarget = Math.atan2(delta.getY(), delta.getX());
        Position bestPosition = null;
        boolean shouldBreak = false;
        for (int i = 0; i <= 3; i++) {
            if (shouldBreak) break;
            for (int sign = -1; i == 0 ? sign == -1 : sign <= 1; sign += 2) {
                double a = angleToTarget + (i * sign * Math.PI / 6);
                Position position = new Position(unitPos.getX() - (int) Math.round(64.0 * Math.cos(a)),
                        unitPos.getY() - (int) Math.round(64.0 * Math.sin(a)));
                if (!verifyPosition(position) || !verifyPosition(position.add(new Position(-16, -16))) ||
                        !verifyPosition(position.add(new Position(16, -16))) ||
                        !verifyPosition(position.add(new Position(16, 16))) ||
                        !verifyPosition(position.add(new Position(-16, 16)))) {
                    continue;
                }
                bestPosition = position;
                shouldBreak = true;
            }
        }
        if (bestPosition != null && bestPosition.isValid(getGs().getGame())) {
            return bestPosition;
        }
        return null;
    }

}





