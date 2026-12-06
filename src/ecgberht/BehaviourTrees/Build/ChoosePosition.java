package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import bwem.Base;
import ecgberht.Agents.Agent;
import ecgberht.Agents.DropShipAgent;
import ecgberht.BaseManager;
import ecgberht.GameState;
import ecgberht.UnitInfo;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.Player;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.stream.Collectors;

public class ChoosePosition extends BrainAction {

    public ChoosePosition(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenToBuild == UnitType.None) return BrainStatus.FAILURE;
            Player self = gameState.getPlayer();
            TilePosition origin;
            if (gameState.chosenToBuild.isRefinery()) {
                if (!gameState.vespeneGeysers.isEmpty()) {
                    for (Entry<VespeneGeyser, Boolean> g : gameState.vespeneGeysers.entrySet()) {
                        if (!g.getValue()
                                && !ecgberht.BuildingMap.isPlacementBlacklisted(
                                        g.getKey().getTilePosition(), gameState.chosenToBuild, gameState.frameCount)) {
                            gameState.chosenPosition = g.getKey().getTilePosition();
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
            } else if (gameState.chosenToBuild == UnitType.Terran_Command_Center) {
                if (!gameState.islandBases.isEmpty() && gameState.islandCCs.size() < gameState.islandBases.size()) {
                    if (gameState.islandExpand) {
                        gameState.chosenToBuild = UnitType.None;
                        return BrainStatus.FAILURE;
                    }
                    Base unbuiltIsland = null;
                    for (Base b : gameState.islandBases) {
                        if (!gameState.hasPendingIslandCC(b)) {
                            unbuiltIsland = b;
                            break;
                        }
                    }
                    if (unbuiltIsland != null) {
                        if (gameState.findAvailableWorkerOnIsland(unbuiltIsland) != null) {
                            gameState.islandExpand = true;
                            gameState.chosenToBuild = UnitType.None;
                            return BrainStatus.FAILURE;
                        }
                        for (Agent u : gameState.mil.agents.values()) {
                            if (u instanceof DropShipAgent && u.statusToString().equals("IDLE")
                                    && ((DropShipAgent) u).unit.getLoadedUnits().isEmpty()) {
                                gameState.islandExpand = true;
                                gameState.chosenToBuild = UnitType.None;
                                return BrainStatus.FAILURE;
                            }
                        }
                    }
                }
                TilePosition main;
                if (gameState.mainCC != null) main = gameState.mainCC.second.getTilePosition();
                else main = gameState.getPlayer().getStartLocation();
                List<Base> valid = new ArrayList<>();
                if (gameState.getStrat().name.equals("PlasmaWraithHell")) {
                    for (Base b : gameState.specialBLs) {
                        if (!gameState.CCs.containsKey(b)) {
                            gameState.chosenPosition = b.getLocation();
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
                for (Base b : gameState.BLs) {
                    if (!gameState.CCs.containsKey(b)
                            && !ecgberht.BuildingMap.isPlacementBlacklisted(
                                    b.getLocation(), UnitType.Terran_Command_Center, gameState.frameCount)
                            && Util.isConnected(b.getLocation(), main)) {
                        valid.add(b);
                    }
                }
                List<Base> remove = new ArrayList<>();
                for (Base b : valid) {
                    if (gameState.getGame().getBWMap().isVisible(b.getLocation())
                            && !gameState.getGame().getBWMap().isBuildable(b.getLocation(), true)) {
                        remove.add(b);
                        continue;
                    }
                    if (b.getArea() != gameState.naturalArea) {
                        for (Unit u : gameState.enemyCombatUnitMemory) {
                            if (gameState.bwem.getMap().getArea(u.getTilePosition()) == null ||
                                    !(u instanceof Attacker) || u instanceof Worker) {
                                continue;
                            }
                            if (gameState.bwem.getMap().getArea(u.getTilePosition()).equals(b.getArea())) {
                                remove.add(b);
                                break;
                            }
                        }
                        for (UnitInfo u : gameState.unitStorage.getEnemyUnits().values().stream().filter(u -> u.unitType.isBuilding()).collect(Collectors.toSet())) {
                            if (gameState.bwem.getMap().getArea(u.tileposition) == null) continue;
                            if (gameState.bwem.getMap().getArea(u.tileposition).equals(b.getArea())) {
                                remove.add(b);
                                break;
                            }
                        }
                    }
                }
                valid.removeAll(remove);
                if (valid.isEmpty()) {
                    gameState.chosenToBuild = UnitType.None;
                    return BrainStatus.FAILURE;
                }
                gameState.chosenPosition = valid.get(0).getLocation();
                return BrainStatus.SUCCESS;
            } else {
                if (!gameState.eco.workerBuild.isEmpty()) {
                    for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                        gameState.testMap.updateMap(w.second, w.first, false);
                    }
                }

                // 1. BWEB Wall pieces (Barracks / Supply Depot) for non-proxy walling strategies
                ecgberht.bweb.Wall activeWall = null;
                if (!gameState.getStrat().proxy && (gameState.getStrat().wallNatural || gameState.getStrat().wallMain)) {
                    if (gameState.getStrat().wallNatural) {
                        activeWall = ecgberht.bweb.Wall.Walls.getNaturalWall();
                    }
                    if (activeWall == null && gameState.getStrat().wallMain) {
                        activeWall = ecgberht.bweb.Wall.Walls.getMainWall();
                    }
                }

                if (activeWall != null && (gameState.chosenToBuild == UnitType.Terran_Barracks
                        || gameState.chosenToBuild == UnitType.Terran_Supply_Depot)) {
                    java.util.Map<TilePosition, UnitType> displays = (gameState.chosenToBuild.tileWidth() >= 4)
                            ? activeWall.getLargeDisplays()
                            : activeWall.getMediumDisplays();
                    for (java.util.Map.Entry<TilePosition, UnitType> entry : displays.entrySet()) {
                        if (entry.getValue() == gameState.chosenToBuild
                                && gameState.testMap.tileBuildableExact(entry.getKey(), gameState.chosenToBuild)) {
                            gameState.testMap = gameState.map.clone();
                            gameState.chosenPosition = entry.getKey();
                            return BrainStatus.SUCCESS;
                        }
                    }
                }

                // 2. BWEB Wall Bunker behind wall only when the wall matches the area we want to defend
                boolean defendPosIsMainChoke = gameState.mainChoke != null && gameState.mil.defendPosition != null
                        && gameState.mil.defendPosition.getDistance(gameState.mainChoke.getCenter().toPosition()) <= 96;
                boolean defendPosIsNaturalChoke = gameState.naturalChoke != null && gameState.mil.defendPosition != null
                        && gameState.mil.defendPosition.getDistance(gameState.naturalChoke.getCenter().toPosition()) <= 96;
                boolean isGreedyOr14CC = gameState.getStrat().name.equals("MechGreedyFE")
                        || gameState.getStrat().name.equals("BioGreedyFE")
                        || gameState.getStrat().name.equals("14CC")
                        || gameState.getStrat().name.equals("BioMechGreedyFE");
                boolean wantNaturalBunker = ecgberht.Util.RangedMicro.shouldPlaceBunkerAtNatural(
                        gameState.naturalChoke != null,
                        defendPosIsMainChoke,
                        defendPosIsNaturalChoke,
                        ecgberht.IntelligenceAgency.enemyIsRushing(),
                        gameState.CCs.size(),
                        gameState.isGoingToExpand(),
                        gameState.getStrat().wallNatural,
                        isGreedyOr14CC);
                if (gameState.chosenToBuild == UnitType.Terran_Bunker
                        && !(gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg)) {
                    ecgberht.bweb.Wall bunkerWall = wantNaturalBunker
                            ? ecgberht.bweb.Wall.Walls.getNaturalWall()
                            : (activeWall != null && activeWall == ecgberht.bweb.Wall.Walls.getMainWall() ? activeWall : null);
                    if (bunkerWall != null) {
                        for (TilePosition def : bunkerWall.getDefenses()) {
                            if (gameState.testMap.tileBuildableExact(def, UnitType.Terran_Bunker)) {
                                gameState.testMap = gameState.map.clone();
                                gameState.chosenPosition = def;
                                return BrainStatus.SUCCESS;
                            }
                        }
                    }
                }

                if (!gameState.chosenToBuild.equals(UnitType.Terran_Bunker) && !gameState.chosenToBuild.equals(UnitType.Terran_Missile_Turret)) {
                    if (gameState.getStrat().proxy && gameState.chosenToBuild == UnitType.Terran_Barracks) {
                        origin = gameState.mapCenter.toTilePosition();
                    } else if (gameState.mainCC != null && gameState.mainCC.first != null) {
                        origin = gameState.mainCC.first.getLocation();
                    } else origin = self.getStartLocation();
                } else if (gameState.chosenToBuild.equals(UnitType.Terran_Missile_Turret)) {
                    TilePosition chokeOrigin;
                    if (gameState.mil.defendPosition != null) chokeOrigin = gameState.mil.defendPosition.toTilePosition();
                    else if (gameState.tech.DBs.isEmpty()) {
                        bwem.ChokePoint closest = Util.getClosestChokepoint(self.getStartLocation().toPosition());
                        chokeOrigin = closest != null ? closest.getCenter().toTilePosition() : self.getStartLocation();
                    } else {
                        chokeOrigin = gameState.tech.DBs.keySet().stream().findFirst().map(UnitImpl::getTilePosition).orElse(self.getStartLocation());
                    }

                    origin = chokeOrigin; // fallback/default
                    int turretsPerBaseTarget = ecgberht.IntelligenceAgency.enemyHasAirOrCloakedThreats() ? 3 : 2;
                    if (getTurretsNear(chokeOrigin) >= 1) {
                        for (BaseManager.Garrison b : gameState.baseManager.getMyBases()) {
                            TilePosition basePos = b.tile;
                            if (getTurretsNear(basePos) < turretsPerBaseTarget) {
                                ecgberht.bweb.Station st = ecgberht.bweb.Station.Stations.getStation(b.base);
                                if (st != null && st.getDefenses() != null) {
                                    for (TilePosition def : st.getDefenses()) {
                                        if (gameState.testMap.tileBuildableExact(def, UnitType.Terran_Missile_Turret)) {
                                            gameState.testMap = gameState.map.clone();
                                            gameState.chosenPosition = def;
                                            return BrainStatus.SUCCESS;
                                        }
                                    }
                                }
                                origin = basePos;
                                break;
                            }
                        }
                    }
                } else if (gameState.learningManager.isNaughty() && gameState.enemyRace == Race.Zerg) {
                    origin = gameState.getBunkerPositionAntiPool();
                    if (origin != null) {
                        gameState.testMap = gameState.map.clone();
                        gameState.chosenPosition = origin;
                        return BrainStatus.SUCCESS;
                    } else {
                        origin = gameState.testMap.findBunkerPositionAntiPool();
                        if (origin != null) {
                            gameState.testMap = gameState.map.clone();
                            gameState.chosenPosition = origin;
                            return BrainStatus.SUCCESS;
                        } else if (gameState.mainCC != null) origin = gameState.mainCC.second.getTilePosition();
                        else origin = gameState.getPlayer().getStartLocation();
                    }
                } else if (wantNaturalBunker) {
                    origin = gameState.testMap.findBunkerPosition(gameState.naturalChoke);
                    if (origin != null) {
                        gameState.testMap = gameState.map.clone();
                        gameState.chosenPosition = origin;
                        return BrainStatus.SUCCESS;
                    } else {
                        origin = gameState.BLs.size() > 1
                                ? gameState.BLs.get(1).getLocation()
                                : gameState.naturalChoke.getCenter().toTilePosition();
                    }
                } else if (gameState.tech.Ts.isEmpty()) {
                    if (gameState.mainChoke != null) {
                        origin = gameState.testMap.findBunkerPosition(gameState.mainChoke);
                        if (origin != null) {
                            gameState.testMap = gameState.map.clone();
                            gameState.chosenPosition = origin;
                            return BrainStatus.SUCCESS;
                        } else origin = gameState.mainChoke.getCenter().toTilePosition();
                    } else {
                        origin = self.getStartLocation();
                    }
                } else {
                    origin = gameState.tech.Ts.stream().findFirst().map(UnitImpl::getTilePosition).orElse(self.getStartLocation());
                }

                // 3. BWEB Main Base Production & Supply Blocks (always falls back to legacy findPositionNew below)
                boolean isProxyRax = gameState.getStrat().proxy && gameState.chosenToBuild == UnitType.Terran_Barracks;
                if (!isProxyRax && gameState.chosenToBuild != UnitType.Terran_Missile_Turret
                        && gameState.chosenToBuild != UnitType.Terran_Bunker) {
                    for (ecgberht.bweb.Block b : ecgberht.bweb.Block.Blocks.getBlocks()) {
                        for (TilePosition placement : b.getPlacements(gameState.chosenToBuild)) {
                            if (gameState.testMap.tileBuildableExact(placement, gameState.chosenToBuild)) {
                                gameState.testMap = gameState.map.clone();
                                gameState.chosenPosition = placement;
                                return BrainStatus.SUCCESS;
                            }
                        }
                    }
                }

                // 4. Universal legacy placement fallback for all building types
                TilePosition position = gameState.testMap.findPositionNew(gameState.chosenToBuild, origin);
                gameState.testMap = gameState.map.clone();
                if (position != null) {
                    gameState.chosenPosition = position;
                    return BrainStatus.SUCCESS;
                }
            }
            gameState.chosenToBuild = UnitType.None;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

    private int getTurretsNear(TilePosition pos) {
        int count = 0;
        if (pos == null) return 999;
        for (Unit turret : gameState.tech.Ts) {
            if (turret.getTilePosition().getDistance(pos) < 18) count++;
        }
        for (Building w : gameState.eco.workerTask.values()) {
            if (w instanceof MissileTurret && w.getTilePosition().getDistance(pos) < 18) count++;
        }
        for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
            if (w.first == UnitType.Terran_Missile_Turret && w.second != null && w.second.getDistance(pos) < 18) count++;
        }
        return count;
    }
}






