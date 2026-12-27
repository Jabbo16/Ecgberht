package ecgberht.BehaviourTrees.Build;
import ecgberht.Util.Util;
import ecgberht.brain.*;

import ecgberht.BuildingMap;
import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Order;
import bwapi.Position;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

public class Build extends BrainAction {

    public static final int PLACEMENT_BLACKLIST_FRAMES = 24 * 90; // 90 seconds
    private static final int MAX_BUILD_ATTEMPTS = 4;
    private static final int MAX_UNBUILDABLE_ATTEMPTS = 3;
    private static final int MAX_STANDARD_BUILD_ATTEMPTS = 3;
    private static final int MAX_STANDARD_UNBUILDABLE_ATTEMPTS = 2;
    private static final int MAX_NEAR_SITE_FRAMES = 24 * 25;
    private static final int MAX_LOCAL_ASSIGNMENT_FRAMES = 24 * 28;
    private static final int TURRET_RETRY_FRAMES = 12;
    private static final int MAX_TURRET_SITE_FRAMES = 24 * 5;
    private static final int MAX_TOTAL_ASSIGNMENT_FRAMES = 24 * 60;

    private final Map<Integer, Integer> buildAttemptCount = new HashMap<>();
    private final Map<Integer, Integer> buildAssignFrame = new HashMap<>();
    private final Map<Integer, Integer> buildLastAttemptFrame = new HashMap<>();
    private final Map<Integer, Integer> buildFirstAttemptFrame = new HashMap<>();
    private final java.util.Set<Integer> nudgedBuilders = new java.util.HashSet<>();

    public static final int MINE_CLEAR_FOOTPRINT_MARGIN_PX = 24;
    public static final double MINE_CLEAR_APPROACH_DIST_PX = 256.0;
    public static final int MINE_ATTACK_REISSUE_COOLDOWN_FRAMES = 8;
    public static final int BUILD_RETRY_COOLDOWN_FRAMES = 24;
    public static final int STANDARD_BUILD_RETRY_COOLDOWN_FRAMES = 48;
    public static final int NATURAL_CC_BLACKLIST_FRAMES = 24 * 12;
    public static final int EXPAND_OR_REFINERY_BLACKLIST_FRAMES = 24 * 20;

    /**
     * Pure pixel-overlap check for allied Spider Mines blocking a building footprint.
     * Uses a 24px margin around the tile footprint so border-adjacent mines (which block SC:BW
     * building placement even when their TilePosition lies 1 tile outside the footprint) are
     * always detected and cleared before placing the building.
     */
    public static boolean isMineBlockingFootprint(
            int mineX,
            int mineY,
            int buildTileX,
            int buildTileY,
            int tileWidth,
            int tileHeight) {
        if (tileWidth <= 0 || tileHeight <= 0) return false;
        int left = buildTileX * 32 - MINE_CLEAR_FOOTPRINT_MARGIN_PX;
        int top = buildTileY * 32 - MINE_CLEAR_FOOTPRINT_MARGIN_PX;
        int right = (buildTileX + tileWidth) * 32 + MINE_CLEAR_FOOTPRINT_MARGIN_PX;
        int bottom = (buildTileY + tileHeight) * 32 + MINE_CLEAR_FOOTPRINT_MARGIN_PX;
        return mineX >= left && mineX <= right && mineY >= top && mineY <= bottom;
    }

    /**
     * Returns true when the builder SCV is close enough to break off approach/PlaceBuilding
     * and destroy an allied Spider Mine blocking the footprint BEFORE attempting to build.
     */
    public static boolean shouldClearAlliedSpiderMineNow(boolean hasBlockingMine, double distToSitePx) {
        return hasBlockingMine && distToSitePx <= MINE_CLEAR_APPROACH_DIST_PX;
    }

    /**
     * Latency-safe guard for issuing {@code scv.attack(alliedMine)} so we never spam AttackUnit
     * every frame or interrupt an active attack swing while clearing our own Spider Mine.
     */
    public static boolean shouldIssueAttackOnAlliedMine(
            int currentFrame,
            int lastCommandFrame,
            boolean isStartingAttack,
            boolean isAttackFrame,
            boolean alreadyTargetingThisMine) {
        if (isStartingAttack || isAttackFrame || alreadyTargetingThisMine) return false;
        return currentFrame - lastCommandFrame >= MINE_ATTACK_REISSUE_COOLDOWN_FRAMES;
    }

