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

    public Build(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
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

                    if (type == UnitType.Terran_Bunker) {
                        if (!chosen.build(tp, type)) {
                            gameState.eco.deltaCash.first -= type.mineralPrice();
                            gameState.eco.deltaCash.second -= type.gasPrice();
                            toRemove.add(chosen);
                            chosen.stop(false);
                            gameState.workerIdle.add(chosen);
                        }
                    } else if (chosen.getOrder() == Order.PlayerGuard) {
                        if (Math.random() < 0.8) chosen.build(tp, type);
                        else chosen.move(chosen.getPosition().add(new Position(32, 0)));
                    } else chosen.build(tp, type);
                }
            }
            for (SCV s : toRemove) gameState.eco.workerBuild.remove(s);
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






