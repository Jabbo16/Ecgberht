package ecgberht;

import bwem.Base;
import bwem.ChokePoint;
import bwem.Mineral;
import cameraModule.CameraModule;
import ecgberht.Agents.*;
import ecgberht.Util.ColorUtil;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import bwapi.*;

import java.util.List;
import java.util.Map;

public class DebugManager {

    private Game mapDrawer;
    private CameraModule skycladObserver;

    DebugManager(Game mapDrawer, CameraModule skycladObserver) {
        this.mapDrawer = mapDrawer;
        this.skycladObserver = skycladObserver;
    }

    void keyboardInteraction(String text) {
        boolean setting;
        switch (text) {
            case "dt":
                setting = ConfigManager.getConfig().ecgConfig.debugText;
                Util.sendText(!setting ? "debugText enabled" : "debugText disabled");
                ConfigManager.getConfig().ecgConfig.debugText = !setting;
                break;
            case "dc":
                setting = ConfigManager.getConfig().ecgConfig.debugConsole;
                Util.sendText(!setting ? "debugConsole enabled" : "debugConsole disabled");
                ConfigManager.getConfig().ecgConfig.debugConsole = !setting;
                break;
            case "ds":
                setting = ConfigManager.getConfig().ecgConfig.debugScreen;
                Util.sendText(!setting ? "debugScreen enabled" : "debugScreen disabled");
                ConfigManager.getConfig().ecgConfig.debugScreen = !setting;
                break;
            case "obs":
                setting = ConfigManager.getConfig().ecgConfig.enableSkyCladObserver;
                Util.sendText(!setting ? "Observer enabled" : "Observer disabled");
                ConfigManager.getConfig().ecgConfig.enableSkyCladObserver = !setting;
                skycladObserver.toggle();
                break;
            case "sounds":
                setting = ConfigManager.getConfig().ecgConfig.sounds;
                Util.sendText(!setting ? "Sounds Effects enabled" : "Sounds Effects disabled");
                ConfigManager.getConfig().ecgConfig.sounds = !setting;
                break;
            case "noattack":
                setting = ConfigManager.getConfig().ecgConfig.debugDisableAttack;
                Util.sendText(!setting ? "Debug Attack enabled" : "Debug Attack disabled");
                ConfigManager.getConfig().ecgConfig.debugDisableAttack = !setting;
                break;
        }
    }