    /**
     * Enforces a minimum cooldown between build/unbuildable retry attempts regardless of
     * whether BWAPI updated {@code lastCommandFrame}, preventing 3 consecutive frames of
     * transient unbuildability from instant-aborting and blacklisting an expansion site.
     */
    public static boolean canAttemptBuildNow(int currentFrame, int lastCommandFrame, int lastAttemptFrame) {
        return canAttemptBuildNow(currentFrame, lastCommandFrame, lastAttemptFrame, 1);
    }

    public static boolean canAttemptBuildNow(
            int currentFrame,
            int lastCommandFrame,
            int lastAttemptFrame,
            int previousAttempts) {
        return canAttemptBuildNow(currentFrame, lastCommandFrame, lastAttemptFrame, previousAttempts, false);
    }

    public static boolean canAttemptBuildNow(
            int currentFrame,
            int lastCommandFrame,
            int lastAttemptFrame,
            int previousAttempts,
            boolean isStandardBuilding) {
        int baseCooldown = isStandardBuilding ? STANDARD_BUILD_RETRY_COOLDOWN_FRAMES : BUILD_RETRY_COOLDOWN_FRAMES;
        int cooldown = previousAttempts <= 0 ? 6 : baseCooldown;
        if (currentFrame - lastCommandFrame < cooldown) return false;
        return currentFrame - lastAttemptFrame >= cooldown;
    }

    /**
     * Blacklist duration for failed placements: natural Command Centers use a short flat
     * cooldown (never 5-minute exponential backoff), other expansions/Refineries use a
     * moderate flat cooldown, and standard buildings keep exponential backoff.
     */
    public static int computeBlacklistDuration(UnitType type, boolean isNaturalCC) {
        if (type == UnitType.Terran_Command_Center && isNaturalCC) {
            return NATURAL_CC_BLACKLIST_FRAMES;
        }
        if (type == UnitType.Terran_Command_Center || type == UnitType.Terran_Refinery) {
            return EXPAND_OR_REFINERY_BLACKLIST_FRAMES;
        }
        return PLACEMENT_BLACKLIST_FRAMES;
    }

    /**
     * Pure helper deciding whether a retrying builder should step aside (nudge) on its own
     * frame BEFORE retrying build(), rather than issuing move() on the same frame as build()
     * (which previously cancelled the just-issued build command!).
     */
    public static boolean shouldPreNudgeBeforeRetry(
            int previousAttempts,
            boolean alreadyNudged,
            double distancePx,
            boolean isBunker) {
        if (isBunker || alreadyNudged) return false;
        return previousAttempts >= 2 && distancePx <= 128.0;
    }

