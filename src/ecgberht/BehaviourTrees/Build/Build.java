package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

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
import java.util.List;
import java.util.Map.Entry;

public class Build extends BrainAction {

    private final java.util.Map<Integer, Integer> buildFailCount = new java.util.HashMap<>();

    public Build(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            buildFailCount.keySet().removeIf(id -> gameState.eco.workerBuild.keySet().stream().noneMatch(s -> s.getId() == id));
            List<SCV> toRemove = new ArrayList<>();
            for (Entry<SCV, MutablePair<UnitType, TilePosition>> u : gameState.eco.workerBuild.entrySet()) {
                SCV chosen = u.getKey();
                TilePosition tp = u.getValue().second;
                UnitType type = u.getValue().first;
                Position realEnd = ecgberht.Util.Util.getUnitCenterPosition(tp.toPosition(), type);
                boolean specialCCWalk = type == UnitType.Terran_Command_Center
                        && (!gameState.walkingMinerals.isEmpty() || gameState.fortressSpecialBLsTiles.contains(tp));
                boolean isVisible = gameState.getGame().getBWMap().isVisible(tp);
                boolean canAfford = gameState.canAfford(type);

                if (!specialCCWalk && chosen.getDistance(realEnd) > 128) {
                    if (!isVisible || !canAfford || chosen.getOrder() == Order.PlayerGuard
                            || ecgberht.Util.UtilMicro.shouldMineralWalkNow(chosen, realEnd)) {
                        ecgberht.Util.UtilMicro.moveSCV(chosen, realEnd);
                        continue;
                    }
                }

                if (chosen.getOrder() != Order.PlaceBuilding && isVisible && canAfford) {
                    boolean mineBlocking = false;
                    for (ecgberht.UnitInfo ally : gameState.unitStorage.getAllyUnits().values()) {
                        if (ally.unitType == UnitType.Terran_Vulture_Spider_Mine && ally.unit.exists()) {
                            int tx = ally.tileposition.getX();
                            int ty = ally.tileposition.getY();
                            if (tx >= tp.getX() && tx < tp.getX() + type.tileWidth() &&
                                ty >= tp.getY() && ty < tp.getY() + type.tileHeight()) {
                                if (chosen.getLastCommandFrame() != gameState.frameCount
                                        && !chosen.isStartingAttack()
                                        && !chosen.isAttackFrame()
                                        && !(chosen.getOrder() == Order.AttackUnit && ally.unit.equals(chosen.getOrderTarget()))) {
                                    chosen.attack(ally.unit);
                                }
                                mineBlocking = true;
                                break;
                            }
                        }
                    }
                    if (mineBlocking) continue;

                    // Clear any other friendly movable ground unit standing inside the building footprint (e.g. stranded SCV on an island)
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
                        if (ally.unit instanceof org.openbw.bwapi4j.unit.SiegeTank
                                && ((org.openbw.bwapi4j.unit.SiegeTank) ally.unit).isSieged()) continue;
                        Position aPos = ally.unit.getPosition();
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

                    if (gameState.frameCount - chosen.getLastCommandFrame() < 8) {
                        continue;
                    }
                    if (type == UnitType.Terran_Bunker) {
                        if (!chosen.build(tp, type)) {
                            toRemove.add(chosen);
                            chosen.stop(false);
                            gameState.workerIdle.add(chosen);
                            buildFailCount.remove(chosen.getId());
                        } else {
                            buildFailCount.remove(chosen.getId());
                        }
                    } else if (chosen.getOrder() == Order.PlayerGuard) {
                        if (!chosen.build(tp, type)) {
                            int fails = buildFailCount.merge(chosen.getId(), 1, Integer::sum);
                            if (fails >= 6) {
                                toRemove.add(chosen);
                                chosen.stop(false);
                                gameState.workerIdle.add(chosen);
                                buildFailCount.remove(chosen.getId());
                            } else {
                                nudgeBuilderWalkable(chosen, realEnd, type);
                            }
                        } else {
                            buildFailCount.remove(chosen.getId());
                        }
                    } else if (!chosen.build(tp, type)) {
                        if (chosen.getDistance(realEnd) <= 96) {
                            int fails = buildFailCount.merge(chosen.getId(), 1, Integer::sum);
                            if (fails >= 6) {
                                toRemove.add(chosen);
                                chosen.stop(false);
                                gameState.workerIdle.add(chosen);
                                buildFailCount.remove(chosen.getId());
                            } else {
                                nudgeBuilderWalkable(chosen, realEnd, type);
                            }
                        }
                    } else {
                        buildFailCount.remove(chosen.getId());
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