    private void debugScreen(GameState gameState) {
        try {
            if (!ConfigManager.getConfig().ecgConfig.debugScreen)
                return;
            if (gameState.naturalArea != null) {
                print(gameState.naturalArea.getTop().toTilePosition(), Color.Red);
                for (ChokePoint c : gameState.naturalArea.getChokePoints()) {
                    if (c.getGeometry().size() > 2)
                        mapDrawer.drawLineMap(c.getGeometry().get(0).toPosition(),
                                c.getGeometry().get(c.getGeometry().size() - 1).toPosition(), Color.Grey);
                }
            }
            for (ChokePoint c : gameState.bwem.getMap().getChokePoints()) {
                if (c.getGeometry().size() > 2)
                    mapDrawer.drawLineMap(c.getGeometry().get(0).toPosition(),
                            c.getGeometry().get(c.getGeometry().size() - 1).toPosition(), Color.Green);
            }
            /*
             * for(Entry<Base, MutablePair<MineralPatch, MineralPatch>> u :
             * fortressSpecialBLs.entrySet()){
             * if(u.getValue().first != null)
             * bw.getMapDrawer().drawLineMap(u.getKey().getLocation().toPosition(),
             * u.getValue().first.getPosition(),Color.RED);
             * if(u.getValue().second !=
             * null)bw.getMapDrawer().drawLineMap(u.getKey().getLocation().toPosition(),
             * u.getValue().second.getPosition(),Color.ORANGE);
             * }
             */
            for (Unit m : gameState.walkingMinerals)
                print(m, Color.Red);
            for (Unit d : gameState.eco.blockingMinerals.values())
                print(d, Color.Red);
            int counter = 0;
            for (Base b : gameState.BLs) {
                mapDrawer.drawTextMap(
                        Util.getUnitCenterPosition(b.getLocation().toPosition(), UnitType.Terran_Command_Center),
                        ColorUtil.formatText(Integer.toString(counter), ColorUtil.White));
                for (Mineral m : b.getBlockingMinerals())
                    print(m.getUnit(), Color.Red);
                counter++;
            }
            for (Unit b : gameState.tech.buildingLot)
                print(b, Color.Purple);
            for (UnitInfo u : gameState.enemyInBase) {
                if (u != null && u.unit != null && u.visible) print(u.unit, Color.Red);
            }
            for (Base b : gameState.islandBases)
                mapDrawer.drawTextMap(b.getLocation().toPosition(), ColorUtil.formatText("Island", ColorUtil.White));
            for (Unit u : gameState.islandCCs.values()) {
                print(u, Color.Yellow);
            }
            for (Agent ag : gameState.mil.agents.values()) {
                if (ag instanceof VultureAgent) {
                    VultureAgent vulture = (VultureAgent) ag;
                    mapDrawer.drawTextMap(vulture.myUnit.getPosition(),
                            ColorUtil.formatText(ag.statusToString(), ColorUtil.White));
                } else if (ag instanceof VesselAgent) {
                    VesselAgent vessel = (VesselAgent) ag;
                    mapDrawer.drawTextMap(vessel.myUnit.getPosition(),
                            ColorUtil.formatText(ag.statusToString(), ColorUtil.White));
                    if (vessel.follow != null)
                        mapDrawer.drawLineMap(vessel.myUnit.getPosition(), vessel.follow.getSquadCenter(),
                                Color.Yellow);
                } else if (ag instanceof WraithAgent) {
                    WraithAgent wraith = (WraithAgent) ag;
                    mapDrawer.drawTextMap(wraith.myUnit.getPosition().add(new Position(-16,
                            UnitType.Terran_Wraith.dimensionUp())), ColorUtil.formatText(wraith.name, ColorUtil.White));
                } else if (ag instanceof DropShipAgent) {
                    DropShipAgent dropShip = (DropShipAgent) ag;
                    mapDrawer.drawTextMap(dropShip.myUnit.getPosition(),
                            ColorUtil.formatText(ag.statusToString(), ColorUtil.White));
                } else if (ag instanceof WorkerScoutAgent) {
                    WorkerScoutAgent worker = (WorkerScoutAgent) ag;
                    mapDrawer.drawTextMap(worker.myUnit.getPosition().add(new Position(-16,
                            UnitType.Terran_SCV.dimensionUp())),
                            ColorUtil.formatText(worker.statusToString(), ColorUtil.White));
                }
            }
            if (gameState.enemyStartBase != null)
                mapDrawer.drawTextMap(gameState.enemyStartBase.getLocation().toPosition(),
                        ColorUtil.formatText("EnemyStartBase", ColorUtil.White));
            if (gameState.disrupterBuilding != null)
                mapDrawer.drawTextMap(gameState.disrupterBuilding.getPosition().add(new Position(0, -8)),
                        ColorUtil.formatText("BM!", ColorUtil.White));
            if (gameState.enemyNaturalBase != null)
                mapDrawer.drawTextMap(gameState.enemyNaturalBase.getLocation().toPosition(),
                        ColorUtil.formatText("EnemyNaturalBase", ColorUtil.White));
            if (gameState.mainChoke != null) {
                mapDrawer.drawTextMap(gameState.mainChoke.getCenter().toPosition(),
                        ColorUtil.formatText("MainChoke", ColorUtil.White));
                // bw.getMapDrawer().drawTextMap(mainChoke.getCenter().toPosition(),
                // ColorUtil.formatText(Double.toString(Util.getChokeWidth(mainChoke)),
                // ColorUtil.White));
            }
            if (gameState.naturalChoke != null)
                mapDrawer.drawTextMap(gameState.naturalChoke.getCenter().toPosition(),
                        ColorUtil.formatText("NatChoke", ColorUtil.White));
            if (gameState.chosenHarasser != null) {
                mapDrawer.drawTextMap(gameState.chosenHarasser.getPosition(),
                        ColorUtil.formatText("Harasser", ColorUtil.White));
                print(gameState.chosenHarasser, Color.Blue);
            }
            for (ecgberht.bweb.Wall w : ecgberht.bweb.Wall.Walls.getWalls()) {
                for (Map.Entry<TilePosition, UnitType> e : w.getLargeDisplays().entrySet()) {
                    print(e.getKey(), e.getValue(), Color.Cyan);
                }
                for (Map.Entry<TilePosition, UnitType> e : w.getMediumDisplays().entrySet()) {
                    print(e.getKey(), e.getValue(), Color.Cyan);
                }
                for (TilePosition def : w.getDefenses()) {
                    print(def, UnitType.Terran_Bunker, Color.Orange);
                }
            }
            for (ecgberht.bweb.Block b : ecgberht.bweb.Block.Blocks.getBlocks()) {
                for (TilePosition t : b.getLargeTiles()) {
                    print(t, UnitType.Terran_Factory, Color.Green);
                }
                for (TilePosition t : b.getMediumTiles()) {
                    print(t, UnitType.Terran_Supply_Depot, Color.Teal);
                }
            }
            for (ecgberht.bweb.Station s : ecgberht.bweb.Station.Stations.getStations()) {
                if (s.equals(ecgberht.bweb.Station.Stations.getStartingMain())
                        || s.equals(ecgberht.bweb.Station.Stations.getStartingNatural())) {
                    for (TilePosition def : s.getDefenses()) {
                        print(def, UnitType.Terran_Missile_Turret, Color.Yellow);
                    }
                }
            }
            for (Map.Entry<Unit, MutablePair<UnitType, TilePosition>> u : gameState.eco.workerBuild.entrySet()) {
                print(u.getKey(), Color.Teal);
                mapDrawer.drawTextMap(u.getKey().getPosition(),
                        ColorUtil.formatText("Building " + u.getValue().first.toString(), ColorUtil.White));
                print(u.getValue().second, u.getValue().first, Color.Teal);
                mapDrawer.drawLineMap(u.getKey().getPosition(),
                        Util.getUnitCenterPosition(u.getValue().second.toPosition(), u.getValue().first), Color.Red);
            }
            if (gameState.chosenUnitToHarass != null && gameState.chosenUnitToHarass.isVisible()) {
                print(gameState.chosenUnitToHarass, Color.Red);
                mapDrawer.drawTextMap(gameState.chosenUnitToHarass.getPosition(),
                        ColorUtil.formatText("UnitToHarass", ColorUtil.White));
            }

            for (Map.Entry<Unit, Unit> r : gameState.eco.repairerTask.entrySet()) {
                print(r.getKey(), Color.Yellow);
                mapDrawer.drawTextMap(r.getKey().getPosition(), ColorUtil.formatText("Repairer", ColorUtil.White));
                if (r.getValue() == null || !r.getValue().exists())
                    continue;
                print(r.getValue(), Color.Yellow);
                mapDrawer.drawLineMap(r.getKey().getPosition(), r.getValue().getPosition(), Color.Yellow);
            }
            for (UnitInfo ui : gameState.unitStorage.getEnemyUnits().values()) {
                mapDrawer.drawTextMap(ui.lastPosition.add(new Position(0, 16)),
                        ColorUtil.formatText(ui.unitType.toString(), ColorUtil.White));
                print(ui.unit, Color.Red);
            }
            /*
             * for (UnitInfo ui : gameState.unitStorage.getAllyUnits().values()) {
             * mapDrawer.drawTextMap(ui.position.add(new Position(0, 16)),
             * ColorUtil.formatText(ui.unitType.toString(), ColorUtil.White));
             * print(ui.unit, Color.BLUE);
             * }
             */
            /*
             * for (UnitInfo ui : gameState.mil.myArmy) {
             * mapDrawer.drawTextMap(ui.position.add(new Position(0, 16)),
             * ColorUtil.formatText(ui.unitType.toString(), ColorUtil.White));
             * print(ui.unit, Color.BLUE);
             * }
             */
            if (gameState.chosenScout != null) {
                mapDrawer.drawTextMap(gameState.chosenScout.getPosition(),
                        ColorUtil.formatText("Scouter", ColorUtil.White));
                print(gameState.chosenScout, Color.Purple);
            }
            if (gameState.chosenRepairer != null)
                mapDrawer.drawTextMap(gameState.chosenRepairer.getPosition(),
                        ColorUtil.formatText("ChosenRepairer", ColorUtil.White));
            for (ChokePoint c : gameState.bwem.getMap().getChokePoints()) {
                List<WalkPosition> sides = c.getGeometry();
                if (sides.size() == 3) {
                    mapDrawer.drawLineMap(sides.get(1).toPosition(), sides.get(2).toPosition(), Color.Green);
                }
            }
            for (Unit u : gameState.CCs.values()) {
                print(u, Color.Yellow);
                mapDrawer.drawCircleMap(u.getPosition(), 500, Color.Orange);
            }
            for (Unit u : gameState.tech.DBs.keySet()) {
                mapDrawer.drawCircleMap(u.getPosition(), 300, Color.Orange);
            }
            for (Unit u : gameState.workerIdle)
                print(u, Color.Orange);
            for (Map.Entry<Unit, Unit> u : gameState.eco.workerTask.entrySet()) {
                print(u.getKey(), Color.Teal);
                mapDrawer.drawTextMap(u.getKey().getPosition(),
                        ColorUtil.formatText("Tasked: " + u.getValue().getType().toString(), ColorUtil.White));
                print(u.getValue(), Color.Teal);
                mapDrawer.drawLineMap(u.getKey().getPosition(), u.getValue().getPosition(), Color.Red);
            }
            for (Unit u : gameState.eco.workerDefenders.keySet()) {
                print(u, Color.Purple);
                mapDrawer.drawTextMap(u.getPosition(), ColorUtil.formatText("SpartanSCV", ColorUtil.White));
            }
            for (Map.Entry<Unit, Unit> u : gameState.eco.workerMining.entrySet()) {
                print(u.getKey(), Color.Cyan);
                mapDrawer.drawLineMap(u.getKey().getPosition(), u.getValue().getInitialPosition(), Color.Cyan);
            }
            for (Map.Entry<Unit, Unit> u : gameState.eco.workerGas.entrySet()) {
                if (u.getKey().getOrder() == Order.HarvestGas)
                    continue;
                print(u.getKey(), Color.Green);
                mapDrawer.drawLineMap(u.getKey().getPosition(), u.getValue().getPosition(), Color.Green);
            }
            for (Map.Entry<Unit, Boolean> u : gameState.vespeneGeysers.entrySet()) {
                print(u.getKey(), Color.Green);
                if (gameState.eco.refineriesAssigned.containsKey(u.getKey())) {
                    int gas = gameState.eco.refineriesAssigned.get(u.getKey());
                    mapDrawer.drawTextMap(u.getKey().getInitialPosition(),
                            ColorUtil.formatText(Integer.toString(gas), ColorUtil.White));
                }
            }
            gameState.sim.drawClusters();
            for (Squad s : gameState.sqManager.squads.values()) {
                if (s.status == Squad.Status.ATTACK && s.attack != null && !s.members.isEmpty())
                    mapDrawer.drawLineMap(s.getSquadCenter(), s.attack, Color.Orange);
            }
            for (Squad s : gameState.sqManager.squads.values()) {
                if (s.members.isEmpty())
                    continue;
                Position center = s.getSquadCenter();
                // mapDrawer.drawCircleMap(center, 90, Color.GREEN);
                mapDrawer.drawTextMap(center.add(new Position(0, UnitType.Terran_Marine.dimensionUp())),
                        ColorUtil.formatText(s.status.toString(), ColorUtil.White));
                mapDrawer.drawTextMap(center.add(new Position(0, UnitType.Terran_Marine.dimensionUp() * 2)),
                        ColorUtil.formatText(s.lose ? "Lose" : "Win", ColorUtil.White));
            }
            for (Map.Entry<Unit, Integer> m : gameState.eco.mineralsAssigned.entrySet()) {
                print(m.getKey(), Color.Cyan);
                if (m.getValue() == 0)
                    continue;
                mapDrawer.drawTextMap(m.getKey().getInitialPosition(),
                        ColorUtil.formatText(m.getValue().toString(), ColorUtil.White));
            }
        } catch (Exception e) {
            System.err.println("debugScreen Exception");
            e.printStackTrace();
        }
    }

