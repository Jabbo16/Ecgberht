package ecgberht.Agents;

import ecgberht.Simulation.SimInfo;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.Util.UtilMicro;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.unit.MobileUnit;
import org.openbw.bwapi4j.unit.Unit;

import java.util.List;
import java.util.stream.Collectors;

import static ecgberht.Ecgberht.getGs;

public class BaseScoutAgent extends Agent {
    private SimInfo mySim;
    private List<ecgberht.BaseManager.Garrison> cachedScoutBases = null;
    private int cachedScoutBasesFrame = -100;

    public BaseScoutAgent(Unit unit) {
        super(unit);
    }

    @Override
    public boolean runAgent() {
        try {
            if (!myUnit.exists() || unitInfo == null)
                return true;

            SimInfo.SimType simType = unitInfo.flying ? SimInfo.SimType.AIR : SimInfo.SimType.GROUND;
            mySim = getGs().sim.getSimulation(unitInfo, simType);

            if (!mySim.enemies.isEmpty()) {
                Position myPos = myUnit.getPosition();
                boolean hasActiveThreat = false;
                boolean speedAdvantage = true;
                for (UnitInfo e : mySim.enemies) {
                    if (e == null || !Util.canAttack(e, unitInfo)) continue;
                    boolean fleeing = e.visible && e.position != null && !e.unitType.isBuilding()
                            && !e.unit.isAttacking() && !e.unit.isStartingAttack()
                            && ecgberht.Util.RangedMicro.isTargetFleeing(
                                    myPos.getX(), myPos.getY(),
                                    e.position.getX(), e.position.getY(),
                                    e.unit.getVelocityX(), e.unit.getVelocityY());
                    if (fleeing) continue;
                    hasActiveThreat = true;
                    if (e.unitType.isBuilding()
                            || e.speed >= unitInfo.speed
                            || (e.flying && !unitInfo.flying)
                            || (!unitInfo.flying && e.groundRange > unitInfo.groundRange)
                            || (unitInfo.flying && e.airRange > unitInfo.airRange)) {
                        speedAdvantage = false;
                        break;
                    }
                }

                if (!hasActiveThreat || !mySim.lose) {
                    status = Status.COMBAT;
                } else if (speedAdvantage) {
                    status = Status.KITE;
                } else {
                    status = Status.RETREAT;
                    boolean hasStaticDefense = mySim.enemies.stream()
                            .anyMatch(e -> e.unitType.isBuilding() && e.completed && Util.getWeapon(e, unitInfo).maxRange() > 0);
                    if (hasStaticDefense) {
                        for (ecgberht.BaseManager.Garrison g : getGs().baseManager.getScoutingBasesSorted()) {
                            if (myUnit.getDistance(g.tile.toPosition()) < 500) {
                                g.lastFrameVisible = getGs().frameCount;
                                break;
                            }
                        }
                    }
                }
            } else {
                status = Status.SCOUT;
            }

            if (status == Status.RETREAT) {
                Position CC = getGs().getNearestCC(myUnit.getPosition(), true);
                Position dest = CC != null ? CC : getGs().getPlayer().getStartLocation().toPosition();
                Position nav = unitInfo.flying ? dest : UtilMicro.resolveGroundWaypoint(myUnit.getPosition(), dest);
                UtilMicro.move((MobileUnit) myUnit, nav != null ? nav : dest);
                return false;
            } else if (status == Status.COMBAT) {
                UnitInfo target = Util.getRangedTarget(unitInfo, mySim.enemies);
                if (target != null)
                    UtilMicro.attack(unitInfo, target);
                else {
                    UnitInfo closest = Util.getClosestUnit(unitInfo, mySim.enemies, false);
                    Position kite = closest != null ? UtilMicro.kiteAwayAlt(myUnit.getPosition(), closest.lastPosition) : null;
                    if (kite != null)
                        UtilMicro.move((MobileUnit) myUnit, kite);
                }
                return false;
            } else if (status == Status.KITE) {
                UnitInfo closest = Util.getClosestUnit(unitInfo, mySim.enemies, false);
                Position kite = closest != null ? UtilMicro.kiteAwayAlt(myUnit.getPosition(), closest.lastPosition) : null;
                if (kite == null) {
                    kite = UtilMicro.kiteAway(myUnit, mySim.enemies);
                }
                if (kite != null) {
                    UtilMicro.move((MobileUnit) myUnit, kite);
                } else {
                    Position CC = getGs().getNearestCC(myUnit.getPosition(), true);
                    if (CC != null)
                        UtilMicro.move((MobileUnit) myUnit, CC);
                    else
                        UtilMicro.move((MobileUnit) myUnit,
                                getGs().getPlayer().getStartLocation().toPosition());
                }
                return false;
            } else if (status == Status.SCOUT) {
                int nowFrame = getGs().frameCount;
                if (cachedScoutBases == null || nowFrame - cachedScoutBasesFrame >= 24 || nowFrame < cachedScoutBasesFrame) {
                    cachedScoutBases = getGs().baseManager.getScoutingBasesSorted()
                            .stream()
                            .filter(g -> myUnit.getType().isFlyer()
                                    || (!g.island && Util.getGroundDistance(myUnit.getPosition(), g.tile.toPosition()) != Integer.MAX_VALUE))
                            .collect(Collectors.toList());
                    cachedScoutBasesFrame = nowFrame;
                }
                List<ecgberht.BaseManager.Garrison> bases = cachedScoutBases;
                if (bases.isEmpty()) {
                    Position dest = getGs().mapCenter;
                    if (dest != null && myUnit.getDistance(dest) > 220) {
                        Position nav = unitInfo.flying ? dest : UtilMicro.resolveGroundWaypoint(myUnit.getPosition(), dest);
                        UtilMicro.move((MobileUnit) myUnit, nav != null ? nav : dest);
                    }
                    return false;
                }

                ecgberht.BaseManager.Garrison targetGarrison = bases.get(0);
                if (getGs().getGame().getBWMap().isVisible(targetGarrison.tile) || myUnit.getDistance(targetGarrison.tile.toPosition()) < 300) {
                    targetGarrison.lastFrameVisible = getGs().frameCount;
                    if (bases.size() > 1) {
                        targetGarrison = bases.get(1);
                    } else {
                        Position dest = getGs().mapCenter;
                        if (dest != null && myUnit.getDistance(dest) > 220) {
                            Position nav = unitInfo.flying ? dest : UtilMicro.resolveGroundWaypoint(myUnit.getPosition(), dest);
                            UtilMicro.move((MobileUnit) myUnit, nav != null ? nav : dest);
                        }
                        return false;
                    }
                }
                Position dest = targetGarrison.tile.toPosition();
                Position nav = unitInfo.flying ? dest : UtilMicro.resolveGroundWaypoint(myUnit.getPosition(), dest);
                UtilMicro.move((MobileUnit) myUnit, nav != null ? nav : dest);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }
}
