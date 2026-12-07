package ecgberht.BehaviourTrees.Repair;
import ecgberht.brain.*;


import bwem.Area;
import bwem.Base;
import ecgberht.Agents.Agent;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Squad;
import ecgberht.UnitInfo;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Order;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;

public class CheckBuildingFlames extends BrainAction {

    private static final int BASE_REPAIR_RADIUS_PX = 450;
    private static final int MOBILE_REPAIR_RELEASE_RADIUS_PX = 580;
    public static final int REPAIR_REISSUE_COOLDOWN_FRAMES = 18;

    public static boolean shouldIssueRepairCommand(
            boolean isRepairing,
            boolean alreadyTargetingSameUnit,
            boolean isFollowingOrRepairOrder,
            int framesSinceLastCommand) {
        if (isRepairing || alreadyTargetingSameUnit || isFollowingOrRepairOrder) return false;
        return framesSinceLastCommand >= REPAIR_REISSUE_COOLDOWN_FRAMES;
    }

    public CheckBuildingFlames(String name, GameState gh) {
        super(name, gh);
    }

    private boolean isNearOwnBase(Mechanical target, int maxRadiusPx) {
        if (target == null || !target.exists()) return false;
        Position pos = target.getPosition();
        Area unitArea = gameState.bwem.getMap().getArea(target.getTilePosition());
        for (Entry<Base, CommandCenter> entry : gameState.CCs.entrySet()) {
            Base b = entry.getKey();
            CommandCenter cc = entry.getValue();
            if (unitArea != null && b.getArea() != null && b.getArea().equals(unitArea)) {
                return true;
            }
            if (cc != null && cc.exists() && cc.getPosition().getDistance(pos) <= maxRadiusPx) {
                return true;
            }
        }
        return false;
    }

    private boolean isAlreadyBeingRepaired(Mechanical target) {
        for (Mechanical r : gameState.eco.repairerTask.values()) {
            if (target.equals(r)) return true;
        }
        return false;
    }

