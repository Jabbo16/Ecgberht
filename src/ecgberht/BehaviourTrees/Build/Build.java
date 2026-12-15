package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.BuildingMap;
import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.SCV;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

public class Build extends BrainAction {

    public static final int PLACEMENT_BLACKLIST_FRAMES = 24 * 90; // 90 seconds
    private static final int MAX_BUILD_ATTEMPTS = 4;
    private static final int MAX_UNBUILDABLE_ATTEMPTS = 3;
    private static final int MAX_NEAR_SITE_FRAMES = 24 * 25;
    private static final int MAX_LOCAL_ASSIGNMENT_FRAMES = 24 * 28;
    private static final int MAX_TOTAL_ASSIGNMENT_FRAMES = 24 * 60;

    private final Map<Integer, Integer> buildAttemptCount = new HashMap<>();
    private final Map<Integer, Integer> buildAssignFrame = new HashMap<>();
    private final Map<Integer, Integer> buildLastAttemptFrame = new HashMap<>();
    private final java.util.Set<Integer> nudgedBuilders = new java.util.HashSet<>();

    public static final int MINE_CLEAR_FOOTPRINT_MARGIN_PX = 16;
    public static final int BUILD_RETRY_COOLDOWN_FRAMES = 24;
    public static final int NATURAL_CC_BLACKLIST_FRAMES = 24 * 12;
    public static final int EXPAND_OR_REFINERY_BLACKLIST_FRAMES = 24 * 20;

    /**
     * Pure pixel-overlap check for allied Spider Mines blocking a building footprint.
     * Uses a 16px margin around the tile footprint because Spider Mines have a 12x12px
     * collision box and border-adjacent mines block SC:BW building placement even when
     * their TilePosition lies 1 tile outside [buildTileX, buildTileX + tileWidth).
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
     * Enforces a minimum cooldown between build/unbuildable retry attempts regardless of
     * whether BWAPI updated {@code lastCommandFrame}, preventing 3 consecutive frames of
     * transient unbuildability from instant-aborting and blacklisting an expansion site.
     */
    public static boolean canAttemptBuildNow(int currentFrame, int lastCommandFrame, int lastAttemptFrame) {
        if (currentFrame - lastCommandFrame < BUILD_RETRY_COOLDOWN_FRAMES) return false;
        return currentFrame - lastAttemptFrame >= BUILD_RETRY_COOLDOWN_FRAMES;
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
        if (visibleAndUnbuildable && attempts >= MAX_UNBUILDABLE_ATTEMPTS) return true;
        if (attempts >= MAX_BUILD_ATTEMPTS) return true;
        if (elapsedFrames >= MAX_NEAR_SITE_FRAMES && distancePx <= 160.0) return true;
        return elapsedFrames >= MAX_TOTAL_ASSIGNMENT_FRAMES;
    }