    public Build(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Unconditional timeout guard for pending builder SCVs: catches SCVs stuck indefinitely
     * in Order.PlaceBuilding or permanently blocked by friendly units (which previously caused
     * 90+ second supply blocks when a Supply Depot tile was unreachable).
     */
    public static boolean shouldAbortStuckAssignment(
            int elapsedFrames,
            boolean isCommandCenter,
            boolean isProxy) {
        int limit = (isCommandCenter || isProxy) ? MAX_TOTAL_ASSIGNMENT_FRAMES : MAX_LOCAL_ASSIGNMENT_FRAMES;
        return elapsedFrames >= limit;
    }

    /** Frames since the first attempt, because the walk to a proxy is longer than MAX_NEAR_SITE_FRAMES. */
    public static int framesAtSite(Map<Integer, Integer> firstAttempts, int scvId, int frame) {
        return frame - firstAttempts.computeIfAbsent(scvId, k -> frame);
    }

    /**
     * Decide whether a pending worker build assignment is stuck/unbuildable and must be aborted + blacklisted.
     * Note: BWAPI's Unit.build() returns true even when StarCraft rejects placement 3 frames later,
     * so attempts MUST be counted across all retries rather than reset when build() returns true.
     */
    public static boolean shouldAbortBuild(
            int attempts,
            int elapsedFrames,
            double distancePx,
            boolean visibleAndUnbuildable) {
        return shouldAbortBuild(attempts, elapsedFrames, distancePx, visibleAndUnbuildable, false);
    }

    public static boolean shouldAbortBuild(
            int attempts,
            int elapsedFrames,
            double distancePx,
            boolean visibleAndUnbuildable,
            boolean isStandardBuilding) {
        int maxUnbuildable = isStandardBuilding ? MAX_STANDARD_UNBUILDABLE_ATTEMPTS : MAX_UNBUILDABLE_ATTEMPTS;
        int maxAttempts = isStandardBuilding ? MAX_STANDARD_BUILD_ATTEMPTS : MAX_BUILD_ATTEMPTS;
        if (visibleAndUnbuildable && attempts >= maxUnbuildable) return true;
        if (attempts >= maxAttempts) return true;
        if (elapsedFrames >= MAX_NEAR_SITE_FRAMES && distancePx <= 160.0) return true;
        return elapsedFrames >= MAX_TOTAL_ASSIGNMENT_FRAMES;
    }

    @Override
    public BrainStatus execute() {
        try {
            buildAttemptCount.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getID() == id));
            buildAssignFrame.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getID() == id));
            buildLastAttemptFrame.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getID() == id));
            buildFirstAttemptFrame.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getID() == id));
            nudgedBuilders.removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getID() == id));
            List<Unit> toRemove = new ArrayList<>();
            for (Entry<Unit, MutablePair<UnitType, TilePosition>> u : gameState.eco.workerBuild.entrySet()) {
                Unit chosen = u.getKey();
                TilePosition tp = u.getValue().second;
                UnitType type = u.getValue().first;
                int scvId = chosen.getID();
                int startFrame = buildAssignFrame.computeIfAbsent(scvId, k -> gameState.frameCount);
                int elapsed = Math.max(0, gameState.frameCount - startFrame);
                Position realEnd = ecgberht.Util.Util.getUnitCenterPosition(tp.toPosition(), type);
                double distToSite = chosen.getDistance(realEnd);
                boolean specialCCWalk = type == UnitType.Terran_Command_Center
                        && (!gameState.walkingMinerals.isEmpty() || gameState.fortressSpecialBLsTiles.contains(tp));
                boolean isVisible = gameState.getGame().isVisible(tp);
                boolean canAfford = gameState.canAfford(type);

                // Always destroy any allied Spider Mine overlapping the building footprint (or its 24px border)
                // BEFORE attempting to place the building — even if PlaceBuilding was already ordered,
                // before top-left tile visibility updates, or while waiting to reach full mineral cost.
                Unit blockingMine = findBlockingAlliedSpiderMine(tp, type, chosen.getPosition());
                if (shouldClearAlliedSpiderMineNow(blockingMine != null, distToSite)) {
                    // Pause stuck-assignment timer and reset build attempts while clearing allied mines
                    buildAssignFrame.put(scvId, Math.min(gameState.frameCount, startFrame + 1));
                    buildAttemptCount.remove(scvId);
                    boolean alreadyTargeting = chosen.getOrder() == Order.AttackUnit
                            && (blockingMine.equals(chosen.getOrderTarget()) || blockingMine.equals(chosen.getTarget()));
                    if (shouldIssueAttackOnAlliedMine(
                            gameState.frameCount,
                            chosen.getLastCommandFrame(),
                            chosen.isStartingAttack(),
                            chosen.isAttackFrame(),
                            alreadyTargeting)) {
                        chosen.attack(blockingMine);
                    }
                    continue;
                }

                if (shouldAbortStuckAssignment(
                        elapsed,
                        type == UnitType.Terran_Command_Center,
                        gameState.getStrat().proxy && type == UnitType.Terran_Barracks)) {
                    abortAndBlacklist(chosen, tp, type, toRemove);
                    continue;
                }

                if (!specialCCWalk && distToSite > 128) {
                    ecgberht.Util.UtilMicro.moveSCV(chosen, realEnd);
                    continue;
                }

                // The SCV of a Bunker may arrive before its Barracks finishes
                if (type == UnitType.Terran_Bunker && gameState.tech.MBs.isEmpty()) {
                    if (gameState.firstBarracks() == null) {
                        toRemove.add(chosen);
                        gameState.workerIdle.add(chosen);
                    }
                    continue;
                }

                if (chosen.getOrder() != Order.PlaceBuilding && isVisible && canAfford) {
                    if (type == UnitType.Terran_Missile_Turret) {
                        if (framesAtSite(buildFirstAttemptFrame, scvId, gameState.frameCount) >= MAX_TURRET_SITE_FRAMES) {
                            abortAndBlacklist(chosen, tp, type, toRemove);
                        } else if (gameState.frameCount - buildLastAttemptFrame.getOrDefault(scvId, -1000) >= TURRET_RETRY_FRAMES) {
                            buildLastAttemptFrame.put(scvId, gameState.frameCount);
                            if (gameState.getGame().canBuildHere(tp, type, chosen)) chosen.build(type, tp);
                            else moveAlliesAside(gameState, chosen, tp, type);
                        }
                        continue;
                    }
                    // Clear any other friendly movable ground unit (or sieged tank) standing inside the building footprint
                    boolean allyBlocking = false;
                    int leftPx = tp.getX() * 32 - 8;
                    int topPx = tp.getY() * 32 - 8;
                    int rightPx = (tp.getX() + type.tileWidth()) * 32 + 8;
                    int bottomPx = (tp.getY() + type.tileHeight()) * 32 + 8;
                    for (ecgberht.UnitInfo ally : gameState.unitStorage.getAllyUnits().values()) {
                        if (ally == null || ally.unit == null || !ally.unit.exists() || ally.flying) continue;
                        if (ally.unit.equals(chosen) || ally.unitType.isBuilding()
                                || ally.unitType == UnitType.Terran_Vulture_Spider_Mine) continue;
                        if (ally.unitType.isSpell()) continue;
                        if (ally.unit.getTransport() != null) continue;
                        Position aPos = ally.unit.getPosition();
                        if (Util.isSiegeTank(ally.unitType)
                                && ally.unit.isSieged()) {
                            if (unsiegeOnPlace(ally.unit, tp, type)) allyBlocking = true;
                            continue;
                        }
                        if (aPos.getX() >= leftPx && aPos.getX() <= rightPx
                                && aPos.getY() >= topPx && aPos.getY() <= bottomPx) {
                            int[] dirsX = {1, -1, 0, 0, 1, -1, 1, -1};
                            int[] dirsY = {0, 0, 1, -1, 1, 1, -1, -1};
                            for (int d = 0; d < dirsX.length; d++) {
                                Position clearPos = ecgberht.Util.Util.cropPosition(new Position(
                                        realEnd.getX() + dirsX[d] * (type.tileWidth() * 16 + 48),
                                        realEnd.getY() + dirsY[d] * (type.tileHeight() * 16 + 48)));
                                if (clearPos.isValid(gameState.getGame())
                                        && gameState.getGame().isWalkable(clearPos.toWalkPosition())) {
                                    ecgberht.Util.UtilMicro.moveAside(ally.unit, clearPos);
                                    allyBlocking = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (allyBlocking) continue;

                    int prevAttempts = buildAttemptCount.getOrDefault(scvId, 0);
                    int lastAttempt = buildLastAttemptFrame.getOrDefault(scvId, -1000);
                    boolean isStandardBuilding = type != UnitType.Terran_Command_Center && type != UnitType.Terran_Refinery;
                    if (!canAttemptBuildNow(gameState.frameCount, chosen.getLastCommandFrame(), lastAttempt, prevAttempts, isStandardBuilding)) {
                        continue;
                    }

                    if (shouldPreNudgeBeforeRetry(prevAttempts, nudgedBuilders.contains(scvId), distToSite, type == UnitType.Terran_Bunker)) {
                        // Nudge SCV on its own frame so it clears self-blocking before the next build() retry
                        nudgedBuilders.add(scvId);
                        buildLastAttemptFrame.put(scvId, gameState.frameCount);
                        nudgeBuilderWalkable(chosen, realEnd, type);
                        continue;
                    }

                    boolean visibleAndUnbuildable = isVisible && !gameState.getGame().canBuildHere(tp, type, chosen);
                    buildLastAttemptFrame.put(scvId, gameState.frameCount);
                    int attempts = buildAttemptCount.merge(scvId, 1, Integer::sum);

                    int atSite = framesAtSite(buildFirstAttemptFrame, scvId, gameState.frameCount);
                    if (shouldAbortBuild(attempts, atSite, distToSite, visibleAndUnbuildable, isStandardBuilding)) {
                        abortAndBlacklist(chosen, tp, type, toRemove);
                        continue;
                    }

                    if (visibleAndUnbuildable) {
                        if (distToSite <= 128 && type != UnitType.Terran_Bunker) {
                            nudgeBuilderWalkable(chosen, realEnd, type);
                        }
                        continue;
                    }

                    if (type == UnitType.Terran_Bunker) {
                        if (!chosen.build(type, tp)) {
                            abortAndBlacklist(chosen, tp, type, toRemove);
                        }
                    } else if (!chosen.build(type, tp)) {
                        if (distToSite <= 128) {
                            nudgeBuilderWalkable(chosen, realEnd, type);
                        }
                    }
                }
            }
            for (Unit s : toRemove) gameState.eco.workerBuild.remove(s);
            if (!toRemove.isEmpty()) gameState.eco.recomputeDeltaCash();
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private Unit findBlockingAlliedSpiderMine(TilePosition tp, UnitType type, Position scvPos) {
        if (tp == null || type == null) return null;
        int w = type.tileWidth();
        int h = type.tileHeight();
        Unit closest = null;
        double bestDist = Double.MAX_VALUE;
        for (Unit u : gameState.myUnits) {
            if (u == null || !u.exists() || u.getType() != UnitType.Terran_Vulture_Spider_Mine) continue;
            Position mPos = u.getPosition();
            if (mPos != null && isMineBlockingFootprint(mPos.getX(), mPos.getY(), tp.getX(), tp.getY(), w, h)) {
                double d = scvPos != null ? scvPos.getApproxDistance(mPos) : 0.0;
                if (closest == null || d < bestDist) {
                    bestDist = d;
                    closest = u;
                }
            }
        }
        return closest;
    }

    private boolean isNaturalCommandCenterTile(TilePosition tp, UnitType type) {
        if (tp == null || type != UnitType.Terran_Command_Center) return false;
        if (gameState.BLs.size() > 1 && tp.equals(gameState.BLs.get(1).getLocation())) return true;
        if (gameState.naturalArea != null && gameState.bwem != null && gameState.bwem.getMap() != null
                && tp.isValid(gameState.getGame())) {
            bwem.Area area = gameState.bwem.getMap().getArea(tp);
            return gameState.naturalArea.equals(area);
        }
        return false;
    }

    /** Turrets go next to the minerals, where the SCVs that mine cross the place all the time. */
    public static void moveAlliesAside(GameState gameState, Unit builder, TilePosition tp, UnitType type) {
        Position center = ecgberht.Util.Util.getUnitCenterPosition(tp.toPosition(), type);
        int reach = type.tileWidth() * 16 + 16;
        for (ecgberht.UnitInfo ally : gameState.unitStorage.getAllyUnits().values()) {
            if (ally.unit.equals(builder) || ally.flying || ally.unitType.isBuilding() || ally.unit.isLoaded()) continue;
            if (gameState.eco.workerBuild.containsKey(ally.unit) || gameState.eco.workerTask.containsKey(ally.unit)
                    || gameState.eco.repairerTask.containsKey(ally.unit) || gameState.eco.workerDefenders.containsKey(ally.unit)) continue;
            if (Util.isSiegeTank(ally.unitType) && ally.unit.isSieged()) unsiegeOnPlace(ally.unit, tp, type);
            if (!ally.unitType.canMove()) continue;
            int dx = ally.unit.getX() - center.getX();
            int dy = ally.unit.getY() - center.getY();
            if (Math.abs(dx) > reach || Math.abs(dy) > reach) continue;
            double scale = (reach + 48) / Math.max(1.0, Math.hypot(dx, dy));
            Position aside = ecgberht.Util.Util.cropPosition(new Position(
                    center.getX() + (int) (dx * scale), center.getY() + (int) (dy * scale)));
            ecgberht.Util.UtilMicro.moveAside(ally.unit, aside);
        }
    }

    private static boolean unsiegeOnPlace(Unit tank, TilePosition tp, UnitType type) {
        if (!ecgberht.Util.TankMicro.overlapsBuildingFootprint(
                tank.getX(), tank.getY(), tp.getX(), tp.getY(), type.tileWidth(), type.tileHeight())) return false;
        if (!tank.isAttacking() && !tank.isStartingAttack() && tank.getOrder() != Order.Unsieging) {
            ecgberht.Util.UtilMicro.unsiege(tank);
        }
        return true;
    }

    private void abortAndBlacklist(Unit chosen, TilePosition tp, UnitType type, List<Unit> toRemove) {
        toRemove.add(chosen);
        chosen.stop(false);
        gameState.workerIdle.add(chosen);
        buildAttemptCount.remove(chosen.getID());
        buildAssignFrame.remove(chosen.getID());
        buildLastAttemptFrame.remove(chosen.getID());
        buildFirstAttemptFrame.remove(chosen.getID());
        nudgedBuilders.remove(chosen.getID());
        boolean isNatCC = isNaturalCommandCenterTile(tp, type);
        int blacklistDuration = computeBlacklistDuration(type, isNatCC);
        if (type == UnitType.Terran_Command_Center || type == UnitType.Terran_Refinery) {
            // Never escalate natural/expansion CCs or Refineries to 5-minute exponential backoff
            BuildingMap.blacklistPlacement(tp, type, gameState.frameCount + blacklistDuration);
        } else {
            BuildingMap.blacklistPlacementWithBackoff(tp, type, gameState.frameCount, blacklistDuration);
        }
    }

    private bwem.Area getAreaWithFallback(TilePosition tp) {
        if (tp == null || gameState.bwem == null || gameState.bwem.getMap() == null
                || !tp.isValid(gameState.getGame())) {
            return null;
        }
        bwem.Area area = gameState.bwem.getMap().getArea(tp);
        return area != null ? area : gameState.bwem.getMap().getNearestArea(tp);
    }

    private void nudgeBuilderWalkable(Unit chosen, Position realEnd, UnitType type) {
        bwem.Area requiredIslandArea = null;
        if (type == UnitType.Terran_Command_Center && gameState.bwem != null && gameState.bwem.getMap() != null
                && gameState.islandBases != null && !gameState.islandBases.isEmpty()) {
            bwem.Area scvArea = chosen != null ? getAreaWithFallback(chosen.getTilePosition()) : null;
            bwem.Area endArea = realEnd != null ? getAreaWithFallback(realEnd.toTilePosition()) : null;
            for (bwem.Base b : gameState.islandBases) {
                if (b == null || b.getArea() == null) continue;
                if (b.getArea().equals(scvArea) || b.getArea().equals(endArea)) {
                    requiredIslandArea = b.getArea();
                    break;
                }
            }
        }
        int[] dirsX = {1, -1, 0, 0, 1, -1, 1, -1};
        int[] dirsY = {0, 0, 1, -1, 1, 1, -1, -1};
        for (int d = 0; d < dirsX.length; d++) {
            Position nudge = ecgberht.Util.Util.cropPosition(new Position(
                    realEnd.getX() + dirsX[d] * (type.tileWidth() * 16 + 32),
                    realEnd.getY() + dirsY[d] * (type.tileHeight() * 16 + 32)));
            if (nudge.isValid(gameState.getGame())
                    && gameState.getGame().isWalkable(nudge.toWalkPosition())) {
                if (requiredIslandArea != null) {
                    bwem.Area nudgeArea = getAreaWithFallback(nudge.toTilePosition());
                    if (!requiredIslandArea.equals(nudgeArea)) continue;
                }
                chosen.move(nudge);
                return;
            }
        }
    }
}