    private void debugText(GameState gameState) {
        try {
            if (!ConfigManager.getConfig().ecgConfig.debugText)
                return;
            mapDrawer.drawTextScreen(320, 5, ColorUtil.formatText(
                    gameState.supplyMan.getSupplyUsed() + "/" + gameState.supplyMan.getSupplyTotal(), ColorUtil.White));
            mapDrawer.drawTextScreen(320, 20, ColorUtil
                    .formatText(gameState.getArmySize() + "/" + gameState.getStrat().armyForAttack, ColorUtil.White));
            String defending = gameState.mil.defense
                    ? ColorUtil.formatText("Defending (" + gameState.enemyInBase.size() + ")", ColorUtil.Green)
                    : ColorUtil.formatText("Defending", ColorUtil.Red);
            mapDrawer.drawTextScreen(320, 35, defending);
            mapDrawer.drawTextScreen(320, 50,
                    ColorUtil.formatText("I want to train: " + gameState.chosenUnit.toString(), ColorUtil.White));
            mapDrawer.drawTextScreen(320, 65,
                    ColorUtil.formatText("I want to build: " + gameState.chosenToBuild.toString(), ColorUtil.White));
            mapDrawer.drawTextScreen(320, 80,
                    ColorUtil.formatText("Max_Goliaths: " + gameState.maxGoliaths, ColorUtil.White));
            mapDrawer.drawTextScreen(320, 95,
                    ColorUtil.formatText("Max_Vessels: " + gameState.maxVessels, ColorUtil.White));
            if (gameState.enemyRace == Race.Zerg)
                mapDrawer.drawTextScreen(320, 110,
                        ColorUtil.formatText("Max_Firebats: " + gameState.maxBats, ColorUtil.White));
            if (gameState.bw.enemy() != null && gameState.bw.allies().size() + gameState.bw.enemies().size() == 1) {
                mapDrawer.drawTextScreen(10, 5,
                        ColorUtil.formatText(gameState.bw.self().getName(),
                                (byte) gameState.bw.self().getTextColor().id) +
                                ColorUtil.formatText(" vs ", ColorUtil.White) +
                                ColorUtil.formatText(gameState.bw.enemy().getName(),
                                        (byte) gameState.bw.enemy().getTextColor().id));
            }
            if (gameState.chosenScout != null) {
                mapDrawer.drawTextScreen(10, 20, ColorUtil.formatText("Scouting: ", ColorUtil.White)
                        + ColorUtil.formatText("Yes", ColorUtil.Green));
            } else {
                mapDrawer.drawTextScreen(10, 20, ColorUtil.formatText("Scouting: ", ColorUtil.White)
                        + ColorUtil.formatText("No", ColorUtil.Red));
            }
            if (gameState.enemyMainBase != null) {
                mapDrawer.drawTextScreen(10, 35, ColorUtil.formatText("Enemy Base Found: ", ColorUtil.White)
                        + ColorUtil.formatText("Yes", ColorUtil.Green));
            } else {
                mapDrawer.drawTextScreen(10, 35, ColorUtil.formatText("Enemy Base Found: ", ColorUtil.White)
                        + ColorUtil.formatText("No", ColorUtil.Red));
            }
            mapDrawer.drawTextScreen(10, 50, ColorUtil.formatText("Framecount: ", ColorUtil.White)
                    + ColorUtil.formatText(Integer.toString(gameState.frameCount), ColorUtil.Yellow));
            mapDrawer.drawTextScreen(10, 65, ColorUtil.formatText("FPS: ", ColorUtil.White)
                    + ColorUtil.formatText(Integer.toString(gameState.bw.getFPS()), ColorUtil.Yellow));
            mapDrawer.drawTextScreen(65, 65, ColorUtil.formatText("APM: ", ColorUtil.White)
                    + ColorUtil.formatText(Integer.toString(gameState.bw.getAPM()), ColorUtil.Yellow));
            mapDrawer.drawTextScreen(10, 80, ColorUtil.formatText("Strategy: ", ColorUtil.White)
                    + ColorUtil.formatText(gameState.getStrat().name, ColorUtil.Yellow));
            mapDrawer.drawTextScreen(10, 95, ColorUtil.formatText("EnemyStrategy: ", ColorUtil.White)
                    + ColorUtil.formatText(IntelligenceAgency.getEnemyStrat().toString(), ColorUtil.Yellow));
            mapDrawer.drawTextScreen(10, 110, ColorUtil.formatText("SimTime(ms): ", ColorUtil.White)
                    + ColorUtil.formatText(String.valueOf(gameState.sim.time), ColorUtil.Teal));
            if (gameState.enemyRace == Race.Zerg && gameState.learningManager.isNaughty()) {
                mapDrawer.drawTextScreen(10, 125, ColorUtil.formatText("Naughty Zerg: ", ColorUtil.White)
                        + ColorUtil.formatText("yes", ColorUtil.Green));
            }
        } catch (Exception e) {
            System.err.println("debugText Exception");
            e.printStackTrace();
        }
    }