    @Override
    public BrainStatus execute() {
        try {
            buildAttemptCount.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getId() == id));
            buildAssignFrame.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getId() == id));
            buildLastAttemptFrame.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getId() == id));
            nudgedBuilders.removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getId() == id));
            List<SCV> toRemove = new ArrayList<>();
            for (Entry<SCV, MutablePair<UnitType, TilePosition>> u : gameState.eco.workerBuild.entrySet()) {
                SCV chosen = u.getKey();
                TilePosition tp = u.getValue().second;
                UnitType type = u.getValue().first;
                int scvId = chosen.getId();
                int startFrame = buildAssignFrame.computeIfAbsent(scvId, k -> gameState.frameCount);
                int elapsed = Math.max(0, gameState.frameCount - startFrame);
                Position realEnd = ecgberht.Util.Util.getUnitCenterPosition(tp.toPosition(), type);
                double distToSite = chosen.getDistance(realEnd);
                boolean specialCCWalk = type == UnitType.Terran_Command_Center
                        && (!gameState.walkingMinerals.isEmpty() || gameState.fortressSpecialBLsTiles.contains(tp));
                boolean isVisible = gameState.getGame().getBWMap().isVisible(tp);
                boolean canAfford = gameState.canAfford(type);

                // Clear any allied Spider Mine overlapping the footprint (or its 16px border) as soon as
                // the builder is near the visible site, even while still approaching or waiting on minerals.
                if (chosen.getOrder() != Order.PlaceBuilding && isVisible && distToSite <= 224) {
                    org.openbw.bwapi4j.unit.PlayerUnit blockingMine = findBlockingAlliedSpiderMine(tp, type);
                    if (blockingMine != null) {
                        // Pause stuck-assignment timer while actively clearing mines
                        buildAssignFrame.put(scvId, Math.min(gameState.frameCount, startFrame + 1));
                        if (chosen.getLastCommandFrame() != gameState.frameCount
                                && !chosen.isStartingAttack()
                                && !chosen.isAttackFrame()
                                && !(chosen.getOrder() == Order.AttackUnit && blockingMine.equals(chosen.getOrderTarget()))) {
                            chosen.attack(blockingMine);
                        }
                        continue;
                    }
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

                if (chosen.getOrder() != Order.PlaceBuilding && isVisible && canAfford) {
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
                        if (!(ally.unit instanceof org.openbw.bwapi4j.unit.MobileUnit)) continue;
                        if (((org.openbw.bwapi4j.unit.MobileUnit) ally.unit).getTransport() != null) continue;
                        Position aPos = ally.unit.getPosition();
                        if (ally.unit instanceof org.openbw.bwapi4j.unit.SiegeTank
                                && ((org.openbw.bwapi4j.unit.SiegeTank) ally.unit).isSieged()) {
                            if (ecgberht.Util.TankMicro.overlapsBuildingFootprint(
                                    aPos.getX(), aPos.getY(), tp.getX(), tp.getY(), type.tileWidth(), type.tileHeight())) {
                                org.openbw.bwapi4j.unit.SiegeTank st = (org.openbw.bwapi4j.unit.SiegeTank) ally.unit;
                                if (!st.isAttacking() && !st.isStartingAttack() && st.getOrder() != Order.Unsieging) {
                                    ecgberht.Util.UtilMicro.unsiege(st);
                                }
                                allyBlocking = true;
                            }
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
                                if (gameState.getGame().getBWMap().isValidPosition(clearPos)
                                        && gameState.getGame().getBWMap().isWalkable(clearPos.toWalkPosition())) {
                                    ecgberht.Util.UtilMicro.move((org.openbw.bwapi4j.unit.MobileUnit) ally.unit, clearPos);
                                    allyBlocking = true;
                                    break;
                                }
                            }
                        }
                    }
                    if (allyBlocking) continue;

                    int lastAttempt = buildLastAttemptFrame.getOrDefault(scvId, -1000);
                    if (!canAttemptBuildNow(gameState.frameCount, chosen.getLastCommandFrame(), lastAttempt)) {
                        continue;
                    }

                    int prevAttempts = buildAttemptCount.getOrDefault(scvId, 0);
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

                    if (shouldAbortBuild(attempts, elapsed, distToSite, visibleAndUnbuildable)) {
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
                        if (!chosen.build(tp, type)) {
                            abortAndBlacklist(chosen, tp, type, toRemove);
                        }
                    } else if (!chosen.build(tp, type)) {
                        if (distToSite <= 128) {
                            nudgeBuilderWalkable(chosen, realEnd, type);
                        }
                    }
                }
            }
            for (SCV s : toRemove) gameState.eco.workerBuild.remove(s);
            if (!toRemove.isEmpty()) gameState.eco.recomputeDeltaCash();
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private org.openbw.bwapi4j.unit.PlayerUnit findBlockingAlliedSpiderMine(TilePosition tp, UnitType type) {
        if (tp == null || type == null) return null;
        int w = type.tileWidth();
        int h = type.tileHeight();
        for (org.openbw.bwapi4j.unit.PlayerUnit u : gameState.getGame().getUnits(gameState.getPlayer())) {
            if (u == null || !u.exists() || u.getType() != UnitType.Terran_Vulture_Spider_Mine) continue;
            Position mPos = u.getPosition();
            if (mPos != null && isMineBlockingFootprint(mPos.getX(), mPos.getY(), tp.getX(), tp.getY(), w, h)) {
                return u;
            }
        }
        return null;
    }

    private boolean isNaturalCommandCenterTile(TilePosition tp, UnitType type) {
        if (tp == null || type != UnitType.Terran_Command_Center) return false;
        if (gameState.BLs.size() > 1 && tp.equals(gameState.BLs.get(1).getLocation())) return true;
        if (gameState.naturalArea != null && gameState.bwem != null && gameState.bwem.getMap() != null
                && gameState.getGame().getBWMap().isValidPosition(tp)) {
            bwem.Area area = gameState.bwem.getMap().getArea(tp);
            return gameState.naturalArea.equals(area);
        }
        return false;
    }

    private void abortAndBlacklist(SCV chosen, TilePosition tp, UnitType type, List<SCV> toRemove) {
        toRemove.add(chosen);
        chosen.stop(false);
        gameState.workerIdle.add(chosen);
        buildAttemptCount.remove(chosen.getId());
        buildAssignFrame.remove(chosen.getId());
        buildLastAttemptFrame.remove(chosen.getId());
        nudgedBuilders.remove(chosen.getId());
        boolean isNatCC = isNaturalCommandCenterTile(tp, type);
        int blacklistDuration = computeBlacklistDuration(type, isNatCC);
        if (type == UnitType.Terran_Command_Center || type == UnitType.Terran_Refinery) {
            // Never escalate natural/expansion CCs or Refineries to 5-minute exponential backoff
            BuildingMap.blacklistPlacement(tp, type, gameState.frameCount + blacklistDuration);
        } else {
            BuildingMap.blacklistPlacementWithBackoff(tp, type, gameState.frameCount, blacklistDuration);
        }
    }

    private void nudgeBuilderWalkable(SCV chosen, Position realEnd, UnitType type) {
        int[] dirsX = {1, -1, 0, 0, 1, -1, 1, -1};
        int[] dirsY = {0, 0, 1, -1, 1, 1, -1, -1};
        for (int d = 0; d < dirsX.length; d++) {
            Position nudge = ecgberht.Util.Util.cropPosition(new Position(
                    realEnd.getX() + dirsX[d] * (type.tileWidth() * 16 + 32),
                    realEnd.getY() + dirsY[d] * (type.tileHeight() * 16 + 32)));
            if (gameState.getGame().getBWMap().isValidPosition(nudge)
                    && gameState.getGame().getBWMap().isWalkable(nudge.toWalkPosition())) {
                chosen.move(nudge);
                return;
            }
        }
    }
}
