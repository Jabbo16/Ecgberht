package ecgberht.BehaviourTrees.mil.defense;

import bwem.Area;
import bwem.Base;
import ecgberht.GameState;
import ecgberht.Squad;
import ecgberht.Squad.Status;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.*;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

import java.util.*;
import java.util.stream.Collectors;

public class CheckPerimeter extends BrainAction {

    public CheckPerimeter(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {

        try {
            gameState.enemyInBase.clear();
            gameState.mil.defense = false;

            boolean canDetect = !gameState.tech.Ts.isEmpty()
                    || gameState.tech.CSs.stream().anyMatch(cs -> cs.getEnergy() >= 50)
                    || gameState.mil.agents.values().stream().anyMatch(a -> a instanceof ecgberht.Agents.VesselAgent);

            Map<Unit, Position> invaderPositions = new LinkedHashMap<>();
            Map<Unit, UnitType> invaderTypes = new HashMap<>();

            for (Unit u : gameState.enemyCombatUnitMemory) {
                if (u == null || !u.exists() || !u.isVisible()) continue;
                UnitType uType = u.getType();
                if (uType == null || uType == UnitType.Unknown || uType == UnitType.None) continue;
                if (u instanceof PlayerUnit) {
                    PlayerUnit pu = (PlayerUnit) u;
                    boolean cloakedOrBurrowed = pu.isCloaked() || (u instanceof Burrowable && ((Burrowable) u).isBurrowed());
                    if (cloakedOrBurrowed && !pu.isDetected() && !canDetect) {
                        continue;
                    }
                }
                Position pos = u.getPosition();
                if (pos == null || !gameState.getGame().getBWMap().isValidPosition(pos)) continue;
                invaderPositions.put(u, pos);
                invaderTypes.put(u, uType);
            }

            for (UnitInfo ui : gameState.unitStorage.getEnemyUnits().values()) {
                if (ui == null || ui.unit == null || !ui.unitType.isBuilding() || ui.flying) continue;
                if (ui.unitType.canAttack() || ui.unitType == UnitType.Protoss_Pylon || ui.unitType.canProduce()
                        || ui.unitType.isRefinery()) {
                    Position pos = ui.visible && ui.unit.exists() ? ui.unit.getPosition() : ui.lastPosition;
                    if (pos == null || !gameState.getGame().getBWMap().isValidPosition(pos)) continue;
                    invaderPositions.put(ui.unit, pos);
                    invaderTypes.put(ui.unit, ui.unitType);
                }
            }

            for (Map.Entry<Unit, Position> entry : invaderPositions.entrySet()) {
                Unit u = entry.getKey();
                Position uPos = entry.getValue();
                UnitType uType = invaderTypes.get(u);
                if (uType.isBuilding() || ((uType.canAttack() || uType.isSpellcaster() || u instanceof Loadable)
                        && uType != UnitType.Zerg_Scourge && uType != UnitType.Terran_Valkyrie
                        && uType != UnitType.Protoss_Corsair && !(u instanceof Overlord))) {
                    Area enemyArea = gameState.bwem.getMap().getArea(uPos.toTilePosition());
                    if (enemyArea != null) {
                        Area myMainArea = (gameState.mainCC != null && gameState.mainCC.first != null) ? gameState.mainCC.first.getArea() : null;
                        Area myNatArea = gameState.naturalArea;
                        for (Base b : gameState.CCs.keySet()) {
                            if (b == null || b.getArea() == null || !b.getArea().equals(enemyArea))
                                continue;
                            if ((myMainArea != null && !b.getArea().equals(myMainArea)
                                    && (myNatArea != null && !b.getArea().equals(myNatArea))))
                                continue;
                            gameState.enemyInBase.add(u);
                            break;
                        }
                    }
                    for (Map.Entry<SCV, Building> c : gameState.eco.workerTask.entrySet()) {
                        int dist = c.getValue() instanceof CommandCenter ? 500 : 200;
                        if (Util.broodWarDistance(uPos, c.getValue().getPosition()) <= dist) {
                            gameState.enemyInBase.add(u);
                            break;
                        }
                    }
                    for (Unit c : gameState.CCs.values()) {
                        if (Util.broodWarDistance(uPos, c.getPosition()) <= 500) {
                            gameState.enemyInBase.add(u);
                            break;
                        }
                    }
                    for (Unit c : gameState.tech.DBs.keySet()) {
                        if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                            gameState.enemyInBase.add(u);
                            break;
                        }
                    }
                    for (Unit c : gameState.SBs) {
                        if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                            gameState.enemyInBase.add(u);
                            break;
                        }
                    }
                    for (ResearchingFacility c : gameState.tech.UBs) {
                        if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                            gameState.enemyInBase.add(u);
                            break;
                        }
                    }
                    if (!gameState.getStrat().name.equals("ProxyBBS")
                            && !gameState.getStrat().name.equals("ProxyEightRax")) {
                        for (Unit c : gameState.tech.MBs) {
                            if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                                gameState.enemyInBase.add(u);
                                break;
                            }
                        }
                    }
                }
            }
            if (!gameState.enemyInBase.isEmpty()) {
                gameState.mil.defense = true;
                return BrainStatus.SUCCESS;
            }
            int cFrame = gameState.frameCount;
            List<Worker> toDelete = new ArrayList<>();
            for (Worker u : gameState.eco.workerDefenders.keySet()) {
                if (u.getLastCommandFrame() == cFrame)
                    continue;
                Position closestDefense;
                if (gameState.learningManager.isNaughty()) {
                    if (!gameState.tech.DBs.isEmpty()) {
                        closestDefense = gameState.tech.DBs.keySet().iterator().next().getPosition();
                        ecgberht.Util.UtilMicro.moveSCV(u, closestDefense);
                        toDelete.add(u);
                        continue;
                    }
                }
                closestDefense = gameState.getNearestCC(u.getPosition(), false);
                if (closestDefense != null) {
                    ecgberht.Util.UtilMicro.moveSCV(u, closestDefense);
                    toDelete.add(u);
                }
            }
            for (Worker u : toDelete) {
                u.stop(false);
                gameState.eco.workerDefenders.remove(u);
                gameState.workerIdle.add(u);
            }
            for (Squad u : gameState.sqManager.squads.values()) {
                if (u.status == Status.DEFENSE) {
                    if (u.getSquadCenter() == null)
                        continue;
                    Position closestCC = gameState.getNearestCC(u.getSquadCenter(), false);
                    if (closestCC != null) {
                        Area squad = gameState.bwem.getMap().getArea(u.getSquadCenter().toTilePosition());
                        Area regCC = gameState.bwem.getMap().getArea(closestCC.toTilePosition());
                        if (squad != null && regCC != null) {
                            if (!squad.equals(regCC)) {
                                if (!gameState.tech.DBs.isEmpty() && gameState.CCs.size() == 1) {
                                    u.giveMoveOrder(gameState.tech.DBs.keySet().iterator().next().getPosition());
                                } else {
                                    bwem.ChokePoint cp = Util.getClosestChokepoint(u.getSquadCenter());
                                    if (cp != null) u.giveMoveOrder(cp.getCenter().toPosition());
                                    else u.giveMoveOrder(closestCC);
                                }
                                u.status = Status.IDLE;
                                u.attack = null;
                                continue;
                            }
                        }
                        u.status = Status.IDLE;
                        u.attack = null;
                        continue;
                    }
                    u.status = Status.IDLE;
                    u.attack = null;
                }
            }
            gameState.mil.defense = false;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
