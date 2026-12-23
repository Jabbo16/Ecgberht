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

    /** Longer than the 22 frames between two hits of a worker, so the defender does not stop during the fight. */
    public static final int WORKER_ATTACK_MEMORY_FRAMES = 48;
    private static final int INVADER_MEMORY_FRAMES = 48;

    public CheckPerimeter(String name, GameState gh) {
        super(name, gh);
    }

    /** Invaders at the edge of our sight do not switch the defense off and on. */
    public static boolean isInvading(boolean visible, boolean isWorker, boolean lastPositionValid, int framesUnseen) {
        return visible || (!isWorker && lastPositionValid && framesUnseen < INVADER_MEMORY_FRAMES);
    }

    /** SCVs cannot catch a scout as fast as they are, and the defense mode calls the squads home. */
    public static boolean shouldIgnoreScout(int enemiesInBase, boolean isWorker, boolean fightsInOurBase) {
        return enemiesInBase == 1 && isWorker && !fightsInOurBase;
    }

    /** Workers stand still between two hits, so a moving one has left the fight. */
    public static boolean isFighting(boolean moving, int lastAttackFrame, int frame) {
        return !moving && frame - lastAttackFrame < WORKER_ATTACK_MEMORY_FRAMES;
    }

    @Override
    public BrainStatus execute() {

        try {
            gameState.enemyInBase.clear();
            gameState.scoutInBase = null;
            gameState.mil.defense = false;

            boolean canDetect = !gameState.tech.Ts.isEmpty()
                    || gameState.tech.CSs.stream().anyMatch(cs -> cs.getEnergy() >= 50)
                    || gameState.mil.agents.values().stream().anyMatch(a -> a instanceof ecgberht.Agents.VesselAgent);

            for (UnitInfo ui : gameState.unitStorage.getEnemyUnits().values()) {
                if (ui == null || ui.unitType == null || ui.unitType == UnitType.None || ui.unitType == UnitType.Unknown) {
                    continue;
                }
                UnitType uType = ui.unitType;
                boolean isThreatBuilding = uType.isBuilding() && !ui.flying
                        && (uType.canAttack() || uType == UnitType.Protoss_Pylon || uType.canProduce() || uType.isRefinery());
                boolean isThreatMobile = !uType.isBuilding()
                        && isInvading(ui.visible, uType.isWorker(), ui.lastPositionValid, gameState.frameCount - ui.lastVisibleFrame)
                        && (uType.canAttack() || uType.isSpellcaster() || uType.spaceProvided() > 0)
                        && uType != UnitType.Zerg_Scourge && uType != UnitType.Terran_Valkyrie
                        && uType != UnitType.Protoss_Corsair && uType != UnitType.Zerg_Overlord;
                if (!isThreatBuilding && !isThreatMobile) continue;
                if (isThreatBuilding && !ui.lastPositionValid) continue;
                if (isThreatMobile && (ui.cloaked || ui.burrowed) && !ui.detected && !canDetect) continue;

                Position uPos = ui.visible && ui.position != null ? ui.position : ui.lastPosition;
                if (uPos == null || !gameState.getGame().getBWMap().isValidPosition(uPos)) continue;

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
                        gameState.enemyInBase.add(ui);
                        break;
                    }
                }
                for (Map.Entry<SCV, Building> c : gameState.eco.workerTask.entrySet()) {
                    int dist = c.getValue() instanceof CommandCenter ? 500 : 200;
                    if (Util.broodWarDistance(uPos, c.getValue().getPosition()) <= dist) {
                        gameState.enemyInBase.add(ui);
                        break;
                    }
                }
                for (Unit c : gameState.CCs.values()) {
                    if (Util.broodWarDistance(uPos, c.getPosition()) <= 500) {
                        gameState.enemyInBase.add(ui);
                        break;
                    }
                }
                for (Unit c : gameState.tech.DBs.keySet()) {
                    if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                        gameState.enemyInBase.add(ui);
                        break;
                    }
                }
                for (Unit c : gameState.SBs) {
                    if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                        gameState.enemyInBase.add(ui);
                        break;
                    }
                }
                for (ResearchingFacility c : gameState.tech.UBs) {
                    if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                        gameState.enemyInBase.add(ui);
                        break;
                    }
                }
                if (!gameState.getStrat().name.equals("ProxyBBS")
                        && !gameState.getStrat().name.equals("ProxyEightRax")) {
                    for (Unit c : gameState.tech.MBs) {
                        if (Util.broodWarDistance(uPos, c.getPosition()) <= 200) {
                            gameState.enemyInBase.add(ui);
                            break;
                        }
                    }
                }
            }
            if (!gameState.enemyInBase.isEmpty()) {
                UnitInfo invader = gameState.enemyInBase.iterator().next();
                if (gameState.enemyInBase.size() == 1 && invader.unitType.isWorker()) gameState.scoutInBase = invader;
                // Miners do not cross the map to help the builder of a proxy
                boolean fightsInOurBase = invader.unit instanceof MobileUnit && Util.isInOurBases(invader)
                        && isFighting(((MobileUnit) invader.unit).isMoving(), invader.lastAttackFrame, gameState.frameCount);
                if (shouldIgnoreScout(gameState.enemyInBase.size(), invader.unitType.isWorker(), fightsInOurBase)) {
                    gameState.enemyInBase.clear();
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
                toDelete.add(u);
            }
            for (Worker u : toDelete) {
                gameState.eco.workerDefenders.remove(u);
                if (u.exists()) {
                    u.stop(false);
                    gameState.workerIdle.add(u);
                }
            }
            for (Squad u : gameState.sqManager.squads.values()) {
                if (u.status == Status.DEFENSE) {
                    if (gameState.frameCount - u.getLastStatusChangeFrame() < ecgberht.Util.SquadMovement.DEFENSE_MIN_HOLD_FRAMES) {
                        continue;
                    }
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
                                u.setStatus(Status.IDLE, gameState.frameCount);
                                u.attack = null;
                                continue;
                            }
                        }
                        u.setStatus(Status.IDLE, gameState.frameCount);
                        u.attack = null;
                        continue;
                    }
                    u.setStatus(Status.IDLE, gameState.frameCount);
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