    @Override
    public BrainStatus execute() {
        try {
            List<SCV> toRemove = new ArrayList<>();
            for (Entry<SCV, Mechanical> u : gameState.eco.repairerTask.entrySet()) {
                SCV repairer = u.getKey();
                Mechanical target = u.getValue();
                if (repairer == null || !repairer.exists()) {
                    toRemove.add(repairer);
                    continue;
                }
                if (target == null || !target.exists()) {
                    repairer.stop(false);
                    gameState.workerIdle.add(repairer);
                    toRemove.add(repairer);
                    continue;
                }
                boolean mobileLeftBase = (target instanceof MobileUnit
                        || (target instanceof Building && ((Building) target).isFlying()))
                        && !isNearOwnBase(target, MOBILE_REPAIR_RELEASE_RADIUS_PX);
                boolean outOfMinerals = gameState.getPlayer().minerals() < 2 && !(target instanceof Bunker);
                if (mobileLeftBase || outOfMinerals) {
                    repairer.stop(false);
                    gameState.workerIdle.add(repairer);
                    toRemove.add(repairer);
                    continue;
                }
                if (target.maxHitPoints() != target.getHitPoints()) {
                    if (repairer.getDistance(target) > 128
                            && ecgberht.Util.UtilMicro.shouldMineralWalkNow(repairer, target.getPosition())) {
                        ecgberht.Util.UtilMicro.moveSCV(repairer, target.getPosition());
                    } else if (shouldIssueRepairCommand(
                            repairer.isRepairing(),
                            target.equals(repairer.getOrderTarget()),
                            repairer.getOrder() == Order.Follow || repairer.getOrder() == Order.Repair,
                            gameState.frameCount - repairer.getLastCommandFrame())) {
                        repairer.repair(target);
                    }
                } else if (Util.countBuildingAll(UnitType.Terran_Command_Center) < 2 && target instanceof Bunker &&
                        IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.ZealotRush && gameState.frameCount >= 24 * 60 * 2.2) {
                    if (repairer.getDistance(target) > 3 * 32)
                        ecgberht.Util.UtilMicro.moveSCV(repairer, target.getPosition());
                } else if (Util.countBuildingAll(UnitType.Terran_Command_Center) == 2 && gameState.CCs.size() < 2 && target instanceof Bunker) {
                    if (repairer.getDistance(target) > 3 * 32)
                        ecgberht.Util.UtilMicro.moveSCV(repairer, target.getPosition());
                } else {
                    repairer.stop(false);
                    gameState.workerIdle.add(repairer);
                    toRemove.add(repairer);
                }
            }
            for (SCV s : toRemove) gameState.eco.repairerTask.remove(s);
            boolean isBeingRepaired;
            boolean cheesed = IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.ZealotRush && gameState.frameCount >= 24 * 60 * 2.2;
            boolean fastExpanding = gameState.getStrat().name.contains("GreedyFE") && Util.countBuildingAll(UnitType.Terran_Command_Center) == 2 && gameState.CCs.size() < 2 && gameState.firstExpand;
            for (Bunker w : gameState.tech.DBs.keySet()) {
                int count = 0;
                if (UnitType.Terran_Bunker.maxHitPoints() != w.getHitPoints() ||
                        (cheesed && Util.countBuildingAll(UnitType.Terran_Command_Center) < 2) || fastExpanding) {
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (w.equals(r)) count++;
                    }
                    if (count < 2 && (gameState.mil.defense || cheesed || fastExpanding)) {
                        gameState.chosenUnitRepair = w;
                        return BrainStatus.SUCCESS;
                    }
                    if (count == 0) {
                        gameState.chosenUnitRepair = w;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            // Do not assign new non-Bunker repair tasks when minerals are too low (prevents release/reassign thrashing)
            if (gameState.getPlayer().minerals() < 5) {
                return BrainStatus.FAILURE;
            }
            for (MissileTurret b : gameState.tech.Ts) {
                if (UnitType.Terran_Missile_Turret.maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            if (gameState.getPlayer().minerals() >= 5) {
                for (Agent agent : gameState.mil.agents.values()) {
                    if (agent == null || agent.myUnit == null || !agent.myUnit.exists()) continue;
                    if (!(agent.myUnit instanceof Mechanical)) continue;
                    if (agent.myUnit instanceof MobileUnit && ((MobileUnit) agent.myUnit).getTransport() != null) continue;
                    Mechanical mech = (Mechanical) agent.myUnit;
                    if (mech.getHitPoints() >= mech.maxHitPoints()) continue;
                    if (!isNearOwnBase(mech, BASE_REPAIR_RADIUS_PX)) continue;
                    if (!isAlreadyBeingRepaired(mech)) {
                        gameState.chosenUnitRepair = mech;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (Squad s : gameState.sqManager.squads.values()) {
                if (s.status != Squad.Status.IDLE) continue;
                for (UnitInfo u : s.members) {
                    if (u.unit instanceof Mechanical && u.health != u.unitType.maxHitPoints()) {
                        Area unitArea = gameState.bwem.getMap().getArea(u.tileposition);
                        for (Base b : gameState.CCs.keySet()) {
                            if (b != null && unitArea != null && b.getArea() != null && b.getArea().equals(unitArea)) {
                                isBeingRepaired = false;
                                for (Mechanical r : gameState.eco.repairerTask.values()) {
                                    if (u.unit.equals(r)) {
                                        isBeingRepaired = true;
                                        break;
                                    }
                                }
                                if (!isBeingRepaired) {
                                    gameState.chosenUnitRepair = (Mechanical) u.unit;
                                    return BrainStatus.SUCCESS;
                                }
                            }
                        }
                    }
                }
            }
            if (!gameState.getStrat().proxy) {
                for (Barracks b : gameState.tech.MBs) {
                    if (b.isFlying() || gameState.mil.agents.containsKey(b)) continue;
                    if (UnitType.Terran_Barracks.maxHitPoints() != b.getHitPoints()) {
                        isBeingRepaired = false;
                        for (Mechanical r : gameState.eco.repairerTask.values()) {
                            if (b.equals(r)) {
                                isBeingRepaired = true;
                                break;
                            }
                        }
                        if (!isBeingRepaired) {
                            gameState.chosenUnitRepair = b;
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
            }
            for (Factory b : gameState.tech.Fs) {
                if (b.equals(gameState.proxyBuilding)) continue;
                if (UnitType.Terran_Factory.maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (ResearchingFacility b : gameState.tech.UBs) {
                if (b.getType().maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = (Mechanical) b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (SupplyDepot b : gameState.SBs) {
                if (UnitType.Terran_Supply_Depot.maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (CommandCenter b : gameState.CCs.values()) {
                if (UnitType.Terran_Command_Center.maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (ComsatStation b : gameState.tech.CSs) {
                if (UnitType.Terran_Comsat_Station.maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            for (Starport b : gameState.tech.Ps) {
                if (UnitType.Terran_Starport.maxHitPoints() != b.getHitPoints()) {
                    isBeingRepaired = false;
                    for (Mechanical r : gameState.eco.repairerTask.values()) {
                        if (b.equals(r)) {
                            isBeingRepaired = true;
                            break;
                        }
                    }
                    if (!isBeingRepaired) {
                        gameState.chosenUnitRepair = b;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