    private void print(Unit u, Color color) {
        mapDrawer.drawBoxMap(u.getLeft(), u.getTop(), u.getRight(), u.getBottom(), color);
    }

    private void print(TilePosition u, UnitType type, Color color) {
        Position leftTop = new Position(u.getX() * TilePosition.SIZE_IN_PIXELS, u.getY() * TilePosition.SIZE_IN_PIXELS);
        Position rightBottom = new Position(leftTop.getX() + type.tileWidth() * TilePosition.SIZE_IN_PIXELS,
                leftTop.getY() + type.tileHeight() * TilePosition.SIZE_IN_PIXELS);
        mapDrawer.drawBoxMap(leftTop, rightBottom, color);
    }

    private void print(TilePosition u, Color color) {
        Position leftTop = new Position(u.getX() * TilePosition.SIZE_IN_PIXELS, u.getY() * TilePosition.SIZE_IN_PIXELS);
        Position rightBottom = new Position(leftTop.getX() + TilePosition.SIZE_IN_PIXELS,
                leftTop.getY() + TilePosition.SIZE_IN_PIXELS);
        mapDrawer.drawBoxMap(leftTop, rightBottom, color);
    }

    public void onFrame(GameState gs) {
        debugScreen(gs);
        debugText(gs);
    }
}
